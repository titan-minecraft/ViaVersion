/*
 * This file is part of ViaVersion - https://github.com/ViaVersion/ViaVersion
 * Copyright (C) 2016-2026 ViaVersion and contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package com.viaversion.viaversion.protocols.v26_3to26_4.rewriter;

import com.viaversion.nbt.tag.CompoundTag;
import com.viaversion.nbt.tag.IntTag;
import com.viaversion.nbt.tag.ListTag;
import com.viaversion.nbt.tag.NumberTag;
import com.viaversion.nbt.tag.StringTag;
import com.viaversion.nbt.tag.Tag;
import com.viaversion.viaversion.api.connection.UserConnection;
import com.viaversion.viaversion.api.data.FullMappings;
import com.viaversion.viaversion.api.data.Mappings;
import com.viaversion.viaversion.api.data.entity.EntityTracker;
import com.viaversion.viaversion.api.data.item.ItemHasher;
import com.viaversion.viaversion.api.minecraft.Holder;
import com.viaversion.viaversion.api.minecraft.Particle;
import com.viaversion.viaversion.api.minecraft.SoundEvent;
import com.viaversion.viaversion.api.minecraft.Vector3d;
import com.viaversion.viaversion.api.minecraft.data.StructuredDataContainer;
import com.viaversion.viaversion.api.minecraft.data.StructuredDataKey;
import com.viaversion.viaversion.api.minecraft.item.Item;
import com.viaversion.viaversion.api.minecraft.item.data.Equippable;
import com.viaversion.viaversion.api.minecraft.item.data.consumable.Consumable1_21_2;
import com.viaversion.viaversion.api.protocol.packet.PacketWrapper;
import com.viaversion.viaversion.api.type.Type;
import com.viaversion.viaversion.api.type.Types;
import com.viaversion.viaversion.protocols.v26_2to26_3.packet.ClientboundPacket26_3;
import com.viaversion.viaversion.protocols.v26_2to26_3.packet.ClientboundPackets26_3;
import com.viaversion.viaversion.protocols.v26_2to26_3.packet.ServerboundPacket26_3;
import com.viaversion.viaversion.protocols.v26_3to26_4.Protocol26_3To26_4;
import com.viaversion.viaversion.protocols.v26_3to26_4.packet.ClientboundPackets26_4;
import com.viaversion.viaversion.rewriter.ParticleRewriter;
import com.viaversion.viaversion.rewriter.SoundRewriter;
import com.viaversion.viaversion.rewriter.StructuredItemRewriter;
import com.viaversion.viaversion.util.Key;
import com.viaversion.viaversion.util.TagUtil;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import java.util.Iterator;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;

public final class BlockItemPacketRewriter26_4 extends StructuredItemRewriter<ClientboundPacket26_3, ServerboundPacket26_3, Protocol26_3To26_4> {

    // Removed from the registry, sounds are left out instead
    private static final String EMPTY_SOUND = "minecraft:intentionally_empty";
    private static final Object2IntMap<String> DEFAULT_MAX_DAMAGE = defaultMaxDamage();

    public BlockItemPacketRewriter26_4(final Protocol26_3To26_4 protocol) {
        super(protocol);
    }

    @Override
    public void registerPackets() {
        final SoundRewriter<ClientboundPacket26_3> soundRewriter = new SoundRewriter<>(protocol);
        protocol.replaceClientbound(ClientboundPackets26_3.EXPLODE, wrapper -> {
            final ParticleRewriter<ClientboundPacket26_3> particleRewriter = protocol.getParticleRewriter();
            final Type<Particle> particleType = particleRewriter.particleType();
            final Type<Particle> mappedParticleType = particleRewriter.mappedParticleType();

            wrapper.passthrough(Types.DOUBLE); // X
            wrapper.passthrough(Types.DOUBLE); // Y
            wrapper.passthrough(Types.DOUBLE); // Z
            wrapper.passthrough(Types.FLOAT); // Radius
            wrapper.passthrough(Types.INT); // Block count

            // The knockback of the player is its own packet now
            Vector3d knockback = null;
            if (wrapper.read(Types.BOOLEAN)) {
                knockback = new Vector3d(wrapper.read(Types.DOUBLE), wrapper.read(Types.DOUBLE), wrapper.read(Types.DOUBLE));
            }

            wrapper.write(Types.BOOLEAN, true); // The explosion particle is optional now
            final Particle explosionParticle = wrapper.read(particleType);
            wrapper.write(mappedParticleType, explosionParticle);
            particleRewriter.rewriteParticle(wrapper.user(), explosionParticle);

            // Whether to play the sound was sent at the end and is now part of the sound itself
            final Holder<SoundEvent> sound = rewriteSound(soundRewriter, wrapper, wrapper.read(Types.SOUND_EVENT));
            final int blockParticles = wrapper.read(Types.VAR_INT);
            final Particle[] particles = new Particle[blockParticles];
            final float[] scaling = new float[blockParticles];
            final float[] speed = new float[blockParticles];
            final int[] weight = new int[blockParticles];
            for (int i = 0; i < blockParticles; i++) {
                particles[i] = wrapper.read(particleType);
                particleRewriter.rewriteParticle(wrapper.user(), particles[i]);
                scaling[i] = wrapper.read(Types.FLOAT);
                speed[i] = wrapper.read(Types.FLOAT);
                weight[i] = wrapper.read(Types.VAR_INT);
            }
            final boolean playSound = wrapper.read(Types.BOOLEAN);

            wrapper.write(Types.OPTIONAL_SOUND_EVENT, playSound ? sound : null);
            wrapper.write(Types.VAR_INT, blockParticles);
            for (int i = 0; i < blockParticles; i++) {
                wrapper.write(mappedParticleType, particles[i]);
                wrapper.write(Types.FLOAT, scaling[i]);
                wrapper.write(Types.FLOAT, speed[i]);
                wrapper.write(Types.VAR_INT, weight[i]);
            }

            final EntityTracker tracker = protocol.getEntityRewriter().tracker(wrapper.user());
            if (knockback == null || !tracker.hasClientEntityId()) {
                return;
            }

            wrapper.send(Protocol26_3To26_4.class);
            wrapper.cancel();

            final PacketWrapper motionPacket = wrapper.create(ClientboundPackets26_4.ADD_ENTITY_MOTION);
            motionPacket.write(Types.VAR_INT, tracker.clientEntityId());
            motionPacket.write(Types.LOW_PRECISION_VECTOR, knockback);
            motionPacket.send(Protocol26_3To26_4.class);
        });
    }

    private @Nullable Holder<SoundEvent> rewriteSound(final SoundRewriter<ClientboundPacket26_3> soundRewriter, final PacketWrapper wrapper, final Holder<SoundEvent> sound) {
        if (sound.isDirect()) {
            return soundRewriter.rewriteSoundEvent(wrapper, sound);
        }

        final int mappedId = protocol.getMappingData().getSoundMappings().getNewId(sound.id());
        if (mappedId == -1) {
            return null;
        }
        return mappedId != sound.id() ? Holder.of(mappedId) : sound;
    }

    @Override
    protected void handleRewritablesToClient(final UserConnection connection, final StructuredDataContainer container, @Nullable final ItemHasher itemHasher) {
        // Before sound ids are remapped, which would turn the unmapped empty sound into an unknown inline one
        upgradeData(container);
        super.handleRewritablesToClient(connection, container, itemHasher);
    }

    @Override
    protected void handleItemDataComponentsToClient(final UserConnection connection, final Item item, final StructuredDataContainer container) {
        super.handleItemDataComponentsToClient(connection, item, container);

        // 26.4 clients reject items without durability left wherever an item is built from a template
        final Integer damage = container.get(StructuredDataKey.DAMAGE);
        if (damage == null) {
            return;
        }

        final int maxDamage = maxDamage(container, protocol.getMappingData().getFullItemMappings().mappedIdentifier(item.identifier()));
        if (maxDamage > 0 && damage >= maxDamage) {
            saveTag(createCustomTag(item), new IntTag(damage), "damage");
            container.set(StructuredDataKey.DAMAGE, maxDamage - 1);
        }
    }

    @Override
    protected void restoreBackupData(final Item item, final StructuredDataContainer container, final CompoundTag customData) {
        super.restoreBackupData(item, container, customData);
        if (removeBackupTag(customData, "damage") instanceof final IntTag originalDamage) {
            // Only while the item still has the damage it was sent with
            final Integer damage = container.get(StructuredDataKey.DAMAGE);
            final int maxDamage = maxDamage(container, protocol.getMappingData().getFullItemMappings().identifier(item.identifier()));
            if (damage != null && damage == maxDamage - 1) {
                container.set(StructuredDataKey.DAMAGE, originalDamage.asInt());
            }
        }
    }

    @Override
    protected void handleItemDataComponentsToServer(final UserConnection connection, final Item item, final StructuredDataContainer container) {
        downgradeData(container);
        super.handleItemDataComponentsToServer(connection, item, container);
    }

    private static int maxDamage(final StructuredDataContainer container, @Nullable final String identifier) {
        if (container.hasValue(StructuredDataKey.UNBREAKABLE1_21_5) || container.hasEmpty(StructuredDataKey.MAX_DAMAGE)) {
            return 0;
        }
        final Integer maxDamage = container.get(StructuredDataKey.MAX_DAMAGE);
        return maxDamage != null ? maxDamage : defaultMaxDamage(identifier);
    }

    /**
     * Lowers the damage of an item in text or dialog data to one below its max damage if it has no durability left,
     * as 26.4 clients would show nothing in its place.
     *
     * @param identifier    item identifier
     * @param componentsTag item data components
     */
    public static void replaceZeroDurability(@Nullable final String identifier, final CompoundTag componentsTag) {
        final NumberTag damage = TagUtil.getNamespacedNumberTag(componentsTag, "damage");
        if (damage == null || TagUtil.containsNamespaced(componentsTag, "unbreakable")
            || componentsTag.contains("!minecraft:max_damage") || componentsTag.contains("!max_damage")) {
            return;
        }

        final NumberTag maxDamageTag = TagUtil.getNamespacedNumberTag(componentsTag, "max_damage");
        final int maxDamage = maxDamageTag != null ? maxDamageTag.asInt() : defaultMaxDamage(identifier);
        if (maxDamage > 0 && damage.asInt() >= maxDamage) {
            componentsTag.putInt(TagUtil.getNamespacedTagKey(componentsTag, "damage"), maxDamage - 1);
        }
    }

    private static int defaultMaxDamage(@Nullable final String identifier) {
        return identifier != null ? DEFAULT_MAX_DAMAGE.getInt(Key.stripMinecraftNamespace(identifier)) : 0;
    }

    private static Object2IntMap<String> defaultMaxDamage() {
        // Same in 26.3 and 26.4
        final Object2IntMap<String> maxDamage = new Object2IntOpenHashMap<>();
        final String[] tools = {"sword", "shovel", "pickaxe", "axe", "hoe", "spear"};
        final String[] toolMaterials = {"wooden", "stone", "copper", "iron", "golden", "diamond", "netherite"};
        final int[] toolDurability = {59, 131, 190, 250, 32, 1561, 2031};
        for (int i = 0; i < toolMaterials.length; i++) {
            for (final String tool : tools) {
                maxDamage.put(toolMaterials[i] + "_" + tool, toolDurability[i]);
            }
        }

        final String[] armorPieces = {"helmet", "chestplate", "leggings", "boots"};
        final int[] armorDurability = {11, 16, 15, 13};
        final String[] armorMaterials = {"leather", "chainmail", "iron", "copper", "golden", "diamond", "netherite"};
        final int[] armorMultiplier = {5, 15, 15, 11, 7, 33, 37};
        for (int i = 0; i < armorMaterials.length; i++) {
            for (int j = 0; j < armorPieces.length; j++) {
                maxDamage.put(armorMaterials[i] + "_" + armorPieces[j], armorDurability[j] * armorMultiplier[i]);
            }
        }

        maxDamage.put("turtle_helmet", 275);
        maxDamage.put("wolf_armor", 64);
        maxDamage.put("elytra", 432);
        maxDamage.put("mace", 500);
        maxDamage.put("trident", 250);
        maxDamage.put("bow", 384);
        maxDamage.put("crossbow", 465);
        maxDamage.put("shield", 336);
        maxDamage.put("shears", 238);
        maxDamage.put("brush", 64);
        maxDamage.put("fishing_rod", 64);
        maxDamage.put("flint_and_steel", 64);
        maxDamage.put("carrot_on_a_stick", 25);
        maxDamage.put("warped_fungus_on_a_stick", 100);
        return maxDamage;
    }

    // public for VB
    public static void upgradeData(final StructuredDataContainer container) {
        final Mappings soundMappings = Protocol26_3To26_4.MAPPINGS.getSoundMappings();
        container.replaceKey(StructuredDataKey.TOOLTIP_DISPLAY, StructuredDataKey.TOOLTIP_DISPLAY26_4);
        container.replace(StructuredDataKey.CONSUMABLE26_3, StructuredDataKey.CONSUMABLE26_4, consumable -> {
            if (!isEmptySound(consumable.sound(), soundMappings)) {
                return consumable;
            }
            return new Consumable1_21_2(consumable.consumeSeconds(), consumable.animationType(), null, consumable.hasConsumeParticles(), consumable.consumeEffects());
        });
        container.replace(StructuredDataKey.EQUIPPABLE1_21_6, StructuredDataKey.EQUIPPABLE26_4, equippable -> {
            final boolean emptyEquipSound = isEmptySound(equippable.soundEvent(), soundMappings);
            final boolean emptyShearingSound = isEmptySound(equippable.shearingSound(), soundMappings);
            if (!emptyEquipSound && !emptyShearingSound) {
                return equippable;
            }
            return new Equippable(
                equippable.equipmentSlot(), emptyEquipSound ? null : equippable.soundEvent(), equippable.model(), equippable.cameraOverlay(),
                equippable.allowedEntities(), equippable.dispensable(), equippable.swappable(), equippable.damageOnHurt(), equippable.equipOnInteract(),
                equippable.canBeSheared(), emptyShearingSound ? null : equippable.shearingSound()
            );
        });
    }

    public static void downgradeData(final StructuredDataContainer container) {
        // The registered empty sound, as the server and older clients refer to it, so the stored item equals the server's own
        final Holder<SoundEvent> emptySound = emptySound(Protocol26_3To26_4.MAPPINGS.getFullSoundMappings());
        container.remove(StructuredDataKey.DISPENSE_BEHAVIOR);
        container.replaceKey(StructuredDataKey.TOOLTIP_DISPLAY26_4, StructuredDataKey.TOOLTIP_DISPLAY);
        container.replace(StructuredDataKey.CONSUMABLE26_4, StructuredDataKey.CONSUMABLE26_3, consumable -> {
            if (consumable.sound() != null) {
                return consumable;
            }
            return new Consumable1_21_2(consumable.consumeSeconds(), consumable.animationType(), emptySound, consumable.hasConsumeParticles(), consumable.consumeEffects());
        });
        container.replace(StructuredDataKey.EQUIPPABLE26_4, StructuredDataKey.EQUIPPABLE1_21_6, equippable -> {
            if (equippable.soundEvent() != null && equippable.shearingSound() != null) {
                return equippable;
            }
            return new Equippable(
                equippable.equipmentSlot(), equippable.soundEvent() != null ? equippable.soundEvent() : emptySound, equippable.model(), equippable.cameraOverlay(),
                equippable.allowedEntities(), equippable.dispensable(), equippable.swappable(), equippable.damageOnHurt(), equippable.equipOnInteract(),
                equippable.canBeSheared(), equippable.shearingSound() != null ? equippable.shearingSound() : emptySound
            );
        });
    }

    private static boolean isEmptySound(@Nullable final Holder<SoundEvent> sound, final Mappings soundMappings) {
        if (sound == null) {
            return true;
        }
        if (sound.isDirect()) {
            return EMPTY_SOUND.equals(sound.value().identifier());
        }
        // The only sound without a mapping
        return soundMappings.getNewId(sound.id()) == -1;
    }

    private static Holder<SoundEvent> emptySound(final FullMappings soundMappings) {
        final int id = soundMappings.id(EMPTY_SOUND);
        return id != -1 ? Holder.of(id) : Holder.of(new SoundEvent(EMPTY_SOUND, null));
    }

    /**
     * Replaces references to the removed empty sound event in NBT data, such as registry entries and item components in text.
     * They are either left out where the sound is optional, or turned into an inline sound event of the same name, which
     * the client accepts and plays nothing for.
     *
     * @param tag            tag to update in place
     * @param removeOptional whether every sound in the tag is optional and can be left out
     */
    public static void replaceEmptySounds(final Tag tag, final boolean removeOptional) {
        if (tag instanceof final CompoundTag compoundTag) {
            final Iterator<Map.Entry<String, Tag>> iterator = compoundTag.entrySet().iterator();
            while (iterator.hasNext()) {
                final Map.Entry<String, Tag> entry = iterator.next();
                if (entry.getKey().equals("sound_id")) {
                    continue; // Name of an inline sound event
                }

                final Tag value = entry.getValue();
                if (isEmptySound(value)) {
                    if (removeOptional) {
                        iterator.remove();
                    } else if (value instanceof StringTag) {
                        entry.setValue(inlineEmptySound());
                    }
                } else if (value instanceof final ListTag<?> listTag && listTag.getElementType() == StringTag.class && containsEmptySound(listTag)) {
                    // Lists of references can only hold inline sound events alongside it if they all are
                    final ListTag<CompoundTag> inlineSounds = new ListTag<>(CompoundTag.class);
                    for (final Tag element : listTag) {
                        final CompoundTag inlineSound = new CompoundTag();
                        inlineSound.putString("sound_id", ((StringTag) element).getValue());
                        inlineSounds.add(inlineSound);
                    }
                    entry.setValue(inlineSounds);
                } else {
                    replaceEmptySounds(value, removeOptional);
                }
            }
        } else if (tag instanceof final ListTag<?> listTag) {
            for (final Tag element : listTag) {
                replaceEmptySounds(element, removeOptional);
            }
        }
    }

    private static boolean containsEmptySound(final ListTag<?> listTag) {
        for (final Tag element : listTag) {
            if (isEmptySound(element)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isEmptySound(final Tag tag) {
        if (tag instanceof final StringTag stringTag) {
            return isEmptySound(stringTag.getValue());
        }
        return tag instanceof final CompoundTag compoundTag && compoundTag.get("sound_id") instanceof final StringTag soundId && isEmptySound(soundId.getValue());
    }

    private static boolean isEmptySound(final String identifier) {
        return identifier.equals(EMPTY_SOUND) || identifier.equals(Key.stripMinecraftNamespace(EMPTY_SOUND));
    }

    private static CompoundTag inlineEmptySound() {
        final CompoundTag sound = new CompoundTag();
        sound.putString("sound_id", EMPTY_SOUND);
        return sound;
    }
}

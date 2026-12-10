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
import com.viaversion.nbt.tag.ListTag;
import com.viaversion.nbt.tag.StringTag;
import com.viaversion.nbt.tag.Tag;
import com.viaversion.viaversion.api.connection.UserConnection;
import com.viaversion.viaversion.api.minecraft.RegistryEntry;
import com.viaversion.viaversion.protocols.v26_3to26_4.Protocol26_3To26_4;
import com.viaversion.viaversion.rewriter.RegistryDataRewriter;
import com.viaversion.viaversion.util.Key;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

public final class RegistryDataRewriter26_4 extends RegistryDataRewriter {

    // Every sound of their entries is optional as of 26.4
    private static final Set<String> OPTIONAL_SOUND_REGISTRIES = Set.of(
        "cat_sound_variant", "chicken_sound_variant", "cow_sound_variant", "pig_sound_variant", "wolf_sound_variant",
        "sulfur_cube_archetype", "block_transformer"
    );

    private static final Map<String, String> STILL_FLUIDS = Map.of(
        "flowing_water", "minecraft:water",
        "flowing_lava", "minecraft:lava"
    );

    private static final float CURRENT_DOWN_RADIUS = 0.6F;

    public RegistryDataRewriter26_4(final Protocol26_3To26_4 protocol) {
        super(protocol);
    }

    @Override
    public RegistryEntry[] handle(final UserConnection connection, final String key, final RegistryEntry[] entries) {
        // The empty sound event was removed, data packs can still refer to it
        final boolean optionalSounds = OPTIONAL_SOUND_REGISTRIES.contains(Key.stripMinecraftNamespace(key));
        final boolean enchantments = Key.equals(key, "enchantment");
        for (final RegistryEntry entry : entries) {
            if (entry.tag() != null) {
                BlockItemPacketRewriter26_4.replaceEmptySounds(entry.tag(), optionalSounds);
                if (enchantments) {
                    replaceFlowingFluids(entry.tag());
                }
            }
        }
        return super.handle(connection, key, entries);
    }

    private static void replaceFlowingFluids(final Tag tag) {
        // The flowing fluids were removed, fluid predicates and matching_fluids block predicates can still name them
        if (tag instanceof final CompoundTag compoundTag) {
            for (final Map.Entry<String, Tag> entry : compoundTag.entrySet()) {
                if (!entry.getKey().equals("fluids")) {
                    replaceFlowingFluids(entry.getValue());
                } else if (entry.getValue() instanceof final StringTag fluid) {
                    fluid.setValue(stillFluid(fluid.getValue()));
                } else if (entry.getValue() instanceof final ListTag<?> listTag && listTag.getElementType() == StringTag.class) {
                    // Both variants of a fluid may have been listed
                    final Set<String> added = new HashSet<>();
                    final ListTag<StringTag> fluids = new ListTag<>(StringTag.class);
                    for (final Tag element : listTag) {
                        final String fluid = stillFluid(((StringTag) element).getValue());
                        if (added.add(Key.namespaced(fluid))) {
                            fluids.add(new StringTag(fluid));
                        }
                    }
                    entry.setValue(fluids);
                }
            }
        } else if (tag instanceof final ListTag<?> listTag) {
            for (final Tag element : listTag) {
                replaceFlowingFluids(element);
            }
        }
    }

    private static String stillFluid(final String fluid) {
        final String stillFluid = STILL_FLUIDS.get(Key.stripMinecraftNamespace(fluid));
        return stillFluid != null ? stillFluid : fluid;
    }

    @Override
    public void updateEnchantmentTerm(final CompoundTag term) {
        // Both versions know match_block terms, which the base rewriter would replace by an empty all_of effect
        // that is no valid condition. 26.3 turns the block_state_property terms of older servers into them
        if (Key.equals(term.getString("type"), "match_block")) {
            updateType(term, "blocks", protocol.getMappingData().getFullBlockMappings());
            return;
        }
        super.updateEnchantmentTerm(term);
    }

    @Override
    protected void handleParticleData(final CompoundTag particleData) {
        final String type = particleData != null ? particleData.getString("type") : null;
        if (type != null && Key.equals(type, "item_snowball")) {
            // Snowballs use the item particle of their item now
            particleData.putString("type", "minecraft:item");
            particleData.putString("item", "minecraft:snowball");
        } else if (type != null && Key.equals(type, "current_down") && !particleData.contains("radius")) {
            // Required now, older clients had it hardcoded
            particleData.putFloat("radius", CURRENT_DOWN_RADIUS);
        }
        super.handleParticleData(particleData);
    }
}

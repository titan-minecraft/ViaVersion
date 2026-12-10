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
package com.viaversion.viaversion.protocols.v26_3to26_4;

import com.viaversion.nbt.tag.CompoundTag;
import com.viaversion.nbt.tag.Tag;
import com.viaversion.viaversion.api.connection.UserConnection;
import com.viaversion.viaversion.api.data.MappingData;
import com.viaversion.viaversion.api.minecraft.data.StructuredDataKey;
import com.viaversion.viaversion.api.minecraft.data.version.StructuredDataKeys26_3;
import com.viaversion.viaversion.api.minecraft.entities.EntityTypes26_4;
import com.viaversion.viaversion.api.minecraft.entitydata.types.EntityDataTypes26_3;
import com.viaversion.viaversion.api.platform.providers.ViaProviders;
import com.viaversion.viaversion.api.protocol.AbstractProtocol;
import com.viaversion.viaversion.api.protocol.packet.PacketWrapper;
import com.viaversion.viaversion.api.protocol.packet.State;
import com.viaversion.viaversion.api.protocol.packet.provider.PacketTypesProvider;
import com.viaversion.viaversion.api.protocol.packet.provider.SimplePacketTypesProvider;
import com.viaversion.viaversion.api.type.Types;
import com.viaversion.viaversion.api.type.types.misc.ParticleType;
import com.viaversion.viaversion.api.type.types.version.Types26_1;
import com.viaversion.viaversion.api.type.types.version.VersionedTypes;
import com.viaversion.viaversion.connection.ProtocolStorablesBase;
import com.viaversion.viaversion.protocols.base.ClientboundLoginPackets;
import com.viaversion.viaversion.protocols.base.ServerboundLoginPackets;
import com.viaversion.viaversion.protocols.base.ServerboundHandshakePackets;
import com.viaversion.viaversion.protocols.v1_21_7to1_21_9.packet.ServerboundConfigurationPackets1_21_9;
import com.viaversion.viaversion.protocols.v26_2to26_3.packet.ClientboundConfigurationPackets26_3;
import com.viaversion.viaversion.protocols.v26_2to26_3.packet.ClientboundPacket26_3;
import com.viaversion.viaversion.protocols.v26_2to26_3.packet.ClientboundPackets26_3;
import com.viaversion.viaversion.protocols.v26_2to26_3.packet.ServerboundPacket26_3;
import com.viaversion.viaversion.protocols.v26_2to26_3.packet.ServerboundPackets26_3;
import com.viaversion.viaversion.protocols.v26_2to26_3.rewriter.RecipeDisplayRewriter26_3;
import com.viaversion.viaversion.protocols.v26_3to26_4.data.MappingData26_4;
import com.viaversion.viaversion.protocols.v26_3to26_4.packet.ClientboundConfigurationPackets26_4;
import com.viaversion.viaversion.protocols.v26_3to26_4.packet.ClientboundPacket26_4;
import com.viaversion.viaversion.protocols.v26_3to26_4.packet.ClientboundPackets26_4;
import com.viaversion.viaversion.protocols.v26_3to26_4.provider.LoginAuthenticationProvider;
import com.viaversion.viaversion.protocols.v26_3to26_4.rewriter.BlockItemPacketRewriter26_4;
import com.viaversion.viaversion.protocols.v26_3to26_4.rewriter.BlockPacketRewriter26_4;
import com.viaversion.viaversion.protocols.v26_3to26_4.rewriter.CommandRewriter26_4;
import com.viaversion.viaversion.protocols.v26_3to26_4.rewriter.ComponentRewriter26_4;
import com.viaversion.viaversion.protocols.v26_3to26_4.rewriter.EntityPacketRewriter26_4;
import com.viaversion.viaversion.protocols.v26_3to26_4.rewriter.ParticleRewriter26_4;
import com.viaversion.viaversion.protocols.v26_3to26_4.rewriter.RegistryDataRewriter26_4;
import com.viaversion.viaversion.protocols.v26_3to26_4.rewriter.TagRewriter26_4;
import com.viaversion.viaversion.protocols.v26_3to26_4.storage.ProtocolStorables26_4;
import com.viaversion.viaversion.rewriter.BlockRewriter;
import com.viaversion.viaversion.rewriter.ParticleRewriter;
import com.viaversion.viaversion.rewriter.RecipeDisplayRewriter;
import com.viaversion.viaversion.rewriter.RegistryDataRewriter;
import com.viaversion.viaversion.rewriter.TagRewriter;
import com.viaversion.viaversion.rewriter.text.NBTComponentRewriter;
import com.viaversion.viaversion.util.Key;
import java.util.Map;

import static com.viaversion.viaversion.util.ProtocolUtil.packetTypeMap;

public final class Protocol26_3To26_4 extends AbstractProtocol<ClientboundPacket26_3, ClientboundPacket26_4, ServerboundPacket26_3, ServerboundPacket26_3> {

    public static final MappingData26_4 MAPPINGS = new MappingData26_4();
    // The login packets that are new or replaced another one in 26.4
    private static final int LOGIN_KEY_ID = 1;
    static final int LOGIN_APPLY_OPTIONS_ID = 6;
    private static final int LOGIN_OPTIONS_APPLIED_ID = 5;
    private static final byte COMPRESSION_OPTION = 0x02;
    private static final String MOD_LIST_CHANNEL = "mod_list";
    private static final int ENTITY_PATHS_DEBUG_SUBSCRIPTION = 5;
    private static final int POIS_DEBUG_SUBSCRIPTION = 8;
    private static final int MAX_HOST_LENGTH = 255;
    private static final int TEST_INSTANCE_POI_TYPE = 19;
    private static final int LIGHTNING_ROD_POI_TYPE = 20;
    private static final String SKY_OCCLUDER_ATTRIBUTE = "minecraft:visual/has_sky_occluder";
    private final EntityPacketRewriter26_4 entityRewriter = new EntityPacketRewriter26_4(this);
    private final BlockItemPacketRewriter26_4 itemRewriter = new BlockItemPacketRewriter26_4(this);
    private final BlockPacketRewriter26_4 blockRewriter = new BlockPacketRewriter26_4(this);
    private final ParticleRewriter<ClientboundPacket26_3> particleRewriter = new ParticleRewriter26_4(this);
    private final TagRewriter<ClientboundPacket26_3> tagRewriter = new TagRewriter26_4(this);
    private final NBTComponentRewriter<ClientboundPacket26_3> componentRewriter = new ComponentRewriter26_4(this);
    private final RecipeDisplayRewriter<ClientboundPacket26_3> recipeRewriter = new RecipeDisplayRewriter26_3<>(this);
    private final RegistryDataRewriter registryDataRewriter = new RegistryDataRewriter26_4(this);

    public Protocol26_3To26_4() {
        super(ClientboundPacket26_3.class, ClientboundPacket26_4.class, ServerboundPacket26_3.class, ServerboundPacket26_3.class);
    }

    @Override
    protected void registerPackets() {
        super.registerPackets();

        registerLoginPackets();

        // The sky of the overworld is told apart by an attribute now
        registryDataRewriter.addHandler("dimension_type", (key, tag) -> {
            final String skybox = tag.getString("skybox");
            if (skybox != null && !Key.equals(skybox, "overworld")) {
                return;
            }

            CompoundTag attributes = tag.getCompoundTag("attributes");
            if (attributes == null) {
                attributes = new CompoundTag();
                tag.put("attributes", attributes);
            }
            if (!attributes.contains(SKY_OCCLUDER_ATTRIBUTE)) {
                attributes.putBoolean(SKY_OCCLUDER_ATTRIBUTE, true);
            }
        });

        blockRewriter.registerBiomePackets();
        blockRewriter.registerLevelEvent();
        replaceClientbound(ClientboundPackets26_3.COMMANDS, new CommandRewriter26_4(this)::handle1_19);

        // Transfers can carry properties now
        registerClientbound(ClientboundPackets26_3.TRANSFER, this::handleTransfer);
        registerClientbound(ClientboundConfigurationPackets26_3.TRANSFER, this::handleTransfer);

        // The host can end with connection properties, which older servers would take as part of the host
        registerServerbound(State.HANDSHAKE, ServerboundHandshakePackets.CLIENT_INTENTION, wrapper -> {
            wrapper.passthrough(Types.VAR_INT); // Protocol version
            wrapper.write(Types.STRING, stripHostProperties(wrapper.read(Types.STRING)));
        });

        // The path debug info has the ticks until the entity is considered stuck
        registerClientbound(ClientboundPackets26_3.DEBUG_ENTITY_VALUE, wrapper -> {
            wrapper.passthrough(Types.VAR_INT); // Entity id
            final int subscription = wrapper.passthrough(Types.VAR_INT);
            if (subscription == ENTITY_PATHS_DEBUG_SUBSCRIPTION && wrapper.passthrough(Types.BOOLEAN)) {
                wrapper.passthroughAll();
                wrapper.write(Types.VAR_INT, 0); // Stuck countdown
            }
        });

        // Two point of interest types swapped places
        registerClientbound(ClientboundPackets26_3.DEBUG_BLOCK_VALUE, wrapper -> {
            wrapper.passthrough(Types.BLOCK_POSITION1_14);
            final int subscription = wrapper.passthrough(Types.VAR_INT);
            if (subscription == POIS_DEBUG_SUBSCRIPTION && wrapper.passthrough(Types.BOOLEAN)) {
                wrapper.passthrough(Types.BLOCK_POSITION1_14);
                wrapper.write(Types.VAR_INT, mappedPoiType(wrapper.read(Types.VAR_INT)));
            }
        });

        // New payload older servers have no use for
        registerServerbound(ServerboundPackets26_3.CUSTOM_PAYLOAD, this::handleCustomPayload);
        registerServerbound(ServerboundConfigurationPackets1_21_9.CUSTOM_PAYLOAD, this::handleCustomPayload);
    }

    private void registerLoginPackets() {
        // The connection options are applied with their own packets now, either this or the finishing one
        registerClientbound(State.LOGIN, ClientboundLoginPackets.LOGIN_FINISHED, wrapper -> {
            if (OnlineModeLogin.rejectClientbound(wrapper)) {
                return;
            }

            wrapper.passthrough(Types.UUID); // UUID
            wrapper.passthrough(Types.STRING); // Name
            wrapper.passthrough(Types.PROFILE_PROPERTY_ARRAY);
            wrapper.passthrough(Types.UUID); // Session id
            wrapper.write(Types.BYTE, (byte) 0); // Connection options to apply, already done where needed
        });

        // Older servers compress everything after this packet, clients only store the threshold until told to apply it
        registerClientbound(State.LOGIN, ClientboundLoginPackets.LOGIN_COMPRESSION, wrapper -> {
            if (OnlineModeLogin.rejectClientbound(wrapper)) {
                return;
            }

            final int threshold = wrapper.passthrough(Types.VAR_INT);
            if (threshold < 0) {
                return;
            }

            wrapper.send(Protocol26_3To26_4.class);
            wrapper.cancel();

            // The client answers before it starts compressing, which the server would no longer understand
            LoginOptionsAppliedFilter.install(wrapper.user().getChannel());

            final PacketWrapper applyOptions = wrapper.create(LOGIN_APPLY_OPTIONS_ID);
            applyOptions.write(Types.BYTE, COMPRESSION_OPTION);
            applyOptions.send(Protocol26_3To26_4.class);
        });

        // The key exchange was replaced, so ViaVersion runs the new one with the client and answers the server's itself
        registerClientbound(State.LOGIN, ClientboundLoginPackets.HELLO.getId(), LOGIN_KEY_ID, OnlineModeLogin::handleServerHello);
        registerServerbound(State.LOGIN, ServerboundLoginPackets.HELLO.getId(), ServerboundLoginPackets.HELLO.getId(), OnlineModeLogin::handleClientHello);
        registerServerbound(State.LOGIN, LOGIN_KEY_ID, LOGIN_KEY_ID, OnlineModeLogin::handleClientKey);
        registerServerbound(State.LOGIN, LOGIN_OPTIONS_APPLIED_ID, LOGIN_OPTIONS_APPLIED_ID, OnlineModeLogin::handleOptionsApplied);
        for (final ServerboundLoginPackets packet : new ServerboundLoginPackets[]{ServerboundLoginPackets.CUSTOM_QUERY_ANSWER, ServerboundLoginPackets.LOGIN_ACKNOWLEDGED, ServerboundLoginPackets.COOKIE_RESPONSE}) {
            registerServerbound(State.LOGIN, packet.getId(), packet.getId(), OnlineModeLogin::checkServerbound);
        }
        for (final ClientboundLoginPackets packet : new ClientboundLoginPackets[]{ClientboundLoginPackets.CUSTOM_QUERY, ClientboundLoginPackets.COOKIE_REQUEST}) {
            registerClientbound(State.LOGIN, packet.getId(), packet.getId(), OnlineModeLogin::rejectClientbound);
        }
    }

    private void handleTransfer(final PacketWrapper wrapper) {
        wrapper.passthrough(Types.STRING); // Host
        wrapper.passthrough(Types.VAR_INT); // Port
        wrapper.write(Types.VAR_INT, 0); // Properties
    }

    /**
     * Removes the properties a 26.4 client appends to the host after a '?', such as the address it was given before
     * resolving it. What proxies and mod loaders add after a null character is kept.
     *
     * @param host host as sent by the client
     * @return host as an older client would have sent it
     */
    public static String stripHostProperties(final String host) {
        final int suffixStart = host.indexOf('\0');
        final String actualHost = suffixStart == -1 ? host : host.substring(0, suffixStart);
        final int queryStart = actualHost.indexOf('?');
        if (queryStart == -1) {
            return host;
        }

        if (suffixStart != -1) {
            return actualHost.substring(0, queryStart) + host.substring(suffixStart);
        }
        // Older servers read at most this many characters
        return actualHost.substring(0, Math.min(queryStart, MAX_HOST_LENGTH));
    }

    public static int mappedPoiType(final int id) {
        if (id == TEST_INSTANCE_POI_TYPE) {
            return LIGHTNING_ROD_POI_TYPE;
        } else if (id == LIGHTNING_ROD_POI_TYPE) {
            return TEST_INSTANCE_POI_TYPE;
        }
        return id;
    }

    private void handleCustomPayload(final PacketWrapper wrapper) {
        final String channel = Key.stripMinecraftNamespace(wrapper.passthrough(Types.STRING));
        if (channel.equals(MOD_LIST_CHANNEL)) {
            wrapper.cancel();
        }
    }

    @Override
    protected void onMappingDataLoaded() {
        EntityTypes26_4.initialize(this);
        ParticleType.Fillers.fill26_4(this);
        mappedTypes().structuredData.filler(this).add(StructuredDataKey.CUSTOM_DATA, StructuredDataKey.MAX_STACK_SIZE, StructuredDataKey.MAX_DAMAGE,
            StructuredDataKey.UNBREAKABLE1_21_5, StructuredDataKey.RARITY, StructuredDataKey.TOOLTIP_DISPLAY26_4, StructuredDataKey.DAMAGE_RESISTANT26_1,
            StructuredDataKey.CUSTOM_NAME, StructuredDataKey.LORE, StructuredDataKey.ENCHANTMENTS1_21_5,
            StructuredDataKey.CUSTOM_MODEL_DATA1_21_4, StructuredDataKey.BLOCKS_ATTACKS26_1, StructuredDataKey.PROVIDES_BANNER_PATTERNS26_1,
            StructuredDataKey.REPAIR_COST, StructuredDataKey.CREATIVE_SLOT_LOCK, StructuredDataKey.ENCHANTMENT_GLINT_OVERRIDE,
            StructuredDataKey.INTANGIBLE_PROJECTILE, StructuredDataKey.STORED_ENCHANTMENTS1_21_5, StructuredDataKey.DYED_COLOR1_21_5,
            StructuredDataKey.MAP_ID, StructuredDataKey.MAP_DECORATIONS, StructuredDataKey.MAP_POST_PROCESSING,
            StructuredDataKey.POTION_CONTENTS1_21_2, StructuredDataKey.SUSPICIOUS_STEW_EFFECTS, StructuredDataKey.WRITABLE_BOOK_CONTENT,
            StructuredDataKey.WRITTEN_BOOK_CONTENT, StructuredDataKey.TRIM26_3, StructuredDataKey.DEBUG_STICK_STATE, StructuredDataKey.ENTITY_DATA1_21_9,
            StructuredDataKey.BUCKET_ENTITY_DATA, StructuredDataKey.BLOCK_ENTITY_DATA1_21_9, StructuredDataKey.INSTRUMENT26_3,
            StructuredDataKey.RECIPES, StructuredDataKey.LODESTONE_TRACKER, StructuredDataKey.FIREWORK_EXPLOSION, StructuredDataKey.FIREWORKS,
            StructuredDataKey.PROFILE1_21_9, StructuredDataKey.NOTE_BLOCK_SOUND, StructuredDataKey.BANNER_PATTERNS, StructuredDataKey.BASE_COLOR,
            StructuredDataKey.BLOCK_STATE, StructuredDataKey.BEES1_21_9, StructuredDataKey.LOCK1_21_2,
            StructuredDataKey.CONTAINER_LOOT, StructuredDataKey.TOOL1_21_5, StructuredDataKey.ITEM_NAME, StructuredDataKey.OMINOUS_BOTTLE_AMPLIFIER,
            StructuredDataKey.FOOD1_21_2, StructuredDataKey.JUKEBOX_PLAYABLE26_1, StructuredDataKey.ATTRIBUTE_MODIFIERS1_21_6,
            StructuredDataKey.REPAIRABLE, StructuredDataKey.ENCHANTABLE, StructuredDataKey.CONSUMABLE26_4, StructuredDataKey.ATTACK_RANGE,
            StructuredDataKey.USE_COOLDOWN, StructuredDataKey.DAMAGE, StructuredDataKey.EQUIPPABLE26_4, StructuredDataKey.ITEM_MODEL,
            StructuredDataKey.GLIDER, StructuredDataKey.TOOLTIP_STYLE, StructuredDataKey.DEATH_PROTECTION26_3, StructuredDataKey.WEAPON,
            StructuredDataKey.POTION_DURATION_SCALE, StructuredDataKey.VILLAGER_VARIANT, StructuredDataKey.WOLF_VARIANT, StructuredDataKey.WOLF_COLLAR,
            StructuredDataKey.FOX_VARIANT, StructuredDataKey.SALMON_SIZE, StructuredDataKey.PARROT_VARIANT, StructuredDataKey.TROPICAL_FISH_PATTERN,
            StructuredDataKey.TROPICAL_FISH_BASE_COLOR, StructuredDataKey.TROPICAL_FISH_PATTERN_COLOR, StructuredDataKey.MOOSHROOM_VARIANT,
            StructuredDataKey.RABBIT_VARIANT, StructuredDataKey.PIG_VARIANT, StructuredDataKey.FROG_VARIANT, StructuredDataKey.HORSE_VARIANT,
            StructuredDataKey.PAINTING_VARIANT, StructuredDataKey.LLAMA_VARIANT, StructuredDataKey.AXOLOTL_VARIANT, StructuredDataKey.CAT_VARIANT,
            StructuredDataKey.CAT_COLLAR, StructuredDataKey.SHEEP_COLOR, StructuredDataKey.SHULKER_COLOR, StructuredDataKey.PROVIDES_TRIM_MATERIAL26_3,
            StructuredDataKey.BREAK_SOUND, StructuredDataKey.COW_VARIANT, StructuredDataKey.CHICKEN_VARIANT26_1, StructuredDataKey.WOLF_SOUND_VARIANT,
            StructuredDataKey.USE_EFFECTS, StructuredDataKey.MINIMUM_ATTACK_CHARGE, StructuredDataKey.DAMAGE_TYPE26_1, StructuredDataKey.PIERCING_WEAPON,
            StructuredDataKey.KINETIC_WEAPON, StructuredDataKey.ZOMBIE_NAUTILUS_VARIANT26_1, StructuredDataKey.ADDITIONAL_TRADE_COST,
            StructuredDataKey.DYE, StructuredDataKey.PIG_SOUND_VARIANT, StructuredDataKey.COW_SOUND_VARIANT, StructuredDataKey.CHICKEN_SOUND_VARIANT, StructuredDataKey.CAT_SOUND_VARIANT,
            StructuredDataKey.PROVIDES_POTTERY_PATTERN, StructuredDataKey.BLOCK_TRANSFORMER, StructuredDataKey.COMPOSTABLE, StructuredDataKey.VILLAGER_FOOD,
            StructuredDataKey.COOKING_FUEL, StructuredDataKey.BREWING_FUEL, StructuredDataKey.MOB_VISIBILITY, StructuredDataKey.SIGN_TEXT_BACK, StructuredDataKey.SIGN_TEXT_FRONT,
            StructuredDataKey.WAXED, StructuredDataKey.CUSHION_COLOR, StructuredDataKey.ATTACK_ANIMATION, StructuredDataKey.INTERACT_ANIMATION,
            StructuredDataKey.DISPENSE_BEHAVIOR);

        // New synchronized registries and entries the client cannot do without
        for (final Map.Entry<String, Tag> entry : MAPPINGS.registries().entrySet()) {
            registryDataRewriter.addEntries(entry.getKey(), registryDataRewriter.entriesFromTag((CompoundTag) entry.getValue()));
        }

        super.onMappingDataLoaded();
    }

    @Override
    public void register(final ViaProviders providers) {
        providers.register(LoginAuthenticationProvider.class, new LoginAuthenticationProvider());
    }

    @Override
    public ProtocolStorablesBase createStorables() {
        return new ProtocolStorables26_4();
    }

    @Override
    public void init(final UserConnection connection) {
        addEntityTracker(connection);
        addItemHasher(connection);
    }

    @Override
    public MappingData getMappingData() {
        return MAPPINGS;
    }

    @Override
    public EntityPacketRewriter26_4 getEntityRewriter() {
        return entityRewriter;
    }

    @Override
    public BlockItemPacketRewriter26_4 getItemRewriter() {
        return itemRewriter;
    }

    @Override
    public BlockRewriter<ClientboundPacket26_3> getBlockRewriter() {
        return blockRewriter;
    }

    @Override
    public RegistryDataRewriter getRegistryDataRewriter() {
        return registryDataRewriter;
    }

    @Override
    public RecipeDisplayRewriter<ClientboundPacket26_3> getRecipeRewriter() {
        return recipeRewriter;
    }

    @Override
    public ParticleRewriter<ClientboundPacket26_3> getParticleRewriter() {
        return particleRewriter;
    }

    @Override
    public TagRewriter<ClientboundPacket26_3> getTagRewriter() {
        return tagRewriter;
    }

    @Override
    public NBTComponentRewriter<ClientboundPacket26_3> getComponentRewriter() {
        return componentRewriter;
    }

    @Override
    public Types26_1<StructuredDataKeys26_3, EntityDataTypes26_3> types() {
        return VersionedTypes.V26_3;
    }

    @Override
    public Types26_1<StructuredDataKeys26_3, EntityDataTypes26_3> mappedTypes() {
        return VersionedTypes.V26_4;
    }

    @Override
    protected PacketTypesProvider<ClientboundPacket26_3, ClientboundPacket26_4, ServerboundPacket26_3, ServerboundPacket26_3> createPacketTypesProvider() {
        return new SimplePacketTypesProvider<>(
            packetTypeMap(unmappedClientboundPacketType, ClientboundPackets26_3.class, ClientboundConfigurationPackets26_3.class),
            packetTypeMap(mappedClientboundPacketType, ClientboundPackets26_4.class, ClientboundConfigurationPackets26_4.class),
            packetTypeMap(mappedServerboundPacketType, ServerboundPackets26_3.class, ServerboundConfigurationPackets1_21_9.class),
            packetTypeMap(unmappedServerboundPacketType, ServerboundPackets26_3.class, ServerboundConfigurationPackets1_21_9.class)
        );
    }
}

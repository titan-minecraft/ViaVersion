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

import com.viaversion.viaversion.api.connection.UserConnection;
import com.viaversion.viaversion.api.data.entity.EntityTracker;
import com.viaversion.viaversion.api.data.entity.TrackedEntity;
import com.viaversion.viaversion.api.minecraft.GameMode;
import com.viaversion.viaversion.api.minecraft.entities.EntityType;
import com.viaversion.viaversion.api.minecraft.entities.EntityTypes26_4;
import com.viaversion.viaversion.api.minecraft.entitydata.types.EntityDataTypes26_3;
import com.viaversion.viaversion.api.protocol.packet.PacketWrapper;
import com.viaversion.viaversion.api.type.Types;
import com.viaversion.viaversion.protocols.v26_2to26_3.packet.ClientboundPacket26_3;
import com.viaversion.viaversion.protocols.v26_2to26_3.packet.ClientboundPackets26_3;
import com.viaversion.viaversion.protocols.v26_2to26_3.packet.ServerboundPackets26_3;
import com.viaversion.viaversion.protocols.v26_3to26_4.Protocol26_3To26_4;
import com.viaversion.viaversion.protocols.v26_3to26_4.storage.EntityHeadRotation;
import com.viaversion.viaversion.protocols.v26_3to26_4.storage.ProtocolStorables26_4;
import com.viaversion.viaversion.rewriter.EntityRewriter;

public final class EntityPacketRewriter26_4 extends EntityRewriter<ClientboundPacket26_3, Protocol26_3To26_4> {

    private static final int STEPPED_POSITION_PATH = 1;
    private static final int CANCEL_USE_ITEM_ACTION = 7;
    private static final int OFF_HAND = 1;
    private static final int HOTBAR_SLOTS = 9;
    private static final int ZOMBIE_FROSTBITE_CONVERSION_INDEX = 19;

    public EntityPacketRewriter26_4(final Protocol26_3To26_4 protocol) {
        super(protocol);
    }

    @Override
    public void registerPackets() {
        protocol.replaceClientbound(ClientboundPackets26_3.LOGIN, wrapper -> {
            final int entityId = wrapper.passthrough(Types.INT);
            wrapper.passthrough(Types.BOOLEAN); // Hardcore
            wrapper.passthrough(Types.STRING_ARRAY); // World List
            wrapper.passthrough(Types.VAR_INT); // Max players
            wrapper.passthrough(Types.VAR_INT); // View distance
            wrapper.passthrough(Types.VAR_INT); // Simulation distance
            wrapper.passthrough(Types.BOOLEAN); // Reduced debug info
            wrapper.passthrough(Types.BOOLEAN); // Show death screen
            wrapper.passthrough(Types.BOOLEAN); // Limited crafting
            handleSpawnInfo(wrapper);
            trackPlayer(wrapper.user(), entityId);
        });

        protocol.replaceClientbound(ClientboundPackets26_3.RESPAWN, this::handleSpawnInfo);

        // Clients as of 26.4 also set the head rotation from position syncs, keep it where the server last put it
        protocol.appendClientbound(ClientboundPackets26_3.ADD_ENTITY, wrapper -> {
            final int entityId = wrapper.get(Types.VAR_INT, 0);
            final byte yHeadRot = wrapper.get(Types.BYTE, 2);
            storeHeadRotation(wrapper.user(), entityId, yHeadRot);
        });
        protocol.registerClientbound(ClientboundPackets26_3.ROTATE_HEAD, wrapper -> {
            final int entityId = wrapper.passthrough(Types.VAR_INT);
            final byte yHeadRot = wrapper.passthrough(Types.BYTE);
            storeHeadRotation(wrapper.user(), entityId, yHeadRot);
        });

        protocol.registerClientbound(ClientboundPackets26_3.ENTITY_POSITION_SYNC, wrapper -> {
            final int entityId = wrapper.passthrough(Types.VAR_INT);
            final int pathType = wrapper.passthrough(Types.VAR_INT);
            if (pathType == STEPPED_POSITION_PATH) {
                final int steps = wrapper.passthrough(Types.VAR_INT);
                for (int i = 0; i < steps; i++) {
                    wrapper.passthrough(Types.DOUBLE); // X
                    wrapper.passthrough(Types.DOUBLE); // Y
                    wrapper.passthrough(Types.DOUBLE); // Z
                    wrapper.passthrough(Types.VAR_INT); // Ticks
                }
                wrapper.write(Types.BOOLEAN, false); // Start immediately; steps were always queued behind the running ones
            } else {
                wrapper.passthrough(Types.DOUBLE); // X
                wrapper.passthrough(Types.DOUBLE); // Y
                wrapper.passthrough(Types.DOUBLE); // Z
            }

            final float yRot = wrapper.passthrough(Types.FLOAT);
            wrapper.passthrough(Types.FLOAT); // X rot

            final TrackedEntity entity = tracker(wrapper.user()).entity(entityId);
            final EntityHeadRotation headRotation = entity != null ? entity.get(EntityHeadRotation.class) : null;
            wrapper.write(Types.FLOAT, headRotation != null ? headRotation.yHeadRot() : yRot);
        });

        protocol.registerClientbound(ClientboundPackets26_3.MOVE_ENTITY_POS, this::handleSteppedMovement);
        protocol.registerClientbound(ClientboundPackets26_3.MOVE_ENTITY_POS_ROT, this::handleSteppedMovement);

        // Keep track of what cancelling the use of an item needs
        protocol.appendClientbound(ClientboundPackets26_3.SET_HELD_SLOT, wrapper -> {
            final int slot = wrapper.passthrough(Types.VAR_INT);
            storables(wrapper).setSelectedSlot(slot);
        });
        protocol.appendServerbound(ServerboundPackets26_3.SET_CARRIED_ITEM, wrapper -> {
            final short slot = wrapper.passthrough(Types.SHORT);
            storables(wrapper).setSelectedSlot(slot);
        });
        protocol.appendServerbound(ServerboundPackets26_3.USE_ITEM, wrapper -> {
            final int hand = wrapper.passthrough(Types.VAR_INT);
            storables(wrapper).setUsingOffHand(hand == OFF_HAND);
        });

        protocol.registerServerbound(ServerboundPackets26_3.PLAYER_ACTION, wrapper -> {
            final int action = wrapper.read(Types.VAR_INT);
            if (action != CANCEL_USE_ITEM_ACTION) {
                wrapper.write(Types.VAR_INT, action > CANCEL_USE_ITEM_ACTION ? action - 1 : action);
                return;
            }

            // Sent when pausing the game. Releasing the item would fire bows and throw tridents, but older servers
            // also stop using an item in the main hand when the selected slot changes, so select another one and back
            final ProtocolStorables26_4 storables = storables(wrapper);
            if (storables.usingOffHand()) {
                // Nothing stops the use of an item in the off hand without side effects, it goes on until released
                wrapper.cancel();
                return;
            }

            final int slot = storables.selectedSlot();
            final PacketWrapper selectOther = wrapper.create(ServerboundPackets26_3.SET_CARRIED_ITEM);
            selectOther.write(Types.SHORT, (short) ((slot + 1) % HOTBAR_SLOTS));
            selectOther.sendToServer(Protocol26_3To26_4.class);

            wrapper.clearPacket();
            wrapper.setPacketType(ServerboundPackets26_3.SET_CARRIED_ITEM);
            wrapper.write(Types.SHORT, (short) slot);
        });
    }

    private ProtocolStorables26_4 storables(final PacketWrapper wrapper) {
        return wrapper.user().storables(protocol);
    }

    private void handleSpawnInfo(final PacketWrapper wrapper) {
        final int dimensionId = wrapper.passthrough(Types.VAR_INT);
        final String world = wrapper.passthrough(Types.STRING);
        trackWorldDataByKey1_20_5(wrapper.user(), dimensionId, world);

        // The client no longer resolves block biomes itself, which is what the hashed seed was for
        final long seed = wrapper.read(Types.LONG);
        final ProtocolStorables26_4 storables = wrapper.user().storables(protocol);
        storables.setBiomeZoomSeed(seed);
        storables.clearBiomeCells();

        final int gamemode = wrapper.passthrough(Types.VAR_INT);
        tracker(wrapper.user()).setInstaBuild(gamemode == GameMode.CREATIVE.id());

        wrapper.passthrough(Types.OPTIONAL_VAR_INT); // Previous gamemode
        wrapper.read(Types.BOOLEAN); // Debug world
    }

    private void handleSteppedMovement(final PacketWrapper wrapper) {
        wrapper.passthrough(Types.VAR_INT); // Entity ID
        final int properties = wrapper.passthrough(Types.VAR_INT);
        final int steps = properties >> 1;
        if (steps > 0) {
            wrapper.write(Types.BOOLEAN, false); // Start immediately; steps were always queued behind the running ones
        }
    }

    private void storeHeadRotation(final UserConnection connection, final int entityId, final byte yHeadRot) {
        final TrackedEntity entity = tracker(connection).entity(entityId);
        if (entity != null) {
            entity.put(new EntityHeadRotation(yHeadRot * 360F / 256F));
        }
    }

    @Override
    protected void registerRewrites() {
        final EntityDataTypes26_3 entityDataTypes = protocol.mappedTypes().entityDataTypes();
        dataTypeMapper().register();

        registerEntityDataTypeHandler(
            entityDataTypes.itemType,
            entityDataTypes.blockStateType,
            entityDataTypes.optionalBlockStateType,
            entityDataTypes.particleType,
            entityDataTypes.particlesType,
            entityDataTypes.componentType,
            entityDataTypes.optionalComponentType
        );

        // Zombies have a new field, moving the data of the only zombie with its own fields behind it
        filter().type(EntityTypes26_4.ZOMBIE_VILLAGER).handler((event, data) -> {
            if (data.id() >= ZOMBIE_FROSTBITE_CONVERSION_INDEX) {
                data.setId(data.id() + 1);
            }
        });
    }

    @Override
    public EntityType typeFromId(final int type) {
        return EntityTypes26_4.getTypeFromId(type);
    }
}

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

import com.viaversion.viaversion.api.connection.ProtocolInfo;
import com.viaversion.viaversion.api.connection.UserConnection;
import com.viaversion.viaversion.api.data.entity.EntityTracker;
import com.viaversion.viaversion.api.minecraft.BlockPosition;
import com.viaversion.viaversion.api.minecraft.ChunkPosition;
import com.viaversion.viaversion.api.minecraft.Holder;
import com.viaversion.viaversion.api.minecraft.chunks.Chunk;
import com.viaversion.viaversion.api.minecraft.chunks.ChunkSection;
import com.viaversion.viaversion.api.minecraft.chunks.DataPalette;
import com.viaversion.viaversion.api.minecraft.chunks.PaletteType;
import com.viaversion.viaversion.api.protocol.packet.PacketWrapper;
import com.viaversion.viaversion.api.protocol.packet.State;
import com.viaversion.viaversion.api.type.Type;
import com.viaversion.viaversion.api.type.Types;
import com.viaversion.viaversion.api.type.types.chunk.ChunkBiomesType1_21_5;
import com.viaversion.viaversion.api.type.types.chunk.ChunkBiomesType26_4;
import com.viaversion.viaversion.api.type.types.chunk.ChunkType26_1;
import com.viaversion.viaversion.api.type.types.chunk.ChunkType26_4;
import com.viaversion.viaversion.protocols.v26_2to26_3.packet.ClientboundPacket26_3;
import com.viaversion.viaversion.protocols.v26_2to26_3.packet.ClientboundPackets26_3;
import com.viaversion.viaversion.protocols.v26_3to26_4.Protocol26_3To26_4;
import com.viaversion.viaversion.protocols.v26_3to26_4.data.BlockBiomes26_4;
import com.viaversion.viaversion.protocols.v26_3to26_4.packet.ClientboundPackets26_4;
import com.viaversion.viaversion.protocols.v26_3to26_4.storage.ProtocolStorables26_4;
import com.viaversion.viaversion.rewriter.block.BlockRewriter1_21_5;
import com.viaversion.viaversion.util.MathUtil;
import io.netty.channel.Channel;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;

/**
 * Biomes are stored for every block instead of in cells of 4x4x4 blocks. Which cell a block takes its biome from was
 * resolved by the client before, including cells of neighbouring chunks, so the cells of loaded chunks are kept around.
 */
public final class BlockPacketRewriter26_4 extends BlockRewriter1_21_5<ClientboundPacket26_3> {

    private static final int SOUND_DISPENSER_PROJECTILE_LAUNCH = 1002;
    private static final int SOUND_FIREWORK_SHOOT = 1004;
    private static final int SOUND_EXTINGUISH_FIRE = 1009;
    private static final int SOUND_WIND_CHARGE_SHOOT = 1051;
    private static final int BLOCKS_SOURCE = 4;
    private static final int NEUTRAL_SOURCE = 6;
    private static final int PARTICLES_DESTROY_BLOCK = 2001;
    private static final int PARTICLES_SILENT_DESTROY_BLOCK = 2014;
    private static final int PARTICLES_AND_SOUND_BRUSH_BLOCK_COMPLETE = 3008;
    private final Protocol26_3To26_4 protocol;

    public BlockPacketRewriter26_4(final Protocol26_3To26_4 protocol) {
        super(protocol, ChunkType26_1::new, ChunkType26_4::new);
        this.protocol = protocol;
    }

    public void registerLevelEvent() {
        // The shared handler only remaps the block state of the block break event
        protocol.registerClientbound(ClientboundPackets26_3.LEVEL_EVENT, ClientboundPackets26_4.LEVEL_EVENT, wrapper -> {
            final int event = wrapper.passthrough(Types.INT);
            final BlockPosition position = wrapper.passthrough(Types.BLOCK_POSITION1_14);
            final int data = wrapper.read(Types.INT);
            wrapper.write(Types.INT, isBlockStateEvent(event) ? protocol.getMappingData().getNewBlockStateId(data) : data);

            // Some sounds are no longer level events, play them the way older clients did
            final ThreadLocalRandom random = ThreadLocalRandom.current();
            final String sound;
            final int source;
            final float volume;
            final float pitch;
            switch (event) {
                case SOUND_DISPENSER_PROJECTILE_LAUNCH -> {
                    sound = "block.dispenser.launch";
                    source = BLOCKS_SOURCE;
                    volume = 1F;
                    pitch = 1.2F;
                }
                case SOUND_FIREWORK_SHOOT -> {
                    sound = "entity.firework_rocket.shoot";
                    source = NEUTRAL_SOURCE;
                    volume = 1F;
                    pitch = 1.2F;
                }
                case SOUND_EXTINGUISH_FIRE -> {
                    if (data != 1) {
                        return;
                    }
                    // Only the plain fire extinguish sound is left
                    sound = "entity.generic.extinguish_fire";
                    source = BLOCKS_SOURCE;
                    volume = 0.7F;
                    pitch = 1.6F + (random.nextFloat() - random.nextFloat()) * 0.4F;
                }
                case SOUND_WIND_CHARGE_SHOOT -> {
                    sound = "entity.wind_charge.throw";
                    source = BLOCKS_SOURCE;
                    volume = 0.5F;
                    pitch = 0.4F / (random.nextFloat() * 0.4F + 0.8F);
                }
                default -> {
                    return;
                }
            }

            final int soundId = protocol.getMappingData().getFullSoundMappings().mappedId(sound);
            wrapper.clearPacket();
            if (soundId == -1) {
                wrapper.cancel();
                return;
            }

            wrapper.setPacketType(ClientboundPackets26_4.SOUND);
            wrapper.write(Types.SOUND_EVENT, Holder.of(soundId));
            wrapper.write(Types.VAR_INT, source);
            // Centre of the block, in eighths of a block
            wrapper.write(Types.INT, position.x() * 8 + 4);
            wrapper.write(Types.INT, position.y() * 8 + 4);
            wrapper.write(Types.INT, position.z() * 8 + 4);
            wrapper.write(Types.FLOAT, volume);
            wrapper.write(Types.FLOAT, pitch);
            wrapper.write(Types.LONG, random.nextLong()); // Seed
        }, true);
    }

    /**
     * Returns whether the data of a level event is a block state id.
     *
     * @param event level event id
     * @return whether the data of the event is a block state id
     */
    public static boolean isBlockStateEvent(final int event) {
        return event == PARTICLES_DESTROY_BLOCK || event == PARTICLES_SILENT_DESTROY_BLOCK || event == PARTICLES_AND_SOUND_BRUSH_BLOCK_COMPLETE;
    }

    public void registerBiomePackets() {
        protocol.registerClientbound(ClientboundPackets26_3.CHUNKS_BIOMES, wrapper -> {
            final EntityTracker tracker = protocol.getEntityRewriter().tracker(wrapper.user());
            final ProtocolStorables26_4 storables = wrapper.user().storables(protocol);
            final Type<DataPalette[]> biomesType = new ChunkBiomesType1_21_5(tracker.currentWorldSectionHeight(), MathUtil.ceilLog2(tracker.biomesSent()));

            final Set<ChunkPosition> changedChunks = new LinkedHashSet<>();
            final List<ChunkPosition> changedNeighbours = new ArrayList<>();
            final int size = wrapper.read(Types.VAR_INT);
            for (int i = 0; i < size; i++) {
                final ChunkPosition position = wrapper.read(Types.CHUNK_POSITION);
                final DataPalette[] cells = wrapper.read(biomesType);
                final DataPalette[] oldCells = storables.biomeCells(position.chunkX(), position.chunkZ());
                if (oldCells == null) {
                    // Not loaded, the client ignores it as well
                    continue;
                }

                storables.setBiomeCells(position.chunkX(), position.chunkZ(), cells);
                changedChunks.add(position);

                // Blocks along the border of the neighbours change with them, if the cells they read changed
                for (int offsetZ = -1; offsetZ <= 1; offsetZ++) {
                    for (int offsetX = -1; offsetX <= 1; offsetX++) {
                        if ((offsetX != 0 || offsetZ != 0)
                            && storables.biomeCells(position.chunkX() + offsetX, position.chunkZ() + offsetZ) != null
                            && BlockBiomes26_4.bordersChanged(oldCells, cells, offsetX, offsetZ)) {
                            changedNeighbours.add(new ChunkPosition(position.chunkX() + offsetX, position.chunkZ() + offsetZ));
                        }
                    }
                }
            }

            changedNeighbours.removeAll(changedChunks);
            resendBlockBiomes(wrapper.user(), changedNeighbours);
            if (changedChunks.isEmpty()) {
                wrapper.cancel();
                return;
            }
            writeBlockBiomes(wrapper, new ArrayList<>(changedChunks));
        });

        protocol.registerClientbound(ClientboundPackets26_3.FORGET_LEVEL_CHUNK, wrapper -> {
            final ChunkPosition position = wrapper.passthrough(Types.CHUNK_POSITION);
            final ProtocolStorables26_4 storables = wrapper.user().storables(protocol);
            storables.removeBiomeCells(position.chunkX(), position.chunkZ());
        });
    }

    @Override
    public Chunk handleChunk1_18(final PacketWrapper wrapper) {
        final Chunk chunk = super.handleChunk1_18(wrapper);
        final UserConnection connection = wrapper.user();
        final ProtocolStorables26_4 storables = connection.storables(protocol);

        final ChunkSection[] sections = chunk.getSections();
        final DataPalette[] cells = new DataPalette[sections.length];
        for (int i = 0; i < sections.length; i++) {
            cells[i] = sections[i].palette(PaletteType.BIOMES);
        }
        storables.setBiomeCells(chunk.getX(), chunk.getZ(), cells);

        final DataPalette[] blockBiomes = toBlockBiomes(connection, chunk.getX(), chunk.getZ());
        for (int i = 0; i < sections.length; i++) {
            sections[i].addPalette(PaletteType.BIOMES, blockBiomes[i]);
        }

        // Loaded neighbours had to do without the cells of this chunk so far
        storables.removePendingBiomeChunk(chunk.getX(), chunk.getZ());
        List<ChunkPosition> changedNeighbours = null;
        for (int offsetZ = -1; offsetZ <= 1; offsetZ++) {
            for (int offsetX = -1; offsetX <= 1; offsetX++) {
                if (offsetX == 0 && offsetZ == 0) {
                    continue;
                }

                final DataPalette[] neighbourCells = storables.biomeCells(chunk.getX() + offsetX, chunk.getZ() + offsetZ);
                if (neighbourCells != null && BlockBiomes26_4.affectsBlockBiomes(neighbourCells, cells, -offsetX, -offsetZ)) {
                    if (changedNeighbours == null) {
                        changedNeighbours = new ArrayList<>();
                    }
                    changedNeighbours.add(new ChunkPosition(chunk.getX() + offsetX, chunk.getZ() + offsetZ));
                }
            }
        }

        if (changedNeighbours != null) {
            resendBlockBiomes(connection, changedNeighbours);
        }
        return chunk;
    }

    /**
     * Sends the block biomes of loaded chunks again after the packets already queued for the connection.
     * A chunk changed again before that is only sent once, so a burst of chunks or biome changes resolves every neighbour once
     * instead of once per change. They are resolved when sent, from the cells known by then.
     */
    private void resendBlockBiomes(final UserConnection connection, final List<ChunkPosition> chunks) {
        if (chunks.isEmpty()) {
            return;
        }

        final Channel channel = connection.getChannel();
        if (channel == null) {
            final PacketWrapper biomesPacket = PacketWrapper.create(ClientboundPackets26_4.CHUNKS_BIOMES, connection);
            writeBlockBiomes(biomesPacket, chunks);
            biomesPacket.scheduleSend(Protocol26_3To26_4.class);
            return;
        }

        final ProtocolStorables26_4 storables = connection.storables(protocol);
        boolean schedule = false;
        for (final ChunkPosition position : chunks) {
            schedule |= storables.addPendingBiomeChunk(position.chunkX(), position.chunkZ());
        }
        if (schedule) {
            channel.eventLoop().execute(() -> sendPendingBlockBiomes(connection));
        }
    }

    private void sendPendingBlockBiomes(final UserConnection connection) {
        final ProtocolInfo info = connection.getProtocolInfo();
        if (!info.getPipeline().contains(Protocol26_3To26_4.class)) {
            return;
        }

        final ProtocolStorables26_4 storables = connection.storables(protocol);
        final long[] keys = storables.takePendingBiomeChunks();
        if (info.getServerState() != State.PLAY || !connection.getChannel().isActive()) {
            return;
        }

        final List<ChunkPosition> chunks = new ArrayList<>(keys.length);
        for (final long key : keys) {
            final int chunkX = (int) key;
            final int chunkZ = (int) (key >>> 32);
            // Unloaded or loaded again in the meantime, the client has the latest biomes already
            if (storables.biomeCells(chunkX, chunkZ) != null) {
                chunks.add(new ChunkPosition(chunkX, chunkZ));
            }
        }
        if (chunks.isEmpty()) {
            return;
        }

        try {
            final PacketWrapper biomesPacket = PacketWrapper.create(ClientboundPackets26_4.CHUNKS_BIOMES, connection);
            writeBlockBiomes(biomesPacket, chunks);
            biomesPacket.send(Protocol26_3To26_4.class);
        } catch (final Exception e) {
            protocol.getLogger().log(Level.WARNING, "Failed to send the biomes of neighbouring chunks", e);
        }
    }

    private void writeBlockBiomes(final PacketWrapper wrapper, final List<ChunkPosition> chunks) {
        final EntityTracker tracker = protocol.getEntityRewriter().tracker(wrapper.user());
        final ProtocolStorables26_4 storables = wrapper.user().storables(protocol);
        final Type<DataPalette[]> biomesType = new ChunkBiomesType26_4(tracker.currentWorldSectionHeight(), MathUtil.ceilLog2(tracker.biomesSent()));
        wrapper.write(Types.VAR_INT, chunks.size());
        for (final ChunkPosition position : chunks) {
            storables.removePendingBiomeChunk(position.chunkX(), position.chunkZ());
            wrapper.write(Types.CHUNK_POSITION, position);
            wrapper.write(biomesType, toBlockBiomes(wrapper.user(), position.chunkX(), position.chunkZ()));
        }
    }

    private DataPalette[] toBlockBiomes(final UserConnection connection, final int chunkX, final int chunkZ) {
        final EntityTracker tracker = protocol.getEntityRewriter().tracker(connection);
        final ProtocolStorables26_4 storables = connection.storables(protocol);
        final DataPalette[][] chunks = new DataPalette[9][];
        for (int offsetZ = -1; offsetZ <= 1; offsetZ++) {
            for (int offsetX = -1; offsetX <= 1; offsetX++) {
                chunks[(offsetZ + 1) * 3 + offsetX + 1] = storables.biomeCells(chunkX + offsetX, chunkZ + offsetZ);
            }
        }
        return BlockBiomes26_4.toBlockBiomes(chunks, chunkX, chunkZ, tracker.currentMinY() >> 4, storables.biomeZoomSeed());
    }
}

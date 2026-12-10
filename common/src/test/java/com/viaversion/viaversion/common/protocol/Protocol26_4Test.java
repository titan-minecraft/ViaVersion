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
package com.viaversion.viaversion.common.protocol;

import com.viaversion.nbt.tag.CompoundTag;
import com.viaversion.nbt.tag.ListTag;
import com.viaversion.nbt.tag.StringTag;
import com.viaversion.viaversion.api.Via;
import com.viaversion.viaversion.api.minecraft.RegistryEntry;
import com.viaversion.viaversion.api.data.FullMappings;
import com.viaversion.viaversion.protocols.v26_3to26_4.rewriter.BlockItemPacketRewriter26_4;
import com.viaversion.viaversion.protocols.v26_3to26_4.rewriter.CommandRewriter26_4;
import com.viaversion.viaversion.api.minecraft.BlockPosition;
import com.viaversion.viaversion.api.data.entity.EntityTracker;
import com.viaversion.viaversion.api.minecraft.ChunkPosition;
import com.viaversion.viaversion.api.minecraft.chunks.ChunkSection;
import com.viaversion.viaversion.api.minecraft.chunks.DataPalette;
import com.viaversion.viaversion.api.minecraft.chunks.DataPaletteImpl;
import com.viaversion.viaversion.api.type.types.chunk.ChunkBiomesType1_21_5;
import com.viaversion.viaversion.api.type.types.chunk.ChunkBiomesType26_4;
import com.viaversion.viaversion.protocols.v26_3to26_4.storage.ProtocolStorables26_4;
import com.viaversion.viaversion.api.data.ParticleMappings;
import com.viaversion.viaversion.api.minecraft.Holder;
import com.viaversion.viaversion.api.minecraft.Particle;
import com.viaversion.viaversion.api.minecraft.item.Item;
import com.viaversion.viaversion.api.minecraft.SoundEvent;
import com.viaversion.viaversion.api.protocol.packet.Direction;
import com.viaversion.viaversion.api.protocol.packet.PacketType;
import com.viaversion.viaversion.api.protocol.packet.State;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import com.viaversion.viaversion.api.type.Types;
import com.viaversion.viaversion.common.PlatformTestBase;
import com.viaversion.viaversion.connection.UserConnectionImpl;
import com.viaversion.viaversion.exception.CancelException;
import com.viaversion.viaversion.protocol.ProtocolPipelineImpl;
import com.viaversion.viaversion.protocol.packet.PacketWrapperImpl;
import com.viaversion.viaversion.protocols.v26_2to26_3.packet.ClientboundPackets26_3;
import com.viaversion.viaversion.protocols.v26_2to26_3.packet.ServerboundPackets26_3;
import com.viaversion.viaversion.protocols.v26_3to26_4.Protocol26_3To26_4;
import com.viaversion.viaversion.protocols.v26_3to26_4.packet.ClientboundPackets26_4;
import com.viaversion.viaversion.util.Key;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import com.viaversion.nbt.tag.Tag;
import com.viaversion.viaversion.api.protocol.ProtocolPathEntry;
import com.viaversion.viaversion.protocols.v1_20_3to1_20_5.data.Enchantments1_20_5;
import com.viaversion.viaversion.protocols.v1_20_5to1_21.Protocol1_20_5To1_21;
import com.viaversion.viaversion.rewriter.RegistryDataRewriter;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * Runs packets through the 26.3 to 26.4 protocol and checks what comes out.
 */
class Protocol26_4Test extends PlatformTestBase {

    private static final BlockPosition POSITION = new BlockPosition(10, 64, -5);

    @Test
    void testLevelEventBlockStates() {
        final Protocol26_3To26_4 protocol = protocol();
        final int blockState = changedBlockState();
        final int mappedBlockState = protocol.getMappingData().getNewBlockStateId(blockState);
        for (final int event : new int[]{2001, 2014, 3008}) {
            final ByteBuf out = transform(connection(), Direction.CLIENTBOUND, ClientboundPackets26_3.LEVEL_EVENT, levelEvent(event, blockState));
            Assertions.assertNotNull(out);
            Assertions.assertEquals(ClientboundPackets26_4.LEVEL_EVENT.getId(), Types.VAR_INT.readPrimitive(out));
            Assertions.assertEquals(event, out.readInt());
            Assertions.assertEquals(POSITION, Types.BLOCK_POSITION1_14.read(out));
            Assertions.assertEquals(mappedBlockState, out.readInt(), "block state of level event " + event);
            Assertions.assertFalse(out.readBoolean());
        }

        // Other data is left alone
        final ByteBuf out = transform(connection(), Direction.CLIENTBOUND, ClientboundPackets26_3.LEVEL_EVENT, levelEvent(2000, blockState));
        Assertions.assertNotNull(out);
        Types.VAR_INT.readPrimitive(out);
        out.readInt();
        Types.BLOCK_POSITION1_14.read(out);
        Assertions.assertEquals(blockState, out.readInt());
    }

    @Test
    void testRemovedLevelEventsBecomeSounds() {
        assertLevelEventSound(1002, 0, "block.dispenser.launch", 4, 1F, 1.2F, 1.2F);
        assertLevelEventSound(1004, 0, "entity.firework_rocket.shoot", 6, 1F, 1.2F, 1.2F);
        assertLevelEventSound(1009, 1, "entity.generic.extinguish_fire", 4, 0.7F, 1.2F, 2F);
        assertLevelEventSound(1051, 0, "entity.wind_charge.throw", 4, 0.5F, 0.4F / 1.2F, 0.4F / 0.8F);

        // Still a level event
        final ByteBuf out = transform(connection(), Direction.CLIENTBOUND, ClientboundPackets26_3.LEVEL_EVENT, levelEvent(1009, 0));
        Assertions.assertNotNull(out);
        Assertions.assertEquals(ClientboundPackets26_4.LEVEL_EVENT.getId(), Types.VAR_INT.readPrimitive(out));
        Assertions.assertEquals(1009, out.readInt());
    }

    private static void assertLevelEventSound(final int event, final int data, final String sound, final int source, final float volume, final float minPitch, final float maxPitch) {
        final ByteBuf out = transform(connection(), Direction.CLIENTBOUND, ClientboundPackets26_3.LEVEL_EVENT, levelEvent(event, data));
        Assertions.assertNotNull(out);
        Assertions.assertEquals(ClientboundPackets26_4.SOUND.getId(), Types.VAR_INT.readPrimitive(out), "packet of level event " + event);
        final Holder<SoundEvent> holder = Types.SOUND_EVENT.read(out);
        Assertions.assertTrue(holder.hasId());
        Assertions.assertEquals(sound, Key.stripMinecraftNamespace(protocol().getMappingData().getFullSoundMappings().mappedIdentifier(holder.id())));
        Assertions.assertEquals(source, Types.VAR_INT.readPrimitive(out));
        Assertions.assertEquals(POSITION.x() * 8 + 4, out.readInt());
        Assertions.assertEquals(POSITION.y() * 8 + 4, out.readInt());
        Assertions.assertEquals(POSITION.z() * 8 + 4, out.readInt());
        Assertions.assertEquals(volume, out.readFloat());
        final float pitch = out.readFloat();
        Assertions.assertTrue(pitch >= minPitch && pitch <= maxPitch, "pitch " + pitch);
        out.readLong(); // Seed
        Assertions.assertEquals(0, out.readableBytes());
    }

    @Test
    void testBiomeUpdatesResendChangedNeighboursOnce() {
        final TestConnection connection = connection();
        final EntityTracker tracker = protocol().getEntityRewriter().tracker(connection);
        tracker.setCurrentWorldSectionHeight(2);
        tracker.setCurrentMinY(0);
        tracker.setBiomesSent(8);
        final ProtocolStorables26_4 storables = connection.storables(protocol());
        for (int chunkZ = -1; chunkZ <= 1; chunkZ++) {
            for (int chunkX = -1; chunkX <= 1; chunkX++) {
                storables.setBiomeCells(chunkX, chunkZ, new DataPalette[]{biomeCells(-1, 0), biomeCells(-1, 0)});
            }
        }
        final EmbeddedChannel channel = (EmbeddedChannel) connection.getChannel();

        // A cell no neighbour reads only changes the chunk itself
        Assertions.assertEquals(List.of(new ChunkPosition(0, 0)), biomeChunks(transform(connection, Direction.CLIENTBOUND, ClientboundPackets26_3.CHUNKS_BIOMES, chunksBiomes(1 << 4 | 1 << 2 | 1, 2))));
        channel.runPendingTasks();
        Assertions.assertTrue(connection.sentToClient.isEmpty());

        // Cells along the border change the neighbours reading them, sent once after the packets queued so far
        Assertions.assertEquals(List.of(new ChunkPosition(0, 0)), biomeChunks(transform(connection, Direction.CLIENTBOUND, ClientboundPackets26_3.CHUNKS_BIOMES, chunksBiomes(3 << 2 | 3, 2))));
        Assertions.assertEquals(List.of(new ChunkPosition(0, 0)), biomeChunks(transform(connection, Direction.CLIENTBOUND, ClientboundPackets26_3.CHUNKS_BIOMES, chunksBiomes(3, 3))));
        Assertions.assertTrue(connection.sentToClient.isEmpty());
        Assertions.assertNotNull(transform(connection, Direction.CLIENTBOUND, ClientboundPackets26_3.FORGET_LEVEL_CHUNK, buf -> Types.CHUNK_POSITION.write(buf, new ChunkPosition(1, 1))));
        channel.runPendingTasks();
        Assertions.assertEquals(1, connection.sentToClient.size());
        Assertions.assertEquals(List.of(new ChunkPosition(1, 0), new ChunkPosition(0, 1), new ChunkPosition(0, -1), new ChunkPosition(1, -1)),
            biomeChunks(connection.sentToClient.get(0)));
    }

    private static Consumer<ByteBuf> chunksBiomes(final int cell, final int biome) {
        return buf -> {
            Types.VAR_INT.writePrimitive(buf, 1);
            Types.CHUNK_POSITION.write(buf, new ChunkPosition(0, 0));
            new ChunkBiomesType1_21_5(2, 3).write(buf, new DataPalette[]{biomeCells(cell, biome), biomeCells(-1, 0)});
        };
    }

    private static DataPalette biomeCells(final int cell, final int biome) {
        final DataPaletteImpl cells = new DataPaletteImpl(ChunkSection.BIOME_SIZE);
        for (int i = 0; i < ChunkSection.BIOME_SIZE; i++) {
            cells.setIdAt(i, i == cell ? biome : 1);
        }
        return cells;
    }

    private static List<ChunkPosition> biomeChunks(final ByteBuf packet) {
        Assertions.assertNotNull(packet);
        Assertions.assertEquals(ClientboundPackets26_4.CHUNKS_BIOMES.getId(), Types.VAR_INT.readPrimitive(packet));
        final List<ChunkPosition> chunks = new ArrayList<>();
        final int size = Types.VAR_INT.readPrimitive(packet);
        for (int i = 0; i < size; i++) {
            chunks.add(Types.CHUNK_POSITION.read(packet));
            new ChunkBiomesType26_4(2, 3).read(packet);
        }
        Assertions.assertEquals(0, packet.readableBytes());
        return chunks;
    }

    @Test
    void testCancelUseItemInMainHand() {
        final TestConnection connection = connection();
        Assertions.assertNotNull(transform(connection, Direction.CLIENTBOUND, ClientboundPackets26_3.SET_HELD_SLOT, buf -> Types.VAR_INT.writePrimitive(buf, 8)));
        Assertions.assertNotNull(transform(connection, Direction.SERVERBOUND, ServerboundPackets26_3.USE_ITEM, useItem(0)));

        final ByteBuf out = transform(connection, Direction.SERVERBOUND, ServerboundPackets26_3.PLAYER_ACTION, playerAction(7));
        Assertions.assertNotNull(out);

        // Another slot, then back to the selected one
        Assertions.assertEquals(1, connection.sentToServer.size());
        final ByteBuf selectOther = connection.sentToServer.get(0);
        Assertions.assertEquals(ServerboundPackets26_3.SET_CARRIED_ITEM.getId(), Types.VAR_INT.readPrimitive(selectOther));
        Assertions.assertEquals(0, selectOther.readShort());
        Assertions.assertEquals(0, selectOther.readableBytes());

        Assertions.assertEquals(ServerboundPackets26_3.SET_CARRIED_ITEM.getId(), Types.VAR_INT.readPrimitive(out));
        Assertions.assertEquals(8, out.readShort());
        Assertions.assertEquals(0, out.readableBytes());

        // The slot the client selects itself counts as well
        Assertions.assertNotNull(transform(connection, Direction.SERVERBOUND, ServerboundPackets26_3.SET_CARRIED_ITEM, buf -> buf.writeShort(3)));
        final ByteBuf second = transform(connection, Direction.SERVERBOUND, ServerboundPackets26_3.PLAYER_ACTION, playerAction(7));
        Assertions.assertNotNull(second);
        Types.VAR_INT.readPrimitive(second);
        Assertions.assertEquals(3, second.readShort());
        Assertions.assertEquals(4, connection.sentToServer.get(1).skipBytes(1).readShort());
    }

    @Test
    void testCancelUseItemInOffHand() {
        final TestConnection connection = connection();
        Assertions.assertNotNull(transform(connection, Direction.SERVERBOUND, ServerboundPackets26_3.USE_ITEM, useItem(1)));
        Assertions.assertNull(transform(connection, Direction.SERVERBOUND, ServerboundPackets26_3.PLAYER_ACTION, playerAction(7)));
        Assertions.assertTrue(connection.sentToServer.isEmpty());
    }

    @Test
    void testOtherPlayerActions() {
        // Release stays release, the actions after the new one move down by one
        for (final int[] action : new int[][]{{0, 0}, {6, 6}, {8, 7}}) {
            final ByteBuf out = transform(connection(), Direction.SERVERBOUND, ServerboundPackets26_3.PLAYER_ACTION, playerAction(action[0]));
            Assertions.assertNotNull(out);
            Assertions.assertEquals(ServerboundPackets26_3.PLAYER_ACTION.getId(), Types.VAR_INT.readPrimitive(out));
            Assertions.assertEquals(action[1], Types.VAR_INT.readPrimitive(out));
            Assertions.assertEquals(0L, out.readLong());
            Assertions.assertEquals(0, out.readByte());
            Assertions.assertEquals(5, Types.VAR_INT.readPrimitive(out));
        }
    }

    @Test
    void testEmptySoundInRegistries() {
        final TestConnection connection = connection();
        final CompoundTag cowSounds = new CompoundTag();
        cowSounds.putString("ambient_sound", "minecraft:intentionally_empty");
        cowSounds.putString("hurt_sound", "minecraft:entity.cow.hurt");
        final CompoundTag inlineSound = new CompoundTag();
        inlineSound.putString("sound_id", "minecraft:intentionally_empty");
        cowSounds.put("death_sound", inlineSound);
        protocol().getRegistryDataRewriter().handle(connection, "minecraft:cow_sound_variant", new RegistryEntry[]{new RegistryEntry("minecraft:test", cowSounds)});
        Assertions.assertFalse(cowSounds.contains("ambient_sound"), "optional sound is left out");
        Assertions.assertFalse(cowSounds.contains("death_sound"), "optional inline sound is left out");
        Assertions.assertEquals("minecraft:entity.cow.hurt", cowSounds.getString("hurt_sound"));

        // Required sounds become inline sound events
        final CompoundTag song = new CompoundTag();
        song.putString("sound_event", "minecraft:intentionally_empty");
        song.putFloat("length_in_seconds", 10F);
        protocol().getRegistryDataRewriter().handle(connection, "jukebox_song", new RegistryEntry[]{new RegistryEntry("minecraft:test", song)});
        Assertions.assertEquals("minecraft:intentionally_empty", song.getCompoundTag("sound_event").getString("sound_id"));

        // Lists of references, such as of enchantment sound effects
        final CompoundTag effect = new CompoundTag();
        final ListTag<StringTag> sounds = new ListTag<>(StringTag.class);
        sounds.add(new StringTag("minecraft:block.note_block.harp"));
        sounds.add(new StringTag("minecraft:intentionally_empty"));
        effect.put("sound", sounds);
        BlockItemPacketRewriter26_4.replaceEmptySounds(effect, false);
        final ListTag<CompoundTag> inlineSounds = effect.getListTag("sound", CompoundTag.class);
        Assertions.assertNotNull(inlineSounds);
        Assertions.assertEquals("minecraft:block.note_block.harp", inlineSounds.get(0).getString("sound_id"));
        Assertions.assertEquals("minecraft:intentionally_empty", inlineSounds.get(1).getString("sound_id"));
    }

    @Test
    void testMatchBlockEnchantmentTerm() {
        // The channeling hit_block requirements the way 26.3 sends them
        final CompoundTag matchBlock = new CompoundTag();
        matchBlock.putString("type", "minecraft:match_block");
        matchBlock.putString("blocks", "minecraft:lightning_rod");
        final CompoundTag weather = new CompoundTag();
        weather.putString("type", "minecraft:weather_check");
        weather.putBoolean("thundering", true);
        final ListTag<CompoundTag> terms = new ListTag<>(CompoundTag.class);
        terms.add(weather);
        terms.add(matchBlock);
        final CompoundTag requirements = new CompoundTag();
        requirements.putString("type", "minecraft:all_of");
        requirements.put("terms", terms);
        final CompoundTag hitBlock = new CompoundTag();
        hitBlock.put("requirements", requirements);
        final ListTag<CompoundTag> hitBlockEffects = new ListTag<>(CompoundTag.class);
        hitBlockEffects.add(hitBlock);
        final CompoundTag effects = new CompoundTag();
        effects.put("minecraft:hit_block", hitBlockEffects);
        final CompoundTag channeling = new CompoundTag();
        channeling.put("effects", effects);

        protocol().getRegistryDataRewriter().handle(connection(), "minecraft:enchantment", new RegistryEntry[]{new RegistryEntry("minecraft:channeling", channeling)});
        Assertions.assertEquals("minecraft:match_block", matchBlock.getString("type"));
        Assertions.assertEquals("minecraft:lightning_rod", matchBlock.getString("blocks"));
        Assertions.assertFalse(matchBlock.contains("effects"), "a condition, not an effect");
    }

    @Test
    void testFlowingFluidsInEnchantments() {
        // A frost_walker like replace_disk predicate and a location_check requirement naming flowing fluids
        final CompoundTag matchingFluids = new CompoundTag();
        matchingFluids.putString("type", "minecraft:matching_fluids");
        matchingFluids.putString("fluids", "minecraft:flowing_water");
        final CompoundTag replaceDisk = new CompoundTag();
        replaceDisk.putString("type", "minecraft:replace_disk");
        replaceDisk.put("predicate", matchingFluids);
        final CompoundTag frostedIce = new CompoundTag();
        frostedIce.putString("id", "minecraft:frosted_ice");
        replaceDisk.put("block_state", frostedIce);
        final ListTag<StringTag> fluidList = new ListTag<>(StringTag.class);
        fluidList.add(new StringTag("minecraft:lava"));
        fluidList.add(new StringTag("flowing_lava"));
        fluidList.add(new StringTag("minecraft:flowing_water"));
        final CompoundTag fluidPredicate = new CompoundTag();
        fluidPredicate.put("fluids", fluidList);
        final CompoundTag tagPredicate = new CompoundTag();
        tagPredicate.putString("fluids", "#minecraft:water");
        final CompoundTag location = new CompoundTag();
        location.put("fluid", fluidPredicate);
        final CompoundTag locationCheck = new CompoundTag();
        locationCheck.putString("type", "minecraft:location_check");
        locationCheck.put("predicate", location);
        final CompoundTag tick = new CompoundTag();
        tick.put("effect", replaceDisk);
        tick.put("requirements", locationCheck);
        final ListTag<CompoundTag> tickEffects = new ListTag<>(CompoundTag.class);
        tickEffects.add(tick);
        final CompoundTag effects = new CompoundTag();
        effects.put("minecraft:location_changed", tickEffects);
        effects.put("custom", tagPredicate);
        final CompoundTag enchantment = new CompoundTag();
        enchantment.put("effects", effects);

        protocol().getRegistryDataRewriter().handle(connection(), "minecraft:enchantment", new RegistryEntry[]{new RegistryEntry("minecraft:test", enchantment)});
        Assertions.assertEquals("minecraft:water", matchingFluids.getString("fluids"));
        final ListTag<StringTag> mappedList = fluidPredicate.getListTag("fluids", StringTag.class);
        Assertions.assertNotNull(mappedList);
        Assertions.assertEquals(2, mappedList.size(), "still and flowing lava become one entry");
        Assertions.assertEquals("minecraft:lava", mappedList.get(0).getValue());
        Assertions.assertEquals("minecraft:water", mappedList.get(1).getValue());
        Assertions.assertEquals("#minecraft:water", tagPredicate.getString("fluids"));
    }

    @Test
    void testBundledEnchantmentConditions() {
        // Older servers get the 1.21 enchantments from Via, rewritten by every protocol up to 26.4
        final List<ProtocolPathEntry> path = new ArrayList<>(Via.getManager().getProtocolManager().getProtocolPath(ProtocolVersion.v26_4, ProtocolVersion.v1_21));
        path.sort((a, b) -> a.outputProtocolVersion().newerThan(b.outputProtocolVersion()) ? 1 : -1);
        final TestConnection connection = new TestConnection();
        connection.getProtocolInfo().setProtocolVersion(ProtocolVersion.v26_4);
        connection.getProtocolInfo().setServerProtocolVersion(ProtocolVersion.v1_21);
        final ProtocolPipelineImpl pipeline = new ProtocolPipelineImpl(connection);
        for (final ProtocolPathEntry entry : path) {
            pipeline.add(entry.protocol());
        }

        final RegistryEntry[] entries = new RegistryEntry[Enchantments1_20_5.ENCHANTMENTS.size()];
        for (int i = 0; i < entries.length; i++) {
            entries[i] = new RegistryEntry(Enchantments1_20_5.idToKey(i), Protocol1_20_5To1_21.MAPPINGS.enchantment(i));
        }
        RegistryEntry[] rewritten = entries;
        for (final ProtocolPathEntry entry : path) {
            if (entry.protocol().getRegistryDataRewriter() instanceof final RegistryDataRewriter rewriter) {
                rewritten = rewriter.handle(connection, "minecraft:enchantment", rewritten);
            }
        }

        for (final RegistryEntry entry : rewritten) {
            assertConditions(entry.key(), entry.tag(), false);
        }
        final CompoundTag channeling = (CompoundTag) Arrays.stream(rewritten).filter(entry -> Key.equals(entry.key(), "channeling")).findFirst().orElseThrow().tag();
        final CompoundTag hitBlock = channeling.getCompoundTag("effects").getListTag("minecraft:hit_block", CompoundTag.class).get(0);
        final ListTag<CompoundTag> terms = hitBlock.getCompoundTag("requirements").getListTag("terms", CompoundTag.class);
        Assertions.assertEquals("minecraft:match_block", terms.get(3).getString("type"));
        Assertions.assertEquals("minecraft:lightning_rod", terms.get(3).getString("blocks"));
        Assertions.assertEquals(2, hitBlock.getCompoundTag("effect").getListTag("effects").size());
    }

    // Conditions are under requirements, term and terms; all_of and any_of conditions need their terms
    private static void assertConditions(final String enchantment, final Tag tag, final boolean condition) {
        if (tag instanceof final ListTag<?> listTag) {
            for (final Tag element : listTag) {
                assertConditions(enchantment, element, condition);
            }
        } else if (tag instanceof final CompoundTag compoundTag) {
            final String type = compoundTag.getString("type");
            if (condition && (Key.equals(type, "all_of") || Key.equals(type, "any_of"))) {
                Assertions.assertNotNull(compoundTag.getListTag("terms"), enchantment + " has a condition without terms: " + compoundTag);
            }
            for (final Map.Entry<String, Tag> entry : compoundTag.entrySet()) {
                final String key = entry.getKey();
                assertConditions(enchantment, entry.getValue(), key.equals("requirements") || key.equals("term") || key.equals("terms"));
            }
        }
    }

    @Test
    void testEmptySoundInShowItem() {
        final CompoundTag instrument = new CompoundTag();
        instrument.putString("sound_event", "minecraft:intentionally_empty");
        instrument.putFloat("use_duration", 7F);
        instrument.putFloat("range", 256F);
        final CompoundTag components = new CompoundTag();
        components.put("minecraft:instrument", instrument);
        final CompoundTag hoverEvent = new CompoundTag();
        hoverEvent.putString("action", "show_item");
        hoverEvent.putString("id", "minecraft:goat_horn");
        hoverEvent.put("components", components);
        final CompoundTag text = new CompoundTag();
        text.putString("text", "horn");
        text.put("hover_event", hoverEvent);

        protocol().getComponentRewriter().processTag(connection(), text);
        Assertions.assertEquals("minecraft:intentionally_empty", instrument.getCompoundTag("sound_event").getString("sound_id"));
        Assertions.assertEquals("horn", text.getString("text"));
    }

    @Test
    void testContextKeySets() {
        // As in the vanilla 26.4 command tree
        Assertions.assertEquals(2, CommandRewriter26_4.contextKeySetId("loot_table", "loot", "players"));
        Assertions.assertEquals(11, CommandRewriter26_4.contextKeySetId("loot_table", "fish", "players"));
        Assertions.assertEquals(3, CommandRewriter26_4.contextKeySetId("loot_predicate", "predicate", "if"));
        Assertions.assertEquals(4, CommandRewriter26_4.contextKeySetId("loot_modifier", "slots", "target"));
        Assertions.assertEquals(5, CommandRewriter26_4.contextKeySetId("slot_source", "target", "block"));
        Assertions.assertEquals(6, CommandRewriter26_4.contextKeySetId("context_float_provider", "float", "default"));
        Assertions.assertEquals(7, CommandRewriter26_4.contextKeySetId("context_int_provider", "integer", "computePos"));
        Assertions.assertEquals(8, CommandRewriter26_4.contextKeySetId("context_float_provider", "float", "computeTarget"));
        Assertions.assertEquals(6, CommandRewriter26_4.contextKeySetId("context_int_provider", null, null));

        // Root, literal "fish", loot table argument
        final FullMappings argumentTypes = protocol().getMappingData().getArgumentTypeMappings();
        final ByteBuf out = transform(connection(), Direction.CLIENTBOUND, ClientboundPackets26_3.COMMANDS, buf -> {
            Types.VAR_INT.writePrimitive(buf, 3);
            buf.writeByte(0);
            Types.VAR_INT_ARRAY_PRIMITIVE.write(buf, new int[]{1});
            buf.writeByte(1);
            Types.VAR_INT_ARRAY_PRIMITIVE.write(buf, new int[]{2});
            Types.STRING.write(buf, "fish");
            buf.writeByte(2);
            Types.VAR_INT_ARRAY_PRIMITIVE.write(buf, new int[0]);
            Types.STRING.write(buf, "loot_table");
            Types.VAR_INT.writePrimitive(buf, argumentTypes.id("loot_table"));
            Types.VAR_INT.writePrimitive(buf, 0); // Root
        });
        Assertions.assertNotNull(out);
        Assertions.assertEquals(ClientboundPackets26_4.COMMANDS.getId(), Types.VAR_INT.readPrimitive(out));
        Assertions.assertEquals(3, Types.VAR_INT.readPrimitive(out));
        out.readByte();
        Types.VAR_INT_ARRAY_PRIMITIVE.read(out);
        out.readByte();
        Types.VAR_INT_ARRAY_PRIMITIVE.read(out);
        Assertions.assertEquals("fish", Types.STRING.read(out));
        out.readByte();
        Types.VAR_INT_ARRAY_PRIMITIVE.read(out);
        Assertions.assertEquals("loot_table", Types.STRING.read(out));
        Assertions.assertEquals(argumentTypes.mappedId("loot_table"), Types.VAR_INT.readPrimitive(out));
        Assertions.assertEquals(11, Types.VAR_INT.readPrimitive(out));
        Assertions.assertEquals(0, Types.VAR_INT.readPrimitive(out));
        Assertions.assertEquals(0, out.readableBytes());
    }

    @Test
    void testSnowballParticle() {
        final Protocol26_3To26_4 protocol = protocol();
        final ParticleMappings mappings = protocol.getMappingData().getParticleMappings();
        final Particle particle = new Particle(mappings.id("item_snowball"));
        protocol.getParticleRewriter().rewriteParticle(connection(), particle);
        Assertions.assertEquals(mappings.mappedId("item"), particle.id());
        Assertions.assertEquals(1, particle.getArguments().size());
        final Item item = particle.<Item>getArgument(0).getValue();
        Assertions.assertEquals(protocol.getMappingData().getFullItemMappings().mappedId("snowball"), item.identifier());
        Assertions.assertEquals(1, item.amount());

        // Written the way 26.4 reads item particles
        final ByteBuf buf = Unpooled.buffer();
        protocol.getParticleRewriter().mappedParticleType().write(buf, particle);
        Assertions.assertEquals(mappings.mappedId("item"), Types.VAR_INT.readPrimitive(buf));
        final Item read = protocol.getItemRewriter().mappedItemTemplateType().read(buf);
        Assertions.assertEquals(item.identifier(), read.identifier());
        Assertions.assertEquals(0, buf.readableBytes());

        // And in registry data
        final CompoundTag dimensionType = new CompoundTag();
        final CompoundTag attributes = new CompoundTag();
        final CompoundTag dripstone = new CompoundTag();
        dripstone.putString("type", "minecraft:item_snowball");
        attributes.put("minecraft:visual/default_dripstone_particle", dripstone);
        dimensionType.put("attributes", attributes);
        dimensionType.putInt("height", 384);
        dimensionType.putInt("min_y", -64);
        protocol.getRegistryDataRewriter().handle(connection(), "dimension_type", new RegistryEntry[]{new RegistryEntry("minecraft:test", dimensionType)});
        Assertions.assertEquals("minecraft:item", dripstone.getString("type"));
        Assertions.assertEquals("minecraft:snowball", dripstone.getString("item"));
    }

    @Test
    void testCurrentDownParticleInRegistries() {
        final CompoundTag particle = new CompoundTag();
        particle.putString("type", "minecraft:current_down");
        final CompoundTag attributes = new CompoundTag();
        attributes.put("minecraft:visual/default_dripstone_particle", particle);
        final CompoundTag dimensionType = new CompoundTag();
        dimensionType.put("attributes", attributes);
        dimensionType.putInt("height", 384);
        dimensionType.putInt("min_y", -64);
        protocol().getRegistryDataRewriter().handle(connection(), "dimension_type", new RegistryEntry[]{new RegistryEntry("minecraft:test", dimensionType)});
        Assertions.assertEquals(0.6F, particle.getFloat("radius"));
    }

    @Test
    void testHostProperties() {
        Assertions.assertEquals("play.example.com", Protocol26_3To26_4.stripHostProperties("play.example.com"));
        Assertions.assertEquals("play.example.com", Protocol26_3To26_4.stripHostProperties("play.example.com?_o=example.com:25565&_id=player"));
        Assertions.assertEquals("play.example.com", Protocol26_3To26_4.stripHostProperties("play.example.com?"));
        Assertions.assertEquals("", Protocol26_3To26_4.stripHostProperties("?_o=example.com:25565"));

        // What proxies and mod loaders add stays
        Assertions.assertEquals("play.example.com\0FML3\0", Protocol26_3To26_4.stripHostProperties("play.example.com?_o=example.com:25565\0FML3\0"));
        Assertions.assertEquals("play.example.com\u0000127.0.0.1\u0000uuid\u0000[{\"name\":\"a?b\"}]",
            Protocol26_3To26_4.stripHostProperties("play.example.com?_o=x:1\u0000127.0.0.1\u0000uuid\u0000[{\"name\":\"a?b\"}]"));
        Assertions.assertEquals("play.example.com\0a?b", Protocol26_3To26_4.stripHostProperties("play.example.com\0a?b"));

        // Older servers do not read more than 255 characters
        final String longHost = "a".repeat(300);
        Assertions.assertEquals(255, Protocol26_3To26_4.stripHostProperties(longHost + "?_o=x:1").length());
        Assertions.assertEquals(longHost, Protocol26_3To26_4.stripHostProperties(longHost));
        Assertions.assertEquals(longHost + "\0FML3\0", Protocol26_3To26_4.stripHostProperties(longHost + "?_o=x:1\0FML3\0"));

        // In the handshake itself
        final ByteBuf out = transform(connection(), Direction.SERVERBOUND, State.HANDSHAKE, 0, buf -> {
            Types.VAR_INT.writePrimitive(buf, 778);
            Types.STRING.write(buf, "play.example.com?_o=example.com:25565\0FML3\0");
            buf.writeShort(25565);
            Types.VAR_INT.writePrimitive(buf, 2);
        });
        Assertions.assertNotNull(out);
        Assertions.assertEquals(0, Types.VAR_INT.readPrimitive(out));
        Assertions.assertEquals(778, Types.VAR_INT.readPrimitive(out));
        Assertions.assertEquals("play.example.com\0FML3\0", Types.STRING.read(out));
        Assertions.assertEquals(25565, out.readUnsignedShort());
        Assertions.assertEquals(2, Types.VAR_INT.readPrimitive(out));
        Assertions.assertEquals(0, out.readableBytes());
    }

    @Test
    void testPoiTypes() {
        // test_instance and lightning_rod swapped ids, the rest stays
        for (final int[] poiType : new int[][]{{19, 20}, {20, 19}, {18, 18}}) {
            final ByteBuf out = transform(connection(), Direction.CLIENTBOUND, ClientboundPackets26_3.DEBUG_BLOCK_VALUE, buf -> {
                Types.BLOCK_POSITION1_14.write(buf, POSITION);
                Types.VAR_INT.writePrimitive(buf, 8); // pois
                buf.writeBoolean(true);
                Types.BLOCK_POSITION1_14.write(buf, POSITION);
                Types.VAR_INT.writePrimitive(buf, poiType[0]);
                Types.VAR_INT.writePrimitive(buf, 1); // Free tickets
            });
            Assertions.assertNotNull(out);
            Assertions.assertEquals(ClientboundPackets26_4.DEBUG_BLOCK_VALUE.getId(), Types.VAR_INT.readPrimitive(out));
            Assertions.assertEquals(POSITION, Types.BLOCK_POSITION1_14.read(out));
            Assertions.assertEquals(8, Types.VAR_INT.readPrimitive(out));
            Assertions.assertTrue(out.readBoolean());
            Assertions.assertEquals(POSITION, Types.BLOCK_POSITION1_14.read(out));
            Assertions.assertEquals(poiType[1], Types.VAR_INT.readPrimitive(out));
            Assertions.assertEquals(1, Types.VAR_INT.readPrimitive(out));
            Assertions.assertEquals(0, out.readableBytes());
        }

        // Removals have no value
        final ByteBuf out = transform(connection(), Direction.CLIENTBOUND, ClientboundPackets26_3.DEBUG_BLOCK_VALUE, buf -> {
            Types.BLOCK_POSITION1_14.write(buf, POSITION);
            Types.VAR_INT.writePrimitive(buf, 8);
            buf.writeBoolean(false);
        });
        Assertions.assertNotNull(out);
        Types.VAR_INT.readPrimitive(out);
        Types.BLOCK_POSITION1_14.read(out);
        Assertions.assertEquals(8, Types.VAR_INT.readPrimitive(out));
        Assertions.assertFalse(out.readBoolean());
        Assertions.assertEquals(0, out.readableBytes());
    }

    private static Consumer<ByteBuf> useItem(final int hand) {
        return buf -> {
            Types.VAR_INT.writePrimitive(buf, hand);
            Types.VAR_INT.writePrimitive(buf, 1); // Sequence
            buf.writeFloat(0F);
            buf.writeFloat(0F);
        };
    }

    private static Consumer<ByteBuf> playerAction(final int action) {
        return buf -> {
            Types.VAR_INT.writePrimitive(buf, action);
            buf.writeLong(0L); // Position
            buf.writeByte(0); // Direction
            Types.VAR_INT.writePrimitive(buf, 5); // Sequence
        };
    }

    private static int changedBlockState() {
        final Protocol26_3To26_4 protocol = protocol();
        for (int id = 0; ; id++) {
            if (protocol.getMappingData().getNewBlockStateId(id) != id) {
                return id;
            }
        }
    }

    static Consumer<ByteBuf> levelEvent(final int event, final int data) {
        return buf -> {
            buf.writeInt(event);
            Types.BLOCK_POSITION1_14.write(buf, POSITION);
            buf.writeInt(data);
            buf.writeBoolean(false); // Global
        };
    }

    static Protocol26_3To26_4 protocol() {
        return Via.getManager().getProtocolManager().getProtocol(Protocol26_3To26_4.class);
    }

    static TestConnection connection() {
        final TestConnection connection = new TestConnection();
        connection.getProtocolInfo().setProtocolVersion(ProtocolVersion.v26_4);
        connection.getProtocolInfo().setServerProtocolVersion(ProtocolVersion.v26_3);
        connection.getProtocolInfo().setState(State.PLAY);
        new ProtocolPipelineImpl(connection).add(protocol());
        return connection;
    }

    /**
     * Transforms a packet with this protocol.
     *
     * @return the transformed packet with its id, or null if it was cancelled
     */
    static @Nullable ByteBuf transform(final TestConnection connection, final Direction direction, final PacketType type, final Consumer<ByteBuf> writer) {
        return transform(connection, direction, type.state(), type.getId(), writer);
    }

    static @Nullable ByteBuf transform(final TestConnection connection, final Direction direction, final State state, final int id, final Consumer<ByteBuf> writer) {
        final ByteBuf in = Unpooled.buffer();
        writer.accept(in);
        final PacketWrapperImpl wrapper = new PacketWrapperImpl(id, in, connection);
        try {
            protocol().transform(direction, state, wrapper);
        } catch (final CancelException e) {
            return null;
        } catch (final Exception e) {
            throw new AssertionError(e);
        }
        if (wrapper.isCancelled()) {
            return null;
        }

        final ByteBuf out = Unpooled.buffer();
        try {
            wrapper.writeToBuffer(out);
        } catch (final Exception e) {
            throw new AssertionError(e);
        }
        return out;
    }

    static final class TestConnection extends UserConnectionImpl {

        final List<ByteBuf> sentToServer = new ArrayList<>();
        final List<ByteBuf> sentToClient = new ArrayList<>();

        TestConnection() {
            super(new EmbeddedChannel(new ChannelInboundHandlerAdapter()));
        }

        @Override
        public void sendRawPacketToServer(final ByteBuf packet) {
            sentToServer.add(packet);
        }

        @Override
        public void scheduleSendRawPacketToServer(final ByteBuf packet) {
            sentToServer.add(packet);
        }

        @Override
        public void sendRawPacket(final ByteBuf packet) {
            sentToClient.add(packet);
        }

        @Override
        public void scheduleSendRawPacket(final ByteBuf packet) {
            sentToClient.add(packet);
        }
    }
}

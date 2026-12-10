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

import com.viaversion.viaversion.api.minecraft.chunks.ChunkSection;
import com.viaversion.viaversion.api.minecraft.chunks.DataPalette;
import com.viaversion.viaversion.api.minecraft.chunks.DataPaletteImpl;
import com.viaversion.viaversion.api.type.types.chunk.ChunkBiomesType26_4;
import com.viaversion.viaversion.protocols.v26_3to26_4.data.BlockBiomes26_4;
import com.viaversion.viaversion.util.MathUtil;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * Times the biome conversion of a whole chunk and of the nine chunks one biome update re-sends.
 * Only runs with the environment variable {@code VIA_BIOME_BENCH=1}, as it takes a while.
 */
@EnabledIfEnvironmentVariable(named = "VIA_BIOME_BENCH", matches = "1")
class BlockBiomesBenchmark26_4 {

    private static final int SECTIONS = 24;
    private static final int MIN_SECTION = -4;
    private static final int BIOMES = 65;
    private static final long SEED = 0x5DEECE66DL * 31;

    interface World {
        int biome(int cellX, int cellY, int cellZ);
    }

    @FunctionalInterface
    interface Converter {
        DataPalette[] convert(DataPalette[][] chunks, int chunkX, int chunkZ, int minSection, long seed);
    }

    enum Input {
        // Every cell the same biome
        SINGLE((x, y, z) -> 3),
        // Two biomes with their border running diagonally through every section of the centre chunk
        TWO((x, y, z) -> x + z + (y >> 2 & 1) < 3 ? 5 : 9),
        // Blobs of two cells across, nine or more biomes per section
        NINE((x, y, z) -> Math.floorMod(hash(x >> 1, y >> 2, z >> 1), 11)),
        // Every cell picked at random
        DIVERSE((x, y, z) -> Math.floorMod(hash(x, y, z), BIOMES));

        final World world;

        Input(final World world) {
            this.world = world;
        }
    }

    @Test
    void benchmark() {
        final StringBuilder report = new StringBuilder("\n");
        for (final Input input : Input.values()) {
            report.append(run("reference", input, BlockBiomesReference26_4::toBlockBiomes));
            report.append(run("current  ", input, BlockBiomes26_4::toBlockBiomes));
        }
        System.out.println(report);
    }

    private static String run(final String name, final Input input, final Converter converter) {
        final DataPalette[][][] neighbourhoods = new DataPalette[9][][];
        for (int i = 0; i < 9; i++) {
            neighbourhoods[i] = neighbourhood(input.world, i % 3 - 1, i / 3 - 1);
        }
        final ChunkBiomesType26_4 type = new ChunkBiomesType26_4(SECTIONS, MathUtil.ceilLog2(BIOMES));
        final ByteBuf buffer = Unpooled.buffer(1 << 20);

        // Warm up, then time one chunk and one update of nine chunks including writing them
        long sink = 0;
        for (int i = 0; i < 300; i++) {
            sink += converter.convert(neighbourhoods[4], 0, 0, MIN_SECTION, SEED).length;
        }
        final int rounds = 200;
        long start = System.nanoTime();
        for (int i = 0; i < rounds; i++) {
            sink += converter.convert(neighbourhoods[4], 0, 0, MIN_SECTION, SEED).length;
        }
        final double chunkMillis = (System.nanoTime() - start) / 1e6 / rounds;

        start = System.nanoTime();
        for (int i = 0; i < rounds; i++) {
            buffer.clear();
            for (int chunk = 0; chunk < 9; chunk++) {
                type.write(buffer, converter.convert(neighbourhoods[chunk], chunk % 3 - 1, chunk / 3 - 1, MIN_SECTION, SEED));
            }
        }
        final double updateMillis = (System.nanoTime() - start) / 1e6 / rounds;
        buffer.release();
        return String.format("%s %-8s chunk (24 sections) %8.3f ms, %7.2f us/section; update (9 chunks + write) %8.3f ms [%d]%n",
            name, input, chunkMillis, chunkMillis * 1000 / SECTIONS, updateMillis, sink & 1);
    }

    /**
     * Returns the biome cells of a chunk and its neighbours, the way a 26.3 server sends them.
     */
    static DataPalette[][] neighbourhood(final World world, final int chunkX, final int chunkZ) {
        final DataPalette[][] chunks = new DataPalette[9][];
        for (int offsetZ = -1; offsetZ <= 1; offsetZ++) {
            for (int offsetX = -1; offsetX <= 1; offsetX++) {
                final DataPalette[] sections = new DataPalette[SECTIONS];
                for (int section = 0; section < SECTIONS; section++) {
                    sections[section] = cells(world, chunkX + offsetX, MIN_SECTION + section, chunkZ + offsetZ);
                }
                chunks[(offsetZ + 1) * 3 + offsetX + 1] = sections;
            }
        }
        return chunks;
    }

    static DataPalette cells(final World world, final int chunkX, final int sectionY, final int chunkZ) {
        final DataPaletteImpl cells = new DataPaletteImpl(ChunkSection.BIOME_SIZE);
        for (int y = 0; y < 4; y++) {
            for (int z = 0; z < 4; z++) {
                for (int x = 0; x < 4; x++) {
                    cells.setIdAt(y << 4 | z << 2 | x, world.biome((chunkX << 2) + x, (sectionY << 2) + y, (chunkZ << 2) + z));
                }
            }
        }

        // Read from the network, local palettes keep their values packed
        final int size = cells.size();
        if (size == 1) {
            final DataPaletteImpl single = new DataPaletteImpl(ChunkSection.BIOME_SIZE, 1);
            single.addId(cells.idByIndex(0));
            return single;
        }
        final int bits = Math.max(1, MathUtil.ceilLog2(size));
        if (bits > 3) {
            return cells;
        }
        final DataPaletteImpl packed = new DataPaletteImpl(ChunkSection.BIOME_SIZE, size);
        for (int i = 0; i < size; i++) {
            packed.addId(cells.idByIndex(i));
        }
        packed.setPaletteIndexes(cells.createPackedValues(bits, ChunkSection.BIOME_SIZE, false), bits, 64 / bits);
        return packed;
    }

    static int hash(final int x, final int y, final int z) {
        int h = x * 0x27D4EB2D ^ y * 0x165667B1 ^ z * 0x61C88647;
        h ^= h >>> 15;
        h *= 0x2C1B3C6D;
        h ^= h >>> 12;
        return h;
    }
}

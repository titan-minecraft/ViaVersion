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
import com.viaversion.viaversion.api.type.types.chunk.BiomePaletteType26_4;
import com.viaversion.viaversion.protocols.v26_3to26_4.data.BlockBiomes26_4;
import com.viaversion.viaversion.util.MathUtil;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.util.Arrays;
import java.util.Random;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * Compares the biomes resolved for every block of a chunk to what the vanilla biome lookup returns for the same cells.
 */
class BlockBiomes26_4Test {

    private static final int MIN_SECTION = -4;
    private static final int SECTIONS = 3;
    private static final int CHUNK_X = 5;
    private static final int CHUNK_Z = -3;
    private static final long SEED = 0x1234_5678_9ABC_DEFL;
    private static final int CENTER = 4;

    @Test
    void testAgainstVanilla() {
        final int[] biomes = blockBiomes(chunks(true));
        final int[] counts = new int[5];
        for (final int biome : biomes) {
            counts[biome]++;
        }

        Assertions.assertArrayEquals(new int[]{0, 3, 1, 1, 3, 3, 3, 3, 3, 3, 4, 4, 4, 4, 4, 4}, Arrays.copyOf(biomes, 16));
        Assertions.assertArrayEquals(new int[]{2564, 2394, 2545, 2490, 2295}, counts);
        Assertions.assertEquals(-1379425121, Arrays.hashCode(biomes));
    }

    @Test
    void testUnknownNeighbours() {
        // Only the outer two rows of blocks can take their biome from another chunk
        final int[] expected = blockBiomes(chunks(true));
        final int[] biomes = blockBiomes(chunks(false));
        for (int section = 0; section < SECTIONS; section++) {
            for (int y = 0; y < 16; y++) {
                for (int z = 2; z < 14; z++) {
                    for (int x = 2; x < 14; x++) {
                        final int index = section * ChunkSection.SIZE + (y << 8 | z << 4 | x);
                        Assertions.assertEquals(expected[index], biomes[index], "biome at " + x + ", " + y + ", " + z + " of section " + section);
                    }
                }
            }
        }
    }

    @Test
    void testSingleBiome() {
        final DataPalette[][] chunks = new DataPalette[9][];
        chunks[CENTER] = new DataPalette[SECTIONS];
        for (int section = 0; section < SECTIONS; section++) {
            final DataPaletteImpl cells = new DataPaletteImpl(ChunkSection.BIOME_SIZE, 1);
            cells.addId(7);
            chunks[CENTER][section] = cells;
        }

        for (final DataPalette palette : BlockBiomes26_4.toBlockBiomes(chunks, CHUNK_X, CHUNK_Z, MIN_SECTION, SEED)) {
            Assertions.assertEquals(1, palette.size());
            Assertions.assertEquals(7, palette.idAt(0));
        }
    }

    @Test
    void testMatchesReference() {
        // The straightforward implementation the faster one replaced, block by block
        final Random random = new Random(26_4);
        for (int round = 0; round < 400; round++) {
            final int sections = 1 + random.nextInt(24);
            final int biomes = new int[]{1, 2, 3, 5, 9, 16, 64, 300}[random.nextInt(8)];
            final DataPalette[][] chunks = new DataPalette[9][];
            for (int chunk = 0; chunk < 9; chunk++) {
                if (chunk != CENTER && random.nextInt(4) == 0) {
                    continue; // Unknown neighbour
                }
                // A neighbour with fewer sections, which the conversion has to cope with as well
                final int chunkSections = chunk != CENTER && random.nextInt(10) == 0 ? random.nextInt(sections + 1) : sections;
                chunks[chunk] = new DataPalette[chunkSections];
                for (int section = 0; section < chunkSections; section++) {
                    chunks[chunk][section] = randomCells(random, biomes);
                }
            }

            final int chunkX = random.nextInt(4000) - 2000;
            final int chunkZ = random.nextInt(4000) - 2000;
            final int minSection = random.nextInt(9) - 6;
            final long seed = random.nextLong();
            final DataPalette[] expected = BlockBiomesReference26_4.toBlockBiomes(chunks, chunkX, chunkZ, minSection, seed);
            final DataPalette[] actual = BlockBiomes26_4.toBlockBiomes(chunks, chunkX, chunkZ, minSection, seed);
            Assertions.assertEquals(expected.length, actual.length);
            final BiomePaletteType26_4 type = new BiomePaletteType26_4(MathUtil.ceilLog2(300));
            for (int section = 0; section < expected.length; section++) {
                Assertions.assertEquals(expected[section].size(), actual[section].size(), "palette size, round " + round);
                for (int i = 0; i < expected[section].size(); i++) {
                    Assertions.assertEquals(expected[section].idByIndex(i), actual[section].idByIndex(i), "palette order, round " + round);
                }
                for (int i = 0; i < ChunkSection.SIZE; i++) {
                    Assertions.assertEquals(expected[section].idAt(i), actual[section].idAt(i), "biome of block " + i + ", round " + round);
                }
                Assertions.assertEquals(written(type, expected[section]), written(type, actual[section]), "written section, round " + round);
            }
        }
    }

    @Test
    void testBiomeBordersMatchReference() {
        // A few biomes split by flat borders at any angle, as in real worlds, so they first show up in the blocks in all kinds
        // of orders compared to the cells, and some only in cells no block takes its biome from
        final Random random = new Random(2604);
        final BiomePaletteType26_4 type = new BiomePaletteType26_4(MathUtil.ceilLog2(300));
        for (int round = 0; round < 600; round++) {
            final int sections = 1 + random.nextInt(4);
            final int borders = 1 + random.nextInt(3);
            final double[][] planes = new double[borders][];
            final int[] biomes = new int[borders + 1];
            for (int i = 0; i < biomes.length; i++) {
                biomes[i] = random.nextInt(300);
            }
            final int chunkX = random.nextInt(200) - 100;
            final int chunkZ = random.nextInt(200) - 100;
            final int minSection = random.nextInt(9) - 6;
            for (int i = 0; i < borders; i++) {
                // Through a random point of the chunk, the column of cells around it included
                final double x = (chunkX << 2) - 1 + random.nextDouble() * 6;
                final double y = (minSection << 2) - 1 + random.nextDouble() * (sections * 4 + 2);
                final double z = (chunkZ << 2) - 1 + random.nextDouble() * 6;
                final double normalX = random.nextGaussian();
                final double normalY = random.nextInt(3) == 0 ? random.nextGaussian() : 0;
                final double normalZ = random.nextGaussian();
                planes[i] = new double[]{normalX, normalY, normalZ, -(normalX * x + normalY * y + normalZ * z)};
            }

            final DataPalette[][] chunks = new DataPalette[9][];
            for (int chunk = 0; chunk < 9; chunk++) {
                if (chunk != CENTER && random.nextInt(5) == 0) {
                    continue; // Unknown neighbour
                }
                chunks[chunk] = new DataPalette[sections];
                for (int section = 0; section < sections; section++) {
                    final DataPaletteImpl cells = new DataPaletteImpl(ChunkSection.BIOME_SIZE);
                    for (int i = 0; i < ChunkSection.BIOME_SIZE; i++) {
                        final int x = ((chunkX + chunk % 3 - 1) << 2) + (i & 3);
                        final int y = ((minSection + section) << 2) + (i >> 4);
                        final int z = ((chunkZ + chunk / 3 - 1) << 2) + (i >> 2 & 3);
                        int side = 0;
                        for (final double[] plane : planes) {
                            if (plane[0] * x + plane[1] * y + plane[2] * z + plane[3] > 0) {
                                side++;
                            }
                        }
                        cells.setIdAt(i, biomes[side]);
                    }
                    chunks[chunk][section] = cells;
                }
            }

            final long seed = random.nextLong();
            final DataPalette[] expected = BlockBiomesReference26_4.toBlockBiomes(chunks, chunkX, chunkZ, minSection, seed);
            final DataPalette[] actual = BlockBiomes26_4.toBlockBiomes(chunks, chunkX, chunkZ, minSection, seed);
            Assertions.assertEquals(expected.length, actual.length);
            for (int section = 0; section < expected.length; section++) {
                Assertions.assertEquals(expected[section].size(), actual[section].size(), "palette size, round " + round);
                for (int i = 0; i < expected[section].size(); i++) {
                    Assertions.assertEquals(expected[section].idByIndex(i), actual[section].idByIndex(i), "palette order, round " + round);
                }
                for (int i = 0; i < ChunkSection.SIZE; i++) {
                    Assertions.assertEquals(expected[section].idAt(i), actual[section].idAt(i), "biome of block " + i + ", round " + round);
                }
                Assertions.assertEquals(written(type, expected[section]), written(type, actual[section]), "written section, round " + round);
            }
        }
    }

    @Test
    void testBordersChanged() {
        // Whenever changing one cell changes the block biomes of a neighbour, the border check has to say so
        final Random random = new Random(264);
        final int sections = 2;
        for (int round = 0; round < 300; round++) {
            final int biomes = 1 + random.nextInt(4);
            // 5x5 chunks, the middle one is changed
            final DataPalette[][] world = new DataPalette[25][];
            for (int chunk = 0; chunk < 25; chunk++) {
                world[chunk] = new DataPalette[sections];
                for (int section = 0; section < sections; section++) {
                    world[chunk][section] = randomCells(random, biomes);
                }
            }

            final DataPalette[] oldCells = world[12];
            final DataPalette[] newCells = new DataPalette[sections];
            for (int section = 0; section < sections; section++) {
                newCells[section] = copy(oldCells[section]);
            }
            final int changedSection = random.nextInt(sections);
            final int changedCell = random.nextInt(ChunkSection.BIOME_SIZE);
            newCells[changedSection].setIdAt(changedCell, random.nextInt(biomes + 1));

            for (int offsetZ = -1; offsetZ <= 1; offsetZ++) {
                for (int offsetX = -1; offsetX <= 1; offsetX++) {
                    if (offsetX == 0 && offsetZ == 0) {
                        continue; // Always sent again
                    }
                    final int[] before = worldBiomes(world, 2 + offsetX, 2 + offsetZ);
                    world[12] = newCells;
                    final int[] after = worldBiomes(world, 2 + offsetX, 2 + offsetZ);
                    world[12] = oldCells;
                    if (!Arrays.equals(before, after)) {
                        Assertions.assertTrue(BlockBiomes26_4.bordersChanged(oldCells, newCells, offsetX, offsetZ),
                            "neighbour " + offsetX + ", " + offsetZ + " changed with cell " + changedCell + " of section " + changedSection);
                    }
                }
            }
        }
    }

    private static int[] worldBiomes(final DataPalette[][] world, final int chunkX, final int chunkZ) {
        final DataPalette[][] chunks = new DataPalette[9][];
        for (int offsetZ = -1; offsetZ <= 1; offsetZ++) {
            for (int offsetX = -1; offsetX <= 1; offsetX++) {
                chunks[(offsetZ + 1) * 3 + offsetX + 1] = world[(chunkZ + offsetZ) * 5 + chunkX + offsetX];
            }
        }
        return blockBiomes(BlockBiomes26_4.toBlockBiomes(chunks, chunkX, chunkZ, MIN_SECTION, SEED));
    }

    private static DataPalette copy(final DataPalette cells) {
        final DataPaletteImpl copy = new DataPaletteImpl(ChunkSection.BIOME_SIZE);
        for (int i = 0; i < ChunkSection.BIOME_SIZE; i++) {
            copy.setIdAt(i, cells.idAt(i));
        }
        return copy;
    }

    private static String written(final BiomePaletteType26_4 type, final DataPalette palette) {
        final ByteBuf buffer = Unpooled.buffer();
        try {
            type.write(buffer, palette);
            return ByteBufUtil.hexDump(buffer);
        } finally {
            buffer.release();
        }
    }

    private static DataPalette randomCells(final Random random, final int biomes) {
        // Mostly sections of a single biome or a few, as in real worlds
        final int kind = random.nextInt(4);
        if (kind == 0 || biomes == 1) {
            final DataPaletteImpl single = new DataPaletteImpl(ChunkSection.BIOME_SIZE, 1);
            single.addId(random.nextInt(biomes));
            return single;
        }

        final int sectionBiomes = kind == 1 ? Math.min(2, biomes) : biomes;
        final int base = random.nextInt(biomes);
        final DataPaletteImpl cells = new DataPaletteImpl(ChunkSection.BIOME_SIZE);
        for (int i = 0; i < ChunkSection.BIOME_SIZE; i++) {
            cells.setIdAt(i, (base + random.nextInt(sectionBiomes)) % biomes);
        }
        if (kind == 3 && cells.size() > 1 && cells.size() <= 8) {
            // Read from the network, the values stay packed
            final int bits = Math.max(1, MathUtil.ceilLog2(cells.size()));
            final DataPaletteImpl packed = new DataPaletteImpl(ChunkSection.BIOME_SIZE, cells.size());
            for (int i = 0; i < cells.size(); i++) {
                packed.addId(cells.idByIndex(i));
            }
            packed.setPaletteIndexes(cells.createPackedValues(bits, ChunkSection.BIOME_SIZE, false), bits, 64 / bits);
            return packed;
        }
        return cells;
    }

    private static int[] blockBiomes(final DataPalette[] palettes) {
        final int[] biomes = new int[palettes.length * ChunkSection.SIZE];
        for (int section = 0; section < palettes.length; section++) {
            for (int i = 0; i < ChunkSection.SIZE; i++) {
                biomes[section * ChunkSection.SIZE + i] = palettes[section].idAt(i);
            }
        }
        return biomes;
    }

    private static int[] blockBiomes(final DataPalette[][] chunks) {
        final DataPalette[] palettes = BlockBiomes26_4.toBlockBiomes(chunks, CHUNK_X, CHUNK_Z, MIN_SECTION, SEED);
        final int[] biomes = new int[SECTIONS * ChunkSection.SIZE];
        for (int section = 0; section < SECTIONS; section++) {
            for (int i = 0; i < ChunkSection.SIZE; i++) {
                biomes[section * ChunkSection.SIZE + i] = palettes[section].idAt(i);
            }
        }
        return biomes;
    }

    private static DataPalette[][] chunks(final boolean neighbours) {
        final DataPalette[][] chunks = new DataPalette[9][];
        for (int offsetZ = -1; offsetZ <= 1; offsetZ++) {
            for (int offsetX = -1; offsetX <= 1; offsetX++) {
                if (!neighbours && (offsetX != 0 || offsetZ != 0)) {
                    continue;
                }

                final DataPalette[] sections = new DataPalette[SECTIONS];
                for (int section = 0; section < SECTIONS; section++) {
                    final DataPaletteImpl cells = new DataPaletteImpl(ChunkSection.BIOME_SIZE);
                    for (int y = 0; y < 4; y++) {
                        for (int z = 0; z < 4; z++) {
                            for (int x = 0; x < 4; x++) {
                                cells.setIdAt(y << 4 | z << 2 | x, cell(
                                    ((CHUNK_X + offsetX) << 2) + x,
                                    ((MIN_SECTION + section) << 2) + y,
                                    ((CHUNK_Z + offsetZ) << 2) + z
                                ));
                            }
                        }
                    }
                    sections[section] = cells;
                }
                chunks[(offsetZ + 1) * 3 + offsetX + 1] = sections;
            }
        }
        return chunks;
    }

    // Biome of a cell by its position in the world
    private static int cell(final int x, final int y, final int z) {
        return Math.floorMod(x * 7 + y * 13 + z * 3 + (x * z >> 1), 5);
    }
}

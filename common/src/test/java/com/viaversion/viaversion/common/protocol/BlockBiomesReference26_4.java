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
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Resolves the biome of every block from the 4x4x4 biome cells older servers send, the way those versions
 * do it whenever a biome is looked up at a block position.
 * <p>
 * Blocks in the outer two rows of a chunk can take their biome from a cell of the neighbouring chunk.
 * Where that chunk is not known, its cells are read as the closest cell of the converted chunk.
 * <p>
 * The straightforward block by block version of {@link com.viaversion.viaversion.protocols.v26_3to26_4.data.BlockBiomes26_4},
 * kept to check the faster one against. It follows the vanilla 26.3 biome lookup line for line.
 */
final class BlockBiomesReference26_4 {

    private static final int CELLS = 4;
    // Cells of a section with one more cell on every side
    private static final int PADDED = CELLS + 2;
    private static final int PADDED_COUNT = PADDED * PADDED * PADDED;
    private static final long LCG_MULTIPLIER = 6364136223846793005L;
    private static final long LCG_INCREMENT = 1442695040888963407L;

    private BlockBiomesReference26_4() {
    }

    /**
     * Returns per block biome palettes for the given per cell biome palettes of one chunk column.
     *
     * @param chunks     biome palettes with 4x4x4 values each of the chunk and its neighbours, ordered from the lowest section up.
     *                   Indexed by {@code (z offset + 1) * 3 + x offset + 1}, with null for unknown neighbours
     * @param chunkX     chunk x
     * @param chunkZ     chunk z
     * @param minSection y of the lowest section
     * @param seed       hashed world seed
     * @return biome palettes with 16x16x16 values each
     */
    public static DataPalette[] toBlockBiomes(final @Nullable DataPalette[][] chunks, final int chunkX, final int chunkZ, final int minSection, final long seed) {
        final DataPalette[] center = chunks[4];
        final int sections = center.length;
        final DataPalette[] blockBiomes = new DataPalette[sections];
        final int[] cells = new int[PADDED_COUNT];
        // How far every cell is offset on each axis, the same for all blocks around it
        final double[] fiddleX = new double[PADDED_COUNT];
        final double[] fiddleY = new double[PADDED_COUNT];
        final double[] fiddleZ = new double[PADDED_COUNT];
        final int minCellX = chunkX << 2;
        final int minCellZ = chunkZ << 2;
        for (int section = 0; section < sections; section++) {
            if (fillCells(chunks, section, cells)) {
                // The by far most common case
                final DataPaletteImpl palette = new DataPaletteImpl(ChunkSection.SIZE, 1);
                palette.addId(cells[0]);
                blockBiomes[section] = palette;
                continue;
            }

            final DataPaletteImpl palette = new DataPaletteImpl(ChunkSection.SIZE, center[section].size());
            final int minCellY = (minSection + section) << 2;
            fillFiddles(seed, minCellX, minCellY, minCellZ, fiddleX, fiddleY, fiddleZ);
            int lastBiome = -1;
            int lastIndex = -1;
            for (int y = 0; y < 16; y++) {
                final int absY = y - 2;
                final int parentY = absY >> 2;
                final double fractY = (absY & 3) / 4.0;
                for (int z = 0; z < 16; z++) {
                    final int absZ = z - 2;
                    final int parentZ = absZ >> 2;
                    final double fractZ = (absZ & 3) / 4.0;
                    for (int x = 0; x < 16; x++) {
                        final int absX = x - 2;
                        final int parentX = absX >> 2;

                        // Index of the corner with the lowest coordinates, the other corners are one cell further on each axis
                        final int corner = ((parentY + 1) * PADDED + parentZ + 1) * PADDED + parentX + 1;
                        final int first = cells[corner];
                        boolean uniform = true;
                        for (int i = 1; i < 8 && uniform; i++) {
                            uniform = cells[corner + cornerOffset(i)] == first;
                        }

                        final int biome;
                        if (uniform) {
                            biome = first;
                        } else {
                            final double fractX = (absX & 3) / 4.0;
                            int closest = 0;
                            double closestDistance = Double.POSITIVE_INFINITY;
                            for (int i = 0; i < 8; i++) {
                                final int cell = corner + cornerOffset(i);
                                final double distanceX = (i & 4) == 0 ? fractX : fractX - 1.0;
                                final double distanceY = (i & 2) == 0 ? fractY : fractY - 1.0;
                                final double distanceZ = (i & 1) == 0 ? fractZ : fractZ - 1.0;
                                final double distance = square(distanceZ + fiddleZ[cell]) + square(distanceY + fiddleY[cell]) + square(distanceX + fiddleX[cell]);
                                if (closestDistance > distance) {
                                    closest = i;
                                    closestDistance = distance;
                                }
                            }
                            biome = cells[corner + cornerOffset(closest)];
                        }
                        if (biome != lastBiome) {
                            lastBiome = biome;
                            lastIndex = paletteIndex(palette, biome);
                        }
                        palette.setPaletteIndexAt(y << 8 | z << 4 | x, lastIndex);
                    }
                }
            }
            blockBiomes[section] = palette;
        }
        return blockBiomes;
    }

    /**
     * Returns whether the cells along the border of two neighbouring chunks differ in any way that changes the block biomes
     * of {@code chunk} compared to not knowing {@code neighbour}.
     *
     * @param chunk     biome cell palettes of the chunk
     * @param neighbour biome cell palettes of its neighbour
     * @param offsetX   x offset of the neighbour, -1 to 1
     * @param offsetZ   z offset of the neighbour, -1 to 1
     * @return true if the block biomes of the chunk have to be resolved again
     */
    public static boolean affectsBlockBiomes(final DataPalette[] chunk, final DataPalette[] neighbour, final int offsetX, final int offsetZ) {
        for (int section = 0; section < chunk.length && section < neighbour.length; section++) {
            final DataPalette cells = chunk[section];
            final DataPalette neighbourCells = neighbour[section];
            if (cells.size() == 1 && neighbourCells.size() == 1) {
                if (cells.idByIndex(0) != neighbourCells.idByIndex(0)) {
                    return true;
                }
                continue;
            }

            for (int y = 0; y < CELLS; y++) {
                for (int i = 0; i < CELLS; i++) {
                    // Cells of this chunk next to the neighbour, and the cells of the neighbour next to them
                    final int x = offsetX == 0 ? i : offsetX < 0 ? 0 : CELLS - 1;
                    final int z = offsetZ == 0 ? i : offsetZ < 0 ? 0 : CELLS - 1;
                    final int neighbourX = offsetX == 0 ? i : offsetX < 0 ? CELLS - 1 : 0;
                    final int neighbourZ = offsetZ == 0 ? i : offsetZ < 0 ? CELLS - 1 : 0;
                    if (cells.idAt(y << 4 | z << 2 | x) != neighbourCells.idAt(y << 4 | neighbourZ << 2 | neighbourX)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static int paletteIndex(final DataPaletteImpl palette, final int biome) {
        // Only ever a handful of biomes
        final int size = palette.size();
        for (int i = 0; i < size; i++) {
            if (palette.idByIndex(i) == biome) {
                return i;
            }
        }

        palette.addId(biome);
        return size;
    }

    private static int cornerOffset(final int corner) {
        return ((corner >> 1 & 1) * PADDED + (corner & 1)) * PADDED + (corner >> 2 & 1);
    }

    /**
     * Fills the cells of a section including the ones around it.
     *
     * @return whether all of them are the same biome
     */
    private static boolean fillCells(final @Nullable DataPalette[][] chunks, final int section, final int[] cells) {
        final DataPalette[] center = chunks[4];
        boolean uniform = true;
        int index = 0;
        for (int y = -1; y <= CELLS; y++) {
            // Cells past the lowest and highest section are read as the closest cell inside
            int cellSection = section + (y < 0 ? -1 : y >= CELLS ? 1 : 0);
            int cellY = y & 3;
            if (cellSection < 0 || cellSection >= center.length) {
                cellSection = section;
                cellY = y < 0 ? 0 : CELLS - 1;
            }

            for (int z = -1; z <= CELLS; z++) {
                final int chunkOffsetZ = z < 0 ? 0 : z >= CELLS ? 2 : 1;
                for (int x = -1; x <= CELLS; x++) {
                    final int chunkOffsetX = x < 0 ? 0 : x >= CELLS ? 2 : 1;
                    final DataPalette[] chunk = chunks[chunkOffsetZ * 3 + chunkOffsetX];
                    final int biome;
                    if (chunk != null && cellSection < chunk.length) {
                        biome = chunk[cellSection].idAt(cellY << 4 | (z & 3) << 2 | (x & 3));
                    } else {
                        final int clampedX = Math.max(0, Math.min(CELLS - 1, x));
                        final int clampedZ = Math.max(0, Math.min(CELLS - 1, z));
                        biome = center[cellSection].idAt(cellY << 4 | clampedZ << 2 | clampedX);
                    }

                    cells[index] = biome;
                    uniform &= biome == cells[0];
                    index++;
                }
            }
        }
        return uniform;
    }

    private static void fillFiddles(final long seed, final int minCellX, final int minCellY, final int minCellZ, final double[] fiddleX, final double[] fiddleY, final double[] fiddleZ) {
        int index = 0;
        for (int y = minCellY - 1; y <= minCellY + CELLS; y++) {
            for (int z = minCellZ - 1; z <= minCellZ + CELLS; z++) {
                for (int x = minCellX - 1; x <= minCellX + CELLS; x++) {
                    long fiddleSeed = next(seed, x);
                    fiddleSeed = next(fiddleSeed, y);
                    fiddleSeed = next(fiddleSeed, z);
                    fiddleSeed = next(fiddleSeed, x);
                    fiddleSeed = next(fiddleSeed, y);
                    fiddleSeed = next(fiddleSeed, z);
                    fiddleX[index] = fiddle(fiddleSeed);
                    fiddleSeed = next(fiddleSeed, seed);
                    fiddleY[index] = fiddle(fiddleSeed);
                    fiddleSeed = next(fiddleSeed, seed);
                    fiddleZ[index] = fiddle(fiddleSeed);
                    index++;
                }
            }
        }
    }

    private static long next(long seed, final long increment) {
        seed *= seed * LCG_MULTIPLIER + LCG_INCREMENT;
        return seed + increment;
    }

    private static double fiddle(final long value) {
        final double uniform = Math.floorMod(value >> 24, 1024) / 1024.0;
        return (uniform - 0.5) * 0.9;
    }

    private static double square(final double value) {
        return value * value;
    }
}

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
package com.viaversion.viaversion.protocols.v26_3to26_4.data;

import com.viaversion.viaversion.api.minecraft.chunks.ChunkSection;
import com.viaversion.viaversion.api.minecraft.chunks.DataPalette;
import com.viaversion.viaversion.api.minecraft.chunks.DataPaletteImpl;
import com.viaversion.viaversion.util.CompactArrayUtil;
import com.viaversion.viaversion.util.MathUtil;
import java.util.Arrays;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Resolves the biome of every block from the 4x4x4 biome cells older servers send, the way those versions
 * do it whenever a biome is looked up at a block position.
 * <p>
 * Blocks in the outer two rows of a chunk can take their biome from a cell of the neighbouring chunk.
 * Where that chunk is not known, its cells are read as the closest cell of the converted chunk.
 */
public final class BlockBiomes26_4 {

    private static final int CELLS = 4;
    // Cells of a section with one more cell on every side
    private static final int PADDED = CELLS + 2;
    private static final int PADDED_COUNT = PADDED * PADDED * PADDED;
    // Groups of eight cells around blocks, by the corner with the lowest coordinates
    private static final int CORNERS = CELLS + 1;
    private static final int CORNERS_COUNT = CORNERS * CORNERS * CORNERS;
    private static final long LCG_MULTIPLIER = 6364136223846793005L;
    private static final long LCG_INCREMENT = 1442695040888963407L;
    // Offset of each corner from the one with the lowest coordinates, in the corner order of vanilla
    private static final int[] CORNER_OFFSETS = new int[8];
    // Fraction of a cell a block is at, by its position in the cell
    private static final double[] FRACTS = {0 / 4.0, 1 / 4.0, 2 / 4.0, 3 / 4.0};
    private static final int X_SQUARES = 0;
    private static final int Y_SQUARES = 32;
    private static final int Z_SQUARES = 64;
    private static final int SQUARES = 96;

    static {
        for (int i = 0; i < 8; i++) {
            CORNER_OFFSETS[i] = ((i >> 1 & 1) * PADDED + (i & 1)) * PADDED + (i >> 2 & 1);
        }
    }

    private BlockBiomes26_4() {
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
        final double[] squares = new double[SQUARES];
        // Which groups of eight cells have more than one biome, and the cells the blocks between them need the offsets of
        final boolean[] mixedCorners = new boolean[CORNERS_COUNT];
        final boolean[] neededFiddles = new boolean[PADDED_COUNT];
        // The different biomes of the cells, and which of them every cell and block has
        final int[] biomes = new int[PADDED_COUNT];
        final byte[] cellBiomes = new byte[PADDED_COUNT];
        final byte[] blockBiomeIndexes = new byte[ChunkSection.SIZE];
        final int[] paletteIndexes = new int[PADDED_COUNT];
        final byte[] indexes = new byte[ChunkSection.SIZE];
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

            final int minCellY = (minSection + section) << 2;
            final int biomeCount = fillCellBiomes(cells, biomes, cellBiomes);
            fillMixedCorners(cellBiomes, mixedCorners, neededFiddles);
            fillFiddles(seed, minCellX, minCellY, minCellZ, neededFiddles, fiddleX, fiddleY, fiddleZ);
            fillBlockBiomes(cellBiomes, mixedCorners, fiddleX, fiddleY, fiddleZ, squares, blockBiomeIndexes);
            blockBiomes[section] = palette(biomes, biomeCount, blockBiomeIndexes, paletteIndexes, indexes);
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

    /**
     * Returns whether any of the cells a neighbouring chunk reads from a chunk differ between two versions of its cells.
     * Only then do the block biomes of that neighbour change with them.
     *
     * @param oldCells previous biome cell palettes of the chunk
     * @param newCells new biome cell palettes of the chunk
     * @param offsetX  x offset of the neighbour, -1 to 1
     * @param offsetZ  z offset of the neighbour, -1 to 1
     * @return true if the block biomes of the neighbour have to be resolved again
     */
    public static boolean bordersChanged(final DataPalette[] oldCells, final DataPalette[] newCells, final int offsetX, final int offsetZ) {
        if (oldCells.length != newCells.length) {
            return true;
        }

        for (int section = 0; section < newCells.length; section++) {
            final DataPalette oldSection = oldCells[section];
            final DataPalette newSection = newCells[section];
            if (oldSection.size() == 1 && newSection.size() == 1) {
                if (oldSection.idByIndex(0) != newSection.idByIndex(0)) {
                    return true;
                }
                continue;
            }

            for (int y = 0; y < CELLS; y++) {
                for (int i = 0; i < CELLS; i++) {
                    // Cells of the chunk next to the neighbour
                    final int x = offsetX == 0 ? i : offsetX < 0 ? 0 : CELLS - 1;
                    final int z = offsetZ == 0 ? i : offsetZ < 0 ? 0 : CELLS - 1;
                    final int index = y << 4 | z << 2 | x;
                    if (oldSection.idAt(index) != newSection.idAt(index)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * Numbers the different biomes of the cells in the order they first appear in them.
     *
     * @param cells      biome of every cell
     * @param biomes     filled with the different biomes
     * @param cellBiomes filled with the number of the biome of every cell
     * @return number of different biomes
     */
    private static int fillCellBiomes(final int[] cells, final int[] biomes, final byte[] cellBiomes) {
        int count = 0;
        for (int cell = 0; cell < PADDED_COUNT; cell++) {
            final int biome = cells[cell];
            int index = 0;
            while (index < count && biomes[index] != biome) {
                index++;
            }
            if (index == count) {
                biomes[count++] = biome;
            }
            cellBiomes[cell] = (byte) index;
        }
        return count;
    }

    /**
     * Finds the groups of eight cells that do not all have the same biome, as only the blocks between those need the offsets
     * of the cells.
     *
     * @param cellBiomes    number of the biome of every cell
     * @param mixedCorners  filled with whether the cells of each group differ, by the group's corner with the lowest coordinates
     * @param neededFiddles filled with whether the offsets of each cell are needed
     */
    private static void fillMixedCorners(final byte[] cellBiomes, final boolean[] mixedCorners, final boolean[] neededFiddles) {
        Arrays.fill(neededFiddles, false);
        int index = 0;
        for (int parentY = -1; parentY < CELLS; parentY++) {
            for (int parentZ = -1; parentZ < CELLS; parentZ++) {
                for (int parentX = -1; parentX < CELLS; parentX++) {
                    final int corner = ((parentY + 1) * PADDED + parentZ + 1) * PADDED + parentX + 1;
                    final byte first = cellBiomes[corner];
                    boolean uniform = true;
                    for (int i = 1; i < 8 && uniform; i++) {
                        uniform = cellBiomes[corner + CORNER_OFFSETS[i]] == first;
                    }

                    mixedCorners[index++] = !uniform;
                    if (!uniform) {
                        for (int i = 0; i < 8; i++) {
                            neededFiddles[corner + CORNER_OFFSETS[i]] = true;
                        }
                    }
                }
            }
        }
    }

    /**
     * Resolves the biome of every block, as the number {@link #fillCellBiomes} gave the biome of the cell it takes it from.
     * Blocks are walked by the eight cells around them, as all blocks between the same cells only differ in how far they are
     * into the cell on each axis.
     */
    private static void fillBlockBiomes(final byte[] cellBiomes, final boolean[] mixedCorners, final double[] fiddleX, final double[] fiddleY,
                                        final double[] fiddleZ, final double[] squares, final byte[] blockBiomes) {
        final double[] partial = new double[8];
        int index = 0;
        for (int parentY = -1; parentY < CELLS; parentY++) {
            final int minY = Math.max(0, (parentY << 2) + 2);
            final int maxY = Math.min(16, (parentY << 2) + 6);
            for (int parentZ = -1; parentZ < CELLS; parentZ++) {
                final int minZ = Math.max(0, (parentZ << 2) + 2);
                final int maxZ = Math.min(16, (parentZ << 2) + 6);
                for (int parentX = -1; parentX < CELLS; parentX++) {
                    final int minX = Math.max(0, (parentX << 2) + 2);
                    final int maxX = Math.min(16, (parentX << 2) + 6);

                    // Index of the corner with the lowest coordinates, the other corners are one cell further on each axis
                    final int corner = ((parentY + 1) * PADDED + parentZ + 1) * PADDED + parentX + 1;
                    if (!mixedCorners[index++]) {
                        final byte first = cellBiomes[corner];
                        for (int y = minY; y < maxY; y++) {
                            for (int z = minZ; z < maxZ; z++) {
                                final int row = y << 8 | z << 4;
                                for (int x = minX; x < maxX; x++) {
                                    blockBiomes[row | x] = first;
                                }
                            }
                        }
                        continue;
                    }

                    // Squared distance on each axis to every corner, for each of the four positions a block can have in a cell
                    for (int i = 0; i < 8; i++) {
                        final int cell = corner + CORNER_OFFSETS[i];
                        for (int fract = 0; fract < 4; fract++) {
                            final double distanceX = (i & 4) == 0 ? FRACTS[fract] : FRACTS[fract] - 1.0;
                            final double distanceY = (i & 2) == 0 ? FRACTS[fract] : FRACTS[fract] - 1.0;
                            final double distanceZ = (i & 1) == 0 ? FRACTS[fract] : FRACTS[fract] - 1.0;
                            squares[X_SQUARES + i * 4 + fract] = square(distanceX + fiddleX[cell]);
                            squares[Y_SQUARES + i * 4 + fract] = square(distanceY + fiddleY[cell]);
                            squares[Z_SQUARES + i * 4 + fract] = square(distanceZ + fiddleZ[cell]);
                        }
                    }

                    for (int y = minY; y < maxY; y++) {
                        final int fractY = (y - 2) & 3;
                        for (int z = minZ; z < maxZ; z++) {
                            final int fractZ = (z - 2) & 3;
                            // Added up in the same order as vanilla, z and y first, so the distances are exactly the same
                            for (int i = 0; i < 8; i++) {
                                partial[i] = squares[Z_SQUARES + i * 4 + fractZ] + squares[Y_SQUARES + i * 4 + fractY];
                            }

                            final int row = y << 8 | z << 4;
                            for (int x = minX; x < maxX; x++) {
                                final int fractX = (x - 2) & 3;
                                int closest = 0;
                                double closestDistance = Double.POSITIVE_INFINITY;
                                for (int i = 0; i < 8; i++) {
                                    final double distance = partial[i] + squares[X_SQUARES + i * 4 + fractX];
                                    if (closestDistance > distance) {
                                        closest = i;
                                        closestDistance = distance;
                                    }
                                }
                                blockBiomes[row | x] = cellBiomes[corner + CORNER_OFFSETS[closest]];
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Builds the palette of a section from the biome of every block, with the biomes in the order they first appear.
     *
     * @param biomes            the different biomes of the cells
     * @param biomeCount        number of different biomes
     * @param blockBiomes       number of the biome of every block
     * @param paletteIndexes    filled with the palette index of every biome number
     * @param indexes           filled with the palette index of every block, unless they are the same as its biome numbers
     */
    private static DataPalette palette(final int[] biomes, final int biomeCount, final byte[] blockBiomes, final int[] paletteIndexes, final byte[] indexes) {
        Arrays.fill(paletteIndexes, 0, biomeCount, -1);
        int size = 0;
        boolean sameOrder = true;
        // Only up to the first block of the last biome to show up, usually well before the end
        for (int i = 0; i < ChunkSection.SIZE && size < biomeCount; i++) {
            final int biome = blockBiomes[i] & 0xFF;
            if (paletteIndexes[biome] == -1) {
                sameOrder &= biome == size;
                paletteIndexes[biome] = size++;
            }
        }

        final int[] paletteIds = new int[size];
        for (int biome = 0; biome < biomeCount; biome++) {
            if (paletteIndexes[biome] != -1) {
                paletteIds[paletteIndexes[biome]] = biomes[biome];
            }
        }
        final DataPaletteImpl palette = new DataPaletteImpl(ChunkSection.SIZE, size);
        for (int i = 0; i < size; i++) {
            palette.addId(paletteIds[i]);
        }
        if (size == 1) {
            return palette;
        }

        // Biomes that showed up in the order they are numbered in keep their numbers, which are then the palette indexes
        final byte[] values;
        if (sameOrder) {
            values = blockBiomes;
        } else {
            for (int i = 0; i < ChunkSection.SIZE; i++) {
                indexes[i] = (byte) paletteIndexes[blockBiomes[i] & 0xFF];
            }
            values = indexes;
        }

        // Packed with the bits the palette is written with, so writing it does not pack it again
        final int bitsPerValue = Math.max(1, MathUtil.ceilLog2(size));
        final int valuesPerLong = 64 / bitsPerValue;
        final long[] packed = new long[(ChunkSection.SIZE + valuesPerLong - 1) / valuesPerLong];
        CompactArrayUtil.packWithPadding(values, packed, bitsPerValue);
        palette.setPaletteIndexes(packed, bitsPerValue, valuesPerLong);
        return palette;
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

    private static void fillFiddles(final long seed, final int minCellX, final int minCellY, final int minCellZ, final boolean[] needed,
                                    final double[] fiddleX, final double[] fiddleY, final double[] fiddleZ) {
        int index = -1;
        for (int y = minCellY - 1; y <= minCellY + CELLS; y++) {
            for (int z = minCellZ - 1; z <= minCellZ + CELLS; z++) {
                for (int x = minCellX - 1; x <= minCellX + CELLS; x++) {
                    index++;
                    if (!needed[index]) {
                        continue;
                    }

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

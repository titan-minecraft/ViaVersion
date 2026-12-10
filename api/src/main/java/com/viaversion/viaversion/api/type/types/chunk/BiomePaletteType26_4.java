/*
 * This file is part of ViaVersion - https://github.com/ViaVersion/ViaVersion
 * Copyright (C) 2016-2026 ViaVersion and contributors
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */
package com.viaversion.viaversion.api.type.types.chunk;

import com.viaversion.viaversion.api.minecraft.chunks.ChunkSection;
import com.viaversion.viaversion.api.minecraft.chunks.DataPalette;
import com.viaversion.viaversion.api.minecraft.chunks.DataPaletteImpl;
import com.viaversion.viaversion.api.type.Types;
import com.viaversion.viaversion.api.type.types.LongArrayType;
import com.viaversion.viaversion.api.type.types.VarIntType;
import com.viaversion.viaversion.util.CompactArrayUtil;
import com.viaversion.viaversion.util.MathUtil;
import io.netty.buffer.ByteBuf;

/**
 * Biome palette as of 26.4: one biome per block instead of one per 4x4x4 cell.
 * Up to 8 bits per value use a local palette, anything above the global one.
 */
public final class BiomePaletteType26_4 extends PaletteTypeBase {

    public static final int SIZE = ChunkSection.SIZE;
    private static final int HIGHEST_LOCAL_BITS = 8;
    private final int globalPaletteBits;

    public BiomePaletteType26_4(final int globalPaletteBits) {
        this.globalPaletteBits = globalPaletteBits;
    }

    @Override
    public DataPalette read(final ByteBuf buffer) {
        int bitsPerValue = buffer.readByte();
        final DataPaletteImpl palette;
        if (bitsPerValue == 0) {
            // Single value storage
            palette = new DataPaletteImpl(SIZE, 1);
            palette.addId(Types.VAR_INT.readPrimitive(buffer));
            return palette;
        }

        final boolean global = bitsPerValue < 0 || bitsPerValue > HIGHEST_LOCAL_BITS;
        if (global) {
            bitsPerValue = globalPaletteBits;
            palette = new DataPaletteImpl(SIZE);
        } else {
            final int paletteLength = Types.VAR_INT.readPrimitive(buffer);
            palette = new DataPaletteImpl(SIZE, paletteLength);
            for (int i = 0; i < paletteLength; i++) {
                palette.addId(Types.VAR_INT.readPrimitive(buffer));
            }
        }

        final int valuesPerLong = (char) (64 / bitsPerValue);
        final int expectedLength = (SIZE + valuesPerLong - 1) / valuesPerLong;
        final long[] values = LongArrayType.readFixedLength(buffer, expectedLength);
        if (global) {
            CompactArrayUtil.iterateCompactArrayWithPadding(bitsPerValue, SIZE, values, palette::setIdAt);
        } else {
            palette.setPaletteIndexes(values, bitsPerValue, valuesPerLong);
        }
        return palette;
    }

    @Override
    public void write(final ByteBuf buffer, final DataPalette palette) {
        final int size = palette.size();
        if (size == 1) {
            // Single value palette
            buffer.writeByte(0); // 0 bit storage
            Types.VAR_INT.writePrimitive(buffer, palette.idByIndex(0));
            return;
        }

        final int bitsPerValue = bitsPerValue(size);
        final boolean global = bitsPerValue > HIGHEST_LOCAL_BITS;
        buffer.writeByte(bitsPerValue);
        if (!global) {
            Types.VAR_INT.writePrimitive(buffer, size);
            for (int i = 0; i < size; i++) {
                Types.VAR_INT.writePrimitive(buffer, palette.idByIndex(i));
            }
        }

        LongArrayType.writeFixedLength(buffer, palette.createPackedValues(bitsPerValue, SIZE, global));
    }

    private int bitsPerValue(final int size) {
        final int bitsPerValue = Math.max(1, MathUtil.ceilLog2(size));
        return bitsPerValue > HIGHEST_LOCAL_BITS ? Math.max(globalPaletteBits, HIGHEST_LOCAL_BITS + 1) : bitsPerValue;
    }

    @Override
    public int serializedSize(final DataPalette palette) {
        final int size = palette.size();
        if (size == 1) {
            return Byte.BYTES + VarIntType.varIntLength(palette.idByIndex(0));
        }

        final int bitsPerValue = bitsPerValue(size);
        int serializedTypesSize = 0;
        if (bitsPerValue <= HIGHEST_LOCAL_BITS) {
            serializedTypesSize = VarIntType.varIntLength(size);
            for (int i = 0; i < size; i++) {
                serializedTypesSize += VarIntType.varIntLength(palette.idByIndex(i));
            }
        }

        final int valuesPerLong = 64 / bitsPerValue;
        final int values = (SIZE + valuesPerLong - 1) / valuesPerLong;
        return Byte.BYTES + serializedTypesSize + Long.BYTES * values;
    }
}

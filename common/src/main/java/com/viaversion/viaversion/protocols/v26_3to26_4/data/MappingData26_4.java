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

import com.viaversion.nbt.tag.CompoundTag;
import com.viaversion.viaversion.api.data.MappingDataBase;
import com.viaversion.viaversion.api.data.MappingDataLoader;
import com.viaversion.viaversion.api.data.Mappings;
import org.checkerframework.checker.nullness.qual.Nullable;

public final class MappingData26_4 extends MappingDataBase {

    private CompoundTag registries;
    private Mappings fluidMappings;

    public MappingData26_4() {
        super("26.3", "26.4");
    }

    @Override
    protected void loadExtras(final CompoundTag data) {
        registries = MappingDataLoader.INSTANCE.loadNBTFromFile("registries-26.4.nbt");

        // Flowing and still fluids were merged
        fluidMappings = loadMappings(data, "fluids");
    }

    /**
     * Returns the vanilla registry entries a 26.4 client cannot do without and older servers do not send, by registry key.
     * These are all entries of the newly synchronized registries, and the new entries of other registries its items refer to.
     *
     * @return registry entries by registry key and entry key
     */
    public CompoundTag registries() {
        return registries;
    }

    /**
     * Returns the vanilla entries of the block sound set registry, which is synchronized as of 26.4.
     *
     * @return block sound set registry entries by key
     */
    public CompoundTag blockSoundSetRegistry() {
        return registries.getCompoundTag("block_sound_set");
    }

    public @Nullable Mappings fluidMappings() {
        return fluidMappings;
    }
}

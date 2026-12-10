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

import com.viaversion.nbt.tag.CompoundTag;
import com.viaversion.viaversion.api.data.Mappings;
import com.viaversion.viaversion.api.minecraft.RegistryType;
import com.viaversion.viaversion.api.minecraft.TagData;
import com.viaversion.viaversion.api.protocol.packet.PacketWrapper;
import com.viaversion.viaversion.api.type.Types;
import com.viaversion.viaversion.protocols.v26_2to26_3.packet.ClientboundPacket26_3;
import com.viaversion.viaversion.protocols.v26_3to26_4.Protocol26_3To26_4;
import com.viaversion.viaversion.rewriter.IdRewriteFunction;
import com.viaversion.viaversion.rewriter.TagRewriter;
import com.viaversion.viaversion.util.Key;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.ints.IntSet;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.checkerframework.checker.nullness.qual.Nullable;

public final class TagRewriter26_4 extends TagRewriter<ClientboundPacket26_3> {

    private static final String BLOCK_SOUND_SET_REGISTRY = "block_sound_set";
    private static final String SOUNDS_WOODEN_TAG = "minecraft:sounds_wooden";
    // What used to be a check for the wood sound type
    private static final String[] WOODEN_BLOCK_SOUND_SETS = {"wood", "nether_wood", "stem", "cherry_wood", "bamboo_wood"};
    private static final Map<String, String[]> ENTITY_TAG_NAMES = Map.of(
        "freeze_immune_entity_types", new String[]{"minecraft:immune_to_freezing"},
        "ignores_poison_and_regen", new String[]{"minecraft:immune_to_poison", "minecraft:immune_to_regeneration"}
    );
    private final Protocol26_3To26_4 protocol;
    private int[] woodenBlockSoundSetIds;

    public TagRewriter26_4(final Protocol26_3To26_4 protocol) {
        super(protocol);
        this.protocol = protocol;
    }

    @Override
    public void onMappingDataLoaded() {
        super.onMappingDataLoaded();

        // Ids of the registry entries the way they are sent to the client
        final CompoundTag blockSoundSets = Protocol26_3To26_4.MAPPINGS.blockSoundSetRegistry();
        final List<String> keys = new ArrayList<>(blockSoundSets.size());
        for (final String key : blockSoundSets.keySet()) {
            keys.add(Key.stripMinecraftNamespace(key));
        }

        final IntList ids = new IntArrayList(WOODEN_BLOCK_SOUND_SETS.length);
        for (final String key : WOODEN_BLOCK_SOUND_SETS) {
            final int id = keys.indexOf(key);
            if (id != -1) {
                ids.add(id);
            }
        }
        woodenBlockSoundSetIds = ids.toIntArray();
    }

    @Override
    public void handleGeneric(final PacketWrapper wrapper) {
        super.handleGeneric(wrapper);

        // The registry is new and so are its tags
        wrapper.set(Types.VAR_INT, 0, wrapper.get(Types.VAR_INT, 0) + 1);
        wrapper.write(Types.STRING, BLOCK_SOUND_SET_REGISTRY);
        wrapper.write(Types.VAR_INT, 1);
        wrapper.write(Types.STRING, SOUNDS_WOODEN_TAG);
        wrapper.write(Types.VAR_INT_ARRAY_PRIMITIVE, woodenBlockSoundSetIds.clone());
    }

    @Override
    public void handle(final PacketWrapper wrapper, final RegistryType registryType) {
        if (registryType != RegistryType.FLUID && registryType != RegistryType.ENTITY) {
            super.handle(wrapper, registryType);
            return;
        }

        final IdRewriteFunction rewriteFunction = getRewriter(registryType);
        final int tagsSize = wrapper.read(Types.VAR_INT);
        final List<TagData> tags = new ArrayList<>(tagsSize + 2);
        final Set<String> currentTags = new HashSet<>(tagsSize + 2);
        for (int i = 0; i < tagsSize; i++) {
            final String key = wrapper.read(Types.STRING);
            int[] ids = wrapper.read(Types.VAR_INT_ARRAY_PRIMITIVE);
            if (rewriteFunction != null) {
                // Several ids can end up as the same one, such as the flowing and still variant of a fluid
                final IntSet mappedIds = new IntLinkedOpenHashSet(ids.length);
                for (final int id : ids) {
                    final int mappedId = rewriteFunction.rewrite(id);
                    if (mappedId != -1) {
                        mappedIds.add(mappedId);
                    }
                }
                ids = mappedIds.toIntArray();
            }

            final String[] newNames = registryType == RegistryType.ENTITY ? ENTITY_TAG_NAMES.get(Key.stripMinecraftNamespace(key)) : null;
            if (newNames == null) {
                tags.add(new TagData(key, ids));
                currentTags.add(Key.stripMinecraftNamespace(key));
                continue;
            }

            for (final String newName : newNames) {
                tags.add(new TagData(newName, ids.clone()));
                currentTags.add(Key.stripMinecraftNamespace(newName));
            }
        }

        final List<TagData> newTags = getNewTags(registryType);
        if (newTags != null) {
            for (final TagData tag : newTags) {
                if (!currentTags.contains(Key.stripMinecraftNamespace(tag.identifier()))) {
                    tags.add(tag);
                }
            }
        }

        wrapper.write(Types.VAR_INT, tags.size());
        for (final TagData tag : tags) {
            wrapper.write(Types.STRING, tag.identifier());
            wrapper.write(Types.VAR_INT_ARRAY_PRIMITIVE, tag.entries());
        }
    }

    @Override
    public @Nullable IdRewriteFunction getRewriter(final RegistryType tagType) {
        if (tagType == RegistryType.FLUID) {
            final Mappings fluidMappings = Protocol26_3To26_4.MAPPINGS.fluidMappings();
            return fluidMappings != null ? fluidMappings::getNewId : null;
        }
        return super.getRewriter(tagType);
    }
}

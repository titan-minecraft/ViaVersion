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

import com.viaversion.viaversion.api.protocol.packet.PacketWrapper;
import com.viaversion.viaversion.api.type.Types;
import com.viaversion.viaversion.protocols.v26_2to26_3.packet.ClientboundPacket26_3;
import com.viaversion.viaversion.protocols.v26_3to26_4.Protocol26_3To26_4;
import com.viaversion.viaversion.rewriter.CommandRewriter;
import com.viaversion.viaversion.util.Key;
import java.util.Arrays;
import java.util.Set;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Arguments and suggestion providers are serialized through registries as of 26.4.
 */
public final class CommandRewriter26_4 extends CommandRewriter<ClientboundPacket26_3> {

    private static final String[] STRING_ARGUMENT_TYPES = {"word", "quoted_string", "greedy_string"};
    private static final String[] SUGGESTION_TYPES = {"ask_server", "available_sounds", "summonable_entities", "post_effects"};
    private static final Set<String> CENTERED_POSITION_ARGUMENT_TYPES = Set.of("vec2", "vec3");
    private static final Set<String> CONTEXT_ARGUMENT_TYPES = Set.of(
        "loot_table", "loot_predicate", "loot_modifier", "context_float_provider", "context_int_provider", "slot_source"
    );
    // Ids in the context key set registry
    private static final int CHEST_CONTEXT_KEY_SET = 2;
    private static final int COMMAND_PREDICATE_CONTEXT_KEY_SET = 3;
    private static final int COMMAND_MODIFIER_CONTEXT_KEY_SET = 4;
    private static final int COMMAND_SLOT_SOURCE_CONTEXT_KEY_SET = 5;
    private static final int COMMAND_COMPUTE_DEFAULT_CONTEXT_KEY_SET = 6;
    private static final int COMMAND_COMPUTE_POSITION_CONTEXT_KEY_SET = 7;
    private static final int COMMAND_COMPUTE_ENTITY_CONTEXT_KEY_SET = 8;
    private static final int FISHING_CONTEXT_KEY_SET = 11;
    private static final byte ARGUMENT_NODE = 2;
    private static final byte REDIRECT_FLAG = 0x08;
    private static final byte CUSTOM_SUGGESTIONS_FLAG = 0x10;

    public CommandRewriter26_4(final Protocol26_3To26_4 protocol) {
        super(protocol);
    }

    @Override
    public void handle1_19(final PacketWrapper wrapper) {
        final int size = wrapper.passthrough(Types.VAR_INT);
        // Which context an argument uses depends on the command it is part of
        final String[] names = new String[size];
        final int[] parents = new int[size];
        Arrays.fill(parents, -1);
        for (int i = 0; i < size; i++) {
            final byte flags = wrapper.passthrough(Types.BYTE);
            for (final int child : wrapper.passthrough(Types.VAR_INT_ARRAY_PRIMITIVE)) {
                if (child >= 0 && child < size && parents[child] == -1) {
                    parents[child] = i;
                }
            }
            if ((flags & REDIRECT_FLAG) != 0) {
                wrapper.passthrough(Types.VAR_INT); // Redirect node index
            }

            final byte nodeType = (byte) (flags & 0x03);
            if (nodeType == 0) {
                continue;
            }

            names[i] = wrapper.passthrough(Types.STRING);
            if (nodeType != ARGUMENT_NODE) {
                continue;
            }

            final int argumentTypeId = wrapper.read(Types.VAR_INT);
            final String namespacedArgumentType = argumentType(argumentTypeId);
            if (namespacedArgumentType == null) {
                // Unknown argument types fail the registry lookup of the client now, they can only be replaced
                wrapper.write(Types.VAR_INT, mappedArgumentTypeId("greedy_string"));
            } else {
                handleArgument(wrapper, namespacedArgumentType, Key.stripMinecraftNamespace(namespacedArgumentType), parentName(names, parents, i, 1), parentName(names, parents, i, 2));
            }

            if ((flags & CUSTOM_SUGGESTIONS_FLAG) != 0) {
                final String suggestionType = Key.stripMinecraftNamespace(wrapper.read(Types.STRING));
                wrapper.write(Types.VAR_INT, suggestionTypeId(suggestionType));
            }
        }

        wrapper.passthrough(Types.VAR_INT); // Root node index
    }

    private void handleArgument(
        final PacketWrapper wrapper, final String namespacedArgumentType, final String argumentType,
        @Nullable final String parentName, @Nullable final String grandparentName
    ) {
        if (argumentType.equals("brigadier:string")) {
            // One argument type per string type instead of a property
            final int stringType = wrapper.read(Types.VAR_INT);
            final String mappedArgumentType = stringType >= 0 && stringType < STRING_ARGUMENT_TYPES.length ? STRING_ARGUMENT_TYPES[stringType] : "greedy_string";
            wrapper.write(Types.VAR_INT, mappedArgumentTypeId(mappedArgumentType));
            return;
        }

        wrapper.write(Types.VAR_INT, mappedArgumentTypeId(handleArgumentType(namespacedArgumentType)));
        if (argumentType.equals("time")) {
            // Now sent as bounds with a set of optional values
            final int min = wrapper.read(Types.INT);
            wrapper.write(Types.BYTE, (byte) 0x01); // Has min
            wrapper.write(Types.INT, min);
        } else if (CENTERED_POSITION_ARGUMENT_TYPES.contains(argumentType)) {
            wrapper.write(Types.BOOLEAN, true); // Center integer coordinates, which older clients always do
        } else if (CONTEXT_ARGUMENT_TYPES.contains(argumentType)) {
            wrapper.write(Types.VAR_INT, contextKeySetId(argumentType, parentName, grandparentName));
        } else {
            handleArgument(wrapper, namespacedArgumentType);
        }
    }

    /**
     * Returns the id of the context key set vanilla gives an argument type, which depends on the command using it.
     * Clients only store it, the server validates the argument against it.
     *
     * @param argumentType    argument type without namespace
     * @param parentName      name of the parent node if known
     * @param grandparentName name of the parent of the parent node if known
     * @return context key set id
     */
    public static int contextKeySetId(final String argumentType, @Nullable final String parentName, @Nullable final String grandparentName) {
        return switch (argumentType) {
            case "loot_table" -> "fish".equals(parentName) ? FISHING_CONTEXT_KEY_SET : CHEST_CONTEXT_KEY_SET;
            case "loot_predicate" -> COMMAND_PREDICATE_CONTEXT_KEY_SET;
            case "loot_modifier" -> COMMAND_MODIFIER_CONTEXT_KEY_SET;
            case "slot_source" -> COMMAND_SLOT_SOURCE_CONTEXT_KEY_SET;
            default -> {
                // The float and int providers of the compute subcommands, under a float or integer node
                if ("computePos".equals(grandparentName)) {
                    yield COMMAND_COMPUTE_POSITION_CONTEXT_KEY_SET;
                } else if ("computeTarget".equals(grandparentName)) {
                    yield COMMAND_COMPUTE_ENTITY_CONTEXT_KEY_SET;
                }
                yield COMMAND_COMPUTE_DEFAULT_CONTEXT_KEY_SET;
            }
        };
    }

    private static @Nullable String parentName(final String[] names, final int[] parents, final int node, final int levels) {
        int parent = node;
        for (int i = 0; i < levels && parent != -1; i++) {
            parent = parents[parent];
        }
        return parent != -1 ? names[parent] : null;
    }

    private int suggestionTypeId(final String suggestionType) {
        for (int i = 0; i < SUGGESTION_TYPES.length; i++) {
            if (SUGGESTION_TYPES[i].equals(suggestionType)) {
                return i;
            }
        }
        return 0; // Unknown providers have always been asked from the server
    }
}

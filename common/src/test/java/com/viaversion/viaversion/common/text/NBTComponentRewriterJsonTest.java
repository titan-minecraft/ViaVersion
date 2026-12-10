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
package com.viaversion.viaversion.common.text;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.viaversion.viaversion.api.Via;
import com.viaversion.viaversion.api.connection.UserConnection;
import com.viaversion.viaversion.common.PlatformTestBase;
import com.viaversion.viaversion.connection.UserConnectionImpl;
import com.viaversion.viaversion.protocols.v1_21_5to1_21_6.packet.ClientboundPacket1_21_6;
import com.viaversion.viaversion.protocols.v1_21_7to1_21_9.Protocol1_21_7To1_21_9;
import com.viaversion.viaversion.protocols.v26_2to26_3.Protocol26_2To26_3;
import com.viaversion.viaversion.rewriter.text.NBTComponentRewriter;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Json components (e.g. the login disconnect message) passing through the nbt component rewriter.
 */
class NBTComponentRewriterJsonTest extends PlatformTestBase {

    private static Protocol1_21_7To1_21_9 protocol;
    private static NBTComponentRewriter<ClientboundPacket1_21_6> rewriter;
    private static UserConnection connection;

    @BeforeAll
    static void setup() {
        protocol = Via.getManager().getProtocolManager().getProtocol(Protocol1_21_7To1_21_9.class);
        connection = new UserConnectionImpl(null);
        // Maps a translation key, so we can see whether nested text has been processed
        rewriter = new NBTComponentRewriter<>(protocol) {
            @Override
            protected @Nullable String mappedTranslationKey(final String translationKey) {
                return translationKey.equals("old.key") ? "new.key" : null;
            }
        };
    }

    @Test
    void testNoHoverEvent() {
        assertProcessed(rewriter,
            "{\"text\":\"You are banned\",\"color\":\"red\",\"extra\":[{\"translate\":\"old.key\"}]}",
            "{\"text\":\"You are banned\",\"color\":\"red\",\"extra\":[{\"translate\":\"new.key\"}]}");
    }

    @Test
    void testShowText() {
        assertProcessed(rewriter,
            "{\"text\":\"You are banned\",\"hover_event\":{\"action\":\"show_text\",\"value\":{\"translate\":\"old.key\",\"color\":\"yellow\"}}}",
            "{\"text\":\"You are banned\",\"hover_event\":{\"action\":\"show_text\",\"value\":{\"translate\":\"new.key\",\"color\":\"yellow\"}}}");
        assertProcessed(rewriter,
            "{\"text\":\"You are banned\",\"hover_event\":{\"action\":\"show_text\",\"value\":\"Reason: spamming\"}}",
            "{\"text\":\"You are banned\",\"hover_event\":{\"action\":\"show_text\",\"value\":\"Reason: spamming\"}}");
    }

    @Test
    void testNestedHoverEvents() {
        assertProcessed(rewriter,
            "{\"text\":\"Banned: \",\"extra\":[{\"text\":\"[details]\",\"hover_event\":{\"action\":\"show_text\",\"value\":{\"text\":\"By \",\"extra\":["
                + "{\"text\":\"Moderator\",\"hover_event\":{\"action\":\"show_text\",\"value\":{\"translate\":\"old.key\"}}}]}}},\" (appeal)\"]}",
            "{\"text\":\"Banned: \",\"extra\":[{\"text\":\"[details]\",\"hover_event\":{\"action\":\"show_text\",\"value\":{\"text\":\"By \",\"extra\":["
                + "{\"text\":\"Moderator\",\"hover_event\":{\"action\":\"show_text\",\"value\":{\"translate\":\"new.key\"}}}]}}},\" (appeal)\"]}");
    }

    @Test
    void testLegacyHoverEventIgnored() {
        // Pre-1.21.5 shape, not read by this rewriter
        assertProcessed(rewriter,
            "{\"text\":\"x\",\"hoverEvent\":{\"action\":\"show_text\",\"contents\":{\"translate\":\"old.key\"}}}",
            "{\"text\":\"x\",\"hoverEvent\":{\"action\":\"show_text\",\"contents\":{\"translate\":\"old.key\"}}}");
    }

    @Test
    void testShowEntity() {
        assertProcessed(rewriter,
            "{\"text\":\"x\",\"hover_event\":{\"action\":\"show_entity\",\"id\":\"minecraft:pig\",\"uuid\":[1,2,3,4],\"name\":{\"translate\":\"old.key\"}}}",
            "{\"text\":\"x\",\"hover_event\":{\"action\":\"show_entity\",\"id\":\"minecraft:pig\",\"uuid\":[1,2,3,4],\"name\":{\"translate\":\"new.key\"}}}");
    }

    @Test
    void testShowItem() {
        // chain was renamed to iron_chain in 1.21.9; components are left untouched
        assertProcessed(rewriter,
            "{\"text\":\"x\",\"hover_event\":{\"action\":\"show_item\",\"id\":\"minecraft:chain\",\"count\":2,\"components\":{\"minecraft:custom_name\":{\"text\":\"Ban Hammer\"}}}}",
            "{\"text\":\"x\",\"hover_event\":{\"action\":\"show_item\",\"id\":\"minecraft:iron_chain\",\"count\":2,\"components\":{\"minecraft:custom_name\":{\"text\":\"Ban Hammer\"}}}}");
        assertProcessed(rewriter,
            "{\"text\":\"x\",\"hover_event\":{\"action\":\"show_item\",\"id\":\"minecraft:diamond_sword\"}}",
            "{\"text\":\"x\",\"hover_event\":{\"action\":\"show_item\",\"id\":\"minecraft:diamond_sword\"}}");
    }

    @Test
    void testClickEventKept() {
        assertProcessed(rewriter,
            "{\"text\":\"x\",\"click_event\":{\"action\":\"open_url\",\"url\":\"https://example.invalid\"},\"hover_event\":{\"action\":\"show_text\",\"value\":\"Click to appeal\"}}",
            "{\"text\":\"x\",\"click_event\":{\"action\":\"open_url\",\"url\":\"https://example.invalid\"},\"hover_event\":{\"action\":\"show_text\",\"value\":\"Click to appeal\"}}");
    }

    @Test
    void testMalformedHoverEvents() {
        assertProcessed(rewriter,
            "{\"text\":\"x\",\"hover_event\":{\"value\":\"no action\"}}",
            "{\"text\":\"x\",\"hover_event\":{\"value\":\"no action\"}}");
        assertProcessed(rewriter,
            "{\"text\":\"x\",\"hover_event\":{\"action\":\"show_entity\"}}",
            "{\"text\":\"x\",\"hover_event\":{\"action\":\"show_entity\"}}");
        assertProcessed(rewriter,
            "{\"text\":\"x\",\"hover_event\":{\"action\":\"show_item\"}}",
            "{\"text\":\"x\",\"hover_event\":{\"action\":\"show_item\"}}");
    }

    @Test
    void testProtocolRewriters() {
        // The rewriters registered for the login disconnect packet
        final String showText = "{\"text\":\"You are banned\",\"hover_event\":{\"action\":\"show_text\",\"value\":{\"text\":\"Reason: spamming\"}}}";
        assertProcessed(protocol.getComponentRewriter(), showText, showText);
        assertProcessed(Via.getManager().getProtocolManager().getProtocol(Protocol26_2To26_3.class).getComponentRewriter(), showText, showText);

        assertProcessed(protocol.getComponentRewriter(),
            "{\"text\":\"x\",\"hover_event\":{\"action\":\"show_item\",\"id\":\"minecraft:chain\",\"count\":1}}",
            "{\"text\":\"x\",\"hover_event\":{\"action\":\"show_item\",\"id\":\"minecraft:iron_chain\",\"count\":1}}");
    }

    private static void assertProcessed(final NBTComponentRewriter<?> rewriter, final String input, final String expected) {
        final JsonElement processed = rewriter.processText(connection, input);
        Assertions.assertEquals(JsonParser.parseString(expected), processed);
    }
}

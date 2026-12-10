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
import com.viaversion.viaversion.api.protocol.Protocol;
import com.viaversion.viaversion.api.protocol.packet.Direction;
import com.viaversion.viaversion.api.protocol.packet.PacketWrapper;
import com.viaversion.viaversion.api.protocol.packet.State;
import com.viaversion.viaversion.api.type.Types;
import com.viaversion.viaversion.common.PlatformTestBase;
import com.viaversion.viaversion.connection.UserConnectionImpl;
import com.viaversion.viaversion.protocols.base.ClientboundLoginPackets;
import com.viaversion.viaversion.protocols.v1_21_4to1_21_5.Protocol1_21_4To1_21_5;
import com.viaversion.viaversion.protocols.v1_21_5to1_21_6.Protocol1_21_5To1_21_6;
import java.util.List;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * Login disconnect messages are json on both sides of 1.21.4->1.21.5, but hover and click events changed their format.
 */
class LoginDisconnect1_21_5Test extends PlatformTestBase {

    @Test
    void testPlainText() throws Exception {
        assertTransformed(
            "{\"text\":\"You are banned\",\"color\":\"red\",\"extra\":[{\"text\":\" - no hover here\",\"color\":\"gray\"}]}",
            "{\"text\":\"You are banned\",\"color\":\"red\",\"extra\":[{\"text\":\" - no hover here\",\"color\":\"gray\"}]}");
    }

    @Test
    void testShowText() throws Exception {
        assertTransformed(
            "{\"text\":\"You are banned\",\"color\":\"red\",\"hoverEvent\":{\"action\":\"show_text\",\"contents\":{\"text\":\"Reason: spamming\",\"color\":\"yellow\"}}}",
            "{\"text\":\"You are banned\",\"color\":\"red\",\"hover_event\":{\"action\":\"show_text\",\"value\":{\"text\":\"Reason: spamming\",\"color\":\"yellow\"}}}");
        // Legacy value field
        assertTransformed(
            "{\"text\":\"You are banned\",\"hoverEvent\":{\"action\":\"show_text\",\"value\":\"Reason: spamming\"}}",
            "{\"text\":\"You are banned\",\"hover_event\":{\"action\":\"show_text\",\"value\":\"Reason: spamming\"}}");
    }

    @Test
    void testNestedHoverEvents() throws Exception {
        assertTransformed(
            "{\"text\":\"Banned: \",\"extra\":[{\"text\":\"[details]\",\"color\":\"gold\",\"hoverEvent\":{\"action\":\"show_text\",\"contents\":{\"text\":\"By \",\"extra\":["
                + "{\"text\":\"Moderator\",\"hoverEvent\":{\"action\":\"show_text\",\"contents\":\"inner hover\"}}]}}},\" (appeal)\"]}",
            "{\"text\":\"Banned: \",\"extra\":[{\"text\":\"[details]\",\"color\":\"gold\",\"hover_event\":{\"action\":\"show_text\",\"value\":{\"text\":\"By \",\"extra\":["
                + "{\"text\":\"Moderator\",\"hover_event\":{\"action\":\"show_text\",\"value\":\"inner hover\"}}]}}},\" (appeal)\"]}");
    }

    @Test
    void testShowEntity() throws Exception {
        assertTransformed(
            "{\"text\":\"x\",\"hoverEvent\":{\"action\":\"show_entity\",\"contents\":{\"type\":\"minecraft:pig\",\"id\":[286331153,572666675,1145328981,1431655765],\"name\":\"Piggy\"}}}",
            "{\"text\":\"x\",\"hover_event\":{\"action\":\"show_entity\",\"id\":\"minecraft:pig\",\"uuid\":[286331153,572666675,1145328981,1431655765],\"name\":\"Piggy\"}}");
    }

    @Test
    void testShowItem() throws Exception {
        assertTransformed(
            "{\"text\":\"x\",\"hoverEvent\":{\"action\":\"show_item\",\"contents\":{\"id\":\"minecraft:diamond_sword\",\"count\":2}}}",
            "{\"text\":\"x\",\"hover_event\":{\"action\":\"show_item\",\"id\":\"minecraft:diamond_sword\",\"count\":2}}");
        // Names are json strings in 1.21.4, actual components in 1.21.5
        assertTransformed(
            "{\"text\":\"x\",\"hoverEvent\":{\"action\":\"show_item\",\"contents\":{\"id\":\"minecraft:diamond_sword\",\"count\":1,"
                + "\"components\":{\"minecraft:custom_name\":\"{\\\"text\\\":\\\"Ban Hammer\\\",\\\"color\\\":\\\"aqua\\\"}\"}}}}",
            "{\"text\":\"x\",\"hover_event\":{\"action\":\"show_item\",\"id\":\"minecraft:diamond_sword\",\"count\":1,"
                + "\"components\":{\"minecraft:custom_name\":{\"text\":\"Ban Hammer\",\"color\":\"aqua\"}}}}");
    }

    @Test
    void testClickEvent() throws Exception {
        assertTransformed(
            "{\"text\":\"x\",\"clickEvent\":{\"action\":\"open_url\",\"value\":\"https://example.invalid/appeal\"},\"hoverEvent\":{\"action\":\"show_text\",\"contents\":\"Click to appeal\"}}",
            "{\"text\":\"x\",\"click_event\":{\"action\":\"open_url\",\"url\":\"https://example.invalid/appeal\"},\"hover_event\":{\"action\":\"show_text\",\"value\":\"Click to appeal\"}}");
    }

    private static void assertTransformed(final String input, final String expected) throws Exception {
        final UserConnection connection = new UserConnectionImpl(null);
        final PacketWrapper wrapper = PacketWrapper.create(ClientboundLoginPackets.LOGIN_DISCONNECT, connection);
        wrapper.write(Types.COMPONENT, JsonParser.parseString(input));
        wrapper.resetReader();

        final List<Protocol> pipeline = List.of(
            Via.getManager().getProtocolManager().getProtocol(Protocol1_21_4To1_21_5.class),
            Via.getManager().getProtocolManager().getProtocol(Protocol1_21_5To1_21_6.class)
        );
        wrapper.apply(Direction.CLIENTBOUND, State.LOGIN, pipeline);

        final JsonElement output = wrapper.read(Types.COMPONENT);
        Assertions.assertEquals(JsonParser.parseString(expected), output);
    }
}

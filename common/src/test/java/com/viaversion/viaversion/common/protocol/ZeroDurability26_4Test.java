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

import com.viaversion.nbt.tag.CompoundTag;
import com.viaversion.viaversion.api.Via;
import com.viaversion.viaversion.api.minecraft.data.StructuredDataKey;
import com.viaversion.viaversion.api.minecraft.item.HashedItem;
import com.viaversion.viaversion.api.minecraft.item.Item;
import com.viaversion.viaversion.api.minecraft.item.StructuredItem;
import com.viaversion.viaversion.api.protocol.Protocol;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import com.viaversion.viaversion.api.type.types.version.VersionedTypes;
import com.viaversion.viaversion.common.PlatformTestBase;
import com.viaversion.viaversion.connection.UserConnectionImpl;
import com.viaversion.viaversion.data.item.ItemHasherBase;
import com.viaversion.viaversion.protocol.ProtocolPipelineImpl;
import com.viaversion.viaversion.protocols.v26_3to26_4.Protocol26_3To26_4;
import com.viaversion.viaversion.protocols.v26_3to26_4.rewriter.BlockItemPacketRewriter26_4;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 26.4 clients drop items that have no durability left (damage at or above max damage) wherever they build an item from a
 * template, such as advancement icons, item particles, dialogs, hover events and container contents.
 */
public class ZeroDurability26_4Test extends PlatformTestBase {

    private Protocol<?, ?, ?, ?> protocol;
    private UserConnectionImpl connection;

    @BeforeEach
    void setUp() {
        protocol = Via.getManager().getProtocolManager().getProtocol(Protocol26_3To26_4.class);
        connection = new UserConnectionImpl(new EmbeddedChannel(new ChannelInboundHandlerAdapter()));
        connection.getProtocolInfo().setProtocolVersion(ProtocolVersion.v26_4);
        connection.getProtocolInfo().setServerProtocolVersion(ProtocolVersion.v26_3);
        new ProtocolPipelineImpl(connection).add(protocol);
    }

    @Test
    void testNoDurabilityLeftIsSentWithOne() {
        Assertions.assertEquals(1560, damageToClient(serverItem("diamond_sword", 1561, null, false)));
        Assertions.assertEquals(1560, damageToClient(serverItem("diamond_sword", 5000, null, false)));
        Assertions.assertEquals(431, damageToClient(serverItem("elytra", 432, null, false)));
        Assertions.assertEquals(9, damageToClient(serverItem("stick", 10, 10, false)));
        Assertions.assertEquals(0, damageToClient(serverItem("diamond_sword", 7, 1, false)));
    }

    @Test
    void testItemsWithDurabilityLeftAreUnchanged() {
        final Item oneLeft = toClient(serverItem("diamond_sword", 1560, null, false));
        Assertions.assertEquals(1560, oneLeft.dataContainer().get(StructuredDataKey.DAMAGE));
        Assertions.assertFalse(oneLeft.dataContainer().has(StructuredDataKey.CUSTOM_DATA));

        Assertions.assertEquals(1561, damageToClient(serverItem("diamond_sword", 1561, null, true)));
        Assertions.assertEquals(2000, damageToClient(serverItem("diamond_sword", 2000, 5000, false)));
        // Not a damageable item, so it has no durability to run out of
        Assertions.assertEquals(10, damageToClient(serverItem("stick", 10, null, false)));
    }

    @Test
    void testOriginalDamageIsRestoredToServer() {
        final Item clientItem = toClient(serverItem("diamond_sword", 5000, null, false));
        final Item serverItem = protocol.getItemRewriter().handleItemToServer(connection, clientItem);
        Assertions.assertEquals(itemId("diamond_sword"), serverItem.identifier());
        Assertions.assertEquals(5000, serverItem.dataContainer().get(StructuredDataKey.DAMAGE));
        Assertions.assertFalse(serverItem.dataContainer().has(StructuredDataKey.CUSTOM_DATA));
    }

    @Test
    void testNestedItemsAreReplaced() {
        final StructuredItem bundle = serverItem("bundle", null, null, false);
        bundle.dataContainer().set(VersionedTypes.V26_3.structuredDataKeys().bundleContents, new Item[]{serverItem("diamond_sword", 1561, null, false)});
        final Item clientBundle = toClient(bundle);
        final Item[] contents = clientBundle.dataContainer().get(VersionedTypes.V26_4.structuredDataKeys().bundleContents);
        Assertions.assertEquals(1560, contents[0].dataContainer().get(StructuredDataKey.DAMAGE));

        final Item serverBundle = protocol.getItemRewriter().handleItemToServer(connection, clientBundle);
        final Item[] serverContents = serverBundle.dataContainer().get(VersionedTypes.V26_3.structuredDataKeys().bundleContents);
        Assertions.assertEquals(1561, serverContents[0].dataContainer().get(StructuredDataKey.DAMAGE));
        Assertions.assertFalse(serverContents[0].dataContainer().has(StructuredDataKey.CUSTOM_DATA));
    }

    @Test
    void testHashesMatchTheServer() {
        // A container click from a 26.4 client hashes the item as the client has it
        final ItemHasherBase itemHasher = connection.getItemHasher(Protocol26_3To26_4.class);
        final StructuredItem serverItem = serverItem("diamond_sword", 1561, null, false);
        final HashedItem serverHashes = itemHasher.toHashedItem(serverItem.copy(), false);

        itemHasher.setProcessingClientboundInventoryPacket(true);
        final Item clientItem;
        try {
            clientItem = protocol.getItemRewriter().handleItemToClient(connection, serverItem);
        } finally {
            itemHasher.setProcessingClientboundInventoryPacket(false);
        }
        Assertions.assertEquals(1560, clientItem.dataContainer().get(StructuredDataKey.DAMAGE));

        final HashedItem clientHashes = itemHasher.toHashedItem(clientItem, true);
        final HashedItem restored = protocol.getItemRewriter().handleHashedItem(connection, clientHashes);
        Assertions.assertEquals(serverHashes.dataHashesById(), restored.dataHashesById());
        Assertions.assertEquals(serverHashes.removedDataIds(), restored.removedDataIds());
    }

    @Test
    void testShowItemComponents() {
        final CompoundTag broken = new CompoundTag();
        broken.putInt("minecraft:damage", 1561);
        BlockItemPacketRewriter26_4.replaceZeroDurability("minecraft:diamond_sword", broken);
        Assertions.assertEquals(1560, broken.getInt("minecraft:damage"));

        final CompoundTag customMax = new CompoundTag();
        customMax.putInt("damage", 12);
        customMax.putInt("max_damage", 10);
        BlockItemPacketRewriter26_4.replaceZeroDurability("minecraft:stick", customMax);
        Assertions.assertEquals(9, customMax.getInt("damage"));

        final CompoundTag unbreakable = new CompoundTag();
        unbreakable.putInt("minecraft:damage", 1561);
        unbreakable.put("minecraft:unbreakable", new CompoundTag());
        BlockItemPacketRewriter26_4.replaceZeroDurability("minecraft:diamond_sword", unbreakable);
        Assertions.assertEquals(1561, unbreakable.getInt("minecraft:damage"));

        final CompoundTag oneLeft = new CompoundTag();
        oneLeft.putInt("minecraft:damage", 1560);
        BlockItemPacketRewriter26_4.replaceZeroDurability("minecraft:diamond_sword", oneLeft);
        Assertions.assertEquals(1560, oneLeft.getInt("minecraft:damage"));
    }

    private StructuredItem serverItem(final String identifier, final Integer damage, final Integer maxDamage, final boolean unbreakable) {
        final StructuredItem item = new StructuredItem(itemId(identifier), 1);
        item.dataContainer().setIdLookup(protocol, false);
        if (damage != null) {
            item.dataContainer().set(StructuredDataKey.DAMAGE, damage);
        }
        if (maxDamage != null) {
            item.dataContainer().set(StructuredDataKey.MAX_DAMAGE, maxDamage);
        }
        if (unbreakable) {
            item.dataContainer().set(StructuredDataKey.UNBREAKABLE1_21_5);
        }
        return item;
    }

    private int itemId(final String identifier) {
        final int id = Protocol26_3To26_4.MAPPINGS.getFullItemMappings().id(identifier);
        Assertions.assertNotEquals(-1, id, identifier);
        return id;
    }

    private Item toClient(final Item item) {
        return protocol.getItemRewriter().handleItemToClient(connection, item);
    }

    private int damageToClient(final Item item) {
        return toClient(item).dataContainer().get(StructuredDataKey.DAMAGE);
    }
}

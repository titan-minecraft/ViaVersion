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

import com.viaversion.viaversion.protocols.v26_3to26_4.crypto.LoginCiphers;
import com.viaversion.viaversion.protocols.v26_3to26_4.crypto.SessionKeys26_4;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.channel.embedded.EmbeddedChannel;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.List;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The edge ciphers against a client using the 26.4 keys and a server enabling its own AES/CFB8 encryption with key = IV = secret.
 */
class LoginCiphersTest {

    private static final byte[] SERVER_SECRET = LoginTestKeys.HEX.parseHex("000102030405060708090a0b0c0d0e0f");
    private final List<byte[]> serverReceived = new ArrayList<>();
    private EmbeddedChannel channel;
    private Cipher clientEncrypt;
    private Cipher clientDecrypt;

    @BeforeEach
    void setUp() throws GeneralSecurityException {
        final SessionKeys26_4 keys = SessionKeys26_4.derive(LoginTestKeys.server(), LoginTestKeys.client().getPublic(), true, 778, 1, true, SessionKeys26_4.SERVER_NAME, "Notch");
        channel = emptyChannel();
        channel.pipeline().addLast("timeout", new ChannelInboundHandlerAdapter());
        channel.pipeline().addLast("splitter", new ChannelInboundHandlerAdapter() {
            @Override
            public void channelRead(final ChannelHandlerContext ctx, final Object msg) {
                final ByteBuf buf = (ByteBuf) msg;
                serverReceived.add(bytes(buf));
                buf.release();
            }
        });
        channel.pipeline().addLast("prepender", new ChannelOutboundHandlerAdapter());
        channel.pipeline().addLast("packet_handler", new ChannelInboundHandlerAdapter());
        LoginCiphers.install(channel, keys);

        clientEncrypt = cipher(Cipher.ENCRYPT_MODE, keys.clientToServerKey(), keys.clientToServerIv());
        clientDecrypt = cipher(Cipher.DECRYPT_MODE, keys.serverToClientKey(), keys.serverToClientIv());
    }

    @Test
    void testPlacement() {
        Assertions.assertEquals(List.of(LoginCiphers.DECODER_NAME, LoginCiphers.ENCODER_NAME, "timeout", "splitter", "prepender", "packet_handler"),
            channel.pipeline().names().subList(0, 6));

        enableServerEncryption();
        Assertions.assertEquals(List.of(LoginCiphers.DECODER_NAME, LoginCiphers.ENCODER_NAME, "timeout", LoginCiphers.SERVER_DECRYPT, "splitter",
            LoginCiphers.SERVER_ENCRYPT, "prepender", "packet_handler"), channel.pipeline().names().subList(0, 8));
        Assertions.assertThrows(IllegalStateException.class, () -> LoginCiphers.install(channel,
            SessionKeys26_4.derive(LoginTestKeys.server(), LoginTestKeys.client().getPublic(), true, 778, 1, true, SessionKeys26_4.SERVER_NAME, "Notch")));
    }

    @Test
    void testRoundTripAcrossServerEncryption() {
        // Before the server encrypts, only the client side is encrypted
        LoginCiphers.setServerSecret(channel, SERVER_SECRET);
        assertClientToServer("options applied");
        assertServerToClient("nothing yet");
        assertClientToServer("more");

        // The server enables its encryption, which applies from the next bytes either way
        enableServerEncryption();
        for (int i = 0; i < 5; i++) {
            assertClientToServer("login ack " + i);
            assertServerToClient("login finished " + i);
        }
        Assertions.assertTrue(channel.isOpen());
    }

    @Test
    void testServerEncryptionWithoutSecret() {
        enableServerEncryption();
        channel.writeInbound(Unpooled.wrappedBuffer(clientEncrypt.update("data".getBytes(StandardCharsets.UTF_8))));
        Assertions.assertFalse(channel.isOpen());
        Assertions.assertTrue(serverReceived.isEmpty());
    }

    @Test
    void testOutboundWithoutSecret() {
        enableServerEncryption();
        try {
            channel.writeOutbound(Unpooled.wrappedBuffer("data".getBytes(StandardCharsets.UTF_8)));
        } catch (final IllegalStateException ignored) {
            // The failed write is reported back
        }
        Assertions.assertFalse(channel.isOpen());
        Assertions.assertNull(channel.readOutbound());
    }

    @Test
    void testSecretNeedsInstalledCiphers() {
        final EmbeddedChannel plain = emptyChannel();
        Assertions.assertThrows(IllegalStateException.class, () -> LoginCiphers.setServerSecret(plain, SERVER_SECRET));
    }

    private void assertClientToServer(final String message) {
        final byte[] bytes = message.getBytes(StandardCharsets.UTF_8);
        final ByteBuf direct = Unpooled.directBuffer(); // The edge handlers also take buffers without an array
        direct.writeBytes(clientEncrypt.update(bytes));
        channel.writeInbound(direct);
        Assertions.assertEquals(1, serverReceived.size());
        Assertions.assertArrayEquals(bytes, serverReceived.remove(0));
    }

    private void assertServerToClient(final String message) {
        final byte[] bytes = message.getBytes(StandardCharsets.UTF_8);
        channel.writeOutbound(Unpooled.wrappedBuffer(bytes));
        final ByteBuf out = (ByteBuf) channel.readOutbound();
        final byte[] received = clientDecrypt.update(bytes(out));
        out.release();
        Assertions.assertArrayEquals(bytes, received);
    }

    private void enableServerEncryption() {
        final Cipher decrypt = cipher(Cipher.DECRYPT_MODE, SERVER_SECRET, SERVER_SECRET);
        final Cipher encrypt = cipher(Cipher.ENCRYPT_MODE, SERVER_SECRET, SERVER_SECRET);
        channel.pipeline().addBefore("splitter", LoginCiphers.SERVER_DECRYPT, new ChannelInboundHandlerAdapter() {
            @Override
            public void channelRead(final ChannelHandlerContext ctx, final Object msg) {
                final ByteBuf buf = (ByteBuf) msg;
                final byte[] plain = decrypt.update(bytes(buf));
                buf.release();
                ctx.fireChannelRead(Unpooled.wrappedBuffer(plain));
            }
        });
        channel.pipeline().addBefore("prepender", LoginCiphers.SERVER_ENCRYPT, new ChannelOutboundHandlerAdapter() {
            @Override
            public void write(final ChannelHandlerContext ctx, final Object msg, final ChannelPromise promise) {
                final ByteBuf buf = (ByteBuf) msg;
                final byte[] encrypted = encrypt.update(bytes(buf));
                buf.release();
                ctx.write(Unpooled.wrappedBuffer(encrypted), promise);
            }
        });
    }

    private static EmbeddedChannel emptyChannel() {
        // This Netty version needs at least one handler to start with, and adds its own collecting one
        final EmbeddedChannel channel = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
        while (channel.pipeline().first() != null) {
            channel.pipeline().removeFirst();
        }
        return channel;
    }

    private static byte[] bytes(final ByteBuf buf) {
        final byte[] bytes = new byte[buf.readableBytes()];
        buf.getBytes(buf.readerIndex(), bytes);
        return bytes;
    }

    private static Cipher cipher(final int mode, final byte[] key, final byte[] iv) {
        try {
            final Cipher cipher = Cipher.getInstance("AES/CFB8/NoPadding");
            cipher.init(mode, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
            return cipher;
        } catch (final GeneralSecurityException e) {
            throw new AssertionError(e);
        }
    }
}

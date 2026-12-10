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

import com.google.gson.JsonElement;
import com.viaversion.viaversion.api.Via;
import com.viaversion.viaversion.api.connection.ProtocolInfo;
import com.viaversion.viaversion.api.protocol.packet.PacketWrapper;
import com.viaversion.viaversion.api.protocol.packet.State;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import com.viaversion.viaversion.api.type.Types;
import com.viaversion.viaversion.common.PlatformTestBase;
import com.viaversion.viaversion.configuration.AbstractViaConfig;
import com.viaversion.viaversion.connection.UserConnectionImpl;
import com.viaversion.viaversion.protocol.ProtocolPipelineImpl;
import com.viaversion.viaversion.protocols.v26_3to26_4.Protocol26_3To26_4;
import com.viaversion.viaversion.protocols.v26_3to26_4.crypto.LegacyLoginCrypt;
import com.viaversion.viaversion.protocols.v26_3to26_4.crypto.LoginCiphers;
import com.viaversion.viaversion.protocols.v26_3to26_4.crypto.SessionKeys26_4;
import com.viaversion.viaversion.protocols.v26_3to26_4.provider.LoginAuthenticationProvider;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.DecoderException;
import java.lang.reflect.Field;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.spec.NamedParameterSpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Runs the online mode login translation between a simulated 26.4 client and a simulated 26.3 server through the real protocol.
 */
public class OnlineModeLoginTest extends PlatformTestBase {

    private static final String NAME = "Notch";
    private static final byte[] CHALLENGE = {0x12, 0x34, 0x56, 0x78};
    private static KeyPair serverRsa;
    private final List<byte[]> serverReceived = new ArrayList<>();
    private RecordingProvider provider;
    private EmbeddedChannel channel;
    private UserConnectionImpl user;
    private byte @Nullable [] serverSecret;
    private Cipher clientEncrypt;
    private Cipher clientDecrypt;

    @BeforeAll
    static void createServerKey() throws GeneralSecurityException, ReflectiveOperationException {
        setTranslation(true); // The test platform does not load the config file
        final KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(1024);
        serverRsa = generator.generateKeyPair();
    }

    @BeforeEach
    void setUp() {
        provider = new RecordingProvider(true);
        Via.getManager().getProviders().use(LoginAuthenticationProvider.class, provider);

        channel = emptyChannel();
        channel.pipeline().addLast("splitter", new ChannelInboundHandlerAdapter());
        channel.pipeline().addLast(Via.getManager().getInjector().getDecoderName(), new FakeServer());
        channel.pipeline().addLast("prepender", new ChannelOutboundHandlerAdapter());
        channel.pipeline().addLast(Via.getManager().getInjector().getEncoderName(), new ChannelOutboundHandlerAdapter());
        channel.pipeline().addLast("packet_handler", new ChannelInboundHandlerAdapter());

        user = new UserConnectionImpl(channel, false);
        new ProtocolPipelineImpl(user);
        final ProtocolInfo info = user.getProtocolInfo();
        info.setProtocolVersion(ProtocolVersion.v26_4);
        info.setServerProtocolVersion(ProtocolVersion.v26_3);
        info.getPipeline().add(Via.getManager().getProtocolManager().getProtocol(Protocol26_3To26_4.class));
        info.setState(State.LOGIN);
        user.setActive(true);
    }

    private static void setTranslation(final boolean enabled) throws ReflectiveOperationException {
        final Field field = AbstractViaConfig.class.getDeclaredField("translateOnlineModeLogin");
        field.setAccessible(true);
        field.setBoolean(Via.getConfig(), enabled);
    }

    @AfterEach
    void tearDown() {
        Via.getManager().getProviders().use(LoginAuthenticationProvider.class, new LoginAuthenticationProvider());
        if (channel == null) {
            return;
        }
        channel.finish();
        Object message;
        while ((message = channel.readOutbound()) != null) {
            ((ByteBuf) message).release();
        }
    }

    @Test
    void testLogin() throws GeneralSecurityException {
        final SessionKeys26_4 keys = exchangeKeys(LoginTestKeys.client(), NAME, null);
        Assertions.assertArrayEquals(new byte[]{6, 1}, readOutbound(false), "Apply encryption, in plaintext");
        Assertions.assertTrue(provider.registrations.isEmpty());

        // The client applies encryption inbound, answers in plaintext, then encrypts outbound
        clientDecrypt = cipher(Cipher.DECRYPT_MODE, keys.serverToClientKey(), keys.serverToClientIv());
        clientEncrypt = cipher(Cipher.ENCRYPT_MODE, keys.clientToServerKey(), keys.clientToServerIv());
        Assertions.assertTrue(serverbound(new byte[]{5}), "Options applied is not forwarded");

        // ViaVersion answered the server's exchange, which made the server enable its encryption
        Assertions.assertNotNull(serverSecret);
        Assertions.assertEquals(1, provider.registrations.size());
        Assertions.assertEquals(LegacyLoginCrypt.serverHash("", serverSecret, serverRsa.getPublic().getEncoded()), provider.registrations.get(0)[0]);
        Assertions.assertEquals(keys.authenticationDigest(), provider.registrations.get(0)[1]);
        Assertions.assertEquals(List.of(LoginCiphers.DECODER_NAME, LoginCiphers.ENCODER_NAME, LoginCiphers.SERVER_DECRYPT, "splitter"), channel.pipeline().names().subList(0, 4));

        // Server packets reach the client, the compression one translated as before
        Assertions.assertFalse(clientbound(packet(3, buf -> Types.VAR_INT.writePrimitive(buf, 256))), "Sent as two other packets");
        Assertions.assertArrayEquals(new byte[]{3, (byte) 0x80, 0x02}, readOutbound(true), "Setup compression");
        Assertions.assertArrayEquals(new byte[]{6, 2}, readOutbound(true), "Apply compression");
        Assertions.assertNull(channel.readOutbound());
        Assertions.assertEquals(List.of(LoginCiphers.DECODER_NAME, LoginCiphers.ENCODER_NAME, LoginCiphers.SERVER_DECRYPT, "via-options-applied", "splitter"),
            channel.pipeline().names().subList(0, 5));

        // The client's options applied frame is taken out after decryption, the following data reaches the server
        channel.writeInbound(Unpooled.wrappedBuffer(clientEncrypt.update(new byte[]{1, 5, 2, 3, 0})));
        Assertions.assertEquals(1, serverReceived.size());
        Assertions.assertArrayEquals(new byte[]{2, 3, 0}, serverReceived.remove(0));

        // Later packets pass both ways
        channel.writeInbound(Unpooled.wrappedBuffer(clientEncrypt.update(new byte[]{9, 8, 7})));
        Assertions.assertArrayEquals(new byte[]{9, 8, 7}, serverReceived.remove(0));
        channel.writeOutbound(Unpooled.wrappedBuffer(new byte[]{4, 5, 6}));
        Assertions.assertArrayEquals(new byte[]{4, 5, 6}, readOutbound(true));
        Assertions.assertTrue(channel.isOpen());
    }

    @Test
    void testUnavailable() {
        provider = new RecordingProvider(false);
        Via.getManager().getProviders().use(LoginAuthenticationProvider.class, provider);
        Assertions.assertFalse(serverbound(packet(0, this::writeHello)));
        assertUnsupported(clientboundHello(true));
    }

    @Test
    void testDisabled() throws ReflectiveOperationException {
        setTranslation(false);
        try {
            Assertions.assertFalse(serverbound(packet(0, this::writeHello)));
            assertUnsupported(clientboundHello(true));
        } finally {
            setTranslation(true);
        }
    }

    @Test
    void testNoAuthentication() {
        Assertions.assertFalse(serverbound(packet(0, this::writeHello)));
        assertUnsupported(clientboundHello(false));
    }

    @Test
    void testOfflineModeUnchanged() {
        Assertions.assertFalse(serverbound(packet(0, this::writeHello)));
        Assertions.assertFalse(clientbound(packet(3, buf -> Types.VAR_INT.writePrimitive(buf, 256))), "Sent as two other packets");
        Assertions.assertArrayEquals(new byte[]{3, (byte) 0x80, 0x02}, readOutbound(false));
        Assertions.assertArrayEquals(new byte[]{6, 2}, readOutbound(false));
        Assertions.assertNull(channel.pipeline().get(LoginCiphers.DECODER_NAME));

        // The client's answer to applying compression never reaches the server, what follows does
        Assertions.assertNotNull(channel.pipeline().get("via-options-applied"));
        serverSecret = new byte[0]; // Has the fake server record everything reaching it
        channel.writeInbound(Unpooled.wrappedBuffer(new byte[]{1, 5, 2, 3, 0}));
        Assertions.assertEquals(1, serverReceived.size());
        Assertions.assertArrayEquals(new byte[]{2, 3, 0}, serverReceived.remove(0));
        Assertions.assertTrue(channel.isOpen());
    }

    @Test
    void testUnsolicitedOptionsApplied() {
        // Without encryption or compression being applied, like a 26.4 server would, end the login with a protocol error
        Assertions.assertFalse(serverbound(packet(0, this::writeHello)));
        Assertions.assertTrue(serverbound(new byte[]{5}), "Not forwarded to a server that does not know it");
        assertProtocolError();
    }

    @Test
    void testUnsolicitedOptionsAppliedBeforeHello() {
        Assertions.assertTrue(serverbound(new byte[]{5}));
        assertProtocolError();
    }

    @Test
    void testSecondOptionsApplied() throws GeneralSecurityException {
        final SessionKeys26_4 keys = exchangeKeys(LoginTestKeys.client(), NAME, null);
        Assertions.assertArrayEquals(new byte[]{6, 1}, readOutbound(false));
        clientDecrypt = cipher(Cipher.DECRYPT_MODE, keys.serverToClientKey(), keys.serverToClientIv());
        Assertions.assertTrue(serverbound(new byte[]{5}));
        Assertions.assertEquals(1, provider.registrations.size());

        // Encryption is applied already
        Assertions.assertTrue(serverbound(new byte[]{5}));
        channel.runPendingTasks();
        Assertions.assertFalse(channel.isOpen());
        final JsonElement message = lastDisconnect(true);
        Assertions.assertTrue(message.toString().contains("Unexpected acknowledgement packet"), message.toString());
    }

    private void assertProtocolError() {
        channel.runPendingTasks();
        Assertions.assertFalse(channel.isOpen(), "Connection is closed");
        Assertions.assertTrue(serverReceived.isEmpty(), "Nothing reached the server");
        final JsonElement message = lastDisconnect(false);
        Assertions.assertEquals("disconnect.genericReason", message.getAsJsonObject().get("translate").getAsString());
        Assertions.assertEquals("Internal Exception: java.lang.IllegalStateException: Unexpected acknowledgement packet",
            message.getAsJsonObject().getAsJsonArray("with").get(0).getAsString());
    }

    private JsonElement lastDisconnect(final boolean encrypted) {
        byte[] last = null;
        Object message;
        while ((message = channel.readOutbound()) != null) {
            final ByteBuf buf = (ByteBuf) message;
            last = encrypted ? clientDecrypt.update(bytes(buf)) : bytes(buf);
            buf.release();
        }
        Assertions.assertNotNull(last);
        final ByteBuf buf = Unpooled.wrappedBuffer(last);
        Assertions.assertEquals(0, Types.VAR_INT.readPrimitive(buf), "Login disconnect");
        return Types.COMPONENT.read(buf);
    }

    @Test
    void testBadDigest() throws GeneralSecurityException {
        exchangeKeys(LoginTestKeys.client(), NAME, digest -> digest[0] ^= 1);
        assertRejected();
    }

    @Test
    void testOtherName() throws GeneralSecurityException {
        // The client signed a different name than it logged in with
        exchangeKeys(LoginTestKeys.client(), "Notch2", null);
        assertRejected();
    }

    @Test
    void testOtherCurve() throws GeneralSecurityException {
        final KeyPairGenerator generator = KeyPairGenerator.getInstance("XDH");
        generator.initialize(NamedParameterSpec.X448);
        final byte[] x448Key = generator.generateKeyPair().getPublic().getEncoded();
        startExchange();
        Assertions.assertTrue(serverbound(packet(1, buf -> {
            Types.BYTE_ARRAY_PRIMITIVE.write(buf, x448Key);
            buf.writeBytes(new byte[SessionKeys26_4.INTEGRITY_DIGEST_LENGTH]);
        })));
        assertRejected();
    }

    @Test
    void testShortDigest() throws GeneralSecurityException {
        exchangeKeys(LoginTestKeys.client(), NAME, null, 31);
        assertRejected();
    }

    @Test
    void testEarlyOptionsApplied() {
        startExchange();
        Assertions.assertTrue(serverbound(new byte[]{5}));
        assertRejected();
    }

    @Test
    void testUnexpectedServerboundPacket() {
        startExchange();
        Assertions.assertTrue(serverbound(new byte[]{3})); // Login acknowledged
        assertRejected();
    }

    @Test
    void testUnexpectedPacketBeforeOptionsApplied() throws GeneralSecurityException {
        exchangeKeys(LoginTestKeys.client(), NAME, null);
        Assertions.assertTrue(serverbound(new byte[]{2, 0, 0})); // Custom query answer
        assertRejected();
    }

    @Test
    void testSecondKey() throws GeneralSecurityException {
        exchangeKeys(LoginTestKeys.client(), NAME, null);
        Assertions.assertTrue(serverbound(new byte[]{1, 0}));
        assertRejected();
    }

    @Test
    void testKeyWithoutExchange() {
        Assertions.assertFalse(serverbound(packet(0, this::writeHello)));
        Assertions.assertTrue(serverbound(new byte[]{1, 0}), "A key is never forwarded");
        Assertions.assertFalse(channel.isOpen());
        Assertions.assertTrue(serverReceived.isEmpty());
    }

    @Test
    void testUnexpectedClientboundPacket() {
        startExchange();
        Assertions.assertFalse(clientbound(packet(3, buf -> Types.VAR_INT.writePrimitive(buf, 256))), "Compression is not sent on");
        assertRejected();
    }

    @Test
    void testSecondServerHello() {
        startExchange();
        Assertions.assertFalse(clientbound(clientboundHello(true)));
        assertRejected();
    }

    private void startExchange() {
        Assertions.assertFalse(serverbound(packet(0, this::writeHello)));
        final ByteBuf key = clientboundHello(true);
        Assertions.assertTrue(clientbound(key));
        Assertions.assertEquals(1, Types.VAR_INT.readPrimitive(key));
        key.release();
    }

    private SessionKeys26_4 exchangeKeys(final KeyPair clientKeys, final String signedName, @Nullable final Consumer<byte[]> digestChange) throws GeneralSecurityException {
        return exchangeKeys(clientKeys, signedName, digestChange, SessionKeys26_4.INTEGRITY_DIGEST_LENGTH);
    }

    private SessionKeys26_4 exchangeKeys(final KeyPair clientKeys, final String signedName, @Nullable final Consumer<byte[]> digestChange, final int digestLength) throws GeneralSecurityException {
        Assertions.assertFalse(serverbound(packet(0, this::writeHello)));
        final ByteBuf key = clientboundHello(true);
        Assertions.assertTrue(clientbound(key));

        // What the client reads
        Assertions.assertEquals(1, Types.VAR_INT.readPrimitive(key));
        final long salt = key.readLong();
        final String serverName = Types.STRING.read(key);
        final byte[] serverKey = Types.BYTE_ARRAY_PRIMITIVE.read(key);
        Assertions.assertTrue(key.readBoolean());
        Assertions.assertFalse(key.isReadable());
        key.release();
        Assertions.assertEquals(SessionKeys26_4.SERVER_NAME, serverName);

        final SessionKeys26_4 keys = SessionKeys26_4.derive(clientKeys, SessionKeys26_4.decodePublicKey(serverKey), false,
            ProtocolVersion.v26_4.getOriginalVersion(), salt, true, serverName, signedName);
        final byte[] digest = Arrays.copyOf(keys.integrityDigest(), digestLength);
        if (digestChange != null) {
            digestChange.accept(digest);
        }

        Assertions.assertTrue(serverbound(packet(1, buf -> {
            Types.BYTE_ARRAY_PRIMITIVE.write(buf, clientKeys.getPublic().getEncoded());
            buf.writeBytes(digest);
        })), "The client's key is never forwarded");
        channel.runPendingTasks();
        return keys;
    }

    private void writeHello(final ByteBuf buf) {
        Types.STRING.write(buf, NAME);
        Types.UUID.write(buf, UUID.randomUUID());
    }

    private ByteBuf clientboundHello(final boolean authenticate) {
        return packet(1, buf -> {
            Types.STRING.write(buf, "");
            Types.BYTE_ARRAY_PRIMITIVE.write(buf, serverRsa.getPublic().getEncoded());
            Types.BYTE_ARRAY_PRIMITIVE.write(buf, CHALLENGE);
            buf.writeBoolean(authenticate);
        });
    }

    private void assertUnsupported(final ByteBuf hello) {
        Assertions.assertTrue(clientbound(hello));
        Assertions.assertEquals(0, Types.VAR_INT.readPrimitive(hello));
        final JsonElement message = Types.COMPONENT.read(hello);
        hello.release();
        Assertions.assertTrue(message.toString().contains("This server requires encryption"), message.toString());
        Assertions.assertTrue(provider.registrations.isEmpty());
    }

    private void assertRejected() {
        channel.runPendingTasks();
        Assertions.assertFalse(channel.isOpen(), "Connection is closed");
        Assertions.assertTrue(provider.registrations.isEmpty(), "No server id was registered");
        Assertions.assertTrue(serverReceived.isEmpty(), "Nothing reached the server");
        Assertions.assertNull(serverSecret);

        // The last packet sent is the disconnect
        byte[] last = null;
        Object message;
        while ((message = channel.readOutbound()) != null) {
            final ByteBuf buf = (ByteBuf) message;
            last = bytes(buf);
            buf.release();
        }
        Assertions.assertNotNull(last);
        Assertions.assertEquals(0, last[0], "Login disconnect");
    }

    private ByteBuf packet(final int id, final Consumer<ByteBuf> writer) {
        final ByteBuf buf = Unpooled.buffer();
        Types.VAR_INT.writePrimitive(buf, id);
        writer.accept(buf);
        return buf;
    }

    /**
     * @return true if the packet was cancelled
     */
    private boolean serverbound(final byte[] packet) {
        return serverbound(Unpooled.wrappedBuffer(packet));
    }

    private boolean serverbound(final ByteBuf packet) {
        try {
            user.transformServerbound(packet, DecoderException::new);
            return false;
        } catch (final DecoderException e) {
            return true;
        } finally {
            packet.release();
        }
    }

    /**
     * @return true if the packet was passed on, the buffer then holding it
     */
    private boolean clientbound(final ByteBuf packet) {
        try {
            user.transformClientbound(packet, DecoderException::new);
            return true;
        } catch (final DecoderException e) {
            return false;
        }
    }

    private byte[] readOutbound(final boolean encrypted) {
        final ByteBuf buf = (ByteBuf) channel.readOutbound();
        Assertions.assertNotNull(buf);
        final byte[] bytes = bytes(buf);
        buf.release();
        return encrypted ? clientDecrypt.update(bytes) : bytes;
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

    /**
     * Stands in for the server: answers the key packet like a pre-26.4 server, enabling its own encryption right away.
     */
    private final class FakeServer extends ChannelInboundHandlerAdapter {

        @Override
        public void channelRead(final ChannelHandlerContext ctx, final Object msg) throws Exception {
            final ByteBuf buf = (ByteBuf) msg;
            try {
                if (serverSecret != null) {
                    serverReceived.add(bytes(buf));
                    return;
                }

                // Only the key packet is expected, sent by ViaVersion past its own decoder
                Assertions.assertEquals(PacketWrapper.PASSTHROUGH_ID, Types.VAR_INT.readPrimitive(buf));
                buf.readLong(); // Passthrough token
                Assertions.assertEquals(1, Types.VAR_INT.readPrimitive(buf));
                final byte[] encryptedSecret = Types.BYTE_ARRAY_PRIMITIVE.read(buf);
                final byte[] encryptedChallenge = Types.BYTE_ARRAY_PRIMITIVE.read(buf);
                Assertions.assertFalse(buf.isReadable());

                final Cipher rsa = Cipher.getInstance("RSA");
                rsa.init(Cipher.DECRYPT_MODE, serverRsa.getPrivate());
                Assertions.assertArrayEquals(CHALLENGE, rsa.doFinal(encryptedChallenge));
                final byte[] secret = rsa.doFinal(encryptedSecret);
                serverSecret = secret;

                final Cipher decrypt = cipher(Cipher.DECRYPT_MODE, secret, secret);
                final Cipher encrypt = cipher(Cipher.ENCRYPT_MODE, secret, secret);
                ctx.pipeline().addBefore("splitter", LoginCiphers.SERVER_DECRYPT, new ChannelInboundHandlerAdapter() {
                    @Override
                    public void channelRead(final ChannelHandlerContext ctx, final Object msg) {
                        final ByteBuf in = (ByteBuf) msg;
                        final byte[] plain = decrypt.update(bytes(in));
                        in.release();
                        ctx.fireChannelRead(Unpooled.wrappedBuffer(plain));
                    }
                });
                ctx.pipeline().addBefore("prepender", LoginCiphers.SERVER_ENCRYPT, new ChannelOutboundHandlerAdapter() {
                    @Override
                    public void write(final ChannelHandlerContext ctx, final Object msg, final ChannelPromise promise) {
                        final ByteBuf out = (ByteBuf) msg;
                        final byte[] encrypted = encrypt.update(bytes(out));
                        out.release();
                        ctx.write(Unpooled.wrappedBuffer(encrypted), promise);
                    }
                });
            } finally {
                buf.release();
            }
        }
    }

    private static final class RecordingProvider extends LoginAuthenticationProvider {

        private final boolean available;
        private final List<String[]> registrations = new ArrayList<>();

        private RecordingProvider(final boolean available) {
            this.available = available;
        }

        @Override
        public boolean isAvailable() {
            return available;
        }

        @Override
        public void registerServerId(final String serverSideId, final String clientSideId) {
            registrations.add(new String[]{serverSideId, clientSideId});
        }
    }
}

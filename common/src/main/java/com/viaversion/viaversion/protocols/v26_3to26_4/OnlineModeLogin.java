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
package com.viaversion.viaversion.protocols.v26_3to26_4;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.viaversion.viaversion.api.Via;
import com.viaversion.viaversion.api.connection.UserConnection;
import com.viaversion.viaversion.api.protocol.packet.PacketWrapper;
import com.viaversion.viaversion.api.type.Type;
import com.viaversion.viaversion.api.type.Types;
import com.viaversion.viaversion.api.type.types.ByteArrayType;
import com.viaversion.viaversion.protocols.base.ClientboundLoginPackets;
import com.viaversion.viaversion.protocols.base.ServerboundLoginPackets;
import com.viaversion.viaversion.protocols.v26_3to26_4.crypto.LegacyLoginCrypt;
import com.viaversion.viaversion.protocols.v26_3to26_4.crypto.LoginCiphers;
import com.viaversion.viaversion.protocols.v26_3to26_4.crypto.SessionKeys26_4;
import com.viaversion.viaversion.protocols.v26_3to26_4.provider.LoginAuthenticationProvider;
import com.viaversion.viaversion.protocols.v26_3to26_4.storage.LoginKeyExchange;
import com.viaversion.viaversion.util.ComponentUtil;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelFutureListener;
import java.security.KeyPair;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.util.logging.Level;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Runs the 26.4 login key exchange with a 26.4+ client in place of the older one the server asks for.
 * <p>
 * The client is answered with the new exchange, and once its connection is encrypted, ViaVersion answers the server's
 * exchange itself with a secret of its own. The server then verifies the player with the session server as usual,
 * using the server id the client joined with in place of the one it computed, through {@link LoginAuthenticationProvider}.
 * <p>
 * Anything out of order while the exchange runs disconnects the client.
 */
final class OnlineModeLogin {

    static final String UNSUPPORTED_MESSAGE = "This server requires encryption, which ViaVersion cannot translate for 26.4+ clients on older servers. "
        + "Join through a proxy that supports your version or use the server's own version.";
    private static final String FAILED_MESSAGE = "Failed to set up encryption";
    private static final String UNEXPECTED_OPTIONS_APPLIED = "Internal Exception: java.lang.IllegalStateException: Unexpected acknowledgement packet";
    private static final Type<byte[]> CLIENT_KEY_TYPE = ByteArrayType.withMaxLength(SessionKeys26_4.MAX_PUBLIC_KEY_LENGTH);
    private static final byte ENCRYPTION_OPTION = 0x01;
    private static final SecureRandom RANDOM = new SecureRandom();

    private OnlineModeLogin() {
    }

    /**
     * Remembers the name the client logs in with.
     */
    static void handleClientHello(final PacketWrapper wrapper) {
        final UserConnection user = wrapper.user();
        final LoginKeyExchange exchange = user.get(LoginKeyExchange.class);
        if (exchange != null && exchange.blocksLogin()) {
            reject(wrapper);
            return;
        }

        final String name = wrapper.passthrough(Types.STRING);
        user.put(new LoginKeyExchange(name));
    }

    /**
     * Replaces the server's request for encryption with the 26.4 one, or with a disconnect if the login cannot be translated.
     */
    static void handleServerHello(final PacketWrapper wrapper) {
        final UserConnection user = wrapper.user();
        final LoginKeyExchange exchange = user.get(LoginKeyExchange.class);
        if (exchange != null && exchange.blocksLogin()) {
            reject(wrapper);
            return;
        }

        final String serverId = wrapper.read(Types.STRING);
        final byte[] serverPublicKey = wrapper.read(Types.BYTE_ARRAY_PRIMITIVE);
        final byte[] challenge = wrapper.read(Types.BYTE_ARRAY_PRIMITIVE);
        final boolean authenticate = wrapper.read(Types.BOOLEAN);
        final LoginAuthenticationProvider provider = provider();
        if (exchange == null || exchange.phase() != LoginKeyExchange.Phase.AWAITING_SERVER_HELLO || !authenticate
            || !Via.getConfig().translateOnlineModeLogin() || provider == null || !provider.isAvailable()) {
            writeUnsupported(wrapper);
            return;
        }

        final KeyPair keyPair;
        final long salt;
        try {
            LegacyLoginCrypt.decodePublicKey(serverPublicKey); // Make sure it can be used later
            keyPair = SessionKeys26_4.generateKeyPair(RANDOM);
            salt = RANDOM.nextLong();
        } catch (final Exception e) {
            Via.getPlatform().getLogger().log(Level.WARNING, "Could not start the login key exchange", e);
            writeUnsupported(wrapper);
            return;
        }

        exchange.awaitKey(serverId, serverPublicKey, challenge, keyPair, salt);
        wrapper.write(Types.LONG, salt);
        wrapper.write(Types.STRING, SessionKeys26_4.SERVER_NAME);
        wrapper.write(Types.BYTE_ARRAY_PRIMITIVE, keyPair.getPublic().getEncoded());
        wrapper.write(Types.BOOLEAN, true); // Authenticate
    }

    private static void writeUnsupported(final PacketWrapper wrapper) {
        wrapper.setId(ClientboundLoginPackets.LOGIN_DISCONNECT.getId());
        wrapper.clearPacket();
        wrapper.write(Types.COMPONENT, ComponentUtil.plainToJson(UNSUPPORTED_MESSAGE));
    }

    /**
     * Checks the client's key and the digest proving it saw the same values, then has the client enable encryption.
     * The packet itself never reaches the server.
     */
    static void handleClientKey(final PacketWrapper wrapper) {
        wrapper.cancel();
        final UserConnection user = wrapper.user();
        final LoginKeyExchange exchange = user.get(LoginKeyExchange.class);
        if (exchange == null || exchange.phase() != LoginKeyExchange.Phase.AWAITING_KEY) {
            fail(user, exchange);
            return;
        }

        try {
            final byte[] encodedKey = wrapper.read(CLIENT_KEY_TYPE);
            final byte[] signature = wrapper.read(Types.REMAINING_BYTES);
            if (signature.length != SessionKeys26_4.INTEGRITY_DIGEST_LENGTH) {
                throw new IllegalArgumentException("Wrong integrity digest length");
            }

            final PublicKey clientKey = SessionKeys26_4.decodePublicKey(encodedKey);
            final SessionKeys26_4 keys = SessionKeys26_4.derive(
                exchange.keyPair(), clientKey, true, user.getProtocolInfo().protocolVersion().getOriginalVersion(),
                exchange.salt(), true, SessionKeys26_4.SERVER_NAME, exchange.username()
            );
            if (!MessageDigest.isEqual(keys.integrityDigest(), signature)) {
                throw new IllegalArgumentException("Integrity digest mismatch");
            }

            exchange.awaitOptionsApplied(keys);
            final PacketWrapper applyOptions = wrapper.create(Protocol26_3To26_4.LOGIN_APPLY_OPTIONS_ID);
            applyOptions.write(Types.BYTE, ENCRYPTION_OPTION);
            applyOptions.send(Protocol26_3To26_4.class);
        } catch (final Exception e) {
            Via.getPlatform().getLogger().warning("Rejected the login key of " + exchange.username() + ": " + e.getMessage());
            fail(user, exchange);
        }
    }

    /**
     * Enables encryption towards the client once it has, then answers the server's own key exchange.
     */
    static void handleOptionsApplied(final PacketWrapper wrapper) {
        final UserConnection user = wrapper.user();
        final LoginKeyExchange exchange = user.get(LoginKeyExchange.class);
        wrapper.cancel();
        if (exchange == null || !exchange.blocksLogin()) {
            // Not asked for, older servers do not even know the packet. A 26.4 server fails the login with a protocol error
            disconnect(user, unexpectedOptionsAppliedMessage());
            return;
        }

        if (exchange.phase() != LoginKeyExchange.Phase.AWAITING_OPTIONS_APPLIED) {
            fail(user, exchange);
            return;
        }

        try {
            final Channel channel = user.getChannel();
            final SessionKeys26_4 keys = exchange.sessionKeys();
            LoginCiphers.install(channel, keys);

            final byte[] secret = LegacyLoginCrypt.generateSecret(RANDOM);
            final PublicKey serverKey = LegacyLoginCrypt.decodePublicKey(exchange.serverPublicKey());
            final byte[] encryptedSecret = LegacyLoginCrypt.encrypt(serverKey, secret);
            final byte[] encryptedChallenge = LegacyLoginCrypt.encrypt(serverKey, exchange.challenge());
            final String serverHash = LegacyLoginCrypt.serverHash(exchange.serverId(), secret, exchange.serverPublicKey());
            provider().registerServerId(serverHash, keys.authenticationDigest());
            LoginCiphers.setServerSecret(channel, secret);
            exchange.done();

            // The server enables its own encryption while handling this, below which the edge handlers then translate
            final PacketWrapper key = PacketWrapper.create(ServerboundLoginPackets.ENCRYPTION_KEY, user);
            key.write(Types.BYTE_ARRAY_PRIMITIVE, encryptedSecret);
            key.write(Types.BYTE_ARRAY_PRIMITIVE, encryptedChallenge);
            key.sendToServer(Protocol26_3To26_4.class);
        } catch (final Exception e) {
            Via.getPlatform().getLogger().log(Level.WARNING, "Could not complete the login key exchange of " + exchange.username(), e);
            fail(user, exchange);
        }
    }

    /**
     * Rejects a serverbound login packet while the exchange is running, or passes it on as before otherwise.
     */
    static void checkServerbound(final PacketWrapper wrapper) {
        final LoginKeyExchange exchange = wrapper.user().get(LoginKeyExchange.class);
        if (exchange != null && exchange.blocksLogin()) {
            reject(wrapper);
        }
    }

    /**
     * Rejects a clientbound login packet while the exchange is running.
     *
     * @return true if the packet was rejected
     */
    static boolean rejectClientbound(final PacketWrapper wrapper) {
        final LoginKeyExchange exchange = wrapper.user().get(LoginKeyExchange.class);
        if (exchange != null && exchange.blocksLogin()) {
            reject(wrapper);
            return true;
        }
        return false;
    }

    private static void reject(final PacketWrapper wrapper) {
        wrapper.cancel();
        fail(wrapper.user(), wrapper.user().get(LoginKeyExchange.class));
    }

    private static void fail(final UserConnection user, final @Nullable LoginKeyExchange exchange) {
        final boolean alreadyFailed = exchange != null && exchange.phase() == LoginKeyExchange.Phase.FAILED;
        if (exchange != null) {
            exchange.fail();
        }

        final Channel channel = user.getChannel();
        if (channel == null || !channel.isOpen()) {
            return;
        }
        if (alreadyFailed) {
            channel.close();
            return;
        }

        disconnect(user, ComponentUtil.plainToJson(FAILED_MESSAGE));
    }

    private static void disconnect(final UserConnection user, final JsonElement message) {
        final Channel channel = user.getChannel();
        if (channel == null || !channel.isOpen()) {
            return;
        }

        try {
            final PacketWrapper disconnect = PacketWrapper.create(ClientboundLoginPackets.LOGIN_DISCONNECT, user);
            disconnect.write(Types.COMPONENT, message);
            final ChannelFuture future = disconnect.sendFuture(Protocol26_3To26_4.class);
            future.addListener(ChannelFutureListener.CLOSE);
        } catch (final Exception e) {
            channel.close();
        }
    }

    private static JsonElement unexpectedOptionsAppliedMessage() {
        // What a 26.4 server sends for the exception its login listener throws
        final JsonObject message = new JsonObject();
        message.addProperty("translate", "disconnect.genericReason");
        final JsonArray with = new JsonArray();
        with.add(UNEXPECTED_OPTIONS_APPLIED);
        message.add("with", with);
        return message;
    }

    private static @Nullable LoginAuthenticationProvider provider() {
        return Via.getManager().getProviders().get(LoginAuthenticationProvider.class);
    }
}

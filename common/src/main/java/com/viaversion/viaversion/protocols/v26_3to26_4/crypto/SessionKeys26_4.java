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
package com.viaversion.viaversion.protocols.v26_3to26_4.crypto;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.InvalidKeyException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.interfaces.XECPublicKey;
import java.security.spec.NamedParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Random;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * The session keys of the login key exchange used since 26.4, where side A is the server and side B the client.
 * <p>
 * X25519 key agreement, HKDF-SHA256 key derivation, an HMAC integrity digest over the exchanged values and
 * the server id given to the session server, as done by {@code net.minecraft.util.crypto.SessionKeyExchange}.
 */
public final class SessionKeys26_4 {

    public static final String SERVER_NAME = "server";
    public static final int INTEGRITY_DIGEST_LENGTH = 32;
    public static final int MAX_PUBLIC_KEY_LENGTH = 256 + 128;
    private static final String KEY_ALGORITHM = "XDH";
    private static final String MAC_ALGORITHM = "HmacSHA256";
    private static final NamedParameterSpec CURVE = NamedParameterSpec.X25519;
    private static final byte SEPARATOR = '+';
    private static final int STREAM_KEY_LENGTH = 16;
    private static final int SIGNATURE_KEY_LENGTH = 32;
    private static final int AUTH_DIGEST_BYTES = 25;
    private static final long[] SALT_CONSTANT = {3195254534265565831L, 8302438179253405948L, 6794457759077931664L};
    private static final char[] BASE32_HEX = "0123456789ABCDEFGHIJKLMNOPQRSTUV".toCharArray();

    private final byte[] serverToClientKey;
    private final byte[] clientToServerKey;
    private final byte[] serverToClientIv;
    private final byte[] clientToServerIv;
    private final byte[] integrityDigest;
    private final String authenticationDigest;

    private SessionKeys26_4(final byte[] serverToClientKey, final byte[] clientToServerKey, final byte[] integrityDigest, final String authenticationDigest) {
        this.serverToClientKey = serverToClientKey;
        this.clientToServerKey = clientToServerKey;
        this.integrityDigest = integrityDigest;
        this.authenticationDigest = authenticationDigest;

        final Random ivRandom = new Random(Arrays.hashCode(integrityDigest));
        this.serverToClientIv = new byte[16];
        this.clientToServerIv = new byte[16];
        ivRandom.nextBytes(serverToClientIv);
        ivRandom.nextBytes(clientToServerIv);
    }

    public static KeyPair generateKeyPair(final SecureRandom random) throws GeneralSecurityException {
        final KeyPairGenerator generator = KeyPairGenerator.getInstance(KEY_ALGORITHM);
        generator.initialize(CURVE, random);
        return generator.generateKeyPair();
    }

    /**
     * Decodes an X.509 encoded public key, accepting X25519 keys only.
     *
     * @param encoded X.509 encoded key
     * @return the decoded key
     * @throws GeneralSecurityException if the key is malformed or not an X25519 key
     */
    public static PublicKey decodePublicKey(final byte[] encoded) throws GeneralSecurityException {
        if (encoded.length > MAX_PUBLIC_KEY_LENGTH) {
            throw new InvalidKeyException("Public key too long");
        }

        final PublicKey key = KeyFactory.getInstance(KEY_ALGORITHM).generatePublic(new X509EncodedKeySpec(encoded));
        requireCurve(key);
        return key;
    }

    /**
     * Derives the session keys.
     *
     * @param ownKeyPair      own key pair
     * @param peerKey         public key of the other side
     * @param ownIsServer     whether the own key pair is the server's (side A)
     * @param protocolVersion protocol version, including the snapshot bit for snapshots
     * @param salt            salt sent by the server
     * @param authenticate    whether the server asked for authentication
     * @param serverName      server name sent by the server
     * @param clientName      the client's name
     * @return the session keys
     * @throws GeneralSecurityException if the keys are not X25519 keys or the agreement fails
     */
    public static SessionKeys26_4 derive(
        final KeyPair ownKeyPair, final PublicKey peerKey, final boolean ownIsServer,
        final int protocolVersion, final long salt, final boolean authenticate, final String serverName, final String clientName
    ) throws GeneralSecurityException {
        requireCurve(peerKey);
        final PublicKey serverKey = ownIsServer ? ownKeyPair.getPublic() : peerKey;
        final PublicKey clientKey = ownIsServer ? peerKey : ownKeyPair.getPublic();

        final KeyAgreement agreement = KeyAgreement.getInstance(KEY_ALGORITHM);
        agreement.init(ownKeyPair.getPrivate(), CURVE);
        agreement.doPhase(peerKey, true);
        final byte[] sharedSecret = agreement.generateSecret();

        final byte[] extractSalt = ByteBuffer.allocate(Long.BYTES * (1 + SALT_CONSTANT.length))
            .putLong(salt).putLong(SALT_CONSTANT[0]).putLong(SALT_CONSTANT[1]).putLong(SALT_CONSTANT[2]).array();
        final byte[] pseudoRandomKey = hmac(extractSalt, sharedSecret);
        Arrays.fill(sharedSecret, (byte) 0);

        final String connectionParams = "a=" + serverName + ";b=" + clientName + ";protocol=" + protocolVersion;
        final String authParams = "a=" + serverName + ";b=" + clientName;
        final byte[] aToB = expand(pseudoRandomKey, "a_to_b;" + connectionParams, STREAM_KEY_LENGTH);
        final byte[] bToA = expand(pseudoRandomKey, "b_to_a;" + connectionParams, STREAM_KEY_LENGTH);
        final byte[] authKey = expand(pseudoRandomKey, "authenticate;" + authParams, SIGNATURE_KEY_LENGTH);
        final byte[] verifyKey = expand(pseudoRandomKey, "verify;" + authParams, SIGNATURE_KEY_LENGTH);
        Arrays.fill(pseudoRandomKey, (byte) 0);

        final Mac integrity = mac(verifyKey);
        integrity.update(ByteBuffer.allocate(Integer.BYTES).putInt(protocolVersion).array());
        integrity.update(SEPARATOR);
        integrity.update(ByteBuffer.allocate(Long.BYTES).putLong(salt).array());
        integrity.update(SEPARATOR);
        integrity.update((byte) (authenticate ? 1 : 2));
        integrity.update(SEPARATOR);
        integrity.update(serverName.getBytes(StandardCharsets.UTF_8));
        integrity.update(SEPARATOR);
        integrity.update(serverKey.getEncoded());
        integrity.update(SEPARATOR);
        integrity.update(clientName.getBytes(StandardCharsets.UTF_8));
        integrity.update(SEPARATOR);
        integrity.update(clientKey.getEncoded());
        final byte[] integrityDigest = integrity.doFinal();

        final Mac authentication = mac(authKey);
        authentication.update(serverKey.getEncoded());
        authentication.update(SEPARATOR);
        authentication.update(clientKey.getEncoded());
        final String authenticationDigest = base32Hex(Arrays.copyOf(authentication.doFinal(), AUTH_DIGEST_BYTES));
        Arrays.fill(authKey, (byte) 0);
        Arrays.fill(verifyKey, (byte) 0);

        return new SessionKeys26_4(aToB, bToA, integrityDigest, authenticationDigest);
    }

    /**
     * Encodes data as unpadded RFC 4648 base32hex with upper case letters.
     *
     * @param data data, its length a multiple of 5 bytes
     * @return the encoded string
     */
    public static String base32Hex(final byte[] data) {
        if (data.length % 5 != 0) {
            throw new IllegalArgumentException("Only whole 5 byte groups are supported");
        }

        final StringBuilder builder = new StringBuilder(data.length * 8 / 5);
        long buffer = 0;
        int bits = 0;
        for (final byte b : data) {
            buffer = (buffer << 8) | (b & 0xFF);
            bits += 8;
            while (bits >= 5) {
                builder.append(BASE32_HEX[(int) (buffer >> (bits - 5)) & 31]);
                bits -= 5;
            }
        }
        return builder.toString();
    }

    private static void requireCurve(final PublicKey key) throws InvalidKeyException {
        if (!(key instanceof final XECPublicKey xecKey) || !(xecKey.getParams() instanceof final NamedParameterSpec spec)
            || !spec.getName().equals(CURVE.getName())) {
            throw new InvalidKeyException("Not an X25519 key");
        }
    }

    private static byte[] expand(final byte[] pseudoRandomKey, final String info, final int length) throws GeneralSecurityException {
        final Mac mac = mac(pseudoRandomKey);
        final byte[] infoBytes = info.getBytes(StandardCharsets.UTF_8);
        final byte[] output = new byte[length];
        byte[] block = new byte[0];
        int position = 0;
        for (int counter = 1; position < length; counter++) {
            mac.update(block);
            mac.update(infoBytes);
            mac.update((byte) counter);
            block = mac.doFinal();
            final int copied = Math.min(block.length, length - position);
            System.arraycopy(block, 0, output, position, copied);
            position += copied;
        }
        return output;
    }

    private static byte[] hmac(final byte[] key, final byte[] data) throws GeneralSecurityException {
        return mac(key).doFinal(data);
    }

    private static Mac mac(final byte[] key) throws GeneralSecurityException {
        final Mac mac = Mac.getInstance(MAC_ALGORITHM);
        mac.init(new SecretKeySpec(key, MAC_ALGORITHM));
        return mac;
    }

    public byte[] serverToClientKey() {
        return serverToClientKey;
    }

    public byte[] clientToServerKey() {
        return clientToServerKey;
    }

    public byte[] serverToClientIv() {
        return serverToClientIv;
    }

    public byte[] clientToServerIv() {
        return clientToServerIv;
    }

    /**
     * Returns the digest the client sends with its key, proving both sides saw the same values.
     *
     * @return integrity digest
     */
    public byte[] integrityDigest() {
        return integrityDigest;
    }

    /**
     * Returns the server id the client gave to the session server when joining.
     *
     * @return server id sent to the session server
     */
    public String authenticationDigest() {
        return authenticationDigest;
    }

    @Override
    public String toString() {
        return "SessionKeys26_4";
    }
}

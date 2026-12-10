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

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.X509EncodedKeySpec;
import javax.crypto.Cipher;

/**
 * The client's half of the login key exchange used before 26.4: an AES secret sent RSA encrypted to the server,
 * and the server id both sides give to the session server.
 */
public final class LegacyLoginCrypt {

    public static final int SECRET_LENGTH = 16;
    private static final String RSA_CIPHER = "RSA/ECB/PKCS1Padding";

    private LegacyLoginCrypt() {
    }

    public static byte[] generateSecret(final SecureRandom random) {
        final byte[] secret = new byte[SECRET_LENGTH];
        random.nextBytes(secret);
        return secret;
    }

    public static PublicKey decodePublicKey(final byte[] encoded) throws GeneralSecurityException {
        return KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(encoded));
    }

    public static byte[] encrypt(final PublicKey key, final byte[] data) throws GeneralSecurityException {
        final Cipher cipher = Cipher.getInstance(RSA_CIPHER);
        cipher.init(Cipher.ENCRYPT_MODE, key);
        return cipher.doFinal(data);
    }

    /**
     * Returns the server id given to the session server, the signed hexadecimal SHA-1 of the server id, secret and public key.
     *
     * @param serverId  server id sent by the server
     * @param secret    shared AES secret
     * @param publicKey the server's X.509 encoded public key
     * @return the server id given to the session server
     */
    public static String serverHash(final String serverId, final byte[] secret, final byte[] publicKey) throws GeneralSecurityException {
        final MessageDigest digest = MessageDigest.getInstance("SHA-1");
        digest.update(serverId.getBytes(StandardCharsets.ISO_8859_1));
        digest.update(secret);
        digest.update(publicKey);
        return new BigInteger(digest.digest()).toString(16);
    }
}

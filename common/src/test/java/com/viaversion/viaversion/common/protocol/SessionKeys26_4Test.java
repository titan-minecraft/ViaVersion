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

import com.viaversion.viaversion.protocols.v26_3to26_4.crypto.LegacyLoginCrypt;
import com.viaversion.viaversion.protocols.v26_3to26_4.crypto.SessionKeys26_4;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.spec.NamedParameterSpec;
import java.util.Arrays;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import static com.viaversion.viaversion.common.protocol.LoginTestKeys.HEX;

/**
 * Known answers of the 26.4 key schedule, produced with the JDK 25 KDF API the game itself uses for the RFC 7748 key pairs,
 * salt 0x0123456789ABCDEF, player "Notch" and protocol 778.
 */
class SessionKeys26_4Test {

    private static final long SALT = 0x0123456789ABCDEFL;
    private static final int PROTOCOL = 778;
    private static final String NAME = "Notch";

    @Test
    void testKnownAnswers() throws GeneralSecurityException {
        final KeyPair server = LoginTestKeys.server();
        final KeyPair client = LoginTestKeys.client();
        Assertions.assertEquals("302a300506032b656e0321008520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a", HEX.formatHex(server.getPublic().getEncoded()));

        final SessionKeys26_4 keys = SessionKeys26_4.derive(server, client.getPublic(), true, PROTOCOL, SALT, true, SessionKeys26_4.SERVER_NAME, NAME);
        Assertions.assertEquals("e43c9780a3c8465c80f85c516dd1b941", HEX.formatHex(keys.serverToClientKey()));
        Assertions.assertEquals("61809c0ade120a300a6d70968f1e7def", HEX.formatHex(keys.clientToServerKey()));
        Assertions.assertEquals("3d727d23d44c65a4c7ab7b77b491605d08bbebfbff1ccb3031173b5e9d3afe94", HEX.formatHex(keys.integrityDigest()));
        Assertions.assertEquals("0O7TGJ3DAJT8N32EITJNF01JB980L76V4SB0FODR", keys.authenticationDigest());
        Assertions.assertEquals("f21a1fdb6bb145bf7aae5fd491984c65", HEX.formatHex(keys.serverToClientIv()));
        Assertions.assertEquals("e94636aee21a6c0bf932feca68cd8cf5", HEX.formatHex(keys.clientToServerIv()));
    }

    @Test
    void testClientSideAgrees() throws GeneralSecurityException {
        final KeyPair server = SessionKeys26_4.generateKeyPair(new SecureRandom());
        final KeyPair client = SessionKeys26_4.generateKeyPair(new SecureRandom());
        final SessionKeys26_4 serverKeys = SessionKeys26_4.derive(server, client.getPublic(), true, PROTOCOL, SALT, true, SessionKeys26_4.SERVER_NAME, NAME);
        final SessionKeys26_4 clientKeys = SessionKeys26_4.derive(client, server.getPublic(), false, PROTOCOL, SALT, true, SessionKeys26_4.SERVER_NAME, NAME);
        Assertions.assertArrayEquals(serverKeys.serverToClientKey(), clientKeys.serverToClientKey());
        Assertions.assertArrayEquals(serverKeys.clientToServerKey(), clientKeys.clientToServerKey());
        Assertions.assertArrayEquals(serverKeys.integrityDigest(), clientKeys.integrityDigest());
        Assertions.assertArrayEquals(serverKeys.serverToClientIv(), clientKeys.serverToClientIv());
        Assertions.assertEquals(serverKeys.authenticationDigest(), clientKeys.authenticationDigest());
        Assertions.assertEquals(40, serverKeys.authenticationDigest().length());

        // Any difference in the signed values changes the digest
        final SessionKeys26_4 otherName = SessionKeys26_4.derive(client, server.getPublic(), false, PROTOCOL, SALT, true, SessionKeys26_4.SERVER_NAME, "Notch2");
        final SessionKeys26_4 otherAuth = SessionKeys26_4.derive(client, server.getPublic(), false, PROTOCOL, SALT, false, SessionKeys26_4.SERVER_NAME, NAME);
        final SessionKeys26_4 otherProtocol = SessionKeys26_4.derive(client, server.getPublic(), false, PROTOCOL + 1, SALT, true, SessionKeys26_4.SERVER_NAME, NAME);
        Assertions.assertFalse(Arrays.equals(serverKeys.integrityDigest(), otherName.integrityDigest()));
        Assertions.assertFalse(Arrays.equals(serverKeys.integrityDigest(), otherAuth.integrityDigest()));
        Assertions.assertFalse(Arrays.equals(serverKeys.integrityDigest(), otherProtocol.integrityDigest()));
    }

    @Test
    void testRejectsOtherCurves() throws GeneralSecurityException {
        final KeyPairGenerator x448 = KeyPairGenerator.getInstance("XDH");
        x448.initialize(NamedParameterSpec.X448);
        final byte[] x448Key = x448.generateKeyPair().getPublic().getEncoded();
        Assertions.assertThrows(GeneralSecurityException.class, () -> SessionKeys26_4.decodePublicKey(x448Key));

        final KeyPairGenerator rsa = KeyPairGenerator.getInstance("RSA");
        rsa.initialize(1024);
        final byte[] rsaKey = rsa.generateKeyPair().getPublic().getEncoded();
        Assertions.assertThrows(GeneralSecurityException.class, () -> SessionKeys26_4.decodePublicKey(rsaKey));
        Assertions.assertThrows(GeneralSecurityException.class, () -> SessionKeys26_4.decodePublicKey(new byte[]{1, 2, 3}));
        Assertions.assertThrows(GeneralSecurityException.class, () -> SessionKeys26_4.decodePublicKey(new byte[SessionKeys26_4.MAX_PUBLIC_KEY_LENGTH + 1]));
        Assertions.assertArrayEquals(LoginTestKeys.client().getPublic().getEncoded(), SessionKeys26_4.decodePublicKey(LoginTestKeys.client().getPublic().getEncoded()).getEncoded());
    }

    @Test
    void testBase32Hex() {
        // RFC 4648 section 10
        Assertions.assertEquals("CPNMUOJ1", SessionKeys26_4.base32Hex("fooba".getBytes(StandardCharsets.US_ASCII)));
        Assertions.assertEquals("", SessionKeys26_4.base32Hex(new byte[0]));
        Assertions.assertEquals("VVVVVVVV", SessionKeys26_4.base32Hex(new byte[]{-1, -1, -1, -1, -1}));
    }

    @Test
    void testLegacyServerHash() throws GeneralSecurityException {
        // The well known examples of the signed hexadecimal SHA-1 used by the session server
        Assertions.assertEquals("4ed1f46bbe04bc756bcb17c0c7ce3e4632f06a48", LegacyLoginCrypt.serverHash("Notch", new byte[0], new byte[0]));
        Assertions.assertEquals("-7c9d5b0044c130109a5d7b5fb5c317c02b4e28c1", LegacyLoginCrypt.serverHash("jeb_", new byte[0], new byte[0]));
        Assertions.assertEquals("88e16a1019277b15d58faf0541e11910eb756f6", LegacyLoginCrypt.serverHash("simon", new byte[0], new byte[0]));

        // Server id, then secret, then key
        Assertions.assertEquals(LegacyLoginCrypt.serverHash("Notch", new byte[0], new byte[0]),
            LegacyLoginCrypt.serverHash("", "No".getBytes(StandardCharsets.US_ASCII), "tch".getBytes(StandardCharsets.US_ASCII)));
    }
}

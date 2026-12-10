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

import java.math.BigInteger;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.spec.NamedParameterSpec;
import java.security.spec.XECPrivateKeySpec;
import java.security.spec.XECPublicKeySpec;
import java.util.HexFormat;

/**
 * Fixed X25519 key pairs from RFC 7748 section 6.1, the server being Alice and the client Bob.
 */
final class LoginTestKeys {

    static final HexFormat HEX = HexFormat.of();

    private LoginTestKeys() {
    }

    static KeyPair server() {
        return pair("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a", "8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a");
    }

    static KeyPair client() {
        return pair("5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb", "de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f");
    }

    private static KeyPair pair(final String privateKey, final String publicKey) {
        try {
            final KeyFactory factory = KeyFactory.getInstance("XDH");
            return new KeyPair(
                factory.generatePublic(new XECPublicKeySpec(NamedParameterSpec.X25519, littleEndian(publicKey))),
                factory.generatePrivate(new XECPrivateKeySpec(NamedParameterSpec.X25519, HEX.parseHex(privateKey)))
            );
        } catch (final Exception e) {
            throw new AssertionError(e);
        }
    }

    private static BigInteger littleEndian(final String hex) {
        final byte[] bytes = HEX.parseHex(hex);
        final byte[] reversed = new byte[bytes.length];
        for (int i = 0; i < bytes.length; i++) {
            reversed[i] = bytes[bytes.length - 1 - i];
        }
        reversed[0] &= 0x7F;
        return new BigInteger(1, reversed);
    }
}

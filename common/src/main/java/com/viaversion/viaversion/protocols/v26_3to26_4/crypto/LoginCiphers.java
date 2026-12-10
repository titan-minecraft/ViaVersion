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

import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPipeline;
import java.security.GeneralSecurityException;
import javax.crypto.Cipher;
import javax.crypto.ShortBufferException;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Encrypts the connection of a 26.4+ client at the socket edge of the pipeline, below everything the server installs.
 * <p>
 * Once the server enables its own pre-26.4 encryption (handlers named {@value #SERVER_DECRYPT} and {@value #SERVER_ENCRYPT}),
 * the edge handlers also transcode between the two: bytes towards the server are encrypted again with the secret ViaVersion
 * gave the server, and bytes from the server are decrypted with it before being encrypted for the client.
 * <p>
 * The handlers check for the server's handlers on every read and write, all on the channel's event loop. The server adds them
 * on the event loop while handling the key packet, so the first bytes either way after that point are exactly the first bytes
 * its ciphers see.
 */
public final class LoginCiphers {

    public static final String DECODER_NAME = "via-decrypt";
    public static final String ENCODER_NAME = "via-encrypt";
    public static final String SERVER_DECRYPT = "decrypt";
    public static final String SERVER_ENCRYPT = "encrypt";
    private static final String STREAM_CIPHER = "AES/CFB8/NoPadding";

    private LoginCiphers() {
    }

    /**
     * Installs the client facing ciphers at the head of the pipeline. Must be called on the channel's event loop.
     *
     * @param channel channel
     * @param keys    session keys
     * @throws GeneralSecurityException if the ciphers cannot be created
     * @throws IllegalStateException    if the connection is already encrypted
     */
    public static void install(final Channel channel, final SessionKeys26_4 keys) throws GeneralSecurityException {
        final ChannelPipeline pipeline = channel.pipeline();
        if (pipeline.get(DECODER_NAME) != null || pipeline.get(ENCODER_NAME) != null
            || pipeline.get(SERVER_DECRYPT) != null || pipeline.get(SERVER_ENCRYPT) != null) {
            throw new IllegalStateException("Connection is already encrypted");
        }

        final Cipher decrypt = cipher(Cipher.DECRYPT_MODE, keys.clientToServerKey(), keys.clientToServerIv());
        final Cipher encrypt = cipher(Cipher.ENCRYPT_MODE, keys.serverToClientKey(), keys.serverToClientIv());
        pipeline.addFirst(ENCODER_NAME, new LoginCipherEncoder(encrypt));
        pipeline.addFirst(DECODER_NAME, new LoginCipherDecoder(decrypt));
    }

    /**
     * Sets the secret given to the server, to be used once the server enables its encryption.
     *
     * @param channel channel
     * @param secret  AES secret, used as both key and IV by servers before 26.4
     * @throws IllegalStateException if the ciphers are not installed
     */
    public static void setServerSecret(final Channel channel, final byte[] secret) {
        final ChannelPipeline pipeline = channel.pipeline();
        if (!(pipeline.get(DECODER_NAME) instanceof final LoginCipherDecoder decoder)
            || !(pipeline.get(ENCODER_NAME) instanceof final LoginCipherEncoder encoder)) {
            throw new IllegalStateException("Login ciphers are not installed");
        }

        decoder.setServerSecret(secret.clone());
        encoder.setServerSecret(secret.clone());
    }

    static Cipher cipher(final int mode, final byte[] key, final byte[] iv) throws GeneralSecurityException {
        final Cipher cipher = Cipher.getInstance(STREAM_CIPHER);
        cipher.init(mode, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
        return cipher;
    }

    /**
     * Runs the readable bytes of the buffer through the cipher into a new buffer, releasing the input.
     */
    static ByteBuf process(final ChannelHandlerContext ctx, final Cipher cipher, final ByteBuf in) throws ShortBufferException {
        try {
            final int length = in.readableBytes();
            final ByteBuf out = ctx.alloc().heapBuffer(length);
            try {
                final byte[] input;
                final int inputOffset;
                if (in.hasArray()) {
                    input = in.array();
                    inputOffset = in.arrayOffset() + in.readerIndex();
                } else {
                    input = new byte[length];
                    in.getBytes(in.readerIndex(), input);
                    inputOffset = 0;
                }

                final int written = cipher.update(input, inputOffset, length, out.array(), out.arrayOffset() + out.writerIndex());
                if (written != length) {
                    throw new IllegalStateException("Stream cipher output length mismatch");
                }
                out.writerIndex(out.writerIndex() + length);
                return out;
            } catch (final Throwable t) {
                out.release();
                throw t;
            }
        } finally {
            in.release();
        }
    }
}

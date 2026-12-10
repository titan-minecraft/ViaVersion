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
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import javax.crypto.Cipher;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Decrypts what a 26.4+ client sends and, once the server has enabled its own encryption, encrypts it again for the server.
 */
final class LoginCipherDecoder extends ChannelInboundHandlerAdapter {

    private final Cipher clientCipher;
    private byte @Nullable [] serverSecret;
    private @Nullable Cipher serverCipher;

    LoginCipherDecoder(final Cipher clientCipher) {
        this.clientCipher = clientCipher;
    }

    void setServerSecret(final byte[] serverSecret) {
        this.serverSecret = serverSecret;
    }

    @Override
    public void channelRead(final ChannelHandlerContext ctx, final Object msg) throws Exception {
        if (!(msg instanceof final ByteBuf buf)) {
            super.channelRead(ctx, msg);
            return;
        }

        final ByteBuf out;
        try {
            if (serverCipher == null && ctx.pipeline().get(LoginCiphers.SERVER_DECRYPT) != null) {
                if (serverSecret == null) {
                    throw new IllegalStateException("Server enabled encryption without a known secret");
                }
                serverCipher = LoginCiphers.cipher(Cipher.ENCRYPT_MODE, serverSecret, serverSecret);
            }
        } catch (final Exception e) {
            buf.release();
            ctx.close();
            return;
        }

        try {
            final ByteBuf decrypted = LoginCiphers.process(ctx, clientCipher, buf);
            out = serverCipher != null ? LoginCiphers.process(ctx, serverCipher, decrypted) : decrypted;
        } catch (final Exception e) {
            ctx.close();
            return;
        }
        ctx.fireChannelRead(out);
    }
}

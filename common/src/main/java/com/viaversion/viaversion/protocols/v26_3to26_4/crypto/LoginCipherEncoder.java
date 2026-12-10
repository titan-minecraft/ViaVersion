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
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import javax.crypto.Cipher;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Encrypts what is sent to a 26.4+ client, first decrypting what the server encrypted itself once it has enabled its encryption.
 */
final class LoginCipherEncoder extends ChannelOutboundHandlerAdapter {

    private final Cipher clientCipher;
    private byte @Nullable [] serverSecret;
    private @Nullable Cipher serverCipher;

    LoginCipherEncoder(final Cipher clientCipher) {
        this.clientCipher = clientCipher;
    }

    void setServerSecret(final byte[] serverSecret) {
        this.serverSecret = serverSecret;
    }

    @Override
    public void write(final ChannelHandlerContext ctx, final Object msg, final ChannelPromise promise) throws Exception {
        if (!(msg instanceof final ByteBuf buf)) {
            super.write(ctx, msg, promise);
            return;
        }

        try {
            if (serverCipher == null && ctx.pipeline().get(LoginCiphers.SERVER_ENCRYPT) != null) {
                if (serverSecret == null) {
                    throw new IllegalStateException("Server enabled encryption without a known secret");
                }
                serverCipher = LoginCiphers.cipher(Cipher.DECRYPT_MODE, serverSecret, serverSecret);
            }
        } catch (final Exception e) {
            buf.release();
            promise.tryFailure(e);
            ctx.close();
            return;
        }

        final ByteBuf out;
        try {
            final ByteBuf plain = serverCipher != null ? LoginCiphers.process(ctx, serverCipher, buf) : buf;
            out = LoginCiphers.process(ctx, clientCipher, plain);
        } catch (final Exception e) {
            promise.tryFailure(e);
            ctx.close();
            return;
        }
        ctx.write(out, promise);
    }
}

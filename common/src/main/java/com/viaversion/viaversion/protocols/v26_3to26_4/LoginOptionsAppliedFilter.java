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

import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelPipeline;

/**
 * Removes the one frame a 26.4+ client answers the applied connection options with.
 * <p>
 * The client sends it before it starts compressing, while a server before 26.4 already expects compressed frames by then.
 * Being the last uncompressed frame, it has to be taken out before the server's own frame handling gets to see it.
 */
final class LoginOptionsAppliedFilter extends ChannelInboundHandlerAdapter {

    private static final String NAME = "via-options-applied";
    private static final String[] FRAME_DECODER_NAMES = {"splitter", "frame-decoder"};
    private static final byte FRAME_LENGTH = 1;
    private static final byte OPTIONS_APPLIED_ID = 5;
    private boolean readLength;

    static void install(final Channel channel) {
        final ChannelPipeline pipeline = channel.pipeline();
        if (pipeline.get(NAME) != null) {
            return;
        }

        final LoginOptionsAppliedFilter filter = new LoginOptionsAppliedFilter();
        for (final String name : FRAME_DECODER_NAMES) {
            if (pipeline.get(name) != null) {
                pipeline.addBefore(name, NAME, filter);
                return;
            }
        }
        pipeline.addFirst(NAME, filter);
    }

    @Override
    public void channelRead(final ChannelHandlerContext ctx, final Object msg) throws Exception {
        if (!(msg instanceof final ByteBuf buf)) {
            super.channelRead(ctx, msg);
            return;
        }

        if (!readLength) {
            if (!buf.isReadable()) {
                buf.release();
                return;
            }
            if (buf.getByte(buf.readerIndex()) != FRAME_LENGTH) {
                // Not the expected frame, leave the stream alone
                ctx.pipeline().remove(this);
                ctx.fireChannelRead(buf);
                return;
            }

            buf.skipBytes(1);
            readLength = true;
        }

        if (!buf.isReadable()) {
            buf.release();
            return;
        }

        ctx.pipeline().remove(this);
        if (buf.getByte(buf.readerIndex()) == OPTIONS_APPLIED_ID) {
            buf.skipBytes(1);
            if (buf.isReadable()) {
                ctx.fireChannelRead(buf);
            } else {
                buf.release();
            }
            return;
        }

        // Some other single byte frame, put its length back
        final ByteBuf restored = ctx.alloc().buffer(1 + buf.readableBytes());
        restored.writeByte(FRAME_LENGTH);
        restored.writeBytes(buf);
        buf.release();
        ctx.fireChannelRead(restored);
    }
}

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
package com.viaversion.viaversion.bukkit.providers;

import com.viaversion.viaversion.api.Via;
import com.viaversion.viaversion.bukkit.util.NMSUtil;
import com.viaversion.viaversion.protocols.v26_3to26_4.provider.LoginAuthenticationProvider;
import com.viaversion.viaversion.protocols.v26_3to26_4.provider.ServerIdMappings;
import com.viaversion.viaversion.protocols.v26_3to26_4.provider.SessionServiceHook;
import com.viaversion.viaversion.util.ReflectionUtil;

/**
 * Translates the server ids of the server's own session checks, so 26.4+ clients can join an online mode server directly.
 */
public final class BukkitLoginAuthenticationProvider extends LoginAuthenticationProvider {

    private final ServerIdMappings mappings = new ServerIdMappings();
    private final boolean available;

    public BukkitLoginAuthenticationProvider() {
        this.available = install();
    }

    private boolean install() {
        try {
            final Class<?> serverClass = NMSUtil.nms("MinecraftServer", "net.minecraft.server.MinecraftServer");
            final Object server = ReflectionUtil.invokeStatic(serverClass, "getServer");
            if (server == null) {
                throw new IllegalStateException("No server instance");
            }

            SessionServiceHook.install(server, mappings);
            return true;
        } catch (final Throwable t) {
            Via.getPlatform().getLogger().info("26.4+ clients cannot join this server in online mode without a proxy: " + t);
            return false;
        }
    }

    @Override
    public boolean isAvailable() {
        return available;
    }

    @Override
    public void registerServerId(final String serverSideId, final String clientSideId) {
        if (!available) {
            throw new IllegalStateException("Session service is not wrapped");
        }
        mappings.register(serverSideId, clientSideId);
    }
}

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
package com.viaversion.viaversion.protocols.v26_3to26_4.provider;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Server ids checked by the server mapped to the ones clients joined with, each usable once and only for a short time.
 */
public final class ServerIdMappings {

    public static final long DEFAULT_LIFETIME_MILLIS = TimeUnit.SECONDS.toMillis(60);
    private final Map<String, Entry> mappings = new ConcurrentHashMap<>();
    private final LongSupplier clock;
    private final long lifetimeNanos;

    public ServerIdMappings() {
        this(System::nanoTime, DEFAULT_LIFETIME_MILLIS);
    }

    public ServerIdMappings(final LongSupplier nanoClock, final long lifetimeMillis) {
        this.clock = nanoClock;
        this.lifetimeNanos = TimeUnit.MILLISECONDS.toNanos(lifetimeMillis);
    }

    public void register(final String serverSideId, final String clientSideId) {
        final long now = clock.getAsLong();
        mappings.values().removeIf(entry -> entry.expired(now));
        mappings.put(serverSideId, new Entry(clientSideId, now + lifetimeNanos));
    }

    /**
     * Removes and returns the client side id registered for the server side id, if not expired.
     *
     * @param serverSideId server side id
     * @return client side id, or null if none or expired
     */
    public @Nullable String take(final String serverSideId) {
        final Entry entry = mappings.remove(serverSideId);
        if (entry == null || entry.expired(clock.getAsLong())) {
            return null;
        }
        return entry.clientSideId();
    }

    public int size() {
        return mappings.size();
    }

    private record Entry(String clientSideId, long expiresAt) {

        boolean expired(final long now) {
            return now - expiresAt > 0;
        }
    }
}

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

import com.viaversion.viaversion.api.platform.providers.Provider;

/**
 * Lets the server's own session check verify a 26.4+ client that ViaVersion ran the login key exchange with.
 * <p>
 * The server checks the id it computed for its pre-26.4 exchange with ViaVersion, while the client joined with the
 * id of its 26.4 exchange. A platform able to translate one to the other in the server's session service provides it here.
 * Without one, 26.4+ clients are disconnected when the server asks for encryption.
 */
public class LoginAuthenticationProvider implements Provider {

    /**
     * Returns whether the server's session checks are translated.
     *
     * @return whether the server's session checks are translated
     */
    public boolean isAvailable() {
        return false;
    }

    /**
     * Registers the server id the client joined with for the one the server will check, to be used once and shortly.
     *
     * @param serverSideId server id the server will ask the session server about
     * @param clientSideId server id the client gave to the session server
     */
    public void registerServerId(final String serverSideId, final String clientSideId) {
        throw new UnsupportedOperationException("Online mode logins are not translated on this platform");
    }
}

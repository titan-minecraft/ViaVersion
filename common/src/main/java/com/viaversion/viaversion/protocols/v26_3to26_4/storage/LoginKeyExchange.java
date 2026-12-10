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
package com.viaversion.viaversion.protocols.v26_3to26_4.storage;

import com.google.common.base.Preconditions;
import com.viaversion.viaversion.api.connection.StorableObject;
import com.viaversion.viaversion.protocols.v26_3to26_4.crypto.SessionKeys26_4;
import java.security.KeyPair;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * The state of the 26.4 login key exchange ViaVersion runs with the client in place of the server's own.
 */
public final class LoginKeyExchange implements StorableObject {

    private final String username;
    private Phase phase = Phase.AWAITING_SERVER_HELLO;
    private @Nullable KeyPair keyPair;
    private long salt;
    private @Nullable String serverId;
    private byte @Nullable [] serverPublicKey;
    private byte @Nullable [] challenge;
    private @Nullable SessionKeys26_4 sessionKeys;

    public LoginKeyExchange(final String username) {
        this.username = username;
    }

    public void awaitKey(final String serverId, final byte[] serverPublicKey, final byte[] challenge, final KeyPair keyPair, final long salt) {
        Preconditions.checkState(phase == Phase.AWAITING_SERVER_HELLO, "Unexpected phase %s", phase);
        this.serverId = serverId;
        this.serverPublicKey = serverPublicKey;
        this.challenge = challenge;
        this.keyPair = keyPair;
        this.salt = salt;
        this.phase = Phase.AWAITING_KEY;
    }

    public void awaitOptionsApplied(final SessionKeys26_4 sessionKeys) {
        Preconditions.checkState(phase == Phase.AWAITING_KEY, "Unexpected phase %s", phase);
        this.sessionKeys = sessionKeys;
        this.keyPair = null;
        this.phase = Phase.AWAITING_OPTIONS_APPLIED;
    }

    public void done() {
        Preconditions.checkState(phase == Phase.AWAITING_OPTIONS_APPLIED, "Unexpected phase %s", phase);
        clearSecrets();
        this.phase = Phase.DONE;
    }

    public void fail() {
        clearSecrets();
        this.phase = Phase.FAILED;
    }

    private void clearSecrets() {
        this.keyPair = null;
        this.sessionKeys = null;
        this.challenge = null;
    }

    /**
     * Returns whether login packets other than the next expected one must be refused, as the exchange is in progress or has failed.
     *
     * @return whether other login packets are refused
     */
    public boolean blocksLogin() {
        return phase == Phase.AWAITING_KEY || phase == Phase.AWAITING_OPTIONS_APPLIED || phase == Phase.FAILED;
    }

    public Phase phase() {
        return phase;
    }

    public String username() {
        return username;
    }

    public KeyPair keyPair() {
        return Preconditions.checkNotNull(keyPair);
    }

    public long salt() {
        return salt;
    }

    public String serverId() {
        return Preconditions.checkNotNull(serverId);
    }

    public byte[] serverPublicKey() {
        return Preconditions.checkNotNull(serverPublicKey);
    }

    public byte[] challenge() {
        return Preconditions.checkNotNull(challenge);
    }

    public SessionKeys26_4 sessionKeys() {
        return Preconditions.checkNotNull(sessionKeys);
    }

    @Override
    public String toString() {
        return "LoginKeyExchange{phase=" + phase + "}";
    }

    public enum Phase {
        AWAITING_SERVER_HELLO,
        AWAITING_KEY,
        AWAITING_OPTIONS_APPLIED,
        DONE,
        FAILED
    }
}

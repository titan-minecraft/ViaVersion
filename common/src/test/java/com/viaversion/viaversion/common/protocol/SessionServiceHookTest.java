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

import com.viaversion.viaversion.protocols.v26_3to26_4.provider.ServerIdMappings;
import com.viaversion.viaversion.protocols.v26_3to26_4.provider.SessionServiceHook;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

/**
 * The session service wrapper against the shapes of the authlib session service and its holders over the supported versions.
 */
public class SessionServiceHookTest {

    private static final String SERVER_SIDE = "-7c9d5b0044c130109a5d7b5fb5c317c02b4e28c1";
    private static final String CLIENT_SIDE = "0O7TGJ3DAJT8N32EITJNF01JB980L76V4SB0FODR";

    @Test
    void testLegacySignatureInField() throws ReflectiveOperationException {
        // 1.8 to 1.11: hasJoinedServer(GameProfile, String) held directly by the server
        final LegacyService service = new LegacyService();
        final DirectOwner owner = new DirectOwner(service);
        final ServerIdMappings mappings = new ServerIdMappings();
        Assertions.assertEquals(1, SessionServiceHook.install(owner, mappings));
        Assertions.assertNotSame(service, owner.sessionService);

        mappings.register(SERVER_SIDE, CLIENT_SIDE);
        Assertions.assertEquals("Notch", owner.sessionService.hasJoinedServer("Notch", SERVER_SIDE));
        Assertions.assertEquals(List.of(CLIENT_SIDE), service.serverIds);

        // Single use
        owner.sessionService.hasJoinedServer("Notch", SERVER_SIDE);
        Assertions.assertEquals(List.of(CLIENT_SIDE, SERVER_SIDE), service.serverIds);
        Assertions.assertEquals("unchanged", owner.sessionService.other("unchanged"));
    }

    @Test
    void testAddressSignatureInPlainHolder() throws ReflectiveOperationException {
        // 1.12 to 1.20.1: hasJoinedServer(GameProfile, String, InetAddress), here held by a plain class
        final AddressService service = new AddressService();
        final PlainOwner owner = new PlainOwner(new PlainHolder(service));
        final ServerIdMappings mappings = new ServerIdMappings();
        Assertions.assertEquals(1, SessionServiceHook.install(owner, mappings));

        mappings.register(SERVER_SIDE, CLIENT_SIDE);
        Assertions.assertEquals("Notch", owner.holder.service.hasJoinedServer("Notch", "other", InetAddress.getLoopbackAddress()));
        Assertions.assertEquals("Notch", owner.holder.service.hasJoinedServer("Notch", SERVER_SIDE, null));
        Assertions.assertEquals(List.of("other", CLIENT_SIDE), service.serverIds);
    }

    @Test
    void testModernSignatureInRecord() throws ReflectiveOperationException {
        // 1.20.2+: hasJoinedServer(String, String, InetAddress) inside the Services record, the server a subclass
        final ModernService service = new ModernService();
        final Services original = new Services(service, "kept");
        final RecordOwner owner = new DedicatedOwner(original);
        final ServerIdMappings mappings = new ServerIdMappings();
        Assertions.assertEquals(1, SessionServiceHook.install(owner, mappings));
        Assertions.assertNotSame(original, owner.services);
        Assertions.assertEquals("kept", owner.services.other());

        mappings.register(SERVER_SIDE, CLIENT_SIDE);
        // The profile name is a string too, only the server id may be replaced
        Assertions.assertEquals(SERVER_SIDE, owner.services.sessionService().hasJoinedServer(SERVER_SIDE, "unknown", null));
        Assertions.assertEquals("Notch", owner.services.sessionService().hasJoinedServer("Notch", SERVER_SIDE, null));
        Assertions.assertEquals(List.of("unknown", CLIENT_SIDE), service.serverIds);
        Assertions.assertEquals(SERVER_SIDE, service.names.get(0));

        // Installing again wraps the original service, not the wrapper
        final ServerIdMappings newMappings = new ServerIdMappings();
        SessionServiceHook.install(owner, newMappings);
        newMappings.register("a", "b");
        mappings.register("a", "c");
        owner.services.sessionService().hasJoinedServer("Notch", "a", null);
        Assertions.assertEquals("b", service.serverIds.get(2));
        Assertions.assertEquals(3, service.serverIds.size());
    }

    @Test
    void testRecordReadThroughFields() throws ReflectiveOperationException {
        // Remapped servers (Spigot 1.19 to 1.21): the Services record has fields like a, b, c and accessors that do not match
        // their components, so the record is taken apart through its fields and rebuilt with its canonical constructor
        final ModernService service = new ModernService();
        final RemappedServices original = new RemappedServices(7, service, "kept");
        final RemappedOwner owner = new RemappedOwner(original);
        final ServerIdMappings mappings = new ServerIdMappings();
        Assertions.assertEquals(1, SessionServiceHook.install(owner, mappings));
        Assertions.assertNotSame(original, owner.services);
        Assertions.assertEquals(7, owner.services.a());
        Assertions.assertEquals("kept", owner.services.c());
        Assertions.assertNotSame(service, owner.services.b());

        mappings.register(SERVER_SIDE, CLIENT_SIDE);
        Assertions.assertEquals("Notch", owner.services.b().hasJoinedServer("Notch", SERVER_SIDE, null));
        Assertions.assertEquals(List.of(CLIENT_SIDE), service.serverIds);
    }

    @Test
    void testNoSessionService() {
        Assertions.assertThrows(NoSuchFieldException.class, () -> SessionServiceHook.install(new Object() {
            private final String name = "server";
        }, new ServerIdMappings()));
    }

    @Test
    void testExceptionsPassThrough() throws ReflectiveOperationException {
        final DirectOwner owner = new DirectOwner(new LegacyService() {
            @Override
            public String hasJoinedServer(final String profile, final String serverId) {
                throw new IllegalStateException("unavailable");
            }
        });
        SessionServiceHook.install(owner, new ServerIdMappings());
        Assertions.assertEquals("unavailable", Assertions.assertThrows(IllegalStateException.class, () -> owner.sessionService.hasJoinedServer("Notch", "id")).getMessage());
    }

    @Test
    void testMappingsExpire() {
        final AtomicLong clock = new AtomicLong();
        final ServerIdMappings mappings = new ServerIdMappings(clock::get, 60_000);
        mappings.register("a", "1");
        mappings.register("b", "2");
        clock.addAndGet(59_000_000_000L);
        Assertions.assertEquals("1", mappings.take("a"));
        Assertions.assertNull(mappings.take("a"));

        clock.addAndGet(2_000_000_000L);
        Assertions.assertNull(mappings.take("b"));

        mappings.register("c", "3");
        clock.addAndGet(61_000_000_000L);
        mappings.register("d", "4"); // Removes expired entries
        Assertions.assertEquals(1, mappings.size());
        Assertions.assertEquals("4", mappings.take("d"));
    }

    public interface LegacySessionService {
        String hasJoinedServer(String profile, String serverId);

        String other(String value);
    }

    public interface AddressSessionService {
        String hasJoinedServer(String profile, String serverId, InetAddress address);
    }

    public interface ModernSessionService {
        String hasJoinedServer(String profileName, String serverId, InetAddress address);
    }

    public static class LegacyService implements LegacySessionService {
        final List<String> serverIds = new ArrayList<>();

        @Override
        public String hasJoinedServer(final String profile, final String serverId) {
            serverIds.add(serverId);
            return profile;
        }

        @Override
        public String other(final String value) {
            return value;
        }
    }

    public static final class AddressService implements AddressSessionService {
        final List<String> serverIds = new ArrayList<>();

        @Override
        public String hasJoinedServer(final String profile, final String serverId, final InetAddress address) {
            serverIds.add(serverId);
            return profile;
        }
    }

    public static final class ModernService implements ModernSessionService {
        final List<String> names = new ArrayList<>();
        final List<String> serverIds = new ArrayList<>();

        @Override
        public String hasJoinedServer(final String profileName, final String serverId, final InetAddress address) {
            names.add(profileName);
            serverIds.add(serverId);
            return profileName;
        }
    }

    static final class DirectOwner {
        private final int port = 25565;
        private final LegacySessionService sessionService;

        DirectOwner(final LegacySessionService sessionService) {
            this.sessionService = sessionService;
        }
    }

    static final class PlainHolder {
        private final AddressSessionService service;

        PlainHolder(final AddressSessionService service) {
            this.service = service;
        }
    }

    static final class PlainOwner {
        private final PlainHolder holder;

        PlainOwner(final PlainHolder holder) {
            this.holder = holder;
        }
    }

    record Services(ModernSessionService sessionService, String other) {
    }

    record RemappedServices(int a, ModernSessionService b, String c) {

        // Another constructor taking fewer values, which must not be picked
        RemappedServices(final String c) {
            this(0, null, c);
        }
    }

    static final class RemappedOwner {
        private final RemappedServices services;

        RemappedOwner(final RemappedServices services) {
            this.services = services;
        }
    }

    static class RecordOwner {
        private final Services services;

        RecordOwner(final Services services) {
            this.services = services;
        }
    }

    static final class DedicatedOwner extends RecordOwner {
        private final int ticks = 20;

        DedicatedOwner(final Services services) {
            super(services);
        }
    }
}

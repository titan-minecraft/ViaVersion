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

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

/**
 * Wraps a server's authlib session service so that its session checks ask about the server id registered for the one it computed.
 * <p>
 * Member names are not relied on, as they differ between versions and mappings: session services are found as fields of an
 * interface type declaring {@value #METHOD}, held either by the given object or by a record or class it holds. Only the
 * server id argument of {@value #METHOD} is ever changed, and only for ids registered in the given mappings.
 */
public final class SessionServiceHook {

    public static final String METHOD = "hasJoinedServer";

    private SessionServiceHook() {
    }

    /**
     * Wraps every session service held by the owner, directly or through a record or class it holds.
     *
     * @param owner    object holding the session service, such as the MinecraftServer instance
     * @param mappings server id mappings to apply
     * @return number of session service references wrapped, at least 1
     * @throws ReflectiveOperationException if none was found or one could not be replaced
     */
    public static int install(final Object owner, final ServerIdMappings mappings) throws ReflectiveOperationException {
        final ClassLoader ownerLoader = owner.getClass().getClassLoader();
        int installed = 0;
        for (final Field field : instanceFields(owner.getClass())) {
            final Class<?> type = field.getType();
            if (type.isPrimitive() || type.isArray()) {
                continue;
            }

            if (isSessionService(type)) {
                field.setAccessible(true);
                final Object service = field.get(owner);
                if (service != null) {
                    field.set(owner, wrap(type, service, mappings));
                    installed++;
                }
            } else if (Record.class.isAssignableFrom(type) && hasSessionServiceField(type)) {
                // Not Class#isRecord, which also needs the record attribute that remapping might not keep
                field.setAccessible(true);
                final Object holder = field.get(owner);
                if (holder != null) {
                    field.set(owner, wrapRecord(holder, mappings));
                    installed++;
                }
            } else if (!type.isInterface() && type.getClassLoader() == ownerLoader && ownerLoader != null) {
                installed += wrapHolderFields(field, owner, mappings);
            }
        }

        if (installed == 0) {
            throw new NoSuchFieldException("No session service found in " + owner.getClass().getName());
        }
        return installed;
    }

    private static int wrapHolderFields(final Field holderField, final Object owner, final ServerIdMappings mappings) throws ReflectiveOperationException {
        boolean found = false;
        for (final Field field : instanceFields(holderField.getType())) {
            if (isSessionService(field.getType())) {
                found = true;
                break;
            }
        }
        if (!found) {
            return 0;
        }

        holderField.setAccessible(true);
        final Object holder = holderField.get(owner);
        if (holder == null) {
            return 0;
        }

        int installed = 0;
        for (final Field field : instanceFields(holder.getClass())) {
            if (!isSessionService(field.getType())) {
                continue;
            }

            field.setAccessible(true);
            final Object service = field.get(holder);
            if (service != null) {
                field.set(holder, wrap(field.getType(), service, mappings));
                installed++;
            }
        }
        return installed;
    }

    private static Object wrapRecord(final Object record, final ServerIdMappings mappings) throws ReflectiveOperationException {
        // Read through the fields, which are declared in component order: on remapped servers the accessors
        // are not named after their components, so RecordComponent#getAccessor returns null there
        final List<Field> fields = instanceFields(record.getClass());
        final Class<?>[] types = new Class<?>[fields.size()];
        final Object[] values = new Object[fields.size()];
        for (int i = 0; i < types.length; i++) {
            final Field field = fields.get(i);
            field.setAccessible(true);
            types[i] = field.getType();
            values[i] = field.get(record);
            if (values[i] != null && isSessionService(types[i])) {
                values[i] = wrap(types[i], values[i], mappings);
            }
        }

        final Constructor<?> constructor = canonicalConstructor(record.getClass(), types);
        constructor.setAccessible(true);
        return constructor.newInstance(values);
    }

    private static Constructor<?> canonicalConstructor(final Class<?> type, final Class<?>[] types) throws NoSuchMethodException {
        try {
            return type.getDeclaredConstructor(types);
        } catch (final NoSuchMethodException e) {
            // Fall back to any constructor taking the field values in order
            for (final Constructor<?> constructor : type.getDeclaredConstructors()) {
                final Class<?>[] parameterTypes = constructor.getParameterTypes();
                if (parameterTypes.length != types.length) {
                    continue;
                }
                boolean matches = true;
                for (int i = 0; i < types.length && matches; i++) {
                    matches = parameterTypes[i].isAssignableFrom(types[i]);
                }
                if (matches) {
                    return constructor;
                }
            }
            throw e;
        }
    }

    static Object wrap(final Class<?> serviceInterface, final Object service, final ServerIdMappings mappings) {
        final Object delegate = Proxy.isProxyClass(service.getClass()) && Proxy.getInvocationHandler(service) instanceof final Handler handler
            ? handler.delegate : service;
        return Proxy.newProxyInstance(serviceInterface.getClassLoader(), new Class<?>[]{serviceInterface}, new Handler(delegate, mappings));
    }

    static boolean isSessionService(final Class<?> type) {
        if (!type.isInterface()) {
            return false;
        }
        for (final Method method : type.getMethods()) {
            if (method.getName().equals(METHOD)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasSessionServiceField(final Class<?> recordType) {
        for (final Field field : instanceFields(recordType)) {
            if (isSessionService(field.getType())) {
                return true;
            }
        }
        return false;
    }

    private static List<Field> instanceFields(final Class<?> type) {
        final List<Field> fields = new ArrayList<>();
        for (Class<?> clazz = type; clazz != null && clazz != Object.class; clazz = clazz.getSuperclass()) {
            for (final Field field : clazz.getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers())) {
                    fields.add(field);
                }
            }
        }
        return fields;
    }

    private static final class Handler implements InvocationHandler {

        private final Object delegate;
        private final ServerIdMappings mappings;

        private Handler(final Object delegate, final ServerIdMappings mappings) {
            this.delegate = delegate;
            this.mappings = mappings;
        }

        @Override
        public Object invoke(final Object proxy, final Method method, final Object[] args) throws Throwable {
            if (method.getDeclaringClass() == Object.class) {
                return switch (method.getName()) {
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> method.invoke(delegate, args);
                };
            }

            Object[] arguments = args;
            if (method.getName().equals(METHOD) && args != null) {
                // The server id is the last string argument in every known signature
                final Class<?>[] parameterTypes = method.getParameterTypes();
                for (int i = parameterTypes.length - 1; i >= 0; i--) {
                    if (parameterTypes[i] == String.class) {
                        if (args[i] instanceof final String serverId) {
                            final String mapped = mappings.take(serverId);
                            if (mapped != null) {
                                arguments = args.clone();
                                arguments[i] = mapped;
                            }
                        }
                        break;
                    }
                }
            }

            try {
                return method.invoke(delegate, arguments);
            } catch (final InvocationTargetException e) {
                throw e.getCause();
            }
        }
    }
}

/*
 * This file is part of ViaVersion - https://github.com/ViaVersion/ViaVersion
 * Copyright (C) 2016-2026 ViaVersion and contributors
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */
package com.viaversion.viaversion.api.minecraft.item.data.consumable;

import com.viaversion.viaversion.api.connection.UserConnection;
import com.viaversion.viaversion.api.data.MappingData;
import com.viaversion.viaversion.api.minecraft.Holder;
import com.viaversion.viaversion.api.minecraft.SoundEvent;
import com.viaversion.viaversion.api.minecraft.codec.Ops;
import com.viaversion.viaversion.api.minecraft.item.data.EnumTypes;
import com.viaversion.viaversion.api.protocol.Protocol;
import com.viaversion.viaversion.api.type.Type;
import com.viaversion.viaversion.api.type.Types;
import com.viaversion.viaversion.api.type.types.EnumType;
import com.viaversion.viaversion.util.Copyable;
import com.viaversion.viaversion.util.Rewritable;
import io.netty.buffer.ByteBuf;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * @param sound consume sound, only nullable in 26.4+
 */
public record Consumable1_21_2(float consumeSeconds, int animationType, @Nullable Holder<SoundEvent> sound,
                               boolean hasConsumeParticles,
                               ConsumeEffect<?>[] consumeEffects) implements Copyable, Rewritable {

    public static final Type<Consumable1_21_2> TYPE1_21_2 = new ConsumableType(ConsumeEffect.ARRAY_TYPE1_21_2, EnumTypes.ITEM_USE_ANIMATION);
    public static final Type<Consumable1_21_2> TYPE1_21_5 = new ConsumableType(ConsumeEffect.ARRAY_TYPE1_21_2, EnumTypes.ITEM_USE_ANIMATION1_21_5);
    public static final Type<Consumable1_21_2> TYPE26_3 = new ConsumableType(ConsumeEffect.ARRAY_TYPE26_3, EnumTypes.ITEM_USE_ANIMATION);
    public static final Type<Consumable1_21_2> TYPE26_4 = new ConsumableType(ConsumeEffect.ARRAY_TYPE26_3, EnumTypes.ITEM_USE_ANIMATION) {
        @Override
        protected @Nullable Holder<SoundEvent> readSound(final ByteBuf buffer) {
            return Types.OPTIONAL_SOUND_EVENT.read(buffer);
        }

        @Override
        protected void writeSound(final ByteBuf buffer, final @Nullable Holder<SoundEvent> sound) {
            Types.OPTIONAL_SOUND_EVENT.write(buffer, sound);
        }

        @Override
        protected void writeSound(final Ops.MapSerializer map, final Ops ops, final @Nullable Holder<SoundEvent> sound) {
            // No default value anymore, an absent sound means no sound
            map.writeOptional("sound", Types.SOUND_EVENT, sound);
        }
    };

    private static class ConsumableType extends Type<Consumable1_21_2> {

        private final Type<ConsumeEffect<?>[]> consumeEffectType;
        private final EnumType animationType;

        private ConsumableType(final Type<ConsumeEffect<?>[]> consumeEffectType, final EnumType animationType) {
            super(Consumable1_21_2.class);
            this.consumeEffectType = consumeEffectType;
            this.animationType = animationType;
        }

        @Override
        public Consumable1_21_2 read(final ByteBuf buffer) {
            final float consumeSeconds = buffer.readFloat();
            final int animationType = Types.VAR_INT.readPrimitive(buffer);
            final Holder<SoundEvent> sound = readSound(buffer);
            final boolean hasConsumeParticles = buffer.readBoolean();
            final ConsumeEffect<?>[] consumeEffects = consumeEffectType.read(buffer);
            return new Consumable1_21_2(consumeSeconds, animationType, sound, hasConsumeParticles, consumeEffects);
        }

        @Override
        public void write(final ByteBuf buffer, final Consumable1_21_2 value) {
            buffer.writeFloat(value.consumeSeconds);
            Types.VAR_INT.writePrimitive(buffer, value.animationType);
            writeSound(buffer, value.sound);
            buffer.writeBoolean(value.hasConsumeParticles);
            consumeEffectType.write(buffer, value.consumeEffects);
        }

        @Override
        public void write(final Ops ops, final Consumable1_21_2 value) {
            ops.writeMap(map -> {
                map.writeOptional("consume_seconds", Types.FLOAT, value.consumeSeconds, 1.6F)
                    .writeOptional("animation", animationType, value.animationType, 1);
                writeSound(map, ops, value.sound);
                map.writeOptional("has_consume_particles", Types.BOOLEAN, value.hasConsumeParticles, true)
                    .writeOptional("on_consume_effects", consumeEffectType, value.consumeEffects, new ConsumeEffect<?>[0]);
            });
        }

        protected @Nullable Holder<SoundEvent> readSound(final ByteBuf buffer) {
            return Types.SOUND_EVENT.read(buffer);
        }

        protected void writeSound(final ByteBuf buffer, final @Nullable Holder<SoundEvent> sound) {
            Types.SOUND_EVENT.write(buffer, sound);
        }

        protected void writeSound(final Ops.MapSerializer map, final Ops ops, final @Nullable Holder<SoundEvent> sound) {
            final Holder<SoundEvent> defaultSound = Holder.of(ops.context().registryAccess().id(MappingData.MappingType.SOUND, "entity.generic.eat"));
            map.writeOptional("sound", Types.SOUND_EVENT, sound, defaultSound);
        }
    }

    @Override
    public Consumable1_21_2 rewrite(final UserConnection connection, final Protocol<?, ?, ?, ?> protocol, final boolean clientbound) {
        final Holder<SoundEvent> soundHolder = SoundEvent.rewriteHolder(this.sound, Rewritable.soundRewriteFunction(protocol, clientbound));
        final ConsumeEffect<?>[] consumeEffects = ConsumeEffect.rewrite(this.consumeEffects, connection, protocol, clientbound);
        return soundHolder == this.sound && consumeEffects == this.consumeEffects ? this
            : new Consumable1_21_2(consumeSeconds, animationType, soundHolder, hasConsumeParticles, consumeEffects);
    }

    @Override
    public Consumable1_21_2 copy() {
        return new Consumable1_21_2(consumeSeconds, animationType, sound, hasConsumeParticles, Copyable.copy(consumeEffects));
    }
}

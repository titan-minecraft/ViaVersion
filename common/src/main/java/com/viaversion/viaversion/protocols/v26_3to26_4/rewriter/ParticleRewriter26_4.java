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
package com.viaversion.viaversion.protocols.v26_3to26_4.rewriter;

import com.viaversion.viaversion.api.connection.UserConnection;
import com.viaversion.viaversion.api.data.ParticleMappings;
import com.viaversion.viaversion.api.minecraft.Particle;
import com.viaversion.viaversion.api.minecraft.item.StructuredItem;
import com.viaversion.viaversion.api.type.Types;
import com.viaversion.viaversion.protocols.v26_2to26_3.packet.ClientboundPacket26_3;
import com.viaversion.viaversion.protocols.v26_3to26_4.Protocol26_3To26_4;
import com.viaversion.viaversion.rewriter.ParticleRewriter;

public final class ParticleRewriter26_4 extends ParticleRewriter<ClientboundPacket26_3> {

    // What the particles were hardcoded to before they had options
    private static final float CURRENT_DOWN_RADIUS = 0.6F;
    private static final float BUBBLE_COLUMN_UP_POP_CHANCE = 0F;
    private final Protocol26_3To26_4 protocol;

    public ParticleRewriter26_4(final Protocol26_3To26_4 protocol) {
        super(protocol);
        this.protocol = protocol;
    }

    @Override
    public void rewriteParticle(final UserConnection connection, final Particle particle) {
        final ParticleMappings mappings = protocol.getMappingData().getParticleMappings();
        final int id = particle.id();
        if (id == mappings.id("current_down")) {
            particle.add(Types.FLOAT, CURRENT_DOWN_RADIUS);
        } else if (id == mappings.id("bubble_column_up")) {
            particle.add(Types.FLOAT, BUBBLE_COLUMN_UP_POP_CHANCE);
        }
        super.rewriteParticle(connection, particle);

        if (id == mappings.id("item_snowball")) {
            // Snowballs use the item particle of their item now
            final int snowball = protocol.getMappingData().getFullItemMappings().mappedId("snowball");
            particle.setId(mappings.mappedId("item"));
            particle.add(protocol.getItemRewriter().mappedItemTemplateType(), new StructuredItem(snowball, 1));
        }
    }
}

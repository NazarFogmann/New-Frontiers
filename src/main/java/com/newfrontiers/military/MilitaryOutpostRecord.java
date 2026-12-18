// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.military;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

/** Existing military outpost registered for proximity vehicle maintenance (repair/fuel-charge). */
public record MilitaryOutpostRecord(
        UUID id,
        UUID organizationId,
        UUID settlementId,
        ResourceKey<Level> dimension,
        BlockPos position,
        int serviceRadius,
        String factionId,
        boolean active,
        long createdGameTime,
        long updatedGameTime,
        String message) {

    public MilitaryOutpostRecord {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(organizationId, "organizationId");
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(position, "position");
        if (serviceRadius < 1 || serviceRadius > 64) {
            throw new IllegalArgumentException("outpost service radius must be in [1, 64]");
        }
        factionId = factionId == null ? "" : factionId;
        if (createdGameTime < 0L || updatedGameTime < 0L) {
            throw new IllegalArgumentException("outpost times must not be negative");
        }
        message = message == null ? "" : message;
    }

    public MilitaryOutpostRecord withOwnership(UUID nextOrganizationId, UUID nextSettlementId,
            String nextFaction, long gameTime, String nextMessage) {
        return new MilitaryOutpostRecord(id, nextOrganizationId, nextSettlementId, dimension, position,
                serviceRadius, nextFaction, active, createdGameTime, Math.max(gameTime, updatedGameTime),
                nextMessage);
    }

    public MilitaryOutpostRecord disabled(long gameTime, String nextMessage) {
        return new MilitaryOutpostRecord(id, organizationId, settlementId, dimension, position,
                serviceRadius, factionId, false, createdGameTime, Math.max(gameTime, updatedGameTime),
                nextMessage);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("organizationId", organizationId);
        tag.putUUID("settlementId", settlementId);
        tag.putString("dimension", dimension.location().toString());
        tag.putLong("position", position.asLong());
        tag.putInt("serviceRadius", serviceRadius);
        tag.putString("factionId", factionId);
        tag.putBoolean("active", active);
        tag.putLong("createdGameTime", createdGameTime);
        tag.putLong("updatedGameTime", updatedGameTime);
        tag.putString("message", message);
        return tag;
    }

    public static MilitaryOutpostRecord fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null || !tag.hasUUID("id") || !tag.hasUUID("organizationId")
                || !tag.hasUUID("settlementId")) {
            throw new SettlementDataException("military outpost identity is missing");
        }
        try {
            ResourceLocation dim = ResourceLocation.tryParse(tag.getString("dimension"));
            if (dim == null) {
                throw new SettlementDataException("military outpost dimension is invalid");
            }
            return new MilitaryOutpostRecord(tag.getUUID("id"), tag.getUUID("organizationId"),
                    tag.getUUID("settlementId"), ResourceKey.create(Registries.DIMENSION, dim),
                    BlockPos.of(tag.getLong("position")), tag.getInt("serviceRadius"),
                    tag.getString("factionId"), tag.getBoolean("active"), tag.getLong("createdGameTime"),
                    tag.getLong("updatedGameTime"), tag.getString("message"));
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed military outpost: " + e.getMessage(), e);
        }
    }
}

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

/**
 * Persisted reference to a real entity (a Superb Warfare turret or another observed unit) owned by
 * a military organization. The asset never creates a replacement entity when the original cannot be
 * found; an unloaded chunk leaves the asset UNLOADED and unresolved.
 */
public record MilitaryAsset(
        UUID id,
        UUID organizationId,
        UUID settlementId,
        UUID entityId,
        String entityTypeId,
        ResourceKey<Level> dimension,
        BlockPos position,
        MilitaryAssetStatus status,
        float health,
        float maxHealth,
        int energy,
        UUID ownerPlayerId,
        long createdGameTime,
        long updatedGameTime,
        long lastObservedGameTime,
        String message,
        int ammoCount) {

    /** Backwards-compatible constructor for Phase 10 records without ammunition observation. */
    public MilitaryAsset(UUID id, UUID organizationId, UUID settlementId, UUID entityId, String entityTypeId,
            ResourceKey<Level> dimension, BlockPos position, MilitaryAssetStatus status, float health,
            float maxHealth, int energy, UUID ownerPlayerId, long createdGameTime, long updatedGameTime,
            long lastObservedGameTime, String message) {
        this(id, organizationId, settlementId, entityId, entityTypeId, dimension, position, status, health,
                maxHealth, energy, ownerPlayerId, createdGameTime, updatedGameTime, lastObservedGameTime,
                message, 0);
    }

    public MilitaryAsset {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(organizationId, "organizationId");
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(entityId, "entityId");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(status, "status");
        entityTypeId = entityTypeId == null ? "" : entityTypeId;
        if (createdGameTime < 0L || updatedGameTime < 0L || lastObservedGameTime < 0L) {
            throw new IllegalArgumentException("asset times must not be negative");
        }
        message = message == null ? "" : message;
        ammoCount = Math.max(0, ammoCount);
    }

    public MilitaryAsset observed(MilitaryAssetStatus next, BlockPos pos, float nextHealth,
            float nextMaxHealth, int nextEnergy, long gameTime, String nextMessage) {
        return observed(next, pos, nextHealth, nextMaxHealth, nextEnergy, ammoCount, gameTime, nextMessage);
    }

    public MilitaryAsset observed(MilitaryAssetStatus next, BlockPos pos, float nextHealth,
            float nextMaxHealth, int nextEnergy, int nextAmmoCount, long gameTime, String nextMessage) {
        return new MilitaryAsset(id, organizationId, settlementId, entityId, entityTypeId, dimension,
                pos == null ? position : pos, next, nextHealth, nextMaxHealth, nextEnergy,
                ownerPlayerId, createdGameTime, Math.max(gameTime, updatedGameTime),
                Math.max(gameTime, lastObservedGameTime), nextMessage, nextAmmoCount);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("organizationId", organizationId);
        tag.putUUID("settlementId", settlementId);
        tag.putUUID("entityId", entityId);
        tag.putString("entityTypeId", entityTypeId);
        tag.putString("dimension", dimension.location().toString());
        tag.putLong("position", position.asLong());
        tag.putString("status", status.name());
        tag.putFloat("health", health);
        tag.putFloat("maxHealth", maxHealth);
        tag.putInt("energy", energy);
        if (ownerPlayerId != null) {
            tag.putUUID("ownerPlayerId", ownerPlayerId);
        }
        tag.putLong("createdGameTime", createdGameTime);
        tag.putLong("updatedGameTime", updatedGameTime);
        tag.putLong("lastObservedGameTime", lastObservedGameTime);
        tag.putString("message", message);
        tag.putInt("ammoCount", ammoCount);
        return tag;
    }

    public static MilitaryAsset fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null || !tag.hasUUID("id") || !tag.hasUUID("entityId")) {
            throw new SettlementDataException("military asset identity is missing");
        }
        try {
            ResourceLocation dim = ResourceLocation.tryParse(tag.getString("dimension"));
            if (dim == null) {
                throw new SettlementDataException("military asset dimension is invalid");
            }
            return new MilitaryAsset(tag.getUUID("id"), tag.getUUID("organizationId"),
                    tag.getUUID("settlementId"), tag.getUUID("entityId"), tag.getString("entityTypeId"),
                    ResourceKey.create(Registries.DIMENSION, dim), BlockPos.of(tag.getLong("position")),
                    MilitaryAssetStatus.valueOf(tag.getString("status")), tag.getFloat("health"),
                    tag.getFloat("maxHealth"), tag.getInt("energy"),
                    tag.hasUUID("ownerPlayerId") ? tag.getUUID("ownerPlayerId") : null,
                    tag.getLong("createdGameTime"), tag.getLong("updatedGameTime"),
                    tag.getLong("lastObservedGameTime"), tag.getString("message"),
                    tag.contains("ammoCount") ? tag.getInt("ammoCount") : 0);
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed military asset: " + e.getMessage(), e);
        }
    }
}

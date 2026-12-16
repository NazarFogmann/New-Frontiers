// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

/** New Frontiers association between a settlement/waypoint and a real Create station UUID. */
public record RailwayStation(
        UUID id,
        UUID settlementId,
        UUID waypointId,
        UUID createStationId,
        ResourceKey<Level> dimension,
        BlockPos position,
        RailwayStationRole role,
        RailwayStationStatus status,
        long createdTick,
        long updatedTick,
        String message) {

    public RailwayStation {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(waypointId, "waypointId");
        Objects.requireNonNull(createStationId, "createStationId");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(status, "status");
        if (createdTick < 0 || updatedTick < createdTick) {
            throw new IllegalArgumentException("invalid railway station ticks");
        }
        message = message == null ? "" : message;
        if (message.length() > 512) {
            throw new IllegalArgumentException("railway station message is too long");
        }
    }

    public RailwayStation withValidation(RailwayStationStatus next, long tick, String newMessage) {
        return new RailwayStation(id, settlementId, waypointId, createStationId, dimension, position, role,
                next, createdTick, Math.max(tick, createdTick), newMessage);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("settlementId", settlementId);
        tag.putUUID("waypointId", waypointId);
        tag.putUUID("createStationId", createStationId);
        tag.putString("dimension", dimension.location().toString());
        tag.putLong("position", position.asLong());
        tag.putString("role", role.name());
        tag.putString("status", status.name());
        tag.putLong("createdTick", createdTick);
        tag.putLong("updatedTick", updatedTick);
        tag.putString("message", message);
        return tag;
    }

    public static RailwayStation fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) {
            throw new SettlementDataException("railway station tag is missing");
        }
        try {
            ResourceLocation dimension = ResourceLocation.tryParse(tag.getString("dimension"));
            if (dimension == null) {
                throw new SettlementDataException("invalid railway station dimension");
            }
            return new RailwayStation(tag.getUUID("id"), tag.getUUID("settlementId"),
                    tag.getUUID("waypointId"), tag.getUUID("createStationId"),
                    ResourceKey.create(Registries.DIMENSION, dimension), BlockPos.of(tag.getLong("position")),
                    RailwayStationRole.parse(tag.getString("role")),
                    RailwayStationStatus.valueOf(tag.getString("status")),
                    tag.getLong("createdTick"), tag.getLong("updatedTick"), tag.getString("message"));
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed railway station: " + e.getMessage(), e);
        }
    }
}

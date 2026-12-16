// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.urban;

import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;

/** Persisted urban parcel/building plot connected to a constructed street segment. */
public record ParcelRecord(
        UUID id,
        BlockPos origin,
        int sizeX,
        int sizeY,
        int sizeZ,
        BlockPos entrance,
        UUID streetSegmentId,
        ZoneType zone,
        ResourceLocation buildingId,
        UUID projectId,
        ParcelStatus status,
        long createdTick,
        long updatedTick,
        String message) {

    public ParcelRecord {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(entrance, "entrance");
        Objects.requireNonNull(zone, "zone");
        Objects.requireNonNull(buildingId, "buildingId");
        Objects.requireNonNull(status, "status");
        if (sizeX <= 0 || sizeY <= 0 || sizeZ <= 0) {
            throw new IllegalArgumentException("parcel size must be positive");
        }
        createdTick = Math.max(0L, createdTick);
        updatedTick = Math.max(createdTick, updatedTick);
        message = message == null ? "" : message;
    }

    public ParcelRecord withStatus(ParcelStatus next, UUID nextProject, long tick, String note) {
        return new ParcelRecord(id, origin, sizeX, sizeY, sizeZ, entrance, streetSegmentId, zone,
                buildingId, nextProject == null ? projectId : nextProject, next, createdTick,
                Math.max(updatedTick, tick), note);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putLong("origin", origin.asLong());
        tag.putInt("sizeX", sizeX);
        tag.putInt("sizeY", sizeY);
        tag.putInt("sizeZ", sizeZ);
        tag.putLong("entrance", entrance.asLong());
        if (streetSegmentId != null) {
            tag.putUUID("streetSegmentId", streetSegmentId);
        }
        tag.putString("zone", zone.name());
        tag.putString("buildingId", buildingId.toString());
        if (projectId != null) {
            tag.putUUID("projectId", projectId);
        }
        tag.putString("status", status.name());
        tag.putLong("createdTick", createdTick);
        tag.putLong("updatedTick", updatedTick);
        tag.putString("message", message);
        return tag;
    }

    public static ParcelRecord fromTag(CompoundTag tag) {
        if (tag == null || !tag.hasUUID("id")) {
            throw new IllegalArgumentException("parcel identity missing");
        }
        try {
            ResourceLocation building = ResourceLocation.tryParse(tag.getString("buildingId"));
            if (building == null) {
                throw new IllegalArgumentException("parcel building id is invalid");
            }
            return new ParcelRecord(tag.getUUID("id"), BlockPos.of(tag.getLong("origin")),
                    tag.getInt("sizeX"), tag.getInt("sizeY"), tag.getInt("sizeZ"),
                    BlockPos.of(tag.getLong("entrance")),
                    tag.hasUUID("streetSegmentId") ? tag.getUUID("streetSegmentId") : null,
                    ZoneType.valueOf(tag.getString("zone")), building,
                    tag.hasUUID("projectId") ? tag.getUUID("projectId") : null,
                    ParcelStatus.valueOf(tag.getString("status")), tag.getLong("createdTick"),
                    tag.getLong("updatedTick"), tag.getString("message"));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("malformed parcel record: " + e.getMessage(), e);
        }
    }
}

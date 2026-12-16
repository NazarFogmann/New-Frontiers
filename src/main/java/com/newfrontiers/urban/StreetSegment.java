// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.urban;

import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;

/** Persistent physical street segment (1-wide gravel surface road) with idempotent placement progress. */
public record StreetSegment(
        UUID id,
        int startX,
        int startZ,
        int endX,
        int endZ,
        int y,
        int placed,
        int total,
        StreetStatus status,
        long createdTick,
        long updatedTick,
        String message) {

    public static final ResourceLocation MATERIAL = ResourceLocation.fromNamespaceAndPath("minecraft", "gravel");
    public static final String BLOCK_STATE = "minecraft:gravel";

    public StreetSegment {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(status, "status");
        total = lineLength(startX, startZ, endX, endZ);
        if (placed < 0 || placed > total) {
            throw new IllegalArgumentException("street placed count out of bounds");
        }
        if (total > 64) {
            throw new IllegalArgumentException("street segment too long");
        }
        createdTick = Math.max(0L, createdTick);
        updatedTick = Math.max(createdTick, updatedTick);
        message = message == null ? "" : message;
    }

    public static int lineLength(int x0, int z0, int x1, int z1) {
        return Math.max(Math.abs(x1 - x0), Math.abs(z1 - z0)) + 1;
    }

    public BlockPos positionAt(int index) {
        if (index < 0 || index >= total) {
            return null;
        }
        int dx = Integer.compare(endX, startX);
        int dz = Integer.compare(endZ, startZ);
        int x = startX + dx * index;
        int z = startZ + dz * index;
        return new BlockPos(x, y, z);
    }

    public int z() {
        return startZ;
    }

    public boolean horizontal() {
        return startZ == endZ && startX != endX;
    }

    public boolean vertical() {
        return startX == endX && startZ != endZ;
    }

    public StreetSegment withProgress(int newPlaced, StreetStatus next, long tick, String note) {
        return new StreetSegment(id, startX, startZ, endX, endZ, y, newPlaced, total, next, createdTick,
                Math.max(updatedTick, tick), note);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putInt("startX", startX);
        tag.putInt("startZ", startZ);
        tag.putInt("endX", endX);
        tag.putInt("endZ", endZ);
        tag.putInt("y", y);
        tag.putInt("placed", placed);
        tag.putString("status", status.name());
        tag.putLong("createdTick", createdTick);
        tag.putLong("updatedTick", updatedTick);
        tag.putString("message", message);
        return tag;
    }

    public static StreetSegment fromTag(CompoundTag tag) {
        if (tag == null || !tag.hasUUID("id")) {
            throw new IllegalArgumentException("street segment identity missing");
        }
        try {
            return new StreetSegment(tag.getUUID("id"), tag.getInt("startX"), tag.getInt("startZ"),
                    tag.getInt("endX"), tag.getInt("endZ"), tag.getInt("y"), tag.getInt("placed"),
                    lineLength(tag.getInt("startX"), tag.getInt("startZ"), tag.getInt("endX"),
                            tag.getInt("endZ")), StreetStatus.valueOf(tag.getString("status")),
                    tag.getLong("createdTick"), tag.getLong("updatedTick"), tag.getString("message"));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("malformed street segment: " + e.getMessage(), e);
        }
    }
}

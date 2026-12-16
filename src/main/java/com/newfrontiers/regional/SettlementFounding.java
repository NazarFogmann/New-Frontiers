// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.regional;

import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;

/**
 * Recoverable physical settlement founding project. A settlement record is created only after the
 * physical founding camp platform has been placed and verified.
 */
public record SettlementFounding(
        UUID id,
        UUID sourceSettlementId,
        String name,
        String cultureId,
        String blocId,
        String dimension,
        BlockPos targetCenter,
        BlockPos storagePos,
        int blockIndex,
        int totalBlocks,
        FoundingStatus status,
        long createdTick,
        long updatedTick,
        String message) {

    public SettlementFounding {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(sourceSettlementId, "sourceSettlementId");
        if (name == null || name.isBlank() || cultureId == null || blocId == null || dimension == null) {
            throw new IllegalArgumentException("founding identity fields are required");
        }
        Objects.requireNonNull(targetCenter, "targetCenter");
        Objects.requireNonNull(storagePos, "storagePos");
        Objects.requireNonNull(status, "status");
        if (blockIndex < 0 || totalBlocks < 0 || blockIndex > totalBlocks) {
            throw new IllegalArgumentException("founding progress out of bounds");
        }
        createdTick = Math.max(0L, createdTick);
        updatedTick = Math.max(createdTick, updatedTick);
        message = message == null ? "" : message;
    }

    public SettlementFounding withProgress(int nextIndex, FoundingStatus next, long tick, String note) {
        return new SettlementFounding(id, sourceSettlementId, name, cultureId, blocId, dimension,
                targetCenter, storagePos, nextIndex, totalBlocks, next, createdTick,
                Math.max(updatedTick, tick), note);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("sourceSettlementId", sourceSettlementId);
        tag.putString("name", name);
        tag.putString("cultureId", cultureId);
        tag.putString("blocId", blocId);
        tag.putString("dimension", dimension);
        tag.putLong("targetCenter", targetCenter.asLong());
        tag.putLong("storagePos", storagePos.asLong());
        tag.putInt("blockIndex", blockIndex);
        tag.putInt("totalBlocks", totalBlocks);
        tag.putString("status", status.name());
        tag.putLong("createdTick", createdTick);
        tag.putLong("updatedTick", updatedTick);
        tag.putString("message", message);
        return tag;
    }

    public static SettlementFounding fromTag(CompoundTag tag) {
        if (tag == null || !tag.hasUUID("id") || !tag.hasUUID("sourceSettlementId")) {
            throw new IllegalArgumentException("founding identity missing");
        }
        try {
            return new SettlementFounding(tag.getUUID("id"), tag.getUUID("sourceSettlementId"),
                    tag.getString("name"), tag.getString("cultureId"), tag.getString("blocId"),
                    tag.getString("dimension"), BlockPos.of(tag.getLong("targetCenter")),
                    BlockPos.of(tag.getLong("storagePos")), tag.getInt("blockIndex"),
                    tag.getInt("totalBlocks"), FoundingStatus.valueOf(tag.getString("status")),
                    tag.getLong("createdTick"), tag.getLong("updatedTick"), tag.getString("message"));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("malformed founding project: " + e.getMessage(), e);
        }
    }
}

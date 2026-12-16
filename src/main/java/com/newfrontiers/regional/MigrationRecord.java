// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.regional;

import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;

/** Persistent abstract demographic migration. Never teleports or duplicates physical NPC entities. */
public record MigrationRecord(
        UUID id,
        UUID originSettlementId,
        UUID destinationSettlementId,
        int population,
        int remainingTicks,
        int totalTicks,
        MigrationStatus status,
        long createdTick,
        long updatedTick,
        String message) {

    public MigrationRecord {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(originSettlementId, "originSettlementId");
        Objects.requireNonNull(destinationSettlementId, "destinationSettlementId");
        Objects.requireNonNull(status, "status");
        if (originSettlementId.equals(destinationSettlementId)) {
            throw new IllegalArgumentException("migration origin and destination must differ");
        }
        if (population <= 0 || remainingTicks < 0 || totalTicks < 0) {
            throw new IllegalArgumentException("migration quantities/ticks are invalid");
        }
        createdTick = Math.max(0L, createdTick);
        updatedTick = Math.max(createdTick, updatedTick);
        message = message == null ? "" : message;
    }

    public MigrationRecord withProgress(int nextRemaining, MigrationStatus next, long tick, String note) {
        return new MigrationRecord(id, originSettlementId, destinationSettlementId, population,
                Math.max(0, nextRemaining), totalTicks, next, createdTick, Math.max(updatedTick, tick), note);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("origin", originSettlementId);
        tag.putUUID("destination", destinationSettlementId);
        tag.putInt("population", population);
        tag.putInt("remainingTicks", remainingTicks);
        tag.putInt("totalTicks", totalTicks);
        tag.putString("status", status.name());
        tag.putLong("createdTick", createdTick);
        tag.putLong("updatedTick", updatedTick);
        tag.putString("message", message);
        return tag;
    }

    public static MigrationRecord fromTag(CompoundTag tag) {
        if (tag == null || !tag.hasUUID("id") || !tag.hasUUID("origin") || !tag.hasUUID("destination")) {
            throw new IllegalArgumentException("migration identity missing");
        }
        try {
            return new MigrationRecord(tag.getUUID("id"), tag.getUUID("origin"), tag.getUUID("destination"),
                    tag.getInt("population"), tag.getInt("remainingTicks"), tag.getInt("totalTicks"),
                    MigrationStatus.valueOf(tag.getString("status")), tag.getLong("createdTick"),
                    tag.getLong("updatedTick"), tag.getString("message"));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("malformed migration record: " + e.getMessage(), e);
        }
    }
}

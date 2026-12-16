// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.background;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;

/**
 * One persisted, idempotent simulation event.
 *
 * <p>Events carry a stable id and a business reference. A processed event is never applied again;
 * failed events are retried a bounded number of times and then parked as {@code FAILED} instead of
 * blocking the queue. Pending events survive restart.</p>
 */
public record SimulationEvent(
        UUID id,
        String kind,
        UUID settlementId,
        String reference,
        long createdGameTime,
        long updatedGameTime,
        EventStatus status,
        int attempts,
        String message) {

    public enum EventStatus {
        PENDING,
        PROCESSED,
        FAILED
    }

    public SimulationEvent {
        Objects.requireNonNull(id, "id");
        kind = kind == null ? "" : kind.trim();
        if (kind.isEmpty() || kind.length() > 64) {
            throw new IllegalArgumentException("simulation event kind is required");
        }
        reference = reference == null ? "" : reference;
        message = message == null ? "" : message;
        Objects.requireNonNull(status, "status");
        if (attempts < 0 || createdGameTime < 0L || updatedGameTime < 0L) {
            throw new IllegalArgumentException("simulation event counters must not be negative");
        }
    }

    public SimulationEvent processed(long gameTime, String note) {
        return new SimulationEvent(id, kind, settlementId, reference, createdGameTime,
                Math.max(gameTime, updatedGameTime), EventStatus.PROCESSED, attempts, note);
    }

    public SimulationEvent failedAttempt(long gameTime, String note, int maxAttempts) {
        int nextAttempts = attempts + 1;
        EventStatus next = nextAttempts >= maxAttempts ? EventStatus.FAILED : EventStatus.PENDING;
        return new SimulationEvent(id, kind, settlementId, reference, createdGameTime,
                Math.max(gameTime, updatedGameTime), next, nextAttempts, note);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putString("kind", kind);
        if (settlementId != null) {
            tag.putUUID("settlementId", settlementId);
        }
        tag.putString("reference", reference);
        tag.putLong("createdGameTime", createdGameTime);
        tag.putLong("updatedGameTime", updatedGameTime);
        tag.putString("status", status.name());
        tag.putInt("attempts", attempts);
        tag.putString("message", message);
        return tag;
    }

    public static SimulationEvent fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null || !tag.hasUUID("id")) {
            throw new SettlementDataException("simulation event is missing its id");
        }
        try {
            return new SimulationEvent(tag.getUUID("id"), tag.getString("kind"),
                    tag.hasUUID("settlementId") ? tag.getUUID("settlementId") : null,
                    tag.getString("reference"), tag.getLong("createdGameTime"),
                    tag.getLong("updatedGameTime"), EventStatus.valueOf(tag.getString("status")),
                    tag.getInt("attempts"), tag.getString("message"));
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed simulation event: " + e.getMessage(), e);
        }
    }
}

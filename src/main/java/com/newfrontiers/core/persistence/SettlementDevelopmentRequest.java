// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.persistence;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

public record SettlementDevelopmentRequest(
        UUID id,
        UUID settlementId,
        String buildingId,
        int priority,
        long requestedTick,
        Status status,
        String message) {

    public enum Status { PENDING, APPROVED, IN_PROGRESS, COMPLETED, REJECTED, CANCELLED }

    public SettlementDevelopmentRequest {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(settlementId, "settlementId");
        if (buildingId == null || buildingId.isBlank()) throw new IllegalArgumentException("buildingId must not be blank");
        buildingId = buildingId.trim();
        if (priority < 0) throw new IllegalArgumentException("priority must not be negative");
        if (requestedTick < 0L) throw new IllegalArgumentException("requestedTick must not be negative");
        if (status == null) status = Status.PENDING;
        message = message == null ? "" : message.trim();
        if (message.length() > 256) throw new IllegalArgumentException("message too long");
    }

    public SettlementDevelopmentRequest(UUID id, UUID settlementId, Object buildingId, int priority,
            long requestedTick, Object status, String message) {
        this(id, settlementId, buildingId == null ? "" : String.valueOf(buildingId).trim(),
                priority, requestedTick, toStatus(status), message);
    }

    private static Status toStatus(Object value) {
        if (value == null) return Status.PENDING;
        if (value instanceof Status s) return s;
        try { return Status.valueOf(String.valueOf(value).trim().toUpperCase(java.util.Locale.ROOT)); }
        catch (IllegalArgumentException e) { return Status.PENDING; }
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("settlementId", settlementId);
        tag.putString("buildingId", buildingId);
        tag.putInt("priority", priority);
        tag.putLong("requestedTick", requestedTick);
        tag.putString("status", status.name());
        tag.putString("message", message);
        return tag;
    }

    public static SettlementDevelopmentRequest fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) throw new SettlementDataException("settlement development request is missing");
        if (!tag.contains("id", Tag.TAG_INT_ARRAY) || !tag.contains("settlementId", Tag.TAG_INT_ARRAY)) {
            throw new SettlementDataException("settlement development request identity is missing");
        }
        try {
            Status status;
            try { status = Status.valueOf(reqString(tag, "status").trim().toUpperCase(java.util.Locale.ROOT)); }
            catch (IllegalArgumentException e) { throw new SettlementDataException("unknown development status"); }
            return new SettlementDevelopmentRequest(
                    tag.getUUID("id"),
                    tag.getUUID("settlementId"),
                    reqString(tag, "buildingId"),
                    reqInt(tag, "priority"),
                    reqLong(tag, "requestedTick"),
                    status,
                    tag.getString("message"));
        } catch (SettlementDataException e) { throw e; }
        catch (RuntimeException e) { throw new SettlementDataException("malformed settlement development request: " + e.getMessage(), e); }
    }

    private static String reqString(CompoundTag tag, String key) throws SettlementDataException {
        if (!tag.contains(key, Tag.TAG_STRING)) throw new SettlementDataException("missing string " + key);
        return tag.getString(key);
    }
    private static int reqInt(CompoundTag tag, String key) throws SettlementDataException {
        if (!tag.contains(key, Tag.TAG_INT)) throw new SettlementDataException("missing int " + key);
        return tag.getInt(key);
    }
    private static long reqLong(CompoundTag tag, String key) throws SettlementDataException {
        if (!tag.contains(key, Tag.TAG_LONG)) throw new SettlementDataException("missing long " + key);
        return tag.getLong(key);
    }
}

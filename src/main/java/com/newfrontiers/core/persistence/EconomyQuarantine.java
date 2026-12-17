// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.persistence;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

/**
 * Persisted marker that a settlement's stored economy failed validation and must never be replaced
 * with a freshly minted default treasury on reload or recovery.
 */
public record EconomyQuarantine(UUID settlementId, String reason, long tick) {
    public static final int MAX_REASON_LENGTH = 256;

    public EconomyQuarantine {
        Objects.requireNonNull(settlementId, "settlementId");
        reason = reason == null ? "" : reason.trim();
        if (reason.isEmpty() || reason.length() > MAX_REASON_LENGTH) {
            throw new IllegalArgumentException(
                    "economy quarantine reason must be non-blank and at most " + MAX_REASON_LENGTH + " chars");
        }
        if (tick < 0L) {
            throw new IllegalArgumentException("economy quarantine tick must not be negative");
        }
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("settlementId", settlementId);
        tag.putString("reason", reason);
        tag.putLong("tick", tick);
        return tag;
    }

    public static EconomyQuarantine fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) {
            throw new SettlementDataException("economy quarantine record is missing");
        }
        if (!tag.contains("settlementId", Tag.TAG_INT_ARRAY)) {
            throw new SettlementDataException("economy quarantine settlement id is missing");
        }
        if (!tag.contains("reason", Tag.TAG_STRING) || !tag.contains("tick", Tag.TAG_LONG)) {
            throw new SettlementDataException("economy quarantine fields are missing or have the wrong type");
        }
        try {
            return new EconomyQuarantine(tag.getUUID("settlementId"), tag.getString("reason"),
                    tag.getLong("tick"));
        } catch (IllegalArgumentException e) {
            throw new SettlementDataException("malformed economy quarantine: " + e.getMessage(), e);
        }
    }
}

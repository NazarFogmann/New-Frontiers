// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.regional;

import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;

/** Persistent derived settlement specialization grounded in observed buildings/production/infrastructure. */
public record SettlementProfile(UUID settlementId, Specialization specialization, String reason, long updatedTick) {
    public SettlementProfile {
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(specialization, "specialization");
        reason = reason == null ? "" : reason;
        updatedTick = Math.max(0L, updatedTick);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("settlementId", settlementId);
        tag.putString("specialization", specialization.name());
        tag.putString("reason", reason);
        tag.putLong("updatedTick", updatedTick);
        return tag;
    }

    public static SettlementProfile fromTag(CompoundTag tag) {
        if (tag == null || !tag.hasUUID("settlementId")) {
            throw new IllegalArgumentException("settlement profile identity missing");
        }
        try {
            return new SettlementProfile(tag.getUUID("settlementId"),
                    Specialization.valueOf(tag.getString("specialization")), tag.getString("reason"),
                    tag.getLong("updatedTick"));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("malformed settlement profile: " + e.getMessage(), e);
        }
    }
}

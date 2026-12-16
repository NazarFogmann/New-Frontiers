// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.regional;

import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;

/** Bounded regional event with explicit grounded cause, effect and recovery note. */
public record RegionalEventRecord(
        UUID id,
        UUID settlementId,
        String type,
        String cause,
        String effect,
        String recovery,
        long tick) {

    public RegionalEventRecord {
        Objects.requireNonNull(id, "id");
        type = type == null ? "" : type.trim();
        cause = cause == null ? "" : cause;
        effect = effect == null ? "" : effect;
        recovery = recovery == null ? "" : recovery;
        if (type.isEmpty()) {
            throw new IllegalArgumentException("regional event type is required");
        }
        tick = Math.max(0L, tick);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        if (settlementId != null) {
            tag.putUUID("settlementId", settlementId);
        }
        tag.putString("type", type);
        tag.putString("cause", cause);
        tag.putString("effect", effect);
        tag.putString("recovery", recovery);
        tag.putLong("tick", tick);
        return tag;
    }

    public static RegionalEventRecord fromTag(CompoundTag tag) {
        if (tag == null || !tag.hasUUID("id")) {
            throw new IllegalArgumentException("regional event identity missing");
        }
        try {
            return new RegionalEventRecord(tag.getUUID("id"),
                    tag.hasUUID("settlementId") ? tag.getUUID("settlementId") : null,
                    tag.getString("type"), tag.getString("cause"), tag.getString("effect"),
                    tag.getString("recovery"), tag.getLong("tick"));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("malformed regional event: " + e.getMessage(), e);
        }
    }
}

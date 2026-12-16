// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.warfare;

import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;

/** Bounded audit record of observed faction warfare damage, casualties or turret ammunition use. */
public record FactionEngagementRecord(
        UUID id,
        String type,
        UUID actorEntityId,
        String actorBloc,
        UUID targetEntityId,
        String targetBloc,
        double amount,
        String weapon,
        String detail,
        long tick) {

    public FactionEngagementRecord {
        Objects.requireNonNull(id, "id");
        type = type == null ? "" : type.trim();
        if (type.isEmpty()) {
            throw new IllegalArgumentException("faction engagement type is required");
        }
        actorBloc = actorBloc == null ? "" : actorBloc;
        targetBloc = targetBloc == null ? "" : targetBloc;
        weapon = weapon == null ? "" : weapon;
        detail = detail == null ? "" : detail;
        if (!Double.isFinite(amount) || amount < 0.0) {
            throw new IllegalArgumentException("engagement amount must be finite and non-negative");
        }
        tick = Math.max(0L, tick);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putString("type", type);
        if (actorEntityId != null) {
            tag.putUUID("actorEntityId", actorEntityId);
        }
        tag.putString("actorBloc", actorBloc);
        if (targetEntityId != null) {
            tag.putUUID("targetEntityId", targetEntityId);
        }
        tag.putString("targetBloc", targetBloc);
        tag.putDouble("amount", amount);
        tag.putString("weapon", weapon);
        tag.putString("detail", detail);
        tag.putLong("tick", tick);
        return tag;
    }

    public static FactionEngagementRecord fromTag(CompoundTag tag) {
        if (tag == null || !tag.hasUUID("id")) {
            throw new IllegalArgumentException("faction engagement identity missing");
        }
        try {
            return new FactionEngagementRecord(tag.getUUID("id"), tag.getString("type"),
                    tag.hasUUID("actorEntityId") ? tag.getUUID("actorEntityId") : null,
                    tag.getString("actorBloc"),
                    tag.hasUUID("targetEntityId") ? tag.getUUID("targetEntityId") : null,
                    tag.getString("targetBloc"), tag.getDouble("amount"), tag.getString("weapon"),
                    tag.getString("detail"), tag.getLong("tick"));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("malformed faction engagement: " + e.getMessage(), e);
        }
    }
}

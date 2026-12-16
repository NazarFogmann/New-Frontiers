// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.military;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;

/** Bounded audit record of one observed combat event (shot, projectile hit or death). */
public record EngagementRecord(
        UUID id,
        UUID missionId,
        UUID organizationId,
        UUID settlementId,
        String type,
        UUID actorEntityId,
        UUID targetEntityId,
        long gameTime,
        String detail) {

    public EngagementRecord {
        Objects.requireNonNull(id, "id");
        type = type == null ? "" : type.trim();
        if (type.isEmpty()) {
            throw new IllegalArgumentException("engagement type is required");
        }
        if (gameTime < 0L) {
            throw new IllegalArgumentException("engagement time must not be negative");
        }
        detail = detail == null ? "" : detail;
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        if (missionId != null) {
            tag.putUUID("missionId", missionId);
        }
        if (organizationId != null) {
            tag.putUUID("organizationId", organizationId);
        }
        if (settlementId != null) {
            tag.putUUID("settlementId", settlementId);
        }
        tag.putString("type", type);
        if (actorEntityId != null) {
            tag.putUUID("actorEntityId", actorEntityId);
        }
        if (targetEntityId != null) {
            tag.putUUID("targetEntityId", targetEntityId);
        }
        tag.putLong("gameTime", gameTime);
        tag.putString("detail", detail);
        return tag;
    }

    public static EngagementRecord fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null || !tag.hasUUID("id")) {
            throw new SettlementDataException("engagement record identity is missing");
        }
        try {
            return new EngagementRecord(tag.getUUID("id"),
                    tag.hasUUID("missionId") ? tag.getUUID("missionId") : null,
                    tag.hasUUID("organizationId") ? tag.getUUID("organizationId") : null,
                    tag.hasUUID("settlementId") ? tag.getUUID("settlementId") : null,
                    tag.getString("type"),
                    tag.hasUUID("actorEntityId") ? tag.getUUID("actorEntityId") : null,
                    tag.hasUUID("targetEntityId") ? tag.getUUID("targetEntityId") : null,
                    tag.getLong("gameTime"), tag.getString("detail"));
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed engagement record: " + e.getMessage(), e);
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.military;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;

/** Persistent military organization owned by exactly one settlement and its bloc. */
public record MilitaryOrganization(
        UUID id,
        UUID settlementId,
        String blocId,
        String name,
        String type,
        String status,
        long createdGameTime,
        long updatedGameTime,
        String message) {

    public MilitaryOrganization {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(settlementId, "settlementId");
        name = name == null ? "" : name.trim();
        if (name.isEmpty() || name.length() > 64) {
            throw new IllegalArgumentException("organization name is required (max 64 chars)");
        }
        blocId = blocId == null ? "" : blocId;
        type = type == null || type.isBlank() ? "GARRISON" : type.trim().toUpperCase(java.util.Locale.ROOT);
        status = status == null || status.isBlank() ? "ACTIVE" : status.trim();
        if (createdGameTime < 0L || updatedGameTime < 0L) {
            throw new IllegalArgumentException("organization times must not be negative");
        }
        message = message == null ? "" : message;
    }

    public MilitaryOrganization updated(String nextStatus, long gameTime, String nextMessage) {
        return new MilitaryOrganization(id, settlementId, blocId, name, type, nextStatus,
                createdGameTime, Math.max(gameTime, updatedGameTime), nextMessage);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("settlementId", settlementId);
        tag.putString("blocId", blocId);
        tag.putString("name", name);
        tag.putString("type", type);
        tag.putString("status", status);
        tag.putLong("createdGameTime", createdGameTime);
        tag.putLong("updatedGameTime", updatedGameTime);
        tag.putString("message", message);
        return tag;
    }

    public static MilitaryOrganization fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null || !tag.hasUUID("id") || !tag.hasUUID("settlementId")) {
            throw new SettlementDataException("military organization identity is missing");
        }
        try {
            return new MilitaryOrganization(tag.getUUID("id"), tag.getUUID("settlementId"),
                    tag.getString("blocId"), tag.getString("name"), tag.getString("type"),
                    tag.getString("status"), tag.getLong("createdGameTime"),
                    tag.getLong("updatedGameTime"), tag.getString("message"));
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed military organization: " + e.getMessage(), e);
        }
    }
}

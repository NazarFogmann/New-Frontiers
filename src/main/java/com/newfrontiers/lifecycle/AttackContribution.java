// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.lifecycle;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

/** Persisted observed hostile attack attribution candidate (bounded, audit-only). */
public record AttackContribution(
        UUID settlementId,
        UUID npcId,
        UUID playerId,
        String factionId,
        String damageType,
        long tick) {

    public AttackContribution {
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(npcId, "npcId");
        factionId = factionId == null ? "" : factionId.trim();
        damageType = damageType == null ? "" : damageType;
        if (tick < 0L) throw new IllegalArgumentException("attack tick must not be negative");
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("settlementId", settlementId);
        tag.putUUID("npcId", npcId);
        if (playerId != null) tag.putUUID("playerId", playerId);
        tag.putString("factionId", factionId);
        tag.putString("damageType", damageType);
        tag.putLong("tick", tick);
        return tag;
    }

    public static AttackContribution fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null || !tag.hasUUID("settlementId") || !tag.hasUUID("npcId")) {
            throw new SettlementDataException("attack contribution identity missing");
        }
        try {
            return new AttackContribution(tag.getUUID("settlementId"), tag.getUUID("npcId"),
                    tag.contains("playerId", Tag.TAG_INT_ARRAY) ? tag.getUUID("playerId") : null,
                    tag.getString("factionId"), tag.getString("damageType"), tag.getLong("tick"));
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed attack contribution: " + e.getMessage(), e);
        }
    }
}

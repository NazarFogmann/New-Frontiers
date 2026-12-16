// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.lifecycle;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

/** Immutable durable history of a destroyed settlement; never counts as an active settlement/claim. */
public record SettlementDestructionHistory(
        UUID settlementId,
        String name,
        String cultureId,
        String previousFactionId,
        String dimension,
        BlockPos center,
        int previousPopulation,
        int finalAuthoritativeLiving,
        UUID attackerPlayerId,
        String attackerFactionId,
        DestructionRecipientKind recipientKind,
        String recipientKey,
        long transferredAmount,
        UUID transactionId,
        long destroyedTick,
        String message) {

    public SettlementDestructionHistory {
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(transactionId, "transactionId");
        name = name == null ? "" : name;
        cultureId = cultureId == null ? "" : cultureId;
        previousFactionId = previousFactionId == null ? "" : previousFactionId;
        dimension = dimension == null ? "minecraft:overworld" : dimension;
        center = center == null ? BlockPos.ZERO : center;
        attackerFactionId = attackerFactionId == null ? "" : attackerFactionId;
        recipientKey = recipientKey == null ? "" : recipientKey;
        message = message == null ? "" : message;
    }

    public SettlementDestructionHistory withTransfer(long amount, String note, long tick) {
        return new SettlementDestructionHistory(settlementId, name, cultureId, previousFactionId, dimension,
                center, previousPopulation, finalAuthoritativeLiving, attackerPlayerId, attackerFactionId,
                recipientKind, recipientKey, amount, transactionId, Math.max(0L, tick), note);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("settlementId", settlementId);
        tag.putString("name", name);
        tag.putString("cultureId", cultureId);
        tag.putString("previousFactionId", previousFactionId);
        tag.putString("dimension", dimension);
        tag.putLong("center", center.asLong());
        tag.putInt("previousPopulation", previousPopulation);
        tag.putInt("finalAuthoritativeLiving", finalAuthoritativeLiving);
        if (attackerPlayerId != null) tag.putUUID("attackerPlayerId", attackerPlayerId);
        tag.putString("attackerFactionId", attackerFactionId);
        tag.putString("recipientKind", recipientKind.name());
        tag.putString("recipientKey", recipientKey);
        tag.putLong("transferredAmount", transferredAmount);
        tag.putUUID("transactionId", transactionId);
        tag.putLong("destroyedTick", destroyedTick);
        tag.putString("message", message);
        return tag;
    }

    public static SettlementDestructionHistory fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null || !tag.hasUUID("settlementId") || !tag.hasUUID("transactionId")) {
            throw new SettlementDataException("destruction history identity missing");
        }
        try {
            return new SettlementDestructionHistory(tag.getUUID("settlementId"), tag.getString("name"),
                    tag.getString("cultureId"), tag.getString("previousFactionId"), tag.getString("dimension"),
                    BlockPos.of(tag.getLong("center")), tag.getInt("previousPopulation"),
                    tag.getInt("finalAuthoritativeLiving"),
                    tag.contains("attackerPlayerId", Tag.TAG_INT_ARRAY) ? tag.getUUID("attackerPlayerId") : null,
                    tag.getString("attackerFactionId"),
                    DestructionRecipientKind.valueOf(tag.getString("recipientKind")),
                    tag.getString("recipientKey"), tag.getLong("transferredAmount"), tag.getUUID("transactionId"),
                    tag.getLong("destroyedTick"), tag.getString("message"));
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed destruction history: " + e.getMessage(), e);
        }
    }
}

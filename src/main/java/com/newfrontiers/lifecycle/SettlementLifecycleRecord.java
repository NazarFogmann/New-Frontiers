// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.lifecycle;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

/** Additive persistent lifecycle record for one settlement (schema 13). */
public record SettlementLifecycleRecord(
        UUID settlementId,
        SettlementLifecycleState state,
        int authoritativeLiving,
        int deadPopulation,
        int unresolvedRecords,
        UUID ownerPlayerId,
        UUID destructionTransactionId,
        long lastReconciledTick,
        long lastTransitionTick,
        String message) {

    public SettlementLifecycleRecord {
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(state, "state");
        if (authoritativeLiving < 0 || deadPopulation < 0 || unresolvedRecords < 0) {
            throw new IllegalArgumentException("population counters must not be negative");
        }
        if (lastReconciledTick < 0L || lastTransitionTick < 0L) {
            throw new IllegalArgumentException("lifecycle ticks must not be negative");
        }
        message = message == null ? "" : message;
        if (message.length() > 400) {
            message = message.substring(0, 400);
        }
    }

    public static SettlementLifecycleRecord initial(UUID settlementId, long tick) {
        return new SettlementLifecycleRecord(settlementId, SettlementLifecycleState.ACTIVE, 0, 0, 0,
                null, null, Math.max(0L, tick), Math.max(0L, tick), "initialized active");
    }

    public SettlementLifecycleRecord withCounts(int living, int dead, int unresolved, long tick) {
        return new SettlementLifecycleRecord(settlementId, state, living, dead, unresolved,
                ownerPlayerId, destructionTransactionId, Math.max(0L, tick), lastTransitionTick, message);
    }

    public SettlementLifecycleRecord withState(SettlementLifecycleState next, UUID transactionId,
                                               String note, long tick) {
        return new SettlementLifecycleRecord(settlementId, next, authoritativeLiving, deadPopulation,
                unresolvedRecords, ownerPlayerId, transactionId == null ? destructionTransactionId : transactionId,
                Math.max(0L, tick), Math.max(0L, tick), note);
    }

    public SettlementLifecycleRecord withOwner(UUID playerId, long tick) {
        return new SettlementLifecycleRecord(settlementId, state, authoritativeLiving, deadPopulation,
                unresolvedRecords, playerId, destructionTransactionId, Math.max(0L, tick),
                lastTransitionTick, message);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("settlementId", settlementId);
        tag.putString("state", state.id());
        tag.putInt("authoritativeLiving", authoritativeLiving);
        tag.putInt("deadPopulation", deadPopulation);
        tag.putInt("unresolvedRecords", unresolvedRecords);
        if (ownerPlayerId != null) tag.putUUID("ownerPlayerId", ownerPlayerId);
        if (destructionTransactionId != null) tag.putUUID("destructionTransactionId", destructionTransactionId);
        tag.putLong("lastReconciledTick", lastReconciledTick);
        tag.putLong("lastTransitionTick", lastTransitionTick);
        tag.putString("message", message);
        return tag;
    }

    public static SettlementLifecycleRecord fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null || !tag.hasUUID("settlementId")) {
            throw new SettlementDataException("lifecycle record is missing settlementId");
        }
        try {
            UUID settlementId = tag.getUUID("settlementId");
            SettlementLifecycleState state = SettlementLifecycleState.require(tag.getString("state"));
            int living = tag.getInt("authoritativeLiving");
            int dead = tag.getInt("deadPopulation");
            int unresolved = tag.getInt("unresolvedRecords");
            UUID owner = tag.contains("ownerPlayerId", Tag.TAG_INT_ARRAY) ? tag.getUUID("ownerPlayerId") : null;
            UUID tx = tag.contains("destructionTransactionId", Tag.TAG_INT_ARRAY)
                    ? tag.getUUID("destructionTransactionId") : null;
            long reconciled = tag.getLong("lastReconciledTick");
            long transition = tag.getLong("lastTransitionTick");
            String message = tag.getString("message");
            return new SettlementLifecycleRecord(settlementId, state, living, dead, unresolved, owner, tx,
                    reconciled, transition, message);
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed lifecycle record: " + e.getMessage(), e);
        }
    }
}

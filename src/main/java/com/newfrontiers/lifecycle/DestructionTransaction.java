// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.lifecycle;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

/** Durable, idempotent settlement destruction and conquest transfer transaction. */
public record DestructionTransaction(
        UUID id,
        UUID settlementId,
        DestructionState state,
        UUID attackerPlayerId,
        String attackerFactionId,
        DestructionRecipientKind recipientKind,
        String recipientKey,
        long amount,
        String currencyDomain,
        long createdTick,
        long updatedTick,
        String idempotencyKey,
        String reason,
        String message,
        String pauseAfterState,
        int reservationsCancelled) {

    public static final String CURRENCY_DOMAIN = "settlement_credits";

    public DestructionTransaction {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(recipientKind, "recipientKind");
        attackerFactionId = attackerFactionId == null ? "" : attackerFactionId.trim();
        recipientKey = recipientKey == null ? "" : recipientKey.trim();
        if (recipientKey.isEmpty()) throw new IllegalArgumentException("recipient key is required");
        if (amount < 0L) throw new IllegalArgumentException("transfer amount must not be negative");
        currencyDomain = currencyDomain == null || currencyDomain.isBlank() ? CURRENCY_DOMAIN : currencyDomain;
        if (createdTick < 0L || updatedTick < 0L) throw new IllegalArgumentException("ticks must not be negative");
        idempotencyKey = idempotencyKey == null ? "" : idempotencyKey.trim();
        if (idempotencyKey.isEmpty() || idempotencyKey.length() > 128) {
            throw new IllegalArgumentException("idempotency key is required (max 128 chars)");
        }
        reason = reason == null ? "" : reason;
        message = message == null ? "" : message;
        pauseAfterState = pauseAfterState == null ? "" : pauseAfterState.trim();
        if (reservationsCancelled < 0) throw new IllegalArgumentException("cancelled reservations must not be negative");
    }

    public DestructionTransaction withState(DestructionState next, long tick, String note) {
        return new DestructionTransaction(id, settlementId, next, attackerPlayerId, attackerFactionId,
                recipientKind, recipientKey, amount, currencyDomain, createdTick, Math.max(0L, tick),
                idempotencyKey, reason, note, pauseAfterState, reservationsCancelled);
    }

    public DestructionTransaction withAmount(long transferable, long tick) {
        return new DestructionTransaction(id, settlementId, state, attackerPlayerId, attackerFactionId,
                recipientKind, recipientKey, transferable, currencyDomain, createdTick, Math.max(0L, tick),
                idempotencyKey, reason, message, pauseAfterState, reservationsCancelled);
    }

    public DestructionTransaction withRecipient(DestructionRecipientKind kind, String key, UUID player,
                                               String faction, long tick) {
        return new DestructionTransaction(id, settlementId, state, player, faction,
                kind, key, amount, currencyDomain, createdTick, Math.max(0L, tick),
                idempotencyKey, reason, message, pauseAfterState, reservationsCancelled);
    }

    public DestructionTransaction withPauseAfter(String stateName, long tick) {
        return new DestructionTransaction(id, settlementId, state, attackerPlayerId, attackerFactionId,
                recipientKind, recipientKey, amount, currencyDomain, createdTick, Math.max(0L, tick),
                idempotencyKey, reason, message, stateName == null ? "" : stateName.trim(),
                reservationsCancelled);
    }

    public DestructionTransaction withReservationsCancelled(int count, long tick) {
        return new DestructionTransaction(id, settlementId, state, attackerPlayerId, attackerFactionId,
                recipientKind, recipientKey, amount, currencyDomain, createdTick, Math.max(0L, tick),
                idempotencyKey, reason, message, pauseAfterState, Math.max(0, count));
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("settlementId", settlementId);
        tag.putString("state", state.name());
        if (attackerPlayerId != null) tag.putUUID("attackerPlayerId", attackerPlayerId);
        tag.putString("attackerFactionId", attackerFactionId);
        tag.putString("recipientKind", recipientKind.name());
        tag.putString("recipientKey", recipientKey);
        tag.putLong("amount", amount);
        tag.putString("currencyDomain", currencyDomain);
        tag.putLong("createdTick", createdTick);
        tag.putLong("updatedTick", updatedTick);
        tag.putString("idempotencyKey", idempotencyKey);
        tag.putString("reason", reason);
        tag.putString("message", message);
        tag.putString("pauseAfterState", pauseAfterState);
        tag.putInt("reservationsCancelled", reservationsCancelled);
        return tag;
    }

    public static DestructionTransaction fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null || !tag.hasUUID("id") || !tag.hasUUID("settlementId")) {
            throw new SettlementDataException("destruction transaction identity missing");
        }
        try {
            return new DestructionTransaction(tag.getUUID("id"), tag.getUUID("settlementId"),
                    DestructionState.require(tag.getString("state")),
                    tag.contains("attackerPlayerId", Tag.TAG_INT_ARRAY) ? tag.getUUID("attackerPlayerId") : null,
                    tag.getString("attackerFactionId"),
                    DestructionRecipientKind.valueOf(tag.getString("recipientKind")),
                    tag.getString("recipientKey"), tag.getLong("amount"), tag.getString("currencyDomain"),
                    tag.getLong("createdTick"), tag.getLong("updatedTick"), tag.getString("idempotencyKey"),
                    tag.getString("reason"), tag.getString("message"), tag.getString("pauseAfterState"),
                    tag.getInt("reservationsCancelled"));
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed destruction transaction: " + e.getMessage(), e);
        }
    }
}

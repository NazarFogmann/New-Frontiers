// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;

/**
 * Persistent currency reservation for one railway dispatch.
 *
 * <p>The amount is reserved when dispatch is accepted, before any schedule is installed. It is
 * settled only from verified delivered cargo, and released without a debit when the dispatch is
 * cancelled or fails. A settled reservation records the actually charged amount; the difference to
 * the reserved amount is the released remainder.</p>
 */
public record RailwayTariffReservation(
        UUID id,
        UUID requestId,
        UUID assignmentId,
        UUID payerSettlementId,
        UUID payeeSettlementId,
        int distanceBlocks,
        int quantity,
        long reservedAmount,
        long settledAmount,
        RailwayTariffStatus status,
        long createdTick,
        long updatedTick,
        String message) {

    public RailwayTariffReservation {
        if (id == null || requestId == null || payerSettlementId == null || status == null) {
            throw new IllegalArgumentException("tariff reservation identities are required");
        }
        if (distanceBlocks < 0 || quantity < 0) {
            throw new IllegalArgumentException("tariff distance and quantity must not be negative");
        }
        if (reservedAmount <= 0L) {
            throw new IllegalArgumentException("tariff reserved amount must be positive");
        }
        if (settledAmount < 0L || settledAmount > reservedAmount) {
            throw new IllegalArgumentException("tariff settled amount exceeds the reservation");
        }
        if (status == RailwayTariffStatus.RELEASED && settledAmount != 0L) {
            throw new IllegalArgumentException("released tariff must not have a settled amount");
        }
        if (createdTick < 0L || updatedTick < createdTick) {
            throw new IllegalArgumentException("invalid tariff reservation ticks");
        }
        message = message == null ? "" : message;
        if (message.length() > 512) {
            throw new IllegalArgumentException("tariff reservation message is too long");
        }
    }

    public RailwayTariffReservation withAssignment(UUID assignment, long tick) {
        return new RailwayTariffReservation(id, requestId, assignment, payerSettlementId,
                payeeSettlementId, distanceBlocks, quantity, reservedAmount, settledAmount, status,
                createdTick, Math.max(tick, updatedTick), message);
    }

    public RailwayTariffReservation settled(long amount, long tick, String nextMessage) {
        if (status.isTerminal()) {
            return this;
        }
        long clamped = Math.max(0L, Math.min(amount, reservedAmount));
        return new RailwayTariffReservation(id, requestId, assignmentId, payerSettlementId,
                payeeSettlementId, distanceBlocks, quantity, reservedAmount, clamped,
                RailwayTariffStatus.SETTLED, createdTick, Math.max(tick, updatedTick), nextMessage);
    }

    public RailwayTariffReservation released(long tick, String nextMessage) {
        if (status.isTerminal()) {
            return this;
        }
        return new RailwayTariffReservation(id, requestId, assignmentId, payerSettlementId,
                payeeSettlementId, distanceBlocks, quantity, reservedAmount, 0L,
                RailwayTariffStatus.RELEASED, createdTick, Math.max(tick, updatedTick), nextMessage);
    }

    public long refundedAmount() {
        return reservedAmount - settledAmount;
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("request", requestId);
        if (assignmentId != null) {
            tag.putUUID("assignment", assignmentId);
        }
        tag.putUUID("payer", payerSettlementId);
        if (payeeSettlementId != null) {
            tag.putUUID("payee", payeeSettlementId);
        }
        tag.putInt("distance", distanceBlocks);
        tag.putInt("quantity", quantity);
        tag.putLong("reserved", reservedAmount);
        tag.putLong("settled", settledAmount);
        tag.putString("status", status.name());
        tag.putLong("createdTick", createdTick);
        tag.putLong("updatedTick", updatedTick);
        tag.putString("message", message);
        return tag;
    }

    public static RailwayTariffReservation fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) {
            throw new SettlementDataException("tariff reservation tag is missing");
        }
        try {
            return new RailwayTariffReservation(
                    tag.getUUID("id"),
                    tag.getUUID("request"),
                    tag.contains("assignment") ? tag.getUUID("assignment") : null,
                    tag.getUUID("payer"),
                    tag.contains("payee") ? tag.getUUID("payee") : null,
                    tag.getInt("distance"),
                    tag.getInt("quantity"),
                    tag.getLong("reserved"),
                    tag.getLong("settled"),
                    RailwayTariffStatus.parse(tag.getString("status")),
                    tag.getLong("createdTick"),
                    tag.getLong("updatedTick"),
                    tag.getString("message"));
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed tariff reservation: " + e.getMessage(), e);
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.CurrencyTransaction;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Settlement currency reservations and settlement for railway dispatch.
 *
 * <p>Lifecycle: a dispatch reserves the full quoted amount before any schedule is installed; verified
 * delivery settles the amount justified by the delivered quantity and releases the remainder; a
 * cancelled or failed dispatch releases the whole reservation without a debit. Every balance change
 * carries a {@code tariff:<reservation-id>} reference, so replaying settlement or refund after a
 * crash cannot charge or refund twice. Open reservations reduce the payer's available funds but not
 * the stored balance, which makes concurrent dispatches unable to spend the same credits.</p>
 */
public final class RailwayTariffService {
    private final NewFrontiersWorldData data;

    public RailwayTariffService(NewFrontiersWorldData data) {
        this.data = Objects.requireNonNull(data, "data");
    }

    public long availableBalance(UUID settlementId) throws SettlementDataException {
        SettlementEconomy economy = data.ensureEconomy(settlementId);
        long reserved = 0L;
        for (RailwayTariffReservation reservation : data.railwayTariffReservations()) {
            if (reservation.status().isOpen() && settlementId.equals(reservation.payerSettlementId())) {
                try {
                    reserved = Math.addExact(reserved, reservation.reservedAmount());
                } catch (ArithmeticException e) {
                    throw new SettlementDataException("railway reservation total overflow", e);
                }
            }
        }
        return Math.subtractExact(economy.currencyBalance(), reserved);
    }

    public Optional<RailwayTariffReservation> openForRequest(UUID requestId) {
        if (requestId == null) {
            return Optional.empty();
        }
        return data.railwayTariffReservations().stream()
                .filter(reservation -> reservation.status().isOpen())
                .filter(reservation -> reservation.requestId().equals(requestId))
                .findFirst();
    }

    public Optional<RailwayTariffReservation> forAssignment(UUID assignmentId) {
        if (assignmentId == null) {
            return Optional.empty();
        }
        return data.railwayTariffReservations().stream()
                .filter(reservation -> assignmentId.equals(reservation.assignmentId()))
                .findFirst();
    }

    /**
     * Reserves the quoted amount atomically with dispatch. Fails before any cargo or schedule change
     * when the payer lacks available funds or already has an open reservation for the request.
     */
    public RailwayTariffReservation reserve(UUID requestId, UUID assignmentId, UUID payerSettlementId,
            UUID payeeSettlementId, int distanceBlocks, int quantity, long tick)
            throws SettlementDataException {
        if (requestId == null || assignmentId == null || payerSettlementId == null) {
            throw new SettlementDataException("tariff reservation identities are required");
        }
        if (openForRequest(requestId).isPresent()) {
            throw new SettlementDataException("dispatch already has an open tariff reservation");
        }
        data.ensureEconomy(payerSettlementId);
        long amount = RailwayOperatingCost.calculate(distanceBlocks, quantity);
        long available;
        try {
            available = availableBalance(payerSettlementId);
        } catch (ArithmeticException e) {
            throw new SettlementDataException("available balance overflow", e);
        }
        if (available < amount) {
            throw new SettlementDataException("insufficient settlement funds: available " + available
                    + " credits, required " + amount + " credits");
        }
        RailwayTariffReservation reservation = new RailwayTariffReservation(UUID.randomUUID(), requestId,
                assignmentId, payerSettlementId, payeeSettlementId, distanceBlocks, quantity, amount,
                0L, RailwayTariffStatus.RESERVED, tick, tick,
                "reserved " + amount + " credits for " + distanceBlocks + " block(s) and " + quantity
                        + " item(s)");
        data.addRailwayTariffReservation(reservation);
        return reservation;
    }

    /**
     * Settles a reservation from the verified delivered quantity. Idempotent: a terminal reservation
     * is returned unchanged, and each balance movement is guarded by its own journal reference.
     */
    public RailwayTariffReservation settle(UUID reservationId, int deliveredQuantity, long tick)
            throws SettlementDataException {
        RailwayTariffReservation reservation = data.railwayTariffReservation(reservationId)
                .orElseThrow(() -> new SettlementDataException("unknown tariff reservation"));
        if (reservation.status().isTerminal()) {
            return reservation;
        }
        int delivered = Math.max(0, Math.min(deliveredQuantity, reservation.quantity()));
        long charged = delivered == 0 ? 0L
                : RailwayOperatingCost.delivered(reservation.distanceBlocks(), delivered);
        if (charged > 0L) {
            apply(reservation.payerSettlementId(), -charged, "railway operating cost",
                    "tariff:" + reservation.id() + ":payer", tick);
            if (reservation.payeeSettlementId() != null
                    && !reservation.payeeSettlementId().equals(reservation.payerSettlementId())) {
                apply(reservation.payeeSettlementId(), charged, "railway operating revenue",
                        "tariff:" + reservation.id() + ":payee", tick);
            }
        }
        RailwayTariffReservation settled = reservation.settled(charged, tick,
                "settled " + charged + " of " + reservation.reservedAmount() + " credits for "
                        + delivered + "/" + reservation.quantity() + " delivered item(s)");
        data.updateRailwayTariffReservation(settled);
        return settled;
    }

    /** Releases a reservation without any debit. Idempotent. */
    public RailwayTariffReservation release(UUID reservationId, long tick, String reason)
            throws SettlementDataException {
        RailwayTariffReservation reservation = data.railwayTariffReservation(reservationId)
                .orElseThrow(() -> new SettlementDataException("unknown tariff reservation"));
        if (reservation.status().isTerminal()) {
            return reservation;
        }
        RailwayTariffReservation released = reservation.released(tick,
                reason == null ? "released" : reason);
        data.updateRailwayTariffReservation(released);
        return released;
    }

    /**
     * Applies one currency movement unless the journal already contains the reference. The balance
     * arithmetic is exact; an overflow or a negative result aborts before the economy is written.
     */
    private void apply(UUID settlementId, long amount, String reason, String reference, long tick)
            throws SettlementDataException {
        if (amount == 0L) {
            return;
        }
        SettlementEconomy economy = data.ensureEconomy(settlementId);
        for (CurrencyTransaction existing : economy.currencyTransactions()) {
            if (reference.equals(existing.reference())) {
                return;
            }
        }
        long next;
        try {
            next = Math.addExact(economy.currencyBalance(), amount);
        } catch (ArithmeticException e) {
            throw new SettlementDataException("currency balance overflow", e);
        }
        if (next < 0L) {
            throw new SettlementDataException("currency balance would become negative");
        }
        CurrencyTransaction transaction = new CurrencyTransaction(UUID.randomUUID(), settlementId,
                amount, reason, reference, tick, next);
        data.updateEconomy(economy.withCurrency(transaction));
    }

    /**
     * Reconciles open reservations against the real assignment and manifest state. Safe to call
     * repeatedly and after a restart; only terminal, verified states settle or release.
     */
    public void reconcile(long tick) throws SettlementDataException {
        List<RailwayTariffReservation> open = data.railwayTariffReservations().stream()
                .filter(reservation -> reservation.status().isOpen())
                .toList();
        for (RailwayTariffReservation reservation : open) {
            if (reservation.assignmentId() == null) {
                release(reservation.id(), tick, "dispatch never produced an assignment");
                continue;
            }
            Optional<RailwayAssignment> assignment = data.railwayAssignment(reservation.assignmentId());
            if (assignment.isEmpty()) {
                release(reservation.id(), tick, "assignment no longer exists");
                continue;
            }
            CargoManifest manifest = data.cargoManifest(assignment.get().manifestId()).orElse(null);
            if (manifest == null) {
                release(reservation.id(), tick, "assignment manifest is missing");
                continue;
            }
            RailwayAssignmentStatus status = assignment.get().status();
            if (status == RailwayAssignmentStatus.DELIVERED
                    || status == RailwayAssignmentStatus.PARTIALLY_DELIVERED) {
                settle(reservation.id(), manifest.deliveredQuantity(), tick);
            } else if (status.isTerminal() || status == RailwayAssignmentStatus.RECOVERY_REQUIRED) {
                release(reservation.id(), tick, "dispatch ended as " + status);
            }
        }
    }

    public List<RailwayTariffReservation> list() {
        return data.railwayTariffReservations();
    }
}

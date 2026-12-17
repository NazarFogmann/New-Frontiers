// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.economy.TreasuryOperations;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Settlement currency reservations and settlement for railway dispatch.
 *
 * <p>Lifecycle: a dispatch reserves the full quoted amount before any schedule is installed; verified
 * delivery settles the amount justified by the delivered quantity and releases the remainder; a
 * cancelled or failed dispatch releases the whole reservation without a debit. Every balance change
 * carries a {@code tariff:<reservation-id>} reference and a durable operation receipt, so replaying
 * settlement or refund after a crash or journal eviction cannot charge or refund twice. Open
 * reservations reduce the payer's available funds through
 * {@link NewFrontiersWorldData#availableCurrency(UUID)} but not the stored balance, which makes
 * concurrent dispatches unable to spend the same credits.</p>
 */
public final class RailwayTariffService {
    private static final Logger LOGGER = LoggerFactory.getLogger(RailwayTariffService.class);
    static final int MAX_RECONCILE_PER_PASS = 64;

    private final NewFrontiersWorldData data;
    private String reconcileCursorKey;

    public RailwayTariffService(NewFrontiersWorldData data) {
        this.data = Objects.requireNonNull(data, "data");
    }

    private boolean isUsableSettlement(UUID settlementId) {
        return settlementId != null
                && data.get(settlementId).isPresent()
                && data.isSettlementActive(settlementId)
                && !data.isEconomyQuarantined(settlementId);
    }

    public long availableBalance(UUID settlementId) throws SettlementDataException {
        data.ensureEconomy(settlementId);
        return data.availableCurrency(settlementId);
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
     * when the payer lacks available funds or already has a different open reservation for the
     * request. An identical replay returns the existing open reservation.
     */
    public RailwayTariffReservation reserve(UUID requestId, UUID assignmentId, UUID payerSettlementId,
            UUID payeeSettlementId, int distanceBlocks, int quantity, long tick)
            throws SettlementDataException {
        if (requestId == null || assignmentId == null || payerSettlementId == null) {
            throw new SettlementDataException("tariff reservation identities are required");
        }
        data.ensureEconomy(payerSettlementId);
        long amount = RailwayOperatingCost.calculate(distanceBlocks, quantity);
        Optional<RailwayTariffReservation> existing = openForRequest(requestId);
        if (existing.isPresent()) {
            RailwayTariffReservation reservation = existing.get();
            if (reservation.assignmentId().equals(assignmentId)
                    && reservation.payerSettlementId().equals(payerSettlementId)
                    && Objects.equals(reservation.payeeSettlementId(), payeeSettlementId)
                    && reservation.distanceBlocks() == distanceBlocks
                    && reservation.quantity() == quantity
                    && reservation.reservedAmount() == amount) {
                return reservation;
            }
            throw new SettlementDataException("dispatch already has an open tariff reservation");
        }
        long available = availableBalance(payerSettlementId);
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
     * is returned unchanged, and each balance movement is guarded by its own durable receipt and
     * journal reference. Both movements and the reservation update are validated before any write
     * and rolled back in memory if any write fails, so a partial settlement can be retried safely.
     */
    public RailwayTariffReservation settle(UUID reservationId, int deliveredQuantity, long tick)
            throws SettlementDataException {
        RailwayTariffReservation reservation = data.railwayTariffReservation(reservationId)
                .orElseThrow(() -> new SettlementDataException("unknown tariff reservation"));
        if (reservation.status().isTerminal()) {
            return reservation;
        }
        UUID payerId = reservation.payerSettlementId();
        UUID payeeId = reservation.payeeSettlementId();
        boolean hasPayee = payeeId != null && !payeeId.equals(payerId);
        if (!isUsableSettlement(payerId)) {
            return release(reservationId, tick,
                    "payer settlement unavailable; tariff reservation released without debit");
        }
        if (hasPayee && !isUsableSettlement(payeeId)) {
            return release(reservationId, tick,
                    "payee settlement unavailable; tariff reservation released without debit");
        }
        int delivered = Math.max(0, Math.min(deliveredQuantity, reservation.quantity()));
        long charged = delivered == 0 ? 0L
                : Math.min(reservation.reservedAmount(),
                        RailwayOperatingCost.delivered(reservation.distanceBlocks(), delivered));
        String payerRef = "tariff:" + reservation.id() + ":payer";
        String payeeRef = "tariff:" + reservation.id() + ":payee";
        String payerReceiptKey = TreasuryOperations.currencyKey(payerId, payerRef);
        String payeeReceiptKey = hasPayee ? TreasuryOperations.currencyKey(payeeId, payeeRef) : null;
        boolean payerReceiptPreexisting = charged > 0L && data.isOperationApplied(payerReceiptKey);
        boolean payeeReceiptPreexisting = hasPayee && charged > 0L
                && data.isOperationApplied(payeeReceiptKey);
        SettlementEconomy payerPrev = null;
        SettlementEconomy payerNext = null;
        SettlementEconomy payeePrev = null;
        SettlementEconomy payeeNext = null;
        if (charged > 0L) {
            payerPrev = data.ensureEconomy(payerId);
            if (!TreasuryOperations.isCurrencyApplied(data, payerPrev, payerId, payerRef)) {
                payerNext = TreasuryOperations.prepareCurrency(data, payerPrev, payerId, -charged,
                        payerRef, "railway operating cost", tick, false);
            }
            if (hasPayee) {
                payeePrev = data.ensureEconomy(payeeId);
                if (!TreasuryOperations.isCurrencyApplied(data, payeePrev, payeeId, payeeRef)) {
                    payeeNext = TreasuryOperations.prepareCurrency(data, payeePrev, payeeId, charged,
                            payeeRef, "railway operating revenue", tick, false);
                }
            }
        }
        RailwayTariffReservation settled = reservation.settled(charged, tick,
                "settled " + charged + " of " + reservation.reservedAmount() + " credits for "
                        + delivered + "/" + reservation.quantity() + " delivered item(s)");
        boolean wrotePayer = false;
        boolean wrotePayee = false;
        boolean wroteReservation = false;
        try {
            if (payerNext != null) {
                data.updateEconomy(payerNext);
                wrotePayer = true;
            }
            if (payeeNext != null) {
                data.updateEconomy(payeeNext);
                wrotePayee = true;
            }
            data.updateRailwayTariffReservation(settled);
            wroteReservation = true;
            if (charged > 0L) {
                TreasuryOperations.recordReceipt(data, payerReceiptKey, "currency", tick);
                if (hasPayee) {
                    TreasuryOperations.recordReceipt(data, payeeReceiptKey, "currency", tick);
                }
            }
            return settled;
        } catch (SettlementDataException | RuntimeException e) {
            removeReceiptIfNew(payerReceiptKey, charged > 0L && !payerReceiptPreexisting, e);
            removeReceiptIfNew(payeeReceiptKey, hasPayee && charged > 0L && !payeeReceiptPreexisting, e);
            rollbackReservation(reservation, wroteReservation, e);
            rollbackEconomy(payeePrev, wrotePayee, e);
            rollbackEconomy(payerPrev, wrotePayer, e);
            throw TreasuryOperations.asSettlementException(e, "railway tariff settlement failed");
        }
    }

    private void removeReceiptIfNew(String key, boolean attempt, Throwable error) {
        if (!attempt || key == null) {
            return;
        }
        try {
            data.removeOperationReceipt(key);
        } catch (RuntimeException rollback) {
            error.addSuppressed(rollback);
        }
    }

    private void rollbackEconomy(SettlementEconomy previous, boolean wrote, Throwable error) {
        if (!wrote || previous == null) {
            return;
        }
        try {
            data.updateEconomy(previous);
        } catch (SettlementDataException | RuntimeException rollback) {
            error.addSuppressed(rollback);
        }
    }

    private void rollbackReservation(RailwayTariffReservation previous, boolean wrote, Throwable error) {
        if (!wrote || previous == null) {
            return;
        }
        try {
            data.updateRailwayTariffReservation(previous);
        } catch (SettlementDataException | RuntimeException rollback) {
            error.addSuppressed(rollback);
        }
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
     * Reconciles open reservations against the real assignment and manifest state. Safe to call
     * repeatedly and after a restart; only terminal, verified states settle or release.
     */
    public void reconcile(long tick) throws SettlementDataException {
        List<RailwayTariffReservation> open = data.railwayTariffReservations().stream()
                .filter(reservation -> reservation.status().isOpen())
                .sorted(Comparator.comparing(reservation -> reservation.id().toString()))
                .toList();
        if (open.isEmpty()) {
            reconcileCursorKey = null;
            return;
        }
        List<RailwayTariffReservation> ordered = new ArrayList<>(open.size());
        String after = reconcileCursorKey;
        if (after == null) {
            ordered.addAll(open);
        } else {
            int first = 0;
            while (first < open.size()
                    && open.get(first).id().toString().compareTo(after) <= 0) {
                first++;
            }
            ordered.addAll(open.subList(first, open.size()));
            ordered.addAll(open.subList(0, first));
        }
        int limit = Math.min(MAX_RECONCILE_PER_PASS, ordered.size());
        for (int index = 0; index < limit; index++) {
            RailwayTariffReservation reservation = ordered.get(index);
            reconcileCursorKey = reservation.id().toString();
            try {
                reconcileReservation(reservation, tick);
            } catch (SettlementDataException | RuntimeException e) {
                LOGGER.warn("Tariff reservation {} reconcile failed (will retry later): {}",
                        reservation.id(), e.getMessage());
            }
        }
    }

    private void reconcileReservation(RailwayTariffReservation reservation, long tick)
            throws SettlementDataException {
        if (reservation.assignmentId() == null) {
            release(reservation.id(), tick, "dispatch never produced an assignment");
            return;
        }
        Optional<RailwayAssignment> assignment = data.railwayAssignment(reservation.assignmentId());
        if (assignment.isEmpty()) {
            release(reservation.id(), tick, "assignment no longer exists");
            return;
        }
        CargoManifest manifest = data.cargoManifest(assignment.get().manifestId()).orElse(null);
        if (manifest == null) {
            release(reservation.id(), tick, "assignment manifest is missing");
            return;
        }
        RailwayAssignmentStatus status = assignment.get().status();
        if (status == RailwayAssignmentStatus.DELIVERED) {
            settle(reservation.id(), manifest.deliveredQuantity(), tick);
        } else if (status.isTerminal()) {
            // CANCELLED/FAILED dispatches still owe the tariff for cargo physically delivered.
            if (manifest.deliveredQuantity() > 0) {
                settle(reservation.id(), manifest.deliveredQuantity(), tick);
            } else {
                release(reservation.id(), tick, "dispatch ended as " + status);
            }
        }
        // PARTIALLY_DELIVERED, RECOVERY_REQUIRED and active dispatches stay open so a later
        // verified delivery or terminal transition settles the full delivered quantity.
    }

    public List<RailwayTariffReservation> list() {
        return data.railwayTariffReservations();
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.CurrencyTransaction;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.economy.TreasuryOperations;
import com.newfrontiers.lifecycle.SettlementLifecycleRecord;
import com.newfrontiers.lifecycle.SettlementLifecycleState;
import com.newfrontiers.logistics.LogisticsRequest;
import com.newfrontiers.logistics.LogisticsStatus;
import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.logistics.WaypointCategory;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class RailwayTariffHardeningTest {
    private final NewFrontiersWorldData data = NewFrontiersWorldData.empty();
    private final RailwayTariffService tariffs = new RailwayTariffService(data);

    private UUID settlement(String name) throws SettlementDataException {
        UUID id = UUID.randomUUID();
        data.add(new SettlementRecord(id, name, "newfrontiers:north_american",
                "newfrontiers:new_world_union", Level.OVERWORLD, BlockPos.ZERO,
                SettlementStage.TOWN, 10, 0L));
        data.ensureEconomy(id);
        return id;
    }

    private UUID addDeliveredAssignment(UUID settlementId) throws Exception {
        UUID sourceWp = UUID.randomUUID();
        UUID destinationWp = UUID.randomUUID();
        data.addWaypoint(new Waypoint(sourceWp, "Source", Level.OVERWORLD, new BlockPos(0, 64, 0),
                settlementId, WaypointCategory.STORAGE, true, 0L, 0L, ""));
        data.addWaypoint(new Waypoint(destinationWp, "Destination", Level.OVERWORLD,
                new BlockPos(20, 64, 0), settlementId, WaypointCategory.PRODUCTION, true, 0L, 0L, ""));
        UUID sourceStationId = UUID.randomUUID();
        UUID destinationStationId = UUID.randomUUID();
        data.addRailwayStation(new RailwayStation(sourceStationId, settlementId, sourceWp,
                UUID.randomUUID(), Level.OVERWORLD, new BlockPos(0, 64, 0), RailwayStationRole.SOURCE,
                RailwayStationStatus.VALID, 1L, 1L, "source"));
        data.addRailwayStation(new RailwayStation(destinationStationId, settlementId, destinationWp,
                UUID.randomUUID(), Level.OVERWORLD, new BlockPos(20, 64, 0),
                RailwayStationRole.DESTINATION, RailwayStationStatus.VALID, 1L, 1L, "destination"));
        UUID requestId = UUID.randomUUID();
        data.addLogisticsRequest(new LogisticsRequest(requestId, sourceWp, destinationWp,
                ItemResource.parse("minecraft:stone"), 3, 0, 0, 0, settlementId.toString(), 1L, 1L,
                LogisticsStatus.PENDING, 0, 0L, null, "test"));
        UUID manifestId = UUID.randomUUID();
        data.addCargoManifest(new CargoManifest(manifestId, requestId,
                sourceStationId, destinationStationId, ItemResource.parse("minecraft:stone"), 3, 3, 3, 3,
                RailwayCargoState.DELIVERED, null, "Destination", 1, 1L, 1L, "delivered"));
        UUID assignmentId = UUID.randomUUID();
        data.addRailwayAssignment(new RailwayAssignment(assignmentId, requestId, null,
                sourceStationId, destinationStationId, manifestId, RailwayAssignmentStatus.DELIVERED,
                1L, 1L, "delivered"));
        return assignmentId;
    }

    @Test
    void missingPayeeOrPayerSettleReleasesWithoutChargeOrCredit() throws Exception {
        UUID payer = settlement("MissingPayeePayer");
        UUID missingPayee = UUID.randomUUID();
        RailwayTariffReservation reservation = tariffs.reserve(UUID.randomUUID(), UUID.randomUUID(),
                payer, missingPayee, 10, 3, 1L);
        long reserved = reservation.reservedAmount();
        assertEquals(10_000L, data.ensureEconomy(payer).currencyBalance());
        RailwayTariffReservation released = tariffs.settle(reservation.id(), 3, 2L);
        assertEquals(RailwayTariffStatus.RELEASED, released.status());
        assertEquals(0L, released.settledAmount());
        assertEquals(10_000L, data.ensureEconomy(payer).currencyBalance());
        assertTrue(data.ensureEconomy(payer).currencyTransactions().isEmpty());
        assertEquals(released, tariffs.settle(reservation.id(), 3, 3L));

        UUID activePayee = settlement("MissingPayerPayee");
        UUID missingPayer = UUID.randomUUID();
        RailwayTariffReservation orphan = new RailwayTariffReservation(UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), missingPayer, activePayee, 10, 3, reserved, 0L,
                RailwayTariffStatus.RESERVED, 1L, 1L, "orphan");
        data.addRailwayTariffReservation(orphan);
        RailwayTariffReservation orphanReleased = tariffs.settle(orphan.id(), 3, 4L);
        assertEquals(RailwayTariffStatus.RELEASED, orphanReleased.status());
        assertEquals(10_000L, data.ensureEconomy(activePayee).currencyBalance());
    }

    @Test
    void destroyedPayerOrPayeeReleasesReservationWithoutAnyTransfer() throws Exception {
        UUID payer = settlement("DestroyedPayeePayer");
        UUID payee = settlement("DestroyedPayee");
        data.putLifecycle(SettlementLifecycleRecord.initial(payee, 1L)
                .withState(SettlementLifecycleState.DESTROYED, UUID.randomUUID(), "destroyed", 2L));
        RailwayTariffReservation reservation = tariffs.reserve(UUID.randomUUID(), UUID.randomUUID(),
                payer, payee, 10, 3, 1L);
        RailwayTariffReservation released = tariffs.settle(reservation.id(), 3, 2L);
        assertEquals(RailwayTariffStatus.RELEASED, released.status());
        assertEquals(10_000L, data.ensureEconomy(payer).currencyBalance());
        assertEquals(10_000L, data.ensureEconomy(payee).currencyBalance());
        assertTrue(data.ensureEconomy(payer).currencyTransactions().isEmpty());
        assertTrue(data.ensureEconomy(payee).currencyTransactions().isEmpty());

        UUID payer2 = settlement("DestroyedPayer");
        UUID payee2 = settlement("DestroyedPayerPayee");
        RailwayTariffReservation reservation2 = tariffs.reserve(UUID.randomUUID(), UUID.randomUUID(),
                payer2, payee2, 10, 3, 3L);
        data.putLifecycle(SettlementLifecycleRecord.initial(payer2, 1L)
                .withState(SettlementLifecycleState.DESTROYED, UUID.randomUUID(), "destroyed", 4L));
        RailwayTariffReservation released2 = tariffs.settle(reservation2.id(), 3, 5L);
        assertEquals(RailwayTariffStatus.RELEASED, released2.status());
        assertEquals(10_000L, data.ensureEconomy(payer2).currencyBalance());
        assertEquals(10_000L, data.ensureEconomy(payee2).currencyBalance());
    }

    @Test
    void reconcileIsolatesFailuresAndProcessesLaterReservationsInSamePass() throws Exception {
        UUID poor = settlement("ReconcilePoorPayer");
        UUID rich = settlement("ReconcileRichPayer");
        UUID payee = settlement("ReconcilePayee");
        SettlementEconomy poorEconomy = data.ensureEconomy(poor);
        data.updateEconomy(poorEconomy.withCurrency(new CurrencyTransaction(UUID.randomUUID(), poor,
                -poorEconomy.currencyBalance(), "drain", "poor-drain", 1L, 0L)));
        UUID poorAssignment = addDeliveredAssignment(poor);
        UUID richAssignment = addDeliveredAssignment(rich);
        RailwayTariffReservation failing = new RailwayTariffReservation(new UUID(0L, 1L),
                UUID.randomUUID(), poorAssignment, poor, payee, 10, 3, 36L, 0L,
                RailwayTariffStatus.RESERVED, 1L, 1L, "failing");
        RailwayTariffReservation valid = new RailwayTariffReservation(new UUID(0L, 2L),
                UUID.randomUUID(), richAssignment, rich, payee, 10, 3, 36L, 0L,
                RailwayTariffStatus.RESERVED, 1L, 1L, "valid");
        data.addRailwayTariffReservation(failing);
        data.addRailwayTariffReservation(valid);
        tariffs.reconcile(2L);
        assertEquals(RailwayTariffStatus.RESERVED,
                data.railwayTariffReservation(failing.id()).orElseThrow().status());
        assertEquals(RailwayTariffStatus.SETTLED,
                data.railwayTariffReservation(valid.id()).orElseThrow().status());
        assertEquals(0L, data.ensureEconomy(poor).currencyBalance());
        assertEquals(10_000L - 36L, data.ensureEconomy(rich).currencyBalance());
        assertEquals(10_000L + 36L, data.ensureEconomy(payee).currencyBalance());
    }

    @Test
    void reconcileFairlyVisitsOpenReservationsBeyondPerPassLimit() throws Exception {
        for (int i = 0; i < 70; i++) {
            data.addRailwayTariffReservation(new RailwayTariffReservation(new UUID(7L, i),
                    UUID.randomUUID(), null, UUID.randomUUID(), null, 10, 1, 5L, 0L,
                    RailwayTariffStatus.RESERVED, 1L, 1L, "fair " + i));
        }
        tariffs.reconcile(1L);
        long openAfterFirst = data.railwayTariffReservations().stream()
                .filter(reservation -> reservation.status().isOpen()).count();
        assertEquals(6L, openAfterFirst);
        for (int i = 0; i < 64; i++) {
            assertEquals(RailwayTariffStatus.RELEASED,
                    data.railwayTariffReservation(new UUID(7L, i)).orElseThrow().status());
        }
        for (int i = 64; i < 70; i++) {
            assertEquals(RailwayTariffStatus.RESERVED,
                    data.railwayTariffReservation(new UUID(7L, i)).orElseThrow().status());
        }
        tariffs.reconcile(2L);
        assertEquals(0L, data.railwayTariffReservations().stream()
                .filter(reservation -> reservation.status().isOpen()).count());
    }

    @Test
    void settleRollbackOnPayeeOverflowKeepsPayerAndReservationUntouched() throws Exception {
        UUID payer = settlement("OverflowPayer");
        UUID payee = settlement("OverflowPayee");
        SettlementEconomy payeeEconomy = data.ensureEconomy(payee);
        long pad = 20_000L - payeeEconomy.currencyBalance();
        if (pad > 0L) {
            data.updateEconomy(payeeEconomy.withCurrency(new CurrencyTransaction(UUID.randomUUID(), payee,
                    pad, "seed", "overflow-seed", 0L, payeeEconomy.currencyBalance() + pad)));
        }
        // Push payee near Long.MAX_VALUE so the credit overflow check fails during pre-validation.
        SettlementEconomy near = data.ensureEconomy(payee);
        long maxPad = Long.MAX_VALUE - near.currencyBalance();
        data.updateEconomy(new SettlementEconomy(payee, near.ledger(), near.rules(), Long.MAX_VALUE - 1L,
                java.util.List.of()));
        RailwayTariffReservation reservation = tariffs.reserve(UUID.randomUUID(), UUID.randomUUID(),
                payer, payee, 10, 3, 1L);
        long reserved = reservation.reservedAmount();
        assertTrue(maxPad > 0L);
        assertThrows(SettlementDataException.class, () -> tariffs.settle(reservation.id(), 3, 2L));
        assertEquals(10_000L, data.ensureEconomy(payer).currencyBalance());
        assertEquals(RailwayTariffStatus.RESERVED,
                data.railwayTariffReservation(reservation.id()).orElseThrow().status());
        assertEquals(Long.MAX_VALUE - 1L, data.ensureEconomy(payee).currencyBalance());
        assertTrue(data.ensureEconomy(payer).currencyTransactions().isEmpty());
    }

    @Test
    void tariffReplaySurvivesJournalEviction() throws Exception {
        UUID payer = settlement("EvictPayer");
        UUID payee = settlement("EvictPayee");
        RailwayTariffReservation reservation = tariffs.reserve(UUID.randomUUID(), UUID.randomUUID(),
                payer, payee, 10, 1, 1L);
        tariffs.settle(reservation.id(), 1, 2L);
        long payerBalance = data.ensureEconomy(payer).currencyBalance();
        long payeeBalance = data.ensureEconomy(payee).currencyBalance();

        // Fill the payer's bounded journal past capacity so the tariff reference is evicted.
        for (int i = 0; i < 80; i++) {
            SettlementEconomy economy = data.ensureEconomy(payer);
            data.updateEconomy(economy.withCurrency(new CurrencyTransaction(UUID.randomUUID(), payer, 1L,
                    "pad", "pad-" + i, 10L + i, economy.currencyBalance() + 1L)));
        }
        long payerShifted = data.ensureEconomy(payer).currencyBalance();
        long payeeShifted = data.ensureEconomy(payee).currencyBalance();

        // Simulate a crash that lost the terminal reservation status: replay the same settlement.
        RailwayTariffReservation open = new RailwayTariffReservation(reservation.id(),
                reservation.requestId(), reservation.assignmentId(), reservation.payerSettlementId(),
                reservation.payeeSettlementId(), reservation.distanceBlocks(), reservation.quantity(),
                reservation.reservedAmount(), 0L, RailwayTariffStatus.RESERVED, 0L, 0L, "replay");
        data.updateRailwayTariffReservation(open);
        tariffs.settle(reservation.id(), 1, 5L);
        assertEquals(payerShifted, data.ensureEconomy(payer).currencyBalance());
        assertEquals(payeeShifted, data.ensureEconomy(payee).currencyBalance());
        assertTrue(data.isOperationApplied(TreasuryOperations.currencyKey(payer,
                "tariff:" + reservation.id() + ":payer")));
        assertTrue(data.isOperationApplied(TreasuryOperations.currencyKey(payee,
                "tariff:" + reservation.id() + ":payee")));
        assertEquals(payerBalance + 80L, data.ensureEconomy(payer).currencyBalance());
        assertEquals(payeeBalance, data.ensureEconomy(payee).currencyBalance());
    }
}

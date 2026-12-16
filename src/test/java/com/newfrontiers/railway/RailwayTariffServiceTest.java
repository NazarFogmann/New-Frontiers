// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.CurrencyTransaction;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class RailwayTariffServiceTest {
    private final NewFrontiersWorldData data = NewFrontiersWorldData.empty();
    private final RailwayTariffService tariffs = new RailwayTariffService(data);

    private UUID settlement(String name) throws SettlementDataException {
        UUID id = UUID.randomUUID();
        data.add(new SettlementRecord(id, name, "newfrontiers:north_american",
                "newfrontiers:new_world_union", Level.OVERWORLD, BlockPos.ZERO,
                SettlementStage.TOWN, 10, 0L));
        return id;
    }

    @Test
    void reserveSettleAndCreditAreAtomicAndIdempotent() throws SettlementDataException {
        UUID payer = settlement("Payer");
        UUID payee = settlement("Payee");
        RailwayTariffReservation reservation = tariffs.reserve(UUID.randomUUID(), UUID.randomUUID(),
                payer, payee, 10, 3, 100L);
        assertEquals(36L, reservation.reservedAmount());
        assertEquals(10_000L - 36L, tariffs.availableBalance(payer));

        RailwayTariffReservation settled = tariffs.settle(reservation.id(), 3, 110L);
        assertEquals(RailwayTariffStatus.SETTLED, settled.status());
        assertEquals(36L, settled.settledAmount());
        assertEquals(10_000L - 36L, data.economy(payer).orElseThrow().currencyBalance());
        assertEquals(10_000L + 36L, data.economy(payee).orElseThrow().currencyBalance());

        tariffs.settle(reservation.id(), 3, 120L);
        assertEquals(10_000L - 36L, data.economy(payer).orElseThrow().currencyBalance());
        assertEquals(10_000L + 36L, data.economy(payee).orElseThrow().currencyBalance());
        assertEquals(1, data.economy(payer).orElseThrow().currencyTransactions().size());
        assertEquals(1, data.economy(payee).orElseThrow().currencyTransactions().size());
    }

    @Test
    void insufficientFundsIsRejectedBeforeReservation() throws SettlementDataException {
        UUID payer = settlement("Poor");
        UUID payee = settlement("Rich");
        SettlementEconomy poor = data.ensureEconomy(payer);
        data.updateEconomy(poor.withCurrency(new CurrencyTransaction(UUID.randomUUID(), payer,
                -9_990L, "drain", "setup", 0L, 10L)));

        SettlementDataException error = assertThrows(SettlementDataException.class,
                () -> tariffs.reserve(UUID.randomUUID(), UUID.randomUUID(), payer, payee, 100, 5, 1L));
        assertTrue(error.getMessage().contains("insufficient settlement funds"));
        assertEquals(10L, tariffs.availableBalance(payer));
        assertTrue(tariffs.list().isEmpty());
    }

    @Test
    void aSecondOpenReservationForTheSameRequestIsRejected() throws SettlementDataException {
        UUID payer = settlement("Payer2");
        UUID payee = settlement("Payee2");
        UUID request = UUID.randomUUID();
        tariffs.reserve(request, UUID.randomUUID(), payer, payee, 10, 1, 1L);
        assertThrows(SettlementDataException.class,
                () -> tariffs.reserve(request, UUID.randomUUID(), payer, payee, 10, 1, 2L));
    }

    @Test
    void concurrentStyleReservationsCannotSpendTheSameCredits() throws SettlementDataException {
        UUID payer = settlement("Limited");
        UUID payee = settlement("Carrier");
        SettlementEconomy limited = data.ensureEconomy(payer);
        data.updateEconomy(limited.withCurrency(new CurrencyTransaction(UUID.randomUUID(), payer,
                -9_900L, "drain", "setup", 0L, 100L)));

        tariffs.reserve(UUID.randomUUID(), UUID.randomUUID(), payer, payee, 20, 10, 1L);
        assertThrows(SettlementDataException.class,
                () -> tariffs.reserve(UUID.randomUUID(), UUID.randomUUID(), payer, payee, 20, 10, 2L));
    }

    @Test
    void cancellationReleasesWithoutADebit() throws SettlementDataException {
        UUID payer = settlement("Canceller");
        UUID payee = settlement("Carrier3");
        RailwayTariffReservation reservation = tariffs.reserve(UUID.randomUUID(), UUID.randomUUID(),
                payer, payee, 15, 2, 1L);
        assertEquals(39L, reservation.reservedAmount());
        assertEquals(10_000L - reservation.reservedAmount(), tariffs.availableBalance(payer));

        RailwayTariffReservation released = tariffs.release(reservation.id(), 2L, "cancelled");
        assertEquals(RailwayTariffStatus.RELEASED, released.status());
        assertEquals(0L, released.settledAmount());
        assertEquals(10_000L, data.economy(payer).orElseThrow().currencyBalance());
        assertEquals(10_000L, tariffs.availableBalance(payer));
        assertTrue(data.economy(payer).orElseThrow().currencyTransactions().isEmpty());

        tariffs.release(reservation.id(), 3L, "again");
        assertEquals(10_000L, data.economy(payer).orElseThrow().currencyBalance());
    }

    @Test
    void partialDeliverySettlesOnlyTheDeliveredQuantity() throws SettlementDataException {
        UUID payer = settlement("Partial");
        UUID payee = settlement("Carrier4");
        RailwayTariffReservation reservation = tariffs.reserve(UUID.randomUUID(), UUID.randomUUID(),
                payer, payee, 10, 4, 1L);
        assertEquals(38L, reservation.reservedAmount());

        RailwayTariffReservation settled = tariffs.settle(reservation.id(), 2, 2L);
        assertEquals(RailwayTariffStatus.SETTLED, settled.status());
        assertEquals(34L, settled.settledAmount());
        assertEquals(4L, settled.refundedAmount());
        assertEquals(10_000L - 34L, data.economy(payer).orElseThrow().currencyBalance());
        assertEquals(10_000L + 34L, data.economy(payee).orElseThrow().currencyBalance());
    }

    @Test
    void zeroDeliveryChargesNothingButClosesTheReservation() throws SettlementDataException {
        UUID payer = settlement("Zero");
        UUID payee = settlement("Carrier5");
        RailwayTariffReservation reservation = tariffs.reserve(UUID.randomUUID(), UUID.randomUUID(),
                payer, payee, 10, 2, 1L);
        RailwayTariffReservation settled = tariffs.settle(reservation.id(), 0, 2L);
        assertEquals(RailwayTariffStatus.SETTLED, settled.status());
        assertEquals(0L, settled.settledAmount());
        assertEquals(10_000L, data.economy(payer).orElseThrow().currencyBalance());
    }

    @Test
    void reservationSurvivesSerialisation() throws SettlementDataException {
        UUID payer = settlement("Serial");
        UUID payee = settlement("Carrier6");
        RailwayTariffReservation reservation = tariffs.reserve(UUID.randomUUID(), UUID.randomUUID(),
                payer, payee, 10, 3, 1L);
        RailwayTariffReservation restored = RailwayTariffReservation.fromTag(reservation.toTag());
        assertEquals(reservation.id(), restored.id());
        assertEquals(reservation.reservedAmount(), restored.reservedAmount());
        assertEquals(payer, restored.payerSettlementId());
        assertEquals(RailwayTariffStatus.RESERVED, restored.status());
    }

    @Test
    void reconcileReleasesAnOrphanReservationAfterACrash() throws SettlementDataException {
        UUID payer = settlement("Orphan");
        UUID payee = settlement("Carrier8");
        RailwayTariffReservation reservation = tariffs.reserve(UUID.randomUUID(), UUID.randomUUID(),
                payer, payee, 10, 2, 1L);
        tariffs.reconcile(2L);
        RailwayTariffReservation released = data.railwayTariffReservation(reservation.id())
                .orElseThrow();
        assertEquals(RailwayTariffStatus.RELEASED, released.status());
        assertEquals(10_000L, data.economy(payer).orElseThrow().currencyBalance());
        assertEquals(10_000L, tariffs.availableBalance(payer));
    }

    @Test
    void aJournalReferencePreventsADoubleDebit() throws SettlementDataException {
        UUID payer = settlement("Replay");
        UUID payee = settlement("Carrier7");
        RailwayTariffReservation reservation = tariffs.reserve(UUID.randomUUID(), UUID.randomUUID(),
                payer, payee, 10, 1, 1L);
        tariffs.settle(reservation.id(), 1, 2L);
        long balance = data.economy(payer).orElseThrow().currencyBalance();

        // Simulate a crash that lost the terminal reservation status: settle the same journal again.
        RailwayTariffReservation open = new RailwayTariffReservation(reservation.id(),
                reservation.requestId(), reservation.assignmentId(), reservation.payerSettlementId(),
                reservation.payeeSettlementId(), reservation.distanceBlocks(), reservation.quantity(),
                reservation.reservedAmount(), 0L, RailwayTariffStatus.RESERVED, 0L, 0L, "replay");
        data.updateRailwayTariffReservation(open);
        tariffs.settle(reservation.id(), 1, 3L);
        assertEquals(balance, data.economy(payer).orElseThrow().currencyBalance());
        assertEquals(1, data.economy(payer).orElseThrow().currencyTransactions().stream()
                .filter(transaction -> transaction.reference().startsWith("tariff:"))
                .count());
    }
}

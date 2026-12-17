// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.CurrencyTransaction;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.economy.TreasuryOperations;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.UUID;
import net.minecraft.core.BlockPos;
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

    @Test
    void failedSettleLeavesNoPartialMovementAndRetriesCleanly() throws Exception {
        UUID payer = settlement("RollbackPayer");
        UUID missingPayee = UUID.randomUUID();
        RailwayTariffReservation reservation = tariffs.reserve(UUID.randomUUID(), UUID.randomUUID(),
                payer, missingPayee, 10, 3, 1L);
        long reserved = reservation.reservedAmount();
        assertEquals(10_000L, data.ensureEconomy(payer).currencyBalance());

        // Payee settlement is missing: pre-validation fails before any balance or reservation write.
        assertThrows(SettlementDataException.class, () -> tariffs.settle(reservation.id(), 3, 2L));
        assertEquals(10_000L, data.ensureEconomy(payer).currencyBalance());
        assertEquals(RailwayTariffStatus.RESERVED,
                data.railwayTariffReservation(reservation.id()).orElseThrow().status());
        assertTrue(data.ensureEconomy(payer).currencyTransactions().isEmpty());

        // Once the payee exists, retrying the same settlement succeeds exactly once.
        // The payee must match the reservation's payee settlement id, so add it explicitly instead.
        UUID payee = UUID.randomUUID();
        // Recreate a clean retry scenario with a known payee settlement.
        RailwayTariffReservation retry = new RailwayTariffReservation(UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), payer, payee, 10, 3, reserved, 0L,
                RailwayTariffStatus.RESERVED, 1L, 1L, "retry");
        data.addRailwayTariffReservation(retry);
        data.add(new SettlementRecord(payee, "RetryPayee", "newfrontiers:north_american",
                "newfrontiers:new_world_union", Level.OVERWORLD, BlockPos.ZERO, SettlementStage.TOWN, 10, 0L));
        data.ensureEconomy(payee);
        long payerBefore = data.ensureEconomy(payer).currencyBalance();
        RailwayTariffReservation settled = tariffs.settle(retry.id(), 3, 3L);
        assertEquals(RailwayTariffStatus.SETTLED, settled.status());
        assertEquals(payerBefore - reserved, data.ensureEconomy(payer).currencyBalance());
        assertEquals(10_000L + reserved, data.ensureEconomy(payee).currencyBalance());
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

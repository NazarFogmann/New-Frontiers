// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.caravan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.background.SimulationEventService;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class CaravanHardeningTest {
    private final NewFrontiersWorldData data = NewFrontiersWorldData.empty();
    private final SimulationEventService events = new SimulationEventService(data);
    private final CaravanService caravans = new CaravanService(data, events);
    private final ItemResource bread = ItemResource.parse("minecraft:bread");

    private UUID settlement(String name, int x, long breadStock) throws Exception {
        UUID id = UUID.randomUUID();
        data.add(new SettlementRecord(id, name, "newfrontiers:north_american",
                "newfrontiers:new_world_union", Level.OVERWORLD, new BlockPos(x, 64, 0),
                SettlementStage.VILLAGE, 10, 0L));
        SettlementEconomy economy = data.ensureEconomy(id);
        if (breadStock > 0) economy.ledger().add(bread, breadStock);
        data.updateEconomy(economy);
        return id;
    }

    @Test
    void arrivalAndRefundReceiptsSurviveBoundedLedgerHistoryEviction() throws Exception {
        UUID origin = settlement("EvictOrigin", 0, 10);
        UUID destination = settlement("EvictDestination", 64, 0);
        VirtualCaravan caravan = caravans.dispatch(origin, destination, origin, Map.of(bread, 4L), 100L);
        caravans.advance(100L, 0L);
        caravans.advance(200L, 200L);
        assertEquals(CaravanStatus.ARRIVED, data.caravan(caravan.id()).orElseThrow().status());
        assertEquals(4L, data.ensureEconomy(destination).ledger().balance(bread));

        // Evict the arrival transaction id from the destination's bounded ledger history.
        SettlementEconomy destEconomy = data.ensureEconomy(destination);
        for (int i = 0; i < 260; i++) {
            destEconomy.ledger().applyTransaction(UUID.randomUUID(), Map.of(), Map.of());
        }
        // Simulate a reload/reset that forgot the terminal status and reached arrival again.
        VirtualCaravan interruptedArrival = new VirtualCaravan(caravan.id(), origin, destination, origin,
                caravan.cargo(), caravan.provenanceTransactionId(), caravan.distanceBlocks(),
                caravan.totalMilliblocks() - 1L, caravan.totalMilliblocks(),
                caravan.speedMilliblocksPerTick(), CaravanStatus.IN_TRANSIT, "", 100L, 200L, 0L,
                "reset");
        data.updateCaravan(interruptedArrival);
        caravans.advance(400L, 200L);
        assertEquals(4L, data.ensureEconomy(destination).ledger().balance(bread));
        assertTrue(data.isOperationApplied("caravan:" + caravan.id() + ":arrival"));

        // Same for refund after cancellation.
        UUID refundOrigin = settlement("RefundOrigin", 0, 10);
        UUID refundDestination = settlement("RefundDestination", 64, 0);
        VirtualCaravan cancelled = caravans.dispatch(refundOrigin, refundDestination, refundOrigin,
                Map.of(bread, 3L), 500L);
        caravans.cancel(cancelled.id(), 501L);
        assertEquals(10L, data.ensureEconomy(refundOrigin).ledger().balance(bread));
        SettlementEconomy originEconomy = data.ensureEconomy(refundOrigin);
        for (int i = 0; i < 260; i++) {
            originEconomy.ledger().applyTransaction(UUID.randomUUID(), Map.of(), Map.of());
        }
        VirtualCaravan interruptedRefund = new VirtualCaravan(cancelled.id(), refundOrigin,
                refundDestination, refundOrigin, cancelled.cargo(), cancelled.provenanceTransactionId(),
                cancelled.distanceBlocks(), 0L, cancelled.totalMilliblocks(),
                cancelled.speedMilliblocksPerTick(), CaravanStatus.IN_TRANSIT, "", 500L, 501L, 0L,
                "reset");
        data.updateCaravan(interruptedRefund);
        caravans.cancel(cancelled.id(), 502L);
        assertEquals(10L, data.ensureEconomy(refundOrigin).ledger().balance(bread));
        assertTrue(data.isOperationApplied("caravan:" + cancelled.id() + ":refund"));
    }
}

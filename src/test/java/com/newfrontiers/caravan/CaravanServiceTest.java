// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.caravan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.background.SimulationEventService;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class CaravanServiceTest {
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
        if (breadStock > 0) {
            economy.ledger().add(bread, breadStock);
        }
        data.updateEconomy(economy);
        return id;
    }

    private long bread(UUID settlementId) throws Exception {
        return data.ensureEconomy(settlementId).ledger().balance(bread);
    }

    @Test
    void dispatchRemovesCargoAtomicallyAndArrivalCreditsOnce() throws Exception {
        UUID origin = settlement("Origin", 0, 10);
        UUID destination = settlement("Destination", 64, 0);
        VirtualCaravan caravan = caravans.dispatch(origin, destination, origin, Map.of(bread, 4L), 100L);
        assertEquals(CaravanStatus.IN_TRANSIT, caravan.status());
        assertEquals(64, caravan.distanceBlocks());
        assertEquals(6L, bread(origin));
        assertEquals(0L, bread(destination));

        // first advance initializes the session baseline and moves nothing
        assertEquals(0, caravans.advance(100L, 100L));
        assertEquals(0L, bread(destination));
        caravans.advance(200L, 200L); // 200 ticks * 0.5 = 100 blocks >= 64
        VirtualCaravan arrived = data.caravan(caravan.id()).orElseThrow();
        assertEquals(CaravanStatus.ARRIVED, arrived.status());
        assertEquals(4L, bread(destination));
        assertEquals(6L, bread(origin));

        // replaying advance never credits twice
        caravans.advance(300L, 200L);
        assertEquals(4L, bread(destination));
        assertEquals(1L, data.simulationEvents().stream()
                .filter(event -> event.kind().equals("caravan.arrived")).count());
    }

    @Test
    void travelProgressesIncrementally() throws Exception {
        UUID origin = settlement("Origin2", 0, 10);
        UUID destination = settlement("Destination2", 40, 0);
        VirtualCaravan caravan = caravans.dispatch(origin, destination, origin, Map.of(bread, 2L), 0L);
        caravans.advance(0L, 0L);
        caravans.advance(20L, 20L); // 10 blocks
        VirtualCaravan halfway = data.caravan(caravan.id()).orElseThrow();
        assertEquals(CaravanStatus.IN_TRANSIT, halfway.status());
        assertEquals(10_000L, halfway.progressMilliblocks());
        assertEquals(0L, bread(destination));
        caravans.advance(100L, 100L);
        assertEquals(CaravanStatus.ARRIVED, data.caravan(caravan.id()).orElseThrow().status());
        assertEquals(2L, bread(destination));
    }

    @Test
    void insufficientOriginStockRejectsDispatchWithoutChanges() throws Exception {
        UUID origin = settlement("PoorOrigin", 0, 1);
        UUID destination = settlement("Dest3", 64, 0);
        assertThrows(SettlementDataException.class,
                () -> caravans.dispatch(origin, destination, origin, Map.of(bread, 5L), 0L));
        assertEquals(1L, bread(origin));
        assertEquals(0L, bread(destination));
        assertTrue(data.caravans().isEmpty());
    }

    @Test
    void concurrentDispatchesCannotSpendTheSameStock() throws Exception {
        UUID origin = settlement("LimitedOrigin", 0, 4);
        UUID destination = settlement("Dest4", 64, 0);
        caravans.dispatch(origin, destination, origin, Map.of(bread, 3L), 0L);
        assertThrows(SettlementDataException.class,
                () -> caravans.dispatch(origin, destination, origin, Map.of(bread, 2L), 0L));
        assertEquals(1L, bread(origin));
    }

    @Test
    void cancellationRefundsExactlyOnce() throws Exception {
        UUID origin = settlement("CancelOrigin", 0, 10);
        UUID destination = settlement("Dest5", 64, 0);
        VirtualCaravan caravan = caravans.dispatch(origin, destination, origin, Map.of(bread, 4L), 0L);
        assertEquals(6L, bread(origin));
        caravans.cancel(caravan.id(), 10L);
        assertEquals(CaravanStatus.CANCELLED, data.caravan(caravan.id()).orElseThrow().status());
        assertEquals(10L, bread(origin));
        assertThrows(SettlementDataException.class, () -> caravans.cancel(caravan.id(), 20L));
        assertEquals(10L, bread(origin));
    }

    @Test
    void failureRefundsExplicitlyAndRecordsReason() throws Exception {
        UUID origin = settlement("FailOrigin", 0, 10);
        UUID destination = settlement("Dest6", 64, 0);
        VirtualCaravan caravan = caravans.dispatch(origin, destination, origin, Map.of(bread, 3L), 0L);
        caravans.fail(caravan.id(), 5L, "bandits");
        VirtualCaravan failed = data.caravan(caravan.id()).orElseThrow();
        assertEquals(CaravanStatus.FAILED, failed.status());
        assertTrue(failed.message().contains("bandits"));
        assertEquals(10L, bread(origin));
    }

    @Test
    void restartDoesNotProduceOfflineTravelProgress() throws Exception {
        UUID origin = settlement("RestartOrigin", 0, 10);
        UUID destination = settlement("Dest7", 100, 0);
        VirtualCaravan caravan = caravans.dispatch(origin, destination, origin, Map.of(bread, 4L), 0L);
        caravans.advance(0L, 0L);
        caravans.advance(20L, 20L); // 10 blocks, still in transit
        long progress = data.caravan(caravan.id()).orElseThrow().progressMilliblocks();
        assertEquals(10_000L, progress);

        // Restart: new service instance on the same data. The first advance must not jump ahead.
        CaravanService restarted = new CaravanService(data, events);
        assertEquals(0, restarted.advance(1_000_000L, 1_000_000L));
        assertEquals(progress, data.caravan(caravan.id()).orElseThrow().progressMilliblocks());
        assertEquals(0L, bread(destination));
        restarted.advance(1_000_020L, 10L); // 5 more blocks
        assertEquals(15_000L, data.caravan(caravan.id()).orElseThrow().progressMilliblocks());
    }

    @Test
    void caravanDoesNotTouchRailwayState() throws Exception {
        UUID origin = settlement("RailOrigin", 0, 10);
        UUID destination = settlement("RailDest", 64, 0);
        caravans.dispatch(origin, destination, origin, Map.of(bread, 1L), 0L);
        assertTrue(data.railwayTrains().isEmpty());
        assertTrue(data.railwayStations().isEmpty());
        assertTrue(data.railwayAssignments().isEmpty());
    }

    @Test
    void serialisationRoundTripPreservesCaravan() throws Exception {
        UUID origin = settlement("SerOrigin", 0, 10);
        UUID destination = settlement("SerDest", 64, 0);
        VirtualCaravan caravan = caravans.dispatch(origin, destination, origin, Map.of(bread, 2L), 42L);
        VirtualCaravan restored = VirtualCaravan.fromTag(caravan.toTag());
        assertEquals(caravan.id(), restored.id());
        assertEquals(caravan.cargo(), restored.cargo());
        assertEquals(caravan.provenanceTransactionId(), restored.provenanceTransactionId());
        assertEquals(CaravanStatus.IN_TRANSIT, restored.status());
    }
}

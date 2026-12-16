// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RailwayFundingTest {
    private static final ItemResource IRON = ItemResource.of(ResourceLocation.parse("minecraft:iron_ingot"));
    private static final ItemResource ANDESITE = ItemResource.of(ResourceLocation.parse("minecraft:andesite"));
    private NewFrontiersWorldData data;
    private UUID settlementId;
    private RailwayFundingService funding;
    private UUID projectId;

    @BeforeEach
    void setUp() throws Exception {
        data = NewFrontiersWorldData.empty();
        SettlementRecord settlement = new SettlementRecord(UUID.randomUUID(), "Funding Town",
                "newfrontiers:north_american", "newfrontiers:new_world_union", Level.OVERWORLD,
                BlockPos.ZERO, SettlementStage.TOWN, 10, 0L);
        data.add(settlement);
        settlementId = settlement.id();
        funding = new RailwayFundingService(data, RailwayCostModel.defaults());
        funding.addProductionRule(settlementId, "newfrontiers:iron_mine", IRON, 64, 200);
        funding.addProductionRule(settlementId, "newfrontiers:andesite_quarry", ANDESITE, 64, 200);
        funding.produceOnce(settlementId, "newfrontiers:iron_mine");
        funding.produceOnce(settlementId, "newfrontiers:andesite_quarry");
        projectId = UUID.randomUUID();
        // Register the project so the reservation's project reference can be persisted.
        data.addRailwayRouteDecision(new RailwayRouteDecision(UUID.randomUUID(),
                sourceWaypoint(), destinationWaypoint(), Level.OVERWORLD, BlockPos.ZERO,
                new BlockPos(10, 64, 0), java.util.List.of(), "", Map.of(), 1, 1L,
                RailwayRouteStatus.APPROVED, "test"));
        RailwayRouteDecision decision = data.railwayRouteDecisions().getFirst();
        RailwaySegment segment = new RailwaySegment(UUID.randomUUID(), decision.id(), decision.originWaypointId(),
                decision.destinationWaypointId(), Level.OVERWORLD, RailwaySegmentKind.TRACK,
                RailwaySegmentStatus.PLANNED, java.util.List.of(BlockPos.ZERO, new BlockPos(1, 64, 0)), 1, 0, 0,
                0, 1L, 1L, "test");
        data.addRailwaySegment(segment);
        data.addRailwayConstructionProject(new RailwayConstructionProject(projectId, segment.id(),
                settlementId, decision.id(), RailwayConstructionStatus.WAITING_FOR_FUNDING, null, 0, 0, 2,
                null, Map.of(IRON, 2L, ANDESITE, 4L), RailwayRouteGeometry.empty(segment.id()), -1, "",
                1L, 1L, 0L, "test"));
    }

    private UUID sourceWaypoint() throws SettlementDataException {
        UUID id = UUID.randomUUID();
        data.addWaypoint(new com.newfrontiers.logistics.Waypoint(id, "Source", Level.OVERWORLD,
                BlockPos.ZERO, settlementId, com.newfrontiers.logistics.WaypointCategory.STORAGE,
                true, 0L, 0L, ""));
        return id;
    }

    private UUID destinationWaypoint() throws SettlementDataException {
        UUID id = UUID.randomUUID();
        data.addWaypoint(new com.newfrontiers.logistics.Waypoint(id, "Destination", Level.OVERWORLD,
                new BlockPos(10, 64, 0), settlementId,
                com.newfrontiers.logistics.WaypointCategory.PRODUCTION, true, 0L, 0L, ""));
        return id;
    }

    @Test
    void reservationConsumptionAndDoubleSpendProtection() throws Exception {
        Map<ItemResource, Long> cost = Map.of(IRON, 2L, ANDESITE, 4L);
        RailwayFundingService.Estimate estimate = funding.estimate(settlementId, cost);
        assertTrue(estimate.fundable());

        RailwayFundingReservation reservation = funding.reserve(projectId, settlementId, cost, 2L);
        assertEquals(RailwayFundingStatus.RESERVED, reservation.status());
        assertEquals(2L, data.economy(settlementId).orElseThrow().ledger().reserved(IRON));
        assertThrows(SettlementDataException.class,
                () -> funding.reserve(projectId, settlementId, cost, 3L));

        RailwayFundingReservation consumed = funding.consume(reservation.id(), 4L);
        assertEquals(RailwayFundingStatus.CONSUMED, consumed.status());
        assertEquals(62L, data.economy(settlementId).orElseThrow().ledger().balance(IRON));
        assertEquals(0L, data.economy(settlementId).orElseThrow().ledger().reserved(IRON));
        assertThrows(Exception.class, () -> funding.release(reservation.id(), 5L));
    }

    @Test
    void unavailableResourcesAreNotFabricated() {
        UUID poorSettlement = UUID.randomUUID();
        // No economy exists for this settlement.
        Map<ItemResource, Long> cost = Map.of(IRON, 2L);
        assertThrows(SettlementDataException.class,
                () -> funding.reserve(UUID.randomUUID(), poorSettlement, cost, 6L));
        assertFalse(data.railwayFundingReservations().stream()
                .anyMatch(reservation -> reservation.settlementId().equals(poorSettlement)));
    }

    @Test
    void releaseRestoresReservedBalanceWithoutChangingStock() throws Exception {
        Map<ItemResource, Long> cost = Map.of(IRON, 2L);
        long before = data.economy(settlementId).orElseThrow().ledger().balance(IRON);
        RailwayFundingReservation reservation = funding.reserve(projectId, settlementId, cost, 7L);
        funding.release(reservation.id(), 8L);
        assertEquals(before, data.economy(settlementId).orElseThrow().ledger().balance(IRON));
        assertEquals(0L, data.economy(settlementId).orElseThrow().ledger().reserved(IRON));
        assertEquals(RailwayFundingStatus.RELEASED,
                data.railwayFundingReservation(reservation.id()).orElseThrow().status());
    }
}

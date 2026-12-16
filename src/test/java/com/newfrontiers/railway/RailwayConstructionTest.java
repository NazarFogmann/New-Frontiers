// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.logistics.WaypointCategory;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RailwayConstructionTest {
    private static final ItemResource IRON = ItemResource.of(ResourceLocation.parse("minecraft:iron_ingot"));
    private static final ItemResource ANDESITE = ItemResource.of(ResourceLocation.parse("minecraft:andesite"));
    private static final ItemResource STONE_BRICKS =
            ItemResource.of(ResourceLocation.parse("minecraft:stone_bricks"));
    private static final ItemResource PLANKS = ItemResource.of(ResourceLocation.parse("minecraft:oak_planks"));

    private NewFrontiersWorldData data;
    private SettlementRecord settlement;
    private Waypoint source;
    private Waypoint destination;
    private FakeRailwayWorld world;
    private FakeRailwayAdapter adapter;
    private RailwayCostModel costModel;
    private RailwayFundingService funding;
    private RailwayConstructionService service;

    @BeforeEach
    void setUp() throws Exception {
        data = NewFrontiersWorldData.empty();
        settlement = new SettlementRecord(UUID.randomUUID(), "Rail Builders", "newfrontiers:north_american",
                "newfrontiers:new_world_union", Level.OVERWORLD, new BlockPos(0, 64, 0),
                SettlementStage.TOWN, 50, 0L);
        data.add(settlement);
        source = new Waypoint(UUID.randomUUID(), "Source", Level.OVERWORLD, new BlockPos(0, 64, 0),
                settlement.id(), WaypointCategory.STORAGE, true, 0L, 0L, "");
        destination = new Waypoint(UUID.randomUUID(), "Destination", Level.OVERWORLD,
                new BlockPos(64, 64, 0), settlement.id(), WaypointCategory.PRODUCTION, true, 0L, 0L, "");
        data.addWaypoint(source);
        data.addWaypoint(destination);
        world = new FakeRailwayWorld((x, z) -> 64);
        adapter = new FakeRailwayAdapter();
        costModel = RailwayCostModel.defaults();
        funding = new RailwayFundingService(data, costModel);
        seedProduction(funding, settlement.id());
        service = new RailwayConstructionService(data, world, funding, costModel,
                new RailwayRoutePlanner.Options(2, 512, 16, 1024, 512, 512,
                        new int[] {8, 16}, 2, 0, true), adapter);
    }

    private static void seedProduction(RailwayFundingService funding, UUID settlementId) throws Exception {
        funding.addProductionRule(settlementId, "newfrontiers:iron_mine", IRON, 256, 200);
        funding.addProductionRule(settlementId, "newfrontiers:andesite_quarry", ANDESITE, 256, 200);
        funding.addProductionRule(settlementId, "newfrontiers:stone_brick_works", STONE_BRICKS, 256, 200);
        funding.addProductionRule(settlementId, "newfrontiers:planks_works", PLANKS, 256, 200);
        for (String rule : new String[] {"newfrontiers:iron_mine", "newfrontiers:andesite_quarry",
                "newfrontiers:stone_brick_works", "newfrontiers:planks_works"}) {
            funding.produceOnce(settlementId, rule);
        }
    }

    private RailwayConstructionProject plannedAndApproved() throws Exception {
        RailwayConstructionService.PlanResult plan = service.plan(settlement.id(), source.id(),
                destination.id(), 10L);
        assertTrue(plan.feasible());
        service.approve(plan.project().id(), 11L);
        return data.railwayConstructionProject(plan.project().id()).orElseThrow();
    }

    @Test
    void fullWorkflowPlacesRealTrackAndConsumesReservedEconomics() throws Exception {
        RailwayConstructionProject project = plannedAndApproved();
        RailwayConstructionProject funded = service.fund(project.id(), 12L);
        assertEquals(RailwayConstructionStatus.FUNDED, funded.status());
        RailwayFundingReservation reservation = data.railwayFundingReservation(funded.reservationId())
                .orElseThrow();
        assertEquals(RailwayFundingStatus.RESERVED, reservation.status());
        long ironBefore = data.economy(settlement.id()).orElseThrow().ledger().balance(IRON);

        service.createAndAssignCrew(project.id(), "Crew One", 13L);
        RailwayConstructionProject started = service.start(project.id(), 14L);
        assertEquals(RailwayConstructionStatus.IN_PROGRESS, started.status());
        assertEquals(RailwayFundingStatus.CONSUMED,
                data.railwayFundingReservation(funded.reservationId()).orElseThrow().status());
        long ironAfterPayment = data.economy(settlement.id()).orElseThrow().ledger().balance(IRON);
        assertTrue(ironAfterPayment < ironBefore, "reserved payment must debit the ledger");

        RailwayConstructionService.AdvanceResult advance = service.advance(project.id(), 1000, 15L);
        assertEquals(RailwayConstructionStatus.VALIDATING, advance.project().status());
        assertEquals(advance.project().total(), advance.project().cursor());
        assertEquals(advance.project().total(), advance.project().placed());

        RailwaySegment segment = data.railwaySegment(advance.project().segmentId()).orElseThrow();
        assertEquals(RailwaySegmentStatus.COMPLETED, segment.status());
        assertEquals(segment.path().size(), segment.progress());
        for (BlockPos pos : segment.path()) {
            assertEquals(RailwayTrackBuilder.TRACK_BLOCK, world.blockIdAt(Level.OVERWORLD, pos));
        }

        RailwayConstructionProject completed = service.validate(project.id(), 16L);
        assertEquals(RailwayConstructionStatus.COMPLETED, completed.status());
        assertEquals(RailwaySegmentStatus.OPERATIONAL,
                data.railwaySegment(segment.id()).orElseThrow().status());
        assertTrue(data.economy(settlement.id()).orElseThrow().ledger().reservations().isEmpty());
    }

    @Test
    void unfundedProjectIsBlockedWithoutInventingResources() throws Exception {
        RailwayConstructionProject project = plannedAndApproved();
        data.economy(settlement.id()).orElseThrow().ledger().remove(IRON,
                data.economy(settlement.id()).orElseThrow().ledger().balance(IRON));
        RailwayConstructionProject blocked = service.fund(project.id(), 12L);
        assertEquals(RailwayConstructionStatus.BLOCKED_BY_RESOURCES, blocked.status());
        assertTrue(blocked.message().contains("funding blocked"));
        assertTrue(data.railwayFundingReservations().isEmpty());
        assertTrue(data.economy(settlement.id()).orElseThrow().ledger().reservations().isEmpty());
    }

    @Test
    void unloadedChunkStopsProgressAtTheExactBlock() throws Exception {
        RailwayConstructionProject project = plannedAndApproved();
        service.fund(project.id(), 12L);
        service.createAndAssignCrew(project.id(), "Crew", 13L);
        service.start(project.id(), 14L);
        RailwayConstructionProject current = data.railwayConstructionProject(project.id()).orElseThrow();
        RailwaySegment segment = data.railwaySegment(current.segmentId()).orElseThrow();
        for (int z = -4; z <= 4; z++) {
            for (int x = 20; x <= 24; x++) {
                world.unloaded(x, z);
            }
        }
        RailwayConstructionService.AdvanceResult advance = service.advance(project.id(), 1000, 15L);
        assertEquals(RailwayConstructionStatus.BLOCKED_BY_UNLOADED_CHUNK, advance.project().status());
        assertEquals(20, advance.project().cursor());
        assertEquals(20, data.railwaySegment(segment.id()).orElseThrow().progress());
    }

    @Test
    void restartReconcilesAlreadyPlacedTrackWithoutDuplication() throws Exception {
        RailwayConstructionProject project = plannedAndApproved();
        service.fund(project.id(), 12L);
        service.createAndAssignCrew(project.id(), "Crew", 13L);
        project = service.start(project.id(), 14L);
        RailwaySegment segment = data.railwaySegment(project.segmentId()).orElseThrow();
        RailwayTrackBuilder.Result placed = service.builder().place(segment.dimension(), segment.kind(),
                segment.path(), 0);
        assertTrue(placed.success());
        RailwayConstructionProject reconciled = service.reconcile(project.id(), 15L);
        assertEquals(1, reconciled.cursor());
        assertEquals(1, reconciled.placed());
        assertEquals(1, data.railwaySegment(segment.id()).orElseThrow().progress());
    }

    @Test
    void cancellationReleasesOpenFundingButKeepsPhysicalTrack() throws Exception {
        RailwayConstructionProject project = plannedAndApproved();
        project = service.fund(project.id(), 12L);
        UUID reservationId = project.reservationId();
        service.createAndAssignCrew(project.id(), "Crew", 13L);
        service.start(project.id(), 14L);
        RailwayConstructionProject cancelled = service.cancel(project.id(), 15L);
        assertEquals(RailwayConstructionStatus.CANCELLED, cancelled.status());
        assertEquals(RailwayFundingStatus.CONSUMED,
                data.railwayFundingReservation(reservationId).orElseThrow().status());
        assertEquals(RailwaySegmentStatus.CANCELLED,
                data.railwaySegment(project.segmentId()).orElseThrow().status());
        assertTrue(data.railwayCrews().stream().allMatch(crew -> crew.status() == RailwayCrewStatus.IDLE));
    }

    @Test
    void crewCannotBeAssignedTwiceAndProjectNeedsCrewBeforeStart() throws Exception {
        RailwayConstructionProject project = plannedAndApproved();
        service.fund(project.id(), 12L);
        RailwayCrew crew = service.createAndAssignCrew(project.id(), "Crew", 13L);
        assertThrows(SettlementDataException.class, () -> service.assignCrew(project.id(), crew.id(), 14L));
        service.releaseCrew(crew.id(), 15L);
        assertThrows(SettlementDataException.class, () -> service.start(project.id(), 16L));
    }

    @Test
    void failedCreateVerificationDoesNotClaimOperationalTrack() throws Exception {
        RailwayConstructionProject project = plannedAndApproved();
        service.fund(project.id(), 12L);
        service.createAndAssignCrew(project.id(), "Crew", 13L);
        service.start(project.id(), 14L);
        service.advance(project.id(), 1000, 15L);
        adapter.trackGraphAvailable = false;
        RailwayConstructionProject blocked = service.validate(project.id(), 16L);
        assertEquals(RailwayConstructionStatus.BLOCKED_BY_CREATE, blocked.status());
        assertFalse(data.railwaySegment(project.segmentId()).orElseThrow().status()
                == RailwaySegmentStatus.OPERATIONAL);
    }

    @Test
    void planWithoutFeasibleTerrainCreatesDecisionButNoProject() throws Exception {
        FakeRailwayWorld blocked = new FakeRailwayWorld((x, z) -> 64);
        for (int z = -8; z <= 8; z++) {
            for (int x = 0; x <= 64; x++) {
                blocked.unloaded(x, z);
            }
        }
        RailwayConstructionService blockedService = new RailwayConstructionService(data, blocked, funding,
                costModel, new RailwayRoutePlanner.Options(2, 512, 16, 1024, 512, 512,
                        new int[] {8}, 2, 0, true), adapter);
        RailwayConstructionService.PlanResult result = blockedService.plan(settlement.id(), source.id(),
                destination.id(), 20L);
        assertFalse(result.feasible());
        assertTrue(result.decision().selected().isEmpty());
        assertTrue(blockedService.projects().isEmpty());
        assertTrue(blockedService.segments().isEmpty());
    }

    @Test
    void routeAndProjectRecordsRoundTripThroughWorldData() throws Exception {
        RailwayConstructionProject project = plannedAndApproved();
        service.fund(project.id(), 12L);
        service.createAndAssignCrew(project.id(), "Crew", 13L);
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(data.save(new net.minecraft.nbt.CompoundTag(),
                null), null);
        assertEquals(data.railwayRouteDecisions().size(), loaded.railwayRouteDecisions().size());
        assertEquals(data.railwaySegments().size(), loaded.railwaySegments().size());
        assertEquals(data.railwayConstructionProjects().size(), loaded.railwayConstructionProjects().size());
        assertEquals(data.railwayFundingReservations().size(), loaded.railwayFundingReservations().size());
        assertEquals(data.railwayCrews().size(), loaded.railwayCrews().size());
        assertEquals(0, loaded.rejectedCount());
    }
}

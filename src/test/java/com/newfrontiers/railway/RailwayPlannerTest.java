// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.logistics.WaypointCategory;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class RailwayPlannerTest {
    private static final UUID SOURCE_ID = UUID.randomUUID();
    private static final UUID DESTINATION_ID = UUID.randomUUID();
    private static final ItemResource IRON = ItemResource.of(ResourceLocation.parse("minecraft:iron_ingot"));
    private static final ItemResource ANDESITE = ItemResource.of(ResourceLocation.parse("minecraft:andesite"));

    private static Waypoint waypoint(UUID id, String name, int x) {
        return new Waypoint(id, name, Level.OVERWORLD, new BlockPos(x, 64, 0), null,
                WaypointCategory.TRANSPORT_INTERCHANGE, true, 0L, 0L, "");
    }

    private static RailwayRoutePlanner.Options options(int maxRoute) {
        return new RailwayRoutePlanner.Options(2, 512, 16, maxRoute, 512, 512,
                new int[] {8, 16, 32}, 2, 0, true);
    }

    private static RailwayRouteDecision plan(FakeRailwayWorld world, int distance) throws Exception {
        RailwayRoutePlanner planner = new RailwayRoutePlanner(world, RailwayCostModel.defaults(),
                options(1024));
        return planner.plan(UUID.randomUUID(), waypoint(SOURCE_ID, "Source", 0),
                waypoint(DESTINATION_ID, "Destination", distance), SOURCE_ID, DESTINATION_ID, 10L);
    }

    @Test
    void flatTerrainSelectsBuildableSurfaceTrack() throws Exception {
        RailwayRouteDecision decision = plan(new FakeRailwayWorld((x, z) -> 64), 64);
        assertTrue(decision.selected().isPresent());
        RailwayRouteCandidate selected = decision.selected().orElseThrow();
        assertEquals(RailwaySegmentKind.TRACK, selected.kind());
        assertTrue(selected.feasible());
        assertTrue(selected.isBuildable());
        assertEquals(0, selected.bridgeLength());
        assertEquals(0, selected.tunnelLength());
        assertEquals(64, selected.length());
        assertEquals(64, selected.path().size() - 1);
    }

    @Test
    void valleySelectsBridgeAndShortBridgeCostsNothing() throws Exception {
        FakeRailwayWorld world = new FakeRailwayWorld((x, z) -> x >= 20 && x <= 40 ? 50 : 64);
        RailwayRouteDecision decision = plan(world, 80);
        RailwayRouteCandidate selected = decision.selected().orElseThrow();
        assertEquals(RailwaySegmentKind.BRIDGE, selected.kind());
        assertTrue(selected.bridgeLength() >= 20);
        assertTrue(selected.bridgeLength() < 100);
        assertFalse(selected.hasTunnel());
        RailwayCostModel model = RailwayCostModel.defaults();
        Map<ItemResource, Long> bridgeCost = model.bridgeCost(selected.bridgeLength());
        assertEquals(Map.of(), bridgeCost);
        Map<ItemResource, Long> selectedWithoutBridge = new java.util.LinkedHashMap<>(selected.cost());
        // The short bridge itself contributed no cost. Track and stations remain.
        assertTrue(selectedWithoutBridge.containsKey(IRON));
        assertTrue(selectedWithoutBridge.containsKey(ANDESITE));
    }

    @Test
    void longMountainPrefersTunnelOverExpensiveViaduct() throws Exception {
        FakeRailwayWorld world = new FakeRailwayWorld((x, z) -> x >= 100 && x <= 219 ? 90 : 64);
        RailwayRouteDecision decision = plan(world, 320);
        RailwayRouteCandidate selected = decision.selected().orElseThrow();
        assertEquals(RailwaySegmentKind.TUNNEL, selected.kind());
        assertTrue(selected.tunnelLength() >= 100);
        assertFalse(selected.hasBridge());
        RailwayRouteCandidate viaduct = decision.candidates().stream()
                .filter(candidate -> candidate.bridgeLength() >= 100)
                .findFirst().orElseThrow();
        assertTrue(selected.totalCost() < viaduct.totalCost(),
                "tunnel should be cheaper than the long viaduct");
    }

    @Test
    void obstructionForcesDetour() throws Exception {
        FakeRailwayWorld world = new FakeRailwayWorld((x, z) -> 64);
        world.obstructed(30, 0);
        RailwayRouteDecision decision = plan(world, 60);
        RailwayRouteCandidate selected = decision.selected().orElseThrow();
        assertTrue(selected.id().startsWith("detour"), "expected a detour, got " + selected.id());
        assertTrue(selected.length() > 60);
    }

    @Test
    void unloadedTerrainIsNeverTreatedAsEmpty() throws Exception {
        FakeRailwayWorld world = new FakeRailwayWorld((x, z) -> 64);
        for (int z = -40; z <= 40; z++) {
            world.unloaded(30, z);
        }
        RailwayRouteDecision decision = plan(world, 60);
        assertTrue(decision.selected().isEmpty());
        assertTrue(decision.candidates().stream().noneMatch(RailwayRouteCandidate::feasible));
        assertTrue(decision.message().contains("no feasible railway route"));
    }

    @Test
    void bridgeBoundaryPolicyIsExact() {
        RailwayCostModel model = RailwayCostModel.defaults();
        assertEquals(Map.of(), model.bridgeCost(0));
        assertEquals(Map.of(), model.bridgeCost(99));
        assertFalse(model.bridgeCost(100).isEmpty());
        assertFalse(model.bridgeCost(101).isEmpty());
        assertTrue(model.bridgeCost(108).getOrDefault(IRON, 0L)
                > model.bridgeCost(100).getOrDefault(IRON, 0L));
    }

    @Test
    void costUsesRealResourceIdentitiesAndScalesUp() {
        RailwayCostModel model = RailwayCostModel.defaults();
        Map<ItemResource, Long> shortTrack = model.linearCost(RailwayCostCategory.TRACK, 16);
        Map<ItemResource, Long> longTrack = model.linearCost(RailwayCostCategory.TRACK, 32);
        assertEquals(1L, shortTrack.get(IRON));
        assertEquals(2L, shortTrack.get(ANDESITE));
        assertEquals(2L, longTrack.get(IRON));
        assertEquals(4L, longTrack.get(ANDESITE));
        assertTrue(shortTrack.keySet().stream().allMatch(resource -> resource.itemId() != null));
    }

    @Test
    void provenanceRejectsUnavailableResources() {
        RailwayCostModel model = RailwayCostModel.defaults();
        Map<ItemResource, Long> cost = model.linearCost(RailwayCostCategory.LOCOMOTIVE, 1);
        RailwayCostModel.Provenance empty = model.provenance(cost, java.util.Set.of(), Map.of());
        assertFalse(empty.satisfied());
        assertFalse(empty.missing().isEmpty());
        RailwayCostModel.Provenance satisfied = model.provenance(cost, cost.keySet(),
                Map.of());
        assertTrue(satisfied.satisfied());
        assertEquals("production", satisfied.sources().values().iterator().next());
    }

    @Test
    void planningIsDeterministic() throws Exception {
        FakeRailwayWorld world = new FakeRailwayWorld((x, z) -> x >= 20 && x <= 40 ? 50 : 64);
        RailwayRouteDecision first = plan(world, 80);
        RailwayRouteDecision second = plan(world, 80);
        assertEquals(first.selectedCandidateId(), second.selectedCandidateId());
        assertEquals(first.selectedCost(), second.selectedCost());
        assertEquals(first.candidates().size(), second.candidates().size());
    }

    @Test
    void diagonalRouteSelectsAxisAlignedCurveCompatibleGeometry() throws Exception {
        Waypoint source = new Waypoint(UUID.randomUUID(), "Diagonal Source", Level.OVERWORLD,
                new BlockPos(0, 64, 0), null, WaypointCategory.TRANSPORT_INTERCHANGE, true, 0L, 0L, "");
        Waypoint destination = new Waypoint(UUID.randomUUID(), "Diagonal Destination",
                Level.OVERWORLD, new BlockPos(48, 64, 48), null,
                WaypointCategory.TRANSPORT_INTERCHANGE, true, 0L, 0L, "");
        RailwayRoutePlanner planner = new RailwayRoutePlanner(
                new FakeRailwayWorld((x, z) -> 64), RailwayCostModel.defaults(), options(1024));
        RailwayRouteDecision decision = planner.plan(UUID.randomUUID(), source, destination,
                source.id(), destination.id(), 10L);
        RailwayRouteCandidate selected = decision.selected().orElseThrow();
        RailwayRouteGeometry geometry = RailwayGeometryPlanner.plan(UUID.randomUUID(),
                selected.path(), RailwayGeometryPlanner.DEFAULT_TANGENT);
        assertTrue(geometry.curveCount() >= 1,
                "expected a curve-compatible diagonal route: " + selected);
        assertEquals(selected.path().size() - 1,
                java.util.stream.IntStream.range(0, selected.path().size() - 1)
                        .map(index -> selected.path().get(index)
                                .distManhattan(selected.path().get(index + 1)))
                        .sum());
    }

    @Test
    void routeRecordsRetainCandidatesAndRejectedReasons() throws Exception {
        FakeRailwayWorld world = new FakeRailwayWorld((x, z) -> 64);
        world.obstructed(30, 0);
        RailwayRouteDecision decision = plan(world, 60);
        assertTrue(decision.candidates().size() >= 2);
        List<RailwayRouteCandidate> infeasible = decision.candidates().stream()
                .filter(candidate -> !candidate.feasible()).toList();
        assertFalse(infeasible.isEmpty());
        assertTrue(infeasible.stream().anyMatch(candidate -> candidate.reason().contains("obstruction")
                || candidate.reason().contains("grade")));
        assertNotNull(decision.toTag());
        RailwayRouteDecision roundTrip = RailwayRouteDecision.fromTag(decision.toTag());
        assertEquals(decision.selectedCandidateId(), roundTrip.selectedCandidateId());
        assertEquals(decision.candidates().size(), roundTrip.candidates().size());
    }
}

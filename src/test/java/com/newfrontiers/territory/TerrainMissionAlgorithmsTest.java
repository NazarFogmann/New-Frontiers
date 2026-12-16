// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.territory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.settlement.TerritoryPlan;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

class TerrainMissionAlgorithmsTest {
    private static final class Grid implements RoadRoutePlanner.Terrain {
        final Map<Long, RoadRoutePlanner.Cell> cells = new HashMap<>();

        void land(int x, int z, int y) {
            cells.put(key(x, z), new RoadRoutePlanner.Cell(x, z, y, true, false, 0, false, false));
        }

        void water(int x, int z, int y, int depth, boolean large) {
            cells.put(key(x, z), new RoadRoutePlanner.Cell(x, z, y, true, true, depth, large, false));
        }

        void unloaded(int x, int z) {
            cells.put(key(x, z), RoadRoutePlanner.Cell.unloaded(x, z));
        }

        static long key(int x, int z) {
            return (((long) x) << 32) ^ (z & 0xffffffffL);
        }

        @Override
        public RoadRoutePlanner.Cell sample(int x, int z) {
            return cells.getOrDefault(key(x, z), RoadRoutePlanner.Cell.unloaded(x, z));
        }
    }

    @Test
    void flatRoadIsFeasibleAndDirect() {
        Grid grid = new Grid();
        for (int x = 0; x <= 4; x++) grid.land(x, 0, 64);
        RoadRoutePlanner.Plan plan = RoadRoutePlanner.plan(grid, 0, 0, 4, 0, 6);
        assertTrue(plan.feasible());
        assertEquals(4, plan.lengthSteps());
        assertEquals(0, plan.maxGradientPercent());
        assertTrue(plan.directRouteFeasible());
    }

    @Test
    void steepWallDirectCorridorIsRejectedAndDetourFound() {
        Grid grid = new Grid();
        for (int x = -4; x <= 8; x++) {
            for (int z = -4; z <= 4; z++) grid.land(x, z, 64);
        }
        for (int z = -2; z <= 2; z++) grid.land(3, z, 67);
        RoadRoutePlanner.Plan plan = RoadRoutePlanner.plan(grid, 0, 0, 6, 0, 8);
        assertTrue(plan.feasible(), plan.reason());
        assertFalse(plan.directRouteFeasible());
        assertFalse(plan.directRejections().isEmpty());
        assertTrue(plan.directRejections().get(0).reason().contains("45 degrees"));
        assertTrue(plan.path().stream().anyMatch(s -> s.z() < -2 || s.z() > 2), "must detour around the wall");
        assertTrue(plan.maxGradientPercent() <= 100);
    }

    @Test
    void deepWaterUsesBridgeAndShallowWaterUsesFill() {
        Grid deep = new Grid();
        deep.land(0, 0, 64);
        deep.water(1, 0, 64, 6, false);
        deep.land(2, 0, 64);
        RoadRoutePlanner.Plan bridge = RoadRoutePlanner.plan(deep, 0, 0, 2, 0, 2);
        assertTrue(bridge.feasible());
        assertEquals(1, bridge.bridgeCells());
        assertEquals(0, bridge.fillCells());
        assertEquals(RoadRoutePlanner.Action.BRIDGE_DEEP_WATER, bridge.path().get(1).action());

        Grid shallow = new Grid();
        shallow.land(0, 0, 64);
        shallow.water(1, 0, 64, 3, false);
        shallow.land(2, 0, 64);
        RoadRoutePlanner.Plan fill = RoadRoutePlanner.plan(shallow, 0, 0, 2, 0, 2);
        assertTrue(fill.feasible());
        assertEquals(0, fill.bridgeCells());
        assertEquals(1, fill.fillCells());
        assertEquals(RoadRoutePlanner.Action.FILL_SHALLOW_WATER, fill.path().get(1).action());
    }

    @Test
    void unloadedStartIsNotTreatedAsEmptyTerrain() {
        Grid grid = new Grid();
        grid.unloaded(0, 0);
        grid.land(1, 0, 64);
        RoadRoutePlanner.Plan plan = RoadRoutePlanner.plan(grid, 0, 0, 1, 0, 4);
        assertFalse(plan.feasible());
        assertTrue(plan.reason().contains("unloaded"));
    }

    @Test
    void territoryPlanRoundTripsAndPointInPolygonWorks() throws Exception {
        TerritoryPlan plan = new TerritoryPlan(UUID.randomUUID(), "minecraft:overworld", new BlockPos(0, 64, 0),
                -10, -10, 10, 10, List.of(new TerritoryPlan.Vertex(-5, -5), new TerritoryPlan.Vertex(5, -5),
                new TerritoryPlan.Vertex(5, 5), new TerritoryPlan.Vertex(-5, 5)),
                60, 70, 64, 100, 20, 5, 2, 1, 30, 30, "main_x", "margin=25", 0, 0, 0, false, "planned", 1);
        assertTrue(plan.inside(0, 0));
        assertFalse(plan.inside(9, 9));
        TerritoryPlan loaded = TerritoryPlan.fromTag(plan.toTag());
        assertEquals(plan, loaded);
    }

    @Test
    void oneBlockRampIsValidFortyFiveDegreeGradeAndTwoBlockStepRejected() {
        Grid grid = new Grid();
        grid.land(0, 0, 64);
        grid.land(1, 0, 65);
        grid.land(2, 0, 66);
        RoadRoutePlanner.Plan plan = RoadRoutePlanner.plan(grid, 0, 0, 2, 0, 2);
        assertTrue(plan.feasible());
        assertEquals(100, plan.maxGradientPercent());
        assertEquals(45, plan.maxSlopeDegrees());
        assertEquals(RoadRoutePlanner.Action.RAMP_UP, plan.path().get(1).action());
        Grid wall = new Grid();
        wall.land(0, 0, 64);
        wall.land(1, 0, 66);
        assertFalse(RoadRoutePlanner.plan(wall, 0, 0, 1, 0, 2).feasible());
    }

    @Test
    void longWaterCrossingRouteStaysWithinNodeBound() {
        Grid grid = new Grid();
        for (int x = -110; x <= 210; x++) {
            for (int z = -80; z <= 80; z++) {
                if (x >= 135 && x <= 144) grid.water(x, z, 64, 8, true);
                else grid.land(x, z, 64);
            }
        }
        RoadRoutePlanner.Plan plan = RoadRoutePlanner.plan(grid, 0, 0, 180, 0, 80,
                RoadRoutePlanner.INTER_SETTLEMENT_MAX_NODES);
        assertTrue(plan.feasible(), plan.reason());
        assertEquals(10, plan.bridgeCells());
        assertTrue(plan.expandedNodes() < RoadRoutePlanner.INTER_SETTLEMENT_MAX_NODES,
                "long water crossing must stay inside the bounded inter-settlement node cap: "
                        + plan.expandedNodes());
        assertEquals(0, plan.path().stream().filter(s -> s.x() >= 135 && s.x() <= 144)
                .filter(s -> s.action() != RoadRoutePlanner.Action.BRIDGE_DEEP_WATER).count());
    }

    @Test
    void collisionHeightTraversalRejectsFullBlockJumpAndAcceptsSlabStair() {
        List<RoadTraversalValidator.Cell> jump = List.of(
                new RoadTraversalValidator.Cell(0, 0, RoadTraversalValidator.BlockKind.FULL, 64, 3, 3),
                new RoadTraversalValidator.Cell(1, 0, RoadTraversalValidator.BlockKind.FULL, 65, 3, 3));
        assertFalse(RoadTraversalValidator.validate(jump).traversable());
        List<RoadTraversalValidator.Cell> slabs = List.of(
                new RoadTraversalValidator.Cell(0, 0, RoadTraversalValidator.BlockKind.FULL, 64, 3, 3),
                new RoadTraversalValidator.Cell(1, 0, RoadTraversalValidator.BlockKind.BOTTOM_SLAB, 64, 3, 3),
                new RoadTraversalValidator.Cell(2, 0, RoadTraversalValidator.BlockKind.FULL, 64, 3, 3),
                new RoadTraversalValidator.Cell(3, 0, RoadTraversalValidator.BlockKind.STAIR, 65, 3, 3));
        assertTrue(RoadTraversalValidator.validate(slabs).traversable());
        List<RoadTraversalValidator.Cell> lowCeiling = List.of(
                new RoadTraversalValidator.Cell(0, 0, RoadTraversalValidator.BlockKind.FULL, 64, 1, 3),
                new RoadTraversalValidator.Cell(1, 0, RoadTraversalValidator.BlockKind.FULL, 64, 3, 3));
        assertFalse(RoadTraversalValidator.validate(lowCeiling).traversable());
    }

    @Test
    void smoothingPreservesEdgesWaterSteepAndBroadTrendWithQuantizedTerraceOps() {
        int w = 7, d = 7;
        boolean[] inside = new boolean[w * d];
        TerrainSmoothingPlanner.Cell[] cells = new TerrainSmoothingPlanner.Cell[w * d];
        for (int z = 0; z < d; z++) for (int x = 0; x < w; x++) {
            int i = z * w + x;
            inside[i] = x >= 1 && x <= w - 2 && z >= 1 && z <= d - 2;
            int elev = 60 + (x > 3 ? 2 : 0) + ((x == 3 && z == 3) ? 3 : 0);
            TerrainSmoothingPlanner.SurfaceClass sc = TerrainSmoothingPlanner.SurfaceClass.BUILDABLE;
            if (x == 4 && z == 4) sc = TerrainSmoothingPlanner.SurfaceClass.WATER;
            if (x == 4 && z == 2) sc = TerrainSmoothingPlanner.SurfaceClass.STEEP;
            cells[i] = new TerrainSmoothingPlanner.Cell(x, z, elev, sc);
        }
        TerrainSmoothingPlanner.Plan plan = TerrainSmoothingPlanner.plan(w, d, inside, cells, 2);
        assertTrue(plan.feasible());
        assertTrue(plan.preservedWaterCells() >= 1 && plan.preservedSteepCells() >= 1);
        for (TerrainSmoothingPlanner.Op op : plan.operations()) {
            assertTrue(op.x() >= 1 && op.x() <= w - 2 && op.z() >= 1 && op.z() <= d - 2);
            assertTrue(op.type() != TerrainSmoothingPlanner.OpType.CUT || op.targetY() <= op.naturalY());
        }
        assertTrue(plan.adjustedCells() > 0);
    }

    @Test
    void smoothingDefersUnloadedCellsWithoutTreatingAsEmpty() {
        int w = 5, d = 5;
        boolean[] inside = new boolean[w * d];
        TerrainSmoothingPlanner.Cell[] cells = new TerrainSmoothingPlanner.Cell[w * d];
        for (int i = 0; i < cells.length; i++) {
            int x = i % w, z = i / w;
            inside[i] = x >= 1 && x <= w - 2 && z >= 1 && z <= d - 2;
            cells[i] = new TerrainSmoothingPlanner.Cell(x, z, 60, x == 2 && z == 2
                    ? TerrainSmoothingPlanner.SurfaceClass.UNLOADED : TerrainSmoothingPlanner.SurfaceClass.BUILDABLE);
        }
        TerrainSmoothingPlanner.Plan plan = TerrainSmoothingPlanner.plan(w, d, inside, cells, 2);
        assertTrue(plan.feasible());
        assertTrue(plan.deferredUnloadedCells() >= 1);
    }
}

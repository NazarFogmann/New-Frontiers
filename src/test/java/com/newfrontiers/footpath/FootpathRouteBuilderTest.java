// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.footpath;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class FootpathRouteBuilderTest {
    private static FootpathRoute.PathPoint p(int x, int y, int z) {
        return new FootpathRoute.PathPoint(x, y, z, false, 0);
    }

    private static FootpathRoute.PathPoint bridge(int x, int y, int z) {
        return new FootpathRoute.PathPoint(x, y, z, true, 10);
    }

    private static FootpathRouteBuilder.Terrain terrain(Map<String, FootpathRouteBuilder.Column> columns,
                                                        FootpathRouteBuilder.Column fallback) {
        return (x, z) -> columns.getOrDefault(x + "|" + z, fallback);
    }

    @Test
    void buildsDryContinuousDirtPathBridgeWithDeckSupportAndDeterministicOutput() {
        Map<String, FootpathRouteBuilder.Column> cols = new HashMap<>();
        FootpathRouteBuilder.Column land = new FootpathRouteBuilder.Column(0, 0, 60, 0, 0, true, "");
        FootpathRouteBuilder.Column water = new FootpathRouteBuilder.Column(0, 0, 50, 10, 0, true, "");
        cols.put("0|0", new FootpathRouteBuilder.Column(0, 0, 60, 0, 0, true, ""));
        cols.put("1|0", new FootpathRouteBuilder.Column(1, 0, 60, 0, 0, true, ""));
        cols.put("2|0", new FootpathRouteBuilder.Column(2, 0, 50, 10, 0, true, ""));
        cols.put("3|0", new FootpathRouteBuilder.Column(3, 0, 50, 10, 0, true, ""));
        cols.put("4|0", new FootpathRouteBuilder.Column(4, 0, 50, 10, 0, true, ""));
        cols.put("5|0", new FootpathRouteBuilder.Column(5, 0, 60, 0, 0, true, ""));
        cols.put("6|0", new FootpathRouteBuilder.Column(6, 0, 60, 0, 0, true, ""));
        List<FootpathRoute.PathPoint> points = List.of(
                p(0, 61, 0), p(1, 61, 0), bridge(2, 61, 0), bridge(3, 61, 0),
                bridge(4, 61, 0), p(5, 61, 0), p(6, 61, 0));
        FootpathRouteBuilder.Terrain terrain = terrain(cols, land);
        FootpathRouteBuilder.Plan first = FootpathRouteBuilder.plan(points, terrain);
        assertTrue(first.valid(), first.reason());
        assertEquals(7, first.pathCells());
        assertEquals(3, first.bridgeCells());
        assertTrue(first.supportOperations() > 0);
        Map<Integer, String> surfaces = new HashMap<>();
        Map<String, String> byCoord = new HashMap<>();
        for (var op : first.operations()) {
            byCoord.put(op.x() + "|" + op.y() + "|" + op.z(), op.blockState());
            if (op.y() == 61 && op.z() == 0) surfaces.put(op.x(), op.blockState());
        }
        for (int x = 0; x <= 6; x++) assertEquals("minecraft:dirt_path", surfaces.get(x));
        for (int x = 2; x <= 4; x++) {
            assertEquals("minecraft:cobblestone", byCoord.get(x + "|60|0"),
                    "every bridge deck cell needs direct support below");
            assertFalse(byCoord.getOrDefault(x + "|61|0", "").contains("water"));
        }
        // Piers reach the water bed at bridge start/end (and periodic span slices).
        assertTrue(byCoord.containsKey("2|51|0"));
        assertTrue(byCoord.containsKey("4|51|0"));
        FootpathRouteBuilder.Plan second = FootpathRouteBuilder.plan(points, terrain);
        assertEquals(first.operations(), second.operations(), "same route/terrain must be deterministic");
    }

    @Test
    void rejectsSubmergedEndpointOrDeckPoint() {
        var water = new FootpathRouteBuilder.Column(0, 0, 50, 10, 0, true, "");
        List<FootpathRoute.PathPoint> points = List.of(
                p(0, 61, 0), new FootpathRoute.PathPoint(1, 60, 0, true, 10), p(2, 61, 0));
        FootpathRouteBuilder.Plan plan = FootpathRouteBuilder.plan(points,
                (x, z) -> x == 1 ? water : new FootpathRouteBuilder.Column(x, z, 60, 0, 0, true, ""));
        assertFalse(plan.valid());
        assertTrue(plan.reason().contains("submerged"));
    }

    @Test
    void elevationTransitionUsesStairAndRemainsTraversable() {
        List<FootpathRoute.PathPoint> points = List.of(p(0, 64, 0), p(1, 65, 0), p(2, 65, 0));
        FootpathRouteBuilder.Terrain terrain = (x, z) -> new FootpathRouteBuilder.Column(x, z,
                x == 0 ? 63 : 64, 0, 0, true, "");
        FootpathRouteBuilder.Plan plan = FootpathRouteBuilder.plan(points, terrain);
        assertTrue(plan.valid(), plan.reason());
        assertEquals(1, plan.stairCells());
        String stair = plan.operations().stream()
                .filter(op -> op.x() == 1 && op.y() == 65 && op.z() == 0)
                .map(FootpathRouteBuilder.Operation::blockState).findFirst().orElse("");
        assertTrue(stair.startsWith("minecraft:oak_stairs"), stair);
        assertFalse(stair.contains("waterlogged=true"));
    }

    @Test
    void existingDirtPathIsNotLayeredAgainAndObstructionIsCleared() {
        FootpathRouteBuilder.Column existing = new FootpathRouteBuilder.Column(0, 0, 62, 0, 0, true,
                "minecraft:dirt_path");
        FootpathRouteBuilder.Column existingNext = new FootpathRouteBuilder.Column(1, 0, 62, 0, 0, true,
                "minecraft:dirt_path");
        FootpathRouteBuilder.Column bushy = new FootpathRouteBuilder.Column(2, 0, 62, 0, 4, true, "");
        List<FootpathRoute.PathPoint> points = List.of(p(0, 63, 0), p(1, 63, 0), p(2, 63, 0));
        FootpathRouteBuilder.Plan plan = FootpathRouteBuilder.plan(points,
                (x, z) -> x == 0 ? existing : x == 1 ? existingNext : bushy);
        assertTrue(plan.valid(), plan.reason());
        assertTrue(plan.operations().stream().noneMatch(op -> (op.x() == 0 || op.x() == 1)
                && op.blockState().equals("minecraft:dirt_path")),
                "existing dirt_path must not be layered again");
        assertTrue(plan.operations().stream().anyMatch(op -> op.x() == 2 && op.y() == 63
                && op.blockState().equals("minecraft:dirt_path")));
        assertTrue(plan.operations().stream().anyMatch(op -> op.x() == 2 && op.y() > 63
                && op.blockState().equals("minecraft:air")), "obstruction above path must be cleared");
        assertTrue(plan.clearOperations() > 0);
    }

    @Test
    void existingSettlementRoadStairIsReusedWithoutReplaceOp() {
        FootpathRouteBuilder.Column stair = new FootpathRouteBuilder.Column(0, 0, 62, 0, 0, true,
                "minecraft:oak_stairs");
        FootpathRouteBuilder.Column next = new FootpathRouteBuilder.Column(1, 0, 62, 0, 0, true,
                "minecraft:gravel");
        FootpathRouteBuilder.Plan plan = FootpathRouteBuilder.plan(List.of(p(0, 63, 0), p(1, 63, 0)),
                (x, z) -> x == 0 ? stair : next);
        assertTrue(plan.valid(), plan.reason());
        assertTrue(plan.operations().stream().noneMatch(op -> op.x() == 0),
                "existing settlement road stair must be reused, not overwritten");
    }

    @Test
    void stepOntoFlatRoadSurfaceGetsStairOperation() {
        FootpathRouteBuilder.Column lower = new FootpathRouteBuilder.Column(0, 0, 61, 0, 0, true,
                "minecraft:dirt_path");
        FootpathRouteBuilder.Column higher = new FootpathRouteBuilder.Column(1, 0, 62, 0, 0, true,
                "minecraft:coarse_dirt");
        FootpathRouteBuilder.Plan plan = FootpathRouteBuilder.plan(List.of(p(0, 62, 0), p(1, 63, 0)),
                (x, z) -> x == 0 ? lower : higher);
        assertTrue(plan.valid(), plan.reason());
        assertTrue(plan.operations().stream().anyMatch(op -> op.x() == 1 && op.y() == 63
                && op.blockState().startsWith("minecraft:oak_stairs[facing=west")), "step up needs a climbable stair");
    }

    @Test
    void unloadedPointBlocksBuildWithoutForceLoading() {
        var unloaded = new FootpathRouteBuilder.Column(0, 0, 0, 0, 0, false, "");
        FootpathRouteBuilder.Plan plan = FootpathRouteBuilder.plan(List.of(p(0, 64, 0), p(1, 64, 0)),
                (x, z) -> x == 1 ? unloaded : new FootpathRouteBuilder.Column(0, 0, 63, 0, 0, true, ""));
        assertFalse(plan.valid());
        assertTrue(plan.reason().contains("unloaded"));
    }
}

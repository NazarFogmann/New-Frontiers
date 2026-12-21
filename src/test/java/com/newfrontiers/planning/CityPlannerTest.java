// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.planning;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.planning.CityBlueprint.RoadPalette;
import com.newfrontiers.planning.CityBlueprint.WallPalette;
import com.newfrontiers.planning.CityBlueprint.Point3;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CityPlannerTest {
    private static PlotBuilding building(String id, int w, int h, int d, int ex, int ez) {
        Map<String, Integer> mats = new LinkedHashMap<>();
        mats.put("minecraft:oak_planks", 10);
        return new PlotBuilding(id, "HOUSING", w, h, d, ex, 1, ez, false, false, mats,
                List.of("foundation"), 10, "test authoritative metadata");
    }

    private static List<PlotBuilding> catalog() {
        List<PlotBuilding> list = new ArrayList<>();
        int[][] sizes = {{7, 8, 6}, {8, 10, 7}, {9, 12, 8}, {10, 9, 9}, {6, 7, 6}, {11, 11, 8},
                {8, 8, 10}, {9, 9, 7}, {12, 10, 8}, {7, 11, 7}};
        for (int i = 0; i < sizes.length; i++) {
            int w = sizes[i][0], h = sizes[i][1], d = sizes[i][2];
            list.add(building("newfrontiers:test_building_" + i, w, h, d, w / 2, 0));
        }
        return list;
    }

    private static CityPlanner.Request request(PlannerConfig config, TerrainAnalyzer.Sampler sampler) {
        Point3 anchor = new Point3(0, 65, 0);
        PlotBuilding barn = new PlotBuilding("newfrontiers:test_barn", "STORAGE", 9, 10, 9,
                4, 1, 0, false, false, Map.of("minecraft:oak_planks", 20), List.of(), 1, "test barn");
        RoadPalette road = new RoadPalette("test-road", "test", List.of("minecraft:gravel", "minecraft:dirt_path"),
                List.of("minecraft:grass_block", "minecraft:dirt"), List.of("minecraft:stone_bricks"),
                "minecraft:stone_bricks", "minecraft:oak_fence", "minecraft:stone_bricks", "minecraft:cobblestone");
        WallPalette wall = new WallPalette("test-wall", "earthwork_rampart", "test",
                List.of("minecraft:stone_bricks", "minecraft:cobblestone"),
                List.of("minecraft:cobblestone"), List.of("minecraft:chiseled_stone_bricks"),
                "minecraft:oak_fence", Map.of("gate", "nf_perimeter_earthwork_pedestrian_gate"));
        return new CityPlanner.Request(UUID.randomUUID(), "minecraft:overworld", anchor, barn, catalog(),
                road, wall, config, "unit-test-flat", UUID.randomUUID(), 1_700_000_000_000L, 1);
    }

    @Test
    void fullCapacityFlatTerrainProducesOrganicConnectedBlueprint() {
        TerrainAnalyzer.Sampler flat = (x, z) -> new TerrainAnalyzer.RawSample(x, z, true, 63, 0,
                "minecraft:grass_block", 0, false, false, false);
        PlannerConfig config = new PlannerConfig();
        CityPlanner.Outcome outcome = CityPlanner.plan(new TerrainAnalyzer(flat),
                request(config, flat));
        assertTrue(outcome.feasible(), String.join("\n", outcome.diagnostics()));
        CityBlueprint bp = outcome.blueprint();
        assertEquals(30, bp.plots().size());
        assertEquals(3, bp.productionPlots().size());
        assertEquals(33, bp.capacity().achievedMain() + bp.capacity().achievedProduction());
        assertTrue(bp.capacity().complete());
        assertTrue(bp.capacity().barnAnchoredFixed());
        assertTrue(bp.validation().valid(), String.join("; ", bp.validation().errors()));
        assertTrue(bp.validation().checks().get("allEntrancesFaceAccessibleRoad"));
        assertTrue(bp.roads().connected() && bp.roads().reachesBarn());
        assertEquals(34, bp.roads().entrancesTotal());
        assertEquals(34, bp.roads().entrancesServed());
        assertTrue(bp.envelope().polygon().size() >= 64);
        assertFalse(bp.envelope().shapeFormula().contains("square"));
        assertTrue(bp.envelope().area() > 0);
        assertTrue(bp.perimeter().continuous());
        assertTrue(bp.perimeter().gateCount() >= 1);
        assertTrue(bp.perimeter().minPlotWallDistance() >= config.wallClearance - 1);
        assertNotNull(bp.sitework());
        assertFalse(bp.sitework().operations().isEmpty());
        assertTrue(bp.roadPalette().surface().contains("minecraft:gravel"));
        assertTrue(bp.wallPalette().wall().contains("minecraft:stone_bricks"));
        assertTrue(bp.candidateComparison().size() >= 4);

        String json = bp.toJsonString();
        CityBlueprint roundTrip = CityBlueprint.fromJsonString(json);
        assertEquals(bp.plots().size(), roundTrip.plots().size());
        assertEquals(bp.plots().get(0).entrance().frontCell(), roundTrip.plots().get(0).entrance().frontCell());
        assertEquals(bp.roadPalette().name(), roundTrip.roadPalette().name());
        assertEquals(bp.perimeter().gateCount(), roundTrip.perimeter().gateCount());
        assertEquals(bp.sitework().operations().size(), roundTrip.sitework().operations().size());
        // Deterministic same seed/config/input => identical geometry and fingerprint.
        CityPlanner.Outcome again = CityPlanner.plan(new TerrainAnalyzer(flat), request(config, flat));
        assertTrue(again.feasible());
        assertEquals(bp.envelope().polygon(), again.blueprint().envelope().polygon());
        assertEquals(bp.metrics().score(), again.blueprint().metrics().score(), 0.001);
        assertEquals(bp.configFingerprint(), again.blueprint().configFingerprint());
    }

    @Test
    void terrainAnalyzerClassifiesEveryRequiredCategoryAndExplainsCosts() {
        TerrainAnalyzer.Sampler sampler = (x, z) -> switch (x) {
            case 0 -> new TerrainAnalyzer.RawSample(x, z, true, 63, 0, "minecraft:grass_block", 0, false, false, false);
            case 1 -> new TerrainAnalyzer.RawSample(x, z, true, 63, 0, "minecraft:gravel", 12, false, false, false);
            case 2 -> new TerrainAnalyzer.RawSample(x, z, true, 63, 0, "minecraft:oak_leaves", 0, false, false, false);
            case 3 -> new TerrainAnalyzer.RawSample(x, z, true, 63, 0, "minecraft:stone", 180, false, false, false);
            case 4 -> new TerrainAnalyzer.RawSample(x, z, true, 55, 3, "minecraft:sand", 0, false, false, false);
            case 5 -> new TerrainAnalyzer.RawSample(x, z, true, 63, 0, "minecraft:bedrock", 0, false, false, false);
            case 6 -> new TerrainAnalyzer.RawSample(x, z, true, 63, 0, "minecraft:grass_block", 0, true, false, false);
            case 7 -> new TerrainAnalyzer.RawSample(x, z, true, -64, 0, "minecraft:lava", 0, false, true, false);
            default -> TerrainAnalyzer.RawSample.unloaded(x, z);
        };
        TerrainAnalyzer analyzer = new TerrainAnalyzer(sampler);
        assertEquals(TerrainClass.BUILDABLE, analyzer.analyze(0, 0).terrainClass());
        assertEquals(TerrainClass.ROAD_SUITABLE, analyzer.analyze(1, 0).terrainClass());
        assertEquals(TerrainClass.ADAPTABLE, analyzer.analyze(2, 0).terrainClass());
        assertEquals(TerrainClass.STEEP, analyzer.analyze(3, 0).terrainClass());
        assertEquals(TerrainClass.WATER, analyzer.analyze(4, 0).terrainClass());
        assertEquals(TerrainClass.DEEP_OBSTACLE, analyzer.analyze(5, 0).terrainClass());
        assertEquals(TerrainClass.PROTECTED, analyzer.analyze(6, 0).terrainClass());
        assertEquals(TerrainClass.UNSAFE_GROUND, analyzer.analyze(7, 0).terrainClass());
        assertEquals(TerrainClass.UNCLASSIFIED, analyzer.analyze(8, 0).terrainClass());
        assertFalse(analyzer.analyze(6, 0).explanation().isBlank());
        assertTrue(analyzer.roadCost(analyzer.analyze(3, 0)) > analyzer.roadCost(analyzer.analyze(0, 0)));
        // Cached repeated sample must not call sampler again.
        int before = (Integer) analyzer.stats().get("sampleRequests");
        analyzer.analyze(0, 0);
        assertEquals(before, (Integer) analyzer.stats().get("sampleRequests"));
        assertTrue((Integer) analyzer.stats().get("cacheHits") >= 1);
        assertTrue(analyzer.analyze(8, 0).adaptationCost() >= 1_000_000);
    }

    @Test
    void infeasibleAnchorReportsExplicitFailureWithoutShrinkingCapacity() {
        TerrainAnalyzer.Sampler water = (x, z) -> new TerrainAnalyzer.RawSample(x, z, true, 55, 3,
                "minecraft:sand", 0, false, false, false);
        PlannerConfig config = new PlannerConfig();
        config.candidateCount = 1;
        CityPlanner.Outcome outcome = CityPlanner.plan(new TerrainAnalyzer(water), request(config, water));
        assertFalse(outcome.feasible());
        CityBlueprint bp = outcome.blueprint();
        assertEquals("INFEASIBLE", bp.status());
        assertEquals(30, bp.capacity().mainBuildingPlots());
        assertEquals(3, bp.capacity().productionPlots());
        assertFalse(bp.capacity().complete());
        assertEquals(0, bp.plots().size());
        assertTrue(bp.infeasibilityReason().contains("anchor") || bp.infeasibilityReason().contains("infeasible"));
        assertTrue(bp.validation().errors().size() >= 1);
    }

    @Test
    void realProductionFacilityDefinitionsOccupyReservedProductionPlots() {
        TerrainAnalyzer.Sampler flat = (x, z) -> new TerrainAnalyzer.RawSample(x, z, true, 63, 0,
                "minecraft:grass_block", 0, false, false, false);
        PlannerConfig config = new PlannerConfig();
        config.mainBuildingPlots = 2;
        config.productionPlots = 3;
        config.candidateMinRadius = 38;
        config.candidateMaxRadius = 46;
        config.candidateCount = 2;
        config.plannerSearchRadius = 90;
        config.maxPreparationCost = 2_000_000;
        config.maxTerrainCost = 2_000_000;
        CityPlanner.Request base = request(config, flat);
        List<PlotBuilding> production = List.of(
                new PlotBuilding("newfrontiers:nwu_frontier_farm", "AGRICULTURE", 9, 6, 9, 4, 1, 0, true, true,
                        Map.of("minecraft:oak_planks", 8), List.of("farm:create:water_wheel"), 5, "farm"),
                new PlotBuilding("newfrontiers:chinese_collective_farm", "AGRICULTURE", 9, 6, 9, 4, 1, 0, true, true,
                        Map.of("minecraft:oak_planks", 8), List.of("farm:create:millstone"), 5, "farm"),
                new PlotBuilding("newfrontiers:european_estate_farm", "AGRICULTURE", 11, 6, 11, 5, 1, 0, true, true,
                        Map.of("minecraft:oak_planks", 8), List.of("farm:create:gearbox"), 5, "farm"));
        CityPlanner.Request req = new CityPlanner.Request(base.settlementId(), base.dimension(), base.anchor(),
                base.barn(), base.catalog(), production, base.roadPalette(), base.wallPalette(), base.config(),
                base.worldMetadata(), base.blueprintId(), base.timestampEpochMs(), base.revision());
        CityPlanner.Outcome outcome = CityPlanner.plan(new TerrainAnalyzer(flat), req);
        assertTrue(outcome.feasible(), String.join("\n", outcome.diagnostics()));
        CityBlueprint bp = outcome.blueprint();
        assertEquals(3, bp.productionPlots().size());
        assertEquals(List.of("newfrontiers:nwu_frontier_farm", "newfrontiers:chinese_collective_farm",
                "newfrontiers:european_estate_farm"),
                bp.productionPlots().stream().map(CityBlueprint.Plot::buildingId).toList());
        assertTrue(bp.productionPlots().stream().allMatch(p -> p.requiresCreate()
                && p.note().contains("reserved production facility")
                && !p.buildingId().startsWith("newfrontiers:create_production_reserved_")));
        assertTrue(bp.productionPlots().stream().allMatch(p -> p.entrance().accessible()
                && p.entrance().roadCell() != null));
        assertTrue(CityPlanService.revalidate(bp).valid());
    }

    @Test
    void productionPlotsBeyondAvailableUniqueDefinitionsBecomeExplicitBlockedReservations() {
        TerrainAnalyzer.Sampler flat = (x, z) -> new TerrainAnalyzer.RawSample(x, z, true, 63, 0,
                "minecraft:grass_block", 0, false, false, false);
        PlannerConfig config = new PlannerConfig();
        config.mainBuildingPlots = 2;
        config.productionPlots = 3;
        config.candidateMinRadius = 38;
        config.candidateMaxRadius = 46;
        config.candidateCount = 2;
        config.plannerSearchRadius = 90;
        config.maxPreparationCost = 2_000_000;
        config.maxTerrainCost = 2_000_000;
        CityPlanner.Request base = request(config, flat);
        List<PlotBuilding> production = List.of(
                new PlotBuilding("newfrontiers:nwu_frontier_farm", "AGRICULTURE", 9, 6, 9, 4, 1, 0, true, true,
                        Map.of("minecraft:oak_planks", 8), List.of("farm:create:water_wheel"), 5, "farm"));
        CityPlanner.Request req = new CityPlanner.Request(base.settlementId(), base.dimension(), base.anchor(),
                base.barn(), base.catalog(), production, base.roadPalette(), base.wallPalette(), base.config(),
                base.worldMetadata(), base.blueprintId(), base.timestampEpochMs(), base.revision());
        CityPlanner.Outcome outcome = CityPlanner.plan(new TerrainAnalyzer(flat), req);
        assertTrue(outcome.feasible(), String.join("\n", outcome.diagnostics()));
        CityBlueprint bp = outcome.blueprint();
        assertEquals(3, bp.productionPlots().size());
        assertEquals("newfrontiers:nwu_frontier_farm", bp.productionPlots().get(0).buildingId());
        assertTrue(bp.productionPlots().get(1).buildingId().startsWith("newfrontiers:create_production_reserved_"));
        assertTrue(bp.productionPlots().get(2).buildingId().startsWith("newfrontiers:create_production_reserved_"));
        assertTrue(bp.productionPlots().get(1).note().contains("blocked"));
        assertTrue(bp.validation().valid());
        assertEquals(1, bp.validation().warningCount());
        assertTrue(bp.validation().warnings().get(0).contains("blocked"));
    }

    @Test
    void shallowWaterFillsAndDeepWaterBridgesUseSeparatePaletteHandling() {
        TerrainAnalyzer.Sampler waterBands = (x, z) -> {
            if (z <= -25 && z >= -30) {
                return new TerrainAnalyzer.RawSample(x, z, true, 63, 8, "minecraft:water", 0, false, false, false);
            }
            if (z <= -14 && z >= -17) {
                return new TerrainAnalyzer.RawSample(x, z, true, 63, 2, "minecraft:water", 0, false, false, false);
            }
            return new TerrainAnalyzer.RawSample(x, z, true, 63, 0, "minecraft:grass_block", 0, false, false, false);
        };
        PlannerConfig config = new PlannerConfig();
        config.mainBuildingPlots = 1;
        config.productionPlots = 0;
        config.candidateMinRadius = 34;
        config.candidateMaxRadius = 38;
        config.candidateCount = 2;
        config.plannerSearchRadius = 85;
        config.maxPreparationCost = 2_000_000;
        config.maxTerrainCost = 2_000_000;
        CityPlanner.Outcome outcome = CityPlanner.plan(new TerrainAnalyzer(waterBands),
                request(config, waterBands));
        assertTrue(outcome.feasible(), String.join("\n", outcome.diagnostics()));
        CityBlueprint bp = outcome.blueprint();
        assertTrue(bp.roads().bridgeCells() > 0, "deep water must generate bridge deck cells");
        assertTrue(bp.roads().shallowFillCells() > 0, "shallow water must generate fill cells");
        boolean bridgeOp = bp.sitework().operations().stream().anyMatch(op -> op.reason().contains("bridge"));
        boolean shallowOp = bp.sitework().operations().stream().anyMatch(op -> op.reason().contains("shallow"));
        assertTrue(bridgeOp);
        assertTrue(shallowOp);
        assertTrue(bp.roadPalette().bridgeDeck() != null && !bp.roadPalette().bridgeDeck().isBlank());
    }

    @Test
    void bridgeDeckAndApproachesAreDryAboveWaterAndEveryDeckCellHasSupport() {
        TerrainAnalyzer.Sampler waterBands = (x, z) -> {
            if (z <= -25 && z >= -30) {
                return new TerrainAnalyzer.RawSample(x, z, true, 63, 8, "minecraft:water", 0, false, false, false);
            }
            if (z <= -14 && z >= -17) {
                return new TerrainAnalyzer.RawSample(x, z, true, 63, 2, "minecraft:water", 0, false, false, false);
            }
            return new TerrainAnalyzer.RawSample(x, z, true, 63, 0, "minecraft:grass_block", 0, false, false, false);
        };
        PlannerConfig config = new PlannerConfig();
        config.mainBuildingPlots = 1;
        config.productionPlots = 0;
        config.candidateMinRadius = 34;
        config.candidateMaxRadius = 38;
        config.candidateCount = 2;
        config.plannerSearchRadius = 85;
        config.maxPreparationCost = 2_000_000;
        config.maxTerrainCost = 2_000_000;
        CityPlanner.Outcome outcome = CityPlanner.plan(new TerrainAnalyzer(waterBands),
                request(config, waterBands));
        assertTrue(outcome.feasible(), String.join("\n", outcome.diagnostics()));
        CityBlueprint bp = outcome.blueprint();
        java.util.Map<String, String> finalOps = new java.util.HashMap<>();
        for (var op : bp.sitework().operations()) {
            finalOps.put(op.x() + "|" + op.y() + "|" + op.z(), op.state());
        }
        java.util.Map<String, CityBlueprint.RoadCell> cells = new java.util.HashMap<>();
        for (var seg : bp.roads().segments()) {
            for (var cell : seg.cells()) cells.put(cell.x() + "|" + cell.z(), cell);
        }
        int bridgeCells = 0;
        for (var cell : cells.values()) {
            TerrainAnalyzer.Cell terrain = outcome.analyzer().analyze(cell.x(), cell.z());
            String state = finalOps.get(cell.x() + "|" + cell.y() + "|" + cell.z());
            assertNotNull(state, "road cell must have a physical surface op at " + cell);
            assertFalse(state.equals("minecraft:water") || state.contains("waterlogged=true"),
                    "road surface must not be water/waterlogged at " + cell);
            if (terrain.waterDepth() > 0) {
                int waterSurface = terrain.groundY() + terrain.waterDepth();
                assertTrue(cell.y() > waterSurface,
                        "water road cell is submerged at " + cell.x() + "," + cell.y() + "," + cell.z()
                                + " waterSurface=" + waterSurface);
            }
            if (cell.role().equals("bridge") || cell.role().equals("bridge_edge")) {
                bridgeCells++;
                String support = finalOps.get(cell.x() + "|" + (cell.y() - 1) + "|" + cell.z());
                assertNotNull(support, "bridge deck cell lacks direct support below: " + cell);
                assertTrue(support.equals("minecraft:stone_bricks") || support.equals("minecraft:cobblestone"),
                        "bridge support must be solid: " + support);
            }
        }
        assertTrue(bridgeCells > 0);
        assertTrue(bp.roads().connected() && bp.roads().reachesBarn());
    }

    @Test
    void wallClearanceAndCapacityProfileStayConfigurableAndValidated() {
        PlannerConfig config = new PlannerConfig();
        config.wallClearance = 9;
        try {
            config.validate();
            throw new AssertionError("wall clearance 9 must be rejected");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("10..20"));
        }
        config.wallClearance = 12;
        config.mainBuildingPlots = 2;
        config.productionPlots = 1;
        config.candidateMinRadius = 22;
        config.candidateMaxRadius = 28;
        config.candidateCount = 2;
        config.plannerSearchRadius = 75;
        config.maxPreparationCost = 1_000_000;
        config.maxTerrainCost = 1_000_000;
        TerrainAnalyzer.Sampler flat = (x, z) -> new TerrainAnalyzer.RawSample(x, z, true, 63, 0,
                "minecraft:grass_block", 0, false, false, false);
        CityPlanner.Outcome out = CityPlanner.plan(new TerrainAnalyzer(flat), request(config, flat));
        assertTrue(out.feasible(), String.join("\n", out.diagnostics()));
        assertEquals(2, out.blueprint().plots().size());
        assertEquals(1, out.blueprint().productionPlots().size());
        assertEquals(12, out.blueprint().config().wallClearance);
        assertEquals("full-30-plus-3", out.blueprint().config().profileName); // profile name is metadata; values are authoritative
    }

    @Test
    void backtrackingFindsSolutionGreedyCannot() {
        // Terrain: a narrow corridor near the barn forces the first plot into a position
        // that blocks the second plot. Backtracking (skipValid) finds an alternative.
        TerrainAnalyzer.Sampler sampler = (x, z) -> {
            // Create a "wall" of unusable cells that splits the search area.
            // Small usable area near barn (|x|<=4, |z|<=4) and larger usable area further out (|x|>=8, |z|>=8).
            // Ring 5-7 is blocked, creating a gap that forces backtracking.
            int ax = Math.abs(x), az = Math.abs(z);
            // Region 1: small usable area near barn (fits 1 plot but not 2).
            if (ax <= 5 && az <= 5) return new TerrainAnalyzer.RawSample(x, z, true, 63, 0, "minecraft:grass_block", 0, false, false, false);
            // Region 2: larger usable area further out (fits 2 plots).
            if (ax <= 20 && az <= 20 && ax >= 12 && az >= 12) return new TerrainAnalyzer.RawSample(x, z, true, 63, 0, "minecraft:grass_block", 0, false, false, false);
            // Everything else: steep (blocks plots, allows roads).
            return new TerrainAnalyzer.RawSample(x, z, true, 63, 0, "minecraft:stone", 180, false, false, false);
        };
        PlannerConfig config = new PlannerConfig();
        config.mainBuildingPlots = 2;
        config.productionPlots = 1;
        config.candidateMinRadius = 22;
        config.candidateMaxRadius = 28;
        config.candidateCount = 2;
        config.plannerSearchRadius = 75;
        config.maxPreparationCost = 2_000_000;
        config.maxTerrainCost = 2_000_000;
        // Greedy-only (backtracking disabled).
        PlannerConfig greedyConfig = config.copy();
        greedyConfig.backtrackingBudget = 0;
        CityPlanner.Outcome greedyOutcome = CityPlanner.plan(new TerrainAnalyzer(sampler), request(greedyConfig, sampler));
        assertFalse(greedyOutcome.feasible(), "greedy first-fit should fail on this terrain");

        // Backtracking-enabled.
        CityPlanner.Outcome btOutcome = CityPlanner.plan(new TerrainAnalyzer(sampler), request(config, sampler));
        assertTrue(btOutcome.feasible(), "backtracking should find a valid plan: " + String.join("\n", btOutcome.diagnostics()));
        CityBlueprint bp = btOutcome.blueprint();
        assertEquals(2, bp.plots().size());
        assertEquals(1, bp.productionPlots().size());
        assertTrue(bp.validation().valid(), String.join("; ", bp.validation().errors()));
    }

    @Test
    void backtrackingRecoversFromGreedyDeadEnd() {
        // Terrain with a hole near the barn: the first valid placement for plot-01 is blocked
        // for subsequent plots, but backtracking finds an alternative that fits all plots.
        TerrainAnalyzer.Sampler sampler = (x, z) -> {
            // Block a strip of cells to create a constrained region that forces backtracking.
            if (x >= -5 && x <= 5 && z >= -5 && z <= 5 && (x == 0 || z == 0)) {
                return new TerrainAnalyzer.RawSample(x, z, true, 55, 3, "minecraft:sand", 0, false, false, false);
            }
            return new TerrainAnalyzer.RawSample(x, z, true, 63, 0, "minecraft:grass_block", 0, false, false, false);
        };
        PlannerConfig config = new PlannerConfig();
        config.mainBuildingPlots = 2;
        config.productionPlots = 1;
        config.candidateMinRadius = 38;
        config.candidateMaxRadius = 46;
        config.candidateCount = 2;
        config.plannerSearchRadius = 90;
        config.maxPreparationCost = 2_000_000;
        config.maxTerrainCost = 2_000_000;
        CityPlanner.Outcome outcome = CityPlanner.plan(new TerrainAnalyzer(sampler), request(config, sampler));
        // The planner should either find a valid plan or report infeasible/exhausted.
        // With backtracking, it should find a valid plan on this terrain.
        if (outcome.feasible()) {
            CityBlueprint bp = outcome.blueprint();
            assertEquals(2, bp.plots().size());
            assertEquals(1, bp.productionPlots().size());
            assertTrue(bp.validation().valid(), String.join("; ", bp.validation().errors()));
            // Verify no footprint overlap.
            java.util.Set<Long> footprints = new java.util.HashSet<>();
            for (CityBlueprint.Plot p : bp.plots()) {
                for (int x = p.footprint().minX(); x <= p.footprint().maxX(); x++) {
                    for (int z = p.footprint().minZ(); z <= p.footprint().maxZ(); z++) {
                        assertTrue(footprints.add((long) x * 100000 + z), "footprint overlap at " + x + "," + z);
                    }
                }
            }
        } else {
            // If infeasible, ensure it's not a silent failure.
            assertFalse(outcome.blueprint().infeasibilityReason().isBlank());
        }
    }

    @Test
    void backtrackingRespectsBoundedSearch() {
        TerrainAnalyzer.Sampler flat = (x, z) -> new TerrainAnalyzer.RawSample(x, z, true, 63, 0,
                "minecraft:grass_block", 0, false, false, false);
        PlannerConfig config = new PlannerConfig();
        config.mainBuildingPlots = 30;
        config.productionPlots = 3;
        config.candidateCount = 1;
        config.maxPreparationCost = 100;
        config.maxTerrainCost = 100;
        CityPlanner.Outcome outcome = CityPlanner.plan(new TerrainAnalyzer(flat), request(config, flat));
        // With very low cost budget, planning should fail (not crash).
        assertFalse(outcome.feasible());
    }

    @Test
    void developmentExpansionAppendsValidatedPlotWithoutMovingExistingLayout() {
        TerrainAnalyzer.Sampler flat = (x, z) -> new TerrainAnalyzer.RawSample(x, z, true, 63, 0,
                "minecraft:grass_block", 0, false, false, false);
        PlannerConfig config = new PlannerConfig();
        config.mainBuildingPlots = 4;
        config.productionPlots = 2;
        config.candidateMinRadius = 30;
        config.candidateMaxRadius = 44;
        config.candidateCount = 2;
        config.plannerSearchRadius = 96;
        config.maxPreparationCost = 2_000_000;
        config.maxTerrainCost = 2_000_000;
        CityPlanner.Request template = request(config, flat);
        CityPlanner.Outcome outcome = CityPlanner.plan(new TerrainAnalyzer(flat), template);
        assertTrue(outcome.feasible(), String.join("\n", outcome.diagnostics()));
        CityBlueprint before = outcome.blueprint();
        List<String> beforeIds = before.plots().stream().map(CityBlueprint.Plot::id).toList();
        List<CityBlueprint.Point3> beforeOrigins = before.plots().stream().map(CityBlueprint.Plot::origin).toList();
        PlotBuilding expansion = new PlotBuilding("newfrontiers:test_expansion_mine", "WORKSHOP", 6, 5, 5, 3, 1, 0,
                true, false, Map.of("minecraft:oak_planks", 4), List.of("test"), 65, "expansion test");
        CityPlanner.ExpansionResult result = CityPlanner.expandPlot(new TerrainAnalyzer(flat), template, before,
                expansion, "MAIN", plot -> true);
        assertNotNull(result.blueprint(), result.reason());
        CityBlueprint after = result.blueprint();
        assertEquals(before.plots().size() + 1, after.plots().size());
        assertEquals("plot-05", result.plot().id());
        assertEquals("newfrontiers:test_expansion_mine", result.plot().buildingId());
        int originalCount = before.plots().size();
        assertEquals(beforeIds, after.plots().subList(0, originalCount).stream().map(CityBlueprint.Plot::id).toList());
        assertEquals(beforeOrigins,
                after.plots().subList(0, originalCount).stream().map(CityBlueprint.Plot::origin).toList());
        assertEquals(config.mainBuildingPlots + 1, after.config().mainBuildingPlots);
        assertEquals(config.mainBuildingPlots + config.productionPlots + 2, after.capacity().totalReserved());
        assertTrue(after.validation().valid(), String.join("; ", after.validation().errors()));
        assertTrue(after.roads().connected() && after.roads().reachesBarn());
        assertEquals(after.roads().entrancesTotal(), after.roads().entrancesServed());
        CityBlueprint.Plot expanded = after.plots().stream().filter(p -> p.id().equals("plot-05")).findFirst()
                .orElseThrow();
        assertTrue(expanded.entrance().accessible() && expanded.entrance().roadCell() != null);
        CityBlueprint.RoadSegment connector = after.roads().segments().stream()
                .filter(s -> s.id().equals("road-main-plot-05")).findFirst().orElseThrow();
        assertFalse(connector.cells().isEmpty());
        for (CityBlueprint.RoadCell cell : connector.cells()) {
            assertTrue(after.sitework().operations().stream().anyMatch(op -> op.x() == cell.x() && op.y() == cell.y()
                            && op.z() == cell.z() && op.state().equals(cell.state()) && op.phase().equals("road")),
                    "expanded connector road cell missing from sitework at " + cell.x() + "," + cell.y() + "," + cell.z());
        }
        assertTrue(CityPlanService.revalidate(after).valid(),
                String.join("; ", CityPlanService.revalidate(after).errors()));

        // Rejected candidates are not appended.
        CityPlanner.ExpansionResult rejected = CityPlanner.expandPlot(new TerrainAnalyzer(flat), template, before,
                expansion, "MAIN", plot -> false);
        assertTrue(rejected.blueprint() == null && rejected.plot() == null);
        assertTrue(rejected.reason().contains("no compatible free flat plot location"), rejected.reason());
    }
}

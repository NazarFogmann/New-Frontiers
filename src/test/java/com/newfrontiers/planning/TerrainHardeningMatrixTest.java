// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.planning;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.newfrontiers.planning.CityBlueprint.RoadPalette;
import com.newfrontiers.planning.CityBlueprint.WallPalette;
import com.newfrontiers.planning.CityBlueprint.Point3;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Deterministic Generation 2.1 terrain-hardening test matrix (12 required scenarios). */
class TerrainHardeningMatrixTest {
    private record TerrainPoint(int height, int waterDepth, String block,
            boolean deepObstacle, boolean protectedArea, int obstructionHeight, boolean loaded) {
        static TerrainPoint land(int h) {
            return new TerrainPoint(h, 0, "minecraft:grass_block", false, false, 0, true);
        }
        static TerrainPoint water(int ground, int depth) {
            return new TerrainPoint(ground, depth, "minecraft:water", false, false, 0, true);
        }
        static TerrainPoint obstacle(int h) {
            return new TerrainPoint(h, 0, "minecraft:bedrock", true, false, 0, true);
        }
        static TerrainPoint protectedLand(int h) {
            return new TerrainPoint(h, 0, "minecraft:stone", false, true, 0, true);
        }
        static TerrainPoint tree(int h, int height) {
            return new TerrainPoint(h, 0, "minecraft:oak_log", false, false, height, true);
        }
    }

    private interface PointModel {
        TerrainPoint at(int x, int z);
    }

    private static TerrainAnalyzer.Sampler sampler(PointModel model) {
        return (x, z) -> {
            TerrainPoint p = model.at(x, z);
            if (p == null || !p.loaded()) return TerrainAnalyzer.RawSample.unloaded(x, z);
            int slope = 0;
            int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            for (int[] d : dirs) {
                TerrainPoint n = model.at(x + d[0], z + d[1]);
                if (n != null && n.loaded()) slope = Math.max(slope, Math.abs(n.height() - p.height()) * 100);
            }
            return new TerrainAnalyzer.RawSample(x, z, true, p.height(), p.waterDepth(), p.block(), slope,
                    p.protectedArea(), false, p.deepObstacle(), p.obstructionHeight());
        };
    }

    private static PlotBuilding building(String id, int w, int h, int d, int ex, boolean requireCreate, String cat) {
        return new PlotBuilding(id, cat, w, h, d, ex, 1, 0, false, requireCreate,
                Map.of("minecraft:oak_planks", 4), List.of("test definition"), 10, "matrix test metadata");
    }

    private static List<PlotBuilding> catalog() {
        List<PlotBuilding> list = new ArrayList<>();
        int[][] sizes = {{7, 8, 6}, {8, 10, 7}, {9, 12, 8}, {10, 9, 9}, {6, 7, 6}, {11, 11, 8},
                {8, 8, 10}, {9, 9, 7}, {12, 10, 8}, {7, 11, 7}};
        for (int i = 0; i < sizes.length; i++) {
            int w = sizes[i][0];
            list.add(building("newfrontiers:matrix_house_" + i, w, sizes[i][1], sizes[i][2], w / 2, false, "HOUSING"));
        }
        return list;
    }

    private static CityPlanner.Request request(Point3 anchor, String scenario, PlannerConfig config,
            List<PlotBuilding> production) {
        PlotBuilding barn = building("newfrontiers:matrix_barn", 9, 10, 9, 4, false, "STORAGE");
        RoadPalette road = new RoadPalette("matrix-road", "test", List.of("minecraft:gravel", "minecraft:dirt_path"),
                List.of("minecraft:grass_block", "minecraft:dirt"), List.of("minecraft:stone_bricks"),
                "minecraft:stone_bricks", "minecraft:oak_fence", "minecraft:stone_bricks", "minecraft:cobblestone");
        WallPalette wall = new WallPalette("matrix-wall", "earthwork_rampart", "test",
                List.of("minecraft:packed_mud"), List.of("minecraft:coarse_dirt", "minecraft:cobblestone"),
                List.of("minecraft:packed_mud"), "minecraft:oak_fence",
                Map.of("gate", "nf_perimeter_earthwork_pedestrian_gate"));
        return new CityPlanner.Request(UUID.randomUUID(), "minecraft:overworld", anchor, barn, catalog(),
                production, road, wall, config, "matrix:" + scenario, UUID.randomUUID(), 1_700_000_000_000L, 1);
    }

    private static PointModel modelFor(String scenario) {
        return switch (scenario) {
            case "01_flat_open" -> (x, z) -> TerrainPoint.land(63);
            case "02_rolling_hills" -> (x, z) -> TerrainPoint.land(63 + (int) Math.round(
                    2.2 * Math.sin(x / 10.0) + 2.2 * Math.cos(z / 12.0)));
            case "03_steep_hills" -> (x, z) -> TerrainPoint.land(63 + (int) Math.round(
                    3.2 * Math.sin(x / 8.0) + 3.2 * Math.cos(z / 9.0)));
            case "04_river_bank_constrained" -> (x, z) -> {
                if (Math.abs(x) <= 19 && Math.abs(z) <= 140) return TerrainPoint.land(63);
                return TerrainPoint.water(48, 8);
            };
            case "05_lakeside" -> (x, z) -> (x > 42 || (x > 25 && z > 30))
                    ? TerrainPoint.water(55, 3) : TerrainPoint.land(63);
            case "06_uneven_mountain_foothills" -> (x, z) -> {
                int h = 63 + Math.max(0, x - 24) + Math.max(0, (-z - 50));
                return TerrainPoint.land(Math.min(92, h));
            };
            case "07_rocky_obstacles" -> (x, z) -> {
                if (Math.abs(x) <= 45 && Math.abs(z) <= 45) return TerrainPoint.land(63);
                if (Math.floorMod(x * 7 + z * 11, 37) == 0) return TerrainPoint.obstacle(64);
                if (Math.floorMod(x * 5 - z * 3, 53) == 0) return TerrainPoint.protectedLand(63);
                return TerrainPoint.land(63);
            };
            case "08_shallow_depressions" -> (x, z) -> {
                if (x >= -6 && x <= 14 && z >= -6 && z <= 14) return TerrainPoint.land(63);
                boolean dip = Math.floorMod(x + z * 2, 29) < 5;
                return TerrainPoint.land(dip ? 62 : 63);
            };
            case "09_deep_holes_ravines" -> (x, z) -> {
                int band = Math.abs(x);
                if ((band >= 44 && band <= 49) || (band >= 70 && band <= 73)) {
                    return TerrainPoint.water(48, 9);
                }
                return TerrainPoint.land(63);
            };
            case "10_irregular_vegetation_trees" -> (x, z) -> {
                boolean tree = Math.floorMod(x * 13 + z * 17, 41) < 5;
                return tree ? TerrainPoint.tree(63, 7) : TerrainPoint.land(63);
            };
            case "11_combined_water_slopes_obstacles" -> (x, z) -> {
                if (Math.abs(x) <= 34 && Math.abs(z) <= 34) return TerrainPoint.land(63);
                if (x > 55 || z < -90) return TerrainPoint.water(52, 4);
                if (Math.floorMod(x * 7 + z * 11, 47) == 0) return TerrainPoint.obstacle(64);
                if (Math.floorMod(x * 3 + z * 5, 29) == 0) return TerrainPoint.tree(63, 5);
                int h = 63 + (int) Math.round(2.0 * Math.sin(x / 11.0) + 1.5 * Math.cos(z / 14.0));
                return TerrainPoint.land(h);
            };
            case "12_insufficient_capacity" -> (x, z) -> {
                if (Math.abs(x) <= 24 && Math.abs(z) <= 24) return TerrainPoint.land(63);
                if (Math.abs(x) <= 34 && Math.abs(z) <= 34) return TerrainPoint.water(58, 2);
                return TerrainPoint.protectedLand(63);
            };
            default -> throw new IllegalArgumentException("unknown scenario " + scenario);
        };
    }

    @Test
    void twelveRequiredTerrainScenariosProduceExplainableDecisionsAndPreserveCapacity() throws Exception {
        List<String> scenarios = List.of("01_flat_open", "02_rolling_hills", "03_steep_hills",
                "04_river_bank_constrained", "05_lakeside", "06_uneven_mountain_foothills",
                "07_rocky_obstacles", "08_shallow_depressions", "09_deep_holes_ravines",
                "10_irregular_vegetation_trees", "11_combined_water_slopes_obstacles",
                "12_insufficient_capacity");
        JsonArray records = new JsonArray();
        for (String scenario : scenarios) {
            Plan result = runScenario(scenario);
            CityBlueprint bp = result.bp;
            CityPlanner.Outcome outcome = result.outcome;
            assertEquals(30, bp.capacity().mainBuildingPlots());
            assertEquals(3, bp.capacity().productionPlots());
            if (outcome.feasible()) {
                assertTrue(bp.validation().valid(), scenario + ": " + bp.validation().errors());
                assertEquals(30, bp.plots().size(), scenario);
                assertEquals(3, bp.productionPlots().size(), scenario);
                assertEquals(34, bp.roads().entrancesServed(), scenario);
                assertTrue(bp.roads().connected() && bp.roads().reachesBarn(), scenario);
                assertTrue(bp.perimeter().continuous(), scenario);
                assertNotNull(bp.sitework(), scenario);
                assertTrue(bp.sitework().operations().size() <= bp.config().maxSiteworkOps, scenario);
                assertTrue(bp.envelope().polygon().size() >= 64, scenario);
            } else {
                assertEquals("INFEASIBLE", bp.status(), scenario);
                assertFalse(bp.capacity().complete(), scenario);
                assertTrue(bp.infeasibilityReason() != null && !bp.infeasibilityReason().isBlank(), scenario);
                assertTrue(bp.plots().isEmpty(), scenario);
            }
            records.add(record(scenario, result));
            if (scenario.equals("01_flat_open")) {
                assertTrue(outcome.feasible(), "flat open terrain must be feasible");
            }
            if (scenario.equals("12_insufficient_capacity")) {
                assertFalse(outcome.feasible(), "tiny island cannot host full 30+3 and must not shrink");
            }
            if (scenario.equals("10_irregular_vegetation_trees") && outcome.feasible()) {
                assertTrue(bp.sitework().operations().stream()
                        .anyMatch(op -> op.reason().contains("clear vegetation/tree obstruction")), scenario);
            }
        }
        JsonObject root = new JsonObject();
        root.addProperty("mission", "Settlement Generation 2.1");
        root.addProperty("kind", "deterministic_synthetic_terrain_hardening_matrix");
        root.add("scenarios", records);
        Path output = Path.of("run", "asset_pipeline", "settlement_generation_2_1", "reports",
                "validation", "terrain_matrix_synthetic.json");
        Files.createDirectories(output.getParent());
        Files.writeString(output, new GsonBuilder().setPrettyPrinting().create().toJson(root), StandardCharsets.UTF_8);
    }

    private record Plan(CityPlanner.Outcome outcome, CityBlueprint bp, PlannerConfig config) {
    }

    private static Plan runScenario(String scenario) {
        PlannerConfig config = new PlannerConfig();
        PointModel model = modelFor(scenario);
        TerrainAnalyzer analyzer = new TerrainAnalyzer(sampler(model));
        CityPlanner.Outcome outcome = CityPlanner.plan(analyzer, request(new Point3(0, 65, 0), scenario, config, List.of()));
        return new Plan(outcome, outcome.blueprint(), config);
    }

    private static JsonObject record(String scenario, Plan plan) {
        CityBlueprint bp = plan.bp;
        JsonObject o = new JsonObject();
        o.addProperty("scenario", scenario);
        o.addProperty("worldId", "synthetic:" + scenario);
        o.addProperty("seed", bp.seed());
        o.addProperty("anchor", bp.anchor().x() + "," + bp.anchor().y() + "," + bp.anchor().z());
        o.addProperty("terrainClassCounts", String.valueOf(bp.terrainSummary() == null ? Map.of()
                : bp.terrainSummary().counts()));
        o.addProperty("elevationRange", bp.terrainSummary() == null ? "" : bp.terrainSummary().minY()
                + ".." + bp.terrainSummary().maxY());
        o.addProperty("usableArea", bp.terrainSummary() == null ? 0 : bp.terrainSummary().counts().entrySet().stream()
                .filter(e -> List.of("BUILDABLE", "ROAD_SUITABLE", "ADAPTABLE", "STEEP").contains(e.getKey()))
                .mapToInt(Map.Entry::getValue).sum());
        o.addProperty("obstacleDistribution", bp.terrainSummary() == null ? "" : String.valueOf(Map.of(
                "DEEP_OBSTACLE", bp.terrainSummary().counts().getOrDefault("DEEP_OBSTACLE", 0),
                "PROTECTED", bp.terrainSummary().counts().getOrDefault("PROTECTED", 0),
                "WATER", bp.terrainSummary().counts().getOrDefault("WATER", 0),
                "UNCLASSIFIED", bp.terrainSummary().counts().getOrDefault("UNCLASSIFIED", 0))));
        o.addProperty("candidateCount", bp.candidateComparison().size());
        o.addProperty("selectedEnvelope", bp.envelope() == null ? "" : bp.envelope().candidateId()
                + " bounds=" + bp.envelope().minX() + "," + bp.envelope().minZ() + ".."
                + bp.envelope().maxX() + "," + bp.envelope().maxZ()
                + " area=" + bp.envelope().area() + " vertices=" + bp.envelope().polygon().size()
                + " formula=" + bp.envelope().shapeFormula());
        o.addProperty("plannedBuildingCount", bp.capacity().achievedMain());
        o.addProperty("plannedProductionCount", bp.capacity().achievedProduction());
        o.addProperty("roadFeasible", bp.roads() != null && bp.roads().connected() && bp.roads().reachesBarn());
        o.addProperty("perimeterFeasible", bp.perimeter() != null && bp.perimeter().continuous());
        o.addProperty("siteworkOperations", bp.sitework() == null ? 0 : bp.sitework().operations().size());
        o.addProperty("estimatedMaterialRequirements", bp.sitework() == null ? 0
                : bp.sitework().materialRequirements().values().stream().mapToInt(Integer::intValue).sum());
        o.addProperty("finalDecision", plan.outcome.feasible() ? "FEASIBLE_FULL_CAPACITY" : "INFEASIBLE_EXPLICIT");
        o.addProperty("explanation", plan.outcome.feasible()
                ? (bp.diagnostics() == null ? "" : String.join(" | ", bp.diagnostics()))
                : bp.infeasibilityReason());
        o.addProperty("validation", bp.validation() == null ? false : bp.validation().valid());
        return o;
    }
}

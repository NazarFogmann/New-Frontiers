// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.planning;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.planning.CityBlueprint.Point3;
import com.newfrontiers.planning.CityBlueprint.RoadPalette;
import com.newfrontiers.planning.CityBlueprint.WallPalette;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CityBlueprintArchiveTest {
    private static CityBlueprint plan(PlannerConfig cfg, UUID settlementId, long seed) {
        cfg.seed = seed;
        cfg.candidateMaxRadius = 28;
        cfg.candidateMinRadius = 22;
        cfg.candidateCount = 2;
        cfg.plannerSearchRadius = 75;
        cfg.mainBuildingPlots = 2;
        cfg.productionPlots = 1;
        cfg.maxPreparationCost = 1_000_000;
        cfg.maxTerrainCost = 1_000_000;
        PlotBuilding barn = new PlotBuilding("newfrontiers:barn", "STORAGE", 9, 10, 9, 4, 1, 0,
                false, false, Map.of("minecraft:oak_planks", 2), List.of(), 1, "barn");
        List<PlotBuilding> catalog = List.of(
                new PlotBuilding("newfrontiers:house_a", "HOUSING", 7, 8, 6, 3, 1, 0, false, false,
                        Map.of("minecraft:oak_planks", 2), List.of("door"), 2, "cat"),
                new PlotBuilding("newfrontiers:house_b", "HOUSING", 8, 9, 7, 4, 1, 0, false, false,
                        Map.of("minecraft:oak_planks", 2), List.of("door"), 3, "cat"));
        RoadPalette road = new RoadPalette("road", "test", List.of("minecraft:gravel"),
                List.of("minecraft:grass_block"), List.of("minecraft:stone_bricks"),
                "minecraft:stone_bricks", "minecraft:oak_fence", "minecraft:stone_bricks", "minecraft:cobblestone");
        WallPalette wall = new WallPalette("wall", "earthwork_rampart", "test",
                List.of("minecraft:stone_bricks"), List.of("minecraft:cobblestone"),
                List.of("minecraft:chiseled_stone_bricks"), "minecraft:oak_fence",
                Map.of("gate", "nf_perimeter_earthwork_pedestrian_gate"));
        TerrainAnalyzer.Sampler flat = (x, z) -> new TerrainAnalyzer.RawSample(x, z, true, 63, 0,
                "minecraft:grass_block", 0, false, false, false);
        CityPlanner.Outcome out = CityPlanner.plan(new TerrainAnalyzer(flat),
                new CityPlanner.Request(settlementId, "minecraft:overworld", new Point3(0, 65, 0), barn,
                        catalog, road, wall, cfg, "archive-test", UUID.randomUUID(), 1_700_000_000_000L, 1));
        assertTrue(out.feasible(), String.join("\n", out.diagnostics()));
        return out.blueprint();
    }

    @Test
    void immutableRevisionsDiffLifecycleAndJsonRoundTrip() {
        UUID sid = UUID.randomUUID();
        CityBlueprint first = plan(new PlannerConfig(), sid, 111);
        CityBlueprintArchive archive = CityBlueprintArchive.empty(sid).addRevision(first, "first");
        assertEquals(1, archive.currentRevision());
        assertEquals(first.blueprintId(), archive.currentBlueprint().blueprintId());
        assertEquals(first.envelope(), archive.currentBlueprint().envelope());
        assertTrue(CityPlanService.revalidate(archive.currentBlueprint()).valid());
        assertTrue(archive.currentBlueprint().toJsonString().length() > 1000);

        CityBlueprint second = plan(new PlannerConfig(), sid, 222);
        CityBlueprintArchive revised = archive.addRevision(second, "seed change");
        assertEquals(2, revised.currentRevision());
        assertEquals(2, revised.revisions().size());
        assertFalse(revised.revisions().get(1).diffFromPrevious().isEmpty());
        assertEquals(1, archive.revisions().size()); // prior archive object immutable
        assertEquals(first.envelope(), archive.currentBlueprint().envelope());

        CityBlueprintArchive prepared = revised.reconciled(
                CityBlueprintArchive.Stage.PREPARED, true, true, "", null);
        assertEquals(CityBlueprintArchive.Stage.PREPARED, prepared.stage());
        assertTrue(prepared.preparationComplete());
        assertTrue(prepared.preparationAppliedOnce());
        assertEquals(1, prepared.reconciliationCount());
        CityBlueprintArchive moved = prepared.withLifecycle(
                CityBlueprintArchive.Stage.FAILED, "proj-1", false, false, "blocked", null);
        assertEquals(CityBlueprintArchive.Stage.FAILED, moved.stage());
        assertEquals("proj-1", moved.prepProjectId());
        assertEquals(2, moved.currentRevision()); // lifecycle never mutates immutable blueprint revisions

        CityBlueprintArchive restored = CityBlueprintArchive.fromJson(moved.toJsonString());
        assertEquals(moved.currentRevision(), restored.currentRevision());
        assertEquals(moved.stage(), restored.stage());
        assertEquals(moved.prepProjectId(), restored.prepProjectId());
        assertEquals(moved.revisions().size(), restored.revisions().size());
        assertEquals(moved.currentBlueprint().plots().size(), restored.currentBlueprint().plots().size());
        assertNotNull(restored.currentBlueprint().envelope());
        assertNotNull(restored.currentBlueprint().perimeter());
        assertNotNull(restored.currentBlueprint().sitework());
    }

    @Test
    void developmentExpansionArchiveTrimsByBoundButKeepsNewestRevision() {
        UUID sid = UUID.randomUUID();
        CityBlueprint bp = plan(new PlannerConfig(), sid, 444);
        CityBlueprintArchive one = CityBlueprintArchive.empty(sid).addRevision(bp, "one");
        CityBlueprintArchive archive = one;
        for (int i = 2; i <= 6; i++) archive = archive.addRevision(bp, "rev" + i);
        assertEquals(6, archive.revisions().size());
        assertEquals(6, archive.currentRevision());
        int oneRevisionJson = one.toJsonString().length();
        CityBlueprintArchive fitted = CityPlanService.fitArchiveWithin(archive, oneRevisionJson + 500);
        assertTrue(fitted.revisions().size() < 6 && fitted.revisions().size() >= 1);
        assertTrue(fitted.toJsonString().length() <= oneRevisionJson + 500);
        assertEquals(6, fitted.currentRevision());
        assertEquals(archive.currentBlueprint().blueprintId(), fitted.currentBlueprint().blueprintId());
        assertEquals(CityBlueprintArchive.Stage.PLANNED, fitted.stage());
        CityBlueprintArchive latestOnly = archive.keepLatestRevisions(1);
        assertEquals(1, latestOnly.revisions().size());
        assertEquals(6, latestOnly.currentRevision());
        assertEquals(archive.currentBlueprint().revision(), latestOnly.currentBlueprint().revision());
    }

    @Test
    void revalidationDetectsTamperedCapacityAndEntranceConstraints() {
        UUID sid = UUID.randomUUID();
        CityBlueprint bp = plan(new PlannerConfig(), sid, 333);
        CityBlueprint.Validation ok = CityPlanService.revalidate(bp);
        assertTrue(ok.valid());
        // Tamper plot entrance road accessibility.
        CityBlueprint.Plot p = bp.plots().get(0);
        CityBlueprint.Plot tamperedPlot = new CityBlueprint.Plot(p.id(), p.kind(), p.buildingId(), p.category(),
                p.origin(), p.rotation(), p.footprint(), p.sizeX(), p.sizeY(), p.sizeZ(),
                new CityBlueprint.Entrance(p.entrance().worldOffset(), p.entrance().frontCell(), p.entrance().facing(),
                        p.entrance().roadCell(), p.entrance().roadSegmentId(), false),
                p.frontage(), p.terrainTargetY(), p.clearances(), p.dependencies(), p.materials(),
                p.requiresCreate(), p.estimatedPadCost(), p.note());
        List<CityBlueprint.Plot> plots = new java.util.ArrayList<>(bp.plots());
        plots.set(0, tamperedPlot);
        CityBlueprint bad = new CityBlueprint(bp.blueprintId(), bp.settlementId(), bp.dimension(), bp.planningVersion(),
                bp.schemaVersion(), bp.revision(), bp.createdAtEpochMs(), bp.seed(), bp.configFingerprint(), bp.config(),
                bp.status(), bp.infeasibilityReason(), bp.worldMetadata(), bp.anchor(), bp.capacity(), bp.terrainSummary(),
                bp.envelope(), bp.barn(), plots, bp.productionPlots(), bp.roadPalette(), bp.roads(), bp.wallPalette(),
                bp.perimeter(), bp.sitework(), bp.validation(), bp.metrics(), bp.candidateComparison(),
                bp.diagnostics(), bp.dependencies());
        CityBlueprint.Validation invalid = CityPlanService.revalidate(bad);
        assertFalse(invalid.valid());
        assertTrue(invalid.errors().stream().anyMatch(e -> e.contains("entrance")));
    }
}

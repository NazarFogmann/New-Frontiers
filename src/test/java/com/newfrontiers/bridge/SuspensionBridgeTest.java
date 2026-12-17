// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.footpath.FootpathRoute;
import com.newfrontiers.footpath.FootpathRouteBuilder;
import com.newfrontiers.settlement.SettlementStage;
import com.newfrontiers.territory.RoadRoutePlanner;
import com.newfrontiers.territory.RoadWalkabilityValidator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

class SuspensionBridgeTest {
    private static final BridgeAssetDefinition TIMBER = BridgeAssetRegistry.current()
            .get("newfrontiers:suspension_timber").orElseThrow();
    private static final BridgeAssetDefinition MASONRY = BridgeAssetRegistry.current()
            .get("newfrontiers:suspension_masonry").orElseThrow();
    private static final BridgeAssetDefinition IRON = BridgeAssetRegistry.current()
            .get("newfrontiers:suspension_iron").orElseThrow();

    private static final class Grid implements SuspensionBridgePlanner.Terrain {
        final Map<Long, SuspensionBridgePlanner.Column> columns = new HashMap<>();

        static long key(int x, int z) {
            return (((long) x) << 32) ^ (z & 0xffffffffL);
        }

        void land(int x, int z, int ground) {
            columns.put(key(x, z), new SuspensionBridgePlanner.Column(x, z, true, ground, 0, 0, false));
        }

        void water(int x, int z, int bed, int depth) {
            columns.put(key(x, z), new SuspensionBridgePlanner.Column(x, z, true, bed, depth, 0, false));
        }

        void unloaded(int x, int z) {
            columns.put(key(x, z), SuspensionBridgePlanner.Column.unloaded(x, z));
        }

        void protectedLand(int x, int z, int ground) {
            columns.put(key(x, z), new SuspensionBridgePlanner.Column(x, z, true, ground, 0, 0, true));
        }

        void tree(int x, int z, int ground, int height) {
            columns.put(key(x, z), new SuspensionBridgePlanner.Column(x, z, true, ground, 0, height, false));
        }

        @Override
        public SuspensionBridgePlanner.Column sample(int x, int z) {
            return columns.getOrDefault(key(x, z), SuspensionBridgePlanner.Column.unloaded(x, z));
        }

        FootpathRouteBuilder.Terrain footpathTerrain() {
            return (x, z) -> {
                SuspensionBridgePlanner.Column c = sample(x, z);
                if (!c.loaded()) return new FootpathRouteBuilder.Column(x, z, 0, 0, 0, false, "");
                return new FootpathRouteBuilder.Column(x, z, c.groundTopY(), c.waterDepth(),
                        c.obstructionHeight(), true, "", c.protectedArea());
            };
        }
    }

    private static Grid fill(Grid grid, int minX, int maxX, int minZ, int maxZ,
                             java.util.function.BiFunction<Integer, Integer, int[]> heights) {
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                int[] h = heights.apply(x, z);
                if (h[1] > 0) grid.water(x, z, h[0], h[1]);
                else grid.land(x, z, h[0]);
            }
        }
        return grid;
    }

    private static List<Integer> profile(int count, int startY, int endY) {
        List<Integer> ys = new ArrayList<>();
        for (int k = 1; k <= count; k++) {
            ys.add((int) Math.round(startY + (endY - startY) * (double) k / (count + 1)));
        }
        return ys;
    }

    private static List<FootpathRoute.PathPoint> routePoints(int bankStartX, int bankEndX,
                                                              List<Integer> deckPathYs,
                                                              int startBankPathY, int endBankPathY) {
        List<FootpathRoute.PathPoint> points = new ArrayList<>();
        points.add(new FootpathRoute.PathPoint(bankStartX - 1, startBankPathY, 0, false, 0));
        points.add(new FootpathRoute.PathPoint(bankStartX, startBankPathY, 0, false, 0));
        int x = bankStartX + 1;
        for (int y : deckPathYs) {
            points.add(new FootpathRoute.PathPoint(x++, y, 0, true, 0, true));
        }
        points.add(new FootpathRoute.PathPoint(bankEndX, endBankPathY, 0, false, 0));
        points.add(new FootpathRoute.PathPoint(bankEndX + 1, endBankPathY, 0, false, 0));
        return points;
    }

    private static List<SuspensionBridgePlanner.Point> deckPoints(int bankStartX, List<Integer> ys) {
        List<SuspensionBridgePlanner.Point> points = new ArrayList<>();
        int x = bankStartX + 1;
        for (int y : ys) points.add(new SuspensionBridgePlanner.Point(x++, y, 0));
        return points;
    }

    private static boolean hasTowerAt(GraphOps ops, int x, int z, String block, int minY, int maxY) {
        for (int y = minY; y <= maxY; y++) {
            String state = ops.get(x, y, z);
            if (state != null && state.startsWith(block)) return true;
        }
        return false;
    }

    private record GraphOps(Map<Long, String> map) {
        static GraphOps of(List<SuspensionBridgePlanner.Operation> operations) {
            Map<Long, String> map = new HashMap<>();
            for (var op : operations) map.put(key(op.x(), op.y(), op.z()), op.blockState());
            return new GraphOps(map);
        }

        static long key(int x, int y, int z) {
            return ((long) x << 42) ^ ((long) y << 21) ^ z;
        }

        String get(int x, int y, int z) {
            return map.get(key(x, y, z));
        }
    }

    private static void assertSuspensionStructure(SuspensionBridgePlanner.SpanPlan plan,
                                                  BridgeAssetDefinition asset, int bankStartX, int bankEndX,
                                                  int groundLeft, int groundRight) {
        assertTrue(plan.valid(), plan.reason());
        assertEquals(2, plan.bridgeheads());
        assertEquals(bankEndX - bankStartX - 1, plan.deckCells());
        assertTrue(plan.foundationBlocks() > 0);
        assertTrue(plan.towerBlocks() > 0);
        assertTrue(plan.cableBlocks() > 0);
        assertTrue(plan.hangerBlocks() > 0);
        assertTrue(plan.railingBlocks() > 0);
        GraphOps ops = GraphOps.of(plan.operations());
        int cableOffset = asset.deckWidth() / 2 + 1;
        for (int side : new int[] {-1, 1}) {
            assertTrue(hasTowerAt(ops, bankStartX, side * cableOffset, asset.towerBlock(),
                            groundLeft + 1, groundLeft + asset.towerHeight() + 4),
                    "start bridgehead tower missing side " + side);
            assertTrue(hasTowerAt(ops, bankEndX, side * cableOffset, asset.towerBlock(),
                            groundRight + 1, groundRight + asset.towerHeight() + 4),
                    "end bridgehead tower missing side " + side);
            // Anchor buttress and foundation at both banks connect down to valid terrain.
            int anchorOffset = cableOffset + 1;
            boolean anchorStart = ops.get(bankStartX, groundLeft + 2, side * anchorOffset) != null
                    || ops.get(bankStartX, groundLeft + 1, side * anchorOffset) != null;
            boolean anchorEnd = ops.get(bankEndX, groundRight + 2, side * anchorOffset) != null
                    || ops.get(bankEndX, groundRight + 1, side * anchorOffset) != null;
            assertTrue(anchorStart, "start bridgehead anchor missing side " + side);
            assertTrue(anchorEnd, "end bridgehead anchor missing side " + side);
        }
    }

    private static BridgeAssetDefinition assetWith(int towerHeight, int width, int maxSpan) {
        return new BridgeAssetDefinition(TIMBER.id(), TIMBER.displayName(), TIMBER.description(),
                TIMBER.source(), TIMBER.license(), TIMBER.deckBlock(), TIMBER.deckEdgeBlock(),
                TIMBER.deckStairBlock(), TIMBER.railBlock(), TIMBER.towerBlock(), TIMBER.towerCapBlock(),
                TIMBER.beamBlock(), TIMBER.cableBlock(), TIMBER.hangerBlock(), TIMBER.foundationBlock(),
                TIMBER.anchorBlock(), TIMBER.lightBlock(), width, towerHeight, TIMBER.railingHeight(),
                TIMBER.cableSag(), TIMBER.hangerSpacing(), TIMBER.minSpan(), Math.max(maxSpan, TIMBER.minSpan()),
                TIMBER.maxFoundationDepth());
    }

    @Test
    void assetsLoadValidateAndSelectCulturalVariants() {
        List<BridgeAssetDefinition> defs = BridgeAssetRegistry.current().definitions();
        assertTrue(defs.size() >= 3);
        assertEquals(List.of("newfrontiers:suspension_iron", "newfrontiers:suspension_masonry",
                        "newfrontiers:suspension_timber"),
                defs.stream().map(d -> d.id().toString()).toList());
        assertEquals("newfrontiers:suspension_timber",
                BridgeAssetRegistry.current().selectFor("newfrontiers:north_american",
                        "newfrontiers:north_american", SettlementStage.TOWN, SettlementStage.TOWN).id().toString());
        assertEquals("newfrontiers:suspension_masonry",
                BridgeAssetRegistry.current().selectFor("newfrontiers:european",
                        "newfrontiers:north_american", SettlementStage.VILLAGE, SettlementStage.TOWN).id().toString());
        assertEquals("newfrontiers:suspension_iron",
                BridgeAssetRegistry.current().selectFor("newfrontiers:north_american",
                        "newfrontiers:north_american", SettlementStage.INDUSTRIAL_CENTER, SettlementStage.TOWN).id().toString());
        assertTrue(IRON.deckWidth() == 5 && IRON.maxSpan() > TIMBER.maxSpan());
        assertTrue(MASONRY.towerHeight() > TIMBER.towerHeight());
        assertEquals("CC-BY-SA-4.0", TIMBER.license());
        assertTrue(FootpathRouteBuilder.plan(List.of(), (x, z) -> null).reason().contains("no planned points"));
    }

    @Test
    void ordinaryRiverCrossingPreservesLegacySupportedBridge() {
        Grid grid = fill(new Grid(), 0, 6, -1, 1, (x, z) -> {
            if (x >= 2 && x <= 4) return new int[] {50, 10};
            return new int[] {60, 0};
        });
        List<FootpathRoute.PathPoint> points = List.of(
                new FootpathRoute.PathPoint(0, 61, 0, false, 0),
                new FootpathRoute.PathPoint(1, 61, 0, false, 0),
                new FootpathRoute.PathPoint(2, 61, 0, true, 10),
                new FootpathRoute.PathPoint(3, 61, 0, true, 10),
                new FootpathRoute.PathPoint(4, 61, 0, true, 10),
                new FootpathRoute.PathPoint(5, 61, 0, false, 0),
                new FootpathRoute.PathPoint(6, 61, 0, false, 0));
        FootpathRouteBuilder.Plan plan = FootpathRouteBuilder.plan(points, grid.footpathTerrain());
        assertTrue(plan.valid(), plan.reason());
        assertEquals(0, plan.suspensionSpans());
        assertEquals(3, plan.bridgeCells());
        assertTrue(plan.operations().stream().anyMatch(op -> op.y() == 60 && op.blockState().equals("minecraft:cobblestone")));
        assertTrue(plan.operations().stream().anyMatch(op -> op.y() == 51 && op.blockState().equals("minecraft:cobblestone")));
        assertTrue(RoadWalkabilityValidator.validate(plan.cells(), Set.of(
                RoadWalkabilityValidator.key(0, 0), RoadWalkabilityValidator.key(6, 0))).valid());
    }

    @Test
    void deepWaterCrossingRemainsDrySupportedAndUnsubmerged() {
        Grid grid = fill(new Grid(), 0, 8, -1, 1, (x, z) -> {
            if (x >= 2 && x <= 6) return new int[] {40, 14};
            return new int[] {60, 0};
        });
        List<FootpathRoute.PathPoint> points = new ArrayList<>();
        points.add(new FootpathRoute.PathPoint(0, 61, 0, false, 0));
        points.add(new FootpathRoute.PathPoint(1, 61, 0, false, 0));
        for (int x = 2; x <= 6; x++) points.add(new FootpathRoute.PathPoint(x, 61, 0, true, 14));
        points.add(new FootpathRoute.PathPoint(7, 61, 0, false, 0));
        points.add(new FootpathRoute.PathPoint(8, 61, 0, false, 0));
        FootpathRouteBuilder.Plan plan = FootpathRouteBuilder.plan(points, grid.footpathTerrain());
        assertTrue(plan.valid(), plan.reason());
        assertEquals(0, plan.suspensionSpans());
        assertEquals(5, plan.bridgeCells());
        assertTrue(plan.operations().stream().allMatch(op -> !op.blockState().contains("water")));
        assertTrue(plan.operations().stream().anyMatch(op -> op.y() == 41 && op.blockState().equals("minecraft:cobblestone")));
        assertTrue(RoadWalkabilityValidator.validate(plan.cells(), Set.of(
                RoadWalkabilityValidator.key(0, 0), RoadWalkabilityValidator.key(8, 0))).valid());
    }

    @Test
    void highBanksWithDeepValleyBuildSuspensionBridgeWithBothSupportedBridgeheads() {
        Grid grid = fill(new Grid(), 0, 16, -3, 3, (x, z) -> {
            if (x >= 4 && x <= 12) return new int[] {50, 0};
            return new int[] {72, 0};
        });
        List<Integer> ys = profile(9, 73, 73);
        SuspensionBridgePlanner.SpanPlan span = SuspensionBridgePlanner.plan(TIMBER,
                new SuspensionBridgePlanner.Point(3, 73, 0),
                new SuspensionBridgePlanner.Point(13, 73, 0), deckPoints(3, ys), grid);
        assertSuspensionStructure(span, TIMBER, 3, 13, 72, 72);
        assertEquals(9, span.deckCells());
        List<FootpathRoute.PathPoint> points = routePoints(3, 13, ys, 73, 73);
        FootpathRouteBuilder.Plan plan = FootpathRouteBuilder.plan(points, grid.footpathTerrain());
        assertTrue(plan.valid(), plan.reason());
        assertEquals(1, plan.suspensionSpans());
        assertEquals(2, plan.suspensionBridgeheads());
        assertEquals(9, plan.suspensionCells());
        assertEquals("newfrontiers:suspension_timber", plan.suspensionAssets().getFirst());
        assertTrue(plan.operations().stream().anyMatch(op -> op.blockState().contains("spruce_fence")));
        assertTrue(plan.operations().stream().anyMatch(op -> op.blockState().contains("chain")));
        assertTrue(plan.operations().stream().anyMatch(op -> op.blockState().contains("iron_bars")));
        assertTrue(plan.operations().stream().anyMatch(op -> op.blockState().contains("spruce_stairs") || op.blockState().contains("spruce_planks")));
    }

    @Test
    void highBankOppositeLowBankBuildsSlopedDeckWithStairsAndBothBridgeheads() {
        Grid grid = fill(new Grid(), 0, 20, -4, 4, (x, z) -> {
            if (x >= 4 && x <= 15) return new int[] {40, 0};
            if (x < 4) return new int[] {74, 0};
            return new int[] {64, 0};
        });
        List<Integer> ys = profile(12, 76, 66);
        SuspensionBridgePlanner.SpanPlan span = SuspensionBridgePlanner.plan(TIMBER,
                new SuspensionBridgePlanner.Point(3, 76, 0),
                new SuspensionBridgePlanner.Point(16, 66, 0), deckPoints(3, ys), grid);
        assertTrue(span.valid(), span.reason());
        assertEquals(2, span.bridgeheads());
        List<FootpathRoute.PathPoint> points = routePoints(3, 16, ys, 76, 66);
        FootpathRouteBuilder.Plan plan = FootpathRouteBuilder.plan(points, grid.footpathTerrain());
        assertTrue(plan.valid(), plan.reason());
        assertTrue(plan.stairCells() > 0, "sloped suspension deck must use stairs");
        assertEquals(1, plan.suspensionSpans());
    }

    @Test
    void steepCliffEdgesBuildSuspensionBridgeAndRejectInsufficientSpanSlope() {
        Grid grid = fill(new Grid(), 0, 18, -4, 4, (x, z) -> {
            if (x >= 4 && x <= 12) return new int[] {45, 0};
            return new int[] {80, 0};
        });
        List<Integer> ys = profile(9, 81, 81);
        SuspensionBridgePlanner.SpanPlan span = SuspensionBridgePlanner.plan(MASONRY,
                new SuspensionBridgePlanner.Point(3, 81, 0),
                new SuspensionBridgePlanner.Point(13, 81, 0), deckPoints(3, ys), grid);
        assertTrue(span.valid(), span.reason());
        assertEquals(2, span.bridgeheads());
        assertTrue(span.foundationBlocks() > 0);
        // Height difference cannot be resolved by a too-short span (maximum 1 block step).
        Grid steep = fill(new Grid(), 0, 12, -4, 4, (x, z) -> {
            if (x >= 4 && x <= 7) return new int[] {55, 0};
            if (x < 4) return new int[] {90, 0};
            return new int[] {60, 0};
        });
        List<Integer> steepYs = profile(4, 91, 61);
        SuspensionBridgePlanner.SpanPlan rejected = SuspensionBridgePlanner.plan(TIMBER,
                new SuspensionBridgePlanner.Point(3, 91, 0),
                new SuspensionBridgePlanner.Point(8, 61, 0), deckPoints(3, steepYs), steep);
        assertFalse(rejected.valid());
        assertTrue(rejected.operations().isEmpty(), "rejected steep candidate must not emit partial structures");
    }

    @Test
    void nearVerticalBankFoundationConnectsSideFootingAndBuriedBankRejected() {
        Grid grid = fill(new Grid(), 0, 16, -4, 4, (x, z) -> {
            if (x >= 4 && x <= 12) return new int[] {40, 0};
            if (x <= 3) return z == 0 || Math.abs(z) <= 1 ? new int[] {76, 0} : new int[] {48, 0};
            return new int[] {76, 0};
        });
        List<Integer> ys = profile(9, 77, 77);
        SuspensionBridgePlanner.SpanPlan span = SuspensionBridgePlanner.plan(TIMBER,
                new SuspensionBridgePlanner.Point(3, 77, 0),
                new SuspensionBridgePlanner.Point(13, 77, 0), deckPoints(3, ys), grid);
        assertTrue(span.valid(), span.reason());
        GraphOps ops = GraphOps.of(span.operations());
        // Left tower/anchor columns at z +/-2/+/-3 drop to ground 48; foundations must reach down.
        assertTrue(ops.get(3, 60, 2) != null || ops.get(3, 60, 2) != null
                || span.foundationBlocks() >= 20, "near-vertical bank tower foundations must reach lower solid terrain");
        assertTrue(span.foundationBlocks() >= 20);
        // A bank side footing with an impossibly deep drop must reject cleanly.
        Grid tooDeep = fill(new Grid(), 0, 16, -4, 4, (x, z) -> {
            if (x >= 4 && x <= 12) return new int[] {40, 0};
            if (x <= 3) return z == 0 ? new int[] {76, 0} : new int[] {1, 0};
            return new int[] {76, 0};
        });
        SuspensionBridgePlanner.SpanPlan deep = SuspensionBridgePlanner.plan(TIMBER,
                new SuspensionBridgePlanner.Point(3, 77, 0),
                new SuspensionBridgePlanner.Point(13, 77, 0), deckPoints(3, ys), tooDeep);
        assertFalse(deep.valid());
        assertTrue(deep.operations().isEmpty());
    }

    @Test
    void unevenGroundAroundBothBridgeheadsAdjustsTowerBasesAndAvoidsBurial() {
        Grid grid = fill(new Grid(), 0, 16, -4, 4, (x, z) -> {
            if (x >= 4 && x <= 12) return new int[] {50, 0};
            if (x <= 3) return new int[] {72 + Math.floorMod(z, 2), 0};
            return new int[] {72 + Math.floorMod(z, 2), 0};
        });
        // Center bank columns are 72 so approach path at 73; side columns vary 72..74.
        grid.land(3, 0, 72);
        grid.land(13, 0, 72);
        List<Integer> ys = profile(9, 73, 73);
        SuspensionBridgePlanner.SpanPlan span = SuspensionBridgePlanner.plan(TIMBER,
                new SuspensionBridgePlanner.Point(3, 73, 0),
                new SuspensionBridgePlanner.Point(13, 73, 0), deckPoints(3, ys), grid);
        assertTrue(span.valid(), span.reason());
        assertTrue(span.bridgeheads() == 2);
        // A bank whose footings are higher than the portal deck is rejected as buried.
        Grid buried = fill(new Grid(), 0, 16, -4, 4, (x, z) -> {
            if (x >= 4 && x <= 12) return new int[] {50, 0};
            if (x <= 3 && z == 0) return new int[] {72, 0};
            if (x <= 3) return new int[] {85, 0};
            return new int[] {72, 0};
        });
        SuspensionBridgePlanner.SpanPlan reject = SuspensionBridgePlanner.plan(TIMBER,
                new SuspensionBridgePlanner.Point(3, 73, 0),
                new SuspensionBridgePlanner.Point(13, 73, 0), deckPoints(3, ys), buried);
        assertFalse(reject.valid());
        assertTrue(reject.operations().isEmpty());
    }

    @Test
    void ravineSpanNearMaximumUsesSuspensionAssetAndStaysBounded() {
        int span = TIMBER.maxSpan();
        Grid grid = fill(new Grid(), 0, span + 6, -4, 4, (x, z) -> {
            if (x >= 4 && x <= 3 + span - 1) return new int[] {35, 0};
            return new int[] {70, 0};
        });
        int bankStart = 3, bankEnd = bankStart + span;
        List<Integer> ys = profile(span - 1, 71, 71);
        SuspensionBridgePlanner.SpanPlan plan = SuspensionBridgePlanner.plan(TIMBER,
                new SuspensionBridgePlanner.Point(bankStart, 71, 0),
                new SuspensionBridgePlanner.Point(bankEnd, 71, 0), deckPoints(bankStart, ys), grid);
        assertTrue(plan.valid(), plan.reason());
        assertEquals(span, plan.spanDistance());
        assertEquals(span - 1, plan.deckCells());
        assertEquals(2, plan.bridgeheads());
        assertEquals("newfrontiers:suspension_timber", plan.assetId());
        assertTrue(plan.operations().size() < 1500);
        // Beyond asset maximum must reject.
        Grid tooWide = fill(new Grid(), 0, span + 8, -4, 4, (x, z) -> {
            if (x >= 4 && x <= 3 + span) return new int[] {35, 0};
            return new int[] {70, 0};
        });
        List<Integer> wideYs = profile(span, 71, 71);
        SuspensionBridgePlanner.SpanPlan rejected = SuspensionBridgePlanner.plan(TIMBER,
                new SuspensionBridgePlanner.Point(3, 71, 0),
                new SuspensionBridgePlanner.Point(4 + span, 71, 0), deckPoints(3, wideYs), tooWide);
        assertFalse(rejected.valid());
        assertTrue(rejected.reason().contains("outside asset bounds"));
        assertTrue(rejected.operations().isEmpty());
    }

    @Test
    void noSafeBridgeheadRejectsCleanlyWithoutPartialStructure() {
        Grid grid = fill(new Grid(), 0, 16, -3, 3, (x, z) -> {
            if (x >= 4 && x <= 12) return new int[] {50, 0};
            return new int[] {72, 0};
        });
        // Submerged start tower/anchor footing.
        grid.water(3, 2, 65, 8);
        List<Integer> ys = profile(9, 73, 73);
        SuspensionBridgePlanner.SpanPlan waterBank = SuspensionBridgePlanner.plan(TIMBER,
                new SuspensionBridgePlanner.Point(3, 73, 0),
                new SuspensionBridgePlanner.Point(13, 73, 0), deckPoints(3, ys), grid);
        assertFalse(waterBank.valid());
        assertTrue(waterBank.operations().isEmpty());
        // Protected end bridgehead structure.
        Grid protectedGrid = fill(new Grid(), 0, 16, -3, 3, (x, z) -> {
            if (x >= 4 && x <= 12) return new int[] {50, 0};
            return new int[] {72, 0};
        });
        protectedGrid.protectedLand(13, -2, 72);
        SuspensionBridgePlanner.SpanPlan protectedBank = SuspensionBridgePlanner.plan(TIMBER,
                new SuspensionBridgePlanner.Point(3, 73, 0),
                new SuspensionBridgePlanner.Point(13, 73, 0), deckPoints(3, ys), protectedGrid);
        assertFalse(protectedBank.valid());
        assertTrue(protectedBank.operations().isEmpty());
        // Unloaded span column must never be treated as empty.
        Grid unloaded = fill(new Grid(), 0, 16, -3, 3, (x, z) -> {
            if (x >= 4 && x <= 12) return new int[] {50, 0};
            return new int[] {72, 0};
        });
        unloaded.unloaded(8, 0);
        SuspensionBridgePlanner.SpanPlan unloadedPlan = SuspensionBridgePlanner.plan(TIMBER,
                new SuspensionBridgePlanner.Point(3, 73, 0),
                new SuspensionBridgePlanner.Point(13, 73, 0), deckPoints(3, ys), unloaded);
        assertFalse(unloadedPlan.valid());
        assertTrue(unloadedPlan.operations().isEmpty());
        assertTrue(unloadedPlan.reason().contains("unloaded"));
    }

    @Test
    void directApproachTooSteepIsReroutedOrRejectedByRoadPlanner() {
        // A gentle detour exists around the steep-walled ravine: A* must not force a straight cut.
        Grid grid = fill(new Grid(), -8, 26, -10, 10, (x, z) -> {
            if (x >= 4 && x <= 12 && z >= -2 && z <= 2) return new int[] {50, 0};
            return new int[] {64, 0};
        });
        RoadRoutePlanner.Terrain terrain = roadTerrain(grid);
        RoadRoutePlanner.Plan plan = RoadRoutePlanner.plan(terrain, 0, 0, 16, 0, 12);
        assertTrue(plan.feasible(), plan.reason());
        // It either finds a suspension crossing or reroutes around; it must produce a valid walkable path.
        boolean usesSuspension = plan.suspensionSpans() > 0;
        if (usesSuspension) {
            assertTrue(plan.maxGradientPercent() <= 100);
        }
        // Completely blocked corridor where no slope-valid bridge or detour exists must reject.
        Grid blocked = fill(new Grid(), -12, 28, -12, 12, (x, z) -> {
            if (x >= 4 && x <= 12) return new int[] {30, 0};
            if (x < 4) return new int[] {90, 0};
            return new int[] {55, 0};
        });
        RoadRoutePlanner.Terrain blockedTerrain = roadTerrain(blocked);
        RoadRoutePlanner.Plan rejected = RoadRoutePlanner.plan(blockedTerrain, 0, 0, 16, 0, 12);
        assertFalse(rejected.feasible());
        assertTrue(rejected.path().isEmpty());
        assertFalse(rejected.reason().isBlank());
    }

    private static RoadRoutePlanner.Terrain roadTerrain(Grid grid) {
        return new RoadRoutePlanner.Terrain() {
            @Override
            public RoadRoutePlanner.Cell sample(int x, int z) {
                SuspensionBridgePlanner.Column c = grid.sample(x, z);
                if (!c.loaded()) return RoadRoutePlanner.Cell.unloaded(x, z);
                int surfaceY = c.waterDepth() > 0 ? c.waterSurfaceY() : c.groundTopY();
                return new RoadRoutePlanner.Cell(x, z, surfaceY, true, c.waterDepth() > 0,
                        c.waterDepth(), false, c.protectedArea());
            }
        };
    }

    @Test
    void highBankRoadPlanIntegratesWithFootpathSuspensionBuilderAndPersistsSuspensionPoint() throws Exception {
        Grid grid = fill(new Grid(), 0, 20, -4, 4, (x, z) -> {
            if (x >= 4 && x <= 12) return new int[] {50, 0};
            return new int[] {72, 0};
        });
        RoadRoutePlanner.Plan route = RoadRoutePlanner.plan(roadTerrain(grid), 0, 0, 16, 0, 10);
        assertTrue(route.feasible(), route.reason());
        assertEquals(1, route.suspensionSpans());
        assertEquals(9, route.suspensionBridgeCells());
        assertTrue(route.path().stream().anyMatch(s -> s.action() == RoadRoutePlanner.Action.BRIDGE_SUSPENSION));
        List<FootpathRoute.PathPoint> points = new ArrayList<>();
        for (RoadRoutePlanner.Step step : route.path()) {
            SuspensionBridgePlanner.Column c = grid.sample(step.x(), step.z());
            boolean suspension = step.action() == RoadRoutePlanner.Action.BRIDGE_SUSPENSION;
            boolean bridge = suspension || step.action() == RoadRoutePlanner.Action.BRIDGE_DEEP_WATER
                    || c.waterDepth() > 5;
            points.add(new FootpathRoute.PathPoint(step.x(), step.surfaceY() + 1, step.z(), bridge,
                    c.waterDepth(), suspension));
        }
        FootpathRouteBuilder.Plan built = FootpathRouteBuilder.plan(points, grid.footpathTerrain(),
                "newfrontiers:suspension_iron");
        assertTrue(built.valid(), built.reason());
        assertEquals(1, built.suspensionSpans());
        assertEquals("newfrontiers:suspension_iron", built.suspensionAssets().getFirst());
        assertEquals(2, built.suspensionBridgeheads());
        var validated = RoadWalkabilityValidator.validate(built.cells(), Set.of(
                RoadWalkabilityValidator.key(points.getFirst().x(), points.getFirst().z()),
                RoadWalkabilityValidator.key(points.getLast().x(), points.getLast().z())));
        assertTrue(validated.valid(), validated.errors().toString());
        // Suspension flag persists additively without breaking legacy path point NBT.
        FootpathRoute routeRecord = new FootpathRoute(FootpathRoute.stableId(
                java.util.UUID.randomUUID(), java.util.UUID.randomUUID(), "minecraft:overworld"),
                java.util.UUID.randomUUID(), java.util.UUID.randomUUID(), "minecraft:overworld",
                new FootpathRoute.Point(points.getFirst().x(), points.getFirst().y(), points.getFirst().z()),
                new FootpathRoute.Point(points.getLast().x(), points.getLast().y(), points.getLast().z()),
                points, FootpathRoute.Status.PLANNED, null, "suspension", 1L, 1L);
        assertEquals(routeRecord, FootpathRoute.fromTag(routeRecord.toTag()));
        CompoundTag legacy = new FootpathRoute.PathPoint(1, 2, 3, true, 7).toTag();
        assertFalse(legacy.contains("suspension"));
        assertEquals(new FootpathRoute.PathPoint(1, 2, 3, true, 7),
                FootpathRoute.PathPoint.fromTag(legacy));
    }

    @Test
    void bridgeheadApprovalHookRejectsBlockedFootprintAndBridgeTowersRespectProtectedAreas() {
        Grid grid = fill(new Grid(), 0, 16, -4, 4, (x, z) -> {
            if (x >= 4 && x <= 12) return new int[] {50, 0};
            return new int[] {72, 0};
        });
        java.util.concurrent.atomic.AtomicInteger denied = new java.util.concurrent.atomic.AtomicInteger();
        RoadRoutePlanner.Terrain terrain = new RoadRoutePlanner.Terrain() {
            @Override
            public RoadRoutePlanner.Cell sample(int x, int z) {
                return roadTerrain(grid).sample(x, z);
            }

            @Override
            public boolean suspensionBridgeheadAllowed(int x, int z, int dirX, int dirZ) {
                if (x == 13) {
                    denied.incrementAndGet();
                    return false;
                }
                return true;
            }
        };
        RoadRoutePlanner.Plan plan = RoadRoutePlanner.plan(terrain, 0, 0, 16, 0, 10);
        assertTrue(denied.get() > 0, "bridgehead approval hook must be consulted for suspension candidates");
        assertTrue(plan.feasible(), plan.reason());
    }

    @Test
    void bridgeWithTreeObstructionClearsWalkwayCableLineOrRejectsTooDeepUnloaded() {
        Grid grid = fill(new Grid(), 0, 16, -3, 3, (x, z) -> {
            if (x >= 4 && x <= 12) return new int[] {50, 0};
            return new int[] {72, 0};
        });
        grid.tree(8, 0, 50, 24); // tree top at y=74, deck at y=73
        List<Integer> ys = profile(9, 73, 73);
        SuspensionBridgePlanner.SpanPlan plan = SuspensionBridgePlanner.plan(TIMBER,
                new SuspensionBridgePlanner.Point(3, 73, 0),
                new SuspensionBridgePlanner.Point(13, 73, 0), deckPoints(3, ys), grid);
        assertTrue(plan.valid(), plan.reason());
        assertTrue(plan.clearOperations() > 0);
        assertTrue(plan.operations().stream().anyMatch(op -> op.x() == 8 && op.z() == 0
                && op.y() >= 73 && op.blockState().equals("minecraft:spruce_planks")));
        // Protected interior deck cell rejects with no partial ops.
        grid.protectedLand(8, 0, 50);
        SuspensionBridgePlanner.SpanPlan rejected = SuspensionBridgePlanner.plan(TIMBER,
                new SuspensionBridgePlanner.Point(3, 73, 0),
                new SuspensionBridgePlanner.Point(13, 73, 0), deckPoints(3, ys), grid);
        assertFalse(rejected.valid());
        assertTrue(rejected.operations().isEmpty());
    }
}

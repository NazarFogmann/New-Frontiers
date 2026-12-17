// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.footpath;

import com.newfrontiers.bridge.BridgeAssetDefinition;
import com.newfrontiers.bridge.BridgeAssetRegistry;
import com.newfrontiers.bridge.SuspensionBridgePlanner;
import com.newfrontiers.territory.RoadWalkabilityValidator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Builds deterministic one-wide dirt_path pedestrian route operations from planned path points.
 * Elevation transitions use oak_stairs; every bridge deck has a dry deck block, direct support
 * beneath it and periodic piers to the terrain/water bed. High-bank/ravine suspension spans are
 * generated from reusable original bridge assets with founded portal bridgeheads at both banks.
 */
public final class FootpathRouteBuilder {
    public record Column(int x, int z, int groundY, int waterDepth, int obstructionHeight,
                         boolean loaded, String existingSurfaceBlock, boolean protectedArea) {
        public Column(int x, int z, int groundY, int waterDepth, int obstructionHeight,
                      boolean loaded, String existingSurfaceBlock) {
            this(x, z, groundY, waterDepth, obstructionHeight, loaded, existingSurfaceBlock, false);
        }

        public Column {
            existingSurfaceBlock = existingSurfaceBlock == null ? "" : existingSurfaceBlock.trim();
        }
    }

    public interface Terrain {
        Column sample(int x, int z);
    }

    public record Operation(int x, int y, int z, String blockState) {
    }

    public record Plan(List<Operation> operations, List<RoadWalkabilityValidator.Cell> cells,
                       int pathCells, int bridgeCells, int stairCells, int newSurfaceCells,
                       int supportOperations, int clearOperations, boolean valid, String reason,
                       int suspensionCells, int suspensionSpans, int suspensionBridgeheads,
                       List<String> suspensionAssets) {
        public Plan {
            suspensionAssets = suspensionAssets == null ? List.of() : List.copyOf(suspensionAssets);
        }
    }

    private static final Set<String> EXISTING_PATH_BLOCKS = Set.of(
            "minecraft:dirt_path", "minecraft:gravel", "minecraft:coarse_dirt",
            "minecraft:stone_bricks", "minecraft:cobblestone", "minecraft:oak_stairs");

    private FootpathRouteBuilder() {
    }

    public static Plan plan(List<FootpathRoute.PathPoint> points, Terrain terrain) {
        return plan(points, terrain, null);
    }

    public static Plan plan(List<FootpathRoute.PathPoint> points, Terrain terrain, String requestedAssetId) {
        if (points == null || points.isEmpty() || terrain == null) {
            return invalid(0, 0, 0, 0, 0, 0, "footpath has no planned points or terrain sampler");
        }
        Map<String, Operation> ops = new LinkedHashMap<>();
        List<RoadWalkabilityValidator.Cell> cells = new ArrayList<>();
        List<Boolean> bridgeFlags = new ArrayList<>();
        List<Boolean> legacyBridgeFlags = new ArrayList<>();
        List<Boolean> suspensionFlags = new ArrayList<>();
        List<Column> columns = new ArrayList<>();
        int bridgeCells = 0;
        int stairCells = 0;
        int newSurfaceCells = 0;
        int supportOps = 0;
        int clearOps = 0;
        for (int i = 0; i < points.size(); i++) {
            FootpathRoute.PathPoint point = points.get(i);
            Column col = terrain.sample(point.x(), point.z());
            if (col == null || !col.loaded()) {
                return invalid(points.size(), 0, 0, 0, 0, 0,
                        "footpath point chunk unloaded at " + point.x() + "," + point.z()
                                + "; no force-loading");
            }
            boolean suspension = point.suspension();
            boolean bridge = suspension || point.bridge() || col.waterDepth() > 5;
            boolean legacyBridge = !suspension && (point.bridge() || col.waterDepth() > 5);
            if (col.waterDepth() > 0 && point.y() <= col.groundY() + col.waterDepth()) {
                return invalid(points.size(), bridgeCells, stairCells, newSurfaceCells, supportOps, clearOps,
                        "submerged path/deck point at " + point.x() + "," + point.y() + "," + point.z()
                                + " waterSurfaceY=" + (col.groundY() + col.waterDepth()));
            }
            columns.add(col);
            bridgeFlags.add(bridge);
            legacyBridgeFlags.add(legacyBridge);
            suspensionFlags.add(suspension);
            if (bridge) bridgeCells++;
        }
        List<Boolean> stairs = new ArrayList<>();
        List<String> stairFacing = new ArrayList<>();
        for (int i = 0; i < points.size(); i++) {
            FootpathRoute.PathPoint p = points.get(i);
            boolean stair = false;
            String facing = "";
            int[][] dirs = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}};
            for (int[] d : dirs) {
                for (int j = 0; j < points.size(); j++) {
                    FootpathRoute.PathPoint n = points.get(j);
                    if (n.x() == p.x() + d[0] && n.z() == p.z() + d[1] && n.y() < p.y()) {
                        stair = true;
                        facing = facingName(d[0], d[1]);
                        break;
                    }
                }
                if (stair) break;
            }
            stairs.add(stair);
            stairFacing.add(facing);
        }

        // Plan high-bank/ravine suspension spans from reusable bridge assets.
        Map<Integer, SuspensionBridgePlanner.DeckCell> suspensionCellsByIndex = new HashMap<>();
        List<SuspensionBridgePlanner.SpanPlan> suspensionPlans = new ArrayList<>();
        for (int i = 0; i < points.size(); i++) {
            if (!suspensionFlags.get(i)) continue;
            int start = i;
            while (i + 1 < points.size() && suspensionFlags.get(i + 1)) i++;
            int end = i;
            if (start == 0 || end == points.size() - 1) {
                return invalid(points.size(), bridgeCells, stairCells, newSurfaceCells, supportOps, clearOps,
                        "suspension bridge requires an approach/bank point at both ends");
            }
            BridgeAssetDefinition asset = requestedAssetId == null || requestedAssetId.isBlank()
                    ? BridgeAssetRegistry.current().defaultAsset()
                    : BridgeAssetRegistry.current().get(requestedAssetId).orElse(null);
            if (asset == null) {
                return invalid(points.size(), bridgeCells, stairCells, newSurfaceCells, supportOps, clearOps,
                        "unknown suspension bridge asset: " + requestedAssetId);
            }
            FootpathRoute.PathPoint bankStartPoint = points.get(start - 1);
            FootpathRoute.PathPoint bankEndPoint = points.get(end + 1);
            if (suspensionFlags.get(start - 1) || suspensionFlags.get(end + 1)) {
                return invalid(points.size(), bridgeCells, stairCells, newSurfaceCells, supportOps, clearOps,
                        "adjacent suspension spans must share a real bank bridgehead");
            }
            List<SuspensionBridgePlanner.Point> deckPoints = new ArrayList<>();
            for (int j = start; j <= end; j++) {
                FootpathRoute.PathPoint p = points.get(j);
                deckPoints.add(new SuspensionBridgePlanner.Point(p.x(), p.y(), p.z()));
            }
            SuspensionBridgePlanner.Terrain bridgeTerrain = (x, z) -> {
                Column c = terrain.sample(x, z);
                if (c == null) return SuspensionBridgePlanner.Column.unloaded(x, z);
                return new SuspensionBridgePlanner.Column(x, z, c.loaded(), c.groundY(), c.waterDepth(),
                        c.obstructionHeight(), c.protectedArea());
            };
            SuspensionBridgePlanner.SpanPlan span = SuspensionBridgePlanner.plan(asset,
                    new SuspensionBridgePlanner.Point(bankStartPoint.x(), bankStartPoint.y(), bankStartPoint.z()),
                    new SuspensionBridgePlanner.Point(bankEndPoint.x(), bankEndPoint.y(), bankEndPoint.z()),
                    deckPoints, bridgeTerrain);
            if (!span.valid()) {
                return invalid(points.size(), bridgeCells, stairCells, newSurfaceCells, supportOps, clearOps,
                        "suspension bridge validation failed: " + span.reason());
            }
            if (span.centerCells().size() != end - start + 1) {
                return invalid(points.size(), bridgeCells, stairCells, newSurfaceCells, supportOps, clearOps,
                        "suspension bridge deck cell count mismatch");
            }
            for (int j = start; j <= end; j++) {
                suspensionCellsByIndex.put(j, span.centerCells().get(j - start));
            }
            suspensionPlans.add(span);
        }

        // Legacy ordinary bridge runs (water depth >5 / explicit non-suspension bridge points).
        List<Integer> bridgeStart = new ArrayList<>();
        List<Integer> bridgeEnd = new ArrayList<>();
        for (int i = 0; i < points.size(); i++) {
            if (!legacyBridgeFlags.get(i)) continue;
            int start = i;
            while (i + 1 < points.size() && legacyBridgeFlags.get(i + 1)) i++;
            bridgeStart.add(start);
            bridgeEnd.add(i);
        }
        for (int i = 0; i < points.size(); i++) {
            if (suspensionFlags.get(i)) {
                if (stairs.get(i)) stairCells++;
                continue;
            }
            FootpathRoute.PathPoint point = points.get(i);
            Column col = columns.get(i);
            boolean bridge = legacyBridgeFlags.get(i);
            boolean usb = bridge;
            String existing = col.existingSurfaceBlock().toLowerCase(java.util.Locale.ROOT);
            boolean stair = stairs.get(i);
            boolean existingPath = EXISTING_PATH_BLOCKS.contains(existing) && col.obstructionHeight() == 0
                    && (!stair || existing.equals("minecraft:oak_stairs"));
            String state = stair
                    ? "minecraft:oak_stairs[facing=" + stairFacing.get(i)
                            + ",half=bottom,shape=straight,waterlogged=false]"
                    : "minecraft:dirt_path";
            if (stair) stairCells++;
            if (existingPath) {
                ops.keySet().removeIf(k -> k.equals(key(point.x(), point.y(), point.z())));
                cells.add(new RoadWalkabilityValidator.Cell(point.x(), point.y(), point.z(), existing, bridge,
                        stair, false, col.waterDepth() > 0 ? col.groundY() + col.waterDepth() : null,
                        true, i == 0 || i == points.size() - 1));
                continue;
            }
            putOp(ops, point.x(), point.y(), point.z(), state);
            newSurfaceCells++;
            if (col.obstructionHeight() > 0) {
                int top = col.groundY() + col.obstructionHeight();
                for (int y = point.y() + 1; y <= top; y++) {
                    putOp(ops, point.x(), y, point.z(), "minecraft:air");
                    clearOps++;
                }
            }
            if (bridge) {
                if (col.groundY() < point.y() - 1) {
                    putOp(ops, point.x(), point.y() - 1, point.z(), "minecraft:cobblestone");
                    supportOps++;
                }
            } else if (col.waterDepth() > 0) {
                for (int y = col.groundY() + 1; y <= point.y() - 1; y++) {
                    putOp(ops, point.x(), y, point.z(), "minecraft:cobblestone");
                    supportOps++;
                }
            } else {
                for (int y = col.groundY() + 1; y <= point.y() - 1; y++) {
                    putOp(ops, point.x(), y, point.z(), "minecraft:cobblestone");
                    supportOps++;
                }
            }
            cells.add(new RoadWalkabilityValidator.Cell(point.x(), point.y(), point.z(), state, bridge,
                    stair, false, col.waterDepth() > 0 ? col.groundY() + col.waterDepth() : null,
                    usb || col.groundY() >= point.y() - 1 || col.waterDepth() == 0,
                    i == 0 || i == points.size() - 1));
        }
        for (int run = 0; run < bridgeStart.size(); run++) {
            int start = bridgeStart.get(run);
            int end = bridgeEnd.get(run);
            for (int i = start; i <= end; i++) {
                if (i != start && i != end && Math.floorMod(i - start, 2) != 0) continue;
                FootpathRoute.PathPoint point = points.get(i);
                Column col = columns.get(i);
                for (int y = col.groundY() + 1; y <= point.y() - 1; y++) {
                    if (y == point.y() - 1) continue;
                    putOp(ops, point.x(), y, point.z(), "minecraft:cobblestone");
                    supportOps++;
                }
            }
        }
        // Merge suspension bridge structure operations after the ordinary route operations.
        for (SuspensionBridgePlanner.SpanPlan span : suspensionPlans) {
            for (SuspensionBridgePlanner.Operation op : span.operations()) {
                putOp(ops, op.x(), op.y(), op.z(), op.blockState());
            }
            supportOps += span.supportOperations() + span.foundationBlocks();
            clearOps += span.clearOperations();
            newSurfaceCells += span.deckCells();
        }
        // Rebuild final cells from operations map for exact final surface/support audit.
        List<RoadWalkabilityValidator.Cell> finalCells = new ArrayList<>();
        for (int i = 0; i < points.size(); i++) {
            FootpathRoute.PathPoint point = points.get(i);
            Column col = columns.get(i);
            if (suspensionFlags.get(i)) {
                SuspensionBridgePlanner.DeckCell deckCell = suspensionCellsByIndex.get(i);
                finalCells.add(new RoadWalkabilityValidator.Cell(point.x(), point.y(), point.z(),
                        deckCell.blockState(), true, deckCell.stair(), false, deckCell.waterSurfaceY(),
                        true, i == 0 || i == points.size() - 1));
                continue;
            }
            boolean bridge = legacyBridgeFlags.get(i);
            String surface = ops.containsKey(key(point.x(), point.y(), point.z()))
                    ? ops.get(key(point.x(), point.y(), point.z())).blockState()
                    : (col.existingSurfaceBlock().isBlank() ? "minecraft:air" : col.existingSurfaceBlock());
            boolean support = ops.containsKey(key(point.x(), point.y() - 1, point.z()))
                    || col.groundY() >= point.y() - 1;
            finalCells.add(new RoadWalkabilityValidator.Cell(point.x(), point.y(), point.z(), surface, bridge,
                    stairs.get(i), false, col.waterDepth() > 0 ? col.groundY() + col.waterDepth() : null,
                    support, i == 0 || i == points.size() - 1));
        }
        RoadWalkabilityValidator.Result validation = RoadWalkabilityValidator.validate(finalCells,
                Set.of(RoadWalkabilityValidator.key(points.get(0).x(), points.get(0).z()),
                        RoadWalkabilityValidator.key(points.get(points.size() - 1).x(),
                                points.get(points.size() - 1).z())));
        String reason = validation.valid() ? "dry continuous route with supported deck"
                + (suspensionPlans.isEmpty() ? "" : " and " + suspensionPlans.size() + " suspension span(s)")
                : String.join("; ", validation.errors());
        List<String> assets = new ArrayList<>();
        int suspensionCells = 0;
        int suspensionBridgeheads = 0;
        for (SuspensionBridgePlanner.SpanPlan span : suspensionPlans) {
            if (!assets.contains(span.assetId())) assets.add(span.assetId());
            suspensionCells += span.deckCells();
            suspensionBridgeheads += span.bridgeheads();
        }
        return new Plan(List.copyOf(ops.values()), List.copyOf(finalCells), points.size(), bridgeCells,
                stairCells, newSurfaceCells, supportOps, clearOps, validation.valid(), reason,
                suspensionCells, suspensionPlans.size(), suspensionBridgeheads, assets);
    }

    private static Plan invalid(int pathCells, int bridgeCells, int stairCells, int newSurfaceCells,
                                int supportOps, int clearOps, String reason) {
        return new Plan(List.of(), List.of(), pathCells, bridgeCells, stairCells, newSurfaceCells,
                supportOps, clearOps, false, reason, 0, 0, 0, List.of());
    }

    private static void putOp(Map<String, Operation> ops, int x, int y, int z, String blockState) {
        ops.put(key(x, y, z), new Operation(x, y, z, blockState));
    }

    private static String key(int x, int y, int z) {
        return x + "|" + y + "|" + z;
    }

    private static String facingName(int dx, int dz) {
        if (Math.abs(dx) >= Math.abs(dz)) return dx >= 0 ? "east" : "west";
        return dz >= 0 ? "south" : "north";
    }
}

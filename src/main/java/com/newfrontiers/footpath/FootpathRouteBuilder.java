// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.footpath;

import com.newfrontiers.territory.RoadWalkabilityValidator;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Builds deterministic one-wide dirt_path pedestrian route operations from planned path points.
 * Elevation transitions use oak_stairs; every bridge deck has a dry deck block, direct support
 * beneath it and periodic piers to the terrain/water bed.
 */
public final class FootpathRouteBuilder {
    public record Column(int x, int z, int groundY, int waterDepth, int obstructionHeight,
                         boolean loaded, String existingSurfaceBlock) {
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
                       int supportOperations, int clearOperations, boolean valid, String reason) {
    }

    private static final Set<String> EXISTING_PATH_BLOCKS = Set.of(
            "minecraft:dirt_path", "minecraft:gravel", "minecraft:coarse_dirt",
            "minecraft:stone_bricks", "minecraft:cobblestone", "minecraft:oak_stairs");

    private FootpathRouteBuilder() {
    }

    public static Plan plan(List<FootpathRoute.PathPoint> points, Terrain terrain) {
        if (points == null || points.isEmpty() || terrain == null) {
            return new Plan(List.of(), List.of(), 0, 0, 0, 0, 0, 0, false,
                    "footpath has no planned points or terrain sampler");
        }
        Map<String, Operation> ops = new LinkedHashMap<>();
        List<RoadWalkabilityValidator.Cell> cells = new ArrayList<>();
        List<Boolean> bridgeFlags = new ArrayList<>();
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
                return new Plan(List.of(), List.of(), points.size(), 0, 0, 0, 0, 0, false,
                        "footpath point chunk unloaded at " + point.x() + "," + point.z()
                                + "; no force-loading");
            }
            boolean bridge = point.bridge() || col.waterDepth() > 5;
            if (col.waterDepth() > 0 && point.y() <= col.groundY() + col.waterDepth()) {
                return new Plan(List.of(), List.of(), points.size(), bridgeCells, stairCells,
                        newSurfaceCells, supportOps, clearOps, false,
                        "submerged path/deck point at " + point.x() + "," + point.y() + "," + point.z()
                                + " waterSurfaceY=" + (col.groundY() + col.waterDepth()));
            }
            columns.add(col);
            bridgeFlags.add(bridge);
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
        List<Integer> bridgeStart = new ArrayList<>();
        List<Integer> bridgeEnd = new ArrayList<>();
        for (int i = 0; i < points.size(); i++) {
            if (!bridgeFlags.get(i)) continue;
            int start = i;
            while (i + 1 < points.size() && bridgeFlags.get(i + 1)) i++;
            bridgeStart.add(start);
            bridgeEnd.add(i);
        }
        for (int i = 0; i < points.size(); i++) {
            FootpathRoute.PathPoint point = points.get(i);
            Column col = columns.get(i);
            boolean bridge = bridgeFlags.get(i);
            boolean usb = bridge; // bridge deck uses explicit direct support below
            String existing = col.existingSurfaceBlock().toLowerCase(java.util.Locale.ROOT);
            boolean stair = stairs.get(i);
            // A flat road block cannot serve as a planned vertical step; only an existing stair can.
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
        // Rebuild final cells from operations map for exact final surface/support audit.
        List<RoadWalkabilityValidator.Cell> finalCells = new ArrayList<>();
        for (int i = 0; i < points.size(); i++) {
            FootpathRoute.PathPoint point = points.get(i);
            Column col = columns.get(i);
            boolean bridge = bridgeFlags.get(i);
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
        String reason = validation.valid() ? "dry continuous dirt_path route with supported deck"
                : String.join("; ", validation.errors());
        return new Plan(List.copyOf(ops.values()), List.copyOf(finalCells), points.size(), bridgeCells,
                stairCells, newSurfaceCells, supportOps, clearOps, validation.valid(), reason);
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

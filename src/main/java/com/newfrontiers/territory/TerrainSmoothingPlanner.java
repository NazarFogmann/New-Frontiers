// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.territory;

import java.util.ArrayList;
import java.util.List;

/**
 * Whole-envelope deterministic terrain smoothing/terracing planner.
 *
 * <p>Preserves broad elevation trends by blending each buildable cell toward a local 5x5 median-like
 * average while limiting adjustment to maxAdjust blocks, keeping edge cells untouched for natural
 * blending, preserving water/steep/protected cells, quantising terraces to integer steps and
 * reporting cut/fill volumes/costs. It produces a planned operation list; physical execution is a
 * separate construction concern and is not silently performed here.</p>
 */
public final class TerrainSmoothingPlanner {
    public static final int DEFAULT_MAX_ADJUST = 2;
    public static final int EDGE_BLEND_BAND = 2;

    private TerrainSmoothingPlanner() {
    }

    public enum SurfaceClass { BUILDABLE, MINOR_SMOOTHING, CORRIDOR, PAD, WATER, STEEP, PROTECTED, UNLOADED }
    public enum OpType { CUT, FILL, RETAIN }
    public record Cell(int x, int z, int elevation, SurfaceClass surface) {}
    public record Op(int x, int z, int naturalY, int targetY, OpType type, int blocks) {}
    public record Plan(boolean feasible, List<Op> operations, int cutBlocks, int fillBlocks,
                       int adjustedCells, int deferredUnloadedCells, int preservedWaterCells,
                       int preservedSteepCells, int preservedProtectedCells, int estimatedCost,
                       String reason) {
        public Plan {
            operations = operations == null ? List.of() : List.copyOf(operations);
            reason = reason == null ? "" : reason;
        }
    }

    public static Plan plan(int width, int depth, boolean[] insidePolygon, Cell[] cells, int maxAdjust) {
        if (width < 1 || depth < 1 || cells == null || cells.length != width * depth
                || insidePolygon == null || insidePolygon.length != width * depth) {
            return new Plan(false, List.of(), 0, 0, 0, 0, 0, 0, 0, 0, "invalid smoothing grid");
        }
        int limit = Math.max(0, Math.min(maxAdjust, 8));
        int[] natural = new int[width * depth];
        int[] target = new int[width * depth];
        int[] edgeDist = new int[width * depth];
        for (int i = 0; i < cells.length; i++) {
            natural[i] = cells[i] == null ? 0 : cells[i].elevation();
            target[i] = natural[i];
            edgeDist[i] = -1;
        }
        // BFS distance from outside polygon cells for edge blend band.
        java.util.ArrayDeque<Integer> queue = new java.util.ArrayDeque<>();
        for (int z = 0; z < depth; z++) {
            for (int x = 0; x < width; x++) {
                int i = z * width + x;
                if (!insidePolygon[i]) {
                    edgeDist[i] = 0;
                    queue.add(i);
                }
            }
        }
        if (queue.isEmpty()) {
            return new Plan(false, List.of(), 0, 0, 0, 0, 0, 0, 0, 0, "polygon contains no cells");
        }
        int[][] dirs = {{1,0},{-1,0},{0,1},{0,-1}};
        while (!queue.isEmpty()) {
            int cur = queue.poll();
            int cx = cur % width, cz = cur / width;
            for (int[] d : dirs) {
                int nx = cx + d[0], nz = cz + d[1];
                if (nx < 0 || nx >= width || nz < 0 || nz >= depth) continue;
                int ni = nz * width + nx;
                if (edgeDist[ni] == -1) {
                    edgeDist[ni] = edgeDist[cur] + 1;
                    queue.add(ni);
                }
            }
        }
        int cut = 0, fill = 0, adjusted = 0, deferred = 0, water = 0, steep = 0, protectedCells = 0, cost = 0;
        List<Op> ops = new ArrayList<>();
        for (int z = 0; z < depth; z++) {
            for (int x = 0; x < width; x++) {
                int i = z * width + x;
                Cell c = cells[i];
                if (c == null || !insidePolygon[i] || c.surface() == SurfaceClass.UNLOADED) {
                    if (insidePolygon[i]) deferred++;
                    continue;
                }
                switch (c.surface()) {
                    case WATER -> { water++; continue; }
                    case STEEP -> { steep++; continue; }
                    case PROTECTED -> { protectedCells++; continue; }
                    default -> { }
                }
                if (edgeDist[i] <= EDGE_BLEND_BAND) {
                    continue; // keep natural boundary band untouched for seamless edge blending
                }
                // Local 5x5 average of valid buildable-like cells; broad trend preserved by clamping.
                long sum = 0; int count = 0;
                for (int dz = -2; dz <= 2; dz++) {
                    for (int dx = -2; dx <= 2; dx++) {
                        int nx = x + dx, nz = z + dz;
                        if (nx < 0 || nx >= width || nz < 0 || nz >= depth) continue;
                        int ni = nz * width + nx;
                        Cell nc = cells[ni];
                        if (nc == null || !insidePolygon[ni] || nc.surface() == SurfaceClass.UNLOADED
                                || nc.surface() == SurfaceClass.WATER || nc.surface() == SurfaceClass.STEEP
                                || nc.surface() == SurfaceClass.PROTECTED) continue;
                        sum += nc.elevation(); count++;
                    }
                }
                if (count == 0) continue;
                int localAvg = (int) Math.round((double) sum / count);
                int desired = Math.max(c.elevation() - limit, Math.min(c.elevation() + limit, localAvg));
                // In-slope cells only adjust when local abruptness exceeds one block.
                if (Math.abs(localAvg - c.elevation()) <= 1) desired = c.elevation();
                // Quantise to integer terrace step (grid elevations are block-granular by definition).
                if (desired == c.elevation()) continue;
                int blocks = Math.abs(desired - c.elevation());
                OpType type = desired < c.elevation() ? OpType.CUT : OpType.FILL;
                ops.add(new Op(c.x(), c.z(), c.elevation(), desired, type, blocks));
                adjusted++;
                if (type == OpType.CUT) { cut += blocks; cost += blocks * 1; }
                else { fill += blocks; cost += blocks * 2; }
                if (blocks >= 2) { ops.add(new Op(c.x(), c.z(), c.elevation(), desired, OpType.RETAIN, 1)); cost += 2; }
            }
        }
        return new Plan(true, ops, cut, fill, adjusted, deferred, water, steep, protectedCells, cost,
                "smoothing plan adjusted=" + adjusted + " cut=" + cut + " fill=" + fill
                        + " maxAdjust=" + limit + " edgeBand=" + EDGE_BLEND_BAND
                        + " preservedWater=" + water + " preservedSteep=" + steep
                        + " deferredUnloaded=" + deferred);
    }
}

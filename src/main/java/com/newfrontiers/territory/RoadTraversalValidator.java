// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.territory;

import java.util.List;

/** Collision-height road traversal validator (block-kind height model; not an NPC pathfinder). */
public final class RoadTraversalValidator {
    public enum BlockKind { FULL, BOTTOM_SLAB, STAIR, WATER, AIR }
    public record Cell(int x, int z, BlockKind kind, int surfaceY, int headroom, int width) {}
    public record Result(boolean traversable, String reason, int checkedCells, int maxStepRiseMilli,
                         boolean usesStairsOrSlabs) {}
    public static final double STEP_HEIGHT = 0.6;

    private RoadTraversalValidator() {
    }

    private static double top(BlockKind kind) {
        return switch (kind) {
            case FULL, STAIR -> 1.0;
            case BOTTOM_SLAB -> 0.5;
            case WATER, AIR -> 0.0;
        };
    }

    public static Result validate(List<Cell> path) {
        if (path == null || path.isEmpty()) return new Result(false, "empty path", 0, 0, false);
        if (path.size() == 1) return new Result(true, "single flat cell", 1, 0, false);
        int maxStepMilli = 0;
        boolean uses = false;
        for (int i = 0; i < path.size(); i++) {
            Cell cell = path.get(i);
            if (cell.kind() == BlockKind.AIR || cell.kind() == BlockKind.WATER) {
                return new Result(false, "non-walkable block " + cell.kind() + " at " + cell.x() + "," + cell.z(), i + 1, maxStepMilli, uses);
            }
            if (cell.headroom() < 2) return new Result(false, "insufficient headroom at " + cell.x() + "," + cell.z(), i + 1, maxStepMilli, uses);
            if (cell.width() < 2) return new Result(false, "narrow passage at " + cell.x() + "," + cell.z(), i + 1, maxStepMilli, uses);
            if (cell.kind() == BlockKind.BOTTOM_SLAB || cell.kind() == BlockKind.STAIR) uses = true;
            if (i == 0) continue;
            Cell prev = path.get(i - 1);
            if (Math.abs(cell.x() - prev.x()) + Math.abs(cell.z() - prev.z()) != 1) {
                return new Result(false, "non-adjacent route cells at " + prev.x() + "," + prev.z() + " -> " + cell.x() + "," + cell.z(), i + 1, maxStepMilli, uses);
            }
            if (Math.abs(cell.surfaceY() - prev.surfaceY()) > 1) {
                return new Result(false, "vertical discontinuity >1 block at " + cell.x() + "," + cell.z(), i + 1, maxStepMilli, uses);
            }
            double delta = (cell.surfaceY() + top(cell.kind())) - (prev.surfaceY() + top(prev.kind()));
            // Stair block collision geometry gives a half-block step into the stair and half-block out.
            double step = Math.abs(delta);
            if (cell.kind() == BlockKind.STAIR && delta > STEP_HEIGHT && delta <= 1.0) step = Math.abs(delta - 0.5);
            if (prev.kind() == BlockKind.STAIR && delta < -STEP_HEIGHT && delta >= -1.0) step = Math.abs(delta + 0.5);
            int milli = (int) Math.round(step * 1000);
            maxStepMilli = Math.max(maxStepMilli, milli);
            if (step > STEP_HEIGHT + 1e-9) {
                return new Result(false, "step exceeds " + STEP_HEIGHT + " blocks (" + String.format(java.util.Locale.ROOT, "%.2f", step)
                        + ") at " + cell.x() + "," + cell.z(), i + 1, maxStepMilli, uses);
            }
        }
        return new Result(true, "traversable by collision-height model (stepHeight=" + STEP_HEIGHT
                + "; stairs/slabs=" + uses + "); not NPC pathfinder", path.size(), maxStepMilli, uses);
    }
}

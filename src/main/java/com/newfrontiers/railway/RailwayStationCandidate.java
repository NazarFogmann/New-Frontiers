// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import net.minecraft.core.BlockPos;

/** One evaluated station site. */
public record RailwayStationCandidate(
        BlockPos stationPosition,
        BlockPos trackPosition,
        BlockPos portPosition,
        int score,
        boolean feasible,
        String reason,
        int terrainY,
        int distance) {

    /** Sentinel used when terrain could not be sampled (for example an unloaded chunk). */
    public static final int UNKNOWN_TERRAIN = Integer.MIN_VALUE;

    public RailwayStationCandidate {
        if (stationPosition == null || trackPosition == null || portPosition == null) {
            throw new IllegalArgumentException("station candidate positions are required");
        }
        if (score < 0 || distance < 0
                || (terrainY != UNKNOWN_TERRAIN && (terrainY < -2048 || terrainY > 2048))) {
            throw new IllegalArgumentException("invalid station candidate score/terrain");
        }
        reason = reason == null ? "" : reason;
        if (reason.length() > 256) {
            throw new IllegalArgumentException("station candidate reason is too long");
        }
    }
}

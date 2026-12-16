// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import net.minecraft.core.BlockPos;

/**
 * Compact bounded terrain evidence at one horizontal sample position.
 *
 * <p>{@code loaded == false} means the chunk was not loaded; such a sample is never treated as
 * empty terrain. A planner must reject or defer a route containing unloaded samples.</p>
 */
public record TerrainSample(
        int x,
        int z,
        int surfaceY,
        boolean water,
        boolean obstructed,
        boolean loaded) {

    public BlockPos surfacePos() {
        return new BlockPos(x, surfaceY, z);
    }

    public static TerrainSample unloaded(int x, int z) {
        return new TerrainSample(x, z, Integer.MIN_VALUE, false, false, false);
    }
}

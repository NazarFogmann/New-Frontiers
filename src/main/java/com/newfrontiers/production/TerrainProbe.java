// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.production;

import net.minecraft.core.BlockPos;

/** Loaded-chunk terrain probe abstraction used by production placement validation. */
public interface TerrainProbe {
    boolean isLoaded(BlockPos pos);

    /** Counts log/leaf blocks in a bounded horizontal square around the centre. */
    int forestBlockCount(BlockPos center, int horizontalRadius);

    boolean isSolidGround(BlockPos pos);

    boolean isSoilGround(BlockPos pos);

    boolean hasWaterNearby(BlockPos center, int horizontalRadius);

    boolean biomePathContains(BlockPos pos, String token);
}

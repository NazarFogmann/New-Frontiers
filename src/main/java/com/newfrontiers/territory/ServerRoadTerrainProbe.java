// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.territory;

import com.newfrontiers.construction.ServerConstructionWorld;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/** Loaded-chunk-only terrain probe for gradient-aware road route planning. */
public final class ServerRoadTerrainProbe implements RoadRoutePlanner.Terrain {
    private final ServerLevel level;
    private final int probeY;

    public ServerRoadTerrainProbe(ServerLevel level, int probeY) {
        this.level = level;
        this.probeY = probeY;
    }

    @Override
    public RoadRoutePlanner.Cell sample(int x, int z) {
        BlockPos probe = new BlockPos(x, probeY, z);
        if (level == null || !level.isLoaded(probe)) {
            return RoadRoutePlanner.Cell.unloaded(x, z);
        }
        int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
        if (top <= level.getMinBuildHeight() || top >= level.getMaxBuildHeight()) {
            return new RoadRoutePlanner.Cell(x, z, top, true, false, 0, false, true);
        }
        BlockState topState = level.getBlockState(new BlockPos(x, top, z));
        if (topState.liquid() || !topState.getFluidState().isEmpty()) {
            int bottom = top;
            while (bottom > level.getMinBuildHeight() + 1) {
                BlockState below = level.getBlockState(new BlockPos(x, bottom - 1, z));
                if (!below.liquid() && below.getFluidState().isEmpty()) {
                    break;
                }
                bottom--;
            }
            int depth = top - bottom + 1;
            int wetNeighbors = 0;
            for (int[] d : new int[][] {{4, 0}, {-4, 0}, {0, 4}, {0, -4}, {4, 4}, {-4, -4}, {4, -4}, {-4, 4}}) {
                BlockPos np = new BlockPos(x + d[0], probeY, z + d[1]);
                if (!level.isLoaded(np)) {
                    continue;
                }
                int nt = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x + d[0], z + d[1]) - 1;
                BlockState ns = level.getBlockState(new BlockPos(x + d[0], nt, z + d[1]));
                if (ns.liquid() || !ns.getFluidState().isEmpty()) {
                    wetNeighbors++;
                }
            }
            boolean largeBody = depth > 5 && wetNeighbors >= 5;
            return new RoadRoutePlanner.Cell(x, z, top, true, true, depth, largeBody, false);
        }
        int groundY = top;
        for (int y = Math.min(top, level.getMaxBuildHeight() - 1); y >= level.getMinBuildHeight() + 1; y--) {
            BlockState state = level.getBlockState(new BlockPos(x, y, z));
            if (state.isAir() || state.canBeReplaced()
                    || ServerConstructionWorld.isClearableVegetation(state)) {
                continue;
            }
            groundY = y;
            break;
        }
        return new RoadRoutePlanner.Cell(x, z, groundY, true, false, 0, false, false);
    }
}

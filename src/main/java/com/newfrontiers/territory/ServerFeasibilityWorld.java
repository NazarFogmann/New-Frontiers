// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.territory;

import com.newfrontiers.construction.BlockKind;
import com.newfrontiers.construction.ServerConstructionWorld;
import com.newfrontiers.construction.SiteWorld;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/** Loaded-chunk-only SiteWorld adapter used by the pre-creation feasibility gate. */
public final class ServerFeasibilityWorld implements SiteWorld {
    private final ServerLevel level;
    private final ServerConstructionWorld world;

    public ServerFeasibilityWorld(ServerLevel level) {
        this.level = level;
        this.world = new ServerConstructionWorld(level.getServer());
    }

    @Override
    public BlockKind kindAt(BlockPos pos) {
        return world.kindAt(level.dimension(), pos);
    }

    @Override
    public int groundY(int x, int z, int minY, int maxY) {
        int bottom = Math.max(minY, minBuildHeight());
        int top = Math.min(maxY, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1);
        if (top < bottom) return Integer.MIN_VALUE;
        for (int y = top; y >= bottom; y--) {
            BlockPos pos = new BlockPos(x, y, z);
            if (!level.isLoaded(pos)) return Integer.MIN_VALUE;
            BlockState state = level.getBlockState(pos);
            if (state.isAir() || state.canBeReplaced() || ServerConstructionWorld.isClearableVegetation(state)) continue;
            return y;
        }
        return Integer.MIN_VALUE;
    }

    @Override
    public boolean isNaturalClearable(BlockPos pos) {
        return pos != null && level.isLoaded(pos)
                && ServerConstructionWorld.isClearableVegetation(level.getBlockState(pos));
    }

    @Override
    public boolean matches(BlockPos pos, String expectedState) {
        return pos != null && level.isLoaded(pos)
                && world.matchesState(level.dimension(), pos, expectedState);
    }

    @Override
    public int minBuildHeight() {
        return level.getMinBuildHeight();
    }

    @Override
    public int maxBuildHeight() {
        return level.getMaxBuildHeight();
    }

    @Override
    public List<BlockPos> occupiedPositions() {
        return List.of();
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import java.util.List;
import net.minecraft.core.BlockPos;

/**
 * Read-only view of a world used by site selection and construction validation.
 *
 * <p>The interface deliberately exposes no chunk loading, no entity access and no mutation. The
 * production adapter only reads chunks that are already loaded.</p>
 */
public interface SiteWorld {
    /** Classifies the block at {@code pos}, returning {@link BlockKind#UNLOADED} when unavailable. */
    BlockKind kindAt(BlockPos pos);

    int minBuildHeight();

    int maxBuildHeight();

    /** Whether the position has a block entity. Used for diagnostics only. */
    default boolean hasBlockEntity(BlockPos pos) {
        return kindAt(pos) == BlockKind.BLOCK_ENTITY;
    }

    /** Existing protected/settlement positions that a new site must not overlap. */
    default List<BlockPos> occupiedPositions() {
        return List.of();
    }

    /** Highest non-vegetation ground block in the column within the bounded vertical range. */
    default int groundY(int x, int z, int minY, int maxY) {
        int top = Math.min(maxY, maxBuildHeight() - 1);
        int bottom = Math.max(minY, minBuildHeight());
        for (int y = top; y >= bottom; y--) {
            BlockPos pos = new BlockPos(x, y, z);
            BlockKind kind = kindAt(pos);
            if (kind == BlockKind.UNLOADED) {
                return Integer.MIN_VALUE;
            }
            if (kind == BlockKind.AIR || kind == BlockKind.REPLACEABLE) {
                continue;
            }
            if (kind == BlockKind.SOLID && isNaturalClearable(pos)) {
                continue;
            }
            return y;
        }
        return Integer.MIN_VALUE;
    }

    /** Natural vegetation/cover clearable as terrain adaptation (logs, leaves, plants, snow). */
    default boolean isNaturalClearable(BlockPos pos) {
        BlockKind kind = kindAt(pos);
        return kind == BlockKind.AIR || kind == BlockKind.REPLACEABLE;
    }

    default boolean matches(BlockPos pos, String expectedState) {
        return false;
    }
}

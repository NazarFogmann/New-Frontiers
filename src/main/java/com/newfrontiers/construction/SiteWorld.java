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
}

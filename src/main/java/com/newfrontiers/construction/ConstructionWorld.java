package com.newfrontiers.construction;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/**
 * Server-thread adapter boundary for construction. Tests provide deterministic fakes.
 *
 * <p>No implementation is allowed to load a chunk. {@link #isChunkLoaded} must be checked before
 * any read or write of a position.</p>
 */
public interface ConstructionWorld {
    boolean isChunkLoaded(ResourceKey<Level> dimension, BlockPos pos);

    BlockKind kindAt(ResourceKey<Level> dimension, BlockPos pos);

    /** True when the block id at {@code pos} equals the block id in {@code expectedState}. */
    boolean matches(ResourceKey<Level> dimension, BlockPos pos, String expectedState);

    /**
     * True when the full block state at {@code pos} equals {@code expectedState}, including
     * properties where the implementation can resolve them. Defaults to block-id matching.
     */
    default boolean matchesState(ResourceKey<Level> dimension, BlockPos pos, String expectedState) {
        return matches(dimension, pos, expectedState);
    }

    /** Places the parsed block state. Returns false if parsing or placement fails. */
    boolean place(ResourceKey<Level> dimension, BlockPos pos, String blockState);

    /** Resolves a transactional store at {@code pos}, or null when no supported inventory exists. */
    MaterialStore materialStore(ResourceKey<Level> dimension, BlockPos pos);

    int minBuildHeight(ResourceKey<Level> dimension);

    int maxBuildHeight(ResourceKey<Level> dimension);
}

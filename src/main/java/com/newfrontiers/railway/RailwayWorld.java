// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/**
 * Server-thread world boundary for bounded railway terrain sampling and physical work.
 *
 * <p>No implementation may force-load a chunk. {@link #sample} returns an explicit unloaded sample
 * rather than pretending the terrain is empty.</p>
 */
public interface RailwayWorld {
    boolean isChunkLoaded(ResourceKey<Level> dimension, BlockPos pos);

    TerrainSample sample(ResourceKey<Level> dimension, int x, int z);

    int minBuildHeight(ResourceKey<Level> dimension);

    int maxBuildHeight(ResourceKey<Level> dimension);

    /** Block registry id at {@code pos}, or an empty string when unloaded/unknown. */
    String blockIdAt(ResourceKey<Level> dimension, BlockPos pos);

    /** Full parseable block state including properties at {@code pos}; defaults to the block id. */
    default String blockStateAt(ResourceKey<Level> dimension, BlockPos pos) {
        return blockIdAt(dimension, pos);
    }

    /** True when the block is air, a fluid source, or replaceable vegetation. */
    boolean isReplaceable(ResourceKey<Level> dimension, BlockPos pos);

    /** Places a parsed block state. Returns false on unloaded chunks, parse errors or placement failure. */
    boolean place(ResourceKey<Level> dimension, BlockPos pos, String blockState);

    /** True when a block entity exists at {@code pos}; used to refuse overwriting player structures. */
    boolean hasBlockEntity(ResourceKey<Level> dimension, BlockPos pos);

    /**
     * True when the loaded block at {@code pos} matches the expected block state. Implementations
     * that cannot resolve properties fall back to block-id matching.
     */
    default boolean matchesState(ResourceKey<Level> dimension, BlockPos pos, String expectedState) {
        if (expectedState == null) return false;
        String expectedId = expectedState;
        int bracket = expectedId.indexOf('[');
        if (bracket >= 0) expectedId = expectedId.substring(0, bracket);
        return blockIdAt(dimension, pos).equals(expectedId);
    }
}

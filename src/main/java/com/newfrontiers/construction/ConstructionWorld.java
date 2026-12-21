// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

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

    /** Actual registry block id at {@code pos} for bounded validation diagnostics, or empty. */
    default String blockIdAt(ResourceKey<Level> dimension, BlockPos pos) {
        return "";
    }

    /**
     * True when the full block state at {@code pos} equals {@code expectedState}, including
     * properties where the implementation can resolve them. Defaults to block-id matching.
     */
    default boolean matchesState(ResourceKey<Level> dimension, BlockPos pos, String expectedState) {
        return matches(dimension, pos, expectedState);
    }

    /**
     * Compares block id plus only properties explicitly authored in {@code expectedState}, ignoring
     * engine-managed neighbor properties (fence/wall/bar connections, stair shapes). Defaults to
     * {@link #matches} for fake worlds that cannot resolve block state properties.
     */
    default boolean matchesAuthoredState(ResourceKey<Level> dimension, BlockPos pos, String expectedState) {
        return matches(dimension, pos, expectedState);
    }

    /** Places the parsed block state. Returns false if parsing or placement fails. */
    boolean place(ResourceKey<Level> dimension, BlockPos pos, String blockState);

    /** Resolves a transactional store at {@code pos}, or null when no supported inventory exists. */
    MaterialStore materialStore(ResourceKey<Level> dimension, BlockPos pos);

    int minBuildHeight(ResourceKey<Level> dimension);

    int maxBuildHeight(ResourceKey<Level> dimension);

    /** Natural vegetation/cover that adaptation may clear or replace without touching structures. */
    default boolean isNaturalClearable(ResourceKey<Level> dimension, BlockPos pos) {
        BlockKind kind = kindAt(dimension, pos);
        return kind == BlockKind.AIR || kind == BlockKind.REPLACEABLE;
    }

    /** Natural terrain material that a planned excavation cut operation may remove. */
    default boolean isExcavatableNatural(ResourceKey<Level> dimension, BlockPos pos) {
        return false;
    }

    /**
     * Bounded scan for loaded physical containers near {@code center}. Implementations must never
     * force-load chunks. Callers apply ownership/eligibility filtering and a source cap.
     */
    default java.util.List<BlockPos> supplyContainers(
            ResourceKey<Level> dimension, BlockPos center, int radius, int maxCandidates) {
        return java.util.List.of();
    }
}

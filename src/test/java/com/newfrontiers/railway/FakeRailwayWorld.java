// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.IntBinaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/** Deterministic terrain fake used by railway planner unit tests. */
final class FakeRailwayWorld implements RailwayWorld {
    private final IntBinaryOperator elevation;
    private final Set<Long> unloaded = new HashSet<>();
    private final Set<Long> obstructed = new HashSet<>();
    private final Set<Long> water = new HashSet<>();
    private final Map<Long, String> blocks = new LinkedHashMap<>();
    private final Map<Long, String> states = new LinkedHashMap<>();
    private final Set<Long> blockEntities = new HashSet<>();
    private int minY = -64;
    private int maxY = 320;

    FakeRailwayWorld(IntBinaryOperator elevation) {
        this.elevation = elevation;
    }

    FakeRailwayWorld flat(int y) {
        return new FakeRailwayWorld((x, z) -> y);
    }

    FakeRailwayWorld unloaded(int x, int z) {
        unloaded.add(key(x, z));
        return this;
    }

    FakeRailwayWorld obstructed(int x, int z) {
        obstructed.add(key(x, z));
        return this;
    }

    FakeRailwayWorld water(int x, int z) {
        water.add(key(x, z));
        return this;
    }

    FakeRailwayWorld buildLimits(int min, int max) {
        this.minY = min;
        this.maxY = max;
        return this;
    }

    private static long key(int x, int z) {
        return (((long) x) << 32) ^ (z & 0xffffffffL);
    }

    @Override
    public boolean isChunkLoaded(ResourceKey<Level> dimension, BlockPos pos) {
        return !unloaded.contains(key(pos.getX(), pos.getZ()));
    }

    @Override
    public TerrainSample sample(ResourceKey<Level> dimension, int x, int z) {
        long key = key(x, z);
        if (unloaded.contains(key)) {
            return TerrainSample.unloaded(x, z);
        }
        return new TerrainSample(x, z, elevation.applyAsInt(x, z), water.contains(key),
                obstructed.contains(key), true);
    }

    @Override
    public int minBuildHeight(ResourceKey<Level> dimension) {
        return minY;
    }

    @Override
    public int maxBuildHeight(ResourceKey<Level> dimension) {
        return maxY;
    }

    @Override
    public String blockIdAt(ResourceKey<Level> dimension, BlockPos pos) {
        long key = key(pos.getX(), pos.getZ());
        if (unloaded.contains(key)) {
            return "";
        }
        return blocks.getOrDefault(keyOf(pos), "minecraft:air");
    }

    @Override
    public String blockStateAt(ResourceKey<Level> dimension, BlockPos pos) {
        long key = key(pos.getX(), pos.getZ());
        if (unloaded.contains(key)) {
            return "";
        }
        return states.getOrDefault(keyOf(pos), blockIdAt(dimension, pos));
    }

    @Override
    public boolean isReplaceable(ResourceKey<Level> dimension, BlockPos pos) {
        String id = blockIdAt(dimension, pos);
        return id.equals("minecraft:air") || id.equals("minecraft:water")
                || id.equals("minecraft:short_grass") || id.equals("minecraft:grass")
                || id.equals("minecraft:fern") || id.equals("minecraft:oak_leaves");
    }

    @Override
    public boolean place(ResourceKey<Level> dimension, BlockPos pos, String blockState) {
        if (unloaded.contains(key(pos.getX(), pos.getZ())) || blockState == null) {
            return false;
        }
        String id = blockState;
        int bracket = id.indexOf('[');
        if (bracket >= 0) {
            id = id.substring(0, bracket);
        }
        blocks.put(keyOf(pos), id);
        states.put(keyOf(pos), blockState);
        return true;
    }

    @Override
    public boolean matchesState(ResourceKey<Level> dimension, BlockPos pos, String expectedState) {
        if (expectedState == null) return false;
        String expectedId = expectedState;
        int expectedBracket = expectedId.indexOf('[');
        if (expectedBracket >= 0) expectedId = expectedId.substring(0, expectedBracket);
        String actual = states.get(keyOf(pos));
        if (actual == null) {
            return blockIdAt(dimension, pos).equals(expectedId);
        }
        if (actual.equals(expectedState)) return true;
        if (actual.indexOf('[') < 0) {
            return actual.equals(expectedId);
        }
        return false;
    }

    @Override
    public boolean hasBlockEntity(ResourceKey<Level> dimension, BlockPos pos) {
        return blockEntities.contains(keyOf(pos));
    }

    void blockEntityAt(BlockPos pos) {
        blockEntities.add(keyOf(pos));
    }

    void setBlock(BlockPos pos, String id) {
        String blockId = id;
        int bracket = blockId.indexOf('[');
        if (bracket >= 0) {
            blockId = blockId.substring(0, bracket);
        }
        blocks.put(keyOf(pos), blockId);
        states.put(keyOf(pos), id);
    }

    private static long keyOf(BlockPos pos) {
        return (((long) pos.getX()) << 42) ^ (((long) pos.getY()) << 21) ^ (pos.getZ() & 0x1fffffL);
    }
}

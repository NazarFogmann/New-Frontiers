// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.production;

import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** Loaded-chunk-only ServerLevel terrain probe for production site placement. */
public final class ServerTerrainProbe implements TerrainProbe {
    private static final int FOREST_VERTICAL_RADIUS = 4;
    private static final int WATER_VERTICAL_RADIUS = 2;
    private static final int MIN_WATER_BLOCKS = 4;

    private final ServerLevel level;

    public ServerTerrainProbe(ServerLevel level) {
        this.level = level;
    }

    @Override
    public boolean isLoaded(BlockPos pos) {
        return level != null && pos != null && level.isLoaded(pos);
    }

    @Override
    public int forestBlockCount(BlockPos center, int horizontalRadius) {
        if (!isLoaded(center)) return 0;
        int radius = Math.max(0, Math.min(horizontalRadius, PlacementValidator.FOREST_SEARCH_RADIUS));
        int count = 0;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                for (int dy = -FOREST_VERTICAL_RADIUS; dy <= FOREST_VERTICAL_RADIUS; dy++) {
                    BlockPos sample = center.offset(dx, dy, dz);
                    if (!level.isLoaded(sample)) continue;
                    BlockState state = level.getBlockState(sample);
                    if (state.is(BlockTags.LOGS) || state.is(BlockTags.LEAVES)) {
                        count++;
                    }
                }
            }
        }
        return count;
    }

    @Override
    public boolean isSolidGround(BlockPos pos) {
        BlockState state = groundState(pos);
        if (state == null) return false;
        return !state.isAir() && state.getFluidState().isEmpty() && !state.liquid()
                && state.blocksMotion();
    }

    @Override
    public boolean isSoilGround(BlockPos pos) {
        BlockState state = groundState(pos);
        if (state == null) return false;
        if (state.isAir() || !state.getFluidState().isEmpty() || state.liquid()) return false;
        return state.is(BlockTags.DIRT) || state.is(Blocks.FARMLAND) || state.is(Blocks.GRASS_BLOCK);
    }

    private BlockState groundState(BlockPos pos) {
        if (pos == null || level == null || !level.isLoaded(pos)) return null;
        BlockState state = level.getBlockState(pos);
        if (state.getFluidState().is(FluidTags.WATER) || state.liquid()) {
            return state;
        }
        if (state.isAir() && level.isLoaded(pos.below())) {
            return level.getBlockState(pos.below());
        }
        return state;
    }

    @Override
    public boolean hasWaterNearby(BlockPos center, int horizontalRadius) {
        if (!isLoaded(center)) return false;
        int radius = Math.max(0, Math.min(horizontalRadius, PlacementValidator.WATER_SEARCH_RADIUS));
        int waterBlocks = 0;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                for (int dy = -WATER_VERTICAL_RADIUS; dy <= WATER_VERTICAL_RADIUS; dy++) {
                    BlockPos sample = center.offset(dx, dy, dz);
                    if (!level.isLoaded(sample)) continue;
                    BlockState state = level.getBlockState(sample);
                    if (state.getFluidState().is(FluidTags.WATER)) {
                        waterBlocks++;
                        if (waterBlocks >= MIN_WATER_BLOCKS) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    @Override
    public boolean biomePathContains(BlockPos pos, String token) {
        if (!isLoaded(pos) || token == null) return false;
        String needle = token.toLowerCase(Locale.ROOT);
        net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome> biome = level.getBiome(pos);
        boolean pathMatch = biome.unwrapKey()
                .map(key -> key.location().getPath().toLowerCase(Locale.ROOT).contains(needle))
                .orElse(false);
        if (pathMatch) return true;
        try {
            if ("river".equals(needle)) return biome.is(net.minecraft.tags.BiomeTags.IS_RIVER);
            if ("ocean".equals(needle)) return biome.is(net.minecraft.tags.BiomeTags.IS_OCEAN);
        } catch (RuntimeException ignored) {
            // Tags may be unavailable in data-less test contexts; the biome path check suffices.
        }
        return false;
    }
}

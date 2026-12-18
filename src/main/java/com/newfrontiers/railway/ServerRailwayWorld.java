// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import com.mojang.brigadier.exceptions.CommandSyntaxException;

/**
 * Production terrain sampler.
 *
 * <p>Every sample is guarded by {@link ServerLevel#isLoaded(BlockPos)}. The sampler uses the
 * motion-blocking/no-leaves heightmap and inspects the top block plus the block above it. A top
 * block with a block entity, a non-natural top block, or a non-air block above the surface is
 * reported as an obstruction. This is intentionally conservative: a route never silently replaces a
 * player structure.</p>
 */
public final class ServerRailwayWorld implements RailwayWorld {
    private final MinecraftServer server;

    public ServerRailwayWorld(MinecraftServer server) {
        this.server = server;
    }

    @Override
    public boolean isChunkLoaded(ResourceKey<Level> dimension, BlockPos pos) {
        ServerLevel level = server == null || dimension == null ? null : server.getLevel(dimension);
        return level != null && pos != null && level.isLoaded(pos);
    }

    @Override
    public TerrainSample sample(ResourceKey<Level> dimension, int x, int z) {
        ServerLevel level = server == null || dimension == null ? null : server.getLevel(dimension);
        if (level == null) {
            return TerrainSample.unloaded(x, z);
        }
        int minY = level.getMinBuildHeight();
        BlockPos probe = new BlockPos(x, minY, z);
        if (!level.isLoaded(probe)) {
            return TerrainSample.unloaded(x, z);
        }
        int height = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        int surfaceY = Math.max(minY, height - 1);
        BlockPos surface = new BlockPos(x, surfaceY, z);
        BlockState state = level.getBlockState(surface);
        while (surfaceY > minY && isTechnical(state)) {
            surfaceY--;
            surface = new BlockPos(x, surfaceY, z);
            state = level.getBlockState(surface);
        }
        boolean water = state.liquid() || state.is(Blocks.WATER);
        BlockState above = level.getBlockState(surface.above());
        boolean blockedAbove = !above.isAir() && !above.liquid() && !isTechnical(above);
        boolean obstructed = !water && (state.hasBlockEntity() || !isNatural(state) || blockedAbove);
        return new TerrainSample(x, z, surfaceY, water, obstructed, true);
    }

    private static boolean isTechnical(BlockState state) {
        return state.is(Blocks.BARRIER) || state.is(Blocks.LIGHT) || state.is(Blocks.STRUCTURE_VOID)
                || state.is(Blocks.MOVING_PISTON) || state.is(Blocks.AIR);
    }

    private static boolean isNatural(BlockState state) {
        if (state.isAir() || state.liquid()) {
            return true;
        }
        return state.is(BlockTags.DIRT)
                || state.is(BlockTags.SAND)
                || state.is(BlockTags.SNOW)
                || state.is(BlockTags.BASE_STONE_OVERWORLD)
                || state.is(BlockTags.STONE_BRICKS)
                || state.is(Blocks.GRAVEL)
                || state.is(Blocks.CLAY)
                || state.is(Blocks.MUD)
                || state.is(Blocks.FARMLAND)
                || state.is(Blocks.MOSS_BLOCK)
                || state.is(Blocks.PODZOL)
                || state.is(Blocks.MYCELIUM)
                || state.is(Blocks.SNOW_BLOCK)
                || state.is(Blocks.SANDSTONE)
                || state.is(Blocks.RED_SANDSTONE)
                || state.is(Blocks.TERRACOTTA)
                || state.is(Blocks.DEEPSLATE)
                || state.is(Blocks.CALCITE)
                || state.is(Blocks.TUFF);
    }

    @Override
    public int minBuildHeight(ResourceKey<Level> dimension) {
        ServerLevel level = server == null || dimension == null ? null : server.getLevel(dimension);
        return level == null ? -64 : level.getMinBuildHeight();
    }

    @Override
    public int maxBuildHeight(ResourceKey<Level> dimension) {
        ServerLevel level = server == null || dimension == null ? null : server.getLevel(dimension);
        return level == null ? 320 : level.getMaxBuildHeight();
    }

    @Override
    public String blockIdAt(ResourceKey<Level> dimension, BlockPos pos) {
        ServerLevel level = server == null || dimension == null ? null : server.getLevel(dimension);
        if (level == null || pos == null || !level.isLoaded(pos)) {
            return "";
        }
        BlockState state = level.getBlockState(pos);
        var id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return id == null ? "" : id.toString();
    }

    @Override
    public String blockStateAt(ResourceKey<Level> dimension, BlockPos pos) {
        ServerLevel level = server == null || dimension == null ? null : server.getLevel(dimension);
        if (level == null || pos == null || !level.isLoaded(pos)) {
            return "";
        }
        BlockState state = level.getBlockState(pos);
        var id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        if (id == null) return "";
        var values = state.getValues();
        if (values.isEmpty()) return id.toString();
        StringBuilder out = new StringBuilder(id.toString()).append('[');
        boolean first = true;
        for (var entry : values.entrySet()) {
            if (!first) out.append(',');
            first = false;
            out.append(entry.getKey().getName()).append('=')
                    .append(propertyValue(entry.getKey(), entry.getValue()));
        }
        return out.append(']').toString();
    }

    @SuppressWarnings("unchecked")
    private static <T extends Comparable<T>> String propertyValue(
            net.minecraft.world.level.block.state.properties.Property<T> property, Comparable<?> value) {
        return property.getName((T) value);
    }

    @Override
    public boolean isReplaceable(ResourceKey<Level> dimension, BlockPos pos) {
        ServerLevel level = server == null || dimension == null ? null : server.getLevel(dimension);
        if (level == null || pos == null || !level.isLoaded(pos)) {
            return false;
        }
        BlockState state = level.getBlockState(pos);
        return state.isAir() || state.canBeReplaced() || state.liquid();
    }

    @Override
    public boolean place(ResourceKey<Level> dimension, BlockPos pos, String blockState) {
        ServerLevel level = server == null || dimension == null ? null : server.getLevel(dimension);
        if (level == null || pos == null || blockState == null || !level.isLoaded(pos)) {
            return false;
        }
        try {
            BlockStateParser.BlockResult result = BlockStateParser.parseForBlock(
                    level.holderLookup(Registries.BLOCK), blockState, false);
            if (result == null || result.blockState() == null) {
                return false;
            }
            if (level.getBlockState(pos).equals(result.blockState())) {
                return true;
            }
            return level.setBlock(pos, result.blockState(), Block.UPDATE_ALL);
        } catch (CommandSyntaxException | RuntimeException e) {
            return false;
        }
    }

    @Override
    public boolean hasBlockEntity(ResourceKey<Level> dimension, BlockPos pos) {
        ServerLevel level = server == null || dimension == null ? null : server.getLevel(dimension);
        return level != null && pos != null && level.isLoaded(pos) && level.getBlockEntity(pos) != null;
    }

    @Override
    public boolean matchesState(ResourceKey<Level> dimension, BlockPos pos, String expectedState) {
        if (server == null || dimension == null || pos == null || expectedState == null) return false;
        return new com.newfrontiers.construction.ServerConstructionWorld(server)
                .matchesState(dimension, pos, expectedState);
    }
}

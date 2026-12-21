// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.Container;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;

/**
 * Production {@link ConstructionWorld} over a {@link MinecraftServer}.
 *
 * <p>Every read is guarded by {@link Level#isLoaded(BlockPos)}. Nothing here loads a chunk or
 * accesses a level off-thread.</p>
 */
public final class ServerConstructionWorld implements ConstructionWorld {
    private final MinecraftServer server;

    public ServerConstructionWorld(MinecraftServer server) {
        this.server = server;
    }

    private ServerLevel level(ResourceKey<Level> dimension) {
        return dimension == null ? null : server.getLevel(dimension);
    }

    @Override
    public boolean isChunkLoaded(ResourceKey<Level> dimension, BlockPos pos) {
        ServerLevel level = level(dimension);
        return level != null && pos != null && level.isLoaded(pos);
    }

    @Override
    public BlockKind kindAt(ResourceKey<Level> dimension, BlockPos pos) {
        ServerLevel level = level(dimension);
        if (level == null || pos == null || !level.isLoaded(pos)) {
            return BlockKind.UNLOADED;
        }
        return classify(level.getBlockState(pos));
    }

    private static BlockKind classify(BlockState state) {
        if (state.isAir()) {
            return BlockKind.AIR;
        }
        if (state.liquid()) {
            return BlockKind.FLUID;
        }
        if (state.hasBlockEntity()) {
            return BlockKind.BLOCK_ENTITY;
        }
        if (state.canBeReplaced()) {
            return BlockKind.REPLACEABLE;
        }
        if (state.is(BlockTags.DIRT) || state.is(Blocks.SAND) || state.is(Blocks.RED_SAND)
                || state.is(Blocks.GRAVEL) || state.is(Blocks.SNOW_BLOCK) || state.is(Blocks.CLAY)
                || state.is(Blocks.MUD) || state.is(Blocks.FARMLAND)) {
            return BlockKind.SOFT_NATURAL;
        }
        return BlockKind.SOLID;
    }

    public static BlockKind classifyState(BlockState state) {
        return classify(state);
    }

    @Override
    public boolean isNaturalClearable(ResourceKey<Level> dimension, BlockPos pos) {
        ServerLevel level = level(dimension);
        if (level == null || pos == null || !level.isLoaded(pos)) {
            return false;
        }
        BlockState state = level.getBlockState(pos);
        return isClearableVegetation(state);
    }

    public static boolean isClearableVegetation(BlockState state) {
        if (state.isAir()) {
            return true;
        }
        if (state.liquid()) {
            return false;
        }
        if (state.canBeReplaced()) {
            return true;
        }
        return state.is(BlockTags.LOGS) || state.is(BlockTags.LEAVES)
                || state.is(BlockTags.SAPLINGS) || state.is(BlockTags.FLOWERS);
    }

    @Override
    public boolean isExcavatableNatural(ResourceKey<Level> dimension, BlockPos pos) {
        ServerLevel level = level(dimension);
        if (level == null || pos == null || !level.isLoaded(pos)) return false;
        return excavatableNatural(level.getBlockState(pos));
    }

    public static boolean excavatableNatural(BlockState state) {
        return isClearableVegetation(state)
                || state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.DIRT) || state.is(Blocks.COARSE_DIRT)
                || state.is(Blocks.STONE) || state.is(Blocks.SAND)
                || state.is(Blocks.RED_SAND) || state.is(Blocks.GRAVEL) || state.is(Blocks.CLAY)
                || state.is(Blocks.DEEPSLATE) || state.is(Blocks.MUD) || state.is(Blocks.SNOW_BLOCK)
                || state.is(Blocks.PODZOL) || state.is(Blocks.ANDESITE) || state.is(Blocks.DIORITE)
                || state.is(Blocks.GRANITE) || state.is(Blocks.TUFF) || state.is(Blocks.CALCITE);
    }

    @Override
    public String blockIdAt(ResourceKey<Level> dimension, BlockPos pos) {
        ServerLevel level = level(dimension);
        if (level == null || pos == null || !level.isLoaded(pos)) return "";
        return net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).toString();
    }

    @Override
    public boolean matches(ResourceKey<Level> dimension, BlockPos pos, String expectedState) {        ServerLevel level = level(dimension);
        if (level == null || pos == null || !level.isLoaded(pos) || expectedState == null) {
            return false;
        }
        Optional<Block> expected = parseBlock(level, expectedState);
        return expected.isPresent() && level.getBlockState(pos).getBlock() == expected.get();
    }

    @Override
    public boolean matchesState(ResourceKey<Level> dimension, BlockPos pos, String expectedState) {
        ServerLevel level = level(dimension);
        if (level == null || pos == null || !level.isLoaded(pos) || expectedState == null) {
            return false;
        }
        try {
            BlockStateParser.BlockResult result = BlockStateParser.parseForBlock(
                    level.holderLookup(Registries.BLOCK), expectedState, false);
            if (result == null || result.blockState() == null) {
                return false;
            }
            BlockState actual = level.getBlockState(pos);
            BlockState expected = result.blockState();
            return actual.getBlock() == expected.getBlock()
                    && actual.getValues().equals(expected.getValues());
        } catch (CommandSyntaxException | RuntimeException e) {
            return false;
        }
    }

    @Override
    public boolean matchesAuthoredState(ResourceKey<Level> dimension, BlockPos pos, String expectedState) {
        ServerLevel level = level(dimension);
        if (level == null || pos == null || !level.isLoaded(pos) || expectedState == null) {
            return false;
        }
        try {
            BlockStateParser.BlockResult result = BlockStateParser.parseForBlock(
                    level.holderLookup(Registries.BLOCK), expectedState, false);
            if (result == null || result.blockState() == null) return false;
            BlockState actual = level.getBlockState(pos);
            BlockState expected = result.blockState();
            if (actual.getBlock() != expected.getBlock()) return false;
            int bracket = expectedState.indexOf('[');
            if (bracket < 0 || !expectedState.endsWith("]")) return true;
            String properties = expectedState.substring(bracket + 1, expectedState.length() - 1);
            if (properties.isBlank()) return true;
            for (String pair : properties.split(",")) {
                int equals = pair.indexOf('=');
                if (equals <= 0) continue;
                String name = pair.substring(0, equals).trim();
                String value = pair.substring(equals + 1).trim();
                net.minecraft.world.level.block.state.properties.Property<?> property = null;
                for (var candidate : actual.getProperties()) {
                    if (candidate.getName().equals(name)) {
                        property = candidate;
                        break;
                    }
                }
                if (property == null || !serializedPropertyValue(property, actual).equals(value)) return false;
            }
            return true;
        } catch (CommandSyntaxException | RuntimeException e) {
            return false;
        }
    }

    @Override
    public boolean place(ResourceKey<Level> dimension, BlockPos pos, String blockState) {
        ServerLevel level = level(dimension);
        if (level == null || pos == null || !level.isLoaded(pos) || blockState == null) {
            return false;
        }
        try {
            BlockStateParser.BlockResult result = BlockStateParser.parseForBlock(
                    level.holderLookup(Registries.BLOCK), blockState, false);
            if (result == null || result.blockState() == null) {
                return false;
            }
            return level.setBlock(pos, result.blockState(), Block.UPDATE_ALL);
        } catch (CommandSyntaxException | RuntimeException e) {
            return false;
        }
    }

    @Override
    public MaterialStore materialStore(ResourceKey<Level> dimension, BlockPos pos) {
        ServerLevel level = level(dimension);
        if (level == null || pos == null || !level.isLoaded(pos)) {
            return null;
        }
        var blockEntity = level.getBlockEntity(pos);
        if (blockEntity instanceof Container container) {
            return new ContainerMaterialStore(container);
        }
        if (blockEntity != null) {
            IItemHandler handler = level.getCapability(Capabilities.ItemHandler.BLOCK, pos, null);
            if (handler != null) {
                return new ItemHandlerMaterialStore(handler);
            }
        }
        return null;
    }

    @Override
    public List<BlockPos> supplyContainers(
            ResourceKey<Level> dimension, BlockPos center, int radius, int maxCandidates) {
        ServerLevel level = level(dimension);
        if (level == null || center == null) {
            return List.of();
        }
        int r = Math.max(1, Math.min(radius, MaterialSupply.SUPPLY_RADIUS));
        int cap = Math.max(1, Math.min(maxCandidates, MaterialSupply.MAX_CANDIDATE_CONTAINERS));
        List<BlockPos> found = new ArrayList<>();
        scan:
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                for (int dy = -MaterialSupply.VERTICAL_SEARCH_RADIUS;
                        dy <= MaterialSupply.VERTICAL_SEARCH_RADIUS; dy++) {
                    BlockPos pos = center.offset(dx, dy, dz);
                    if (!level.isLoaded(pos)) {
                        continue; // never force-load chunks while scanning
                    }
                    if (level.getBlockEntity(pos) == null) {
                        continue;
                    }
                    MaterialStore store = materialStore(dimension, pos);
                    if (store == null || !store.accessible()) {
                        continue;
                    }
                    int slots = store.slotCount();
                    if (slots <= 0 || slots > MaterialSupply.MAX_SOURCE_SLOTS) {
                        continue;
                    }
                    found.add(pos);
                    if (found.size() >= cap) {
                        break scan;
                    }
                }
            }
        }
        return List.copyOf(found);
    }

    @Override
    public int minBuildHeight(ResourceKey<Level> dimension) {
        ServerLevel level = level(dimension);
        return level == null ? -64 : level.getMinBuildHeight();
    }

    @Override
    public int maxBuildHeight(ResourceKey<Level> dimension) {
        ServerLevel level = level(dimension);
        return level == null ? 320 : level.getMaxBuildHeight();
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static String serializedPropertyValue(
            net.minecraft.world.level.block.state.properties.Property property, BlockState state) {
        return property.getName(state.getValue(property));
    }

    private static Optional<Block> parseBlock(ServerLevel level, String state) {
        try {
            BlockStateParser.BlockResult result = BlockStateParser.parseForBlock(
                    level.holderLookup(Registries.BLOCK), state, false);
            return result == null || result.blockState() == null
                    ? Optional.empty() : Optional.of(result.blockState().getBlock());
        } catch (CommandSyntaxException | RuntimeException e) {
            return Optional.empty();
        }
    }
}

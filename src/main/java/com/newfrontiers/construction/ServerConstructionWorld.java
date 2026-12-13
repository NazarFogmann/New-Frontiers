package com.newfrontiers.construction;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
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

    @Override
    public boolean matches(ResourceKey<Level> dimension, BlockPos pos, String expectedState) {
        ServerLevel level = level(dimension);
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
    public int minBuildHeight(ResourceKey<Level> dimension) {
        ServerLevel level = level(dimension);
        return level == null ? -64 : level.getMinBuildHeight();
    }

    @Override
    public int maxBuildHeight(ResourceKey<Level> dimension) {
        ServerLevel level = level(dimension);
        return level == null ? 320 : level.getMaxBuildHeight();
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

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.infrastructure;

import com.newfrontiers.construction.BlockKind;
import com.newfrontiers.construction.ConstructionWorld;
import com.newfrontiers.construction.MaterialStore;
import com.newfrontiers.construction.StructureBlueprint;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/** Full post-construction validation of an infrastructure structure. */
public final class InfrastructureValidator {
    private InfrastructureValidator() {
    }

    public record Result(boolean valid, int mismatches, String message) {
        public Result {
            message = message == null ? "" : message;
        }

        public static Result valid(String message) {
            return new Result(true, 0, message);
        }

        public static Result invalid(int mismatches, String message) {
            return new Result(false, mismatches, message);
        }
    }

    public static Result validate(ConstructionWorld world, InfrastructureDefinition definition,
            ResourceKey<Level> dimension, BlockPos origin) {
        if (world == null || definition == null || dimension == null || origin == null) {
            return Result.invalid(0, "validation requires a world, definition, dimension and origin");
        }
        if (!world.isChunkLoaded(dimension, origin)) {
            return Result.invalid(0, "required chunk is not loaded");
        }
        int mismatches = 0;
        for (StructureBlueprint.BlockPlacement block : definition.structure().blocks()) {
            BlockPos position = origin.offset(block.x(), block.y(), block.z());
            if (!world.isChunkLoaded(dimension, position)
                    || !world.matchesState(dimension, position, block.blockState())) {
                mismatches++;
            }
        }
        if (mismatches > 0) {
            return Result.invalid(mismatches, mismatches + " block(s) do not match the definition");
        }
        if (definition.containerOffset() != null) {
            BlockPos container = origin.offset(definition.containerOffset());
            if (!world.isChunkLoaded(dimension, container)) {
                return Result.invalid(0, "container chunk is not loaded");
            }
            MaterialStore store = world.materialStore(dimension, container);
            if (store == null || !store.accessible()) {
                return Result.invalid(0, "required container at " + container.toShortString()
                        + " is missing or inaccessible");
            }
        }
        for (BlockPos offset : definition.functionalOffsets()) {
            BlockPos position = origin.offset(offset);
            if (!world.isChunkLoaded(dimension, position)
                    || world.kindAt(dimension, position) != BlockKind.BLOCK_ENTITY) {
                return Result.invalid(0, "required functional block at " + position.toShortString()
                        + " is missing");
            }
        }
        return Result.valid("all blocks and functional requirements validated");
    }
}

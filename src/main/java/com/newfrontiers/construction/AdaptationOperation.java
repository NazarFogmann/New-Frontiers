// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

/**
 * One persisted terrain-adaptation block operation planned before construction starts.
 *
 * <p>Coordinates are local to the project origin in the already-rotated footprint coordinate
 * space. Foundation fill blocks consume real materials; {@code minecraft:air} operations clear
 * natural vegetation without material cost.</p>
 */
public record AdaptationOperation(int x, int y, int z, String blockState) {
    public AdaptationOperation {
        if (blockState == null || blockState.isBlank()) {
            throw new IllegalArgumentException("adaptation block state must not be empty");
        }
        blockState = blockState.trim();
    }

    public BlockPos offset(BlockPos origin) {
        return origin.offset(x, y, z);
    }

    public boolean isClear() {
        return StructureBlueprint.isAirState(blockState);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putIntArray("pos", new int[] {x, y, z});
        tag.putString("block", blockState);
        return tag;
    }

    public static AdaptationOperation fromTag(CompoundTag tag) throws ConstructionDataException {
        if (tag == null || !tag.contains("pos", Tag.TAG_INT_ARRAY)) {
            throw new ConstructionDataException("adaptation operation is missing pos");
        }
        int[] pos = tag.getIntArray("pos");
        if (pos.length != 3) {
            throw new ConstructionDataException("adaptation operation pos must have 3 entries");
        }
        String block = tag.getString("block");
        if (block == null || block.isBlank()) {
            throw new ConstructionDataException("adaptation operation block is empty");
        }
        try {
            return new AdaptationOperation(pos[0], pos[1], pos[2], block);
        } catch (RuntimeException e) {
            throw new ConstructionDataException("malformed adaptation operation: " + e.getMessage(), e);
        }
    }
}

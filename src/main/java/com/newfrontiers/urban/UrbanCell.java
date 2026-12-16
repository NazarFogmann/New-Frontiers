// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.urban;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;

/** One bounded terrain survey sample. Unloaded samples are explicitly unknown. */
public record UrbanCell(int x, int z, int groundY, boolean loaded, boolean buildable, boolean water, int slope) {
    public UrbanCell {
        if (groundY < -2048 || groundY > 4096) {
            throw new IllegalArgumentException("invalid ground height");
        }
        if (!loaded) {
            buildable = false;
            water = false;
            slope = 0;
        }
        if (!buildable) {
            water = loaded && water;
        }
    }

    public BlockPos centerPos(int y) {
        return new BlockPos(x, y, z);
    }

    public boolean flatEnough(int maxSlope) {
        return loaded && buildable && !water && slope <= maxSlope;
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("x", x);
        tag.putInt("z", z);
        tag.putInt("groundY", groundY);
        tag.putBoolean("loaded", loaded);
        tag.putBoolean("buildable", buildable);
        tag.putBoolean("water", water);
        tag.putInt("slope", slope);
        return tag;
    }

    public static UrbanCell fromTag(CompoundTag tag) {
        if (tag == null) {
            throw new IllegalArgumentException("urban cell is missing");
        }
        try {
            return new UrbanCell(tag.getInt("x"), tag.getInt("z"), tag.getInt("groundY"),
                    tag.getBoolean("loaded"), tag.getBoolean("buildable"), tag.getBoolean("water"),
                    tag.getInt("slope"));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("malformed urban cell: " + e.getMessage(), e);
        }
    }
}

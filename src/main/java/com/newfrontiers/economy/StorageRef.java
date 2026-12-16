// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy;

import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/** Persistent description of a physical storage location. It contains no live inventory object. */
public record StorageRef(ResourceKey<Level> dimension, BlockPos position, String label) {
    public StorageRef {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(position, "position");
        label = label == null ? "" : label.trim();
    }
}

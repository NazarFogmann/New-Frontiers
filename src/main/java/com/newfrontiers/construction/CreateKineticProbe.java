// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import java.lang.reflect.Method;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * Version-isolated kinetic-speed probe for Create block entities.
 *
 * <p>Create does not publish a stable integration API for kinetic speed. This adapter therefore
 * uses a single, documented reflective call to the public {@code getSpeed()} method on a block
 * entity whose class is in the {@code com.simibubi.create} namespace. Any failure returns
 * {@link Float#NaN}, which the farm monitor reports as "power unknown" rather than inventing
 * production. The core mod never references a Create class at compile time.</p>
 */
public final class CreateKineticProbe {
    private CreateKineticProbe() {
    }

    public static float speedAt(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null || !level.isLoaded(pos)) {
            return Float.NaN;
        }
        BlockEntity blockEntity = level.getBlockEntity(pos);
        if (blockEntity == null
                || !blockEntity.getClass().getName().startsWith("com.simibubi.create")) {
            return Float.NaN;
        }
        try {
            Method method = blockEntity.getClass().getMethod("getSpeed");
            Object value = method.invoke(blockEntity);
            if (value instanceof Number number) {
                return number.floatValue();
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // Unsupported Create version or non-kinetic block entity: report unknown power.
        }
        return Float.NaN;
    }
}

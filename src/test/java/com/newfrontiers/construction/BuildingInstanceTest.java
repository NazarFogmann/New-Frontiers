// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class BuildingInstanceTest {
    @Test
    void roundTripPreservesIdentityAndLocation() throws Exception {
        BuildingInstance original = new BuildingInstance(UUID.randomUUID(), UUID.randomUUID(),
                ResourceLocation.parse("newfrontiers:frontier_house"), Level.OVERWORLD,
                new BlockPos(-84, 72, 8), 1234L);
        assertEquals(original, BuildingInstance.fromTag(original.toTag()));
    }
}

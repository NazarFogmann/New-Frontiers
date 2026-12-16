// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

class BlueprintRotationTest {
    @Test
    void coordinatesRotateClockwiseAndSwapDimensions() {
        int[] p = BlueprintRotation.rotateOffset(0, 1, 0, 3, 5, 1);
        assertEquals(List.of(4, 1, 0), List.of(p[0], p[1], p[2]));
        int[] back = BlueprintRotation.rotateOffset(p[0], p[1], p[2], 5, 3, 3);
        assertEquals(List.of(0, 1, 0), List.of(back[0], back[1], back[2]));
        assertEquals(5, BlueprintRotation.rotatedWidth(3, 5, 1));
        assertEquals(3, BlueprintRotation.rotatedDepth(3, 5, 1));
    }

    @Test
    void blockStatesRotateFacingAxisDirectionKeysAndCreateTrackShape() {
        assertEquals("minecraft:oak_stairs[facing=east,half=bottom,shape=straight]",
                BlueprintRotation.rotateState(
                        "minecraft:oak_stairs[facing=north,half=bottom,shape=straight]", 1));
        assertEquals("minecraft:oak_log[axis=z]",
                BlueprintRotation.rotateState("minecraft:oak_log[axis=x]", 1));
        assertEquals("minecraft:oak_fence[east=true,north=true,south=false,west=false]",
                BlueprintRotation.rotateState(
                        "minecraft:oak_fence[east=false,north=true,south=false,west=true]", 1));
        assertEquals("create:track[shape=zo,turn=false,waterlogged=false]",
                BlueprintRotation.rotateState("create:track[shape=xo,turn=false,waterlogged=false]", 1));
        String original = "minecraft:oak_door[facing=west,half=lower,hinge=left]";
        String four = BlueprintRotation.rotateState(BlueprintRotation.rotateState(
                BlueprintRotation.rotateState(BlueprintRotation.rotateState(original, 1), 1), 1), 1);
        assertEquals(original, four);
    }

    @Test
    void constructionProjectRotationPersistsBackwardsCompatible() throws Exception {
        UUID id = UUID.randomUUID();
        ConstructionProject legacy = new ConstructionProject(id, id, net.minecraft.resources.ResourceLocation.parse("newfrontiers:x"),
                net.minecraft.world.level.Level.OVERWORLD, new BlockPos(1, 2, 3), new BlockPos(4, 5, 6),
                ProjectStatus.PLANNED, 0, Map.of(), Map.of(), 1L, 1L, "legacy", 10);
        CompoundTag legacyTag = legacy.toTag();
        legacyTag.remove("rotation");
        ConstructionProject loadedLegacy = ConstructionProject.fromTag(legacyTag);
        assertEquals(0, loadedLegacy.rotation());
        ConstructionProject rotated = legacy.withRotation(3);
        assertEquals(3, ConstructionProject.fromTag(rotated.toTag()).rotation());
    }
}

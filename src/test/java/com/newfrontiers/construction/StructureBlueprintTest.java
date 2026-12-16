// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import net.minecraft.core.Vec3i;
import org.junit.jupiter.api.Test;

class StructureBlueprintTest {
    @Test
    void expandsBoxAndOrdersByLayerThenXThenZ() {
        StructureBlueprint blueprint = new StructureBlueprint(new Vec3i(2, 2, 2), List.of(
                new StructureBlueprint.Operation(0, 0, 0, 1, 1, 1, "minecraft:oak_planks", false)));
        assertEquals(8, blueprint.blocks().size());
        assertEquals(0, blueprint.blocks().get(0).y());
        assertEquals(1, blueprint.blocks().get(7).y());
    }

    @Test
    void hollowSkipsInterior() {
        StructureBlueprint blueprint = new StructureBlueprint(new Vec3i(3, 3, 3), List.of(
                new StructureBlueprint.Operation(0, 0, 0, 2, 2, 2, "minecraft:stone", true)));
        assertEquals(26, blueprint.blocks().size());
    }

    @Test
    void laterOperationOverridesEarlierAtSamePosition() {
        StructureBlueprint blueprint = new StructureBlueprint(new Vec3i(1, 1, 1), List.of(
                new StructureBlueprint.Operation(0, 0, 0, 0, 0, 0, "minecraft:stone", false),
                new StructureBlueprint.Operation(0, 0, 0, 0, 0, 0, "minecraft:glass", false)));
        assertEquals(1, blueprint.blocks().size());
        assertEquals("minecraft:glass", blueprint.blocks().get(0).blockState());
    }

    @Test
    void rejectsOutOfBoundsAndOversizedStructures() {
        assertThrows(IllegalArgumentException.class, () -> new StructureBlueprint(
                new Vec3i(1, 1, 1),
                List.of(new StructureBlueprint.Operation(0, 0, 0, 1, 0, 0, "minecraft:stone", false))));
        assertThrows(IllegalArgumentException.class, () -> new StructureBlueprint(
                new Vec3i(65, 1, 1), List.of()));
    }

    @Test
    void classifiesPlacementStates() {
        assertEquals("create:shaft", StructureBlueprint.itemIdFor("create:shaft[axis=z]"));
        assertTrue(StructureBlueprint.isAirState("minecraft:air"));
        assertFalse(StructureBlueprint.isAirState("minecraft:oak_planks"));
        assertTrue(StructureBlueprint.isFluidState("minecraft:water[level=0]"));
        assertTrue(StructureBlueprint.isFluidState("minecraft:lava"));
        assertFalse(StructureBlueprint.isFluidState("minecraft:oak_planks"));
    }
}

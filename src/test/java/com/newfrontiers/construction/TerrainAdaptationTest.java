// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.settlement.SettlementStage;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

class TerrainAdaptationTest {
    private static final ResourceLocation ID = ResourceLocation.parse("newfrontiers:test_house");

    private static BuildingDefinition definition(int width, int height, int depth) {
        StructureBlueprint structure = new StructureBlueprint(new Vec3i(width, height, depth), List.of(
                new StructureBlueprint.Operation(0, 0, 0, width - 1, 0, depth - 1,
                        "minecraft:oak_planks", false)));
        return new BuildingDefinition(ID, "Test", "", SettlementStage.CAMP, Set.of(), Set.of(), structure,
                Map.of(ItemResource.of(ResourceLocation.parse("minecraft:oak_planks")), 1),
                BuildingCategory.HOUSING, PlacementPolicy.AIR_ONLY, "", true, false, null, "test", 1, 10,
                new BlockPos(width / 2, 1, 0), List.of(), 1, 0, "residential", null);
    }

    @Test
    void flatTerrainNeedsNoAdaptation() {
        FakeWorld world = new FakeWorld();
        for (int x = -4; x <= 6; x++) {
            for (int z = -4; z <= 6; z++) {
                world.ground(x, z, 63);
            }
        }
        TerrainAdaptation.Plan plan = TerrainAdaptation.plan(new BlockPos(0, 64, 0), new Vec3i(5, 3, 5),
                0, definition(5, 3, 5), world, TerrainAdaptation.MAX_FOUNDATION_DEPTH, false);
        assertTrue(plan.valid(), plan.rejectionReason());
        assertEquals(0, plan.foundationBlocks());
        assertEquals(0, plan.operations().size());
    }

    @Test
    void unevenTerrainPlansFoundationMaterial() {
        FakeWorld world = new FakeWorld();
        for (int x = -4; x <= 6; x++) {
            for (int z = -4; z <= 6; z++) {
                int y = (x < 2) ? 62 : 63;
                world.ground(x, z, y);
            }
        }
        TerrainAdaptation.Plan plan = TerrainAdaptation.plan(new BlockPos(0, 64, 0), new Vec3i(5, 3, 5),
                0, definition(5, 3, 5), world, TerrainAdaptation.MAX_FOUNDATION_DEPTH, false);
        assertTrue(plan.valid(), plan.rejectionReason());
        assertTrue(plan.foundationBlocks() > 0);
        assertEquals(plan.foundationBlocks(), plan.operations().stream()
                .filter(op -> !op.isClear()).count());
        ItemResource cobble = ItemResource.of(ResourceLocation.parse("minecraft:cobblestone"));
        assertEquals(plan.foundationBlocks(), plan.materials().get(cobble));
        assertEquals(62, plan.minGroundY());
        assertEquals(63, plan.maxGroundY());
    }

    @Test
    void rejectsTerrainIntrudingIntoFootprintAndDeepDrop() {
        FakeWorld world = new FakeWorld();
        for (int x = -4; x <= 6; x++) {
            for (int z = -4; z <= 6; z++) {
                world.ground(x, z, 63);
            }
        }
        world.put(new BlockPos(1, 64, 1), BlockKind.SOLID);
        TerrainAdaptation.Plan blocked = TerrainAdaptation.plan(new BlockPos(0, 64, 0), new Vec3i(5, 3, 5),
                0, definition(5, 3, 5), world, TerrainAdaptation.MAX_FOUNDATION_DEPTH, false);
        assertFalse(blocked.valid());

        FakeWorld cliff = new FakeWorld();
        for (int x = -4; x <= 6; x++) {
            for (int z = -4; z <= 6; z++) {
                cliff.ground(x, z, 40);
            }
        }
        TerrainAdaptation.Plan tooDeep = TerrainAdaptation.plan(new BlockPos(0, 64, 0), new Vec3i(5, 3, 5),
                0, definition(5, 3, 5), cliff, 3, false);
        assertFalse(tooDeep.valid());
    }

    private static final class FakeWorld implements SiteWorld {
        private final Map<Long, BlockKind> kinds = new HashMap<>();

        void ground(int x, int z, int y) {
            put(new BlockPos(x, y, z), BlockKind.SOLID);
            for (int above = y + 1; above <= y + 20; above++) {
                put(new BlockPos(x, above, z), BlockKind.AIR);
            }
        }

        void put(BlockPos pos, BlockKind kind) {
            kinds.put(pos.asLong(), kind);
        }

        @Override
        public BlockKind kindAt(BlockPos pos) {
            return kinds.getOrDefault(pos.asLong(), BlockKind.UNLOADED);
        }

        @Override
        public int minBuildHeight() {
            return -64;
        }

        @Override
        public int maxBuildHeight() {
            return 320;
        }
    }
}

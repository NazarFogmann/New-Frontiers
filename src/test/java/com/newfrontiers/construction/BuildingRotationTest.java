// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class BuildingRotationTest {
    @Test
    void buildingInstanceRotationRoundTripsAndDefaultsLegacyTagsToZero() throws Exception {
        UUID id = UUID.randomUUID();
        UUID settlement = UUID.randomUUID();
        ResourceLocation buildingId = ResourceLocation.parse("newfrontiers:frontier_house");
        BuildingInstance legacy = new BuildingInstance(id, settlement, buildingId, Level.OVERWORLD,
                new BlockPos(1, 64, 2), 100L);
        assertEquals(0, legacy.rotation());
        assertEquals(legacy, BuildingInstance.fromTag(legacy.toTag()));

        BuildingInstance rotated = legacy.withRotation(3);
        assertEquals(3, rotated.rotation());
        CompoundTag tag = rotated.toTag();
        assertEquals(3, tag.getInt("rotation"));
        assertEquals(rotated, BuildingInstance.fromTag(tag));

        CompoundTag legacyTag = tag.copy();
        legacyTag.remove("rotation");
        assertEquals(0, BuildingInstance.fromTag(legacyTag).rotation());

        // Out-of-range persisted rotations are normalized by the record constructor.
        CompoundTag outOfRange = tag.copy();
        outOfRange.putInt("rotation", 7);
        assertEquals(3, BuildingInstance.fromTag(outOfRange).rotation());
        outOfRange.putInt("rotation", -1);
        assertEquals(3, BuildingInstance.fromTag(outOfRange).rotation());
        assertEquals(0, rotated.withRotation(4).rotation());
    }

    private static BuildingDefinition definition() {
        StructureBlueprint structure = new StructureBlueprint(new Vec3i(2, 1, 1), List.of(
                new StructureBlueprint.Operation(1, 0, 0, 1, 0, 0, "minecraft:oak_planks", false)));
        return new BuildingDefinition(ResourceLocation.parse("newfrontiers:test_rotated_house"),
                "Rotated House", "", SettlementStage.CAMP, Set.of(), Set.of(),
                structure, Map.of(ItemResource.parse("minecraft:oak_planks"), 1),
                BuildingCategory.HOUSING, PlacementPolicy.AIR_ONLY, "", true, false, null,
                "test", 1, 100);
    }

    @Test
    void projectCompletionPreservesProjectRotation() throws Exception {
        ItemResource planks = ItemResource.parse("minecraft:oak_planks");
        BuildingDefinition definition = definition();
        BuildingRegistry registry = BuildingRegistry.of(Map.of(definition.id(), definition));
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID settlementId = UUID.randomUUID();
        data.add(new SettlementRecord(settlementId, "RotationTown", "newfrontiers:north_american",
                "newfrontiers:new_world_union", Level.OVERWORLD, BlockPos.ZERO, SettlementStage.CAMP, 1, 0L));
        ConstructionProject project = new ConstructionProject(UUID.randomUUID(), settlementId,
                definition.id(), Level.OVERWORLD, new BlockPos(10, 64, 10), new BlockPos(0, 64, 0),
                ProjectStatus.READY, 0, Map.of(planks, 1), Map.of(), 0, 0, "", 100,
                false, List.of(), 1, List.of());
        data.addProject(project);
        InMemoryMaterialStore store = new InMemoryMaterialStore().add(planks, 1);
        ConstructionWorld world = new SimpleWorld(store);

        ProjectExecutor.StepResult result = new ProjectExecutor().step(data, world, registry, project, 100, 8);

        assertTrue(result.completed());
        assertEquals(1, data.buildings().size());
        assertEquals(1, data.buildings().getFirst().rotation());
    }

    private static final class SimpleWorld implements ConstructionWorld {
        private final Map<Long, String> blocks = new HashMap<>();
        private final MaterialStore store;

        private SimpleWorld(MaterialStore store) {
            this.store = store;
        }

        @Override
        public boolean isChunkLoaded(ResourceKey<Level> dimension, BlockPos pos) {
            return true;
        }

        @Override
        public BlockKind kindAt(ResourceKey<Level> dimension, BlockPos pos) {
            String state = blocks.get(pos.asLong());
            if (state == null || StructureBlueprint.isAirState(state)) {
                return BlockKind.AIR;
            }
            return BlockKind.SOLID;
        }

        @Override
        public boolean matches(ResourceKey<Level> dimension, BlockPos pos, String expectedState) {
            String state = blocks.get(pos.asLong());
            return state != null && StructureBlueprint.itemIdFor(state)
                    .equals(StructureBlueprint.itemIdFor(expectedState));
        }

        @Override
        public boolean place(ResourceKey<Level> dimension, BlockPos pos, String blockState) {
            blocks.put(pos.asLong(), blockState);
            return true;
        }

        @Override
        public MaterialStore materialStore(ResourceKey<Level> dimension, BlockPos pos) {
            return store;
        }

        @Override
        public int minBuildHeight(ResourceKey<Level> dimension) {
            return -64;
        }

        @Override
        public int maxBuildHeight(ResourceKey<Level> dimension) {
            return 320;
        }
    }
}

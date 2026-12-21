// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ProjectExecutorTest {
    private static final ResourceLocation BUILDING_ID = id("newfrontiers:test_house");
    private static final ItemResource PLANKS = ItemResource.of(id("minecraft:oak_planks"));
    private static final ItemResource COBBLESTONE = ItemResource.of(id("minecraft:cobblestone"));
    private static final ResourceLocation TERRAIN_WORKS_ID = id("newfrontiers:terrain_works");
    private static final ResourceKey<Level> DIMENSION = Level.OVERWORLD;
    private static final UUID SETTLEMENT_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");

    private NewFrontiersWorldData data;
    private FakeWorld world;
    private InMemoryMaterialStore store;
    private BuildingRegistry registry;
    private ProjectExecutor executor;

    private static ResourceLocation id(String value) {
        return ResourceLocation.parse(value);
    }

    @BeforeEach
    void setUp() throws SettlementDataException {
        data = NewFrontiersWorldData.empty();
        data.add(new SettlementRecord(SETTLEMENT_ID, "Test", "newfrontiers:north_american",
                "newfrontiers:new_world_union", DIMENSION, BlockPos.ZERO, SettlementStage.CAMP, 1, 0));
        world = new FakeWorld();
        store = new InMemoryMaterialStore();
        registry = BuildingRegistry.of(Map.of(BUILDING_ID, definition()));
        executor = new ProjectExecutor();
    }

    private static BuildingDefinition definition() {
        StructureBlueprint structure = new StructureBlueprint(new Vec3i(2, 1, 1), List.of(
                new StructureBlueprint.Operation(0, 0, 0, 1, 0, 0, "minecraft:oak_planks", false)));
        return new BuildingDefinition(BUILDING_ID, "Test House", "", SettlementStage.CAMP,
                Set.of(), Set.of(id("newfrontiers:new_world_union")), structure,
                Map.of(PLANKS, 2), BuildingCategory.HOUSING, PlacementPolicy.AIR_ONLY, "", true,
                false, null, "test", 1, 100);
    }

    private ConstructionProject project(ProjectStatus status, int blockIndex, int consumed) throws SettlementDataException {
        Map<ItemResource, Integer> consumedMap = consumed == 0 ? Map.of() : Map.of(PLANKS, consumed);
        ConstructionProject project = new ConstructionProject(UUID.randomUUID(), SETTLEMENT_ID,
                BUILDING_ID, DIMENSION, new BlockPos(10, 64, 10), new BlockPos(0, 64, 0),
                status, blockIndex, Map.of(PLANKS, 2), consumedMap, 0, 0, "", 100);
        data.addProject(project);
        world.store = store;
        return project;
    }

    @Test
    void buildsToCompletionAndConsumesExactMaterials() throws Exception {
        store.add(PLANKS, 2);
        ConstructionProject project = project(ProjectStatus.READY, 0, 0);

        ProjectExecutor.StepResult result = executor.step(data, world, registry, project, 100, 8);

        assertTrue(result.completed());
        assertEquals(ProjectStatus.COMPLETED, result.project().status());
        assertEquals(2, result.project().blockIndex());
        assertEquals(2, result.project().consumedMaterials().get(PLANKS));
        assertEquals(0, store.count(PLANKS));
        assertEquals(1, data.buildings().size());
    }

    @Test
    void insufficientMaterialsStopsWithoutFabrication() throws Exception {
        store.add(PLANKS, 1);
        ConstructionProject project = project(ProjectStatus.READY, 0, 0);

        ProjectExecutor.StepResult result = executor.step(data, world, registry, project, 100, 8);

        assertFalse(result.completed());
        assertTrue(result.waitingForMaterials());
        assertEquals(ProjectStatus.WAITING_FOR_MATERIALS, result.project().status());
        assertEquals(1, result.project().blockIndex());
        assertEquals(1, result.project().consumedMaterials().get(PLANKS));
        assertEquals(0, store.count(PLANKS));
        assertTrue(data.buildings().isEmpty());
    }

    @Test
    void restartRecoveryDoesNotDuplicateAlreadyPlacedBlocks() throws Exception {
        world.blocks.put(new BlockPos(10, 64, 10).asLong(), "minecraft:oak_planks");
        store.add(PLANKS, 1);
        ConstructionProject project = project(ProjectStatus.IN_PROGRESS, 0, 0);

        ProjectExecutor.StepResult result = executor.step(data, world, registry, project, 100, 8);

        assertTrue(result.completed());
        assertEquals(1, result.project().consumedMaterials().get(PLANKS));
        assertEquals(0, store.count(PLANKS));
    }

    @Test
    void completedProjectIsIdempotent() throws Exception {
        store.add(PLANKS, 2);
        ConstructionProject project = project(ProjectStatus.READY, 0, 0);
        ConstructionProject completed = executor.step(data, world, registry, project, 100, 8).project();

        ProjectExecutor.StepResult again = executor.step(data, world, registry, completed, 101, 8);

        assertTrue(again.completed());
        assertEquals(0, again.placed());
        assertEquals(0, store.count(PLANKS));
        assertEquals(1, data.buildings().size());
    }

    @Test
    void missingDefinitionPreservesProject() throws Exception {
        store.add(PLANKS, 2);
        ConstructionProject project = project(ProjectStatus.READY, 0, 0);
        BuildingRegistry empty = BuildingRegistry.of(Map.of());

        ProjectExecutor.StepResult result = executor.step(data, world, empty, project, 100, 8);

        assertTrue(result.blocked());
        assertEquals(ProjectStatus.READY, result.project().status());
        assertTrue(result.message().contains("definition unavailable"));
        assertTrue(data.project(project.id()).isPresent());
    }

    @Test
    void unloadedChunkPausesWithoutConsumption() throws Exception {
        store.add(PLANKS, 2);
        ConstructionProject project = project(ProjectStatus.READY, 0, 0);
        world.loaded = false;

        ProjectExecutor.StepResult result = executor.step(data, world, registry, project, 100, 8);

        assertTrue(result.blocked());
        assertEquals(2, store.count(PLANKS));
        assertEquals(0, result.project().blockIndex());
    }

    @Test
    void failedPlacementRefundsMaterial() throws Exception {
        store.add(PLANKS, 2);
        ConstructionProject project = project(ProjectStatus.READY, 0, 0);
        world.failAt = new BlockPos(11, 64, 10);

        ProjectExecutor.StepResult result = executor.step(data, world, registry, project, 100, 8);

        assertTrue(result.blocked());
        assertEquals(1, result.project().blockIndex());
        assertEquals(1, result.project().consumedMaterials().get(PLANKS));
        assertEquals(1, store.count(PLANKS));
    }

    @Test
    void inaccessibleMaterialStoreWaitsForMaterials() throws Exception {
        store.add(PLANKS, 2);
        ConstructionProject project = project(ProjectStatus.READY, 0, 0);
        store.setAccessible(false);

        ProjectExecutor.StepResult result = executor.step(data, world, registry, project, 100, 8);

        assertTrue(result.waitingForMaterials());
        assertEquals(2, store.snapshot().values().stream().mapToInt(Integer::intValue).sum());
    }

    @Test
    void cancelledProjectDoesNotAdvance() throws Exception {
        store.add(PLANKS, 2);
        ConstructionProject project = project(ProjectStatus.CANCELLED, 0, 0);

        ProjectExecutor.StepResult result = executor.step(data, world, registry, project, 100, 8);

        assertFalse(result.completed());
        assertEquals(2, store.count(PLANKS));
    }

    private static BuildingDefinition terrainWorksDefinition() {
        StructureBlueprint structure = new StructureBlueprint(new Vec3i(1, 2, 1), List.of(
                new StructureBlueprint.Operation(0, 1, 0, 0, 1, 0, "minecraft:air", false)));
        return new BuildingDefinition(TERRAIN_WORKS_ID, "Terrain Works", "", SettlementStage.CAMP,
                Set.of(), Set.of(id("newfrontiers:new_world_union")), structure, Map.of(),
                BuildingCategory.INFRASTRUCTURE, PlacementPolicy.AIR_ONLY, "", false,
                false, null, "test", 1, 1000);
    }

    private ConstructionProject adaptationProject(ResourceLocation definitionId, ItemResource material)
            throws SettlementDataException {
        ConstructionProject project = new ConstructionProject(UUID.randomUUID(), SETTLEMENT_ID,
                definitionId, DIMENSION, new BlockPos(10, 64, 10), new BlockPos(0, 64, 0),
                ProjectStatus.READY, 0, Map.of(material, 1), Map.of(), 0, 0, "", 100,
                false, List.of(), 0,
                List.of(new AdaptationOperation(0, 0, 0, "minecraft:cobblestone")));
        data.addProject(project);
        world.store = store;
        return project;
    }

    @Test
    void terrainWorksFillMayReplaceNaturalStoneAfterRoadCut() throws Exception {
        BlockPos natural = new BlockPos(10, 64, 10);
        world.blocks.put(natural.asLong(), "minecraft:stone");
        world.natural.add(natural.asLong());
        store.add(COBBLESTONE, 1);
        BuildingRegistry mixed = BuildingRegistry.of(Map.of(BUILDING_ID, definition(),
                TERRAIN_WORKS_ID, terrainWorksDefinition()));
        ConstructionProject project = adaptationProject(TERRAIN_WORKS_ID, COBBLESTONE);

        ProjectExecutor.StepResult result = executor.step(data, world, mixed, project, 100, 8);

        assertTrue(result.completed());
        assertEquals("minecraft:cobblestone", world.blocks.get(natural.asLong()));
        assertEquals(0, store.count(COBBLESTONE));
    }

    @Test
    void ordinaryBuildingStillCannotFillOverNaturalStone() throws Exception {
        BlockPos natural = new BlockPos(10, 64, 10);
        world.blocks.put(natural.asLong(), "minecraft:stone");
        world.natural.add(natural.asLong());
        store.add(COBBLESTONE, 1);
        ConstructionProject project = adaptationProject(BUILDING_ID, COBBLESTONE);

        ProjectExecutor.StepResult result = executor.step(data, world, registry, project, 100, 8);

        assertTrue(result.blocked());
        assertTrue(result.message().contains("fill blocked by SOLID"));
        assertEquals("minecraft:stone", world.blocks.get(natural.asLong()));
        assertEquals(1, store.count(COBBLESTONE));
    }

    @Test
    void farmWaterSourceIsPlacedAfterCompletionWithoutMaterialCost() throws Exception {
        store.add(PLANKS, 1);
        ConstructionProject project = project(ProjectStatus.READY, 0, 0);
        BuildingDefinition farm = new BuildingDefinition(BUILDING_ID, "Test Farm", "",
                SettlementStage.CAMP, Set.of(), Set.of(id("newfrontiers:new_world_union")),
                new StructureBlueprint(new Vec3i(3, 1, 1), List.of(
                        new StructureBlueprint.Operation(0, 0, 0, 0, 0, 0, "minecraft:oak_planks", false))),
                Map.of(PLANKS, 1), BuildingCategory.AGRICULTURE,
                PlacementPolicy.AIR_ONLY, "farm", true, false,
                new BuildingDefinition.FarmSpec(new BlockPos(0, 0, 0), List.of(),
                        Set.of(), List.of(), new BlockPos(2, 0, 0)),
                "test", 1, 80);
        BuildingRegistry farmRegistry = BuildingRegistry.of(Map.of(BUILDING_ID, farm));

        ProjectExecutor.StepResult result = executor.step(data, world, farmRegistry, project, 100, 8);

        assertTrue(result.completed());
        assertEquals("minecraft:water",
                world.blocks.get(new BlockPos(12, 64, 10).asLong()));
        assertEquals(0, store.count(PLANKS));
    }

    @Test
    void rotatedFarmPlacesWaterAndOutputAtRotatedOffsets() throws Exception {
        store.add(PLANKS, 1);
        BuildingDefinition farm = new BuildingDefinition(BUILDING_ID, "Test Farm", "",
                SettlementStage.CAMP, Set.of(), Set.of(id("newfrontiers:new_world_union")),
                new StructureBlueprint(new Vec3i(3, 1, 1), List.of(
                        new StructureBlueprint.Operation(0, 0, 0, 0, 0, 0, "minecraft:oak_planks", false))),
                Map.of(PLANKS, 1), BuildingCategory.AGRICULTURE,
                PlacementPolicy.AIR_ONLY, "farm", true, false,
                new BuildingDefinition.FarmSpec(new BlockPos(0, 0, 0), List.of(new BlockPos(2, 0, 0)),
                        Set.of(), List.of(), new BlockPos(2, 0, 0)),
                "test", 1, 80);
        BuildingRegistry farmRegistry = BuildingRegistry.of(Map.of(BUILDING_ID, farm));
        ConstructionProject rotated = new ConstructionProject(UUID.randomUUID(), SETTLEMENT_ID,
                BUILDING_ID, DIMENSION, new BlockPos(10, 64, 10), new BlockPos(0, 64, 0),
                ProjectStatus.READY, 0, Map.of(PLANKS, 1), Map.of(), 0, 0, "", 100,
                false, List.of(), 1, List.of());
        data.addProject(rotated);
        world.store = store;

        ProjectExecutor.StepResult result = executor.step(
                data, world, farmRegistry, rotated, 100, 8);

        assertTrue(result.completed());
        assertEquals("minecraft:water", world.blocks.get(new BlockPos(10, 64, 12).asLong()));
        assertEquals(1, data.farms().size());
        assertEquals(1, data.farms().getFirst().rotation());
        assertEquals(new BlockPos(10, 64, 10), data.farms().getFirst().outputPos());
    }

    @Test
    void materialFreeIncrementalSiteworkCompletesWithoutContainerOrStock() throws Exception {
        BlockPos natural = new BlockPos(10, 64, 10);
        world.blocks.put(natural.asLong(), "minecraft:stone");
        world.natural.add(natural.asLong());
        world.store = null;
        BuildingRegistry mixed = BuildingRegistry.of(Map.of(TERRAIN_WORKS_ID, terrainWorksDefinition()));
        ConstructionProject project = new ConstructionProject(UUID.randomUUID(), SETTLEMENT_ID,
                TERRAIN_WORKS_ID, DIMENSION, new BlockPos(10, 64, 10), new BlockPos(0, 64, 0),
                ProjectStatus.READY, 0, Map.of(), Map.of(), 0, 0, "incremental preparation", 100,
                true, List.of(), 0,
                List.of(new AdaptationOperation(0, 0, 0, "minecraft:cobblestone")));
        data.addProject(project);

        ProjectExecutor.StepResult result = executor.step(data, world, mixed, project, 100, 8);

        assertTrue(result.completed());
        assertEquals("minecraft:cobblestone", world.blocks.get(natural.asLong()));
    }

    @Test
    void materialFreeIncrementalSiteworkNeverClearsNonNaturalBuildings() throws Exception {
        BlockPos built = new BlockPos(10, 64, 10);
        world.blocks.put(built.asLong(), "minecraft:stone_bricks");
        world.store = null;
        BuildingRegistry mixed = BuildingRegistry.of(Map.of(TERRAIN_WORKS_ID, terrainWorksDefinition()));
        ConstructionProject project = new ConstructionProject(UUID.randomUUID(), SETTLEMENT_ID,
                TERRAIN_WORKS_ID, DIMENSION, new BlockPos(10, 64, 10), new BlockPos(0, 64, 0),
                ProjectStatus.READY, 0, Map.of(), Map.of(), 0, 0, "incremental preparation", 100,
                true, List.of(), 0,
                List.of(new AdaptationOperation(0, 0, 0, "minecraft:air")));
        data.addProject(project);

        ProjectExecutor.StepResult result = executor.step(data, world, mixed, project, 100, 8);

        assertTrue(result.blocked());
        assertEquals("minecraft:stone_bricks", world.blocks.get(built.asLong()));
    }

    private static final class FakeWorld implements ConstructionWorld {
        private final Map<Long, String> blocks = new HashMap<>();
        private final Set<Long> natural = new java.util.HashSet<>();
        private MaterialStore store;
        private boolean loaded = true;
        private BlockPos failAt;

        @Override
        public boolean isChunkLoaded(ResourceKey<Level> dimension, BlockPos pos) {
            return loaded;
        }

        @Override
        public BlockKind kindAt(ResourceKey<Level> dimension, BlockPos pos) {
            if (!loaded) {
                return BlockKind.UNLOADED;
            }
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
        public boolean isExcavatableNatural(ResourceKey<Level> dimension, BlockPos pos) {
            return natural.contains(pos.asLong());
        }

        @Override
        public boolean place(ResourceKey<Level> dimension, BlockPos pos, String blockState) {
            if (pos.equals(failAt)) {
                return false;
            }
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

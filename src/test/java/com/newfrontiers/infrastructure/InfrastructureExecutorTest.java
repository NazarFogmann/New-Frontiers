// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.construction.BlockKind;
import com.newfrontiers.construction.ConstructionWorld;
import com.newfrontiers.construction.InMemoryMaterialStore;
import com.newfrontiers.construction.MaterialStore;
import com.newfrontiers.construction.PlacementPolicy;
import com.newfrontiers.construction.StructureBlueprint;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.logistics.WaypointCategory;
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
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class InfrastructureExecutorTest {
    private static final ResourceLocation DEFINITION_ID = ResourceLocation.parse("newfrontiers:test_workshop");
    private static final ItemResource STONE = ItemResource.of(ResourceLocation.parse("minecraft:stone"));
    private static final ResourceKey<Level> DIMENSION = Level.OVERWORLD;
    private static final UUID SETTLEMENT_ID = UUID.fromString("00000000-0000-0000-0000-000000000007");

    private NewFrontiersWorldData data;
    private FakeWorld world;
    private InMemoryMaterialStore store;
    private InfrastructureRegistry registry;
    private InfrastructureExecutor executor;

    @BeforeEach
    void setUp() throws Exception {
        data = NewFrontiersWorldData.empty();
        data.add(new SettlementRecord(SETTLEMENT_ID, "Executor", "newfrontiers:north_american",
                "newfrontiers:new_world_union", DIMENSION, BlockPos.ZERO, SettlementStage.CAMP, 1, 0L));
        world = new FakeWorld();
        store = new InMemoryMaterialStore();
        world.store = store;
        InfrastructureDefinition definition = definition();
        registry = InfrastructureRegistry.of(Map.of(DEFINITION_ID, definition));
        executor = new InfrastructureExecutor();
    }

    private static InfrastructureDefinition definition() {
        StructureBlueprint structure = new StructureBlueprint(new Vec3i(2, 1, 1),
                List.of(new StructureBlueprint.Operation(0, 0, 0, 1, 0, 0, "minecraft:stone", false)));
        return new InfrastructureDefinition(DEFINITION_ID, "Test Workshop", "",
                InfrastructureCategory.PRODUCTION, SettlementStage.CAMP, Set.of(), Set.of(),
                PlacementPolicy.AIR_ONLY, "NONE", structure, Map.of(STONE, 2), 1, 0, 1, 100,
                "test", WaypointCategory.PRODUCTION, List.of(new BlockPos(0, 0, 0)), null, 0.0,
                null, List.of(), "test");
    }

    private InfrastructureProject project(InfrastructureProjectStatus status, int blockIndex, int placed,
            int consumed, int pendingIndex, ItemResource pendingResource) {
        Map<ItemResource, Integer> consumedMap = consumed == 0 ? Map.of() : Map.of(STONE, consumed);
        return new InfrastructureProject(UUID.randomUUID(), SETTLEMENT_ID, DEFINITION_ID, 1,
                InfrastructureCategory.PRODUCTION, DIMENSION, new BlockPos(10, 64, 10),
                new BlockPos(0, 64, 0), status, blockIndex, placed, Map.of(STONE, 2), consumedMap, 0,
                pendingIndex, pendingResource, 0L, 0L, 0L, "", 100);
    }

    @Test
    void buildsToCompletionAndConsumesExactMaterials() throws Exception {
        store.add(STONE, 2);
        InfrastructureProject project = project(InfrastructureProjectStatus.READY, 0, 0, 0, -1, null);
        data.addInfrastructureProject(project);

        InfrastructureExecutor.StepResult result = executor.step(data, world, registry, project, 100L, 8);

        assertTrue(result.readyForValidation());
        assertEquals(InfrastructureProjectStatus.VALIDATING_COMPLETION, result.project().status());
        assertEquals(2, result.project().blockIndex());
        assertEquals(2, result.project().placedBlocks());
        assertEquals(2, result.project().consumedMaterials().get(STONE));
        assertEquals(0, store.count(STONE));
        assertEquals(2, result.project().requiredMaterials().get(STONE));
    }

    @Test
    void insufficientMaterialsStopWithoutFabrication() throws Exception {
        store.add(STONE, 1);
        InfrastructureProject project = project(InfrastructureProjectStatus.READY, 0, 0, 0, -1, null);
        data.addInfrastructureProject(project);

        InfrastructureExecutor.StepResult result = executor.step(data, world, registry, project, 100L, 8);

        assertFalse(result.readyForValidation());
        assertTrue(result.waitingForMaterials());
        assertEquals(InfrastructureProjectStatus.WAITING_FOR_MATERIALS, result.project().status());
        assertEquals(1, result.project().blockIndex());
        assertEquals(1, result.project().consumedMaterials().get(STONE));
        assertEquals(0, store.count(STONE));
    }

    @Test
    void perBlockBudgetProducesPartialProgress() throws Exception {
        store.add(STONE, 2);
        InfrastructureProject project = project(InfrastructureProjectStatus.READY, 0, 0, 0, -1, null);
        data.addInfrastructureProject(project);

        InfrastructureExecutor.StepResult first = executor.step(data, world, registry, project, 100L, 1);
        assertEquals(1, first.placed());
        assertEquals(1, first.project().blockIndex());
        assertEquals(1, store.count(STONE));
        assertFalse(first.readyForValidation());

        InfrastructureExecutor.StepResult second = executor.step(data, world, registry,
                first.project(), 101L, 1);
        assertTrue(second.readyForValidation());
        assertEquals(2, second.project().blockIndex());
        assertEquals(0, store.count(STONE));
    }

    @Test
    void alreadyPlacedBlocksDoNotConsumeAgainAfterRestart() throws Exception {
        world.blocks.put(new BlockPos(10, 64, 10).asLong(), "minecraft:stone");
        store.add(STONE, 1);
        InfrastructureProject project = project(InfrastructureProjectStatus.IN_PROGRESS, 0, 0, 0, -1, null);
        data.addInfrastructureProject(project);

        InfrastructureExecutor.StepResult result = executor.step(data, world, registry, project, 100L, 8);

        assertTrue(result.readyForValidation());
        assertEquals(1, result.project().consumedMaterials().get(STONE));
        assertEquals(0, store.count(STONE));
    }

    @Test
    void pendingJournalRecoveryCountsConfirmedPlacementOnce() throws Exception {
        world.blocks.put(new BlockPos(10, 64, 10).asLong(), "minecraft:stone");
        store.add(STONE, 1);
        InfrastructureProject pending = project(InfrastructureProjectStatus.IN_PROGRESS, 0, 0, 0, 0, STONE);
        data.addInfrastructureProject(pending);

        InfrastructureExecutor.StepResult result = executor.step(data, world, registry, pending, 100L, 8);

        assertTrue(result.readyForValidation());
        assertEquals(2, result.project().blockIndex());
        assertEquals(2, result.project().consumedMaterials().get(STONE));
        assertEquals(0, store.count(STONE));
    }

    @Test
    void playerBlockPausesWithoutOverwriteOrConsumption() throws Exception {
        world.blocks.put(new BlockPos(10, 64, 10).asLong(), "minecraft:stone_bricks");
        store.add(STONE, 2);
        InfrastructureProject project = project(InfrastructureProjectStatus.READY, 0, 0, 0, -1, null);
        data.addInfrastructureProject(project);

        InfrastructureExecutor.StepResult result = executor.step(data, world, registry, project, 100L, 8);

        assertTrue(result.blocked());
        assertEquals(InfrastructureProjectStatus.PAUSED, result.project().status());
        assertEquals("minecraft:stone_bricks", world.blocks.get(new BlockPos(10, 64, 10).asLong()));
        assertEquals(2, store.count(STONE));
        assertEquals(0, result.project().blockIndex());
    }

    @Test
    void unloadedChunkWaitsWithoutConsumption() throws Exception {
        store.add(STONE, 2);
        world.loaded = false;
        InfrastructureProject project = project(InfrastructureProjectStatus.READY, 0, 0, 0, -1, null);
        data.addInfrastructureProject(project);

        InfrastructureExecutor.StepResult result = executor.step(data, world, registry, project, 100L, 8);

        assertTrue(result.waitingForChunk());
        assertEquals(InfrastructureProjectStatus.WAITING_FOR_CHUNK, result.project().status());
        assertEquals(2, store.count(STONE));
        assertEquals(0, result.project().blockIndex());
    }

    @Test
    void failedPlacementRefundsMaterialAndPauses() throws Exception {
        store.add(STONE, 2);
        world.failAt = new BlockPos(10, 64, 10);
        InfrastructureProject project = project(InfrastructureProjectStatus.READY, 0, 0, 0, -1, null);
        data.addInfrastructureProject(project);

        InfrastructureExecutor.StepResult result = executor.step(data, world, registry, project, 100L, 8);

        assertTrue(result.blocked());
        assertEquals(InfrastructureProjectStatus.PAUSED, result.project().status());
        assertEquals(2, store.count(STONE));
        assertEquals(0, result.project().blockIndex());
    }

    @Test
    void executorDoesNotMutateAbstractEconomy() throws Exception {
        store.add(STONE, 2);
        var economy = data.economy(SETTLEMENT_ID).orElseThrow();
        economy.ledger().add(STONE, 9);
        data.updateEconomy(economy);
        InfrastructureProject project = project(InfrastructureProjectStatus.READY, 0, 0, 0, -1, null);
        data.addInfrastructureProject(project);

        InfrastructureExecutor.StepResult result = executor.step(data, world, registry, project, 100L, 8);

        assertTrue(result.readyForValidation());
        assertEquals(9, data.economy(SETTLEMENT_ID).orElseThrow().ledger().balance(STONE));
    }

    private static final class FakeWorld implements ConstructionWorld {
        private final Map<Long, String> blocks = new HashMap<>();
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
        public boolean matchesState(ResourceKey<Level> dimension, BlockPos pos, String expectedState) {
            return matches(dimension, pos, expectedState);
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

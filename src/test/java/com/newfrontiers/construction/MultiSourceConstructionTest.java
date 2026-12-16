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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MultiSourceConstructionTest {
    private static final ResourceKey<Level> DIMENSION = Level.OVERWORLD;
    private static final ItemResource PLANKS = ItemResource.of(id("minecraft:oak_planks"));
    private static final ItemResource RED_BED = ItemResource.of(id("minecraft:red_bed"));
    private static final ItemResource STONE = ItemResource.of(id("minecraft:stone"));
    private static final ResourceLocation NORTH_AMERICAN = id("newfrontiers:north_american");
    private static final ResourceLocation NWU = id("newfrontiers:new_world_union");
    private static final UUID SETTLEMENT_ID = UUID.fromString("00000000-0000-0000-0000-000000000101");

    private NewFrontiersWorldData data;
    private FakeWorld world;
    private BuildingRegistry registry;
    private ProjectExecutor executor;

    private static ResourceLocation id(String value) {
        return ResourceLocation.parse(value);
    }

    @BeforeEach
    void setUp() throws SettlementDataException {
        data = NewFrontiersWorldData.empty();
        addSettlement(data, SETTLEMENT_ID, "Main", new BlockPos(0, 64, 0));
        world = new FakeWorld();
        executor = new ProjectExecutor();
    }

    private static void addSettlement(NewFrontiersWorldData target, UUID id, String name, BlockPos center)
            throws SettlementDataException {
        target.add(new SettlementRecord(id, name, "newfrontiers:north_american",
                "newfrontiers:new_world_union", DIMENSION, center, SettlementStage.CAMP, 1, 0));
    }

    private static BuildingDefinition definition(String name, int planks, int beds) {
        int width = Math.max(1, planks + beds);
        List<StructureBlueprint.Operation> ops = new ArrayList<>();
        int x = 0;
        for (int i = 0; i < planks; i++, x++) {
            ops.add(new StructureBlueprint.Operation(x, 0, 0, x, 0, 0, "minecraft:oak_planks", false));
        }
        for (int i = 0; i < beds; i++, x++) {
            ops.add(new StructureBlueprint.Operation(x, 0, 0, x, 0, 0,
                    "minecraft:red_bed[facing=north,part=foot]", false));
        }
        Map<ItemResource, Integer> materials = new LinkedHashMap<>();
        if (planks > 0) {
            materials.put(PLANKS, planks);
        }
        if (beds > 0) {
            materials.put(RED_BED, beds);
        }
        StructureBlueprint structure = new StructureBlueprint(new Vec3i(width, 1, 1), ops);
        return new BuildingDefinition(id("newfrontiers:" + name), name, "", SettlementStage.CAMP,
                Set.of(), Set.of(NWU), structure, materials, BuildingCategory.HOUSING,
                PlacementPolicy.AIR_ONLY, "housing", true, false, null, "test", 1, 100);
    }

    private void useRegistry(BuildingDefinition... definitions) {
        Map<ResourceLocation, BuildingDefinition> map = new LinkedHashMap<>();
        for (BuildingDefinition definition : definitions) {
            map.put(definition.id(), definition);
        }
        registry = BuildingRegistry.of(map);
    }

    private ConstructionProject newProject(BuildingDefinition definition, UUID settlementId,
            BlockPos origin, BlockPos storage, boolean multiSource) throws SettlementDataException {
        if (data.centralWarehouse(settlementId).isEmpty()) {
            List<BlockPos> containers = new ArrayList<>();
            for (long key : world.stores.keySet().stream().sorted().toList()) {
                containers.add(BlockPos.of(key));
            }
            if (containers.size() > CentralWarehouse.MAX_CONTAINERS) {
                containers = new ArrayList<>(containers.subList(0, CentralWarehouse.MAX_CONTAINERS));
            }
            data.putCentralWarehouse(new CentralWarehouse(settlementId, definition.id(), null, DIMENSION,
                    origin, containers, CentralWarehouse.Status.ACTIVE, "test warehouse", 0L));
        }
        return new ConstructionProject(UUID.randomUUID(), settlementId, definition.id(), DIMENSION,
                origin, storage, ProjectStatus.PLANNED, 0, definition.materials(), Map.of(),
                1L, 1L, "", definition.priority(), multiSource, List.of());
    }

    private static BlockPos chest(int x) {
        return new BlockPos(x, 64, 0);
    }

    @Test
    void oneSourceConstructionReservesConsumesAndCompletes() throws Exception {
        BuildingDefinition def = definition("source_one", 3, 2);
        useRegistry(def);
        world.put(chest(0), new InMemoryMaterialStore().add(PLANKS, 3).add(RED_BED, 2));
        ConstructionProject project = newProject(def, SETTLEMENT_ID, new BlockPos(10, 64, 10), chest(0), true);
        project = MaterialSupply.initialReservation(data, world, registry, project, 10L);

        assertEquals(ProjectStatus.READY, project.status());
        assertEquals(3, project.totalReserved(PLANKS));
        assertEquals(2, project.totalReserved(RED_BED));
        assertEquals(1, MaterialSupply.sourceCount(project.reservations()));
        assertTrue(world.stores.get(chest(0).asLong()).total() == 5, "reservation must not move items");

        data.addProject(project);
        ProjectExecutor.StepResult result = executor.step(data, world, registry, project, 11L, 32);

        assertTrue(result.completed());
        assertEquals(ProjectStatus.COMPLETED, result.project().status());
        assertTrue(result.project().reservations().isEmpty());
        assertEquals(3, result.project().consumedMaterials().get(PLANKS));
        assertEquals(2, result.project().consumedMaterials().get(RED_BED));
        assertEquals(0, world.stores.get(chest(0).asLong()).total());
        assertEquals(1, data.buildings().size());
    }

    @Test
    void multiSourceConstructionUsesMultipleRealContainers() throws Exception {
        BuildingDefinition def = definition("source_multi", 5, 3);
        useRegistry(def);
        world.put(chest(0), new InMemoryMaterialStore().add(PLANKS, 4).add(RED_BED, 1));
        world.put(chest(1), new InMemoryMaterialStore().add(PLANKS, 1).add(RED_BED, 2));
        ConstructionProject project = newProject(def, SETTLEMENT_ID, new BlockPos(10, 64, 10), chest(0), true);
        project = MaterialSupply.initialReservation(data, world, registry, project, 10L);

        assertEquals(ProjectStatus.READY, project.status());
        assertEquals(2, MaterialSupply.sourceCount(project.reservations()));
        assertEquals(5, project.totalReserved(PLANKS));
        assertEquals(3, project.totalReserved(RED_BED));

        data.addProject(project);
        ProjectExecutor.StepResult result = executor.step(data, world, registry, project, 11L, 32);

        assertTrue(result.completed());
        assertTrue(result.project().reservations().isEmpty());
        assertEquals(5, result.project().consumedMaterials().get(PLANKS));
        assertEquals(3, result.project().consumedMaterials().get(RED_BED));
        assertEquals(0, world.stores.get(chest(0).asLong()).total());
        assertEquals(0, world.stores.get(chest(1).asLong()).total());
    }

    @Test
    void mixedStacksAndUnstackableItemsAreCountedIndividually() throws Exception {
        BuildingDefinition def = definition("slot_heavy", 30, 30);
        useRegistry(def);
        InMemoryMaterialStore first = new InMemoryMaterialStore().add(PLANKS, 20).add(RED_BED, 15);
        InMemoryMaterialStore second = new InMemoryMaterialStore().add(PLANKS, 10).add(RED_BED, 15);
        world.put(chest(0), first);
        world.put(chest(1), second);
        ConstructionProject project = newProject(def, SETTLEMENT_ID, new BlockPos(10, 64, 10), chest(0), true);
        project = MaterialSupply.initialReservation(data, world, registry, project, 10L);
        assertEquals(ProjectStatus.READY, project.status());
        assertEquals(30, project.totalReserved(PLANKS));
        assertEquals(30, project.totalReserved(RED_BED));
        data.addProject(project);

        ProjectExecutor.StepResult result = executor.step(data, world, registry, project, 11L, 128);

        assertTrue(result.completed());
        assertEquals(30, result.project().consumedMaterials().get(PLANKS));
        assertEquals(30, result.project().consumedMaterials().get(RED_BED));
        assertEquals(0, first.total());
        assertEquals(0, second.total());
    }

    @Test
    void insufficientTotalStockReservesNothingAndWaits() throws Exception {
        BuildingDefinition def = definition("shortage", 4, 2);
        useRegistry(def);
        InMemoryMaterialStore storeA = new InMemoryMaterialStore().add(PLANKS, 2).add(RED_BED, 2);
        InMemoryMaterialStore storeB = new InMemoryMaterialStore().add(PLANKS, 1);
        world.put(chest(0), storeA);
        world.put(chest(1), storeB);
        ConstructionProject project = newProject(def, SETTLEMENT_ID, new BlockPos(10, 64, 10), chest(0), true);
        project = MaterialSupply.initialReservation(data, world, registry, project, 10L);

        assertEquals(ProjectStatus.WAITING_FOR_MATERIALS, project.status());
        assertTrue(project.reservations().isEmpty());
        assertEquals(5, storeA.total() + storeB.total());
        data.addProject(project);
        ProjectExecutor.StepResult result = executor.step(data, world, registry, project, 11L, 32);
        assertFalse(result.completed());
        assertTrue(result.waitingForMaterials());
        assertEquals(5, storeA.total() + storeB.total());
        assertTrue(world.blocks.isEmpty());
        assertTrue(data.buildings().isEmpty());
    }

    @Test
    void unavailableSourceIsSkippedAndNotConsumed() throws Exception {
        BuildingDefinition def = definition("unavailable", 3, 0);
        useRegistry(def);
        InMemoryMaterialStore unavailable = new InMemoryMaterialStore().add(PLANKS, 3);
        unavailable.setAccessible(false);
        InMemoryMaterialStore usable = new InMemoryMaterialStore().add(PLANKS, 2);
        world.put(chest(0), unavailable);
        world.put(chest(1), usable);
        ConstructionProject project = newProject(def, SETTLEMENT_ID, new BlockPos(10, 64, 10), chest(0), true);
        project = MaterialSupply.initialReservation(data, world, registry, project, 10L);
        assertEquals(ProjectStatus.WAITING_FOR_MATERIALS, project.status());
        assertEquals(3, unavailable.total());
        usable.add(PLANKS, 1);
        data.addProject(project);
        ProjectExecutor.StepResult result = executor.step(data, world, registry, project, 100L, 32);
        assertTrue(result.completed());
        assertEquals(3, unavailable.total());
        assertEquals(0, usable.total());
    }

    @Test
    void unloadedSourceIsNotTreatedAsEmptyAndWaitsWithoutForceLoading() throws Exception {
        BuildingDefinition def = definition("unloaded", 2, 0);
        useRegistry(def);
        InMemoryMaterialStore distant = new InMemoryMaterialStore().add(PLANKS, 2);
        world.put(chest(0), distant);
        world.unloaded.add(chest(0).asLong());
        ConstructionProject project = newProject(def, SETTLEMENT_ID, new BlockPos(10, 64, 10), chest(0), true);
        project = MaterialSupply.initialReservation(data, world, registry, project, 10L);
        assertEquals(ProjectStatus.WAITING_FOR_MATERIALS, project.status());
        assertEquals(2, distant.total());
        assertTrue(world.unloaded.contains(chest(0).asLong()), "scan must not load the chunk");
        data.addProject(project);
        ProjectExecutor.StepResult waiting = executor.step(data, world, registry, project, 11L, 32);
        assertTrue(waiting.waitingForMaterials());
        assertEquals(2, distant.total());
        // source becomes loaded: retry after bounded interval reserves and completes
        world.unloaded.remove(chest(0).asLong());
        ProjectExecutor.StepResult done = executor.step(data, world, registry,
                data.project(project.id()).orElseThrow(), 100L, 32);
        assertTrue(done.completed());
        assertEquals(0, distant.total());
    }

    @Test
    void partialReservationFailureRollsBackAllClaims() throws Exception {
        BuildingDefinition def = definition("partial_fail", 3, 2);
        useRegistry(def);
        InMemoryMaterialStore storeA = new InMemoryMaterialStore().add(PLANKS, 2);
        InMemoryMaterialStore storeB = new InMemoryMaterialStore().add(RED_BED, 2);
        world.put(chest(0), storeA);
        world.put(chest(1), storeB);
        ConstructionProject project = newProject(def, SETTLEMENT_ID, new BlockPos(10, 64, 10), chest(0), true);
        project = MaterialSupply.initialReservation(data, world, registry, project, 10L);
        assertEquals(ProjectStatus.WAITING_FOR_MATERIALS, project.status());
        assertTrue(project.reservations().isEmpty());
        assertEquals(4, storeA.total() + storeB.total());
        // Completing the missing stock in a second source allows an atomic reservation later.
        storeB.add(PLANKS, 1);
        data.addProject(project);
        ProjectExecutor.StepResult result = executor.step(data, world, registry, project, 100L, 32);
        assertTrue(result.completed());
        assertEquals(0, storeA.total() + storeB.total());
    }

    @Test
    void cancellationReleasesReservedClaimsWithoutRefundingConsumedBlocks() throws Exception {
        BuildingDefinition def = definition("cancel_refund", 3, 0);
        useRegistry(def);
        InMemoryMaterialStore store = new InMemoryMaterialStore().add(PLANKS, 3);
        world.put(chest(0), store);
        ConstructionProject first = newProject(def, SETTLEMENT_ID, new BlockPos(10, 64, 10), chest(0), true);
        first = MaterialSupply.initialReservation(data, world, registry, first, 10L);
        data.addProject(first);
        ProjectExecutor.StepResult partial = executor.step(data, world, registry, first, 11L, 1);
        assertFalse(partial.completed());
        assertEquals(1, partial.project().blockIndex());
        assertEquals(1, partial.project().consumedMaterials().get(PLANKS));
        assertEquals(2, partial.project().totalReserved(PLANKS));

        // Second project cannot claim the remaining reserved items while first is active.
        ConstructionProject second = newProject(def, SETTLEMENT_ID, new BlockPos(20, 64, 10), chest(0), true);
        ConstructionProject blocked = MaterialSupply.initialReservation(data, world, registry, second, 12L);
        assertEquals(ProjectStatus.WAITING_FOR_MATERIALS, blocked.status());
        assertTrue(blocked.reservations().isEmpty());

        // Cancel releases the unconsumed claim; consumed material remains in the placed block.
        ConstructionProject cancelled = partial.project().withStatusAndReservations(
                ProjectStatus.CANCELLED, List.of(), "cancelled by test", 13L);
        data.updateProject(cancelled);
        assertEquals(2, store.total());
        assertEquals(ProjectStatus.WAITING_FOR_MATERIALS,
                MaterialSupply.initialReservation(data, world, registry, second, 14L).status());
        store.add(PLANKS, 1);
        ConstructionProject retried = MaterialSupply.initialReservation(data, world, registry, second, 100L);
        assertEquals(ProjectStatus.READY, retried.status());
        data.addProject(retried);
        ProjectExecutor.StepResult done = executor.step(data, world, registry, retried, 101L, 32);
        assertTrue(done.completed());
        assertEquals(0, store.total());
        assertEquals(1, cancelled.consumedMaterials().get(PLANKS));
    }

    @Test
    void repeatedReservationAttemptsAndDuplicateCompletionAreIdempotent() throws Exception {
        BuildingDefinition def = definition("repeat", 2, 1);
        useRegistry(def);
        InMemoryMaterialStore store = new InMemoryMaterialStore().add(PLANKS, 2).add(RED_BED, 1);
        world.put(chest(0), store);
        ConstructionProject project = newProject(def, SETTLEMENT_ID, new BlockPos(10, 64, 10), chest(0), true);
        project = MaterialSupply.initialReservation(data, world, registry, project, 10L);
        assertEquals(ProjectStatus.READY, project.status());
        int entries = project.reservations().size();
        ConstructionProject again = MaterialSupply.initialReservation(data, world, registry, project, 11L);
        assertEquals(entries, again.reservations().size());
        assertEquals(2, again.totalReserved(PLANKS));
        assertEquals(1, again.totalReserved(RED_BED));
        assertEquals(ProjectStatus.READY, again.status());
        data.addProject(project);

        ProjectExecutor.StepResult first = executor.step(data, world, registry, again, 12L, 32);
        assertTrue(first.completed());
        ProjectExecutor.StepResult duplicate = executor.step(data, world, registry, first.project(), 13L, 32);
        assertTrue(duplicate.completed());
        assertEquals(0, duplicate.placed());
        assertEquals(1, data.buildings().size());
        assertTrue(duplicate.project().reservations().isEmpty());
        assertEquals(0, store.total());
    }

    @Test
    void restartDuringReservationPreservesClaimsAndBlocksCompetingProject() throws Exception {
        BuildingDefinition def = definition("restart_res", 3, 2);
        useRegistry(def);
        world.put(chest(0), new InMemoryMaterialStore().add(PLANKS, 3).add(RED_BED, 2));
        ConstructionProject project = newProject(def, SETTLEMENT_ID, new BlockPos(10, 64, 10), chest(0), true);
        project = MaterialSupply.initialReservation(data, world, registry, project, 10L);
        data.addProject(project);

        CompoundTag tag = project.toTag();
        ConstructionProject loaded = ConstructionProject.fromTag(tag);
        assertEquals(project, loaded);
        assertTrue(loaded.multiSourceSupply());
        assertEquals(5, loaded.reservations().stream().mapToInt(MaterialReservation::amount).sum());

        NewFrontiersWorldData restarted = NewFrontiersWorldData.empty();
        addSettlement(restarted, SETTLEMENT_ID, "Main", new BlockPos(0, 64, 0));
        restarted.putCentralWarehouse(new CentralWarehouse(SETTLEMENT_ID, def.id(), null, DIMENSION,
                new BlockPos(10, 64, 10), List.of(chest(0)), CentralWarehouse.Status.ACTIVE, "test", 0L));
        restarted.addProject(loaded);
        ConstructionProject competitor = newProject(def, SETTLEMENT_ID, new BlockPos(20, 64, 10), chest(0), true);
        ConstructionProject denied = MaterialSupply.initialReservation(restarted, world, registry, competitor, 20L);
        assertEquals(ProjectStatus.WAITING_FOR_MATERIALS, denied.status());
        assertTrue(denied.reservations().isEmpty());

        ProjectExecutor.StepResult result = new ProjectExecutor().step(
                restarted, world, registry, loaded, 21L, 32);
        assertTrue(result.completed());
        assertEquals(1, restarted.buildings().size());
    }

    @Test
    void restartDuringConstructionResumesWithoutDoubleConsumption() throws Exception {
        BuildingDefinition def = definition("restart_build", 4, 1);
        useRegistry(def);
        InMemoryMaterialStore store = new InMemoryMaterialStore().add(PLANKS, 4).add(RED_BED, 1);
        world.put(chest(0), store);
        ConstructionProject project = newProject(def, SETTLEMENT_ID, new BlockPos(10, 64, 10), chest(0), true);
        project = MaterialSupply.initialReservation(data, world, registry, project, 10L);
        data.addProject(project);
        ProjectExecutor.StepResult partial = executor.step(data, world, registry, project, 11L, 2);
        assertFalse(partial.completed());
        assertEquals(2, partial.project().blockIndex());
        assertEquals(2, partial.project().consumedMaterials().get(PLANKS));

        CompoundTag saved = partial.project().toTag();
        ConstructionProject loaded = ConstructionProject.fromTag(saved);
        NewFrontiersWorldData restarted = NewFrontiersWorldData.empty();
        addSettlement(restarted, SETTLEMENT_ID, "Main", new BlockPos(0, 64, 0));
        restarted.addProject(loaded);
        ProjectExecutor.StepResult finished = new ProjectExecutor().step(
                restarted, world, registry, loaded, 12L, 32);
        assertTrue(finished.completed());
        assertEquals(4, finished.project().consumedMaterials().get(PLANKS));
        assertEquals(1, finished.project().consumedMaterials().get(RED_BED));
        assertEquals(0, store.total());
        assertEquals(1, restarted.buildings().size());
    }

    @Test
    void sourceContainerChangesDuringProjectReleaseAndRetryCorrectly() throws Exception {
        BuildingDefinition def = definition("source_change", 3, 0);
        useRegistry(def);
        InMemoryMaterialStore store = new InMemoryMaterialStore().add(PLANKS, 3);
        world.put(chest(0), store);
        ConstructionProject project = newProject(def, SETTLEMENT_ID, new BlockPos(10, 64, 10), chest(0), true);
        project = MaterialSupply.initialReservation(data, world, registry, project, 10L);
        data.addProject(project);
        ProjectExecutor.StepResult partial = executor.step(data, world, registry, project, 11L, 1);
        assertEquals(1, partial.project().blockIndex());
        // External actor removes reserved material before it is consumed.
        store.extract(PLANKS, 2);
        ProjectExecutor.StepResult missing = executor.step(data, world, registry,
                data.project(project.id()).orElseThrow(), 12L, 32);
        assertFalse(missing.completed());
        assertTrue(missing.waitingForMaterials());
        assertTrue(missing.project().reservations().isEmpty(), "stale claims released on shortage");
        assertEquals(0, store.total());
        // Player returns material plus enough to finish; bounded retry re-reserves and completes.
        store.add(PLANKS, 2);
        ProjectExecutor.StepResult done = executor.step(data, world, registry,
                data.project(project.id()).orElseThrow(), 100L, 32);
        assertTrue(done.completed());
        assertEquals(3, done.project().consumedMaterials().get(PLANKS));
        assertEquals(0, store.total());
    }

    @Test
    void reservedSourceUnloadingDuringConstructionPreservesClaimAndResumes() throws Exception {
        BuildingDefinition def = definition("source_unload_mid", 2, 0);
        useRegistry(def);
        InMemoryMaterialStore store = new InMemoryMaterialStore().add(PLANKS, 2);
        world.put(chest(0), store);
        ConstructionProject project = newProject(def, SETTLEMENT_ID, new BlockPos(10, 64, 10), chest(0), true);
        project = MaterialSupply.initialReservation(data, world, registry, project, 10L);
        data.addProject(project);
        world.unloaded.add(chest(0).asLong());
        ProjectExecutor.StepResult waiting = executor.step(data, world, registry, project, 11L, 32);
        assertTrue(waiting.waitingForMaterials());
        assertFalse(waiting.project().reservations().isEmpty(), "unloaded source must not lose claim");
        assertEquals(2, store.total());
        assertTrue(world.unloaded.contains(chest(0).asLong()), "must not force-load source");
        world.unloaded.remove(chest(0).asLong());
        ProjectExecutor.StepResult done = executor.step(data, world, registry,
                waiting.project(), 12L, 32);
        assertTrue(done.completed());
        assertEquals(0, store.total());
    }

    @Test
    void twoProjectsCompetingForSameResourcesNeverDoubleReserve() throws Exception {
        BuildingDefinition def = definition("compete", 2, 1);
        useRegistry(def);
        InMemoryMaterialStore store = new InMemoryMaterialStore().add(PLANKS, 4).add(RED_BED, 1);
        world.put(chest(0), store);
        ConstructionProject first = newProject(def, SETTLEMENT_ID, new BlockPos(10, 64, 10), chest(0), true);
        first = MaterialSupply.initialReservation(data, world, registry, first, 10L);
        assertEquals(ProjectStatus.READY, first.status());
        data.addProject(first);
        ConstructionProject second = newProject(def, SETTLEMENT_ID, new BlockPos(20, 64, 10), chest(0), true);
        ConstructionProject secondAttempt = MaterialSupply.initialReservation(data, world, registry, second, 11L);
        assertEquals(ProjectStatus.WAITING_FOR_MATERIALS, secondAttempt.status());
        assertTrue(secondAttempt.reservations().isEmpty());
        // First project completes and consumes exactly its claim; leftover planks become available.
        ProjectExecutor.StepResult done = executor.step(data, world, registry, first, 12L, 32);
        assertTrue(done.completed());
        assertEquals(2, store.total());
        ConstructionProject secondRetry = MaterialSupply.initialReservation(data, world, registry, second, 100L);
        assertEquals(ProjectStatus.WAITING_FOR_MATERIALS, secondRetry.status(),
                "second project still needs a bed and must fail atomically");
        store.add(RED_BED, 1);
        ConstructionProject secondReady = MaterialSupply.initialReservation(data, world, registry, second, 101L);
        assertEquals(ProjectStatus.READY, secondReady.status());
        data.addProject(secondReady);
        ProjectExecutor.StepResult secondDone = executor.step(data, world, registry, secondReady, 102L, 32);
        assertTrue(secondDone.completed());
        assertEquals(0, store.total());
    }

    @Test
    void containerOwnedByAnotherSettlementIsExcluded() throws Exception {
        UUID otherSettlement = UUID.fromString("00000000-0000-0000-0000-000000000102");
        addSettlement(data, otherSettlement, "Other", new BlockPos(8, 64, 0));
        BuildingDefinition def = definition("ownership", 1, 0);
        useRegistry(def);
        world.put(chest(8), new InMemoryMaterialStore().add(PLANKS, 1));
        ConstructionProject mine = newProject(def, SETTLEMENT_ID, new BlockPos(10, 64, 10), chest(8), true);
        ConstructionProject denied = MaterialSupply.initialReservation(data, world, registry, mine, 10L);
        assertEquals(ProjectStatus.WAITING_FOR_MATERIALS, denied.status());
        assertTrue(denied.reservations().isEmpty());
        ConstructionProject theirs = newProject(def, otherSettlement, new BlockPos(10, 64, 10), chest(8), true);
        ConstructionProject allowed = MaterialSupply.initialReservation(data, world, registry, theirs, 11L);
        assertEquals(ProjectStatus.READY, allowed.status());
        assertEquals(1, MaterialSupply.sourceCount(allowed.reservations()));
    }

    @Test
    void warehouseSupplyNeverScansArbitraryContainersAndIsBoundedBy32Sources() throws Exception {
        BuildingDefinition def = definition("bounded", 33, 0);
        useRegistry(def);
        for (int x = 0; x < 33; x++) {
            world.put(chest(x), new InMemoryMaterialStore().add(PLANKS, 1));
        }
        ConstructionProject project = newProject(def, SETTLEMENT_ID, new BlockPos(10, 64, 10), chest(0), true);
        ConstructionProject atPlan = MaterialSupply.initialReservation(data, world, registry, project, 10L);
        assertEquals(ProjectStatus.WAITING_FOR_MATERIALS, atPlan.status(),
                "material beyond the 32 warehouse source cap must not be scanned");
        assertTrue(atPlan.reservations().isEmpty());
        assertEquals(0, world.supplyScans, "central warehouse supply must not scan arbitrary containers");
        // Add one plank inside an existing warehouse container; bounded retry then reserves atomically.
        world.stores.get(chest(0).asLong()).add(PLANKS, 1);
        ConstructionProject ready = MaterialSupply.initialReservation(data, world, registry, atPlan, 100L);
        assertEquals(ProjectStatus.READY, ready.status());
        assertEquals(MaterialSupply.MAX_SOURCES, MaterialSupply.sourceCount(ready.reservations()));
        assertEquals(0, world.supplyScans);

        data.addProject(ready);
        ConstructionProject competing = newProject(def, SETTLEMENT_ID, new BlockPos(20, 64, 10), chest(0), true);
        ConstructionProject denied = MaterialSupply.initialReservation(data, world, registry, competing, 200L);
        assertEquals(ProjectStatus.WAITING_FOR_MATERIALS, denied.status(),
                "reserved warehouse stock cannot be double-claimed by another project");
    }

    @Test
    void malformedReservationsAreRejectedAndLegacyProjectsStillLoad() throws Exception {
        ConstructionProject legacy = new ConstructionProject(UUID.randomUUID(), SETTLEMENT_ID,
                id("newfrontiers:legacy"), DIMENSION, new BlockPos(10, 64, 10), chest(0),
                ProjectStatus.READY, 0, Map.of(PLANKS, 1), Map.of(), 1L, 1L, "", 100);
        ConstructionProject roundTrip = ConstructionProject.fromTag(legacy.toTag());
        assertEquals(legacy, roundTrip);
        assertFalse(roundTrip.multiSourceSupply());
        assertTrue(roundTrip.reservations().isEmpty());

        ConstructionProject reserved = newProject(definition("roundtrip", 1, 1), SETTLEMENT_ID,
                new BlockPos(10, 64, 10), chest(0), true)
                .withReservations(List.of(new MaterialReservation(chest(0), PLANKS, 2)), "reserved", 5L);
        CompoundTag good = reserved.toTag();
        assertEquals(reserved, ConstructionProject.fromTag(good));

        CompoundTag malformed = reserved.toTag();
        var list = malformed.getList("reservations", 10);
        var duplicate = list.getCompound(0).copy();
        list.add(duplicate);
        malformed.put("reservations", list);
        org.junit.jupiter.api.Assertions.assertThrows(ConstructionDataException.class,
                () -> ConstructionProject.fromTag(malformed));
    }

    private static final class FakeWorld implements ConstructionWorld {
        private final Map<Long, String> blocks = new HashMap<>();
        private final Map<Long, InMemoryMaterialStore> stores = new LinkedHashMap<>();
        private final Set<Long> unloaded = new HashSet<>();
        private int supplyScans;
        private boolean failPlacement;

        private void put(BlockPos pos, InMemoryMaterialStore store) {
            stores.put(pos.asLong(), store);
        }

        @Override
        public boolean isChunkLoaded(ResourceKey<Level> dimension, BlockPos pos) {
            return !unloaded.contains(pos.asLong());
        }

        @Override
        public BlockKind kindAt(ResourceKey<Level> dimension, BlockPos pos) {
            if (!isChunkLoaded(dimension, pos)) {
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
        public boolean place(ResourceKey<Level> dimension, BlockPos pos, String blockState) {
            if (failPlacement) {
                return false;
            }
            blocks.put(pos.asLong(), blockState);
            return true;
        }

        @Override
        public MaterialStore materialStore(ResourceKey<Level> dimension, BlockPos pos) {
            return stores.get(pos.asLong());
        }

        @Override
        public int minBuildHeight(ResourceKey<Level> dimension) {
            return -64;
        }

        @Override
        public int maxBuildHeight(ResourceKey<Level> dimension) {
            return 320;
        }

        @Override
        public List<BlockPos> supplyContainers(
                ResourceKey<Level> dimension, BlockPos center, int radius, int maxCandidates) {
            supplyScans++;
            List<BlockPos> found = new ArrayList<>();
            for (Long key : stores.keySet()) {
                BlockPos pos = BlockPos.of(key);
                if (pos.distSqr(center) <= (double) radius * radius) {
                    found.add(pos);
                }
            }
            return found;
        }
    }
}

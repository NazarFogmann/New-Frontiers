// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.construction.BlockKind;
import com.newfrontiers.construction.ConstructionWorld;
import com.newfrontiers.construction.InMemoryMaterialStore;
import com.newfrontiers.construction.MaterialStore;
import com.newfrontiers.construction.PlacementPolicy;
import com.newfrontiers.construction.StructureBlueprint;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.logistics.NetworkService;
import com.newfrontiers.logistics.TransportModes;
import com.newfrontiers.logistics.WaypointCategory;
import com.newfrontiers.logistics.WaypointService;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class InfrastructureServiceTest {
    private static final ResourceLocation ROAD_ID = ResourceLocation.parse("newfrontiers:test_road");
    private static final ResourceLocation STORAGE_ID = ResourceLocation.parse("newfrontiers:test_storage");
    private static final ItemResource STONE = ItemResource.of(ResourceLocation.parse("minecraft:stone"));
    private static final ResourceKey<Level> DIMENSION = Level.OVERWORLD;

    private NewFrontiersWorldData data;
    private FakeWorld world;
    private InMemoryMaterialStore store;
    private InfrastructureRegistry registry;
    private WaypointService waypoints;
    private NetworkService network;
    private InfrastructureService service;
    private SettlementRecord settlement;

    @BeforeEach
    void setUp() throws Exception {
        data = NewFrontiersWorldData.empty();
        settlement = new SettlementRecord(UUID.randomUUID(), "Autonomy", "newfrontiers:north_american",
                "newfrontiers:new_world_union", DIMENSION, new BlockPos(0, 64, 0), SettlementStage.CAMP, 1, 0L);
        data.add(settlement);
        world = new FakeWorld();
        store = new InMemoryMaterialStore();
        world.store = store;
        registry = InfrastructureRegistry.of(Map.of(ROAD_ID, roadDefinition(), STORAGE_ID, storageDefinition()));
        waypoints = WaypointService.forData(data);
        network = NetworkService.forData(data);
        service = InfrastructureService.forData(data, world, registry, waypoints, network)
                .withClock(() -> 100L)
                .withLimits(8, 8, 1, 256);
    }

    private static InfrastructureDefinition roadDefinition() {
        StructureBlueprint structure = new StructureBlueprint(new Vec3i(1, 1, 2),
                List.of(new StructureBlueprint.Operation(0, 0, 0, 0, 0, 1, "minecraft:stone", false)));
        return new InfrastructureDefinition(ROAD_ID, "Test Road", "", InfrastructureCategory.ROAD,
                SettlementStage.CAMP, Set.of(), Set.of(), PlacementPolicy.AIR_ONLY, "NONE", structure,
                Map.of(STONE, 2), 1, 0, 1, 50, "test", WaypointCategory.TRANSPORT_INTERCHANGE,
                List.of(new BlockPos(0, 0, 0), new BlockPos(0, 0, 1)), TransportModes.ROAD, 2.0,
                null, List.of(), "test");
    }

    private static InfrastructureDefinition storageDefinition() {
        StructureBlueprint structure = new StructureBlueprint(new Vec3i(1, 1, 1),
                List.of(new StructureBlueprint.Operation(0, 0, 0, 0, 0, 0, "minecraft:stone", false)));
        return new InfrastructureDefinition(STORAGE_ID, "Test Storage", "", InfrastructureCategory.STORAGE,
                SettlementStage.CAMP, Set.of(), Set.of(), PlacementPolicy.AIR_ONLY, "NONE", structure,
                Map.of(STONE, 1), 1, 1, 1, 60, "test", WaypointCategory.STORAGE,
                List.of(new BlockPos(0, 0, 0)), null, 0.0, new BlockPos(0, 0, 0), List.of(), "test");
    }

    @Test
    void autonomousRoadProjectBuildsAndRegistersVerifiedInfrastructure() throws Exception {
        store.add(STONE, 4);
        var economy = data.economy(settlement.id()).orElseThrow();
        economy.ledger().add(STONE, 9);
        data.updateEconomy(economy);

        InfrastructureProject project = service.createProject(settlement.id(), ROAD_ID);
        assertEquals(InfrastructureProjectStatus.READY, project.status());
        service.advanceProject(project.id(), 8);

        InfrastructureProject completed = service.project(project.id()).orElseThrow();
        assertEquals(InfrastructureProjectStatus.COMPLETED, completed.status());
        assertEquals(2, completed.consumedMaterials().get(STONE));
        assertEquals(1, service.records().size());
        InfrastructureRecord record = service.records().getFirst();
        assertEquals(InfrastructureStatus.OPERATIONAL, record.status());
        assertEquals(InfrastructureValidationStatus.VALID, record.validationStatus());
        assertEquals(2, record.waypointIds().size());
        assertTrue(record.connectionId() != null);
        assertEquals(2, waypoints.count());
        assertEquals(1, network.count());
        assertEquals(9, data.economy(settlement.id()).orElseThrow().ledger().balance(STONE));
        assertTrue(service.projects().stream().anyMatch(p -> p.id().equals(project.id())
                && p.status() == InfrastructureProjectStatus.COMPLETED));
    }

    @Test
    void approvePreparesButDoesNotPlaceBlocks() throws Exception {
        store.add(STONE, 2);
        InfrastructureProject project = service.createProject(settlement.id(), ROAD_ID);
        service.approve(project.id());
        InfrastructureProject approved = service.project(project.id()).orElseThrow();
        assertEquals(InfrastructureProjectStatus.READY, approved.status());
        assertEquals(0, approved.blockIndex());
        assertEquals(0, world.blocks.size());
        service.advanceProject(project.id(), 8);
        assertEquals(InfrastructureProjectStatus.COMPLETED,
                service.project(project.id()).orElseThrow().status());
    }

    @Test
    void repeatedAdvanceDoesNotDuplicateRecordsOrWaypoints() throws Exception {
        store.add(STONE, 2);
        InfrastructureProject project = service.createProject(settlement.id(), ROAD_ID);
        service.advanceProject(project.id(), 8);
        service.advanceProject(project.id(), 8);

        assertEquals(1, service.records().size());
        assertEquals(2, waypoints.count());
        assertEquals(1, network.count());
    }

    @Test
    void workerRequiredProjectWaitsThenAssignsAndReleases() throws Exception {
        store.add(STONE, 2);
        InfrastructureProject project = service.createProject(settlement.id(), STORAGE_ID);
        assertEquals(InfrastructureProjectStatus.WAITING_FOR_WORKERS, project.status());
        service.advanceProject(project.id(), 8);
        assertEquals(0, world.blocks.size());

        NpcRecord npc = new NpcRecord(UUID.randomUUID(), settlement.id(), "Builder",
                "newfrontiers:north_american", "newfrontiers:new_world_union", "newfrontiers:builder",
                DIMENSION, new BlockPos(0, 64, 0), null, NpcNeeds.initial(), NpcLifeState.ALIVE, null, 0L);
        data.addNpc(npc);
        service.advanceProject(project.id(), 8);

        InfrastructureProject completed = service.project(project.id()).orElseThrow();
        assertEquals(InfrastructureProjectStatus.COMPLETED, completed.status());
        assertTrue(service.workersForProject(project.id()).isEmpty());
        assertTrue(data.workers().isEmpty());
    }

    @Test
    void deadNpcCannotBeAssignedOrRespawned() throws Exception {
        store.add(STONE, 2);
        InfrastructureProject project = service.createProject(settlement.id(), STORAGE_ID);
        NpcRecord dead = new NpcRecord(UUID.randomUUID(), settlement.id(), "Dead",
                "newfrontiers:north_american", "newfrontiers:new_world_union", "newfrontiers:builder",
                DIMENSION, new BlockPos(0, 64, 0), null, NpcNeeds.initial(), NpcLifeState.DEAD, null, 0L);
        data.addNpc(dead);
        assertThrows(SettlementDataException.class, () -> service.assignWorker(project.id(), dead.id()));
        assertEquals(NpcLifeState.DEAD, data.npc(dead.id()).orElseThrow().lifeState());
    }

    @Test
    void conflictingWorkerAssignmentIsRejected() throws Exception {
        store.add(STONE, 2);
        InfrastructureProject first = service.createProject(settlement.id(), ROAD_ID);
        InfrastructureProject second = service.createProject(settlement.id(), STORAGE_ID);
        NpcRecord npc = new NpcRecord(UUID.randomUUID(), settlement.id(), "Builder",
                "newfrontiers:north_american", "newfrontiers:new_world_union", "newfrontiers:builder",
                DIMENSION, new BlockPos(0, 64, 0), null, NpcNeeds.initial(), NpcLifeState.ALIVE, null, 0L);
        data.addNpc(npc);
        service.assignWorker(first.id(), npc.id());
        assertThrows(SettlementDataException.class, () -> service.assignWorker(second.id(), npc.id()));
    }

    @Test
    void insufficientLocalMaterialsCreateAWaitingProject() throws Exception {
        InfrastructureProject project = service.createProject(settlement.id(), ROAD_ID);
        assertEquals(InfrastructureProjectStatus.WAITING_FOR_MATERIALS, project.status());
        service.advanceProject(project.id(), 8);
        assertEquals(0, world.blocks.size());
        assertEquals(InfrastructureProjectStatus.WAITING_FOR_MATERIALS,
                service.project(project.id()).orElseThrow().status());
    }

    @Test
    void unloadedWorldCreatesAWaitingProjectWithoutBlocks() throws Exception {
        world.loaded = false;
        store.add(STONE, 2);
        InfrastructureProject project = service.createProject(settlement.id(), ROAD_ID);
        assertEquals(InfrastructureProjectStatus.WAITING_FOR_SITE, project.status());
        service.advanceProject(project.id(), 8);
        assertEquals(0, world.blocks.size());
        assertEquals(InfrastructureProjectStatus.WAITING_FOR_SITE,
                service.project(project.id()).orElseThrow().status());
    }

    @Test
    void damageDetectionAndDecommissionAreBoundedAndHonest() throws Exception {
        store.add(STONE, 2);
        InfrastructureProject project = service.createProject(settlement.id(), ROAD_ID);
        service.advanceProject(project.id(), 8);
        InfrastructureRecord record = service.records().getFirst();
        world.blocks.remove(record.origin().asLong());

        InfrastructureRecord damaged = service.validateRecord(record.id());
        assertEquals(InfrastructureStatus.DAMAGED, damaged.status());
        assertEquals(InfrastructureValidationStatus.INVALID, damaged.validationStatus());

        InfrastructureRecord decommissioned = service.decommissionRecord(record.id());
        assertEquals(InfrastructureStatus.DECOMMISSIONED, decommissioned.status());
        assertTrue(waypoints.list().stream().noneMatch(waypoint -> waypoint.enabled()));
        assertTrue(network.list().stream().noneMatch(connection -> connection.enabled()));
    }

    @Test
    void needGenerationIsDeduplicated() throws Exception {
        store.add(STONE, 2);
        assertEquals(1, service.generateNeedsOnce(8));
        assertEquals(0, service.generateNeedsOnce(8));
        assertEquals(1, service.projects().size());
        InfrastructureNeed need = InfrastructureNeeds.find(service.needs(), settlement.id(),
                InfrastructureCategory.ROAD).orElseThrow();
        assertEquals(NeedStatus.PROJECT_ACTIVE, need.status());
    }

    @Test
    void retryCreatesANewProjectOnlyForUnbuiltTerminalProjects() throws Exception {
        store.add(STONE, 2);
        InfrastructureProject first = service.createProject(settlement.id(), ROAD_ID);
        service.cancel(first.id());
        InfrastructureProject retried = service.retry(first.id());
        org.junit.jupiter.api.Assertions.assertNotEquals(first.id(), retried.id());
        assertEquals(2, service.projects().size());

        InfrastructureProject partiallyBuilt = new InfrastructureProject(UUID.randomUUID(),
                settlement.id(), ROAD_ID, 1, InfrastructureCategory.ROAD, DIMENSION,
                new BlockPos(10, 64, 10), new BlockPos(0, 64, 0),
                InfrastructureProjectStatus.CANCELLED, 1, 1, Map.of(STONE, 2), Map.of(STONE, 1), 0, -1,
                null, 0L, 0L, 0L, "cancelled after placement", 50);
        data.addInfrastructureProject(partiallyBuilt);
        assertThrows(SettlementDataException.class, () -> service.retry(partiallyBuilt.id()));
    }

    @Test
    void projectAndRecordSurvivePersistenceRoundTrip() throws Exception {
        store.add(STONE, 2);
        InfrastructureProject project = service.createProject(settlement.id(), ROAD_ID);
        service.advanceProject(project.id(), 8);
        CompoundTag saved = data.save(new CompoundTag(), null);
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(saved, null);
        assertEquals(1, loaded.infrastructureProjects().size());
        assertEquals(1, loaded.infrastructureRecords().size());
        assertEquals(2, loaded.waypoints().size());
        assertEquals(1, loaded.connections().size());
    }

    private static final class FakeWorld implements ConstructionWorld {
        private final Map<Long, String> blocks = new HashMap<>();
        private MaterialStore store;
        private boolean loaded = true;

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
            if (state != null) {
                return StructureBlueprint.isAirState(state) ? BlockKind.AIR : BlockKind.SOLID;
            }
            return pos.getY() <= 63 ? BlockKind.SOLID : BlockKind.AIR;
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

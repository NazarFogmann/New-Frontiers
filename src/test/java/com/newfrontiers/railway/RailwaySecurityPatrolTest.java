// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.armory.ArmoryRecords;
import com.newfrontiers.armory.ArmoryService;
import com.newfrontiers.armory.NpcRole;
import com.newfrontiers.cartography.FactionTerritory;
import com.newfrontiers.construction.BlockKind;
import com.newfrontiers.construction.ConstructionWorld;
import com.newfrontiers.construction.InMemoryMaterialStore;
import com.newfrontiers.construction.MaterialStore;
import com.newfrontiers.construction.PlacementPolicy;
import com.newfrontiers.construction.StructureBlueprint;
import com.newfrontiers.construction.WorkerAssignment;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.persistence.ProductionSiteRecord;
import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.infrastructure.InfrastructureCategory;
import com.newfrontiers.infrastructure.InfrastructureDefinition;
import com.newfrontiers.infrastructure.InfrastructureProject;
import com.newfrontiers.infrastructure.InfrastructureProjectStatus;
import com.newfrontiers.infrastructure.InfrastructureRegistry;
import com.newfrontiers.infrastructure.InfrastructureService;
import com.newfrontiers.lifecycle.SettlementLifecycleRecord;
import com.newfrontiers.lifecycle.SettlementLifecycleState;
import com.newfrontiers.logistics.NetworkService;
import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.logistics.WaypointCategory;
import com.newfrontiers.logistics.WaypointService;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.production.ProductionDefinition;
import com.newfrontiers.production.ProductionRegistry;
import com.newfrontiers.production.ProductionSiteService;
import com.newfrontiers.protection.ProtectionService;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import com.newfrontiers.settlement.SettlementStage;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class RailwaySecurityPatrolTest {
    private static final String FACTION = "newfrontiers:new_world_union";
    private static final String OTHER_FACTION = "newfrontiers:eastern_pact";
    private static final String CULTURE = "newfrontiers:north_american";
    private static final ItemResource STONE = ItemResource.of(ResourceLocation.parse("minecraft:stone"));

    @BeforeAll
    static void bootstrapRegistries() {
        try {
            Class<?> loadingModList = Class.forName("net.neoforged.fml.loading.LoadingModList");
            java.lang.reflect.Field instance = loadingModList.getDeclaredField("INSTANCE");
            instance.setAccessible(true);
            if (instance.get(null) == null) {
                var of = loadingModList.getMethod("of", List.class, List.class, List.class,
                        List.class, java.util.Map.class);
                instance.set(null, of.invoke(null, List.of(), List.of(), List.of(), List.of(),
                        java.util.Map.of()));
            }
            net.minecraft.SharedConstants.tryDetectVersion();
            net.minecraft.server.Bootstrap.bootStrap();
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new RuntimeException(e);
        }
    }

    @AfterEach
    void cleanup() {
        RailwaySecurityService.current().ifPresent(RailwaySecurityService::stop);
        ArmoryService.current().ifPresent(ArmoryService::stop);
        ProtectionService.clear();
    }

    private static SettlementRecord addSettlement(NewFrontiersWorldData data, String name) throws Exception {
        UUID id = UUID.randomUUID();
        SettlementRecord record = new SettlementRecord(id, name, CULTURE, FACTION, Level.OVERWORLD,
                new BlockPos(0, 64, 0), SettlementStage.CAMP, 1, 0L);
        data.add(record);
        return record;
    }

    private static NpcRecord addNpc(NewFrontiersWorldData data, UUID settlementId, String name,
            String profession) throws Exception {
        String faction = data.get(settlementId).map(SettlementRecord::factionId).orElse(FACTION);
        NpcRecord record = new NpcRecord(UUID.randomUUID(), settlementId, name, CULTURE, faction,
                profession, Level.OVERWORLD, new BlockPos(0, 64, 0), null, NpcNeeds.initial(),
                NpcLifeState.ALIVE, null, 0L);
        data.addNpc(record);
        return record;
    }

    private static List<BlockPos> route(int count) {
        List<BlockPos> route = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            route.add(new BlockPos(i, 64, 0));
        }
        return route;
    }

    private static ProductionSiteRecord addProductionSite(NewFrontiersWorldData data, SettlementRecord town,
            UUID workerId) throws Exception {
        ProductionRegistry registry = ProductionRegistry.loadClasspath();
        ProductionDefinition definition = registry.get(ResourceLocation.parse("newfrontiers:wheat_farm"))
                .orElseThrow();
        ProductionSiteRecord site = new ProductionSiteRecord(UUID.randomUUID(), definition.id(),
                Level.OVERWORLD.location().toString(), new BlockPos(1000, 64, 1000),
                definition.allowedBuildingIds().getFirst(), 0, town.factionId(), town.id(),
                town.cultureId(), ProductionSiteRecord.Status.ACTIVE, 1, 1, "", List.of(workerId),
                definition.dormitoryCapacity(), definition.workplaceJobs(),
                definition.storageCapacity(), Map.of(), 0L, 0L, 0L, 0L, 0L, -1L, 0L, 0L, 0L, 0L,
                "test");
        data.addProductionSite(site);
        return site;
    }

    private static UUID addInfrastructure(NewFrontiersWorldData data, SettlementRecord town, BlockPos anchor)
            throws Exception {
        UUID id = UUID.randomUUID();
        data.addRailwayInfrastructure(new RailwayInfrastructureRecord(id,
                RailwayInfrastructureKind.TRACK_SECTION, town.id(), town.factionId(),
                Level.OVERWORLD, anchor, null, RailwayInfrastructureStatus.OPERATIONAL, 1L, 1L, 1L,
                1L, ""));
        return id;
    }

    @Test
    void assignPatrolSetsProfessionAndPersistsActiveRecord() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = addSettlement(data, "PatrolTown");
        NpcRecord npc = addNpc(data, town.id(), "Guard", NpcRecord.NO_PROFESSION);
        RailwaySecurityService service = new RailwaySecurityService(null, data);
        service.start();
        List<BlockPos> route = route(3);

        RailwayPatrolRecord patrol = service.assignPatrol(town.id(), npc.id(), route, 100L);

        assertEquals(npc.id(), patrol.npcId());
        assertEquals(town.id(), patrol.settlementId());
        assertEquals(town.blocId(), patrol.factionId());
        assertEquals(Level.OVERWORLD, patrol.dimension());
        assertEquals(route, patrol.route());
        assertEquals(0, patrol.routeIndex());
        assertEquals(RailwayPatrolStatus.ACTIVE, patrol.status());
        assertEquals(100L, patrol.createdTick());
        assertEquals(100L, patrol.updatedTick());
        assertEquals(100L, patrol.lastProgressTick());
        assertEquals(NpcRole.RAILWAY_GUARD_PROFESSION,
                data.npc(npc.id()).orElseThrow().professionId());
        assertEquals(patrol, data.railwayPatrol(patrol.id()).orElseThrow());
        assertEquals(patrol, service.assignmentForNpc(npc.id()).orElseThrow());
        assertTrue(service.hasActiveDuty(npc.id()));
        assertTrue(RailwaySecurityService.hasActiveDuty(data, npc.id()));
        assertEquals(List.of(patrol), service.list());
        assertTrue(RailwaySecurityService.current().isPresent());
        assertTrue(service.metricsSummary().contains("activePatrols=1"));
    }

    @Test
    void assignPatrolRejectsInvalidSettlementsDimensionsRoutesAndDutyConflicts() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = addSettlement(data, "ConflictTown");
        SettlementRecord otherTown = addSettlement(data, "OtherTown");
        RailwaySecurityService service = new RailwaySecurityService(null, data);
        NpcRecord npc = addNpc(data, town.id(), "Guard", NpcRecord.NO_PROFESSION);

        assertThrows(SettlementDataException.class,
                () -> service.assignPatrol(UUID.randomUUID(), npc.id(), route(2), 1L));
        assertThrows(SettlementDataException.class,
                () -> service.assignPatrol(town.id(), UUID.randomUUID(), route(2), 1L));
        assertThrows(SettlementDataException.class,
                () -> service.assignPatrol(town.id(), npc.id(), List.of(), 1L));
        assertThrows(SettlementDataException.class,
                () -> service.assignPatrol(town.id(), npc.id(),
                        java.util.Arrays.asList((BlockPos) null), 1L));
        assertThrows(SettlementDataException.class,
                () -> service.assignPatrol(town.id(), npc.id(), route(33), 1L));
        assertThrows(SettlementDataException.class,
                () -> service.assignPatrol(town.id(), npc.id(),
                        List.of(new BlockPos(1, 64, 1), new BlockPos(1, 64, 1)), 1L));
        assertThrows(SettlementDataException.class,
                () -> service.assignPatrol(town.id(), npc.id(),
                        List.of(new BlockPos(1, 5000, 1)), 1L));
        assertThrows(SettlementDataException.class,
                () -> service.assignPatrol(town.id(), npc.id(),
                        List.of(new BlockPos(30_000_001, 64, 0)), 1L));

        // Wrong settlement.
        assertThrows(SettlementDataException.class,
                () -> service.assignPatrol(otherTown.id(), npc.id(), route(2), 1L));

        // Dead NPC.
        NpcRecord dead = addNpc(data, town.id(), "Dead", NpcRecord.NO_PROFESSION);
        data.updateNpc(dead.withLifeState(NpcLifeState.DEAD));
        assertThrows(SettlementDataException.class,
                () -> service.assignPatrol(town.id(), dead.id(), route(2), 1L));

        // Dimension mismatch between NPC and settlement.
        NpcRecord netherNpc = new NpcRecord(UUID.randomUUID(), town.id(), "NetherGuard", CULTURE,
                FACTION, NpcRecord.NO_PROFESSION,
                ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse("minecraft:the_nether")),
                new BlockPos(0, 64, 0), null, NpcNeeds.initial(), NpcLifeState.ALIVE, null, 0L);
        data.addNpc(netherNpc);
        assertThrows(SettlementDataException.class,
                () -> service.assignPatrol(town.id(), netherNpc.id(), route(2), 1L));

        // Temporary trade-caravan escort.
        NpcRecord escort = addNpc(data, town.id(), "Escort", NpcRecord.CARAVAN_ESCORT_PROFESSION);
        assertThrows(SettlementDataException.class,
                () -> service.assignPatrol(town.id(), escort.id(), route(2), 1L));

        // Active maintenance worker.
        NpcRecord maintainer = addNpc(data, town.id(), "Maintainer",
                NpcRole.RAILWAY_MAINTAINER_PROFESSION);
        UUID infrastructureId = addInfrastructure(data, town, new BlockPos(0, 64, 0));
        data.addRailwayMaintenance(new RailwayMaintenanceRecord(UUID.randomUUID(), infrastructureId,
                null, town.id(), Level.OVERWORLD, new BlockPos(0, 64, 0),
                RailwayMaintenanceStatus.IN_PROGRESS, null, maintainer.id(), 0, 1L, 1L, 0L,
                "repairing"));
        assertThrows(SettlementDataException.class,
                () -> service.assignPatrol(town.id(), maintainer.id(), route(2), 1L));
        assertTrue(RailwaySecurityService.hasActiveDuty(data, maintainer.id()));

        // Production worker.
        NpcRecord worker = addNpc(data, town.id(), "Farmer", NpcRecord.NO_PROFESSION);
        ProductionSiteRecord site = addProductionSite(data, town, worker.id());
        assertThrows(SettlementDataException.class,
                () -> service.assignPatrol(town.id(), worker.id(), route(2), 1L));
        assertTrue(ProductionSiteService.isProductionWorker(data, worker.id()));

        // Active worker assignment conflicts; RELEASED worker assignment is ignored.
        NpcRecord builder = addNpc(data, town.id(), "Builder", NpcRecord.NO_PROFESSION);
        WorkerAssignment activeAssignment = new WorkerAssignment(UUID.randomUUID(), builder.id(),
                UUID.randomUUID(), "builder", WorkerAssignment.Status.ASSIGNED, 1L);
        data.addWorker(activeAssignment);
        assertThrows(SettlementDataException.class,
                () -> service.assignPatrol(town.id(), builder.id(), route(2), 1L));
        data.removeWorker(activeAssignment.id());
        data.addWorker(new WorkerAssignment(UUID.randomUUID(), builder.id(), UUID.randomUUID(),
                "builder", WorkerAssignment.Status.RELEASED, 2L));
        RailwayPatrolRecord releasedAssignmentPatrol = service.assignPatrol(town.id(), builder.id(),
                route(2), 100L);
        assertEquals(RailwayPatrolStatus.ACTIVE, releasedAssignmentPatrol.status());

        // Already active patrol cannot be assigned twice, but a released one may be reassigned.
        NpcRecord patrolling = addNpc(data, town.id(), "Patrol", NpcRecord.NO_PROFESSION);
        RailwayPatrolRecord first = service.assignPatrol(town.id(), patrolling.id(), route(2), 100L);
        assertThrows(SettlementDataException.class,
                () -> service.assignPatrol(town.id(), patrolling.id(), route(2), 200L));
        service.releasePatrol(first.id(), 200L, "done");
        RailwayPatrolRecord second = service.assignPatrol(town.id(), patrolling.id(), route(3), 300L);
        assertEquals(RailwayPatrolStatus.ACTIVE, second.status());
        assertEquals(3, second.route().size());

        // Inactive settlement.
        SettlementRecord inactiveTown = addSettlement(data, "Inactive");
        NpcRecord inactiveNpc = addNpc(data, inactiveTown.id(), "InactiveGuard", NpcRecord.NO_PROFESSION);
        data.putLifecycle(new SettlementLifecycleRecord(inactiveTown.id(),
                SettlementLifecycleState.DESTROYED, 0, 1, 0, null, UUID.randomUUID(), 1L, 1L,
                "destroyed"));
        assertThrows(SettlementDataException.class,
                () -> service.assignPatrol(inactiveTown.id(), inactiveNpc.id(), route(2), 1L));

        // Failed assignment attempts must not mutate the failed NPCs' professions.
        assertEquals(NpcRecord.NO_PROFESSION, data.npc(worker.id()).orElseThrow().professionId());
        assertEquals(NpcRecord.NO_PROFESSION, data.npc(npc.id()).orElseThrow().professionId());
        assertTrue(data.productionSite(site.id()).isPresent());
    }

    @Test
    void releasePatrolIsIdempotentAndDropsActiveDuty() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = addSettlement(data, "ReleaseTown");
        NpcRecord npc = addNpc(data, town.id(), "Guard", NpcRecord.NO_PROFESSION);
        RailwaySecurityService service = new RailwaySecurityService(null, data);
        RailwayPatrolRecord patrol = service.assignPatrol(town.id(), npc.id(), route(2), 100L);

        RailwayPatrolRecord released = service.releasePatrol(patrol.id(), 200L, "shift ended");
        assertEquals(RailwayPatrolStatus.RELEASED, released.status());
        assertEquals("shift ended", released.message());
        assertEquals(100L, released.createdTick());
        assertEquals(200L, released.updatedTick());
        assertEquals(100L, released.lastProgressTick());
        assertTrue(service.assignmentForNpc(npc.id()).isEmpty());
        assertFalse(service.hasActiveDuty(npc.id()));

        RailwayPatrolRecord repeated = service.releasePatrol(patrol.id(), 300L, "ignored");
        assertEquals(released, repeated);
        assertThrows(SettlementDataException.class,
                () -> service.releasePatrol(UUID.randomUUID(), 300L, "missing"));
    }

    @Test
    void releasePatrolAllowsStaleMissingNpcOrSettlementReference() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = addSettlement(data, "StalePatrolTown");
        NpcRecord npc = addNpc(data, town.id(), "StaleGuard", NpcRecord.NO_PROFESSION);
        RailwaySecurityService service = new RailwaySecurityService(null, data);
        RailwayPatrolRecord patrol = service.assignPatrol(town.id(), npc.id(), route(1), 10L);
        data.removeNpc(npc.id());
        RailwayPatrolRecord released = service.releasePatrol(patrol.id(), 20L, "stale cleanup");
        assertEquals(RailwayPatrolStatus.RELEASED, released.status());
        assertEquals("stale cleanup", released.message());
        assertFalse(service.hasActiveDuty(npc.id()));
    }

    @Test
    void assignWorkerDisarmsConvertedGuardAndRejectsConflicts() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = addSettlement(data, "MaintainerLifecycleTown");
        RailwaySecurityService security = new RailwaySecurityService(null, data);
        NpcRecord armed = addNpc(data, town.id(), "ArmedGuard",
                NpcRole.RAILWAY_GUARD_PROFESSION);
        data.putLoadout(new ArmoryRecords.LoadoutRecord(armed.id(), town.id(), FACTION,
                NpcRole.GUARD.name(), new net.minecraft.world.item.ItemStack(
                        net.minecraft.world.item.Items.IRON_SWORD), List.of(),
                UUID.randomUUID(), ArmoryRecords.LoadoutRecord.STATUS_ISSUED, 1L, "armed guard"));
        NpcRecord builder = addNpc(data, town.id(), "BusyBuilder", NpcRecord.NO_PROFESSION);
        WorkerAssignment assignment = new WorkerAssignment(UUID.randomUUID(), builder.id(),
                UUID.randomUUID(), "builder", WorkerAssignment.Status.ASSIGNED, 1L);
        data.addWorker(assignment);
        NpcRecord patrolNpc = addNpc(data, town.id(), "BusyPatrol", NpcRecord.NO_PROFESSION);
        security.assignPatrol(town.id(), patrolNpc.id(), route(1), 1L);

        UUID infrastructureId = UUID.randomUUID();
        data.addRailwayInfrastructure(new RailwayInfrastructureRecord(infrastructureId,
                RailwayInfrastructureKind.TRACK_SECTION, town.id(), town.factionId(), Level.OVERWORLD,
                new BlockPos(0, 64, 0), UUID.randomUUID(), RailwayInfrastructureStatus.DAMAGED,
                1L, 1L, 1L, 1L, "damaged for test"));
        UUID maintenanceId = UUID.randomUUID();
        data.addRailwayMaintenance(new RailwayMaintenanceRecord(maintenanceId, infrastructureId, null,
                town.id(), Level.OVERWORLD, new BlockPos(0, 64, 0), RailwayMaintenanceStatus.OPEN,
                null, null, 0, 1L, 1L, 0L, "needs repair"));

        Constructor<SettlementService> settlementsCtor =
                SettlementService.class.getDeclaredConstructor(NewFrontiersWorldData.class);
        settlementsCtor.setAccessible(true);
        SettlementService settlements = settlementsCtor.newInstance(data);
        ArmoryService.start(settlements, null, null);
        RailwayInfrastructureService infrastructure =
                new RailwayInfrastructureService(data, null, null);
        RailwayMaintenanceService maintenance =
                new RailwayMaintenanceService(data, null, infrastructure);
        infrastructure.bindMaintenance(maintenance);

        assertThrows(SettlementDataException.class,
                () -> maintenance.assignWorker(maintenanceId, builder.id(), 2L));
        assertThrows(SettlementDataException.class,
                () -> maintenance.assignWorker(maintenanceId, patrolNpc.id(), 2L));

        RailwayMaintenanceRecord assigned = maintenance.assignWorker(maintenanceId, armed.id(), 2L);
        assertEquals(armed.id(), assigned.workerNpcId());
        assertEquals(NpcRole.RAILWAY_MAINTAINER_PROFESSION,
                data.npc(armed.id()).orElseThrow().professionId());
        ArmoryRecords.LoadoutRecord disarmed = data.loadout(armed.id()).orElseThrow();
        assertEquals(NpcRole.CIVILIAN.name(), disarmed.role());
        assertTrue(disarmed.weapon().isEmpty(), "assignment must disarm an armed guard");
        assertTrue(disarmed.carried().stream().anyMatch(
                        stack -> stack.is(net.minecraft.world.item.Items.IRON_SWORD)),
                "unreturnable issued gear remains conserved in the armory record");

        // Stale synthetic source retires infrastructure and restores off-duty profession.
        infrastructure.syncAssets(5L);
        assertTrue(data.railwayInfrastructure(infrastructureId).isEmpty());
        assertEquals(RailwayMaintenanceStatus.CANCELLED,
                data.railwayMaintenance(maintenanceId).orElseThrow().status());
        assertEquals(NpcRecord.NO_PROFESSION,
                data.npc(armed.id()).orElseThrow().professionId());
        assertThrows(SettlementDataException.class,
                () -> data.updateRailwayMaintenance(new RailwayMaintenanceRecord(maintenanceId,
                        infrastructureId, null, town.id(), Level.OVERWORLD, new BlockPos(0, 64, 0),
                        RailwayMaintenanceStatus.OPEN, null, null, 0, 1L, 6L, 0L, "active again")));
    }

    @Test
    void pollReleasesPatrolsForInactiveSettlementOwnershipProfessionAndDeath() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        RailwaySecurityService service = new RailwaySecurityService(null, data);

        SettlementRecord inactiveTown = addSettlement(data, "InactivePollTown");
        NpcRecord inactiveNpc = addNpc(data, inactiveTown.id(), "A", NpcRecord.NO_PROFESSION);
        RailwayPatrolRecord inactivePatrol = service.assignPatrol(inactiveTown.id(), inactiveNpc.id(),
                route(2), 100L);
        data.putLifecycle(new SettlementLifecycleRecord(inactiveTown.id(),
                SettlementLifecycleState.DESTROYED, 0, 1, 0, null, UUID.randomUUID(), 1L, 1L,
                "destroyed"));

        SettlementRecord capturedTown = addSettlement(data, "CapturedPollTown");
        NpcRecord capturedNpc = addNpc(data, capturedTown.id(), "B", NpcRecord.NO_PROFESSION);
        RailwayPatrolRecord capturedPatrol = service.assignPatrol(capturedTown.id(), capturedNpc.id(),
                route(2), 100L);
        data.update(capturedTown.withIdentity(capturedTown.cultureId(), OTHER_FACTION));

        SettlementRecord professionTown = addSettlement(data, "ProfessionPollTown");
        NpcRecord professionNpc = addNpc(data, professionTown.id(), "C", NpcRecord.NO_PROFESSION);
        RailwayPatrolRecord professionPatrol = service.assignPatrol(professionTown.id(),
                professionNpc.id(), route(2), 100L);
        data.updateNpc(data.npc(professionNpc.id()).orElseThrow().withProfession(
                NpcRecord.NO_PROFESSION));

        SettlementRecord deadTown = addSettlement(data, "DeadPollTown");
        NpcRecord deadNpc = addNpc(data, deadTown.id(), "D", NpcRecord.NO_PROFESSION);
        RailwayPatrolRecord deadPatrol = service.assignPatrol(deadTown.id(), deadNpc.id(), route(2),
                100L);
        data.updateNpc(data.npc(deadNpc.id()).orElseThrow().withLifeState(NpcLifeState.DEAD));

        SettlementRecord validTown = addSettlement(data, "ValidPollTown");
        NpcRecord validNpc = addNpc(data, validTown.id(), "E", NpcRecord.NO_PROFESSION);
        RailwayPatrolRecord validPatrol = service.assignPatrol(validTown.id(), validNpc.id(),
                route(2), 100L);

        service.poll(500L);

        assertEquals(RailwayPatrolStatus.RELEASED,
                data.railwayPatrol(inactivePatrol.id()).orElseThrow().status());
        assertTrue(data.railwayPatrol(inactivePatrol.id()).orElseThrow().message()
                .contains("settlement inactive"));
        assertEquals(RailwayPatrolStatus.RELEASED,
                data.railwayPatrol(capturedPatrol.id()).orElseThrow().status());
        assertTrue(data.railwayPatrol(capturedPatrol.id()).orElseThrow().message()
                .contains("ownership changed"));
        assertEquals(RailwayPatrolStatus.RELEASED,
                data.railwayPatrol(professionPatrol.id()).orElseThrow().status());
        assertTrue(data.railwayPatrol(professionPatrol.id()).orElseThrow().message()
                .contains("profession changed"));
        assertEquals(RailwayPatrolStatus.RELEASED,
                data.railwayPatrol(deadPatrol.id()).orElseThrow().status());
        assertTrue(data.railwayPatrol(deadPatrol.id()).orElseThrow().message().contains("dead"));
        assertEquals(RailwayPatrolStatus.ACTIVE,
                data.railwayPatrol(validPatrol.id()).orElseThrow().status());
        assertFalse(service.hasActiveDuty(deadNpc.id()));
        assertTrue(service.hasActiveDuty(validNpc.id()));
    }

    @Test
    void deathAndRemovalHooksReleasePatrolsAndClearMaintenanceWorker() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = addSettlement(data, "DutyLifecycleTown");
        RailwaySecurityService service = new RailwaySecurityService(null, data);

        NpcRecord patrolNpc = addNpc(data, town.id(), "PatrolDied", NpcRecord.NO_PROFESSION);
        RailwayPatrolRecord patrol = service.assignPatrol(town.id(), patrolNpc.id(), route(2), 100L);
        NpcRecord removedNpc = addNpc(data, town.id(), "PatrolRemoved", NpcRecord.NO_PROFESSION);
        RailwayPatrolRecord removedPatrol = service.assignPatrol(town.id(), removedNpc.id(),
                route(2), 100L);

        NpcRecord maintainer = addNpc(data, town.id(), "Maintainer",
                NpcRole.RAILWAY_MAINTAINER_PROFESSION);
        UUID infrastructureId = addInfrastructure(data, town, new BlockPos(0, 64, 0));
        UUID maintenanceId = UUID.randomUUID();
        data.addRailwayMaintenance(new RailwayMaintenanceRecord(maintenanceId, infrastructureId,
                null, town.id(), Level.OVERWORLD, new BlockPos(0, 64, 0),
                RailwayMaintenanceStatus.IN_PROGRESS, null, maintainer.id(), 5, 100L, 100L, 0L,
                "repairing"));
        assertTrue(RailwaySecurityService.hasActiveDuty(data, maintainer.id()));

        service.onNpcDeath(patrolNpc.id(), 150L);
        RailwayPatrolRecord releasedPatrol = data.railwayPatrol(patrol.id()).orElseThrow();
        assertEquals(RailwayPatrolStatus.RELEASED, releasedPatrol.status());
        assertEquals("npc died", releasedPatrol.message());
        assertEquals(150L, releasedPatrol.updatedTick());
        assertFalse(RailwaySecurityService.hasActiveDuty(data, patrolNpc.id()));

        service.onNpcRemoved(removedNpc.id(), 160L);
        RailwayPatrolRecord releasedRemoval = data.railwayPatrol(removedPatrol.id()).orElseThrow();
        assertEquals(RailwayPatrolStatus.RELEASED, releasedRemoval.status());
        assertEquals("npc removed", releasedRemoval.message());
        assertEquals(160L, releasedRemoval.updatedTick());

        service.onNpcDeath(maintainer.id(), 170L);
        RailwayMaintenanceRecord updatedMaintenance = data.railwayMaintenance(maintenanceId)
                .orElseThrow();
        assertNull(updatedMaintenance.workerNpcId());
        assertEquals(RailwayMaintenanceStatus.IN_PROGRESS, updatedMaintenance.status());
        assertNull(updatedMaintenance.projectId());
        assertEquals(5, updatedMaintenance.priority());
        assertEquals("repairing", updatedMaintenance.message());
        assertEquals(100L, updatedMaintenance.createdTick());
        assertEquals(170L, updatedMaintenance.updatedTick());
        assertFalse(RailwaySecurityService.hasActiveDuty(data, maintainer.id()));

        // Releasing again is a no-op and never duplicates records.
        service.onNpcDeath(patrolNpc.id(), 180L);
        assertEquals(1, data.railwayPatrols().stream()
                .filter(record -> patrol.id().equals(record.id())).count());
        assertEquals(RailwayPatrolStatus.RELEASED, data.railwayPatrol(patrol.id()).orElseThrow().status());
        assertEquals(150L, data.railwayPatrol(patrol.id()).orElseThrow().updatedTick());
    }

    @Test
    void protectionClaimsIndexRailwayStationsAndOperationalTrackOwnership() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = addSettlement(data, "RailTown");
        SettlementRecord projectTown = addSettlement(data, "ProjectTown");

        Waypoint source = new Waypoint(UUID.randomUUID(), "Source", Level.OVERWORLD,
                new BlockPos(300, 64, 300), town.id(), WaypointCategory.STORAGE, true, 1L, 1L, "");
        Waypoint destination = new Waypoint(UUID.randomUUID(), "Destination", Level.OVERWORLD,
                new BlockPos(306, 64, 300), town.id(), WaypointCategory.PRODUCTION, true, 1L, 1L, "");
        data.addWaypoint(source);
        data.addWaypoint(destination);
        RailwayRouteDecision decision = new RailwayRouteDecision(UUID.randomUUID(), source.id(),
                destination.id(), Level.OVERWORLD, source.position(), destination.position(),
                List.of(), "", Map.of(), 1, 1L, RailwayRouteStatus.APPROVED, "test");
        data.addRailwayRouteDecision(decision);
        BlockPos stationPos = new BlockPos(200, 64, 200);
        data.addRailwayStation(new RailwayStation(UUID.randomUUID(), town.id(), source.id(),
                UUID.randomUUID(), Level.OVERWORLD, stationPos, RailwayStationRole.BOTH,
                RailwayStationStatus.VALID, 1L, 1L, "station"));
        List<BlockPos> path = new ArrayList<>();
        for (int x = 300; x <= 306; x++) {
            path.add(new BlockPos(x, 64, 300));
        }
        data.addRailwaySegment(new RailwaySegment(UUID.randomUUID(), decision.id(), source.id(),
                destination.id(), Level.OVERWORLD, RailwaySegmentKind.TRACK,
                RailwaySegmentStatus.OPERATIONAL, path, 6, 0, 0, 6, 2L, 2L, "track"));

        // A second segment whose ownership comes from its construction project.
        Waypoint source2 = new Waypoint(UUID.randomUUID(), "Source2", Level.OVERWORLD,
                new BlockPos(400, 64, 400), null, WaypointCategory.STORAGE, true, 1L, 1L, "");
        Waypoint destination2 = new Waypoint(UUID.randomUUID(), "Destination2", Level.OVERWORLD,
                new BlockPos(405, 64, 400), null, WaypointCategory.PRODUCTION, true, 1L, 1L, "");
        data.addWaypoint(source2);
        data.addWaypoint(destination2);
        RailwayRouteDecision decision2 = new RailwayRouteDecision(UUID.randomUUID(), source2.id(),
                destination2.id(), Level.OVERWORLD, source2.position(), destination2.position(),
                List.of(), "", Map.of(), 1, 1L, RailwayRouteStatus.APPROVED, "test2");
        data.addRailwayRouteDecision(decision2);
        List<BlockPos> path2 = new ArrayList<>();
        for (int x = 400; x <= 405; x++) {
            path2.add(new BlockPos(x, 64, 400));
        }
        UUID segment2Id = UUID.randomUUID();
        data.addRailwaySegment(new RailwaySegment(segment2Id, decision2.id(), source2.id(),
                destination2.id(), Level.OVERWORLD, RailwaySegmentKind.TRACK,
                RailwaySegmentStatus.COMPLETED, path2, 5, 0, 0, 5, 2L, 2L, "track2"));
        data.addRailwayConstructionProject(new RailwayConstructionProject(UUID.randomUUID(),
                segment2Id, projectTown.id(), decision2.id(),
                RailwayConstructionStatus.IN_PROGRESS, null, 5, 5, 5, null, Map.of(),
                RailwayRouteGeometry.empty(segment2Id), -1, "", 2L, 2L, 2L, "built"));

        ProtectionService service = ProtectionService.start(data, null);
        data.protectionChanged();
        service.refreshClaims();

        ProtectionService.ClaimHit stationHit = service
                .claimAt(Level.OVERWORLD, stationPos).orElseThrow();
        assertEquals(town.id(), stationHit.settlementId());
        assertEquals("railway_station", stationHit.kind());

        ProtectionService.ClaimHit trackHit = service
                .claimAt(Level.OVERWORLD, new BlockPos(303, 64, 300)).orElseThrow();
        assertEquals(town.id(), trackHit.settlementId());
        assertEquals("railway_track", trackHit.kind());

        ProtectionService.ClaimHit projectTrackHit = service
                .claimAt(Level.OVERWORLD, new BlockPos(402, 64, 400)).orElseThrow();
        assertEquals(projectTown.id(), projectTrackHit.settlementId());
        assertEquals("railway_track", projectTrackHit.kind());

        assertTrue(service.claimAt(Level.OVERWORLD, new BlockPos(900, 64, 900)).isEmpty());
        assertTrue(service.isProtected(Level.OVERWORLD, stationPos));
        assertFalse(service.isAuthorizedId(UUID.randomUUID(), town.id(), false));
    }

    @Test
    void productionRecruitmentExcludesDutyAndProtectedProfessions() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = addSettlement(data, "ProdConflictTown");
        data.ensureEconomy(town.id());
        data.putFactionTerritory(new FactionTerritory(UUID.randomUUID(), FACTION,
                Level.OVERWORLD.location().toString(), List.of(FactionTerritory.chunkKey(62, 62)),
                1L, 0L, 0L, true, "test"));
        RailwaySecurityService security = new RailwaySecurityService(null, data);
        NpcRecord duty = addNpc(data, town.id(), "Duty", NpcRecord.NO_PROFESSION);
        security.assignPatrol(town.id(), duty.id(), List.of(new BlockPos(0, 64, 0)), 100L);
        NpcRecord guard = addNpc(data, town.id(), "Guard", "guard");
        NpcRecord releasedBuilder = addNpc(data, town.id(), "ReleasedBuilder",
                NpcRecord.NO_PROFESSION);
        data.addWorker(new WorkerAssignment(UUID.randomUUID(), releasedBuilder.id(), UUID.randomUUID(),
                "builder", WorkerAssignment.Status.RELEASED, 1L));
        NpcRecord plain = addNpc(data, town.id(), "Plain", NpcRecord.NO_PROFESSION);

        ProductionRegistry registry = ProductionRegistry.loadClasspath();
        ProductionDefinition definition = registry.get(ResourceLocation.parse("newfrontiers:wheat_farm"))
                .orElseThrow();
        BlockPos sitePos = new BlockPos(1000, 64, 1000);
        ProductionSiteRecord site = new ProductionSiteRecord(UUID.randomUUID(), definition.id(),
                Level.OVERWORLD.location().toString(), sitePos,
                definition.allowedBuildingIds().getFirst(), 0, town.factionId(), town.id(),
                town.cultureId(), ProductionSiteRecord.Status.ACTIVE, 1, 1, "", List.of(),
                definition.dormitoryCapacity(), definition.workplaceJobs(),
                definition.storageCapacity(), Map.of(), 0L, 0L, 0L, 0L, 0L, -1L, 0L, 0L, 0L, 0L,
                "test");
        data.addProductionSite(site);
        ProductionSiteService service = new ProductionSiteService(data, registry,
                () -> 24000L, null, null,
                (owner, name, dimension, pos, tick) -> null).configureLimits(256, 30);
        service.runPass();

        ProductionSiteRecord after = data.productionSite(site.id()).orElseThrow();
        assertFalse(after.workerNpcIds().contains(duty.id()));
        assertFalse(after.workerNpcIds().contains(guard.id()));
        assertTrue(after.workerNpcIds().contains(releasedBuilder.id()));
        assertTrue(after.workerNpcIds().contains(plain.id()));
        assertEquals(NpcRole.RAILWAY_GUARD_PROFESSION,
                data.npc(duty.id()).orElseThrow().professionId());
        assertEquals("newfrontiers:guard", data.npc(guard.id()).orElseThrow().professionId());
        assertEquals("newfrontiers:farmer", data.npc(releasedBuilder.id()).orElseThrow().professionId());
        assertEquals("newfrontiers:farmer", data.npc(plain.id()).orElseThrow().professionId());
        assertTrue(security.hasActiveDuty(duty.id()));
    }

    @Test
    void infrastructureAutoRecruitmentSkipsProductionWorkersAndActiveRailwayDuty() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = addSettlement(data, "InfraConflictTown");
        RailwaySecurityService security = new RailwaySecurityService(null, data);
        NpcRecord duty = addNpc(data, town.id(), "Duty", NpcRecord.NO_PROFESSION);
        security.assignPatrol(town.id(), duty.id(), List.of(new BlockPos(0, 64, 0)), 100L);
        NpcRecord productionWorker = addNpc(data, town.id(), "Farmer", NpcRecord.NO_PROFESSION);
        addProductionSite(data, town, productionWorker.id());

        ItemResource stone = STONE;
        ResourceLocation storageId = ResourceLocation.parse("newfrontiers:test_storage");
        StructureBlueprint structure = new StructureBlueprint(new Vec3i(1, 1, 1),
                List.of(new StructureBlueprint.Operation(0, 0, 0, 0, 0, 0, "minecraft:stone", false)));
        InfrastructureDefinition definition = new InfrastructureDefinition(storageId, "Test Storage",
                "", InfrastructureCategory.STORAGE, SettlementStage.CAMP, Set.of(), Set.of(),
                PlacementPolicy.AIR_ONLY, "NONE", structure, Map.of(stone, 1), 1, 1, 1, 60,
                "test", WaypointCategory.STORAGE, List.of(new BlockPos(0, 0, 0)), null, 0.0,
                new BlockPos(0, 0, 0), List.of(), "test");
        InfrastructureRegistry registry = InfrastructureRegistry.of(Map.of(storageId, definition));
        InfrastructureFakeWorld world = new InfrastructureFakeWorld();
        InMemoryMaterialStore store = new InMemoryMaterialStore();
        store.add(stone, 2);
        world.store = store;
        InfrastructureService service = InfrastructureService.forData(data, world, registry,
                WaypointService.forData(data), NetworkService.forData(data))
                .withClock(() -> 100L)
                .withLimits(8, 8, 1, 256);
        InfrastructureProject project = service.createProject(town.id(), storageId);
        assertEquals(InfrastructureProjectStatus.WAITING_FOR_WORKERS, project.status());
        service.advanceProject(project.id(), 8);
        assertEquals(InfrastructureProjectStatus.WAITING_FOR_WORKERS,
                service.project(project.id()).orElseThrow().status());
        assertTrue(data.workers().stream().noneMatch(worker -> duty.id().equals(worker.npcId())
                || productionWorker.id().equals(worker.npcId())));

        NpcRecord plain = addNpc(data, town.id(), "Plain", NpcRecord.NO_PROFESSION);
        service.advanceProject(project.id(), 8);
        assertEquals(InfrastructureProjectStatus.COMPLETED,
                service.project(project.id()).orElseThrow().status());
        assertTrue(data.workers().isEmpty());
        assertEquals(NpcRole.RAILWAY_GUARD_PROFESSION,
                data.npc(duty.id()).orElseThrow().professionId());
        assertEquals(NpcRecord.NO_PROFESSION,
                data.npc(productionWorker.id()).orElseThrow().professionId());
        assertTrue(data.npc(plain.id()).isPresent());
    }

    @Test
    void armoryRolePolicyMapsRailwayGuardToGuardAndKeepsMaintainerNonCombat() throws Exception {
        assertEquals(NpcRole.GUARD, NpcRole.fromProfession("newfrontiers:railway_guard"));
        assertEquals(NpcRole.CIVILIAN, NpcRole.fromProfession("newfrontiers:railway_maintainer"));
        assertTrue(NpcRole.isRailwayMaintainer("newfrontiers:railway_maintainer"));
        assertFalse(NpcRole.isRailwayMaintainer("newfrontiers:railway_guard"));
        assertFalse(NpcRole.isRailwayMaintainer("guard"));

        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = new SettlementRecord(UUID.randomUUID(), "ArmoryRailTown", CULTURE,
                FACTION, Level.OVERWORLD, new BlockPos(0, 64, 0), SettlementStage.TOWN, 1, 0L);
        data.add(town);
        NpcRecord maintainer = addNpc(data, town.id(), "Maintainer",
                NpcRole.RAILWAY_MAINTAINER_PROFESSION);
        NpcRecord guard = addNpc(data, town.id(), "RailwayGuard",
                NpcRole.RAILWAY_GUARD_PROFESSION);

        Constructor<SettlementService> settlementsCtor =
                SettlementService.class.getDeclaredConstructor(NewFrontiersWorldData.class);
        settlementsCtor.setAccessible(true);
        SettlementService settlements = settlementsCtor.newInstance(data);
        Constructor<ArmoryService> armoryCtor = ArmoryService.class.getDeclaredConstructor(
                SettlementService.class, MinecraftServer.class, SimulationScheduler.class);
        armoryCtor.setAccessible(true);
        ArmoryService armory = armoryCtor.newInstance(settlements, null, null);

        ArmoryRecords.LoadoutRecord maintainerLoadout = armory.ensureLoadout(maintainer.id(), null);
        assertEquals(NpcRole.CIVILIAN.name(), maintainerLoadout.role());
        assertTrue(maintainerLoadout.weapon().isEmpty());
        assertTrue(maintainerLoadout.carried().isEmpty());
        assertTrue(maintainerLoadout.message().contains("non-combat"));
        ArmoryRecords.LoadoutRecord repeated = armory.ensureLoadout(maintainer.id(), NpcRole.GUARD);
        assertEquals(NpcRole.CIVILIAN.name(), repeated.role());
        assertTrue(repeated.weapon().isEmpty());

        ArmoryRecords.LoadoutRecord guardLoadout = armory.ensureLoadout(guard.id(), null);
        assertEquals(NpcRole.GUARD.name(), guardLoadout.role());
        assertTrue(guardLoadout.weapon().isEmpty(),
                "no warehouse stock means guard receives an unarmed GUARD loadout");

        // An already-armed NPC converted to railway maintainer must be disarmed; returned gear
        // remains conserved in the armory record rather than being silently deleted.
        NpcRecord armed = addNpc(data, town.id(), "FormerGuard", "newfrontiers:railway_guard");
        data.putLoadout(new ArmoryRecords.LoadoutRecord(armed.id(), town.id(), FACTION,
                NpcRole.GUARD.name(), new net.minecraft.world.item.ItemStack(
                        net.minecraft.world.item.Items.IRON_SWORD), List.of(),
                UUID.nameUUIDFromBytes(("issued-armed:" + armed.id()).getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                ArmoryRecords.LoadoutRecord.STATUS_ISSUED, 1L, "armed guard"));
        data.updateNpc(armed.withProfession(NpcRole.RAILWAY_MAINTAINER_PROFESSION));
        ArmoryRecords.LoadoutRecord disarmed = armory.ensureLoadout(armed.id(), NpcRole.GUARD);
        assertEquals(NpcRole.CIVILIAN.name(), disarmed.role());
        assertTrue(disarmed.weapon().isEmpty(), "converted maintainer must not keep an issued weapon");
        assertTrue(disarmed.carried().size() == 1
                        && disarmed.carried().getFirst().is(net.minecraft.world.item.Items.IRON_SWORD),
                "unreturnable issued gear is conserved in the armory record");
        assertEquals(ArmoryRecords.LoadoutRecord.STATUS_PENDING_DISCREPANCY, disarmed.status());
    }

    private static final class InfrastructureFakeWorld implements ConstructionWorld {
        private final Map<Long, String> blocks = new HashMap<>();
        private MaterialStore store;
        private boolean loaded = true;

        @Override
        public boolean isChunkLoaded(ResourceKey<Level> dimension, BlockPos pos) {
            return loaded;
        }

        @Override
        public BlockKind kindAt(ResourceKey<Level> dimension, BlockPos pos) {
            if (!loaded) return BlockKind.UNLOADED;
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

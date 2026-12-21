// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.persistence.SettlementDevelopmentRequest;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.lifecycle.SettlementLiquidationService;
import com.newfrontiers.planning.CityBlueprint;
import com.newfrontiers.planning.CityBlueprintArchive;
import com.newfrontiers.planning.PlannerConfig;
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
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class SettlementDevelopmentConstructionTest {
    private static final ResourceLocation BUILDING = ResourceLocation.parse("newfrontiers:test_house");
    private static final ItemResource PLANKS = ItemResource.of(ResourceLocation.parse("minecraft:oak_planks"));
    private static final String OWNER = "newfrontiers:new_world_union";
    private static final String ENEMY = "newfrontiers:eastern_pact";

    @BeforeAll
    static void bootstrap() {
        try {
            Class<?> loadingModList = Class.forName("net.neoforged.fml.loading.LoadingModList");
            java.lang.reflect.Field instance = loadingModList.getDeclaredField("INSTANCE");
            instance.setAccessible(true);
            if (instance.get(null) == null) {
                var of = loadingModList.getMethod("of", List.class, List.class, List.class, List.class, Map.class);
                instance.set(null, of.invoke(null, List.of(), List.of(), List.of(), List.of(), Map.of()));
            }
            SharedConstants.tryDetectVersion();
            net.minecraft.server.Bootstrap.bootStrap();
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new RuntimeException(e);
        }
    }

    private static BuildingRegistry registry() {
        StructureBlueprint structure = new StructureBlueprint(new Vec3i(2, 1, 1), List.of(
                new StructureBlueprint.Operation(0, 0, 0, 1, 0, 0, "minecraft:oak_planks", false)));
        BuildingDefinition definition = new BuildingDefinition(BUILDING, "Test House", "", SettlementStage.CAMP,
                Set.of(), Set.of(), structure, Map.of(PLANKS, 2), BuildingCategory.HOUSING,
                PlacementPolicy.AIR_ONLY, "housing", false, false, null, "test", 1, 100);
        return BuildingRegistry.of(Map.of(BUILDING, definition));
    }

    static CityBlueprint blueprint(UUID settlementId, String buildingId, int width, int height, int depth,
            int plotCount, int rotation) {
        List<CityBlueprint.Plot> plots = new ArrayList<>();
        for (int i = 0; i < plotCount; i++) {
            int x = i * 4;
            int rw = rotation % 2 == 0 ? width : depth;
            int rd = rotation % 2 == 0 ? depth : width;
            plots.add(new CityBlueprint.Plot(String.format(java.util.Locale.ROOT, "plot-%02d", i + 1), "MAIN",
                    buildingId, "HOUSING", new CityBlueprint.Point3(x, 64, 0), rotation,
                    new CityBlueprint.Box(x, 64, 0, x + rw - 1, 64 + height - 1, rd - 1),
                    rw, height, rd,
                    new CityBlueprint.Entrance(new CityBlueprint.Point3(x, 64, 0),
                            new CityBlueprint.Point3(x, 64, -1), "north", null, null, false),
                    "north", 63, Map.of(), List.of(), Map.of(), false, 0.0, "reserved test plot"));
        }
        PlannerConfig config = new PlannerConfig();
        CityBlueprint.Capacity capacity = new CityBlueprint.Capacity(plotCount, 0, 0, plotCount, plotCount, 0,
                true, true);
        return new CityBlueprint(UUID.randomUUID(), settlementId, "minecraft:overworld",
                PlannerConfig.PLANNING_VERSION, PlannerConfig.SCHEMA_VERSION, 1, 1_000L, config.seed,
                config.fingerprint(), config, "PLANNED", "", "test", new CityBlueprint.Point3(0, 64, 0), capacity,
                null, null, null, plots, List.of(), null, null, null, null, null, null, null, List.of(), List.of(),
                List.of());
    }

    static void putBlueprint(NewFrontiersWorldData data, SettlementRecord record, CityBlueprint blueprint)
            throws Exception {
        CityBlueprintArchive archive = CityBlueprintArchive.empty(record.id()).addRevision(blueprint, "test");
        data.putSettlementBlueprintArchive(record.id(), archive.toJsonString());
    }

    private static SettlementRecord settlement(NewFrontiersWorldData data) throws Exception {
        SettlementRecord record = new SettlementRecord(UUID.randomUUID(), "ConstructionTown",
                "newfrontiers:north_american", OWNER, Level.OVERWORLD, new BlockPos(0, 64, 0),
                SettlementStage.CAMP, 1, 0L);
        data.add(record);
        putBlueprint(data, record, blueprint(record.id(), BUILDING.toString(), 2, 1, 1, 6, 0));
        return record;
    }

    private static SettlementDevelopmentRequest request(NewFrontiersWorldData data, SettlementRecord town, long tick)
            throws Exception {
        SettlementDevelopmentRequest request = new SettlementDevelopmentRequest(UUID.randomUUID(), town.id(),
                BUILDING.toString(), 100, tick, SettlementDevelopmentRequest.Status.PENDING, "test");
        data.addDevelopmentRequest(request);
        return request;
    }

    private static SettlementDevelopmentProject runToTerminal(SettlementDevelopmentConstructionService service,
            UUID projectId, long tick) throws Exception {
        SettlementDevelopmentProject project = service.data().developmentProject(projectId).orElseThrow();
        for (int i = 0; i < 32 && project.status().isActive(); i++) {
            project = service.advanceProject(projectId, tick + i);
        }
        return project;
    }

    @Test
    void completeLifecycleReservesConsumesPlacesBlocksAndRegistersBuilding() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data);
        SettlementEconomy economy = data.ensureEconomy(town.id());
        economy.ledger().add(PLANKS, 5L);
        SettlementDevelopmentRequest request = request(data, town, 1L);
        FakeWorld world = new FakeWorld();
        BuildingRegistry registry = registry();
        SettlementDevelopmentConstructionService service = new SettlementDevelopmentConstructionService(
                data, null, world, registry, null);
        SettlementDevelopmentProject project = service.createProject(request.id(), 2L);
        assertEquals(SettlementDevelopmentProject.Status.PROPOSED, project.status());
        assertEquals(2, project.requiredResources().get(PLANKS));
        assertEquals(2, project.totalBlocks());
        project = runToTerminal(service, project.id(), 10L);
        assertEquals(SettlementDevelopmentProject.Status.COMPLETED, project.status(), project.message());
        assertEquals(project.totalBlocks(), project.blockIndex());
        assertEquals(2, project.consumedResources().get(PLANKS));
        assertTrue(project.reservedResources().isEmpty());
        assertEquals(3L, economy.ledger().balance(PLANKS), "only exact blueprint quantity consumed");
        assertEquals(0L, economy.ledger().reserved(PLANKS));
        assertEquals(1, data.buildings().size());
        assertEquals(project.id(), data.buildings().getFirst().id());
        assertEquals(project.origin(), data.buildings().getFirst().origin());
        assertEquals(2, world.placedCount("minecraft:oak_planks"));
        assertEquals(SettlementDevelopmentRequest.Status.COMPLETED,
                data.developmentRequest(request.id()).orElseThrow().status());
        assertEquals(1, data.developmentProjectsForSettlement(town.id()).size(),
                "duplicate requests for the same request id must not create duplicate projects");
    }

    @Test
    void insufficientResourcesBlocksSafelyWithoutReservationOrPlacement() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data);
        data.ensureEconomy(town.id()).ledger().add(PLANKS, 1L);
        SettlementDevelopmentRequest request = request(data, town, 1L);
        FakeWorld world = new FakeWorld();
        SettlementDevelopmentConstructionService service = new SettlementDevelopmentConstructionService(
                data, null, world, registry(), null);
        SettlementDevelopmentProject project = service.createProject(request.id(), 2L);
        for (int i = 0; i < 4; i++) project = service.advanceProject(project.id(), 10L + i);
        assertEquals(SettlementDevelopmentProject.Status.BLOCKED, project.status());
        assertTrue(project.message().contains("insufficient resources"));
        assertEquals(0L, data.ensureEconomy(town.id()).ledger().reserved(PLANKS));
        assertEquals(1L, data.ensureEconomy(town.id()).ledger().balance(PLANKS));
        assertEquals(0, world.placedCount("minecraft:oak_planks"));
        assertTrue(data.buildings().isEmpty());
    }

    @Test
    void invalidTerrainBlocksSafelyWithoutForceLoadingOrDestruction() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data);
        data.ensureEconomy(town.id()).ledger().add(PLANKS, 5L);
        SettlementDevelopmentRequest request = request(data, town, 1L);
        FakeWorld world = new FakeWorld();
        world.airGround = true;
        SettlementDevelopmentConstructionService service = new SettlementDevelopmentConstructionService(
                data, null, world, registry(), null);
        SettlementDevelopmentProject project = service.createProject(request.id(), 2L);
        for (int i = 0; i < 4; i++) project = service.advanceProject(project.id(), 10L + i);
        assertEquals(SettlementDevelopmentProject.Status.BLOCKED, project.status());
        assertTrue(project.message().contains("no valid"));
        assertEquals(5L, data.ensureEconomy(town.id()).ledger().balance(PLANKS));
        assertEquals(0L, data.ensureEconomy(town.id()).ledger().reserved(PLANKS));
        assertEquals(0, world.placedCount("minecraft:oak_planks"));
    }

    @Test
    void twoActiveProjectsCannotOccupyOverlappingSites() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data);
        data.ensureEconomy(town.id()).ledger().add(PLANKS, 10L);
        SettlementDevelopmentRequest r1 = request(data, town, 1L);
        SettlementDevelopmentRequest r2 = new SettlementDevelopmentRequest(UUID.randomUUID(), town.id(),
                BUILDING.toString(), 100, 2L, SettlementDevelopmentRequest.Status.PENDING, "test2");
        data.addDevelopmentRequest(r2);
        FakeWorld world = new FakeWorld();
        SettlementDevelopmentConstructionService service = new SettlementDevelopmentConstructionService(
                data, null, world, registry(), null);
        SettlementDevelopmentProject p1 = service.createProject(r1.id(), 2L);
        SettlementDevelopmentProject p2 = service.createProject(r2.id(), 2L);
        p1 = service.advanceProject(p1.id(), 10L);
        p1 = service.advanceProject(p1.id(), 11L);
        p2 = service.advanceProject(p2.id(), 10L);
        p2 = service.advanceProject(p2.id(), 11L);
        assertEquals(SettlementDevelopmentProject.Status.SITE_RESERVED, p1.status());
        assertEquals(SettlementDevelopmentProject.Status.SITE_RESERVED, p2.status());
        assertFalse(overlaps(p1, p2), "active project sites must not overlap");
    }

    private static boolean overlaps(SettlementDevelopmentProject a, SettlementDevelopmentProject b) {
        return a.origin().getX() < b.origin().getX() + 2 && a.origin().getX() + 2 > b.origin().getX()
                && a.origin().getZ() < b.origin().getZ() + 1 && a.origin().getZ() + 1 > b.origin().getZ();
    }

    @Test
    void crashAfterWorldPlacementBeforeProgressPersistConsumesExactlyOnceOnRecovery() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data);
        data.ensureEconomy(town.id()).ledger().add(PLANKS, 5L);
        SettlementDevelopmentRequest request = request(data, town, 1L);
        FakeWorld world = new FakeWorld();
        BuildingRegistry registry = registry();
        SettlementDevelopmentConstructionService service = new SettlementDevelopmentConstructionService(
                data, null, world, registry, null);
        SettlementDevelopmentProject project = service.createProject(request.id(), 2L);
        // Advance to CONSTRUCTING with reservations, then simulate a persisted world block without save.
        for (int i = 0; i < 3; i++) project = service.advanceProject(project.id(), 10L + i);
        assertEquals(SettlementDevelopmentProject.Status.MATERIALS_RESERVED, project.status());
        project = service.advanceProject(project.id(), 20L);
        assertEquals(SettlementDevelopmentProject.Status.CONSTRUCTING, project.status());
        assertEquals(0, project.blockIndex());
        int[] first = BlueprintRotation.rotateOffset(0, 0, 0, 2, 1, project.rotation());
        BlockPos firstPos = project.origin().offset(first[0], first[1], first[2]);
        world.place(Level.OVERWORLD, firstPos, "minecraft:oak_planks");
        SettlementDevelopmentProject recovered = runToTerminal(service, project.id(), 30L);
        assertEquals(SettlementDevelopmentProject.Status.COMPLETED, recovered.status(), recovered.message());
        assertEquals(2, recovered.consumedResources().get(PLANKS));
        assertEquals(3L, data.ensureEconomy(town.id()).ledger().balance(PLANKS));
        assertEquals(0L, data.ensureEconomy(town.id()).ledger().reserved(PLANKS));
        assertEquals(2, world.placedCount("minecraft:oak_planks"));
    }

    @Test
    void restartResumesConstructionAndConsumedResourcesAreNotDuplicated() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data);
        data.ensureEconomy(town.id()).ledger().add(PLANKS, 5L);
        SettlementDevelopmentRequest request = request(data, town, 1L);
        FakeWorld world = new FakeWorld();
        BuildingRegistry registry = registry();
        SettlementDevelopmentConstructionService service = new SettlementDevelopmentConstructionService(
                data, null, world, registry, null);
        SettlementDevelopmentProject project = service.createProject(request.id(), 2L);
        for (int i = 0; i < 4; i++) project = service.advanceProject(project.id(), 10L + i);
        assertTrue(project.status() == SettlementDevelopmentProject.Status.MATERIALS_RESERVED
                || project.status() == SettlementDevelopmentProject.Status.CONSTRUCTING);
        var saved = data.save(new net.minecraft.nbt.CompoundTag(), null);
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(saved, null);
        SettlementDevelopmentConstructionService restarted = new SettlementDevelopmentConstructionService(
                loaded, null, world, registry, null);
        SettlementDevelopmentProject done = runToTerminal(restarted, project.id(), 50L);
        assertEquals(SettlementDevelopmentProject.Status.COMPLETED, done.status(), done.message());
        assertEquals(2, done.consumedResources().get(PLANKS));
        assertEquals(3L, loaded.ensureEconomy(town.id()).ledger().balance(PLANKS));
        assertEquals(0L, loaded.ensureEconomy(town.id()).ledger().reserved(PLANKS));
        assertEquals(1, loaded.buildings().size());
        assertEquals(com.newfrontiers.core.persistence.NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, loaded.schemaVersion());
    }

    @Test
    void captureKeepsProjectAliveWhileDestructionCancelsAndReleasesReservations() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data);
        data.ensureEconomy(town.id()).ledger().add(PLANKS, 5L);
        SettlementDevelopmentRequest request = request(data, town, 1L);
        FakeWorld world = new FakeWorld();
        BuildingRegistry registry = registry();
        SettlementDevelopmentConstructionService service = new SettlementDevelopmentConstructionService(
                data, null, world, registry, null);
        SettlementDevelopmentProject project = service.createProject(request.id(), 2L);
        for (int i = 0; i < 4; i++) project = service.advanceProject(project.id(), 10L + i);
        assertEquals(SettlementDevelopmentProject.Status.CONSTRUCTING, project.status());
        Constructor<SettlementService> ctor = SettlementService.class.getDeclaredConstructor(NewFrontiersWorldData.class);
        ctor.setAccessible(true);
        SettlementService settlements = ctor.newInstance(data);
        settlements.capture(town.id(), ENEMY, 20L);
        assertEquals(2L, data.ensureEconomy(town.id()).ledger().reserved(PLANKS),
                "capture preserves active project reservations and ledger");
        SettlementDevelopmentProject afterCapture = runToTerminal(service, project.id(), 30L);
        assertEquals(SettlementDevelopmentProject.Status.COMPLETED, afterCapture.status());

        SettlementDevelopmentProject second = service.createProject(request(data, town, 40L).id(), 41L);
        for (int i = 0; i < 4; i++) second = service.advanceProject(second.id(), 42L + i);
        assertEquals(SettlementDevelopmentProject.Status.CONSTRUCTING, second.status());
        long reservedBefore = data.ensureEconomy(town.id()).ledger().reserved(PLANKS);
        assertTrue(reservedBefore > 0);
        assertNotNull(SettlementLiquidationService.ensureRequested(data, town.id(), 50L, "hostile",
                com.newfrontiers.lifecycle.DestructionCause.HOSTILE_FACTION, OWNER));
        SettlementDevelopmentProject cancelled = data.developmentProject(second.id()).orElseThrow();
        assertEquals(SettlementDevelopmentProject.Status.CANCELLED, cancelled.status());
        assertEquals(reservedBefore - 2L, data.ensureEconomy(town.id()).ledger().reserved(PLANKS),
                "destruction cancellation releases project reservations before ledger lock");
        for (int i = 0; i < 4; i++) service.advanceProject(second.id(), 60L + i);
        assertEquals(SettlementDevelopmentProject.Status.CANCELLED,
                data.developmentProject(second.id()).orElseThrow().status());
    }

    @Test
    void duplicateActiveProjectForSameRequestRejected() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data);
        data.ensureEconomy(town.id()).ledger().add(PLANKS, 5L);
        SettlementDevelopmentRequest request = request(data, town, 1L);
        SettlementDevelopmentConstructionService service = new SettlementDevelopmentConstructionService(
                data, null, new FakeWorld(), registry(), null);
        SettlementDevelopmentProject project = service.createProject(request.id(), 2L);
        assertEquals(project, service.createProject(request.id(), 3L));
        assertEquals(1, data.developmentProjects().size());
        SettlementDevelopmentProject duplicate = new SettlementDevelopmentProject(UUID.randomUUID(), request.id(),
                town.id(), BUILDING, Level.OVERWORLD, BlockPos.ZERO, 0,
                SettlementDevelopmentProject.Status.PROPOSED, 0, project.requiredResources(), Map.of(), Map.of(),
                2, 4L, 4L, "duplicate");
        assertThrows(SettlementDataException.class, () -> data.addDevelopmentProject(duplicate));
    }

    @Test
    void schema24MigratesAdditivelyToSchema25WithEmptyDevelopmentProjects() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data);
        var tag = data.save(new net.minecraft.nbt.CompoundTag(), null);
        tag.putInt("schemaVersion", 24);
        tag.remove("settlementDevelopmentProjects");
        NewFrontiersWorldData migrated = NewFrontiersWorldData.load(tag, null);
        assertEquals(com.newfrontiers.core.persistence.NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, migrated.schemaVersion());
        assertEquals(com.newfrontiers.core.persistence.NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, migrated.save(new net.minecraft.nbt.CompoundTag(), null).getInt("schemaVersion"));
        assertTrue(migrated.developmentProjects().isEmpty());
        assertTrue(migrated.get(town.id()).isPresent());
    }

    @Test
    void blockedProjectRejectionAndDestructionCleanupReleaseReservations() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data);
        data.ensureEconomy(town.id()).ledger().add(PLANKS, 10L);
        SettlementDevelopmentRequest rejectRequest = request(data, town, 1L);
        SettlementDevelopmentRequest destroyRequest = new SettlementDevelopmentRequest(UUID.randomUUID(), town.id(),
                BUILDING.toString(), 100, 2L, SettlementDevelopmentRequest.Status.PENDING, "destroy");
        data.addDevelopmentRequest(destroyRequest);
        FakeWorld world = new FakeWorld();
        SettlementDevelopmentConstructionService service = new SettlementDevelopmentConstructionService(
                data, null, world, registry(), null);
        SettlementDevelopmentProject toReject = service.createProject(rejectRequest.id(), 2L);
        for (int i = 0; i < 4; i++) toReject = service.advanceProject(toReject.id(), 10L + i);
        world.failPlace = true;
        toReject = service.advanceProject(toReject.id(), 20L);
        assertEquals(SettlementDevelopmentProject.Status.BLOCKED, toReject.status());
        assertEquals(2L, data.ensureEconomy(town.id()).ledger().reserved(PLANKS));
        java.lang.reflect.Field currentField = SettlementDevelopmentConstructionService.class
                .getDeclaredField("current");
        currentField.setAccessible(true);
        currentField.set(null, service);
        try {
            new com.newfrontiers.economy.SettlementDevelopmentService(data)
                    .reject(rejectRequest.id(), "rejected", 30L);
        } finally {
            currentField.set(null, null);
        }
        assertEquals(SettlementDevelopmentProject.Status.CANCELLED,
                data.developmentProject(toReject.id()).orElseThrow().status());
        assertEquals(0L, data.ensureEconomy(town.id()).ledger().reserved(PLANKS));

        SettlementDevelopmentProject toDestroy = service.createProject(destroyRequest.id(), 40L);
        for (int i = 0; i < 4; i++) toDestroy = service.advanceProject(toDestroy.id(), 41L + i);
        world.failPlace = true;
        toDestroy = service.advanceProject(toDestroy.id(), 50L);
        assertEquals(SettlementDevelopmentProject.Status.BLOCKED, toDestroy.status());
        assertEquals(2L, data.ensureEconomy(town.id()).ledger().reserved(PLANKS));
        SettlementDevelopmentConstructionService.cancelActiveForSettlement(data, town.id(), 60L, "destroyed");
        assertEquals(SettlementDevelopmentProject.Status.CANCELLED,
                data.developmentProject(toDestroy.id()).orElseThrow().status());
        assertEquals(0L, data.ensureEconomy(town.id()).ledger().reserved(PLANKS));
        assertEquals(10L, data.ensureEconomy(town.id()).ledger().balance(PLANKS));
    }

    @Test
    void reverseRecoveryRestoresMissingBlockButRefusesAlteredSolidBlock() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data);
        data.ensureEconomy(town.id()).ledger().add(PLANKS, 5L);
        SettlementDevelopmentRequest request = request(data, town, 1L);
        FakeWorld world = new FakeWorld();
        SettlementDevelopmentConstructionService service = new SettlementDevelopmentConstructionService(
                data, null, world, registry(), null);
        SettlementDevelopmentProject project = service.createProject(request.id(), 2L);
        for (int i = 0; i < 4; i++) project = service.advanceProject(project.id(), 10L + i);
        world.allowPlacesBeforeFailure = 1;
        project = service.advanceProject(project.id(), 20L);
        assertEquals(SettlementDevelopmentProject.Status.BLOCKED, project.status());
        assertEquals(1, project.blockIndex());
        int[] rotated = BlueprintRotation.rotateOffset(0, 0, 0, 2, 1, project.rotation());
        BlockPos firstPos = project.origin().offset(rotated[0], rotated[1], rotated[2]);
        world.allowPlacesBeforeFailure = -1;
        world.blocks.remove(firstPos.asLong());
        SettlementDevelopmentProject retried = service.retryProject(project.id(), 25L);
        SettlementDevelopmentProject restored = runToTerminal(service, retried.id(), 30L);
        assertEquals(SettlementDevelopmentProject.Status.COMPLETED, restored.status(), restored.message());
        assertEquals(2, restored.consumedResources().get(PLANKS));
        assertEquals(3L, data.ensureEconomy(town.id()).ledger().balance(PLANKS));

        NewFrontiersWorldData other = NewFrontiersWorldData.empty();
        SettlementRecord otherTown = settlement(other);
        other.ensureEconomy(otherTown.id()).ledger().add(PLANKS, 5L);
        SettlementDevelopmentRequest secondRequest = request(other, otherTown, 1L);
        FakeWorld otherWorld = new FakeWorld();
        SettlementDevelopmentConstructionService otherService = new SettlementDevelopmentConstructionService(
                other, null, otherWorld, registry(), null);
        SettlementDevelopmentProject second = otherService.createProject(secondRequest.id(), 2L);
        for (int i = 0; i < 4; i++) second = otherService.advanceProject(second.id(), 10L + i);
        otherWorld.allowPlacesBeforeFailure = 1;
        second = otherService.advanceProject(second.id(), 20L);
        assertEquals(SettlementDevelopmentProject.Status.BLOCKED, second.status());
        int[] rotated2 = BlueprintRotation.rotateOffset(0, 0, 0, 2, 1, second.rotation());
        BlockPos alteredPos = second.origin().offset(rotated2[0], rotated2[1], rotated2[2]);
        otherWorld.allowPlacesBeforeFailure = -1;
        otherWorld.blocks.put(alteredPos.asLong(), "minecraft:chest");
        SettlementDevelopmentProject retriedSecond = otherService.retryProject(second.id(), 25L);
        second = otherService.advanceProject(retriedSecond.id(), 30L);
        assertEquals(SettlementDevelopmentProject.Status.BLOCKED, second.status());
        assertTrue(second.message().contains("recovery refused"), second.message());
        assertEquals("minecraft:chest", otherWorld.blocks.get(alteredPos.asLong()));
    }

    private static final class FakeWorld implements ConstructionWorld {
        final Map<Long, String> blocks = new HashMap<>();
        boolean airGround;
        boolean failPlace;
        int allowPlacesBeforeFailure = -1;

        private static long key(BlockPos pos) {
            return pos.asLong();
        }

        @Override
        public boolean isChunkLoaded(ResourceKey<Level> dimension, BlockPos pos) {
            return true;
        }

        @Override
        public BlockKind kindAt(ResourceKey<Level> dimension, BlockPos pos) {
            String state = blocks.get(key(pos));
            if (state != null) {
                return state.equals("minecraft:air") ? BlockKind.AIR : BlockKind.SOLID;
            }
            if (airGround) return BlockKind.AIR;
            return pos.getY() <= 63 ? BlockKind.SOLID : BlockKind.AIR;
        }

        @Override
        public boolean matches(ResourceKey<Level> dimension, BlockPos pos, String expectedState) {
            String state = blocks.get(key(pos));
            return state != null && state.equals(expectedState);
        }

        @Override
        public boolean matchesAuthoredState(ResourceKey<Level> dimension, BlockPos pos, String expectedState) {
            return matches(dimension, pos, expectedState);
        }

        @Override
        public boolean place(ResourceKey<Level> dimension, BlockPos pos, String blockState) {
            if (failPlace) return false;
            if (allowPlacesBeforeFailure == 0) return false;
            if (allowPlacesBeforeFailure > 0) allowPlacesBeforeFailure--;
            blocks.put(key(pos), blockState);
            return true;
        }

        @Override
        public MaterialStore materialStore(ResourceKey<Level> dimension, BlockPos pos) {
            return null;
        }

        @Override
        public int minBuildHeight(ResourceKey<Level> dimension) {
            return -64;
        }

        @Override
        public int maxBuildHeight(ResourceKey<Level> dimension) {
            return 320;
        }

        int placedCount(String state) {
            int count = 0;
            for (String value : blocks.values()) if (state.equals(value)) count++;
            return count;
        }
    }

    @Test
    void retryBlockedProjectResumesWithoutDoubleChargingOrOrphaningReservations() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data);
        data.ensureEconomy(town.id()).ledger().add(PLANKS, 5L);
        SettlementDevelopmentRequest request = request(data, town, 1L);
        FakeWorld world = new FakeWorld();
        SettlementDevelopmentConstructionService service = new SettlementDevelopmentConstructionService(
                data, null, world, registry(), null);
        SettlementDevelopmentProject project = service.createProject(request.id(), 2L);
        for (int i = 0; i < 4; i++) project = service.advanceProject(project.id(), 10L + i);
        assertEquals(SettlementDevelopmentProject.Status.CONSTRUCTING, project.status());
        world.failPlace = true;
        project = service.advanceProject(project.id(), 20L);
        assertEquals(SettlementDevelopmentProject.Status.BLOCKED, project.status());
        assertEquals(5L, data.ensureEconomy(town.id()).ledger().balance(PLANKS));
        assertEquals(2L, data.ensureEconomy(town.id()).ledger().reserved(PLANKS));
        world.failPlace = false;
        SettlementDevelopmentProject retried = service.retryProject(project.id(), 30L);
        assertEquals(SettlementDevelopmentProject.Status.CONSTRUCTING, retried.status());
        SettlementDevelopmentProject done = runToTerminal(service, retried.id(), 31L);
        assertEquals(SettlementDevelopmentProject.Status.COMPLETED, done.status(), done.message());
        assertEquals(2, done.consumedResources().get(PLANKS));
        assertEquals(3L, data.ensureEconomy(town.id()).ledger().balance(PLANKS));
        assertEquals(0L, data.ensureEconomy(town.id()).ledger().reserved(PLANKS));
    }

    @Test
    void terminalOrBlockedProjectsCannotBeRevivedAndDoNotStarveScheduler() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data);
        data.ensureEconomy(town.id()).ledger().add(PLANKS, 5L);
        SettlementDevelopmentRequest completedRequest = request(data, town, 1L);
        SettlementDevelopmentConstructionService service = new SettlementDevelopmentConstructionService(
                data, null, new FakeWorld(), registry(), null);
        SettlementDevelopmentProject completed = runToTerminal(
                service, service.createProject(completedRequest.id(), 2L).id(), 10L);
        assertEquals(SettlementDevelopmentProject.Status.COMPLETED, completed.status());
        assertThrows(SettlementDataException.class, () -> service.createProject(completedRequest.id(), 99L));

        NewFrontiersWorldData other = NewFrontiersWorldData.empty();
        SettlementRecord otherTown = settlement(other);
        SettlementDevelopmentConstructionService otherService = new SettlementDevelopmentConstructionService(
                other, null, new FakeWorld(), registry(), null);
        SettlementDevelopmentProject blocked = otherService.createProject(request(other, otherTown, 1L).id(), 2L);
        for (int i = 0; i < 4; i++) blocked = otherService.advanceProject(blocked.id(), 10L + i);
        assertEquals(SettlementDevelopmentProject.Status.BLOCKED, blocked.status());
        assertFalse(blocked.status().isActive());
        UUID blockedRequestId = blocked.requestId();
        assertThrows(SettlementDataException.class, () -> otherService.createProject(blockedRequestId, 99L));
        other.ensureEconomy(otherTown.id()).ledger().add(PLANKS, 5L);
        SettlementDevelopmentProject later = otherService.createProject(request(other, otherTown, 20L).id(), 21L);
        assertEquals(1, otherService.processOnce(30L, 1), "BLOCKED projects must not consume scheduler slots");
        assertEquals(SettlementDevelopmentProject.Status.APPROVED,
                other.developmentProject(later.id()).orElseThrow().status());
    }

    @Test
    void settlementBuildingCapRejectsNewDevelopmentProject() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data);
        data.ensureEconomy(town.id()).ledger().add(PLANKS, 5L);
        for (int i = 0; i < SettlementBuildingCap.MAX_SETTLEMENT_BUILDINGS; i++) {
            data.addBuilding(new BuildingInstance(UUID.randomUUID(), town.id(), BUILDING, Level.OVERWORLD,
                    new BlockPos(100 + i * 4, 64, 100), 1L));
        }
        SettlementDevelopmentConstructionService service = new SettlementDevelopmentConstructionService(
                data, null, new FakeWorld(), registry(), null);
        SettlementDevelopmentRequest request = request(data, town, 1L);
        assertThrows(SettlementDataException.class, () -> service.createProject(request.id(), 2L));
        assertTrue(data.developmentProjects().isEmpty());
    }
}

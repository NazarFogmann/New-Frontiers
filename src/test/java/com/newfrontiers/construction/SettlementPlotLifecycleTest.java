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
import com.newfrontiers.planning.CityBlueprint;
import com.newfrontiers.planning.CityBlueprintArchive;
import com.newfrontiers.planning.PlannerConfig;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class SettlementPlotLifecycleTest {
    private static final ResourceLocation HOUSE = ResourceLocation.parse("newfrontiers:test_house");
    private static final ResourceLocation ROT = ResourceLocation.parse("newfrontiers:test_rot");
    private static final ItemResource PLANKS = ItemResource.of(ResourceLocation.parse("minecraft:oak_planks"));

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

    private static BuildingDefinition definition(ResourceLocation id, int w, int h, int d, int priority) {
        StructureBlueprint structure = new StructureBlueprint(new Vec3i(w, h, d), List.of(
                new StructureBlueprint.Operation(0, 0, 0, w - 1, 0, d - 1, "minecraft:oak_planks", false)));
        return new BuildingDefinition(id, "Test " + id.getPath(), "", SettlementStage.CAMP, Set.of(), Set.of(),
                structure, Map.of(PLANKS, w * d), BuildingCategory.HOUSING, PlacementPolicy.AIR_ONLY, "housing",
                false, false, null, "test", 1, priority);
    }

    private static BuildingRegistry registry() {
        return registryWithRotPriority(110);
    }

    private static BuildingRegistry registryWithRotPriority(int rotPriority) {
        BuildingDefinition house = definition(HOUSE, 2, 1, 1, 100);
        BuildingDefinition rot = definition(ROT, 3, 1, 2, rotPriority);
        return BuildingRegistry.of(Map.of(HOUSE, house, ROT, rot));
    }

    private static BuildingRegistry houseOnlyRegistry() {
        return BuildingRegistry.of(Map.of(HOUSE, definition(HOUSE, 2, 1, 1, 100)));
    }

    private static CityBlueprint.Plot plot(String id, ResourceLocation buildingId, int x, int z, int rotation,
            int sizeX, int sizeY, int sizeZ) {
        return new CityBlueprint.Plot(id, "MAIN", buildingId.toString(), "HOUSING",
                new CityBlueprint.Point3(x, 64, z), rotation,
                new CityBlueprint.Box(x, 64, z, x + sizeX - 1, 64 + sizeY - 1, z + sizeZ - 1),
                sizeX, sizeY, sizeZ,
                new CityBlueprint.Entrance(new CityBlueprint.Point3(x, 64, z),
                        new CityBlueprint.Point3(x, 64, z - 1), "north", null, null, false),
                "north", 63, Map.of(), List.of(), Map.of(), false, 0.0, "reserved test plot");
    }

    private static CityBlueprint blueprint(UUID settlementId, List<CityBlueprint.Plot> plots) {
        PlannerConfig config = new PlannerConfig();
        CityBlueprint.Capacity capacity = new CityBlueprint.Capacity(plots.size(), 0, 0, plots.size(),
                plots.size(), 0, true, true);
        return new CityBlueprint(UUID.randomUUID(), settlementId, "minecraft:overworld",
                PlannerConfig.PLANNING_VERSION, PlannerConfig.SCHEMA_VERSION, 1, 1_000L, config.seed,
                config.fingerprint(), config, "PLANNED", "", "test", new CityBlueprint.Point3(0, 64, 0), capacity,
                null, null, null, plots, List.of(), null, null, null, null, null, null, null, List.of(), List.of(),
                List.of());
    }

    private static SettlementRecord settlement(NewFrontiersWorldData data, String name, CityBlueprint.Plot... plots)
            throws Exception {
        SettlementRecord record = new SettlementRecord(UUID.randomUUID(), name, "newfrontiers:north_american",
                "newfrontiers:new_world_union", Level.OVERWORLD, new BlockPos(0, 64, 0), SettlementStage.CAMP, 1, 0L);
        data.add(record);
        if (plots.length > 0) putBlueprint(data, record, blueprint(record.id(), List.of(plots)));
        return record;
    }

    private static void putBlueprint(NewFrontiersWorldData data, SettlementRecord record, CityBlueprint bp)
            throws Exception {
        data.putSettlementBlueprintArchive(record.id(),
                CityBlueprintArchive.empty(record.id()).addRevision(bp, "test").toJsonString());
    }

    private static void stock(NewFrontiersWorldData data, SettlementRecord town, long planks) throws Exception {
        data.ensureEconomy(town.id()).ledger().add(PLANKS, planks);
    }

    private static SettlementDevelopmentRequest request(NewFrontiersWorldData data, SettlementRecord town,
            ResourceLocation buildingId, long tick) throws Exception {
        SettlementDevelopmentRequest request = new SettlementDevelopmentRequest(UUID.randomUUID(), town.id(),
                buildingId.toString(), 100, tick, SettlementDevelopmentRequest.Status.PENDING, "test");
        data.addDevelopmentRequest(request);
        return request;
    }

    private static SettlementDevelopmentProject propose(SettlementDevelopmentConstructionService service,
            SettlementRecord town, ResourceLocation buildingId, long tick) throws Exception {
        SettlementDevelopmentRequest request = request(service.data(), town, buildingId, tick);
        return service.createProject(request.id(), tick);
    }

    private static SettlementDevelopmentProject step(SettlementDevelopmentConstructionService service,
            SettlementDevelopmentProject project, long tick) throws Exception {
        return service.advanceProject(project.id(), tick);
    }

    private static SettlementDevelopmentProject runToTerminal(SettlementDevelopmentConstructionService service,
            UUID projectId, long tick) throws Exception {
        SettlementDevelopmentProject project = service.data().developmentProject(projectId).orElseThrow();
        for (int i = 0; i < 40 && project.status().isActive(); i++) {
            project = service.advanceProject(projectId, tick + i);
        }
        return project;
    }

    @Test
    void assignsCompatibleAvailablePlotAndNeverIncompatibleOrOwnedOnes() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data, "PlotTown",
                plot("plot-01", ROT, 0, 0, 0, 3, 1, 2),
                plot("plot-02", HOUSE, 4, 0, 0, 2, 1, 1),
                plot("plot-03", HOUSE, 20, 0, 0, 5, 1, 5));
        stock(data, town, 20L);
        BuildingRegistry registry = registry();
        SettlementDevelopmentConstructionService service =
                new SettlementDevelopmentConstructionService(data, null, new FakeWorld(), registry, null);

        SettlementDevelopmentProject p1 = propose(service, town, HOUSE, 1L);
        p1 = step(service, p1, 10L);
        assertEquals(SettlementDevelopmentProject.Status.APPROVED, p1.status());
        p1 = step(service, p1, 11L);
        assertEquals(SettlementDevelopmentProject.Status.SITE_RESERVED, p1.status(), p1.message());
        assertEquals("plot-02", p1.plotId());
        assertEquals(new BlockPos(4, 64, 0), p1.origin());

        SettlementDevelopmentProject p2 = propose(service, town, HOUSE, 20L);
        p2 = step(service, p2, 21L);
        p2 = step(service, p2, 22L);
        assertEquals(SettlementDevelopmentProject.Status.BLOCKED, p2.status());
        assertTrue(p2.message().contains(SettlementDevelopmentConstructionService.REASON_NO_PLOT), p2.message());
        assertTrue(p2.plotId().isBlank(), "owned/incompatible plots must not be assigned");
    }

    @Test
    void misSizedPlotIsNeverAssigned() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data, "MisSizedTown",
                plot("plot-01", HOUSE, 0, 0, 0, 5, 1, 5));
        stock(data, town, 10L);
        SettlementDevelopmentConstructionService service =
                new SettlementDevelopmentConstructionService(data, null, new FakeWorld(), registry(), null);
        SettlementDevelopmentProject project = propose(service, town, HOUSE, 1L);
        project = step(service, project, 10L);
        project = step(service, project, 11L);
        assertEquals(SettlementDevelopmentProject.Status.BLOCKED, project.status());
        assertTrue(project.plotId().isBlank());
        assertTrue(service.diagnoseSettlement(town).stream()
                .anyMatch(l -> l.contains("plot plot-01") && l.endsWith("state=AVAILABLE")),
                "mis-sized plot remains unassigned/available in blueprint");
    }

    @Test
    void ownPlotIsExemptButOtherReservationsAndBuildingsRemainObstacles() throws Exception {
        // Overlapping reserved plots: neither can be used because the other reserved plot blocks it.
        NewFrontiersWorldData overlapData = NewFrontiersWorldData.empty();
        SettlementRecord overlapTown = settlement(overlapData, "OverlapTown",
                plot("plot-01", HOUSE, 0, 0, 0, 2, 1, 1),
                plot("plot-02", HOUSE, 0, 0, 0, 2, 1, 1));
        stock(overlapData, overlapTown, 10L);
        SettlementDevelopmentConstructionService overlapService = new SettlementDevelopmentConstructionService(
                overlapData, null, new FakeWorld(), registry(), null);
        SettlementDevelopmentProject overlapping = propose(overlapService, overlapTown, HOUSE, 1L);
        overlapping = step(overlapService, overlapping, 10L);
        overlapping = step(overlapService, overlapping, 11L);
        assertEquals(SettlementDevelopmentProject.Status.BLOCKED, overlapping.status());
        assertTrue(overlapping.message().contains("no valid construction site"), overlapping.message());
        assertTrue(overlapping.message().contains(SettlementDevelopmentConstructionService.REASON_NO_PLOT));

        // An existing physical building on the compatible plot prevents assignment.
        NewFrontiersWorldData buildingData = NewFrontiersWorldData.empty();
        SettlementRecord buildingTown = settlement(buildingData, "BuildingTown",
                plot("plot-01", HOUSE, 0, 0, 0, 2, 1, 1));
        stock(buildingData, buildingTown, 10L);
        buildingData.addBuilding(new BuildingInstance(UUID.randomUUID(), buildingTown.id(), HOUSE, Level.OVERWORLD,
                new BlockPos(0, 64, 0), 1L));
        SettlementDevelopmentConstructionService buildingService = new SettlementDevelopmentConstructionService(
                buildingData, null, new FakeWorld(), registry(), null);
        SettlementDevelopmentProject blockedByBuilding = propose(buildingService, buildingTown, HOUSE, 1L);
        blockedByBuilding = step(buildingService, blockedByBuilding, 10L);
        blockedByBuilding = step(buildingService, blockedByBuilding, 11L);
        assertEquals(SettlementDevelopmentProject.Status.BLOCKED, blockedByBuilding.status());
        assertTrue(blockedByBuilding.message().contains(SettlementDevelopmentConstructionService.REASON_NO_PLOT));

        // Disjoint own plot is accepted (identity-based exemption of its own reservation only).
        NewFrontiersWorldData ownData = NewFrontiersWorldData.empty();
        SettlementRecord ownTown = settlement(ownData, "OwnTown", plot("plot-01", HOUSE, 0, 0, 0, 2, 1, 1));
        stock(ownData, ownTown, 10L);
        SettlementDevelopmentConstructionService ownService = new SettlementDevelopmentConstructionService(
                ownData, null, new FakeWorld(), registry(), null);
        SettlementDevelopmentProject own = propose(ownService, ownTown, HOUSE, 1L);
        own = step(ownService, own, 10L);
        own = step(ownService, own, 11L);
        assertEquals(SettlementDevelopmentProject.Status.SITE_RESERVED, own.status(), own.message());
        assertEquals("plot-01", own.plotId());
    }

    @Test
    void rotationAndFootprintArePreservedThroughConstruction() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data, "RotTown", plot("plot-01", ROT, 0, 0, 1, 2, 1, 3));
        stock(data, town, 20L);
        FakeWorld world = new FakeWorld();
        SettlementDevelopmentConstructionService service =
                new SettlementDevelopmentConstructionService(data, null, world, registry(), null);
        SettlementDevelopmentProject project = propose(service, town, ROT, 1L);
        project = runToTerminal(service, project.id(), 10L);
        assertEquals(SettlementDevelopmentProject.Status.COMPLETED, project.status(), project.message());
        assertEquals("plot-01", project.plotId());
        assertEquals(1, project.rotation());
        assertEquals(new BlockPos(0, 64, 0), project.origin());
        BuildingInstance built = data.buildingsForSettlement(town.id()).getFirst();
        assertEquals(project.id(), built.id());
        assertEquals(1, built.rotation());
        assertEquals(project.origin(), built.origin());
        int placed = 0;
        for (int x = 0; x < 2; x++) {
            for (int z = 0; z < 3; z++) {
                if ("minecraft:oak_planks".equals(world.blocks.get(new BlockPos(x, 64, z).asLong()))) placed++;
            }
        }
        assertEquals(6, placed, "rotated 2x3 footprint blocks must be inside the plot footprint");
        assertEquals(6, project.consumedResources().get(PLANKS));
        assertEquals(14L, data.ensureEconomy(town.id()).ledger().balance(PLANKS));
        assertEquals(0L, data.ensureEconomy(town.id()).ledger().reserved(PLANKS));
    }

    @Test
    void competingProjectsCannotClaimSamePlotAndCancellationReleasesOnlyOwn() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data, "CompeteTown",
                plot("plot-01", HOUSE, 0, 0, 0, 2, 1, 1),
                plot("plot-02", HOUSE, 4, 0, 0, 2, 1, 1));
        stock(data, town, 30L);
        SettlementDevelopmentConstructionService service =
                new SettlementDevelopmentConstructionService(data, null, new FakeWorld(), registry(), null);
        SettlementDevelopmentProject p1 = propose(service, town, HOUSE, 1L);
        SettlementDevelopmentProject p2 = propose(service, town, HOUSE, 2L);
        p1 = step(service, p1, 10L);
        p1 = step(service, p1, 11L);
        p2 = step(service, p2, 10L);
        p2 = step(service, p2, 11L);
        assertEquals("plot-01", p1.plotId());
        assertEquals("plot-02", p2.plotId());
        assertEquals(SettlementDevelopmentProject.Status.SITE_RESERVED, p2.status());

        SettlementDevelopmentProject cancelled = service.cancelProject(p1.id(), 20L, "cancel p1");
        assertEquals(SettlementDevelopmentProject.Status.CANCELLED, cancelled.status());
        assertTrue(cancelled.plotId().isBlank(), "cancellation releases own plot claim");
        SettlementDevelopmentProject stillOwned = data.developmentProject(p2.id()).orElseThrow();
        assertEquals("plot-02", stillOwned.plotId());
        assertEquals(SettlementDevelopmentProject.Status.SITE_RESERVED, stillOwned.status());

        SettlementDevelopmentProject p3 = propose(service, town, HOUSE, 30L);
        p3 = step(service, p3, 31L);
        p3 = step(service, p3, 32L);
        assertEquals(SettlementDevelopmentProject.Status.SITE_RESERVED, p3.status(), p3.message());
        assertEquals("plot-01", p3.plotId(), "released plot is assignable again");
        assertEquals("plot-02", data.developmentProject(p2.id()).orElseThrow().plotId());
    }

    @Test
    void completionPermanentlyMarksPlotOccupied() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data, "CompleteTown",
                plot("plot-01", HOUSE, 0, 0, 0, 2, 1, 1),
                plot("plot-02", HOUSE, 4, 0, 0, 2, 1, 1));
        stock(data, town, 30L);
        SettlementDevelopmentConstructionService service =
                new SettlementDevelopmentConstructionService(data, null, new FakeWorld(), registry(), null);
        SettlementDevelopmentProject p1 = propose(service, town, HOUSE, 1L);
        p1 = runToTerminal(service, p1.id(), 10L);
        assertEquals(SettlementDevelopmentProject.Status.COMPLETED, p1.status(), p1.message());
        assertEquals("plot-01", p1.plotId());
        assertEquals(1, data.buildingsForSettlement(town.id()).size());

        SettlementDevelopmentProject p2 = propose(service, town, HOUSE, 20L);
        p2 = step(service, p2, 21L);
        p2 = step(service, p2, 22L);
        assertEquals(SettlementDevelopmentProject.Status.SITE_RESERVED, p2.status(), p2.message());
        assertEquals("plot-02", p2.plotId(), "completed plot-01 must never be reused");
        p2 = runToTerminal(service, p2.id(), 30L);
        assertEquals(SettlementDevelopmentProject.Status.COMPLETED, p2.status(), p2.message());

        SettlementDevelopmentProject p3 = propose(service, town, HOUSE, 50L);
        p3 = step(service, p3, 51L);
        p3 = step(service, p3, 52L);
        assertEquals(SettlementDevelopmentProject.Status.BLOCKED, p3.status());
        assertTrue(p3.message().contains(SettlementDevelopmentConstructionService.REASON_NO_PLOT));
        assertTrue(p3.plotId().isBlank());
        assertEquals("plot-01", data.developmentProject(p1.id()).orElseThrow().plotId());
        assertEquals("plot-02", data.developmentProject(p2.id()).orElseThrow().plotId());
    }

    @Test
    void restartPreservesPlotOwnershipAndProjectAssignment() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data, "RestartTown",
                plot("plot-01", HOUSE, 0, 0, 0, 2, 1, 1),
                plot("plot-02", HOUSE, 4, 0, 0, 2, 1, 1));
        stock(data, town, 20L);
        FakeWorld world = new FakeWorld();
        SettlementDevelopmentConstructionService service =
                new SettlementDevelopmentConstructionService(data, null, world, registry(), null);
        SettlementDevelopmentProject p1 = propose(service, town, HOUSE, 1L);
        p1 = step(service, p1, 10L);
        p1 = step(service, p1, 11L);
        p1 = step(service, p1, 12L);
        assertEquals(SettlementDevelopmentProject.Status.MATERIALS_RESERVED, p1.status(), p1.message());
        assertEquals("plot-01", p1.plotId());

        CompoundTag saved = data.save(new CompoundTag(), null);
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(saved, null);
        SettlementDevelopmentProject restored = loaded.developmentProject(p1.id()).orElseThrow();
        assertEquals("plot-01", restored.plotId());
        assertEquals(p1.origin(), restored.origin());
        assertEquals(2L, loaded.ensureEconomy(town.id()).ledger().reserved(PLANKS));

        SettlementDevelopmentConstructionService restarted =
                new SettlementDevelopmentConstructionService(loaded, null, world, registry(), null);
        SettlementDevelopmentProject p2 = propose(restarted, town, HOUSE, 20L);
        p2 = step(restarted, p2, 21L);
        p2 = step(restarted, p2, 22L);
        assertEquals(SettlementDevelopmentProject.Status.SITE_RESERVED, p2.status(), p2.message());
        assertEquals("plot-02", p2.plotId(), "restored ownership prevents plot-01 reuse");

        SettlementDevelopmentProject done = runToTerminal(restarted, p1.id(), 30L);
        assertEquals(SettlementDevelopmentProject.Status.COMPLETED, done.status(), done.message());
        assertEquals("plot-01", done.plotId());
        assertEquals(2, done.consumedResources().get(PLANKS));
        assertEquals(18L, loaded.ensureEconomy(town.id()).ledger().balance(PLANKS));
        assertEquals(0L, loaded.ensureEconomy(town.id()).ledger().reserved(PLANKS));
        assertEquals(1, loaded.buildingsForSettlement(town.id()).size());
    }

    @Test
    void missingBlueprintProducesExplicitBlockedReason() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data, "NoBlueprintTown");
        stock(data, town, 10L);
        SettlementDevelopmentConstructionService service =
                new SettlementDevelopmentConstructionService(data, null, new FakeWorld(), registry(), null);
        SettlementDevelopmentProject project = propose(service, town, HOUSE, 1L);
        project = step(service, project, 10L);
        project = step(service, project, 11L);
        assertEquals(SettlementDevelopmentProject.Status.BLOCKED, project.status());
        assertTrue(project.message().startsWith(SettlementDevelopmentConstructionService.REASON_MISSING_BLUEPRINT),
                project.message());
        assertTrue(project.plotId().isBlank());
        assertEquals(0L, data.ensureEconomy(town.id()).ledger().reserved(PLANKS));
        assertEquals(10L, data.ensureEconomy(town.id()).ledger().balance(PLANKS));
    }

    @Test
    void legacyProjectsAdoptUnambiguousPlotOrExposeUnresolvedReason() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data, "LegacyTown", plot("plot-01", HOUSE, 0, 0, 0, 2, 1, 1));
        stock(data, town, 20L);
        SettlementDevelopmentConstructionService service =
                new SettlementDevelopmentConstructionService(data, null, new FakeWorld(), registry(), null);

        SettlementDevelopmentRequest req1 = request(data, town, HOUSE, 1L);
        Map<ItemResource, Integer> required = Map.of(PLANKS, 2);
        SettlementDevelopmentProject legacy = new SettlementDevelopmentProject(UUID.randomUUID(), req1.id(),
                town.id(), HOUSE, Level.OVERWORLD, new BlockPos(0, 64, 0), 0,
                SettlementDevelopmentProject.Status.SITE_RESERVED, 0, required, Map.of(), Map.of(), 2, 1L, 1L,
                "legacy active project");
        data.addDevelopmentProject(legacy);
        CompoundTag legacyTag = legacy.toTag();
        assertFalse(legacyTag.contains("plotId"));
        assertEquals("", SettlementDevelopmentProject.fromTag(legacyTag).plotId(), "old saves load safely");

        SettlementDevelopmentProject adopted = step(service, legacy, 10L);
        assertEquals(SettlementDevelopmentProject.Status.MATERIALS_RESERVED, adopted.status(), adopted.message());
        assertEquals("plot-01", adopted.plotId());
        assertEquals(2L, data.ensureEconomy(town.id()).ledger().reserved(PLANKS));

        SettlementDevelopmentRequest req2 = request(data, town, HOUSE, 2L);
        SettlementDevelopmentProject unresolved = new SettlementDevelopmentProject(UUID.randomUUID(), req2.id(),
                town.id(), HOUSE, Level.OVERWORLD, new BlockPos(50, 64, 50), 0,
                SettlementDevelopmentProject.Status.SITE_RESERVED, 0, required, Map.of(), Map.of(), 2, 2L, 2L,
                "legacy unknown site");
        data.addDevelopmentProject(unresolved);
        SettlementDevelopmentProject blocked = step(service, unresolved, 20L);
        assertEquals(SettlementDevelopmentProject.Status.BLOCKED, blocked.status());
        assertTrue(blocked.message().startsWith("LEGACY_PLOT_ASSIGNMENT_UNRESOLVED"), blocked.message());
        assertTrue(blocked.plotId().isBlank());
        assertEquals(new BlockPos(50, 64, 50), blocked.origin(), "legacy progress/state preserved");
        assertEquals(2L, data.ensureEconomy(town.id()).ledger().reserved(PLANKS),
                "unresolved legacy project did not reserve resources");
    }

    @Test
    void resourceShortageReleasesPlotAndAutoRetryCompletesWithoutDoubleCharge() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data, "RetryTown",
                plot("plot-01", HOUSE, 0, 0, 0, 2, 1, 1),
                plot("plot-02", HOUSE, 4, 0, 0, 2, 1, 1));
        stock(data, town, 2L); // enough for exactly one project
        SettlementDevelopmentConstructionService service =
                new SettlementDevelopmentConstructionService(data, null, new FakeWorld(), registry(), null);
        SettlementDevelopmentProject p1 = propose(service, town, HOUSE, 1L);
        SettlementDevelopmentProject p2 = propose(service, town, HOUSE, 2L);
        p1 = step(service, p1, 10L);
        p2 = step(service, p2, 10L);
        p1 = step(service, p1, 11L);
        p2 = step(service, p2, 11L);
        assertEquals(SettlementDevelopmentProject.Status.SITE_RESERVED, p1.status());
        assertEquals(SettlementDevelopmentProject.Status.SITE_RESERVED, p2.status());
        p1 = step(service, p1, 12L);
        assertEquals(SettlementDevelopmentProject.Status.MATERIALS_RESERVED, p1.status(), p1.message());
        p2 = step(service, p2, 12L);
        assertEquals(SettlementDevelopmentProject.Status.BLOCKED, p2.status());
        assertTrue(p2.message().startsWith("insufficient resources"), p2.message());
        assertTrue(p2.plotId().isBlank(), "failed material reservation must not leave a stale plot claim");
        assertEquals(new BlockPos(0, 64, 0), p2.origin());
        assertEquals(2L, data.ensureEconomy(town.id()).ledger().reserved(PLANKS));
        assertTrue(service.diagnoseSettlement(town).stream()
                        .anyMatch(l -> l.startsWith("plot plot-02") && l.contains("state=AVAILABLE")),
                "released plot must be available again");

        // No auto-retry until the resource condition changes; then respect the retry cooldown.
        assertEquals(0, service.retryEligibleBlocked(12L + 1000L, 4));
        stock(data, town, 2L);
        assertEquals(0, service.retryEligibleBlocked(12L + 1050L, 4));
        assertEquals(1, service.retryEligibleBlocked(12L + 1100L, 4));
        assertEquals(SettlementDevelopmentProject.Status.PROPOSED,
                data.developmentProject(p2.id()).orElseThrow().status());

        SettlementDevelopmentProject retried = runToTerminal(service, p2.id(), 20L);
        assertEquals(SettlementDevelopmentProject.Status.COMPLETED, retried.status(), retried.message());
        assertEquals("plot-02", retried.plotId());
        assertEquals(2, retried.consumedResources().get(PLANKS));
        SettlementDevelopmentProject firstDone = runToTerminal(service, p1.id(), 40L);
        assertEquals(SettlementDevelopmentProject.Status.COMPLETED, firstDone.status(), firstDone.message());
        assertEquals(2, firstDone.consumedResources().get(PLANKS));
        assertEquals(0L, data.ensureEconomy(town.id()).ledger().balance(PLANKS));
        assertEquals(0L, data.ensureEconomy(town.id()).ledger().reserved(PLANKS));
    }

    @Test
    void sessionClockResetAfterRestartDoesNotDelayBlockedResourceRetry() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data, "ClockResetTown", plot("plot-01", HOUSE, 0, 0, 0, 2, 1, 1));
        SettlementDevelopmentConstructionService service =
                new SettlementDevelopmentConstructionService(data, null, new FakeWorld(), registry(), null);
        SettlementDevelopmentProject project = propose(service, town, HOUSE, 1L);
        project = step(service, project, 5000L);
        assertEquals(SettlementDevelopmentProject.Status.BLOCKED, project.status());
        assertTrue(project.message().startsWith("insufficient resources"));
        stock(data, town, 5L);
        // Simulated restart: session clock starts below the persisted updatedTick.
        assertEquals(1, service.retryEligibleBlocked(50L, 4));
        assertEquals(SettlementDevelopmentProject.Status.PROPOSED,
                data.developmentProject(project.id()).orElseThrow().status());
        SettlementDevelopmentProject completed = runToTerminal(service, project.id(), 60L);
        assertEquals(SettlementDevelopmentProject.Status.COMPLETED, completed.status(), completed.message());
        assertEquals(2, completed.consumedResources().get(PLANKS));
        assertEquals(3L, data.ensureEconomy(town.id()).ledger().balance(PLANKS));
    }

    @Test
    void retryCooldownPreventsStormAndIsSessionLocal() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data, "CooldownTown", plot("plot-01", ROT, 10, 0, 0, 3, 1, 2));
        stock(data, town, 10L);
        SettlementDevelopmentConstructionService service =
                new SettlementDevelopmentConstructionService(data, null, new FakeWorld(), registry(), null);
        SettlementDevelopmentProject project = propose(service, town, HOUSE, 1L);
        project = step(service, project, 10L);
        project = step(service, project, 11L);
        assertEquals(SettlementDevelopmentProject.Status.BLOCKED, project.status());
        assertTrue(project.message().contains(SettlementDevelopmentConstructionService.REASON_NO_PLOT));

        // First evaluation with no plot records the session-local cooldown.
        assertEquals(0, service.retryEligibleBlocked(20L, 4));
        putBlueprint(data, town, blueprint(town.id(), List.of(plot("plot-01", HOUSE, 0, 0, 0, 2, 1, 1))));
        assertEquals(0, service.retryEligibleBlocked(50L, 4), "cooldown must suppress per-pass retry storms");
        assertEquals(1, service.retryEligibleBlocked(20L + 100L, 4));
        SettlementDevelopmentProject completed = runToTerminal(service, project.id(), 130L);
        assertEquals(SettlementDevelopmentProject.Status.COMPLETED, completed.status(), completed.message());
    }

    @Test
    void schedulerDoesNotDuplicateGoalsAndWakesWhenCapacityAppears() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data, "SchedulerTown", plot("plot-01", HOUSE, 0, 0, 0, 2, 1, 1));
        stock(data, town, 20L);
        SettlementDevelopmentConstructionService service =
                new SettlementDevelopmentConstructionService(data, null, new FakeWorld(), houseOnlyRegistry(), null);

        assertEquals(1, service.generateNeeds());
        assertEquals(1, data.developmentProjectsForSettlement(town.id()).size());
        assertEquals(0, service.generateNeeds(), "active project prevents duplicate autonomous requests");
        SettlementDevelopmentProject first = data.developmentProjectsForSettlement(town.id()).getFirst();
        UUID firstId = first.id();
        first = runToTerminal(service, firstId, 10L);
        assertEquals(SettlementDevelopmentProject.Status.COMPLETED, first.status(), first.message());

        // New goal for the same non-unique building: one request, then blocked because no plot remains.
        assertEquals(1, service.generateNeeds());
        assertEquals(2, data.developmentProjectsForSettlement(town.id()).size());
        SettlementDevelopmentProject second = data.developmentProjectsForSettlement(town.id()).stream()
                .filter(p -> !p.id().equals(firstId)).findFirst().orElseThrow();
        second = step(service, second, 20L);
        second = step(service, second, 21L);
        assertEquals(SettlementDevelopmentProject.Status.BLOCKED, second.status());
        assertTrue(second.message().contains(SettlementDevelopmentConstructionService.REASON_NO_PLOT));
        assertEquals(0, service.generateNeeds(), "no unlimited duplicate projects for one building goal");
        assertEquals(2, data.developmentProjectsForSettlement(town.id()).size());

        // New construction capacity appears in the blueprint: deferred project wakes and completes.
        CityBlueprint expanded = blueprint(town.id(), List.of(
                plot("plot-01", HOUSE, 0, 0, 0, 2, 1, 1),
                plot("plot-02", HOUSE, 4, 0, 0, 2, 1, 1)));
        putBlueprint(data, town, expanded);
        long blockedTick = second.updatedTick();
        assertEquals(1, service.retryEligibleBlocked(blockedTick + 1000L, 4));
        SettlementDevelopmentProject completed = runToTerminal(service, second.id(), blockedTick + 1001L);
        assertEquals(SettlementDevelopmentProject.Status.COMPLETED, completed.status(), completed.message());
        assertEquals("plot-02", completed.plotId());
    }

    @Test
    void plotBlockedBuildingDoesNotMonopolizeSchedulerSlot() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data, "FairTown", plot("plot-01", HOUSE, 0, 0, 0, 2, 1, 1));
        stock(data, town, 30L);
        SettlementDevelopmentConstructionService service =
                new SettlementDevelopmentConstructionService(data, null, new FakeWorld(),
                        registryWithRotPriority(50), null);
        // ROT has lower priority (50) and no compatible plot; HOUSE has priority 100 and a plot.
        assertEquals(1, service.generateNeeds());
        SettlementDevelopmentProject rotProject = data.developmentProjectsForSettlement(town.id()).getFirst();
        assertEquals(ROT, rotProject.buildingId());
        rotProject = step(service, rotProject, 1L);
        rotProject = step(service, rotProject, 2L);
        assertEquals(SettlementDevelopmentProject.Status.BLOCKED, rotProject.status());
        assertTrue(rotProject.message().contains(SettlementDevelopmentConstructionService.REASON_NO_PLOT));

        assertEquals(1, service.generateNeeds(), "plot-blocked building must not block next development goal");
        List<SettlementDevelopmentProject> projects = data.developmentProjectsForSettlement(town.id());
        assertEquals(2, projects.size());
        assertTrue(projects.stream().anyMatch(p -> p.buildingId().equals(HOUSE)));
    }

    @Test
    void blueprintCapacityGrowsBeyond34Plots() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data, "GrowthTown");
        List<CityBlueprint.Plot> plots = new ArrayList<>();
        for (int i = 0; i < 70; i++) {
            plots.add(plot(String.format(java.util.Locale.ROOT, "plot-%02d", i + 1), HOUSE,
                    (i % 10) * 4, (i / 10) * 4, 0, 2, 1, 1));
        }
        putBlueprint(data, town, blueprint(town.id(), plots));
        assertEquals(70, SettlementBuildingCap.limitFor(data, town.id()));
    }

    private static final class FakeWorld implements ConstructionWorld {
        final Map<Long, String> blocks = new HashMap<>();

        @Override
        public boolean isChunkLoaded(ResourceKey<Level> dimension, BlockPos pos) {
            return true;
        }

        @Override
        public BlockKind kindAt(ResourceKey<Level> dimension, BlockPos pos) {
            String state = blocks.get(pos.asLong());
            if (state != null) return state.equals("minecraft:air") ? BlockKind.AIR : BlockKind.SOLID;
            return pos.getY() <= 63 ? BlockKind.SOLID : BlockKind.AIR;
        }

        @Override
        public boolean matches(ResourceKey<Level> dimension, BlockPos pos, String expectedState) {
            return expectedState != null && expectedState.equals(blocks.get(pos.asLong()));
        }

        @Override
        public boolean matchesAuthoredState(ResourceKey<Level> dimension, BlockPos pos, String expectedState) {
            return matches(dimension, pos, expectedState);
        }

        @Override
        public boolean place(ResourceKey<Level> dimension, BlockPos pos, String blockState) {
            blocks.put(pos.asLong(), blockState);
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
    }
}

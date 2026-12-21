// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import com.newfrontiers.core.config.NewFrontiersConfig;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.nio.charset.StandardCharsets;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.core.registries.BuiltInRegistries;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Server-side coordinator for Phase 4 construction.
 *
 * <p>All world mutation happens in {@link ProjectExecutor} through {@link ConstructionWorld}. This
 * class only selects sites, resolves a real material container, persists projects and schedules
 * bounded batches on the existing {@link SimulationScheduler}. It never force-loads a chunk.</p>
 */
public final class ConstructionService {
    private static final Logger LOGGER = LoggerFactory.getLogger(ConstructionService.class);
    private static final int STORAGE_SEARCH_RADIUS = 8;

    private static ConstructionService current;

    private final SettlementService settlements;
    private final NewFrontiersWorldData data;
    private final SimulationScheduler scheduler;
    private final MinecraftServer server;
    private final ServerConstructionWorld world;
    private final ProjectExecutor executor = new ProjectExecutor();
    private boolean active = true;

    private ConstructionService(
            SettlementService settlements, SimulationScheduler scheduler, MinecraftServer server) {
        this.settlements = settlements;
        this.data = settlements.worldData();
        this.scheduler = scheduler;
        this.server = server;
        this.world = new ServerConstructionWorld(server);
    }

    public static ConstructionService start(
            SettlementService settlements, SimulationScheduler scheduler, MinecraftServer server) {
        ConstructionService service = new ConstructionService(settlements, scheduler, server);
        current = service;
        service.schedule();
        LOGGER.info("Construction service ready: {} project(s), {} building definition(s)",
                service.data.projects().size(), BuildingRegistry.current().definitions().size());
        return service;
    }

    public static Optional<ConstructionService> current() {
        return Optional.ofNullable(current);
    }

    public static void clear() {
        current = null;
    }

    public void stop() {
        active = false;
        current = null;
    }

    public BuildingRegistry registry() {
        return BuildingRegistry.current();
    }

    public NewFrontiersWorldData worldData() {
        return data;
    }

    private void schedule() {
        if (!active) {
            return;
        }
        int interval = NewFrontiersConfig.CONSTRUCTION_INTERVAL_TICKS.get();
        scheduler.scheduleUnique(Math.max(1, interval), 8, "construction:tick", this::tick);
    }

    private void tick() {
        if (!active) {
            return;
        }
        try {
            processOnce(
                    NewFrontiersConfig.CONSTRUCTION_PROJECTS_PER_BATCH.get(),
                    NewFrontiersConfig.CONSTRUCTION_BLOCKS_PER_BATCH.get());
        } catch (RuntimeException e) {
            LOGGER.error("Construction batch failed", e);
        } finally {
            schedule();
        }
    }

    /** Advances at most {@code maxProjects} projects by at most {@code maxBlocks} operations. */
    public void processOnce(int maxProjects, int maxBlocks) {
        List<ConstructionProject> projects = data.projects().stream()
                .filter(project -> !project.status().isTerminal())
                .sorted(Comparator.comparingInt(ConstructionProject::priority)
                        .thenComparingLong(ConstructionProject::createdTick)
                        .thenComparing(project -> project.id().toString()))
                .limit(Math.max(1, maxProjects))
                .toList();
        long tick = com.newfrontiers.core.simulation.SimulationClock.ticksThisSession();
        for (ConstructionProject project : projects) {
            try {
                ProjectExecutor.StepResult result =
                        executor.step(data, world, registry(), project, tick, maxBlocks);
                if (result.completed()) {
                    LOGGER.info("Construction project {} completed: {}", result.project().id(),
                            result.project().buildingId());
                } else if (result.blocked() && !result.waitingForMaterials()) {
                    LOGGER.debug("Construction project {} blocked: {}", result.project().id(),
                            result.message());
                }
            } catch (SettlementDataException | RuntimeException e) {
                LOGGER.error("Could not advance construction project {}", project.id(), e);
            }
        }
    }

    public ConstructionProject plan(UUID settlementId, ResourceLocation buildingId)
            throws SettlementDataException {
        SettlementRecord settlement = data.get(settlementId)
                .orElseThrow(() -> new SettlementDataException("unknown settlement: " + settlementId));
        BuildingRegistry registry = registry();
        if (registry.definitions().isEmpty()) {
            throw new SettlementDataException("building registry is empty; no plan is possible");
        }
        List<ConstructionProject> activeProjects = data.projects().stream()
                .filter(project -> !project.status().isTerminal())
                .toList();
        if (activeProjects.size() >= NewFrontiersConfig.CONSTRUCTION_MAX_ACTIVE_PROJECTS.get()) {
            throw new SettlementDataException("world already has the maximum number of active projects");
        }

        BuildingDefinition definition;
        if (buildingId != null) {
            definition = registry.get(buildingId)
                    .orElseThrow(() -> new SettlementDataException("unknown building: " + buildingId));
            ResourceLocation culture = ResourceLocation.tryParse(settlement.cultureId());
            ResourceLocation bloc = ResourceLocation.tryParse(settlement.blocId());
            if (!definition.isCompatible(culture, bloc)) {
                throw new SettlementDataException("building " + buildingId
                        + " is not compatible with the settlement culture/bloc");
            }
            if (!definition.isAvailableAt(settlement.stage())) {
                throw new SettlementDataException("building " + buildingId + " is not available at stage "
                        + settlement.stage().id() + " (requires " + definition.requiredStage().id()
                        + (definition.maxStage() == null ? "" : ".." + definition.maxStage().id()) + ")");
            }
            if (definition.requiresCreate()
                    && !com.newfrontiers.integration.IntegrationRegistry.isLoaded(
                            com.newfrontiers.integration.IntegrationRegistry.CREATE)) {
                throw new SettlementDataException("building " + buildingId + " requires Create, which is not installed");
            }
        } else {
            SettlementPlanner.Context context = SettlementPlanner.Context.of(
                    settlement, registry, data.buildings(), data.projects(),
                    com.newfrontiers.integration.IntegrationRegistry.isLoaded(
                            com.newfrontiers.integration.IntegrationRegistry.CREATE));
            definition = SettlementPlanner.choose(registry, context)
                    .orElseThrow(() -> new SettlementDataException(
                            "no suitable building: " + SettlementPlanner.describe(registry, context)));
        }

        validateWarehouseRole(settlementId, definition);
        SettlementBuildingCap.requireCapacity(data, registry, settlementId, definition);
        if (definition.isCentralWarehouse()) {
            com.newfrontiers.settlement.TerritoryPlan approved = data.territoryPlan(settlementId).orElse(null);
            if (approved != null && approved.approvedWarehouseOrigin() != null) {
                ConstructionProject planned = planAtRotated(settlementId, definition.id(),
                        approved.approvedWarehouseOrigin(), null, approved.approvedWarehouseRotation());
                LOGGER.info("Planned {} for settlement {} at approved feasibility site {} (status {})",
                        definition.id(), settlementId, planned.origin().toShortString(), planned.status());
                return planned;
            }
        }
        boolean duplicate = data.projectsForSettlement(settlementId).stream()
                .filter(project -> !project.status().isTerminal())
                .anyMatch(project -> project.buildingId().equals(definition.id()));
        if (duplicate) {
            throw new SettlementDataException("an active project already builds " + definition.id());
        }
        boolean uniqueCompleted = definition.unique() && data.buildingsForSettlement(settlementId).stream()
                .anyMatch(building -> building.buildingId().equals(definition.id()));
        if (uniqueCompleted) {
            throw new SettlementDataException("unique building already exists: " + definition.id());
        }

        ServerLevel level = server.getLevel(settlement.dimension());
        if (level == null) {
            throw new SettlementDataException("settlement dimension is not loaded: " + settlement.dimension().location());
        }
        if (!level.isLoaded(settlement.center())) {
            throw new SettlementDataException(
                    "settlement centre chunk is not loaded; site selection never force-loads chunks");
        }

        SiteWorld siteWorld = new ServerSiteWorld(level, world, settlement.dimension(),
                occupiedPositions(settlement.dimension()));
        SiteSelector.Constraints constraints = new SiteSelector.Constraints(
                NewFrontiersConfig.SITE_SEARCH_RADIUS.get(),
                NewFrontiersConfig.SITE_SEARCH_STEP.get(),
                NewFrontiersConfig.SITE_MAX_CANDIDATES.get(),
                6, 8, 16);
        TerrainAdaptation.Plan adaptation = TerrainAdaptation.empty();
        BlockPos origin = null;
        SiteSelector.Candidate flatSite = SiteSelector.select(
                        settlement.center(), definition.structure().size(),
                        definition.placementPolicy(), constraints, siteWorld).orElse(null);
        if (flatSite != null) {
            TerrainAdaptation.Plan planned = TerrainAdaptation.plan(flatSite.origin(),
                    definition.structure().size(), 0, definition, siteWorld,
                    TerrainAdaptation.MAX_FOUNDATION_DEPTH, false);
            if (planned.valid()) {
                origin = flatSite.origin();
                adaptation = planned;
            }
        }
        if (origin == null) {
            TerrainSiteSelector.Candidate adaptive = TerrainSiteSelector.select(
                            settlement.center(), definition, 0, constraints, siteWorld,
                            TerrainAdaptation.MAX_FOUNDATION_DEPTH)
                    .orElseThrow(() -> new SettlementDataException(
                            "no terrain-adaptive site found within " + constraints.radius()
                                    + " blocks using already-loaded chunks"));
            origin = adaptive.origin();
            adaptation = adaptive.adaptation();
        }
        if (!adaptation.valid()) {
            throw new SettlementDataException("selected site failed final terrain validation: "
                    + adaptation.rejectionReason());
        }
        requireMineResourceSite(level, definition, origin, definition.structure().size());

        long tick = com.newfrontiers.core.simulation.SimulationClock.ticksThisSession();
        if (definition.isCentralWarehouse()) {
            WarehouseSupport.ensureStaging(data, world, registry(), settlement, definition,
                    origin, 0, null, tick);
        }
        BlockPos storage = warehouseStoragePos(settlementId, origin);
        Map<ItemResource, Integer> required = new LinkedHashMap<>(definition.materials());
        adaptation.materials().forEach((resource, count) -> required.merge(resource, count, Integer::sum));
        ConstructionProject project = new ConstructionProject(
                UUID.randomUUID(),
                settlementId,
                definition.id(),
                settlement.dimension(),
                origin,
                storage,
                ProjectStatus.PLANNED,
                0,
                required,
                java.util.Map.of(),
                tick,
                tick,
                "site selected; terrain adaptation ops=" + adaptation.operations().size()
                        + " foundation=" + adaptation.foundationBlocks()
                        + " cleared=" + adaptation.clearedBlocks()
                        + "; reserving materials through central warehouse supply",
                definition.priority(),
                true,
                java.util.List.of(),
                0,
                adaptation.operations());
        project = MaterialSupply.initialReservation(data, world, registry(), project, tick);
        data.addProject(project);
        LOGGER.info("Planned {} for settlement {} at {} terrainOps={} foundation={} cleared={} (status {})",
                definition.id(), settlementId, origin.toShortString(), adaptation.operations().size(),
                adaptation.foundationBlocks(), adaptation.clearedBlocks(), project.status());
        return project;
    }

    /**
     * Phase 11 variant: plans a building at an explicit urban parcel origin. Site and compatibility
     * validation remain authoritative; material supply always uses the settlement central warehouse.
     */
    public ConstructionProject planAt(UUID settlementId, ResourceLocation buildingId, BlockPos origin,
            BlockPos storagePos) throws SettlementDataException {
        return planAtRotated(settlementId, buildingId, origin, storagePos, 0);
    }

    /** Plans a building at an explicit origin with clockwise quarter-turn rotation. */
    public ConstructionProject planAtRotated(UUID settlementId, ResourceLocation buildingId,
            BlockPos origin, BlockPos storagePos, int rotation) throws SettlementDataException {
        SettlementRecord settlement = data.get(settlementId)
                .orElseThrow(() -> new SettlementDataException("unknown settlement: " + settlementId));
        BuildingRegistry registry = registry();
        BuildingDefinition definition = registry.get(buildingId)
                .orElseThrow(() -> new SettlementDataException("unknown building: " + buildingId));
        ResourceLocation culture = ResourceLocation.tryParse(settlement.cultureId());
        ResourceLocation bloc = ResourceLocation.tryParse(settlement.blocId());
        if (!definition.isCompatible(culture, bloc)) {
            throw new SettlementDataException("building " + buildingId
                    + " is not compatible with the settlement culture/bloc");
        }
        if (!definition.isAvailableAt(settlement.stage())) {
            throw new SettlementDataException("building " + buildingId + " is not available at stage "
                    + settlement.stage().id() + " (requires " + definition.requiredStage().id()
                    + (definition.maxStage() == null ? "" : ".." + definition.maxStage().id()) + ")");
        }
        if (definition.requiresCreate()
                && !com.newfrontiers.integration.IntegrationRegistry.isLoaded(
                        com.newfrontiers.integration.IntegrationRegistry.CREATE)) {
            throw new SettlementDataException("building " + buildingId + " requires Create, which is not installed");
        }
        validateWarehouseRole(settlementId, definition);
        SettlementBuildingCap.requireCapacity(data, registry, settlementId, definition);
        if (data.projects().stream().filter(project -> !project.status().isTerminal())
                .count() >= NewFrontiersConfig.CONSTRUCTION_MAX_ACTIVE_PROJECTS.get()) {
            throw new SettlementDataException("world already has the maximum number of active projects");
        }
        boolean duplicate = data.projectsForSettlement(settlementId).stream()
                .filter(project -> !project.status().isTerminal())
                .anyMatch(project -> project.buildingId().equals(definition.id())
                        && project.origin().equals(origin));
        if (duplicate) {
            throw new SettlementDataException("an active project already builds " + definition.id()
                    + " at " + origin.toShortString());
        }
        boolean uniqueCompleted = definition.unique() && data.buildingsForSettlement(settlementId).stream()
                .anyMatch(building -> building.buildingId().equals(definition.id()));
        if (uniqueCompleted) {
            throw new SettlementDataException("unique building already exists: " + definition.id());
        }
        ServerLevel level = server.getLevel(settlement.dimension());
        if (level == null || origin == null || !level.isLoaded(origin)) {
            throw new SettlementDataException("urban parcel origin chunk is not loaded; never force-loading");
        }
        int steps = BlueprintRotation.normalize(rotation);
        Vec3i size = definition.structure().size();
        Vec3i rotatedSize = new Vec3i(BlueprintRotation.rotatedWidth(size.getX(), size.getZ(), steps),
                size.getY(), BlueprintRotation.rotatedDepth(size.getX(), size.getZ(), steps));
        SiteWorld siteWorld = new ServerSiteWorld(level, world, settlement.dimension(),
                occupiedPositions(settlement.dimension()));
        int maxFoundationDepth = definition.isPerimeter()
                ? TerrainAdaptation.PERIMETER_MAX_FOUNDATION_DEPTH
                : TerrainAdaptation.MAX_FOUNDATION_DEPTH;
        boolean allowMatchingExisting = definition.isPerimeter();
        boolean legacySiteValid = definition.isPerimeter()
                ? validatePerimeterSite(definition, origin, steps, settlement.dimension(), siteWorld)
                : SiteSelector.validate(origin, rotatedSize, definition.placementPolicy(), siteWorld);
        BlockPos plannedOrigin = origin;
        TerrainAdaptation.Plan adaptation = TerrainAdaptation.empty();
        boolean resolved = false;
        if (legacySiteValid) {
            TerrainAdaptation.Plan planned = TerrainAdaptation.plan(origin, rotatedSize, steps, definition,
                    siteWorld, maxFoundationDepth, allowMatchingExisting);
            if (planned.valid()) {
                adaptation = planned;
                resolved = true;
            }
        }
        if (!resolved) {
            TerrainAdaptation.Plan explicit = TerrainAdaptation.plan(origin, rotatedSize, steps, definition,
                    siteWorld, maxFoundationDepth, allowMatchingExisting);
            if (explicit.valid()) {
                plannedOrigin = origin;
                adaptation = explicit;
                resolved = true;
            }
        }
        if (!resolved) {
            BlockPos snapped = TerrainAdaptation.snapOrigin(origin, rotatedSize, siteWorld, 16)
                    .orElseThrow(() -> new SettlementDataException(
                            "requested site has no terrain-supported origin near " + origin.toShortString()));
            TerrainAdaptation.Plan planned = TerrainAdaptation.plan(snapped, rotatedSize, steps, definition,
                    siteWorld, maxFoundationDepth, allowMatchingExisting);
            if (!planned.valid()) {
                throw new SettlementDataException("site failed terrain adaptation at "
                        + snapped.toShortString() + ": " + planned.rejectionReason());
            }
            plannedOrigin = snapped;
            adaptation = planned;
        }
        requireMineResourceSite(level, definition, plannedOrigin, rotatedSize);
        long tick = com.newfrontiers.core.simulation.SimulationClock.ticksThisSession();
        if (definition.isCentralWarehouse()) {
            WarehouseSupport.ensureStaging(data, world, registry, settlement, definition, plannedOrigin, steps,
                    storagePos, tick);
        }
        BlockPos storage = warehouseStoragePos(settlementId, plannedOrigin);
        Map<ItemResource, Integer> required = new LinkedHashMap<>(definition.materials());
        adaptation.materials().forEach((resource, count) -> required.merge(resource, count, Integer::sum));
        String planningMessage = adaptation.operations().isEmpty()
                ? "site validated on terrain; reserving materials from central warehouse"
                : "terrain-adaptive site planned: ops=" + adaptation.operations().size()
                        + " foundation=" + adaptation.foundationBlocks()
                        + " cleared=" + adaptation.clearedBlocks()
                        + " maxDepth=" + adaptation.maxFoundationDepth()
                        + "; reserving materials from central warehouse";
        ConstructionProject project = new ConstructionProject(UUID.randomUUID(), settlementId,
                definition.id(), settlement.dimension(), plannedOrigin, storage,
                ProjectStatus.PLANNED, 0, required, java.util.Map.of(), tick, tick,
                planningMessage, definition.priority(), true, java.util.List.of(), steps,
                adaptation.operations());
        project = MaterialSupply.initialReservation(data, world, registry, project, tick);
        data.addProject(project);
        LOGGER.info("Planned {} for settlement {} at {} rotation={} terrainOps={} foundation={} cleared={} (status {})",
                definition.id(), settlementId, plannedOrigin.toShortString(), steps * 90,
                adaptation.operations().size(), adaptation.foundationBlocks(), adaptation.clearedBlocks(),
                project.status());
        return project;
    }

    /** Mine presets are structure/site definitions only; placement still requires real target ore nearby. */
    private void requireMineResourceSite(ServerLevel level, BuildingDefinition definition, BlockPos origin,
                                         Vec3i rotatedSize) throws SettlementDataException {
        if (!definition.isMine()) return;
        MineSiteSurvey.Result survey = MineSiteSurvey.survey(level, origin, rotatedSize,
                definition.mineResource(), MineSiteSurvey.DEFAULT_RADIUS);
        if (!survey.present()) {
            throw new SettlementDataException("mine preset " + definition.id() + " rejected: " + survey.reason());
        }
        LOGGER.info("Mine site survey {} at {}: {}", definition.id(), origin.toShortString(), survey.reason());
    }

    /** Perimeter modules may legally overlap only blocks already matching their own blueprint (e.g. rail track). */
    private boolean validatePerimeterSite(BuildingDefinition definition, BlockPos origin, int steps,
            ResourceKey<Level> dimension, SiteWorld siteWorld) {
        Vec3i size = definition.structure().size();
        int width = BlueprintRotation.rotatedWidth(size.getX(), size.getZ(), steps);
        int depth = BlueprintRotation.rotatedDepth(size.getX(), size.getZ(), steps);
        java.util.Map<Long, String> expected = new java.util.HashMap<>();
        for (StructureBlueprint.BlockPlacement placement : definition.structure().blocks()) {
            int[] pos = BlueprintRotation.rotateOffset(placement.x(), placement.y(), placement.z(),
                    size.getX(), size.getZ(), steps);
            expected.put(BlockPos.asLong(pos[0], pos[1], pos[2]),
                    BlueprintRotation.rotateState(placement.blockState(), steps));
        }
        PlacementPolicy policy = definition.placementPolicy();
        for (int x = 0; x < width; x++) {
            for (int z = 0; z < depth; z++) {
                BlockKind groundKind = siteWorld.kindAt(origin.offset(x, -1, z));
                if (groundKind != BlockKind.SOLID && groundKind != BlockKind.SOFT_NATURAL) {
                    return false;
                }
                for (int y = 0; y < size.getY(); y++) {
                    BlockPos worldPos = origin.offset(x, y, z);
                    BlockKind kind = siteWorld.kindAt(worldPos);
                    String expectedState = expected.get(BlockPos.asLong(x, y, z));
                    if (expectedState != null && world.matches(dimension, worldPos, expectedState)) {
                        continue;
                    }
                    if (!policy.allows(kind)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private void validateWarehouseRole(UUID settlementId, BuildingDefinition definition)
            throws SettlementDataException {
        CentralWarehouse existing = data.centralWarehouse(settlementId).orElse(null);
        if (definition.isCentralWarehouse()) {
            if (existing != null && (existing.status() == CentralWarehouse.Status.ACTIVE
                    || existing.status() == CentralWarehouse.Status.RELOCATED)) {
                throw new SettlementDataException("settlement already has a central warehouse at "
                        + existing.origin().toShortString() + " (" + existing.buildingId() + ")");
            }
            boolean activeWarehouseProject = data.projectsForSettlement(settlementId).stream()
                    .filter(project -> !project.status().isTerminal())
                    .anyMatch(project -> registry().get(project.buildingId())
                            .map(BuildingDefinition::isCentralWarehouse).orElse(false));
            if (activeWarehouseProject) {
                throw new SettlementDataException("settlement already has an active central warehouse project");
            }
        } else if (existing == null) {
            throw new SettlementDataException("settlement has no central warehouse; build the single "
                    + "central warehouse before planning settlement buildings or perimeter modules");
        }
    }

    private BlockPos warehouseStoragePos(UUID settlementId, BlockPos fallback) {
        CentralWarehouse warehouse = data.centralWarehouse(settlementId).orElse(null);
        if (warehouse == null || warehouse.containers().isEmpty()) {
            return fallback;
        }
        return warehouse.containers().getFirst();
    }

    /** Plans safe perimeter modules for the actual union of outermost building footprints. */
    public PerimeterPlanner.Plan planPerimeter(UUID settlementId, String family)
            throws SettlementDataException {
        SettlementRecord settlement = data.get(settlementId)
                .orElseThrow(() -> new SettlementDataException("unknown settlement: " + settlementId));
        if (data.centralWarehouse(settlementId).isEmpty()) {
            throw new SettlementDataException("settlement has no central warehouse; perimeter planning requires it");
        }
        BuildingRegistry registry = registry();
        List<PerimeterPlanner.Footprint> footprints = new ArrayList<>();
        for (BuildingInstance building : data.buildingsForSettlement(settlementId)) {
            BuildingDefinition definition = registry.get(building.buildingId()).orElse(null);
            if (definition != null && definition.countsTowardSettlementBuildingCap()) {
                footprints.add(PerimeterPlanner.Footprint.of(building.origin(), definition.structure().size()));
            }
        }
        for (ConstructionProject project : data.projectsForSettlement(settlementId)) {
            if (project.status().isTerminal() || project.origin().equals(settlement.center())) {
                continue;
            }
            BuildingDefinition definition = registry.get(project.buildingId()).orElse(null);
            if (definition != null && definition.countsTowardSettlementBuildingCap()) {
                Vec3i s = definition.structure().size();
                Vec3i rotated = new Vec3i(
                        BlueprintRotation.rotatedWidth(s.getX(), s.getZ(), project.rotation()),
                        s.getY(), BlueprintRotation.rotatedDepth(s.getX(), s.getZ(), project.rotation()));
                footprints.add(PerimeterPlanner.Footprint.of(project.origin(), rotated));
            }
        }
        String familyToken = family == null || family.isBlank() ? "earthwork" : family.trim().toLowerCase();
        int maxFootprintX = settlement.center().getX();
        for (PerimeterPlanner.Footprint footprint : footprints) {
            maxFootprintX = Math.max(maxFootprintX, footprint.maxX());
        }
        List<BlockPos> towerAnchors = familyToken.equals("stone")
                ? List.of(new BlockPos(maxFootprintX + PerimeterPlanner.DEFAULT_MARGIN,
                        settlement.center().getY(), settlement.center().getZ())) : List.of();
        PerimeterPlanner.Options options = new PerimeterPlanner.Options(
                PerimeterPlanner.DEFAULT_MARGIN, familyToken, List.of(), towerAnchors, true, true);
        ServerLevel level = server.getLevel(settlement.dimension());
        PerimeterPlanner.WorldProbe probe = new ServerPerimeterProbe(data, level, settlement, registry, familyToken);
        PerimeterPlanner.Plan rawPlan = PerimeterPlanner.plan(settlement.center(), footprints, options, probe);
        long tick = com.newfrontiers.core.simulation.SimulationClock.ticksThisSession();
        // Remove stale deferred duplicates whenever a planned/completed module already covers the same XZ cell.
        List<PerimeterSegment> beforeCleanup = data.perimeterSegmentsForSettlement(settlementId);
        for (PerimeterSegment candidate : beforeCleanup) {
            if (candidate.status() != PerimeterSegment.Status.DEFERRED) {
                continue;
            }
            boolean covered = beforeCleanup.stream().anyMatch(other -> other.id() != candidate.id()
                    && other.origin().getX() == candidate.origin().getX()
                    && other.origin().getZ() == candidate.origin().getZ()
                    && (other.status() == PerimeterSegment.Status.PLANNED
                            || other.status() == PerimeterSegment.Status.COMPLETED));
            if (covered) {
                data.removePerimeterSegment(candidate.id());
            }
        }
        List<PerimeterPlanner.Segment> finalized = new ArrayList<>();
        for (PerimeterPlanner.Segment segment : rawPlan.segments()) {
            ResourceLocation defId = ResourceLocation.parse("newfrontiers:" + segment.definitionPath());
            List<PerimeterSegment> existingSegments = data.perimeterSegmentsForSettlement(settlementId);
            PerimeterSegment existing = existingSegments.stream()
                    .filter(s -> s.origin().getX() == segment.origin().getX()
                            && s.origin().getZ() == segment.origin().getZ())
                    .filter(s -> s.status() == PerimeterSegment.Status.PLANNED
                            || s.status() == PerimeterSegment.Status.COMPLETED)
                    .findFirst().orElse(null);
            if (existing != null) {
                continue;
            }
            PerimeterSegment existingDeferred = existingSegments.stream()
                    .filter(s -> s.origin().getX() == segment.origin().getX()
                            && s.origin().getZ() == segment.origin().getZ()
                            && s.status() == PerimeterSegment.Status.DEFERRED)
                    .findFirst().orElse(null);
            if (segment.status() == PerimeterPlanner.Status.DEFERRED) {
                UUID deferredId = existingDeferred == null
                        ? UUID.nameUUIDFromBytes(("perimeter-deferred:" + settlementId + ":"
                                + segment.centerX() + ":" + segment.centerZ() + ":" + segment.definitionPath())
                                .getBytes(StandardCharsets.UTF_8))
                        : existingDeferred.id();
                try {
                    data.putPerimeterSegment(new PerimeterSegment(deferredId, settlementId, defId,
                            settlement.dimension(), segment.origin(), segment.rotation(), segment.family(),
                            segment.layout(), PerimeterSegment.Status.DEFERRED, segment.reason(), tick));
                } catch (SettlementDataException ignored) {
                    // persisted settlement implies this record is valid
                }
                finalized.add(segment);
                continue;
            }
            try {
                ConstructionProject project = planAtRotated(settlementId, defId, segment.origin(), null,
                        segment.rotation());
                if (existingDeferred != null) {
                    data.removePerimeterSegment(existingDeferred.id());
                }
                data.putPerimeterSegment(new PerimeterSegment(project.id(), settlementId, defId,
                        settlement.dimension(), project.origin(), project.rotation(), segment.family(),
                        segment.layout(), PerimeterSegment.Status.PLANNED, project.message(), tick));
                finalized.add(new PerimeterPlanner.Segment(segment.origin(), segment.rotation(),
                        segment.family(), segment.layout(), PerimeterPlanner.Status.PLANNED,
                        project.message(), segment.distanceToFootprint(), segment.centerX(), segment.centerZ()));
            } catch (SettlementDataException e) {
                finalized.add(new PerimeterPlanner.Segment(segment.origin(), segment.rotation(),
                        segment.family(), segment.layout(), PerimeterPlanner.Status.DEFERRED,
                        "planning_deferred: " + e.getMessage(), segment.distanceToFootprint(),
                        segment.centerX(), segment.centerZ()));
            }
        }
        return new PerimeterPlanner.Plan(rawPlan.margin(), rawPlan.tileStep(), footprints, finalized);
    }

    public List<PerimeterSegment> perimeterSegments(UUID settlementId) {
        return data.perimeterSegmentsForSettlement(settlementId);
    }

    private final class ServerPerimeterProbe implements PerimeterPlanner.WorldProbe {
        private final NewFrontiersWorldData data;
        private final ServerLevel level;
        private final SettlementRecord settlement;
        private final BuildingRegistry registry;
        private final String family;

        private ServerPerimeterProbe(NewFrontiersWorldData data, ServerLevel level,
                SettlementRecord settlement, BuildingRegistry registry, String family) {
            this.data = data;
            this.level = level;
            this.settlement = settlement;
            this.registry = registry;
            this.family = family;
        }

        @Override
        public PerimeterPlanner.Inspection inspect(int centerX, int centerZ) {
            if (level == null) {
                return new PerimeterPlanner.Inspection(false, settlement.center().getY(), 0, 0, false,
                        "settlement dimension unavailable");
            }
            int minTop = Integer.MAX_VALUE;
            int maxTop = Integer.MIN_VALUE;
            boolean hasRail = false;
            Integer railY = null;
            for (int dx = -4; dx <= 4; dx++) {
                for (int dz = -4; dz <= 4; dz++) {
                    int x = centerX + dx;
                    int z = centerZ + dz;
                    BlockPos probePos = new BlockPos(x, settlement.center().getY(), z);
                    if (!level.isLoaded(probePos)) {
                        return new PerimeterPlanner.Inspection(false, settlement.center().getY(), 0, 0, false,
                                "chunk unloaded at " + x + "," + z);
                    }
                    int top = terrainGroundY(level, x, z, settlement.center().getY());
                    minTop = Math.min(minTop, top);
                    maxTop = Math.max(maxTop, top);
                    for (int y = top - 1; y <= top + 6; y++) {
                        BlockPos check = new BlockPos(x, y, z);
                        if (!level.isLoaded(check)) {
                            continue;
                        }
                        if (isTrack(level.getBlockState(check))) {
                            hasRail = true;
                            railY = railY == null ? y : Math.min(railY, y);
                        }
                    }
                }
            }
            int surfaceY = hasRail && railY != null ? railY - 1 : maxTop + 1;
            return new PerimeterPlanner.Inspection(true, surfaceY, minTop, maxTop, hasRail, "");
        }

        private int terrainGroundY(ServerLevel level, int x, int z, int fallbackY) {
            int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
            int bottom = Math.max(level.getMinBuildHeight() + 1, fallbackY - 96);
            for (int y = top; y >= bottom; y--) {
                BlockPos pos = new BlockPos(x, y, z);
                if (!level.isLoaded(pos)) {
                    return fallbackY;
                }
                BlockState state = level.getBlockState(pos);
                if (state.isAir() || state.canBeReplaced()
                        || ServerConstructionWorld.isClearableVegetation(state)) {
                    continue;
                }
                return y;
            }
            return top;
        }

        @Override
        public PerimeterPlanner.Safety validate(BlockPos origin, Vec3i rotatedSize, String layout, int rotation) {
            if (level == null) {
                return PerimeterPlanner.Safety.unsafe("settlement dimension unavailable");
            }
            ResourceLocation id = ResourceLocation.parse("newfrontiers:infra_perimeter_" + family + "_" + layout);
            BuildingDefinition definition = registry.get(id).orElse(null);
            if (definition == null) {
                return PerimeterPlanner.Safety.unsafe("perimeter definition unavailable: " + id);
            }
            for (BuildingInstance other : data.buildings()) {
                if (!other.dimension().equals(settlement.dimension())) {
                    continue;
                }
                BuildingDefinition def = registry.get(other.buildingId()).orElse(null);
                if (def == null || !def.countsTowardSettlementBuildingCap()) {
                    continue;
                }
                Vec3i size = def.structure().size();
                if (rectanglesOverlap(origin.getX(), origin.getZ(), rotatedSize.getX(), rotatedSize.getZ(),
                        other.origin().getX(), other.origin().getZ(), size.getX(), size.getZ())) {
                    return PerimeterPlanner.Safety.unsafe("overlaps building " + other.buildingId());
                }
            }
            SiteWorld siteWorld = new ServerSiteWorld(level, world, settlement.dimension(),
                    occupiedPositions(settlement.dimension()));
            TerrainAdaptation.Plan plan = TerrainAdaptation.plan(origin, rotatedSize, rotation, definition,
                    siteWorld, TerrainAdaptation.PERIMETER_MAX_FOUNDATION_DEPTH, true);
            if (!plan.valid()) {
                return PerimeterPlanner.Safety.unsafe(plan.rejectionReason());
            }
            return PerimeterPlanner.Safety.ok();
        }

        private static boolean rectanglesOverlap(int ax, int az, int aw, int ad,
                int bx, int bz, int bw, int bd) {
            return ax < bx + bw && ax + aw > bx && az < bz + bd && az + ad > bz;
        }

        private static boolean isTrack(BlockState state) {
            String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
            return id.contains(":track") || id.endsWith("_rail") || id.equals("minecraft:rail")
                    || id.contains("railway");
        }

        private static BlockKind classify(BlockState state) {
            if (state.isAir()) {
                return BlockKind.AIR;
            }
            if (state.liquid()) {
                return BlockKind.FLUID;
            }
            if (state.hasBlockEntity()) {
                return BlockKind.BLOCK_ENTITY;
            }
            if (state.canBeReplaced()) {
                return BlockKind.REPLACEABLE;
            }
            if (state.is(net.minecraft.tags.BlockTags.DIRT)
                    || state.is(net.minecraft.world.level.block.Blocks.SAND)
                    || state.is(net.minecraft.world.level.block.Blocks.RED_SAND)
                    || state.is(net.minecraft.world.level.block.Blocks.GRAVEL)
                    || state.is(net.minecraft.world.level.block.Blocks.SNOW_BLOCK)
                    || state.is(net.minecraft.world.level.block.Blocks.CLAY)
                    || state.is(net.minecraft.world.level.block.Blocks.MUD)
                    || state.is(net.minecraft.world.level.block.Blocks.FARMLAND)) {
                return BlockKind.SOFT_NATURAL;
            }
            return BlockKind.SOLID;
        }
    }

    public record RoadTile(
            ResourceLocation definitionId,
            BlockPos requestedOrigin,
            int rotation,
            UUID projectId,
            BlockPos actualOrigin,
            ProjectStatus status,
            int adaptationOps,
            int foundationBlocks,
            int clearedBlocks,
            String message) {
    }

    public record RoadPlanResult(
            UUID settlementId,
            String axis,
            int halfTiles,
            ResourceLocation straightId,
            ResourceLocation crossId,
            List<RoadTile> planned,
            List<RoadTile> skipped) {
        public RoadPlanResult {
            planned = planned == null ? List.of() : List.copyOf(planned);
            skipped = skipped == null ? List.of() : List.copyOf(skipped);
        }
    }

    /**
     * Plans a straight terrain-following road line through the settlement centre using existing
     * road building definitions and the normal central-warehouse ConstructionService path.
     */
    public RoadPlanResult planRoad(UUID settlementId, ResourceLocation straightRoadId, String axisInput,
            int halfTiles) throws SettlementDataException {
        int half = Math.max(0, Math.min(halfTiles, 8));
        return planRoadRange(settlementId, straightRoadId, axisInput, -half, half, 0, 0);
    }

    public RoadPlanResult planRoadRange(UUID settlementId, ResourceLocation straightRoadId, String axisInput,
            int fromTile, int toTile, int offsetX, int offsetZ) throws SettlementDataException {
        SettlementRecord settlement = data.get(settlementId)
                .orElseThrow(() -> new SettlementDataException("unknown settlement: " + settlementId));
        BuildingRegistry registry = registry();
        BuildingDefinition straight = registry.get(straightRoadId)
                .orElseThrow(() -> new SettlementDataException("unknown road asset: " + straightRoadId));
        if (straight.category() != BuildingCategory.INFRASTRUCTURE || straight.isPerimeter()) {
            throw new SettlementDataException("road asset must be a non-perimeter INFRASTRUCTURE definition");
        }
        String axis = axisInput == null ? "" : axisInput.trim().toLowerCase(java.util.Locale.ROOT);
        if (!axis.equals("x") && !axis.equals("z")) {
            throw new SettlementDataException("road axis must be x or z");
        }
        int from = Math.max(-16, Math.min(fromTile, 16));
        int to = Math.max(-16, Math.min(toTile, 16));
        if (to < from) {
            throw new SettlementDataException("road tile range end must not precede start");
        }
        int half = Math.max(Math.abs(from), Math.abs(to));
        ResourceLocation crossId = straightRoadId;
        String path = straightRoadId.getPath();
        if (path.endsWith("_straight")) {
            ResourceLocation candidate = ResourceLocation.fromNamespaceAndPath(straightRoadId.getNamespace(),
                    path.substring(0, path.length() - "_straight".length()) + "_cross");
            if (registry.get(candidate).isPresent()) {
                crossId = candidate;
            }
        }
        ServerLevel level = server.getLevel(settlement.dimension());
        if (level == null) {
            throw new SettlementDataException("settlement dimension is not loaded: "
                    + settlement.dimension().location());
        }
        List<RoadTile> planned = new ArrayList<>();
        List<RoadTile> skipped = new ArrayList<>();
        int crossX = settlement.center().getX() + offsetX;
        int crossZ = settlement.center().getZ() + offsetZ;
        for (int i = from; i <= to; i++) {
            boolean center = i == 0;
            ResourceLocation definitionId = center ? crossId : straightRoadId;
            int rotation = center ? 0 : (axis.equals("x") ? 1 : 0);
            int centerX = crossX + (axis.equals("x") ? i * 9 : 0);
            int centerZ = crossZ + (axis.equals("z") ? i * 9 : 0);
            BlockPos requested = new BlockPos(centerX - 4, settlement.center().getY(), centerZ - 4);
            String existing = existingRoadAt(settlementId, requested, registry);
            if (existing != null) {
                skipped.add(new RoadTile(definitionId, requested, rotation, null, null, null, 0, 0, 0,
                        "already exists: " + existing));
                continue;
            }
            if (!level.isLoaded(requested)) {
                skipped.add(new RoadTile(definitionId, requested, rotation, null, null, null, 0, 0, 0,
                        "chunk unloaded; not force-loading"));
                continue;
            }
            try {
                ConstructionProject project = planAtRotated(settlementId, definitionId, requested, null, rotation);
                int foundation = 0;
                int cleared = 0;
                for (AdaptationOperation op : project.adaptationOperations()) {
                    if (op.isClear()) {
                        cleared++;
                    } else {
                        foundation++;
                    }
                }
                planned.add(new RoadTile(definitionId, requested, rotation, project.id(), project.origin(),
                        project.status(), project.adaptationOperations().size(), foundation, cleared,
                        project.message()));
            } catch (SettlementDataException e) {
                skipped.add(new RoadTile(definitionId, requested, rotation, null, null, null, 0, 0, 0,
                        e.getMessage()));
                if (e.getMessage() != null && e.getMessage().contains("maximum number of active projects")) {
                    break;
                }
            }
        }
        return new RoadPlanResult(settlementId, axis, half, straightRoadId, crossId, planned, skipped);
    }

    private String existingRoadAt(UUID settlementId, BlockPos origin, BuildingRegistry registry) {
        for (ConstructionProject project : data.projectsForSettlement(settlementId)) {
            if (project.origin().getX() != origin.getX() || project.origin().getZ() != origin.getZ()) {
                continue;
            }
            BuildingDefinition definition = registry.get(project.buildingId()).orElse(null);
            if (definition != null && definition.category() == BuildingCategory.INFRASTRUCTURE) {
                return "project " + project.id();
            }
        }
        for (BuildingInstance building : data.buildingsForSettlement(settlementId)) {
            if (building.origin().getX() != origin.getX() || building.origin().getZ() != origin.getZ()) {
                continue;
            }
            BuildingDefinition definition = registry.get(building.buildingId()).orElse(null);
            if (definition != null && definition.category() == BuildingCategory.INFRASTRUCTURE) {
                return "building " + building.id();
            }
        }
        return null;
    }


    public record SiteworkJobResult(
            UUID projectId,
            String kind,
            int operationCount,
            int fillOperations,
            int cutOperations,
            Map<ItemResource, Integer> requiredMaterials,
            String message,
            TerrainSmoothingSummary smoothing,
            RoadJobSummary road) {
        public SiteworkJobResult {
            requiredMaterials = requiredMaterials == null ? Map.of() : Map.copyOf(requiredMaterials);
            message = message == null ? "" : message;
        }
    }

    public record TerrainSmoothingSummary(int adjustedCells, int cutBlocks, int fillBlocks, int deferredUnloadedCells,
            int preservedWaterCells, int preservedSteepCells, int preservedProtectedCells, int estimatedCost) {}

    public record RoadJobSummary(boolean feasible, int lengthSteps, int maxGradientPercent, int maxSlopeDegrees,
            int expandedNodes, int rejectedSlopeMoves, int fillCells, int bridgeCells, int rampCells,
            boolean directRouteFeasible, String reason, String traversalReason) {}

    private static String siteworkKey(int x, int y, int z) {
        return x + "|" + y + "|" + z;
    }

    private static void putSiteworkOp(Map<String, AdaptationOperation> ops, int x, int y, int z, String blockState) {
        ops.put(siteworkKey(x, y, z), new AdaptationOperation(x, y, z, blockState));
    }

    private BlockPos chooseSiteworkOrigin(ServerLevel level, SettlementRecord settlement) {
        int baseY = Math.min(level.getMaxBuildHeight() - 3, Math.max(180, settlement.center().getY() + 40));
        for (int y = baseY; y >= settlement.center().getY() + 20; y--) {
            BlockPos candidate = new BlockPos(settlement.center().getX(), y, settlement.center().getZ());
            if (!level.isLoaded(candidate)) {
                continue;
            }
            if (world.kindAt(settlement.dimension(), candidate) == BlockKind.AIR
                    && world.kindAt(settlement.dimension(), candidate.above(1)) == BlockKind.AIR) {
                return candidate;
            }
        }
        throw new IllegalStateException("no loaded air origin found for sitework project above settlement center");
    }

    private ConstructionProject createSiteworkProject(SettlementRecord settlement, Map<String, AdaptationOperation> worldOps,
            String message) throws SettlementDataException {
        return createSiteworkProject(settlement, worldOps, message, false);
    }

    private ConstructionProject createSiteworkProject(SettlementRecord settlement, Map<String, AdaptationOperation> worldOps,
            String message, boolean virtualMaterials) throws SettlementDataException {
        if (!virtualMaterials && data.centralWarehouse(settlement.id()).isEmpty()) {
            throw new SettlementDataException("settlement has no central warehouse record; sitework requires central warehouse supply");
        }
        boolean alreadyActive = data.projectsForSettlement(settlement.id()).stream()
                .filter(project -> !project.status().isTerminal())
                .anyMatch(project -> project.buildingId().getPath().equals("terrain_works"));
        if (alreadyActive) {
            throw new SettlementDataException("settlement already has an active terrain/road sitework project");
        }
        ServerLevel level = server.getLevel(settlement.dimension());
        if (level == null) {
            throw new SettlementDataException("settlement dimension is not loaded");
        }
        BlockPos origin = chooseSiteworkOrigin(level, settlement);
        List<AdaptationOperation> localOps = new ArrayList<>();
        for (AdaptationOperation worldOp : worldOps.values()) {
            localOps.add(new AdaptationOperation(worldOp.x() - origin.getX(), worldOp.y() - origin.getY(),
                    worldOp.z() - origin.getZ(), worldOp.blockState()));
        }
        // Clear obstructions top-down before placing fills/surfaces bottom-up: a dirt_path placed
        // under still-existing tree/terrain above would otherwise convert back to dirt on block update.
        localOps.sort(Comparator.comparingInt((AdaptationOperation op) -> op.isClear() ? 0 : 1)
                .thenComparingInt(op -> op.isClear() ? -op.y() : op.y())
                .thenComparingInt(AdaptationOperation::x).thenComparingInt(AdaptationOperation::z)
                .thenComparing(AdaptationOperation::blockState));
        Map<ItemResource, Integer> required = new LinkedHashMap<>();
        int fills = 0;
        int cuts = 0;
        for (AdaptationOperation op : localOps) {
            if (op.isClear()) {
                cuts++;
            } else {
                fills++;
                if (!virtualMaterials) {
                    ResourceLocation item = ResourceLocation.tryParse(StructureBlueprint.itemIdFor(op.blockState()));
                    if (item != null) {
                        required.merge(ItemResource.of(item), 1, Integer::sum);
                    }
                }
            }
        }
        long tick = com.newfrontiers.core.simulation.SimulationClock.ticksThisSession();
        String planDescription = MaterialSupply.bound(message + " ops=" + localOps.size() + " fill=" + fills + " cut=" + cuts);
        ConstructionProject project = new ConstructionProject(UUID.randomUUID(), settlement.id(),
                ResourceLocation.parse("newfrontiers:terrain_works"), settlement.dimension(), origin,
                warehouseStoragePos(settlement.id(), origin), ProjectStatus.PLANNED, 0, required, Map.of(),
                tick, tick, planDescription, 100, true, List.of(), 0, localOps);
        if (virtualMaterials) {
            // Incremental blueprint preparation is bounded site adaptation; it never requires
            // physical containers or economic stock (StockLedger covers Gen3 buildings only).
            project = project.withStatus(ProjectStatus.READY, planDescription + " | incremental blueprint preparation",
                    tick);
        } else {
            project = MaterialSupply.initialReservation(data, world, registry(), project, tick);
            if (!project.message().contains(planDescription)) {
                project = project.withMessage(planDescription + " | " + project.message(), tick);
            }
        }
        data.addProject(project);
        LOGGER.info("Planned sitework {} at {} ops={} fill={} cut={} requiredStacksApprox={} status={}",
                project.id(), origin.toShortString(), localOps.size(), fills, cuts,
                required.values().stream().mapToInt(Integer::intValue).sum(), project.status());
        return project;
    }

    /** Plans a bounded, material-free incremental CityPlanner preparation batch. */
    public SiteworkJobResult planIncrementalSiteworkJob(UUID settlementId, String marker,
            List<AdaptationOperation> worldOperations, int maxOperations) throws SettlementDataException {
        SettlementRecord settlement = data.get(settlementId)
                .orElseThrow(() -> new SettlementDataException("unknown settlement: " + settlementId));
        if (worldOperations == null || worldOperations.isEmpty()) {
            throw new SettlementDataException("incremental sitework has no operations");
        }
        int bound = Math.max(1_000, Math.min(maxOperations, 200_000));
        if (worldOperations.size() > bound) {
            throw new SettlementDataException("incremental sitework exceeds bounded operation budget "
                    + bound + ": " + worldOperations.size());
        }
        Map<String, AdaptationOperation> ops = new LinkedHashMap<>();
        for (AdaptationOperation op : worldOperations) {
            if (op == null) continue;
            ops.put(siteworkKey(op.x(), op.y(), op.z()), op);
        }
        String safeMarker = marker == null ? "" : marker.trim();
        String message = (safeMarker.isBlank() ? "" : safeMarker + " ") + "cityplan incremental preparation";
        ConstructionProject project = createSiteworkProject(settlement, ops, message, true);
        return new SiteworkJobResult(project.id(), "cityplan_incremental_preparation",
                project.adaptationOperations().size(), 0, 0, Map.of(), project.message(),
                new TerrainSmoothingSummary(0, 0, 0, 0, 0, 0, 0, 0), null);
    }

    /** Plans a persisted, material-consuming, resumable ConstructionService terrain smoothing/terracing job. */
    public SiteworkJobResult planTerrainSmoothing(UUID settlementId, int maxAdjust) throws SettlementDataException {
        SettlementRecord settlement = data.get(settlementId)
                .orElseThrow(() -> new SettlementDataException("unknown settlement: " + settlementId));
        com.newfrontiers.settlement.TerritoryPlan territory = data.territoryPlan(settlementId)
                .orElseThrow(() -> new SettlementDataException("no persisted territory plan; run feasibility/territory plan first"));
        if (territory.approvedWarehouseOrigin() == null) {
            throw new SettlementDataException("territory has no approved warehouse plan; destructive works require feasibility approval");
        }
        ServerLevel level = server.getLevel(settlement.dimension());
        if (level == null) throw new SettlementDataException("settlement dimension is not loaded");
        int width = territory.maxX() - territory.minX() + 1;
        int depth = territory.maxZ() - territory.minZ() + 1;
        if ((long) width * depth > 40000L) throw new SettlementDataException("territory smoothing grid exceeds bounded 40000-cell limit");
        boolean[] inside = new boolean[width * depth];
        com.newfrontiers.territory.TerrainSmoothingPlanner.Cell[] cells =
                new com.newfrontiers.territory.TerrainSmoothingPlanner.Cell[width * depth];
        com.newfrontiers.territory.ServerFeasibilityWorld siteWorld =
                new com.newfrontiers.territory.ServerFeasibilityWorld(level);
        for (int iz = 0; iz < depth; iz++) {
            int z = territory.minZ() + iz;
            for (int ix = 0; ix < width; ix++) {
                int x = territory.minX() + ix;
                int idx = iz * width + ix;
                inside[idx] = territory.inside(x, z);
                if (!inside[idx]) {
                    cells[idx] = new com.newfrontiers.territory.TerrainSmoothingPlanner.Cell(x, z, territory.center().getY(),
                            com.newfrontiers.territory.TerrainSmoothingPlanner.SurfaceClass.PROTECTED);
                    continue;
                }
                int probeY = territory.center().getY();
                if (siteWorld.kindAt(new BlockPos(x, probeY, z)) == BlockKind.UNLOADED) {
                    cells[idx] = new com.newfrontiers.territory.TerrainSmoothingPlanner.Cell(x, z, probeY,
                            com.newfrontiers.territory.TerrainSmoothingPlanner.SurfaceClass.UNLOADED);
                    continue;
                }
                int ground = siteWorld.groundY(x, z, probeY - 96, probeY + 96);
                if (ground == Integer.MIN_VALUE) {
                    cells[idx] = new com.newfrontiers.territory.TerrainSmoothingPlanner.Cell(x, z, probeY,
                            com.newfrontiers.territory.TerrainSmoothingPlanner.SurfaceClass.UNLOADED);
                    continue;
                }
                BlockKind groundKind = siteWorld.kindAt(new BlockPos(x, ground, z));
                if (groundKind == BlockKind.FLUID) {
                    cells[idx] = new com.newfrontiers.territory.TerrainSmoothingPlanner.Cell(x, z, ground,
                            com.newfrontiers.territory.TerrainSmoothingPlanner.SurfaceClass.WATER);
                    continue;
                }
                int slope = 0;
                for (int[] d : new int[][] {{4, 0}, {-4, 0}, {0, 4}, {0, -4}}) {
                    int ng = siteWorld.groundY(x + d[0], z + d[1], probeY - 96, probeY + 96);
                    if (ng != Integer.MIN_VALUE) slope = Math.max(slope, Math.abs(ng - ground));
                }
                com.newfrontiers.territory.TerrainSmoothingPlanner.SurfaceClass surface = slope > 2
                        ? com.newfrontiers.territory.TerrainSmoothingPlanner.SurfaceClass.STEEP
                        : com.newfrontiers.territory.TerrainSmoothingPlanner.SurfaceClass.BUILDABLE;
                cells[idx] = new com.newfrontiers.territory.TerrainSmoothingPlanner.Cell(x, z, ground, surface);
            }
        }
        com.newfrontiers.territory.TerrainSmoothingPlanner.Plan plan =
                com.newfrontiers.territory.TerrainSmoothingPlanner.plan(width, depth, inside, cells, maxAdjust);
        if (!plan.feasible()) throw new SettlementDataException("terrain smoothing planning failed: " + plan.reason());
        java.util.Set<String> retainCells = new java.util.HashSet<>();
        for (var op : plan.operations()) {
            if (op.type() == com.newfrontiers.territory.TerrainSmoothingPlanner.OpType.RETAIN) {
                retainCells.add(op.x() + "|" + op.z());
            }
        }
        Map<String, AdaptationOperation> ops = new LinkedHashMap<>();
        for (var op : plan.operations()) {
            if (op.type() == com.newfrontiers.territory.TerrainSmoothingPlanner.OpType.RETAIN) continue;
            if (op.type() == com.newfrontiers.territory.TerrainSmoothingPlanner.OpType.CUT) {
                for (int y = op.targetY() + 1; y <= op.naturalY(); y++) {
                    putSiteworkOp(ops, op.x(), y, op.z(), "minecraft:air");
                }
            } else if (op.type() == com.newfrontiers.territory.TerrainSmoothingPlanner.OpType.FILL) {
                boolean retain = retainCells.contains(op.x() + "|" + op.z());
                for (int y = op.naturalY() + 1; y <= op.targetY(); y++) {
                    String block = y == op.targetY() ? (retain ? "minecraft:stone_bricks" : "minecraft:grass_block")
                            : "minecraft:dirt";
                    putSiteworkOp(ops, op.x(), y, op.z(), block);
                }
            }
        }
        if (ops.size() > 19000) throw new SettlementDataException("terrain smoothing operations exceed bounded 19000-op project limit");
        if (ops.isEmpty()) throw new SettlementDataException("terrain smoothing plan has no physical operations");
        ConstructionProject project = createSiteworkProject(settlement, ops,
                "Terrain smoothing/terracing plan: " + plan.reason());
        return new SiteworkJobResult(project.id(), "terrain_smoothing", project.adaptationOperations().size(),
                project.requiredMaterials().values().stream().mapToInt(Integer::intValue).sum(), 0,
                project.requiredMaterials(), project.message(),
                new TerrainSmoothingSummary(plan.adjustedCells(), plan.cutBlocks(), plan.fillBlocks(),
                        plan.deferredUnloadedCells(), plan.preservedWaterCells(), plan.preservedSteepCells(),
                        plan.preservedProtectedCells(), plan.estimatedCost()), null);
    }

    private static String facingFor(int dx, int dz) {
        if (Math.abs(dx) >= Math.abs(dz)) return dx >= 0 ? "east" : "west";
        return dz >= 0 ? "south" : "north";
    }

    /**
     * Plans a complete gradient-aware road route as a single persisted ConstructionService sitework
     * job (slabs/stairs/foundation fill/shallow water fill/deep bridge deck and piers).
     */
    public SiteworkJobResult planRoadRouteJob(UUID settlementId, int startX, int startZ, int endX, int endZ,
            int radius) throws SettlementDataException {
        SettlementRecord settlement = data.get(settlementId)
                .orElseThrow(() -> new SettlementDataException("unknown settlement: " + settlementId));
        if (data.centralWarehouse(settlementId).isEmpty()) {
            throw new SettlementDataException("settlement has no central warehouse; road job planning requires it");
        }
        ServerLevel level = server.getLevel(settlement.dimension());
        if (level == null) throw new SettlementDataException("settlement dimension is not loaded");
        com.newfrontiers.territory.ServerRoadTerrainProbe probe =
                new com.newfrontiers.territory.ServerRoadTerrainProbe(level, settlement.center().getY());
        java.util.Set<Long> protectedCells = new java.util.HashSet<>();
        BuildingRegistry currentRegistry = registry();
        for (BuildingInstance building : data.buildings()) {
            if (!building.dimension().equals(settlement.dimension())) continue;
            BuildingDefinition def = currentRegistry.get(building.buildingId()).orElse(null);
            if (def == null) continue;
            int w = def.structure().size().getX(), d = def.structure().size().getZ();
            for (int x = building.origin().getX() - 2; x < building.origin().getX() + w + 2; x++)
                for (int z = building.origin().getZ() - 2; z < building.origin().getZ() + d + 2; z++)
                    protectedCells.add(BlockPos.asLong(x, 0, z));
        }
        for (ConstructionProject project : data.projects()) {
            if (project.status().isTerminal() || !project.dimension().equals(settlement.dimension())) continue;
            BuildingDefinition def = currentRegistry.get(project.buildingId()).orElse(null);
            if (def == null) continue;
            int w = com.newfrontiers.construction.BlueprintRotation.rotatedWidth(
                    def.structure().size().getX(), def.structure().size().getZ(), project.rotation());
            int d = com.newfrontiers.construction.BlueprintRotation.rotatedDepth(
                    def.structure().size().getX(), def.structure().size().getZ(), project.rotation());
            for (int x = project.origin().getX() - 2; x < project.origin().getX() + w + 2; x++)
                for (int z = project.origin().getZ() - 2; z < project.origin().getZ() + d + 2; z++)
                    protectedCells.add(BlockPos.asLong(x, 0, z));
        }
        com.newfrontiers.territory.RoadRoutePlanner.Terrain routedTerrain = new com.newfrontiers.territory.RoadRoutePlanner.Terrain() {
            @Override
            public com.newfrontiers.territory.RoadRoutePlanner.Cell sample(int x, int z) {
                var cell = probe.sample(x, z);
                if (cell.loaded() && protectedCells.contains(BlockPos.asLong(x, 0, z))) {
                    return new com.newfrontiers.territory.RoadRoutePlanner.Cell(x, z, cell.surfaceY(), true,
                            false, 0, false, true);
                }
                return cell;
            }
        };
        com.newfrontiers.territory.RoadRoutePlanner.Plan route =
                com.newfrontiers.territory.RoadRoutePlanner.plan(routedTerrain, startX, startZ, endX, endZ, radius);
        if (!route.feasible()) {
            throw new SettlementDataException("road route infeasible: " + route.reason());
        }
        List<com.newfrontiers.territory.RoadRoutePlanner.Step> path = route.path();
        Map<String, AdaptationOperation> ops = new LinkedHashMap<>();
        List<com.newfrontiers.territory.RoadTraversalValidator.Cell> traversal =
                new ArrayList<>();
        int bridgeRunIndex = 0;
        int bridgeIndex = 0;
        for (int i = 0; i < path.size(); i++) {
            var step = path.get(i);
            var prev = i > 0 ? path.get(i - 1) : null;
            var next = i + 1 < path.size() ? path.get(i + 1) : null;
            int dx = next != null ? next.x() - step.x() : prev != null ? step.x() - prev.x() : 1;
            int dz = next != null ? next.z() - step.z() : prev != null ? step.z() - prev.z() : 0;
            if (dx == 0 && dz == 0) dx = 1;
            int perpX = Math.abs(dx) >= Math.abs(dz) ? 0 : 1;
            int perpZ = Math.abs(dx) >= Math.abs(dz) ? 1 : 0;
            boolean stairCell = (prev != null && prev.surfaceY() != step.surfaceY())
                    || (next != null && next.surfaceY() != step.surfaceY());
            String face = facingFor(dx, dz);
            String surfaceState = stairCell
                    ? "minecraft:oak_stairs[facing=" + face + ",half=bottom,shape=straight,waterlogged=false]"
                    : "minecraft:oak_planks";
            int roadBlockY = step.surfaceY() + 1;
            boolean bridgeStep = step.action() == com.newfrontiers.territory.RoadRoutePlanner.Action.BRIDGE_DEEP_WATER
                    || probe.sample(step.x(), step.z()).waterDepth() > com.newfrontiers.territory.RoadRoutePlanner.BRIDGE_DEPTH_THRESHOLD;
            for (int off = -2; off <= 2; off++) {
                int wx = step.x() + perpX * off;
                int wz = step.z() + perpZ * off;
                var col = probe.sample(wx, wz);
                if (!col.loaded()) {
                    throw new SettlementDataException("road route width column chunk is unloaded at " + wx + "," + wz
                            + "; no force-loading performed");
                }
                boolean deepWater = col.water() && col.waterDepth()
                        > com.newfrontiers.territory.RoadRoutePlanner.BRIDGE_DEPTH_THRESHOLD;
                if (bridgeStep || deepWater) {
                    putSiteworkOp(ops, wx, roadBlockY, wz, surfaceState);
                    if (Math.abs(off) == 2) {
                        // deck edge railing on bridge cells
                        putSiteworkOp(ops, wx, roadBlockY + 1, wz, "minecraft:oak_fence");
                    }
                } else if (col.water()) {
                    int groundTop = col.surfaceY() - col.waterDepth();
                    for (int y = groundTop + 1; y <= roadBlockY - 1; y++) {
                        putSiteworkOp(ops, wx, y, wz, "minecraft:cobblestone");
                    }
                    putSiteworkOp(ops, wx, roadBlockY, wz, surfaceState);
                } else if (col.surfaceY() > roadBlockY) {
                    for (int y = roadBlockY; y <= col.surfaceY(); y++) {
                        putSiteworkOp(ops, wx, y, wz, "minecraft:air");
                    }
                    putSiteworkOp(ops, wx, roadBlockY, wz, surfaceState);
                } else {
                    for (int y = col.surfaceY() + 1; y <= roadBlockY - 1; y++) {
                        putSiteworkOp(ops, wx, y, wz, "minecraft:cobblestone");
                    }
                    putSiteworkOp(ops, wx, roadBlockY, wz, surfaceState);
                }
            }
            if (bridgeStep) {
                bridgeRunIndex++;
                bridgeIndex++;
                if (bridgeRunIndex == 1 || bridgeRunIndex % 3 == 0) {
                    var centerCol = probe.sample(step.x(), step.z());
                    int groundTop = centerCol.water() ? centerCol.surfaceY() - centerCol.waterDepth() : centerCol.surfaceY();
                    for (int y = groundTop + 1; y <= roadBlockY - 1; y++) {
                        putSiteworkOp(ops, step.x(), y, step.z(), "minecraft:stone_bricks");
                    }
                }
            } else {
                if (bridgeRunIndex > 0 && bridgeRunIndex % 3 != 0) {
                    var centerCol = probe.sample(step.x(), step.z());
                    int groundTop = centerCol.water() ? centerCol.surfaceY() - centerCol.waterDepth() : centerCol.surfaceY();
                    for (int y = groundTop + 1; y <= roadBlockY - 1; y++) {
                        putSiteworkOp(ops, step.x(), y, step.z(), "minecraft:stone_bricks");
                    }
                }
                bridgeRunIndex = 0;
            }
            traversal.add(new com.newfrontiers.territory.RoadTraversalValidator.Cell(step.x(), step.z(),
                    stairCell ? com.newfrontiers.territory.RoadTraversalValidator.BlockKind.STAIR
                            : com.newfrontiers.territory.RoadTraversalValidator.BlockKind.FULL,
                    step.surfaceY(), 3, 3));
        }
        var traversalResult = com.newfrontiers.territory.RoadTraversalValidator.validate(traversal);
        if (!traversalResult.traversable()) {
            throw new SettlementDataException("planned road route is not physically traversable: "
                    + traversalResult.reason());
        }
        if (ops.size() > 19000) throw new SettlementDataException("road route operations exceed bounded 19000-op project limit");
        if (ops.isEmpty()) throw new SettlementDataException("road route produced no construction operations");
        ConstructionProject project = createSiteworkProject(settlement, ops,
                "Gradient road route job: " + route.reason() + "; traversal=" + traversalResult.reason());
        return new SiteworkJobResult(project.id(), "gradient_road_route", project.adaptationOperations().size(),
                project.requiredMaterials().values().stream().mapToInt(Integer::intValue).sum(), 0,
                project.requiredMaterials(), project.message(), null,
                new RoadJobSummary(route.feasible(), route.lengthSteps(), route.maxGradientPercent(),
                        route.maxSlopeDegrees(), route.expandedNodes(), route.rejectedSlopeMoves(),
                        route.fillCells(), route.bridgeCells(), route.rampCells(), route.directRouteFeasible(),
                        route.reason(), traversalResult.reason()));
    }


    public record PerimeterResolution(
            UUID segmentId, ResourceLocation definitionId, BlockPos origin, int rotation, String originalStatus,
            String originalMessage, String finalStatus, String diagnosis, int terrainMinY, int terrainMaxY,
            int maxWaterDepth, boolean actualRailTrackPresent, boolean naturalOpening,
            boolean mandatoryGate, boolean mandatoryRailwayPassage) {}

    public record PerimeterCompletion(boolean complete, int total, int completed, int naturalOpenings,
            int deferred, int gatesCompleted, boolean railwayPassageRequired, boolean railwayPassageSatisfied,
            String reason, List<PerimeterResolution> resolutions) {}

    /** Deterministically diagnoses deferred perimeter segments and persists justified natural openings. */
    public PerimeterCompletion resolveDeferredPerimeter(UUID settlementId) throws SettlementDataException {
        SettlementRecord settlement = data.get(settlementId)
                .orElseThrow(() -> new SettlementDataException("unknown settlement: " + settlementId));
        ServerLevel level = server.getLevel(settlement.dimension());
        if (level == null) throw new SettlementDataException("settlement dimension is not loaded");
        List<PerimeterResolution> resolutions = new ArrayList<>();
        long tick = com.newfrontiers.core.simulation.SimulationClock.ticksThisSession();
        for (PerimeterSegment segment : data.perimeterSegmentsForSettlement(settlementId)) {
            if (segment.status() != PerimeterSegment.Status.DEFERRED) continue;
            BuildingDefinition def = registry().get(segment.definitionId()).orElse(null);
            int w = def == null ? 9 : def.structure().size().getX();
            int d = def == null ? 9 : def.structure().size().getZ();
            if (segment.rotation() % 2 == 1) { int t = w; w = d; d = t; }
            int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE, maxWaterDepth = 0;
            boolean unloaded = false, track = false;
            for (int x = segment.origin().getX(); x < segment.origin().getX() + w; x++) {
                for (int z = segment.origin().getZ(); z < segment.origin().getZ() + d; z++) {
                    BlockPos center = new BlockPos(x, segment.origin().getY(), z);
                    if (!level.isLoaded(center)) { unloaded = true; continue; }
                    int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
                    boolean liquidTop = false;
                    for (int y = top; y >= Math.max(level.getMinBuildHeight() + 1, segment.origin().getY() - 96); y--) {
                        var state = level.getBlockState(new BlockPos(x, y, z));
                        if (state.isAir() || state.canBeReplaced()
                                || ServerConstructionWorld.isClearableVegetation(state)) continue;
                        liquidTop = state.liquid() || !state.getFluidState().isEmpty();
                        if (liquidTop) {
                            int bottom = y;
                            while (bottom > level.getMinBuildHeight() + 1) {
                                var below = level.getBlockState(new BlockPos(x, bottom - 1, z));
                                if (!below.liquid() && below.getFluidState().isEmpty()) break;
                                bottom--;
                            }
                            maxWaterDepth = Math.max(maxWaterDepth, y - bottom + 1);
                            minY = Math.min(minY, bottom);
                            maxY = Math.max(maxY, y);
                        } else {
                            minY = Math.min(minY, y);
                            maxY = Math.max(maxY, y);
                        }
                        break;
                    }
                    for (int y = top - 1; y <= top + 6; y++) {
                        BlockPos check = new BlockPos(x, y, z);
                        if (!level.isLoaded(check)) continue;
                        String id = BuiltInRegistries.BLOCK.getKey(level.getBlockState(check).getBlock()).toString();
                        if (id.contains(":track") || id.endsWith("_rail") || id.equals("minecraft:rail")
                                || id.contains("railway")) track = true;
                    }
                }
            }
            if (minY == Integer.MAX_VALUE) minY = segment.origin().getY();
            if (maxY == Integer.MIN_VALUE) maxY = segment.origin().getY();
            String defPath = segment.definitionId().getPath();
            boolean mandatoryGate = defPath.contains("pedestrian_gate");
            boolean mandatoryRail = defPath.contains("railway_passage");
            String msg = segment.message() == null ? "" : segment.message();
            String diag;
            boolean accept = false;
            if (unloaded || msg.contains("chunk_unloaded") || msg.contains("chunk unloaded")) {
                diag = "UNLOADED_CHUNK: remains deferred; no force-loading performed";
            } else if (msg.contains("overlaps building")) {
                diag = "OVERLAPS_BUILDING: remains deferred";
            } else if (mandatoryRail && track) {
                diag = "ACTUAL_RAILWAY_TRACK_PRESENT: railway passage requires physical construction; remains deferred";
            } else if (mandatoryRail && !track) {
                accept = true;
                diag = "APPROVED_NATURAL_OPENING: no actual Create/railway track intersects boundary; auto-reserved railway passage not required; terrain="
                        + minY + ".." + maxY + " maxWaterDepth=" + maxWaterDepth;
            } else if (msg.contains("fluid") || maxWaterDepth > 0) {
                accept = true;
                diag = "APPROVED_NATURAL_WATER_OPENING: natural water obstacle at boundary (maxWaterDepth=" + maxWaterDepth
                        + ", terrain=" + minY + ".." + maxY + "); wall not built across water";
            } else if (msg.contains("solid ground") || msg.contains("foundation") || msg.contains("terrain")) {
                accept = true;
                diag = "APPROVED_NATURAL_TERRAIN_OPENING: steep/ravine terrain cannot support wall within safe foundation limits (terrain="
                        + minY + ".." + maxY + ")";
            } else {
                diag = "UNCLASSIFIED_DEFERRAL: remains deferred (" + msg + ")";
            }
            String finalStatus = accept ? PerimeterSegment.Status.NATURAL_OPENING.name() : "DEFERRED";
            if (accept) {
                PerimeterSegment updated = new PerimeterSegment(segment.id(), segment.settlementId(), segment.definitionId(),
                        segment.dimension(), segment.origin(), segment.rotation(), segment.family(), segment.layout(),
                        PerimeterSegment.Status.NATURAL_OPENING, diag, tick);
                data.putPerimeterSegment(updated);
            }
            resolutions.add(new PerimeterResolution(segment.id(), segment.definitionId(), segment.origin(),
                    segment.rotation(), segment.status().name(), msg, finalStatus, diag, minY, maxY, maxWaterDepth,
                    track, accept, mandatoryGate, mandatoryRail));
        }
        return perimeterCompletion(settlementId, "resolved deferred segments=" + resolutions.size(), resolutions);
    }

    public PerimeterCompletion perimeterCompletion(UUID settlementId, String reason, List<PerimeterResolution> resolutions) {
        List<PerimeterSegment> segments = data.perimeterSegmentsForSettlement(settlementId);
        int completed = 0, openings = 0, deferred = 0, gatesCompleted = 0;
        boolean railRequired = false, railSatisfied = true;
        boolean anyActualTrack = false;
        ServerLevel level = server.getLevel(data.get(settlementId).map(s -> s.dimension()).orElse(Level.OVERWORLD));
        for (PerimeterSegment segment : segments) {
            if (segment.status() == PerimeterSegment.Status.COMPLETED) completed++;
            else if (segment.status() == PerimeterSegment.Status.NATURAL_OPENING) openings++;
            else if (segment.status() == PerimeterSegment.Status.DEFERRED) deferred++;
            if (segment.definitionId().getPath().contains("pedestrian_gate")
                    && segment.status() == PerimeterSegment.Status.COMPLETED) gatesCompleted++;
            if (segment.definitionId().getPath().contains("railway_passage")) {
                railRequired = railRequired || segment.status() != PerimeterSegment.Status.NATURAL_OPENING;
                if (segment.status() == PerimeterSegment.Status.NATURAL_OPENING
                        && (segment.message().contains("ACTUAL_RAILWAY_TRACK") || segment.message().contains("remains deferred"))) {
                    railSatisfied = false;
                }
            }
        }
        boolean complete = !segments.isEmpty() && deferred == 0 && gatesCompleted >= 1 && railSatisfied;
        String why = complete ? "all segments completed or approved natural openings; pedestrian gate completed; railway passage satisfied/no track present"
                : "perimeter incomplete: deferred=" + deferred + " gatesCompleted=" + gatesCompleted + " railSatisfied=" + railSatisfied;
        return new PerimeterCompletion(complete, segments.size(), completed, openings, deferred, gatesCompleted,
                railRequired, railSatisfied, why, resolutions == null ? List.of() : resolutions);
    }

    public SiteworkJobResult planShallowRoadFillJob(UUID settlementId, int searchX, int searchZ, int radius)
            throws SettlementDataException {
        SettlementRecord settlement = data.get(settlementId)
                .orElseThrow(() -> new SettlementDataException("unknown settlement: " + settlementId));
        if (data.centralWarehouse(settlementId).isEmpty()) throw new SettlementDataException("no central warehouse");
        ServerLevel level = server.getLevel(settlement.dimension());
        if (level == null) throw new SettlementDataException("settlement dimension is not loaded");
        int probeY = settlement.center().getY();
        com.newfrontiers.territory.ServerRoadTerrainProbe probe = new com.newfrontiers.territory.ServerRoadTerrainProbe(level, probeY);
        java.util.Set<Long> protectedCells = siteworkProtectedCells(settlement);
        int bounded = Math.max(4, Math.min(radius, 96));
        int bestX = 0, bestZ = 0, bestDir = -1, bestDepth = 0;
        int bestDist = Integer.MAX_VALUE;
        for (int dz = -bounded; dz <= bounded; dz++) {
            for (int dx = -bounded; dx <= bounded; dx++) {
                int x = searchX + dx, z = searchZ + dz;
                int dist = dx * dx + dz * dz;
                if (dist >= bestDist) continue;
                if (protectedCells.contains(BlockPos.asLong(x, 0, z))) continue;
                var cell = probe.sample(x, z);
                if (!cell.loaded() || !cell.water() || cell.waterDepth() <= 0
                        || cell.waterDepth() > com.newfrontiers.territory.RoadRoutePlanner.BRIDGE_DEPTH_THRESHOLD) continue;
                // Prefer an x-axis crossing with usable land on both sides at +/-1.
                for (int dir = 0; dir < 2; dir++) {
                    int ax = dir == 0 ? 1 : 0, az = dir == 0 ? 0 : 1;
                    var left = probe.sample(x - ax, z - az);
                    var right = probe.sample(x + ax, z + az);
                    if (!left.loaded() || !right.loaded() || left.water() || right.water()) continue;
                    if (protectedCells.contains(BlockPos.asLong(x - ax, 0, z - az))
                            || protectedCells.contains(BlockPos.asLong(x + ax, 0, z + az))) continue;
                    if (Math.abs(left.surfaceY() - right.surfaceY()) > 1) continue;
                    // ensure the width rows on both banks are land/loaded too
                    boolean widthOk = true;
                    for (int off = -1; off <= 1 && widthOk; off++) {
                        int px = dir == 0 ? 0 : off, pz = dir == 0 ? off : 0;
                        var l = probe.sample(x - ax + px, z - az + pz);
                        var r = probe.sample(x + ax + px, z + az + pz);
                        if (!l.loaded() || !r.loaded() || l.water() || r.water()) widthOk = false;
                    }
                    if (!widthOk) continue;
                    bestDist = dist; bestX = x; bestZ = z; bestDir = dir; bestDepth = cell.waterDepth();
                }
            }
        }
        if (bestDir < 0) {
            throw new SettlementDataException("no suitable shallow water crossing (depth <=5, land banks both sides) found within "
                    + bounded + " blocks of " + searchX + "," + searchZ);
        }
        int ax = bestDir == 0 ? 1 : 0, az = bestDir == 0 ? 0 : 1;
        // 3x3 crossing footprint centered on water cell.
        int targetSurface = Math.max(probe.sample(bestX - ax, bestZ - az).surfaceY(),
                probe.sample(bestX + ax, bestZ + az).surfaceY());
        int roadBlockY = targetSurface + 1;
        Map<String, AdaptationOperation> ops = new LinkedHashMap<>();
        int fillColumns = 0;
        for (int along = -1; along <= 1; along++) {
            for (int off = -1; off <= 1; off++) {
                int wx = bestX + ax * along + (bestDir == 0 ? 0 : off);
                int wz = bestZ + az * along + (bestDir == 0 ? off : 0);
                var col = probe.sample(wx, wz);
                if (!col.loaded()) throw new SettlementDataException("fill width chunk unloaded at " + wx + "," + wz);
                if (col.water()) {
                    int groundTop = col.surfaceY() - col.waterDepth();
                    for (int y = groundTop + 1; y <= roadBlockY - 1; y++)
                        putSiteworkOp(ops, wx, y, wz, "minecraft:cobblestone");
                    fillColumns++;
                } else if (col.surfaceY() >= roadBlockY) {
                    for (int y = roadBlockY; y <= col.surfaceY(); y++) putSiteworkOp(ops, wx, y, wz, "minecraft:air");
                } else {
                    for (int y = col.surfaceY() + 1; y <= roadBlockY - 1; y++)
                        putSiteworkOp(ops, wx, y, wz, "minecraft:cobblestone");
                }
                putSiteworkOp(ops, wx, roadBlockY, wz, "minecraft:cobblestone");
            }
        }
        List<com.newfrontiers.territory.RoadTraversalValidator.Cell> traversal = new ArrayList<>();
        for (int along = -1; along <= 1; along++) {
            int wx = bestX + ax * along, wz = bestZ + az * along;
            traversal.add(new com.newfrontiers.territory.RoadTraversalValidator.Cell(wx, wz,
                    com.newfrontiers.territory.RoadTraversalValidator.BlockKind.FULL, roadBlockY - 1, 3, 3));
        }
        var trav = com.newfrontiers.territory.RoadTraversalValidator.validate(traversal);
        if (!trav.traversable()) throw new SettlementDataException("shallow fill road surface not traversable: " + trav.reason());
        ConstructionProject project = createSiteworkProject(settlement, ops,
                "Separate shallow road fill job crossing water at " + bestX + "," + bestZ + " depth=" + bestDepth
                        + " roadY=" + roadBlockY + " fillColumns=" + fillColumns + "; traversal=" + trav.reason());
        return new SiteworkJobResult(project.id(), "shallow_road_fill", project.adaptationOperations().size(),
                project.requiredMaterials().values().stream().mapToInt(Integer::intValue).sum(), 0,
                project.requiredMaterials(), project.message(), null, null);
    }

    public SiteworkJobResult planDeepRoadBridgeJob(UUID settlementId, int searchX, int searchZ, int radius, int maxSpan)
            throws SettlementDataException {
        SettlementRecord settlement = data.get(settlementId)
                .orElseThrow(() -> new SettlementDataException("unknown settlement: " + settlementId));
        if (data.centralWarehouse(settlementId).isEmpty()) throw new SettlementDataException("no central warehouse");
        ServerLevel level = server.getLevel(settlement.dimension());
        if (level == null) throw new SettlementDataException("settlement dimension is not loaded");
        int probeY = settlement.center().getY();
        com.newfrontiers.territory.ServerRoadTerrainProbe probe = new com.newfrontiers.territory.ServerRoadTerrainProbe(level, probeY);
        java.util.Set<Long> protectedCells = siteworkProtectedCells(settlement);
        int bounded = Math.max(4, Math.min(radius, 96));
        int spanCap = Math.max(1, Math.min(maxSpan, 8));
        int pickX = -1, pickZ = -1, pickDir = -1, start = 0, end = 0, bankY = 0, maxDepth = 0;
        int bestScore = Integer.MAX_VALUE;
        // Search bank-to-bank crossings over natural deep obstacles: deep water (>5) or dry ravines dropping >5 below banks.
        for (int dz = -bounded; dz <= bounded; dz++) {
            for (int dx = -bounded; dx <= bounded; dx++) {
                int leftX = searchX + dx, leftZ = searchZ + dz;
                var leftBank = probe.sample(leftX, leftZ);
                if (!leftBank.loaded() || leftBank.water() || protectedCells.contains(BlockPos.asLong(leftX, 0, leftZ))) continue;
                for (int dir = 0; dir < 2; dir++) {
                    int ax = dir == 0 ? 1 : 0, az = dir == 0 ? 0 : 1;
                    for (int span = 1; span <= spanCap; span++) {
                        int rightX = leftX + ax * (span + 1), rightZ = leftZ + az * (span + 1);
                        var rightBank = probe.sample(rightX, rightZ);
                        if (!rightBank.loaded() || rightBank.water()) continue;
                        if (Math.abs(leftBank.surfaceY() - rightBank.surfaceY()) > 1) continue;
                        if (protectedCells.contains(BlockPos.asLong(rightX, 0, rightZ))) continue;
                        int candidateBankY = Math.max(leftBank.surfaceY(), rightBank.surfaceY());
                        boolean deep = true;
                        int deepest = 0;
                        for (int k = 1; k <= span && deep; k++) {
                            var mid = probe.sample(leftX + ax * k, leftZ + az * k);
                            if (!mid.loaded()) { deep = false; break; }
                            int depth = mid.water() ? mid.waterDepth() : candidateBankY - mid.surfaceY();
                            if (depth <= com.newfrontiers.territory.RoadRoutePlanner.BRIDGE_DEPTH_THRESHOLD) { deep = false; break; }
                            deepest = Math.max(deepest, depth);
                        }
                        if (!deep) continue;
                        boolean widthOk = true;
                        for (int off = -1; off <= 1 && widthOk; off++) {
                            int px = dir == 0 ? 0 : off, pz = dir == 0 ? off : 0;
                            var l = probe.sample(leftX + px, leftZ + pz);
                            var r = probe.sample(rightX + px, rightZ + pz);
                            if (!l.loaded() || !r.loaded() || l.water() || r.water()
                                    || candidateBankY - l.surfaceY() > 1 || candidateBankY - r.surfaceY() > 1
                                    || l.surfaceY() > candidateBankY || r.surfaceY() > candidateBankY) widthOk = false;
                        }
                        if (!widthOk) continue;
                        // middle rows width columns need loaded; deck can span air/water/ravine
                        for (int k = 1; k <= span && widthOk; k++) {
                            for (int off = -1; off <= 1; off++) {
                                int px = dir == 0 ? 0 : off, pz = dir == 0 ? off : 0;
                                var m = probe.sample(leftX + ax * k + px, leftZ + az * k + pz);
                                if (!m.loaded()) { widthOk = false; break; }
                            }
                        }
                        if (!widthOk) continue;
                        int score = dx * dx + dz * dz + span * 10;
                        if (score < bestScore) {
                            bestScore = score; pickDir = dir; start = 0; end = span - 1;
                            pickX = leftX + ax; pickZ = leftZ + az;
                            bankY = candidateBankY; maxDepth = deepest;
                        }
                    }
                }
            }
        }
        if (pickDir < 0) {
            throw new SettlementDataException("no suitable narrow deep-water bridge crossing (depth >5, span <= " + spanCap
                    + ", stable equal banks) found within " + bounded + " blocks of " + searchX + "," + searchZ);
        }
        // Correct axis setup (0 = x-axis run, 1 = z-axis run)
        int dirX = pickDir == 0 ? 1 : 0;
        int dirZ = pickDir == 0 ? 0 : 1;
        int startX = pickX - dirX * start, startZ = pickZ - dirZ * start;
        int endX = pickX + dirX * end, endZ = pickZ + dirZ * end;
        int span = start + end + 1;
        int deckBlockY = bankY + 1;
        Map<String, AdaptationOperation> ops = new LinkedHashMap<>();
        int pierCount = 0;
        for (int idx = 0; idx < span; idx++) {
            int wx = startX + dirX * idx, wz = startZ + dirZ * idx;
            for (int off = -2; off <= 2; off++) {
                int px = pickDir == 0 ? 0 : off;
                int pz = pickDir == 0 ? off : 0;
                int bx = wx + px, bz = wz + pz;
                var col = probe.sample(bx, bz);
                if (!col.loaded()) throw new SettlementDataException("bridge deck chunk unloaded at " + bx + "," + bz);
                putSiteworkOp(ops, bx, deckBlockY, bz, "minecraft:stone_bricks");
                if (Math.abs(off) == 2) {
                    putSiteworkOp(ops, bx, deckBlockY + 1, bz, "minecraft:oak_fence");
                }
            }
            if (idx == 0 || idx == span - 1 || idx % 3 == 0) {
                var center = probe.sample(wx, wz);
                int groundTop = center.water() ? center.surfaceY() - center.waterDepth() : center.surfaceY();
                for (int y = groundTop + 1; y <= deckBlockY - 1; y++) {
                    putSiteworkOp(ops, wx, y, wz, "minecraft:stone_bricks");
                }
                pierCount++;
            }
        }
        // Approaches: one bank road cell each side + abutment/support fill under road
        for (int side = -1; side <= 1; side += 2) {
            int wx = side < 0 ? startX - dirX : endX + dirX;
            int wz = side < 0 ? startZ - dirZ : endZ + dirZ;
            for (int off = -2; off <= 2; off++) {
                int px = pickDir == 0 ? 0 : off;
                int pz = pickDir == 0 ? off : 0;
                int bx = wx + px, bz = wz + pz;
                var col = probe.sample(bx, bz);
                if (!col.loaded()) throw new SettlementDataException("bridge approach chunk unloaded at " + bx + "," + bz);
                for (int y = col.surfaceY() + 1; y <= deckBlockY - 1; y++) {
                    putSiteworkOp(ops, bx, y, bz, "minecraft:cobblestone");
                }
                putSiteworkOp(ops, bx, deckBlockY, bz, side < 0 ? "minecraft:stone_bricks" : "minecraft:stone_bricks");
            }
        }
        List<com.newfrontiers.territory.RoadTraversalValidator.Cell> traversal = new ArrayList<>();
        // approach - span - approach, walkway width 3 between fences
        for (int idx = -1; idx <= span; idx++) {
            int wx = idx < 0 ? startX - dirX : idx >= span ? endX + dirX : startX + dirX * idx;
            int wz = idx < 0 ? startZ - dirZ : idx >= span ? endZ + dirZ : startZ + dirZ * idx;
            traversal.add(new com.newfrontiers.territory.RoadTraversalValidator.Cell(wx, wz,
                    com.newfrontiers.territory.RoadTraversalValidator.BlockKind.FULL, deckBlockY - 1, 3, 3));
        }
        var trav = com.newfrontiers.territory.RoadTraversalValidator.validate(traversal);
        if (!trav.traversable()) throw new SettlementDataException("bridge deck traversal validation failed: " + trav.reason());
        ConstructionProject project = createSiteworkProject(settlement, ops,
                "Deep natural road bridge job span=" + span + " cells from " + startX + "," + startZ
                        + " to " + endX + "," + endZ + " deckBlockY=" + deckBlockY + " bankY=" + bankY
                        + " maxWaterDepth=" + maxDepth + " piers=" + pierCount
                        + "; traversal=" + trav.reason());
        return new SiteworkJobResult(project.id(), "deep_road_bridge", project.adaptationOperations().size(),
                project.requiredMaterials().values().stream().mapToInt(Integer::intValue).sum(), 0,
                project.requiredMaterials(), project.message(), null, null);
    }

    public record PerimeterOpeningImport(int importedNaturalOpenings, int physicalModulesInBlueprint,
            int naturalOpeningsInBlueprint, int totalInBlueprint) {}

    /**
     * Plans one physically constructed perimeter module at an exact recovered blueprint origin and
     * persists its planned segment under the resulting project id so completion keeps the imported
     * family/layout metadata.
     */
    public ConstructionProject planPerimeterModule(UUID settlementId, ResourceLocation definitionId,
            BlockPos origin, int rotation) throws SettlementDataException {
        BuildingDefinition definition = registry().get(definitionId)
                .orElseThrow(() -> new SettlementDataException("unknown perimeter definition: " + definitionId));
        if (!definition.isPerimeter()) {
            throw new SettlementDataException("definition is not a perimeter module: " + definitionId);
        }
        ConstructionProject project = planAtRotated(settlementId, definitionId, origin, null, rotation);
        String path = definitionId.getPath();
        String family = path.contains("stone") ? "stone" : "earthwork";
        String layout = definition.perimeterLayout();
        if (layout == null || layout.isBlank()) {
            String prefix = "infra_perimeter_" + family + "_";
            layout = path.startsWith(prefix) ? path.substring(prefix.length()) : path;
        }
        SettlementRecord settlement = data.get(settlementId)
                .orElseThrow(() -> new SettlementDataException("unknown settlement: " + settlementId));
        long tick = com.newfrontiers.core.simulation.SimulationClock.ticksThisSession();
        data.putPerimeterSegment(new PerimeterSegment(project.id(), settlementId, definitionId,
                settlement.dimension(), project.origin(), project.rotation(), family, layout,
                PerimeterSegment.Status.PLANNED, project.message(), tick));
        return project;
    }

    /** Imports the approved natural-opening records from the recovered blueprint perimeter. */
    public PerimeterOpeningImport importPerimeterOpenings(UUID settlementId, String blueprintPath)
            throws SettlementDataException {
        SettlementRecord settlement = data.get(settlementId)
                .orElseThrow(() -> new SettlementDataException("unknown settlement: " + settlementId));
        if (!data.perimeterSegmentsForSettlement(settlementId).isEmpty()) {
            throw new SettlementDataException("settlement already has perimeter segments; import refuses duplicates");
        }
        JsonObject root = readBlueprintJson(blueprintPath);
        JsonObject perimeterRoot = root.getAsJsonObject("perimeter");
        JsonArray perimeter = perimeterRoot == null ? null : perimeterRoot.getAsJsonArray("segments");
        if (perimeter == null) {
            throw new SettlementDataException("blueprint has no perimeter.segments array: " + blueprintPath);
        }
        int imported = 0, physical = 0, natural = 0;
        long tick = com.newfrontiers.core.simulation.SimulationClock.ticksThisSession();
        for (var element : perimeter) {
            JsonObject entry = element.getAsJsonObject();
            String status = stringField(entry, "finalStatus", stringField(entry, "status", ""));
            String definitionText = stringField(entry, "definitionId", "");
            ResourceLocation definitionId = ResourceLocation.tryParse(definitionText);
            if (definitionId == null) {
                throw new SettlementDataException("invalid perimeter definitionId: " + definitionText);
            }
            BuildingDefinition definition = registry().get(definitionId)
                    .orElseThrow(() -> new SettlementDataException("unknown perimeter definition: " + definitionId));
            if (!definition.isPerimeter()) {
                throw new SettlementDataException("definition is not a perimeter module: " + definitionId);
            }
            BlockPos origin = positionField(entry, "origin");
            int rotation = intField(entry, "rotation", 0);
            String family = stringField(entry, "family", definitionId.getPath().contains("stone") ? "stone" : "earthwork");
            String layout = stringField(entry, "layout", definition.perimeterLayout());
            if (status.equals("COMPLETED")) {
                physical++;
            } else if (status.equals("NATURAL_OPENING")) {
                natural++;
                UUID id = UUID.nameUUIDFromBytes(("perimeter-opening:" + settlementId + ":"
                        + origin.asLong() + ":" + definitionId).getBytes(StandardCharsets.UTF_8));
                String message = stringField(entry, "message", "APPROVED_NATURAL_OPENING recovered blueprint");
                data.putPerimeterSegment(new PerimeterSegment(id, settlementId, definitionId, settlement.dimension(),
                        origin, rotation, family, layout, PerimeterSegment.Status.NATURAL_OPENING, message, tick));
                imported++;
            } else {
                throw new SettlementDataException("unsupported perimeter blueprint status: " + status);
            }
        }
        return new PerimeterOpeningImport(imported, physical, natural, perimeter.size());
    }

    /**
     * Plans one physical full-footprint preparation sitework project from a recovered mission
     * blueprint: whole-envelope terrain smoothing plus pre-built pads/entrance aprons for every
     * listed building. The blueprint building footprints and perimeter modules are preserved
     * untouched by smoothing. Must run after territory vegetation preparation and before any
     * settlement building is physically constructed.
     */
    public SiteworkJobResult planFullFootprintPreparation(UUID settlementId, String blueprintPath, int maxAdjust)
            throws SettlementDataException {
        SettlementRecord settlement = data.get(settlementId)
                .orElseThrow(() -> new SettlementDataException("unknown settlement: " + settlementId));
        com.newfrontiers.settlement.TerritoryPlan territory = data.territoryPlan(settlementId)
                .orElseThrow(() -> new SettlementDataException("no territory plan; run feasibility/site plan first"));
        if (territory.approvedWarehouseOrigin() == null) {
            throw new SettlementDataException("territory has no approved warehouse plan");
        }
        if (!territory.preparationComplete()) {
            throw new SettlementDataException("territory vegetation preparation is incomplete; finish it before footprint preparation");
        }
        ServerLevel level = server.getLevel(settlement.dimension());
        if (level == null) throw new SettlementDataException("settlement dimension is not loaded");
        JsonObject root = readBlueprintJson(blueprintPath);
        JsonArray buildingsJson = root.getAsJsonArray("buildings");
        if (buildingsJson == null || buildingsJson.isEmpty()) {
            throw new SettlementDataException("blueprint has no buildings array: " + blueprintPath);
        }
        int gridMinX = territory.minX(), gridMaxX = territory.maxX();
        int gridMinZ = territory.minZ(), gridMaxZ = territory.maxZ();
        java.util.Set<Long> excluded = new java.util.HashSet<>();
        List<Object[]> pads = new ArrayList<>();
        for (var element : buildingsJson) {
            JsonObject entry = element.getAsJsonObject();
            ResourceLocation buildingId = ResourceLocation.tryParse(stringField(entry, "buildingId", ""));
            if (buildingId == null) throw new SettlementDataException("invalid blueprint buildingId");
            BuildingDefinition definition = registry().get(buildingId)
                    .orElseThrow(() -> new SettlementDataException("unknown blueprint building: " + buildingId));
            if (definition.isPerimeter() || definition.category() == BuildingCategory.INFRASTRUCTURE) {
                throw new SettlementDataException("blueprint prep expects settlement buildings, got: " + buildingId);
            }
            BlockPos origin = positionField(entry, "origin");
            int rotation = BlueprintRotation.normalize(intField(entry, "rotation", 0));
            Vec3i rotated = TerrainAdaptation.rotatedSize(definition.structure().size(), rotation);
            int padMinX = origin.getX() - 2, padMaxX = origin.getX() + rotated.getX() + 1;
            int padMinZ = origin.getZ() - 2, padMaxZ = origin.getZ() + rotated.getZ() + 1;
            gridMinX = Math.min(gridMinX, padMinX); gridMaxX = Math.max(gridMaxX, padMaxX);
            gridMinZ = Math.min(gridMinZ, padMinZ); gridMaxZ = Math.max(gridMaxZ, padMaxZ);
            for (int x = padMinX; x <= padMaxX; x++) {
                for (int z = padMinZ; z <= padMaxZ; z++) {
                    excluded.add(BlockPos.asLong(x, 0, z));
                }
            }
            pads.add(new Object[] {buildingId, definition, origin, rotation, rotated});
        }
        // Validate blueprint pads do not overlap each other.
        for (int i = 0; i < pads.size(); i++) {
            Object[] a = pads.get(i);
            BlockPos ao = (BlockPos) a[2]; Vec3i as = (Vec3i) a[4];
            for (int j = i + 1; j < pads.size(); j++) {
                Object[] b = pads.get(j);
                BlockPos bo = (BlockPos) b[2]; Vec3i bs = (Vec3i) b[4];
                if (ao.getX() < bo.getX() + bs.getX() && bo.getX() < ao.getX() + as.getX()
                        && ao.getZ() < bo.getZ() + bs.getZ() && bo.getZ() < ao.getZ() + as.getZ()) {
                    throw new SettlementDataException("blueprint building footprints overlap: " + a[0] + " and " + b[0]);
                }
            }
        }
        JsonObject perimeterRoot = root.getAsJsonObject("perimeter");
        JsonArray perimeterJson = perimeterRoot == null ? null : perimeterRoot.getAsJsonArray("segments");
        int perimeterEntries = 0;
        if (perimeterJson != null) {
            for (var element : perimeterJson) {
                JsonObject entry = element.getAsJsonObject();
                ResourceLocation definitionId = ResourceLocation.tryParse(stringField(entry, "definitionId", ""));
                if (definitionId == null) continue;
                BuildingDefinition definition = registry().get(definitionId).orElse(null);
                if (definition == null || !definition.isPerimeter()) continue;
                BlockPos origin = positionField(entry, "origin");
                int rotation = BlueprintRotation.normalize(intField(entry, "rotation", 0));
                Vec3i rotSize = TerrainAdaptation.rotatedSize(definition.structure().size(), rotation);
                int pMinX = origin.getX() - 2, pMaxX = origin.getX() + rotSize.getX() + 1;
                int pMinZ = origin.getZ() - 2, pMaxZ = origin.getZ() + rotSize.getZ() + 1;
                gridMinX = Math.min(gridMinX, pMinX); gridMaxX = Math.max(gridMaxX, pMaxX);
                gridMinZ = Math.min(gridMinZ, pMinZ); gridMaxZ = Math.max(gridMaxZ, pMaxZ);
                for (int x = pMinX; x <= pMaxX; x++) {
                    for (int z = pMinZ; z <= pMaxZ; z++) {
                        excluded.add(BlockPos.asLong(x, 0, z));
                    }
                }
                perimeterEntries++;
            }
        }
        JsonObject roadPlan = root.has("roadPlan") && root.get("roadPlan").isJsonObject()
                ? root.getAsJsonObject("roadPlan") : null;
        List<int[]> roadCorridors = new ArrayList<>();
        if (roadPlan != null && roadPlan.has("reservedStreetCorridors")
                && roadPlan.get("reservedStreetCorridors").isJsonArray()) {
            for (var element : roadPlan.getAsJsonArray("reservedStreetCorridors")) {
                JsonObject corridor = element.getAsJsonObject();
                if (!corridor.has("bounds") || !corridor.get("bounds").isJsonArray()) continue;
                JsonArray bounds = corridor.getAsJsonArray("bounds");
                if (bounds.size() != 4) continue;
                int x0 = Math.min(bounds.get(0).getAsInt(), bounds.get(1).getAsInt());
                int x1 = Math.max(bounds.get(0).getAsInt(), bounds.get(1).getAsInt());
                int z0 = Math.min(bounds.get(2).getAsInt(), bounds.get(3).getAsInt());
                int z1 = Math.max(bounds.get(2).getAsInt(), bounds.get(3).getAsInt());
                roadCorridors.add(new int[] {x0 - 2, x1 + 2, z0 - 2, z1 + 2});
                gridMinX = Math.min(gridMinX, x0 - 2); gridMaxX = Math.max(gridMaxX, x1 + 2);
                gridMinZ = Math.min(gridMinZ, z0 - 2); gridMaxZ = Math.max(gridMaxZ, z1 + 2);
            }
        }
        // Safety bound for the full footprint grid.
        gridMinX = Math.max(gridMinX, territory.center().getX() - 128);
        gridMaxX = Math.min(gridMaxX, territory.center().getX() + 128);
        gridMinZ = Math.max(gridMinZ, territory.center().getZ() - 128);
        gridMaxZ = Math.min(gridMaxZ, territory.center().getZ() + 128);
        int width = gridMaxX - gridMinX + 1;
        int depth = gridMaxZ - gridMinZ + 1;
        if ((long) width * depth > 40000L) {
            throw new SettlementDataException("full footprint grid exceeds bounded 40000-cell limit: "
                    + width + "x" + depth);
        }
        boolean[] footprintMask = new boolean[width * depth];
        boolean[] territoryMask = new boolean[width * depth];
        boolean[] protectedMask = new boolean[width * depth];
        for (int iz = 0; iz < depth; iz++) {
            int z = gridMinZ + iz;
            for (int ix = 0; ix < width; ix++) {
                int x = gridMinX + ix;
                int idx = iz * width + ix;
                boolean inTerritory = territory.inside(x, z);
                territoryMask[idx] = inTerritory;
                boolean inExtra = false;
                for (Object[] pad : pads) {
                    BlockPos po = (BlockPos) pad[2]; Vec3i ps = (Vec3i) pad[4];
                    if (x >= po.getX() - 2 && x <= po.getX() + ps.getX() + 1
                            && z >= po.getZ() - 2 && z <= po.getZ() + ps.getZ() + 1) { inExtra = true; break; }
                }
                if (!inExtra) {
                    for (int[] rect : roadCorridors) {
                        if (x >= rect[0] && x <= rect[1] && z >= rect[2] && z <= rect[3]) { inExtra = true; break; }
                    }
                }
                if (!inExtra && perimeterJson != null) {
                    for (var element : perimeterJson) {
                        JsonObject entry = element.getAsJsonObject();
                        ResourceLocation definitionId = ResourceLocation.tryParse(stringField(entry, "definitionId", ""));
                        if (definitionId == null) continue;
                        BuildingDefinition definition = registry().get(definitionId).orElse(null);
                        if (definition == null || !definition.isPerimeter()) continue;
                        BlockPos po = positionField(entry, "origin");
                        int rot = BlueprintRotation.normalize(intField(entry, "rotation", 0));
                        Vec3i ps = TerrainAdaptation.rotatedSize(definition.structure().size(), rot);
                        if (x >= po.getX() - 2 && x <= po.getX() + ps.getX() + 1
                                && z >= po.getZ() - 2 && z <= po.getZ() + ps.getZ() + 1) { inExtra = true; break; }
                    }
                }
                footprintMask[idx] = inTerritory || inExtra;
                protectedMask[idx] = excluded.contains(BlockPos.asLong(x, 0, z));
            }
        }
        com.newfrontiers.territory.TerrainSmoothingPlanner.Cell[] cells =
                new com.newfrontiers.territory.TerrainSmoothingPlanner.Cell[width * depth];
        com.newfrontiers.territory.ServerFeasibilityWorld siteWorld =
                new com.newfrontiers.territory.ServerFeasibilityWorld(level);
        for (int iz = 0; iz < depth; iz++) {
            int z = gridMinZ + iz;
            for (int ix = 0; ix < width; ix++) {
                int x = gridMinX + ix;
                int idx = iz * width + ix;
                if (!footprintMask[idx]) {
                    cells[idx] = new com.newfrontiers.territory.TerrainSmoothingPlanner.Cell(x, z,
                            territory.center().getY(), com.newfrontiers.territory.TerrainSmoothingPlanner.SurfaceClass.PROTECTED);
                    continue;
                }
                if (protectedMask[idx]) {
                    cells[idx] = new com.newfrontiers.territory.TerrainSmoothingPlanner.Cell(x, z,
                            territory.center().getY(), com.newfrontiers.territory.TerrainSmoothingPlanner.SurfaceClass.PROTECTED);
                    continue;
                }
                int probeY = territory.center().getY();
                if (siteWorld.kindAt(new BlockPos(x, probeY, z)) == BlockKind.UNLOADED) {
                    cells[idx] = new com.newfrontiers.territory.TerrainSmoothingPlanner.Cell(x, z, probeY,
                            com.newfrontiers.territory.TerrainSmoothingPlanner.SurfaceClass.UNLOADED);
                    continue;
                }
                int ground = siteWorld.groundY(x, z, probeY - 96, probeY + 96);
                if (ground == Integer.MIN_VALUE) {
                    cells[idx] = new com.newfrontiers.territory.TerrainSmoothingPlanner.Cell(x, z, probeY,
                            com.newfrontiers.territory.TerrainSmoothingPlanner.SurfaceClass.UNLOADED);
                    continue;
                }
                BlockKind groundKind = siteWorld.kindAt(new BlockPos(x, ground, z));
                if (groundKind == BlockKind.FLUID) {
                    cells[idx] = new com.newfrontiers.territory.TerrainSmoothingPlanner.Cell(x, z, ground,
                            com.newfrontiers.territory.TerrainSmoothingPlanner.SurfaceClass.WATER);
                    continue;
                }
                int slope = 0;
                for (int[] d : new int[][] {{4, 0}, {-4, 0}, {0, 4}, {0, -4}}) {
                    int ng = siteWorld.groundY(x + d[0], z + d[1], probeY - 96, probeY + 96);
                    if (ng != Integer.MIN_VALUE) slope = Math.max(slope, Math.abs(ng - ground));
                }
                com.newfrontiers.territory.TerrainSmoothingPlanner.SurfaceClass surface = slope > 2
                        ? com.newfrontiers.territory.TerrainSmoothingPlanner.SurfaceClass.STEEP
                        : com.newfrontiers.territory.TerrainSmoothingPlanner.SurfaceClass.BUILDABLE;
                cells[idx] = new com.newfrontiers.territory.TerrainSmoothingPlanner.Cell(x, z, ground, surface);
            }
        }
        com.newfrontiers.territory.TerrainSmoothingPlanner.Plan smoothing =
                com.newfrontiers.territory.TerrainSmoothingPlanner.plan(width, depth, footprintMask, cells,
                        Math.max(0, Math.min(maxAdjust, 8)));
        if (!smoothing.feasible()) {
            throw new SettlementDataException("full-footprint smoothing planning failed: " + smoothing.reason());
        }
        if (smoothing.deferredUnloadedCells() > 0) {
            throw new SettlementDataException("full-footprint planning found " + smoothing.deferredUnloadedCells()
                    + " unloaded columns; load the full footprint without force-loading and retry");
        }
        Map<String, AdaptationOperation> ops = new LinkedHashMap<>();
        java.util.Set<String> retainCells = new java.util.HashSet<>();
        for (var op : smoothing.operations()) {
            if (op.type() == com.newfrontiers.territory.TerrainSmoothingPlanner.OpType.RETAIN) {
                retainCells.add(op.x() + "|" + op.z());
            }
        }
        int smoothingOps = 0;
        for (var op : smoothing.operations()) {
            if (op.type() == com.newfrontiers.territory.TerrainSmoothingPlanner.OpType.RETAIN) continue;
            int before = ops.size();
            if (op.type() == com.newfrontiers.territory.TerrainSmoothingPlanner.OpType.CUT) {
                for (int y = op.targetY() + 1; y <= op.naturalY(); y++) {
                    putSiteworkOp(ops, op.x(), y, op.z(), "minecraft:air");
                }
            } else if (op.type() == com.newfrontiers.territory.TerrainSmoothingPlanner.OpType.FILL) {
                boolean retain = retainCells.contains(op.x() + "|" + op.z());
                for (int y = op.naturalY() + 1; y <= op.targetY(); y++) {
                    String block = y == op.targetY() ? (retain ? "minecraft:stone_bricks" : "minecraft:grass_block")
                            : "minecraft:dirt";
                    putSiteworkOp(ops, op.x(), y, op.z(), block);
                }
            }
            smoothingOps += ops.size() - before;
        }
        // Clear remaining natural obstructions inside the expanded blueprint mask outside the territory polygon.
        int extraClears = 0;
        for (int iz = 0; iz < depth; iz++) {
            int z = gridMinZ + iz;
            for (int ix = 0; ix < width; ix++) {
                int idx = iz * width + ix;
                if (!footprintMask[idx] || territoryMask[idx]) continue;
                int x = gridMinX + ix;
                int probeY = territory.center().getY();
                if (!level.isLoaded(new BlockPos(x, probeY, z))) {
                    throw new SettlementDataException("expanded blueprint footprint chunk unloaded at " + x + "," + z
                            + "; no force-loading performed");
                }
                for (int y = probeY - 64; y <= Math.min(level.getMaxBuildHeight() - 1, probeY + 60); y++) {
                    BlockPos clearPos = new BlockPos(x, y, z);
                    BlockState state = level.getBlockState(clearPos);
                    if (state.isAir() || state.liquid() || !state.getFluidState().isEmpty()
                            || siteWorld.kindAt(clearPos) == BlockKind.FLUID) continue;
                    if (ServerConstructionWorld.isClearableVegetation(state)
                            || state.is(net.minecraft.tags.BlockTags.LOGS)
                            || state.is(net.minecraft.tags.BlockTags.LEAVES)) {
                        AdaptationOperation prev = ops.get(siteworkKey(x, y, z));
                        if (prev == null) {
                            putSiteworkOp(ops, x, y, z, "minecraft:air");
                            extraClears++;
                        }
                    }
                }
            }
        }
        SiteWorld padWorld = new ServerSiteWorld(level, world, settlement.dimension(),
                occupiedPositions(settlement.dimension()));
        int padFills = 0, padClears = 0, padMaterials = 0;
        for (Object[] pad : pads) {
            BuildingDefinition definition = (BuildingDefinition) pad[1];
            BlockPos origin = (BlockPos) pad[2];
            int rotation = (int) pad[3];
            Vec3i rotated = (Vec3i) pad[4];
            TerrainAdaptation.Plan planned = TerrainAdaptation.plan(origin, rotated, rotation, definition,
                    padWorld, TerrainAdaptation.MAX_FOUNDATION_DEPTH, false);
            if (!planned.valid()) {
                throw new SettlementDataException("blueprint pad preparation failed for " + pad[0] + " at "
                        + origin.toShortString() + ": " + planned.rejectionReason());
            }
            for (AdaptationOperation op : planned.operations()) {
                int wx = origin.getX() + op.x();
                int wy = origin.getY() + op.y();
                int wz = origin.getZ() + op.z();
                putSiteworkOp(ops, wx, wy, wz, op.blockState());
                if (op.isClear()) padClears++; else padFills++;
            }
            padMaterials += planned.materials().values().stream().mapToInt(Integer::intValue).sum();
        }
        if (ops.isEmpty()) {
            throw new SettlementDataException("blueprint footprint preparation produced no physical operations");
        }
        if (ops.size() > 19000) {
            throw new SettlementDataException("blueprint footprint preparation exceeds bounded 19000-op limit: " + ops.size());
        }
        String message = "Full-footprint preparation blueprint=" + Path.of(blueprintPath).getFileName()
                + " buildings=" + pads.size() + " perimeterModules=" + perimeterEntries
                + " expandedGrid=" + width + "x" + depth
                + " smoothingAdjustedCells=" + smoothing.adjustedCells()
                + " smoothingOps=" + smoothingOps
                + " smoothingCut=" + smoothing.cutBlocks() + " smoothingFill=" + smoothing.fillBlocks()
                + " preservedWater=" + smoothing.preservedWaterCells()
                + " preservedSteep=" + smoothing.preservedSteepCells()
                + " preservedProtected=" + smoothing.preservedProtectedCells()
                + " extraClears=" + extraClears
                + " padFills=" + padFills + " padClears=" + padClears + " padMaterialUnits=" + padMaterials;
        ConstructionProject project = createSiteworkProject(settlement, ops, message);
        return new SiteworkJobResult(project.id(), "full_footprint_preparation", project.adaptationOperations().size(),
                project.requiredMaterials().values().stream().mapToInt(Integer::intValue).sum(), 0,
                project.requiredMaterials(), project.message(), new TerrainSmoothingSummary(
                smoothing.adjustedCells(), smoothing.cutBlocks(), smoothing.fillBlocks(),
                smoothing.deferredUnloadedCells(), smoothing.preservedWaterCells(), smoothing.preservedSteepCells(),
                smoothing.preservedProtectedCells(), smoothing.estimatedCost()), null);
    }

    /**
     * Plans one persisted, material-consuming sitework project from an already validated settlement
     * blueprint sitework operation list. Preparation is explicit and never invoked by planner/preview
     * commands. The marker prefix supports idempotent reconciliation after a crash/restart.
     */
    public SiteworkJobResult planCityBlueprintSiteworkJob(UUID settlementId, String marker,
            List<AdaptationOperation> worldOperations) throws SettlementDataException {
        return planCityBlueprintSiteworkJob(settlementId, marker, worldOperations, 48_000);
    }

    public SiteworkJobResult planCityBlueprintSiteworkJob(UUID settlementId, String marker,
            List<AdaptationOperation> worldOperations, int maxOperations) throws SettlementDataException {
        SettlementRecord settlement = data.get(settlementId)
                .orElseThrow(() -> new SettlementDataException("unknown settlement: " + settlementId));
        if (worldOperations == null || worldOperations.isEmpty()) {
            throw new SettlementDataException("blueprint sitework has no operations");
        }
        int bound = Math.max(1_000, Math.min(maxOperations, 200_000));
        if (worldOperations.size() > bound) {
            throw new SettlementDataException("blueprint sitework exceeds configured bounded operation budget "
                    + bound + ": " + worldOperations.size() + "; split or lower scope before explicit preparation");
        }
        Map<String, AdaptationOperation> ops = new LinkedHashMap<>();
        for (AdaptationOperation op : worldOperations) {
            if (op == null) continue;
            ops.put(siteworkKey(op.x(), op.y(), op.z()), op);
        }
        String safeMarker = marker == null ? "" : marker.trim();
        String message = (safeMarker.isBlank() ? "" : safeMarker + " ") + "cityplan full-footprint preparation";
        ConstructionProject project = createSiteworkProject(settlement, ops, message);
        return new SiteworkJobResult(project.id(), "cityplan_full_footprint_preparation",
                project.adaptationOperations().size(),
                project.requiredMaterials().values().stream().mapToInt(Integer::intValue).sum(), 0,
                project.requiredMaterials(), project.message(),
                new TerrainSmoothingSummary(0, 0, 0, 0, 0, 0, 0, 0), null);
    }

    /** Builds a persisted physical 5-wide road along an explicit axis-aligned reserved corridor. */
    public SiteworkJobResult planExplicitRoadCorridorJob(UUID settlementId, int startX, int startZ,
            int endX, int endZ) throws SettlementDataException {
        SettlementRecord settlement = data.get(settlementId)
                .orElseThrow(() -> new SettlementDataException("unknown settlement: " + settlementId));
        if (data.centralWarehouse(settlementId).isEmpty()) {
            throw new SettlementDataException("settlement has no central warehouse record; road corridor requires supply");
        }
        if (startX != endX && startZ != endZ) {
            throw new SettlementDataException("explicit corridor must be axis-aligned horizontal or vertical");
        }
        if (startX == endX && startZ == endZ) {
            throw new SettlementDataException("explicit corridor needs distinct endpoints");
        }
        ServerLevel level = server.getLevel(settlement.dimension());
        if (level == null) throw new SettlementDataException("settlement dimension is not loaded");
        int dxStep = Integer.signum(endX - startX);
        int dzStep = Integer.signum(endZ - startZ);
        int length = Math.abs(endX - startX) + Math.abs(endZ - startZ) + 1;
        if (length > 256) throw new SettlementDataException("explicit corridor length exceeds bounded 256 cells");
        com.newfrontiers.territory.ServerRoadTerrainProbe probe =
                new com.newfrontiers.territory.ServerRoadTerrainProbe(level, settlement.center().getY());
        int[] terrainY = new int[length];
        for (int i = 0; i < length; i++) {
            int x = startX + dxStep * i, z = startZ + dzStep * i;
            var cell = probe.sample(x, z);
            if (!cell.loaded()) {
                throw new SettlementDataException("corridor cell chunk unloaded at " + x + "," + z + "; no force-loading");
            }
            terrainY[i] = cell.surfaceY();
        }
        int minH = Integer.MAX_VALUE, maxH = Integer.MIN_VALUE;
        for (int h : terrainY) { minH = Math.min(minH, h); maxH = Math.max(maxH, h); }
        minH -= length; maxH += length;
        int range = maxH - minH + 1;
        final int INF = 1_000_000_000;
        int[] prevCost = new int[range];
        java.util.Arrays.fill(prevCost, INF);
        int startH = terrainY[0], endH = terrainY[length - 1];
        if (startH < minH || startH > maxH || endH < minH || endH > maxH) {
            throw new SettlementDataException("corridor terrain heights out of plotted range");
        }
        prevCost[startH - minH] = 0;
        byte[][] parent = new byte[length][range];
        for (int i = 1; i < length; i++) {
            int[] cur = new int[range];
            java.util.Arrays.fill(cur, INF);
            for (int h = minH; h <= maxH; h++) {
                int best = prevCost[h - minH];
                byte choice = 0;
                if (h - 1 >= minH && prevCost[h - 1 - minH] < best) {
                    best = prevCost[h - 1 - minH]; choice = -1;
                }
                if (h + 1 <= maxH && prevCost[h + 1 - minH] < best) {
                    best = prevCost[h + 1 - minH]; choice = 1;
                }
                if (best < INF) {
                    cur[h - minH] = best + Math.abs(h - terrainY[i]);
                    parent[i][h - minH] = choice;
                }
            }
            prevCost = cur;
        }
        if (prevCost[endH - minH] >= INF) {
            throw new SettlementDataException("could not fit a <=45-degree road height profile through corridor");
        }
        int[] heights = new int[length];
        int curH = endH;
        for (int i = length - 1; i >= 0; i--) {
            heights[i] = curH;
            if (i > 0) {
                byte ch = parent[i][curH - minH];
                curH = curH + (ch == -1 ? -1 : ch == 1 ? 1 : 0);
            }
        }
        Map<String, AdaptationOperation> ops = new LinkedHashMap<>();
        List<com.newfrontiers.territory.RoadTraversalValidator.Cell> traversal = new ArrayList<>();
        int perpX = dxStep != 0 ? 0 : 1;
        int perpZ = dxStep != 0 ? 1 : 0;
        int rampCells = 0;
        for (int i = 0; i < length; i++) {
            int cx = startX + dxStep * i, cz = startZ + dzStep * i;
            int h = heights[i];
            boolean stairCell = (i > 0 && heights[i - 1] != h) || (i + 1 < length && heights[i + 1] != h);
            if (stairCell) rampCells++;
            int nx = i + 1 < length ? startX + dxStep * (i + 1) : cx + dxStep;
            int nz = i + 1 < length ? startZ + dzStep * (i + 1) : cz + dzStep;
            int pdx = i > 0 ? cx - (startX + dxStep * (i - 1)) : nx - cx;
            int pdz = i > 0 ? cz - (startZ + dzStep * (i - 1)) : nz - cz;
            String face = facingFor(pdx, pdz);
            String surfaceState = stairCell
                    ? "minecraft:oak_stairs[facing=" + face + ",half=bottom,shape=straight,waterlogged=false]"
                    : "minecraft:oak_planks";
            int roadBlockY = h + 1;
            for (int off = -2; off <= 2; off++) {
                int wx = cx + perpX * off, wz = cz + perpZ * off;
                var col = probe.sample(wx, wz);
                if (!col.loaded()) {
                    throw new SettlementDataException("corridor width cell unloaded at " + wx + "," + wz + "; no force-loading");
                }
                if (col.water() && col.waterDepth()
                        > com.newfrontiers.territory.RoadRoutePlanner.BRIDGE_DEPTH_THRESHOLD) {
                    throw new SettlementDataException("corridor crosses deep water at " + wx + "," + wz
                            + "; use a deep bridge job instead");
                }
                if (col.water()) {
                    int groundTop = col.surfaceY() - col.waterDepth();
                    for (int y = groundTop + 1; y <= roadBlockY - 1; y++) {
                        putSiteworkOp(ops, wx, y, wz, "minecraft:cobblestone");
                    }
                    putSiteworkOp(ops, wx, roadBlockY, wz, surfaceState);
                } else if (col.surfaceY() > roadBlockY) {
                    for (int y = roadBlockY; y <= col.surfaceY(); y++) {
                        putSiteworkOp(ops, wx, y, wz, "minecraft:air");
                    }
                    putSiteworkOp(ops, wx, roadBlockY, wz, surfaceState);
                } else {
                    for (int y = col.surfaceY() + 1; y <= roadBlockY - 1; y++) {
                        putSiteworkOp(ops, wx, y, wz, "minecraft:cobblestone");
                    }
                    putSiteworkOp(ops, wx, roadBlockY, wz, surfaceState);
                }
            }
            traversal.add(new com.newfrontiers.territory.RoadTraversalValidator.Cell(cx, cz,
                    stairCell ? com.newfrontiers.territory.RoadTraversalValidator.BlockKind.STAIR
                            : com.newfrontiers.territory.RoadTraversalValidator.BlockKind.FULL,
                    h, 3, 3));
        }
        var trav = com.newfrontiers.territory.RoadTraversalValidator.validate(traversal);
        if (!trav.traversable()) {
            throw new SettlementDataException("explicit corridor not traversable: " + trav.reason());
        }
        if (ops.size() > 19000) {
            throw new SettlementDataException("explicit corridor exceeds bounded 19000-op limit");
        }
        ConstructionProject project = createSiteworkProject(settlement, ops,
                "Explicit reserved road corridor (" + startX + "," + startZ + ")->(" + endX + "," + endZ
                        + ") length=" + length + " width=5 ramps=" + rampCells
                        + " maxGrade=100%/45deg; traversal=" + trav.reason());
        return new SiteworkJobResult(project.id(), "explicit_road_corridor",
                project.adaptationOperations().size(),
                project.requiredMaterials().values().stream().mapToInt(Integer::intValue).sum(), 0,
                project.requiredMaterials(), project.message(),
                new TerrainSmoothingSummary(0, 0, 0, 0, 0, 0, 0, 0), null);
    }

    private static JsonObject readBlueprintJson(String blueprintPath) throws SettlementDataException {
        try {
            Path path = Path.of(blueprintPath);
            return JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception e) {
            throw new SettlementDataException("could not read blueprint " + blueprintPath + ": " + e.getMessage());
        }
    }

    private static String stringField(JsonObject object, String key, String fallback) {
        return object != null && object.has(key) && !object.get(key).isJsonNull()
                ? object.get(key).getAsString() : fallback;
    }

    private static int intField(JsonObject object, String key, int fallback) {
        return object != null && object.has(key) && !object.get(key).isJsonNull()
                ? object.get(key).getAsInt() : fallback;
    }

    private static BlockPos positionField(JsonObject object, String key) throws SettlementDataException {
        if (object == null || !object.has(key) || !object.get(key).isJsonArray()) {
            throw new SettlementDataException("blueprint entry missing array field: " + key);
        }
        JsonArray array = object.getAsJsonArray(key);
        if (array.size() != 3) throw new SettlementDataException("blueprint position field must have 3 values: " + key);
        return new BlockPos(array.get(0).getAsInt(), array.get(1).getAsInt(), array.get(2).getAsInt());
    }

    private java.util.Set<Long> siteworkProtectedCells(SettlementRecord settlement) {
        java.util.Set<Long> protectedCells = new java.util.HashSet<>();
        BuildingRegistry reg = registry();
        for (BuildingInstance building : data.buildings()) {
            if (!building.dimension().equals(settlement.dimension())) continue;
            BuildingDefinition def = reg.get(building.buildingId()).orElse(null);
            if (def == null) continue;
            int w = def.structure().size().getX(), d = def.structure().size().getZ();
            for (int x = building.origin().getX() - 2; x < building.origin().getX() + w + 2; x++)
                for (int z = building.origin().getZ() - 2; z < building.origin().getZ() + d + 2; z++)
                    protectedCells.add(BlockPos.asLong(x, 0, z));
        }
        return protectedCells;
    }

    public Optional<ConstructionProject> project(UUID id) {
        return data.project(id);
    }

    public List<ConstructionProject> projects() {
        return data.projects();
    }

    public ConstructionProject pause(UUID id) throws SettlementDataException {
        ConstructionProject project = data.project(id)
                .orElseThrow(() -> new SettlementDataException("unknown project: " + id));
        if (project.status().isTerminal()) {
            throw new SettlementDataException("project is already " + project.status());
        }
        ConstructionProject paused = project.status() == ProjectStatus.PAUSED
                ? project : project.withStatusAndReservations(ProjectStatus.PAUSED, List.of(),
                        "paused by command; material reservations released",
                        com.newfrontiers.core.simulation.SimulationClock.ticksThisSession());
        data.updateProject(paused);
        return paused;
    }

    public ConstructionProject resume(UUID id) throws SettlementDataException {
        ConstructionProject project = data.project(id)
                .orElseThrow(() -> new SettlementDataException("unknown project: " + id));
        if (project.status().isTerminal()) {
            throw new SettlementDataException("project is already " + project.status());
        }
        ConstructionProject resumed = project.status() == ProjectStatus.PAUSED
                ? project.withStatus(ProjectStatus.READY, "resumed by command; materials will be re-reserved",
                        com.newfrontiers.core.simulation.SimulationClock.ticksThisSession())
                : project.withMessage("resume requested; project is already " + project.status(),
                        com.newfrontiers.core.simulation.SimulationClock.ticksThisSession());
        data.updateProject(resumed);
        return resumed;
    }

    public ConstructionProject cancel(UUID id) throws SettlementDataException {
        ConstructionProject project = data.project(id)
                .orElseThrow(() -> new SettlementDataException("unknown project: " + id));
        if (project.status().isTerminal()) {
            throw new SettlementDataException("project is already " + project.status());
        }
        ConstructionProject cancelled = project.withStatusAndReservations(ProjectStatus.CANCELLED, List.of(),
                "cancelled by command; reserved claims released; already placed blocks remain and "
                        + "consumed materials are not refunded",
                com.newfrontiers.core.simulation.SimulationClock.ticksThisSession());
        data.updateProject(cancelled);
        data.centralWarehouse(project.settlementId()).ifPresent(warehouse -> {
            if (warehouse.status() == CentralWarehouse.Status.STAGED
                    && warehouse.origin().equals(project.origin())
                    && warehouse.buildingId().equals(project.buildingId())) {
                data.removeCentralWarehouse(project.settlementId());
            }
        });
        return cancelled;
    }

    /** Bounded read-only supply diagnostic for one project (never extracts items or loads chunks). */
    public MaterialSupply.SupplyStatus supplyDiagnostics(ConstructionProject project) {
        return MaterialSupply.diagnose(data, world, registry(), project);
    }

    /** Idempotently refreshes staged warehouse containers after restart/staging provisioning. */
    public WarehouseSupport.Diagnostics refreshWarehouseStaging(UUID settlementId) throws SettlementDataException {
        SettlementRecord settlement = data.get(settlementId)
                .orElseThrow(() -> new SettlementDataException("unknown settlement: " + settlementId));
        BuildingDefinition warehouse = registry().definitions().stream()
                .filter(BuildingDefinition::isCentralWarehouse)
                .min(Comparator.comparing(d -> d.id().toString()))
                .orElseThrow(() -> new SettlementDataException("no central warehouse definition loaded"));
        if (data.centralWarehouse(settlementId).map(w -> w.status() == CentralWarehouse.Status.ACTIVE
                || w.status() == CentralWarehouse.Status.RELOCATED).orElse(false)) {
            return warehouseDiagnostics(settlementId);
        }
        BlockPos origin = data.centralWarehouse(settlementId).map(CentralWarehouse::origin).orElse(null);
        if (origin == null) origin = settlement.center();
        long tick = com.newfrontiers.core.simulation.SimulationClock.ticksThisSession();
        WarehouseSupport.ensureStaging(data, world, registry(), settlement, warehouse, origin, 0, null, tick);
        return warehouseDiagnostics(settlementId);
    }

    public WarehouseSupport.Diagnostics warehouseDiagnostics(UUID settlementId) {
        return WarehouseSupport.diagnostics(data, world, registry(), settlementId);
    }

    public String buildingCapDiagnostics(UUID settlementId) {
        return SettlementBuildingCap.describe(data, registry(), settlementId);
    }

    /** Relocates the single logical warehouse record to a completed central warehouse building. */
    public CentralWarehouse relocateWarehouse(UUID settlementId, UUID buildingInstanceId)
            throws SettlementDataException {
        SettlementRecord settlement = data.get(settlementId)
                .orElseThrow(() -> new SettlementDataException("unknown settlement: " + settlementId));
        BuildingInstance instance = data.building(buildingInstanceId)
                .orElseThrow(() -> new SettlementDataException("unknown completed building: " + buildingInstanceId));
        if (!instance.settlementId().equals(settlementId)) {
            throw new SettlementDataException("building belongs to another settlement");
        }
        BuildingDefinition definition = registry().get(instance.buildingId())
                .orElseThrow(() -> new SettlementDataException("building definition unavailable: " + instance.buildingId()));
        if (!definition.isCentralWarehouse()) {
            throw new SettlementDataException("building is not a central warehouse: " + instance.buildingId());
        }
        long tick = com.newfrontiers.core.simulation.SimulationClock.ticksThisSession();
        CentralWarehouse relocated = relocateWarehouseTo(settlement, definition, instance.origin(), 0, tick,
                instance.id());
        return relocated;
    }

    /** Relocates the logical warehouse to a physically present warehouse structure at explicit coordinates. */
    public CentralWarehouse relocateWarehouseTo(UUID settlementId, ResourceLocation buildingId,
            BlockPos origin, int rotation) throws SettlementDataException {
        SettlementRecord settlement = data.get(settlementId)
                .orElseThrow(() -> new SettlementDataException("unknown settlement: " + settlementId));
        BuildingDefinition definition = registry().get(buildingId)
                .orElseThrow(() -> new SettlementDataException("unknown building: " + buildingId));
        if (!definition.isCentralWarehouse()) {
            throw new SettlementDataException("building is not a central warehouse: " + buildingId);
        }
        if (origin == null) {
            throw new SettlementDataException("relocation origin is required");
        }
        long tick = com.newfrontiers.core.simulation.SimulationClock.ticksThisSession();
        return relocateWarehouseTo(settlement, definition, origin, rotation, tick, null);
    }

    private CentralWarehouse relocateWarehouseTo(SettlementRecord settlement, BuildingDefinition definition,
            BlockPos origin, int rotation, long tick, UUID instanceId) throws SettlementDataException {
        List<BlockPos> containers = WarehouseSupport.resolveContainers(definition, origin, rotation);
        if (containers.isEmpty()) {
            throw new SettlementDataException("warehouse definition has no physical container offsets");
        }
        for (BlockPos pos : containers) {
            if (!world.isChunkLoaded(settlement.dimension(), pos)) {
                throw new SettlementDataException("relocation target chunk is not loaded at " + pos.toShortString());
            }
            MaterialStore store = world.materialStore(settlement.dimension(), pos);
            if (store == null || !store.accessible()) {
                throw new SettlementDataException("relocation target has no physical container at " + pos.toShortString());
            }
        }
        CentralWarehouse relocated = new CentralWarehouse(settlement.id(), definition.id(), instanceId,
                settlement.dimension(), origin, containers, CentralWarehouse.Status.RELOCATED,
                "warehouse relocated; physical containers=" + containers.size() + " rotation=" + rotation, tick);
        data.putCentralWarehouse(relocated);
        for (ConstructionProject project : data.projectsForSettlement(settlement.id())) {
            if (project.status().isTerminal() || project.reservations().isEmpty()) {
                continue;
            }
            if (project.status().canTransitionTo(ProjectStatus.WAITING_FOR_MATERIALS)) {
                ConstructionProject released = project.withStatusAndReservations(
                        ProjectStatus.WAITING_FOR_MATERIALS, List.of(),
                        "warehouse relocated; reservations released for re-reservation", tick);
                data.updateProject(released);
            }
        }
        return relocated;
    }

    /** Removes a completed building record (demolition/administrative cleanup) and frees its cap slot. */
    public BuildingInstance removeBuilding(UUID buildingInstanceId) throws SettlementDataException {
        BuildingInstance instance = data.building(buildingInstanceId)
                .orElseThrow(() -> new SettlementDataException("unknown completed building: " + buildingInstanceId));
        BuildingDefinition definition = registry().get(instance.buildingId()).orElse(null);
        data.removeBuilding(buildingInstanceId);
        CentralWarehouse warehouse = data.centralWarehouse(instance.settlementId()).orElse(null);
        if (warehouse != null && instance.id().equals(warehouse.buildingInstanceId())) {
            long tick = com.newfrontiers.core.simulation.SimulationClock.ticksThisSession();
            data.putCentralWarehouse(new CentralWarehouse(warehouse.settlementId(), warehouse.buildingId(),
                    warehouse.buildingInstanceId(), warehouse.dimension(), warehouse.origin(),
                    warehouse.containers(), CentralWarehouse.Status.DESTROYED,
                    "warehouse building record removed/demolished", tick));
        }
        return instance;
    }

    public int activeCount() {
        return (int) data.projects().stream().filter(project -> !project.status().isTerminal()).count();
    }

    /**
     * Records an administrative worker assignment. This does not make the NPC carry materials or
     * build; it is a persisted simulation-layer record with no physical behaviour claim.
     */
    public WorkerAssignment assignWorker(UUID projectId, UUID npcId, String role)
            throws SettlementDataException {
        ConstructionProject project = data.project(projectId)
                .orElseThrow(() -> new SettlementDataException("unknown project: " + projectId));
        if (project.status().isTerminal()) {
            throw new SettlementDataException("cannot assign workers to a " + project.status() + " project");
        }
        if (data.npc(npcId).isEmpty()) {
            throw new SettlementDataException("unknown NPC: " + npcId);
        }
        String normalizedRole = role == null || role.isBlank() ? "builder" : role.trim();
        if (normalizedRole.length() > 32) {
            throw new SettlementDataException("worker role is too long");
        }
        boolean duplicate = data.workersForProject(projectId).stream()
                .anyMatch(worker -> worker.npcId().equals(npcId)
                        && worker.status() != WorkerAssignment.Status.RELEASED);
        if (duplicate) {
            throw new SettlementDataException("NPC is already assigned to this project");
        }
        WorkerAssignment assignment = new WorkerAssignment(UUID.randomUUID(), npcId, projectId,
                normalizedRole, WorkerAssignment.Status.ASSIGNED,
                com.newfrontiers.core.simulation.SimulationClock.ticksThisSession());
        data.addWorker(assignment);
        return assignment;
    }

    public List<WorkerAssignment> workersForProject(UUID projectId) {
        return data.workersForProject(projectId);
    }

    public WorkerAssignment releaseWorker(UUID assignmentId) throws SettlementDataException {
        WorkerAssignment assignment = data.worker(assignmentId)
                .orElseThrow(() -> new SettlementDataException("unknown worker assignment: " + assignmentId));
        if (assignment.status() == WorkerAssignment.Status.RELEASED) {
            return assignment;
        }
        data.removeWorker(assignmentId);
        return assignment;
    }

    /** Bounded search for a real container near the settlement centre. */
    private BlockPos findStorage(ServerLevel level, BlockPos center) {
        List<BlockPos> candidates = new ArrayList<>();
        for (int dx = -STORAGE_SEARCH_RADIUS; dx <= STORAGE_SEARCH_RADIUS; dx++) {
            for (int dz = -STORAGE_SEARCH_RADIUS; dz <= STORAGE_SEARCH_RADIUS; dz++) {
                for (int dy = -2; dy <= 2; dy++) {
                    BlockPos pos = center.offset(dx, dy, dz);
                    if (!level.isLoaded(pos)) {
                        continue;
                    }
                    if (level.getBlockEntity(pos) instanceof Container container
                            && container.getContainerSize() > 0) {
                        candidates.add(pos);
                    }
                }
            }
        }
        return candidates.stream()
                .min(Comparator.comparingDouble((BlockPos pos) -> pos.distSqr(center))
                        .thenComparingInt(BlockPos::getY)
                        .thenComparingInt(BlockPos::getX)
                        .thenComparingInt(BlockPos::getZ))
                .orElse(null);
    }

    private List<BlockPos> occupiedPositions(ResourceKey<Level> dimension) {
        List<BlockPos> positions = new ArrayList<>();
        data.buildings().stream()
                .filter(building -> building.dimension().equals(dimension))
                .forEach(building -> positions.add(building.origin()));
        data.projects().stream()
                .filter(project -> project.dimension().equals(dimension))
                .forEach(project -> positions.add(project.origin()));
        data.settlements().stream()
                .filter(settlement -> settlement.dimension().equals(dimension))
                .forEach(settlement -> positions.add(settlement.center()));
        return positions;
    }

    private record ServerSiteWorld(
            ServerLevel level,
            ServerConstructionWorld world,
            ResourceKey<Level> dimension,
            List<BlockPos> occupied) implements SiteWorld {
        @Override
        public BlockKind kindAt(BlockPos pos) {
            return world.kindAt(dimension, pos);
        }

        @Override
        public int groundY(int x, int z, int minY, int maxY) {
            if (level == null) {
                return SiteWorld.super.groundY(x, z, minY, maxY);
            }
            int bottom = Math.max(minY, minBuildHeight());
            int top = Math.min(maxY, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1);
            if (top < bottom) {
                return Integer.MIN_VALUE;
            }
            for (int y = top; y >= bottom; y--) {
                BlockPos pos = new BlockPos(x, y, z);
                if (!level.isLoaded(pos)) {
                    return Integer.MIN_VALUE;
                }
                BlockState state = level.getBlockState(pos);
                if (state.isAir() || state.canBeReplaced()
                        || ServerConstructionWorld.isClearableVegetation(state)) {
                    continue;
                }
                return y;
            }
            return Integer.MIN_VALUE;
        }

        @Override
        public boolean isNaturalClearable(BlockPos pos) {
            if (level == null || pos == null || !level.isLoaded(pos)) {
                return false;
            }
            return ServerConstructionWorld.isClearableVegetation(level.getBlockState(pos));
        }

        @Override
        public boolean matches(BlockPos pos, String expectedState) {
            return level != null && pos != null && level.isLoaded(pos)
                    && world.matchesState(dimension, pos, expectedState);
        }

        @Override
        public int minBuildHeight() {
            return world.minBuildHeight(dimension);
        }

        @Override
        public int maxBuildHeight() {
            return world.maxBuildHeight(dimension);
        }

        @Override
        public List<BlockPos> occupiedPositions() {
            return occupied;
        }
    }
}

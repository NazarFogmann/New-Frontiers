// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import com.newfrontiers.core.config.NewFrontiersConfig;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.persistence.SettlementDevelopmentRequest;
import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.economy.EconomyDataException;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.integration.IntegrationRegistry;
import com.newfrontiers.planning.CityBlueprint;
import com.newfrontiers.planning.CityBlueprintArchive;
import com.newfrontiers.planning.CityPlanService;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import com.newfrontiers.settlement.SettlementStage;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Virtual-resource settlement development construction executor.
 *
 * <p>Uses existing {@link BuildingRegistry} templates, {@link StructureBlueprint},
 * {@link BlueprintRotation}, {@link SiteSelector} and {@link ConstructionWorld}. Resources are
 * reserved and consumed exclusively through the settlement {@link com.newfrontiers.economy.StockLedger};
 * no physical warehouse containers or intermediate item stacks are used.</p>
 */
public final class SettlementDevelopmentConstructionService {
    private static final Logger LOGGER = LoggerFactory.getLogger(SettlementDevelopmentConstructionService.class);
    public static final String TASK_KEY = "development:construct";
    public static final int BLOCKS_PER_PASS = 64;
    public static final int MAX_PROJECTS_PER_PASS = 8;
    public static final int MAX_AUTO_REQUESTS_PER_PASS = 8;
    public static final int AUTO_RETRY_COOLDOWN_TICKS = 100;
    public static final int MAX_AUTO_RETRIES_PER_PASS = 2;
    public static final String REASON_MISSING_BLUEPRINT = "MISSING_BLUEPRINT";
    public static final String REASON_NO_PLOT = "NO_COMPATIBLE_AVAILABLE_PLOT";
    private static SettlementDevelopmentConstructionService current;

    private final NewFrontiersWorldData data;
    private final MinecraftServer server;
    private final ConstructionWorld world;
    private final BuildingRegistry registry;
    private final SimulationScheduler scheduler;
    private final Map<UUID, BlueprintCache> blueprintCache = new HashMap<>();
    private final Map<UUID, Long> retryEvaluatedAt = new HashMap<>();
    private boolean active = true;
    private int autoCursor;

    private record BlueprintCache(String raw, CityBlueprint blueprint) {
    }

    public SettlementDevelopmentConstructionService(NewFrontiersWorldData data, MinecraftServer server,
            ConstructionWorld world, BuildingRegistry registry, SimulationScheduler scheduler) {
        this.data = Objects.requireNonNull(data, "data");
        this.server = server;
        this.world = world;
        this.registry = registry == null ? BuildingRegistry.current() : registry;
        this.scheduler = scheduler;
    }

    public static SettlementDevelopmentConstructionService start(SettlementService settlements,
            MinecraftServer server, SimulationScheduler scheduler) {
        SettlementDevelopmentConstructionService service = new SettlementDevelopmentConstructionService(
                settlements.worldData(), server, new ServerConstructionWorld(server), BuildingRegistry.current(),
                scheduler);
        current = service;
        service.schedule();
        LOGGER.info("Settlement development construction service ready: {} project(s), {} template(s)",
                service.data.developmentProjects().size(), service.registry.definitions().size());
        return service;
    }

    public static Optional<SettlementDevelopmentConstructionService> current() {
        return Optional.ofNullable(current);
    }

    public static void clear() {
        current = null;
    }

    public void stop() {
        active = false;
        current = null;
    }

    public NewFrontiersWorldData data() {
        return data;
    }

    private void schedule() {
        if (!active || scheduler == null) return;
        scheduler.scheduleUnique(20L, 34, TASK_KEY, "construction", this::scheduledTick);
    }

    private void scheduledTick() {
        if (!active) return;
        try {
            generateNeeds();
            long tick = SimulationTick.now(data);
            processOnce(tick, MAX_PROJECTS_PER_PASS);
            retryEligibleBlocked(tick, MAX_AUTO_RETRIES_PER_PASS);
        } catch (RuntimeException e) {
            LOGGER.error("Settlement development construction pass failed", e);
        } finally {
            schedule();
        }
    }

    private static final class SimulationTick {
        static long now(NewFrontiersWorldData data) {
            return com.newfrontiers.core.simulation.SimulationClock.ticksThisSession();
        }
    }

    /** Bounded autonomous development-need generation from the existing settlement planner catalogue. */
    public int generateNeeds() {
        if (!data.isWritable() || registry.definitions().isEmpty()) return 0;
        List<SettlementRecord> settlements = data.settlements().stream()
                .sorted(Comparator.comparing(s -> s.id().toString())).toList();
        if (settlements.isEmpty()) return 0;
        int created = 0;
        long tick = SimulationTick.now(data);
        for (int i = 0; i < Math.min(MAX_AUTO_REQUESTS_PER_PASS, settlements.size()); i++) {
            SettlementRecord settlement = settlements.get((autoCursor + i) % settlements.size());
            if (!data.isSettlementActive(settlement.id()) || data.isSettlementLiquidating(settlement.id())
                    || data.isSettlementDestroyed(settlement.id())) continue;
            if (com.newfrontiers.bootstrap.WorldBootstrapService.holdsDevelopment(settlement.id())) continue;
            boolean active = data.developmentProjectsForSettlement(settlement.id()).stream()
                    .anyMatch(p -> p.status().isActive());
            boolean activeRequest = data.developmentRequests().stream()
                    .filter(r -> r.settlementId().equals(settlement.id()))
                    .filter(r -> r.status() == SettlementDevelopmentRequest.Status.PENDING
                            || r.status() == SettlementDevelopmentRequest.Status.APPROVED
                            || r.status() == SettlementDevelopmentRequest.Status.IN_PROGRESS)
                    .anyMatch(r -> data.developmentProjectForRequest(r.id())
                            .map(SettlementDevelopmentConstructionService::blocksSchedulerSlot)
                            .orElse(true));
            if (active || activeRequest) continue;
            boolean revisionPreparation = data.developmentProjectsForSettlement(settlement.id()).stream()
                    .anyMatch(p -> p.status() == SettlementDevelopmentProject.Status.BLOCKED
                            && p.message() != null && p.message().startsWith("plot allocation deferred")
                            && p.message().contains("preparation"));
            if (revisionPreparation) continue;
            Optional<BuildingDefinition> choice = chooseNeedsBuilding(settlement);
            if (choice.isEmpty()) continue;
            UUID requestId = UUID.randomUUID();
            SettlementDevelopmentRequest request = new SettlementDevelopmentRequest(requestId, settlement.id(),
                    choice.get().id().toString(), choice.get().priority(), tick,
                    SettlementDevelopmentRequest.Status.PENDING, "autonomous development need");
            try {
                data.addDevelopmentRequest(request);
                try {
                    SettlementDevelopmentProject project = createProject(requestId, tick);
                    if (project != null) created++;
                } catch (SettlementDataException | RuntimeException e) {
                    try {
                        data.removeDevelopmentRequest(requestId);
                    } catch (SettlementDataException ignored) {
                    }
                    throw e;
                }
            } catch (SettlementDataException | RuntimeException e) {
                LOGGER.debug("Autonomous development request skipped for {}: {}", settlement.id(), e.getMessage());
            }
        }
        if (!settlements.isEmpty()) autoCursor = (autoCursor + Math.min(MAX_AUTO_REQUESTS_PER_PASS, settlements.size()))
                % settlements.size();
        return created;
    }

    private Optional<BuildingDefinition> chooseNeedsBuilding(SettlementRecord settlement) {
        ResourceLocation culture = ResourceLocation.tryParse(settlement.cultureId());
        ResourceLocation bloc = ResourceLocation.tryParse(settlement.blocId());
        boolean create = IntegrationRegistry.isLoaded(IntegrationRegistry.CREATE);
        List<BuildingDefinition> candidates = new ArrayList<>();
        for (BuildingDefinition definition : registry.definitions()) {
            if (!definition.isCompatible(culture, bloc) || !definition.isAvailableAt(settlement.stage())) continue;
            if (definition.requiresCreate() && !create) continue;
            if (!isExecutorSupported(definition)) continue;
            boolean active = data.developmentProjectsForSettlement(settlement.id()).stream()
                    .filter(p -> p.status().isActive())
                    .anyMatch(p -> p.buildingId().equals(definition.id()));
            if (active) continue;
            if (definition.unique() && data.buildingsForSettlement(settlement.id()).stream()
                    .anyMatch(b -> b.buildingId().equals(definition.id()))) continue;
            if (definition.countsTowardSettlementBuildingCap()
                    && buildingUsage(settlement.id()) >= SettlementBuildingCap.limitFor(data, settlement.id())) continue;
            // Treat a PENDING/APPROVED/IN_PROGRESS request (including one whose project is BLOCKED)
            // as already requested for this building: blocked projects must not churn duplicates,
            // while global activeRequest ignores BLOCKED so other buildings can still proceed.
            boolean requested = data.developmentRequests().stream()
                    .filter(r -> r.settlementId().equals(settlement.id()))
                    .filter(r -> r.status() == SettlementDevelopmentRequest.Status.PENDING
                            || r.status() == SettlementDevelopmentRequest.Status.APPROVED
                            || r.status() == SettlementDevelopmentRequest.Status.IN_PROGRESS)
                    .anyMatch(r -> r.buildingId().equals(definition.id().toString()));
            if (requested) continue;
            candidates.add(definition);
        }
        candidates.sort(Comparator.comparingInt(BuildingDefinition::priority)
                .thenComparing(d -> d.id().toString()));
        return candidates.isEmpty() ? Optional.empty() : Optional.of(candidates.getFirst());
    }

    private static boolean isExecutorSupported(BuildingDefinition definition) {
        if (definition.isPerimeter() || definition.isCentralWarehouse()) return false;
        for (StructureBlueprint.BlockPlacement placement : definition.structure().blocks()) {
            if (StructureBlueprint.isFluidState(placement.blockState())) return false;
        }
        return true;
    }

    /** Creates one PROPOSED project for an existing PENDING/APPROVED request, deduplicating by request id. */
    public SettlementDevelopmentProject createProject(UUID requestId, long tick) throws SettlementDataException {
        SettlementDevelopmentRequest request = data.developmentRequest(requestId)
                .orElseThrow(() -> new SettlementDataException("unknown development request: " + requestId));
        Optional<SettlementDevelopmentProject> existing = data.developmentProjectForRequest(requestId);
        if (existing.isPresent()) {
            if (existing.get().status().isActive()) return existing.get();
            throw new SettlementDataException("development request already has project " + existing.get().id()
                    + " in status " + existing.get().status());
        }
        if (request.status() == SettlementDevelopmentRequest.Status.REJECTED
                || request.status() == SettlementDevelopmentRequest.Status.CANCELLED
                || request.status() == SettlementDevelopmentRequest.Status.COMPLETED) {
            throw new SettlementDataException("development request is " + request.status());
        }
        if (data.isSettlementLiquidating(request.settlementId())
                || data.isSettlementDestroyed(request.settlementId())) {
            throw new SettlementDataException("settlement is not eligible for construction");
        }
        if (com.newfrontiers.bootstrap.WorldBootstrapService.holdsDevelopment(request.settlementId())) {
            throw new SettlementDataException("settlement bootstrap preparation in progress; development deferred");
        }
        SettlementRecord settlement = data.get(request.settlementId())
                .orElseThrow(() -> new SettlementDataException("unknown settlement: " + request.settlementId()));
        if (!data.isSettlementActive(settlement.id())) {
            throw new SettlementDataException("settlement is not active");
        }
        ResourceLocation buildingId = ResourceLocation.tryParse(request.buildingId());
        BuildingDefinition definition = buildingId == null ? null : registry.get(buildingId).orElse(null);
        if (definition == null) throw new SettlementDataException("unknown building template: " + request.buildingId());
        validateDefinitionForSettlement(definition, settlement);
        if (!isExecutorSupported(definition)) {
            throw new SettlementDataException("building requires unsupported special runtime integration: " + buildingId);
        }
        requireBuildingCapacity(settlement.id(), definition);
        Map<ItemResource, Integer> required = requiredMaterials(definition);
        long safeTick = Math.max(0L, tick);
        SettlementDevelopmentProject project = new SettlementDevelopmentProject(UUID.randomUUID(), requestId,
                settlement.id(), definition.id(), settlement.dimension(), settlement.center(), 0,
                SettlementDevelopmentProject.Status.PROPOSED, 0, required, Map.of(), Map.of(),
                definition.structure().blocks().size(), safeTick, safeTick,
                "proposed from development request " + requestId);
        data.addDevelopmentProject(project);
        data.updateDevelopmentRequest(new SettlementDevelopmentRequest(request.id(), request.settlementId(),
                request.buildingId(), request.priority(), request.requestedTick(),
                SettlementDevelopmentRequest.Status.APPROVED, "project " + project.id() + " proposed"));
        data.recordOperationApplied("dev:project:" + requestId, "development-project", safeTick);
        return project;
    }

    private int buildingUsage(UUID settlementId) {
        int used = SettlementBuildingCap.usage(data, registry, settlementId).used();
        for (SettlementDevelopmentProject project : data.developmentProjectsForSettlement(settlementId)) {
            if (project.status().isActive()
                    && SettlementBuildingCap.counts(registry, project.buildingId())) {
                used++;
            }
        }
        return used;
    }

    private void requireBuildingCapacity(UUID settlementId, BuildingDefinition definition)
            throws SettlementDataException {
        if (!definition.countsTowardSettlementBuildingCap()) return;
        int used = buildingUsage(settlementId);
        int limit = SettlementBuildingCap.limitFor(data, settlementId);
        if (used >= limit) {
            throw new SettlementDataException("settlement building cap reached for development project: "
                    + used + "/" + limit);
        }
    }

    public static Map<ItemResource, Integer> requiredMaterials(BuildingDefinition definition)
            throws SettlementDataException {
        Map<ItemResource, Integer> required = new LinkedHashMap<>();
        for (StructureBlueprint.BlockPlacement placement : definition.structure().blocks()) {
            if (StructureBlueprint.isAirState(placement.blockState())) continue;
            if (StructureBlueprint.isFluidState(placement.blockState())) {
                throw new SettlementDataException("fluid construction material is unsupported");
            }
            ResourceLocation itemId = ResourceLocation.tryParse(StructureBlueprint.itemIdFor(placement.blockState()));
            if (itemId == null) throw new SettlementDataException("invalid blueprint block id " + placement.blockState());
            required.merge(ItemResource.of(itemId), 1, Integer::sum);
        }
        return Map.copyOf(required);
    }

    private static void validateDefinitionForSettlement(BuildingDefinition definition, SettlementRecord settlement) {
        ResourceLocation culture = ResourceLocation.tryParse(settlement.cultureId());
        ResourceLocation bloc = ResourceLocation.tryParse(settlement.blocId());
        if (!definition.isCompatible(culture, bloc)) {
            throw new IllegalArgumentException("building is not compatible with settlement culture/bloc");
        }
        if (!definition.isAvailableAt(settlement.stage())) {
            throw new IllegalArgumentException("building is not available at settlement stage " + settlement.stage().id());
        }
        if (definition.requiresCreate() && !IntegrationRegistry.isLoaded(IntegrationRegistry.CREATE)) {
            throw new IllegalArgumentException("building requires Create");
        }
    }

    public int processOnce(long tick, int maxProjects) {
        if (!data.isWritable()) return 0;
        List<SettlementDevelopmentProject> active = data.developmentProjects().stream()
                .filter(p -> p.status().isActive())
                .sorted(Comparator.comparing(p -> p.id().toString()))
                .limit(Math.max(1, maxProjects))
                .toList();
        int work = 0;
        for (SettlementDevelopmentProject project : active) {
            try {
                advanceProject(project.id(), tick);
                work++;
            } catch (SettlementDataException | RuntimeException e) {
                LOGGER.warn("Development project {} failed to advance: {}", project.id(), e.getMessage());
            }
        }
        return work;
    }

    public SettlementDevelopmentProject advanceProject(UUID projectId, long tick)
            throws SettlementDataException {
        SettlementDevelopmentProject project = data.developmentProject(projectId)
                .orElseThrow(() -> new SettlementDataException("unknown development project: " + projectId));
        if (project.status().isTerminal()) return project;
        long safeTick = Math.max(0L, tick);
        if (com.newfrontiers.bootstrap.WorldBootstrapService.holdsDevelopment(project.settlementId())) {
            return block(project, safeTick, "world bootstrap preparation in progress");
        }
        SettlementRecord settlement = data.get(project.settlementId()).orElse(null);
        if (settlement == null || data.isSettlementLiquidating(project.settlementId())
                || data.isSettlementDestroyed(project.settlementId()) || !data.isSettlementActive(settlement.id())) {
            return cancelInternal(project, safeTick, "settlement unavailable/liquidating; project cancelled");
        }
        BuildingDefinition definition = registry.get(project.buildingId()).orElse(null);
        if (definition == null) return block(project, safeTick, "building definition unavailable");
        try {
            validateDefinitionForSettlement(definition, settlement);
        } catch (IllegalArgumentException e) {
            return block(project, safeTick, e.getMessage());
        }
        // Legacy saves without plotId: adopt only an unambiguous matching CityPlanner plot,
        // otherwise preserve progress/resources and expose an explicit blocked reason.
        boolean inFlightWithLocation = project.status() == SettlementDevelopmentProject.Status.SITE_RESERVED
                || project.status() == SettlementDevelopmentProject.Status.MATERIALS_RESERVED
                || project.status() == SettlementDevelopmentProject.Status.CONSTRUCTING
                || (project.status() == SettlementDevelopmentProject.Status.BLOCKED
                    && (project.blockIndex() > 0 || !project.reservedResources().isEmpty()));
        if (project.plotId().isBlank() && inFlightWithLocation) {
            SettlementDevelopmentProject adopted = adoptLegacyPlot(project, settlement, safeTick);
            if (adopted.status() == SettlementDevelopmentProject.Status.BLOCKED && adopted.plotId().isBlank()) {
                return adopted;
            }
            project = adopted;
        }
        return switch (project.status()) {
            case PROPOSED -> approve(project, definition, settlement, safeTick);
            case APPROVED -> siteAndReserve(project, definition, settlement, safeTick);
            case SITE_RESERVED -> reserveMaterials(project, settlement, safeTick);
            case MATERIALS_RESERVED -> startConstructing(project, safeTick);
            case CONSTRUCTING -> processBlocks(project, definition, settlement, safeTick);
            case COMPLETED, CANCELLED, BLOCKED -> project;
        };
    }

    private SettlementDevelopmentProject approve(SettlementDevelopmentProject project, BuildingDefinition definition,
            SettlementRecord settlement, long tick) throws SettlementDataException {
        SettlementEconomy economy = data.ensureEconomy(settlement.id());
        if (economy.ledger().isLocked()) return cancelInternal(project, tick, "settlement economy is locked");
        List<String> missing = missingResources(economy, project.requiredResources());
        if (!missing.isEmpty()) {
            return block(project, tick, "insufficient resources: " + String.join(",", missing));
        }
        SettlementDevelopmentProject updated = project.withStatus(SettlementDevelopmentProject.Status.APPROVED,
                tick, "economic feasibility validated; selecting site");
        data.updateDevelopmentProject(updated);
        updateRequest(project.requestId(), SettlementDevelopmentRequest.Status.APPROVED, updated.message());
        return updated;
    }

    private SettlementDevelopmentProject siteAndReserve(SettlementDevelopmentProject project,
            BuildingDefinition definition, SettlementRecord settlement, long tick) throws SettlementDataException {
        ServerLevel level = server == null ? null : server.getLevel(settlement.dimension());
        if (server != null && (level == null || !level.isLoaded(settlement.center()))) {
            return block(project, tick, "plot allocation deferred: settlement center chunk is not loaded");
        }
        CityBlueprint blueprint = blueprint(settlement.id()).orElse(null);
        if (blueprint == null) {
            return block(project, tick, REASON_MISSING_BLUEPRINT
                    + ": settlement has no CityPlanner blueprint; plot allocation unavailable");
        }
        CityPlanService sitePlan = CityPlanService.current().orElse(null);
        boolean realPreparedBlueprint = blueprint.envelope() != null && blueprint.sitework() != null
                && blueprint.validation() != null && blueprint.validation().valid()
                && !"INFEASIBLE".equals(blueprint.status());
        if (sitePlan != null && realPreparedBlueprint) {
            CityBlueprintArchive siteArchive = sitePlan.archive(settlement.id());
            if (!siteArchive.preparationComplete()) {
                try {
                    sitePlan.prepare(settlement.id());
                } catch (SettlementDataException | RuntimeException e) {
                    return block(project, tick, "plot allocation deferred: revision preparation failed: "
                            + e.getMessage());
                }
                siteArchive = sitePlan.archive(settlement.id());
                if (!siteArchive.preparationComplete()) {
                    return block(project, tick, "plot allocation deferred: awaiting incremental revision preparation"
                            + " stage=" + siteArchive.stage() + " project=" + siteArchive.prepProjectId());
                }
                blueprint = siteArchive.currentBlueprint();
                if (blueprint == null) {
                    return block(project, tick, REASON_MISSING_BLUEPRINT
                            + ": blueprint missing after revision preparation");
                }
            }
        }
        SiteWorld siteWorld = new WorldSiteView(project.dimension(), List.of(), settlement.center());
        PlotSearch search = searchCompatiblePlot(project, definition, settlement, blueprint, siteWorld, null);
        if (!search.found() && !search.deferred()) {
            // No usable existing plot: ask the authoritative CityPlanner to allocate one.
            CityPlanService cityPlan = CityPlanService.current().orElse(null);
            if (cityPlan == null) {
                return block(project, tick, REASON_NO_PLOT + ": " + search.reason());
            }
            CityPlanService.DevelopmentPlotAllocation allocation =
                    cityPlan.allocateDevelopmentPlot(settlement.id(), definition.id());
            if (!allocation.allocated()) {
                String reason = allocation.reason() == null || allocation.reason().isBlank()
                        ? REASON_NO_PLOT + ": CityPlanner expansion failed" : allocation.reason();
                return block(project, tick, reason);
            }
            blueprint = blueprint(settlement.id()).orElse(null);
            if (blueprint == null) {
                return block(project, tick, REASON_MISSING_BLUEPRINT + ": blueprint missing after plot expansion");
            }
            try {
                cityPlan.prepare(settlement.id());
            } catch (SettlementDataException | RuntimeException e) {
                return block(project, tick, "plot allocation deferred: expansion preparation failed: "
                        + e.getMessage());
            }
            return block(project, tick, "plot allocation deferred: expansion revision allocated; "
                    + "awaiting incremental plot sitework preparation");
        }
        if (!search.found()) {
            String reason = search.deferred() ? "plot allocation deferred: " + search.reason()
                    : REASON_NO_PLOT + ": " + search.reason();
            return block(project, tick, reason);
        }
        CityBlueprint.Plot plot = search.plot();
        if (plotOwnedByOther(project.settlementId(), project.id(), plot.id())) {
            return block(project, tick, REASON_NO_PLOT + ": plot " + plot.id() + " claimed concurrently");
        }
        BlockPos chosen = new BlockPos(plot.origin().x(), plot.origin().y(), plot.origin().z());
        int chosenRotation = Math.floorMod(plot.rotation(), 4);
        SettlementDevelopmentProject updated = project.withSiteAndPlot(plot.id(), chosen, chosenRotation,
                SettlementDevelopmentProject.Status.SITE_RESERVED, tick,
                "assigned CityPlanner plot " + plot.id() + " at " + chosen.toShortString()
                        + " rotation=" + chosenRotation);
        data.updateDevelopmentProject(updated);
        updateRequest(project.requestId(), SettlementDevelopmentRequest.Status.IN_PROGRESS, updated.message());
        return updated;
    }

    private SettlementDevelopmentProject reserveMaterials(SettlementDevelopmentProject project,
            SettlementRecord settlement, long tick) throws SettlementDataException {
        SettlementEconomy economy = data.ensureEconomy(settlement.id());
        if (economy.ledger().isLocked() || data.isSettlementLiquidating(settlement.id())) {
            return cancelInternal(project, tick, "settlement economy locked during reservation");
        }
        List<String> missing = missingResources(economy, project.requiredResources());
        if (!missing.isEmpty()) {
            // Do not keep a plot claimed while the resources to build on it are unavailable.
            return blockAndReleasePlot(project, settlement, tick, "insufficient resources: " + String.join(",", missing));
        }
        Map<ItemResource, Integer> reserved = new LinkedHashMap<>();
        try {
            for (Map.Entry<ItemResource, Integer> entry : project.requiredResources().entrySet()) {
                economy.ledger().reserve(entry.getKey(), entry.getValue());
                reserved.put(entry.getKey(), entry.getValue());
            }
            data.updateEconomy(economy);
        } catch (RuntimeException | SettlementDataException | EconomyDataException e) {
            for (Map.Entry<ItemResource, Integer> entry : reserved.entrySet()) {
                try {
                    economy.ledger().release(entry.getKey(), entry.getValue());
                } catch (RuntimeException | EconomyDataException ignored) {
                }
            }
            return blockAndReleasePlot(project, settlement, tick, "resource reservation failed: " + e.getMessage());
        }
        SettlementDevelopmentProject updated = project.withReservations(reserved,
                SettlementDevelopmentProject.Status.MATERIALS_RESERVED, tick,
                "reserved " + reserved.values().stream().mapToInt(Integer::intValue).sum() + " virtual resource units");
        data.updateDevelopmentProject(updated);
        return updated;
    }

    private SettlementDevelopmentProject startConstructing(SettlementDevelopmentProject project, long tick)
            throws SettlementDataException {
        SettlementDevelopmentProject updated = project.withProgress(project.blockIndex(),
                project.reservedResources(), project.consumedResources(),
                SettlementDevelopmentProject.Status.CONSTRUCTING, tick, "construction started");
        data.updateDevelopmentProject(updated);
        return updated;
    }

    private SettlementDevelopmentProject processBlocks(SettlementDevelopmentProject project,
            BuildingDefinition definition, SettlementRecord settlement, long tick) throws SettlementDataException {
        if (data.isSettlementLiquidating(settlement.id()) || data.isSettlementDestroyed(settlement.id())) {
            return cancelInternal(project, tick, "settlement destroyed/liquidating; construction cancelled");
        }
        List<StructureBlueprint.BlockPlacement> blocks = definition.structure().blocks();
        int index = project.blockIndex();
        int placed = 0;
        Map<ItemResource, Integer> reserved = new LinkedHashMap<>(project.reservedResources());
        Map<ItemResource, Integer> consumed = new LinkedHashMap<>(project.consumedResources());
        SettlementEconomy economy = data.ensureEconomy(settlement.id());
        int width = definition.structure().size().getX();
        int depth = definition.structure().size().getZ();
        // Reverse save-order recovery: if SavedData progress persisted while a chunk write for an
        // earlier block was lost, restore only an allowed missing/replaceable prefix block without
        // consuming again. Any altered solid block (for example a player chest) blocks safely.
        for (int prefix = 0; prefix < index && placed < BLOCKS_PER_PASS; prefix++) {
            StructureBlueprint.BlockPlacement prior = blocks.get(prefix);
            int[] rotatedPrior = BlueprintRotation.rotateOffset(prior.x(), prior.y(), prior.z(), width, depth,
                    project.rotation());
            BlockPos priorPos = project.origin().offset(rotatedPrior[0], rotatedPrior[1], rotatedPrior[2]);
            String priorTarget = BlueprintRotation.rotateState(prior.blockState(), project.rotation());
            if (StructureBlueprint.isAirState(priorTarget)) continue;
            if (world.matchesAuthoredState(project.dimension(), priorPos, priorTarget)) continue;
            if (!world.isChunkLoaded(project.dimension(), priorPos)) {
                SettlementDevelopmentProject updated = project.withMessage(tick,
                        "awaiting loaded chunk for recovery verification at " + priorPos.toShortString());
                data.updateDevelopmentProject(updated);
                return updated;
            }
            BlockKind priorKind = world.kindAt(project.dimension(), priorPos);
            if (priorKind == BlockKind.UNLOADED) {
                SettlementDevelopmentProject updated = project.withMessage(tick,
                        "awaiting loaded chunk for recovery verification at " + priorPos.toShortString());
                data.updateDevelopmentProject(updated);
                return updated;
            }
            if (!definition.placementPolicy().allows(priorKind)) {
                return block(project, tick, "earlier block altered at " + priorPos.toShortString()
                        + "; recovery refused to overwrite " + priorKind);
            }
            if (!world.place(project.dimension(), priorPos, priorTarget)) {
                return block(project, tick, "recovery could not restore missing earlier block at "
                        + priorPos.toShortString());
            }
            placed++;
        }
        if (placed >= BLOCKS_PER_PASS) {
            SettlementDevelopmentProject updated = project.withMessage(tick,
                    "recovering missing earlier blocks; construction deferred");
            data.updateDevelopmentProject(updated);
            return updated;
        }
        while (index < blocks.size() && placed < BLOCKS_PER_PASS) {
            StructureBlueprint.BlockPlacement placement = blocks.get(index);
            int[] rotated = BlueprintRotation.rotateOffset(placement.x(), placement.y(), placement.z(), width, depth,
                    project.rotation());
            BlockPos pos = project.origin().offset(rotated[0], rotated[1], rotated[2]);
            if (!world.isChunkLoaded(project.dimension(), pos)) {
                SettlementDevelopmentProject updated = project.withMessage(tick,
                        "awaiting loaded chunk at " + pos.toShortString() + "; construction deferred");
                data.updateDevelopmentProject(updated);
                return updated;
            }
            String target = BlueprintRotation.rotateState(placement.blockState(), project.rotation());
            boolean air = StructureBlueprint.isAirState(target);
            if (air) {
                BlockKind kind = world.kindAt(project.dimension(), pos);
                if (kind != BlockKind.AIR && kind != BlockKind.REPLACEABLE) {
                    return block(project, tick, "expected air but found " + kind + " at " + pos.toShortString());
                }
                index++;
                placed++;
                project = project.withProgress(index, reserved, consumed,
                        SettlementDevelopmentProject.Status.CONSTRUCTING, tick,
                        "constructing " + index + "/" + blocks.size());
                data.updateDevelopmentProject(project);
                continue;
            }
            if (StructureBlueprint.isFluidState(target)) {
                return block(project, tick, "fluid placement unsupported at " + pos.toShortString());
            }
            ResourceLocation itemId = ResourceLocation.tryParse(StructureBlueprint.itemIdFor(target));
            if (itemId == null) return block(project, tick, "invalid target block id " + target);
            ItemResource resource = ItemResource.of(itemId);
            boolean already = world.matchesAuthoredState(project.dimension(), pos, target);
            if (!already) {
                BlockKind kind = world.kindAt(project.dimension(), pos);
                if (kind == BlockKind.UNLOADED) {
                    SettlementDevelopmentProject updated = project.withMessage(tick,
                            "awaiting loaded chunk at " + pos.toShortString());
                    data.updateDevelopmentProject(updated);
                    return updated;
                }
                if (!definition.placementPolicy().allows(kind)) {
                    return block(project, tick, "site blocked by existing " + kind + " at " + pos.toShortString());
                }
            }
            int remaining = reserved.getOrDefault(resource, 0);
            if (remaining <= 0) {
                return block(project, tick, "missing virtual material reservation for " + resource);
            }
            if (already) {
                // Crash recovery: world block persisted without project/economy persistence; consume once now.
                try {
                    economy.ledger().consumeReserved(resource, 1);
                } catch (RuntimeException | EconomyDataException e) {
                    return block(project, tick, "virtual material consumption failed: " + e.getMessage());
                }
                decrement(reserved, resource);
                consumed.merge(resource, 1, Integer::sum);
                index++;
                placed++;
                SettlementDevelopmentProject updated = project.withProgress(index, reserved, consumed,
                        SettlementDevelopmentProject.Status.CONSTRUCTING, tick,
                        "recovered " + index + "/" + blocks.size() + " blocks");
                data.updateEconomy(economy);
                data.updateDevelopmentProject(updated);
                project = updated;
                continue;
            }
            try {
                economy.ledger().consumeReserved(resource, 1);
            } catch (RuntimeException | EconomyDataException e) {
                return block(project, tick, "virtual material consumption failed: " + e.getMessage());
            }
            if (!world.place(project.dimension(), pos, target)) {
                try {
                    economy.ledger().add(resource, 1);
                    economy.ledger().reserve(resource, 1);
                    data.updateEconomy(economy);
                } catch (RuntimeException | EconomyDataException ignored) {
                }
                return block(project, tick, "block placement failed at " + pos.toShortString());
            }
            decrement(reserved, resource);
            consumed.merge(resource, 1, Integer::sum);
            index++;
            placed++;
            SettlementDevelopmentProject updated = project.withProgress(index, reserved, consumed,
                    SettlementDevelopmentProject.Status.CONSTRUCTING, tick,
                    "constructing " + index + "/" + blocks.size());
            data.updateEconomy(economy);
            data.updateDevelopmentProject(updated);
            project = updated;
        }
        if (index < blocks.size()) return project;
        return complete(project, definition, settlement, tick, economy, reserved);
    }

    private SettlementDevelopmentProject complete(SettlementDevelopmentProject project, BuildingDefinition definition,
            SettlementRecord settlement, long tick, SettlementEconomy economy, Map<ItemResource, Integer> reserved)
            throws SettlementDataException {
        if (project.plotId().isBlank()) {
            return block(project, tick, "PLOT_ASSIGNMENT_MISSING: cannot complete without CityPlanner plot ownership");
        }
        if (plotOwnedByOther(project.settlementId(), project.id(), project.plotId())) {
            return block(project, tick, "PLOT_OWNERSHIP_CONFLICT: plot " + project.plotId()
                    + " is claimed by another project");
        }
        if (definition.countsTowardSettlementBuildingCap()
                && buildingUsage(settlement.id()) > SettlementBuildingCap.limitFor(data, settlement.id())) {
            return block(project, tick, "settlement building cap exceeded at completion");
        }
        int width = definition.structure().size().getX();
        int depth = definition.structure().size().getZ();
        for (StructureBlueprint.BlockPlacement placement : definition.structure().blocks()) {
            int[] rotated = BlueprintRotation.rotateOffset(placement.x(), placement.y(), placement.z(), width, depth,
                    project.rotation());
            BlockPos pos = project.origin().offset(rotated[0], rotated[1], rotated[2]);
            if (!world.isChunkLoaded(project.dimension(), pos)) {
                SettlementDevelopmentProject updated = project.withMessage(tick,
                        "awaiting loaded chunk for final validation at " + pos.toShortString());
                data.updateDevelopmentProject(updated);
                return updated;
            }
            String target = BlueprintRotation.rotateState(placement.blockState(), project.rotation());
            if (StructureBlueprint.isAirState(target)) {
                BlockKind kind = world.kindAt(project.dimension(), pos);
                if (kind != BlockKind.AIR && kind != BlockKind.REPLACEABLE) {
                    return block(project, tick, "final validation failed at " + pos.toShortString());
                }
            } else if (!world.matchesAuthoredState(project.dimension(), pos, target)) {
                return block(project, tick, "final validation failed: block mismatch at " + pos.toShortString());
            }
        }
        // Release any unused reservations (for example recovery-safe leftovers); never consume twice.
        for (Map.Entry<ItemResource, Integer> entry : reserved.entrySet()) {
            if (entry.getValue() > 0) {
                try {
                    economy.ledger().release(entry.getKey(), entry.getValue());
                } catch (RuntimeException | EconomyDataException ignored) {
                }
            }
        }
        if (reserved.values().stream().anyMatch(v -> v > 0)) data.updateEconomy(economy);
        if (data.buildings().stream().noneMatch(b -> b.id().equals(project.id()))) {
            data.addBuilding(new BuildingInstance(project.id(), settlement.id(), definition.id(),
                    project.dimension(), project.origin(), tick, project.rotation()));
        }
        if (definition.isFarm() && data.farms().stream().noneMatch(farm -> farm.id().equals(project.id()))) {
            BlockPos output = project.origin().offset(BlueprintRotation.rotateOffset(
                    definition.farmSpec().outputOffset(), width, depth, project.rotation()));
            data.addFarm(new FarmRecord(project.id(), settlement.id(), definition.id(), project.dimension(),
                    project.origin(), output, FarmRecord.FarmStatus.INCOMPLETE, Map.of(), tick, project.rotation()));
        }
        SettlementDevelopmentProject completed = project.withProgress(project.blockIndex(), Map.of(), project.consumedResources(),
                SettlementDevelopmentProject.Status.COMPLETED, tick,
                "completed; registered building " + definition.id() + " at " + project.origin().toShortString());
        data.updateDevelopmentProject(completed);
        updateRequest(project.requestId(), SettlementDevelopmentRequest.Status.COMPLETED, completed.message());
        return completed;
    }

    private SettlementDevelopmentProject block(SettlementDevelopmentProject project, long tick, String reason) {
        try {
            SettlementDevelopmentProject blocked = project.withStatus(SettlementDevelopmentProject.Status.BLOCKED,
                    tick, reason);
            data.updateDevelopmentProject(blocked);
            updateRequest(project.requestId(), null, blocked.message());
            return blocked;
        } catch (SettlementDataException | RuntimeException e) {
            LOGGER.warn("Could not persist blocked state for development project {}: {}", project.id(), e.getMessage());
            return project;
        }
    }

    private SettlementDevelopmentProject cancelInternal(SettlementDevelopmentProject project, long tick,
            String reason) {
        try {
            releaseReservations(project);
            // Cancellation releases only this project's own plot claim.
            SettlementDevelopmentProject cancelled = project.withProgressAndPlot(project.blockIndex(), "",
                    Map.of(), project.consumedResources(), SettlementDevelopmentProject.Status.CANCELLED, tick, reason);
            data.updateDevelopmentProject(cancelled);
            updateRequest(project.requestId(), SettlementDevelopmentRequest.Status.CANCELLED, cancelled.message());
            return cancelled;
        } catch (SettlementDataException | RuntimeException e) {
            LOGGER.warn("Could not cancel development project {}: {}", project.id(), e.getMessage());
            return project;
        }
    }

    private void releaseReservations(SettlementDevelopmentProject project) {
        if (project.reservedResources().isEmpty()) return;
        SettlementEconomy economy = data.economy(project.settlementId()).orElse(null);
        if (economy == null || economy.ledger().isLocked()) return;
        for (Map.Entry<ItemResource, Integer> entry : project.reservedResources().entrySet()) {
            try {
                economy.ledger().release(entry.getKey(), entry.getValue());
            } catch (RuntimeException | EconomyDataException ignored) {
            }
        }
        try {
            data.updateEconomy(economy);
        } catch (SettlementDataException ignored) {
        }
    }

    public SettlementDevelopmentProject cancelProject(UUID projectId, long tick, String reason)
            throws SettlementDataException {
        SettlementDevelopmentProject project = data.developmentProject(projectId)
                .orElseThrow(() -> new SettlementDataException("unknown development project: " + projectId));
        if (project.status().isTerminal()) return project;
        return cancelInternal(project, Math.max(0L, tick), reason == null ? "cancelled" : reason);
    }

    public SettlementDevelopmentProject retryProject(UUID projectId, long tick) throws SettlementDataException {
        SettlementDevelopmentProject project = data.developmentProject(projectId)
                .orElseThrow(() -> new SettlementDataException("unknown development project: " + projectId));
        if (project.status() != SettlementDevelopmentProject.Status.BLOCKED) {
            throw new SettlementDataException("only BLOCKED projects can be retried");
        }
        if (com.newfrontiers.bootstrap.WorldBootstrapService.holdsDevelopment(project.settlementId())) {
            return block(project, Math.max(0L, tick), "world bootstrap preparation in progress");
        }
        boolean untouched = project.blockIndex() == 0 && project.consumedResources().isEmpty()
                && project.reservedResources().isEmpty();
        SettlementDevelopmentProject retried;
        if (untouched) {
            retried = new SettlementDevelopmentProject(project.id(), project.requestId(),
                    project.settlementId(), project.buildingId(), project.dimension(), BlockPos.ZERO, 0,
                    SettlementDevelopmentProject.Status.PROPOSED, 0, project.requiredResources(), Map.of(), Map.of(),
                    project.totalBlocks(), project.createdTick(), Math.max(tick, project.updatedTick()),
                    "retry requested");
        } else {
            // Partially constructed projects resume in place: keep origin, rotation, progress,
            // reservations and consumed accounting so no resource is charged twice and no
            // remaining reservation is orphaned.
            retried = project.withStatus(SettlementDevelopmentProject.Status.CONSTRUCTING,
                    Math.max(tick, project.updatedTick()), "retry resumes construction in place");
        }
        data.updateDevelopmentProject(retried);
        updateRequest(project.requestId(), SettlementDevelopmentRequest.Status.IN_PROGRESS, retried.message());
        return retried;
    }

    private void updateRequest(UUID requestId, SettlementDevelopmentRequest.Status status, String message) {
        if (requestId == null) return;
        SettlementDevelopmentRequest request = data.developmentRequest(requestId).orElse(null);
        if (request == null) return;
        SettlementDevelopmentRequest.Status next = status == null ? request.status() : status;
        try {
            data.updateDevelopmentRequest(new SettlementDevelopmentRequest(request.id(), request.settlementId(),
                    request.buildingId(), request.priority(), request.requestedTick(), next,
                    message == null ? request.message() : message));
        } catch (SettlementDataException ignored) {
        }
    }

    private static List<String> missingResources(SettlementEconomy economy, Map<ItemResource, Integer> required) {
        List<String> missing = new ArrayList<>();
        for (Map.Entry<ItemResource, Integer> entry : required.entrySet()) {
            long available = economy.ledger().available(entry.getKey());
            if (available < entry.getValue()) {
                missing.add(entry.getKey().itemId() + " need=" + entry.getValue() + " available=" + available);
            }
        }
        missing.sort(String::compareTo);
        return missing;
    }

    private static void decrement(Map<ItemResource, Integer> map, ItemResource resource) {
        int current = map.getOrDefault(resource, 0);
        if (current <= 1) map.remove(resource);
        else map.put(resource, current - 1);
    }

    private record PlotSearch(CityBlueprint.Plot plot, String reason, boolean deferred) {
        boolean found() {
            return plot != null;
        }
    }

    private record PlotCheck(boolean valid, boolean deferred, String reason) {
        static PlotCheck ok() { return new PlotCheck(true, false, ""); }
        static PlotCheck invalid(String reason) { return new PlotCheck(false, false, reason); }
        static PlotCheck deferred(String reason) { return new PlotCheck(false, true, reason); }
    }

    private record FootprintRect(int x, int z, int width, int depth) {
        boolean overlaps(BlockPos origin, int w, int d) {
            return origin.getX() < x + width && origin.getX() + w > x
                    && origin.getZ() < z + depth && origin.getZ() + d > z;
        }
    }

    private Optional<CityBlueprint> blueprint(UUID settlementId) {
        String raw = settlementId == null ? null : data.settlementBlueprintArchive(settlementId).orElse(null);
        if (raw == null) {
            blueprintCache.remove(settlementId);
            return Optional.empty();
        }
        BlueprintCache cached = blueprintCache.get(settlementId);
        if (cached != null && cached.raw() == raw) return Optional.ofNullable(cached.blueprint());
        CityBlueprint parsed = null;
        try {
            parsed = CityBlueprintArchive.fromJson(raw).currentBlueprint();
        } catch (RuntimeException e) {
            LOGGER.warn("Development construction could not read CityPlanner blueprint for {}: {}",
                    settlementId, e.getMessage());
        }
        blueprintCache.put(settlementId, new BlueprintCache(raw, parsed));
        return Optional.ofNullable(parsed);
    }

    private boolean plotCompatible(CityBlueprint.Plot plot, BuildingDefinition definition) {
        if (plot == null || plot.origin() == null || plot.footprint() == null || definition == null) return false;
        if (!definition.id().toString().equals(plot.buildingId())) return false;
        int rotation = Math.floorMod(plot.rotation(), 4);
        int w = definition.structure().size().getX(), h = definition.structure().size().getY(),
                d = definition.structure().size().getZ();
        int rw = BlueprintRotation.rotatedWidth(w, d, rotation);
        int rd = BlueprintRotation.rotatedDepth(w, d, rotation);
        if (plot.sizeX() != rw || plot.sizeZ() != rd || plot.sizeY() != h) return false;
        CityBlueprint.Box fp = plot.footprint();
        return fp.minX() == plot.origin().x() && fp.minZ() == plot.origin().z()
                && fp.minY() == plot.origin().y() && fp.width() == rw && fp.depth() == rd
                && (fp.maxY() - fp.minY() + 1) == h;
    }

    private boolean plotOwnedByOther(UUID settlementId, UUID projectId, String plotId) {
        if (plotId == null || plotId.isBlank()) return false;
        for (SettlementDevelopmentProject project : data.developmentProjectsForSettlement(settlementId)) {
            if (project.id().equals(projectId)) continue;
            if (project.status() == SettlementDevelopmentProject.Status.CANCELLED) continue;
            if (plotId.equals(project.plotId())) return true;
        }
        return false;
    }

    private boolean plotHasCompletedOrLegacyStructure(CityBlueprint.Plot plot, SettlementRecord settlement) {
        if (plot == null || plot.footprint() == null) return true;
        int minX = plot.footprint().minX(), minZ = plot.footprint().minZ();
        int width = plot.footprint().width(), depth = plot.footprint().depth();
        for (BuildingInstance building : data.buildings()) {
            if (!building.dimension().equals(settlement.dimension())) continue;
            int[] size = buildingFootprint(building.buildingId());
            int w = BlueprintRotation.rotatedWidth(size[0], size[1], building.rotation());
            int d = BlueprintRotation.rotatedDepth(size[0], size[1], building.rotation());
            if (rectanglesOverlap(minX, minZ, width, depth, building.origin().getX(), building.origin().getZ(), w, d)) {
                return true;
            }
        }
        for (ConstructionProject project : data.projects()) {
            if (!project.dimension().equals(settlement.dimension())) continue;
            if (project.status() == ProjectStatus.CANCELLED || project.status() == ProjectStatus.FAILED) continue;
            int[] size = buildingFootprint(project.buildingId());
            int w = BlueprintRotation.rotatedWidth(size[0], size[1], project.rotation());
            int d = BlueprintRotation.rotatedDepth(size[0], size[1], project.rotation());
            if (rectanglesOverlap(minX, minZ, width, depth, project.origin().getX(), project.origin().getZ(), w, d)) {
                return true;
            }
        }
        return false;
    }

    private static boolean rectanglesOverlap(int ax, int az, int aw, int ad, int bx, int bz, int bw, int bd) {
        return ax < bx + bw && ax + aw > bx && az < bz + bd && az + ad > bz;
    }

    private PlotSearch searchCompatiblePlot(SettlementDevelopmentProject project, BuildingDefinition definition,
            SettlementRecord settlement, CityBlueprint blueprint, SiteWorld siteWorld, String restrictPlotId) {
        List<CityBlueprint.Plot> plots = new ArrayList<>();
        if (blueprint.barn() != null) plots.add(blueprint.barn());
        plots.addAll(blueprint.plots());
        plots.addAll(blueprint.productionPlots());
        plots.sort(Comparator.comparing(CityBlueprint.Plot::id));
        boolean anyCompatible = false;
        boolean anyDeferred = false;
        String failure = null;
        String deferredReason = null;
        for (CityBlueprint.Plot plot : plots) {
            if (restrictPlotId != null && !restrictPlotId.equals(plot.id())) continue;
            if (!plotCompatible(plot, definition)) continue;
            anyCompatible = true;
            if (plotOwnedByOther(project.settlementId(), project.id(), plot.id())) continue;
            if (plotHasCompletedOrLegacyStructure(plot, settlement)) continue;
            PlotCheck check = validatePlotSite(project, definition, settlement, blueprint, plot, siteWorld);
            if (check.deferred()) {
                anyDeferred = true;
                deferredReason = check.reason();
                continue;
            }
            if (!check.valid()) {
                if (failure == null) failure = check.reason();
                continue;
            }
            return new PlotSearch(plot, "", false);
        }
        if (anyDeferred) {
            return new PlotSearch(null, deferredReason == null ? "awaiting loaded chunks for compatible plot"
                    : deferredReason, true);
        }
        String reason;
        if (!anyCompatible) reason = "no compatible plots reserved for " + definition.id();
        else if (failure != null) reason = failure;
        else reason = "no available compatible plot for " + definition.id() + " (all owned or occupied)";
        return new PlotSearch(null, reason, false);
    }

    private PlotCheck validatePlotSite(SettlementDevelopmentProject project, BuildingDefinition definition,
            SettlementRecord settlement, CityBlueprint blueprint, CityBlueprint.Plot plot, SiteWorld siteWorld) {
        BlockPos origin = new BlockPos(plot.origin().x(), plot.origin().y(), plot.origin().z());
        int width = plot.sizeX(), height = plot.sizeY(), depth = plot.sizeZ();
        // Identity-based exemption: only this project's own assigned plot id is excluded from obstacles.
        List<FootprintRect> obstacles = occupancyRects(project, blueprint, plot.id());
        if (footprintOverlaps(origin, width, depth, obstacles)) {
            return PlotCheck.invalid("no valid construction site: footprint overlaps another structure, reservation, "
                    + "or project on plot " + plot.id());
        }
        if (!chunksLoadedForFootprint(project.dimension(), origin, width, depth)) {
            return PlotCheck.deferred("awaiting loaded chunks for plot " + plot.id());
        }
        if (!SiteSelector.validate(origin, new Vec3i(width, height, depth), definition.placementPolicy(), siteWorld)) {
            return PlotCheck.invalid("no valid construction site: terrain/ground-support/fluid/placement validation "
                    + "failed on plot " + plot.id());
        }
        return PlotCheck.ok();
    }

    private boolean chunksLoadedForFootprint(ResourceKey<Level> dimension, BlockPos origin, int width, int depth) {
        if (!world.isChunkLoaded(dimension, origin)) return false;
        int minChunkX = origin.getX() >> 4, maxChunkX = (origin.getX() + width - 1) >> 4;
        int minChunkZ = origin.getZ() >> 4, maxChunkZ = (origin.getZ() + depth - 1) >> 4;
        for (int cx = minChunkX; cx <= maxChunkX; cx++) {
            for (int cz = minChunkZ; cz <= maxChunkZ; cz++) {
                if (!world.isChunkLoaded(dimension, new BlockPos(cx << 4, origin.getY(), cz << 4))) return false;
            }
        }
        return true;
    }

    private SettlementDevelopmentProject adoptLegacyPlot(SettlementDevelopmentProject project,
            SettlementRecord settlement, long tick) {
        CityBlueprint blueprint = blueprint(settlement.id()).orElse(null);
        BuildingDefinition definition = registry.get(project.buildingId()).orElse(null);
        CityBlueprint.Plot match = null;
        boolean ambiguous = false;
        if (blueprint != null) {
            List<CityBlueprint.Plot> plots = new ArrayList<>();
            if (blueprint.barn() != null) plots.add(blueprint.barn());
            plots.addAll(blueprint.plots());
            plots.addAll(blueprint.productionPlots());
            for (CityBlueprint.Plot plot : plots) {
                if (definition != null) {
                    if (!plotCompatible(plot, definition)) continue;
                    if (Math.floorMod(plot.rotation(), 4) != Math.floorMod(project.rotation(), 4)) continue;
                    if (plot.origin().x() != project.origin().getX()
                            || plot.origin().y() != project.origin().getY()
                            || plot.origin().z() != project.origin().getZ()) continue;
                } else if (!(plot.buildingId().equals(project.buildingId().toString())
                        && Math.floorMod(plot.rotation(), 4) == Math.floorMod(project.rotation(), 4)
                        && plot.origin().x() == project.origin().getX()
                        && plot.origin().y() == project.origin().getY()
                        && plot.origin().z() == project.origin().getZ())) {
                    continue;
                }
                if (!plotOwnedByOther(project.settlementId(), project.id(), plot.id())) {
                    if (match != null) { ambiguous = true; break; }
                    match = plot;
                }
            }
        }
        if (match != null && !ambiguous) {
            try {
                String adoptedMessage = "adopted existing CityPlanner plot " + match.id() + " for legacy project";
                SettlementDevelopmentProject adopted = project.withPlotId(match.id(), tick, adoptedMessage);
                if (project.status() == SettlementDevelopmentProject.Status.BLOCKED
                        && (project.blockIndex() > 0 || !project.reservedResources().isEmpty())) {
                    adopted = adopted.withStatus(SettlementDevelopmentProject.Status.CONSTRUCTING, tick,
                            adoptedMessage + "; resuming construction");
                }
                data.updateDevelopmentProject(adopted);
                return adopted;
            } catch (SettlementDataException e) {
                LOGGER.warn("Could not adopt CityPlanner plot for legacy project {}: {}", project.id(), e.getMessage());
            }
        }
        String reason = "LEGACY_PLOT_ASSIGNMENT_UNRESOLVED: " + (blueprint == null ? "no blueprint archive"
                : ambiguous ? "ambiguous matching plots" : "no matching unassigned CityPlanner plot")
                + " for legacy project origin " + project.origin().toShortString();
        try {
            SettlementDevelopmentProject blocked = project.status() == SettlementDevelopmentProject.Status.BLOCKED
                    ? project.withMessage(tick, reason) : project.withStatus(
                            SettlementDevelopmentProject.Status.BLOCKED, tick, reason);
            data.updateDevelopmentProject(blocked);
            updateRequest(project.requestId(), null, reason);
            return blocked;
        } catch (SettlementDataException | RuntimeException e) {
            LOGGER.warn("Could not persist unresolved legacy plot assignment for project {}: {}",
                    project.id(), e.getMessage());
            return project;
        }
    }

    /** Read-only lifecycle diagnosis for one settlement (used by the debug command). */
    public List<String> diagnoseSettlement(SettlementRecord settlement) {
        List<String> out = new ArrayList<>();
        if (settlement == null) return List.of("null settlement");
        out.add("settlement=" + settlement.name() + " id=" + settlement.id() + " dim="
                + settlement.dimension().location() + " center=" + settlement.center().toShortString()
                + " stage=" + settlement.stage().id());
        List<SettlementDevelopmentProject> projects = data.developmentProjectsForSettlement(settlement.id()).stream()
                .sorted(Comparator.comparing(p -> p.id().toString())).toList();
        CityBlueprint blueprint = blueprint(settlement.id()).orElse(null);
        if (blueprint == null) {
            out.add("blueprint=missing");
        } else {
            int reserved = blueprint.capacity() == null ? 0 : blueprint.capacity().totalReserved();
            out.add("blueprint=present revision=" + blueprint.revision() + " status=" + blueprint.status()
                    + " plots=" + blueprint.plots().size() + "+" + blueprint.productionPlots().size()
                    + " totalReserved=" + reserved);
            List<CityBlueprint.Plot> plots = new ArrayList<>();
            if (blueprint.barn() != null) plots.add(blueprint.barn());
            plots.addAll(blueprint.plots());
            plots.addAll(blueprint.productionPlots());
            plots.sort(Comparator.comparing(CityBlueprint.Plot::id));
            for (CityBlueprint.Plot plot : plots) {
                SettlementDevelopmentProject owner = null;
                for (SettlementDevelopmentProject p : projects) {
                    if (p.status() != SettlementDevelopmentProject.Status.CANCELLED
                            && plot.id().equals(p.plotId())) { owner = p; break; }
                }
                String state;
                if (owner != null) {
                    state = (owner.status() == SettlementDevelopmentProject.Status.COMPLETED ? "COMPLETED"
                            : "ASSIGNED") + ":" + owner.id() + ":" + owner.status();
                } else if (plotHasCompletedOrLegacyStructure(plot, settlement)) {
                    state = "OCCUPIED_BY_STRUCTURE";
                } else {
                    state = "AVAILABLE";
                }
                out.add("plot " + plot.id() + " kind=" + plot.kind() + " building=" + plot.buildingId()
                        + " origin=" + plot.origin().x() + "," + plot.origin().y() + "," + plot.origin().z()
                        + " rotation=" + plot.rotation() + " size=" + plot.sizeX() + "x" + plot.sizeY() + "x"
                        + plot.sizeZ() + " state=" + state);
            }
        }
        long active = projects.stream().filter(p -> p.status().isActive()).count();
        long blocked = projects.stream().filter(p -> p.status() == SettlementDevelopmentProject.Status.BLOCKED).count();
        long completed = projects.stream().filter(p -> p.status() == SettlementDevelopmentProject.Status.COMPLETED).count();
        long cancelled = projects.stream().filter(p -> p.status() == SettlementDevelopmentProject.Status.CANCELLED).count();
        out.add("projects count=" + projects.size() + " active=" + active + " blocked=" + blocked
                + " completed=" + completed + " cancelled=" + cancelled);
        List<SettlementDevelopmentRequest> requests = data.developmentRequests().stream()
                .filter(r -> r.settlementId().equals(settlement.id()))
                .sorted(Comparator.comparing(r -> r.id().toString())).toList();
        Map<String, Integer> requestCounts = new LinkedHashMap<>();
        for (SettlementDevelopmentRequest request : requests) {
            requestCounts.merge(request.status().name(), 1, Integer::sum);
            if (request.status() == SettlementDevelopmentRequest.Status.PENDING
                    || request.status() == SettlementDevelopmentRequest.Status.APPROVED
                    || request.status() == SettlementDevelopmentRequest.Status.IN_PROGRESS) {
                SettlementDevelopmentProject linked = data.developmentProjectForRequest(request.id()).orElse(null);
                boolean slotBlocking = linked == null || blocksSchedulerSlot(linked);
                if (slotBlocking) {
                    out.add("slotBlockingRequest " + request.id() + " building=" + request.buildingId()
                            + " status=" + request.status() + " project="
                            + (linked == null ? "none" : linked.status().name()));
                }
            }
        }
        out.add("requests count=" + requests.size() + " byStatus=" + requestCounts);
        for (SettlementDevelopmentProject p : projects) {
            if (out.size() > 160) {
                out.add("... project output truncated ...");
                break;
            }
            out.add("project " + p.id() + " building=" + p.buildingId() + " status=" + p.status()
                    + " plot=" + (p.plotId().isBlank() ? "none" : p.plotId())
                    + " origin=" + p.origin().toShortString() + " rotation=" + p.rotation()
                    + " progress=" + p.blockIndex() + "/" + p.totalBlocks()
                    + " reserved=" + p.reservedResources() + " consumed=" + p.consumedResources()
                    + " message=" + p.message());
        }
        SettlementEconomy economy = data.economy(settlement.id()).orElse(null);
        if (economy != null) {
            out.add("ledger locked=" + economy.ledger().isLocked() + " balances=" + economy.ledger().balances()
                    + " reservations=" + economy.ledger().reservations());
        }
        return out;
    }

    private List<FootprintRect> occupancyRects(SettlementDevelopmentProject currentProject, CityBlueprint blueprint,
            String exemptPlotId) {
        List<FootprintRect> rects = new ArrayList<>();
        ResourceKey<Level> dimension = currentProject.dimension();
        for (BuildingInstance building : data.buildings()) {
            if (!building.dimension().equals(dimension)) continue;
            if (building.id().equals(currentProject.id())) continue; // own completed structure identity
            int[] size = buildingFootprint(building.buildingId());
            rects.add(new FootprintRect(building.origin().getX(), building.origin().getZ(),
                    BlueprintRotation.rotatedWidth(size[0], size[1], building.rotation()),
                    BlueprintRotation.rotatedDepth(size[0], size[1], building.rotation())));
        }
        for (ConstructionProject project : data.projects()) {
            if (!project.dimension().equals(dimension) || project.status().isTerminal()) continue;
            int[] size = buildingFootprint(project.buildingId());
            rects.add(new FootprintRect(project.origin().getX(), project.origin().getZ(),
                    BlueprintRotation.rotatedWidth(size[0], size[1], project.rotation()),
                    BlueprintRotation.rotatedDepth(size[0], size[1], project.rotation())));
        }
        for (SettlementDevelopmentProject other : data.developmentProjects()) {
            if (other.id().equals(currentProject.id()) || !other.dimension().equals(dimension)) continue;
            if (other.status() == SettlementDevelopmentProject.Status.CANCELLED) continue;
            if (other.status() == SettlementDevelopmentProject.Status.PROPOSED
                    || other.status() == SettlementDevelopmentProject.Status.APPROVED) continue;
            if (other.origin().equals(BlockPos.ZERO)) continue;
            boolean untouchedBlocked = other.status() == SettlementDevelopmentProject.Status.BLOCKED
                    && other.blockIndex() == 0 && other.consumedResources().isEmpty()
                    && (other.plotId() == null || other.plotId().isBlank());
            if (untouchedBlocked) continue;
            int[] size = buildingFootprint(other.buildingId());
            rects.add(new FootprintRect(other.origin().getX(), other.origin().getZ(),
                    BlueprintRotation.rotatedWidth(size[0], size[1], other.rotation()),
                    BlueprintRotation.rotatedDepth(size[0], size[1], other.rotation())));
        }
        if (blueprint != null) {
            List<CityBlueprint.Plot> plots = new ArrayList<>();
            if (blueprint.barn() != null) plots.add(blueprint.barn());
            plots.addAll(blueprint.plots());
            plots.addAll(blueprint.productionPlots());
            for (CityBlueprint.Plot plot : plots) {
                if (plot == null || plot.footprint() == null) continue;
                // Identity-based exemption: exclude only this project's own assigned plot id.
                if (exemptPlotId != null && exemptPlotId.equals(plot.id())) continue;
                rects.add(new FootprintRect(plot.footprint().minX(), plot.footprint().minZ(),
                        plot.footprint().width(), plot.footprint().depth()));
            }
        }
        for (SettlementRecord other : data.settlements()) {
            if (other.id().equals(currentProject.settlementId()) || !other.dimension().equals(dimension)) continue;
            rects.add(new FootprintRect(other.center().getX(), other.center().getZ(), 1, 1));
        }
        return rects;
    }

    private static boolean footprintOverlaps(BlockPos origin, int width, int depth,
            List<FootprintRect> occupiedRects) {
        if (origin == null) return true;
        for (FootprintRect rect : occupiedRects) {
            if (rect.overlaps(origin, width, depth)) return true;
        }
        return false;
    }

    private int[] buildingFootprint(ResourceLocation buildingId) {
        BuildingDefinition def = buildingId == null ? null : registry.get(buildingId).orElse(null);
        if (def == null) return new int[] {1, 1};
        return new int[] {def.structure().size().getX(), def.structure().size().getZ()};
    }

    private SettlementDevelopmentProject blockAndReleasePlot(SettlementDevelopmentProject project,
            SettlementRecord settlement, long tick, String reason) {
        try {
            SettlementDevelopmentProject released = project.withClaimReleased(settlement.center(), 0,
                    SettlementDevelopmentProject.Status.BLOCKED, tick, reason);
            data.updateDevelopmentProject(released);
            updateRequest(project.requestId(), null, reason);
            return released;
        } catch (SettlementDataException | RuntimeException e) {
            LOGGER.warn("Could not release plot claim for development project {}: {}", project.id(), e.getMessage());
            return block(project, tick, reason);
        }
    }

    /**
     * A permanently or plot-blocked project must not monopolize a settlement's autonomous
     * development slot; resource-shortage and temporary-deferral blocks do wait for retry.
     */
    private static boolean blocksSchedulerSlot(SettlementDevelopmentProject project) {
        if (project == null) return false;
        if (project.status().isActive()) return true;
        if (project.status() != SettlementDevelopmentProject.Status.BLOCKED) return false;
        if (!isRetryableBlock(project)) return false;
        String message = project.message() == null ? "" : project.message();
        return !message.startsWith(REASON_NO_PLOT);
    }

    private static boolean isRetryableBlock(SettlementDevelopmentProject project) {
        if (project == null || project.status() != SettlementDevelopmentProject.Status.BLOCKED) return false;
        String message = project.message() == null ? "" : project.message();
        return message.startsWith("insufficient resources")
                || message.startsWith(REASON_NO_PLOT)
                || message.startsWith("plot allocation deferred")
                || message.startsWith("settlement center chunk")
                || message.startsWith("no valid loaded construction site found within ");
    }

    /**
     * Bounded reason-aware retry pass: wakes retryable BLOCKED projects only after the cooldown and
     * only when a cheap pre-flight shows the blocking condition may have changed.
     */
    public int retryEligibleBlocked(long tick, int maxRetries) {
        if (!data.isWritable() || maxRetries <= 0) return 0;
        List<SettlementDevelopmentProject> blocked = data.developmentProjects().stream()
                .filter(SettlementDevelopmentConstructionService::isRetryableBlock)
                .sorted(Comparator.comparing(p -> p.id().toString()))
                .toList();
        int retried = 0;
        for (SettlementDevelopmentProject project : blocked) {
            Long last = retryEvaluatedAt.get(project.id());
            // Session-local cooldown: survives session-clock reset safely (first pass after restart
            // evaluates once) while preventing per-pass retry storms or expansion loops.
            if (last != null && tick >= last && tick - last < AUTO_RETRY_COOLDOWN_TICKS) continue;
            if (retried >= maxRetries) break;
            retryEvaluatedAt.put(project.id(), tick);
            try {
                if (!retryPrerequisitesMet(project)) continue;
                retryProject(project.id(), tick);
                retried++;
            } catch (SettlementDataException | RuntimeException e) {
                LOGGER.debug("Auto-retry skipped for development project {}: {}", project.id(), e.getMessage());
            }
        }
        return retried;
    }

    private boolean retryPrerequisitesMet(SettlementDevelopmentProject project) {
        String message = project.message() == null ? "" : project.message();
        SettlementRecord settlement = data.get(project.settlementId()).orElse(null);
        if (settlement == null || data.isSettlementLiquidating(project.settlementId())
                || data.isSettlementDestroyed(project.settlementId()) || !data.isSettlementActive(settlement.id())) {
            return false;
        }
        if (com.newfrontiers.bootstrap.WorldBootstrapService.holdsDevelopment(project.settlementId())) {
            return false;
        }
        if (message.startsWith("insufficient resources")) {
            SettlementEconomy economy = data.economy(project.settlementId()).orElse(null);
            if (economy == null || economy.ledger().isLocked()) return false;
            if (project.blockIndex() > 0 || !project.reservedResources().isEmpty()) return true;
            return missingResources(economy, project.requiredResources()).isEmpty();
        }
        if (message.startsWith(REASON_NO_PLOT)) {
            // A persistence failure recorded under the old blocked reason is re-evaluated once the
            // archive bound handling changes; ordinary NO_PLOT waits for a constructible plot.
            if (message.contains("expansion persistence failed")) return true;
            BuildingDefinition definition = registry.get(project.buildingId()).orElse(null);
            if (definition == null) return false;
            CityBlueprint blueprint = blueprint(project.settlementId()).orElse(null);
            if (blueprint == null) return false;
            SiteWorld siteWorld = new WorldSiteView(project.dimension(), List.of(), settlement.center());
            return searchCompatiblePlot(project, definition, settlement, blueprint, siteWorld, null).found();
        }
        if (message.startsWith("no valid loaded construction site found within ")) {
            return true; // one bounded re-evaluation of a pre-plot-selection legacy block
        }
        if (message.startsWith("plot allocation deferred") || message.startsWith("settlement center chunk")) {
            ServerLevel level = server == null ? null : server.getLevel(project.dimension());
            if (level == null || !level.isLoaded(settlement.center())) return false;
            CityBlueprint blueprint = blueprint(project.settlementId()).orElse(null);
            if (blueprint != null && blueprint.envelope() != null) {
                CityBlueprint.Envelope envelope = blueprint.envelope();
                int probeY = blueprint.anchor() == null ? settlement.center().getY() : blueprint.anchor().y();
                for (int cx = (envelope.minX() >> 4); cx <= (envelope.maxX() >> 4); cx++) {
                    for (int cz = (envelope.minZ() >> 4); cz <= (envelope.maxZ() >> 4); cz++) {
                        if (!level.isLoaded(new BlockPos(cx << 4, probeY, cz << 4))) return false;
                    }
                }
            }
            return true;
        }
        return false;
    }

    /** Static hook used by destruction boundary to cancel active projects and release reservations. */
    public static void cancelActiveForSettlement(NewFrontiersWorldData data, UUID settlementId, long tick,
            String reason) {
        if (data == null || settlementId == null) return;
        for (SettlementDevelopmentProject project : data.developmentProjectsForSettlement(settlementId)) {
            if (project.status().isTerminal()) continue;
            SettlementEconomy economy = data.economy(settlementId).orElse(null);
            if (economy != null && !economy.ledger().isLocked()) {
                for (Map.Entry<ItemResource, Integer> entry : project.reservedResources().entrySet()) {
                    try {
                        economy.ledger().release(entry.getKey(), entry.getValue());
                    } catch (RuntimeException | EconomyDataException ignored) {
                    }
                }
                try {
                    data.updateEconomy(economy);
                } catch (SettlementDataException ignored) {
                }
            }
            try {
                SettlementDevelopmentProject cancelled = project.withProgressAndPlot(project.blockIndex(), "",
                        Map.of(), project.consumedResources(), SettlementDevelopmentProject.Status.CANCELLED,
                        Math.max(0L, tick), reason == null ? "settlement destruction" : reason);
                data.updateDevelopmentProject(cancelled);
                SettlementDevelopmentRequest request = project.requestId() == null ? null
                        : data.developmentRequest(project.requestId()).orElse(null);
                if (request != null) {
                    data.updateDevelopmentRequest(new SettlementDevelopmentRequest(request.id(),
                            request.settlementId(), request.buildingId(), request.priority(), request.requestedTick(),
                            SettlementDevelopmentRequest.Status.CANCELLED, cancelled.message()));
                }
            } catch (SettlementDataException | RuntimeException ignored) {
            }
        }
    }

    private final class WorldSiteView implements SiteWorld {
        private final ResourceKey<Level> dimension;
        private final List<BlockPos> occupied;
        private final BlockPos center;

        WorldSiteView(ResourceKey<Level> dimension, List<BlockPos> occupied, BlockPos center) {
            this.dimension = dimension;
            this.occupied = List.copyOf(occupied);
            this.center = center;
        }

        @Override
        public BlockKind kindAt(BlockPos pos) {
            return world.kindAt(dimension, pos);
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

        @Override
        public int groundY(int x, int z, int minY, int maxY) {
            int top = Math.min(maxY, maxBuildHeight() - 1);
            int bottom = Math.max(minY, minBuildHeight());
            for (int y = top; y >= bottom; y--) {
                BlockPos pos = new BlockPos(x, y, z);
                BlockKind kind = kindAt(pos);
                if (kind == BlockKind.UNLOADED) return Integer.MIN_VALUE;
                if (kind == BlockKind.AIR || kind == BlockKind.REPLACEABLE) continue;
                if (kind == BlockKind.SOLID && world.isNaturalClearable(dimension, pos)) continue;
                return y;
            }
            return Integer.MIN_VALUE;
        }
    }
}
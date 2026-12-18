// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.infrastructure;

import com.newfrontiers.construction.BlockKind;
import com.newfrontiers.construction.ConstructionWorld;
import com.newfrontiers.construction.MaterialStore;
import com.newfrontiers.construction.PlacementPolicy;
import com.newfrontiers.construction.ServerConstructionWorld;
import com.newfrontiers.construction.SiteSelector;
import com.newfrontiers.construction.SiteWorld;
import com.newfrontiers.construction.StructureBlueprint;
import com.newfrontiers.core.config.NewFrontiersConfig;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.logistics.NetworkConnection;
import com.newfrontiers.logistics.NetworkService;
import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.logistics.WaypointService;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Server-side autonomous infrastructure coordinator.
 *
 * <p>It evaluates durable needs, generates deduplicated projects, selects bounded sites, resolves a
 * real local material container, assigns administrative workers, executes real block placement
 * through {@link InfrastructureExecutor}, validates the finished structure, and only then creates a
 * persistent operational infrastructure record plus waypoint/network integration.</p>
 *
 * <p>No remote material delivery, virtual transport, player-structure replacement or chunk
 * force-loading is implemented.</p>
 */
public final class InfrastructureService {
    private static final Logger LOGGER = LoggerFactory.getLogger(InfrastructureService.class);
    private static final int STORAGE_SEARCH_RADIUS = 8;
    private static final int OCCUPIED_RADIUS = 6;

    private static InfrastructureService current;

    private final NewFrontiersWorldData data;
    private final ConstructionWorld world;
    private final InfrastructureRegistry registry;
    private final WaypointService waypoints;
    private final NetworkService network;
    private final SimulationScheduler scheduler;
    private final InfrastructureExecutor executor = new InfrastructureExecutor();

    private LongSupplier clock = () -> 0L;
    private boolean active = true;
    private int maxActiveProjects = 8;
    private int siteRadius = 24;
    private int siteStep = 4;
    private int siteMaxCandidates = 256;

    private InfrastructureService(NewFrontiersWorldData data, ConstructionWorld world,
            InfrastructureRegistry registry, WaypointService waypoints, NetworkService network,
            SimulationScheduler scheduler) {
        this.data = data;
        this.world = world;
        this.registry = registry;
        this.waypoints = waypoints;
        this.network = network;
        this.scheduler = scheduler;
    }

    public static InfrastructureService start(SettlementService settlements, SimulationScheduler scheduler,
            MinecraftServer server, WaypointService waypoints, NetworkService network) {
        InfrastructureService service = new InfrastructureService(settlements.worldData(),
                new ServerConstructionWorld(server), InfrastructureRegistry.current(), waypoints, network,
                scheduler)
                .withClock(() -> com.newfrontiers.core.simulation.SimulationClock.ticksThisSession())
                .withLimits(NewFrontiersConfig.INFRASTRUCTURE_MAX_ACTIVE_PROJECTS.get(),
                        NewFrontiersConfig.SITE_SEARCH_RADIUS.get(),
                        NewFrontiersConfig.SITE_SEARCH_STEP.get(),
                        NewFrontiersConfig.SITE_MAX_CANDIDATES.get());
        current = service;
        service.schedule();
        LOGGER.info("Infrastructure service ready: {} definition(s), {} project(s), {} record(s)",
                service.registry.definitions().size(), service.data.infrastructureProjects().size(),
                service.data.infrastructureRecords().size());
        return service;
    }

    public static InfrastructureService forData(NewFrontiersWorldData data, ConstructionWorld world,
            InfrastructureRegistry registry, WaypointService waypoints, NetworkService network) {
        InfrastructureService service = new InfrastructureService(data, world, registry, waypoints, network, null);
        current = service;
        return service;
    }

    public static Optional<InfrastructureService> current() {
        return Optional.ofNullable(current);
    }

    public static void clear() {
        current = null;
    }

    public InfrastructureService withClock(LongSupplier clock) {
        this.clock = clock == null ? () -> 0L : clock;
        return this;
    }

    public InfrastructureService withLimits(int maxActiveProjects, int siteRadius, int siteStep,
            int siteMaxCandidates) {
        this.maxActiveProjects = Math.max(1, maxActiveProjects);
        this.siteRadius = Math.max(1, Math.min(128, siteRadius));
        this.siteStep = Math.max(1, Math.min(32, siteStep));
        this.siteMaxCandidates = Math.max(1, Math.min(4096, siteMaxCandidates));
        return this;
    }

    public long now() {
        return Math.max(0L, clock.getAsLong());
    }

    public void stop() {
        active = false;
        current = null;
    }

    public NewFrontiersWorldData data() {
        return data;
    }

    public InfrastructureRegistry registry() {
        return registry;
    }

    private void schedule() {
        if (!active || scheduler == null) {
            return;
        }
        scheduler.scheduleUnique(NewFrontiersConfig.INFRASTRUCTURE_INTERVAL_TICKS.get(), 12,
                "infrastructure:tick", this::tick);
    }

    private void tick() {
        if (!active) {
            return;
        }
        try {
            processOnce(NewFrontiersConfig.INFRASTRUCTURE_NEEDS_PER_BATCH.get(),
                    NewFrontiersConfig.INFRASTRUCTURE_PROJECTS_PER_BATCH.get(),
                    NewFrontiersConfig.INFRASTRUCTURE_BLOCKS_PER_BATCH.get());
        } catch (RuntimeException e) {
            LOGGER.error("Infrastructure batch failed", e);
        } finally {
            schedule();
        }
    }

    public PassResult processOnce(int maxNeeds, int maxProjects, int maxBlocks) {
        int generated = generateNeedsOnce(maxNeeds);
        List<InfrastructureNeed> needs = evaluateNeeds();
        int evaluated = needs.size();
        int processed = 0;
        int placed = 0;
        List<InfrastructureProject> projects = data.infrastructureProjects().stream()
                .filter(project -> !project.status().isTerminal())
                .filter(project -> project.status() != InfrastructureProjectStatus.PAUSED)
                .sorted(Comparator.comparingLong(InfrastructureProject::lastProcessedTick)
                        .thenComparingInt(InfrastructureProject::priority)
                        .thenComparingLong(InfrastructureProject::createdTick)
                        .thenComparing(project -> project.id().toString()))
                .limit(Math.max(1, maxProjects))
                .toList();
        for (InfrastructureProject project : projects) {
            try {
                StepOutcome outcome = advanceInternal(project, maxBlocks);
                data.updateInfrastructureProject(outcome.project().withLastProcessed(now()));
                processed++;
                placed += outcome.placed();
            } catch (SettlementDataException | RuntimeException e) {
                LOGGER.error("Could not advance infrastructure project {}", project.id(), e);
            }
        }
        return new PassResult(evaluated, generated, processed, placed);
    }

    public int generateNeedsOnce(int maxNeeds) {
        int generated = 0;
        for (InfrastructureNeed need : evaluateNeeds()) {
            if (generated >= Math.max(0, maxNeeds)) {
                break;
            }
            if (!need.actionable() || need.definitionId() == null) {
                continue;
            }
            try {
                createProject(need.settlementId(), need.definitionId());
                generated++;
            } catch (SettlementDataException | RuntimeException e) {
                LOGGER.debug("Could not generate infrastructure need {}: {}", need.key(), e.getMessage());
            }
        }
        return generated;
    }

    public List<InfrastructureNeed> evaluateNeeds() {
        return InfrastructureNeeds.evaluate(data, registry, maxActiveProjects);
    }

    public List<InfrastructureNeed> needs() {
        return evaluateNeeds();
    }

    public InfrastructureProject createProject(UUID settlementId, ResourceLocation definitionId)
            throws SettlementDataException {
        SettlementRecord settlement = data.get(settlementId)
                .orElseThrow(() -> new SettlementDataException("unknown settlement: " + settlementId));
        InfrastructureDefinition definition = registry.get(definitionId)
                .orElseThrow(() -> new SettlementDataException("unknown infrastructure definition: "
                        + definitionId));
        ResourceLocation culture = ResourceLocation.tryParse(settlement.cultureId());
        ResourceLocation bloc = ResourceLocation.tryParse(settlement.blocId());
        if (!definition.isCompatible(culture, bloc)) {
            throw new SettlementDataException("infrastructure is not compatible with the settlement culture/bloc");
        }
        if (definition.requiredStage().ordinal() > settlement.stage().ordinal()) {
            throw new SettlementDataException("infrastructure requires stage "
                    + definition.requiredStage().id() + " but settlement is " + settlement.stage().id());
        }
        long activeCount = data.infrastructureProjects().stream()
                .filter(project -> !project.status().isTerminal()).count();
        if (activeCount >= maxActiveProjects) {
            throw new SettlementDataException("active infrastructure project limit reached");
        }
        boolean duplicate = data.infrastructureProjects().stream()
                .filter(project -> project.settlementId().equals(settlementId))
                .filter(project -> project.definitionId().equals(definitionId))
                .anyMatch(project -> !project.status().isTerminal());
        if (duplicate) {
            throw new SettlementDataException("an active project already builds " + definitionId);
        }
        long existing = data.infrastructureRecords().stream()
                .filter(record -> record.settlementId().equals(settlementId))
                .filter(record -> record.definitionId().equals(definitionId))
                .filter(record -> record.status() != InfrastructureStatus.DECOMMISSIONED)
                .count();
        if (existing >= definition.maxPerSettlement()) {
            throw new SettlementDataException("settlement already has the maximum number of "
                    + definitionId);
        }
        if (definition.minWorkers() > 0 && data.npcsForSettlement(settlementId).stream()
                .noneMatch(npc -> npc.isAlive() && npc.isResident())) {
            LOGGER.info("Infrastructure {} for settlement {} will wait for workers",
                    definitionId, settlementId);
        }

        long tick = now();
        InfrastructureProject project = new InfrastructureProject(UUID.randomUUID(), settlementId,
                definition.id(), definition.version(), definition.category(), settlement.dimension(),
                null, null, InfrastructureProjectStatus.PROPOSED, 0, 0, definition.materials(), Map.of(),
                definition.minWorkers(), -1, null, tick, tick, 0L,
                "project proposed; site, materials and workers are evaluated before construction", definition.priority());
        project = prepareProject(project, definition, settlement, tick);
        data.addInfrastructureProject(project);
        LOGGER.info("Planned infrastructure {} for settlement {} as {}",
                definition.id(), settlementId, project.status());
        return project;
    }

    public InfrastructureProject retry(UUID projectId) throws SettlementDataException {
        InfrastructureProject old = data.infrastructureProject(projectId)
                .orElseThrow(() -> new SettlementDataException("unknown infrastructure project: " + projectId));
        if (!old.status().isTerminal()) {
            throw new SettlementDataException("only terminal projects can be retried");
        }
        if (old.blockIndex() > 0 || old.placedBlocks() > 0) {
            throw new SettlementDataException(
                    "partially built projects cannot be retried automatically; reconcile the physical site first");
        }
        if (data.infrastructureRecords().stream().anyMatch(record -> record.projectId().equals(projectId))) {
            throw new SettlementDataException("project already produced a validated infrastructure record");
        }
        return createProject(old.settlementId(), old.definitionId());
    }

    public InfrastructureProject approve(UUID projectId) throws SettlementDataException {
        return advanceProject(projectId, 0);
    }

    public InfrastructureProject advanceProject(UUID projectId, int maxBlocks) throws SettlementDataException {
        InfrastructureProject project = data.infrastructureProject(projectId)
                .orElseThrow(() -> new SettlementDataException("unknown infrastructure project: " + projectId));
        return advanceInternal(project, maxBlocks).project();
    }

    private StepOutcome advanceInternal(InfrastructureProject input, int maxBlocks)
            throws SettlementDataException {
        InfrastructureProject project = input;
        if (project.status().isTerminal()) {
            return new StepOutcome(project, 0);
        }
        if (project.status() == InfrastructureProjectStatus.PAUSED) {
            return new StepOutcome(project, 0);
        }
        InfrastructureDefinition definition = registry.get(project.definitionId()).orElse(null);
        SettlementRecord settlement = data.get(project.settlementId()).orElse(null);
        if (definition == null || settlement == null) {
            return new StepOutcome(fail(project, definition == null
                    ? "infrastructure definition unavailable"
                    : "settlement no longer exists"), 0);
        }
        if (project.status() == InfrastructureProjectStatus.VALIDATING_COMPLETION) {
            return new StepOutcome(finalizeProject(project, definition, settlement), 0);
        }
        if (project.status() == InfrastructureProjectStatus.PROPOSED
                || project.status() == InfrastructureProjectStatus.WAITING_FOR_SITE
                || project.status() == InfrastructureProjectStatus.WAITING_FOR_MATERIALS
                || project.status() == InfrastructureProjectStatus.WAITING_FOR_WORKERS
                || project.status() == InfrastructureProjectStatus.WAITING_FOR_CHUNK
                || project.status() == InfrastructureProjectStatus.READY) {
            project = prepareProject(project, definition, settlement, now());
            data.updateInfrastructureProject(project);
            if (project.status() != InfrastructureProjectStatus.READY
                    && project.status() != InfrastructureProjectStatus.IN_PROGRESS
                    && project.status() != InfrastructureProjectStatus.WAITING_FOR_CHUNK) {
                return new StepOutcome(project, 0);
            }
        }
        if (project.status() == InfrastructureProjectStatus.WAITING_FOR_CHUNK) {
            if (!world.isChunkLoaded(project.dimension(), project.origin())
                    || (project.storagePos() != null
                            && !world.isChunkLoaded(project.dimension(), project.storagePos()))) {
                return new StepOutcome(project, 0);
            }
            project = project.withStatus(InfrastructureProjectStatus.READY, now(), "required chunk loaded");
            data.updateInfrastructureProject(project);
        }
        if (project.status() != InfrastructureProjectStatus.READY
                && project.status() != InfrastructureProjectStatus.IN_PROGRESS) {
            return new StepOutcome(project, 0);
        }
        if (maxBlocks <= 0) {
            return new StepOutcome(project, 0);
        }
        InfrastructureExecutor.StepResult result = executor.step(data, world, registry, project, now(),
                Math.max(1, maxBlocks));
        project = result.project();
        if (result.failed()) {
            project = fail(project, result.message());
            return new StepOutcome(project, 0);
        }
        if (result.readyForValidation()) {
            project = finalizeProject(project, definition, settlement);
            return new StepOutcome(project, result.placed());
        }
        return new StepOutcome(project, result.placed());
    }

    private InfrastructureProject prepareProject(InfrastructureProject input,
            InfrastructureDefinition definition, SettlementRecord settlement, long tick)
            throws SettlementDataException {
        InfrastructureProject project = input;
        if (project.origin() != null
                && (!world.isChunkLoaded(project.dimension(), project.origin())
                        || (project.storagePos() != null
                                && !world.isChunkLoaded(project.dimension(), project.storagePos())))) {
            return transition(project, InfrastructureProjectStatus.WAITING_FOR_CHUNK, tick,
                    "required chunk is not loaded; infrastructure waits without force-loading");
        }
        if (project.origin() == null) {
            BlockPos site = findSite(settlement, definition);
            if (site == null) {
                project = transition(project, InfrastructureProjectStatus.WAITING_FOR_SITE, tick,
                        "no valid loaded site is currently available");
                return project;
            }
            project = project.withSite(site, project.storagePos(), tick,
                    "site selected at " + site.toShortString());
        }
        if (!definition.materials().isEmpty()) {
            MaterialStore store = project.storagePos() == null ? null
                    : world.materialStore(project.dimension(), project.storagePos());
            if (store == null || !store.accessible()) {
                BlockPos storage = findStorage(settlement, project.dimension());
                if (storage == null) {
                    project = transition(project, InfrastructureProjectStatus.WAITING_FOR_MATERIALS, tick,
                            "no accessible material container near the settlement centre");
                    return project;
                }
                project = project.withStorage(storage, tick,
                        "material container selected at " + storage.toShortString());
                store = world.materialStore(project.dimension(), storage);
            }
            if (store == null || !store.accessible()) {
                project = transition(project, InfrastructureProjectStatus.WAITING_FOR_MATERIALS, tick,
                        "material container is unavailable");
                return project;
            }
            if (!hasRemainingMaterials(project, definition, store)) {
                project = transition(project, InfrastructureProjectStatus.WAITING_FOR_MATERIALS, tick,
                        "material container does not contain all remaining construction materials");
                return project;
            }
        }
        int assigned = ensureWorkers(project, tick);
        if (assigned < project.requiredWorkers()) {
            project = transition(project, InfrastructureProjectStatus.WAITING_FOR_WORKERS, tick,
                    "waiting for " + project.requiredWorkers() + " worker(s); assigned=" + assigned);
            return project;
        }
        if (project.status() != InfrastructureProjectStatus.READY
                && project.status() != InfrastructureProjectStatus.IN_PROGRESS) {
            project = transition(project, InfrastructureProjectStatus.READY, tick,
                    "site, materials and workers are ready");
        }
        return project;
    }

    private boolean hasRemainingMaterials(InfrastructureProject project,
            InfrastructureDefinition definition, MaterialStore store) {
        Map<ItemResource, Integer> remaining = new LinkedHashMap<>();
        List<StructureBlueprint.BlockPlacement> blocks = definition.structure().blocks();
        for (int i = project.blockIndex(); i < blocks.size(); i++) {
            StructureBlueprint.BlockPlacement block = blocks.get(i);
            String itemId = StructureBlueprint.itemIdFor(block.blockState());
            if (StructureBlueprint.isAirState(itemId) || StructureBlueprint.isFluidState(itemId)) {
                continue;
            }
            ResourceLocation id = ResourceLocation.tryParse(itemId);
            if (id != null) {
                remaining.merge(ItemResource.of(id), 1, Integer::sum);
            }
        }
        if (project.pendingIndex() >= 0 && project.pendingResource() != null) {
            remaining.computeIfPresent(project.pendingResource(), (resource, amount) ->
                    amount <= 1 ? null : amount - 1);
        }
        for (Map.Entry<ItemResource, Integer> entry : remaining.entrySet()) {
            if (store.count(entry.getKey()) < entry.getValue()) {
                return false;
            }
        }
        return true;
    }

    private BlockPos findSite(SettlementRecord settlement, InfrastructureDefinition definition) {
        if (!world.isChunkLoaded(settlement.dimension(), settlement.center())) {
            return null;
        }
        List<BlockPos> occupied = occupiedPositions(settlement.dimension(), definition.id());
        SiteWorld siteWorld = new SiteWorld() {
            @Override
            public BlockKind kindAt(BlockPos pos) {
                return world.kindAt(settlement.dimension(), pos);
            }

            @Override
            public int minBuildHeight() {
                return world.minBuildHeight(settlement.dimension());
            }

            @Override
            public int maxBuildHeight() {
                return world.maxBuildHeight(settlement.dimension());
            }

            @Override
            public List<BlockPos> occupiedPositions() {
                return occupied;
            }
        };
        SiteSelector.Constraints constraints = new SiteSelector.Constraints(siteRadius, siteStep,
                siteMaxCandidates, OCCUPIED_RADIUS, 8, 16);
        SiteSelector.Candidate candidate = SiteSelector.select(settlement.center(),
                        definition.structure().size(), definition.placementPolicy(), constraints, siteWorld)
                .orElse(null);
        if (candidate == null) {
            return null;
        }
        if (!SiteSelector.validate(candidate.origin(), definition.structure().size(),
                definition.placementPolicy(), siteWorld)) {
            return null;
        }
        return candidate.origin();
    }

    private List<BlockPos> occupiedPositions(ResourceKey<Level> dimension, ResourceLocation currentDefinition) {
        List<BlockPos> positions = new ArrayList<>();
        data.buildings().stream().filter(building -> building.dimension().equals(dimension))
                .forEach(building -> positions.add(building.origin()));
        data.projects().stream().filter(project -> project.dimension().equals(dimension))
                .forEach(project -> positions.add(project.origin()));
        data.infrastructureProjects().stream()
                .filter(project -> project.dimension().equals(dimension))
                .filter(project -> project.origin() != null)
                .forEach(project -> positions.add(project.origin()));
        data.infrastructureRecords().stream()
                .filter(record -> record.dimension().equals(dimension))
                .forEach(record -> positions.add(record.origin()));
        data.settlements().stream().filter(settlement -> settlement.dimension().equals(dimension))
                .forEach(settlement -> positions.add(settlement.center()));
        if (waypoints != null) {
            waypoints.list().stream().filter(waypoint -> waypoint.dimension().equals(dimension))
                    .forEach(waypoint -> positions.add(waypoint.position()));
        }
        return positions;
    }

    private BlockPos findStorage(SettlementRecord settlement, ResourceKey<Level> dimension) {
        List<BlockPos> candidates = new ArrayList<>();
        for (int dx = -STORAGE_SEARCH_RADIUS; dx <= STORAGE_SEARCH_RADIUS; dx++) {
            for (int dz = -STORAGE_SEARCH_RADIUS; dz <= STORAGE_SEARCH_RADIUS; dz++) {
                for (int dy = -2; dy <= 2; dy++) {
                    BlockPos pos = settlement.center().offset(dx, dy, dz);
                    if (!world.isChunkLoaded(dimension, pos)) {
                        continue;
                    }
                    MaterialStore store = world.materialStore(dimension, pos);
                    if (store != null && store.accessible()) {
                        candidates.add(pos);
                    }
                }
            }
        }
        return candidates.stream()
                .min(Comparator.comparingDouble((BlockPos pos) -> pos.distSqr(settlement.center()))
                        .thenComparingInt(BlockPos::getY)
                        .thenComparingInt(BlockPos::getX)
                        .thenComparingInt(BlockPos::getZ))
                .orElse(null);
    }

    private int ensureWorkers(InfrastructureProject project, long tick) throws SettlementDataException {
        if (project.requiredWorkers() <= 0) {
            return 0;
        }
        List<com.newfrontiers.construction.WorkerAssignment> assignments =
                data.workersForProject(project.id());
        int assigned = (int) assignments.stream()
                .filter(worker -> worker.status() != com.newfrontiers.construction.WorkerAssignment.Status.RELEASED)
                .count();
        Set<UUID> used = new LinkedHashSet<>();
        for (com.newfrontiers.construction.WorkerAssignment worker : data.workers()) {
            if (worker.status() != com.newfrontiers.construction.WorkerAssignment.Status.RELEASED) {
                used.add(worker.npcId());
            }
        }
        if (assigned >= project.requiredWorkers()) {
            return assigned;
        }
        List<com.newfrontiers.npc.NpcRecord> available = data.npcsForSettlement(project.settlementId())
                .stream()
                .filter(npc -> npc.isAlive() && npc.isResident())
                .filter(npc -> !used.contains(npc.id()))
                .filter(npc -> !com.newfrontiers.production.ProductionSiteService
                        .isProductionWorker(data, npc.id()))
                .filter(npc -> !com.newfrontiers.railway.RailwaySecurityService
                        .hasActiveDuty(data, npc.id()))
                .sorted(Comparator.comparing(npc -> npc.id().toString()))
                .toList();
        for (com.newfrontiers.npc.NpcRecord npc : available) {
            if (assigned >= project.requiredWorkers()) {
                break;
            }
            data.addWorker(new com.newfrontiers.construction.WorkerAssignment(UUID.randomUUID(), npc.id(),
                    project.id(), "infrastructure_builder",
                    com.newfrontiers.construction.WorkerAssignment.Status.ASSIGNED, tick));
            assigned++;
        }
        return assigned;
    }

    private InfrastructureProject finalizeProject(InfrastructureProject project,
            InfrastructureDefinition definition, SettlementRecord settlement) throws SettlementDataException {
        InfrastructureRecord existing = data.infrastructureRecords().stream()
                .filter(record -> record.projectId().equals(project.id())).findFirst().orElse(null);
        if (existing != null) {
            return completeProject(project, "existing validated infrastructure record found");
        }
        InfrastructureValidator.Result validation = InfrastructureValidator.validate(world, definition,
                project.dimension(), project.origin());
        if (!validation.valid()) {
            InfrastructureProject paused = transition(project, InfrastructureProjectStatus.PAUSED,
                    now(), "completion validation failed: " + validation.message());
            data.updateInfrastructureProject(paused);
            releaseWorkers(project.id());
            return paused;
        }
        Registration registration;
        try {
            registration = register(project, definition, settlement);
        } catch (SettlementDataException | RuntimeException e) {
            InfrastructureProject paused = transition(project, InfrastructureProjectStatus.PAUSED,
                    now(), "infrastructure registration failed: " + e.getMessage());
            data.updateInfrastructureProject(paused);
            releaseWorkers(project.id());
            return paused;
        }
        InfrastructureRecord record = new InfrastructureRecord(UUID.randomUUID(), project.settlementId(),
                definition.id(), definition.version(), definition.category(), project.id(),
                project.dimension(), project.origin(), definition.structure().size(),
                InfrastructureStatus.OPERATIONAL, InfrastructureValidationStatus.VALID,
                registration.waypointIds(), registration.connectionId(), project.createdTick(), now(), now(),
                "physical structure and integration validated");
        data.addInfrastructureRecord(record);
        return completeProject(project, "infrastructure validated and registered as " + record.id());
    }

    private InfrastructureProject completeProject(InfrastructureProject project, String message)
            throws SettlementDataException {
        InfrastructureProject completed = project.status() == InfrastructureProjectStatus.COMPLETED
                ? project.withMessage(message, now())
                : project.withStatus(InfrastructureProjectStatus.COMPLETED, now(), message);
        data.updateInfrastructureProject(completed);
        releaseWorkers(project.id());
        LOGGER.info("Infrastructure project {} completed; record registered", project.id());
        return completed;
    }

    private Registration register(InfrastructureProject project, InfrastructureDefinition definition,
            SettlementRecord settlement) throws SettlementDataException {
        List<UUID> waypointIds = new ArrayList<>();
        for (int i = 0; i < definition.waypointOffsets().size(); i++) {
            BlockPos position = project.origin().offset(definition.waypointOffsets().get(i));
            Waypoint existing = waypoints.list().stream()
                    .filter(waypoint -> waypoint.dimension().equals(project.dimension()))
                    .filter(waypoint -> waypoint.position().equals(position))
                    .filter(waypoint -> waypoint.category() == definition.waypointCategory())
                    .filter(waypoint -> Objects.equals(waypoint.settlementId(), project.settlementId()))
                    .findFirst().orElse(null);
            if (existing == null) {
                String name = waypointName(definition, i + 1);
                existing = waypoints.create(name, project.dimension(), position, project.settlementId(),
                        definition.waypointCategory(), now());
            }
            waypointIds.add(existing.id());
        }
        UUID connectionId = null;
        if (definition.requiresNetworkConnection()) {
            UUID source = waypointIds.get(0);
            UUID destination = waypointIds.get(1);
            NetworkConnection existing = network.list().stream()
                    .filter(connection -> connection.mode().equals(definition.networkMode()))
                    .filter(connection -> (connection.source().equals(source)
                            && connection.destination().equals(destination))
                            || (connection.bidirectional() && connection.source().equals(destination)
                                    && connection.destination().equals(source)))
                    .findFirst().orElse(null);
            if (existing == null) {
                try {
                    existing = network.connect(source, destination, definition.networkMode(),
                            definition.networkCost(), 0, 0L, true, "", now());
                } catch (SettlementDataException e) {
                    existing = network.list().stream()
                            .filter(connection -> connection.mode().equals(definition.networkMode()))
                            .filter(connection -> connection.source().equals(source)
                                    && connection.destination().equals(destination))
                            .findFirst().orElse(null);
                    if (existing == null) {
                        throw e;
                    }
                }
            }
            connectionId = existing.id();
        }
        return new Registration(List.copyOf(waypointIds), connectionId);
    }

    private static String waypointName(InfrastructureDefinition definition, int index) {
        String base = definition.displayName();
        String suffix = " " + index;
        int maxBase = 64 - suffix.length();
        if (base.length() > maxBase) {
            base = base.substring(0, maxBase);
        }
        return base + suffix;
    }

    private InfrastructureProject fail(InfrastructureProject project, String message)
            throws SettlementDataException {
        try {
            InfrastructureProject failed = project.status().canTransitionTo(InfrastructureProjectStatus.FAILED)
                    ? project.withStatus(InfrastructureProjectStatus.FAILED, now(), message)
                    : project.withMessage(message, now());
            data.updateInfrastructureProject(failed);
            releaseWorkers(project.id());
            return failed;
        } catch (RuntimeException e) {
            LOGGER.error("Could not mark infrastructure project {} failed", project.id(), e);
            return project.withMessage(message, now());
        }
    }

    public InfrastructureProject pause(UUID projectId) throws SettlementDataException {
        InfrastructureProject project = data.infrastructureProject(projectId)
                .orElseThrow(() -> new SettlementDataException("unknown infrastructure project: " + projectId));
        if (project.status().isTerminal()) {
            throw new SettlementDataException("project is already " + project.status());
        }
        InfrastructureProject paused = project.status() == InfrastructureProjectStatus.PAUSED
                ? project.withMessage("pause requested; already paused", now())
                : project.withStatus(InfrastructureProjectStatus.PAUSED, now(), "paused by command");
        data.updateInfrastructureProject(paused);
        releaseWorkers(project.id());
        return paused;
    }

    public InfrastructureProject resume(UUID projectId) throws SettlementDataException {
        InfrastructureProject project = data.infrastructureProject(projectId)
                .orElseThrow(() -> new SettlementDataException("unknown infrastructure project: " + projectId));
        if (project.status().isTerminal()) {
            throw new SettlementDataException("project is already " + project.status());
        }
        InfrastructureProjectStatus next = project.origin() == null
                ? InfrastructureProjectStatus.WAITING_FOR_SITE : InfrastructureProjectStatus.READY;
        InfrastructureProject resumed = project.status() == InfrastructureProjectStatus.PAUSED
                ? project.withStatus(next, now(), "resumed by command") : project.withMessage(
                        "resume requested; project is already " + project.status(), now());
        data.updateInfrastructureProject(resumed);
        return resumed;
    }

    public InfrastructureProject cancel(UUID projectId) throws SettlementDataException {
        InfrastructureProject project = data.infrastructureProject(projectId)
                .orElseThrow(() -> new SettlementDataException("unknown infrastructure project: " + projectId));
        if (project.status().isTerminal()) {
            throw new SettlementDataException("project is already " + project.status());
        }
        InfrastructureProject cancelled = project.withStatus(InfrastructureProjectStatus.CANCELLED, now(),
                "cancelled by command; placed blocks remain and consumed materials are not refunded");
        data.updateInfrastructureProject(cancelled);
        releaseWorkers(project.id());
        return cancelled;
    }

    public com.newfrontiers.construction.WorkerAssignment assignWorker(UUID projectId, UUID npcId)
            throws SettlementDataException {
        InfrastructureProject project = data.infrastructureProject(projectId)
                .orElseThrow(() -> new SettlementDataException("unknown infrastructure project: " + projectId));
        if (project.status().isTerminal()) {
            throw new SettlementDataException("cannot assign workers to a " + project.status() + " project");
        }
        com.newfrontiers.npc.NpcRecord npc = data.npc(npcId)
                .orElseThrow(() -> new SettlementDataException("unknown NPC: " + npcId));
        if (!npc.isAlive()) {
            throw new SettlementDataException("NPC is dead and will not be respawned: " + npcId);
        }
        if (!npc.isResident()) {
            throw new SettlementDataException("temporary escort cannot be assigned as a resident worker: " + npcId);
        }
        if (!npc.settlementId().equals(project.settlementId())) {
            throw new SettlementDataException("NPC belongs to a different settlement");
        }
        if (com.newfrontiers.production.ProductionSiteService.isProductionWorker(data, npcId)) {
            throw new SettlementDataException("NPC is already assigned to a production site");
        }
        if (com.newfrontiers.railway.RailwaySecurityService.hasActiveDuty(data, npcId)) {
            throw new SettlementDataException("NPC has active railway duty");
        }
        boolean conflict = data.workers().stream()
                .filter(worker -> worker.npcId().equals(npcId))
                .filter(worker -> worker.status()
                        != com.newfrontiers.construction.WorkerAssignment.Status.RELEASED)
                .anyMatch(worker -> !worker.projectId().equals(projectId));
        if (conflict) {
            throw new SettlementDataException("NPC is already assigned to another active project");
        }
        boolean duplicate = data.workersForProject(projectId).stream()
                .filter(worker -> worker.npcId().equals(npcId))
                .anyMatch(worker -> worker.status()
                        != com.newfrontiers.construction.WorkerAssignment.Status.RELEASED);
        if (duplicate) {
            throw new SettlementDataException("NPC is already assigned to this project");
        }
        com.newfrontiers.construction.WorkerAssignment assignment =
                new com.newfrontiers.construction.WorkerAssignment(UUID.randomUUID(), npcId, projectId,
                        "infrastructure_builder",
                        com.newfrontiers.construction.WorkerAssignment.Status.ASSIGNED, now());
        data.addWorker(assignment);
        return assignment;
    }

    public com.newfrontiers.construction.WorkerAssignment releaseWorker(UUID assignmentId)
            throws SettlementDataException {
        com.newfrontiers.construction.WorkerAssignment assignment = data.worker(assignmentId)
                .orElseThrow(() -> new SettlementDataException("unknown worker assignment: " + assignmentId));
        data.removeWorker(assignmentId);
        return assignment;
    }

    private void releaseWorkers(UUID projectId) {
        for (com.newfrontiers.construction.WorkerAssignment assignment : data.workersForProject(projectId)) {
            try {
                data.removeWorker(assignment.id());
            } catch (SettlementDataException e) {
                LOGGER.error("Could not release infrastructure worker {}", assignment.id(), e);
            }
        }
    }

    public InfrastructureRecord validateRecord(UUID recordId) throws SettlementDataException {
        InfrastructureRecord record = data.infrastructureRecord(recordId)
                .orElseThrow(() -> new SettlementDataException("unknown infrastructure record: " + recordId));
        if (record.status() == InfrastructureStatus.DECOMMISSIONED) {
            return record;
        }
        InfrastructureDefinition definition = registry.get(record.definitionId()).orElse(null);
        InfrastructureValidator.Result result = definition == null
                ? InfrastructureValidator.Result.invalid(0, "definition unavailable")
                : InfrastructureValidator.validate(world, definition, record.dimension(), record.origin());
        boolean integrationMissing = record.waypointIds().stream()
                .anyMatch(id -> data.waypoint(id).isEmpty())
                || (record.connectionId() != null && data.connection(record.connectionId()).isEmpty());
        if (result.valid() && !integrationMissing) {
            InfrastructureRecord valid = record.withValidation(InfrastructureStatus.OPERATIONAL,
                    InfrastructureValidationStatus.VALID, now(),
                    "physical structure and integration validated");
            data.updateInfrastructureRecord(valid);
            return valid;
        }
        String message = integrationMissing ? "waypoint or network integration is missing"
                : result.message();
        InfrastructureRecord damaged = record.withValidation(InfrastructureStatus.DAMAGED,
                InfrastructureValidationStatus.INVALID, now(), message);
        data.updateInfrastructureRecord(damaged);
        return damaged;
    }

    public InfrastructureRecord decommissionRecord(UUID recordId) throws SettlementDataException {
        InfrastructureRecord record = data.infrastructureRecord(recordId)
                .orElseThrow(() -> new SettlementDataException("unknown infrastructure record: " + recordId));
        if (record.status() == InfrastructureStatus.DECOMMISSIONED) {
            return record;
        }
        for (UUID waypointId : record.waypointIds()) {
            try {
                waypoints.setEnabled(waypointId, false, now());
            } catch (SettlementDataException e) {
                LOGGER.warn("Could not disable infrastructure waypoint {}: {}", waypointId, e.getMessage());
            }
        }
        if (record.connectionId() != null) {
            try {
                network.setEnabled(record.connectionId(), false);
            } catch (SettlementDataException e) {
                LOGGER.warn("Could not disable infrastructure connection {}: {}",
                        record.connectionId(), e.getMessage());
            }
        }
        InfrastructureRecord decommissioned = record.withStatus(InfrastructureStatus.DECOMMISSIONED, now(),
                "decommissioned by command; physical blocks remain and logical links are disabled");
        data.updateInfrastructureRecord(decommissioned);
        return decommissioned;
    }

    public Optional<InfrastructureProject> project(UUID id) {
        return data.infrastructureProject(id);
    }

    public List<InfrastructureProject> projects() {
        return data.infrastructureProjects().stream()
                .sorted(Comparator.comparingLong(InfrastructureProject::createdTick)
                        .thenComparing(project -> project.id().toString()))
                .toList();
    }

    public List<InfrastructureRecord> records() {
        return data.infrastructureRecords().stream()
                .sorted(Comparator.comparingLong(InfrastructureRecord::createdTick)
                        .thenComparing(record -> record.id().toString()))
                .toList();
    }

    public Optional<InfrastructureRecord> record(UUID id) {
        return data.infrastructureRecord(id);
    }

    public List<com.newfrontiers.construction.WorkerAssignment> workersForProject(UUID projectId) {
        return data.workersForProject(projectId);
    }

    private static InfrastructureProject transition(InfrastructureProject project,
            InfrastructureProjectStatus status, long tick, String message) {
        if (project.status() == status) {
            return project.withMessage(message, tick);
        }
        if (!project.status().canTransitionTo(status)) {
            return project.withMessage(message, tick);
        }
        return project.withStatus(status, tick, message);
    }

    private record Registration(List<UUID> waypointIds, UUID connectionId) {
    }

    private record StepOutcome(InfrastructureProject project, int placed) {
    }

    public record PassResult(int needsEvaluated, int projectsGenerated, int projectsProcessed,
            int blocksPlaced) {
    }
}

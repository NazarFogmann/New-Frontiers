package com.newfrontiers.construction;

import com.newfrontiers.core.config.NewFrontiersConfig;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.level.Level;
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
            if (definition.requiredStage().ordinal() > settlement.stage().ordinal()) {
                throw new SettlementDataException("building " + buildingId + " requires stage "
                        + definition.requiredStage().id() + " but settlement is " + settlement.stage().id());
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

        SiteWorld siteWorld = new ServerSiteWorld(world, settlement.dimension(), occupiedPositions(settlement.dimension()));
        SiteSelector.Constraints constraints = new SiteSelector.Constraints(
                NewFrontiersConfig.SITE_SEARCH_RADIUS.get(),
                NewFrontiersConfig.SITE_SEARCH_STEP.get(),
                NewFrontiersConfig.SITE_MAX_CANDIDATES.get(),
                6, 8, 16);
        SiteSelector.Candidate site = SiteSelector.select(
                        settlement.center(), definition.structure().size(),
                        definition.placementPolicy(), constraints, siteWorld)
                .orElseThrow(() -> new SettlementDataException(
                        "no valid site found within " + constraints.radius()
                                + " blocks using already-loaded chunks"));
        if (!SiteSelector.validate(site.origin(), definition.structure().size(),
                definition.placementPolicy(), siteWorld)) {
            throw new SettlementDataException("selected site failed final validation");
        }

        BlockPos storage = findStorage(level, settlement.center());
        ProjectStatus status = storage == null
                ? ProjectStatus.WAITING_FOR_MATERIALS : ProjectStatus.READY;
        String message = storage == null
                ? "place a container with construction materials within "
                        + STORAGE_SEARCH_RADIUS + " blocks of the settlement centre"
                : "site selected; construction queued";
        long tick = com.newfrontiers.core.simulation.SimulationClock.ticksThisSession();
        ConstructionProject project = new ConstructionProject(
                UUID.randomUUID(),
                settlementId,
                definition.id(),
                settlement.dimension(),
                site.origin(),
                storage == null ? settlement.center() : storage,
                status,
                0,
                definition.materials(),
                java.util.Map.of(),
                tick,
                tick,
                message,
                definition.priority());
        data.addProject(project);
        LOGGER.info("Planned {} for settlement {} at {} (status {})",
                definition.id(), settlementId, site.origin().toShortString(), status);
        return project;
    }

    /**
     * Phase 11 variant: plans a building at an explicit urban parcel origin and material container.
     * Site and compatibility validation remain authoritative; physical execution stays in
     * {@link ProjectExecutor}.
     */
    public ConstructionProject planAt(UUID settlementId, ResourceLocation buildingId, BlockPos origin,
            BlockPos storagePos) throws SettlementDataException {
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
        if (definition.requiredStage().ordinal() > settlement.stage().ordinal()) {
            throw new SettlementDataException("building " + buildingId + " requires stage "
                    + definition.requiredStage().id() + " but settlement is " + settlement.stage().id());
        }
        if (definition.requiresCreate()
                && !com.newfrontiers.integration.IntegrationRegistry.isLoaded(
                        com.newfrontiers.integration.IntegrationRegistry.CREATE)) {
            throw new SettlementDataException("building " + buildingId + " requires Create, which is not installed");
        }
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
        SiteWorld siteWorld = new ServerSiteWorld(world, settlement.dimension(), occupiedPositions(settlement.dimension()));
        if (!SiteSelector.validate(origin, definition.structure().size(), definition.placementPolicy(), siteWorld)) {
            throw new SettlementDataException("urban parcel failed physical site validation at " + origin.toShortString());
        }
        BlockPos storage = storagePos != null && level.isLoaded(storagePos)
                && world.materialStore(settlement.dimension(), storagePos) != null
                ? storagePos : null;
        ProjectStatus status = storage == null ? ProjectStatus.WAITING_FOR_MATERIALS : ProjectStatus.READY;
        String message = storage == null ? "urban parcel planned; waiting for a loaded material container"
                : "urban parcel access validated; construction queued";
        long tick = com.newfrontiers.core.simulation.SimulationClock.ticksThisSession();
        ConstructionProject project = new ConstructionProject(UUID.randomUUID(), settlementId,
                definition.id(), settlement.dimension(), origin, storage == null ? origin : storage,
                status, 0, definition.materials(), java.util.Map.of(), tick, tick, message, definition.priority());
        data.addProject(project);
        LOGGER.info("Planned urban {} for settlement {} at {}", definition.id(), settlementId,
                origin.toShortString());
        return project;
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
                ? project : project.withStatus(ProjectStatus.PAUSED, "paused by command",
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
                ? project.withStatus(ProjectStatus.READY, "resumed by command",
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
        ConstructionProject cancelled = project.withStatus(ProjectStatus.CANCELLED,
                "cancelled by command; already placed blocks remain and consumed materials are not refunded",
                com.newfrontiers.core.simulation.SimulationClock.ticksThisSession());
        data.updateProject(cancelled);
        return cancelled;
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
            ServerConstructionWorld world,
            ResourceKey<Level> dimension,
            List<BlockPos> occupied) implements SiteWorld {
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
    }
}

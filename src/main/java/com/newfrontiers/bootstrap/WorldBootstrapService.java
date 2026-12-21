// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.bootstrap;

import com.newfrontiers.construction.BuildingRegistry;
import com.newfrontiers.construction.ConstructionProject;
import com.newfrontiers.construction.ConstructionService;
import com.newfrontiers.construction.ProjectStatus;
import com.newfrontiers.construction.SettlementDevelopmentConstructionService;
import com.newfrontiers.core.config.NewFrontiersConfig;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.simulation.SimulationClock;
import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.economy.EconomyService;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.integration.IntegrationRegistry;
import com.newfrontiers.planning.CityBlueprint;
import com.newfrontiers.planning.CityBlueprintArchive;
import com.newfrontiers.planning.CityPlanService;
import com.newfrontiers.planning.PlannerConfig;
import com.newfrontiers.politics.PoliticalRegistry;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Bounded, persisted world bootstrap state machine for {@code /nf start} and {@code /nf status}.
 *
 * <p>Planning is global and read-only before any settlement is created; if any of the nine slots
 * cannot produce an accepted plan the job fails without partial creation. Each tick performs one
 * bounded step and persists cursor/progress before mutating world state.</p>
 */
public final class WorldBootstrapService {
    private static final Logger LOGGER = LoggerFactory.getLogger(WorldBootstrapService.class);
    public static final String TASK_KEY = "bootstrap:tick";
    public static final int CANDIDATE_GRID = 6;
    public static final int MAX_PLAN_ATTEMPTS = CANDIDATE_GRID * CANDIDATE_GRID;
    private static final int MAX_WAIT_TICKS = 2400;
    private static final int MAX_PREP_ATTEMPTS = 24;
    private static final int MAX_SPACING_SKIP_PER_TICK = 64;

    private static WorldBootstrapService current;

    private final SettlementService settlements;
    private final NewFrontiersWorldData data;
    private final ConstructionService construction;
    private final CityPlanService cityPlan;
    private final SimulationScheduler scheduler;
    private final MinecraftServer server;
    private boolean active = true;
    private WorldBootstrapJob job;
    private String loadError = "";

    private Ticket ticket;
    private final Map<UUID, SupportTicket> developmentTickets = new LinkedHashMap<>();
    private PendingPlan pendingPlan;
    private PendingCreate pendingCreate;
    private long waitTicks;
    private long prepWaitTicks;
    private boolean scheduled;
    private boolean maintenanceScheduled;

    private static final class PendingCreate {
        enum Stage { WAIT_CHUNKS, SAMPLE, WAIT_PLAN }

        final int slotIndex;
        final int anchorX;
        final int anchorY;
        final int anchorZ;
        Stage stage = Stage.WAIT_CHUNKS;
        long waitTicks;
        CityPlanService.PreparedBootstrapPlan prepared;
        com.newfrontiers.planning.TerrainAnalyzer.RawSample[][] samples;
        int sampleRow;
        int sampleMinX;
        int sampleMinZ;
        java.util.concurrent.CompletableFuture<CityPlanService.CandidatePlan> future;
        long planStartNanos;
        int centerY;

        PendingCreate(int slotIndex, int anchorX, int anchorY, int anchorZ) {
            this.slotIndex = slotIndex;
            this.anchorX = anchorX;
            this.anchorY = anchorY;
            this.anchorZ = anchorZ;
        }
    }

    private record Ticket(ResourceKey<Level> dimension, ChunkPos center, int radius) {
    }

    private static final class SupportTicket {
        final ResourceKey<Level> dimension;
        final ChunkPos center;
        final int radius;
        SupportTicket(ResourceKey<Level> dimension, ChunkPos center, int radius) {
            this.dimension = dimension;
            this.center = center;
            this.radius = radius;
        }
    }

    private static final int MAX_ANCHORS_PER_CANDIDATE = 4;
    private static final int ANCHOR_SEARCH_WAIT_CHUNKS = 10;
    private static final int SNAPSHOT_ROWS_PER_TICK = 16;

    private static final class PendingPlan {
        enum Stage { SELECT_ANCHORS, PLAN_ANCHOR, SAMPLE_ANCHOR, WAIT_PLAN }

        final int slotIndex;
        final int attempt;
        final int centerX;
        final int centerZ;
        final int chunkCenterX;
        final int chunkCenterZ;
        Stage stage = Stage.SELECT_ANCHORS;
        List<CityBlueprint.Point3> anchors = new ArrayList<>();
        int anchorIndex;
        CityBlueprint.Point3 currentAnchor;
        long waitTicks;
        String lastReason = "";
        // Anchor snapshot/background planning state.
        CityPlanService.PreparedBootstrapPlan prepared;
        com.newfrontiers.planning.TerrainAnalyzer.RawSample[][] samples;
        int sampleRow;
        int sampleMinX;
        int sampleMinZ;
        java.util.concurrent.CompletableFuture<CityPlanService.CandidatePlan> future;
        boolean planningSubmitted;
        long planStartNanos;

        PendingPlan(int slotIndex, int attempt, int centerX, int centerZ, int chunkCenterX, int chunkCenterZ) {
            this.slotIndex = slotIndex;
            this.attempt = attempt;
            this.centerX = centerX;
            this.centerZ = centerZ;
            this.chunkCenterX = chunkCenterX;
            this.chunkCenterZ = chunkCenterZ;
        }

        void resetAnchorWork() {
            prepared = null;
            samples = null;
            sampleRow = 0;
            future = null;
            planningSubmitted = false;
            planStartNanos = 0L;
            waitTicks = 0;
            stage = Stage.PLAN_ANCHOR;
        }
    }

    private WorldBootstrapService(SettlementService settlements, ConstructionService construction,
            CityPlanService cityPlan, SimulationScheduler scheduler, MinecraftServer server) {
        this.settlements = settlements;
        this.data = settlements.worldData();
        this.construction = construction;
        this.cityPlan = cityPlan;
        this.scheduler = scheduler;
        this.server = server;
    }

    public static WorldBootstrapService start(SettlementService settlements, ConstructionService construction,
            CityPlanService cityPlan, SimulationScheduler scheduler, MinecraftServer server) {
        WorldBootstrapService service = new WorldBootstrapService(settlements, construction, cityPlan,
                scheduler, server);
        current = service;
        String json = service.data.worldBootstrapJobJson();
        if (json != null && !json.isBlank()) {
            try {
                service.job = WorldBootstrapJob.fromJson(json);
            } catch (RuntimeException e) {
                service.loadError = "corrupt persisted bootstrap job: " + e.getMessage();
                LOGGER.error("Corrupt persisted bootstrap job; /nf start disabled until repaired", e);
            }
        }
        if (service.job != null && service.job.phase == WorldBootstrapJob.Phase.COMPLETED) {
            service.ensureDevelopmentTickets();
            service.scheduleMaintenance();
        }
        if (service.job != null && service.job.phase.active()) {
            service.schedule(1);
            LOGGER.info("World bootstrap job loaded: phase={} planned={}/9 created={}/9 prepared={}/9",
                    service.job.phase, service.job.countPlanned(), service.job.countCreated(),
                    service.job.countPrepared());
        }
        return service;
    }

    public static Optional<WorldBootstrapService> current() {
        return Optional.ofNullable(current);
    }

    /**
     * True while a bootstrap-created settlement is still being created/prepared and must not be
     * advanced by the autonomous Gen3 development scheduler. Released in STARTING_DEVELOPMENT.
     */
    public static boolean holdsDevelopment(UUID settlementId) {
        WorldBootstrapService service = current;
        if (service == null || service.job == null || settlementId == null) return false;
        WorldBootstrapJob activeJob = service.job;
        if (activeJob.phase == WorldBootstrapJob.Phase.COMPLETED
                || activeJob.phase == WorldBootstrapJob.Phase.STARTING_DEVELOPMENT) {
            return false;
        }
        String id = settlementId.toString();
        for (WorldBootstrapJob.Slot slot : activeJob.slots) {
            if (id.equals(slot.settlementId) && !slot.developmentStarted) return true;
        }
        return false;
    }

    public static void clear() {
        current = null;
    }

    public void stop() {
        active = false;
        if (pendingPlan != null && pendingPlan.future != null) pendingPlan.future.cancel(false);
        if (pendingCreate != null && pendingCreate.future != null) pendingCreate.future.cancel(false);
        releaseTicket();
        releaseDevelopmentTickets();
        pendingPlan = null;
        pendingCreate = null;
        current = null;
    }

    public Optional<WorldBootstrapJob> job() {
        return Optional.ofNullable(job);
    }

    private void schedule(long delay) {
        if (!active || scheduler == null) return;
        if (scheduled) return;
        scheduled = true;
        try {
            scheduler.scheduleUnique(Math.max(1L, delay), 15, TASK_KEY, "bootstrap", this::tick);
        } catch (RuntimeException e) {
            scheduled = false;
            throw e;
        }
    }

    private void reschedule(long delay) {
        scheduled = false;
        if (active && job != null && job.phase.active()) schedule(delay);
    }

    /** Starts a new bootstrap job or resumes the persisted job; persisted before any mutation. */
    public String requestStart() {
        if (loadError != null && !loadError.isBlank()) {
            return "bootstrap unavailable: " + loadError;
        }
        String configError = validateConfig(currentConfig());
        if (!configError.isEmpty()) {
            return "bootstrap config invalid: " + configError;
        }
        if (job == null) {
            BootstrapConfig cfg = currentConfig();
            long tick = SimulationClock.ticksThisSession();
            job = WorldBootstrapJob.newJob(server.overworld().getSeed(), cfg.regionSize(), cfg.spacing(),
                    cfg.centerX(), cfg.centerZ(), cfg.edgeMargin(), tick);
            try {
                persist();
            } catch (SettlementDataException e) {
                job = null;
                return "bootstrap start failed: could not persist job: " + e.getMessage();
            }
            schedule(1);
            return "bootstrap started phase=" + job.phase;
        }
        if (job.phase == WorldBootstrapJob.Phase.COMPLETED) {
            return "bootstrap already completed (idempotent no-op)";
        }
        if (job.phase == WorldBootstrapJob.Phase.FAILED) {
            if (job.countCreated() == 0) {
                BootstrapConfig cfg = currentConfig();
                long tick = SimulationClock.ticksThisSession();
                job = WorldBootstrapJob.newJob(server.overworld().getSeed(), cfg.regionSize(), cfg.spacing(),
                        cfg.centerX(), cfg.centerZ(), cfg.edgeMargin(), tick);
                try {
                    persist();
                } catch (SettlementDataException e) {
                    return "bootstrap retry failed: could not persist job: " + e.getMessage();
                }
                schedule(1);
                return "bootstrap retry started phase=" + job.phase + " (no settlements had been created)";
            }
            resumeFailedPhase();
            try {
                persist();
            } catch (SettlementDataException e) {
                return "bootstrap resume failed: could not persist job: " + e.getMessage();
            }
            schedule(1);
            return "bootstrap resumed after failure phase=" + job.phase;
        }
        schedule(1);
        return "bootstrap already in progress phase=" + job.phase + " (resume scheduled)";
    }

    private void resumeFailedPhase() {
        boolean unplanned = job.slots.stream().anyMatch(s -> !s.planned || !s.accepted);
        if (unplanned) {
            job.phase = WorldBootstrapJob.Phase.PLANNING;
            job.currentSlot = firstSlot(s -> !s.planned || !s.accepted);
            job.candidateCursor = job.slots.get(job.currentSlot).attempts;
        } else if (job.countCreated() < job.slots.size()) {
            job.phase = WorldBootstrapJob.Phase.CREATING_SETTLEMENTS;
            job.currentSlot = firstSlot(s -> !s.created);
        } else if (job.countEconomyInitialized() < job.slots.size()) {
            job.phase = WorldBootstrapJob.Phase.INITIALIZING_ECONOMIES;
            job.currentSlot = firstSlot(s -> !s.economyInitialized);
        } else if (job.countPrepared() < job.slots.size()) {
            job.phase = WorldBootstrapJob.Phase.PREPARING_SETTLEMENTS;
            job.currentSlot = firstSlot(s -> !s.prepComplete);
        } else if (job.countDevelopmentStarted() < job.slots.size()) {
            job.phase = WorldBootstrapJob.Phase.STARTING_DEVELOPMENT;
            job.currentSlot = 0;
        } else {
            job.phase = WorldBootstrapJob.Phase.COMPLETED;
        }
        if (job.phase != WorldBootstrapJob.Phase.PLANNING) job.candidateCursor = 0;
        job.message = "resuming after failed phase";
        job.updatedTick = SimulationClock.ticksThisSession();
    }

    private int firstSlot(java.util.function.Predicate<WorldBootstrapJob.Slot> predicate) {
        for (WorldBootstrapJob.Slot slot : job.slots) {
            if (predicate.test(slot)) return slot.index;
        }
        return 0;
    }

    private void tick() {
        scheduled = false;
        if (!active || job == null || !job.phase.active()) {
            return;
        }
        try {
            BootstrapConfig cfg = currentConfig();
            if (!sameConfig(cfg, job)) {
                fail("configuration changed during bootstrap: job=" + job.configFingerprint
                        + " current=" + cfg.fingerprint(job.worldSeed));
                return;
            }
            switch (job.phase) {
                case PREFLIGHT -> stepPreflight(cfg);
                case PLANNING -> stepPlanning();
                case PLAN_VALIDATED -> stepPlanValidated();
                case CREATING_SETTLEMENTS -> stepCreating();
                case INITIALIZING_ECONOMIES -> stepEconomies();
                case PREPARING_SETTLEMENTS -> stepPreparing();
                case STARTING_DEVELOPMENT -> stepDevelopment();
                case COMPLETED, FAILED -> releaseTicket();
            }
        } catch (RuntimeException | SettlementDataException e) {
            LOGGER.error("World bootstrap step failed phase={}", job == null ? "none" : job.phase, e);
            fail("bootstrap step failed in phase " + (job == null ? "none" : job.phase) + ": " + e.getMessage());
        }
    }

    // ---- PREFLIGHT -------------------------------------------------------------------------
    private void stepPreflight(BootstrapConfig cfg) throws SettlementDataException {
        List<String> problems = validatePreflight(cfg);
        if (!problems.isEmpty()) {
            fail("preflight failed: " + String.join("; ", problems));
            return;
        }
        if (job.slots.size() != WorldBootstrapJob.SLOT_COUNT) {
            job.slots = WorldBootstrapJob.buildSlots();
        }
        job.phase = WorldBootstrapJob.Phase.PLANNING;
        job.currentSlot = 0;
        job.candidateCursor = 0;
        job.message = "preflight passed region=" + cfg.regionSize() + " spacing=" + cfg.spacing()
                + " center=" + cfg.centerX() + "," + cfg.centerZ();
        job.updatedTick = SimulationClock.ticksThisSession();
        persist();
        LOGGER.info("World bootstrap preflight passed: {}", job.message);
        schedule(1);
    }

    private List<String> validatePreflight(BootstrapConfig cfg) {
        List<String> problems = new ArrayList<>();
        String configError = validateConfig(cfg);
        if (!configError.isEmpty()) problems.add(configError);
        if (server.overworld() == null) {
            problems.add("Overworld is unavailable");
            return problems;
        }
        if (!data.isWritable()) problems.add("world data is read-only");
        if (construction == null) problems.add("ConstructionService is unavailable");
        if (cityPlan == null) problems.add("CityPlanService is unavailable");
        if (SettlementDevelopmentConstructionService.current().isEmpty()) {
            problems.add("SettlementDevelopmentConstructionService is unavailable");
        }
        PoliticalRegistry politics = PoliticalRegistry.current();
        for (String factionId : WorldBootstrapJob.CANONICAL_FACTIONS) {
            ResourceLocation faction = ResourceLocation.parse(factionId);
            if (politics.bloc(faction).isEmpty()) {
                problems.add("canonical bloc missing from registry: " + factionId);
            }
            String cultureId = WorldBootstrapJob.CANONICAL_CULTURES.get(factionId);
            ResourceLocation culture = ResourceLocation.parse(cultureId);
            var profile = politics.culture(culture).orElse(null);
            if (profile == null) {
                problems.add("canonical culture missing from registry: " + cultureId);
            } else if (!profile.blocId().toString().equals(factionId)) {
                problems.add("canonical culture " + cultureId + " belongs to " + profile.blocId()
                        + " not " + factionId);
            }
        }
        BuildingRegistry registry = BuildingRegistry.current();
        if (registry.definitions().isEmpty()) {
            problems.add("building registry is empty");
        } else if (registry.definitions().stream().noneMatch(d -> d.isCentralWarehouse()
                || d.id().getPath().contains("warehouse"))) {
            problems.add("central warehouse building definition is missing");
        }
        if (!IntegrationRegistry.isLoaded(IntegrationRegistry.CREATE)) {
            problems.add("Create integration is unavailable; full production capacity planning is impossible");
        }
        if (!data.settlements().isEmpty()) {
            problems.add("world already contains " + data.settlements().size()
                    + " settlement(s); bootstrap refuses to alter a populated world");
        }
        String provisionError = validateTestProvisionConfig();
        if (!provisionError.isEmpty()) problems.add(provisionError);
        if (problems.isEmpty()) {
            Path regionDir = server.getWorldPath(LevelResource.ROOT).resolve("region");
            int minBlockX = cfg.centerX() - cfg.regionSize() / 2;
            int maxBlockX = minBlockX + cfg.regionSize() - 1;
            int minBlockZ = cfg.centerZ() - cfg.regionSize() / 2;
            int maxBlockZ = minBlockZ + cfg.regionSize() - 1;
            int minChunkX = Math.floorDiv(minBlockX, 16);
            int maxChunkX = Math.floorDiv(maxBlockX, 16);
            int minChunkZ = Math.floorDiv(minBlockZ, 16);
            int maxChunkZ = Math.floorDiv(maxBlockZ, 16);
            RegionCoverage.Result coverage = RegionCoverage.verify(regionDir,
                    minChunkX, maxChunkX, minChunkZ, maxChunkZ);
            if (!coverage.covered()) {
                problems.add(coverage.message());
            }
        }
        return problems;
    }

    // ---- PLANNING --------------------------------------------------------------------------
    private void stepPlanning() throws SettlementDataException {
        if (job.currentSlot >= job.slots.size()) {
            job.phase = WorldBootstrapJob.Phase.PLAN_VALIDATED;
            persistAndContinue();
            return;
        }
        WorldBootstrapJob.Slot slot = job.slots.get(job.currentSlot);
        if (slot.planned && slot.accepted) {
            job.currentSlot++;
            job.candidateCursor = 0;
            pendingPlan = null;
            releaseTicket();
            persistAndContinue();
            return;
        }
        if (pendingPlan == null) {
            int skipped = 0;
            while (pendingPlan == null) {
                if (job.candidateCursor >= MAX_PLAN_ATTEMPTS) {
                    releaseTicket();
                    fail("planning failed for slot " + slot.index + " (" + slot.factionId
                            + "): insufficient accepted locations after " + slot.attempts
                            + " candidate attempts; no settlements were created");
                    return;
                }
                int[] center = candidateCenter(slot, job.candidateCursor);
                int attempt = job.candidateCursor;
                if (center == null) {
                    job.candidateCursor++;
                    continue;
                }
                if (!spacingValid(slot, center[0], center[1])) {
                    job.candidateCursor++;
                    skipped++;
                    slot.attempts = job.candidateCursor;
                    if (skipped >= MAX_SPACING_SKIP_PER_TICK) {
                        persist();
                        reschedule(1);
                        return;
                    }
                    continue;
                }
                int chunkX = SectionPos.blockToSectionCoord(center[0]);
                int chunkZ = SectionPos.blockToSectionCoord(center[1]);
                pendingPlan = new PendingPlan(slot.index, attempt, center[0], center[1], chunkX, chunkZ);
                waitTicks = 0;
                ensureTicket(server.overworld().dimension(), chunkX, chunkZ,
                        NewFrontiersConfig.BOOTSTRAP_PLAN_RADIUS_CHUNKS.get());
            }
        }
        ServerLevel level = server.overworld();
        if (level == null) {
            fail("Overworld is unavailable");
            return;
        }
        if (pendingPlan.stage == PendingPlan.Stage.SELECT_ANCHORS) {
            // Bounded chunk loading: only the anchor-search rectangle around the requested centre.
            boolean loaded = chunksLoaded(level,
                    pendingPlan.chunkCenterX - ANCHOR_SEARCH_WAIT_CHUNKS,
                    pendingPlan.chunkCenterX + ANCHOR_SEARCH_WAIT_CHUNKS,
                    pendingPlan.chunkCenterZ - ANCHOR_SEARCH_WAIT_CHUNKS,
                    pendingPlan.chunkCenterZ + ANCHOR_SEARCH_WAIT_CHUNKS);
            if (!loaded) {
                pendingPlan.waitTicks++;
                if (pendingPlan.waitTicks > MAX_WAIT_TICKS) {
                    finishPlanAttempt(slot, pendingPlan, "chunk load timeout waiting for anchor search area");
                } else {
                    reschedule(1);
                }
                return;
            }
            int centerY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                    pendingPlan.centerX, pendingPlan.centerZ);
            BlockPos requestedCenter = new BlockPos(pendingPlan.centerX, centerY, pendingPlan.centerZ);
            long started = System.nanoTime();
            List<CityBlueprint.Point3> anchors = cityPlan.bootstrapAnchorCandidates(slot.name, slot.cultureId,
                    slot.factionId, level, requestedCenter, new PlannerConfig());
            LOGGER.info("Bootstrap slot {} attempt {} anchor preselection: candidates={} elapsedMs={}",
                    slot.index, pendingPlan.attempt, anchors.size(),
                    (System.nanoTime() - started) / 1_000_000);
            if (anchors.isEmpty()) {
                finishPlanAttempt(slot, pendingPlan, "no loaded usable central barn anchor candidate");
                return;
            }
            pendingPlan.anchors = anchors;
            pendingPlan.anchorIndex = 0;
            pendingPlan.currentAnchor = anchors.get(0);
            pendingPlan.resetAnchorWork();
            ensureTicket(level.dimension(), SectionPos.blockToSectionCoord(pendingPlan.currentAnchor.x()),
                    SectionPos.blockToSectionCoord(pendingPlan.currentAnchor.z()),
                    NewFrontiersConfig.BOOTSTRAP_PLAN_RADIUS_CHUNKS.get());
            reschedule(1);
            return;
        }
        CityBlueprint.Point3 anchor = pendingPlan.currentAnchor;
        if (pendingPlan.stage == PendingPlan.Stage.PLAN_ANCHOR) {
            // Wait for the bounded chunk rectangle around the selected anchor, then build inputs.
            int anchorMinCx = Math.floorDiv(anchor.x() - 160, 16);
            int anchorMaxCx = Math.floorDiv(anchor.x() + 160, 16);
            int anchorMinCz = Math.floorDiv(anchor.z() - 160, 16);
            int anchorMaxCz = Math.floorDiv(anchor.z() + 160, 16);
            boolean anchorLoaded = chunksLoaded(level, anchorMinCx, anchorMaxCx, anchorMinCz, anchorMaxCz);
            if (!anchorLoaded) {
                pendingPlan.waitTicks++;
                if (pendingPlan.waitTicks > MAX_WAIT_TICKS) {
                    finishPlanAttempt(slot, pendingPlan, "chunk load timeout around planner anchor "
                            + anchor.x() + "," + anchor.z());
                } else {
                    reschedule(1);
                }
                return;
            }
            int centerY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                    pendingPlan.centerX, pendingPlan.centerZ);
            BlockPos requestedCenter = new BlockPos(pendingPlan.centerX, centerY, pendingPlan.centerZ);
            long prepStart = System.nanoTime();
            CityPlanService.PreparedBootstrapPlan prepared = cityPlan.prepareBootstrapPlan(slot.name,
                    slot.cultureId, slot.factionId, level, requestedCenter, anchor, new PlannerConfig());
            int width = prepared.maxX() - prepared.minX() + 1;
            int depth = prepared.maxZ() - prepared.minZ() + 1;
            pendingPlan.prepared = prepared;
            pendingPlan.samples = new com.newfrontiers.planning.TerrainAnalyzer.RawSample[depth][width];
            pendingPlan.sampleMinX = prepared.minX();
            pendingPlan.sampleMinZ = prepared.minZ();
            pendingPlan.sampleRow = 0;
            pendingPlan.stage = PendingPlan.Stage.SAMPLE_ANCHOR;
            pendingPlan.waitTicks = 0;
            LOGGER.info("Bootstrap slot {} anchor {},{},{} snapshot start {}x{} prepMs={}",
                    slot.index, anchor.x(), anchor.y(), anchor.z(), width, depth,
                    (System.nanoTime() - prepStart) / 1_000_000);
            reschedule(1);
            return;
        }
        if (pendingPlan.stage == PendingPlan.Stage.SAMPLE_ANCHOR) {
            CityPlanService.PreparedBootstrapPlan prepared = pendingPlan.prepared;
            int width = prepared.maxX() - prepared.minX() + 1;
            int depth = prepared.maxZ() - prepared.minZ() + 1;
            int rows = 0;
            while (pendingPlan.sampleRow < depth && rows < SNAPSHOT_ROWS_PER_TICK) {
                int z = pendingPlan.sampleMinZ + pendingPlan.sampleRow;
                var row = pendingPlan.samples[pendingPlan.sampleRow];
                for (int ix = 0; ix < width; ix++) {
                    row[ix] = prepared.sampler().sample(pendingPlan.sampleMinX + ix, z);
                }
                pendingPlan.sampleRow++;
                rows++;
            }
            if (pendingPlan.sampleRow < depth) {
                reschedule(1);
                return;
            }
            final com.newfrontiers.planning.TerrainAnalyzer.RawSample[][] samples = pendingPlan.samples;
            final int minX = pendingPlan.sampleMinX;
            final int minZ = pendingPlan.sampleMinZ;
            final var snapshot = new com.newfrontiers.planning.TerrainAnalyzer.Sampler() {
                @Override
                public com.newfrontiers.planning.TerrainAnalyzer.RawSample sample(int x, int z) {
                    int ix = x - minX;
                    int iz = z - minZ;
                    if (iz < 0 || iz >= samples.length || ix < 0 || ix >= samples[iz].length) {
                        return com.newfrontiers.planning.TerrainAnalyzer.RawSample.unloaded(x, z);
                    }
                    var raw = samples[iz][ix];
                    return raw == null ? com.newfrontiers.planning.TerrainAnalyzer.RawSample.unloaded(x, z) : raw;
                }
            };
            final var request = pendingPlan.prepared.request();
            pendingPlan.prepared = null;
            pendingPlan.samples = null;
            pendingPlan.planStartNanos = System.nanoTime();
            pendingPlan.future = java.util.concurrent.CompletableFuture.supplyAsync(
                    () -> CityPlanService.runPreparedBootstrapPlan(request, snapshot));
            pendingPlan.stage = PendingPlan.Stage.WAIT_PLAN;
            pendingPlan.waitTicks = 0;
            // The snapshot is complete: release chunks while the pure planner runs off-thread.
            releaseTicket();
            reschedule(1);
            return;
        }
        if (pendingPlan.stage == PendingPlan.Stage.WAIT_PLAN) {
            if (pendingPlan.future == null || !pendingPlan.future.isDone()) {
                pendingPlan.waitTicks++;
                if (pendingPlan.waitTicks > 24_000) {
                    finishPlanAttempt(slot, pendingPlan, "background planning timeout");
                } else {
                    reschedule(1);
                }
                return;
            }
            CityPlanService.CandidatePlan candidate = null;
            String failure = "";
            try {
                candidate = pendingPlan.future.get();
            } catch (Exception e) {
                failure = "background planning failed: "
                        + (e.getCause() == null ? e.getMessage() : e.getCause().getMessage());
            }
            long planMs = pendingPlan.planStartNanos == 0L ? 0L
                    : (System.nanoTime() - pendingPlan.planStartNanos) / 1_000_000;
            pendingPlan.future = null;
            if (candidate == null) {
                pendingPlan.lastReason = failure.isBlank() ? "planning failed" : failure;
                if (tryNextAnchor(level, pendingPlan)) return;
                finishPlanAttempt(slot, pendingPlan, pendingPlan.lastReason);
                return;
            }
            LOGGER.info("Bootstrap slot {} attempt {} anchor {},{},{} plan accepted={} elapsedMs={} reason={}",
                    slot.index, pendingPlan.attempt, anchor.x(), anchor.y(), anchor.z(), candidate.accepted(),
                    planMs, candidate.accepted() ? "ok" : candidate.reason());
            if (!candidate.accepted() || candidate.blueprint() == null
                    || candidate.blueprint().envelope() == null) {
                pendingPlan.lastReason = candidate.reason() == null ? "plan rejected" : candidate.reason();
                if (tryNextAnchor(level, pendingPlan)) return;
                finishPlanAttempt(slot, pendingPlan, pendingPlan.lastReason);
                return;
            }
            CityBlueprint bp = candidate.blueprint();
            if (!envelopeInsideRegion(cfgOrJob(), bp.envelope())) {
                pendingPlan.lastReason = "blueprint envelope exceeds configured bootstrap region";
                if (tryNextAnchor(level, pendingPlan)) return;
                finishPlanAttempt(slot, pendingPlan, pendingPlan.lastReason);
                return;
            }
            if (!envelopeNonOverlapping(slot, bp.envelope())) {
                pendingPlan.lastReason = "blueprint envelope overlaps an existing planned settlement";
                if (tryNextAnchor(level, pendingPlan)) return;
                finishPlanAttempt(slot, pendingPlan, pendingPlan.lastReason);
                return;
            }
            // Success: persist global slot plan and advance.
            slot.planned = true;
            slot.accepted = true;
            slot.centerX = pendingPlan.centerX;
            slot.centerZ = pendingPlan.centerZ;
            slot.anchorX = anchor.x();
            slot.anchorY = anchor.y();
            slot.anchorZ = anchor.z();
            slot.envelopeMinX = bp.envelope().minX();
            slot.envelopeMaxX = bp.envelope().maxX();
            slot.envelopeMinZ = bp.envelope().minZ();
            slot.envelopeMaxZ = bp.envelope().maxZ();
            slot.planHash = layoutHash(bp);
            slot.attempts = pendingPlan.attempt + 1;
            slot.error = "";
            job.candidateCursor = 0;
            job.currentSlot++;
            job.message = "planned slot " + slot.index + " faction=" + slot.factionId + " center="
                    + slot.centerX + "," + slot.centerZ + " anchor=" + slot.anchorX + "," + slot.anchorY
                    + "," + slot.anchorZ + " envelope=[" + slot.envelopeMinX + ".." + slot.envelopeMaxX + ","
                    + slot.envelopeMinZ + ".." + slot.envelopeMaxZ + "] attempts=" + slot.attempts;
            pendingPlan = null;
            releaseTicket();
            persistAndContinue();
        }
    }

    /** Tries the next pre-selected anchor in this candidate; returns true when scheduling continues. */
    private boolean tryNextAnchor(ServerLevel level, PendingPlan pending) {
        int limit = Math.min(pending.anchors.size(), MAX_ANCHORS_PER_CANDIDATE);
        if (pending.anchorIndex + 1 >= limit) return false;
        if (pending.future != null) pending.future.cancel(false);
        pending.anchorIndex++;
        pending.currentAnchor = pending.anchors.get(pending.anchorIndex);
        pending.resetAnchorWork();
        ensureTicket(level.dimension(), SectionPos.blockToSectionCoord(pending.currentAnchor.x()),
                SectionPos.blockToSectionCoord(pending.currentAnchor.z()),
                NewFrontiersConfig.BOOTSTRAP_PLAN_RADIUS_CHUNKS.get());
        reschedule(1);
        return true;
    }

    private void finishPlanAttempt(WorldBootstrapJob.Slot slot, PendingPlan pending, String reason)
            throws SettlementDataException {
        slot.attempts = pending.attempt + 1;
        slot.error = reason == null ? "rejected" : reason;
        job.candidateCursor = pending.attempt + 1;
        if (pendingPlan != null && pendingPlan.future != null) pendingPlan.future.cancel(false);
        pendingPlan = null;
        releaseTicket();
        if (job.candidateCursor >= MAX_PLAN_ATTEMPTS) {
            fail("planning failed for slot " + slot.index + " (" + slot.factionId
                    + "): no accepted location after " + job.candidateCursor + " attempts; last=" + slot.error
                    + "; no settlements were created");
            return;
        }
        job.message = "planning slot " + slot.index + " attempt=" + job.candidateCursor + " rejected: " + slot.error;
        persist();
        reschedule(1);
    }

    private int[] candidateCenter(WorldBootstrapJob.Slot slot, int attempt) {
        if (attempt < 0 || attempt >= MAX_PLAN_ATTEMPTS) return null;
        int minX = job.centerX - job.regionSize / 2 + job.edgeMargin;
        int maxX = job.centerX + job.regionSize / 2 - 1 - job.edgeMargin;
        int minZ = job.centerZ - job.regionSize / 2 + job.edgeMargin;
        int maxZ = job.centerZ + job.regionSize / 2 - 1 - job.edgeMargin;
        int usableX = maxX - minX + 1;
        int usableZ = maxZ - minZ + 1;
        int cellMinX = minX + (int) ((long) slot.col * usableX / 3);
        int cellMaxX = minX + (int) ((long) (slot.col + 1) * usableX / 3) - 1;
        int cellMinZ = minZ + (int) ((long) slot.row * usableZ / 3);
        int cellMaxZ = minZ + (int) ((long) (slot.row + 1) * usableZ / 3) - 1;
        List<int[]> points = new ArrayList<>(MAX_PLAN_ATTEMPTS);
        for (int gz = 0; gz < CANDIDATE_GRID; gz++) {
            int z = cellMinZ + (int) ((long) (2 * gz + 1) * (cellMaxZ - cellMinZ) / (2 * CANDIDATE_GRID));
            for (int gx = 0; gx < CANDIDATE_GRID; gx++) {
                int x = cellMinX + (int) ((long) (2 * gx + 1) * (cellMaxX - cellMinX) / (2 * CANDIDATE_GRID));
                points.add(new int[] {x, z, gx, gz});
            }
        }
        long seed = job.worldSeed ^ ((long) slot.index * 0x9E3779B97F4A7C15L);
        points.sort((a, b) -> {
            long ha = mix64(seed ^ ((long) a[2] * 341873128712L) ^ ((long) a[3] * 132897987541L));
            long hb = mix64(seed ^ ((long) b[2] * 341873128712L) ^ ((long) b[3] * 132897987541L));
            int cmp = Long.compareUnsigned(ha, hb);
            if (cmp != 0) return cmp;
            cmp = Integer.compare(a[3], b[3]);
            return cmp != 0 ? cmp : Integer.compare(a[2], b[2]);
        });
        int[] chosen = points.get(attempt);
        return new int[] {chosen[0], chosen[1]};
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L;
        z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL;
        return z ^ (z >>> 31);
    }

    private boolean spacingValid(WorldBootstrapJob.Slot candidate, int x, int z) {
        long minDistSq = (long) job.spacing * job.spacing;
        for (WorldBootstrapJob.Slot other : job.slots) {
            if (other.index == candidate.index || !other.planned) continue;
            long dx = (long) other.centerX - x;
            long dz = (long) other.centerZ - z;
            if (dx * dx + dz * dz < minDistSq) return false;
        }
        for (SettlementRecord existing : data.settlements()) {
            long dx = (long) existing.center().getX() - x;
            long dz = (long) existing.center().getZ() - z;
            if (dx * dx + dz * dz < minDistSq) return false;
        }
        return true;
    }

    private boolean envelopeInsideRegion(BootstrapConfig cfg, CityBlueprint.Envelope env) {
        int minX = cfg.centerX() - cfg.regionSize() / 2 + cfg.edgeMargin();
        int maxX = cfg.centerX() + cfg.regionSize() / 2 - 1 - cfg.edgeMargin();
        int minZ = cfg.centerZ() - cfg.regionSize() / 2 + cfg.edgeMargin();
        int maxZ = cfg.centerZ() + cfg.regionSize() / 2 - 1 - cfg.edgeMargin();
        return env.minX() >= minX && env.maxX() <= maxX && env.minZ() >= minZ && env.maxZ() <= maxZ;
    }

    private boolean envelopeNonOverlapping(WorldBootstrapJob.Slot candidate, CityBlueprint.Envelope env) {
        for (WorldBootstrapJob.Slot other : job.slots) {
            if (other.index == candidate.index || !other.planned) continue;
            boolean separated = env.maxX() < other.envelopeMinX || other.envelopeMaxX < env.minX()
                    || env.maxZ() < other.envelopeMinZ || other.envelopeMaxZ < env.minZ();
            if (!separated) return false;
        }
        return true;
    }


    private static boolean chunksLoaded(ServerLevel level, int minCx, int maxCx, int minCz, int maxCz) {
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                if (level.getChunkSource().getChunkNow(cx, cz) == null) {
                    return false;
                }
            }
        }
        return true;
    }

    // ---- PLAN_VALIDATED --------------------------------------------------------------------
    private void stepPlanValidated() throws SettlementDataException {
        List<String> problems = validateGlobalPlan();
        if (!problems.isEmpty()) {
            fail("global plan validation failed: " + String.join("; ", problems));
            return;
        }
        job.phase = WorldBootstrapJob.Phase.CREATING_SETTLEMENTS;
        job.currentSlot = firstSlot(s -> !s.created);
        job.message = "global plan validated: 9 accepted settlements, 3 per canonical faction";
        job.updatedTick = SimulationClock.ticksThisSession();
        persist();
        LOGGER.info("World bootstrap global plan validated: spacing={} 9 slots 3 per faction",
                job.spacing);
        schedule(1);
    }

    private List<String> validateGlobalPlan() {
        List<String> problems = new ArrayList<>();
        if (job.slots.size() != WorldBootstrapJob.SLOT_COUNT) {
            problems.add("expected 9 slots but found " + job.slots.size());
            return problems;
        }
        Map<String, Integer> perFaction = new LinkedHashMap<>();
        for (String faction : WorldBootstrapJob.CANONICAL_FACTIONS) perFaction.put(faction, 0);
        for (WorldBootstrapJob.Slot slot : job.slots) {
            if (!slot.planned || !slot.accepted) {
                problems.add("slot " + slot.index + " is not accepted/planned");
                continue;
            }
            perFaction.merge(slot.factionId, 1, Integer::sum);
            if (!WorldBootstrapJob.CANONICAL_CULTURES.get(slot.factionId).equals(slot.cultureId)) {
                problems.add("slot " + slot.index + " culture does not match canonical faction");
            }
            if (slot.envelopeMaxX < slot.envelopeMinX || slot.envelopeMaxZ < slot.envelopeMinZ) {
                problems.add("slot " + slot.index + " envelope bounds invalid");
            }
        }
        for (String faction : WorldBootstrapJob.CANONICAL_FACTIONS) {
            if (perFaction.getOrDefault(faction, 0) != WorldBootstrapJob.SETTLEMENTS_PER_FACTION) {
                problems.add("faction " + faction + " has " + perFaction.getOrDefault(faction, 0)
                        + " planned settlements, expected 3");
            }
        }
        long minDistSq = (long) job.spacing * job.spacing;
        for (int i = 0; i < job.slots.size(); i++) {
            WorldBootstrapJob.Slot a = job.slots.get(i);
            if (!a.planned) continue;
            for (int j = i + 1; j < job.slots.size(); j++) {
                WorldBootstrapJob.Slot b = job.slots.get(j);
                if (!b.planned) continue;
                long dx = (long) a.centerX - b.centerX;
                long dz = (long) a.centerZ - b.centerZ;
                if (dx * dx + dz * dz < minDistSq) {
                    problems.add("slots " + i + "/" + j + " violate spacing " + job.spacing);
                }
                boolean separated = a.envelopeMaxX < b.envelopeMinX || b.envelopeMaxX < a.envelopeMinX
                        || a.envelopeMaxZ < b.envelopeMinZ || b.envelopeMaxZ < a.envelopeMinZ;
                if (!separated) problems.add("slots " + i + "/" + j + " envelopes overlap");
            }
        }
        return problems;
    }

    // ---- CREATING_SETTLEMENTS --------------------------------------------------------------
    private void stepCreating() throws SettlementDataException {
        if (job.currentSlot >= job.slots.size()) {
            job.phase = WorldBootstrapJob.Phase.INITIALIZING_ECONOMIES;
            job.currentSlot = 0;
            pendingCreate = null;
            persistAndContinue();
            return;
        }
        WorldBootstrapJob.Slot slot = job.slots.get(job.currentSlot);
        if (slot.created) {
            UUID sid = uuidOrNull(slot.settlementId);
            if (sid != null && data.get(sid).isPresent()) {
                job.currentSlot++;
                pendingPlan = null;
                pendingCreate = null;
                releaseTicket();
                persistAndContinue();
                return;
            }
        }
        if (slot.settlementId.isBlank()) {
            SlotPair adopted = adoptExistingSlot(slot);
            if (adopted != null) {
                pendingCreate = null;
                applyCreatedSlot(slot, adopted.record);
                persistAndContinue();
                return;
            }
        }
        ServerLevel level = server.overworld();
        if (level == null) {
            fail("Overworld is unavailable");
            return;
        }
        if (pendingCreate == null || pendingCreate.slotIndex != slot.index) {
            if (pendingCreate != null && pendingCreate.future != null) pendingCreate.future.cancel(false);
            pendingCreate = new PendingCreate(slot.index, slot.anchorX, slot.anchorY, slot.anchorZ);
            ensureTicket(level.dimension(), SectionPos.blockToSectionCoord(slot.anchorX),
                    SectionPos.blockToSectionCoord(slot.anchorZ),
                    NewFrontiersConfig.BOOTSTRAP_PLAN_RADIUS_CHUNKS.get());
        }
        int anchorMinCx = Math.floorDiv(slot.anchorX - 160, 16);
        int anchorMaxCx = Math.floorDiv(slot.anchorX + 160, 16);
        int anchorMinCz = Math.floorDiv(slot.anchorZ - 160, 16);
        int anchorMaxCz = Math.floorDiv(slot.anchorZ + 160, 16);
        if (pendingCreate.stage == PendingCreate.Stage.WAIT_CHUNKS) {
            if (!chunksLoaded(level, anchorMinCx, anchorMaxCx, anchorMinCz, anchorMaxCz)) {
                pendingCreate.waitTicks++;
                if (pendingCreate.waitTicks > MAX_WAIT_TICKS) {
                    fail("chunk load timeout creating slot " + slot.index + " at " + slot.anchorX + ","
                            + slot.anchorZ);
                } else {
                    reschedule(1);
                }
                return;
            }
            int centerY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, slot.centerX, slot.centerZ);
            pendingCreate.centerY = centerY;
            BlockPos requestedCenter = new BlockPos(slot.centerX, centerY, slot.centerZ);
            CityBlueprint.Point3 anchor = new CityBlueprint.Point3(slot.anchorX, slot.anchorY, slot.anchorZ);
            try {
                pendingCreate.prepared = cityPlan.prepareBootstrapPlan(slot.name, slot.cultureId,
                        slot.factionId, level, requestedCenter, anchor, new PlannerConfig(), "GEN2_BOOTSTRAP");
            } catch (SettlementDataException | RuntimeException e) {
                slot.error = "creation planning inputs failed: " + e.getMessage();
                fail("creating slot " + slot.index + " failed: " + e.getMessage());
                return;
            }
            int width = pendingCreate.prepared.maxX() - pendingCreate.prepared.minX() + 1;
            int depth = pendingCreate.prepared.maxZ() - pendingCreate.prepared.minZ() + 1;
            pendingCreate.samples = new com.newfrontiers.planning.TerrainAnalyzer.RawSample[depth][width];
            pendingCreate.sampleMinX = pendingCreate.prepared.minX();
            pendingCreate.sampleMinZ = pendingCreate.prepared.minZ();
            pendingCreate.sampleRow = 0;
            pendingCreate.stage = PendingCreate.Stage.SAMPLE;
        }
        if (pendingCreate.stage == PendingCreate.Stage.SAMPLE) {
            CityPlanService.PreparedBootstrapPlan prepared = pendingCreate.prepared;
            int width = prepared.maxX() - prepared.minX() + 1;
            int depth = prepared.maxZ() - prepared.minZ() + 1;
            int rows = 0;
            while (pendingCreate.sampleRow < depth && rows < SNAPSHOT_ROWS_PER_TICK) {
                int z = pendingCreate.sampleMinZ + pendingCreate.sampleRow;
                var row = pendingCreate.samples[pendingCreate.sampleRow];
                for (int ix = 0; ix < width; ix++) {
                    row[ix] = prepared.sampler().sample(pendingCreate.sampleMinX + ix, z);
                }
                pendingCreate.sampleRow++;
                rows++;
            }
            if (pendingCreate.sampleRow < depth) {
                reschedule(1);
                return;
            }
            final com.newfrontiers.planning.TerrainAnalyzer.RawSample[][] samples = pendingCreate.samples;
            final int minX = pendingCreate.sampleMinX;
            final int minZ = pendingCreate.sampleMinZ;
            final var snapshot = new com.newfrontiers.planning.TerrainAnalyzer.Sampler() {
                @Override
                public com.newfrontiers.planning.TerrainAnalyzer.RawSample sample(int x, int z) {
                    int ix = x - minX;
                    int iz = z - minZ;
                    if (iz < 0 || iz >= samples.length || ix < 0 || ix >= samples[iz].length) {
                        return com.newfrontiers.planning.TerrainAnalyzer.RawSample.unloaded(x, z);
                    }
                    var raw = samples[iz][ix];
                    return raw == null ? com.newfrontiers.planning.TerrainAnalyzer.RawSample.unloaded(x, z) : raw;
                }
            };
            final var request = prepared.request();
            pendingCreate.prepared = null;
            pendingCreate.samples = null;
            pendingCreate.planStartNanos = System.nanoTime();
            pendingCreate.future = java.util.concurrent.CompletableFuture.supplyAsync(
                    () -> CityPlanService.runPreparedBootstrapPlan(request, snapshot));
            pendingCreate.stage = PendingCreate.Stage.WAIT_PLAN;
            pendingCreate.waitTicks = 0;
            releaseTicket();
            reschedule(1);
            return;
        }
        if (pendingCreate.stage == PendingCreate.Stage.WAIT_PLAN) {
            if (pendingCreate.future == null || !pendingCreate.future.isDone()) {
                pendingCreate.waitTicks++;
                if (pendingCreate.waitTicks > 24_000) {
                    fail("background creation planning timeout for slot " + slot.index);
                } else {
                    reschedule(1);
                }
                return;
            }
            CityPlanService.CandidatePlan candidate = null;
            String failure = "";
            try {
                candidate = pendingCreate.future.get();
            } catch (Exception e) {
                failure = "background creation planning failed: "
                        + (e.getCause() == null ? e.getMessage() : e.getCause().getMessage());
            }
            long planMs = pendingCreate.planStartNanos == 0L ? 0L
                    : (System.nanoTime() - pendingCreate.planStartNanos) / 1_000_000;
            pendingCreate.future = null;
            LOGGER.info("Bootstrap slot {} creation plan accepted={} elapsedMs={} reason={}",
                    slot.index, candidate != null && candidate.accepted(), planMs,
                    candidate == null ? failure : (candidate.accepted() ? "ok" : candidate.reason()));
            if (candidate == null || !candidate.accepted() || candidate.blueprint() == null) {
                String reason = candidate == null ? (failure.isBlank() ? "planning failed" : failure)
                        : (candidate.reason() == null ? "plan rejected" : candidate.reason());
                if (candidate == null) {
                    slot.error = "creation planning failed: " + reason;
                    fail("creating slot " + slot.index + " failed: " + reason);
                    return;
                }
                recoverSlotCreation(slot, "creation planning rejected: " + reason);
                return;
            }
            CityBlueprint actual = candidate.blueprint();
            if (actual.anchor() == null || actual.envelope() == null
                    || actual.anchor().x() != slot.anchorX || actual.anchor().y() != slot.anchorY
                    || actual.anchor().z() != slot.anchorZ
                    || actual.envelope().minX() != slot.envelopeMinX || actual.envelope().maxX() != slot.envelopeMaxX
                    || actual.envelope().minZ() != slot.envelopeMinZ || actual.envelope().maxZ() != slot.envelopeMaxZ) {
                recoverSlotCreation(slot, "prepared plan did not match validated global plan");
                return;
            }
            // Persist intent before world mutation.
            job.message = "creating slot " + slot.index + " " + slot.name + " at " + slot.centerX + ","
                    + slot.centerZ + " anchor=" + slot.anchorX + "," + slot.anchorY + "," + slot.anchorZ;
            persist();
            BlockPos requestedCenter = new BlockPos(slot.centerX, pendingCreate.centerY, slot.centerZ);
            CityBlueprint.Point3 anchor = new CityBlueprint.Point3(slot.anchorX, slot.anchorY, slot.anchorZ);
            CityPlanService.CreateDefaultResult result;
            try {
                result = cityPlan.createSettlementFromPreparedBlueprint(slot.name, slot.cultureId,
                        slot.factionId, level, requestedCenter, anchor, actual, SimulationClock.ticksThisSession());
            } catch (SettlementDataException | RuntimeException e) {
                slot.error = "creation failed: " + e.getMessage();
                fail("creating slot " + slot.index + " failed: " + e.getMessage());
                return;
            }
            pendingCreate = null;
            applyCreatedSlot(slot, result.settlement());
            slot.archiveRevision = result.archive().currentRevision();
            job.updatedTick = SimulationClock.ticksThisSession();
            job.message = "created slot " + slot.index + " settlement=" + slot.settlementId + " at "
                    + slot.centerX + "," + slot.centerZ;
            persist();
            releaseTicket();
            pendingPlan = null;
            schedule(1);
        }
    }

    private record SlotPair(SettlementRecord record) {
    }

    private SlotPair adoptExistingSlot(WorldBootstrapJob.Slot slot) {
        // Recovery after crash between settlement creation and job persistence: adopt only a
        // settlement exactly matching this slot's planned center/culture/faction and blueprint anchor.
        for (SettlementRecord rec : data.settlements()) {
            if (!rec.dimension().equals(Level.OVERWORLD)
                    && server.overworld() != null
                    && !rec.dimension().equals(server.overworld().dimension())) continue;
            if (rec.center().getX() != slot.centerX || rec.center().getZ() != slot.centerZ) continue;
            if (!rec.factionId().equals(slot.factionId) || !rec.cultureId().equals(slot.cultureId)) continue;
            CityBlueprintArchive archive = cityPlan.archive(rec.id());
            CityBlueprint bp = archive.currentBlueprint();
            if (bp == null || bp.anchor() == null || bp.envelope() == null) continue;
            if (bp.anchor().x() != slot.anchorX || bp.anchor().y() != slot.anchorY
                    || bp.anchor().z() != slot.anchorZ) continue;
            if (bp.envelope().minX() != slot.envelopeMinX || bp.envelope().maxX() != slot.envelopeMaxX
                    || bp.envelope().minZ() != slot.envelopeMinZ || bp.envelope().maxZ() != slot.envelopeMaxZ) {
                continue;
            }
            return new SlotPair(rec);
        }
        return null;
    }

    /** Re-plans one uncreated slot after terrain/world drift instead of permanently failing the job. */
    private void recoverSlotCreation(WorldBootstrapJob.Slot slot, String reason) throws SettlementDataException {
        if (pendingCreate != null && pendingCreate.future != null) pendingCreate.future.cancel(false);
        pendingCreate = null;
        pendingPlan = null;
        releaseTicket();
        if (slot.attempts >= MAX_PLAN_ATTEMPTS) {
            slot.planned = false;
            slot.accepted = false;
            slot.error = reason;
            fail("creating slot " + slot.index + " failed after " + slot.attempts
                    + " attempts: " + reason + "; no settlement was created for this slot");
            return;
        }
        slot.planned = false;
        slot.accepted = false;
        slot.error = reason;
        job.phase = WorldBootstrapJob.Phase.PLANNING;
        job.currentSlot = slot.index;
        job.candidateCursor = Math.max(1, slot.attempts);
        job.message = "re-planning slot " + slot.index + " after creation drift: " + reason;
        job.updatedTick = SimulationClock.ticksThisSession();
        persist();
        LOGGER.warn("Bootstrap slot {} creation mismatch; re-planning from candidate {}: {}",
                slot.index, job.candidateCursor, reason);
        schedule(1);
    }
    private void applyCreatedSlot(WorldBootstrapJob.Slot slot, SettlementRecord record) {
        slot.settlementId = record.id().toString();
        slot.created = true;
        slot.error = "";
        slot.archiveRevision = cityPlan.archive(record.id()).currentRevision();
        job.currentSlot = slot.index + 1;
        if (job.currentSlot >= job.slots.size()) {
            job.phase = WorldBootstrapJob.Phase.INITIALIZING_ECONOMIES;
            job.currentSlot = 0;
        }
        job.updatedTick = SimulationClock.ticksThisSession();
    }

    // ---- INITIALIZING_ECONOMIES ------------------------------------------------------------
    private void stepEconomies() throws SettlementDataException {
        if (job.currentSlot >= job.slots.size()) {
            job.phase = WorldBootstrapJob.Phase.PREPARING_SETTLEMENTS;
            job.currentSlot = 0;
            prepWaitTicks = 0;
            persistAndContinue();
            return;
        }
        WorldBootstrapJob.Slot slot = job.slots.get(job.currentSlot);
        if (slot.economyInitialized) {
            job.currentSlot++;
            persistAndContinue();
            return;
        }
        UUID sid = uuidOrNull(slot.settlementId);
        if (sid == null || data.get(sid).isEmpty()) {
            fail("economy initialization failed: slot " + slot.index + " settlement is missing");
            return;
        }
        // SettlementService.create already ensures the canonical economy (empty StockLedger,
        // default treasury). Repeated ensureEconomy is idempotent and never mints stock.
        data.ensureEconomy(sid);
        if (!slot.testProvisioned) {
            applyTestProvision(slot, sid);
            slot.testProvisioned = true;
        }
        slot.economyInitialized = true;
        job.currentSlot = slot.index + 1;
        job.message = "economy initialized slot " + slot.index + " settlement=" + sid;
        job.updatedTick = SimulationClock.ticksThisSession();
        persist();
        schedule(1);
    }

    private static Map<ItemResource, Long> parseTestProvision() {
        String raw = NewFrontiersConfig.BOOTSTRAP_TEST_PROVISION_STOCK.get();
        if (raw == null || raw.isBlank()) return Map.of();
        Map<ItemResource, Long> out = new LinkedHashMap<>();
        for (String part : raw.split(",")) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) continue;
            int eq = trimmed.lastIndexOf('=');
            if (eq <= 0) throw new IllegalArgumentException("expected resource=amount entry: " + trimmed);
            ResourceLocation id = ResourceLocation.parse(trimmed.substring(0, eq).trim());
            long amount = Long.parseLong(trimmed.substring(eq + 1).trim());
            if (amount <= 0) throw new IllegalArgumentException("amount must be positive: " + trimmed);
            out.merge(ItemResource.of(id), amount, Long::sum);
        }
        return out;
    }

    private String validateTestProvisionConfig() {
        try {
            parseTestProvision();
            return "";
        } catch (RuntimeException e) {
            return "invalid bootstrapTestProvisionStock: " + e.getMessage();
        }
    }

    private void applyTestProvision(WorldBootstrapJob.Slot slot, UUID sid) throws SettlementDataException {
        Map<ItemResource, Long> provision = parseTestProvision();
        if (provision.isEmpty()) return;
        EconomyService economy = EconomyService.current().orElse(null);
        if (economy == null) {
            throw new SettlementDataException("test acceleration requires EconomyService");
        }
        long tick = SimulationClock.ticksThisSession();
        for (Map.Entry<ItemResource, Long> entry : provision.entrySet()) {
            String receipt = "bootstrap-test-provision:" + sid + ":" + entry.getKey().itemId();
            if (data.isOperationApplied(receipt)) continue;
            try {
                economy.addStock(sid, entry.getKey(), entry.getValue());
            } catch (RuntimeException | com.newfrontiers.economy.EconomyDataException e) {
                throw new SettlementDataException("test acceleration stock provision failed: " + e.getMessage(), e);
            }
            data.recordOperationApplied(receipt, "bootstrap-test-provision", tick);
        }
    }

    // ---- PREPARING_SETTLEMENTS -------------------------------------------------------------
    private void stepPreparing() throws SettlementDataException {
        if (job.currentSlot >= job.slots.size()) {
            job.phase = WorldBootstrapJob.Phase.STARTING_DEVELOPMENT;
            job.currentSlot = 0;
            releaseTicket();
            persistAndContinue();
            return;
        }
        WorldBootstrapJob.Slot slot = job.slots.get(job.currentSlot);
        if (slot.prepComplete) {
            job.currentSlot++;
            releaseTicket();
            prepWaitTicks = 0;
            persistAndContinue();
            return;
        }
        UUID sid = uuidOrNull(slot.settlementId);
        if (sid == null || data.get(sid).isEmpty()) {
            fail("preparation failed: slot " + slot.index + " settlement is missing");
            return;
        }
        // Ensure the envelope chunk bbox stays loaded while preparation executes.
        if (!ensureEnvelopeChunksLoaded(slot, sid, null)) {
            prepWaitTicks++;
            if (prepWaitTicks > MAX_WAIT_TICKS) {
                fail("preparation chunk load timeout for slot " + slot.index);
            } else {
                reschedule(1);
            }
            return;
        }
        prepWaitTicks = 0;
        // Fast wait: while a preparation project is executing, avoid re-parsing the large
        // blueprint archive/ledger every tick. The existing ConstructionService executes it.
        ConstructionProject activePreparation = null;
        for (ConstructionProject project : data.projectsForSettlement(sid)) {
            if (project.buildingId().getPath().equals("terrain_works") && !project.status().isTerminal()) {
                activePreparation = project;
                break;
            }
        }
        if (activePreparation != null) {
            boolean materialFreeRetry = activePreparation.buildingId().getPath().equals("terrain_works")
                    && activePreparation.requiredMaterials().isEmpty();
            if (activePreparation.status() == ProjectStatus.PAUSED
                    || (materialFreeRetry && activePreparation.status() == ProjectStatus.WAITING_FOR_MATERIALS)) {
                if (slot.prepAttempts >= MAX_PREP_ATTEMPTS) {
                    fail("preparation stalled for slot " + slot.index + " after " + slot.prepAttempts
                            + " attempts: " + activePreparation.message());
                    return;
                }
                LOGGER.warn("Bootstrap preparation slot {} retrying paused/failed batch {}: {}",
                        slot.index, activePreparation.id(), activePreparation.message());
                data.updateProject(activePreparation.withStatus(ProjectStatus.CANCELLED,
                        "bootstrap preparation retry: " + activePreparation.message(),
                        SimulationClock.ticksThisSession()));
                activePreparation = null;
            } else {
                reschedule(1);
                return;
            }
        }
        // No active preparation batch: reconcile completed/failed batches once, then finish or
        // plan the next bounded batch.
        CityBlueprintArchive archive = cityPlan.reconcile(sid);
        if (archive.currentBlueprint() == null) {
            fail("preparation failed: slot " + slot.index + " has no blueprint");
            return;
        }
        if (archive.preparationComplete()) {
            slot.prepComplete = true;
            slot.error = "";
            job.currentSlot = slot.index + 1;
            job.message = "prepared slot " + slot.index + " settlement=" + sid
                    + " revision=" + archive.currentRevision();
            job.updatedTick = SimulationClock.ticksThisSession();
            releaseTicket();
            persist();
            schedule(1);
            return;
        }
        if (slot.prepAttempts >= MAX_PREP_ATTEMPTS) {
            fail("preparation failed for slot " + slot.index + " after " + slot.prepAttempts
                    + " attempts: " + archive.lastError());
            return;
        }
        // Persist the attempt intent before planning mutates world/project data.
        slot.prepAttempts++;
        slot.error = "";
        job.message = "planning preparation slot " + slot.index + " attempt=" + slot.prepAttempts;
        job.updatedTick = SimulationClock.ticksThisSession();
        persist();
        try {
            CityPlanService.PrepareResult result = cityPlan.prepare(sid);
            slot.error = "";
            job.message = "preparation slot " + slot.index + " status=" + result.status()
                    + " project=" + result.projectId() + " " + result.message();
            job.updatedTick = SimulationClock.ticksThisSession();
            persist();
        } catch (SettlementDataException | RuntimeException e) {
            slot.error = e.getMessage() == null ? e.toString() : e.getMessage();
            if (slot.prepAttempts >= MAX_PREP_ATTEMPTS) {
                fail("preparation planning failed for slot " + slot.index + ": " + slot.error);
                return;
            }
            persist();
        }
        reschedule(1);
    }

    private boolean ensureEnvelopeChunksLoaded(WorldBootstrapJob.Slot slot, UUID sid, CityBlueprint bp) {
        int minX = slot.envelopeMinX;
        int maxX = slot.envelopeMaxX;
        int minZ = slot.envelopeMinZ;
        int maxZ = slot.envelopeMaxZ;
        if (bp != null && bp.envelope() != null) {
            minX = Math.min(minX, bp.envelope().minX());
            maxX = Math.max(maxX, bp.envelope().maxX());
            minZ = Math.min(minZ, bp.envelope().minZ());
            maxZ = Math.max(maxZ, bp.envelope().maxZ());
        }
        int minChunkX = Math.floorDiv(minX - 48, 16);
        int maxChunkX = Math.floorDiv(maxX + 48, 16);
        int minChunkZ = Math.floorDiv(minZ - 48, 16);
        int maxChunkZ = Math.floorDiv(maxZ + 48, 16);
        int centerChunkX = Math.floorDiv(minChunkX + maxChunkX, 2);
        int centerChunkZ = Math.floorDiv(minChunkZ + maxChunkZ, 2);
        int radiusX = Math.max(centerChunkX - minChunkX, maxChunkX - centerChunkX) + 1;
        int radiusZ = Math.max(centerChunkZ - minChunkZ, maxChunkZ - centerChunkZ) + 1;
        int radius = Math.max(radiusX, radiusZ);
        ServerLevel level = server.getLevel(Level.OVERWORLD);
        if (level == null) return false;
        ensureTicket(level.dimension(), centerChunkX, centerChunkZ, radius);
        return chunksLoaded(level, minChunkX, maxChunkX, minChunkZ, maxChunkZ);
    }

    // ---- STARTING_DEVELOPMENT --------------------------------------------------------------
    private void stepDevelopment() throws SettlementDataException {
        SettlementDevelopmentConstructionService development =
                SettlementDevelopmentConstructionService.current().orElse(null);
        if (development == null) {
            fail("development construction service is unavailable");
            return;
        }
        for (WorldBootstrapJob.Slot slot : job.slots) {
            UUID sid = uuidOrNull(slot.settlementId);
            if (!slot.created || sid == null || data.get(sid).isEmpty()) {
                fail("development start failed: slot " + slot.index + " settlement missing");
                return;
            }
        }
        int generated = 0;
        try {
            generated = development.generateNeeds();
        } catch (RuntimeException e) {
            fail("development needs generation failed: " + e.getMessage());
            return;
        }
        for (WorldBootstrapJob.Slot slot : job.slots) {
            slot.developmentStarted = true;
        }
        job.phase = WorldBootstrapJob.Phase.COMPLETED;
        job.currentSlot = job.slots.size();
        job.message = "bootstrap completed: 9 settlements (3 per canonical faction), 9 prepared, "
                + "development needs generated=" + generated;
        job.updatedTick = SimulationClock.ticksThisSession();
        releaseTicket();
        persist();
        ensureDevelopmentTickets();
        scheduleMaintenance();
        LOGGER.info("World bootstrap COMPLETED: {}", job.message);
    }

    // ---- helpers ---------------------------------------------------------------------------
    private void persistAndContinue() throws SettlementDataException {
        job.updatedTick = SimulationClock.ticksThisSession();
        persist();
        schedule(1);
    }

    private void persist() throws SettlementDataException {
        if (job == null) return;
        job.updatedTick = SimulationClock.ticksThisSession();
        data.putWorldBootstrapJobJson(job.toJsonString());
    }

    private void fail(String message) {
        if (job == null) return;
        job.phase = WorldBootstrapJob.Phase.FAILED;
        job.message = message == null ? "bootstrap failed" : message;
        job.updatedTick = SimulationClock.ticksThisSession();
        if (pendingPlan != null && pendingPlan.future != null) pendingPlan.future.cancel(false);
        if (pendingCreate != null && pendingCreate.future != null) pendingCreate.future.cancel(false);
        pendingPlan = null;
        pendingCreate = null;
        waitTicks = 0;
        prepWaitTicks = 0;
        releaseTicket();
        releaseDevelopmentTickets();
        try {
            persist();
        } catch (SettlementDataException e) {
            LOGGER.error("Could not persist failed bootstrap job", e);
        }
        LOGGER.warn("World bootstrap FAILED: {}", job.message);
    }

    private record BootstrapConfig(int regionSize, int spacing, int centerX, int centerZ, int edgeMargin) {
        String fingerprint(long seed) {
            return "v" + WorldBootstrapJob.VERSION + "|seed=" + seed + "|region=" + regionSize
                    + "|spacing=" + spacing + "|center=" + centerX + "," + centerZ + "|margin=" + edgeMargin;
        }
    }

    private BootstrapConfig currentConfig() {
        int regionSize = NewFrontiersConfig.BOOTSTRAP_REGION_SIZE.get();
        int spacing = NewFrontiersConfig.BOOTSTRAP_SPACING.get();
        int margin = NewFrontiersConfig.BOOTSTRAP_EDGE_MARGIN.get();
        int centerX;
        int centerZ;
        if (NewFrontiersConfig.BOOTSTRAP_CENTER_AT_SPAWN.get()) {
            var spawn = server.overworld().getSharedSpawnPos();
            centerX = spawn.getX();
            centerZ = spawn.getZ();
        } else {
            centerX = NewFrontiersConfig.BOOTSTRAP_CENTER_X.get();
            centerZ = NewFrontiersConfig.BOOTSTRAP_CENTER_Z.get();
        }
        return new BootstrapConfig(regionSize, spacing, centerX, centerZ, margin);
    }

    private static String validateConfig(BootstrapConfig cfg) {
        List<String> problems = new ArrayList<>();
        if (cfg.regionSize() < 1500) problems.add("regionSize < 1500");
        if (cfg.spacing() < 500 || cfg.spacing() > 1000) problems.add("spacing outside 500..1000");
        int planRadiusChunks = NewFrontiersConfig.BOOTSTRAP_PLAN_RADIUS_CHUNKS.get();
        int minimumMargin = Math.max(100, planRadiusChunks * 16 + 128);
        if (cfg.edgeMargin() < minimumMargin) {
            problems.add("edgeMargin " + cfg.edgeMargin() + " < required " + minimumMargin
                    + " for planRadiusChunks=" + planRadiusChunks + " plus anchor search");
        }
        int usable = cfg.regionSize() - 2 * cfg.edgeMargin();
        if (usable < 3 * cfg.spacing()) {
            problems.add("usable region " + usable + " too small for 3x3 cells/spacing " + cfg.spacing());
        }
        return String.join("; ", problems);
    }

    private static boolean sameConfig(BootstrapConfig cfg, WorldBootstrapJob job) {
        return job.regionSize == cfg.regionSize() && job.spacing == cfg.spacing()
                && job.centerX == cfg.centerX() && job.centerZ == cfg.centerZ()
                && job.edgeMargin == cfg.edgeMargin();
    }

    private BootstrapConfig cfgOrJob() {
        return new BootstrapConfig(job.regionSize, job.spacing, job.centerX, job.centerZ, job.edgeMargin);
    }

    /** Keeps completed bootstrap settlement envelopes loaded for autonomous Gen3 development. */
    private void ensureDevelopmentTickets() {
        if (job == null || job.phase != WorldBootstrapJob.Phase.COMPLETED) return;
        ServerLevel level = server.getLevel(Level.OVERWORLD);
        if (level == null) return;
        java.util.Set<UUID> valid = new HashSet<>();
        for (WorldBootstrapJob.Slot slot : job.slots) {
            UUID sid = uuidOrNull(slot.settlementId);
            if (sid == null || !slot.created || !slot.developmentStarted) continue;
            if (data.get(sid).isEmpty() || data.isSettlementDestroyed(sid) || data.isSettlementLiquidating(sid)) {
                removeSupportTicket(sid);
                continue;
            }
            valid.add(sid);
            int minCx = Math.floorDiv(slot.envelopeMinX - 16, 16);
            int maxCx = Math.floorDiv(slot.envelopeMaxX + 16, 16);
            int minCz = Math.floorDiv(slot.envelopeMinZ - 16, 16);
            int maxCz = Math.floorDiv(slot.envelopeMaxZ + 16, 16);
            int centerCx = Math.floorDiv(minCx + maxCx, 2);
            int centerCz = Math.floorDiv(minCz + maxCz, 2);
            int radius = Math.max(Math.max(centerCx - minCx, maxCx - centerCx),
                    Math.max(centerCz - minCz, maxCz - centerCz)) + 1;
            radius = Math.max(1, Math.min(radius, 20));
            ChunkPos center = new ChunkPos(centerCx, centerCz);
            SupportTicket existing = developmentTickets.get(sid);
            if (existing != null && existing.dimension.equals(level.dimension())
                    && existing.center.equals(center) && existing.radius == radius) {
                continue;
            }
            removeSupportTicket(sid);
            level.getChunkSource().addRegionTicket(TicketType.FORCED, center, radius, center);
            developmentTickets.put(sid, new SupportTicket(level.dimension(), center, radius));
        }
        for (UUID tracked : new ArrayList<>(developmentTickets.keySet())) {
            if (!valid.contains(tracked)) removeSupportTicket(tracked);
        }
    }

    private void removeSupportTicket(UUID sid) {
        SupportTicket existing = developmentTickets.remove(sid);
        if (existing == null) return;
        ServerLevel oldLevel = server.getLevel(existing.dimension);
        if (oldLevel != null) {
            oldLevel.getChunkSource().removeRegionTicket(TicketType.FORCED, existing.center,
                    existing.radius, existing.center);
        }
    }

    private void scheduleMaintenance() {
        if (!active || scheduler == null || job == null || job.phase != WorldBootstrapJob.Phase.COMPLETED
                || maintenanceScheduled) return;
        maintenanceScheduled = true;
        try {
            scheduler.scheduleUnique(200L, 80, "bootstrap:maintenance", "bootstrap", this::maintenanceTick);
        } catch (RuntimeException e) {
            maintenanceScheduled = false;
        }
    }

    private void maintenanceTick() {
        maintenanceScheduled = false;
        if (!active || job == null || job.phase != WorldBootstrapJob.Phase.COMPLETED) return;
        ensureDevelopmentTickets();
        scheduleMaintenance();
    }

    private void releaseDevelopmentTickets() {
        for (SupportTicket support : developmentTickets.values()) {
            ServerLevel level = server.getLevel(support.dimension);
            if (level != null) {
                level.getChunkSource().removeRegionTicket(TicketType.FORCED, support.center,
                        support.radius, support.center);
            }
        }
        developmentTickets.clear();
    }
    private void ensureTicket(ResourceKey<Level> dimension, int chunkX, int chunkZ, int radius) {
        if (ticket != null && ticket.dimension.equals(dimension)
                && ticket.center.x == chunkX && ticket.center.z == chunkZ && ticket.radius == radius) {
            return;
        }
        releaseTicket();
        ServerLevel level = server.getLevel(dimension);
        if (level == null) return;
        ChunkPos pos = new ChunkPos(chunkX, chunkZ);
        int bounded = Math.max(1, Math.min(radius, 20));
        level.getChunkSource().addRegionTicket(TicketType.FORCED, pos, bounded, pos);
        ticket = new Ticket(dimension, pos, bounded);
        waitTicks = 0;
    }

    private void releaseTicket() {
        if (ticket == null) return;
        ServerLevel level = server.getLevel(ticket.dimension);
        if (level != null) {
            level.getChunkSource().removeRegionTicket(TicketType.FORCED, ticket.center, ticket.radius,
                    ticket.center);
        }
        ticket = null;
    }

    private static UUID uuidOrNull(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String layoutHash(CityBlueprint bp) {
        StringBuilder sb = new StringBuilder();
        sb.append(bp.seed()).append('|').append(bp.configFingerprint()).append('|')
                .append(bp.anchor().x()).append(',').append(bp.anchor().y()).append(',').append(bp.anchor().z())
                .append('|').append(bp.envelope().minX()).append(',').append(bp.envelope().maxX()).append(',')
                .append(bp.envelope().minZ()).append(',').append(bp.envelope().maxZ());
        if (bp.barn() != null) {
            sb.append("|barn=").append(bp.barn().buildingId()).append('@')
                    .append(bp.barn().origin().x()).append(',').append(bp.barn().origin().y()).append(',')
                    .append(bp.barn().origin().z());
        }
        for (CityBlueprint.Plot plot : bp.plots()) {
            sb.append("|m=").append(plot.id()).append(':').append(plot.buildingId()).append('@')
                    .append(plot.origin().x()).append(',').append(plot.origin().y()).append(',')
                    .append(plot.origin().z());
        }
        for (CityBlueprint.Plot plot : bp.productionPlots()) {
            sb.append("|p=").append(plot.id()).append(':').append(plot.buildingId()).append('@')
                    .append(plot.origin().x()).append(',').append(plot.origin().y()).append(',')
                    .append(plot.origin().z());
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : digest) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (Exception e) {
            return Integer.toHexString(sb.toString().hashCode());
        }
    }

    public List<String> statusLines() {
        List<String> lines = new ArrayList<>();
        if (loadError != null && !loadError.isBlank()) {
            lines.add("bootstrap=UNAVAILABLE error=" + loadError);
            return lines;
        }
        if (job == null) {
            lines.add("bootstrap=NOT_STARTED use /nf start");
            return lines;
        }
        lines.add("bootstrap phase=" + job.phase + " planned=" + job.countPlanned() + "/9 created="
                + job.countCreated() + "/9 economy=" + job.countEconomyInitialized() + "/9 prepared="
                + job.countPrepared() + "/9 development=" + job.countDevelopmentStarted() + "/9 region="
                + job.regionSize + " spacing=" + job.spacing + " center=" + job.centerX + "," + job.centerZ
                + " margin=" + job.edgeMargin + " currentSlot=" + job.currentSlot
                + (job.message == null || job.message.isBlank() ? "" : " message=" + job.message));
        for (WorldBootstrapJob.Slot slot : job.slots) {
            StringBuilder sb = new StringBuilder();
            sb.append('#').append(slot.index).append(" ").append(slot.factionId).append('/')
                    .append(slot.cultureId).append(" name=").append(slot.name);
            if (slot.planned) {
                sb.append(" plan=ACCEPTED attempts=").append(slot.attempts)
                        .append(" center=").append(slot.centerX).append(',').append(slot.centerZ)
                        .append(" anchor=").append(slot.anchorX).append(',').append(slot.anchorY).append(',')
                        .append(slot.anchorZ).append(" env=").append(slot.envelopeMinX).append("..")
                        .append(slot.envelopeMaxX).append(',').append(slot.envelopeMinZ).append("..")
                        .append(slot.envelopeMaxZ);
            } else {
                sb.append(" plan=PENDING attempts=").append(slot.attempts);
            }
            if (slot.created) sb.append(" settlement=").append(slot.settlementId);
            sb.append(" created=").append(slot.created).append(" economy=").append(slot.economyInitialized)
                    .append(" prep=").append(slot.prepComplete).append(" dev=").append(slot.developmentStarted);
            if (slot.error != null && !slot.error.isBlank()) sb.append(" error=").append(slot.error);
            lines.add(sb.toString());
        }
        return lines;
    }
}

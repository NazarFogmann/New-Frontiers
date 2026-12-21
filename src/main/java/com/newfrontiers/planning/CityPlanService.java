// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.planning;

import com.newfrontiers.construction.AdaptationOperation;
import com.newfrontiers.construction.BlueprintRotation;
import com.newfrontiers.construction.BlockKind;
import com.newfrontiers.construction.BuildingDefinition;
import com.newfrontiers.construction.BuildingInstance;
import com.newfrontiers.construction.BuildingRegistry;
import com.newfrontiers.construction.ConstructionProject;
import com.newfrontiers.construction.ConstructionService;
import com.newfrontiers.construction.ProjectStatus;
import com.newfrontiers.construction.ServerConstructionWorld;
import com.newfrontiers.construction.SettlementDevelopmentProject;
import com.newfrontiers.construction.SiteSelector;
import com.newfrontiers.construction.SiteWorld;
import com.newfrontiers.construction.StructureBlueprint;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.persistence.SettlementPreparationLedger;
import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import com.newfrontiers.settlement.SettlementService;
import com.newfrontiers.planning.CityBlueprint.Box;
import com.newfrontiers.planning.CityBlueprint.Opening;
import com.newfrontiers.planning.CityBlueprint.Plot;
import com.newfrontiers.planning.CityBlueprint.Point3;
import com.newfrontiers.planning.CityBlueprint.RoadPalette;
import com.newfrontiers.planning.CityBlueprint.SiteOp;
import com.newfrontiers.planning.CityBlueprint.WallPalette;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Server-side settlement generation-2 coordinator.
 *
 * <p>Persistence owns immutable versioned blueprints; this service adapts authoritative installed
 * building definitions and actual loaded server terrain into the pure planner, provides
 * planning/preview/export operations that never mutate world blocks, and reconciles the durable
 * preparation lifecycle with existing {@link ConstructionService}/{@link ProjectExecutor}
 * material, warehouse and restart infrastructure.</p>
 */
public final class CityPlanService {
    private static final Logger LOGGER = LoggerFactory.getLogger(CityPlanService.class);
    /** Development expansion trims archived revisions rather than exceeding the world-data archive bound. */
    static final int MAX_DEVELOPMENT_ARCHIVE_CHARS = 10_000_000;
    private static CityPlanService current;

    static CityBlueprintArchive fitArchiveWithin(CityBlueprintArchive archive, int maxChars) {
        CityBlueprintArchive current = archive;
        while (current.revisions().size() > 1 && current.toJsonString().length() > maxChars) {
            current = current.keepLatestRevisions(current.revisions().size() - 1);
        }
        return current;
    }

    private final SettlementService settlements;
    private final NewFrontiersWorldData data;
    private final ConstructionService construction;
    private final SimulationScheduler scheduler;
    private final MinecraftServer server;
    private boolean active = true;

    private CityPlanService(SettlementService settlements, ConstructionService construction,
            SimulationScheduler scheduler, MinecraftServer server) {
        this.settlements = settlements;
        this.data = settlements.worldData();
        this.construction = construction;
        this.scheduler = scheduler;
        this.server = server;
    }

    public static CityPlanService start(SettlementService settlements, ConstructionService construction,
            SimulationScheduler scheduler, MinecraftServer server) {
        CityPlanService service = new CityPlanService(settlements, construction, scheduler, server);
        current = service;
        for (UUID sid : service.data.settlementBlueprintSettlementIds()) {
            try {
                service.reconcile(sid);
            } catch (Exception e) {
                LOGGER.error("Settlement blueprint startup reconcile failed for {}", sid, e);
            }
        }
        service.schedule();
        LOGGER.info("Settlement generation-2 service ready: {} blueprint archive(s)", service.data.settlementBlueprintSettlementIds().size());
        return service;
    }

    public static Optional<CityPlanService> current() {
        return Optional.ofNullable(current);
    }

    public static void clear() {
        current = null;
    }

    public void stop() {
        active = false;
        current = null;
    }

    private void schedule() {
        if (!active) return;
        scheduler.scheduleUnique(200, 9, "cityplan:reconcile", this::tick);
    }

    private void tick() {
        if (!active) return;
        try {
            for (UUID sid : data.settlementBlueprintSettlementIds()) {
                try {
                    reconcile(sid);
                } catch (Exception e) {
                    LOGGER.error("Settlement blueprint periodic reconcile failed for {}", sid, e);
                }
            }
        } finally {
            schedule();
        }
    }

    public record AnalyzeResult(UUID settlementId, int radius, TerrainAnalyzer.Summary summary,
            Map<String, Object> cacheStats, CityBlueprint.Point3 proposedAnchor, String note) {
    }

    public record GenerateResult(CityBlueprintArchive archive, CityBlueprint blueprint, boolean feasible,
            String message) {
    }

    public record PrepareResult(CityBlueprintArchive archive, String projectId, String status, boolean idempotent,
            String message) {
    }

    public record PlanPlotResult(CityBlueprintArchive archive, String projectId, String plotId, String buildingId,
            String message) {
    }

    public record DevelopmentPlotAllocation(String plotId, String reason, boolean deferred) {
        public boolean allocated() {
            return plotId != null && !plotId.isBlank();
        }
    }

    public AnalyzeResult analyze(UUID settlementId, int radius) throws SettlementDataException {
        SettlementRecord settlement = requireSettlement(settlementId);
        ServerLevel level = requireLevel(settlement);
        int bounded = Math.max(8, Math.min(radius, 96));
        PlannerConfig config = new PlannerConfig();
        BlockPos center = settlement.center();
        int probeY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, center.getX(), center.getZ());
        Set<Long> protectedColumns = protectedColumns(settlement);
        TerrainAnalyzer analyzer = new TerrainAnalyzer(new ServerTerrainSampler(level, probeY, protectedColumns, config), config.maxCacheCells);
        long start = System.nanoTime();
        TerrainAnalyzer.Summary summary = analyzer.summarize(center.getX() - bounded, center.getZ() - bounded,
                center.getX() + bounded, center.getZ() + bounded);
        return new AnalyzeResult(settlementId, bounded, summary, analyzer.stats(),
                new Point3(center.getX(), probeY, center.getZ()),
                "read-only terrain analysis; no world blocks or blueprint records mutated; analysisMillis="
                        + ((System.nanoTime() - start) / 1_000_000));
    }

    public record CreateDefaultResult(SettlementRecord settlement, CityBlueprintArchive archive,
            CityBlueprint blueprint, CityBlueprint.Point3 anchor, boolean feasible, String message) {
    }

    public record PreviewResult(CityBlueprint.Point3 anchor, CityBlueprint blueprint, boolean feasible,
            List<CityBlueprint.Point3> anchorsEvaluated, String message) {
    }

    public GenerateResult generate(UUID settlementId, PlannerConfig requestedConfig, String worldMetadata)
            throws SettlementDataException {
        SettlementRecord settlement = requireSettlement(settlementId);
        ServerLevel level = requireLevel(settlement);
        PlannerConfig config = requestedConfig == null ? new PlannerConfig() : requestedConfig.copy();
        config.validate();
        CityBlueprintArchive archive = archive(settlementId);
        CityBlueprint previous = archive.currentBlueprint();
        Point3 anchor = resolveFixedAnchor(settlement, level, previous);
        String metadata = worldMetadata == null || worldMetadata.isBlank()
                ? defaultWorldMetadata(settlement, anchor, "GEN2_EXPLICIT") : worldMetadata;
        UUID bpId = previous == null ? UUID.randomUUID() : previous.blueprintId();
        CityPlanner.Outcome outcome = runPlan(settlement, level, config, metadata, anchor, bpId,
                archive.currentRevision() + 1);
        CityBlueprint blueprint = outcome.blueprint();
        String summary = generationSummary(config, outcome, blueprint, anchor);
        CityBlueprintArchive next = archive.addRevision(blueprint, summary);
        saveArchive(settlementId, next);
        return new GenerateResult(next, next.currentBlueprint(), outcome.feasible(),
                (outcome.feasible() ? "blueprint generated" : "blueprint infeasible: " + blueprint.infeasibilityReason())
                        + "; revision=" + next.currentRevision() + " persistent=true; no world blocks mutated");
    }

    /**
     * Default Generation 2.1 settlement creation path. Proves full requested capacity before
     * committing anything, selects the best deterministic central-barn anchor near the requested
     * centre using actual loaded terrain, and never falls back to legacy planning or silently
     * shrinks capacity. A failed attempt deletes the provisional settlement record and leaves no
     * blueprint archive or world-block mutation behind.
     */
    public CreateDefaultResult createDefaultSettlement(String name, String cultureId, String blocId,
            ServerLevel level, BlockPos requestedCenter, long foundedTick, PlannerConfig requestedConfig)
            throws SettlementDataException {
        if (level == null) throw new SettlementDataException("settlement level is unavailable");
        if (!blockReady(level, requestedCenter)) {
            throw new SettlementDataException("settlement centre chunk is not loaded; planning never force-loads chunks");
        }
        BuildingRegistry registry = BuildingRegistry.current();
        if (registry.definitions().isEmpty()) {
            throw new SettlementDataException("building registry is empty; Generation 2.1 cannot create a settlement");
        }
        PlannerConfig config = requestedConfig == null ? new PlannerConfig() : requestedConfig.copy();
        config.validate();
        BuildingDefinition barnDef = selectBarnDefinition(registry);
        PlotBuilding barn = toPlotBuilding(barnDef);
        if (!barn.hasValidEntranceMetadata()) {
            throw new SettlementDataException("central barn definition lacks valid entrance metadata: "
                    + barn.invalidEntranceReason());
        }
        SettlementRecord record = (blocId == null || blocId.isBlank())
                ? settlements.create(name, cultureId, level.dimension(), requestedCenter, foundedTick)
                : settlements.create(name, cultureId, blocId, level.dimension(), requestedCenter, foundedTick);
        UUID id = record.id();
        try {
            Set<Long> protectedColumns = protectedColumns(record);
            List<Point3> anchors = selectAnchorCandidates(level, record, barnDef, config, protectedColumns);
            if (anchors.isEmpty()) {
                settlements.delete(id);
                throw new SettlementDataException("Generation 2.1 default creation infeasible at "
                        + requestedCenter.toShortString() + ": no loaded, usable, unobstructed central barn anchor "
                        + "candidate found within bounded 32-block anchor search; no legacy fallback performed");
            }
            StringBuilder reasons = new StringBuilder();
            List<Point3> attempted = new ArrayList<>();
            for (int i = 0; i < anchors.size(); i++) {
                Point3 anchor = anchors.get(i);
                attempted.add(anchor);
                String metadata = defaultWorldMetadata(record, anchor, "GEN2_DEFAULT") + "; requestedCenter="
                        + requestedCenter.getX() + "," + requestedCenter.getY() + "," + requestedCenter.getZ();
                CityPlanner.Outcome outcome = runPlan(record, level, config, metadata, anchor, UUID.randomUUID(), 1);
                CityBlueprint bp = outcome.blueprint();
                // Authoritative evaluation: the full plan must be accepted, not just feasible.
                SettlementPlanEvaluator evaluator = new SettlementPlanEvaluator(config);
                SettlementPlanEvaluator.Result evalResult = evaluator.evaluate(outcome);
                if (outcome.feasible() && evalResult.accepted()) {
                    String summary = generationSummary(config, outcome, bp, anchor) + " path=GEN2_DEFAULT";
                    CityBlueprintArchive archive = CityBlueprintArchive.empty(id).addRevision(bp, summary);
                    saveArchive(id, archive);
                    LOGGER.info("Generation 2.1 default created settlement {} at {} using anchor {} revision={} capacity={}+{}",
                            id, record.center().toShortString(), anchor.x() + "," + anchor.y() + "," + anchor.z(),
                            archive.currentRevision(), bp.capacity().achievedMain(), bp.capacity().achievedProduction());
                    return new CreateDefaultResult(record, archive, archive.currentBlueprint(), anchor, true,
                            "generationPath=GEN2_DEFAULT revision=" + archive.currentRevision()
                                    + " capacity=" + bp.capacity().achievedMain() + "+" + bp.capacity().achievedProduction()
                                    + " anchor=" + anchor.x() + "," + anchor.y() + "," + anchor.z()
                                    + " productionInventory=" + productionInventorySummary(bp));
                }
                String reason = outcome.feasible() ? "evaluator rejected: " + evalResult.reason() + " - " + evalResult.message()
                        : bp.infeasibilityReason();
                reasons.append("anchor ").append(anchor.x()).append(',').append(anchor.y()).append(',')
                        .append(anchor.z()).append(": ").append(reason).append("; ");
            }
            settlements.delete(id);
            throw new SettlementDataException("Generation 2.1 default planning infeasible: no candidate anchor "
                    + "achieved full " + config.mainBuildingPlots + "+" + config.productionPlots
                    + " capacity without shrinking; anchorsAttempted=" + attempted.size() + "; " + reasons
                    + " no legacy fallback performed");
        } catch (SettlementDataException | RuntimeException e) {
            if (data.get(id).isPresent()) {
                try {
                    settlements.delete(id);
                } catch (RuntimeException cleanupFailure) {
                    // Preserve the original failure; attach cleanup failure as suppressed.
                    e.addSuppressed(cleanupFailure);
                    // Record the orphan for recovery instead of silently swallowing.
                    LOGGER.warn("CityPlanService: cleanup of settlement {} failed during rollback: {}",
                            id, cleanupFailure.toString());
                }
            }
            throw e;
        }
    }

    /** Result of a read-only bootstrap candidate plan attempt. */
    public record CandidatePlan(boolean accepted, CityBlueprint.Point3 anchor, CityBlueprint blueprint,
            String reason, int anchorsTried) {
    }

    /**
     * Read-only bootstrap anchor pre-selection: same bounded loaded-terrain anchor candidates used
     * by default creation, without running a full blueprint plan.
     */
    public List<CityBlueprint.Point3> bootstrapAnchorCandidates(String name, String cultureId, String blocId,
            ServerLevel level, BlockPos requestedCenter, PlannerConfig requestedConfig)
            throws SettlementDataException {
        if (level == null) throw new SettlementDataException("settlement level is unavailable");
        if (requestedCenter == null) throw new SettlementDataException("bootstrap candidate center is missing");
        if (!blockReady(level, requestedCenter)) {
            throw new SettlementDataException("bootstrap candidate centre chunk is not loaded; planning never force-loads chunks");
        }
        BuildingRegistry registry = BuildingRegistry.current();
        if (registry.definitions().isEmpty()) {
            throw new SettlementDataException("building registry is empty; bootstrap planning cannot proceed");
        }
        PlannerConfig config = requestedConfig == null ? new PlannerConfig() : requestedConfig.copy();
        config.validate();
        BuildingDefinition barnDef = selectBarnDefinition(registry);
        PlotBuilding barn = toPlotBuilding(barnDef);
        if (!barn.hasValidEntranceMetadata()) {
            throw new SettlementDataException("central barn definition lacks valid entrance metadata: "
                    + barn.invalidEntranceReason());
        }
        SettlementRecord provisional = new SettlementRecord(UUID.randomUUID(),
                name == null || name.isBlank() ? "BootstrapPreview" : name, cultureId, blocId,
                level.dimension(), requestedCenter, SettlementStage.CAMP, 1, 0L);
        Set<Long> protectedColumns = protectedColumns(provisional);
        return selectAnchorCandidates(level, provisional, barnDef, config, protectedColumns);
    }

    /** Pure-input bundle for background bootstrap planning over a main-thread terrain snapshot. */
    public record PreparedBootstrapPlan(CityPlanner.Request request, TerrainAnalyzer.Sampler sampler,
            int minX, int maxX, int minZ, int maxZ) {
    }

    /**
     * Builds all world/data-dependent planner inputs on the server thread. The returned sampler
     * may only be used on the server thread to capture raw samples; {@link #runPreparedBootstrapPlan}
     * then runs the pure planner against the captured snapshot without touching the world.
     */
    public PreparedBootstrapPlan prepareBootstrapPlan(String name, String cultureId, String blocId,
            ServerLevel level, BlockPos requestedCenter, CityBlueprint.Point3 anchor, PlannerConfig requestedConfig)
            throws SettlementDataException {
        return prepareBootstrapPlan(name, cultureId, blocId, level, requestedCenter, anchor,
                requestedConfig, "BOOTSTRAP_PLAN");
    }

    public PreparedBootstrapPlan prepareBootstrapPlan(String name, String cultureId, String blocId,
            ServerLevel level, BlockPos requestedCenter, CityBlueprint.Point3 anchor, PlannerConfig requestedConfig,
            String generationPath) throws SettlementDataException {
        if (level == null || requestedCenter == null || anchor == null) {
            throw new SettlementDataException("bootstrap planning arguments are incomplete");
        }
        BuildingRegistry registry = BuildingRegistry.current();
        if (registry.definitions().isEmpty()) {
            throw new SettlementDataException("building registry is empty; bootstrap planning cannot proceed");
        }
        PlannerConfig config = requestedConfig == null ? new PlannerConfig() : requestedConfig.copy();
        config.validate();
        BuildingDefinition barnDef = selectBarnDefinition(registry);
        PlotBuilding barn = toPlotBuilding(barnDef);
        if (!barn.hasValidEntranceMetadata()) {
            throw new SettlementDataException("central barn definition lacks valid entrance metadata: "
                    + barn.invalidEntranceReason());
        }
        SettlementRecord provisional = new SettlementRecord(UUID.randomUUID(),
                name == null || name.isBlank() ? "BootstrapPreview" : name, cultureId, blocId,
                level.dimension(), requestedCenter, SettlementStage.CAMP, 1, 0L);
        List<PlotBuilding> catalog = selectCatalog(registry, provisional, barnDef);
        List<PlotBuilding> productionCatalog = selectProductionCatalog(registry, provisional, barnDef);
        RoadPalette roadPalette = extractRoadPalette(registry);
        WallPalette wallPalette = extractWallPalette(registry);
        Set<Long> protectedColumns = protectedColumns(provisional);
        String metadata = defaultWorldMetadata(provisional, anchor,
                generationPath == null || generationPath.isBlank() ? "BOOTSTRAP_PLAN" : generationPath)
                + "; requestedCenter="
                + requestedCenter.getX() + "," + requestedCenter.getY() + "," + requestedCenter.getZ();
        CityPlanner.Request request = new CityPlanner.Request(provisional.id(),
                provisional.dimension().location().toString(), anchor, barn, catalog, productionCatalog,
                roadPalette, wallPalette, config, metadata, UUID.randomUUID(), System.currentTimeMillis(), 1);
        TerrainAnalyzer.Sampler sampler = new ServerTerrainSampler(level, anchor.y() - 1,
                protectedColumns, config);
        return new PreparedBootstrapPlan(request, sampler, anchor.x() - 160, anchor.x() + 160,
                anchor.z() - 160, anchor.z() + 160);
    }

    /** Pure planner + evaluator execution over a captured terrain snapshot; safe off the server thread. */
    public static CandidatePlan runPreparedBootstrapPlan(CityPlanner.Request request,
            TerrainAnalyzer.Sampler snapshot) {
        TerrainAnalyzer analyzer = new TerrainAnalyzer(snapshot, request.config().maxCacheCells);
        CityPlanner.Outcome outcome = CityPlanner.plan(analyzer, request);
        CityBlueprint bp = outcome.blueprint();
        SettlementPlanEvaluator evaluator = new SettlementPlanEvaluator(request.config());
        SettlementPlanEvaluator.Result evalResult = evaluator.evaluate(outcome);
        if (outcome.feasible() && evalResult.accepted()) {
            return new CandidatePlan(true, request.anchor(), bp, "", 1);
        }
        String reason = outcome.feasible()
                ? "evaluator rejected: " + evalResult.reason() + " - " + evalResult.message()
                : bp.infeasibilityReason();
        return new CandidatePlan(false, null, null, reason, 1);
    }

    /** Read-only full planning + evaluator acceptance at one pre-selected bootstrap anchor. */
    public CandidatePlan planBootstrapAtAnchor(String name, String cultureId, String blocId, ServerLevel level,
            BlockPos requestedCenter, CityBlueprint.Point3 anchor, PlannerConfig requestedConfig)
            throws SettlementDataException {
        if (level == null || requestedCenter == null || anchor == null) {
            throw new SettlementDataException("bootstrap planning arguments are incomplete");
        }
        BlockPos anchorPos = new BlockPos(anchor.x(), anchor.y(), anchor.z());
        if (!blockReady(level, requestedCenter) || !blockReady(level, anchorPos)) {
            return new CandidatePlan(false, null, null, "candidate center/anchor chunk is not loaded", 1);
        }
        BuildingRegistry registry = BuildingRegistry.current();
        PlannerConfig config = requestedConfig == null ? new PlannerConfig() : requestedConfig.copy();
        config.validate();
        BuildingDefinition barnDef = selectBarnDefinition(registry);
        PlotBuilding barn = toPlotBuilding(barnDef);
        if (!barn.hasValidEntranceMetadata()) {
            throw new SettlementDataException("central barn definition lacks valid entrance metadata: "
                    + barn.invalidEntranceReason());
        }
        SettlementRecord provisional = new SettlementRecord(UUID.randomUUID(),
                name == null || name.isBlank() ? "BootstrapPreview" : name, cultureId, blocId,
                level.dimension(), requestedCenter, SettlementStage.CAMP, 1, 0L);
        String metadata = defaultWorldMetadata(provisional, anchor, "BOOTSTRAP_PLAN") + "; requestedCenter="
                + requestedCenter.getX() + "," + requestedCenter.getY() + "," + requestedCenter.getZ();
        CityPlanner.Outcome outcome = runPlan(provisional, level, config, metadata, anchor,
                UUID.randomUUID(), 1);
        CityBlueprint bp = outcome.blueprint();
        SettlementPlanEvaluator evaluator = new SettlementPlanEvaluator(config);
        SettlementPlanEvaluator.Result evalResult = evaluator.evaluate(outcome);
        if (outcome.feasible() && evalResult.accepted()) {
            return new CandidatePlan(true, anchor, bp, "", 1);
        }
        String reason = outcome.feasible()
                ? "evaluator rejected: " + evalResult.reason() + " - " + evalResult.message()
                : bp.infeasibilityReason();
        return new CandidatePlan(false, null, null, reason, 1);
    }

    /**
     * Read-only bootstrap candidate planning: evaluates the same full-capacity CityPlanner blueprint
     * and SettlementPlanEvaluator acceptance used by default creation without creating a settlement.
     */
    public CandidatePlan planBootstrapCandidate(String name, String cultureId, String blocId, ServerLevel level,
            BlockPos requestedCenter, PlannerConfig requestedConfig) throws SettlementDataException {
        List<CityBlueprint.Point3> anchors = bootstrapAnchorCandidates(name, cultureId, blocId, level,
                requestedCenter, requestedConfig);
        if (anchors.isEmpty()) {
            return new CandidatePlan(false, null, null,
                    "no loaded, usable, unobstructed central barn anchor candidate within bounded search", 0);
        }
        StringBuilder reasons = new StringBuilder();
        int tried = 0;
        for (CityBlueprint.Point3 anchor : anchors) {
            tried++;
            CandidatePlan attempt = planBootstrapAtAnchor(name, cultureId, blocId, level, requestedCenter,
                    anchor, requestedConfig);
            if (attempt.accepted()) {
                return new CandidatePlan(true, attempt.anchor(), attempt.blueprint(), "", tried);
            }
            reasons.append("anchor ").append(anchor.x()).append(',').append(anchor.y()).append(',')
                    .append(anchor.z()).append(": ").append(attempt.reason()).append("; ");
        }
        return new CandidatePlan(false, null, null,
                "no accepted anchor among " + tried + " candidates: " + reasons, tried);
    }

    /**
     * Creates a settlement using the normal validation/planning/evaluator path at an exact
     * pre-validated bootstrap anchor. Rolls back the provisional settlement on any failure.
     */
    public CreateDefaultResult createSettlementAtBootstrapAnchor(String name, String cultureId, String blocId,
            ServerLevel level, BlockPos requestedCenter, CityBlueprint.Point3 anchor, long foundedTick,
            PlannerConfig requestedConfig) throws SettlementDataException {
        if (level == null) throw new SettlementDataException("settlement level is unavailable");
        if (requestedCenter == null || anchor == null) {
            throw new SettlementDataException("bootstrap settlement center/anchor is missing");
        }
        if (!blockReady(level, requestedCenter) || !blockReady(level, new BlockPos(anchor.x(), anchor.y(), anchor.z()))) {
            throw new SettlementDataException("bootstrap settlement chunk is not loaded; planning never force-loads chunks");
        }
        BuildingRegistry registry = BuildingRegistry.current();
        if (registry.definitions().isEmpty()) {
            throw new SettlementDataException("building registry is empty; bootstrap creation refused");
        }
        PlannerConfig config = requestedConfig == null ? new PlannerConfig() : requestedConfig.copy();
        config.validate();
        BuildingDefinition barnDef = selectBarnDefinition(registry);
        PlotBuilding barn = toPlotBuilding(barnDef);
        if (!barn.hasValidEntranceMetadata()) {
            throw new SettlementDataException("central barn definition lacks valid entrance metadata: "
                    + barn.invalidEntranceReason());
        }
        SettlementRecord record = settlements.create(name, cultureId, blocId, level.dimension(),
                requestedCenter, foundedTick);
        UUID id = record.id();
        try {
            String metadata = defaultWorldMetadata(record, anchor, "GEN2_BOOTSTRAP") + "; requestedCenter="
                    + requestedCenter.getX() + "," + requestedCenter.getY() + "," + requestedCenter.getZ();
            CityPlanner.Outcome outcome = runPlan(record, level, config, metadata, anchor,
                    UUID.randomUUID(), 1);
            CityBlueprint bp = outcome.blueprint();
            SettlementPlanEvaluator evaluator = new SettlementPlanEvaluator(config);
            SettlementPlanEvaluator.Result evalResult = evaluator.evaluate(outcome);
            if (!outcome.feasible() || !evalResult.accepted()) {
                String reason = outcome.feasible()
                        ? "evaluator rejected: " + evalResult.reason() + " - " + evalResult.message()
                        : bp.infeasibilityReason();
                settlements.delete(id);
                throw new SettlementDataException("bootstrap settlement planning rejected at pre-validated anchor: " + reason);
            }
            String summary = generationSummary(config, outcome, bp, anchor) + " path=GEN2_BOOTSTRAP";
            CityBlueprintArchive archive = CityBlueprintArchive.empty(id).addRevision(bp, summary);
            saveArchive(id, archive);
            LOGGER.info("Bootstrap settlement {} created at {} anchor {} revision={} capacity={}+{}",
                    id, record.center().toShortString(), anchor.x() + "," + anchor.y() + "," + anchor.z(),
                    archive.currentRevision(), bp.capacity().achievedMain(), bp.capacity().achievedProduction());
            return new CreateDefaultResult(record, archive, archive.currentBlueprint(), anchor, true,
                    "generationPath=GEN2_BOOTSTRAP revision=" + archive.currentRevision()
                            + " capacity=" + bp.capacity().achievedMain() + "+" + bp.capacity().achievedProduction()
                            + " anchor=" + anchor.x() + "," + anchor.y() + "," + anchor.z());
        } catch (SettlementDataException | RuntimeException e) {
            if (data.get(id).isPresent()) {
                try {
                    settlements.delete(id);
                } catch (RuntimeException cleanupFailure) {
                    e.addSuppressed(cleanupFailure);
                    LOGGER.warn("CityPlanService: bootstrap cleanup of settlement {} failed: {}",
                            id, cleanupFailure.toString());
                }
            }
            throw e;
        }
    }

    /**
     * Creates a settlement record using normal SettlementService validation and persists a
     * pre-validated bootstrap blueprint produced by the same CityPlanner/Evaluator on a snapshot.
     */
    public CreateDefaultResult createSettlementFromPreparedBlueprint(String name, String cultureId,
            String blocId, ServerLevel level, BlockPos requestedCenter, CityBlueprint.Point3 anchor,
            CityBlueprint blueprint, long foundedTick) throws SettlementDataException {
        if (level == null || requestedCenter == null || anchor == null || blueprint == null) {
            throw new SettlementDataException("prepared bootstrap settlement arguments are incomplete");
        }
        if (blueprint.anchor() == null || !blueprint.anchor().equals(anchor) || blueprint.envelope() == null
                || blueprint.validation() == null || !blueprint.validation().valid()
                || "INFEASIBLE".equals(blueprint.status())) {
            throw new SettlementDataException("prepared bootstrap blueprint is missing accepted anchor/envelope/validation");
        }
        SettlementRecord record = settlements.create(name, cultureId, blocId, level.dimension(),
                requestedCenter, foundedTick);
        UUID id = record.id();
        try {
            CityBlueprint stamped = blueprint.withSettlementId(id);
            String summary = "generationPath=GEN2_BOOTSTRAP anchor=" + anchor.x() + "," + anchor.y() + ","
                    + anchor.z() + " capacity=" + blueprint.capacity().achievedMain() + "+"
                    + blueprint.capacity().achievedProduction() + " backgroundSnapshot=true";
            CityBlueprintArchive archive = CityBlueprintArchive.empty(id).addRevision(stamped, summary);
            saveArchive(id, archive);
            LOGGER.info("Bootstrap settlement {} created from prepared blueprint at {} anchor {} revision={} capacity={}+{}",
                    id, record.center().toShortString(), anchor.x() + "," + anchor.y() + "," + anchor.z(),
                    archive.currentRevision(), blueprint.capacity().achievedMain(),
                    blueprint.capacity().achievedProduction());
            return new CreateDefaultResult(record, archive, archive.currentBlueprint(), anchor, true,
                    "generationPath=GEN2_BOOTSTRAP revision=" + archive.currentRevision()
                            + " capacity=" + blueprint.capacity().achievedMain() + "+"
                            + blueprint.capacity().achievedProduction()
                            + " anchor=" + anchor.x() + "," + anchor.y() + "," + anchor.z());
        } catch (SettlementDataException | RuntimeException e) {
            if (data.get(id).isPresent()) {
                try {
                    settlements.delete(id);
                } catch (RuntimeException cleanupFailure) {
                    e.addSuppressed(cleanupFailure);
                    LOGGER.warn("CityPlanService: prepared bootstrap cleanup of settlement {} failed: {}",
                            id, cleanupFailure.toString());
                }
            }
            throw e;
        }
    }

    /** Read-only planner preview at arbitrary loaded coordinates (used for terrain hardening matrix). */
    public PreviewResult previewAt(ServerLevel level, BlockPos requestedCenter, String cultureId, String blocId,
            PlannerConfig requestedConfig) throws SettlementDataException {
        if (level == null) throw new SettlementDataException("level unavailable");
        if (!blockReady(level, requestedCenter)) {
            throw new SettlementDataException("requested preview centre chunk is not loaded; planning never force-loads chunks");
        }
        BuildingRegistry registry = BuildingRegistry.current();
        BuildingDefinition barnDef = selectBarnDefinition(registry);
        PlotBuilding barn = toPlotBuilding(barnDef);
        PlannerConfig config = requestedConfig == null ? new PlannerConfig() : requestedConfig.copy();
        config.validate();
        SettlementRecord provisional = new SettlementRecord(UUID.randomUUID(), "Gen2Preview",
                cultureId == null ? "newfrontiers:north_american" : cultureId,
                blocId == null ? "newfrontiers:new_world_union" : blocId,
                level.dimension(), requestedCenter, SettlementStage.TOWN, 0, 0L);
        Set<Long> protectedColumns = protectedColumns(provisional);
        List<Point3> anchors = selectAnchorCandidates(level, provisional, barnDef, config, protectedColumns);
        if (anchors.isEmpty()) {
            return new PreviewResult(null, null, false, List.of(),
                    "no loaded usable central-barn anchor candidate within bounded 32-block anchor search");
        }
        String metadata = "generationPath=GEN2_PREVIEW; previewOnly=true; noPersistence=true;"
                + defaultWorldMetadata(provisional, anchors.get(0), "GEN2_PREVIEW");
        CityPlanner.Outcome outcome = runPlan(provisional, level, config, metadata, anchors.get(0),
                UUID.randomUUID(), 1);
        return new PreviewResult(anchors.get(0), outcome.blueprint(), outcome.feasible(),
                anchors.subList(0, Math.min(3, anchors.size())),
                outcome.feasible() ? "full capacity feasible in read-only preview"
                        : outcome.blueprint().infeasibilityReason());
    }

    private static String productionInventorySummary(CityBlueprint bp) {
        long real = bp.productionPlots().stream()
                .filter(p -> !p.buildingId().startsWith("newfrontiers:create_production_reserved_")).count();
        long blocked = bp.productionPlots().size() - real;
        return "real=" + real + ",blockedPlaceholders=" + blocked;
    }

    private String defaultWorldMetadata(SettlementRecord settlement, Point3 anchor, String generationPath) {
        return "generationPath=" + generationPath + "; dimension=" + settlement.dimension().location()
                + "; settlement=" + settlement.name() + "; culture=" + settlement.cultureId()
                + "; bloc=" + settlement.factionId() + "; stage=" + settlement.stage().id()
                + "; anchorFixed=" + anchor.x() + "," + anchor.y() + "," + anchor.z();
    }

    private String generationSummary(PlannerConfig config, CityPlanner.Outcome outcome, CityBlueprint blueprint,
            Point3 anchor) {
        return "seed=" + config.seed + " config=" + config.fingerprint().substring(0, 12)
                + " feasible=" + outcome.feasible() + " plots="
                + (blueprint.plots() == null ? 0 : blueprint.plots().size()) + "+"
                + (blueprint.productionPlots() == null ? 0 : blueprint.productionPlots().size())
                + " anchor=" + anchor.x() + "," + anchor.y() + "," + anchor.z();
    }

    private CityPlanner.Outcome runPlan(SettlementRecord settlement, ServerLevel level, PlannerConfig config,
            String worldMetadata, Point3 anchor, UUID blueprintId, int revision) throws SettlementDataException {
        BuildingRegistry registry = BuildingRegistry.current();
        BuildingDefinition barnDef = selectBarnDefinition(registry);
        PlotBuilding barn = toPlotBuilding(barnDef);
        if (!barn.hasValidEntranceMetadata()) {
            throw new SettlementDataException("central barn definition lacks valid entrance metadata: "
                    + barn.invalidEntranceReason());
        }
        List<PlotBuilding> catalog = selectCatalog(registry, settlement, barnDef);
        List<PlotBuilding> productionCatalog = selectProductionCatalog(registry, settlement, barnDef);
        RoadPalette roadPalette = extractRoadPalette(registry);
        WallPalette wallPalette = extractWallPalette(registry);
        Set<Long> protectedColumns = protectedColumns(settlement);
        TerrainAnalyzer analyzer = new TerrainAnalyzer(
                new ServerTerrainSampler(level, anchor.y() - 1, protectedColumns, config), config.maxCacheCells);
        CityPlanner.Request request = new CityPlanner.Request(settlement.id(),
                settlement.dimension().location().toString(), anchor, barn, catalog, productionCatalog,
                roadPalette, wallPalette, config, worldMetadata, blueprintId, System.currentTimeMillis(), revision);
        return CityPlanner.plan(analyzer, request);
    }

    private List<Point3> selectAnchorCandidates(ServerLevel level, SettlementRecord settlement,
            BuildingDefinition barnDef, PlannerConfig config, Set<Long> protectedColumns) {
        BlockPos center = settlement.center();
        int w = barnDef.structure().size().getX();
        int d = barnDef.structure().size().getZ();
        int probeY = blockReady(level, center)
                ? level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, center.getX(), center.getZ())
                : center.getY();
        TerrainAnalyzer analyzer = new TerrainAnalyzer(
                new ServerTerrainSampler(level, probeY, protectedColumns, config),
                Math.min(config.maxCacheCells, 65_536));
        // Expanded search region: coarse-to-fine is handled by the selector. Here we sample a
        // larger area (default 128 blocks) at a 16-block interval so that CityPlanner is only
        // invoked on a bounded set of promising anchors instead of a single 32-block patch.
        int searchRadius = Math.max(32, Math.min(config.maxCacheCells > 0 ? 128 : 32, 256));
        List<int[]> offsets = new ArrayList<>();
        for (int dz = -searchRadius; dz <= searchRadius; dz += 16) {
            for (int dx = -searchRadius; dx <= searchRadius; dx += 16) offsets.add(new int[] {dx, dz});
        }
        offsets.sort(Comparator.comparingInt((int[] o) -> o[0] * o[0] + o[1] * o[1])
                .thenComparingInt(o -> o[1]).thenComparingInt(o -> o[0]));
        record Candidate(int x, int y, int z, double score, int relief, double cost) { }
        List<Candidate> candidates = new ArrayList<>();
        // Pre-construction barn planning uses existing max foundation depth 4; anchor selection
        // must therefore choose a footprint that is valid before the full-pad preparation runs.
        int maxRelief = 4;
        for (int[] off : offsets) {
            int ox = center.getX() + off[0] - w / 2;
            int oz = center.getZ() + off[1] - d / 2;
            // Allow the central barn anchor to be placed at the settlement centre, matching the
            // cityplan generate path (resolveFixedAnchor). The earlier exclusion caused create to
            // reject anchors that generate accepts, producing false infeasibility.
            boolean usable = true;
            int minG = Integer.MAX_VALUE, maxG = Integer.MIN_VALUE;
            long sumCostX = 0;
            for (int x = ox; x < ox + w && usable; x++) {
                for (int z = oz; z < oz + d && usable; z++) {
                    TerrainAnalyzer.Cell c = analyzer.analyze(x, z);
                    if (c.terrainClass() == TerrainClass.UNCLASSIFIED || c.terrainClass() == TerrainClass.WATER
                            || !c.usableForPlot()) { usable = false; break; }
                    minG = Math.min(minG, c.groundY());
                    maxG = Math.max(maxG, c.groundY());
                    if (maxG - minG > maxRelief) { usable = false; break; }
                }
            }
            if (!usable) continue;
            int target = maxG;
            double cost = 0;
            for (int x = ox; x < ox + w; x++) {
                for (int z = oz; z < oz + d; z++) cost += analyzer.plotCost(analyzer.analyze(x, z), target);
            }
            int relief = maxG - minG;
            int cx = ox + w / 2, cz = oz + d / 2;
            double score = ((long) (cx - center.getX()) * (cx - center.getX())
                    + (long) (cz - center.getZ()) * (cz - center.getZ())) * 0.5
                    + relief * 12.0 + cost * 0.05;
            candidates.add(new Candidate(ox, maxG + 1, oz, score, relief, cost));
        }
        candidates.sort(Comparator.comparingDouble(Candidate::score).thenComparingInt(Candidate::x)
                .thenComparingInt(Candidate::z));
        List<Point3> out = new ArrayList<>();
        for (Candidate c : candidates) {
            Point3 p = new Point3(c.x(), c.y(), c.z());
            if (out.stream().noneMatch(q -> q.x() == p.x() && q.z() == p.z())) out.add(p);
            if (out.size() >= 12) break;
        }
        return out;
    }

    public Optional<CityBlueprintArchive> existingArchive(UUID settlementId) {
        Optional<String> raw = data.settlementBlueprintArchive(settlementId);
        if (raw.isEmpty()) return Optional.empty();
        try {
            return Optional.of(CityBlueprintArchive.fromJson(raw.get()));
        } catch (RuntimeException e) {
            LOGGER.error("Corrupt settlement blueprint archive for {}", settlementId, e);
            return Optional.empty();
        }
    }

    public CityBlueprintArchive archive(UUID settlementId) {
        return existingArchive(settlementId).orElseGet(() -> CityBlueprintArchive.empty(settlementId));
    }

    public CityBlueprintArchive reconcile(UUID settlementId) throws SettlementDataException {
        Ctx ctx = new Ctx();
        return reconcileInternal(settlementId, ctx);
    }

    public CityBlueprintArchive reconcileInternal(UUID settlementId, Ctx ctx) throws SettlementDataException {
        CityBlueprintArchive archive = archive(settlementId);
        CityBlueprint bp = archive.currentBlueprint();
        if (bp == null) return archive;
        if (archive.preparationComplete()) {
            if (allBlueprintPlotsBuilt(settlementId, bp)
                    && archive.stage() != CityBlueprintArchive.Stage.POPULATED) {
                CityBlueprintArchive populated = archive.reconciled(CityBlueprintArchive.Stage.POPULATED,
                        true, true, "", null);
                saveArchive(settlementId, populated);
                ctx.changed = true;
                return populated;
            }
            return archive;
        }
        if (archive.prepProjectId() == null || archive.prepProjectId().isBlank()) return archive;
        UUID pid;
        try {
            pid = UUID.fromString(archive.prepProjectId());
        } catch (IllegalArgumentException e) {
            CityBlueprintArchive failed = archive.reconciled(CityBlueprintArchive.Stage.FAILED, false, false,
                    "invalid preparation project id", null);
            saveArchive(settlementId, failed);
            return failed;
        }
        ConstructionProject project = data.project(pid).orElse(null);
        if (project == null) {
            CityBlueprintArchive failed = archive.reconciled(CityBlueprintArchive.Stage.FAILED, false, false,
                    "preparation project missing after reconciliation", null);
            saveArchive(settlementId, failed);
            return failed;
        }
        CityBlueprintArchive.Stage stage;
        boolean complete = false;
        boolean applied = archive.preparationAppliedOnce();
        String error = "";
        boolean terminalProject = project.status() == ProjectStatus.COMPLETED
                || project.status() == ProjectStatus.FAILED || project.status() == ProjectStatus.CANCELLED;
        SettlementPreparationLedger.Status ledgerStatus = switch (project.status()) {
            case COMPLETED -> SettlementPreparationLedger.Status.COMPLETED;
            case FAILED, CANCELLED -> SettlementPreparationLedger.Status.FAILED;
            default -> SettlementPreparationLedger.Status.PENDING;
        };
        if (terminalProject && syncPreparationProjectLedger(settlementId, project, ledgerStatus,
                archive.currentRevision())) {
            ctx.changed = true;
        }
        switch (project.status()) {
            case COMPLETED -> {
                applied = true;
                if (allSiteworkSatisfied(settlementId, bp)) {
                    stage = CityBlueprintArchive.Stage.PREPARED;
                    complete = true;
                } else {
                    stage = CityBlueprintArchive.Stage.PREPARING;
                    complete = false;
                }
                ctx.changed = true;
            }
            case FAILED, CANCELLED -> {
                stage = CityBlueprintArchive.Stage.FAILED;
                error = project.message() == null ? project.status().name() : project.message();
            }
            case PLANNED, WAITING_FOR_SITE -> stage = CityBlueprintArchive.Stage.PREPARATION_PLANNED;
            case WAITING_FOR_MATERIALS, READY, IN_PROGRESS, PAUSED -> stage = CityBlueprintArchive.Stage.PREPARING;
            default -> stage = CityBlueprintArchive.Stage.PREPARING;
        }
        boolean stateChanged = stage != archive.stage() || complete != archive.preparationComplete()
                || applied != archive.preparationAppliedOnce()
                || !error.equals(archive.lastError());
        if (stateChanged) {
            if (!terminalProject && syncPreparationProjectLedger(settlementId, project, ledgerStatus,
                    archive.currentRevision())) {
                ctx.changed = true;
            }
            CityBlueprintArchive next = archive.reconciled(stage, complete, applied, error, null);
            saveArchive(settlementId, next);
            ctx.changed = true;
            return next;
        }
        return archive;
    }

    private boolean allBlueprintPlotsBuilt(UUID settlementId, CityBlueprint bp) {
        Set<String> completed = new HashSet<>();
        for (BuildingInstance building : data.buildingsForSettlement(settlementId)) {
            completed.add(building.buildingId() + "@" + building.origin().asLong());
        }
        List<Plot> plots = new ArrayList<>();
        if (bp.barn() != null) plots.add(bp.barn());
        plots.addAll(bp.plots());
        plots.addAll(bp.productionPlots());
        if (plots.isEmpty()) return false;
        for (Plot plot : plots) {
            if (plot.kind().equals("PRODUCTION")
                    && plot.buildingId().startsWith("newfrontiers:create_production_reserved_")) {
                return false; // placeholder reserved capacity is never counted as completed production
            }
            ResourceLocation id = ResourceLocation.tryParse(plot.buildingId());
            if (id == null) return false;
            Point3 o = plot.origin();
            if (!completed.contains(id + "@" + new BlockPos(o.x(), o.y(), o.z()).asLong())) {
                // A planned building may have snapped to the prepared pad centre within 1 block;
                // accept a completed building instance of the same definition within 2 blocks.
                boolean near = data.buildingsForSettlement(settlementId).stream()
                        .anyMatch(b -> b.buildingId().equals(id)
                                && Math.abs(b.origin().getX() - o.x()) <= 2
                                && Math.abs(b.origin().getZ() - o.z()) <= 2
                                && Math.abs(b.origin().getY() - o.y()) <= 4);
                if (!near) return false;
            }
        }
        return true;
    }

    public static final class Ctx {
        public boolean changed;
    }

    public static final int MAX_SITEWORK_BATCH_OPS = 18_000;

    public PrepareResult prepare(UUID settlementId) throws SettlementDataException {
        requireSettlement(settlementId);
        Ctx ctx = new Ctx();
        CityBlueprintArchive archive = reconcileInternal(settlementId, ctx);
        CityBlueprint bp = archive.currentBlueprint();
        if (bp == null) {
            throw new SettlementDataException("no persisted blueprint for settlement; run cityplan generate first");
        }
        if (!bp.validation().valid() || "INFEASIBLE".equals(bp.status())) {
            throw new SettlementDataException("blueprint is invalid/infeasible; preparation refused: "
                    + bp.infeasibilityReason());
        }
        if (archive.preparationComplete()) {
            return new PrepareResult(archive, archive.prepProjectId(), archive.stage().name(), true,
                    "already prepared once; idempotent no-op");
        }
        if (!archive.prepProjectId().isBlank() && data.project(parseUuidOrNull(archive.prepProjectId())).isPresent()) {
            ConstructionProject existing = data.project(parseUuidOrNull(archive.prepProjectId())).get();
            if (!existing.status().isTerminal()) {
                return new PrepareResult(archive, existing.id().toString(), archive.stage().name(), true,
                        "preparation already durable/active; idempotent no-op status=" + existing.status());
            }
        }
        // A newer blueprint revision (for example a Gen3 development expansion) may arrive while a
        // previous revision's preparation batch is still active. Never start a concurrent
        // terrain_works project: attach to the active batch and wait, then prepare remaining ops.
        String cityplanPrefix = "cityplan:" + settlementId + ":";
        for (ConstructionProject activeCandidate : data.projectsForSettlement(settlementId)) {
            if (activeCandidate.buildingId().getPath().equals("terrain_works")
                    && !activeCandidate.status().isTerminal()
                    && activeCandidate.message() != null
                    && activeCandidate.message().contains(cityplanPrefix)) {
                CityBlueprintArchive next = archive.withLifecycle(CityBlueprintArchive.Stage.PREPARING,
                        activeCandidate.id().toString(), false, archive.preparationAppliedOnce(), "", null);
                saveArchive(settlementId, next);
                return new PrepareResult(next, activeCandidate.id().toString(), next.stage().name(), true,
                        "previous preparation batch still active; waiting for idempotent reconciliation status="
                                + activeCandidate.status());
            }
        }
        // Crash reconciler: attach to an existing marked terrain_works project before creating another.
        String marker = "cityplan:" + settlementId + ":rev" + bp.revision();
        for (ConstructionProject project : data.projectsForSettlement(settlementId)) {
            if (!project.buildingId().getPath().equals("terrain_works") || project.message() == null) continue;
            boolean marked = project.message().contains(marker)
                    || (bp.revision() <= 1 && project.message().contains("cityplan:" + settlementId + ":")
                        && project.adaptationOperations().size() == bp.sitework().operations().size());
            if (!marked) continue;
            if (!project.status().isTerminal()) {
                CityBlueprintArchive next = archive.reconciled(CityBlueprintArchive.Stage.PREPARING,
                        false, false, "", null);
                saveArchive(settlementId, next);
                return new PrepareResult(next, project.id().toString(), next.stage().name(), true,
                        "re-attached existing marked preparation project; idempotent reconciliation");
            }
            if (project.status() == ProjectStatus.COMPLETED && allSiteworkSatisfied(settlementId, bp)) {
                CityBlueprintArchive next = archive.reconciled(CityBlueprintArchive.Stage.PREPARED,
                        true, true, "", null);
                saveArchive(settlementId, next);
                return new PrepareResult(next, project.id().toString(), next.stage().name(), true,
                        "re-attached completed preparation project with all ledger operations satisfied");
            }
        }
        SettlementRecord settlement = requireSettlement(settlementId);
        SettlementPreparationLedger ledger = preparationLedger(settlementId);
        boolean ledgerChanged = false;
        ServerConstructionWorld world = new ServerConstructionWorld(server);
        ServerLevel preparationLevel = server.getLevel(settlement.dimension());
        if (preparationLevel == null) {
            throw new SettlementDataException("settlement dimension is not loaded: "
                    + settlement.dimension().location());
        }
        Map<String, BlockState> parsedStates = new HashMap<>();
        Set<String> protectedLedgerCoordinates = new HashSet<>();
        for (Map.Entry<String, SettlementPreparationLedger.Entry> entry : ledger.entries().entrySet()) {
            SettlementPreparationLedger.Status status = entry.getValue().status();
            if (status != SettlementPreparationLedger.Status.APPLIED
                    && status != SettlementPreparationLedger.Status.COMPLETED) continue;
            String key = entry.getKey();
            int split = key.lastIndexOf('|');
            if (split <= 0) continue;
            String targetState = key.substring(split + 1);
            if (!targetState.isBlank() && !StructureBlueprint.isAirState(targetState)) {
                protectedLedgerCoordinates.add(key.substring(0, split));
            }
        }
        // Explicit provenance protection: occupied NF building/project footprints and previous
        // revision sitework coordinates that still match their prior target block.
        Set<Long> protectedStructureColumns = new HashSet<>();
        BuildingRegistry structureRegistry = BuildingRegistry.current();
        for (BuildingInstance building : data.buildings()) {
            if (!building.dimension().equals(settlement.dimension())) continue;
            BuildingDefinition def = structureRegistry.get(building.buildingId()).orElse(null);
            if (def == null || def.id().getPath().equals("terrain_works")) continue;
            int w = BlueprintRotation.rotatedWidth(def.structure().size().getX(), def.structure().size().getZ(),
                    building.rotation());
            int d = BlueprintRotation.rotatedDepth(def.structure().size().getX(), def.structure().size().getZ(),
                    building.rotation());
            markRect(protectedStructureColumns, building.origin().getX() - 2, building.origin().getZ() - 2,
                    building.origin().getX() + w + 1, building.origin().getZ() + d + 1);
        }
        for (ConstructionProject existingProject : data.projectsForSettlement(settlementId)) {
            if (!existingProject.dimension().equals(settlement.dimension())
                    || existingProject.buildingId().getPath().equals("terrain_works")) continue;
            if (existingProject.status() == ProjectStatus.CANCELLED
                    || existingProject.status() == ProjectStatus.FAILED) continue;
            BuildingDefinition def = structureRegistry.get(existingProject.buildingId()).orElse(null);
            if (def == null || def.isPerimeter()) continue;
            int w = BlueprintRotation.rotatedWidth(def.structure().size().getX(), def.structure().size().getZ(),
                    existingProject.rotation());
            int d = BlueprintRotation.rotatedDepth(def.structure().size().getX(), def.structure().size().getZ(),
                    existingProject.rotation());
            markRect(protectedStructureColumns, existingProject.origin().getX() - 2,
                    existingProject.origin().getZ() - 2, existingProject.origin().getX() + w + 1,
                    existingProject.origin().getZ() + d + 1);
        }
        Set<String> protectedPriorSitework = new HashSet<>();
        for (CityBlueprintArchive.RevisionEntry revision : archive.revisions()) {
            if (revision.revision() == archive.currentRevision() || revision.blueprint() == null
                    || revision.blueprint().sitework() == null) continue;
            for (SiteOp prior : revision.blueprint().sitework().operations()) {
                if (StructureBlueprint.isAirState(prior.state())) continue;
                if (!chunkReady(preparationLevel, prior.x(), prior.z())) continue;
                BlockState expectedPrior = parseExpectedState(preparationLevel, prior.state(), parsedStates);
                if (expectedPrior == null) continue;
                BlockState actualPrior = preparationLevel.getBlockState(
                        new BlockPos(prior.x(), prior.y(), prior.z()));
                if (actualPrior.getBlock() == expectedPrior.getBlock()) {
                    protectedPriorSitework.add(prior.x() + "|" + prior.y() + "|" + prior.z());
                }
            }
        }
        List<AdaptationOperation> ops = new ArrayList<>();
        int skippedSatisfied = 0;
        int skippedSuperseded = 0;
        for (SiteOp op : bp.sitework().operations()) {
            String key = SettlementPreparationLedger.key(op.x(), op.y(), op.z(), op.state());
            if (ledger.blocksRepeat(key)) {
                if (ledger.isSuperseded(key)) skippedSuperseded++; else skippedSatisfied++;
                continue;
            }
            OpDisposition disposition = classifySiteworkOperation(world, preparationLevel, settlement, op, parsedStates,
                    protectedLedgerCoordinates, protectedPriorSitework, protectedStructureColumns);
            if (disposition == OpDisposition.APPLIED) {
                ledgerChanged |= ledger.put(key, SettlementPreparationLedger.Status.APPLIED, "", bp.revision());
                skippedSatisfied++;
                continue;
            }
            if (disposition == OpDisposition.SUPERSEDED) {
                ledgerChanged |= ledger.put(key, SettlementPreparationLedger.Status.SUPERSEDED, "", bp.revision());
                skippedSuperseded++;
                continue;
            }
            ops.add(new AdaptationOperation(op.x(), op.y(), op.z(), op.state()));
        }
        if (ops.isEmpty()) {
            if (ledgerChanged) savePreparationLedger(settlementId, ledger);
            CityBlueprintArchive next = archive.reconciled(CityBlueprintArchive.Stage.PREPARED,
                    true, true, "", null);
            saveArchive(settlementId, next);
            return new PrepareResult(next, archive.prepProjectId(), next.stage().name(), false,
                    "preparation already satisfied by world/ledger; skippedSatisfied=" + skippedSatisfied
                            + " skippedSuperseded=" + skippedSuperseded + "; no operations replayed");
        }
        // Bound each persisted Preparation project to the existing ConstructionProject adaptation
        // limit; remaining operations are planned by later incremental batches from the ledger.
        ops.sort(Comparator.comparingInt((AdaptationOperation op) -> op.isClear() ? 0 : 1)
                .thenComparingInt(op -> op.isClear() ? -op.y() : op.y())
                .thenComparingInt(AdaptationOperation::x).thenComparingInt(AdaptationOperation::z)
                .thenComparing(AdaptationOperation::blockState));
        int remainingOps = ops.size();
        List<AdaptationOperation> batch = remainingOps > MAX_SITEWORK_BATCH_OPS
                ? new ArrayList<>(ops.subList(0, MAX_SITEWORK_BATCH_OPS)) : ops;
        int newLedgerKeys = 0;
        long projectedLedgerLength = ledger.approximateJsonLength();
        for (AdaptationOperation op : batch) {
            String key = SettlementPreparationLedger.key(op.x(), op.y(), op.z(), op.blockState());
            if (ledger.entry(key) == null) {
                newLedgerKeys++;
                projectedLedgerLength += key.length() + 64L;
            }
        }
        if (!ledger.hasCapacityFor(newLedgerKeys)) {
            throw new SettlementDataException("preparation ledger entry budget exceeded before planning batch: would add "
                    + newLedgerKeys + " to " + ledger.size() + " entries (max "
                    + SettlementPreparationLedger.MAX_ENTRIES + ")");
        }
        if (projectedLedgerLength > 7_500_000L) {
            throw new SettlementDataException("preparation ledger persistence budget exceeded before planning batch: projectedChars="
                    + projectedLedgerLength);
        }
        ConstructionService.SiteworkJobResult result = construction.planIncrementalSiteworkJob(
                settlementId, marker, batch, bp.config().maxSiteworkOps);
        String plannedProjectId = result.projectId().toString();
        for (AdaptationOperation op : batch) {
            String key = SettlementPreparationLedger.key(op.x(), op.y(), op.z(), op.blockState());
            ledgerChanged |= ledger.put(key, SettlementPreparationLedger.Status.PLANNED, plannedProjectId,
                    bp.revision());
        }
        if (ledgerChanged) savePreparationLedger(settlementId, ledger);
        CityBlueprintArchive next = archive.withLifecycle(CityBlueprintArchive.Stage.PREPARATION_PLANNED,
                plannedProjectId, false, false, "", null);
        saveArchive(settlementId, next);
        return new PrepareResult(next, plannedProjectId, next.stage().name(), false,
                "incremental blueprint preparation planned ops=" + result.operationCount()
                        + " remainingAfterBatch=" + (remainingOps - batch.size())
                        + " skippedSatisfied=" + skippedSatisfied + " skippedSuperseded=" + skippedSuperseded
                        + " materialFree=true; no automatic building population");
    }

    private boolean allSiteworkSatisfied(UUID settlementId, CityBlueprint bp) {
        SettlementPreparationLedger ledger = preparationLedger(settlementId);
        for (SiteOp op : bp.sitework().operations()) {
            String key = SettlementPreparationLedger.key(op.x(), op.y(), op.z(), op.state());
            if (!ledger.blocksRepeat(key)) return false;
        }
        return true;
    }

    private enum OpDisposition { READY, APPLIED, SUPERSEDED }

    /**
     * Classifies one blueprint sitework operation against current world state before planning.
     * Satisfied operations are recorded instead of replayed; operations that would destroy or
     * overwrite non-natural blocks (completed buildings, roads, player blocks) are superseded.
     */
    private static OpDisposition classifySiteworkOperation(ServerConstructionWorld world, ServerLevel level,
            SettlementRecord settlement, SiteOp op, Map<String, BlockState> parsedStates,
            Set<String> protectedLedgerCoordinates, Set<String> protectedPriorSitework,
            Set<Long> protectedStructureColumns) {
        if (!chunkReady(level, op.x(), op.z())) return OpDisposition.READY;
        BlockPos pos = new BlockPos(op.x(), op.y(), op.z());
        BlockState actual = level.getBlockState(pos);
        BlockState expected = parseExpectedState(level, op.state(), parsedStates);
        if (expected == null) return OpDisposition.SUPERSEDED;
        if (actual.getBlock() == expected.getBlock()) {
            return OpDisposition.APPLIED;
        }
        // Explicit provenance protection: previously completed/applied sitework coordinates,
        // prior-revision constructed blocks, and occupied NF structure footprints are never
        // overwritten or cleared by later preparation revisions.
        String coordinate = op.x() + "|" + op.y() + "|" + op.z();
        if (protectedLedgerCoordinates.contains(coordinate) || protectedPriorSitework.contains(coordinate)
                || protectedStructureColumns.contains(columnKey(op.x(), op.z()))) {
            return OpDisposition.SUPERSEDED;
        }
        BlockKind kind = ServerConstructionWorld.classifyState(actual);
        if (kind == BlockKind.UNLOADED) return OpDisposition.READY;
        boolean clear = StructureBlueprint.isAirState(op.state());
        if (clear) {
            if (kind == BlockKind.AIR || ServerConstructionWorld.isClearableVegetation(actual)
                    || ServerConstructionWorld.excavatableNatural(actual)) {
                return OpDisposition.READY;
            }
            return OpDisposition.SUPERSEDED;
        }
        if (StructureBlueprint.isFluidState(op.state())) return OpDisposition.SUPERSEDED;
        if (kind == BlockKind.AIR || kind == BlockKind.REPLACEABLE || kind == BlockKind.FLUID
                || kind == BlockKind.SOFT_NATURAL || ServerConstructionWorld.isClearableVegetation(actual)
                || ServerConstructionWorld.excavatableNatural(actual)) {
            return OpDisposition.READY;
        }
        return OpDisposition.SUPERSEDED;
    }

    private static BlockState parseExpectedState(ServerLevel level, String state,
            Map<String, BlockState> parsedStates) {
        return parsedStates.computeIfAbsent(state, raw -> {
            try {
                net.minecraft.commands.arguments.blocks.BlockStateParser.BlockResult result =
                        net.minecraft.commands.arguments.blocks.BlockStateParser.parseForBlock(
                                level.holderLookup(net.minecraft.core.registries.Registries.BLOCK), raw, false);
                return result == null ? null : result.blockState();
            } catch (com.mojang.brigadier.exceptions.CommandSyntaxException | RuntimeException e) {
                return null;
            }
        });
    }

    public SettlementPreparationLedger preparationLedger(UUID settlementId) {
        Optional<String> raw = data.settlementPreparationLedgerJson(settlementId);
        if (raw.isEmpty() || raw.get().isBlank()) return new SettlementPreparationLedger();
        try {
            return SettlementPreparationLedger.fromJson(raw.get());
        } catch (SettlementDataException | RuntimeException e) {
            LOGGER.error("Corrupt preparation ledger for {}; treating as empty with world-state reconciliation",
                    settlementId, e);
            return new SettlementPreparationLedger();
        }
    }

    private void savePreparationLedger(UUID settlementId, SettlementPreparationLedger ledger)
            throws SettlementDataException {
        data.putSettlementPreparationLedgerJson(settlementId,
                ledger.size() == 0 ? "" : ledger.toJsonString());
    }

    private boolean syncPreparationProjectLedger(UUID settlementId, ConstructionProject project,
            SettlementPreparationLedger.Status status, int revision) throws SettlementDataException {
        SettlementPreparationLedger ledger = preparationLedger(settlementId);
        if (ledger.size() == 0 || project == null || status == null) return false;
        String projectId = project.id().toString();
        List<String> update = new ArrayList<>();
        for (Map.Entry<String, SettlementPreparationLedger.Entry> e : ledger.entries().entrySet()) {
            SettlementPreparationLedger.Entry entry = e.getValue();
            if (!projectId.equals(entry.projectId())) continue;
            SettlementPreparationLedger.Status current = entry.status();
            if (current == SettlementPreparationLedger.Status.APPLIED
                    || current == SettlementPreparationLedger.Status.SUPERSEDED) continue;
            if (current == SettlementPreparationLedger.Status.COMPLETED
                    && status != SettlementPreparationLedger.Status.COMPLETED) continue;
            if (current == status) continue;
            update.add(e.getKey());
        }
        boolean changed = false;
        for (String key : update) {
            SettlementPreparationLedger.Entry entry = ledger.entry(key);
            changed |= ledger.put(key, status, projectId, Math.max(revision, entry.revision()));
        }
        if (changed) savePreparationLedger(settlementId, ledger);
        return changed;
    }

    public PlanPlotResult planBarnProject(UUID settlementId) throws SettlementDataException {
        SettlementRecord settlement = requireSettlement(settlementId);
        CityBlueprintArchive archive = reconcile(settlementId);
        CityBlueprint bp = archive.currentBlueprint();
        if (bp == null) throw new SettlementDataException("no blueprint; run cityplan generate first");
        BuildingRegistry registry = BuildingRegistry.current();
        BuildingDefinition barn = registry.get(ResourceLocation.tryParse(bp.barn().buildingId()))
                .orElseThrow(() -> new SettlementDataException("barn definition unavailable: " + bp.barn().buildingId()));
        Point3 o = bp.anchor();
        BlockPos anchorPos = new BlockPos(o.x(), o.y(), o.z());
        ConstructionProject existing = data.projectsForSettlement(settlementId).stream()
                .filter(p -> p.buildingId().equals(barn.id()) && p.origin().equals(anchorPos))
                .filter(p -> !p.status().isTerminal() || p.status() == ProjectStatus.COMPLETED)
                .sorted(Comparator.comparingLong(ConstructionProject::createdTick))
                .findFirst().orElse(null);
        if (existing != null) {
            construction.refreshWarehouseStaging(settlementId);
            return new PlanPlotResult(archive, existing.id().toString(), "barn", barn.id().toString(),
                    "central barn/warehouse project already durable at fixed anchor " + o.x() + "," + o.y() + "," + o.z()
                            + "; idempotent reuse status=" + existing.status() + "; staging containers refreshed");
        }
        ConstructionProject project = construction.planAtRotated(settlementId, barn.id(),
                anchorPos, null, 0);
        LOGGER.info("CityPlan planned central barn project {} for settlement {}", project.id(), settlementId);
        return new PlanPlotResult(archive, project.id().toString(), "barn", barn.id().toString(),
                "central barn/warehouse anchor fixed at " + o.x() + "," + o.y() + "," + o.z()
                        + "; project status=" + project.status() + "; no world blocks mutated by planning");
    }

    public PlanPlotResult planPlotProject(UUID settlementId, String plotId) throws SettlementDataException {
        SettlementRecord settlement = requireSettlement(settlementId);
        CityBlueprintArchive archive = reconcile(settlementId);
        CityBlueprint bp = archive.currentBlueprint();
        if (bp == null) throw new SettlementDataException("no blueprint; run cityplan generate first");
        if (!archive.preparationComplete()) {
            throw new SettlementDataException("preparation is not complete (" + archive.stage()
                    + "); finish whole-footprint preparation once before population");
        }
        List<Plot> all = new ArrayList<>();
        all.addAll(bp.plots());
        all.addAll(bp.productionPlots());
        Plot plot = all.stream().filter(p -> p.id().equals(plotId)).findFirst()
                .orElseThrow(() -> new SettlementDataException("unknown plot id: " + plotId));
        BuildingDefinition def = BuildingRegistry.current().get(ResourceLocation.tryParse(plot.buildingId()))
                .orElse(null);
        if (plot.kind().equals("PRODUCTION")) {
            if (plot.buildingId().startsWith("newfrontiers:create_production_reserved_") || def == null) {
                throw new SettlementDataException("production plot " + plotId + " is reserved capacity only"
                        + " (no valid installed production facility definition: " + plot.buildingId()
                        + "); reserved plot is not a completed production facility");
            }
            if (!def.requiresCreate() || def.farmSpec() == null) {
                throw new SettlementDataException("production plot " + plotId + " definition " + def.id()
                        + " lacks valid Create farm production metadata");
            }
            if (!com.newfrontiers.integration.IntegrationRegistry.isLoaded(
                    com.newfrontiers.integration.IntegrationRegistry.CREATE)) {
                throw new SettlementDataException("production facility " + def.id()
                        + " requires Create, which is unavailable; plot remains reserved/blocked");
            }
        }
        Point3 o = plot.origin();
        ConstructionProject project = construction.planAtRotated(settlementId, def.id(),
                new BlockPos(o.x(), o.y(), o.z()), null, plot.rotation());
        CityBlueprintArchive next = archive.withLifecycle(CityBlueprintArchive.Stage.BUILDING,
                archive.prepProjectId(), true, true, "", null);
        saveArchive(settlementId, next);
        return new PlanPlotResult(next, project.id().toString(), plotId, def.id().toString(),
                "plot construction planned after completed preparation; status=" + project.status()
                        + " empty reserved plots unaffected (no auto-expansion)");
    }

    /**
     * Authoritative settlement plot allocation for a Gen3 development project: asks the existing
     * CityPlanner to append one compatible, free, construction-valid plot to the settlement's
     * blueprint archive and persists the resulting revision. Never reuses an occupied plot.
     */
    public DevelopmentPlotAllocation allocateDevelopmentPlot(UUID settlementId, ResourceLocation buildingId) {
        if (settlementId == null || buildingId == null) {
            return new DevelopmentPlotAllocation(null, "MISSING_BLUEPRINT: settlement/building id missing", false);
        }
        SettlementRecord settlement = data.get(settlementId).orElse(null);
        if (settlement == null) {
            return new DevelopmentPlotAllocation(null, "NO_COMPATIBLE_AVAILABLE_PLOT: unknown settlement " + settlementId, false);
        }
        if (data.isSettlementLiquidating(settlementId) || data.isSettlementDestroyed(settlementId)) {
            return new DevelopmentPlotAllocation(null, "NO_COMPATIBLE_AVAILABLE_PLOT: settlement unavailable", false);
        }
        ServerLevel level = server == null ? null : server.getLevel(settlement.dimension());
        if (level == null) {
            return new DevelopmentPlotAllocation(null, "PLOT_ALLOCATION_DEFERRED: dimension not loaded", true);
        }
        if (!blockReady(level, settlement.center())) {
            return new DevelopmentPlotAllocation(null, "PLOT_ALLOCATION_DEFERRED: settlement center chunk is not loaded", true);
        }
        CityBlueprintArchive archive = existingArchive(settlementId).orElse(null);
        CityBlueprint bp = archive == null ? null : archive.currentBlueprint();
        if (bp == null) {
            return new DevelopmentPlotAllocation(null, "MISSING_BLUEPRINT: settlement has no CityPlanner blueprint", false);
        }
        if (bp.envelope() == null || bp.barn() == null || bp.barn().footprint() == null) {
            return new DevelopmentPlotAllocation(null, "MISSING_BLUEPRINT: blueprint geometry incomplete for expansion", false);
        }
        if (!envelopeChunksLoaded(level, settlement, bp)) {
            return new DevelopmentPlotAllocation(null,
                    "plot allocation deferred: CityPlanner envelope chunks are not fully loaded", true);
        }
        BuildingRegistry registry = BuildingRegistry.current();
        BuildingDefinition definition = registry.get(buildingId).orElse(null);
        if (definition == null) {
            return new DevelopmentPlotAllocation(null, "NO_COMPATIBLE_AVAILABLE_PLOT: unknown building definition " + buildingId, false);
        }
        PlotBuilding spec = toPlotBuilding(definition);
        if (!spec.hasValidEntranceMetadata()) {
            return new DevelopmentPlotAllocation(null, "NO_COMPATIBLE_AVAILABLE_PLOT: building definition lacks valid entrance metadata: "
                    + spec.invalidEntranceReason(), false);
        }
        BuildingDefinition barnDef = registry.get(ResourceLocation.tryParse(bp.barn().buildingId())).orElse(null);
        if (barnDef == null) {
            return new DevelopmentPlotAllocation(null, "MISSING_BLUEPRINT: barn definition unavailable " + bp.barn().buildingId(), false);
        }
        PlotBuilding barnSpec = toPlotBuilding(barnDef);
        PlannerConfig config = bp.config() == null ? new PlannerConfig() : bp.config().copy();
        config.validate();
        TerrainAnalyzer analyzer = new TerrainAnalyzer(
                new ServerTerrainSampler(level, bp.anchor().y() - 1, protectedColumns(settlement), config),
                config.maxCacheCells);
        List<PlotBuilding> catalog = selectCatalog(registry, settlement, barnDef);
        List<PlotBuilding> productionCatalog = selectProductionCatalog(registry, settlement, barnDef);
        RoadPalette roadPalette = bp.roadPalette() != null ? bp.roadPalette() : extractRoadPalette(registry);
        WallPalette wallPalette = bp.wallPalette() != null ? bp.wallPalette() : extractWallPalette(registry);
        CityPlanner.Request template = new CityPlanner.Request(settlement.id(), bp.dimension(), bp.anchor(), barnSpec,
                catalog, productionCatalog, roadPalette, wallPalette, config, bp.worldMetadata(), bp.blueprintId(),
                System.currentTimeMillis(), archive.currentRevision() + 1);
        String kind = definition.requiresCreate() && definition.farmSpec() != null ? "PRODUCTION" : "MAIN";
        List<int[]> obstacles = expansionObstacleRects(settlement);
        CityPlanner.ExpansionResult result = CityPlanner.expandPlot(analyzer, template, bp, spec, kind,
                plot -> expansionSiteValid(settlement, definition, plot, obstacles));
        if (result.blueprint() == null) {
            return new DevelopmentPlotAllocation(null,
                    "NO_COMPATIBLE_AVAILABLE_PLOT: CityPlanner expansion failed: " + result.reason(), false);
        }
        // A new revision starts a fresh PLANNED lifecycle so the appended plot's sitework can be
        // prepared once; stale PREPARED/POPULATED/FAILED flags must not suppress that preparation.
        CityBlueprintArchive next = archive.addRevision(result.blueprint(), "development expansion: plot "
                + result.plot().id() + " building=" + definition.id() + " kind=" + kind);
        next = fitArchiveWithin(next, MAX_DEVELOPMENT_ARCHIVE_CHARS);
        try {
            String json = next.toJsonString();
            if (json.length() > MAX_DEVELOPMENT_ARCHIVE_CHARS) {
                throw new SettlementDataException("blueprint archive exceeds bounded development size");
            }
            data.putSettlementBlueprintArchive(settlementId, json);
        } catch (SettlementDataException | RuntimeException e) {
            return new DevelopmentPlotAllocation(null, "plot allocation deferred: expansion persistence failed: "
                    + e.getMessage(), true);
        }
        LOGGER.info("CityPlan development expansion settlement={} revision={} plot={} building={} origin={},{},{}",
                settlementId, next.currentRevision(), result.plot().id(), definition.id(),
                result.plot().origin().x(), result.plot().origin().y(), result.plot().origin().z());
        return new DevelopmentPlotAllocation(result.plot().id(), "", false);
    }

    /** Real-world site verification used only to accept a newly expanded plot. */
    private boolean expansionSiteValid(SettlementRecord settlement, BuildingDefinition definition, Plot plot,
            List<int[]> obstacles) {
        if (plot == null || plot.origin() == null || plot.footprint() == null) return false;
        BlockPos origin = new BlockPos(plot.origin().x(), plot.origin().y(), plot.origin().z());
        int width = plot.sizeX(), height = plot.sizeY(), depth = plot.sizeZ();
        if (definition.structure().size().getY() != height) return false;
        if (BlueprintRotation.rotatedWidth(definition.structure().size().getX(),
                definition.structure().size().getZ(), plot.rotation()) != width) return false;
        if (BlueprintRotation.rotatedDepth(definition.structure().size().getX(),
                definition.structure().size().getZ(), plot.rotation()) != depth) return false;
        if (footprintOverlaps(origin.getX(), origin.getZ(), width, depth, obstacles)) return false;
        ServerConstructionWorld world = new ServerConstructionWorld(server);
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
        };
        return SiteSelector.validate(origin, new net.minecraft.core.Vec3i(width, height, depth),
                definition.placementPolicy(), siteWorld);
    }

    private static boolean envelopeChunksLoaded(ServerLevel level, SettlementRecord settlement, CityBlueprint blueprint) {
        CityBlueprint.Envelope envelope = blueprint.envelope();
        if (envelope == null) return blockReady(level, settlement.center());
        int probeY = blueprint.anchor() == null ? settlement.center().getY() : blueprint.anchor().y();
        int minCx = envelope.minX() >> 4, maxCx = envelope.maxX() >> 4;
        int minCz = envelope.minZ() >> 4, maxCz = envelope.maxZ() >> 4;
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                if (!chunkReady(level, cx << 4, cz << 4)) return false;
            }
        }
        return true;
    }

    private List<int[]> expansionObstacleRects(SettlementRecord settlement) {
        List<int[]> rects = new ArrayList<>();
        BuildingRegistry registry = BuildingRegistry.current();
        for (BuildingInstance building : data.buildings()) {
            if (!building.dimension().equals(settlement.dimension())) continue;
            int[] size = footprint(registry, building.buildingId(), building.rotation());
            rects.add(new int[] {building.origin().getX(), building.origin().getZ(), size[0], size[1]});
        }
        for (ConstructionProject project : data.projects()) {
            if (!project.dimension().equals(settlement.dimension())) continue;
            if (project.status() == ProjectStatus.CANCELLED || project.status() == ProjectStatus.FAILED) continue;
            int[] size = footprint(registry, project.buildingId(), project.rotation());
            rects.add(new int[] {project.origin().getX(), project.origin().getZ(), size[0], size[1]});
        }
        for (SettlementDevelopmentProject project : data.developmentProjects()) {
            if (!project.dimension().equals(settlement.dimension())) continue;
            if (project.status() == SettlementDevelopmentProject.Status.CANCELLED) continue;
            if (project.plotId() == null || project.plotId().isBlank()) continue;
            if (project.origin().equals(BlockPos.ZERO)) continue;
            int[] size = footprint(registry, project.buildingId(), project.rotation());
            rects.add(new int[] {project.origin().getX(), project.origin().getZ(), size[0], size[1]});
        }
        for (SettlementRecord other : data.settlements()) {
            if (other.id().equals(settlement.id()) || !other.dimension().equals(settlement.dimension())) continue;
            rects.add(new int[] {other.center().getX(), other.center().getZ(), 1, 1});
        }
        return rects;
    }

    private static int[] footprint(BuildingRegistry registry, ResourceLocation buildingId, int rotation) {
        BuildingDefinition def = registry == null || buildingId == null ? null : registry.get(buildingId).orElse(null);
        if (def == null) return new int[] {1, 1};
        int w = def.structure().size().getX(), d = def.structure().size().getZ();
        return new int[] {BlueprintRotation.rotatedWidth(w, d, rotation), BlueprintRotation.rotatedDepth(w, d, rotation)};
    }

    private static boolean footprintOverlaps(int x, int z, int w, int d, List<int[]> rects) {
        for (int[] r : rects) {
            if (x < r[0] + r[2] && x + w > r[0] && z < r[1] + r[3] && z + d > r[1]) return true;
        }
        return false;
    }

    public Map<String, String> compare(UUID settlementId, int fromRevision, int toRevision) throws SettlementDataException {
        CityBlueprintArchive archive = archive(settlementId);
        CityBlueprint a = findRevision(archive, fromRevision);
        CityBlueprint b = findRevision(archive, toRevision);
        if (a == null || b == null) {
            throw new SettlementDataException("revision not found in archive (current=" + archive.currentRevision() + ")");
        }
        Map<String, String> out = new LinkedHashMap<>(CityBlueprintArchive.diff(a, b));
        out.put("fromRevision", String.valueOf(a.revision()));
        out.put("toRevision", String.valueOf(b.revision()));
        out.put("fromPlots", a.plots().size() + "+" + a.productionPlots().size());
        out.put("toPlots", b.plots().size() + "+" + b.productionPlots().size());
        return out;
    }

    private CityBlueprint findRevision(CityBlueprintArchive archive, int revision) {
        if (revision <= 0) return archive.currentBlueprint();
        for (CityBlueprintArchive.RevisionEntry e : archive.revisions()) {
            if (e.revision() == revision) return e.blueprint();
        }
        return null;
    }

    public Path export(UUID settlementId, Path requested) throws SettlementDataException {
        CityBlueprintArchive archive = archive(settlementId);
        CityBlueprint bp = archive.currentBlueprint();
        if (bp == null) throw new SettlementDataException("no blueprint to export");
        Path target = requested;
        try {
            if (Files.exists(target) && Files.isDirectory(target)) {
                Path bpFile = target.resolve("settlement_blueprint.json");
                Path archiveFile = target.resolve("blueprint_archive.json");
                Path asciiFile = target.resolve("plan_visualization.txt");
                Files.writeString(bpFile, bp.toJsonString(), StandardCharsets.UTF_8);
                Files.writeString(archiveFile, archive.toJsonString(), StandardCharsets.UTF_8);
                Files.writeString(asciiFile, ascii(bp), StandardCharsets.UTF_8);
                return target;
            }
            if (target.getParent() != null) Files.createDirectories(target.getParent());
            Files.writeString(target, bp.toJsonString(), StandardCharsets.UTF_8);
            return target;
        } catch (IOException e) {
            throw new SettlementDataException("blueprint export failed: " + e.getMessage());
        }
    }

    /** Independent re-validation of a stored blueprint (used by the validate command). */
    public static CityBlueprint.Validation revalidate(CityBlueprint bp) {
        List<String> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        Map<String, Boolean> checks = new LinkedHashMap<>();
        if (bp == null) {
            return new CityBlueprint.Validation(false, List.of("missing blueprint"), List.of(), Map.of(), 1, 0);
        }
        boolean schema = bp.schemaVersion() >= 1 && bp.planningVersion() != null && !bp.planningVersion().isBlank();
        checks.put("versionedSchemaAndPlanningVersion", schema);
        if (!schema) errors.add("missing schema/planning version metadata");
        boolean deterministic = bp.seed() > 0 && bp.configFingerprint() != null && !bp.configFingerprint().isBlank()
                && bp.configFingerprint().equals(bp.config().fingerprint());
        checks.put("deterministicSeedAndConfigFingerprint", deterministic);
        if (!deterministic) errors.add("seed/config fingerprint missing or does not match embedded config");
        boolean infeasible = "INFEASIBLE".equals(bp.status());
        if (infeasible) {
            checks.put("explicitInfeasibilityReported", bp.infeasibilityReason() != null
                    && !bp.infeasibilityReason().isBlank());
            if (bp.infeasibilityReason() == null || bp.infeasibilityReason().isBlank()) {
                errors.add("infeasible blueprint lacks explicit reason");
            }
            boolean noShrink = bp.capacity() != null
                    && bp.capacity().mainBuildingPlots() == bp.config().mainBuildingPlots
                    && bp.capacity().productionPlots() == bp.config().productionPlots
                    && !bp.capacity().complete();
            checks.put("fullCapacityWithoutShrinking", noShrink);
            if (!noShrink) errors.add("infeasible capacity profile shrank or falsely claims completeness");
            return new CityBlueprint.Validation(errors.isEmpty(), errors, warnings, checks, errors.size(), warnings.size());
        }
        boolean capacityOk = bp.plots().size() == bp.config().mainBuildingPlots
                && bp.productionPlots().size() == bp.config().productionPlots
                && bp.capacity() != null && bp.capacity().complete()
                && bp.capacity().achievedMain() == bp.config().mainBuildingPlots
                && bp.capacity().achievedProduction() == bp.config().productionPlots;
        checks.put("fullCapacityWithoutShrinking", capacityOk);
        if (!capacityOk) errors.add("blueprint capacity does not match configured full profile or claims incomplete");
        boolean anchorOk = bp.barn() != null && bp.anchor() != null && bp.capacity() != null
                && bp.capacity().barnAnchoredFixed()
                && bp.barn().origin().equals(bp.anchor()) && bp.barn().rotation() == 0;
        checks.put("centralBarnAnchorFixed", anchorOk);
        if (!anchorOk) errors.add("central barn/warehouse anchor is not fixed at blueprint anchor");
        List<CityBlueprint.Plot> all = new ArrayList<>();
        if (bp.barn() != null) all.add(bp.barn());
        all.addAll(bp.plots());
        all.addAll(bp.productionPlots());
        java.util.Set<String> ids = new LinkedHashSet<>();
        boolean metadata = true;
        for (CityBlueprint.Plot p : all) {
            if (!ids.add(p.id()) || p.buildingId() == null || p.buildingId().isBlank()
                    || p.entrance() == null || p.entrance().worldOffset() == null
                    || p.entrance().frontCell() == null || p.footprint() == null
                    || p.materials() == null) {
                metadata = false;
            }
        }
        checks.put("plotsHaveAuthoritativeIdentityEntranceFootprintMaterials", metadata);
        if (!metadata) errors.add("duplicate plot ids or incomplete plot metadata");
        boolean entranceFaces = true;
        for (CityBlueprint.Plot p : all) {
            if (p.entrance() == null) { entranceFaces = false; continue; }
            int fx = p.entrance().frontCell().x(), fz = p.entrance().frontCell().z();
            int ex = p.entrance().worldOffset().x(), ez = p.entrance().worldOffset().z();
            String facing = p.frontage() == null ? "" : p.frontage();
            int dx = fx - ex, dz = fz - ez;
            boolean adjacent = switch (facing) {
                case "north" -> dx == 0 && dz == -1;
                case "south" -> dx == 0 && dz == 1;
                case "east" -> dx == 1 && dz == 0;
                case "west" -> dx == -1 && dz == 0;
                default -> false;
            };
            if (!adjacent || !p.entrance().accessible() || p.entrance().roadCell() == null) entranceFaces = false;
        }
        checks.put("allEntrancesFaceAccessibleRoad", entranceFaces);
        if (!entranceFaces) errors.add("entrance frontage/accessibility constraint failed");
        java.util.Set<Long> roadColumns = new HashSet<>();
        boolean roadCellsPresent = false;
        if (bp.roads() != null) {
            for (CityBlueprint.RoadSegment seg : bp.roads().segments()) {
                for (CityBlueprint.RoadCell c : seg.cells()) {
                    roadColumns.add(columnKey(c.x(), c.z()));
                    roadCellsPresent = true;
                }
            }
        }
        boolean roadCellsForEntrances = roadCellsPresent;
        if (roadCellsForEntrances) {
            for (CityBlueprint.Plot p : all) {
                if (p.entrance() == null || p.entrance().frontCell() == null
                        || !roadColumns.contains(columnKey(p.entrance().frontCell().x(), p.entrance().frontCell().z()))) {
                    roadCellsForEntrances = false;
                }
            }
        }
        checks.put("roadNetworkBlockCellsMatchEntrances", roadCellsForEntrances);
        if (!roadCellsForEntrances) errors.add("blueprint road cells do not include every entrance front cell");
        boolean roadConnected = bp.roads() != null && bp.roads().connected() && bp.roads().reachesBarn()
                && bp.roads().entrancesServed() == bp.roads().entrancesTotal()
                && bp.roads().entrancesTotal() == all.size()
                && bp.roads().maxSlopePercent() <= bp.config().maxSlopePercent;
        checks.put("roadNetworkConnectedToBarn", bp.roads() != null && bp.roads().connected() && bp.roads().reachesBarn());
        checks.put("roadSlopeWithinConfiguredLimit", bp.roads() != null && bp.roads().maxSlopePercent() <= bp.config().maxSlopePercent);
        checks.put("allRoadEntrancesServed", roadConnected);
        if (!roadConnected) errors.add("road network disconnected or not every entrance served within slope limit");
        int clearance = bp.config().wallClearance;
        boolean clearanceRange = clearance >= 10 && clearance <= 20;
        checks.put("wallClearanceConfigWithin10to20", clearanceRange);
        if (!clearanceRange) errors.add("wall clearance config outside mandatory 10..20");
        boolean clearanceRespected = bp.perimeter() != null
                && bp.perimeter().wallClearance() == clearance
                && bp.perimeter().minPlotWallDistance() >= 10
                && bp.perimeter().minPlotWallDistance() >= clearance - 1;
        checks.put("wallClearanceRespectedFromAllPlots", clearanceRespected);
        if (!clearanceRespected) errors.add("wall clearance not respected from all plots");
        boolean continuous = bp.perimeter() != null && bp.perimeter().continuous()
                && bp.perimeter().centerline().size() > 20;
        checks.put("continuousAdaptiveWall", continuous);
        if (!continuous) errors.add("perimeter wall is not a continuous adaptive centerline");
        boolean semantics = bp.perimeter() != null && bp.perimeter().legacyCompatible()
                && bp.perimeter().gateCount() >= 1
                && bp.perimeter().openings().stream().anyMatch(o -> o.gate() && o.type().equals("GATE"));
        checks.put("openingSemanticsPreserved", semantics);
        if (!semantics) errors.add("documented gate/opening semantics missing");
        checks.put("legacyPerimeterRecordsCompatible", bp.perimeter() != null && bp.perimeter().legacyCompatible());
        boolean terrainSummary = bp.terrainSummary() != null && bp.terrainSummary().counts() != null
                && !bp.terrainSummary().counts().isEmpty() && bp.terrainSummary().sampledCells() > 0;
        checks.put("terrainClassificationSummaryPresent", terrainSummary);
        if (!terrainSummary) errors.add("terrain classification summary missing");
        boolean sitework = bp.sitework() != null && !bp.sitework().operations().isEmpty()
                && bp.sitework().countsByPhase() != null && bp.sitework().countsByPhase().containsKey("plot_prep");
        checks.put("singleWholeFootprintPreparationPlanned", sitework);
        if (!sitework) errors.add("whole-footprint preparation operations missing");
        boolean emptyReserved = bp.plots().stream().allMatch(p -> p.note() != null && p.note().contains("reserved"))
                && bp.productionPlots().stream().allMatch(p -> p.note() != null && p.note().contains("reserved"));
        checks.put("emptyReservedPlotsSupported", emptyReserved);
        if (!emptyReserved) errors.add("reserved empty plot metadata missing");
        boolean dependencies = bp.dependencies() != null && !bp.dependencies().isEmpty();
        checks.put("dependenciesAndMaterialsDocumented", dependencies);
        if (!dependencies) errors.add("blueprint dependencies not documented");
        boolean palette = bp.roadPalette() != null && !bp.roadPalette().surface().isEmpty()
                && bp.wallPalette() != null && !bp.wallPalette().wall().isEmpty();
        checks.put("roadAndWallPalettesPreserved", palette);
        if (!palette) errors.add("road/wall material palettes missing");
        boolean validation = bp.validation() != null && bp.validation().checks() != null
                && !bp.validation().checks().isEmpty();
        checks.put("plannerValidationRecorded", validation);
        if (!validation) errors.add("recorded planner validation missing");
        return new CityBlueprint.Validation(errors.isEmpty(), errors, warnings, checks, errors.size(), warnings.size());
    }

    public static String ascii(CityBlueprint bp) {
        if (bp == null || bp.envelope() == null || bp.envelope().polygon().isEmpty()) return "no feasible blueprint geometry\n";
        CityBlueprint.Envelope env = bp.envelope();
        int minX = Math.min(env.minX(), env.maxX() + 1), maxX = env.maxX();
        int minZ = Math.min(env.minZ(), env.maxZ() + 1), maxZ = env.maxZ();
        // include wall margin
        int margin = env.wallClearance() + 4;
        minX -= margin; maxX += margin; minZ -= margin; maxZ += margin;
        int spanX = maxX - minX + 1, spanZ = maxZ - minZ + 1;
        int step = Math.max(1, (int) Math.ceil(Math.max(spanX, spanZ) / 96.0));
        int cols = (spanX + step - 1) / step, rows = (spanZ + step - 1) / step;
        char[][] grid = new char[rows][cols];
        for (char[] row : grid) java.util.Arrays.fill(row, ' ');
        // envelope background
        for (int rz = 0; rz < rows; rz++) {
            for (int rx = 0; rx < cols; rx++) {
                int x = minX + rx * step, z = minZ + rz * step;
                if (insidePolygon(env.polygon(), x, z)) grid[rz][rx] = '.';
            }
        }
        for (CityBlueprint.WallCell w : bp.perimeter().centerline()) {
            char ch = w.kind().equals("GATE") ? 'G' : w.kind().equals("PASSAGE") ? 'p' : '#';
            put(grid, minX, minZ, step, w.x(), w.z(), ch);
        }
        if (bp.roads() != null) {
            for (CityBlueprint.RoadSegment seg : bp.roads().segments()) {
                for (CityBlueprint.RoadCell rc : seg.cells()) {
                    char ch = rc.role().equals("bridge") || rc.role().equals("bridge_edge") ? '=' : 'R';
                    put(grid, minX, minZ, step, rc.x(), rc.z(), ch);
                }
            }
        }
        for (Plot p : bp.productionPlots()) drawPlot(grid, minX, minZ, step, p, 'P');
        for (Plot p : bp.plots()) drawPlot(grid, minX, minZ, step, p, 'M');
        if (bp.barn() != null) drawPlot(grid, minX, minZ, step, bp.barn(), 'B');
        StringBuilder sb = new StringBuilder();
        sb.append("Settlement Gen2 plan visualization revision=").append(bp.revision())
                .append(" seed=").append(bp.seed()).append(" status=").append(bp.status())
                .append(" step=").append(step).append(" block(s)/char\n");
        sb.append("legend: B barn M main plot P production . reserved envelope R road = bridge # wall G gate p passage\n");
        sb.append("bounds x=").append(env.minX()).append("..").append(env.maxX())
                .append(" z=").append(env.minZ()).append("..").append(env.maxZ())
                .append(" area=").append(env.area()).append(" plots=").append(bp.plots().size())
                .append("+").append(bp.productionPlots().size()).append("\n");
        for (char[] row : grid) sb.append(new String(row)).append('\n');
        return sb.toString();
    }

    private static void drawPlot(char[][] grid, int minX, int minZ, int step, Plot p, char symbol) {
        Box b = p.footprint();
        char boundary = Character.toLowerCase(symbol);
        for (int z = b.minZ(); z <= b.maxZ(); z += step) {
            for (int x = b.minX(); x <= b.maxX(); x += step) {
                boolean edge = x <= b.minX() + step || x >= b.maxX() - step || z <= b.minZ() + step || z >= b.maxZ() - step;
                put(grid, minX, minZ, step, x, z, edge ? boundary : symbol);
            }
        }
        if (p.entrance() != null && p.entrance().worldOffset() != null) {
            Point3 e = p.entrance().worldOffset();
            put(grid, minX, minZ, step, e.x(), e.z(), 'e');
        }
    }

    private static void put(char[][] grid, int minX, int minZ, int step, int x, int z, char ch) {
        int col = Math.floorDiv(x - minX + step / 2, step);
        int row = Math.floorDiv(z - minZ + step / 2, step);
        if (row >= 0 && row < grid.length && col >= 0 && col < grid[row].length) grid[row][col] = ch;
    }

    private static boolean insidePolygon(List<CityBlueprint.Point2> poly, int x, int z) {
        boolean inside = false;
        for (int i = 0, j = poly.size() - 1; i < poly.size(); j = i++) {
            CityBlueprint.Point2 a = poly.get(i), b = poly.get(j);
            boolean crosses = ((a.z() > z) != (b.z() > z))
                    && (x < (double) (b.x() - a.x()) * (z - a.z()) / (b.z() - a.z()) + a.x());
            if (crosses) inside = !inside;
        }
        return inside;
    }

    // ---- definition/metadata adapters -------------------------------------------------------

    private PlotBuilding toPlotBuilding(BuildingDefinition def) {
        int w = def.structure().size().getX(), h = def.structure().size().getY(), d = def.structure().size().getZ();
        int ex = def.entranceOffset() == null ? -1 : def.entranceOffset().getX();
        int ey = def.entranceOffset() == null ? -1 : def.entranceOffset().getY();
        int ez = def.entranceOffset() == null ? -1 : def.entranceOffset().getZ();
        Map<String, Integer> mats = new LinkedHashMap<>();
        for (Map.Entry<ItemResource, Integer> e : def.materials().entrySet()) {
            mats.merge(e.getKey().itemId().toString(), e.getValue(), Integer::sum);
        }
        List<String> deps = new ArrayList<>();
        deps.add("entrance_offset=[" + ex + "," + ey + "," + ez + "]");
        deps.add("role=" + def.role());
        if (def.requiresCreate()) deps.add("requires_create=true");
        return new PlotBuilding(def.id().toString(), def.category().name(), w, h, d, ex, ey, ez,
                def.unique(), def.requiresCreate(), mats, deps, def.priority(),
                "definition=" + def.id() + " version=" + def.version() + " source=" + def.source()
                        + " entrance_offset=" + ex + "," + ey + "," + ez);
    }

    private BuildingDefinition selectBarnDefinition(BuildingRegistry registry) throws SettlementDataException {
        List<BuildingDefinition> central = registry.definitions().stream()
                .filter(BuildingDefinition::isCentralWarehouse).toList();
        if (!central.isEmpty()) {
            // Match legacy feasibility's authoritative definition ordering so an approved fixed anchor
            // uses the exact same central warehouse footprint (min resource id, deterministic).
            return central.stream().sorted(Comparator.comparing(d -> d.id().toString())).findFirst().orElseThrow();
        }
        // Fallback for minimal installations: existing settlement warehouse definition.
        return registry.definitions().stream()
                .filter(d -> !d.isPerimeter() && d.id().getPath().contains("warehouse"))
                .sorted(Comparator.comparing(d -> d.id().toString())).findFirst()
                .orElseThrow(() -> new SettlementDataException(
                        "no central barn/warehouse definition with role=central_warehouse in building registry"));
    }

    private List<PlotBuilding> selectCatalog(BuildingRegistry registry, SettlementRecord settlement,
            BuildingDefinition barn) {
        ResourceLocation culture = ResourceLocation.tryParse(settlement.cultureId());
        ResourceLocation bloc = ResourceLocation.tryParse(settlement.factionId());
        List<PlotBuilding> out = new ArrayList<>();
        for (BuildingDefinition def : registry.definitions()) {
            if (def.isPerimeter() || def.isCentralWarehouse() || def.id().equals(barn.id())) continue;
            if (def.isMine() || def.isObservationTower() || def.isOutpost()) continue;
            if (def.category() == com.newfrontiers.construction.BuildingCategory.INFRASTRUCTURE) continue;
            if (!def.isCompatible(culture, bloc)) continue;
            // Full-capacity blueprint plans future-town buildings even while the settlement starts at
            // camp; construction still enforces the settlement's actual stage via ConstructionService.
            if (!def.isAvailableAt(SettlementStage.TOWN)) continue;
            if (def.requiresCreate()) continue;
            PlotBuilding pb = toPlotBuilding(def);
            if (pb.hasValidEntranceMetadata()) out.add(pb);
            else LOGGER.warn("Settlement planner excluded {}: {}", def.id(), pb.invalidEntranceReason());
        }
        if (out.isEmpty()) {
            for (BuildingDefinition def : registry.definitions()) {
                if (def.isPerimeter() || def.isCentralWarehouse() || def.id().equals(barn.id())) continue;
                if (def.isMine() || def.isObservationTower() || def.isOutpost()) continue;
                if (def.category() == com.newfrontiers.construction.BuildingCategory.INFRASTRUCTURE) continue;
                if (def.requiresCreate()) continue;
                PlotBuilding pb = toPlotBuilding(def);
                if (pb.hasValidEntranceMetadata()) out.add(pb);
            }
        }
        return out;
    }

    private List<PlotBuilding> selectProductionCatalog(BuildingRegistry registry, SettlementRecord settlement,
            BuildingDefinition barn) {
        List<PlotBuilding> out = new ArrayList<>();
        if (!com.newfrontiers.integration.IntegrationRegistry.isLoaded(
                com.newfrontiers.integration.IntegrationRegistry.CREATE)) {
            LOGGER.warn("Settlement planner production catalog empty: Create integration unavailable");
            return out;
        }
        ResourceLocation culture = ResourceLocation.tryParse(settlement.cultureId());
        ResourceLocation bloc = ResourceLocation.tryParse(settlement.factionId());
        Map<String, ResourceLocation> acceptedAssets = new LinkedHashMap<>();
        for (BuildingDefinition def : registry.definitions()) {
            if (def.isPerimeter() || def.isCentralWarehouse() || def.id().equals(barn.id())) continue;
            if (def.category() == com.newfrontiers.construction.BuildingCategory.INFRASTRUCTURE) continue;
            if (!def.requiresCreate() || def.farmSpec() == null) continue;
            if (def.farmSpec().expectedOutputs().isEmpty() || def.farmSpec().requiredBlocks().isEmpty()) {
                LOGGER.warn("Settlement planner excluded production definition {}: decorative-only farm metadata",
                        def.id());
                continue;
            }
            if (!farmStructureMatchesMetadata(def)) {
                LOGGER.warn("Settlement planner excluded production definition {}: farm metadata does not match "
                        + "structure blocks/bounds", def.id());
                continue;
            }
            if (!def.isCompatible(culture, bloc)) continue;
            if (!def.isAvailableAt(SettlementStage.TOWN)) continue;
            String asset = productionAssetSignature(def);
            ResourceLocation previous = acceptedAssets.putIfAbsent(asset, def.id());
            if (previous != null) {
                LOGGER.warn("Settlement planner excluded duplicate production asset {}: identical physical "
                        + "structure to {}", def.id(), previous);
                continue;
            }
            PlotBuilding pb = toPlotBuilding(def);
            if (!pb.hasValidEntranceMetadata()) {
                LOGGER.warn("Settlement planner excluded production definition {}: {}", def.id(),
                        pb.invalidEntranceReason());
                continue;
            }
            out.add(pb);
        }
        out.sort(Comparator.comparing(PlotBuilding::id));
        return out;
    }

    private static boolean farmStructureMatchesMetadata(BuildingDefinition def) {
        var farm = def.farmSpec();
        var size = def.structure().size();
        java.util.Set<String> present = new HashSet<>();
        boolean outputPresent = false;
        for (var block : def.structure().blocks()) {
            String itemId = com.newfrontiers.construction.StructureBlueprint.itemIdFor(block.blockState());
            present.add(itemId);
            if (block.x() == farm.outputOffset().getX() && block.y() == farm.outputOffset().getY()
                    && block.z() == farm.outputOffset().getZ()
                    && !com.newfrontiers.construction.StructureBlueprint.isAirState(itemId)) {
                outputPresent = true;
            }
        }
        if (!outputPresent) return false;
        for (ResourceLocation required : farm.requiredBlocks()) {
            if (!present.contains(required.toString())) return false;
        }
        if (farm.outputOffset().getX() < 0 || farm.outputOffset().getY() < 0 || farm.outputOffset().getZ() < 0
                || farm.outputOffset().getX() >= size.getX() || farm.outputOffset().getY() >= size.getY()
                || farm.outputOffset().getZ() >= size.getZ()) return false;
        for (var offset : farm.kineticOffsets()) {
            if (offset.getX() < 0 || offset.getY() < 0 || offset.getZ() < 0
                    || offset.getX() >= size.getX() || offset.getY() >= size.getY()
                    || offset.getZ() >= size.getZ()) return false;
        }
        return true;
    }

    private static String productionAssetSignature(BuildingDefinition def) {
        StringBuilder signature = new StringBuilder();
        signature.append(def.structure().size().getX()).append('x')
                .append(def.structure().size().getY()).append('x')
                .append(def.structure().size().getZ());
        for (var block : def.structure().blocks()) {
            signature.append('|').append(block.x()).append(',').append(block.y()).append(',')
                    .append(block.z()).append('=').append(block.blockState());
        }
        return signature.toString();
    }

    private RoadPalette extractRoadPalette(BuildingRegistry registry) {
        BuildingDefinition source = registry.definitions().stream()
                .filter(d -> d.id().getPath().contains("road"))
                .filter(d -> d.category() == com.newfrontiers.construction.BuildingCategory.INFRASTRUCTURE)
                .sorted(Comparator.comparing(d -> d.id().toString())).findFirst().orElse(null);
        List<String> surface = new ArrayList<>();
        List<String> edge = new ArrayList<>();
        List<String> curb = new ArrayList<>();
        if (source != null) {
            Map<String, Integer> counts = new LinkedHashMap<>();
            int topY = source.structure().size().getY() - 1;
            for (var block : source.structure().blocks()) {
                if (block.y() < Math.max(0, topY - 1)) continue;
                String id = baseBlock(block.blockState());
                counts.merge(id, 1, Integer::sum);
            }
            counts.entrySet().stream().sorted((a, b) -> Integer.compare(b.getValue(), a.getValue()))
                    .forEach(e -> {
                        String id = e.getKey();
                        if (id.contains("grass") ) {
                            if (!edge.contains(id)) edge.add(id);
                        } else if (id.contains("stone_brick") || id.contains("cobble") || id.contains("andesite")) {
                            if (!curb.contains(id)) curb.add(id);
                        } else if (!id.contains("air")) {
                            if (!surface.contains(id)) surface.add(id);
                        }
                    });
        }
        if (surface.isEmpty()) surface.addAll(List.of("minecraft:gravel", "minecraft:dirt_path", "minecraft:coarse_dirt"));
        if (edge.isEmpty()) edge.addAll(List.of("minecraft:grass_block", "minecraft:dirt"));
        if (curb.isEmpty()) curb.add("minecraft:stone_bricks");
        String name = source == null ? "fallback-terrain-road-palette" : source.id() + "-palette";
        return new RoadPalette(name, source == null ? "" : source.id().toString(), surface, edge, curb,
                curb.get(0), "minecraft:oak_fence", "minecraft:stone_bricks", "minecraft:cobblestone");
    }

    private WallPalette extractWallPalette(BuildingRegistry registry) {
        List<BuildingDefinition> perimeters = registry.definitions().stream()
                .filter(BuildingDefinition::isPerimeter).toList();
        BuildingDefinition source = perimeters.stream()
                .filter(d -> d.role().contains("earthwork") || d.id().getPath().contains("earthwork"))
                .filter(d -> d.role().contains("straight") || d.id().getPath().contains("straight"))
                .sorted(Comparator.comparing(d -> d.id().toString())).findFirst()
                .orElse(perimeters.stream().sorted(Comparator.comparing(d -> d.id().toString())).findFirst().orElse(null));
        Map<String, Integer> counts = new LinkedHashMap<>();
        if (source != null) {
            for (var block : source.structure().blocks()) {
                String id = baseBlock(block.blockState());
                if (id.contains("air")) continue;
                counts.merge(id, 1, Integer::sum);
            }
        }
        List<String> wall = new ArrayList<>();
        List<String> foundation = new ArrayList<>();
        List<String> cap = new ArrayList<>();
        List<String> decorative = new ArrayList<>();
        counts.entrySet().stream().sorted((a, b) -> Integer.compare(b.getValue(), a.getValue())).forEach(e -> {
            String id = e.getKey();
            if (id.contains("grass_block") || id.contains("dirt_path")) return;
            if (id.contains("fence") || id.contains("log") || id.contains("wood")) {
                decorative.add(id);
                return;
            }
            if (id.contains("mud") || id.contains("brick") || id.contains("stone") || id.contains("cobble")
                    || id.contains("deepslate") || id.contains("andesite") || id.contains("tuff")
                    || id.contains("polished") || id.contains("chiseled")) {
                if (!wall.contains(id)) wall.add(id);
                if (!foundation.contains(id)) foundation.add(id);
                if (id.contains("chiseled") || id.contains("polished") || id.contains("brick")) {
                    if (!cap.contains(id)) cap.add(id);
                }
            } else if (id.contains("packed_mud")) {
                if (!wall.contains(id)) wall.add(id);
            } else {
                if (!foundation.contains(id)) foundation.add(id);
            }
        });
        if (wall.isEmpty()) {
            // These material ids are expected from loaded perimeter definitions; fallback keeps
            // the default earthwork family coherent instead of emitting fence-only gaps.
            for (String id : counts.keySet()) {
                if (!id.contains("fence") && !id.contains("log") && !id.contains("grass")
                        && !id.contains("air")) { wall.add(id); break; }
            }
        }
        if (wall.isEmpty()) wall.addAll(List.of("minecraft:packed_mud", "minecraft:stone_bricks"));
        if (foundation.isEmpty()) foundation.addAll(List.of("minecraft:coarse_dirt", "minecraft:cobblestone"));
        if (cap.isEmpty()) cap.add(wall.get(0));
        // De-duplicate and keep at least one solid body/cap block for coherent continuous walls.
        List<String> finalWall = new ArrayList<>(new LinkedHashSet<>(wall));
        List<String> finalFoundation = new ArrayList<>(new LinkedHashSet<>(foundation));
        List<String> finalCap = new ArrayList<>(new LinkedHashSet<>(cap));
        Map<String, String> legacyDefs = new LinkedHashMap<>();
        legacyDefs.put("gate", findPerimeterDefinition(perimeters, "pedestrian_gate"));
        legacyDefs.put("passage", findPerimeterDefinition(perimeters, "pedestrian_gate"));
        legacyDefs.put("railway", findPerimeterDefinition(perimeters, "railway_passage"));
        legacyDefs.put("tower", findPerimeterDefinition(perimeters, "tower"));
        legacyDefs.put("straight", findPerimeterDefinition(perimeters, "straight"));
        legacyDefs.put("corner", findPerimeterDefinition(perimeters, "corner"));
        String family = source == null ? "earthwork_rampart" : (source.role().contains("industrial") || source.perimeterLayout().contains("industrial")
                ? "industrial_stone_wall" : "earthwork_rampart");
        String gateBlock = decorative.isEmpty() ? finalWall.get(0) : decorative.get(0);
        return new WallPalette(source == null ? "fallback-earthwork-rampart-palette" : source.id() + "-palette",
                family, source == null ? "" : source.id().toString(), finalWall, finalFoundation, finalCap, gateBlock, legacyDefs);
    }

    private static String findPerimeterDefinition(List<BuildingDefinition> defs, String token) {
        return defs.stream().filter(d -> d.role().contains(token) || d.id().getPath().contains(token))
                .sorted(Comparator.comparing(d -> d.id().toString())).map(d -> d.id().toString())
                .findFirst().orElse("");
    }

    private static String baseBlock(String state) {
        if (state == null) return "";
        int bracket = state.indexOf('[');
        return (bracket >= 0 ? state.substring(0, bracket) : state).trim();
    }

    private CityBlueprint.Point3 resolveFixedAnchor(SettlementRecord settlement, ServerLevel level,
            CityBlueprint previous) {
        if (previous != null && previous.anchor() != null) {
            int x = previous.anchor().x(), y = previous.anchor().y(), z = previous.anchor().z();
            if (x != Integer.MIN_VALUE) return previous.anchor();
        }
        var tp = data.territoryPlan(settlement.id()).orElse(null);
        if (tp != null && tp.approvedWarehouseOrigin() != null) {
            BlockPos o = tp.approvedWarehouseOrigin();
            return new Point3(o.getX(), o.getY(), o.getZ());
        }
        BlockPos c = settlement.center();
        int y = blockReady(level, c)
                ? level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, c.getX(), c.getZ())
                : c.getY();
        return new Point3(c.getX(), y, c.getZ());
    }

    private Set<Long> protectedColumns(SettlementRecord settlement) {
        Set<Long> out = new HashSet<>();
        BuildingRegistry registry = BuildingRegistry.current();
        for (BuildingInstance b : data.buildings()) {
            if (!b.dimension().equals(settlement.dimension())) continue;
            var def = registry.get(b.buildingId()).orElse(null);
            if (def == null || def.isCentralWarehouse()
                    || def.category() == com.newfrontiers.construction.BuildingCategory.INFRASTRUCTURE) continue;
            int w = def.structure().size().getX(), d = def.structure().size().getZ();
            markRect(out, b.origin().getX() - 2, b.origin().getZ() - 2,
                    b.origin().getX() + w + 2, b.origin().getZ() + d + 2);
        }
        for (ConstructionProject p : data.projects()) {
            if (p.status().isTerminal() || !p.dimension().equals(settlement.dimension())) continue;
            if (p.buildingId().getPath().equals("terrain_works")) continue;
            var def = registry.get(p.buildingId()).orElse(null);
            if (def == null || def.isCentralWarehouse()
                    || def.category() == com.newfrontiers.construction.BuildingCategory.INFRASTRUCTURE) continue;
            int w = com.newfrontiers.construction.BlueprintRotation.rotatedWidth(
                    def.structure().size().getX(), def.structure().size().getZ(), p.rotation());
            int d = com.newfrontiers.construction.BlueprintRotation.rotatedDepth(
                    def.structure().size().getX(), def.structure().size().getZ(), p.rotation());
            markRect(out, p.origin().getX() - 2, p.origin().getZ() - 2,
                    p.origin().getX() + w + 2, p.origin().getZ() + d + 2);
        }
        return out;
    }

    private static boolean chunkReady(ServerLevel level, int blockX, int blockZ) {
        return level != null && level.getChunkSource().getChunkNow(blockX >> 4, blockZ >> 4) != null;
    }

    private static boolean blockReady(ServerLevel level, BlockPos pos) {
        return pos != null && chunkReady(level, pos.getX(), pos.getZ());
    }

    private static void markRect(Set<Long> set, int x0, int z0, int x1, int z1) {
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) set.add(columnKey(x, z));
    }

    private static long columnKey(int x, int z) {
        return (((long) x) << 32) ^ (z & 0xffffffffL);
    }

    private SettlementRecord requireSettlement(UUID id) throws SettlementDataException {
        return data.get(id).orElseThrow(() -> new SettlementDataException("unknown settlement: " + id));
    }

    private ServerLevel requireLevel(SettlementRecord settlement) throws SettlementDataException {
        ServerLevel level = server.getLevel(settlement.dimension());
        if (level == null) throw new SettlementDataException("dimension not loaded: " + settlement.dimension().location());
        return level;
    }

    private void saveArchive(UUID settlementId, CityBlueprintArchive archive) throws SettlementDataException {
        data.putSettlementBlueprintArchive(settlementId, archive.toJsonString());
    }

    private static UUID parseUuidOrNull(String value) {
        try { return UUID.fromString(value); } catch (Exception e) { return null; }
    }

    public record Surface(int groundY, int waterDepth, String topBlock, boolean loaded, int obstructionHeight) {
        public Surface(int groundY, int waterDepth, String topBlock, boolean loaded) {
            this(groundY, waterDepth, topBlock, loaded, 0);
        }
    }

    /** Actual loaded-server block/terrain sampler with bounded height cache. Unloaded chunks never guessed. */
    public static final class ServerTerrainSampler implements TerrainAnalyzer.Sampler {
        private static final int CACHE_LIMIT = 180_000;
        private final ServerLevel level;
        private final int fallbackY;
        private final Set<Long> protectedColumns;
        private final PlannerConfig config;
        private final Map<Long, Surface> surfaces = new LinkedHashMap<>(4096, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Long, Surface> eldest) {
                return size() > CACHE_LIMIT;
            }
        };

        public ServerTerrainSampler(ServerLevel level, int fallbackY, Set<Long> protectedColumns, PlannerConfig config) {
            this.level = level;
            this.fallbackY = fallbackY;
            this.protectedColumns = protectedColumns == null ? Set.of() : protectedColumns;
            this.config = config == null ? new PlannerConfig() : config;
        }

        private Surface surface(int x, int z) {
            long k = columnKey(x, z);
            Surface cached = surfaces.get(k);
            if (cached != null) return cached;
            Surface s = probe(x, z);
            surfaces.put(k, s);
            return s;
        }

        private Surface probe(int x, int z) {
            BlockPos probe = new BlockPos(x, Math.max(level.getMinBuildHeight(), Math.min(fallbackY, level.getMaxBuildHeight() - 1)), z);
            if (!chunkReady(level, x, z)) return new Surface(0, 0, "", false, 0);
            int minY = level.getMinBuildHeight();
            int maxY = level.getMaxBuildHeight() - 1;
            int top = Math.max(minY, Math.min(maxY,
                    level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) - 1));
            int y = top;
            BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
            while (y >= minY) {
                pos.set(x, y, z);
                BlockState state = level.getBlockState(pos);
                if (!state.isAir()) {
                    String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
                    boolean fluid = !state.getFluidState().isEmpty();
                    if (fluid) {
                        int depth = 0;
                        int fy = y;
                        while (fy >= minY) {
                            pos.set(x, fy, z);
                            BlockState fs = level.getBlockState(pos);
                            if (fs.getFluidState().isEmpty()) break;
                            depth++;
                            fy--;
                        }
                        return new Surface(fy, depth, id, true, 0);
                    }
                    if (isVegetation(id)) {
                        int vegetationTop = y;
                        // find supporting solid ground under plant/wood canopy
                        int gy = y - 1;
                        while (gy >= minY) {
                            pos.set(x, gy, z);
                            BlockState gs = level.getBlockState(pos);
                            if (!gs.isAir() && gs.getFluidState().isEmpty()) {
                                String gid = BuiltInRegistries.BLOCK.getKey(gs.getBlock()).toString();
                                if (!isVegetation(gid)) return new Surface(gy, 0, id, true, Math.max(0, vegetationTop - gy));
                            }
                            gy--;
                        }
                        return new Surface(y, 0, id, true, Math.max(0, vegetationTop - y));
                    }
                    return new Surface(y, 0, id, true, 0);
                }
                y--;
                if (top - y > 48) break;
            }
            return new Surface(minY, 0, "minecraft:air", true, 0);
        }

        private static boolean isVegetation(String id) {
            return id.contains("leaves") || id.contains("_log") || id.contains("_wood")
                    || id.contains("short_grass") || id.contains("tall_grass") || id.contains("fern")
                    || id.contains("bush") || id.contains("flower") || id.contains("vine")
                    || id.contains("sapling") || id.contains("wheat") || id.contains("crop")
                    || id.contains("sugar_cane");
        }

        @Override
        public TerrainAnalyzer.RawSample sample(int x, int z) {
            Surface s = surface(x, z);
            if (!s.loaded()) return TerrainAnalyzer.RawSample.unloaded(x, z);
            int slope = 0;
            int[] dx = {1, -1, 0, 0}, dz = {0, 0, 1, -1};
            for (int i = 0; i < 4; i++) {
                Surface n = surface(x + dx[i], z + dz[i]);
                if (n.loaded()) slope = Math.max(slope, Math.abs(n.groundY() - s.groundY()) * 100);
            }
            boolean protectedArea = protectedColumns.contains(columnKey(x, z));
            boolean unsafe = s.groundY() < level.getMinBuildHeight() + 2;
            String top = s.topBlock();
            boolean deepObstacle = top.contains("bedrock") || top.contains("barrier") || top.contains("command_block");
            return new TerrainAnalyzer.RawSample(x, z, true, s.groundY(), s.waterDepth(), top,
                    slope, protectedArea, unsafe, deepObstacle, s.obstructionHeight());
        }
    }
}

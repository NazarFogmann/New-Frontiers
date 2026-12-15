package com.newfrontiers.planning;

import com.newfrontiers.construction.AdaptationOperation;
import com.newfrontiers.construction.BuildingDefinition;
import com.newfrontiers.construction.BuildingInstance;
import com.newfrontiers.construction.BuildingRegistry;
import com.newfrontiers.construction.ConstructionProject;
import com.newfrontiers.construction.ConstructionService;
import com.newfrontiers.construction.ProjectStatus;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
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
    private static CityPlanService current;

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

    public GenerateResult generate(UUID settlementId, PlannerConfig requestedConfig, String worldMetadata)
            throws SettlementDataException {
        SettlementRecord settlement = requireSettlement(settlementId);
        ServerLevel level = requireLevel(settlement);
        BuildingRegistry registry = BuildingRegistry.current();
        if (registry.definitions().isEmpty()) {
            throw new SettlementDataException("building registry is empty; no blueprint can be generated");
        }
        PlannerConfig config = requestedConfig == null ? new PlannerConfig() : requestedConfig.copy();
        config.validate();
        CityBlueprintArchive archive = archive(settlementId);
        CityBlueprint previous = archive.currentBlueprint();
        Point3 anchor = resolveFixedAnchor(settlement, level, previous);
        BuildingDefinition barnDef = selectBarnDefinition(registry);
        PlotBuilding barn = toPlotBuilding(barnDef);
        if (!barn.hasValidEntranceMetadata()) {
            throw new SettlementDataException("central barn definition lacks valid entrance metadata: "
                    + barn.invalidEntranceReason());
        }
        List<PlotBuilding> catalog = selectCatalog(registry, settlement, barnDef);
        RoadPalette roadPalette = extractRoadPalette(registry);
        WallPalette wallPalette = extractWallPalette(registry);
        if (worldMetadata == null || worldMetadata.isBlank()) {
            worldMetadata = "dimension=" + settlement.dimension().location() + "; settlement=" + settlement.name()
                    + "; culture=" + settlement.cultureId() + "; bloc=" + settlement.factionId()
                    + "; stage=" + settlement.stage().id() + "; anchorFixed=" + anchor.x() + "," + anchor.y() + "," + anchor.z();
        }
        Set<Long> protectedColumns = protectedColumns(settlement);
        TerrainAnalyzer analyzer = new TerrainAnalyzer(
                new ServerTerrainSampler(level, anchor.y() - 1, protectedColumns, config), config.maxCacheCells);
        UUID bpId = previous == null ? UUID.randomUUID() : previous.blueprintId();
        CityPlanner.Request request = new CityPlanner.Request(settlementId, settlement.dimension().location().toString(),
                anchor, barn, catalog, roadPalette, wallPalette, config, worldMetadata, bpId,
                System.currentTimeMillis(), archive.currentRevision() + 1);
        CityPlanner.Outcome outcome = CityPlanner.plan(analyzer, request);
        CityBlueprint blueprint = outcome.blueprint();
        String summary = "seed=" + config.seed + " config=" + config.fingerprint().substring(0, 12)
                + " feasible=" + outcome.feasible() + " plots="
                + (blueprint.plots() == null ? 0 : blueprint.plots().size()) + "+"
                + (blueprint.productionPlots() == null ? 0 : blueprint.productionPlots().size())
                + " anchor=" + anchor.x() + "," + anchor.y() + "," + anchor.z();
        CityBlueprintArchive next = archive.addRevision(blueprint, summary);
        saveArchive(settlementId, next);
        return new GenerateResult(next, next.currentBlueprint(), outcome.feasible(),
                (outcome.feasible() ? "blueprint generated" : "blueprint infeasible: " + blueprint.infeasibilityReason())
                        + "; revision=" + next.currentRevision() + " persistent=" + true + "; no world blocks mutated");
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
        if (archive.preparationComplete()) return archive;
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
        switch (project.status()) {
            case COMPLETED -> {
                stage = CityBlueprintArchive.Stage.PREPARED;
                complete = true;
                applied = true;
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
        if (stage != archive.stage() || complete != archive.preparationComplete()
                || applied != archive.preparationAppliedOnce()
                || !error.equals(archive.lastError())) {
            CityBlueprintArchive next = archive.reconciled(stage, complete, applied, error, null);
            saveArchive(settlementId, next);
            ctx.changed = true;
            return next;
        }
        return archive;
    }

    public static final class Ctx {
        public boolean changed;
    }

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
            if (!existing.status().isTerminal() || existing.status() == ProjectStatus.COMPLETED) {
                return new PrepareResult(archive, existing.id().toString(), archive.stage().name(), true,
                        "preparation already durable/active; idempotent no-op status=" + existing.status());
            }
        }
        // Crash reconciler: attach to an existing marked terrain_works project before creating another.
        String marker = "cityplan:" + settlementId + ":rev" + bp.revision();
        for (ConstructionProject project : data.projectsForSettlement(settlementId)) {
            if (project.buildingId().getPath().equals("terrain_works")
                    && project.message() != null
                    && (project.message().contains(marker)
                    || (project.message().contains("cityplan:" + settlementId + ":")
                        && project.adaptationOperations().size() == bp.sitework().operations().size()))
                    && (!project.status().isTerminal() || project.status() == ProjectStatus.COMPLETED)) {
                CityBlueprintArchive next = archive.reconciled(
                        project.status() == ProjectStatus.COMPLETED ? CityBlueprintArchive.Stage.PREPARED
                                : CityBlueprintArchive.Stage.PREPARING,
                        project.status() == ProjectStatus.COMPLETED, project.status() == ProjectStatus.COMPLETED,
                        "", null);
                saveArchive(settlementId, next);
                return new PrepareResult(next, project.id().toString(), next.stage().name(), true,
                        "re-attached existing marked preparation project; idempotent reconciliation");
            }
        }
        List<AdaptationOperation> ops = new ArrayList<>();
        for (SiteOp op : bp.sitework().operations()) {
            ops.add(new AdaptationOperation(op.x(), op.y(), op.z(), op.state()));
        }
        ConstructionService.SiteworkJobResult result = construction.planCityBlueprintSiteworkJob(
                settlementId, marker, ops);
        CityBlueprintArchive next = archive.withLifecycle(CityBlueprintArchive.Stage.PREPARATION_PLANNED,
                result.projectId().toString(), false, false, "", null);
        saveArchive(settlementId, next);
        return new PrepareResult(next, result.projectId().toString(), next.stage().name(), false,
                "full reserved footprint preparation planned once ops=" + result.operationCount()
                        + " materials=" + result.requiredMaterials().values().stream().mapToInt(Integer::intValue).sum()
                        + "; no automatic building population");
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
        if (plot.kind().equals("PRODUCTION")) {
            throw new SettlementDataException("Create production plot " + plotId
                    + " is reserved configurable capacity, not a functioning factory layout to build");
        }
        BuildingDefinition def = BuildingRegistry.current().get(ResourceLocation.tryParse(plot.buildingId()))
                .orElseThrow(() -> new SettlementDataException("plot building definition unavailable: " + plot.buildingId()));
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
            if (def.category() == com.newfrontiers.construction.BuildingCategory.INFRASTRUCTURE) continue;
            if (!def.isCompatible(culture, bloc)) continue;
            // Keep definitions constructible at or beyond the settlement stage; do not require Create
            // in main catalog because Create production plots are reserved separately.
            if (!def.isAvailableAt(settlement.stage())) continue;
            if (def.requiresCreate()) continue;
            PlotBuilding pb = toPlotBuilding(def);
            if (pb.hasValidEntranceMetadata()) out.add(pb);
            else LOGGER.warn("Settlement planner excluded {}: {}", def.id(), pb.invalidEntranceReason());
        }
        if (out.isEmpty()) {
            for (BuildingDefinition def : registry.definitions()) {
                if (def.isPerimeter() || def.isCentralWarehouse() || def.id().equals(barn.id())) continue;
                if (def.category() == com.newfrontiers.construction.BuildingCategory.INFRASTRUCTURE) continue;
                if (def.requiresCreate()) continue;
                PlotBuilding pb = toPlotBuilding(def);
                if (pb.hasValidEntranceMetadata()) out.add(pb);
            }
        }
        return out;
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
        counts.entrySet().stream().sorted((a, b) -> Integer.compare(b.getValue(), a.getValue())).forEach(e -> {
            String id = e.getKey();
            if (id.contains("grass_block") || id.contains("dirt_path")) {
                // natural blend/ground, not wall palette body
            } else if (id.contains("fence") || id.contains("log") || id.contains("mud") || id.contains("gravel")
                    || id.contains("dirt") || id.contains("coarse")) {
                if (!foundation.contains(id)) foundation.add(id);
                if (!wall.contains(id) && (id.contains("fence") || id.contains("log") || id.contains("mud"))) wall.add(id);
            } else if (id.contains("chiseled") || id.contains("polished") || id.contains("brick")) {
                if (!cap.contains(id)) cap.add(id);
                if (!wall.contains(id)) wall.add(id);
            } else {
                if (!wall.contains(id)) wall.add(id);
                if (!foundation.contains(id)) foundation.add(id);
            }
        });
        if (wall.isEmpty()) wall.addAll(List.of("minecraft:stone_bricks", "minecraft:cobblestone"));
        if (foundation.isEmpty()) foundation.addAll(List.of("minecraft:cobblestone", "minecraft:coarse_dirt"));
        if (cap.isEmpty()) cap.add(wall.get(0));
        Map<String, String> legacyDefs = new LinkedHashMap<>();
        legacyDefs.put("gate", findPerimeterDefinition(perimeters, "pedestrian_gate"));
        legacyDefs.put("passage", findPerimeterDefinition(perimeters, "pedestrian_gate"));
        legacyDefs.put("railway", findPerimeterDefinition(perimeters, "railway_passage"));
        legacyDefs.put("tower", findPerimeterDefinition(perimeters, "tower"));
        legacyDefs.put("straight", findPerimeterDefinition(perimeters, "straight"));
        legacyDefs.put("corner", findPerimeterDefinition(perimeters, "corner"));
        String family = source == null ? "earthwork_rampart" : (source.role().contains("industrial") || source.perimeterLayout().contains("industrial")
                ? "industrial_stone_wall" : "earthwork_rampart");
        String gateBlock = wall.size() > 0 ? wall.get(0) : "minecraft:stone_bricks";
        return new WallPalette(source == null ? "fallback-earthwork-rampart-palette" : source.id() + "-palette",
                family, source == null ? "" : source.id().toString(), wall, foundation, cap, gateBlock, legacyDefs);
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
        int y = level.isLoaded(c)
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

    public record Surface(int groundY, int waterDepth, String topBlock, boolean loaded) {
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
            if (!level.isLoaded(probe)) return new Surface(0, 0, "", false);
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
                        return new Surface(fy, depth, id, true);
                    }
                    if (isVegetation(id)) {
                        // find supporting solid ground under plant/wood canopy
                        int gy = y - 1;
                        while (gy >= minY) {
                            pos.set(x, gy, z);
                            BlockState gs = level.getBlockState(pos);
                            if (!gs.isAir() && gs.getFluidState().isEmpty()) {
                                String gid = BuiltInRegistries.BLOCK.getKey(gs.getBlock()).toString();
                                if (!isVegetation(gid)) return new Surface(gy, 0, id, true);
                            }
                            gy--;
                        }
                        return new Surface(y, 0, id, true);
                    }
                    return new Surface(y, 0, id, true);
                }
                y--;
                if (top - y > 48) break;
            }
            return new Surface(minY, 0, "minecraft:air", true);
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
                    slope, protectedArea, unsafe, deepObstacle);
        }
    }
}

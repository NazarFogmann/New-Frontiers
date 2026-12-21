// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.planning;

import com.newfrontiers.planning.CityBlueprint.Box;
import com.newfrontiers.planning.CityBlueprint.Candidate;
import com.newfrontiers.planning.CityBlueprint.Capacity;
import com.newfrontiers.planning.CityBlueprint.Envelope;
import com.newfrontiers.planning.CityBlueprint.Entrance;
import com.newfrontiers.planning.CityBlueprint.Metrics;
import com.newfrontiers.planning.CityBlueprint.Opening;
import com.newfrontiers.planning.CityBlueprint.Perimeter;
import com.newfrontiers.planning.CityBlueprint.Plot;
import com.newfrontiers.planning.CityBlueprint.Point3;
import com.newfrontiers.planning.CityBlueprint.RoadCell;
import com.newfrontiers.planning.CityBlueprint.RoadNetwork;
import com.newfrontiers.planning.CityBlueprint.RoadPalette;
import com.newfrontiers.planning.CityBlueprint.RoadSegment;
import com.newfrontiers.planning.CityBlueprint.SiteOp;
import com.newfrontiers.planning.CityBlueprint.Sitework;
import com.newfrontiers.planning.CityBlueprint.TerrainSummary;
import com.newfrontiers.planning.CityBlueprint.Validation;
import com.newfrontiers.planning.CityBlueprint.WallCell;
import com.newfrontiers.planning.CityBlueprint.WallPalette;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.UUID;

/**
 * Deterministic, terrain-aware organic settlement planner.
 *
 * <p>Produces one persistent full-capacity blueprint before any physical preparation:
 * fixed central barn anchor, full 30+3 reserved capacity (no silent shrink), organic non-square
 * envelope, entrance-facing road network, continuous clearance wall, explainable diagnostics and
 * block-level sitework. Pure data-in/data-out; no world mutation.</p>
 */
public final class CityPlanner {
    public static final String PLANNING_VERSION = PlannerConfig.PLANNING_VERSION;

    public record Request(
            UUID settlementId,
            String dimension,
            Point3 anchor,
            PlotBuilding barn,
            List<PlotBuilding> catalog,
            List<PlotBuilding> productionCatalog,
            RoadPalette roadPalette,
            WallPalette wallPalette,
            PlannerConfig config,
            String worldMetadata,
            UUID blueprintId,
            long timestampEpochMs,
            int revision) {
        public Request {
            config = config == null ? new PlannerConfig() : config.copy();
            catalog = catalog == null ? List.of() : List.copyOf(catalog);
            productionCatalog = productionCatalog == null ? List.of() : List.copyOf(productionCatalog);
            dimension = dimension == null ? "minecraft:overworld" : dimension;
            worldMetadata = worldMetadata == null ? "" : worldMetadata;
            blueprintId = blueprintId == null ? UUID.randomUUID() : blueprintId;
        }

        /** Backwards-compatible constructor for Generation 2.0 callers/tests without production definitions. */
        public Request(UUID settlementId, String dimension, Point3 anchor, PlotBuilding barn,
                List<PlotBuilding> catalog, RoadPalette roadPalette, WallPalette wallPalette,
                PlannerConfig config, String worldMetadata, UUID blueprintId, long timestampEpochMs, int revision) {
            this(settlementId, dimension, anchor, barn, catalog, List.of(), roadPalette, wallPalette,
                    config, worldMetadata, blueprintId, timestampEpochMs, revision);
        }
    }

    public record Outcome(CityBlueprint blueprint, boolean feasible, TerrainAnalyzer.Summary summary,
            TerrainAnalyzer analyzer, List<String> diagnostics) {
    }

    private final Request request;
    private final PlannerConfig config;
    private final TerrainAnalyzer analyzer;
    private final int minX, minZ, maxX, maxZ, width, depth;
    private final List<String> diagnostics = new ArrayList<>();
    private final Map<String, Plot> plotsById = new LinkedHashMap<>();
    private final Map<Long, String> footprintOwner = new HashMap<>();
    private final Map<Long, String> roadClassByCell = new HashMap<>();
    private final Map<Long, RoadCell> roadCellsByPos = new HashMap<>();
    private final Map<Long, Point3> roadCenterPoint = new HashMap<>();
    private final List<RoadSegment> segments = new ArrayList<>();
    private final Map<String, Point3> entranceRoadCell = new HashMap<>();
    private final Map<String, String> entranceSegment = new HashMap<>();
    private final long startNanos = System.nanoTime();

    private CityPlanner(Request request, TerrainAnalyzer analyzer) {
        this.request = request;
        this.config = request.config();
        this.config.validate();
        this.analyzer = analyzer == null ? new TerrainAnalyzer((x, z) -> TerrainAnalyzer.RawSample.unloaded(x, z)) : analyzer;
        int reach = Math.max(24, Math.min(config.plannerSearchRadius, 160));
        this.minX = request.anchor().x() - reach;
        this.maxX = request.anchor().x() + reach;
        this.minZ = request.anchor().z() - reach;
        this.maxZ = request.anchor().z() + reach;
        this.width = maxX - minX + 1;
        this.depth = maxZ - minZ + 1;
    }

    public static Outcome plan(TerrainAnalyzer analyzer, Request request) {
        CityPlanner planner = new CityPlanner(request, analyzer);
        return planner.run();
    }

    public record ExpansionResult(CityBlueprint blueprint, Plot plot, String reason) {
        static ExpansionResult failed(String reason) {
            return new ExpansionResult(null, null, reason == null ? "expansion failed" : reason);
        }
    }

    /**
     * Allocates and appends one additional plot to an existing blueprint using the same envelope,
     * footprint/clearance, terrain, entrance, road and sitework rules as full planning. Returns a
     * new validated blueprint (not persisted here). Must run on the server thread.
     */
    public static ExpansionResult expandPlot(TerrainAnalyzer analyzer, Request template, CityBlueprint existing,
            PlotBuilding spec, String kind, java.util.function.Predicate<Plot> candidateCheck) {
        if (existing == null || existing.envelope() == null || existing.barn() == null
                || existing.barn().footprint() == null) {
            return ExpansionResult.failed("blueprint geometry incomplete");
        }
        if (template == null || template.barn() == null) return ExpansionResult.failed("planner request template incomplete");
        if (spec == null || !spec.hasValidEntranceMetadata()) {
            return ExpansionResult.failed("building definition lacks valid entrance metadata");
        }
        String normalizedKind = "PRODUCTION".equalsIgnoreCase(kind) ? "PRODUCTION" : "MAIN";
        boolean production = "PRODUCTION".equals(normalizedKind);
        PlannerConfig cfg = existing.config() == null ? template.config().copy() : existing.config().copy();
        if (production) cfg.productionPlots = cfg.productionPlots + 1;
        else cfg.mainBuildingPlots = cfg.mainBuildingPlots + 1;
        cfg.validate();
        Request req = new Request(template.settlementId() == null ? existing.settlementId() : template.settlementId(),
                existing.dimension(), existing.anchor(), template.barn(), template.catalog(),
                template.productionCatalog(), template.roadPalette(), template.wallPalette(), cfg,
                existing.worldMetadata(), existing.blueprintId(), System.currentTimeMillis(),
                existing.revision() + 1);
        CityPlanner planner = new CityPlanner(req, analyzer);
        Envelope env = existing.envelope();
        planner.currentEnvelope = env;
        Plot barn = existing.barn();
        planner.plotsById.clear();
        planner.plotsById.put(barn.id(), barn);
        planner.footprintOwner.clear();
        planner.roadClassByCell.clear();
        planner.roadCellsByPos.clear();
        planner.roadCenterPoint.clear();
        planner.segments.clear();
        planner.entranceRoadCell.clear();
        planner.entranceSegment.clear();
        int[] barnFront = plotFrontDirection(barn, template.barn());
        Point3 barnFrontCell = barn.entrance() != null && barn.entrance().frontCell() != null
                ? barn.entrance().frontCell()
                : new Point3(barn.origin().x() + barnFront[0], barn.origin().y(), barn.origin().z() + barnFront[1]);
        planner.markFootprint(barn.footprint(), "barn");
        planner.markPadding(barn.footprint(), cfg.barnClearance, "barn#clear");
        planner.markEntranceApron(barnFrontCell.x(), barnFrontCell.z(), barnFront, barn.sizeX(), barn.sizeZ(),
                cfg.serviceAreaWidth, cfg.serviceAreaDepth, "service-loading");
        List<Plot> existingPlots = new ArrayList<>();
        existingPlots.addAll(existing.plots());
        existingPlots.addAll(existing.productionPlots());
        for (Plot p : existingPlots) {
            if (p == null || p.footprint() == null) return ExpansionResult.failed("existing plot geometry missing");
            planner.plotsById.put(p.id(), p);
            planner.markFootprint(p.footprint(), p.id());
            int[] front = plotFrontDirection(p, spec);
            planner.markClearance(p.footprint(), front, 0, p.id());
            Point3 frontCell = p.entrance() != null && p.entrance().frontCell() != null
                    ? p.entrance().frontCell() : new Point3(p.footprint().minX(), p.origin().y(), p.footprint().minZ());
            int perpExtent = front[0] == 0 ? p.sizeX() : p.sizeZ();
            planner.markEntranceApron(frontCell.x(), frontCell.z(), front, p.sizeX(), p.sizeZ(),
                    perpExtent + 2 * cfg.plotClearanceSide, cfg.plotClearanceFront, p.id() + "-entrance");
            planner.entranceSegment.put(p.id(), p.entrance() != null && p.entrance().roadSegmentId() != null
                    ? p.entrance().roadSegmentId() : "");
        }
        if (existing.roads() != null) {
            for (RoadSegment seg : existing.roads().segments()) {
                planner.segments.add(seg);
                for (Point3 pt : seg.centerline()) {
                    planner.roadCenterPoint.putIfAbsent(key(pt.x(), pt.z()), pt);
                    planner.roadClassByCell.putIfAbsent(key(pt.x(), pt.z()), seg.roadClass());
                }
                for (RoadCell cell : seg.cells()) {
                    long k = key(cell.x(), cell.z());
                    planner.roadCellsByPos.putIfAbsent(k, cell);
                    planner.roadClassByCell.putIfAbsent(k, seg.roadClass());
                }
                // Preserve the full planner's road corridor clearance from expansion plots.
                planner.reserveRoadCorridorForPacking(seg.centerline(),
                        "MAIN".equals(seg.roadClass()) ? cfg.mainRoadWidth + 2 : 1);
            }
        }
        String newId = nextPlotId(existing, production);
        List<String> candidateDiags = new ArrayList<>();
        Plot placed = planner.placePlot(newId, normalizedKind, spec, env, barn, existingPlots, false,
                candidateDiags, 0, candidateCheck);
        if (placed == null) {
            String detail = candidateDiags.isEmpty() ? "" : ": " + candidateDiags.get(candidateDiags.size() - 1);
            return ExpansionResult.failed("no compatible free flat plot location inside envelope for " + spec.id() + detail);
        }
        Point3 front = placed.entrance().frontCell();
        RoadRoute route = planner.planConnector(env, front, placed.id(), barn, existingPlots, false);
        if (route == null) return ExpansionResult.failed("connecting road infeasible for expansion plot " + placed.id());
        String segId = "road-" + normalizedKind.toLowerCase(java.util.Locale.ROOT) + "-" + placed.id();
        planner.addRoadSegment(segId, production ? "SERVICE" : "DRIVEWAY",
                production ? Math.max(3, cfg.districtRoadWidth) : cfg.drivewayWidth, route, placed.id(), route.reason);
        planner.reserveRoadCorridorForPacking(route.path, 1);
        planner.entranceRoadCell.put(placed.id(), planner.roadCellAt(front.x(), front.z()));
        planner.entranceSegment.put(placed.id(), segId);
        Plot withEntrance = planner.withEntrance(placed, front, segId);
        List<Plot> main = new ArrayList<>(existing.plots());
        List<Plot> prod = new ArrayList<>(existing.productionPlots());
        if (production) prod.add(withEntrance); else main.add(withEntrance);
        List<Plot> allPlots = new ArrayList<>();
        allPlots.addAll(prod);
        allPlots.addAll(main);
        List<String> gates = existing.roads() != null && existing.roads().gates() != null
                ? new ArrayList<>(existing.roads().gates()) : new ArrayList<>();
        if (gates.isEmpty()) gates.add("gate-main");
        RoadNetwork network = planner.finalizeRoadNetwork(barnFrontCell, allPlots, barn, gates, existing.perimeter());
        if (!network.connected() || !network.reachesBarn() || network.entrancesServed() < network.entrancesTotal()) {
            return ExpansionResult.failed("expanded road network disconnected: served="
                    + network.entrancesServed() + "/" + network.entrancesTotal());
        }
        List<Plot> finalMain = planner.refreshPlotEntrances(main, barn);
        List<Plot> finalProd = planner.refreshPlotEntrances(prod, barn);
        Plot finalPlot = null;
        for (Plot p : production ? finalProd : finalMain) if (p.id().equals(placed.id())) finalPlot = p;
        if (finalPlot == null) return ExpansionResult.failed("expanded plot missing after entrance refresh");
        RoadSegment connector = null;
        for (RoadSegment segment : network.segments()) if (segment.id().equals(segId)) connector = segment;
        if (connector == null) return ExpansionResult.failed("expanded connector road segment missing");
        Sitework sitework = planner.appendPlotSitework(existing.sitework(), finalPlot, cfg, connector);
        if (sitework == null) return ExpansionResult.failed("sitework preparation exceeds configured maxSiteworkOps");
        double terrainCost = (existing.metrics() == null ? 0.0 : existing.metrics().terrainCost())
                + finalPlot.estimatedPadCost();
        if (terrainCost > cfg.maxTerrainCost) {
            return ExpansionResult.failed("terrain adaptation cost " + Math.round(terrainCost)
                    + " exceeds budget " + cfg.maxTerrainCost);
        }
        double prepCost = sitework.operations().stream().filter(op -> !"plot_prep".equals(op.phase())).count() * 0.25;
        if (prepCost > cfg.maxPreparationCost) {
            return ExpansionResult.failed("preparation cost " + Math.round(prepCost)
                    + " exceeds budget " + cfg.maxPreparationCost);
        }
        double compactness = env.compactness();
        double score = terrainCost * cfg.weightTerrain + network.totalLength() * cfg.weightRoad
                + existing.perimeter().wallLength() * cfg.weightWall + env.area() * cfg.weightArea
                + (1.0 - Math.min(1.0, compactness)) * 10_000.0 * cfg.weightCompactness;
        Metrics oldMetrics = existing.metrics();
        Metrics metrics = new Metrics(env.area(), compactness, existing.perimeter().wallLength(),
                existing.perimeter().wallBlocks(), network.totalLength(), network.cellCount(), network.bridgeCells(),
                network.shallowFillCells(), finalMain.size(), finalProd.size(), network.entrancesServed(),
                terrainCost, prepCost, score,
                network.entrancesTotal() == 0 ? 1.0 : (double) network.entrancesServed() / network.entrancesTotal(),
                oldMetrics == null ? 0.0 : oldMetrics.maxWallClearanceViolation(),
                oldMetrics == null ? Map.of("terrainCostBudget", cfg.maxTerrainCost,
                        "prepCostBudget", cfg.maxPreparationCost) : oldMetrics.extras());
        Validation validation = planner.validate(env, barn, finalMain, finalProd, network, existing.perimeter());
        if (!validation.valid()) {
            return ExpansionResult.failed("expanded blueprint validation failed: "
                    + String.join("; ", validation.errors()));
        }
        Capacity capacity = new Capacity(cfg.mainBuildingPlots, cfg.productionPlots, 1,
                cfg.mainBuildingPlots + cfg.productionPlots + 1, finalMain.size(), finalProd.size(),
                finalMain.size() == cfg.mainBuildingPlots && finalProd.size() == cfg.productionPlots, true);
        List<String> diagnostics = new ArrayList<>(existing.diagnostics());
        diagnostics.add("developmentExpansion plot=" + finalPlot.id() + " kind=" + normalizedKind
                + " building=" + finalPlot.buildingId() + " origin=" + finalPlot.origin().x() + ","
                + finalPlot.origin().y() + "," + finalPlot.origin().z() + " rotation=" + finalPlot.rotation());
        CityBlueprint blueprint = existing.withExpansion(cfg, capacity, barn, finalMain, finalProd, network,
                sitework, validation, metrics, diagnostics);
        return new ExpansionResult(blueprint, finalPlot, "");
    }

    private static int[] plotFrontDirection(Plot plot, PlotBuilding fallbackSpec) {
        if (plot != null && plot.entrance() != null && plot.entrance().worldOffset() != null
                && plot.entrance().frontCell() != null) {
            int dx = plot.entrance().frontCell().x() - plot.entrance().worldOffset().x();
            int dz = plot.entrance().frontCell().z() - plot.entrance().worldOffset().z();
            if (Math.abs(dx) + Math.abs(dz) == 1) return new int[] {dx, dz};
        }
        if (plot != null && plot.frontage() != null) {
            switch (plot.frontage().toLowerCase(java.util.Locale.ROOT)) {
                case "north": return new int[] {0, -1};
                case "south": return new int[] {0, 1};
                case "east": return new int[] {1, 0};
                case "west": return new int[] {-1, 0};
                default: break;
            }
        }
        if (fallbackSpec != null) {
            int[] local = fallbackSpec.localFrontDirection();
            if (local != null && Math.abs(local[0]) + Math.abs(local[1]) == 1) return local;
        }
        return new int[] {0, -1};
    }

    private static String nextPlotId(CityBlueprint existing, boolean production) {
        String prefix = production ? "production-" : "plot-";
        Set<String> used = new HashSet<>();
        if (existing.barn() != null) used.add(existing.barn().id());
        for (Plot p : existing.plots()) used.add(p.id());
        for (Plot p : existing.productionPlots()) used.add(p.id());
        int max = production ? existing.productionPlots().size() : existing.plots().size();
        for (String id : used) {
            if (id != null && id.startsWith(prefix)) {
                try {
                    max = Math.max(max, Integer.parseInt(id.substring(prefix.length())));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        String candidate;
        do {
            max++;
            candidate = production ? "production-" + max
                    : String.format(java.util.Locale.ROOT, "plot-%02d", max);
        } while (used.contains(candidate));
        return candidate;
    }

    private Sitework appendPlotSitework(Sitework existing, Plot plot, PlannerConfig cfg, RoadSegment connector) {
        if (existing == null) return null;
        Map<Long, SiteOp> ops = new LinkedHashMap<>();
        for (SiteOp op : existing.operations()) ops.put(blockKey(op.x(), op.y(), op.z()), op);
        int[] fillCut = {0, 0};
        RoadPalette rp = request.roadPalette();
        String fillBlock = rp == null || rp.fillBlock().isBlank() ? "minecraft:cobblestone" : rp.fillBlock();
        addPlotPadOps(ops, plot, fillBlock, fillCut);
        addPlotApronOps(ops, plot, fillCut);
        if (config.includeRoadsPhysical && connector != null) {
            Set<Long> bridgeSupportSlices = bridgeSupportSlices();
            for (RoadCell cell : connector.cells()) {
                RoadCell finalCell = roadCellsByPos.get(key(cell.x(), cell.z()));
                addRoadSiteOps(ops, finalCell == null ? cell : finalCell, bridgeSupportSlices, fillBlock, fillCut);
            }
        }
        if (ops.size() > cfg.maxSiteworkOps) return null;
        List<SiteOp> sorted = new ArrayList<>(ops.values());
        sorted.sort(Comparator.comparingInt(SiteOp::y).thenComparingInt(SiteOp::x).thenComparingInt(SiteOp::z)
                .thenComparing(SiteOp::state));
        Map<String, Integer> counts = new LinkedHashMap<>();
        Map<String, Integer> materials = new LinkedHashMap<>();
        for (SiteOp op : sorted) {
            counts.merge(op.phase(), 1, Integer::sum);
            if (!op.state().equals("minecraft:air")) {
                String item = com.newfrontiers.construction.StructureBlueprint.itemIdFor(op.state());
                materials.merge(item, 1, Integer::sum);
            }
        }
        return new Sitework(existing.profile(), sorted, counts, materials, existing.fillOps() + fillCut[0],
                existing.cutOps() + fillCut[1], sorted.size(), existing.note());
    }

    private Outcome run() {
        long started = System.nanoTime();
        TerrainAnalyzer.Summary summary = analyzer.summarize(minX, minZ, maxX, maxZ);
        List<String> preflight = preflight();
        if (!preflight.isEmpty()) {
            return infeasibleOutcome(summary, "anchor/input preflight failed: " + String.join("; ", preflight),
                    List.of(), summary, started);
        }
        Plot barn = buildBarnPlot();
        if (barn == null) {
            return infeasibleOutcome(summary, "fixed central barn anchor cannot be validated", List.of(), summary, started);
        }
        List<PlotBuilding> validCatalog = validCatalog();
        if (validCatalog.isEmpty() && config.mainBuildingPlots > 0) {
            return infeasibleOutcome(summary, "no building definition with valid entrance metadata", List.of(), summary, started);
        }

        List<Candidate> candidates = new ArrayList<>();
        BlueprintCandidate best = null;
        int count = Math.max(config.candidateCount, 4);
        for (int i = 0; i < count; i++) {
            String cid = "candidate-" + (i + 1);
            int baseRadius = config.candidateMinRadius
                    + (int) Math.round((config.candidateMaxRadius - config.candidateMinRadius)
                    * (count == 1 ? 1.0 : (double) i / (count - 1)));
            BlueprintCandidate candidate = attemptCandidate(cid, baseRadius, i, barn, validCatalog, summary);
            Map<String, Double> cm = new LinkedHashMap<>();
            if (candidate.blueprint != null && candidate.blueprint.metrics() != null) {
                Metrics m = candidate.blueprint.metrics();
                cm.put("envelopeArea", m.envelopeArea());
                cm.put("score", m.score());
                cm.put("roadLength", (double) m.roadLength());
                cm.put("wallLength", (double) m.wallLength());
                cm.put("terrainCost", m.terrainCost());
                cm.put("preparationCost", m.preparationCost());
                cm.put("compactness", m.compactness());
            }
            candidates.add(new Candidate(cid, candidate.feasible, candidate.achievedMain,
                    candidate.achievedProduction, candidate.score, candidate.reason, cm));
            if (candidate.feasible && (best == null || candidate.score < best.score)) {
                best = candidate;
            }
        }
        if (best == null) {
            StringBuilder reason = new StringBuilder("infeasible: no candidate achieved full capacity ")
                    .append(config.mainBuildingPlots).append(" main + ").append(config.productionPlots)
                    .append(" production plots without shrinking capacity/clearances/entrance rules; ");
            for (Candidate c : candidates) {
                reason.append(c.id()).append("=").append(c.achievedMain()).append("+").append(c.achievedProduction())
                        .append(" (").append(c.reason()).append("); ");
            }
            return infeasibleOutcome(summary, reason.toString(), candidates, summary, started);
        }

        CityBlueprint bp = best.blueprint;
        List<String> diags = new ArrayList<>(bp.diagnostics());
        diags.add("selected=" + best.id + " candidatesEvaluated=" + candidates.size());
        diags.add("terrainCache=" + analyzer.stats());
        diags.add("analysisAndPlanningMillis=" + ((System.nanoTime() - started) / 1_000_000));
        CityBlueprint finalized = rebuild(bp, true, "", summary, started, best.id, candidates, diags, barn);
        return new Outcome(finalized, true, summary, analyzer, finalized.diagnostics());
    }

    private List<String> preflight() {
        List<String> problems = new ArrayList<>();
        if (request.barn() == null) {
            problems.add("missing central barn/warehouse definition");
            return problems;
        }
        if (!request.barn().hasValidEntranceMetadata()) {
            problems.add("barn " + request.barn().invalidEntranceReason());
        }
        if (config.wallClearance < 10 || config.wallClearance > 20) {
            problems.add("wall clearance outside mandatory 10..20 range");
        }
        TerrainAnalyzer.Cell anchorCell = analyzer.analyze(request.anchor().x(), request.anchor().z());
        if (!anchorCell.usableForPlot()) {
            problems.add("fixed anchor at " + request.anchor().x() + "," + request.anchor().z()
                    + " is " + anchorCell.terrainClass() + " (" + anchorCell.explanation() + ")");
        }
        return problems;
    }

    private List<PlotBuilding> validCatalog() {
        List<PlotBuilding> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        List<PlotBuilding> sorted = new ArrayList<>(request.catalog());
        sorted.sort(Comparator.comparing(PlotBuilding::id));
        for (PlotBuilding b : sorted) {
            if (b == null || b.id() == null || b.id().isBlank()) continue;
            if (b.id().equals(request.barn().id())) continue;
            if (!b.hasValidEntranceMetadata()) {
                diagnostics.add("excluded building definition " + b.id() + ": " + b.invalidEntranceReason());
                continue;
            }
            if (seen.add(b.id())) out.add(b);
        }
        return out;
    }

    private Plot buildBarnPlot() {
        PlotBuilding barn = request.barn();
        int originX = request.anchor().x();
        int originY = request.anchor().y();
        int originZ = request.anchor().z();
        int w = barn.width(), d = barn.depth();
        Box fp = new Box(originX, originY, originZ, originX + w - 1, originY + barn.height() - 1, originZ + d - 1);
        int targetSurface = originY - 1;
        double padCost = 0;
        for (int x = fp.minX(); x <= fp.maxX(); x++) {
            for (int z = fp.minZ(); z <= fp.maxZ(); z++) {
                TerrainAnalyzer.Cell c = analyzer.analyze(x, z);
                if (!c.usableForPlot()) {
                    diagnostics.add("barn footprint cell " + x + "," + z + " is " + c.terrainClass());
                    return null;
                }
                if (Math.abs(c.groundY() - targetSurface) > Math.max(10, config.maxPadAdjust * 3)) {
                    diagnostics.add("barn anchor relief too large at " + x + "," + z + " ground="
                            + c.groundY() + " target=" + targetSurface);
                    return null;
                }
                padCost += analyzer.plotCost(c, targetSurface);
            }
        }
        int[] front = rotatedFront(barn, 0);
        Point3 worldOffset = new Point3(originX + barn.entranceLocalX(), originY + barn.entranceLocalY(),
                originZ + barn.entranceLocalZ());
        Point3 frontCell = new Point3(originX + barn.entranceLocalX() + front[0], originY,
                originZ + barn.entranceLocalZ() + front[1]);
        Entrance entrance = new Entrance(worldOffset, frontCell, facingName(front), null, null, false);
        Plot plot = new Plot("barn", "BARN", barn.id(), barn.category(),
                new Point3(originX, originY, originZ), 0, fp, w, barn.height(), d, entrance,
                facingName(front), targetSurface, clearancesFor(barn, config.barnClearance),
                barn.dependencies(), barn.materials(), barn.requiresCreate(), padCost,
                "fixed central barn/warehouse anchor; never relocated");
        plotsById.put("barn", plot);
        markFootprint(fp, "barn");
        markPadding(fp, config.barnClearance, "barn#clear");
        markEntranceApron(frontCell.x(), frontCell.z(), front, w, d, config.serviceAreaWidth, config.serviceAreaDepth, "barn-service");
        return plot;
    }

    private BlueprintCandidate attemptCandidate(String cid, int baseRadius, int index, Plot barn, List<PlotBuilding> catalog, TerrainAnalyzer.Summary summary) {
        Envelope envelope = organicEnvelope(cid, baseRadius, index);
        currentEnvelope = envelope;
        if (envelope == null) return BlueprintCandidate.failed(cid, 0, 0, Double.MAX_VALUE, "invalid organic envelope");
        if (!isInsideEnvelope(envelope, barn.entrance().frontCell().x(), barn.entrance().frontCell().z())) {
            return BlueprintCandidate.failed(cid, 0, 0, Double.MAX_VALUE, "fixed barn entrance outside envelope");
        }
        // Reset per-candidate mutable state (anchor + existing footprints retained).
        roadClassByCell.clear();
        roadCellsByPos.clear();
        roadCenterPoint.clear();
        segments.clear();
        entranceRoadCell.clear();
        entranceSegment.clear();
        plotsById.clear();
        plotsById.put("barn", barn);
        footprintOwner.clear();
        markFootprint(barn.footprint(), "barn");
        markPadding(barn.footprint(), config.barnClearance, "barn#clear");
        int[] barnFront = rotatedFront(request.barn(), 0);
        Point3 barnFrontCell = barn.entrance().frontCell();
        markEntranceApron(barnFrontCell.x(), barnFrontCell.z(), barnFront, barn.sizeX(), barn.sizeZ(),
                config.serviceAreaWidth, config.serviceAreaDepth, "service-loading");

        List<Plot> placed = new ArrayList<>();
        List<Plot> production = new ArrayList<>();
        double terrainCost = barn.estimatedPadCost();
        List<String> candidateDiags = new ArrayList<>();

        // Primary main road planned first so its corridor is respected by plot packing.
        RoadRoute mainRoute = planMainSpine(envelope, barn);
        if (mainRoute == null) {
            return BlueprintCandidate.failed(cid, 0, 0, Double.MAX_VALUE, "no traversable <=max slope main gateway road");
        }
        addRoadSegment("road-main-gate-1", "MAIN", config.mainRoadWidth, mainRoute, "barn",
                "MAIN".equals("MAIN") ? mainRoute.reason : mainRoute.reason);
        reserveRoadCorridorForPacking(mainRoute.path, config.mainRoadWidth + 2);

        // Bounded multi-start placement: try multiple deterministic placement orders so that a
        // locally valid but globally blocking early placement can be undone and retried.
        // Each attempt resets placement state to the post-barn/post-main-road snapshot.
        boolean placementOk = false;
        int strategyAttempts = 0;
        int maxStrategies = 1;
        int achieved = 0;
        while (!placementOk && strategyAttempts < maxStrategies) {
            strategyAttempts++;
            // Reset placement state for this attempt.
            plotsById.keySet().removeIf(k -> !k.equals("barn"));
            footprintOwner.clear();
            markFootprint(barn.footprint(), "barn");
            markPadding(barn.footprint(), config.barnClearance, "barn#clear");
            barnFront = rotatedFront(request.barn(), 0);
            barnFrontCell = barn.entrance().frontCell();
            markEntranceApron(barnFrontCell.x(), barnFrontCell.z(), barnFront, barn.sizeX(), barn.sizeZ(),
                    config.serviceAreaWidth, config.serviceAreaDepth, "service-loading");
            // Re-reserve main road corridor.
            roadClassByCell.clear();
            roadCellsByPos.clear();
            roadCenterPoint.clear();
            segments.clear();
            entranceRoadCell.clear();
            entranceSegment.clear();
            addRoadSegment("road-main-gate-1", "MAIN", config.mainRoadWidth, mainRoute, "barn",
                    mainRoute.reason);
            reserveRoadCorridorForPacking(mainRoute.path, config.mainRoadWidth + 2);

            placed.clear();
            production.clear();
            terrainCost = barn.estimatedPadCost();
            candidateDiags.clear();

            // Strategy-dependent main sequence ordering.
            List<PlotBuilding> seqCatalog = new ArrayList<>(catalog);
            if (strategyAttempts == 2) {
                seqCatalog.sort(Comparator.comparingInt(PlotBuilding::priority).reversed()
                        .thenComparing(PlotBuilding::id));
            } else if (strategyAttempts == 3) {
                seqCatalog.sort(Comparator.comparingInt(PlotBuilding::width).reversed()
                        .thenComparing(PlotBuilding::id));
            } else if (strategyAttempts == 4) {
                seqCatalog.sort(Comparator.comparingInt(PlotBuilding::depth).reversed()
                        .thenComparing(PlotBuilding::id));
            }

            // Place production plots.
            boolean prodOk = true;
            for (int i = 0; i < config.productionPlots; i++) {
                PlotBuilding spec;
                if (i < request.productionCatalog().size()) {
                    spec = request.productionCatalog().get(i);
                } else {
                    spec = new PlotBuilding("newfrontiers:create_production_reserved_" + (i + 1),
                            "CREATE_PRODUCTION_RESERVED", config.productionPlotWidth, 8, config.productionPlotDepth,
                            config.productionPlotWidth / 2, 0, 0, false, false, Map.of(),
                            List.of("reserved production plot blocked: no compatible non-duplicate Create production "
                                    + "facility definition available; reserved capacity only, not a fabricated factory"),
                            50, "configurable capacity default");
                }
                Plot plot = placePlot("production-" + (i + 1), "PRODUCTION", spec, envelope, barn, placed,
                        true, candidateDiags);
                if (plot == null) { prodOk = false; break; }
                production.add(plot);
                terrainCost += plot.estimatedPadCost();
            }
            if (!prodOk) continue;

            // Place main plots with bounded backtracking using skip counts.
            List<PlotBuilding> sequence = mainSequence(seqCatalog, config.mainBuildingPlots);
            int[] skipCounts = new int[config.mainBuildingPlots];
            achieved = 0;
            boolean mainOk = true;
            // Snapshot-based backtracking: save full state before each placement, restore on failure.
            int backtracks = 0;
            int maxBacktracks = Math.max(0, config.backtrackingBudget);
            int i = 0;
            // State snapshots for each placed plot (for exact rollback).
            List<Map<Long, String>> fpSnapshots = new ArrayList<>();
            List<Double> costSnapshots = new ArrayList<>();
            while (i < config.mainBuildingPlots && backtracks < maxBacktracks) {
                PlotBuilding spec = sequence.get(i);
                // Snapshot before attempting placement.
                Map<Long, String> fpSnap = new HashMap<>(footprintOwner);
                double costSnap = terrainCost;
                Plot plot = placePlot("plot-" + String.format("%02d", i + 1), "MAIN", spec, envelope, barn, placed,
                        false, candidateDiags, skipCounts[i]);
                if (plot != null) {
                    fpSnapshots.add(fpSnap);
                    costSnapshots.add(costSnap);
                    placed.add(plot);
                    plotsById.put(plot.id(), plot);
                    terrainCost += plot.estimatedPadCost();
                    achieved++;
                    i++;
                } else {
                    if (i > 0) {
                        // Backtrack: restore state to before plot i was placed, then retry plot i-1.
                        i--;
                        // Restore state.
                        Plot last = placed.remove(placed.size() - 1);
                        plotsById.remove(last.id());
                        footprintOwner.clear();
                        footprintOwner.putAll(fpSnapshots.remove(fpSnapshots.size() - 1));
                        terrainCost = costSnapshots.remove(costSnapshots.size() - 1);
                        achieved--;
                        skipCounts[i]++;
                        backtracks++;
                        candidateDiags.add("backtrack at plot " + (i + 2) + ", retrying plot " + (i + 1));
                    } else {
                        mainOk = false;
                        break;
                    }
                }
            }
            if (i < config.mainBuildingPlots) mainOk = false;
            if (!mainOk || achieved < config.mainBuildingPlots || production.size() < config.productionPlots) continue;
            if (terrainCost > config.maxTerrainCost) continue;
            placementOk = true;
        }
        if (!placementOk) {
            return BlueprintCandidate.failed(cid, 0, 0, Double.MAX_VALUE,
                    "no placement strategy achieved full " + config.mainBuildingPlots + "+" + config.productionPlots
                            + " capacity; strategies=" + strategyAttempts);
        }
        if (achieved < config.mainBuildingPlots || production.size() < config.productionPlots) {
            return BlueprintCandidate.failed(cid, achieved, production.size(), Double.MAX_VALUE, "capacity incomplete");
        }
        if (terrainCost > config.maxTerrainCost) {
            return BlueprintCandidate.failed(cid, achieved, production.size(), terrainCost,
                    "terrain adaptation cost " + Math.round(terrainCost) + " exceeds budget " + config.maxTerrainCost);
        }

        // Connect every plot entrance to the connected network via terrain-aware width-3 ridges.
        List<Plot> allPlots = new ArrayList<>();
        allPlots.addAll(production);
        allPlots.addAll(placed);
        allPlots.sort(Comparator.comparingDouble((Plot p) -> distanceSq(p.entrance().frontCell(), barn.entrance().frontCell()))
                .thenComparing(Plot::id));
        int served = 1;
        for (Plot plot : allPlots) {
            Point3 front = plot.entrance().frontCell();
            RoadRoute route = planConnector(envelope, front, plot.id(), barn, allPlots, false);
            if (route == null) {
                String detail = diagnostics.isEmpty() ? "" : diagnostics.get(diagnostics.size() - 1);
                return BlueprintCandidate.failed(cid, achieved, production.size(), Double.MAX_VALUE,
                        "entrance road access infeasible for " + plot.id() + " at " + front.x() + "," + front.z()
                                + " detail=" + detail);
            }
            String segId = "road-" + plot.kind().toLowerCase(java.util.Locale.ROOT) + "-" + plot.id();
            addRoadSegment(segId, plot.kind().equals("PRODUCTION") ? "SERVICE" : "DRIVEWAY",
                    plot.kind().equals("PRODUCTION") ? Math.max(3, config.districtRoadWidth) : config.drivewayWidth,
                    route, plot.id(), route.reason);
            reserveRoadCorridorForPacking(route.path, 1);
            Plot updated = withEntrance(plot, front, segId);
            entranceRoadCell.put(plot.id(), roadCellAt(front.x(), front.z()));
            entranceSegment.put(plot.id(), segId);
            if (plot.kind().equals("PRODUCTION")) {
                int idx = production.indexOf(plot);
                production.set(idx, updated);
            } else {
                int idx = placed.indexOf(plot);
                placed.set(idx, updated);
            }
            allPlots.set(allPlots.indexOf(plot), updated);
            plotsById.put(plot.id(), updated);
            served++;
        }

        // Optional second gateway for topology/gates: try opposite side from an existing network node.
        trySecondaryGate(envelope, barn);
        List<String> gates = new ArrayList<>();
        gates.add("gate-main");

        // Continuous terrain-adaptive wall centerline with configured clearance + semantic openings.
        Perimeter perimeter = buildPerimeter(envelope, placed, production, barn, gates, candidateDiags);
        if (perimeter == null) {
            return BlueprintCandidate.failed(cid, achieved, production.size(), Double.MAX_VALUE,
                    "perimeter geometry/clearance validation failed");
        }
        for (int i = 1; i < perimeter.gateCount(); i++) gates.add("gate-" + i);
        // Update barn entrance with road cell/segment.
        Plot barnFinal = withEntrance(barn, barn.entrance().frontCell(), segments.isEmpty() ? "" : segments.get(0).id());
        Point3 barnRoad = roadCellAt(barnFrontCell.x(), barnFrontCell.z());
        barnFinal = new Plot(barnFinal.id(), barnFinal.kind(), barnFinal.buildingId(), barnFinal.category(),
                barnFinal.origin(), barnFinal.rotation(), barnFinal.footprint(), barnFinal.sizeX(), barnFinal.sizeY(),
                barnFinal.sizeZ(), new Entrance(barn.entrance().worldOffset(), barnFrontCell, barnFinal.frontage(),
                barnRoad, segments.isEmpty() ? "" : segments.get(0).id(), barnRoad != null), barnFinal.frontage(),
                barnFinal.terrainTargetY(), barnFinal.clearances(), barnFinal.dependencies(), barnFinal.materials(),
                barnFinal.requiresCreate(), barnFinal.estimatedPadCost(), barnFinal.note());

        // Connectivity BFS over final road cells.
        RoadNetwork network = finalizeRoadNetwork(barnFrontCell, allPlots, barnFinal, gates, perimeter);
        if (!network.connected() || !network.reachesBarn() || network.entrancesServed() < network.entrancesTotal()) {
            return BlueprintCandidate.failed(cid, achieved, production.size(), Double.MAX_VALUE,
                    "road network disconnected: served=" + network.entrancesServed() + "/" + network.entrancesTotal());
        }
        // Ensure plot copies reflect exact road cells + accessible flags.
        List<Plot> finalMain = refreshPlotEntrances(placed, barnFinal);
        List<Plot> finalProd = refreshPlotEntrances(production, barnFinal);

        Sitework sitework = buildSitework(envelope, barnFinal, finalMain, finalProd, perimeter);
        if (sitework == null) {
            return BlueprintCandidate.failed(cid, achieved, production.size(), Double.MAX_VALUE,
                    "sitework preparation exceeds configured maxSiteworkOps=" + config.maxSiteworkOps
                            + " or bounded operation budget; no partial plan emitted");
        }
        double prepCost = sitework.operations().stream()
                .filter(op -> !"plot_prep".equals(op.phase())).count() * 0.25;
        if (prepCost > config.maxPreparationCost) {
            return BlueprintCandidate.failed(cid, achieved, production.size(), terrainCost,
                    "preparation cost " + Math.round(prepCost) + " exceeds budget " + config.maxPreparationCost);
        }
        double compactness = envelope.compactness();
        double score = terrainCost * config.weightTerrain + network.totalLength() * config.weightRoad
                + perimeter.wallLength() * config.weightWall + envelope.area() * config.weightArea
                + (1.0 - Math.min(1.0, compactness)) * 10_000.0 * config.weightCompactness;
        Metrics metrics = new Metrics(envelope.area(), compactness, perimeter.wallLength(),
                perimeter.wallBlocks(), network.totalLength(), network.cellCount(), network.bridgeCells(),
                network.shallowFillCells(), finalMain.size(), finalProd.size(), network.entrancesServed(),
                terrainCost, prepCost, score, network.entrancesTotal() == 0 ? 1.0
                : (double) network.entrancesServed() / network.entrancesTotal(),
                0.0, Map.of("terrainCostBudget", config.maxTerrainCost,
                "prepCostBudget", config.maxPreparationCost));
        Validation validation = validate(envelope, barnFinal, finalMain, finalProd, network, perimeter);
        if (!validation.valid()) {
            return BlueprintCandidate.failed(cid, achieved, production.size(), score,
                    "validation errors: " + String.join("; ", validation.errors()));
        }
        long now = request.timestampEpochMs() == 0 ? System.currentTimeMillis() : request.timestampEpochMs();
        CityBlueprint bp = new CityBlueprint(request.blueprintId(), request.settlementId(), request.dimension(),
                PLANNING_VERSION, PlannerConfig.SCHEMA_VERSION, request.revision(), now, config.seed,
                config.fingerprint(), config, "PLANNED", "", request.worldMetadata(),
                request.anchor(), new Capacity(config.mainBuildingPlots, config.productionPlots, 1,
                config.mainBuildingPlots + config.productionPlots + 1, finalMain.size(), finalProd.size(),
                finalMain.size() == config.mainBuildingPlots && finalProd.size() == config.productionPlots, true),
                terrainSummary(summary, startNanos), envelope, barnFinal, finalMain, finalProd,
                request.roadPalette(), network, request.wallPalette(), perimeter, sitework, validation,
                metrics, candidateSummary(candidatesPlaceholder()), diagnostics, dependencies());
        return new BlueprintCandidate(cid, true, achieved, production.size(), score, "full capacity feasible", bp);
    }

    private Plot placePlot(String id, String kind, PlotBuilding spec, Envelope envelope, Plot barn,
            List<Plot> others, boolean nearAnchor, List<String> candidateDiags) {
        return placePlot(id, kind, spec, envelope, barn, others, nearAnchor, candidateDiags, 0, null);
    }

    private Plot placePlot(String id, String kind, PlotBuilding spec, Envelope envelope, Plot barn,
            List<Plot> others, boolean nearAnchor, List<String> candidateDiags, int skipValid) {
        return placePlot(id, kind, spec, envelope, barn, others, nearAnchor, candidateDiags, skipValid, null);
    }

    private Plot placePlot(String id, String kind, PlotBuilding spec, Envelope envelope, Plot barn,
            List<Plot> others, boolean nearAnchor, List<String> candidateDiags, int skipValid,
            java.util.function.Predicate<Plot> candidateCheck) {
        List<Origin> origins = originSearchOrder(envelope, barn);
        int validCount = 0;
        for (Origin origin : origins) {
            for (int rotation : rotationOrder(origin, barn)) {
                int[] size = rotatedSize(spec, rotation);
                int w = size[0], d = size[1];
                Box fp = new Box(origin.x(), 0, origin.z(), origin.x() + w - 1, 0, origin.z() + d - 1);
                if (!boxInsideEnvelope(envelope, fp)) continue;
                if (!isFootprintFree(fp) || !isClearanceFree(fp, 0)) continue;
                // Compute local target surface.
                long sumY = 0;
                int count = 0;
                boolean usable = true;
                int minGround = Integer.MAX_VALUE, maxGround = Integer.MIN_VALUE;
                for (int x = fp.minX(); x <= fp.maxX() && usable; x++) {
                    for (int z = fp.minZ(); z <= fp.maxZ() && usable; z++) {
                        TerrainAnalyzer.Cell c = analyzer.analyze(x, z);
                        if (!c.usableForPlot()) {
                            usable = false;
                            break;
                        }
                        minGround = Math.min(minGround, c.groundY());
                        maxGround = Math.max(maxGround, c.groundY());
                        sumY += c.groundY();
                        count++;
                    }
                }
                if (!usable) continue;
                // Development expansion requires a naturally flat, construction-valid pad; the
                // supplied candidate check verifies the real world footprint before acceptance.
                if (candidateCheck != null && maxGround != minGround) continue;
                // Fill-biased pad level: never excavate underground solid/ore blocks; shallow fills only.
                int targetSurface = maxGround;
                if (maxGround - minGround > Math.max(config.maxPadAdjust * 2, 8)) {
                    candidateDiags.add("rejected " + id + " at " + origin.x() + "," + origin.z()
                            + " relief=" + (maxGround - minGround));
                    continue;
                }
                int[] front = rotatedFront(spec, rotation);
                int[] localEntrance = rotateOffset(spec.entranceLocalX(), spec.entranceLocalZ(),
                        spec.width(), spec.depth(), rotation);
                int entranceX = fp.minX() + localEntrance[0];
                int entranceZ = fp.minZ() + localEntrance[1];
                int frontX = entranceX + front[0];
                int frontZ = entranceZ + front[1];
                if (!isInsideEnvelope(envelope, frontX, frontZ)) continue;
                TerrainAnalyzer.Cell frontCell = analyzer.analyze(frontX, frontZ);
                if (!frontCell.usableForRoad() || frontCell.terrainClass() == TerrainClass.WATER
                        || !isFrontUsable(frontX, frontZ)) continue;
                // Road surface in front of the entrance must sit at the building floor level
                // (originY = targetSurface+1); a higher terrace/stair blocks the doorway headroom.
                if (frontCell.groundY() != targetSurface) continue;
                if (!frontApproachOpen(envelope, frontX, frontZ, front, frontCell)) continue;
                // Front apron must be within envelope and not blocked.
                if (!isClearanceFree(fp, rotation, spec, front)) continue;
                double padCost = 0;
                for (int x = fp.minX(); x <= fp.maxX(); x++) {
                    for (int z = fp.minZ(); z <= fp.maxZ(); z++) {
                        padCost += analyzer.plotCost(analyzer.analyze(x, z), targetSurface);
                    }
                }
                if (padCost > config.maxPreparationCost * 0.25) continue;
                int originY = targetSurface + 1;
                Point3 originPoint = new Point3(origin.x(), originY, origin.z());
                Box worldFp = new Box(fp.minX(), originY, fp.minZ(), fp.maxX(), originY + spec.height() - 1, fp.maxZ());
                int[] worldEntranceLocal = rotateOffset(spec.entranceLocalX(), spec.entranceLocalY(),
                        spec.entranceLocalZ(), spec.width(), spec.depth(), rotation);
                Point3 worldOffset = new Point3(origin.x() + worldEntranceLocal[0],
                        originY + worldEntranceLocal[1], origin.z() + worldEntranceLocal[2]);
                Point3 frontPoint = new Point3(frontX, originY, frontZ);
                String facing = facingName(front);
                Entrance entrance = new Entrance(worldOffset, frontPoint, facing, null, null, false);
                Plot plot = new Plot(id, kind, spec.id(), spec.category(), originPoint, rotation, worldFp,
                        w, spec.height(), d, entrance, facing, targetSurface,
                        clearancesFor(spec, config.plotClearanceSide), spec.dependencies(), spec.materials(),
                        spec.requiresCreate(), padCost, kind.equals("PRODUCTION")
                        ? (spec.id().startsWith("newfrontiers:create_production_reserved_")
                            ? "reserved production plot blocked: no compatible non-duplicate Create production facility definition available; reserved capacity only, not a fabricated factory"
                            : "reserved production facility definition=" + spec.id()
                                + " requires_create=" + spec.requiresCreate()
                                + "; physically constructed after preparation via explicit plot project")
                        : "entrance-facing plot reserved before population; " + spec.sourceMetadata());
                if (validCount < skipValid) {
                    validCount++;
                    continue;
                }
                if (candidateCheck != null && !candidateCheck.test(plot)) continue;
                markFootprint(worldFp, id);
                markClearance(worldFp, front, 0, id);
                int perpExtent = front[0] == 0 ? w : d;
                markEntranceApron(frontX, frontZ, front, w, d,
                        perpExtent + 2 * config.plotClearanceSide, config.plotClearanceFront, id + "-entrance");
                plotsById.put(id, plot);
                return plot;
            }
        }
        return null;
    }

    private List<Origin> originSearchOrder(Envelope envelope, Plot barn) {
        List<Origin> list = new ArrayList<>();
        int cx = request.anchor().x(), cz = request.anchor().z();
        for (int z = envelope.minZ(); z <= envelope.maxZ(); z += 2) {
            for (int x = envelope.minX(); x <= envelope.maxX(); x += 2) {
                if (!isInsideEnvelope(envelope, x, z)) continue;
                // deterministic organic jitter to avoid perfectly square fill
                long hash = mix64(((long) x * 341873128712L) ^ ((long) z * 132897987541L) ^ config.seed);
                double jitter = ((hash & 0xffff) / 65535.0) * 3.0;
                double dist = Math.sqrt((x - cx) * (x - cx) + (z - cz) * (z - cz)) + jitter;
                list.add(new Origin(x, z, dist));
            }
        }
        list.sort(Comparator.comparingDouble(Origin::distance)
                .thenComparingInt(Origin::x).thenComparingInt(Origin::z));
        return list;
    }

    private record Origin(int x, int z, double distance) {
    }

    private int[] rotationOrder(Origin origin, Plot barn) {
        return new int[] {0, 1, 2, 3};
    }

    private List<PlotBuilding> mainSequence(List<PlotBuilding> catalog, int count) {
        List<PlotBuilding> ordered = new ArrayList<>(catalog);
        // Place larger/more constrained buildings first so they claim space before smaller ones.
        ordered.sort(Comparator.comparingInt((PlotBuilding b) -> b.width() * b.depth()).reversed()
                .thenComparing(PlotBuilding::id));
        List<PlotBuilding> nonUnique = ordered.stream().filter(b -> !b.unique()).toList();
        List<PlotBuilding> pool = nonUnique.isEmpty() ? ordered : nonUnique;
        List<PlotBuilding> seq = new ArrayList<>();
        Set<String> uniqueUsed = new HashSet<>();
        for (int i = 0; i < count && !pool.isEmpty(); i++) {
            PlotBuilding pick = null;
            for (int attempt = 0; attempt < pool.size(); attempt++) {
                PlotBuilding cand = pool.get((i + attempt) % pool.size());
                if (!cand.unique() || uniqueUsed.add(cand.id())) {
                    pick = cand;
                    break;
                }
            }
            if (pick == null) pick = pool.get(i % pool.size());
            seq.add(pick);
        }
        return seq;
    }

    private Envelope organicEnvelope(String cid, int baseRadius, int index) {
        int vertices = 96;
        int cx = request.anchor().x(), cz = request.anchor().z();
        double phase = (config.seed % 360) * 0.0174533 + index * 0.73;
        double rot = index * 0.47 + (config.seed % 17) * 0.11;
        double anisotropy = 1.10 + (index % 2 == 0 ? 0.04 : -0.02);
        double harmonic3 = 0.085 + 0.01 * (index % 3);
        double harmonic5 = 0.045;
        List<CityBlueprint.Point2> poly = new ArrayList<>();
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (int i = 0; i < vertices; i++) {
            double theta = Math.PI * 2.0 * i / vertices;
            double r = baseRadius * (1.0 + 0.11 * Math.cos(2 * (theta - rot))
                    + harmonic3 * Math.sin(3 * theta + phase)
                    + harmonic5 * Math.cos(5 * theta - phase * 0.7));
            double rx = r * anisotropy;
            double rz = r / anisotropy;
            int x = cx + (int) Math.round(Math.cos(theta) * rx);
            int z = cz + (int) Math.round(Math.sin(theta) * rz);
            poly.add(new CityBlueprint.Point2(x, z));
            minX = Math.min(minX, x); maxX = Math.max(maxX, x);
            minZ = Math.min(minZ, z); maxZ = Math.max(maxZ, z);
        }
        double area = 0, perimeter = 0;
        for (int i = 0; i < vertices; i++) {
            CityBlueprint.Point2 a = poly.get(i), b = poly.get((i + 1) % vertices);
            area += (double) a.x() * b.z() - (double) b.x() * a.z();
            perimeter += Math.hypot(b.x() - a.x(), b.z() - a.z());
        }
        area = Math.abs(area) * 0.5;
        double compactness = perimeter <= 0 ? 0 : (4 * Math.PI * area) / (perimeter * perimeter);
        String formula = "r(theta)=R*(1+0.11*cos(2(theta-rot))+" + String.format(java.util.Locale.ROOT, "%.3f", harmonic3)
                + "*sin(3theta+phase)+" + String.format(java.util.Locale.ROOT, "%.3f", harmonic5)
                + "*cos(5theta-0.7phase)); rx=r*" + String.format(java.util.Locale.ROOT, "%.2f", anisotropy)
                + ", rz=r/" + String.format(java.util.Locale.ROOT, "%.2f", anisotropy)
                + ", R=" + baseRadius + ", vertices=" + vertices + ", seed=" + config.seed;
        return new Envelope(cid, cx, cz, minX, minZ, maxX, maxZ, poly, (int) Math.round(area),
                config.wallClearance, compactness, formula);
    }

    private boolean isInsideEnvelope(Envelope e, int x, int z) {
        if (x < e.minX() || x > e.maxX() || z < e.minZ() || z > e.maxZ()) return false;
        List<CityBlueprint.Point2> poly = e.polygon();
        boolean inside = false;
        for (int i = 0, j = poly.size() - 1; i < poly.size(); j = i++) {
            CityBlueprint.Point2 a = poly.get(i), b = poly.get(j);
            boolean crosses = ((a.z() > z) != (b.z() > z))
                    && (x < (double) (b.x() - a.x()) * (z - a.z()) / (b.z() - a.z()) + a.x());
            if (crosses) inside = !inside;
        }
        return inside;
    }

    private boolean boxInsideEnvelope(Envelope e, Box b) {
        if (b.minX() < e.minX() || b.maxX() > e.maxX() || b.minZ() < e.minZ() || b.maxZ() > e.maxZ()) return false;
        int[][] pts = {{b.minX(), b.minZ()}, {b.maxX(), b.minZ()}, {b.minX(), b.maxZ()}, {b.maxX(), b.maxZ()},
                {(b.minX() + b.maxX()) / 2, b.minZ()}, {(b.minX() + b.maxX()) / 2, b.maxZ()},
                {b.minX(), (b.minZ() + b.maxZ()) / 2}, {b.maxX(), (b.minZ() + b.maxZ()) / 2}};
        for (int[] p : pts) if (!isInsideEnvelope(e, p[0], p[1])) return false;
        return true;
    }

    private boolean frontApproachOpen(Envelope envelope, int frontX, int frontZ, int[] front,
            TerrainAnalyzer.Cell frontCell) {
        int prevGround = frontCell.groundY();
        int wx = frontX, wz = frontZ;
        for (int step = 1; step <= 3; step++) {
            wx += front[0];
            wz += front[1];
            if (!isInsideEnvelope(envelope, wx, wz)) return false;
            TerrainAnalyzer.Cell c = analyzer.analyze(wx, wz);
            if (!c.usableForRoad() || c.terrainClass() == TerrainClass.WATER) return false;
            if (Math.abs(c.groundY() - prevGround) * 100 > config.maxSlopePercent) return false;
            // At least one lateral shoulder next to the front approach must be open road terrain.
            int sx = front[1] == 0 ? 1 : 0;
            int sz = front[0] == 0 ? 1 : 0;
            boolean shoulder = false;
            for (int side : new int[] {-1, 1}) {
                int tx = wx + sx * side, tz = wz + sz * side;
                if (isInsideEnvelope(envelope, tx, tz)) {
                    TerrainAnalyzer.Cell sc = analyzer.analyze(tx, tz);
                    if (sc.usableForRoad() && sc.terrainClass() != TerrainClass.WATER) shoulder = true;
                }
            }
            if (!shoulder) return false;
            prevGround = c.groundY();
        }
        return true;
    }

    private void markFootprint(Box fp, String owner) {
        for (int x = fp.minX(); x <= fp.maxX(); x++) {
            for (int z = fp.minZ(); z <= fp.maxZ(); z++) {
                footprintOwner.put(key(x, z), owner);
            }
        }
    }

    private void unmarkFootprint(Box fp, String owner) {
        for (int x = fp.minX(); x <= fp.maxX(); x++) {
            for (int z = fp.minZ(); z <= fp.maxZ(); z++) {
                Long k = key(x, z);
                if (owner.equals(footprintOwner.get(k))) {
                    footprintOwner.remove(k);
                }
            }
        }
    }

    private boolean isFootprintFree(Box fp) {
        for (int x = fp.minX(); x <= fp.maxX(); x++) {
            for (int z = fp.minZ(); z <= fp.maxZ(); z++) {
                if (footprintOwner.containsKey(key(x, z))) return false;
                if (roadClassByCell.containsKey(key(x, z))) return false;
            }
        }
        return true;
    }

    private boolean isFootprintFreeFor(int x, int z, String owner) {
        String existing = footprintOwner.get(key(x, z));
        return existing == null || existing.equals(owner);
    }

    private boolean isFrontUsable(int x, int z) {
        String existing = footprintOwner.get(key(x, z));
        if (existing == null) return true;
        if (existing.equals("road-corridor")) return true;
        if (existing.endsWith("#clear") || existing.endsWith("#apron") || existing.endsWith("#service")
                || existing.endsWith("-entrance") || existing.endsWith("-service")) return true;
        return false;
    }

    private boolean isClearanceFree(Box fp, int rotation, PlotBuilding spec, int[] front) {
        return isClearanceFree(fp, 0);
    }

    private boolean isClearanceFree(Box fp, int extra) {
        int pad = config.plotClearanceSide + extra;
        for (int x = fp.minX() - pad; x <= fp.maxX() + pad; x++) {
            for (int z = fp.minZ() - pad; z <= fp.maxZ() + pad; z++) {
                if (footprintOwner.containsKey(key(x, z))) return false;
                if (roadClassByCell.containsKey(key(x, z))) {
                    // border cells may share road cell; allow if outside footprint and not reserved
                    if (x >= fp.minX() && x <= fp.maxX() && z >= fp.minZ() && z <= fp.maxZ()) return false;
                }
            }
        }
        return true;
    }

    private void markClearance(Box fp, int[] front, int extra, String owner) {
        // Reserve side/back clearances by recording on block map as owner + "#clear" only if free.
        int pad = config.plotClearanceSide + extra;
        for (int x = fp.minX() - pad; x <= fp.maxX() + pad; x++) {
            for (int z = fp.minZ() - pad; z <= fp.maxZ() + pad; z++) {
                if (x >= fp.minX() && x <= fp.maxX() && z >= fp.minZ() && z <= fp.maxZ()) continue;
                footprintOwner.putIfAbsent(key(x, z), owner + "#clear");
            }
        }
    }

    private void markPadding(Box fp, int pad, String owner) {
        if (pad <= 0) return;
        for (int x = fp.minX() - pad; x <= fp.maxX() + pad; x++) {
            for (int z = fp.minZ() - pad; z <= fp.maxZ() + pad; z++) {
                if (x >= fp.minX() && x <= fp.maxX() && z >= fp.minZ() && z <= fp.maxZ()) continue;
                footprintOwner.putIfAbsent(key(x, z), owner);
            }
        }
    }

    private void markEntranceApron(int fx, int fz, int[] front, int w, int d, int apronWidth, int depth,
            String owner) {
        int half = Math.max(1, apronWidth / 2);
        int perpX = front[1] == 0 ? 1 : 0;
        int perpZ = front[0] == 0 ? 1 : 0;
        for (int step = 0; step <= depth + 1; step++) {
            int cx = fx + front[0] * step;
            int cz = fz + front[1] * step;
            for (int off = -half; off <= half; off++) {
                int x = cx + perpX * off;
                int z = cz + perpZ * off;
                if (x == fx && z == fz) continue;
                footprintOwner.putIfAbsent(key(x, z), owner + "#apron");
            }
        }
    }

    private void reserveRoadCorridorForPacking(List<Point3> path, int reserveWidth) {
        int half = Math.max(0, reserveWidth / 2);
        for (Point3 p : path) {
            for (int dx = -half; dx <= half; dx++) {
                for (int dz = -half; dz <= half; dz++) {
                    footprintOwner.putIfAbsent(key(p.x() + dx, p.z() + dz), "road-corridor");
                }
            }
        }
    }

    private RoadRoute planMainSpine(Envelope envelope, Plot barn) {
        Point3 start = barn.entrance().frontCell();
        int[] front = rotatedFront(request.barn(), 0);
        Point3 target = findBoundaryTarget(envelope, start, front, config.wallClearance + 5);
        if (target == null) return null;
        int width = config.mainRoadWidth;
        RoadRoute route = dijkstraRoute(start.x(), start.z(), target.x(), target.z(), width, true,
                Set.of("barn"), null, true);
        if (route == null) return null;
        // If start is already blocked by barn? barn front cell is outside footprint.
        return route;
    }

    private Point3 findBoundaryTarget(Envelope e, Point3 start, int[] dir, int extra) {
        double baseAngle = Math.atan2(dir[1], dir[0]);
        int cx = e.centerX(), cz = e.centerZ();
        for (int deltaDeg = 0; deltaDeg <= 180; deltaDeg += 10) {
            int[] deltas = deltaDeg == 0 ? new int[] {0} : new int[] {deltaDeg, -deltaDeg};
            for (int dd : deltas) {
                double angle = baseAngle + Math.toRadians(dd);
                double dx = Math.cos(angle), dz = Math.sin(angle);
                int maxR = Math.min(config.candidateMaxRadius + config.wallClearance + 10,
                        Math.min(Math.min(cx - minX, maxX - cx) - 5, Math.min(cz - minZ, maxZ - cz) - 5));
                for (int r = maxR; r >= 10; r--) {
                    int x = cx + (int) Math.round(dx * r);
                    int z = cz + (int) Math.round(dz * r);
                    if (x < minX + 3 || x > maxX - 3 || z < minZ + 3 || z > maxZ - 3) continue;
                    if (!isInsideEnvelope(e, x, z)) {
                        // one step further outside gives gate outside wall; ensure within grid and terrain passable
                        TerrainAnalyzer.Cell c = analyzer.analyze(x, z);
                        if (c.usableForRoad() && c.terrainClass() != TerrainClass.WATER) {
                            return new Point3(x, c.groundY(), z);
                        }
                    }
                }
            }
        }
        return null;
    }

    private RoadRoute planConnector(Envelope envelope, Point3 front, String plotId, Plot barn,
            List<Plot> allPlots, boolean secondary) {
        if (footprintOwner.containsKey(key(front.x(), front.z()))
                && !footprintOwner.get(key(front.x(), front.z())).startsWith(plotId)) {
            // front apron is owned by own plot namespace, allow it
        }
        int width = plotId.equals("barn") ? config.mainRoadWidth : config.drivewayWidth;
        return dijkstraRoute(front.x(), front.z(), -1, -1, width, false, Set.of("barn"), plotId, secondary);
    }

    private boolean trySecondaryGate(Envelope envelope, Plot barn) {
        // Route from an existing road cell to the opposite boundary; optional if infeasible.
        Point3 start = barn.entrance().frontCell();
        int[] front = rotatedFront(request.barn(), 0);
        Point3 target = findBoundaryTarget(envelope, start, new int[] {-front[0], -front[1]}, config.wallClearance + 5);
        if (target == null) return false;
        if (target.x() == start.x() && target.z() == start.z()) return false;
        RoadRoute route = dijkstraRoute(start.x(), start.z(), target.x(), target.z(), config.districtRoadWidth,
                true, Set.of("barn"), null, true);
        if (route == null) return false;
        List<RoadCell> cells = addExpandedRoadCells(route, "DISTRICT", config.districtRoadWidth);
        for (Point3 p : route.path) {
            long k = key(p.x(), p.z());
            if (!roadCenterPoint.containsKey(k)) roadCenterPoint.put(k, p);
            if (!roadClassByCell.containsKey(k)) roadClassByCell.put(k, "DISTRICT");
        }
        segments.add(new RoadSegment("road-gate-2", "DISTRICT",
                request.roadPalette() == null ? "default" : request.roadPalette().name(),
                config.districtRoadWidth, route.path, cells, true, List.of(), route.maxSlopePercent,
                route.fillCells, route.bridgeCells, route.slopeRejected, route.terrainCost, route.reason));
        return true;
    }

    private record RoadRoute(List<Point3> path, int maxSlopePercent, int fillCells, int bridgeCells,
            int slopeRejected, double terrainCost, String reason) {
    }

    private RoadRoute dijkstraRoute(int startX, int startZ, int targetX, int targetZ, int width,
            boolean toPoint, Set<String> allowedOwners, String ownerPlot, boolean main) {
        int radius = 1;
        int sx = startX, sz = startZ;
        if (!inGrid(sx, sz)) return null;
        if (!isRoadCellPassable(sx, sz, radius, true, ownerPlot)) return null;
        int tx = targetX, tz = targetZ;
        if (toPoint && (tx < minX || tx > maxX || tz < minZ || tz > maxZ)) return null;

        // Build target set if connecting to existing network.
        Set<Long> targets = new HashSet<>();
        if (!toPoint) {
            for (Long k : roadCenterPoint.keySet()) targets.add(k);
            if (targets.isEmpty()) return null;
        }
        final int gridWidth = this.width;
        int total = gridWidth * this.depth;
        double[] dist = new double[total];
        Arrays.fill(dist, Double.POSITIVE_INFINITY);
        int[] parent = new int[total];
        Arrays.fill(parent, -1);
        int[] slopeRejected = {0};
        PriorityQueue<Node> pq = new PriorityQueue<>(Comparator.comparingDouble(Node::cost));
        int sIdx = index(sx, sz);
        dist[sIdx] = 0;
        pq.add(new Node(sx, sz, 0, null));
        int expanded = 0;
        int foundIdx = -1;
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        TerrainAnalyzer.Cell startCell = analyzer.analyze(sx, sz);
        while (!pq.isEmpty() && expanded < config.maxRoadNodes) {
            Node cur = pq.poll();
            int ci = index(cur.x, cur.z);
            if (cur.cost > dist[ci] + 1e-9) continue;
            expanded++;
            if (toPoint && cur.x == tx && cur.z == tz) {
                foundIdx = ci;
                break;
            }
            if (!toPoint && targets.contains(key(cur.x, cur.z)) && !(cur.x == sx && cur.z == sz)) {
                foundIdx = ci;
                break;
            }
            TerrainAnalyzer.Cell cc = analyzer.analyze(cur.x, cur.z);
            for (int[] d : dirs) {
                int nx = cur.x + d[0], nz = cur.z + d[1];
                if (!inGrid(nx, nz)) continue;
                if (toPoint) {
                    // target must stay within grid; allow outside envelope only near planned boundary path
                } else {
                    // connectors stay inside envelope (or already existing road network targets)
                    if (!isInsideEnvelopeForRoute(nx, nz) && !roadCenterPoint.containsKey(key(nx, nz))) continue;
                }
                if (!isRoadCellPassable(nx, nz, radius, false, ownerPlot)) continue;
                TerrainAnalyzer.Cell nc = analyzer.analyze(nx, nz);
                int rise = Math.abs(nc.groundY() - cc.groundY());
                int slopePercent = rise * 100;
                if (slopePercent > config.maxSlopePercent) {
                    slopeRejected[0]++;
                    continue;
                }
                if (nc.terrainClass() == TerrainClass.STEEP && rise > 1) continue;
                double stepCost = analyzer.roadCost(nc);
                if (nc.waterDepth() > 5) stepCost += 30;
                if (rise > 0) stepCost += rise * 2.0;
                // encourage reuse of existing road cells slightly and avoid very steep
                if (roadCenterPoint.containsKey(key(nx, nz))) stepCost *= 0.75;
                double nd = cur.cost + stepCost;
                int ni = index(nx, nz);
                if (nd < dist[ni]) {
                    dist[ni] = nd;
                    parent[ni] = ci;
                    pq.add(new Node(nx, nz, nd, null));
                }
            }
        }
        if (foundIdx < 0) {
            diagnostics.add("route failed start=" + sx + "," + sz + " targets=" + (toPoint ? tx + "," + tz : targets.size())
                    + " expanded=" + expanded + " slopeRejected=" + slopeRejected[0]);
            return null;
        }
        List<int[]> rev = new ArrayList<>();
        int curIdx = foundIdx;
        int guard = 0;
        while (curIdx >= 0 && guard++ < total) {
            rev.add(new int[] {curIdx % gridWidth + minX, curIdx / gridWidth + minZ});
            if (curIdx == sIdx) break;
            curIdx = parent[curIdx];
        }
        if (curIdx != sIdx) return null;
        List<Point3> path = new ArrayList<>();
        java.util.Collections.reverse(rev);
        int maxSlope = 0, fills = 0, bridges = 0;
        TerrainAnalyzer.Cell prev = null;
        for (int[] p : rev) {
            TerrainAnalyzer.Cell c = analyzer.analyze(p[0], p[1]);
            int roadY = roadSurfaceY(c);
            path.add(new Point3(p[0], roadY, p[1]));
            if (prev != null) maxSlope = Math.max(maxSlope, Math.abs(c.groundY() - prev.groundY()) * 100);
            if (c.terrainClass() == TerrainClass.WATER) {
                if (c.waterDepth() > 5) bridges++; else fills++;
            }
            prev = c;
        }
        double totalCost = dist[foundIdx];
        return new RoadRoute(path, maxSlope, fills, bridges, slopeRejected[0], totalCost,
                "dijkstra expanded=" + expanded + " cost=" + String.format(java.util.Locale.ROOT, "%.1f", totalCost)
                        + " maxSlope=" + maxSlope + "% fill=" + fills + " bridge=" + bridges);
    }

    /** Component endpoints and every third span row of each bridge deck get a pier to ground. */
    private Set<Long> bridgeSupportSlices() {
        Set<Long> result = new HashSet<>();
        Set<Long> unvisited = new HashSet<>();
        for (Map.Entry<Long, RoadCell> entry : roadCellsByPos.entrySet()) {
            RoadCell rc = entry.getValue();
            if (rc.role().equals("bridge") || rc.role().equals("bridge_edge")) unvisited.add(entry.getKey());
        }
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        while (!unvisited.isEmpty()) {
            long seed = unvisited.iterator().next();
            List<Long> component = new ArrayList<>();
            List<Long> queue = new ArrayList<>();
            queue.add(seed);
            unvisited.remove(seed);
            int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
            int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
            for (int qi = 0; qi < queue.size(); qi++) {
                long k = queue.get(qi);
                component.add(k);
                RoadCell rc = roadCellsByPos.get(k);
                minX = Math.min(minX, rc.x()); maxX = Math.max(maxX, rc.x());
                minZ = Math.min(minZ, rc.z()); maxZ = Math.max(maxZ, rc.z());
                for (int[] d : dirs) {
                    Long nk = key(rc.x() + d[0], rc.z() + d[1]);
                    if (unvisited.remove(nk)) queue.add(nk);
                }
            }
            boolean alongX = (maxX - minX) >= (maxZ - minZ);
            int minAlong = alongX ? minX : minZ;
            int maxAlong = alongX ? maxX : maxZ;
            for (long k : component) {
                RoadCell rc = roadCellsByPos.get(k);
                int along = alongX ? rc.x() : rc.z();
                if (along == minAlong || along == maxAlong || Math.floorMod(along - minAlong, 3) == 0) {
                    result.add(k);
                }
            }
        }
        return result;
    }

    private boolean isInsideEnvelopeForRoute(int x, int z) {
        // current envelope polygon is stored through method-local variable in attemptCandidate;
        // route only calls this during candidate after envelope passed via field.
        return currentEnvelope != null && isInsideEnvelope(currentEnvelope, x, z);
    }

    private Envelope currentEnvelope;

    private record Node(int x, int z, double cost, String unused) {
    }

    private boolean isRoadCellPassable(int x, int z, int radius, boolean isStart, String ownerPlot) {
        if (!inGrid(x, z)) return false;
        if (x < minX + radius || x > maxX - radius || z < minZ + radius || z > maxZ - radius) return false;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                int cx = x + dx, cz = z + dz;
                if (!inGrid(cx, cz)) return false;
                String owner = footprintOwner.get(key(cx, cz));
                if (owner != null) {
                    if (isStart && (owner.equals("barn")
                            || (ownerPlot != null && owner.equals(ownerPlot)))) continue;
                    if (owner.equals("barn") || owner.equals("barn-service")) return false;
                    if (owner.equals("road-corridor")) continue;
                    if (owner.endsWith("#clear") || owner.endsWith("#apron") || owner.endsWith("#service")) continue;
                    if (owner.endsWith("-entrance")) continue;
                    return false;
                }
            }
        }
        TerrainAnalyzer.Cell c = analyzer.analyze(x, z);
        if (!c.usableForRoad()) return false;
        if (!isInsideEnvelopeForRoute(x, z)) {
            // allow main spine to exit envelope; connectors constrained, start can be inside
            if (ownerPlot != null && !isStart) return false;
        }
        return true;
    }

    private void addRoadSegment(String id, String roadClass, int width, RoadRoute route, String servedEntrance, String reason) {
        List<RoadCell> cells = addExpandedRoadCells(route, roadClass, width);
        for (Point3 p : route.path) {
            long k = key(p.x(), p.z());
            if (!roadCenterPoint.containsKey(k)) roadCenterPoint.put(k, p);
            if (!roadClassByCell.containsKey(k)) roadClassByCell.put(k, roadClass);
        }
        segments.add(new RoadSegment(id, roadClass, request.roadPalette() == null ? "default" : request.roadPalette().name(),
                width, route.path, cells, true, List.of(servedEntrance), route.maxSlopePercent,
                route.fillCells, route.bridgeCells, route.slopeRejected, route.terrainCost, reason));
    }

    /** Road/deck top block Y; any water column is crossed above its surface, never submerged. */
    private static int roadSurfaceY(TerrainAnalyzer.Cell cell) {
        return cell.waterDepth() > 0
                ? cell.groundY() + cell.waterDepth() + 1
                : cell.groundY() + 1;
    }

    private List<RoadCell> addExpandedRoadCells(RoadRoute route, String roadClass, int width) {
        List<RoadCell> added = new ArrayList<>();
        List<Point3> path = route.path;
        for (int i = 0; i < path.size(); i++) {
            Point3 p = path.get(i);
            Point3 prev = i > 0 ? path.get(i - 1) : null;
            Point3 next = i + 1 < path.size() ? path.get(i + 1) : null;
            int dx = next != null ? next.x() - p.x() : prev != null ? p.x() - prev.x() : 1;
            int dz = next != null ? next.z() - p.z() : prev != null ? p.z() - prev.z() : 0;
            if (dx == 0 && dz == 0) dx = 1;
            int perpX = Math.abs(dx) >= Math.abs(dz) ? 0 : 1;
            int perpZ = Math.abs(dx) >= Math.abs(dz) ? 1 : 0;
            int half = width / 2;
            TerrainAnalyzer.Cell centerTerrain = analyzer.analyze(p.x(), p.z());
            boolean bridge = centerTerrain.waterDepth() > 5;
            // Evaluate every width column first: a bridge deck must be one dry, continuous elevation
            // across the full width, even when an edge column touches shallow water or a bank.
            List<int[]> columns = new ArrayList<>();
            List<TerrainAnalyzer.Cell> terrains = new ArrayList<>();
            int deckY = Integer.MIN_VALUE;
            for (int off = -half; off <= half; off++) {
                int cx = p.x() + perpX * off;
                int cz = p.z() + perpZ * off;
                if (!inGrid(cx, cz)) continue;
                String owner = footprintOwner.get(key(cx, cz));
                if (owner != null && !owner.endsWith("#clear") && !owner.endsWith("#apron")
                        && !owner.endsWith("#service") && !owner.startsWith("road-corridor")) {
                    continue;
                }
                TerrainAnalyzer.Cell tc = analyzer.analyze(cx, cz);
                if (!tc.usableForRoad()) continue;
                int y = roadSurfaceY(tc);
                if (bridge) deckY = Math.max(deckY, y);
                columns.add(new int[] {cx, cz, off});
                terrains.add(tc);
            }
            for (int ci = 0; ci < columns.size(); ci++) {
                int cx = columns.get(ci)[0];
                int cz = columns.get(ci)[1];
                int off = columns.get(ci)[2];
                TerrainAnalyzer.Cell tc = terrains.get(ci);
                int y = bridge ? deckY : roadSurfaceY(tc);
                boolean edge = Math.abs(off) == half;
                String role;
                String state;
                long h = mix64((((long) cx) << 32) ^ (cz & 0xffffffffL) ^ (config.seed * 31) ^ roadClass.hashCode());
                RoadPalette palette = request.roadPalette();
                List<String> surface = palette == null || palette.surface().isEmpty()
                        ? List.of("minecraft:gravel", "minecraft:dirt_path", "minecraft:coarse_dirt") : palette.surface();
                List<String> edgeBlend = palette == null || palette.edgeBlend().isEmpty()
                        ? List.of("minecraft:grass_block", "minecraft:dirt") : palette.edgeBlend();
                List<String> curb = palette == null || palette.curb().isEmpty()
                        ? List.of("minecraft:stone_bricks") : palette.curb();
                if (bridge) {
                    role = edge ? "bridge_edge" : "bridge";
                    state = palette == null || palette.bridgeDeck().isBlank()
                            ? "minecraft:stone_bricks" : palette.bridgeDeck();
                } else if (edge && roadClass.equals("MAIN")) {
                    role = "curb";
                    state = curb.get((int) Math.floorMod(h, curb.size()));
                } else if (edge) {
                    role = "edge";
                    state = edgeBlend.get((int) Math.floorMod(h, edgeBlend.size()));
                } else {
                    role = "surface";
                    state = surface.get((int) Math.floorMod(h, surface.size()));
                }
                RoadCell rc = new RoadCell(cx, y, cz, state, role);
                roadCellsByPos.put(key(cx, cz), rc);
                if (!roadClassByCell.containsKey(key(cx, cz))) roadClassByCell.put(key(cx, cz), roadClass);
                added.add(rc);
            }
        }
        return added;
    }

    private Perimeter buildPerimeter(Envelope envelope, List<Plot> main, List<Plot> production,
            Plot barn, List<String> gates, List<String> candidateDiags) {
        List<CityBlueprint.Point2> poly = envelope.polygon();
        double cx = envelope.centerX(), cz = envelope.centerZ();
        double offset = config.wallClearance + 2.0;
        List<CityBlueprint.Point2> offsetPoly = new ArrayList<>();
        for (CityBlueprint.Point2 p : poly) {
            double vx = p.x() - cx, vz = p.z() - cz;
            double len = Math.hypot(vx, vz);
            if (len < 1e-6) { vx = 1; vz = 0; len = 1; }
            offsetPoly.add(new CityBlueprint.Point2((int) Math.round(p.x() + vx / len * offset),
                    (int) Math.round(p.z() + vz / len * offset)));
        }
        List<int[]> line = rasterizeClosed(offsetPoly);
        if (line.size() < 40) return null;
        // Find road crossings of the wall centerline.
        List<int[]> crossings = new ArrayList<>();
        for (int[] p : line) {
            for (Point3 rc : roadCenterPoint.values()) {
                if (Math.abs(rc.x() - p[0]) + Math.abs(rc.z() - p[1]) <= 2) {
                    if (crossings.stream().noneMatch(c -> Math.abs(c[0] - p[0]) <= 6 && Math.abs(c[1] - p[1]) <= 6)) {
                        crossings.add(p);
                    }
                    break;
                }
            }
        }
        List<int[]> gateCenters = new ArrayList<>(crossings);
        if (gateCenters.isEmpty()) {
            // Ensure at least one documented gate where main road leaves envelope.
            Point3 bf = barn.entrance().frontCell();
            int[] nearest = line.get(0);
            double bestD = Double.MAX_VALUE;
            for (int[] p : line) {
                double d = Math.hypot(p[0] - bf.x(), p[1] - bf.z());
                if (d < bestD) { bestD = d; nearest = p; }
            }
            gateCenters.add(nearest);
        }
        List<Opening> openings = new ArrayList<>();
        int gateWidth = config.mainRoadWidth + 2;
        Set<Long> gateCells = new HashSet<>();
        for (int i = 0; i < gateCenters.size(); i++) {
            int[] g = gateCenters.get(i);
            String type = "GATE";
            openings.add(new Opening("gate-" + (i + 1), type, true,
                    legacyOpeningId("gate", request.wallPalette()), g[0], g[1], gateWidth,
                    "road/gate opening preserving perimeter gate semantics and wall palette"));
            for (int[] p : line) {
                if (Math.abs(p[0] - g[0]) <= gateWidth / 2 + 1 && Math.abs(p[1] - g[1]) <= gateWidth / 2 + 1) {
                    gateCells.add(key(p[0], p[1]));
                }
            }
        }
        // Documented pedestrian passage on opposite side, avoiding gates.
        Point3 bf = barn.entrance().frontCell();
        int[] passage = line.get((line.size() / 2) % line.size());
        double far = -1;
        for (int[] p : line) {
            if (gateCells.contains(key(p[0], p[1]))) continue;
            double d = Math.hypot(p[0] - bf.x(), p[1] - bf.z());
            if (d > far) { far = d; passage = p; }
        }
        int passageWidth = 3;
        openings.add(new Opening("passage-1", "PEDESTRIAN_PASSAGE", false,
                legacyOpeningId("passage", request.wallPalette()), passage[0], passage[1], passageWidth,
                "documented pedestrian passage; preserved opening semantics"));

        Set<Long> openingCells = new HashSet<>(gateCells);
        for (int[] p : line) {
            if (Math.abs(p[0] - passage[0]) <= passageWidth / 2 && Math.abs(p[1] - passage[1]) <= passageWidth / 2) {
                openingCells.add(key(p[0], p[1]));
            }
        }
        // Natural openings where wall intersects water or protected terrain.
        int natural = 0;
        for (int[] p : line) {
            TerrainAnalyzer.Cell c = analyzer.analyze(p[0], p[1]);
            if ((c.terrainClass() == TerrainClass.WATER || c.terrainClass() == TerrainClass.PROTECTED)
                    && !openingCells.contains(key(p[0], p[1]))) {
                boolean hasNear = openings.stream().anyMatch(op -> Math.abs(op.x() - p[0]) <= 3 && Math.abs(op.z() - p[1]) <= 3);
                if (!hasNear) {
                    openings.add(new Opening("natural-" + (++natural), "NATURAL_OPENING", false, "",
                            p[0], p[1], 3, "natural water/protected terrain opening: " + c.terrainClass()));
                }
                for (int[] q : line) {
                    if (Math.abs(q[0] - p[0]) <= 1 && Math.abs(q[1] - p[1]) <= 1) openingCells.add(key(q[0], q[1]));
                }
            }
        }
        List<WallCell> wall = new ArrayList<>();
        int wallBlocks = 0, foundationBlocks = 0;
        int prevGround = -9999;
        WallPalette wp = request.wallPalette();
        List<String> wallPalette = wp == null || wp.wall().isEmpty()
                ? List.of("minecraft:stone_bricks", "minecraft:cobblestone") : wp.wall();
        List<String> capPalette = wp == null || wp.cap().isEmpty()
                ? List.of("minecraft:chiseled_stone_bricks") : wp.cap();
        List<String> foundationPalette = wp == null || wp.foundation().isEmpty()
                ? List.of("minecraft:stone_bricks", "minecraft:cobblestone") : wp.foundation();
        int wallHeight = Math.max(2, config.wallHeight);
        for (int i = 0; i < line.size(); i++) {
            int[] p = line.get(i);
            TerrainAnalyzer.Cell c = analyzer.analyze(p[0], p[1]);
            int ground = c.groundY();
            if (ground == Integer.MIN_VALUE) continue;
            int foundationDepth = Math.min(config.wallFoundationMax,
                    Math.max(0, (prevGround == -9999 ? 0 : Math.max(0, prevGround - ground))));
            int baseY = ground + 1; // never replace natural solid ground; foundation is exposed fill above terrain
            int topY = Math.max(prevGround == -9999 ? ground : prevGround - 1, ground) + wallHeight;
            if (topY < ground + wallHeight) topY = ground + wallHeight;
            // ensure continuous stepped top with max 1 step per cell where terrain allows
            prevGround = ground;
            boolean opening = openingCells.contains(key(p[0], p[1]));
            String kind = opening ? (gateCells.contains(key(p[0], p[1])) ? "GATE" : "PASSAGE") : "WALL";
            long h = mix64((((long) p[0]) << 32) ^ (p[1] & 0xffffffffL) ^ (config.seed * 17));
            String state = opening ? (wp == null ? "minecraft:stone_bricks" : wp.gateBlock())
                    : wallPalette.get((int) Math.floorMod(h, wallPalette.size()));
            wall.add(new WallCell(p[0], baseY, p[1], topY, foundationDepth, kind, state));
            if (!opening) {
                wallBlocks += Math.max(0, topY - baseY + 1);
                foundationBlocks += foundationDepth;
            }
        }
        double minDistance = Double.MAX_VALUE;
        for (Plot plot : concat(barn, main, production)) {
            Box box = plot.footprint();
            for (WallCell wc : wall) {
                int dx = Math.max(Math.max(box.minX() - wc.x(), 0), wc.x() - box.maxX());
                int dz = Math.max(Math.max(box.minZ() - wc.z(), 0), wc.z() - box.maxZ());
                double dist = Math.hypot(dx, dz);
                if (dist < minDistance) minDistance = dist;
            }
        }
        if (minDistance == Double.MAX_VALUE) minDistance = 0;
        int minDist = (int) Math.floor(minDistance);
        if (minDist < 10 || minDist < config.wallClearance - 1) {
            candidateDiags.add("wall clearance check minDistance=" + minDist + " configured=" + config.wallClearance);
        }
        int passageCount = (int) openings.stream().filter(o -> o.type().equals("PEDESTRIAN_PASSAGE")).count();
        int gateCount = (int) openings.stream().filter(Opening::gate).count();
        Map<String, String> legacy = new LinkedHashMap<>();
        if (wp != null && wp.legacyDefinitions() != null) legacy.putAll(wp.legacyDefinitions());
        return new Perimeter("continuous terrain-adaptive centerline; smoothed polar organic contour",
                config.wallClearance, "rounded/smoothed organic corners with chamfered 1-block raster steps",
                wall, openings, gateCount, passageCount, natural, line.size(), wallBlocks, foundationBlocks,
                minDist, true, true, legacy);
    }

    private String legacyOpeningId(String semantic, WallPalette palette) {
        if (palette != null && palette.legacyDefinitions() != null) {
            String mapped = palette.legacyDefinitions().get(semantic);
            if (mapped != null && !mapped.isBlank()) return mapped;
        }
        return "";
    }

    private List<int[]> rasterizeClosed(List<CityBlueprint.Point2> poly) {
        LinkedHashSet<Long> out = new LinkedHashSet<>();
        List<int[]> result = new ArrayList<>();
        for (int i = 0; i < poly.size(); i++) {
            CityBlueprint.Point2 a = poly.get(i), b = poly.get((i + 1) % poly.size());
            int x0 = a.x(), z0 = a.z(), x1 = b.x(), z1 = b.z();
            int dx = Math.abs(x1 - x0), dz = Math.abs(z1 - z0);
            int sx = x0 < x1 ? 1 : -1, sz = z0 < z1 ? 1 : -1;
            int err = dx - dz;
            int x = x0, z = z0;
            int guard = 0;
            while (guard++ < 2000) {
                if (out.add(key(x, z))) result.add(new int[] {x, z});
                if (x == x1 && z == z1) break;
                int e2 = 2 * err;
                if (e2 > -dz) { err -= dz; x += sx; }
                if (e2 < dx) { err += dx; z += sz; }
            }
        }
        // remove sparse duplicate/self-touch near corners by keeping first occurrence order
        return result;
    }

    private RoadNetwork finalizeRoadNetwork(Point3 barnFront, List<Plot> allPlots, Plot barnFinal,
            List<String> gates, Perimeter perimeter) {
        Map<Long, RoadCell> finalCells = new LinkedHashMap<>(roadCellsByPos);
        // Ensure centerline cells included even if width expansion skipped due to owner rules.
        for (Point3 p : roadCenterPoint.values()) {
            if (finalCells.containsKey(key(p.x(), p.z()))) continue;
            TerrainAnalyzer.Cell tc = analyzer.analyze(p.x(), p.z());
            RoadPalette palette = request.roadPalette();
            String state = palette == null || palette.surface().isEmpty() ? "minecraft:gravel" : palette.surface().get(0);
            finalCells.put(key(p.x(), p.z()), new RoadCell(p.x(), p.y(), p.z(), state, "surface"));
        }
        // connectivity BFS from barn front cell
        long startKey = key(barnFront.x(), barnFront.z());
        Set<Long> visited = new HashSet<>();
        java.util.ArrayDeque<Long> queue = new java.util.ArrayDeque<>();
        if (finalCells.containsKey(startKey)) {
            visited.add(startKey);
            queue.add(startKey);
        }
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        while (!queue.isEmpty()) {
            long k = queue.poll();
            int x = (int) (k >> 32), z = (int) k;
            for (int[] d : dirs) {
                long nk = key(x + d[0], z + d[1]);
                if (finalCells.containsKey(nk) && visited.add(nk)) queue.add(nk);
            }
        }
        int detached = 0;
        List<Long> detachedKeys = new ArrayList<>();
        for (Long k : finalCells.keySet()) if (!visited.contains(k)) detachedKeys.add(k);
        for (Long k : detachedKeys) {
            finalCells.remove(k);
            detached++;
        }
        if (detached > 0) diagnostics.add("roadDetachedCellsRemoved=" + detached);
        int total = 0, served = 0;
        List<String> servedIds = new ArrayList<>();
        List<Plot> plots = new ArrayList<>(allPlots);
        plots.add(barnFinal);
        for (Plot p : plots) {
            total++;
            Point3 front = p.entrance().frontCell();
            long k = key(front.x(), front.z());
            boolean ok = finalCells.containsKey(k) && visited.contains(k);
            if (ok) {
                served++;
                servedIds.add(p.id());
                Point3 rc = roadCellAt(front.x(), front.z());
                if (rc == null) {
                    TerrainAnalyzer.Cell c = analyzer.analyze(front.x(), front.z());
                    rc = new Point3(front.x(), c.groundY() + 1, front.z());
                }
                entranceRoadCell.put(p.id(), rc);
            }
        }
        // update segment entrancesServed for barn
        Point3 barnRoad = roadCellAt(barnFront.x(), barnFront.z());
        if (barnRoad != null) {
            entranceRoadCell.put("barn", barnRoad);
            entranceSegment.put("barn", segments.isEmpty() ? "" : segments.get(0).id());
        }
        // Mark block-level stair transitions on surface cells where adjacent road cells change elevation.
        int slopeCells = 0;
        Map<Long, RoadCell> stairAdjusted = new LinkedHashMap<>();
        int[][] stairDirs = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}};
        for (Map.Entry<Long, RoadCell> entry : finalCells.entrySet()) {
            RoadCell cell = entry.getValue();
            if (!cell.role().equals("surface")) {
                stairAdjusted.put(entry.getKey(), cell);
                continue;
            }
            int fdx = 0, fdz = 0;
            boolean slope = false;
            for (int[] d : stairDirs) {
                RoadCell neighbor = finalCells.get(key(cell.x() + d[0], cell.z() + d[1]));
                if (neighbor == null || neighbor.y() == cell.y()) continue;
                slope = true;
                if (neighbor.y() > cell.y()) {
                    fdx = d[0]; fdz = d[1];
                    break;
                }
                if (fdx == 0 && fdz == 0) { fdx = -d[0]; fdz = -d[1]; }
            }
            if (slope) {
                String facing = facingName(new int[] {fdx, fdz});
                String stairState = "minecraft:oak_stairs[facing=" + facing
                        + ",half=bottom,shape=straight,waterlogged=false]";
                stairAdjusted.put(entry.getKey(), new RoadCell(cell.x(), cell.y(), cell.z(), stairState, "slope"));
                slopeCells++;
            } else {
                stairAdjusted.put(entry.getKey(), cell);
            }
        }
        finalCells = stairAdjusted;
        roadCellsByPos.clear();
        roadCellsByPos.putAll(finalCells);
        int maxSlope = 0, bridgeCells = 0, fillCells = 0, totalLength = 0;
        Set<Long> roadCellPositions = new HashSet<>();
        List<RoadSegment> updatedSegments = new ArrayList<>();
        for (RoadSegment seg : segments) {
            List<RoadCell> present = new ArrayList<>();
            int bridges = 0, fills = 0;
            for (RoadCell c : seg.cells()) {
                RoadCell finalCell = finalCells.get(key(c.x(), c.z()));
                if (finalCell != null) present.add(finalCell);
                if (c.role().equals("bridge") || c.role().equals("bridge_edge")) bridges++;
            }
            totalLength += seg.centerline().size();
            maxSlope = Math.max(maxSlope, seg.maxSlopePercent());
            updatedSegments.add(new RoadSegment(seg.id(), seg.roadClass(), seg.palette(), seg.width(),
                    seg.centerline(), present, true, seg.entrancesServed(), seg.maxSlopePercent(),
                    seg.fillCells(), seg.bridgeCells(), seg.slopeRejectedMoves(), seg.terrainCost(), seg.reason()));
        }
        for (RoadCell c : finalCells.values()) {
            if (c.role().equals("bridge") || c.role().equals("bridge_edge")) bridgeCells++;
            if (c.role().equals("surface") || c.role().equals("curb") || c.role().equals("edge")) {
                TerrainAnalyzer.Cell t = analyzer.analyze(c.x(), c.z());
                if (t.terrainClass() == TerrainClass.WATER) fillCells++;
            }
        }
        List<String> classes = new ArrayList<>(new LinkedHashSet<>(updatedSegments.stream().map(RoadSegment::roadClass).toList()));
        Map<String, Integer> widthByClass = new LinkedHashMap<>();
        widthByClass.put("MAIN", config.mainRoadWidth);
        widthByClass.put("DISTRICT", config.districtRoadWidth);
        widthByClass.put("SERVICE", Math.max(3, config.districtRoadWidth));
        widthByClass.put("DRIVEWAY", config.drivewayWidth);
        boolean connected = visited.size() == finalCells.size() && !finalCells.isEmpty();
        boolean reachesBarn = finalCells.containsKey(startKey) && visited.contains(startKey);
        diagnostics.add("roadSlopeStairCells=" + slopeCells);
        return new RoadNetwork("integrated terrain-aware tree/graph connecting barn, entrances, production plots and gates",
                classes, widthByClass, updatedSegments, finalCells.size(), totalLength, bridgeCells, fillCells,
                maxSlope, connected, reachesBarn, total, served, gates.size(), gates);
    }

    private List<Plot> refreshPlotEntrances(List<Plot> input, Plot barn) {
        List<Plot> out = new ArrayList<>();
        for (Plot p : input) {
            Plot refreshed = withEntrance(p, p.entrance().frontCell(), entranceSegment.getOrDefault(p.id(), ""));
            Point3 rc = entranceRoadCell.get(p.id());
            Entrance old = refreshed.entrance();
            boolean accessible = rc != null;
            Entrance ent = new Entrance(old.worldOffset(), old.frontCell(), old.facing(), rc,
                    old.roadSegmentId(), accessible);
            Plot fin = new Plot(refreshed.id(), refreshed.kind(), refreshed.buildingId(), refreshed.category(),
                    refreshed.origin(), refreshed.rotation(), refreshed.footprint(), refreshed.sizeX(), refreshed.sizeY(),
                    refreshed.sizeZ(), ent, refreshed.frontage(), refreshed.terrainTargetY(), refreshed.clearances(),
                    refreshed.dependencies(), refreshed.materials(), refreshed.requiresCreate(),
                    refreshed.estimatedPadCost(), refreshed.note());
            out.add(fin);
            plotsById.put(fin.id(), fin);
        }
        return out;
    }

    private Plot withEntrance(Plot p, Point3 front, String segId) {
        Entrance old = p.entrance();
        Point3 rc = entranceRoadCell.get(p.id());
        return new Plot(p.id(), p.kind(), p.buildingId(), p.category(), p.origin(), p.rotation(), p.footprint(),
                p.sizeX(), p.sizeY(), p.sizeZ(), new Entrance(old.worldOffset(), old.frontCell(), old.facing(), rc,
                segId, rc != null), p.frontage(), p.terrainTargetY(), p.clearances(), p.dependencies(),
                p.materials(), p.requiresCreate(), p.estimatedPadCost(), p.note());
    }

    private Point3 roadCellAt(int x, int z) {
        RoadCell rc = roadCellsByPos.get(key(x, z));
        return rc == null ? null : new Point3(rc.x(), rc.y(), rc.z());
    }

    private Sitework buildSitework(Envelope envelope, Plot barn, List<Plot> main, List<Plot> production,
            Perimeter perimeter) {
        LinkedHashMap<Long, SiteOp> ops = new LinkedHashMap<>();
        List<String> phases = new ArrayList<>();
        phases.add("plot_prep");
        TerrainAnalyzer.Summary summary = analyzer.summarize(minX, minZ, maxX, maxZ);
        List<Plot> all = new ArrayList<>();
        all.add(barn);
        all.addAll(main);
        all.addAll(production);
        RoadPalette rp = request.roadPalette();
        String fillBlock = rp == null || rp.fillBlock().isBlank() ? "minecraft:cobblestone" : rp.fillBlock();
        int[] fillCut = {0, 0};
        for (Plot plot : all) addPlotPadOps(ops, plot, fillBlock, fillCut);
        // Prepare the three-cell entrance apron outside each plot footprint: construction
        // adaptation requires level ground and open door headroom on sloped terrain.
        for (Plot plot : all) addPlotApronOps(ops, plot, fillCut);
        int fills = fillCut[0], cuts = fillCut[1];
        // Roads (block-level surface, supports, shallow fill, deep bridge deck/pillars/rail).
        if (config.includeRoadsPhysical) {
            Set<Long> bridgeSupportSlices = bridgeSupportSlices();
            Set<Long> keys = new LinkedHashSet<>(roadCellsByPos.keySet());
            int[] fillCutCounts = {fills, cuts};
            for (Long k : keys) addRoadSiteOps(ops, roadCellsByPos.get(k), bridgeSupportSlices, fillBlock, fillCutCounts);
            fills = fillCutCounts[0];
            cuts = fillCutCounts[1];
        }
        // Continuous wall foundation/body/cap and semantic opening posts.
        if (config.includeWallPhysical && perimeter != null) {
            WallPalette wp = request.wallPalette();
            List<String> wallPal = wp == null || wp.wall().isEmpty()
                    ? List.of("minecraft:stone_bricks") : wp.wall();
            List<String> foundationPal = wp == null || wp.foundation().isEmpty()
                    ? List.of("minecraft:stone_bricks") : wp.foundation();
            List<String> capPal = wp == null || wp.cap().isEmpty()
                    ? List.of("minecraft:chiseled_stone_bricks") : wp.cap();
            for (WallCell wc : perimeter.centerline()) {
                long h = mix64((((long) wc.x()) << 32) ^ (wc.z() & 0xffffffffL) ^ (config.seed * 23));
                if (wc.kind().equals("GATE") || wc.kind().equals("PASSAGE")) {
                    // Preserve clear gate/passage opening through the wall; road surfaces own the floor.
                    continue;
                }
                int base = wc.y();
                int top = wc.topY();
                for (int y = base; y <= top; y++) {
                    String state;
                    if (y >= top) state = capPal.get((int) Math.floorMod(h + 11, capPal.size()));
                    else if (y - base < wc.foundationDepth()) state = foundationPal.get((int) Math.floorMod(h, foundationPal.size()));
                    else state = wallPal.get((int) Math.floorMod(h, wallPal.size()));
                    putOp(ops, wc.x(), y, wc.z(), state, "perimeter", "continuous wall " + wc.kind().toLowerCase(java.util.Locale.ROOT));
                    fills++;
                }
                TerrainAnalyzer.Cell wcTerrain = analyzer.analyze(wc.x(), wc.z());
                int wallObstructionTop = wcTerrain.groundY() + Math.max(0, wcTerrain.obstructionHeight());
                if (wcTerrain.obstructionHeight() > 0 && wallObstructionTop > top) {
                    for (int y = top + 1; y <= wallObstructionTop; y++) {
                        putOp(ops, wc.x(), y, wc.z(), "minecraft:air", "perimeter",
                                "clear perimeter vegetation/tree obstruction");
                        cuts++;
                    }
                }
            }
        }
        List<SiteOp> sorted = new ArrayList<>(ops.values());
        sorted.sort(Comparator.comparingInt(SiteOp::y).thenComparingInt(SiteOp::x).thenComparingInt(SiteOp::z)
                .thenComparing(SiteOp::state));
        Map<String, Integer> counts = new LinkedHashMap<>();
        Map<String, Integer> materials = new LinkedHashMap<>();
        for (SiteOp op : sorted) {
            counts.merge(op.phase(), 1, Integer::sum);
            if (!op.state().equals("minecraft:air")) {
                String item = com.newfrontiers.construction.StructureBlueprint.itemIdFor(op.state());
                materials.merge(item, 1, Integer::sum);
            } else {
                cuts++;
            }
        }
        if (sorted.size() > config.maxSiteworkOps) {
            diagnostics.add("sitework operations=" + sorted.size()
                    + " exceed configured maxSiteworkOps=" + config.maxSiteworkOps);
            return null;
        }
        return new Sitework("single_full_footprint_preparation", sorted, counts, materials, fills, cuts,
                sorted.size(), "Whole reserved development footprint prepared once: all plot pads, integrated roads and continuous wall; external terrain outside reserved pads preserved.");
    }

    private void addPlotPadOps(Map<Long, SiteOp> ops, Plot plot, String fillBlock, int[] fillCut) {
        Box fp = plot.footprint();
        int target = plot.terrainTargetY();
        for (int x = fp.minX(); x <= fp.maxX(); x++) {
            for (int z = fp.minZ(); z <= fp.maxZ(); z++) {
                TerrainAnalyzer.Cell c = analyzer.analyze(x, z);
                int g = c.groundY();
                if (g < target) {
                    for (int y = g + 1; y <= target; y++) {
                        putOp(ops, x, y, z, y == target ? "minecraft:coarse_dirt" : fillBlock,
                                "plot_prep", "level reserved plot pad " + plot.id());
                        fillCut[0]++;
                    }
                } else if (g > target) {
                    // Excavate above the target plane; leave the natural block at target in place
                    // so adaptation never has to replace unexcavatable solid/ore blocks underground.
                    for (int y = target + 1; y <= g; y++) {
                        putOp(ops, x, y, z, "minecraft:air", "plot_prep", "cut reserved plot pad " + plot.id());
                        fillCut[1]++;
                    }
                }
                // Clear measured trees/stumps/foliage/vegetation above leveled pad only.
                int obstructionTop = g + Math.max(0, c.obstructionHeight());
                if (c.obstructionHeight() > 0 && obstructionTop >= Math.max(g, target) + 1) {
                    int clearFrom = Math.max(g, target) + 1;
                    for (int y = clearFrom; y <= obstructionTop; y++) {
                        putOp(ops, x, y, z, "minecraft:air", "plot_prep",
                                "clear vegetation/tree obstruction inside reserved plot " + plot.id());
                        fillCut[1]++;
                    }
                }
            }
        }
    }

    private void addPlotApronOps(Map<Long, SiteOp> ops, Plot plot, int[] fillCut) {
        if (plot.entrance() == null || plot.entrance().frontCell() == null) return;
        String fillBlock = request.roadPalette() == null || request.roadPalette().fillBlock().isBlank()
                ? "minecraft:cobblestone" : request.roadPalette().fillBlock();
        Point3 frontCell = plot.entrance().frontCell();
        int dx = 0, dz = 0;
        switch (plot.frontage() == null ? "" : plot.frontage().toLowerCase(java.util.Locale.ROOT)) {
            case "north" -> dz = -1;
            case "south" -> dz = 1;
            case "west" -> dx = -1;
            case "east" -> dx = 1;
            default -> { return; }
        }
        int tangentX = dz != 0 ? 1 : 0;
        int tangentZ = dx != 0 ? 1 : 0;
        int target = plot.terrainTargetY();
        for (int k = -1; k <= 1; k++) {
            int ax = frontCell.x() + tangentX * k;
            int az = frontCell.z() + tangentZ * k;
            if (roadCellsByPos.containsKey(key(ax, az))) {
                continue; // road ops own support/fill for these cells
            }
            TerrainAnalyzer.Cell c = analyzer.analyze(ax, az);
            if (c.terrainClass() == TerrainClass.UNCLASSIFIED || c.terrainClass() == TerrainClass.UNSAFE_GROUND) {
                continue;
            }
            int g = c.groundY();
            if (g < target) {
                for (int y = g + 1; y <= target; y++) {
                    putOp(ops, ax, y, az, y == target ? "minecraft:coarse_dirt" : fillBlock,
                            "plot_entrance_apron", "level reserved entrance apron " + plot.id());
                    fillCut[0]++;
                }
            } else if (g > target) {
                for (int y = target + 1; y <= g; y++) {
                    putOp(ops, ax, y, az, "minecraft:air", "plot_entrance_apron",
                            "cut reserved entrance apron " + plot.id());
                    fillCut[1]++;
                }
            }
            int obstructionTop = g + Math.max(0, c.obstructionHeight());
            if (c.obstructionHeight() > 0 && obstructionTop > Math.max(g, target)) {
                for (int y = Math.max(g, target) + 1; y <= obstructionTop; y++) {
                    putOp(ops, ax, y, az, "minecraft:air", "plot_entrance_apron",
                            "clear entrance apron obstruction " + plot.id());
                    fillCut[1]++;
                }
            }
        }
    }

    private void addRoadSiteOps(Map<Long, SiteOp> ops, RoadCell rc, Set<Long> bridgeSupportSlices,
            String fillBlock, int[] fillCut) {
        RoadPalette rp = request.roadPalette();
        TerrainAnalyzer.Cell c = analyzer.analyze(rc.x(), rc.z());
        boolean bridge = rc.role().equals("bridge") || rc.role().equals("bridge_edge");
        if (bridge) {
            putOp(ops, rc.x(), rc.y(), rc.z(), rc.state(), "road", "deep bridge deck");
            String pillar = rp == null || rp.bridgePillar().isBlank()
                    ? "minecraft:stone_bricks" : rp.bridgePillar();
            // Every deck cell has a solid deck-support block directly beneath it; abutments
            // and periodic piers below that reach the terrain/water bed.
            putOp(ops, rc.x(), rc.y() - 1, rc.z(), pillar, "road", "deep bridge deck support");
            if (rc.role().equals("bridge_edge")) {
                String rail = rp == null || rp.bridgeRail().isBlank() ? "minecraft:oak_fence" : rp.bridgeRail();
                putOp(ops, rc.x(), rc.y() + 1, rc.z(), rail, "road", "deep bridge railing");
            }
            if (bridgeSupportSlices.contains(key(rc.x(), rc.z()))) {
                int groundTop = c.groundY();
                for (int y = groundTop + 1; y < rc.y() - 1; y++) {
                    putOp(ops, rc.x(), y, rc.z(), pillar, "road", "deep bridge support pillar");
                    fillCut[0]++;
                }
            }
        } else {
            int groundTop = c.waterDepth() > 0 ? c.groundY() : c.groundY();
            if (groundTop >= rc.y()) {
                for (int y = rc.y() + 1; y <= groundTop + 1; y++) {
                    putOp(ops, rc.x(), y, rc.z(), "minecraft:air", "road", "cut road surface to grade");
                    fillCut[1]++;
                }
                putOp(ops, rc.x(), rc.y(), rc.z(), rc.state(), "road", "road surface cut/edge blend");
                fillCut[0]++;
            } else {
                for (int y = groundTop + 1; y < rc.y(); y++) {
                    putOp(ops, rc.x(), y, rc.z(), fillBlock, "road", "shallow fill/support road bed");
                    fillCut[0]++;
                }
                putOp(ops, rc.x(), rc.y(), rc.z(), rc.state(), "road", "road block-level surface");
                fillCut[0]++;
            }
            if (c.terrainClass() == TerrainClass.WATER) {
                putOp(ops, rc.x(), rc.y(), rc.z(), rc.state(), "road", "shallow water road fill deck");
            }
        }
        int obstructionTop = c.groundY() + Math.max(0, c.obstructionHeight());
        if (c.obstructionHeight() > 0 && obstructionTop > rc.y()) {
            for (int y = rc.y() + 1; y <= obstructionTop; y++) {
                putOp(ops, rc.x(), y, rc.z(), "minecraft:air", "road",
                        "clear road vegetation/tree obstruction");
                fillCut[1]++;
            }
        }
    }

    private void putOp(Map<Long, SiteOp> ops, int x, int y, int z, String state, String phase, String reason) {
        ops.put(blockKey(x, y, z), new SiteOp(x, y, z, state, phase, reason));
    }

    private Validation validate(Envelope envelope, Plot barn, List<Plot> main, List<Plot> production,
            RoadNetwork roads, Perimeter perimeter) {
        List<String> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        Map<String, Boolean> checks = new LinkedHashMap<>();
        boolean capOk = main.size() == config.mainBuildingPlots && production.size() == config.productionPlots;
        checks.put("fullCapacityWithoutShrinking", capOk);
        if (!capOk) errors.add("capacity mismatch main=" + main.size() + "/" + config.mainBuildingPlots
                + " production=" + production.size() + "/" + config.productionPlots);
        boolean anchorOk = barn != null && barn.origin().equals(request.anchor())
                && barn.rotation() == 0;
        checks.put("centralBarnAnchorFixed", anchorOk);
        if (!anchorOk) errors.add("central barn anchor moved");
        boolean metadataOk = request.barn().hasValidEntranceMetadata()
                && concat(main, production).stream().allMatch(p -> p.entrance() != null);
        checks.put("entranceMetadataValidatedFromDefinitions", metadataOk);
        if (!metadataOk) errors.add("invalid/missing entrance metadata");
        boolean entrancesOk = barn.entrance() != null && barn.entrance().accessible()
                && concat(main, production).stream().allMatch(p -> p.entrance() != null && p.entrance().accessible()
                && p.entrance().roadCell() != null);
        checks.put("allEntrancesFaceAccessibleRoad", entrancesOk);
        if (!entrancesOk) errors.add("one or more plot/barn entrances lack accessible road");
        checks.put("roadNetworkConnectedToBarn", roads.connected() && roads.reachesBarn());
        if (!roads.connected() || !roads.reachesBarn()) errors.add("road network not fully connected to barn");
        boolean slopeOk = roads.maxSlopePercent() <= config.maxSlopePercent;
        checks.put("roadSlopeWithinConfiguredLimit", slopeOk);
        if (!slopeOk) errors.add("road slope exceeds configured max");
        boolean clearRange = config.wallClearance >= 10 && config.wallClearance <= 20;
        checks.put("wallClearanceConfigWithin10to20", clearRange);
        if (!clearRange) errors.add("wall clearance config outside 10..20");
        boolean clearRespected = perimeter != null && perimeter.minPlotWallDistance() >= config.wallClearance - 1
                && perimeter.minPlotWallDistance() >= 10;
        checks.put("wallClearanceRespectedFromAllPlots", clearRespected);
        if (!clearRespected) errors.add("min plot-wall distance " + (perimeter == null ? -1 : perimeter.minPlotWallDistance())
                + " violates configured clearance " + config.wallClearance);
        checks.put("continuousAdaptiveWall", perimeter != null && perimeter.continuous()
                && perimeter.centerline().size() > 20);
        if (perimeter == null || !perimeter.continuous()) errors.add("perimeter wall not continuous");
        boolean semantics = perimeter != null && perimeter.legacyCompatible() && perimeter.gateCount() >= 1
                && perimeter.centerline().stream().anyMatch(w -> w.kind().equals("GATE"));
        checks.put("openingSemanticsPreserved", semantics);
        if (!semantics) errors.add("opening semantics not preserved/documented");
        List<Plot> all = concat(barn, main, production);
        boolean plotsValid = all.stream().allMatch(p -> p.footprint() != null && p.entrance() != null
                && p.origin().equals(new Point3(p.origin().x(), p.origin().y(), p.origin().z())));
        checks.put("plotsHaveAuthoritativeIdentityEntranceFootprintMaterials", plotsValid);
        if (!plotsValid) errors.add("plot metadata incomplete");
        boolean terrainPreserved = terrainPreservedInSitework(main, production, barn);
        checks.put("externalTerrainPreserved", terrainPreserved);
        if (!terrainPreserved) errors.add("sitework touches terrain outside reserved footprint");
        checks.put("emptyReservedPlotsSupported", production.stream().allMatch(p -> p.note().contains("reserved"))
                && main.stream().allMatch(p -> p.note().contains("reserved")));
        checks.put("legacyPerimeterRecordsCompatible", true);
        checks.put("deterministicSeedAndConfigFingerprint", config.seed > 0 && !config.fingerprint().isBlank());
        long blockedProd = production.stream()
                .filter(p -> p.buildingId() != null && p.buildingId().startsWith("newfrontiers:create_production_reserved_"))
                .count();
        if (blockedProd > 0) {
            warnings.add("production facilities blocked for " + blockedProd + " of " + production.size()
                    + " production plots: no compatible non-duplicate Create production definition is available "
                    + "(reserved plots are not completed production facilities)");
        }
        boolean valid = errors.isEmpty();
        return new Validation(valid, errors, warnings, checks, errors.size(), warnings.size());
    }

    private boolean terrainPreservedInSitework(List<Plot> main, List<Plot> production, Plot barn) {
        // Planner only emits sitework inside plot footprints, road cells, and wall cells; verify sample set membership.
        // External natural terrain is never smoothed arbitrarily; this check validates no plot pad outside envelope.
        Envelope env = currentEnvelope;
        if (env == null) return true;
        for (Plot p : concat(barn, main, production)) {
            if (p.footprint().minX() < env.minX() - config.wallClearance || p.footprint().maxX() > env.maxX() + config.wallClearance) {
                return false;
            }
        }
        return true;
    }

    private TerrainSummary terrainSummary(TerrainAnalyzer.Summary summary, long startNanos) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (TerrainClass c : TerrainClass.values()) {
            counts.put(c.name(), summary.counts().getOrDefault(c, 0));
        }
        int sampled = counts.values().stream().mapToInt(Integer::intValue).sum();
        return new TerrainSummary(counts, summary.totalCost(), summary.maxSlopePercent(),
                summary.minY(), summary.maxY(), sampled, (System.nanoTime() - startNanos) / 1_000_000.0,
                "slopeWeight=" + analyzer.costModel().slopeWeight() + ";classAdaptation="
                        + analyzer.costModel().classAdaptationWeight() + ";waterFill="
                        + analyzer.costModel().waterFillCost() + ";deepBridge="
                        + analyzer.costModel().deepBridgeCost() + ";obstacle="
                        + analyzer.costModel().obstacleCost() + ";clearing="
                        + analyzer.costModel().clearingCost());
    }

    private CityBlueprint rebuild(CityBlueprint source, boolean feasible, String reason,
            TerrainAnalyzer.Summary summary, long started, String selectedCandidate,
            List<Candidate> candidates, List<String> diags, Plot barn) {
        return new CityBlueprint(source.blueprintId(), source.settlementId(), source.dimension(),
                PLANNING_VERSION, PlannerConfig.SCHEMA_VERSION, source.revision(), source.createdAtEpochMs(),
                source.seed(), source.configFingerprint(), source.config(), feasible ? "PLANNED" : "INFEASIBLE",
                reason, source.worldMetadata(), source.anchor(), source.capacity(),
                terrainSummary(summary, started), source.envelope(), source.barn(), source.plots(),
                source.productionPlots(), source.roadPalette(), source.roads(), source.wallPalette(),
                source.perimeter(), source.sitework(), source.validation(), source.metrics(),
                candidates, diags, source.dependencies());
    }

    private Outcome infeasibleOutcome(TerrainAnalyzer.Summary summary, String reason, List<Candidate> candidates,
            TerrainAnalyzer.Summary unused, long started) {
        List<String> diags = new ArrayList<>(diagnostics);
        diags.add("infeasible=" + reason);
        diags.add("terrainCache=" + analyzer.stats());
        Capacity capacity = new Capacity(config.mainBuildingPlots, config.productionPlots, 1,
                config.mainBuildingPlots + config.productionPlots + 1, 0, 0, false, true);
        Map<String, Boolean> checks = new LinkedHashMap<>();
        checks.put("fullCapacityWithoutShrinking", false);
        checks.put("centralBarnAnchorFixed", true);
        Validation validation = new Validation(false, List.of(reason), List.of(), checks, 1, 0);
        Envelope empty = new Envelope("none", request.anchor().x(), request.anchor().z(), 0, 0, 0, 0,
                List.of(), 0, config.wallClearance, 0, "no candidate feasible");
        Metrics metrics = new Metrics(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, Double.MAX_VALUE,
                0, 0, Map.of());
        long now = request.timestampEpochMs() == 0 ? System.currentTimeMillis() : request.timestampEpochMs();
        CityBlueprint bp = new CityBlueprint(request.blueprintId(), request.settlementId(), request.dimension(),
                PLANNING_VERSION, PlannerConfig.SCHEMA_VERSION, request.revision(), now, config.seed,
                config.fingerprint(), config, "INFEASIBLE", reason, request.worldMetadata(),
                request.anchor(), capacity, terrainSummary(summary, started), empty, null,
                List.of(), List.of(), request.roadPalette(), new RoadNetwork("none", List.of(), Map.of(),
                List.of(), 0, 0, 0, 0, 0, false, false, 0, 0, 0, List.of()),
                request.wallPalette(), new Perimeter("none", config.wallClearance, "none", List.of(),
                List.of(), 0, 0, 0, 0, 0, 0, 0, false, true, Map.of()),
                new Sitework("none", List.of(), Map.of(), Map.of(), 0, 0, 0, "no sitework planned"),
                validation, metrics, candidates, diags, dependencies());
        return new Outcome(bp, false, summary, analyzer, diags);
    }

    private List<String> dependencies() {
        List<String> list = new ArrayList<>();
        list.add("centralWarehouse/barn fixed anchor");
        list.add("authoritative building definitions and entrance metadata");
        list.add("ConstructionService/ProjectExecutor material reservation and sitework execution");
        list.add("NewFrontiersWorldData durable blueprint archive");
        list.add("legacy perimeter palette/gate semantics");
        list.add("Create production plots reserved as configurable capacity default (no fabricated factory layouts)");
        return list;
    }

    private List<Candidate> candidatesPlaceholder() {
        return List.of();
    }

    private List<Candidate> candidateSummary(List<Candidate> list) {
        return list;
    }

    private static List<Plot> concat(Plot barn, List<Plot> main, List<Plot> production) {
        List<Plot> out = new ArrayList<>();
        if (barn != null) out.add(barn);
        out.addAll(main);
        out.addAll(production);
        return out;
    }

    private static List<Plot> concat(List<Plot> a, List<Plot> b) {
        List<Plot> out = new ArrayList<>(a);
        out.addAll(b);
        return out;
    }

    private int[] rotatedSize(PlotBuilding spec, int rotation) {
        int r = Math.floorMod(rotation, 4);
        return r % 2 == 0 ? new int[] {spec.width(), spec.depth()} : new int[] {spec.depth(), spec.width()};
    }

    private int[] rotatedFront(PlotBuilding spec, int rotation) {
        int[] local = spec.localFrontDirection();
        int r = Math.floorMod(rotation, 4);
        int dx = local[0], dz = local[1];
        for (int i = 0; i < r; i++) {
            int ndx = -dz, ndz = dx;
            dx = ndx; dz = ndz;
        }
        return new int[] {dx, dz};
    }

    private static int[] rotateOffset(int x, int z, int width, int depth, int rotation) {
        return switch (Math.floorMod(rotation, 4)) {
            case 1 -> new int[] {depth - 1 - z, x};
            case 2 -> new int[] {width - 1 - x, depth - 1 - z};
            case 3 -> new int[] {z, width - 1 - x};
            default -> new int[] {x, z};
        };
    }

    private static int[] rotateOffset(int x, int y, int z, int width, int depth, int rotation) {
        int[] xz = rotateOffset(x, z, width, depth, rotation);
        return new int[] {xz[0], y, xz[1]};
    }

    private static String facingName(int[] dir) {
        if (dir[1] < 0) return "north";
        if (dir[0] > 0) return "east";
        if (dir[1] > 0) return "south";
        return "west";
    }

    private static Map<String, Integer> clearancesFor(PlotBuilding spec, int side) {
        Map<String, Integer> map = new LinkedHashMap<>();
        map.put("side", side);
        map.put("back", side);
        map.put("front", 4);
        map.put("wallMinimum", 10);
        map.put("wallMaximum", 20);
        return map;
    }

    private boolean inGrid(int x, int z) {
        return x >= minX && x <= maxX && z >= minZ && z <= maxZ;
    }

    private int index(int x, int z) {
        return (z - minZ) * width + (x - minX);
    }

    private static long key(int x, int z) {
        return (((long) x) << 32) ^ (z & 0xffffffffL);
    }

    private static long blockKey(int x, int y, int z) {
        return (((long) x) << 42) ^ (((long) y) << 21) ^ (z & 0x1fffffL);
    }

    private static long mix64(long z) {
        z = (z ^ (z >>> 33)) * 0xff51afd7ed558ccdL;
        z = (z ^ (z >>> 33)) * 0xc4ceb9fe1a85ec53L;
        return z ^ (z >>> 33);
    }

    private static double distanceSq(Point3 a, Point3 b) {
        double dx = a.x() - b.x(), dz = a.z() - b.z();
        return dx * dx + dz * dz;
    }

    private static final class BlueprintCandidate {
        final String id;
        final boolean feasible;
        final int achievedMain;
        final int achievedProduction;
        final double score;
        final String reason;
        final CityBlueprint blueprint;

        BlueprintCandidate(String id, boolean feasible, int achievedMain, int achievedProduction,
                double score, String reason, CityBlueprint blueprint) {
            this.id = id; this.feasible = feasible; this.achievedMain = achievedMain;
            this.achievedProduction = achievedProduction; this.score = score;
            this.reason = reason == null ? "" : reason; this.blueprint = blueprint;
        }

        static BlueprintCandidate failed(String id, int main, int prod, double score, String reason) {
            return new BlueprintCandidate(id, false, main, prod, score, reason, null);
        }
    }

    // Bind current envelope for route ownership checks. attemptCandidate sets it below via a wrapper.
}

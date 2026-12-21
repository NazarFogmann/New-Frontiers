// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.planning;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Versioned, immutable, inspectable settlement blueprint with deterministic JSON serialization. */
public record CityBlueprint(
        UUID blueprintId,
        UUID settlementId,
        String dimension,
        String planningVersion,
        int schemaVersion,
        int revision,
        long createdAtEpochMs,
        long seed,
        String configFingerprint,
        PlannerConfig config,
        String status,
        String infeasibilityReason,
        String worldMetadata,
        Point3 anchor,
        Capacity capacity,
        TerrainSummary terrainSummary,
        Envelope envelope,
        Plot barn,
        List<Plot> plots,
        List<Plot> productionPlots,
        RoadPalette roadPalette,
        RoadNetwork roads,
        WallPalette wallPalette,
        Perimeter perimeter,
        Sitework sitework,
        Validation validation,
        Metrics metrics,
        List<Candidate> candidateComparison,
        List<String> diagnostics,
        List<String> dependencies) {

    public record Point2(int x, int z) {
    }

    public record Point3(int x, int y, int z) {
    }

    public record Box(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        public boolean contains(int x, int z) {
            return x >= minX && x <= maxX && z >= minZ && z <= maxZ;
        }
        public int width() { return maxX - minX + 1; }
        public int depth() { return maxZ - minZ + 1; }
    }

    public record Entrance(Point3 worldOffset, Point3 frontCell, String facing, Point3 roadCell,
            String roadSegmentId, boolean accessible) {
    }

    public record Plot(
            String id, String kind, String buildingId, String category,
            Point3 origin, int rotation, Box footprint, int sizeX, int sizeY, int sizeZ,
            Entrance entrance, String frontage, int terrainTargetY,
            Map<String, Integer> clearances, List<String> dependencies,
            Map<String, Integer> materials, boolean requiresCreate,
            double estimatedPadCost, String note) {
    }

    public record RoadCell(int x, int y, int z, String state, String role) {
    }

    public record RoadSegment(
            String id, String roadClass, String palette, int width,
            List<Point3> centerline, List<RoadCell> cells,
            boolean connectedToBarn, List<String> entrancesServed,
            int maxSlopePercent, int fillCells, int bridgeCells,
            int slopeRejectedMoves, double terrainCost, String reason) {
    }

    public record RoadNetwork(
            String topology, List<String> classes, Map<String, Integer> widthByClass,
            List<RoadSegment> segments, int cellCount, int totalLength,
            int bridgeCells, int shallowFillCells, int maxSlopePercent,
            boolean connected, boolean reachesBarn, int entrancesTotal,
            int entrancesServed, int gatewayCount, List<String> gates) {
    }

    public record WallCell(int x, int y, int z, int topY, int foundationDepth, String kind, String state) {
    }

    public record Opening(String id, String type, boolean gate, String legacyDefinitionId,
            int x, int z, int width, String reason) {
    }

    public record Perimeter(
            String geometry, int wallClearance, String cornerStyle,
            List<WallCell> centerline, List<Opening> openings,
            int gateCount, int passageCount, int naturalOpenings,
            int wallLength, int wallBlocks, int foundationBlocks,
            int minPlotWallDistance, boolean continuous, boolean legacyCompatible,
            Map<String, String> legacyOpeningDefinitions) {
    }

    public record RoadPalette(String name, String sourceDefinition, List<String> surface,
            List<String> edgeBlend, List<String> curb, String bridgeDeck,
            String bridgeRail, String bridgePillar, String fillBlock) {
    }

    public record WallPalette(String name, String family, String sourceDefinition,
            List<String> wall, List<String> foundation, List<String> cap,
            String gateBlock, Map<String, String> legacyDefinitions) {
    }

    public record TerrainSummary(Map<String, Integer> counts, double totalCost,
            int maxSlopePercent, int minY, int maxY, int sampledCells,
            double analysisMillis, String costModel) {
    }

    public record Capacity(int mainBuildingPlots, int productionPlots, int barnPlots,
            int totalReserved, int achievedMain, int achievedProduction,
            boolean complete, boolean barnAnchoredFixed) {
    }

    public record Envelope(String candidateId, int centerX, int centerZ, int minX, int minZ,
            int maxX, int maxZ, List<Point2> polygon, int area, int wallClearance,
            double compactness, String shapeFormula) {
    }

    public record SiteOp(int x, int y, int z, String state, String phase, String reason) {
    }

    public record Sitework(String profile, List<SiteOp> operations,
            Map<String, Integer> countsByPhase, Map<String, Integer> materialRequirements,
            int fillOps, int cutOps, int estimatedOps, String note) {
    }

    public record Validation(boolean valid, List<String> errors, List<String> warnings,
            Map<String, Boolean> checks, int errorCount, int warningCount) {
    }

    public record Metrics(double envelopeArea, double compactness, int wallLength,
            int wallBlocks, int roadLength, int roadCells, int roadBridges,
            int roadFills, int plotCount, int productionCount, int servedEntrances,
            double terrainCost, double preparationCost, double score,
            double roadConnectivityRatio, double maxWallClearanceViolation,
            Map<String, Double> extras) {
    }

    public record Candidate(String id, boolean feasible, int achievedMain, int achievedProduction,
            double score, String reason, Map<String, Double> metrics) {
    }

    public CityBlueprint {
        config = config == null ? new PlannerConfig() : config.copy();
        plots = plots == null ? List.of() : List.copyOf(plots);
        productionPlots = productionPlots == null ? List.of() : List.copyOf(productionPlots);
        candidateComparison = candidateComparison == null ? List.of() : List.copyOf(candidateComparison);
        diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
        dependencies = dependencies == null ? List.of() : List.copyOf(dependencies);
        status = status == null ? "UNKNOWN" : status;
        infeasibilityReason = infeasibilityReason == null ? "" : infeasibilityReason;
        planningVersion = planningVersion == null ? PlannerConfig.PLANNING_VERSION : planningVersion;
        schemaVersion = schemaVersion <= 0 ? PlannerConfig.SCHEMA_VERSION : schemaVersion;
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public String toJsonString() {
        return GSON.toJson(toJson());
    }

    public static CityBlueprint fromJsonString(String json) {
        return fromJson(JsonParser.parseString(json).getAsJsonObject());
    }

    public CityBlueprint withRevision(int newRevision, String newStatus, long timestamp) {
        return new CityBlueprint(blueprintId, settlementId, dimension, planningVersion, schemaVersion,
                newRevision, timestamp, seed, configFingerprint, config, newStatus, infeasibilityReason,
                worldMetadata, anchor, capacity, terrainSummary, envelope, barn, plots, productionPlots,
                roadPalette, roads, wallPalette, perimeter, sitework, validation, metrics,
                candidateComparison, diagnostics, dependencies);
    }

    public CityBlueprint withSettlementId(UUID newSettlementId) {
        return new CityBlueprint(blueprintId, newSettlementId, dimension, planningVersion, schemaVersion,
                revision, createdAtEpochMs, seed, configFingerprint, config, status, infeasibilityReason,
                worldMetadata, anchor, capacity, terrainSummary, envelope, barn, plots, productionPlots,
                roadPalette, roads, wallPalette, perimeter, sitework, validation, metrics,
                candidateComparison, diagnostics, dependencies);
    }

    /** Copy of this blueprint with one CityPlanner-allocated development expansion plot appended. */
    public CityBlueprint withExpansion(PlannerConfig newConfig, Capacity newCapacity, Plot newBarn,
            List<Plot> newPlots, List<Plot> newProductionPlots, RoadNetwork newRoads, Sitework newSitework,
            Validation newValidation, Metrics newMetrics, List<String> newDiagnostics) {
        return new CityBlueprint(blueprintId, settlementId, dimension, planningVersion, schemaVersion,
                revision, createdAtEpochMs, newConfig.seed, newConfig.fingerprint(), newConfig, "PLANNED", "",
                worldMetadata, anchor, newCapacity, terrainSummary, envelope, newBarn, newPlots, newProductionPlots,
                roadPalette, newRoads, wallPalette, perimeter, newSitework, newValidation, newMetrics,
                candidateComparison, newDiagnostics, dependencies);
    }

    public JsonObject toJson() {
        JsonObject o = new JsonObject();
        o.addProperty("schemaVersion", schemaVersion);
        o.addProperty("planningVersion", planningVersion);
        o.addProperty("blueprintId", blueprintId.toString());
        o.addProperty("settlementId", settlementId == null ? "" : settlementId.toString());
        o.addProperty("dimension", dimension);
        o.addProperty("revision", revision);
        o.addProperty("createdAtEpochMs", createdAtEpochMs);
        o.addProperty("seed", seed);
        o.addProperty("configFingerprint", configFingerprint);
        o.add("config", config.toJson());
        o.addProperty("status", status);
        o.addProperty("infeasibilityReason", infeasibilityReason);
        o.addProperty("worldMetadata", worldMetadata);
        o.add("anchor", point3(anchor));
        o.add("capacity", capacityToJson());
        o.add("terrainSummary", terrainJson());
        o.add("envelope", envelopeJson());
        o.add("barn", barn == null ? null : plotJson(barn));
        JsonArray plotsArray = new JsonArray();
        for (Plot plot : plots) plotsArray.add(plotJson(plot));
        o.add("plots", plotsArray);
        JsonArray prod = new JsonArray();
        for (Plot plot : productionPlots) prod.add(plotJson(plot));
        o.add("productionPlots", prod);
        o.add("roadPalette", paletteJson());

        JsonObject roadObj = new JsonObject();
        if (roads != null) {
            roadObj.addProperty("topology", roads.topology());
            roadObj.add("classes", strings(roads.classes()));
            JsonObject widths = new JsonObject();
            if (roads.widthByClass() != null) roads.widthByClass().forEach(widths::addProperty);
            roadObj.add("widthByClass", widths);
            JsonArray segs = new JsonArray();
            for (RoadSegment seg : roads.segments()) {
                JsonObject so = new JsonObject();
                so.addProperty("id", seg.id());
                so.addProperty("class", seg.roadClass());
                so.addProperty("palette", seg.palette());
                so.addProperty("width", seg.width());
                JsonArray line = new JsonArray();
                for (Point3 p : seg.centerline()) line.add(point3(p));
                so.add("centerline", line);
                JsonArray cells = new JsonArray();
                for (RoadCell c : seg.cells()) {
                    JsonArray ca = new JsonArray();
                    ca.add(c.x()); ca.add(c.y()); ca.add(c.z()); ca.add(c.state()); ca.add(c.role());
                    cells.add(ca);
                }
                so.add("cells", cells);
                so.addProperty("connectedToBarn", seg.connectedToBarn());
                so.add("entrancesServed", strings(seg.entrancesServed()));
                so.addProperty("maxSlopePercent", seg.maxSlopePercent());
                so.addProperty("fillCells", seg.fillCells());
                so.addProperty("bridgeCells", seg.bridgeCells());
                so.addProperty("slopeRejectedMoves", seg.slopeRejectedMoves());
                so.addProperty("terrainCost", seg.terrainCost());
                so.addProperty("reason", seg.reason());
                segs.add(so);
            }
            roadObj.add("segments", segs);
            roadObj.addProperty("cellCount", roads.cellCount());
            roadObj.addProperty("totalLength", roads.totalLength());
            roadObj.addProperty("bridgeCells", roads.bridgeCells());
            roadObj.addProperty("shallowFillCells", roads.shallowFillCells());
            roadObj.addProperty("maxSlopePercent", roads.maxSlopePercent());
            roadObj.addProperty("connected", roads.connected());
            roadObj.addProperty("reachesBarn", roads.reachesBarn());
            roadObj.addProperty("entrancesTotal", roads.entrancesTotal());
            roadObj.addProperty("entrancesServed", roads.entrancesServed());
            roadObj.addProperty("gatewayCount", roads.gatewayCount());
            roadObj.add("gates", strings(roads.gates()));
        }
        o.add("roads", roadObj);
        o.add("wallPalette", wallPaletteJson());

        JsonObject per = new JsonObject();
        if (perimeter != null) {
            per.addProperty("geometry", perimeter.geometry());
            per.addProperty("wallClearance", perimeter.wallClearance());
            per.addProperty("cornerStyle", perimeter.cornerStyle());
            JsonArray line = new JsonArray();
            for (WallCell w : perimeter.centerline()) {
                JsonArray wa = new JsonArray();
                wa.add(w.x()); wa.add(w.y()); wa.add(w.z()); wa.add(w.topY());
                wa.add(w.foundationDepth()); wa.add(w.kind()); wa.add(w.state());
                line.add(wa);
            }
            per.add("centerline", line);
            JsonArray opens = new JsonArray();
            for (Opening op : perimeter.openings()) {
                JsonObject oo = new JsonObject();
                oo.addProperty("id", op.id());
                oo.addProperty("type", op.type());
                oo.addProperty("gate", op.gate());
                oo.addProperty("legacyDefinitionId", op.legacyDefinitionId());
                oo.addProperty("x", op.x()); oo.addProperty("z", op.z());
                oo.addProperty("width", op.width());
                oo.addProperty("reason", op.reason());
                opens.add(oo);
            }
            per.add("openings", opens);
            per.addProperty("gateCount", perimeter.gateCount());
            per.addProperty("passageCount", perimeter.passageCount());
            per.addProperty("naturalOpenings", perimeter.naturalOpenings());
            per.addProperty("wallLength", perimeter.wallLength());
            per.addProperty("wallBlocks", perimeter.wallBlocks());
            per.addProperty("foundationBlocks", perimeter.foundationBlocks());
            per.addProperty("minPlotWallDistance", perimeter.minPlotWallDistance());
            per.addProperty("continuous", perimeter.continuous());
            per.addProperty("legacyCompatible", perimeter.legacyCompatible());
            JsonObject legacy = new JsonObject();
            if (perimeter.legacyOpeningDefinitions() != null) {
                perimeter.legacyOpeningDefinitions().forEach(legacy::addProperty);
            }
            per.add("legacyOpeningDefinitions", legacy);
        }
        o.add("perimeter", per);

        JsonObject site = new JsonObject();
        if (sitework != null) {
            site.addProperty("profile", sitework.profile());
            JsonArray ops = new JsonArray();
            for (SiteOp op : sitework.operations()) {
                JsonArray oa = new JsonArray();
                oa.add(op.x()); oa.add(op.y()); oa.add(op.z()); oa.add(op.state());
                oa.add(op.phase()); oa.add(op.reason());
                ops.add(oa);
            }
            site.add("operations", ops);
            JsonObject counts = new JsonObject();
            if (sitework.countsByPhase() != null) sitework.countsByPhase().forEach(counts::addProperty);
            site.add("countsByPhase", counts);
            JsonObject mats = new JsonObject();
            if (sitework.materialRequirements() != null) sitework.materialRequirements().forEach(mats::addProperty);
            site.add("materialRequirements", mats);
            site.addProperty("fillOps", sitework.fillOps());
            site.addProperty("cutOps", sitework.cutOps());
            site.addProperty("estimatedOps", sitework.estimatedOps());
            site.addProperty("note", sitework.note());
        }
        o.add("sitework", site);

        JsonObject val = new JsonObject();
        if (validation != null) {
            val.addProperty("valid", validation.valid());
            val.add("errors", strings(validation.errors()));
            val.add("warnings", strings(validation.warnings()));
            JsonObject checks = new JsonObject();
            if (validation.checks() != null) validation.checks().forEach(checks::addProperty);
            val.add("checks", checks);
            val.addProperty("errorCount", validation.errorCount());
            val.addProperty("warningCount", validation.warningCount());
        }
        o.add("validation", val);

        JsonObject met = new JsonObject();
        if (metrics != null) {
            met.addProperty("envelopeArea", metrics.envelopeArea());
            met.addProperty("compactness", metrics.compactness());
            met.addProperty("wallLength", metrics.wallLength());
            met.addProperty("wallBlocks", metrics.wallBlocks());
            met.addProperty("roadLength", metrics.roadLength());
            met.addProperty("roadCells", metrics.roadCells());
            met.addProperty("roadBridges", metrics.roadBridges());
            met.addProperty("roadFills", metrics.roadFills());
            met.addProperty("plotCount", metrics.plotCount());
            met.addProperty("productionCount", metrics.productionCount());
            met.addProperty("servedEntrances", metrics.servedEntrances());
            met.addProperty("terrainCost", metrics.terrainCost());
            met.addProperty("preparationCost", metrics.preparationCost());
            met.addProperty("score", metrics.score());
            met.addProperty("roadConnectivityRatio", metrics.roadConnectivityRatio());
            met.addProperty("maxWallClearanceViolation", metrics.maxWallClearanceViolation());
            JsonObject extras = new JsonObject();
            if (metrics.extras() != null) metrics.extras().forEach(extras::addProperty);
            met.add("extras", extras);
        }
        o.add("metrics", met);

        JsonArray candidates = new JsonArray();
        for (Candidate c : candidateComparison) {
            JsonObject co = new JsonObject();
            co.addProperty("id", c.id());
            co.addProperty("feasible", c.feasible());
            co.addProperty("achievedMain", c.achievedMain());
            co.addProperty("achievedProduction", c.achievedProduction());
            co.addProperty("score", c.score());
            co.addProperty("reason", c.reason());
            JsonObject cm = new JsonObject();
            if (c.metrics() != null) c.metrics().forEach(cm::addProperty);
            co.add("metrics", cm);
            candidates.add(co);
        }
        o.add("candidateComparison", candidates);
        o.add("diagnostics", strings(diagnostics));
        o.add("dependencies", strings(dependencies));
        return o;
    }

    public static CityBlueprint fromJson(JsonObject o) {
        PlannerConfig cfg = o.has("config") ? PlannerConfig.fromJson(o.getAsJsonObject("config").toString()) : new PlannerConfig();
        JsonObject cap = obj(o, "capacity");
        Capacity capacity = new Capacity(integer(cap, "mainBuildingPlots"), integer(cap, "productionPlots"),
                integer(cap, "barnPlots"), integer(cap, "totalReserved"), integer(cap, "achievedMain"),
                integer(cap, "achievedProduction"), bool(cap, "complete"), bool(cap, "barnAnchoredFixed"));
        JsonObject ts = obj(o, "terrainSummary");
        Map<String, Integer> counts = new LinkedHashMap<>();
        if (ts != null && ts.has("counts")) ts.getAsJsonObject("counts").entrySet().forEach(e -> counts.put(e.getKey(), e.getValue().getAsInt()));
        TerrainSummary terrain = new TerrainSummary(counts, dbl(ts, "totalCost"), integer(ts, "maxSlopePercent"),
                integer(ts, "minY"), integer(ts, "maxY"), integer(ts, "sampledCells"), dbl(ts, "analysisMillis"), str(ts, "costModel"));
        JsonObject env = obj(o, "envelope");
        List<Point2> poly = new ArrayList<>();
        if (env != null && env.has("polygon")) {
            for (JsonElement e : env.getAsJsonArray("polygon")) {
                JsonArray a = e.getAsJsonArray();
                poly.add(new Point2(a.get(0).getAsInt(), a.get(1).getAsInt()));
            }
        }
        Envelope envelope = env == null ? new Envelope("", 0, 0, 0, 0, 0, 0, poly, 0, cfg.wallClearance, 0, "")
                : new Envelope(str(env, "candidateId"), integer(env, "centerX"), integer(env, "centerZ"),
                integer(env, "minX"), integer(env, "minZ"), integer(env, "maxX"), integer(env, "maxZ"),
                poly, integer(env, "area"), integer(env, "wallClearance"), dbl(env, "compactness"), str(env, "shapeFormula"));
        Plot barn = o.has("barn") && o.get("barn").isJsonObject() ? plotFrom(parseObject(o.getAsJsonObject("barn"))) : null;
        List<Plot> plots = new ArrayList<>();
        if (o.has("plots")) for (JsonElement e : o.getAsJsonArray("plots")) plots.add(plotFrom(parseObject(e)));
        List<Plot> production = new ArrayList<>();
        if (o.has("productionPlots")) for (JsonElement e : o.getAsJsonArray("productionPlots")) production.add(plotFrom(parseObject(e)));

        JsonObject rp = obj(o, "roadPalette");
        RoadPalette roadPalette = rp == null ? new RoadPalette("default", "", List.of(), List.of(), List.of(), "", "", "", "")
                : new RoadPalette(str(rp, "name"), str(rp, "sourceDefinition"), strings(rp, "surface"),
                strings(rp, "edgeBlend"), strings(rp, "curb"), str(rp, "bridgeDeck"),
                str(rp, "bridgeRail"), str(rp, "bridgePillar"), str(rp, "fillBlock"));
        JsonObject ro = obj(o, "roads");
        RoadNetwork roads = parseRoads(ro);
        JsonObject wp = obj(o, "wallPalette");
        Map<String, String> legacyWall = new LinkedHashMap<>();
        if (wp != null && wp.has("legacyDefinitions")) wp.getAsJsonObject("legacyDefinitions").entrySet().forEach(e -> legacyWall.put(e.getKey(), e.getValue().getAsString()));
        WallPalette wallPalette = wp == null ? new WallPalette("default", "earthwork_rampart", "", List.of(), List.of(), List.of(), "", Map.of())
                : new WallPalette(str(wp, "name"), str(wp, "family"), str(wp, "sourceDefinition"),
                strings(wp, "wall"), strings(wp, "foundation"), strings(wp, "cap"),
                str(wp, "gateBlock"), legacyWall);
        Perimeter perimeter = parsePerimeter(obj(o, "perimeter"));
        Sitework sitework = parseSitework(obj(o, "sitework"));
        Validation validation = parseValidation(obj(o, "validation"));
        Metrics metrics = parseMetrics(obj(o, "metrics"));
        List<Candidate> candidates = new ArrayList<>();
        if (o.has("candidateComparison")) {
            for (JsonElement e : o.getAsJsonArray("candidateComparison")) {
                JsonObject c = e.getAsJsonObject();
                Map<String, Double> cm = new LinkedHashMap<>();
                if (c.has("metrics")) c.getAsJsonObject("metrics").entrySet().forEach(x -> cm.put(x.getKey(), x.getValue().getAsDouble()));
                candidates.add(new Candidate(str(c, "id"), bool(c, "feasible"), integer(c, "achievedMain"),
                        integer(c, "achievedProduction"), dbl(c, "score"), str(c, "reason"), cm));
            }
        }
        UUID bpId = parseUuid(str(o, "blueprintId"));
        UUID sid = parseUuid(str(o, "settlementId"));
        Point3 anchor = point3From(obj(o, "anchor"));
        return new CityBlueprint(bpId, sid, str(o, "dimension"), str(o, "planningVersion"),
                o.has("schemaVersion") ? o.get("schemaVersion").getAsInt() : PlannerConfig.SCHEMA_VERSION,
                o.has("revision") ? o.get("revision").getAsInt() : 1,
                o.has("createdAtEpochMs") ? o.get("createdAtEpochMs").getAsLong() : 0,
                o.has("seed") ? o.get("seed").getAsLong() : cfg.seed,
                str(o, "configFingerprint"), cfg, str(o, "status"), str(o, "infeasibilityReason"),
                str(o, "worldMetadata"), anchor, capacity, terrain, envelope, barn, plots, production,
                roadPalette, roads, wallPalette, perimeter, sitework, validation, metrics, candidates,
                strings(o, "diagnostics"), strings(o, "dependencies"));
    }

    private static RoadNetwork parseRoads(JsonObject ro) {
        if (ro == null) return null;
        List<String> classes = strings(ro, "classes");
        Map<String, Integer> widths = new LinkedHashMap<>();
        if (ro.has("widthByClass")) ro.getAsJsonObject("widthByClass").entrySet().forEach(e -> widths.put(e.getKey(), e.getValue().getAsInt()));
        List<RoadSegment> segs = new ArrayList<>();
        if (ro.has("segments")) {
            for (JsonElement e : ro.getAsJsonArray("segments")) {
                JsonObject so = e.getAsJsonObject();
                List<Point3> line = new ArrayList<>();
                if (so.has("centerline")) for (JsonElement pe : so.getAsJsonArray("centerline")) line.add(point3From(parseObject(pe)));
                List<RoadCell> cells = new ArrayList<>();
                if (so.has("cells")) {
                    for (JsonElement ce : so.getAsJsonArray("cells")) {
                        JsonArray a = ce.getAsJsonArray();
                        cells.add(new RoadCell(a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsInt(),
                                a.get(3).getAsString(), a.get(4).getAsString()));
                    }
                }
                segs.add(new RoadSegment(str(so, "id"), str(so, "class"), str(so, "palette"),
                        integer(so, "width"), line, cells, bool(so, "connectedToBarn"),
                        strings(so, "entrancesServed"), integer(so, "maxSlopePercent"),
                        integer(so, "fillCells"), integer(so, "bridgeCells"),
                        integer(so, "slopeRejectedMoves"), dbl(so, "terrainCost"), str(so, "reason")));
            }
        }
        return new RoadNetwork(str(ro, "topology"), classes, widths, segs, integer(ro, "cellCount"),
                integer(ro, "totalLength"), integer(ro, "bridgeCells"), integer(ro, "shallowFillCells"),
                integer(ro, "maxSlopePercent"), bool(ro, "connected"), bool(ro, "reachesBarn"),
                integer(ro, "entrancesTotal"), integer(ro, "entrancesServed"), integer(ro, "gatewayCount"), strings(ro, "gates"));
    }

    private static Perimeter parsePerimeter(JsonObject per) {
        if (per == null) return null;
        List<WallCell> cells = new ArrayList<>();
        if (per.has("centerline")) {
            for (JsonElement e : per.getAsJsonArray("centerline")) {
                JsonArray a = e.getAsJsonArray();
                cells.add(new WallCell(a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsInt(),
                        a.get(3).getAsInt(), a.get(4).getAsInt(), a.get(5).getAsString(), a.get(6).getAsString()));
            }
        }
        List<Opening> openings = new ArrayList<>();
        if (per.has("openings")) {
            for (JsonElement e : per.getAsJsonArray("openings")) {
                JsonObject oo = e.getAsJsonObject();
                openings.add(new Opening(str(oo, "id"), str(oo, "type"), bool(oo, "gate"),
                        str(oo, "legacyDefinitionId"), integer(oo, "x"), integer(oo, "z"),
                        integer(oo, "width"), str(oo, "reason")));
            }
        }
        Map<String, String> legacy = new LinkedHashMap<>();
        if (per.has("legacyOpeningDefinitions")) per.getAsJsonObject("legacyOpeningDefinitions").entrySet().forEach(e -> legacy.put(e.getKey(), e.getValue().getAsString()));
        return new Perimeter(str(per, "geometry"), integer(per, "wallClearance"), str(per, "cornerStyle"),
                cells, openings, integer(per, "gateCount"), integer(per, "passageCount"),
                integer(per, "naturalOpenings"), integer(per, "wallLength"), integer(per, "wallBlocks"),
                integer(per, "foundationBlocks"), integer(per, "minPlotWallDistance"),
                bool(per, "continuous"), bool(per, "legacyCompatible"), legacy);
    }

    private static Sitework parseSitework(JsonObject site) {
        if (site == null) return null;
        List<SiteOp> ops = new ArrayList<>();
        if (site.has("operations")) {
            for (JsonElement e : site.getAsJsonArray("operations")) {
                JsonArray a = e.getAsJsonArray();
                ops.add(new SiteOp(a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsInt(),
                        a.get(3).getAsString(), a.get(4).getAsString(), a.get(5).getAsString()));
            }
        }
        Map<String, Integer> counts = new LinkedHashMap<>();
        if (site.has("countsByPhase")) site.getAsJsonObject("countsByPhase").entrySet().forEach(e -> counts.put(e.getKey(), e.getValue().getAsInt()));
        Map<String, Integer> mats = new LinkedHashMap<>();
        if (site.has("materialRequirements")) site.getAsJsonObject("materialRequirements").entrySet().forEach(e -> mats.put(e.getKey(), e.getValue().getAsInt()));
        return new Sitework(str(site, "profile"), ops, counts, mats, integer(site, "fillOps"),
                integer(site, "cutOps"), integer(site, "estimatedOps"), str(site, "note"));
    }

    private static Validation parseValidation(JsonObject val) {
        if (val == null) return new Validation(false, List.of("missing validation"), List.of(), Map.of(), 1, 0);
        Map<String, Boolean> checks = new LinkedHashMap<>();
        if (val.has("checks")) val.getAsJsonObject("checks").entrySet().forEach(e -> checks.put(e.getKey(), e.getValue().getAsBoolean()));
        return new Validation(bool(val, "valid"), strings(val, "errors"), strings(val, "warnings"),
                checks, integer(val, "errorCount"), integer(val, "warningCount"));
    }

    private static Metrics parseMetrics(JsonObject met) {
        if (met == null) return new Metrics(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, Map.of());
        Map<String, Double> extras = new LinkedHashMap<>();
        if (met.has("extras")) met.getAsJsonObject("extras").entrySet().forEach(e -> extras.put(e.getKey(), e.getValue().getAsDouble()));
        return new Metrics(dbl(met, "envelopeArea"), dbl(met, "compactness"), integer(met, "wallLength"),
                integer(met, "wallBlocks"), integer(met, "roadLength"), integer(met, "roadCells"),
                integer(met, "roadBridges"), integer(met, "roadFills"), integer(met, "plotCount"),
                integer(met, "productionCount"), integer(met, "servedEntrances"), dbl(met, "terrainCost"),
                dbl(met, "preparationCost"), dbl(met, "score"), dbl(met, "roadConnectivityRatio"),
                dbl(met, "maxWallClearanceViolation"), extras);
    }

    private JsonObject terrainJson() {
        JsonObject o = new JsonObject();
        if (terrainSummary == null) return o;
        JsonObject counts = new JsonObject();
        if (terrainSummary.counts() != null) terrainSummary.counts().forEach(counts::addProperty);
        o.add("counts", counts);
        o.addProperty("totalCost", terrainSummary.totalCost());
        o.addProperty("maxSlopePercent", terrainSummary.maxSlopePercent());
        o.addProperty("minY", terrainSummary.minY());
        o.addProperty("maxY", terrainSummary.maxY());
        o.addProperty("sampledCells", terrainSummary.sampledCells());
        o.addProperty("analysisMillis", terrainSummary.analysisMillis());
        o.addProperty("costModel", terrainSummary.costModel());
        return o;
    }

    // The dedicated JSON builders below keep the nested schema explicit.
    private JsonObject capacityToJson() {
        JsonObject c = new JsonObject();
        c.addProperty("mainBuildingPlots", capacity.mainBuildingPlots());
        c.addProperty("productionPlots", capacity.productionPlots());
        c.addProperty("barnPlots", capacity.barnPlots());
        c.addProperty("totalReserved", capacity.totalReserved());
        c.addProperty("achievedMain", capacity.achievedMain());
        c.addProperty("achievedProduction", capacity.achievedProduction());
        c.addProperty("complete", capacity.complete());
        c.addProperty("barnAnchoredFixed", capacity.barnAnchoredFixed());
        return c;
    }

    private JsonObject envelopeJson() {
        JsonObject e = new JsonObject();
        if (envelope == null) return e;
        e.addProperty("candidateId", envelope.candidateId());
        e.addProperty("centerX", envelope.centerX());
        e.addProperty("centerZ", envelope.centerZ());
        e.addProperty("minX", envelope.minX());
        e.addProperty("minZ", envelope.minZ());
        e.addProperty("maxX", envelope.maxX());
        e.addProperty("maxZ", envelope.maxZ());
        JsonArray poly = new JsonArray();
        for (Point2 p : envelope.polygon()) {
            JsonArray a = new JsonArray(); a.add(p.x()); a.add(p.z()); poly.add(a);
        }
        e.add("polygon", poly);
        e.addProperty("area", envelope.area());
        e.addProperty("wallClearance", envelope.wallClearance());
        e.addProperty("compactness", envelope.compactness());
        e.addProperty("shapeFormula", envelope.shapeFormula());
        return e;
    }

    private JsonObject paletteJson() {
        if (roadPalette == null) return new JsonObject();
        JsonObject o = new JsonObject();
        o.addProperty("name", roadPalette.name());
        o.addProperty("sourceDefinition", roadPalette.sourceDefinition());
        o.add("surface", strings(roadPalette.surface()));
        o.add("edgeBlend", strings(roadPalette.edgeBlend()));
        o.add("curb", strings(roadPalette.curb()));
        o.addProperty("bridgeDeck", roadPalette.bridgeDeck());
        o.addProperty("bridgeRail", roadPalette.bridgeRail());
        o.addProperty("bridgePillar", roadPalette.bridgePillar());
        o.addProperty("fillBlock", roadPalette.fillBlock());
        return o;
    }

    private JsonObject wallPaletteJson() {
        if (wallPalette == null) return new JsonObject();
        JsonObject o = new JsonObject();
        o.addProperty("name", wallPalette.name());
        o.addProperty("family", wallPalette.family());
        o.addProperty("sourceDefinition", wallPalette.sourceDefinition());
        o.add("wall", strings(wallPalette.wall()));
        o.add("foundation", strings(wallPalette.foundation()));
        o.add("cap", strings(wallPalette.cap()));
        o.addProperty("gateBlock", wallPalette.gateBlock());
        JsonObject legacy = new JsonObject();
        if (wallPalette.legacyDefinitions() != null) wallPalette.legacyDefinitions().forEach(legacy::addProperty);
        o.add("legacyDefinitions", legacy);
        return o;
    }

    private static JsonObject plotJson(Plot p) {
        JsonObject o = new JsonObject();
        o.addProperty("id", p.id());
        o.addProperty("kind", p.kind());
        o.addProperty("buildingId", p.buildingId());
        o.addProperty("category", p.category());
        o.add("origin", point3(p.origin()));
        o.addProperty("rotation", p.rotation());
        JsonObject f = new JsonObject();
        Box box = p.footprint();
        f.addProperty("minX", box.minX()); f.addProperty("minY", box.minY()); f.addProperty("minZ", box.minZ());
        f.addProperty("maxX", box.maxX()); f.addProperty("maxY", box.maxY()); f.addProperty("maxZ", box.maxZ());
        o.add("footprint", f);
        o.addProperty("sizeX", p.sizeX()); o.addProperty("sizeY", p.sizeY()); o.addProperty("sizeZ", p.sizeZ());
        JsonObject en = new JsonObject();
        if (p.entrance() != null) {
            en.add("worldOffset", point3(p.entrance().worldOffset()));
            en.add("frontCell", point3(p.entrance().frontCell()));
            en.addProperty("facing", p.entrance().facing());
            en.add("roadCell", p.entrance().roadCell() == null ? null : point3(p.entrance().roadCell()));
            en.addProperty("roadSegmentId", p.entrance().roadSegmentId());
            en.addProperty("accessible", p.entrance().accessible());
        }
        o.add("entrance", en);
        o.addProperty("frontage", p.frontage());
        o.addProperty("terrainTargetY", p.terrainTargetY());
        JsonObject cl = new JsonObject();
        if (p.clearances() != null) p.clearances().forEach(cl::addProperty);
        o.add("clearances", cl);
        o.add("dependencies", strings(p.dependencies()));
        JsonObject mats = new JsonObject();
        if (p.materials() != null) p.materials().forEach(mats::addProperty);
        o.add("materials", mats);
        o.addProperty("requiresCreate", p.requiresCreate());
        o.addProperty("estimatedPadCost", p.estimatedPadCost());
        o.addProperty("note", p.note());
        return o;
    }

    private static Plot plotFrom(JsonObject o) {
        Box f = new Box(integer(obj(o, "footprint"), "minX"), integer(obj(o, "footprint"), "minY"), integer(obj(o, "footprint"), "minZ"),
                integer(obj(o, "footprint"), "maxX"), integer(obj(o, "footprint"), "maxY"), integer(obj(o, "footprint"), "maxZ"));
        JsonObject en = obj(o, "entrance");
        Entrance entrance = null;
        if (en != null && en.has("frontCell")) {
            Point3 rc = en.has("roadCell") && en.get("roadCell").isJsonObject() ? point3From(en.getAsJsonObject("roadCell")) : null;
            entrance = new Entrance(point3From(obj(en, "worldOffset")), point3From(obj(en, "frontCell")),
                    str(en, "facing"), rc, str(en, "roadSegmentId"), bool(en, "accessible"));
        }
        Map<String, Integer> cl = new LinkedHashMap<>();
        if (o.has("clearances")) o.getAsJsonObject("clearances").entrySet().forEach(e -> cl.put(e.getKey(), e.getValue().getAsInt()));
        Map<String, Integer> mats = new LinkedHashMap<>();
        if (o.has("materials")) o.getAsJsonObject("materials").entrySet().forEach(e -> mats.put(e.getKey(), e.getValue().getAsInt()));
        return new Plot(str(o, "id"), str(o, "kind"), str(o, "buildingId"), str(o, "category"),
                point3From(obj(o, "origin")), integer(o, "rotation"), f, integer(o, "sizeX"),
                integer(o, "sizeY"), integer(o, "sizeZ"), entrance, str(o, "frontage"),
                integer(o, "terrainTargetY"), cl, strings(o, "dependencies"), mats,
                bool(o, "requiresCreate"), dbl(o, "estimatedPadCost"), str(o, "note"));
    }

    private static JsonObject point3(Point3 p) {
        if (p == null) return null;
        JsonObject o = new JsonObject();
        o.addProperty("x", p.x()); o.addProperty("y", p.y()); o.addProperty("z", p.z());
        return o;
    }

    private static Point3 point3From(JsonObject o) {
        return o == null ? new Point3(0, 0, 0) : new Point3(integer(o, "x"), integer(o, "y"), integer(o, "z"));
    }

    private static JsonArray strings(List<String> values) {
        JsonArray a = new JsonArray();
        if (values != null) for (String s : values) a.add(s);
        return a;
    }

    private static List<String> strings(JsonObject o, String key) {
        List<String> out = new ArrayList<>();
        if (o != null && o.has(key) && o.get(key).isJsonArray()) {
            for (JsonElement e : o.getAsJsonArray(key)) if (!e.isJsonNull()) out.add(e.getAsString());
        }
        return out;
    }

    private static JsonObject obj(JsonObject o, String key) {
        return o != null && o.has(key) && o.get(key).isJsonObject() ? o.getAsJsonObject(key) : null;
    }

    private static JsonObject parseObject(JsonElement e) { return e.getAsJsonObject(); }
    private static String str(JsonObject o, String key) {
        return o != null && o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : "";
    }
    private static int integer(JsonObject o, String key) {
        return o != null && o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsInt() : 0;
    }
    private static double dbl(JsonObject o, String key) {
        return o != null && o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsDouble() : 0;
    }
    private static boolean bool(JsonObject o, String key) {
        return o != null && o.has(key) && !o.get(key).isJsonNull() && o.get(key).getAsBoolean();
    }
    private static UUID parseUuid(String value) {
        try { return UUID.fromString(value); } catch (Exception e) { return new UUID(0, 0); }
    }
}

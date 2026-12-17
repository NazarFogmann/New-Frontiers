// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.footpath;

import com.newfrontiers.bridge.BridgeAssetDefinition;
import com.newfrontiers.bridge.BridgeAssetRegistry;
import com.newfrontiers.construction.AdaptationOperation;
import com.newfrontiers.construction.BuildingDefinition;
import com.newfrontiers.construction.BuildingInstance;
import com.newfrontiers.construction.BuildingRegistry;
import com.newfrontiers.construction.ConstructionProject;
import com.newfrontiers.construction.ConstructionService;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import com.newfrontiers.territory.RoadRoutePlanner;
import com.newfrontiers.territory.ServerRoadTerrainProbe;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Persistent, bounded, deterministic inter-settlement pedestrian route service. */
public final class FootpathService {
    private static final Logger LOGGER = LoggerFactory.getLogger(FootpathService.class);
    private static final int CONNECTION_RADIUS = 56;
    private static final int ROUTE_RADIUS = 32;
    private static final int MAX_ROUTE_POINTS = 4096;
    private static final Set<String> ROAD_CONNECTION_BLOCKS = Set.of(
            "minecraft:dirt_path", "minecraft:gravel", "minecraft:coarse_dirt");

    public record NetworkPlanResult(List<FootpathRoute> routes, int created, int existing, int blocked,
                                    List<String> notes) {
    }

    public record BuildResult(FootpathRoute route, UUID projectId, int operationCount, boolean reusedProject,
                              String message) {
    }

    private static FootpathService current;
    private final SettlementService settlements;
    private final NewFrontiersWorldData data;
    private final ConstructionService construction;
    private final MinecraftServer server;

    private FootpathService(SettlementService settlements, ConstructionService construction,
                            MinecraftServer server) {
        this.settlements = settlements;
        this.data = settlements.worldData();
        this.construction = construction;
        this.server = server;
    }

    public static FootpathService start(SettlementService settlements, ConstructionService construction,
                                        MinecraftServer server) {
        FootpathService service = new FootpathService(settlements, construction, server);
        current = service;
        service.reconcileAll();
        LOGGER.info("Footpath service ready: {} route(s)", service.data.footpaths().size());
        return service;
    }

    public static Optional<FootpathService> current() {
        return Optional.ofNullable(current);
    }

    public static void clear() {
        current = null;
    }

    public void stop() {
        current = null;
    }

    public List<FootpathRoute> routes() {
        return data.footpaths();
    }

    public NetworkPlanResult planNetwork() throws SettlementDataException {
        reconcileAll();
        List<FootpathNetworkPlanner.Node> nodes = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        for (SettlementRecord settlement : settlements.list()) {
            ServerLevel level = server.getLevel(settlement.dimension());
            if (level == null || !level.isLoaded(settlement.center())) {
                notes.add("skipped settlement " + settlement.id() + ": centre chunk unloaded");
                continue;
            }
            FootpathRoute.Point connection = findRoadConnection(level, settlement);
            if (connection == null) {
                notes.add("skipped settlement " + settlement.id()
                        + ": no loaded road/entrance connection point found");
                continue;
            }
            nodes.add(new FootpathNetworkPlanner.Node(settlement.id(), settlement.name(),
                    settlement.dimension().location().toString(),
                    new FootpathRoute.Point(settlement.center().getX(), settlement.center().getY(),
                            settlement.center().getZ()), connection));
        }
        List<FootpathNetworkPlanner.Edge> edges = FootpathNetworkPlanner.planMst(nodes);
        int created = 0, existing = 0, blocked = 0;
        for (FootpathNetworkPlanner.Edge edge : edges) {
            Optional<FootpathRoute> prior = data.footpath(edge.routeId());
            if (prior.isPresent()) {
                FootpathRoute reconciled = reconcile(prior.get());
                if (reconciled.status() != FootpathRoute.Status.BLOCKED) {
                    existing++;
                    continue;
                }
                // Stable route ID: retry previously blocked deterministic planning without duplicating.
                FootpathRoute retried = planRoute(edge);
                data.updateFootpath(retried);
                existing++;
                if (retried.status() == FootpathRoute.Status.BLOCKED) blocked++;
                continue;
            }
            FootpathRoute route = planRoute(edge);
            data.addFootpath(route);
            created++;
            if (route.status() == FootpathRoute.Status.BLOCKED) blocked++;
        }
        return new NetworkPlanResult(data.footpaths(), created, existing, blocked, List.copyOf(notes));
    }

    public BuildResult buildRoute(UUID routeId) throws SettlementDataException {
        FootpathRoute route = data.footpath(routeId)
                .orElseThrow(() -> new SettlementDataException("unknown footpath route: " + routeId));
        route = reconcile(route);
        if (route.status() == FootpathRoute.Status.COMPLETED) {
            return new BuildResult(route, route.projectId(), 0, true, "route already COMPLETED; no duplicate build");
        }
        if (route.status() == FootpathRoute.Status.BLOCKED) {
            throw new SettlementDataException("footpath route is BLOCKED: " + route.message());
        }
        if (route.status() == FootpathRoute.Status.IN_PROGRESS && route.projectId() != null) {
            return new BuildResult(route, route.projectId(), 0, true,
                    "route already has active sitework project; no duplicate project/operations");
        }
        if (route.points().isEmpty()) {
            throw new SettlementDataException("footpath route has no planned path points");
        }
        ServerLevel level = server.getLevel(settlementDimension(route));
        if (level == null) {
            route = route.withStatus(FootpathRoute.Status.BLOCKED, "dimension not loaded", now());
            data.updateFootpath(route);
            throw new SettlementDataException("footpath dimension not loaded: " + route.dimension());
        }
        Set<Long> protectedCells = protectedCellsForRoute(level, route);
        String bridgeAssetId = selectBridgeAsset(route.settlementA(), route.settlementB());
        FootpathRouteBuilder.Plan plan = FootpathRouteBuilder.plan(route.points(),
                footpathTerrain(level, route, protectedCells), bridgeAssetId);
        if (!plan.valid()) {
            route = route.withStatus(FootpathRoute.Status.BLOCKED, plan.reason(), now());
            data.updateFootpath(route);
            throw new SettlementDataException("footpath build blocked: " + plan.reason());
        }
        List<AdaptationOperation> ops = new ArrayList<>();
        for (FootpathRouteBuilder.Operation op : plan.operations()) {
            ops.add(new AdaptationOperation(op.x(), op.y(), op.z(), op.blockState()));
        }
        SettlementDataException lastError = null;
        for (UUID owner : ownerCandidates(route)) {
            if (!data.get(owner).isPresent()) continue;
            try {
                ConstructionService.SiteworkJobResult job = construction.planCityBlueprintSiteworkJob(
                        owner, "footpath " + route.id() + " path=" + plan.pathCells()
                                + " bridge=" + plan.bridgeCells() + " stairs=" + plan.stairCells(),
                        ops, 48_000);
                FootpathRoute updated = route.withProject(job.projectId(), FootpathRoute.Status.IN_PROGRESS,
                        "sitework project " + job.projectId() + " planned; ops=" + ops.size()
                                + " bridges=" + plan.bridgeCells() + " stairs=" + plan.stairCells(), now());
                data.updateFootpath(updated);
                return new BuildResult(updated, job.projectId(), ops.size(), false,
                        "footpath sitework planned via normal central-warehouse material flow");
            } catch (SettlementDataException e) {
                lastError = e;
            }
        }
        String reason = lastError == null ? "no owner settlement available" : lastError.getMessage();
        route = route.withStatus(FootpathRoute.Status.BLOCKED, reason, now());
        data.updateFootpath(route);
        throw new SettlementDataException("footpath build blocked: " + reason);
    }

    public FootpathRoute reconcile(UUID routeId) throws SettlementDataException {
        FootpathRoute route = data.footpath(routeId)
                .orElseThrow(() -> new SettlementDataException("unknown footpath route: " + routeId));
        return reconcile(route);
    }

    public void reconcileAll() {
        for (FootpathRoute route : data.footpaths()) {
            try {
                reconcile(route);
            } catch (Exception e) {
                LOGGER.warn("Footpath reconciliation failed for {}: {}", route.id(), e.getMessage());
            }
        }
    }

    private FootpathRoute reconcile(FootpathRoute route) throws SettlementDataException {
        if (route.status() != FootpathRoute.Status.IN_PROGRESS || route.projectId() == null) return route;
        ConstructionProject project = data.project(route.projectId()).orElse(null);
        if (project == null) {
            FootpathRoute updated = route.withStatus(FootpathRoute.Status.BLOCKED,
                    "footpath sitework project missing after reconciliation", now());
            data.updateFootpath(updated);
            return updated;
        }
        if (project.status().name().equals("COMPLETED")) {
            FootpathRoute updated = route.withStatus(FootpathRoute.Status.COMPLETED,
                    "footpath sitework project completed and validated", now());
            data.updateFootpath(updated);
            return updated;
        }
        if (project.status().name().equals("FAILED") || project.status().name().equals("CANCELLED")) {
            FootpathRoute updated = route.withStatus(FootpathRoute.Status.BLOCKED,
                    "footpath sitework project " + project.status() + ": " + project.message(), now());
            data.updateFootpath(updated);
            return updated;
        }
        return route;
    }

    private FootpathRoute planRoute(FootpathNetworkPlanner.Edge edge) {
        long tick = now();
        FootpathRoute.Point start = edge.a().connection();
        FootpathRoute.Point end = edge.b().connection();
        try {
            ServerLevel level = server.getLevel(settlementDimension(edge.a().settlementId()));
            if (level == null) {
                return blockedRoute(edge, start, end, "dimension not loaded", tick);
            }
            SettlementRecord recordA = data.get(edge.a().settlementId()).orElse(null);
            SettlementRecord recordB = data.get(edge.b().settlementId()).orElse(null);
            if (recordA == null || recordB == null) {
                return blockedRoute(edge, start, end, "settlement missing", tick);
            }
            Set<Long> protectedCells = protectedCells(level, recordA, recordB);
            Set<Long> allowedEndpoints = Set.of(key(start.x(), start.z()), key(end.x(), end.z()));
            String bridgeAssetId = selectBridgeAsset(edge.a().settlementId(), edge.b().settlementId());
            BridgeAssetDefinition bridgeAsset = BridgeAssetRegistry.current().get(bridgeAssetId)
                    .orElseGet(BridgeAssetRegistry.current()::defaultAsset);
            RoadRoutePlanner.Terrain terrain = routeTerrain(level, protectedCells, allowedEndpoints, start, end,
                    Math.max(start.y(), end.y()), bridgeAsset);
            RoadRoutePlanner.Plan planned = RoadRoutePlanner.plan(terrain, start.x(), start.z(),
                    end.x(), end.z(), ROUTE_RADIUS, RoadRoutePlanner.INTER_SETTLEMENT_MAX_NODES);
            if (!planned.feasible()) {
                return blockedRoute(edge, start, end,
                        "route infeasible/blocked: " + planned.reason(), tick);
            }
            List<FootpathRoute.PathPoint> points = new ArrayList<>();
            for (RoadRoutePlanner.Step step : planned.path()) {
                RoadRoutePlanner.Cell cell = terrain.sample(step.x(), step.z());
                int pathY = step.surfaceY() + 1;
                if (pathY <= 0) {
                    return blockedRoute(edge, start, end, "invalid route surface elevation", tick);
                }
                boolean suspension = step.action() == RoadRoutePlanner.Action.BRIDGE_SUSPENSION;
                boolean bridge = suspension || step.action() == RoadRoutePlanner.Action.BRIDGE_DEEP_WATER
                        || cell.waterDepth() > RoadRoutePlanner.BRIDGE_DEPTH_THRESHOLD;
                points.add(new FootpathRoute.PathPoint(step.x(), pathY, step.z(), bridge, cell.waterDepth(),
                        suspension));
            }
            if (points.isEmpty() || points.size() > MAX_ROUTE_POINTS) {
                return blockedRoute(edge, start, end, "route points empty or exceed bounded "
                        + MAX_ROUTE_POINTS, tick);
            }
            // Never claim a planned crossing without a dry, continuous, supported build check.
            FootpathRouteBuilder.Plan validation = FootpathRouteBuilder.plan(points, footpathTerrain(level,
                    new FootpathRoute(edge.routeId(), edge.a().settlementId(), edge.b().settlementId(),
                            edge.dimension(), start, end, points, FootpathRoute.Status.PLANNED, null, "",
                            tick, tick), protectedCells), bridgeAssetId);
            if (!validation.valid()) {
                return blockedRoute(edge, start, end, "planned route validation failed: " + validation.reason(), tick);
            }
            FootpathRoute.PathPoint first = points.get(0);
            FootpathRoute.PathPoint last = points.get(points.size() - 1);
            String message = "deterministic dirt_path route planned; points=" + points.size()
                    + " bridges=" + planned.bridgeCells() + " suspensionSpans=" + planned.suspensionSpans()
                    + " suspensionCells=" + planned.suspensionBridgeCells()
                    + " shallowFills=" + planned.fillCells()
                    + " maxGradient=" + planned.maxGradientPercent() + "%/45deg; route length="
                    + String.format(java.util.Locale.ROOT, "%.1f", edge.distanceBlocks()) + " blocks";
            return new FootpathRoute(edge.routeId(), edge.a().settlementId(), edge.b().settlementId(),
                    edge.dimension(),
                    new FootpathRoute.Point(first.x(), first.y(), first.z()),
                    new FootpathRoute.Point(last.x(), last.y(), last.z()),
                    points, FootpathRoute.Status.PLANNED, null, message, tick, tick);
        } catch (RuntimeException e) {
            return blockedRoute(edge, start, end, "route planning error: " + e.getMessage(), tick);
        }
    }

    private FootpathRoute blockedRoute(FootpathNetworkPlanner.Edge edge, FootpathRoute.Point start,
                                       FootpathRoute.Point end, String reason, long tick) {
        return new FootpathRoute(edge.routeId(), edge.a().settlementId(), edge.b().settlementId(),
                edge.dimension(), start, end, List.of(), FootpathRoute.Status.BLOCKED,
                null, reason == null ? "blocked" : reason, tick, tick);
    }

    private FootpathRouteBuilder.Terrain footpathTerrain(ServerLevel level, FootpathRoute route,
                                                          Set<Long> protectedCells) {
        return (x, z) -> columnAt(level, x, z, route.start().y(), protectedCells);
    }

    private FootpathRouteBuilder.Column columnAt(ServerLevel level, int x, int z, int fallbackY,
                                                  Set<Long> protectedCells) {
        int probeY = Math.max(level.getMinBuildHeight(), Math.min(level.getMaxBuildHeight() - 1,
                Math.abs(fallbackY) > 1 ? fallbackY : 64));
        ServerRoadTerrainProbe probe = new ServerRoadTerrainProbe(level, probeY);
        RoadRoutePlanner.Cell cell = probe.sample(x, z);
        if (!cell.loaded()) return new FootpathRouteBuilder.Column(x, z, 0, 0, 0, false, "");
        // Column.groundY is the solid bed/top block; water surface is groundY + waterDepth.
        int waterDepth = cell.water() ? cell.waterDepth() : 0;
        int groundY = cell.water() ? cell.surfaceY() - waterDepth : cell.surfaceY();
        int targetY = cell.water() ? groundY + waterDepth + 1 : groundY + 1;
        int solidY = groundY;
        String topId = blockIdAt(level, x, solidY, z);
        String existing = "";
        if (!cell.water() && isRoadSurface(topId)) {
            groundY = solidY - 1;
            existing = topId;
            targetY = solidY;
        } else if (!cell.water()) {
            existing = "";
        } else {
            existing = "";
        }
        int obstructionTop = level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z) - 1;
        int obstructionHeight = 0;
        if (!cell.water() && obstructionTop > solidY) {
            String topBlock = blockIdAt(level, x, obstructionTop, z);
            if (topBlock.contains("leaves") || topBlock.contains("_log") || topBlock.contains("_wood")
                    || topBlock.contains("grass") || topBlock.contains("flower") || topBlock.contains("bush")
                    || topBlock.contains("vine") || topBlock.contains("crop")) {
                obstructionHeight = Math.max(0, obstructionTop - groundY);
            }
        }
        if (existing.isBlank()) {
            String atTarget = blockIdAt(level, x, targetY, z);
            if (isRoadSurface(atTarget)) existing = atTarget;
        }
        return new FootpathRouteBuilder.Column(x, z, groundY, waterDepth, obstructionHeight, true, existing,
                protectedCells.contains(key(x, z)));
    }

    private RoadRoutePlanner.Terrain routeTerrain(ServerLevel level, Set<Long> protectedCells,
                                                   Set<Long> allowedEndpoints, FootpathRoute.Point start,
                                                   FootpathRoute.Point end, int probeY,
                                                   BridgeAssetDefinition bridgeAsset) {
        return new RoadRoutePlanner.Terrain() {
            @Override
            public RoadRoutePlanner.Cell sample(int x, int z) {
                ServerRoadTerrainProbe probe = new ServerRoadTerrainProbe(level,
                        Math.max(level.getMinBuildHeight(), Math.min(level.getMaxBuildHeight() - 1, probeY)));
                RoadRoutePlanner.Cell base = probe.sample(x, z);
                if (!base.loaded()) return base;
                int groundY = base.surfaceY();
                if (!base.water()) {
                    String id = blockIdAt(level, x, groundY, z);
                    if (isRoadSurface(id)) groundY = Math.max(level.getMinBuildHeight(), groundY - 1);
                }
                boolean protectedArea = protectedCells.contains(key(x, z)) && !allowedEndpoints.contains(key(x, z));
                return new RoadRoutePlanner.Cell(x, z, groundY, true, base.water(), base.waterDepth(),
                        base.largeWaterBody(), protectedArea);
            }

            @Override
            public boolean suspensionBridgeheadAllowed(int x, int z, int dirX, int dirZ) {
                return bridgeheadFootprintAllowed(level, protectedCells, x, z, dirX, dirZ, probeY, bridgeAsset);
            }
        };
    }

    private static boolean bridgeheadFootprintAllowed(ServerLevel level, Set<Long> protectedCells,
                                                      int x, int z, int dirX, int dirZ, int probeY,
                                                      BridgeAssetDefinition asset) {
        int half = asset.deckWidth() / 2;
        int anchorOffset = half + 2;
        int perpX = -dirZ;
        int perpZ = dirX;
        ServerRoadTerrainProbe probe = new ServerRoadTerrainProbe(level, Math.max(level.getMinBuildHeight(),
                Math.min(level.getMaxBuildHeight() - 1, probeY)));
        for (int off = -anchorOffset; off <= anchorOffset; off++) {
            int cx = x + perpX * off;
            int cz = z + perpZ * off;
            if (protectedCells.contains(key(cx, cz))) return false;
            RoadRoutePlanner.Cell cell = probe.sample(cx, cz);
            if (!cell.loaded() || cell.water() || cell.protectedArea()) return false;
            if (cell.surfaceY() <= level.getMinBuildHeight() || cell.surfaceY() >= level.getMaxBuildHeight() - 1) {
                return false;
            }
        }
        return true;
    }

    private FootpathRoute.Point findRoadConnection(ServerLevel level, SettlementRecord settlement) {
        int cx = settlement.center().getX(), cz = settlement.center().getZ();
        List<int[]> offsets = new ArrayList<>();
        for (int dx = -CONNECTION_RADIUS; dx <= CONNECTION_RADIUS; dx++) {
            for (int dz = -CONNECTION_RADIUS; dz <= CONNECTION_RADIUS; dz++) {
                offsets.add(new int[] {dx, dz});
            }
        }
        offsets.sort(Comparator.comparingInt((int[] o) -> o[0] * o[0] + o[1] * o[1])
                .thenComparingInt(o -> o[0]).thenComparingInt(o -> o[1]));
        for (int[] offset : offsets) {
            int x = cx + offset[0], z = cz + offset[1];
            BlockPos probe = new BlockPos(x, settlement.center().getY(), z);
            if (!level.isLoaded(probe)) continue;
            int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
            String id = blockIdAt(level, x, top, z);
            if (ROAD_CONNECTION_BLOCKS.contains(id)) {
                return new FootpathRoute.Point(x, top, z);
            }
        }
        // Fallback to a real completed building entrance (prefer central warehouse, then nearest/deterministic).
        List<BuildingInstance> buildings = new ArrayList<>(data.buildingsForSettlement(settlement.id()));
        buildings.sort(Comparator.comparing((BuildingInstance b) -> {
            BuildingDefinition d = BuildingRegistry.current().get(b.buildingId()).orElse(null);
            return d != null && d.isCentralWarehouse() ? 0 : 1;
        }).thenComparing(b -> b.id().toString()));
        for (BuildingInstance building : buildings) {
            BuildingDefinition def = BuildingRegistry.current().get(building.buildingId()).orElse(null);
            if (def == null || def.entranceOffset() == null) continue;
            ConstructionProject project = data.projectsForSettlement(settlement.id()).stream()
                    .filter(p -> p.origin().equals(building.origin())
                            && p.buildingId().equals(building.buildingId()))
                    .max(Comparator.comparingLong(ConstructionProject::updatedTick)).orElse(null);
            int rotation = project == null ? 0 : project.rotation();
            int width = def.structure().size().getX(), depth = def.structure().size().getZ();
            BlockPos eo = def.entranceOffset();
            int fdx, fdz;
            if (eo.getZ() == 0) { fdx = 0; fdz = -1; }
            else if (eo.getZ() >= depth - 1) { fdx = 0; fdz = 1; }
            else if (eo.getX() == 0) { fdx = -1; fdz = 0; }
            else { fdx = 1; fdz = 0; }
            int[] front = com.newfrontiers.construction.BlueprintRotation.rotateOffset(
                    fdx, 0, fdz, 1, 1, rotation);
            int[] rotatedEntrance = com.newfrontiers.construction.BlueprintRotation.rotateOffset(
                    eo.getX(), eo.getY(), eo.getZ(), width, depth, rotation);
            int x = building.origin().getX() + rotatedEntrance[0] + front[0];
            int z = building.origin().getZ() + rotatedEntrance[2] + front[2];
            int y = building.origin().getY();
            if (level.isLoaded(new BlockPos(x, y, z))) {
                return new FootpathRoute.Point(x, y, z);
            }
        }
        return null;
    }

    private Set<Long> protectedCells(ServerLevel level, SettlementRecord a, SettlementRecord b) {
        Set<Long> protectedCells = new HashSet<>();
        BuildingRegistry registry = BuildingRegistry.current();
        for (BuildingInstance building : data.buildings()) {
            if (!building.dimension().equals(a.dimension()) && !building.dimension().equals(b.dimension())) continue;
            BuildingDefinition def = registry.get(building.buildingId()).orElse(null);
            if (def == null) continue;
            addFootprint(protectedCells, building.origin(), def.structure().size(), 0);
        }
        for (ConstructionProject project : data.projects()) {
            if (project.status().isTerminal()) continue;
            if (!project.dimension().equals(a.dimension()) && !project.dimension().equals(b.dimension())) continue;
            BuildingDefinition def = registry.get(project.buildingId()).orElse(null);
            if (def == null) continue;
            addFootprint(protectedCells, project.origin(), def.structure().size(), project.rotation());
        }
        return protectedCells;
    }

    private static void addFootprint(Set<Long> set, BlockPos origin, Vec3i size, int rotation) {
        int steps = com.newfrontiers.construction.BlueprintRotation.normalize(rotation);
        int w = com.newfrontiers.construction.BlueprintRotation.rotatedWidth(size.getX(), size.getZ(), steps);
        int d = com.newfrontiers.construction.BlueprintRotation.rotatedDepth(size.getX(), size.getZ(), steps);
        for (int x = origin.getX() - 2; x < origin.getX() + w + 2; x++) {
            for (int z = origin.getZ() - 2; z < origin.getZ() + d + 2; z++) {
                set.add(key(x, z));
            }
        }
    }

    private String selectBridgeAsset(UUID settlementA, UUID settlementB) {
        SettlementRecord a = data.get(settlementA).orElse(null);
        SettlementRecord b = data.get(settlementB).orElse(null);
        return BridgeAssetRegistry.current().selectFor(
                a == null ? "" : a.cultureId(), b == null ? "" : b.cultureId(),
                a == null ? null : a.stage(), b == null ? null : b.stage()).id().toString();
    }

    private Set<Long> protectedCellsForRoute(ServerLevel level, FootpathRoute route) {
        SettlementRecord a = data.get(route.settlementA()).orElse(null);
        SettlementRecord b = data.get(route.settlementB()).orElse(null);
        if (a == null || b == null) return Set.of();
        return protectedCells(level, a, b);
    }

    private List<UUID> ownerCandidates(FootpathRoute route) {
        List<UUID> result = new ArrayList<>();
        String a = route.settlementA().toString(), b = route.settlementB().toString();
        UUID first = a.compareTo(b) <= 0 ? route.settlementA() : route.settlementB();
        UUID second = first.equals(route.settlementA()) ? route.settlementB() : route.settlementA();
        result.add(first);
        if (!second.equals(first)) result.add(second);
        return result;
    }

    private ResourceKey<Level> settlementDimension(FootpathRoute route) {
        var loc = net.minecraft.resources.ResourceLocation.tryParse(route.dimension());
        if (loc == null) loc = net.minecraft.resources.ResourceLocation.withDefaultNamespace("overworld");
        return ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION, loc);
    }

    private ResourceKey<Level> settlementDimension(UUID settlementId) {
        return data.get(settlementId).map(SettlementRecord::dimension)
                .orElse(Level.OVERWORLD);
    }

    private static String blockIdAt(ServerLevel level, int x, int y, int z) {
        BlockPos pos = new BlockPos(x, y, z);
        if (!level.isLoaded(pos)) return "";
        BlockState state = level.getBlockState(pos);
        return BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
    }

    private static boolean isRoadSurface(String id) {
        if (id == null) return false;
        String base = id.split("\\[", 2)[0];
        return base.equals("minecraft:dirt_path") || base.equals("minecraft:gravel")
                || base.equals("minecraft:coarse_dirt") || base.equals("minecraft:stone_bricks")
                || base.equals("minecraft:cobblestone") || base.equals("minecraft:oak_stairs");
    }

    private static long key(int x, int z) {
        return (((long) x) << 32) ^ (z & 0xffffffffL);
    }

    private static long now() {
        return com.newfrontiers.core.simulation.SimulationClock.ticksThisSession();
    }
}

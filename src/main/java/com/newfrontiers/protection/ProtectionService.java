// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.protection;

import com.newfrontiers.construction.BuildingDefinition;
import com.newfrontiers.construction.BuildingInstance;
import com.newfrontiers.construction.BuildingRegistry;
import com.newfrontiers.construction.CentralWarehouse;
import com.newfrontiers.construction.ConstructionProject;
import com.newfrontiers.construction.FarmRecord;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.footpath.FootpathRoute;
import com.newfrontiers.lifecycle.SettlementLifecycleRecord;
import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.npc.NpcEntity;
import com.newfrontiers.railway.RailwayConstructionProject;
import com.newfrontiers.railway.RailwaySegment;
import com.newfrontiers.railway.RailwayStation;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.TerritoryPlan;
import com.newfrontiers.warfare.FactionCombatRuntime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Server-authoritative settlement protection. Claims are indexed by chunk and derived from
 * active settlement lifecycle, territory polygons and owned structural/asset records. The lookup
 * is bounded to the interaction's chunk plus at most the claims registered for that chunk.
 */
public final class ProtectionService {
    private static final Logger LOGGER = LoggerFactory.getLogger(ProtectionService.class);
    private static ProtectionService current;

    private final NewFrontiersWorldData data;
    private final MinecraftServer server;
    private ClaimIndex index = new ClaimIndex(-1L);
    private long blockedAttempts;
    private long allowedBypasses;

    private ProtectionService(NewFrontiersWorldData data, MinecraftServer server) {
        this.data = data;
        this.server = server;
    }

    public static ProtectionService start(NewFrontiersWorldData data, MinecraftServer server) {
        ProtectionService service = new ProtectionService(data, server);
        current = service;
        service.refreshClaims();
        LOGGER.info("Settlement protection service ready: {} indexed entries", service.index.count);
        return service;
    }

    public static Optional<ProtectionService> current() {
        return Optional.ofNullable(current);
    }

    public void stop() {
        current = null;
    }

    public static void clear() {
        current = null;
    }

    public long blockedAttempts() { return blockedAttempts; }
    public long allowedBypasses() { return allowedBypasses; }

    public void recordPlayerPlacement(Level level, BlockPos pos) {
        if (level == null || pos == null || level.isClientSide()) return;
        try {
            data.recordProtectedPlayerBlock(level.dimension(), pos);
        } catch (Exception ignored) {
        }
    }

    public void recordBlocked(Level level, BlockPos pos, UUID settlementId, String detail) {
        blockedAttempts++;
        if (blockedAttempts <= 16 || blockedAttempts % 100 == 0) {
            LOGGER.info("Protected settlement {} blocked unauthorized action at {} ({}) count={}",
                    settlementId, pos.toShortString(), detail, blockedAttempts);
        }
    }

    public void recordAdminBypass(Player player, UUID settlementId, String detail) {
        recordAdminBypassId(player.getUUID(), settlementId, detail);
    }

    public void recordAdminBypassId(UUID playerId, UUID settlementId, String detail) {
        recordAdminBypassActor(String.valueOf(playerId), settlementId, detail);
    }

    public void recordAdminBypassActor(String actor, UUID settlementId, String detail) {
        allowedBypasses++;
        if (allowedBypasses <= 16 || allowedBypasses % 100 == 0) {
            LOGGER.info("Admin bypass {} allowed at settlement {} detail={} count={}",
                    actor, settlementId, detail, allowedBypasses);
        }
    }

    private record ChunkKey(int x, int z) {
    }

    private sealed interface Entry permits TerritoryEntry, EnvelopeEntry, RectEntry {
        UUID settlementId();
        String dimension();
        boolean contains(int x, int z);
    }

    private record TerritoryEntry(UUID settlementId, String dimension, TerritoryPlan plan) implements Entry {
        @Override
        public boolean contains(int x, int z) {
            return plan.inside(x, z);
        }
    }

    private record EnvelopeEntry(UUID settlementId, String dimension, int minX, int minZ, int maxX, int maxZ,
                                 List<com.newfrontiers.planning.CityBlueprint.Point2> polygon) implements Entry {
        @Override
        public boolean contains(int x, int z) {
            if (x < minX || x > maxX || z < minZ || z > maxZ || polygon.size() < 3) return false;
            boolean inside = false;
            for (int i = 0, j = polygon.size() - 1; i < polygon.size(); j = i++) {
                var a = polygon.get(i);
                var b = polygon.get(j);
                boolean crosses = ((a.z() > z) != (b.z() > z))
                        && (x < (double) (b.x() - a.x()) * (z - a.z()) / (b.z() - a.z()) + a.x());
                if (crosses) inside = !inside;
            }
            return inside;
        }
    }

    private record RectEntry(UUID settlementId, String dimension, int minX, int minZ, int maxX, int maxZ,
                             String kind) implements Entry {
        @Override
        public boolean contains(int x, int z) {
            return x >= minX && x <= maxX && z >= minZ && z <= maxZ;
        }
    }

    public record ClaimHit(UUID settlementId, String dimension, String kind) {
    }

    private static final class ClaimIndex {
        final long revision;
        final Map<ChunkKey, List<Entry>> entries = new HashMap<>();
        int count;

        ClaimIndex(long revision) { this.revision = revision; }

        void add(Entry entry, int minX, int minZ, int maxX, int maxZ) {
            int minCx = Math.floorDiv(minX, 16), maxCx = Math.floorDiv(maxX, 16);
            int minCz = Math.floorDiv(minZ, 16), maxCz = Math.floorDiv(maxZ, 16);
            for (int cx = minCx; cx <= maxCx; cx++) {
                for (int cz = minCz; cz <= maxCz; cz++) {
                    entries.computeIfAbsent(new ChunkKey(cx, cz), ignored -> new ArrayList<>()).add(entry);
                    count++;
                }
            }
        }
    }

    private ClaimIndex ensureIndex() {
        if (index.revision != data.protectionRevision()) refreshClaims();
        return index;
    }

    public synchronized void refreshClaims() {
        ClaimIndex next = new ClaimIndex(data.protectionRevision());
        BuildingRegistry registry = BuildingRegistry.current();
        for (SettlementRecord settlement : data.settlements()) {
            SettlementLifecycleRecord lifecycle = data.lifecycle(settlement.id()).orElse(null);
            if (lifecycle != null && !lifecycle.state().isActive()) continue;
            UUID id = settlement.id();
            data.territoryPlan(id).ifPresent(plan -> {
                next.add(new TerritoryEntry(id, plan.dimensionId(), plan), plan.minX(), plan.minZ(),
                        plan.maxX(), plan.maxZ());
            });
            String settlementDimension = settlement.dimension().location().toString();
            data.settlementBlueprintArchive(id).ifPresent(json -> {
                try {
                    var archive = com.newfrontiers.planning.CityBlueprintArchive.fromJson(json);
                    var blueprint = archive.currentBlueprint();
                    var envelope = blueprint == null ? null : blueprint.envelope();
                    if (envelope != null && envelope.polygon() != null && envelope.polygon().size() >= 3) {
                        EnvelopeEntry entry = new EnvelopeEntry(id, settlementDimension, envelope.minX(),
                                envelope.minZ(), envelope.maxX(), envelope.maxZ(), envelope.polygon());
                        next.add(entry, envelope.minX(), envelope.minZ(), envelope.maxX(), envelope.maxZ());
                    }
                } catch (RuntimeException e) {
                    LOGGER.warn("Could not index blueprint envelope claim for {}: {}", id, e.getMessage());
                }
            });
            for (BuildingInstance building : data.buildingsForSettlement(id)) {
                BuildingDefinition def = registry.get(building.buildingId()).orElse(null);
                if (def == null) continue;
                int w = def.structure().size().getX(), d = def.structure().size().getZ();
                addRect(next, id, building.dimension().location().toString(), building.origin(),
                        w + 2, d + 2, "building:" + building.buildingId());
            }
            for (ConstructionProject project : data.projectsForSettlement(id)) {
                BuildingDefinition def = registry.get(project.buildingId()).orElse(null);
                if (def == null) continue;
                int w = com.newfrontiers.construction.BlueprintRotation.rotatedWidth(
                        def.structure().size().getX(), def.structure().size().getZ(), project.rotation());
                int d = com.newfrontiers.construction.BlueprintRotation.rotatedDepth(
                        def.structure().size().getX(), def.structure().size().getZ(), project.rotation());
                addRect(next, id, project.dimension().location().toString(), project.origin(),
                        w + 2, d + 2, "project:" + project.buildingId());
            }
            for (FarmRecord farm : data.farms()) {
                if (!farm.settlementId().equals(id)) continue;
                BuildingDefinition def = registry.get(farm.buildingId()).orElse(null);
                if (def == null) continue;
                int w = com.newfrontiers.construction.BlueprintRotation.rotatedWidth(
                        def.structure().size().getX(), def.structure().size().getZ(), farm.rotation());
                int d = com.newfrontiers.construction.BlueprintRotation.rotatedDepth(
                        def.structure().size().getX(), def.structure().size().getZ(), farm.rotation());
                addRect(next, id, farm.dimension().location().toString(), farm.origin(),
                        w + 2, d + 2, "farm:" + farm.buildingId());
            }
            data.centralWarehouse(id).ifPresent(warehouse -> addWarehouse(next, warehouse, registry));
        }
        for (FootpathRoute route : data.footpaths()) {
            if (!data.isSettlementActive(route.settlementA()) && !data.isSettlementActive(route.settlementB())) continue;
            UUID owner = data.isSettlementActive(route.settlementA()) ? route.settlementA() : route.settlementB();
            for (FootpathRoute.PathPoint point : route.points()) {
                RectEntry entry = new RectEntry(owner, route.dimension(), point.x(), point.z(),
                        point.x(), point.z(), "footpath:" + route.id());
                next.add(entry, point.x(), point.z(), point.x(), point.z());
            }
        }
        try {
            indexRailwayClaims(next);
        } catch (RuntimeException e) {
            LOGGER.warn("Could not index railway protection claims: {}", e.getMessage());
        }
        index = next;
    }

    private static final int MAX_RAILWAY_CLAIM_BOXES = 8192;
    private static final int RAILWAY_STATION_CLAIM_RADIUS = 3;

    /** Indexes owned railway stations and completed/operational segment paths, bounded and fail-safe. */
    private void indexRailwayClaims(ClaimIndex next) {
        int[] budget = {MAX_RAILWAY_CLAIM_BOXES};
        for (RailwayStation station : data.railwayStations()) {
            if (budget[0] <= 0) break;
            try {
                if (station == null || station.settlementId() == null
                        || !data.isSettlementActive(station.settlementId())) {
                    continue;
                }
                SettlementRecord settlement = data.get(station.settlementId()).orElse(null);
                if (settlement == null || station.position() == null) continue;
                addCenteredRect(next, station.settlementId(),
                        station.dimension().location().toString(), station.position(),
                        RAILWAY_STATION_CLAIM_RADIUS, "railway_station");
                budget[0]--;
            } catch (RuntimeException e) {
                LOGGER.warn("Could not index railway station claim: {}", e.getMessage());
            }
        }
        Map<UUID, UUID> segmentOwners = new HashMap<>();
        java.util.List<RailwayConstructionProject> projects =
                new ArrayList<>(data.railwayConstructionProjects());
        projects.sort(java.util.Comparator.comparing(project -> project.id().toString()));
        for (RailwayConstructionProject project : projects) {
            if (project.segmentId() != null && project.settlementId() != null) {
                segmentOwners.putIfAbsent(project.segmentId(), project.settlementId());
            }
        }
        for (RailwaySegment segment : data.railwaySegments()) {
            if (budget[0] <= 0) break;
            try {
                if (segment == null || !segment.isComplete() || segment.path().isEmpty()) continue;
                UUID owner = railwaySegmentOwner(segment, segmentOwners);
                if (owner == null) continue;
                addRailwayPathClaims(next, owner, segment.dimension().location().toString(),
                        segment.path(), budget);
            } catch (RuntimeException e) {
                LOGGER.warn("Could not index railway track claim: {}", e.getMessage());
            }
        }
    }

    private UUID railwaySegmentOwner(RailwaySegment segment, Map<UUID, UUID> segmentOwners) {
        UUID projectOwner = segmentOwners.get(segment.id());
        if (projectOwner != null) {
            SettlementRecord settlement = data.get(projectOwner).orElse(null);
            if (settlement != null && data.isSettlementActive(projectOwner)
                    && settlement.dimension().equals(segment.dimension())) {
                return projectOwner;
            }
        }
        UUID sourceOwner = waypointOwner(data.waypoint(segment.sourceWaypointId()).orElse(null),
                segment);
        if (sourceOwner != null) return sourceOwner;
        return waypointOwner(data.waypoint(segment.destinationWaypointId()).orElse(null), segment);
    }

    private UUID waypointOwner(Waypoint waypoint, RailwaySegment segment) {
        if (waypoint == null || waypoint.settlementId() == null
                || !waypoint.dimension().equals(segment.dimension())
                || !data.isSettlementActive(waypoint.settlementId())) {
            return null;
        }
        SettlementRecord settlement = data.get(waypoint.settlementId()).orElse(null);
        if (settlement == null || !settlement.dimension().equals(segment.dimension())) {
            return null;
        }
        return waypoint.settlementId();
    }

    private void addCenteredRect(ClaimIndex next, UUID settlementId, String dimension, BlockPos center,
            int radius, String kind) {
        int r = Math.max(0, radius);
        RectEntry entry = new RectEntry(settlementId, dimension, center.getX() - r, center.getZ() - r,
                center.getX() + r, center.getZ() + r, kind);
        next.add(entry, entry.minX(), entry.minZ(), entry.maxX(), entry.maxZ());
    }

    /**
     * Adds bounded 3-wide boxes along a segment path, merging contiguous axis-aligned runs. Each
     * emitted box consumes one budget slot so malformed or huge networks cannot unboundedly expand.
     */
    private void addRailwayPathClaims(ClaimIndex next, UUID owner, String dimension,
            List<BlockPos> path, int[] budget) {
        int index = 0;
        while (index < path.size() && budget[0] > 0) {
            BlockPos start = path.get(index);
            if (start == null) {
                index++;
                continue;
            }
            int minX = start.getX();
            int maxX = start.getX();
            int minZ = start.getZ();
            int maxZ = start.getZ();
            int nextIndex = index + 1;
            boolean merged = false;
            if (nextIndex < path.size()) {
                BlockPos neighbor = path.get(nextIndex);
                if (neighbor != null && start.getZ() == neighbor.getZ()
                        && Math.abs(neighbor.getX() - start.getX()) == 1) {
                    int direction = Integer.signum(neighbor.getX() - start.getX());
                    int lastX = neighbor.getX();
                    nextIndex++;
                    while (nextIndex < path.size()) {
                        BlockPos point = path.get(nextIndex);
                        if (point == null || point.getZ() != start.getZ()
                                || point.getX() - lastX != direction) {
                            break;
                        }
                        lastX = point.getX();
                        nextIndex++;
                    }
                    minX = Math.min(start.getX(), lastX);
                    maxX = Math.max(start.getX(), lastX);
                    minZ -= 1;
                    maxZ += 1;
                    merged = true;
                } else if (neighbor != null && start.getX() == neighbor.getX()
                        && Math.abs(neighbor.getZ() - start.getZ()) == 1) {
                    int direction = Integer.signum(neighbor.getZ() - start.getZ());
                    int lastZ = neighbor.getZ();
                    nextIndex++;
                    while (nextIndex < path.size()) {
                        BlockPos point = path.get(nextIndex);
                        if (point == null || point.getX() != start.getX()
                                || point.getZ() - lastZ != direction) {
                            break;
                        }
                        lastZ = point.getZ();
                        nextIndex++;
                    }
                    minZ = Math.min(start.getZ(), lastZ);
                    maxZ = Math.max(start.getZ(), lastZ);
                    minX -= 1;
                    maxX += 1;
                    merged = true;
                }
            }
            if (!merged) {
                minX -= 1;
                maxX += 1;
                minZ -= 1;
                maxZ += 1;
            }
            RectEntry entry = new RectEntry(owner, dimension, minX, minZ, maxX, maxZ,
                    "railway_track");
            next.add(entry, minX, minZ, maxX, maxZ);
            budget[0]--;
            index = nextIndex;
        }
    }

    private void addRect(ClaimIndex next, UUID settlementId, String dimension, BlockPos origin,
                         int width, int depth, String kind) {
        RectEntry entry = new RectEntry(settlementId, dimension, origin.getX(), origin.getZ(),
                origin.getX() + Math.max(1, width) - 1, origin.getZ() + Math.max(1, depth) - 1, kind);
        next.add(entry, entry.minX(), entry.minZ(), entry.maxX(), entry.maxZ());
    }

    private void addWarehouse(ClaimIndex next, CentralWarehouse warehouse, BuildingRegistry registry) {
        BuildingDefinition def = registry.get(warehouse.buildingId()).orElse(null);
        int w = def == null ? 23 : def.structure().size().getX();
        int d = def == null ? 19 : def.structure().size().getZ();
        addRect(next, warehouse.settlementId(), warehouse.dimension().location().toString(),
                warehouse.origin(), w + 2, d + 2, "warehouse:" + warehouse.buildingId());
        for (BlockPos container : warehouse.containers()) {
            RectEntry entry = new RectEntry(warehouse.settlementId(), warehouse.dimension().location().toString(),
                    container.getX(), container.getZ(), container.getX(), container.getZ(), "warehouse_container");
            next.add(entry, container.getX(), container.getZ(), container.getX(), container.getZ());
        }
    }

    public Optional<ClaimHit> claimAt(Level level, BlockPos pos) {
        if (level == null) return Optional.empty();
        return claimAt(level.dimension(), pos);
    }

    public Optional<ClaimHit> claimAt(net.minecraft.resources.ResourceKey<Level> dimensionKey, BlockPos pos) {
        if (dimensionKey == null || pos == null) return Optional.empty();
        String dimension = dimensionKey.location().toString();
        ClaimIndex currentIndex = ensureIndex();
        List<Entry> candidates = currentIndex.entries.get(new ChunkKey(pos.getX() >> 4, pos.getZ() >> 4));
        if (candidates == null) return Optional.empty();
        for (Entry entry : candidates) {
            if (!entry.dimension().equals(dimension)) continue;
            if (!data.isSettlementActive(entry.settlementId())) continue;
            if (!entry.contains(pos.getX(), pos.getZ())) continue;
            return Optional.of(new ClaimHit(entry.settlementId(), dimension, claimKind(entry)));
        }
        return Optional.empty();
    }

    private static String claimKind(Entry entry) {
        if (entry instanceof TerritoryEntry) return "territory";
        if (entry instanceof EnvelopeEntry) return "blueprint_envelope";
        if (entry instanceof RectEntry rect) return rect.kind();
        return "claim";
    }

    public boolean isProtected(Level level, BlockPos pos) {
        return claimAt(level, pos).isPresent();
    }

    public boolean isProtected(net.minecraft.resources.ResourceKey<Level> dimension, BlockPos pos) {
        return claimAt(dimension, pos).isPresent();
    }

    public boolean environmentMayModify(net.minecraft.resources.ResourceKey<Level> dimension, BlockPos pos) {
        return !isProtected(dimension, pos);
    }

    public boolean isAuthorizedAdmin(Player player) {
        return player != null && player.hasPermissions(2) && data.isProtectionBypass(player.getUUID());
    }

    public boolean isAuthorizedAdminId(UUID playerId, boolean adminPermission) {
        return playerId != null && adminPermission && data.isProtectionBypass(playerId);
    }

    public boolean isAuthorizedId(UUID playerId, UUID settlementId, boolean adminPermission) {
        if (playerId == null || settlementId == null) return false;
        if (isAuthorizedAdminId(playerId, adminPermission)) return true;
        SettlementLifecycleRecord lifecycle = data.lifecycle(settlementId).orElse(null);
        if (lifecycle != null && playerId.equals(lifecycle.ownerPlayerId())) return true;
        SettlementRecord settlement = data.get(settlementId).orElse(null);
        if (settlement == null) return false;
        String faction = FactionCombatRuntime.blocOfPlayerAssetOwner(playerId);
        return !faction.isBlank() && faction.equals(settlement.blocId());
    }

    public boolean isAuthorized(Player player, UUID settlementId) {
        if (player == null || settlementId == null) return false;
        if (isAuthorizedAdmin(player)) return true;
        SettlementLifecycleRecord lifecycle = data.lifecycle(settlementId).orElse(null);
        if (lifecycle != null && player.getUUID().equals(lifecycle.ownerPlayerId())) {
            return true;
        }
        SettlementRecord settlement = data.get(settlementId).orElse(null);
        if (settlement == null) return false;
        String faction = FactionCombatRuntime.blocOfPlayerAssetOwner(player.getUUID());
        return !faction.isBlank() && faction.equals(settlement.blocId());
    }

    public boolean canModify(Player player, Level level, BlockPos pos, String detail) {
        Optional<ClaimHit> hit = claimAt(level, pos);
        if (hit.isEmpty()) return true;
        if (isAuthorized(player, hit.get().settlementId())) {
            if (isAuthorizedAdmin(player)) {
                recordAdminBypass(player, hit.get().settlementId(), detail);
            }
            return true;
        }
        blockedAttempts++;
        if (blockedAttempts <= 16 || blockedAttempts % 100 == 0) {
            LOGGER.info("Protected settlement {} blocked unauthorized {} at {} by {} count={}",
                    hit.get().settlementId(), detail, pos.toShortString(),
                    player == null ? "<null>" : player.getUUID(), blockedAttempts);
        }
        return false;
    }

    /** Environmental explosions/mutations may not alter protected settlement assets. */
    public boolean environmentMayModify(Level level, BlockPos pos) {
        return !isProtected(level, pos);
    }

    public boolean isEnvironmentalExplosionAllowed(Level level, BlockPos pos, Player sourcePlayer) {
        if (!isProtected(level, pos)) return true;
        Optional<ClaimHit> hit = claimAt(level, pos);
        return hit.isPresent() && sourcePlayer != null && isAuthorized(sourcePlayer, hit.get().settlementId());
    }

    /** Generation 2.6: a faction's own armed NPC may use explosions defensively inside its territory. */
    public boolean isFactionNpcExplosionAllowed(Level level, BlockPos pos, Player sourcePlayer,
                                                net.minecraft.world.entity.LivingEntity sourceNpc) {
        if (isEnvironmentalExplosionAllowed(level, pos, sourcePlayer)) return true;
        if (!(sourceNpc instanceof NpcEntity npc) || !isProtected(level, pos)) return false;
        Optional<ClaimHit> hit = claimAt(level, pos);
        if (hit.isEmpty()) return false;
        SettlementRecord settlement = data.get(hit.get().settlementId()).orElse(null);
        String bloc = FactionCombatRuntime.blocOf(npc);
        return settlement != null && bloc != null && !bloc.isBlank() && bloc.equals(settlement.blocId());
    }

    public String status() {
        ClaimIndex idx = ensureIndex();
        return "claimsIndexedEntries=" + idx.count + " activeSettlements=" + data.settlements().size()
                + " blockedAttempts=" + blockedAttempts + " bypassActions=" + allowedBypasses;
    }
}

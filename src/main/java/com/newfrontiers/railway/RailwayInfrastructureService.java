// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.construction.BuildingDefinition;
import com.newfrontiers.construction.BuildingInstance;
import com.newfrontiers.construction.BuildingRegistry;
import com.newfrontiers.construction.BlueprintRotation;
import com.newfrontiers.construction.ServerConstructionWorld;
import com.newfrontiers.construction.StructureBlueprint;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.production.ProductionStructureValidator;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementDataException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Authoritative railway infrastructure registry, loaded-chunk-only condition monitoring and
 * incident/restriction projection.
 *
 * <p>Never force-loads chunks. Unloaded or unavailable positions produce UNKNOWN rather than
 * DAMAGED. Monitoring is bounded per pass and uses a fair persisted cursor. The service observes
 * real world block states and the real Create adapter snapshot only; it never simulates trains.</p>
 */
public final class RailwayInfrastructureService {
    private static final Logger LOGGER = LoggerFactory.getLogger(RailwayInfrastructureService.class);
    public static final String REPAIR_BUILDING_ID = "newfrontiers:railway_repair";
    public static final String FACILITY_DEPOT_PURPOSE = "railway_maintenance";
    public static final String FACILITY_SECURITY_PURPOSE = "railway_security";
    public static final int MAX_PATH_POSITIONS = 1024;

    private final NewFrontiersWorldData data;
    private final MinecraftServer server;
    private final CreateRailwayAdapter adapter;
    private RailwayMaintenanceService maintenance;

    private long scannedTotal;
    private long damagedObserved;
    private long lastPassMs;
    private long lastPassScanned;

    public RailwayInfrastructureService(NewFrontiersWorldData data, MinecraftServer server,
            CreateRailwayAdapter adapter) {
        this.data = Objects.requireNonNull(data, "data");
        this.server = server;
        this.adapter = adapter;
    }

    public void bindMaintenance(RailwayMaintenanceService maintenance) {
        this.maintenance = maintenance;
    }

    public record ExpectedBlock(BlockPos position, String expectedState, boolean track, boolean bridgeDeck,
            boolean stationBlock) {
        public ExpectedBlock(BlockPos position, String expectedState, boolean track, boolean stationBlock) {
            this(position, expectedState, track, false, stationBlock);
        }
    }

    public record ScanMismatch(BlockPos position, String expectedState, RailwayIncidentType type,
            String actualDescription) {
    }

    public record AssetInspection(RailwayInfrastructureStatus status, String message,
            List<ScanMismatch> mismatches, int requiredBlocks, int unloadedBlocks) {
        public AssetInspection {
            mismatches = mismatches == null ? List.of() : List.copyOf(mismatches);
        }

        public boolean damaged() {
            return status == RailwayInfrastructureStatus.DAMAGED
                    || status == RailwayInfrastructureStatus.UNAVAILABLE;
        }
    }

    public record RepairTarget(BlockPos position, String expectedState, boolean obstructed) {
    }

    /** Creates/updates infrastructure records from existing persisted railway assets and facilities. */
    public void syncAssets(long tick) {
        long safeTick = Math.max(0L, tick);
        // Remove records whose backing source no longer exists.
        for (RailwayInfrastructureRecord record : List.copyOf(data.railwayInfrastructures())) {
            if (!sourceExists(record)) {
                retireInfrastructure(record, safeTick);
            }
        }
        for (RailwayStation station : data.railwayStations()) {
            if (forSource(station.id()).isPresent()) continue;
            UUID id = UUID.nameUUIDFromBytes(("newfrontiers:railway-infrastructure:station:"
                    + station.id()).getBytes(StandardCharsets.UTF_8));
            SettlementRecord owner = data.get(station.settlementId()).orElse(null);
            addInfrastructure(new RailwayInfrastructureRecord(id, RailwayInfrastructureKind.STATION,
                    station.settlementId(), owner == null ? "" : owner.blocId(), station.dimension(),
                    station.position(), station.id(), RailwayInfrastructureStatus.UNKNOWN, 0L, 0L,
                    safeTick, safeTick, "station association registered for monitoring"));
        }
        for (RailwaySegment segment : data.railwaySegments()) {
            if (!segment.isComplete() || segment.path().isEmpty()) continue;
            if (forSource(segment.id()).isPresent()) continue;
            UUID id = UUID.nameUUIDFromBytes(("newfrontiers:railway-infrastructure:segment:"
                    + segment.id()).getBytes(StandardCharsets.UTF_8));
            UUID ownerId = segmentOwnerSettlement(segment);
            SettlementRecord owner = ownerId == null ? null : data.get(ownerId).orElse(null);
            RailwayInfrastructureKind kind = segment.kind() == RailwaySegmentKind.BRIDGE
                    ? RailwayInfrastructureKind.BRIDGE : RailwayInfrastructureKind.TRACK_SECTION;
            addInfrastructure(new RailwayInfrastructureRecord(id, kind, ownerId,
                    owner == null ? "" : owner.blocId(), segment.dimension(), segment.path().getFirst(),
                    segment.id(), RailwayInfrastructureStatus.UNKNOWN, 0L, 0L, safeTick, safeTick,
                    segment.kind() + " segment registered for monitoring (" + segment.path().size()
                            + " path positions)"));
        }
        syncJunctions(safeTick);
        BuildingRegistry registry = BuildingRegistry.current();
        for (BuildingInstance building : data.buildings()) {
            BuildingDefinition definition = registry == null ? null
                    : registry.get(building.buildingId()).orElse(null);
            if (definition == null) continue;
            RailwayInfrastructureKind kind = null;
            if (FACILITY_DEPOT_PURPOSE.equals(definition.purpose())) {
                kind = RailwayInfrastructureKind.DEPOT;
            } else if (FACILITY_SECURITY_PURPOSE.equals(definition.purpose())) {
                kind = RailwayInfrastructureKind.SECURITY_POST;
            }
            if (kind == null) continue;
            if (forSource(building.id()).isPresent()) continue;
            UUID id = UUID.nameUUIDFromBytes(("newfrontiers:railway-infrastructure:facility:"
                    + building.id()).getBytes(StandardCharsets.UTF_8));
            SettlementRecord owner = data.get(building.settlementId()).orElse(null);
            addInfrastructure(new RailwayInfrastructureRecord(id, kind, building.settlementId(),
                    owner == null ? "" : owner.blocId(), building.dimension(), building.origin(),
                    building.id(), RailwayInfrastructureStatus.UNKNOWN, 0L, 0L, safeTick, safeTick,
                    definition.displayName() + " facility registered for monitoring"));
        }
    }

    private void syncJunctions(long tick) {
        Map<UUID, Integer> endpointCounts = new java.util.LinkedHashMap<>();
        for (RailwaySegment segment : data.railwaySegments()) {
            if (!segment.isComplete() || segment.path().isEmpty()) continue;
            endpointCounts.merge(segment.sourceWaypointId(), 1, Integer::sum);
            endpointCounts.merge(segment.destinationWaypointId(), 1, Integer::sum);
        }
        for (Map.Entry<UUID, Integer> entry : endpointCounts.entrySet()) {
            if (entry.getValue() < 2) continue;
            var waypoint = data.waypoint(entry.getKey()).orElse(null);
            if (waypoint == null) continue;
            if (forSource(waypoint.id()).isPresent()) continue;
            BlockPos anchor = nearestSegmentPathPoint(waypoint.dimension(), waypoint.position());
            if (anchor == null) continue;
            UUID id = UUID.nameUUIDFromBytes(("newfrontiers:railway-infrastructure:junction:"
                    + waypoint.id()).getBytes(StandardCharsets.UTF_8));
            SettlementRecord owner = data.get(waypoint.settlementId()).orElse(null);
            addInfrastructure(new RailwayInfrastructureRecord(id, RailwayInfrastructureKind.JUNCTION,
                    waypoint.settlementId(), owner == null ? "" : owner.blocId(), waypoint.dimension(),
                    anchor, waypoint.id(), RailwayInfrastructureStatus.UNKNOWN, 0L, 0L, tick, tick,
                    "multi-segment junction registered for monitoring"));
        }
    }

    private BlockPos nearestSegmentPathPoint(ResourceKey<Level> dimension, BlockPos center) {
        BlockPos best = null;
        double bestDistance = 4.5 * 4.5;
        for (RailwaySegment segment : data.railwaySegments()) {
            if (!segment.isComplete() || !segment.dimension().equals(dimension)) continue;
            for (BlockPos point : segment.path()) {
                double distance = point.distSqr(center);
                if (distance <= bestDistance) {
                    bestDistance = distance;
                    best = point;
                }
            }
        }
        return best;
    }

    private UUID segmentOwnerSettlement(RailwaySegment segment) {
        for (RailwayConstructionProject project : data.railwayConstructionProjects()) {
            if (segment.id().equals(project.segmentId()) && project.settlementId() != null) {
                return project.settlementId();
            }
        }
        var source = data.waypoint(segment.sourceWaypointId());
        if (source.isPresent() && source.get().dimension().equals(segment.dimension())) {
            return source.get().settlementId();
        }
        var destination = data.waypoint(segment.destinationWaypointId());
        if (destination.isPresent() && destination.get().dimension().equals(segment.dimension())) {
            return destination.get().settlementId();
        }
        return null;
    }

    private void retireInfrastructure(RailwayInfrastructureRecord record, long tick) {
        long safeTick = Math.max(0L, tick);
        for (RailwayIncidentRecord incident : List.copyOf(data.railwayIncidents())) {
            if (incident.status() != RailwayIncidentStatus.OPEN
                    || !record.id().equals(incident.infrastructureId())) continue;
            try {
                data.updateRailwayIncident(incident.resolved(Math.max(safeTick, incident.detectedTick()),
                        "backing railway infrastructure source removed"));
            } catch (SettlementDataException | RuntimeException e) {
                LOGGER.warn("Could not resolve incident {} for retired infrastructure {}: {}",
                        incident.id(), record.id(), e.getMessage());
            }
        }
        for (RailwayMaintenanceRecord maintenance
                : List.copyOf(data.railwayMaintenancesForInfrastructure(record.id()))) {
            if (!maintenance.status().isActive()) continue;
            if (maintenance.projectId() != null) {
                var project = data.project(maintenance.projectId()).orElse(null);
                if (project != null && !project.status().isTerminal()) {
                    var next = project.status().canTransitionTo(
                            com.newfrontiers.construction.ProjectStatus.CANCELLED)
                            ? com.newfrontiers.construction.ProjectStatus.CANCELLED
                            : com.newfrontiers.construction.ProjectStatus.FAILED;
                    try {
                        data.updateProject(project.withStatusAndReservations(next, List.of(),
                                "backing railway infrastructure source removed", safeTick));
                    } catch (SettlementDataException | RuntimeException e) {
                        LOGGER.warn("Could not cancel project {} for retired infrastructure {}: {}",
                                project.id(), record.id(), e.getMessage());
                    }
                }
            }
            long updatedTick = Math.max(safeTick, maintenance.updatedTick());
            UUID worker = maintenance.workerNpcId();
            try {
                data.updateRailwayMaintenance(new RailwayMaintenanceRecord(maintenance.id(),
                        maintenance.infrastructureId(), maintenance.incidentId(),
                        maintenance.settlementId(), maintenance.dimension(), maintenance.anchor(),
                        RailwayMaintenanceStatus.CANCELLED, maintenance.projectId(), null,
                        maintenance.priority(), maintenance.createdTick(), updatedTick, updatedTick,
                        "backing railway infrastructure source removed; maintenance cancelled"));
                RailwayMaintenanceService.restoreMaintainerIfOffDuty(data, worker);
            } catch (SettlementDataException | RuntimeException e) {
                LOGGER.warn("Could not cancel maintenance {} for retired infrastructure {}: {}",
                        maintenance.id(), record.id(), e.getMessage());
            }
        }
        try {
            data.removeRailwayInfrastructure(record.id());
        } catch (SettlementDataException | RuntimeException e) {
            LOGGER.warn("Could not remove stale railway infrastructure {}: {}", record.id(),
                    e.getMessage());
        }
    }

    private boolean sourceExists(RailwayInfrastructureRecord record) {
        if (record.sourceId() == null) return true;
        return switch (record.kind()) {
            case STATION -> data.railwayStation(record.sourceId()).isPresent();
            case TRACK_SECTION, BRIDGE -> data.railwaySegment(record.sourceId()).isPresent();
            case JUNCTION -> data.waypoint(record.sourceId()).isPresent();
            case DEPOT, SECURITY_POST -> data.building(record.sourceId()).isPresent();
        };
    }

    private void addInfrastructure(RailwayInfrastructureRecord record) {
        try {
            data.addRailwayInfrastructure(record);
        } catch (SettlementDataException | RuntimeException e) {
            LOGGER.warn("Could not register railway infrastructure {} ({}): {}", record.id(),
                    record.kind(), e.getMessage());
        }
    }

    /** One bounded monitoring pass over a fair slice of infrastructure records. */
    public int scanBatch(long tick, int maxAssets) {
        long started = System.nanoTime();
        syncAssets(tick);
        List<RailwayInfrastructureRecord> all = data.railwayInfrastructures().stream()
                .sorted(Comparator.comparing(record -> record.id().toString()))
                .toList();
        if (all.isEmpty()) {
            data.setRailwayInfrastructureCursor(0);
            lastPassScanned = 0;
            lastPassMs = (System.nanoTime() - started) / 1_000_000L;
            return 0;
        }
        int limit = Math.max(1, Math.min(maxAssets, all.size()));
        int cursor = Math.max(0, data.railwayInfrastructureCursor()) % all.size();
        int scanned = 0;
        int next = cursor;
        for (int step = 0; step < limit; step++) {
            int index = (cursor + step) % all.size();
            RailwayInfrastructureRecord record = all.get(index);
            try {
                scanRecord(record, tick);
                scanned++;
                scannedTotal++;
            } catch (RuntimeException e) {
                LOGGER.warn("Railway infrastructure scan failed for {}: {}", record.id(), e.getMessage());
            }
            next = (index + 1) % all.size();
        }
        data.setRailwayInfrastructureCursor(next);
        lastPassScanned = scanned;
        lastPassMs = (System.nanoTime() - started) / 1_000_000L;
        return scanned;
    }

    private void scanRecord(RailwayInfrastructureRecord record, long tick) {
        AssetInspection inspection = inspect(record, tick);
        RailwayInfrastructureStatus previous = record.status();
        RailwayInfrastructureRecord updated = record.withChecked(inspection.status(), tick,
                inspection.message());
        if (!matchesRecord(record, updated)) {
            try {
                data.updateRailwayInfrastructure(updated);
            } catch (SettlementDataException e) {
                LOGGER.warn("Could not update railway infrastructure {}: {}", record.id(), e.getMessage());
                return;
            }
        }
        if (inspection.status() == RailwayInfrastructureStatus.DAMAGED
                || inspection.status() == RailwayInfrastructureStatus.UNAVAILABLE) {
            damagedObserved++;
            reconcileDamageIncident(updated, inspection, tick);
            if (previous != inspection.status()) {
                LOGGER.info("Railway infrastructure {} ({}) status {} -> {}", updated.id(), updated.kind(),
                        previous, inspection.status());
            }
            if (maintenance != null && updated.settlementId() != null) {
                try {
                    maintenance.autoRequest(updated, tick);
                } catch (RuntimeException e) {
                    LOGGER.warn("Automatic railway maintenance request failed for {}: {}", updated.id(),
                            e.getMessage());
                }
            }
        } else if (inspection.status() == RailwayInfrastructureStatus.OPERATIONAL) {
            resolveScanIncidents(updated, tick);
        }
    }

    private static boolean matchesRecord(RailwayInfrastructureRecord a, RailwayInfrastructureRecord b) {
        return a.kind() == b.kind() && Objects.equals(a.settlementId(), b.settlementId())
                && Objects.equals(a.factionId(), b.factionId()) && a.dimension().equals(b.dimension())
                && a.anchor().equals(b.anchor()) && Objects.equals(a.sourceId(), b.sourceId())
                && a.status() == b.status() && a.lastCheckedTick() == b.lastCheckedTick()
                && a.lastChangedTick() == b.lastChangedTick() && a.message().equals(b.message());
    }

    /** Loaded-only inspection; never reads an unloaded chunk and never mutates world state. */
    public AssetInspection inspect(RailwayInfrastructureRecord record, long tick) {
        if (record == null) {
            return new AssetInspection(RailwayInfrastructureStatus.UNKNOWN, "record unavailable", List.of(), 0, 0);
        }
        if (server == null) {
            return new AssetInspection(RailwayInfrastructureStatus.UNKNOWN, "server unavailable", List.of(), 0, 0);
        }
        ServerLevel level = server.getLevel(record.dimension());
        if (level == null) {
            return new AssetInspection(RailwayInfrastructureStatus.UNKNOWN,
                    "dimension unavailable; status unknown", List.of(), 0, 0);
        }
        if (record.kind() == RailwayInfrastructureKind.STATION) {
            return inspectStation(record, level);
        }
        List<ExpectedBlock> expected = expectedBlocks(record);
        if (expected == null) {
            return new AssetInspection(RailwayInfrastructureStatus.UNAVAILABLE,
                    "backing railway asset is missing or has no definition", List.of(), 0, 0);
        }
        if (expected.isEmpty()) {
            return new AssetInspection(RailwayInfrastructureStatus.UNKNOWN,
                    "no inspectable loaded path positions", List.of(), 0, 0);
        }
        ServerConstructionWorld world = new ServerConstructionWorld(server);
        List<ScanMismatch> mismatches = new ArrayList<>();
        int unloaded = 0;
        for (ExpectedBlock target : expected) {
            if (!level.isLoaded(target.position())) {
                unloaded++;
                continue;
            }
            if (world.matchesAuthoredState(record.dimension(), target.position(), target.expectedState())) {
                continue;
            }
            mismatches.add(mismatchFor(record, level, target));
        }
        if (!mismatches.isEmpty()) {
            ScanMismatch first = mismatches.getFirst();
            return new AssetInspection(RailwayInfrastructureStatus.DAMAGED,
                    mismatches.size() + " required block(s) missing or changed ("
                            + unloaded + " unloaded block(s) not judged); first at "
                            + first.position().toShortString() + " expected " + first.expectedState()
                            + " actual " + first.actualDescription(),
                    mismatches, expected.size(), unloaded);
        }
        if (unloaded > 0) {
            return new AssetInspection(RailwayInfrastructureStatus.UNKNOWN,
                    unloaded + " of " + expected.size()
                            + " required block position(s) unloaded; not counted as damage",
                    List.of(), expected.size(), unloaded);
        }
        return new AssetInspection(RailwayInfrastructureStatus.OPERATIONAL,
                "all " + expected.size() + " required block(s) verified in loaded chunks",
                List.of(), expected.size(), 0);
    }

    private AssetInspection inspectStation(RailwayInfrastructureRecord record, ServerLevel level) {
        RailwayStation station = data.railwayStation(record.sourceId()).orElse(null);
        if (station == null) {
            return new AssetInspection(RailwayInfrastructureStatus.UNAVAILABLE,
                    "station association is missing", List.of(), 1, 0);
        }
        if (!level.isLoaded(station.position())) {
            return new AssetInspection(RailwayInfrastructureStatus.UNKNOWN,
                    "station chunk unloaded; status unknown", List.of(), 1, 1);
        }
        if (station.status() == RailwayStationStatus.INVALID) {
            return new AssetInspection(RailwayInfrastructureStatus.UNAVAILABLE,
                    "station association is INVALID", List.of(), 1, 0);
        }
        ServerConstructionWorld world = new ServerConstructionWorld(server);
        if (!world.matchesAuthoredState(station.dimension(), station.position(), "create:track_station")) {
            BlockState actual = level.getBlockState(station.position());
            String actualId = BuiltInRegistries.BLOCK.getKey(actual.getBlock()).toString();
            ScanMismatch mismatch = new ScanMismatch(station.position(), "create:track_station",
                    RailwayIncidentType.STATION_UNAVAILABLE,
                    actual.isAir() ? "air" : actualId);
            return new AssetInspection(RailwayInfrastructureStatus.DAMAGED,
                    "real Create station block missing or changed at "
                            + station.position().toShortString(),
                    List.of(mismatch), 1, 0);
        }
        Optional<CreateRailwayAdapter.StationSnapshot> live = adapter == null ? Optional.empty()
                : adapter.station(station.createStationId());
        if (live.isEmpty()) {
            return new AssetInspection(RailwayInfrastructureStatus.UNAVAILABLE,
                    "Create station edge point " + station.createStationId()
                            + " is not resolvable from the live railway graph",
                    List.of(), 1, 0);
        }
        CreateRailwayAdapter.StationSnapshot snapshot = live.get();
        if (!snapshot.dimension().equals(station.dimension())
                || !snapshot.position().equals(station.position())) {
            return new AssetInspection(RailwayInfrastructureStatus.UNAVAILABLE,
                    "live Create station location does not match its association",
                    List.of(), 1, 0);
        }
        return new AssetInspection(RailwayInfrastructureStatus.OPERATIONAL,
                "Create station block and live station edge point verified", List.of(), 1, 0);
    }

    private List<ExpectedBlock> expectedBlocks(RailwayInfrastructureRecord record) {
        return switch (record.kind()) {
            case TRACK_SECTION, BRIDGE -> {
                RailwaySegment segment = record.sourceId() == null ? null
                        : data.railwaySegment(record.sourceId()).orElse(null);
                if (segment == null) yield null;
                yield trackExpected(segment, record.kind() == RailwayInfrastructureKind.BRIDGE);
            }
            case JUNCTION -> List.of(new ExpectedBlock(record.anchor(), "create:track", true, false));
            case DEPOT, SECURITY_POST -> {
                BuildingInstance building = record.sourceId() == null ? null
                        : data.building(record.sourceId()).orElse(null);
                BuildingRegistry registry = BuildingRegistry.current();
                BuildingDefinition definition = building == null || registry == null ? null
                        : registry.get(building.buildingId()).orElse(null);
                if (building == null || definition == null) yield null;
                List<StructureBlueprint.BlockPlacement> placements =
                        ProductionStructureValidator.rotatedPlacements(definition, building.rotation());
                List<ExpectedBlock> result = new ArrayList<>();
                for (StructureBlueprint.BlockPlacement placement : placements) {
                    String item = StructureBlueprint.itemIdFor(placement.blockState());
                    if (item.isBlank()) continue;
                    result.add(new ExpectedBlock(building.origin().offset(placement.x(), placement.y(),
                            placement.z()), placement.blockState(), false, false));
                }
                yield result;
            }
            case STATION -> List.of(new ExpectedBlock(record.anchor(), "create:track_station", false, true));
        };
    }

    private List<ExpectedBlock> trackExpected(RailwaySegment segment, boolean bridge) {
        List<BlockPos> path = segment.path();
        List<ExpectedBlock> result = new ArrayList<>();
        if (path.isEmpty()) return result;
        int limit = Math.min(path.size(), MAX_PATH_POSITIONS);
        for (int index = 0; index < limit; index++) {
            BlockPos point = path.get(index);
            String state = expectedTrackState(path, index);
            if (state != null) {
                result.add(new ExpectedBlock(point, state, true, false));
                if (bridge) {
                    result.add(new ExpectedBlock(point.below(), "minecraft:stone_bricks", false, true));
                }
            }
        }
        if (result.isEmpty()) {
            // Pure curve segments have no contiguous straight positions; anchor is still observed
            // by block id without judging rasterized fake-track cells.
            result.add(new ExpectedBlock(path.getFirst(), "create:track", true, false));
        }
        return result;
    }

    private static String expectedTrackState(List<BlockPos> path, int index) {
        BlockPos current = path.get(index);
        boolean xAxis = false;
        boolean zAxis = false;
        boolean diagonal = false;
        for (int neighbor : new int[]{index - 1, index + 1}) {
            if (neighbor < 0 || neighbor >= path.size()) continue;
            BlockPos other = path.get(neighbor);
            if (other.getY() != current.getY()) {
                diagonal = true;
                continue;
            }
            int dx = Math.abs(other.getX() - current.getX());
            int dz = Math.abs(other.getZ() - current.getZ());
            if (dx > 1 || dz > 1 || dx + dz > 1) {
                diagonal = true;
            } else if (dx == 1) {
                xAxis = true;
            } else if (dz == 1) {
                zAxis = true;
            }
        }
        if (diagonal || (xAxis && zAxis)) return null;
        if (xAxis) return "create:track[shape=xo,waterlogged=false]";
        if (zAxis) return "create:track[shape=zo,waterlogged=false]";
        return "create:track";
    }

    private ScanMismatch mismatchFor(RailwayInfrastructureRecord record, ServerLevel level,
            ExpectedBlock target) {
        BlockState actual = level.getBlockState(target.position());
        String actualId = BuiltInRegistries.BLOCK.getKey(actual.getBlock()).toString();
        boolean missing = actual.isAir() || actual.canBeReplaced() || actual.liquid();
        RailwayIncidentType type;
        if (target.stationBlock()) {
            type = RailwayIncidentType.STATION_UNAVAILABLE;
        } else if (target.bridgeDeck()) {
            type = RailwayIncidentType.INFRASTRUCTURE_DAMAGE;
        } else if (target.track()) {
            if (missing) {
                type = RailwayIncidentType.MISSING_TRACK;
            } else if ("create:track".equals(actualId)) {
                type = RailwayIncidentType.TRACK_DAMAGE;
            } else {
                type = RailwayIncidentType.BLOCKED_SECTION;
            }
        } else {
            type = RailwayIncidentType.INFRASTRUCTURE_DAMAGE;
        }
        String description = missing ? (actual.isAir() ? "air" : actualId) : actual.toString();
        return new ScanMismatch(target.position(), target.expectedState(), type, description);
    }

    private void reconcileDamageIncident(RailwayInfrastructureRecord record, AssetInspection inspection,
            long tick) {
        ScanMismatch first;
        if (inspection.mismatches().isEmpty()) {
            RailwayIncidentType fallbackType = record.kind() == RailwayInfrastructureKind.STATION
                    ? RailwayIncidentType.STATION_UNAVAILABLE : RailwayIncidentType.INFRASTRUCTURE_DAMAGE;
            first = new ScanMismatch(record.anchor(), "", fallbackType, "unavailable");
        } else {
            first = inspection.mismatches().getFirst();
        }
        RailwayIncidentType type = first.type();
        RailwayIncidentSeverity severity = record.kind() == RailwayInfrastructureKind.STATION
                || type == RailwayIncidentType.MISSING_TRACK
                || type == RailwayIncidentType.TRACK_DAMAGE
                || type == RailwayIncidentType.BLOCKED_SECTION
                ? RailwayIncidentSeverity.HIGH : RailwayIncidentSeverity.MEDIUM;
        RailwayIncidentRecord existing = data.railwayIncidents().stream()
                .filter(incident -> incident.status() == RailwayIncidentStatus.OPEN)
                .filter(incident -> record.id().equals(incident.infrastructureId()))
                .filter(incident -> incident.source() == RailwayIncidentSource.INFRASTRUCTURE_SCAN)
                .filter(incident -> incident.type() == type)
                .findFirst().orElse(null);
        String message = inspection.mismatches().isEmpty()
                ? bound(record.kind() + " " + record.id() + " unavailable at "
                        + record.anchor().toShortString() + ": " + inspection.message(), 240)
                : bound(record.kind() + " " + record.id() + " damage at "
                        + first.position().toShortString() + ": expected " + first.expectedState()
                        + ", found " + first.actualDescription() + " (" + inspection.mismatches().size()
                        + " mismatch(es))", 240);
        if (existing == null) {
            long safeTick = Math.max(0L, tick);
            RailwayIncidentRecord created = new RailwayIncidentRecord(UUID.randomUUID(), type, severity,
                    RailwayIncidentSource.INFRASTRUCTURE_SCAN, RailwayIncidentStatus.OPEN, record.id(),
                    null, record.settlementId(), record.factionId(), record.dimension(), first.position(),
                    safeTick, 0L, safeTick, safeTick, message, "");
            try {
                data.addRailwayIncident(created);
            } catch (SettlementDataException e) {
                LOGGER.warn("Could not add railway incident for {}: {}", record.id(), e.getMessage());
            }
        } else if (existing.severity() != severity || !existing.position().equals(first.position())
                || !existing.message().equals(message)) {
            try {
                data.updateRailwayIncident(new RailwayIncidentRecord(existing.id(), existing.type(),
                        severity, existing.source(), existing.status(), existing.infrastructureId(),
                        existing.referenceId(), existing.settlementId(), existing.factionId(),
                        existing.dimension(), first.position(), existing.detectedTick(),
                        existing.resolvedTick(), existing.createdTick(), Math.max(tick, existing.updatedTick()),
                        message, existing.resolution()));
            } catch (SettlementDataException e) {
                LOGGER.warn("Could not update railway incident {}: {}", existing.id(), e.getMessage());
            }
        }
    }

    private void resolveScanIncidents(RailwayInfrastructureRecord record, long tick) {
        long safeTick = Math.max(0L, tick);
        for (RailwayIncidentRecord incident : List.copyOf(data.railwayIncidents())) {
            if (incident.status() != RailwayIncidentStatus.OPEN) continue;
            if (incident.source() != RailwayIncidentSource.INFRASTRUCTURE_SCAN) continue;
            if (!record.id().equals(incident.infrastructureId())) continue;
            try {
                data.updateRailwayIncident(incident.resolved(safeTick,
                        "infrastructure scan confirmed operational"));
            } catch (SettlementDataException e) {
                LOGGER.warn("Could not resolve railway incident {}: {}", incident.id(), e.getMessage());
            }
        }
    }

    /** Re-inspects one infrastructure record and updates persisted state/incidents. */
    public AssetInspection refresh(UUID infrastructureId, long tick) {
        RailwayInfrastructureRecord record = data.railwayInfrastructure(infrastructureId).orElse(null);
        if (record == null) {
            return new AssetInspection(RailwayInfrastructureStatus.UNKNOWN, "unknown infrastructure", List.of(), 0, 0);
        }
        scanRecord(record, tick);
        return inspect(data.railwayInfrastructure(infrastructureId).orElse(record), tick);
    }

    /**
     * Returns only loaded mismatches for an infrastructure asset, marking foreign non-replaceable
     * blocks as obstructed so maintenance never overwrites player constructions. Stations return an
     * empty list because station rebuild is manual in Generate 2.10.
     */
    public List<RepairTarget> repairTargets(RailwayInfrastructureRecord record) {
        if (record == null || server == null || record.kind() == RailwayInfrastructureKind.STATION) {
            return List.of();
        }
        ServerLevel level = server.getLevel(record.dimension());
        if (level == null) return List.of();
        List<ExpectedBlock> expected = expectedBlocks(record);
        if (expected == null) return List.of();
        ServerConstructionWorld world = new ServerConstructionWorld(server);
        List<RepairTarget> result = new ArrayList<>();
        for (ExpectedBlock target : expected) {
            if (result.size() >= RailwayMaintenanceService.MAX_REPAIR_TARGETS) break;
            if (!level.isLoaded(target.position())) continue;
            if (world.matchesAuthoredState(record.dimension(), target.position(), target.expectedState())) {
                continue;
            }
            BlockState actual = level.getBlockState(target.position());
            boolean replaceable = actual.isAir() || actual.canBeReplaced() || actual.liquid()
                    || world.matches(record.dimension(), target.position(), target.expectedState());
            result.add(new RepairTarget(target.position(), target.expectedState(), !replaceable));
        }
        return List.copyOf(result);
    }

    /** True when the infrastructure has confirmed damage/unavailability or an active blocker. */
    public Optional<String> blockingReason(UUID infrastructureId) {
        return blockingReason(data, infrastructureId);
    }

    public static Optional<String> blockingReason(NewFrontiersWorldData data, UUID infrastructureId) {
        if (data == null || infrastructureId == null) return Optional.empty();
        RailwayInfrastructureRecord record = data.railwayInfrastructure(infrastructureId).orElse(null);
        if (record == null) return Optional.empty();
        if (record.status() == RailwayInfrastructureStatus.DAMAGED
                || record.status() == RailwayInfrastructureStatus.UNAVAILABLE) {
            return Optional.of(record.kind() + " " + record.id() + " is " + record.status() + ": "
                    + record.message());
        }
        for (RailwayIncidentRecord incident : data.railwayIncidents()) {
            if (incident.status() == RailwayIncidentStatus.OPEN
                    && record.id().equals(incident.infrastructureId())) {
                return Optional.of("open " + incident.severity() + " " + incident.type()
                        + " incident " + incident.id());
            }
        }
        for (RailwayMaintenanceRecord maintenance : data.railwayMaintenancesForInfrastructure(record.id())) {
            if (maintenance.status().isActive()) {
                return Optional.of("active maintenance " + maintenance.id() + " (" + maintenance.status() + ")");
            }
        }
        return Optional.empty();
    }

    /**
     * Dispatch safety restriction for a source/destination station pair and matching operational
     * route segments. UNKNOWN/unloaded status never restricts; confirmed damage, unavailability,
     * open incidents or active maintenance do.
     */
    public Optional<String> dispatchRestriction(UUID sourceStationAssociationId,
            UUID destinationStationAssociationId, UUID sourceWaypointId, UUID destinationWaypointId) {
        return dispatchRestriction(data, sourceStationAssociationId, destinationStationAssociationId,
                sourceWaypointId, destinationWaypointId);
    }

    public static Optional<String> dispatchRestriction(NewFrontiersWorldData data,
            UUID sourceStationAssociationId, UUID destinationStationAssociationId,
            UUID sourceWaypointId, UUID destinationWaypointId) {
        if (data == null) return Optional.empty();
        List<UUID> infraIds = new ArrayList<>();
        addInfraForSource(data, sourceStationAssociationId, infraIds);
        addInfraForSource(data, destinationStationAssociationId, infraIds);
        if (sourceWaypointId != null && destinationWaypointId != null) {
            for (RailwaySegment segment : data.railwaySegments()) {
                boolean direct = segment.sourceWaypointId().equals(sourceWaypointId)
                        && segment.destinationWaypointId().equals(destinationWaypointId);
                boolean reverse = segment.sourceWaypointId().equals(destinationWaypointId)
                        && segment.destinationWaypointId().equals(sourceWaypointId);
                if (!direct && !reverse) continue;
                addInfraForSource(data, segment.id(), infraIds);
            }
        }
        Set<UUID> unique = new HashSet<>(infraIds);
        for (UUID infraId : unique) {
            Optional<String> reason = blockingReason(data, infraId);
            if (reason.isPresent()) return reason;
        }
        return Optional.empty();
    }

    private static void addInfraForSource(NewFrontiersWorldData data, UUID sourceId, List<UUID> target) {
        if (data == null || sourceId == null) return;
        for (RailwayInfrastructureRecord record : data.railwayInfrastructures()) {
            if (sourceId.equals(record.sourceId())) {
                target.add(record.id());
                return;
            }
        }
    }

    public Optional<RailwayInfrastructureRecord> forSource(UUID sourceId) {
        if (sourceId == null) return Optional.empty();
        return data.railwayInfrastructures().stream()
                .filter(record -> sourceId.equals(record.sourceId()))
                .findFirst();
    }

    public Optional<RailwayInfrastructureRecord> get(UUID id) {
        return id == null ? Optional.empty() : data.railwayInfrastructure(id);
    }

    public List<RailwayInfrastructureRecord> list() {
        return data.railwayInfrastructures().stream()
                .sorted(Comparator.comparing(record -> record.id().toString()))
                .toList();
    }

    public NewFrontiersWorldData data() {
        return data;
    }

    public String metricsSummary() {
        long openIncidents = data.railwayIncidents().stream()
                .filter(incident -> incident.status() == RailwayIncidentStatus.OPEN).count();
        return "infrastructures=" + data.railwayInfrastructures().size()
                + " scanned=" + scannedTotal + " lastPassScanned=" + lastPassScanned
                + " lastPassMs=" + lastPassMs + " damagedObserved=" + damagedObserved
                + " openIncidents=" + openIncidents
                + " cursor=" + data.railwayInfrastructureCursor();
    }

    static String bound(String text, int max) {
        if (text == null) return "";
        String cleaned = text.replaceAll("\\p{Cntrl}", " ").trim();
        return cleaned.length() <= max ? cleaned : cleaned.substring(0, max);
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.cartography.MapCodec;
import com.newfrontiers.cartography.MapMarker;
import com.newfrontiers.cartography.MapSnapshot;
import com.newfrontiers.cartography.MapSnapshotBuilder;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.logistics.WaypointCategory;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

/** Representative large railway network workload: persistence, map projection and dispatch gate. */
class RailwayScalePerformanceTest {
    private static final int SETTLEMENTS = 4;
    private static final int STATIONS_PER_SETTLEMENT = 16;
    private static final int SEGMENTS = 64;
    private static final int INCIDENTS = 512;
    private static final int MAINTENANCES = 256;
    private static final int PATROLS = 64;

    @Test
    void largeRailwayNetworkSnapshotPersistenceAndGateStayBounded() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        List<UUID> settlementIds = new ArrayList<>();
        List<Waypoint> waypoints = new ArrayList<>();
        List<UUID> stationAssociationIds = new ArrayList<>();
        List<UUID> segmentIds = new ArrayList<>();
        List<UUID> infrastructureIds = new ArrayList<>();
        BlockPos base = new BlockPos(0, 64, 0);
        for (int s = 0; s < SETTLEMENTS; s++) {
            UUID settlementId = UUID.randomUUID();
            settlementIds.add(settlementId);
            data.add(new SettlementRecord(settlementId, "Rail Scale " + s,
                    "newfrontiers:north_american", "newfrontiers:new_world_union", Level.OVERWORLD,
                    base.offset(s * 1000, 0, 0), SettlementStage.TOWN, 50, 1L));
            for (int w = 0; w < STATIONS_PER_SETTLEMENT; w++) {
                Waypoint waypoint = new Waypoint(UUID.randomUUID(), "Scale WP " + s + "-" + w,
                        Level.OVERWORLD, base.offset(s * 1000 + w * 40, 0, 0), settlementId,
                        WaypointCategory.TRANSPORT_INTERCHANGE, true, 1L, 1L, "");
                data.addWaypoint(waypoint);
                waypoints.add(waypoint);
                UUID stationId = UUID.randomUUID();
                data.addRailwayStation(new RailwayStation(stationId, settlementId, waypoint.id(),
                        UUID.randomUUID(), Level.OVERWORLD, waypoint.position(),
                        w == 0 ? RailwayStationRole.SOURCE : (w == STATIONS_PER_SETTLEMENT - 1
                                ? RailwayStationRole.DESTINATION : RailwayStationRole.BOTH),
                        RailwayStationStatus.VALID, 1L, 1L, "scale station"));
                stationAssociationIds.add(stationId);
                UUID infraId = UUID.randomUUID();
                infrastructureIds.add(infraId);
                data.addRailwayInfrastructure(new RailwayInfrastructureRecord(infraId,
                        RailwayInfrastructureKind.STATION, settlementId, "newfrontiers:new_world_union",
                        Level.OVERWORLD, waypoint.position(), stationId,
                        w == 0 ? RailwayInfrastructureStatus.DAMAGED : RailwayInfrastructureStatus.OPERATIONAL,
                        2L, 2L, 1L, 2L, "scale station infrastructure"));
            }
        }
        for (int index = 0; index < SEGMENTS; index++) {
            UUID settlementId = settlementIds.get(index % SETTLEMENTS);
            int offset = index % SETTLEMENTS;
            Waypoint source = waypoints.get(offset * STATIONS_PER_SETTLEMENT);
            Waypoint destination = waypoints.get(offset * STATIONS_PER_SETTLEMENT
                    + STATIONS_PER_SETTLEMENT - 1);
            UUID decisionId = UUID.randomUUID();
            data.addRailwayRouteDecision(new RailwayRouteDecision(decisionId, source.id(),
                    destination.id(), Level.OVERWORLD, source.position(), destination.position(),
                    List.of(), "", java.util.Map.of(), 1, 1L, RailwayRouteStatus.APPROVED,
                    "scale route"));
            List<BlockPos> path = new ArrayList<>();
            for (int point = 0; point < 64; point++) {
                path.add(source.position().offset(point, 0, index % 4));
            }
            UUID segmentId = UUID.randomUUID();
            data.addRailwaySegment(new RailwaySegment(segmentId, decisionId, source.id(),
                    destination.id(), Level.OVERWORLD, RailwaySegmentKind.TRACK,
                    RailwaySegmentStatus.OPERATIONAL, path, path.size() - 1, 0, 0, path.size(),
                    1L, 1L, "scale segment"));
            segmentIds.add(segmentId);
            UUID infraId = UUID.randomUUID();
            infrastructureIds.add(infraId);
            data.addRailwayInfrastructure(new RailwayInfrastructureRecord(infraId,
                    RailwayInfrastructureKind.TRACK_SECTION, settlementId,
                    "newfrontiers:new_world_union", Level.OVERWORLD, path.getFirst(), segmentId,
                    RailwayInfrastructureStatus.OPERATIONAL, 2L, 2L, 1L, 2L, "scale segment infrastructure"));
        }
        for (int index = 0; index < 16; index++) {
            UUID settlementId = settlementIds.get(index % SETTLEMENTS);
            UUID infraId = UUID.randomUUID();
            infrastructureIds.add(infraId);
            data.addRailwayInfrastructure(new RailwayInfrastructureRecord(infraId,
                    index % 2 == 0 ? RailwayInfrastructureKind.DEPOT
                            : RailwayInfrastructureKind.SECURITY_POST,
                    settlementId, "newfrontiers:new_world_union", Level.OVERWORLD,
                    base.offset((index % SETTLEMENTS) * 1000 + 500, 0, index * 8), null,
                    RailwayInfrastructureStatus.OPERATIONAL, 2L, 2L, 1L, 2L, "scale facility"));
        }
        for (int index = 0; index < INCIDENTS; index++) {
            UUID infraId = infrastructureIds.get(index % infrastructureIds.size());
            boolean open = index % 2 == 0;
            data.addRailwayIncident(new RailwayIncidentRecord(UUID.randomUUID(),
                    open ? RailwayIncidentType.HOSTILE_PRESENCE : RailwayIncidentType.TRACK_DAMAGE,
                    index % 3 == 0 ? RailwayIncidentSeverity.HIGH : RailwayIncidentSeverity.MEDIUM,
                    open ? RailwayIncidentSource.PATROL_OBSERVATION
                            : RailwayIncidentSource.INFRASTRUCTURE_SCAN,
                    open ? RailwayIncidentStatus.OPEN : RailwayIncidentStatus.RESOLVED,
                    infraId, null, settlementIds.get(index % SETTLEMENTS),
                    "newfrontiers:new_world_union", Level.OVERWORLD,
                    base.offset(index, 64, index * 2), 5L, open ? 0L : 6L, 5L, 6L,
                    "scale incident " + index, open ? "" : "resolved in scale fixture"));
        }
        for (int index = 0; index < MAINTENANCES; index++) {
            UUID infraId = infrastructureIds.get(index % infrastructureIds.size());
            data.addRailwayMaintenance(new RailwayMaintenanceRecord(UUID.randomUUID(), infraId, null,
                    settlementIds.get(index % SETTLEMENTS), Level.OVERWORLD,
                    base.offset(index, 64, index), RailwayMaintenanceStatus.COMPLETED, null, null, 0,
                    5L, 6L, 7L, "scale completed maintenance " + index));
            if (index % 2 == 0) {
                data.setRailwayInfrastructureCursor(index);
            }
        }
        for (int index = 0; index < PATROLS; index++) {
            UUID settlementId = settlementIds.get(index % SETTLEMENTS);
            NpcRecord npc = new NpcRecord(UUID.randomUUID(), settlementId, "Scale Guard " + index,
                    "newfrontiers:north_american", "newfrontiers:new_world_union",
                    "newfrontiers:railway_guard", Level.OVERWORLD,
                    base.offset((index % SETTLEMENTS) * 1000, 64, index * 4),
                    base.offset((index % SETTLEMENTS) * 1000, 64, index * 4),
                    NpcNeeds.initial(), NpcLifeState.ALIVE, null, 1L);
            data.addNpc(npc);
            List<BlockPos> route = new ArrayList<>();
            for (int point = 0; point < 8; point++) {
                route.add(base.offset((index % SETTLEMENTS) * 1000 + point * 5, 64, index));
            }
            data.addRailwayPatrol(new RailwayPatrolRecord(UUID.randomUUID(), npc.id(), settlementId,
                    "newfrontiers:new_world_union", Level.OVERWORLD, route, index % route.size(),
                    RailwayPatrolStatus.ACTIVE, 1L, 1L, 1L, "scale patrol"));
        }

        long mapStart = System.nanoTime();
        MapSnapshot snapshot = MapSnapshotBuilder.build(data);
        byte[] encoded = MapCodec.encodeSnapshot(snapshot);
        MapSnapshot decoded = MapCodec.decodeSnapshot(encoded);
        long mapMs = (System.nanoTime() - mapStart) / 1_000_000L;
        long railMarkers = snapshot.markers().stream()
                .filter(marker -> MapMarker.CATEGORY_RAILWAY.equals(marker.category())).count();
        assertNotNull(decoded);
        assertTrue(encoded.length < 1024 * 1024, "map snapshot exceeded bounded wire size");
        assertTrue(railMarkers > 0 && railMarkers <= 200, "railway markers must be bounded");
        assertTrue(mapMs < 5000L, "large railway map projection took " + mapMs + " ms");

        long saveStart = System.nanoTime();
        CompoundTag root = data.save(new CompoundTag(), null);
        long saveMs = (System.nanoTime() - saveStart) / 1_000_000L;
        long loadStart = System.nanoTime();
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root.copy(), null);
        long loadMs = (System.nanoTime() - loadStart) / 1_000_000L;
        assertTrue(loaded.railwayInfrastructures().size() == data.railwayInfrastructures().size());
        assertTrue(loaded.railwayIncidents().size() <= 1024);
        assertTrue(loaded.railwayMaintenances().size() <= 512);
        assertTrue(loaded.railwayPatrols().size() <= 512);
        assertTrue(loaded.schemaVersion() == com.newfrontiers.core.persistence.NewFrontiersWorldData.CURRENT_SCHEMA_VERSION);
        assertTrue(saveMs + loadMs < 5000L, "railway persistence save/load took " + (saveMs + loadMs) + " ms");

        long gateStart = System.nanoTime();
        int restricted = 0;
        for (int iteration = 0; iteration < 100; iteration++) {
            UUID settlementId = settlementIds.get(iteration % SETTLEMENTS);
            Waypoint source = waypoints.get((iteration % SETTLEMENTS) * STATIONS_PER_SETTLEMENT);
            Waypoint destination = waypoints.get((iteration % SETTLEMENTS) * STATIONS_PER_SETTLEMENT
                    + STATIONS_PER_SETTLEMENT - 1);
            UUID sourceStation = stationAssociationIds.get((iteration % SETTLEMENTS)
                    * STATIONS_PER_SETTLEMENT);
            UUID destinationStation = stationAssociationIds.get((iteration % SETTLEMENTS)
                    * STATIONS_PER_SETTLEMENT + STATIONS_PER_SETTLEMENT - 1);
            if (RailwayInfrastructureService.dispatchRestriction(data, sourceStation,
                    destinationStation, source.id(), destination.id()).isPresent()) {
                restricted++;
            }
        }
        long gateMs = (System.nanoTime() - gateStart) / 1_000_000L;
        assertTrue(gateMs < 5000L, "railway dispatch gate scans took " + gateMs + " ms");
        System.out.println("RAILWAY_SCALE stations=" + stationAssociationIds.size()
                + " segments=" + segmentIds.size()
                + " infrastructures=" + data.railwayInfrastructures().size()
                + " incidents=" + data.railwayIncidents().size()
                + " maintenances=" + data.railwayMaintenances().size()
                + " patrols=" + data.railwayPatrols().size()
                + " railwayMarkers=" + railMarkers
                + " mapMs=" + mapMs + " snapshotBytes=" + encoded.length
                + " saveMs=" + saveMs + " loadMs=" + loadMs
                + " gate100Ms=" + gateMs + " restricted=" + restricted);
    }
}

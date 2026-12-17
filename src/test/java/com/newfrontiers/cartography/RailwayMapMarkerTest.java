// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.cartography;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.persistence.ProductionSiteRecord;
import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.logistics.WaypointCategory;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.railway.RailwayIncidentRecord;
import com.newfrontiers.railway.RailwayIncidentSeverity;
import com.newfrontiers.railway.RailwayIncidentSource;
import com.newfrontiers.railway.RailwayIncidentStatus;
import com.newfrontiers.railway.RailwayIncidentType;
import com.newfrontiers.railway.RailwayInfrastructureKind;
import com.newfrontiers.railway.RailwayInfrastructureRecord;
import com.newfrontiers.railway.RailwayInfrastructureStatus;
import com.newfrontiers.railway.RailwayMaintenanceRecord;
import com.newfrontiers.railway.RailwayMaintenanceStatus;
import com.newfrontiers.railway.RailwayPatrolRecord;
import com.newfrontiers.railway.RailwayPatrolStatus;
import com.newfrontiers.railway.RailwayStation;
import com.newfrontiers.railway.RailwayStationRole;
import com.newfrontiers.railway.RailwayStationStatus;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class RailwayMapMarkerTest {
    private static final String FACTION_A = "newfrontiers:new_world_union";
    private static final String FACTION_B = "newfrontiers:eastern_pact";
    private static final ResourceLocation LAVA_LAKE = ResourceLocation.parse("newfrontiers:lava_lake");
    private static final ResourceLocation BUILDING = ResourceLocation.parse("newfrontiers:lava_lake_nwu");

    private static UUID id(String seed) {
        return UUID.nameUUIDFromBytes(seed.getBytes(StandardCharsets.UTF_8));
    }

    private static UUID railwayMarkerId(String kind, UUID recordId) {
        return UUID.nameUUIDFromBytes(("newfrontiers:railway-marker:" + kind + ":" + recordId)
                .getBytes(StandardCharsets.UTF_8));
    }

    private static SettlementRecord settlement(UUID settlementId, String name, String faction, BlockPos center) {
        return new SettlementRecord(settlementId, name, "newfrontiers:north_american", faction,
                Level.OVERWORLD, center, SettlementStage.TOWN, 1, 100L);
    }

    private static Waypoint waypoint(NewFrontiersWorldData data, UUID settlementId, String name, BlockPos pos)
            throws Exception {
        Waypoint waypoint = new Waypoint(UUID.randomUUID(), name, Level.OVERWORLD, pos, settlementId,
                WaypointCategory.STORAGE, true, 1L, 1L, "");
        data.addWaypoint(waypoint);
        return waypoint;
    }

    private static RailwayStation station(UUID stationId, UUID settlementId, UUID waypointId, BlockPos pos,
            RailwayStationRole role, RailwayStationStatus status) {
        return new RailwayStation(stationId, settlementId, waypointId, UUID.randomUUID(), Level.OVERWORLD,
                pos, role, status, 1L, 1L, "station");
    }

    private static RailwayInfrastructureRecord infrastructure(UUID recordId, UUID settlementId,
            RailwayInfrastructureKind kind, RailwayInfrastructureStatus status, String faction, BlockPos pos) {
        return new RailwayInfrastructureRecord(recordId, kind, settlementId, faction, Level.OVERWORLD, pos,
                null, status, 1L, 1L, 1L, 1L, "infra");
    }

    private static RailwayIncidentRecord incident(UUID incidentId, UUID infrastructureId, UUID settlementId,
            RailwayIncidentType type, RailwayIncidentSeverity severity, String faction, BlockPos pos,
            String message) {
        return new RailwayIncidentRecord(incidentId, type, severity,
                RailwayIncidentSource.INFRASTRUCTURE_SCAN, RailwayIncidentStatus.OPEN,
                infrastructureId, null, settlementId, faction, Level.OVERWORLD, pos, 1L, 0L, 1L, 1L,
                message, "");
    }

    private static RailwayMaintenanceRecord maintenance(UUID maintenanceId, UUID infrastructureId,
            UUID settlementId, RailwayMaintenanceStatus status, BlockPos pos) {
        return new RailwayMaintenanceRecord(maintenanceId, infrastructureId, null, settlementId,
                Level.OVERWORLD, pos, status, null, null, 0, 1L, 1L,
                status.isTerminal() ? 1L : 0L, "maintenance");
    }

    private static RailwayPatrolRecord patrol(UUID patrolId, UUID npcId, UUID settlementId, String faction,
            List<BlockPos> route, int routeIndex, RailwayPatrolStatus status) {
        return new RailwayPatrolRecord(patrolId, npcId, settlementId, faction, Level.OVERWORLD, route,
                routeIndex, status, 1L, 1L, 0L, "patrol");
    }

    private static void addNpc(NewFrontiersWorldData data, UUID npcId, UUID settlementId, String name)
            throws Exception {
        data.addNpc(new NpcRecord(npcId, settlementId, name, "newfrontiers:north_american", FACTION_A, "",
                Level.OVERWORLD, new BlockPos(0, 64, 0), null, NpcNeeds.initial(), NpcLifeState.ALIVE,
                null, 1L));
    }

    private static ProductionSiteRecord productionSite(UUID id, UUID owner, ProductionSiteRecord.Status status,
            String faction, BlockPos pos) {
        return new ProductionSiteRecord(id, LAVA_LAKE, Level.OVERWORLD.location().toString(), pos,
                BUILDING, 0, faction, owner, "newfrontiers:north_american", status, 1, 1, "",
                List.of(), 4, 4, 512L, Map.of(), 0L, 0L, 0L, 0L, 0L, -1L, 0L, 0L, "test");
    }

    private static MapMarker railway(MapSnapshot snapshot, UUID markerId) {
        return snapshot.markers().stream()
                .filter(marker -> marker.settlementId().equals(markerId))
                .findFirst().orElse(null);
    }

    @Test
    void railwayMarkersCoverPersistedRecordsAndExcludeTerminalOrStationInfrastructure() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID settlementId = id("town");
        SettlementRecord town = settlement(settlementId, "RailTown", FACTION_A, new BlockPos(10, 64, 10));
        data.add(town);
        UUID productionId = id("production");
        data.addProductionSite(productionSite(productionId, settlementId,
                ProductionSiteRecord.Status.ACTIVE, FACTION_A, new BlockPos(15, 64, 15)));

        Waypoint stationWaypoint = waypoint(data, settlementId, "Central", new BlockPos(20, 64, 20));
        UUID stationId = id("station-valid");
        data.addRailwayStation(station(stationId, settlementId, stationWaypoint.id(), new BlockPos(21, 65, 22),
                RailwayStationRole.BOTH, RailwayStationStatus.VALID));
        Waypoint invalidWaypoint = waypoint(data, settlementId, "Old", new BlockPos(30, 64, 30));
        UUID invalidStationId = id("station-invalid");
        data.addRailwayStation(station(invalidStationId, settlementId, invalidWaypoint.id(),
                new BlockPos(31, 65, 32), RailwayStationRole.SOURCE, RailwayStationStatus.INVALID));

        UUID infraTrackId = id("infra-track");
        data.addRailwayInfrastructure(infrastructure(infraTrackId, settlementId,
                RailwayInfrastructureKind.TRACK_SECTION, RailwayInfrastructureStatus.OPERATIONAL,
                FACTION_A, new BlockPos(40, 64, 40)));
        UUID infraDamagedId = id("infra-damaged");
        data.addRailwayInfrastructure(infrastructure(infraDamagedId, settlementId,
                RailwayInfrastructureKind.TRACK_SECTION, RailwayInfrastructureStatus.DAMAGED,
                FACTION_A, new BlockPos(41, 64, 41)));
        UUID infraUnavailableId = id("infra-unavailable");
        data.addRailwayInfrastructure(infrastructure(infraUnavailableId, settlementId,
                RailwayInfrastructureKind.TRACK_SECTION, RailwayInfrastructureStatus.UNAVAILABLE,
                FACTION_A, new BlockPos(42, 64, 42)));
        UUID infraBridgeId = id("infra-bridge");
        data.addRailwayInfrastructure(infrastructure(infraBridgeId, settlementId,
                RailwayInfrastructureKind.BRIDGE, RailwayInfrastructureStatus.OPERATIONAL,
                FACTION_A, new BlockPos(50, 64, 50)));
        UUID infraJunctionId = id("infra-junction");
        data.addRailwayInfrastructure(infrastructure(infraJunctionId, settlementId,
                RailwayInfrastructureKind.JUNCTION, RailwayInfrastructureStatus.UNKNOWN,
                FACTION_A, new BlockPos(60, 64, 60)));
        UUID infraStationId = id("infra-station");
        data.addRailwayInfrastructure(infrastructure(infraStationId, settlementId,
                RailwayInfrastructureKind.STATION, RailwayInfrastructureStatus.OPERATIONAL,
                FACTION_A, new BlockPos(61, 64, 61)));
        UUID infraDepotId = id("infra-depot");
        data.addRailwayInfrastructure(infrastructure(infraDepotId, settlementId,
                RailwayInfrastructureKind.DEPOT, RailwayInfrastructureStatus.OPERATIONAL,
                FACTION_B, new BlockPos(70, 64, 70)));
        UUID infraPostId = id("infra-post");
        data.addRailwayInfrastructure(infrastructure(infraPostId, settlementId,
                RailwayInfrastructureKind.SECURITY_POST, RailwayInfrastructureStatus.DAMAGED,
                FACTION_A, new BlockPos(80, 64, 80)));

        UUID openIncidentId = id("incident-open");
        data.addRailwayIncident(incident(openIncidentId, infraTrackId, settlementId,
                RailwayIncidentType.HOSTILE_PRESENCE, RailwayIncidentSeverity.CRITICAL, FACTION_A,
                new BlockPos(90, 64, 90), "Zombie horde of 12 near player Alice"));
        UUID resolvedIncidentId = id("incident-resolved");
        RailwayIncidentRecord resolved = incident(resolvedIncidentId, infraTrackId, settlementId,
                RailwayIncidentType.TRACK_DAMAGE, RailwayIncidentSeverity.LOW, FACTION_A,
                new BlockPos(91, 64, 91), "track gap").resolved(2L, "repaired");
        data.addRailwayIncident(resolved);

        UUID activeMaintenanceId = id("maint-active");
        data.addRailwayMaintenance(maintenance(activeMaintenanceId, infraTrackId, settlementId,
                RailwayMaintenanceStatus.IN_PROGRESS, new BlockPos(100, 64, 100)));
        UUID manualMaintenanceId = id("maint-manual");
        data.addRailwayMaintenance(maintenance(manualMaintenanceId, infraTrackId, settlementId,
                RailwayMaintenanceStatus.MANUAL_REQUIRED, new BlockPos(101, 64, 101)));
        UUID completedMaintenanceId = id("maint-completed");
        data.addRailwayMaintenance(maintenance(completedMaintenanceId, infraTrackId, settlementId,
                RailwayMaintenanceStatus.COMPLETED, new BlockPos(102, 64, 102)));
        UUID cancelledMaintenanceId = id("maint-cancelled");
        data.addRailwayMaintenance(maintenance(cancelledMaintenanceId, infraTrackId, settlementId,
                RailwayMaintenanceStatus.CANCELLED, new BlockPos(103, 64, 103)));

        UUID activePatrolId = id("patrol-active");
        UUID activeNpcId = id("npc-active");
        addNpc(data, activeNpcId, settlementId, "Guard");
        List<BlockPos> route = List.of(new BlockPos(110, 64, 110), new BlockPos(120, 64, 120));
        data.addRailwayPatrol(patrol(activePatrolId, activeNpcId, settlementId, FACTION_A, route, 1,
                RailwayPatrolStatus.ACTIVE));
        UUID releasedPatrolId = id("patrol-released");
        UUID releasedNpcId = id("npc-released");
        addNpc(data, releasedNpcId, settlementId, "FormerGuard");
        data.addRailwayPatrol(patrol(releasedPatrolId, releasedNpcId, settlementId, FACTION_A, route, 0,
                RailwayPatrolStatus.RELEASED));

        MapSnapshot snapshot = MapSnapshotBuilder.build(data);
        assertEquals(15, snapshot.markers().size());
        assertEquals(13, snapshot.markers().stream()
                .filter(marker -> MapMarker.CATEGORY_RAILWAY.equals(marker.category())).count());
        assertEquals(snapshot, MapSnapshotBuilder.build(data), "builder output must be deterministic");
        MapMarker settlementMarker = railway(snapshot, settlementId);
        assertNotNull(settlementMarker);
        assertEquals(MapMarker.CATEGORY_SETTLEMENT, settlementMarker.category());
        assertEquals("RailTown", settlementMarker.name());
        assertNotNull(snapshot.markers().stream()
                .filter(marker -> MapMarker.CATEGORY_PRODUCTION.equals(marker.category()))
                .findFirst().orElse(null));

        MapMarker stationMarker = railway(snapshot, railwayMarkerId("station", stationId));
        assertNotNull(stationMarker);
        assertEquals(MapMarker.CATEGORY_RAILWAY, stationMarker.category());
        assertEquals("Railway Station", stationMarker.name());
        assertEquals("STATION", stationMarker.stage());
        assertEquals("VALID", stationMarker.lifecycleState());
        assertEquals("R", stationMarker.symbol());
        assertEquals("minecraft:overworld", stationMarker.dimensionId());
        assertEquals(21, stationMarker.x());
        assertEquals(65, stationMarker.y());
        assertEquals(22, stationMarker.z());
        assertEquals(FACTION_A, stationMarker.factionId());
        assertEquals("New World Union", stationMarker.factionName());
        assertEquals(FactionVisuals.colorFor(FACTION_A), stationMarker.colorArgb());
        assertEquals(snapshot.revision(), stationMarker.revision());
        assertEquals("[R] Railway Station (New World Union) | type=STATION | status=VALID",
                stationMarker.tooltip());
        assertEquals("INVALID", railway(snapshot, railwayMarkerId("station", invalidStationId)).lifecycleState());

        MapMarker depotMarker = railway(snapshot, railwayMarkerId("infrastructure", infraDepotId));
        assertNotNull(depotMarker);
        assertEquals("Railway Depot", depotMarker.name());
        assertEquals("DEPOT", depotMarker.stage());
        assertEquals("OPERATIONAL", depotMarker.lifecycleState());
        assertEquals("D", depotMarker.symbol());
        assertEquals(FACTION_B, depotMarker.factionId());
        assertEquals("Eastern Pact", depotMarker.factionName());
        assertEquals(FactionVisuals.colorFor(FACTION_B), depotMarker.colorArgb());
        assertTrue(depotMarker.tooltip().contains("type=DEPOT"));
        assertTrue(depotMarker.tooltip().contains("status=OPERATIONAL"));
        assertEquals("Eastern Pact", snapshot.factionNames().get(FACTION_B));
        assertEquals("New World Union", snapshot.factionNames().get(FACTION_A));

        MapMarker postMarker = railway(snapshot, railwayMarkerId("infrastructure", infraPostId));
        assertNotNull(postMarker);
        assertEquals("Railway Security Post", postMarker.name());
        assertEquals("SECURITY_POST", postMarker.stage());
        assertEquals("DAMAGED", postMarker.lifecycleState());
        assertEquals("P", postMarker.symbol());

        MapMarker bridgeMarker = railway(snapshot, railwayMarkerId("infrastructure", infraBridgeId));
        assertNotNull(bridgeMarker);
        assertEquals("Railway Bridge", bridgeMarker.name());
        assertEquals("BRIDGE", bridgeMarker.stage());
        assertEquals("T", bridgeMarker.symbol());
        assertEquals("OPERATIONAL", bridgeMarker.lifecycleState());

        MapMarker junctionMarker = railway(snapshot, railwayMarkerId("infrastructure", infraJunctionId));
        assertNotNull(junctionMarker);
        assertEquals("Railway Junction", junctionMarker.name());
        assertEquals("JUNCTION", junctionMarker.stage());
        assertEquals("T", junctionMarker.symbol());
        assertEquals("UNKNOWN", junctionMarker.lifecycleState());

        MapMarker trackMarker = railway(snapshot, railwayMarkerId("infrastructure", infraTrackId));
        assertNotNull(trackMarker);
        assertEquals("Railway Track", trackMarker.name());
        assertEquals("TRACK_SECTION", trackMarker.stage());
        assertEquals("T", trackMarker.symbol());
        assertEquals("DAMAGED", railway(snapshot, railwayMarkerId("infrastructure", infraDamagedId)).lifecycleState());
        assertEquals("UNAVAILABLE",
                railway(snapshot, railwayMarkerId("infrastructure", infraUnavailableId)).lifecycleState());
        assertNull(railway(snapshot, railwayMarkerId("infrastructure", infraStationId)),
                "STATION infrastructure kind is represented by the station marker only");

        MapMarker incidentMarker = railway(snapshot, railwayMarkerId("incident", openIncidentId));
        assertNotNull(incidentMarker);
        assertEquals("Railway Incident", incidentMarker.name());
        assertEquals("HOSTILE_PRESENCE", incidentMarker.stage());
        assertEquals("CRITICAL_OPEN", incidentMarker.lifecycleState());
        assertEquals("!", incidentMarker.symbol());
        assertEquals(90, incidentMarker.x());
        assertTrue(incidentMarker.tooltip().contains("type=HOSTILE_PRESENCE"));
        assertTrue(incidentMarker.tooltip().contains("status=CRITICAL_OPEN"));
        assertFalse(incidentMarker.tooltip().contains("Zombie"));
        assertFalse(incidentMarker.tooltip().contains("Alice"));
        assertFalse(incidentMarker.tooltip().contains("12"));
        assertNull(railway(snapshot, railwayMarkerId("incident", resolvedIncidentId)),
                "resolved incidents are excluded");

        MapMarker maintenanceMarker = railway(snapshot, railwayMarkerId("maintenance", activeMaintenanceId));
        assertNotNull(maintenanceMarker);
        assertEquals("Railway Repair", maintenanceMarker.name());
        assertEquals("REPAIR", maintenanceMarker.stage());
        assertEquals("IN_PROGRESS", maintenanceMarker.lifecycleState());
        assertEquals("M", maintenanceMarker.symbol());
        assertEquals(100, maintenanceMarker.x());
        assertEquals("New World Union", maintenanceMarker.factionName());
        MapMarker manualMarker = railway(snapshot, railwayMarkerId("maintenance", manualMaintenanceId));
        assertNotNull(manualMarker);
        assertEquals("MANUAL_REQUIRED", manualMarker.lifecycleState());
        assertNull(railway(snapshot, railwayMarkerId("maintenance", completedMaintenanceId)));
        assertNull(railway(snapshot, railwayMarkerId("maintenance", cancelledMaintenanceId)));

        MapMarker patrolMarker = railway(snapshot, railwayMarkerId("patrol", activePatrolId));
        assertNotNull(patrolMarker);
        assertEquals("Railway Patrol", patrolMarker.name());
        assertEquals("PATROL", patrolMarker.stage());
        assertEquals("ACTIVE", patrolMarker.lifecycleState());
        assertEquals("G", patrolMarker.symbol());
        assertEquals(110, patrolMarker.x());
        assertEquals(64, patrolMarker.y());
        assertEquals(110, patrolMarker.z(), "patrol marker uses the stable route point, not routeIndex");
        assertNull(railway(snapshot, railwayMarkerId("patrol", releasedPatrolId)));

        byte[] encoded = MapCodec.encodeSnapshot(snapshot);
        MapSnapshot decoded = MapCodec.decodeSnapshot(encoded);
        assertEquals(snapshot.markers(), decoded.markers());
        assertEquals(snapshot.factionNames(), decoded.factionNames());
    }

    @Test
    void railwayMarkersArePrioritizedAndCapped() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID settlementId = id("cap-town");
        data.add(settlement(settlementId, "CapTown", FACTION_A, new BlockPos(0, 64, 0)));
        List<UUID> expectedHighPriority = new ArrayList<>();

        for (int i = 0; i < 4; i++) {
            UUID incidentId = id("cap-incident-" + i);
            data.addRailwayIncident(incident(incidentId, null, settlementId,
                    RailwayIncidentType.BLOCKED_SECTION, RailwayIncidentSeverity.HIGH, FACTION_A,
                    new BlockPos(i, 64, 0), "open"));
            expectedHighPriority.add(railwayMarkerId("incident", incidentId));
        }
        for (int i = 0; i < 4; i++) {
            UUID infraId = id("cap-maint-infra-" + i);
            data.addRailwayInfrastructure(infrastructure(infraId, settlementId,
                    RailwayInfrastructureKind.TRACK_SECTION, RailwayInfrastructureStatus.OPERATIONAL,
                    FACTION_A, new BlockPos(100 + i, 64, 0)));
            UUID maintenanceId = id("cap-maint-" + i);
            data.addRailwayMaintenance(maintenance(maintenanceId, infraId, settlementId,
                    RailwayMaintenanceStatus.OPEN, new BlockPos(100 + i, 64, 0)));
            expectedHighPriority.add(railwayMarkerId("maintenance", maintenanceId));
        }
        List<BlockPos> route = List.of(new BlockPos(0, 64, 0), new BlockPos(10, 64, 0));
        for (int i = 0; i < 4; i++) {
            UUID npcId = id("cap-npc-" + i);
            addNpc(data, npcId, settlementId, "CapGuard" + i);
            UUID patrolId = id("cap-patrol-" + i);
            data.addRailwayPatrol(patrol(patrolId, npcId, settlementId, FACTION_A, route, 0,
                    RailwayPatrolStatus.ACTIVE));
            expectedHighPriority.add(railwayMarkerId("patrol", patrolId));
        }
        for (int i = 0; i < 5; i++) {
            Waypoint waypoint = waypoint(data, settlementId, "CapWaypoint" + i, new BlockPos(200 + i, 64, 0));
            UUID stationId = id("cap-station-" + i);
            data.addRailwayStation(station(stationId, settlementId, waypoint.id(),
                    new BlockPos(200 + i, 64, 0), RailwayStationRole.BOTH, RailwayStationStatus.VALID));
            expectedHighPriority.add(railwayMarkerId("station", stationId));
        }
        for (int i = 0; i < 5; i++) {
            UUID depotId = id("cap-depot-" + i);
            data.addRailwayInfrastructure(infrastructure(depotId, settlementId,
                    RailwayInfrastructureKind.DEPOT, RailwayInfrastructureStatus.OPERATIONAL,
                    FACTION_A, new BlockPos(300 + i, 64, 0)));
            expectedHighPriority.add(railwayMarkerId("infrastructure", depotId));
            UUID postId = id("cap-post-" + i);
            data.addRailwayInfrastructure(infrastructure(postId, settlementId,
                    RailwayInfrastructureKind.SECURITY_POST, RailwayInfrastructureStatus.OPERATIONAL,
                    FACTION_A, new BlockPos(310 + i, 64, 0)));
            expectedHighPriority.add(railwayMarkerId("infrastructure", postId));
        }
        for (int i = 0; i < 3; i++) {
            UUID damagedId = id("cap-damaged-" + i);
            data.addRailwayInfrastructure(infrastructure(damagedId, settlementId,
                    RailwayInfrastructureKind.TRACK_SECTION, RailwayInfrastructureStatus.DAMAGED,
                    FACTION_A, new BlockPos(400 + i, 64, 0)));
            expectedHighPriority.add(railwayMarkerId("infrastructure", damagedId));
            UUID unavailableId = id("cap-unavailable-" + i);
            data.addRailwayInfrastructure(infrastructure(unavailableId, settlementId,
                    RailwayInfrastructureKind.BRIDGE, RailwayInfrastructureStatus.UNAVAILABLE,
                    FACTION_A, new BlockPos(410 + i, 64, 0)));
            expectedHighPriority.add(railwayMarkerId("infrastructure", unavailableId));
        }
        for (int i = 0; i < 3; i++) {
            UUID bridgeId = id("cap-bridge-" + i);
            data.addRailwayInfrastructure(infrastructure(bridgeId, settlementId,
                    RailwayInfrastructureKind.BRIDGE, RailwayInfrastructureStatus.OPERATIONAL,
                    FACTION_A, new BlockPos(500 + i, 64, 0)));
            expectedHighPriority.add(railwayMarkerId("infrastructure", bridgeId));
            UUID junctionId = id("cap-junction-" + i);
            data.addRailwayInfrastructure(infrastructure(junctionId, settlementId,
                    RailwayInfrastructureKind.JUNCTION, RailwayInfrastructureStatus.OPERATIONAL,
                    FACTION_A, new BlockPos(510 + i, 64, 0)));
            expectedHighPriority.add(railwayMarkerId("infrastructure", junctionId));
        }
        for (int i = 0; i < 170; i++) {
            UUID trackId = id("cap-track-" + i);
            data.addRailwayInfrastructure(infrastructure(trackId, settlementId,
                    RailwayInfrastructureKind.TRACK_SECTION, RailwayInfrastructureStatus.OPERATIONAL,
                    FACTION_A, new BlockPos(600 + i, 64, 0)));
        }

        MapSnapshot snapshot = MapSnapshotBuilder.build(data);
        List<MapMarker> railway = snapshot.markers().stream()
                .filter(marker -> MapMarker.CATEGORY_RAILWAY.equals(marker.category())).toList();
        assertEquals(MapSnapshotBuilder.MAX_RAILWAY_MARKERS, railway.size());
        Set<UUID> railwayIds = railway.stream().map(MapMarker::settlementId).collect(Collectors.toSet());
        assertEquals(railway.size(), railwayIds.size(), "no duplicate marker ids");
        for (UUID expected : expectedHighPriority) {
            assertTrue(railwayIds.contains(expected), "higher-priority marker retained: " + expected);
        }
        List<RailwayInfrastructureRecord> operationalTracks = data.railwayInfrastructures().stream()
                .filter(record -> record.kind() == RailwayInfrastructureKind.TRACK_SECTION
                        && record.status() == RailwayInfrastructureStatus.OPERATIONAL)
                .sorted((a, b) -> a.id().toString().compareTo(b.id().toString()))
                .toList();
        int expectedTrackCount = MapSnapshotBuilder.MAX_RAILWAY_MARKERS - expectedHighPriority.size();
        assertEquals(121, expectedTrackCount);
        assertEquals(174, operationalTracks.size());
        for (int i = 0; i < expectedTrackCount; i++) {
            assertTrue(railwayIds.contains(railwayMarkerId("infrastructure", operationalTracks.get(i).id())),
                    "deterministic priority order keeps lower id string track: " + i);
        }
        for (int i = expectedTrackCount; i < operationalTracks.size(); i++) {
            assertFalse(railwayIds.contains(railwayMarkerId("infrastructure", operationalTracks.get(i).id())),
                    "lowest priority overflow is dropped: " + i);
        }
        byte[] encoded = MapCodec.encodeSnapshot(snapshot);
        assertTrue(encoded.length > 0 && encoded.length <= MapCodec.MAX_ENCODED_BYTES);
    }

    @Test
    void railwayMarkersRespectGlobalCodecCapAndKeepExistingMarkersFirst() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        for (int i = 0; i < 1000; i++) {
            data.add(settlement(id("global-settlement-" + i), "S" + i, FACTION_A, new BlockPos(i, 64, 0)));
        }
        UUID ownerSettlement = id("global-settlement-0");
        List<UUID> incidentIds = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            UUID incidentId = id("global-incident-" + i);
            incidentIds.add(incidentId);
            data.addRailwayIncident(incident(incidentId, null, ownerSettlement,
                    RailwayIncidentType.TRACK_DAMAGE, RailwayIncidentSeverity.MEDIUM, FACTION_A,
                    new BlockPos(0, 64, 100 + i), "open"));
        }
        MapSnapshot snapshot = MapSnapshotBuilder.build(data);
        assertEquals(MapCodec.MAX_MARKERS, snapshot.markers().size());
        Map<UUID, MapMarker> byId = snapshot.markers().stream()
                .collect(Collectors.toMap(MapMarker::settlementId, marker -> marker));
        for (int i = 0; i < 1000; i++) {
            assertNotNull(byId.get(id("global-settlement-" + i)),
                    "existing settlement markers are kept before railway markers");
        }
        Set<UUID> railwayIds = snapshot.markers().stream()
                .filter(marker -> MapMarker.CATEGORY_RAILWAY.equals(marker.category()))
                .map(MapMarker::settlementId).collect(Collectors.toSet());
        assertEquals(MapCodec.MAX_MARKERS - 1000, railwayIds.size());
        List<UUID> sortedIncidents = incidentIds.stream().sorted((a, b) -> a.toString().compareTo(b.toString()))
                .toList();
        for (int i = 0; i < railwayIds.size(); i++) {
            assertTrue(railwayIds.contains(railwayMarkerId("incident", sortedIncidents.get(i))));
        }
        assertFalse(railwayIds.contains(railwayMarkerId("incident", sortedIncidents.get(railwayIds.size()))));
        MapSnapshot decoded = MapCodec.decodeSnapshot(MapCodec.encodeSnapshot(snapshot));
        assertEquals(snapshot.markers().size(), decoded.markers().size());
        assertEquals(snapshot.factionNames(), decoded.factionNames());
    }

    @Test
    void railwayMarkersSanitizeStringsAndNeverLeakHiddenHostileDetails() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID settlementId = id("sanitize-town");
        data.add(settlement(settlementId, "SanitizeTown", FACTION_A, new BlockPos(0, 64, 0)));
        String hostileFaction = FACTION_A + "\n\t\r" + (char) 1
                + String.valueOf((char) 0xE9).repeat(100);
        UUID depotId = id("sanitize-depot");
        data.addRailwayInfrastructure(infrastructure(depotId, settlementId,
                RailwayInfrastructureKind.DEPOT, RailwayInfrastructureStatus.OPERATIONAL,
                hostileFaction, new BlockPos(5, 64, 5)));
        UUID incidentId = id("sanitize-incident");
        data.addRailwayIncident(incident(incidentId, null, settlementId,
                RailwayIncidentType.HOSTILE_PRESENCE, RailwayIncidentSeverity.HIGH, FACTION_A,
                new BlockPos(6, 64, 6), "Zombie horde of 12 near player Alice in settlement SanitizeTown"));
        UUID npcId = id("sanitize-npc");
        addNpc(data, npcId, settlementId, "Alice");
        UUID patrolId = id("sanitize-patrol");
        data.addRailwayPatrol(patrol(patrolId, npcId, settlementId, FACTION_A,
                List.of(new BlockPos(7, 64, 7)), 0, RailwayPatrolStatus.ACTIVE));

        MapSnapshot snapshot = MapSnapshotBuilder.build(data);
        List<MapMarker> railway = snapshot.markers().stream()
                .filter(marker -> MapMarker.CATEGORY_RAILWAY.equals(marker.category())).toList();
        assertEquals(3, railway.size());
        for (MapMarker marker : railway) {
            for (String value : List.of(marker.dimensionId(), marker.name(), marker.factionId(),
                    marker.factionName(), marker.category(), marker.stage(), marker.lifecycleState(),
                    marker.symbol())) {
                assertTrue(value.getBytes(StandardCharsets.UTF_8).length
                        <= MapSnapshotBuilder.MAX_RAILWAY_STRING_BYTES,
                        "bounded UTF-8 field for " + marker.symbol());
                assertTrue(value.codePoints().noneMatch(Character::isISOControl),
                        "control characters are stripped from " + marker.symbol());
            }
        }
        MapMarker depot = railway(snapshot, railwayMarkerId("infrastructure", depotId));
        assertNotNull(depot);
        assertTrue(depot.factionId().startsWith(FACTION_A));
        assertFalse(depot.factionId().contains("\n"));
        assertEquals(FactionVisuals.colorFor(""), depot.colorArgb(), "unresolved/neutral faction uses neutral color");
        MapMarker incidentMarker = railway(snapshot, railwayMarkerId("incident", incidentId));
        assertNotNull(incidentMarker);
        assertEquals("HIGH_OPEN", incidentMarker.lifecycleState());
        for (String hidden : List.of("Zombie", "Alice", "12", "SanitizeTown", "horde")) {
            assertFalse(incidentMarker.tooltip().contains(hidden), "tooltip must not expose " + hidden);
            assertFalse(incidentMarker.name().contains(hidden));
        }
        MapMarker patrolMarker = railway(snapshot, railwayMarkerId("patrol", patrolId));
        assertNotNull(patrolMarker);
        assertFalse(patrolMarker.tooltip().contains("Alice"));
        MapSnapshot decoded = MapCodec.decodeSnapshot(MapCodec.encodeSnapshot(snapshot));
        assertEquals(snapshot.markers(), decoded.markers());
    }

    @Test
    void railwayMarkersRoundTripSnapshotAndDeltaAndFollowMapRevisionRules() throws Exception {
        assertEquals(1, MapCodec.VERSION);
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID settlementId = id("codec-town");
        data.add(settlement(settlementId, "CodecTown", FACTION_A, new BlockPos(0, 64, 0)));
        Waypoint waypoint = waypoint(data, settlementId, "CodecStation", new BlockPos(10, 64, 10));
        UUID stationId = id("codec-station");
        RailwayStation currentStation = station(stationId, settlementId, waypoint.id(), new BlockPos(10, 64, 10),
                RailwayStationRole.DESTINATION, RailwayStationStatus.VALID);
        data.addRailwayStation(currentStation);
        UUID infraId = id("codec-infra");
        RailwayInfrastructureRecord currentInfra = infrastructure(infraId, settlementId,
                RailwayInfrastructureKind.TRACK_SECTION, RailwayInfrastructureStatus.OPERATIONAL,
                FACTION_A, new BlockPos(20, 64, 20));
        data.addRailwayInfrastructure(currentInfra);
        UUID incidentId = id("codec-incident");
        RailwayIncidentRecord currentIncident = incident(incidentId, infraId, settlementId,
                RailwayIncidentType.TRACK_DAMAGE, RailwayIncidentSeverity.MEDIUM, FACTION_A,
                new BlockPos(21, 64, 21), "gap");
        data.addRailwayIncident(currentIncident);
        UUID npcId = id("codec-npc");
        addNpc(data, npcId, settlementId, "CodecGuard");
        UUID patrolId = id("codec-patrol");
        List<BlockPos> route = List.of(new BlockPos(30, 64, 30), new BlockPos(40, 64, 40));
        RailwayPatrolRecord currentPatrol = patrol(patrolId, npcId, settlementId, FACTION_A, route, 0,
                RailwayPatrolStatus.ACTIVE);
        data.addRailwayPatrol(currentPatrol);

        long revision0 = data.mapRevision();
        MapSnapshot snapshot0 = MapSnapshotBuilder.build(data);
        assertEquals(revision0, snapshot0.revision());
        MapSnapshot decoded0 = MapCodec.decodeSnapshot(MapCodec.encodeSnapshot(snapshot0));
        assertEquals(snapshot0.markers(), decoded0.markers());
        assertEquals(snapshot0.factionNames(), decoded0.factionNames());
        assertEquals(4, snapshot0.markers().stream()
                .filter(marker -> MapMarker.CATEGORY_RAILWAY.equals(marker.category())).count());

        long beforePatrolProgress = data.mapRevision();
        currentPatrol = currentPatrol.withRouteIndex(1, 5L, "progress");
        data.updateRailwayPatrol(currentPatrol);
        assertEquals(beforePatrolProgress, data.mapRevision(),
                "patrol progress/routeIndex must not churn the map revision");

        currentInfra = currentInfra.withStatus(RailwayInfrastructureStatus.DAMAGED, 6L, "broken");
        data.updateRailwayInfrastructure(currentInfra);
        assertTrue(data.mapRevision() > beforePatrolProgress,
                "infrastructure status change bumps the map revision");
        currentIncident = currentIncident.resolved(7L, "repaired");
        data.updateRailwayIncident(currentIncident);
        UUID maintenanceId = id("codec-maintenance");
        data.addRailwayMaintenance(maintenance(maintenanceId, infraId, settlementId,
                RailwayMaintenanceStatus.IN_PROGRESS, new BlockPos(22, 64, 22)));

        MapSnapshot snapshot1 = MapSnapshotBuilder.build(data);
        assertTrue(snapshot1.revision() > snapshot0.revision());
        assertEquals(RailwayInfrastructureStatus.DAMAGED.name(),
                railway(snapshot1, railwayMarkerId("infrastructure", infraId)).lifecycleState());
        assertNull(railway(snapshot1, railwayMarkerId("incident", incidentId)),
                "resolved incident marker is removed");
        assertNotNull(railway(snapshot1, railwayMarkerId("maintenance", maintenanceId)));
        MapMarker patrolAfterProgress = railway(snapshot1, railwayMarkerId("patrol", patrolId));
        assertNotNull(patrolAfterProgress);
        assertEquals(30, patrolAfterProgress.x(),
                "patrol marker position stays at route.getFirst() after routeIndex progress");

        MapDelta delta = MapCodec.diff(snapshot0, snapshot1);
        assertTrue(delta.changedMarkers().stream()
                .anyMatch(marker -> marker.settlementId().equals(railwayMarkerId("infrastructure", infraId))));
        assertTrue(delta.changedMarkers().stream()
                .anyMatch(marker -> marker.settlementId().equals(railwayMarkerId("maintenance", maintenanceId))));
        assertFalse(delta.changedMarkers().stream()
                .anyMatch(marker -> marker.settlementId().equals(railwayMarkerId("patrol", patrolId))));
        assertTrue(delta.removedMarkers().contains(railwayMarkerId("incident", incidentId)));
        MapDelta decodedDelta = MapCodec.decodeDelta(MapCodec.encodeDelta(delta));
        assertEquals(delta.baseRevision(), decodedDelta.baseRevision());
        assertEquals(delta.revision(), decodedDelta.revision());
        assertEquals(delta.changedMarkers(), decodedDelta.changedMarkers());
        assertEquals(delta.removedMarkers(), decodedDelta.removedMarkers());

        ClientMapCache.reset();
        byte[] snapshotBytes = MapCodec.encodeSnapshot(snapshot0);
        assertEquals(ClientMapCache.Result.APPLIED, ClientMapCache.acceptTransfer(0, UUID.randomUUID(),
                snapshot0.revision(), 0, 1, snapshotBytes.length, ClientMapCache.crc32(snapshotBytes),
                snapshotBytes));
        byte[] deltaBytes = MapCodec.encodeDelta(delta);
        assertEquals(ClientMapCache.Result.APPLIED, ClientMapCache.acceptTransfer(1, UUID.randomUUID(),
                delta.revision(), 0, 1, deltaBytes.length, ClientMapCache.crc32(deltaBytes), deltaBytes));
        assertNull(ClientMapCache.markerMap().get(railwayMarkerId("incident", incidentId)));
        assertNotNull(ClientMapCache.markerMap().get(railwayMarkerId("maintenance", maintenanceId)));
        assertEquals("DAMAGED", ClientMapCache.markerMap()
                .get(railwayMarkerId("infrastructure", infraId)).lifecycleState());

        // Station status is reflected on the next snapshot build (see report: station store does not bump revision).
        data.updateRailwayStation(currentStation.withValidation(RailwayStationStatus.INVALID, 8L, "gone"));
        MapSnapshot snapshot2 = MapSnapshotBuilder.build(data);
        assertEquals("INVALID", railway(snapshot2, railwayMarkerId("station", stationId)).lifecycleState());
        assertFalse(railway(snapshot2, railwayMarkerId("station", stationId)).sameContent(
                railway(snapshot0, railwayMarkerId("station", stationId))));
    }
}

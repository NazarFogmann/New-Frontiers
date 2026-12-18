// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.logistics.WaypointCategory;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

/** Writes a disposable dedicated-server railway scale fixture only when explicitly requested. */
class RailwayScaleFixtureWriter {
    private static final String UNION = "newfrontiers:new_world_union";

    @Test
    void writeFixtureWhenRequested() throws Exception {
        if (!"1".equals(System.getenv("NF_WRITE_RAILWAY_FIXTURE"))) {
            return;
        }
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        List<UUID> settlements = new ArrayList<>();
        List<Waypoint> waypoints = new ArrayList<>();
        List<UUID> infrastructureIds = new ArrayList<>();
        BlockPos origin = new BlockPos(0, 64, 0);
        int stationCount = 64;
        int segmentCount = 64;
        int incidentCount = 512;
        int maintenanceCount = 320;
        int patrolCount = 64;
        for (int s = 0; s < 4; s++) {
            UUID settlementId = UUID.nameUUIDFromBytes(("rail-soak-settlement:" + s)
                    .getBytes(StandardCharsets.UTF_8));
            settlements.add(settlementId);
            data.add(new SettlementRecord(settlementId, "Rail Soak " + s,
                    "newfrontiers:north_american", UNION, Level.OVERWORLD,
                    origin.offset(s * 2000, 0, 0), SettlementStage.TOWN, 250, 1L));
            data.ensureEconomy(settlementId);
        }
        for (int index = 0; index < stationCount; index++) {
            UUID settlementId = settlements.get(index % settlements.size());
            BlockPos pos = origin.offset((index / 4) * 40 + (index % 4) * 1000, 0, 0);
            Waypoint waypoint = new Waypoint(UUID.nameUUIDFromBytes(("rail-soak-wp:" + index)
                    .getBytes(StandardCharsets.UTF_8)), "Soak WP " + index, Level.OVERWORLD, pos,
                    settlementId, WaypointCategory.TRANSPORT_INTERCHANGE, true, 1L, 1L, "");
            data.addWaypoint(waypoint);
            waypoints.add(waypoint);
            UUID stationId = UUID.nameUUIDFromBytes(("rail-soak-station:" + index)
                    .getBytes(StandardCharsets.UTF_8));
            data.addRailwayStation(new RailwayStation(stationId, settlementId, waypoint.id(),
                    UUID.nameUUIDFromBytes(("rail-soak-create-station:" + index)
                            .getBytes(StandardCharsets.UTF_8)), Level.OVERWORLD, pos,
                    index % 8 == 0 ? RailwayStationRole.SOURCE : (index % 8 == 7
                            ? RailwayStationRole.DESTINATION : RailwayStationRole.BOTH),
                    RailwayStationStatus.VALID, 1L, 1L, "railway scale fixture"));
            UUID infraId = UUID.nameUUIDFromBytes(("rail-soak-infra-station:" + index)
                    .getBytes(StandardCharsets.UTF_8));
            infrastructureIds.add(infraId);
            data.addRailwayInfrastructure(new RailwayInfrastructureRecord(infraId,
                    RailwayInfrastructureKind.STATION, settlementId, UNION, Level.OVERWORLD,
                    pos, stationId, index % 16 == 0 ? RailwayInfrastructureStatus.DAMAGED
                            : RailwayInfrastructureStatus.OPERATIONAL, 2L, 2L, 1L, 2L,
                    "railway scale fixture station"));
        }
        for (int index = 0; index < segmentCount; index++) {
            UUID settlementId = settlements.get(index % settlements.size());
            Waypoint source = waypoints.get((index % stationCount));
            Waypoint destination = waypoints.get(((index + 1) % stationCount));
            if (source.settlementId().equals(destination.settlementId())) {
                destination = waypoints.get(((index + 4) % stationCount));
            }
            UUID decisionId = UUID.nameUUIDFromBytes(("rail-soak-decision:" + index)
                    .getBytes(StandardCharsets.UTF_8));
            data.addRailwayRouteDecision(new RailwayRouteDecision(decisionId, source.id(),
                    destination.id(), Level.OVERWORLD, source.position(), destination.position(),
                    List.of(), "", java.util.Map.of(), 1, 1L, RailwayRouteStatus.APPROVED,
                    "railway scale fixture route"));
            List<BlockPos> path = new ArrayList<>();
            for (int point = 0; point < 48; point++) {
                path.add(source.position().offset(point, 0, (index % 4) * 2));
            }
            UUID segmentId = UUID.nameUUIDFromBytes(("rail-soak-segment:" + index)
                    .getBytes(StandardCharsets.UTF_8));
            data.addRailwaySegment(new RailwaySegment(segmentId, decisionId, source.id(),
                    destination.id(), Level.OVERWORLD, RailwaySegmentKind.TRACK,
                    RailwaySegmentStatus.OPERATIONAL, path, path.size() - 1, 0, 0, path.size(),
                    1L, 1L, "railway scale fixture segment"));
            UUID infraId = UUID.nameUUIDFromBytes(("rail-soak-infra-segment:" + index)
                    .getBytes(StandardCharsets.UTF_8));
            infrastructureIds.add(infraId);
            data.addRailwayInfrastructure(new RailwayInfrastructureRecord(infraId,
                    RailwayInfrastructureKind.TRACK_SECTION, settlementId, UNION, Level.OVERWORLD,
                    source.position(), segmentId, RailwayInfrastructureStatus.OPERATIONAL,
                    2L, 2L, 1L, 2L, "railway scale fixture segment"));
        }
        for (int index = 0; index < 16; index++) {
            UUID settlementId = settlements.get(index % settlements.size());
            BlockPos pos = origin.offset((index % 4) * 1000 + 500, 0, 500 + index * 4);
            UUID infraId = UUID.nameUUIDFromBytes(("rail-soak-infra-facility:" + index)
                    .getBytes(StandardCharsets.UTF_8));
            infrastructureIds.add(infraId);
            data.addRailwayInfrastructure(new RailwayInfrastructureRecord(infraId,
                    index % 2 == 0 ? RailwayInfrastructureKind.DEPOT
                            : RailwayInfrastructureKind.SECURITY_POST,
                    settlementId, UNION, Level.OVERWORLD, pos, null,
                    RailwayInfrastructureStatus.OPERATIONAL, 2L, 2L, 1L, 2L,
                    "railway scale fixture facility"));
        }
        for (int index = 0; index < incidentCount; index++) {
            UUID infraId = infrastructureIds.get(index % infrastructureIds.size());
            boolean open = index % 2 == 0;
            data.addRailwayIncident(new RailwayIncidentRecord(
                    UUID.nameUUIDFromBytes(("rail-soak-incident:" + index).getBytes(StandardCharsets.UTF_8)),
                    open ? RailwayIncidentType.HOSTILE_PRESENCE : RailwayIncidentType.TRACK_DAMAGE,
                    index % 3 == 0 ? RailwayIncidentSeverity.HIGH : RailwayIncidentSeverity.MEDIUM,
                    open ? RailwayIncidentSource.PATROL_OBSERVATION
                            : RailwayIncidentSource.INFRASTRUCTURE_SCAN,
                    open ? RailwayIncidentStatus.OPEN : RailwayIncidentStatus.RESOLVED,
                    infraId, null, settlements.get(index % settlements.size()), UNION, Level.OVERWORLD,
                    origin.offset(index, 64, index * 2), 5L, open ? 0L : 6L, 5L, 6L,
                    "railway scale fixture incident " + index, open ? "" : "resolved in fixture"));
        }
        for (int index = 0; index < maintenanceCount; index++) {
            UUID infraId = infrastructureIds.get(index % infrastructureIds.size());
            boolean active = index >= maintenanceCount - 64;
            data.addRailwayMaintenance(new RailwayMaintenanceRecord(
                    UUID.nameUUIDFromBytes(("rail-soak-maintenance:" + index).getBytes(StandardCharsets.UTF_8)),
                    infraId, null, settlements.get(index % settlements.size()), Level.OVERWORLD,
                    origin.offset(index, 64, index), active ? RailwayMaintenanceStatus.OPEN
                            : RailwayMaintenanceStatus.COMPLETED, null, null, 0, 5L,
                    active ? 5L : 6L, active ? 0L : 7L,
                    active ? "railway scale fixture active maintenance" : "railway scale fixture completed"));
        }
        for (int index = 0; index < patrolCount; index++) {
            UUID settlementId = settlements.get(index % settlements.size());
            UUID npcId = UUID.nameUUIDFromBytes(("rail-soak-npc:" + index).getBytes(StandardCharsets.UTF_8));
            BlockPos home = origin.offset((index % 4) * 1000 + (index % 8) * 8, 64, 64 + (index / 8) * 8);
            data.addNpc(new NpcRecord(npcId, settlementId, "Soak Rail Guard " + index,
                    "newfrontiers:north_american", UNION, "newfrontiers:railway_guard",
                    Level.OVERWORLD, home, home, NpcNeeds.initial(), NpcLifeState.ALIVE, null, 1L));
            List<BlockPos> route = new ArrayList<>();
            for (int point = 0; point < 6; point++) {
                route.add(home.offset(point * 4, 0, 0));
            }
            data.addRailwayPatrol(new RailwayPatrolRecord(
                    UUID.nameUUIDFromBytes(("rail-soak-patrol:" + index).getBytes(StandardCharsets.UTF_8)),
                    npcId, settlementId, UNION, Level.OVERWORLD, route, index % route.size(),
                    RailwayPatrolStatus.ACTIVE, 1L, 1L, 1L, "railway scale fixture patrol"));
        }
        for (int index = patrolCount; index < 1000; index++) {
            UUID settlementId = settlements.get(index % settlements.size());
            UUID npcId = UUID.nameUUIDFromBytes(("rail-soak-citizen:" + index).getBytes(StandardCharsets.UTF_8));
            BlockPos home = origin.offset(index % 128, 64, (index / 128) * 8);
            data.addNpc(new NpcRecord(npcId, settlementId, "Soak Citizen " + index,
                    "newfrontiers:north_american", UNION, "", Level.OVERWORLD, home, home,
                    NpcNeeds.initial(), NpcLifeState.ALIVE, null, 1L));
        }
        Path out = Path.of("build", "railway_soak_fixture", "newfrontiers_world.dat");
        Files.createDirectories(out.getParent());
        CompoundTag tag = data.save(new CompoundTag(), null);
        CompoundTag wrapper = new CompoundTag();
        wrapper.put("data", tag);
        try (var stream = Files.newOutputStream(out)) {
            NbtIo.writeCompressed(wrapper, stream);
        }
        System.out.println("RAILWAY_SOAK_FIXTURE_WRITTEN settlements=" + settlements.size()
                + " stations=" + stationCount + " segments=" + segmentCount
                + " infrastructures=" + data.railwayInfrastructures().size()
                + " incidents=" + data.railwayIncidents().size()
                + " maintenances=" + data.railwayMaintenances().size()
                + " patrols=" + data.railwayPatrols().size()
                + " npcs=" + data.npcCount() + " path=" + out.toAbsolutePath());
    }
}

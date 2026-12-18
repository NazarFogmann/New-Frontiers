// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.logistics.WaypointCategory;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class RailwayPersistenceSchema21Test {
    private static SettlementRecord settlement(String name) {
        return new SettlementRecord(UUID.randomUUID(), name, "newfrontiers:north_american",
                "newfrontiers:new_world_union", Level.OVERWORLD, new BlockPos(10, 70, -20),
                SettlementStage.CAMP, 1, 500L);
    }

    private static NpcRecord npc(UUID settlementId, String name) {
        return new NpcRecord(UUID.randomUUID(), settlementId, name, "newfrontiers:north_american",
                "newfrontiers:new_world_union", "", Level.OVERWORLD, new BlockPos(10, 70, -20), null,
                NpcNeeds.initial(), NpcLifeState.ALIVE, null, 500L);
    }

    private static UUID id(String seed) {
        return UUID.nameUUIDFromBytes(seed.getBytes(StandardCharsets.UTF_8));
    }

    private static RailwayInfrastructureRecord infrastructure(UUID infrastructureId, UUID settlementId,
            RailwayInfrastructureStatus status, long tick) {
        return new RailwayInfrastructureRecord(infrastructureId, RailwayInfrastructureKind.TRACK_SECTION,
                settlementId, "newfrontiers:new_world_union", Level.OVERWORLD, new BlockPos(1, 64, 1),
                null, status, tick, tick, tick, tick, "");
    }

    private static RailwayIncidentRecord openIncident(UUID incidentId, UUID infrastructureId,
            UUID settlementId, long tick) {
        return new RailwayIncidentRecord(incidentId, RailwayIncidentType.TRACK_DAMAGE,
                RailwayIncidentSeverity.MEDIUM, RailwayIncidentSource.INFRASTRUCTURE_SCAN,
                RailwayIncidentStatus.OPEN, infrastructureId, null, settlementId,
                "newfrontiers:new_world_union", Level.OVERWORLD, new BlockPos(2, 64, 2),
                tick, 0L, tick, tick, "track gap", "");
    }

    private static RailwayIncidentRecord resolvedIncident(UUID incidentId, UUID infrastructureId,
            UUID settlementId, long tick) {
        return openIncident(incidentId, infrastructureId, settlementId, tick).resolved(tick + 1L, "repaired");
    }

    private static RailwayMaintenanceRecord maintenance(UUID maintenanceId, UUID infrastructureId,
            UUID settlementId, RailwayMaintenanceStatus status, long tick) {
        return new RailwayMaintenanceRecord(maintenanceId, infrastructureId, null, settlementId,
                Level.OVERWORLD, new BlockPos(3, 64, 3), status, null, null, 0, tick, tick,
                status.isTerminal() ? tick : 0L, "");
    }

    private static RailwayMaintenanceRecord maintenanceForProject(UUID maintenanceId, UUID infrastructureId,
            UUID settlementId, UUID projectId, RailwayMaintenanceStatus status, long tick) {
        return new RailwayMaintenanceRecord(maintenanceId, infrastructureId, null, settlementId,
                Level.OVERWORLD, new BlockPos(3, 64, 3), status, projectId, null, 0, tick, tick,
                status.isTerminal() ? tick : 0L, "");
    }

    private static RailwayPatrolRecord patrol(UUID patrolId, UUID npcId, UUID settlementId,
            RailwayPatrolStatus status, long tick) {
        return new RailwayPatrolRecord(patrolId, npcId, settlementId, "newfrontiers:new_world_union",
                Level.OVERWORLD, List.of(new BlockPos(0, 64, 0), new BlockPos(2, 64, 0)), 0, status,
                tick, tick, 0L, "");
    }

    private static RailwayStationVisitRecorder.Visit visit(UUID trainId, UUID stationId, long arrival,
            RailwayStationVisitRecorder.State state) {
        return new RailwayStationVisitRecorder.Visit(trainId, stationId, UUID.randomUUID(), arrival,
                state == RailwayStationVisitRecorder.State.DEPARTED ? arrival + 1L : 0L, state,
                null, null, null);
    }

    private static CompoundTag baseRoot() {
        return NewFrontiersWorldData.empty().save(new CompoundTag(), null);
    }

    private static ListTag copyList(CompoundTag root, String key) {
        ListTag copy = new ListTag();
        ListTag existing = root.getList(key, Tag.TAG_COMPOUND);
        for (int i = 0; i < existing.size(); i++) {
            copy.add(existing.getCompound(i).copy());
        }
        return copy;
    }

    // --- Schema migration -----------------------------------------------------------------

    @Test
    void schema20FixtureMigratesTo21PreservingSeededRailwayRecordsAndIsIdempotent() throws Exception {
        NewFrontiersWorldData source = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement("SchemaTwenty");
        source.add(town);
        Waypoint a = new Waypoint(UUID.randomUUID(), "A", Level.OVERWORLD, new BlockPos(1, 64, 1),
                town.id(), WaypointCategory.STORAGE, true, 1L, 1L, "");
        Waypoint b = new Waypoint(UUID.randomUUID(), "B", Level.OVERWORLD, new BlockPos(9, 64, 1),
                town.id(), WaypointCategory.PRODUCTION, true, 1L, 1L, "");
        source.addWaypoint(a);
        source.addWaypoint(b);
        RailwayStation station = new RailwayStation(UUID.randomUUID(), town.id(), a.id(),
                UUID.randomUUID(), Level.OVERWORLD, a.position(), RailwayStationRole.SOURCE,
                RailwayStationStatus.VALID, 1L, 1L, "station");
        source.addRailwayStation(station);
        UUID decisionId = UUID.randomUUID();
        source.addRailwayRouteDecision(new RailwayRouteDecision(decisionId, a.id(), b.id(),
                Level.OVERWORLD, a.position(), b.position(), List.of(), "", Map.of(), 1, 1L,
                RailwayRouteStatus.APPROVED, "decision"));
        RailwaySegment segment = new RailwaySegment(UUID.randomUUID(), decisionId, a.id(), b.id(),
                Level.OVERWORLD, RailwaySegmentKind.TRACK, RailwaySegmentStatus.OPERATIONAL,
                List.of(a.position(), b.position()), 4, 0, 0, 2, 2L, 2L, "segment");
        source.addRailwaySegment(segment);
        RailwayTariffReservation tariff = new RailwayTariffReservation(UUID.randomUUID(), UUID.randomUUID(),
                null, town.id(), null, 100, 1, 10L, 0L, RailwayTariffStatus.RESERVED, 3L, 3L, "tariff");
        source.addRailwayTariffReservation(tariff);
        List<RailwayStationVisitRecorder.Visit> visits = List.of(
                visit(UUID.randomUUID(), station.createStationId(), 4L,
                        RailwayStationVisitRecorder.State.ARRIVED),
                visit(UUID.randomUUID(), station.createStationId(), 5L,
                        RailwayStationVisitRecorder.State.DEPARTED));
        source.setRailwayStationVisits(visits);

        CompoundTag v20 = source.save(new CompoundTag(), null);
        v20.putInt("schemaVersion", 20);
        for (String key : List.of("railwayInfrastructures", "railwayIncidents",
                "railwayMaintenances", "railwayPatrols", "railwayInfrastructureCursor")) {
            v20.remove(key);
        }

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(v20.copy(), null);
        assertTrue(loaded.isWritable());
        assertTrue(loaded.wasMigrated());
        assertEquals(20, loaded.migratedFromVersion());
        assertEquals(com.newfrontiers.core.persistence.NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, loaded.schemaVersion());
        assertTrue(loaded.isDirty());
        assertEquals(town, loaded.get(town.id()).orElseThrow());
        assertEquals(station, loaded.railwayStation(station.id()).orElseThrow());
        assertEquals(segment, loaded.railwaySegment(segment.id()).orElseThrow());
        assertEquals(tariff, loaded.railwayTariffReservation(tariff.id()).orElseThrow());
        assertEquals(visits, loaded.railwayStationVisits());
        assertTrue(loaded.railwayInfrastructures().isEmpty());
        assertTrue(loaded.railwayIncidents().isEmpty());
        assertTrue(loaded.railwayMaintenances().isEmpty());
        assertTrue(loaded.railwayPatrols().isEmpty());
        assertEquals(0, loaded.railwayInfrastructureCursor());
        assertEquals(0, loaded.rejectedCount());

        CompoundTag saved = loaded.save(new CompoundTag(), null);
        assertEquals(com.newfrontiers.core.persistence.NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, saved.getInt("schemaVersion"));
        for (String key : List.of("railwayInfrastructures", "railwayIncidents",
                "railwayMaintenances", "railwayPatrols")) {
            assertTrue(saved.contains(key, Tag.TAG_LIST), key);
        }
        assertTrue(saved.contains("railwayInfrastructureCursor", Tag.TAG_LONG));

        NewFrontiersWorldData reloaded = NewFrontiersWorldData.load(saved.copy(), null);
        assertFalse(reloaded.wasMigrated());
        assertEquals(com.newfrontiers.core.persistence.NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, reloaded.schemaVersion());
        assertEquals(station, reloaded.railwayStation(station.id()).orElseThrow());
        assertEquals(segment, reloaded.railwaySegment(segment.id()).orElseThrow());
        assertEquals(tariff, reloaded.railwayTariffReservation(tariff.id()).orElseThrow());
        assertEquals(visits, reloaded.railwayStationVisits());
        assertTrue(reloaded.railwayInfrastructures().isEmpty());
        assertEquals(0, reloaded.railwayInfrastructureCursor());
        assertEquals(0, reloaded.rejectedCount());

        // Re-migrating the saved schema-21 payload remains a no-op; reload is deterministic.
        NewFrontiersWorldData again = NewFrontiersWorldData.load(saved.copy(), null);
        assertEquals(reloaded.save(new CompoundTag(), null), again.save(new CompoundTag(), null));
    }

    @Test
    void absentOptionalStoresDefaultToEmptyAndWrongContainerTypesFailClosed() {
        CompoundTag root = baseRoot();
        for (String key : List.of("railwayInfrastructures", "railwayIncidents",
                "railwayMaintenances", "railwayPatrols", "railwayInfrastructureCursor")) {
            root.remove(key);
        }
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root.copy(), null);
        assertTrue(loaded.isWritable());
        assertTrue(loaded.railwayInfrastructures().isEmpty());
        assertTrue(loaded.railwayIncidents().isEmpty());
        assertTrue(loaded.railwayMaintenances().isEmpty());
        assertTrue(loaded.railwayPatrols().isEmpty());
        assertEquals(0, loaded.railwayInfrastructureCursor());
        assertEquals(0, loaded.rejectedCount());

        for (String key : List.of("railwayInfrastructures", "railwayIncidents",
                "railwayMaintenances", "railwayPatrols")) {
            CompoundTag bad = baseRoot();
            bad.putString(key, "wrong type");
            NewFrontiersWorldData readOnly = NewFrontiersWorldData.load(bad, null);
            assertFalse(readOnly.isWritable(), key);
            assertTrue(readOnly.loadError().contains("wrong type"), key);
        }
        CompoundTag badCursor = baseRoot();
        badCursor.putString("railwayInfrastructureCursor", "wrong type");
        NewFrontiersWorldData readOnlyCursor = NewFrontiersWorldData.load(badCursor, null);
        assertFalse(readOnlyCursor.isWritable());
        assertTrue(readOnlyCursor.loadError().contains("wrong type"));
    }

    // --- Records and enums ----------------------------------------------------------------

    @Test
    void enumsAreStrictAndRecordsRoundTripWithHelpers() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> RailwayInfrastructureKind.parse(null));
        assertThrows(IllegalArgumentException.class, () -> RailwayInfrastructureKind.parse("NOPE"));
        assertThrows(IllegalArgumentException.class, () -> RailwayInfrastructureStatus.parse("nope"));
        assertThrows(IllegalArgumentException.class, () -> RailwayIncidentType.parse("bad"));
        assertThrows(IllegalArgumentException.class, () -> RailwayIncidentSeverity.parse("bad"));
        assertThrows(IllegalArgumentException.class, () -> RailwayIncidentSource.parse("bad"));
        assertThrows(IllegalArgumentException.class, () -> RailwayIncidentStatus.parse("bad"));
        assertThrows(IllegalArgumentException.class, () -> RailwayMaintenanceStatus.parse("bad"));
        assertThrows(IllegalArgumentException.class, () -> RailwayPatrolStatus.parse("bad"));
        assertThrows(IllegalArgumentException.class, () -> RailwayInfrastructureKind.parse(null));
        assertEquals(RailwayInfrastructureKind.SECURITY_POST,
                RailwayInfrastructureKind.parse("SECURITY_POST"));
        assertEquals(RailwayInfrastructureStatus.OPERATIONAL,
                RailwayInfrastructureStatus.parse("OPERATIONAL"));
        assertEquals(RailwayIncidentType.BLOCKED_SECTION, RailwayIncidentType.parse("BLOCKED_SECTION"));
        assertEquals(RailwayIncidentSeverity.CRITICAL, RailwayIncidentSeverity.parse("CRITICAL"));
        assertEquals(RailwayIncidentSource.OPERATOR, RailwayIncidentSource.parse("OPERATOR"));
        assertTrue(RailwayIncidentStatus.RESOLVED.isTerminal());
        assertFalse(RailwayIncidentStatus.OPEN.isTerminal());
        assertTrue(RailwayIncidentStatus.OPEN.open());
        assertFalse(RailwayIncidentStatus.RESOLVED.open());
        assertTrue(RailwayMaintenanceStatus.COMPLETED.isTerminal());
        assertTrue(RailwayMaintenanceStatus.CANCELLED.isTerminal());
        assertTrue(RailwayMaintenanceStatus.MANUAL_REQUIRED.isTerminal());
        assertTrue(RailwayMaintenanceStatus.OPEN.isActive());
        assertFalse(RailwayMaintenanceStatus.COMPLETED.isActive());
        assertTrue(RailwayPatrolStatus.RELEASED.isTerminal());
        assertFalse(RailwayPatrolStatus.ACTIVE.isTerminal());

        UUID settlementId = UUID.randomUUID();
        RailwayInfrastructureRecord infra = infrastructure(UUID.randomUUID(), settlementId,
                RailwayInfrastructureStatus.OPERATIONAL, 1L);
        RailwayInfrastructureRecord damaged = infra.withStatus(RailwayInfrastructureStatus.DAMAGED, 20L,
                "damaged");
        assertEquals(RailwayInfrastructureStatus.DAMAGED, damaged.status());
        assertEquals(1L, damaged.lastCheckedTick());
        assertEquals(20L, damaged.lastChangedTick());
        assertEquals(20L, damaged.updatedTick());
        assertEquals(20L, infra.withChecked(RailwayInfrastructureStatus.DAMAGED, 20L, "damaged")
                .lastChangedTick());
        RailwayInfrastructureRecord rechecked = damaged.withChecked(RailwayInfrastructureStatus.DAMAGED,
                30L, "rechecked");
        assertEquals(30L, rechecked.lastCheckedTick());
        assertEquals(20L, rechecked.lastChangedTick());
        assertEquals(30L, rechecked.updatedTick());
        RailwayInfrastructureRecord unavailable = rechecked.withChecked(
                RailwayInfrastructureStatus.UNAVAILABLE, 40L, "down");
        assertEquals(40L, unavailable.lastCheckedTick());
        assertEquals(40L, unavailable.lastChangedTick());
        UUID newOwner = UUID.randomUUID();
        RailwayInfrastructureRecord owned = unavailable.withOwner(newOwner, "newfrontiers:faction", 50L,
                "owner");
        assertEquals(newOwner, owned.settlementId());
        assertEquals("newfrontiers:faction", owned.factionId());
        assertEquals(50L, owned.updatedTick());
        assertEquals(owned, RailwayInfrastructureRecord.fromTag(owned.toTag()));
        assertThrows(IllegalArgumentException.class, () -> infrastructure(UUID.randomUUID(), null,
                RailwayInfrastructureStatus.UNKNOWN, 1L).withStatus(RailwayInfrastructureStatus.DAMAGED,
                0L, "x".repeat(241)));
        CompoundTag badInfra = owned.toTag();
        badInfra.putString("status", "NOPE");
        assertThrows(SettlementDataException.class, () -> RailwayInfrastructureRecord.fromTag(badInfra));
        CompoundTag missingInfra = owned.toTag();
        missingInfra.remove("anchor");
        assertThrows(SettlementDataException.class,
                () -> RailwayInfrastructureRecord.fromTag(missingInfra));

        RailwayIncidentRecord incident = openIncident(UUID.randomUUID(), infra.id(), settlementId, 10L);
        RailwayIncidentRecord resolved = incident.resolved(25L, "repaired");
        assertEquals(RailwayIncidentStatus.RESOLVED, resolved.status());
        assertEquals(25L, resolved.resolvedTick());
        assertEquals("repaired", resolved.resolution());
        assertEquals(25L, resolved.updatedTick());
        assertEquals(resolved, resolved.resolved(99L, "again"));
        RailwayIncidentRecord escalated = resolved.withSeverity(RailwayIncidentSeverity.HIGH, 30L,
                "escalated");
        assertEquals(RailwayIncidentSeverity.HIGH, escalated.severity());
        assertEquals(RailwayIncidentStatus.RESOLVED, escalated.status());
        assertEquals(escalated, RailwayIncidentRecord.fromTag(escalated.toTag()));
        assertThrows(IllegalArgumentException.class, () -> new RailwayIncidentRecord(UUID.randomUUID(),
                RailwayIncidentType.TRACK_DAMAGE, RailwayIncidentSeverity.LOW,
                RailwayIncidentSource.OPERATOR, RailwayIncidentStatus.OPEN, null, null, null, "",
                Level.OVERWORLD, BlockPos.ZERO, 1L, 2L, 1L, 1L, "", ""));
        assertThrows(IllegalArgumentException.class,
                () -> openIncident(UUID.randomUUID(), null, null, 10L).resolved(11L, "  "));
        assertThrows(IllegalArgumentException.class,
                () -> openIncident(UUID.randomUUID(), null, null, 10L).resolved(5L, "too early"));
        assertThrows(IllegalArgumentException.class,
                () -> openIncident(UUID.randomUUID(), null, null, 10L).withSeverity(null, 11L, ""));
        CompoundTag badIncident = resolved.toTag();
        badIncident.putString("type", "NOPE");
        assertThrows(SettlementDataException.class, () -> RailwayIncidentRecord.fromTag(badIncident));

        RailwayMaintenanceRecord request = maintenance(UUID.randomUUID(), infra.id(), settlementId,
                RailwayMaintenanceStatus.OPEN, 10L);
        UUID projectId = UUID.randomUUID();
        UUID workerId = UUID.randomUUID();
        RailwayMaintenanceRecord assigned = request.withProjectId(projectId, 11L, "project")
                .withWorkerNpcId(workerId, 12L, "worker").withPriority(50, 13L, "priority")
                .withMessage("ready");
        assertEquals(projectId, assigned.projectId());
        assertEquals(workerId, assigned.workerNpcId());
        assertEquals(50, assigned.priority());
        assertEquals("ready", assigned.message());
        RailwayMaintenanceRecord completed = assigned.withStatus(RailwayMaintenanceStatus.COMPLETED, 20L,
                "done");
        assertEquals(20L, completed.completedTick());
        assertEquals(20L, completed.updatedTick());
        RailwayMaintenanceRecord updated = completed.withStatus(RailwayMaintenanceStatus.COMPLETED, 25L,
                "still done");
        assertEquals(25L, updated.completedTick());
        assertEquals(updated, RailwayMaintenanceRecord.fromTag(updated.toTag()));
        assertThrows(IllegalArgumentException.class, () -> maintenance(UUID.randomUUID(), infra.id(),
                settlementId, RailwayMaintenanceStatus.OPEN, 10L).withPriority(101, 11L, "bad"));
        assertThrows(IllegalArgumentException.class, () -> maintenance(UUID.randomUUID(), infra.id(),
                settlementId, RailwayMaintenanceStatus.OPEN, 10L).withPriority(-101, 11L, "bad"));
        assertThrows(IllegalArgumentException.class, () -> new RailwayMaintenanceRecord(
                UUID.randomUUID(), infra.id(), null, settlementId, Level.OVERWORLD, BlockPos.ZERO,
                RailwayMaintenanceStatus.COMPLETED, null, null, 0, 10L, 10L, 0L, ""));
        assertThrows(IllegalArgumentException.class, () -> new RailwayMaintenanceRecord(
                UUID.randomUUID(), infra.id(), null, settlementId, Level.OVERWORLD, BlockPos.ZERO,
                RailwayMaintenanceStatus.OPEN, null, null, 0, 10L, 10L, 12L, ""));
        CompoundTag badMaintenance = updated.toTag();
        badMaintenance.putString("status", "NOPE");
        assertThrows(SettlementDataException.class,
                () -> RailwayMaintenanceRecord.fromTag(badMaintenance));

        RailwayPatrolRecord patrol = patrol(UUID.randomUUID(), UUID.randomUUID(), settlementId,
                RailwayPatrolStatus.ACTIVE, 10L);
        RailwayPatrolRecord moved = patrol.withRouteIndex(1, 20L, "moved");
        assertEquals(1, moved.routeIndex());
        assertEquals(20L, moved.lastProgressTick());
        assertEquals(20L, moved.updatedTick());
        RailwayPatrolRecord released = moved.released(30L, "done");
        assertEquals(RailwayPatrolStatus.RELEASED, released.status());
        assertEquals(30L, released.updatedTick());
        assertEquals(released, RailwayPatrolRecord.fromTag(released.toTag()));
        assertThrows(IllegalArgumentException.class, () -> new RailwayPatrolRecord(UUID.randomUUID(),
                UUID.randomUUID(), settlementId, "", Level.OVERWORLD, List.of(), 0,
                RailwayPatrolStatus.ACTIVE, 0L, 0L, 0L, ""));
        assertThrows(IllegalArgumentException.class, () -> new RailwayPatrolRecord(UUID.randomUUID(),
                UUID.randomUUID(), settlementId, "", Level.OVERWORLD,
                List.of(BlockPos.ZERO, BlockPos.ZERO), 0, RailwayPatrolStatus.ACTIVE, 0L, 0L, 0L, ""));
        List<BlockPos> tooLong = new ArrayList<>();
        for (int i = 0; i < 33; i++) tooLong.add(new BlockPos(i, 64, 0));
        assertThrows(IllegalArgumentException.class, () -> new RailwayPatrolRecord(UUID.randomUUID(),
                UUID.randomUUID(), settlementId, "", Level.OVERWORLD, tooLong, 0,
                RailwayPatrolStatus.ACTIVE, 0L, 0L, 0L, ""));
        assertThrows(IllegalArgumentException.class, () -> patrol.withRouteIndex(2, 21L, "out of range"));
        CompoundTag emptyRoute = released.toTag();
        emptyRoute.put("route", new LongArrayTag(new long[0]));
        assertThrows(SettlementDataException.class, () -> RailwayPatrolRecord.fromTag(emptyRoute));
        CompoundTag missingRoute = released.toTag();
        missingRoute.remove("route");
        assertThrows(SettlementDataException.class, () -> RailwayPatrolRecord.fromTag(missingRoute));
        CompoundTag badPatrol = released.toTag();
        badPatrol.putString("status", "NOPE");
        assertThrows(SettlementDataException.class, () -> RailwayPatrolRecord.fromTag(badPatrol));
    }

    // --- Quarantine and duplicate validation ---------------------------------------------

    @Test
    void malformedAndDuplicateNewRecordsAreQuarantinedPreservingValidOnes() throws Exception {
        NewFrontiersWorldData source = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement("Quarantine");
        source.add(town);
        NpcRecord resident = npc(town.id(), "Guard");
        source.addNpc(resident);
        RailwayInfrastructureRecord infra = infrastructure(UUID.randomUUID(), town.id(),
                RailwayInfrastructureStatus.OPERATIONAL, 10L);
        source.addRailwayInfrastructure(infra);
        RailwayIncidentRecord incident = openIncident(UUID.randomUUID(), infra.id(), town.id(), 11L);
        source.addRailwayIncident(incident);
        RailwayMaintenanceRecord request = maintenance(UUID.randomUUID(), infra.id(), town.id(),
                RailwayMaintenanceStatus.OPEN, 12L);
        source.addRailwayMaintenance(request);
        RailwayPatrolRecord patrol = patrol(UUID.randomUUID(), resident.id(), town.id(),
                RailwayPatrolStatus.ACTIVE, 13L);
        source.addRailwayPatrol(patrol);
        CompoundTag root = source.save(new CompoundTag(), null);

        ListTag infrastructures = copyList(root, "railwayInfrastructures");
        infrastructures.add(infra.toTag().copy());
        CompoundTag badInfra = infra.toTag().copy();
        badInfra.putString("status", "NOT_A_STATUS");
        infrastructures.add(badInfra);
        root.put("railwayInfrastructures", infrastructures);

        ListTag incidents = copyList(root, "railwayIncidents");
        incidents.add(incident.toTag().copy());
        CompoundTag badIncident = incident.toTag().copy();
        badIncident.putString("severity", "NOT_A_SEVERITY");
        incidents.add(badIncident);
        root.put("railwayIncidents", incidents);

        ListTag maintenances = copyList(root, "railwayMaintenances");
        maintenances.add(request.toTag().copy());
        CompoundTag badMaintenance = request.toTag().copy();
        badMaintenance.putInt("priority", 101);
        maintenances.add(badMaintenance);
        root.put("railwayMaintenances", maintenances);

        ListTag patrols = copyList(root, "railwayPatrols");
        patrols.add(patrol.toTag().copy());
        CompoundTag badPatrol = patrol.toTag().copy();
        badPatrol.put("route", new LongArrayTag(new long[0]));
        patrols.add(badPatrol);
        CompoundTag oversizePatrol = patrol.toTag().copy();
        long[] oversized = new long[33];
        for (int i = 0; i < oversized.length; i++) oversized[i] = new BlockPos(i, 64, 0).asLong();
        oversizePatrol.put("route", new LongArrayTag(oversized));
        patrols.add(oversizePatrol);
        CompoundTag missingRoute = patrol.toTag().copy();
        missingRoute.remove("route");
        patrols.add(missingRoute);
        root.put("railwayPatrols", patrols);

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root.copy(), null);
        assertTrue(loaded.isWritable());
        assertEquals(1, loaded.railwayInfrastructures().size());
        assertEquals(1, loaded.railwayIncidents().size());
        assertEquals(1, loaded.railwayMaintenances().size());
        assertEquals(1, loaded.railwayPatrols().size());
        assertEquals(infra, loaded.railwayInfrastructure(infra.id()).orElseThrow());
        assertEquals(incident, loaded.railwayIncident(incident.id()).orElseThrow());
        assertEquals(request, loaded.railwayMaintenance(request.id()).orElseThrow());
        assertEquals(patrol, loaded.railwayPatrol(patrol.id()).orElseThrow());
        assertTrue(loaded.rejectedCount() >= 10);
        assertTrue(loaded.rejectedRecords().stream()
                .anyMatch(record -> record.tag().getString("status").equals("NOT_A_STATUS")));
        assertTrue(loaded.rejectedRecords().stream()
                .anyMatch(record -> record.reason().contains("duplicate railway infrastructure id")));
        assertTrue(loaded.rejectedRecords().stream()
                .anyMatch(record -> record.reason().contains("duplicate railway incident id")));
        assertTrue(loaded.rejectedRecords().stream()
                .anyMatch(record -> record.reason().contains("duplicate railway maintenance id")));
        assertTrue(loaded.rejectedRecords().stream()
                .anyMatch(record -> record.reason().contains("duplicate railway patrol id")));

        CompoundTag nonCompoundRoot = baseRoot();
        ListTag strings = new ListTag();
        strings.add(StringTag.valueOf("not a compound"));
        nonCompoundRoot.put("railwayInfrastructures", strings);
        NewFrontiersWorldData nonCompound = NewFrontiersWorldData.load(nonCompoundRoot, null);
        assertTrue(nonCompound.isWritable());
        assertTrue(nonCompound.railwayInfrastructures().isEmpty());
        assertEquals(1, nonCompound.rejectedCount());
    }

    @Test
    void mutatorValidationRejectsUnknownReferencesDuplicatesAndActiveConflicts() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement("Validation");
        data.add(town);
        NpcRecord resident = npc(town.id(), "Guard");
        data.addNpc(resident);
        UUID random = UUID.randomUUID();

        assertThrows(SettlementDataException.class, () -> data.addRailwayInfrastructure(
                infrastructure(UUID.randomUUID(), random, RailwayInfrastructureStatus.UNKNOWN, 1L)));
        RailwayInfrastructureRecord infra = infrastructure(UUID.randomUUID(), town.id(),
                RailwayInfrastructureStatus.OPERATIONAL, 1L);
        data.addRailwayInfrastructure(infra);
        assertThrows(SettlementDataException.class, () -> data.addRailwayInfrastructure(infra));
        assertThrows(SettlementDataException.class, () -> data.updateRailwayInfrastructure(
                infrastructure(random, town.id(), RailwayInfrastructureStatus.OPERATIONAL, 1L)));
        assertThrows(SettlementDataException.class, () -> data.addRailwayIncident(
                openIncident(UUID.randomUUID(), infra.id(), random, 1L)));
        assertThrows(SettlementDataException.class, () -> data.addRailwayMaintenance(
                maintenance(UUID.randomUUID(), random, town.id(), RailwayMaintenanceStatus.OPEN, 1L)));
        assertThrows(SettlementDataException.class, () -> data.addRailwayMaintenance(
                maintenance(UUID.randomUUID(), infra.id(), random, RailwayMaintenanceStatus.OPEN, 1L)));
        assertThrows(SettlementDataException.class, () -> data.addRailwayPatrol(
                patrol(UUID.randomUUID(), random, town.id(), RailwayPatrolStatus.ACTIVE, 1L)));
        assertThrows(SettlementDataException.class, () -> data.addRailwayPatrol(
                patrol(UUID.randomUUID(), resident.id(), random, RailwayPatrolStatus.ACTIVE, 1L)));

        RailwayMaintenanceRecord active = maintenance(UUID.randomUUID(), infra.id(), town.id(),
                RailwayMaintenanceStatus.OPEN, 1L);
        data.addRailwayMaintenance(active);
        assertThrows(SettlementDataException.class, () -> data.addRailwayMaintenance(
                maintenance(UUID.randomUUID(), infra.id(), town.id(),
                        RailwayMaintenanceStatus.IN_PROGRESS, 2L)));
        assertThrows(SettlementDataException.class, () -> data.addRailwayMaintenance(active));
        // Updating the same active record does not conflict with itself.
        data.updateRailwayMaintenance(active.withStatus(RailwayMaintenanceStatus.IN_PROGRESS, 2L,
                "working"));
        data.updateRailwayMaintenance(active.withStatus(RailwayMaintenanceStatus.COMPLETED, 3L, "done"));
        RailwayMaintenanceRecord next = maintenance(UUID.randomUUID(), infra.id(), town.id(),
                RailwayMaintenanceStatus.OPEN, 4L);
        data.addRailwayMaintenance(next);

        RailwayPatrolRecord activePatrol = patrol(UUID.randomUUID(), resident.id(), town.id(),
                RailwayPatrolStatus.ACTIVE, 1L);
        data.addRailwayPatrol(activePatrol);
        assertThrows(SettlementDataException.class, () -> data.addRailwayPatrol(
                patrol(UUID.randomUUID(), resident.id(), town.id(), RailwayPatrolStatus.ACTIVE, 2L)));
        assertThrows(SettlementDataException.class, () -> data.addRailwayPatrol(activePatrol));
        data.updateRailwayPatrol(activePatrol.withRouteIndex(1, 2L, "patrolling"));
        data.updateRailwayPatrol(activePatrol.released(3L, "done"));
        data.addRailwayPatrol(patrol(UUID.randomUUID(), resident.id(), town.id(),
                RailwayPatrolStatus.ACTIVE, 4L));

        // Duplicate active records on disk are quarantined on load.
        CompoundTag root = baseRoot();
        ListTag settlementList = new ListTag();
        settlementList.add(town.toTag());
        root.put("settlements", settlementList);
        ListTag npcList = new ListTag();
        npcList.add(resident.toTag());
        root.put("npcs", npcList);
        ListTag infrastructures = new ListTag();
        infrastructures.add(infra.toTag());
        root.put("railwayInfrastructures", infrastructures);
        ListTag maintenances = new ListTag();
        maintenances.add(active.withStatus(RailwayMaintenanceStatus.OPEN, 5L, "a").toTag());
        maintenances.add(maintenance(UUID.randomUUID(), infra.id(), town.id(),
                RailwayMaintenanceStatus.OPEN, 6L).toTag());
        root.put("railwayMaintenances", maintenances);
        // Use ACTIVE pairs so active dedupe applies; first active wins, second is rejected.
        ListTag activePatrols = new ListTag();
        activePatrols.add(patrol(UUID.randomUUID(), resident.id(), town.id(),
                RailwayPatrolStatus.ACTIVE, 5L).toTag());
        activePatrols.add(patrol(UUID.randomUUID(), resident.id(), town.id(),
                RailwayPatrolStatus.ACTIVE, 6L).toTag());
        root.put("railwayPatrols", activePatrols);
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root.copy(), null);
        assertEquals(1, loaded.railwayMaintenances().size());
        assertEquals(1, loaded.railwayPatrols().size());
        assertEquals(2, loaded.rejectedCount());
        assertTrue(loaded.rejectedRecords().stream()
                .anyMatch(record -> record.reason().contains("active maintenance already exists")));
        assertTrue(loaded.rejectedRecords().stream()
                .anyMatch(record -> record.reason().contains("active railway patrol already exists")));
    }

    // --- Retention ------------------------------------------------------------------------

    @Test
    void retentionPreservesOpenActiveRecordsAndTrimsOldestTerminal() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement("Retention");
        data.add(town);
        NpcRecord resident = npc(town.id(), "Guard");
        data.addNpc(resident);
        RailwayInfrastructureRecord infra = infrastructure(UUID.randomUUID(), town.id(),
                RailwayInfrastructureStatus.OPERATIONAL, 0L);
        data.addRailwayInfrastructure(infra);

        RailwayIncidentRecord open = openIncident(UUID.randomUUID(), infra.id(), town.id(), 0L);
        data.addRailwayIncident(open);
        for (int i = 1; i <= NewFrontiersWorldData.MAX_RAILWAY_INCIDENTS; i++) {
            data.addRailwayIncident(resolvedIncident(id("resolved-incident:" + i), infra.id(), town.id(), i));
        }
        assertEquals(NewFrontiersWorldData.MAX_RAILWAY_INCIDENTS, data.railwayIncidents().size());
        assertTrue(data.railwayIncident(open.id()).isPresent(), "open incident is never evicted");
        assertTrue(data.railwayIncident(id("resolved-incident:1")).isEmpty());
        assertTrue(data.railwayIncident(id("resolved-incident:2")).isPresent());
        assertTrue(data.railwayIncident(id("resolved-incident:"
                + NewFrontiersWorldData.MAX_RAILWAY_INCIDENTS)).isPresent());

        RailwayMaintenanceRecord activeMaintenance = maintenance(UUID.randomUUID(), infra.id(), town.id(),
                RailwayMaintenanceStatus.OPEN, 0L);
        data.addRailwayMaintenance(activeMaintenance);
        for (int i = 1; i <= NewFrontiersWorldData.MAX_RAILWAY_MAINTENANCES; i++) {
            data.addRailwayMaintenance(maintenance(id("terminal-maintenance:" + i), infra.id(), town.id(),
                    RailwayMaintenanceStatus.COMPLETED, i + 10L));
        }
        assertEquals(NewFrontiersWorldData.MAX_RAILWAY_MAINTENANCES, data.railwayMaintenances().size());
        assertTrue(data.railwayMaintenance(activeMaintenance.id()).isPresent(),
                "active maintenance is never evicted");
        assertTrue(data.railwayMaintenance(id("terminal-maintenance:1")).isEmpty());
        assertTrue(data.railwayMaintenance(id("terminal-maintenance:2")).isPresent());
        assertTrue(data.railwayMaintenance(id("terminal-maintenance:"
                + NewFrontiersWorldData.MAX_RAILWAY_MAINTENANCES)).isPresent());

        RailwayPatrolRecord activePatrol = patrol(UUID.randomUUID(), resident.id(), town.id(),
                RailwayPatrolStatus.ACTIVE, 0L);
        data.addRailwayPatrol(activePatrol);
        for (int i = 1; i <= NewFrontiersWorldData.MAX_RAILWAY_PATROLS; i++) {
            data.addRailwayPatrol(patrol(id("released-patrol:" + i), resident.id(), town.id(),
                    RailwayPatrolStatus.RELEASED, i + 10L));
        }
        assertEquals(NewFrontiersWorldData.MAX_RAILWAY_PATROLS, data.railwayPatrols().size());
        assertTrue(data.railwayPatrol(activePatrol.id()).isPresent(),
                "active patrol is never evicted");
        assertTrue(data.railwayPatrol(id("released-patrol:1")).isEmpty());
        assertTrue(data.railwayPatrol(id("released-patrol:2")).isPresent());
        assertTrue(data.railwayPatrol(id("released-patrol:"
                + NewFrontiersWorldData.MAX_RAILWAY_PATROLS)).isPresent());

        // Station visits cap preserves open ARRIVED visits and trims oldest DEPARTED visits.
        List<RailwayStationVisitRecorder.Visit> visits = new ArrayList<>();
        RailwayStationVisitRecorder.Visit arrived = visit(id("train:open"), id("station:open"), 0L,
                RailwayStationVisitRecorder.State.ARRIVED);
        visits.add(arrived);
        for (int i = 1; i <= NewFrontiersWorldData.MAX_RAILWAY_STATION_VISITS; i++) {
            visits.add(visit(id("train:departed:" + i), id("station:departed:" + i), i,
                    RailwayStationVisitRecorder.State.DEPARTED));
        }
        data.setRailwayStationVisits(visits);
        assertEquals(NewFrontiersWorldData.MAX_RAILWAY_STATION_VISITS,
                data.railwayStationVisits().size());
        assertTrue(data.railwayStationVisits().contains(arrived),
                "open ARRIVED visit is preserved even when oldest");
        assertTrue(data.railwayStationVisits().stream()
                .noneMatch(v -> v.trainId().equals(id("train:departed:1"))));
        assertTrue(data.railwayStationVisits().stream()
                .anyMatch(v -> v.trainId().equals(id("train:departed:2"))));
        assertTrue(data.railwayStationVisits().stream()
                .anyMatch(v -> v.trainId().equals(id("train:departed:"
                        + NewFrontiersWorldData.MAX_RAILWAY_STATION_VISITS))));

        // Load-time retention enforces the same caps on persisted lists.
        CompoundTag root = baseRoot();
        ListTag settlementList = new ListTag();
        settlementList.add(town.toTag());
        root.put("settlements", settlementList);
        ListTag incidents = new ListTag();
        incidents.add(open.toTag());
        for (int i = 1; i <= NewFrontiersWorldData.MAX_RAILWAY_INCIDENTS; i++) {
            incidents.add(resolvedIncident(id("load-incident:" + i), infra.id(), town.id(), i).toTag());
        }
        root.put("railwayIncidents", incidents);
        ListTag visitList = new ListTag();
        visitList.add(arrived.toTag());
        for (int i = 1; i <= NewFrontiersWorldData.MAX_RAILWAY_STATION_VISITS; i++) {
            visitList.add(visit(id("load-train:" + i), id("load-station:" + i), i,
                    RailwayStationVisitRecorder.State.DEPARTED).toTag());
        }
        root.put("railwayStationVisits", visitList);
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root.copy(), null);
        assertTrue(loaded.isWritable());
        assertTrue(loaded.isDirty());
        assertEquals(NewFrontiersWorldData.MAX_RAILWAY_INCIDENTS, loaded.railwayIncidents().size());
        assertTrue(loaded.railwayIncident(open.id()).isPresent());
        assertTrue(loaded.railwayIncident(id("load-incident:1")).isEmpty());
        assertEquals(NewFrontiersWorldData.MAX_RAILWAY_STATION_VISITS,
                loaded.railwayStationVisits().size());
        assertTrue(loaded.railwayStationVisits().contains(arrived));
        assertEquals(0, loaded.rejectedCount());
    }

    // --- Map revision ---------------------------------------------------------------------

    @Test
    void mapRevisionBumpsOnlyForMapVisibleRailwayChanges() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement("MapRevision");
        data.add(town);
        NpcRecord resident = npc(town.id(), "Guard");
        data.addNpc(resident);

        long revision = data.mapRevision();
        RailwayInfrastructureRecord infra = infrastructure(UUID.randomUUID(), town.id(),
                RailwayInfrastructureStatus.OPERATIONAL, 1L);
        data.addRailwayInfrastructure(infra);
        assertEquals(revision + 1, data.mapRevision());
        revision = data.mapRevision();
        RailwayInfrastructureRecord checked = infra.withChecked(RailwayInfrastructureStatus.OPERATIONAL,
                5L, "checked");
        data.updateRailwayInfrastructure(checked);
        assertEquals(revision, data.mapRevision(), "check/message/source changes are not map-visible");
        revision = data.mapRevision();
        data.updateRailwayInfrastructure(checked.withStatus(RailwayInfrastructureStatus.DAMAGED, 6L,
                "broken"));
        assertEquals(revision + 1, data.mapRevision());
        revision = data.mapRevision();
        data.removeRailwayInfrastructure(infra.id());
        assertEquals(revision + 1, data.mapRevision());

        revision = data.mapRevision();
        RailwayIncidentRecord incident = openIncident(UUID.randomUUID(), infra.id(), town.id(), 10L);
        data.addRailwayIncident(incident);
        assertEquals(revision + 1, data.mapRevision());
        revision = data.mapRevision();
        RailwayIncidentRecord messageOnly = new RailwayIncidentRecord(incident.id(), incident.type(),
                incident.severity(), incident.source(), incident.status(), incident.infrastructureId(),
                incident.referenceId(), incident.settlementId(), incident.factionId(),
                incident.dimension(), incident.position(), incident.detectedTick(), 0L,
                incident.createdTick(), 20L, "new message only", "");
        data.updateRailwayIncident(messageOnly);
        assertEquals(revision, data.mapRevision(), "message-only incident update is not map-visible");
        revision = data.mapRevision();
        data.updateRailwayIncident(messageOnly.withSeverity(RailwayIncidentSeverity.HIGH, 21L,
                "escalated"));
        assertEquals(revision + 1, data.mapRevision());
        revision = data.mapRevision();
        data.updateRailwayIncident(messageOnly.withSeverity(RailwayIncidentSeverity.HIGH, 21L,
                "escalated").resolved(30L, "fixed"));
        assertEquals(revision + 1, data.mapRevision());
        revision = data.mapRevision();
        data.removeRailwayIncident(incident.id());
        assertEquals(revision + 1, data.mapRevision());

        RailwayInfrastructureRecord activeInfra = infrastructure(UUID.randomUUID(), town.id(),
                RailwayInfrastructureStatus.OPERATIONAL, 1L);
        data.addRailwayInfrastructure(activeInfra);
        revision = data.mapRevision();
        RailwayMaintenanceRecord request = maintenance(UUID.randomUUID(), activeInfra.id(), town.id(),
                RailwayMaintenanceStatus.OPEN, 10L);
        data.addRailwayMaintenance(request);
        assertEquals(revision + 1, data.mapRevision());
        revision = data.mapRevision();
        data.updateRailwayMaintenance(request.withPriority(25, 11L, "priority"));
        data.updateRailwayMaintenance(request.withPriority(25, 11L, "priority")
                .withProjectId(UUID.randomUUID(), 12L, "project"));
        assertEquals(revision, data.mapRevision(),
                "priority/project/message-only maintenance updates are not map-visible");
        revision = data.mapRevision();
        data.updateRailwayMaintenance(request.withStatus(RailwayMaintenanceStatus.IN_PROGRESS, 13L,
                "working"));
        assertEquals(revision + 1, data.mapRevision());
        revision = data.mapRevision();
        data.removeRailwayMaintenance(request.id());
        assertEquals(revision + 1, data.mapRevision());

        revision = data.mapRevision();
        RailwayPatrolRecord patrol = patrol(UUID.randomUUID(), resident.id(), town.id(),
                RailwayPatrolStatus.ACTIVE, 10L);
        data.addRailwayPatrol(patrol);
        assertEquals(revision + 1, data.mapRevision());
        revision = data.mapRevision();
        data.updateRailwayPatrol(patrol.withRouteIndex(1, 20L, "progress"));
        assertEquals(revision, data.mapRevision(), "route progress is not map-visible");
        revision = data.mapRevision();
        data.updateRailwayPatrol(patrol.withRouteIndex(1, 20L, "progress")
                .withStatus(RailwayPatrolStatus.RELEASED, 30L, "released"));
        assertEquals(revision + 1, data.mapRevision());
        revision = data.mapRevision();
        data.removeRailwayPatrol(patrol.id());
        assertEquals(revision + 1, data.mapRevision());

        revision = data.mapRevision();
        data.setRailwayInfrastructureCursor(-5);
        assertEquals(0, data.railwayInfrastructureCursor());
        assertEquals(revision, data.mapRevision());
        data.setRailwayInfrastructureCursor(7);
        assertEquals(7, data.railwayInfrastructureCursor());
        assertEquals(revision, data.mapRevision(), "cursor change is not map-visible");
        CompoundTag saved = data.save(new CompoundTag(), null);
        assertEquals(7L, saved.getLong("railwayInfrastructureCursor"));
        assertEquals(7, NewFrontiersWorldData.load(saved.copy(), null).railwayInfrastructureCursor());
    }

    // --- Settlement deletion cleanup ------------------------------------------------------

    @Test
    void settlementDeletionRemovesNewStoresAndVisitsByAssociationAndCreateStation() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord deleted = settlement("Deleted");
        SettlementRecord kept = settlement("Kept");
        data.add(deleted);
        data.add(kept);
        NpcRecord deletedNpc = npc(deleted.id(), "DeletedGuard");
        NpcRecord deletedNpc2 = npc(deleted.id(), "DeletedGuardTwo");
        NpcRecord keptNpc = npc(kept.id(), "KeptGuard");
        data.addNpc(deletedNpc);
        data.addNpc(deletedNpc2);
        data.addNpc(keptNpc);

        Waypoint deletedWaypoint = new Waypoint(UUID.randomUUID(), "A", Level.OVERWORLD,
                new BlockPos(1, 64, 1), deleted.id(), WaypointCategory.STORAGE, true, 1L, 1L, "");
        data.addWaypoint(deletedWaypoint);
        UUID associationId = UUID.randomUUID();
        UUID createStationId = UUID.randomUUID();
        RailwayStation station = new RailwayStation(associationId, deleted.id(), deletedWaypoint.id(),
                createStationId, Level.OVERWORLD, deletedWaypoint.position(), RailwayStationRole.SOURCE,
                RailwayStationStatus.VALID, 1L, 1L, "station");
        data.addRailwayStation(station);
        List<RailwayStationVisitRecorder.Visit> visits = List.of(
                visit(UUID.randomUUID(), associationId, 1L, RailwayStationVisitRecorder.State.ARRIVED),
                visit(UUID.randomUUID(), createStationId, 2L, RailwayStationVisitRecorder.State.DEPARTED),
                visit(UUID.randomUUID(), UUID.randomUUID(), 3L,
                        RailwayStationVisitRecorder.State.DEPARTED));
        data.setRailwayStationVisits(visits);

        RailwayInfrastructureRecord deletedInfra = infrastructure(UUID.randomUUID(), deleted.id(),
                RailwayInfrastructureStatus.OPERATIONAL, 1L);
        RailwayInfrastructureRecord deletedInfra2 = infrastructure(UUID.randomUUID(), deleted.id(),
                RailwayInfrastructureStatus.OPERATIONAL, 1L);
        RailwayInfrastructureRecord keptInfra = infrastructure(UUID.randomUUID(), kept.id(),
                RailwayInfrastructureStatus.OPERATIONAL, 1L);
        data.addRailwayInfrastructure(deletedInfra);
        data.addRailwayInfrastructure(deletedInfra2);
        data.addRailwayInfrastructure(keptInfra);

        RailwayIncidentRecord ownedIncident = openIncident(UUID.randomUUID(), deletedInfra.id(),
                deleted.id(), 1L);
        RailwayIncidentRecord referencingIncident = openIncident(UUID.randomUUID(), deletedInfra.id(),
                kept.id(), 1L);
        RailwayIncidentRecord keptIncident = openIncident(UUID.randomUUID(), keptInfra.id(),
                kept.id(), 1L);
        data.addRailwayIncident(ownedIncident);
        data.addRailwayIncident(referencingIncident);
        data.addRailwayIncident(keptIncident);

        RailwayMaintenanceRecord ownedMaintenance = maintenance(UUID.randomUUID(), deletedInfra.id(),
                deleted.id(), RailwayMaintenanceStatus.OPEN, 1L);
        RailwayMaintenanceRecord referencingMaintenance = maintenance(UUID.randomUUID(),
                deletedInfra2.id(), kept.id(), RailwayMaintenanceStatus.OPEN, 1L);
        RailwayMaintenanceRecord keptMaintenance = maintenance(UUID.randomUUID(), keptInfra.id(),
                kept.id(), RailwayMaintenanceStatus.OPEN, 1L);
        data.addRailwayMaintenance(ownedMaintenance);
        data.addRailwayMaintenance(referencingMaintenance);
        data.addRailwayMaintenance(keptMaintenance);

        RailwayPatrolRecord ownedPatrol = patrol(UUID.randomUUID(), deletedNpc.id(), deleted.id(),
                RailwayPatrolStatus.ACTIVE, 1L);
        RailwayPatrolRecord removedNpcPatrol = patrol(UUID.randomUUID(), deletedNpc2.id(), kept.id(),
                RailwayPatrolStatus.ACTIVE, 1L);
        RailwayPatrolRecord keptPatrol = patrol(UUID.randomUUID(), keptNpc.id(), kept.id(),
                RailwayPatrolStatus.ACTIVE, 1L);
        data.addRailwayPatrol(ownedPatrol);
        data.addRailwayPatrol(removedNpcPatrol);
        data.addRailwayPatrol(keptPatrol);

        data.remove(deleted.id());

        assertTrue(data.railwayInfrastructure(deletedInfra.id()).isEmpty());
        assertTrue(data.railwayInfrastructure(deletedInfra2.id()).isEmpty());
        assertTrue(data.railwayInfrastructure(keptInfra.id()).isPresent());
        assertTrue(data.railwayIncident(ownedIncident.id()).isEmpty());
        assertTrue(data.railwayIncident(referencingIncident.id()).isEmpty());
        assertTrue(data.railwayIncident(keptIncident.id()).isPresent());
        assertTrue(data.railwayMaintenance(ownedMaintenance.id()).isEmpty());
        assertTrue(data.railwayMaintenance(referencingMaintenance.id()).isEmpty());
        assertTrue(data.railwayMaintenance(keptMaintenance.id()).isPresent());
        assertTrue(data.railwayPatrol(ownedPatrol.id()).isEmpty());
        assertTrue(data.railwayPatrol(removedNpcPatrol.id()).isEmpty());
        assertTrue(data.railwayPatrol(keptPatrol.id()).isPresent());
        assertEquals(1, data.railwayStationVisits().size());
        assertEquals(visits.get(2), data.railwayStationVisits().getFirst());
    }

    // --- Lookup helpers -------------------------------------------------------------------

    @Test
    void maintenanceByProjectAndPatrolByNpcAreDeterministic() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement("Lookup");
        data.add(town);
        NpcRecord resident = npc(town.id(), "Guard");
        data.addNpc(resident);
        RailwayInfrastructureRecord infra = infrastructure(UUID.randomUUID(), town.id(),
                RailwayInfrastructureStatus.OPERATIONAL, 1L);
        data.addRailwayInfrastructure(infra);
        UUID projectId = UUID.randomUUID();
        RailwayMaintenanceRecord terminal = maintenanceForProject(id("maintenance:z"), infra.id(),
                town.id(), projectId, RailwayMaintenanceStatus.COMPLETED, 5L);
        RailwayMaintenanceRecord active = maintenanceForProject(id("maintenance:y"), infra.id(),
                town.id(), projectId, RailwayMaintenanceStatus.IN_PROGRESS, 6L);
        data.addRailwayMaintenance(terminal);
        data.addRailwayMaintenance(active);
        assertEquals(active, data.railwayMaintenanceByProject(projectId).orElseThrow(),
                "non-terminal record is preferred over lowest id");
        assertEquals(2, data.railwayMaintenancesForInfrastructure(infra.id()).size());
        assertTrue(data.railwayMaintenanceByProject(UUID.randomUUID()).isEmpty());
        assertTrue(data.railwayMaintenanceByProject(null).isEmpty());
        assertTrue(data.railwayMaintenancesForInfrastructure(null).isEmpty());

        RailwayPatrolRecord released = patrol(id("patrol:a"), resident.id(), town.id(),
                RailwayPatrolStatus.RELEASED, 2L);
        RailwayPatrolRecord activePatrol = patrol(id("patrol:z"), resident.id(), town.id(),
                RailwayPatrolStatus.ACTIVE, 3L);
        data.addRailwayPatrol(released);
        data.addRailwayPatrol(activePatrol);
        assertEquals(activePatrol, data.railwayPatrolForNpc(resident.id()).orElseThrow(),
                "ACTIVE patrol is preferred");
        assertTrue(data.railwayPatrolForNpc(UUID.randomUUID()).isEmpty());
        assertTrue(data.railwayPatrolForNpc(null).isEmpty());
        assertNotNull(data.railwayPatrols());
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.logistics.WaypointService;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/** Registers and validates associations between New Frontiers waypoints and real Create stations. */
public final class RailwayStationService {
    private final NewFrontiersWorldData data;
    private final CreateRailwayAdapter adapter;
    private final WaypointService waypoints;

    public RailwayStationService(NewFrontiersWorldData data, CreateRailwayAdapter adapter,
            WaypointService waypoints) {
        this.data = Objects.requireNonNull(data, "data");
        this.adapter = Objects.requireNonNull(adapter, "adapter");
        this.waypoints = Objects.requireNonNull(waypoints, "waypoints");
    }

    public RailwayStation register(UUID settlementId, UUID waypointId, UUID createStationId,
            RailwayStationRole role, long tick) throws SettlementDataException {
        SettlementRecord settlement = data.get(settlementId)
                .orElseThrow(() -> new SettlementDataException("unknown settlement: " + settlementId));
        Waypoint waypoint = data.waypoint(waypointId)
                .orElseThrow(() -> new SettlementDataException("unknown waypoint: " + waypointId));
        if (!waypoint.settlementId().equals(settlementId)) {
            throw new SettlementDataException("waypoint does not belong to settlement " + settlementId);
        }
        if (!adapter.available()) {
            throw new SettlementDataException("Create railway integration is unavailable");
        }
        CreateRailwayAdapter.StationSnapshot station = adapter.station(createStationId)
                .orElseThrow(() -> new SettlementDataException("real Create station not found: "
                        + createStationId));
        if (!station.dimension().equals(waypoint.dimension())
                || !station.position().equals(waypoint.position())) {
            throw new SettlementDataException("Create station location does not match the waypoint");
        }
        if (data.railwayStations().stream()
                .anyMatch(existing -> existing.createStationId().equals(createStationId))) {
            throw new SettlementDataException("Create station is already associated");
        }
        if (data.railwayStations().stream()
                .anyMatch(existing -> existing.waypointId().equals(waypointId))) {
            throw new SettlementDataException("waypoint is already associated with a railway station");
        }
        RailwayStation record = new RailwayStation(UUID.randomUUID(), settlementId, waypointId,
                createStationId, station.dimension(), station.position(), role, RailwayStationStatus.VALID,
                tick, tick, "Create station " + station.name() + " validated");
        data.addRailwayStation(record);
        return record;
    }

    public RailwayStation validate(UUID associationId, long tick) throws SettlementDataException {
        RailwayStation station = data.railwayStation(associationId)
                .orElseThrow(() -> new SettlementDataException("unknown railway station association: "
                        + associationId));
        Optional<CreateRailwayAdapter.StationSnapshot> live = adapter.station(station.createStationId());
        Optional<Waypoint> waypoint = data.waypoint(station.waypointId());
        if (live.isEmpty() || waypoint.isEmpty()
                || !live.get().dimension().equals(station.dimension())
                || !live.get().position().equals(station.position())) {
            RailwayStation invalid = station.withValidation(RailwayStationStatus.INVALID, tick,
                    "real Create station is missing, moved or no longer resolvable");
            data.updateRailwayStation(invalid);
            return invalid;
        }
        RailwayStation valid = station.withValidation(RailwayStationStatus.VALID, tick,
                "real Create station validated");
        data.updateRailwayStation(valid);
        return valid;
    }

    public RailwayStation unregister(UUID associationId) throws SettlementDataException {
        RailwayStation station = data.railwayStation(associationId)
                .orElseThrow(() -> new SettlementDataException("unknown railway station association: "
                        + associationId));
        boolean referenced = data.railwayAssignments().stream()
                .filter(assignment -> !assignment.status().isTerminal())
                .anyMatch(assignment -> assignment.sourceStationId().equals(associationId)
                        || assignment.destinationStationId().equals(associationId))
                || data.cargoManifests().stream()
                        .filter(manifest -> !manifest.state().isTerminal())
                        .anyMatch(manifest -> manifest.sourceStationId().equals(associationId)
                                || manifest.destinationStationId().equals(associationId));
        if (referenced) {
            throw new SettlementDataException("railway station is referenced by an assignment or manifest");
        }
        data.removeRailwayStation(associationId);
        return station;
    }

    public Optional<RailwayStation> get(UUID id) {
        return data.railwayStation(id);
    }

    public List<RailwayStation> list() {
        return data.railwayStations().stream()
                .sorted(Comparator.comparing(station -> station.id().toString()))
                .toList();
    }

    public List<RailwayStation> forSettlement(UUID settlementId) {
        return data.railwayStations().stream()
                .filter(station -> station.settlementId().equals(settlementId))
                .sorted(Comparator.comparing(station -> station.id().toString()))
                .toList();
    }

    public Optional<RailwayStation> byWaypoint(UUID waypointId, RailwayStationRole role) {
        if (waypointId == null) {
            return Optional.empty();
        }
        return data.railwayStations().stream()
                .filter(station -> station.waypointId().equals(waypointId))
                .filter(station -> station.status() == RailwayStationStatus.VALID)
                .filter(station -> role == null || role == RailwayStationRole.BOTH
                        || (role == RailwayStationRole.SOURCE && station.role().canSource())
                        || (role == RailwayStationRole.DESTINATION && station.role().canDestination()))
                .findFirst();
    }

    public Optional<CreateRailwayAdapter.StationSnapshot> liveStation(RailwayStation station) {
        return adapter.station(station.createStationId());
    }

    public CreateRailwayAdapter adapter() {
        return adapter;
    }

    public NewFrontiersWorldData data() {
        return data;
    }

    public WaypointService waypoints() {
        return waypoints;
    }

    public ResourceKey<Level> dimension(RailwayStation station) {
        return station.dimension();
    }

    public BlockPos position(RailwayStation station) {
        return station.position();
    }
}

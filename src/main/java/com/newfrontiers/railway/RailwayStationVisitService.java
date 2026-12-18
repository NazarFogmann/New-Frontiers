// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.settlement.SettlementDataException;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/**
 * Server-side station visit observation.
 *
 * <p>Arrivals come from Create itself: a station snapshot reports the train currently present at the
 * station. Departures are the moment that report disappears while the train is still real and the
 * station chunk is loaded. Neither event is inferred from a schedule, a timer or a predicted path.</p>
 *
 * <p>Unloaded data defers instead of being read as absence: when a station or the train's leading
 * point is unavailable the open visit is left open and no departure is invented.</p>
 */
public final class RailwayStationVisitService {
    private static final int MAX_VISITS = 4096;
    private final NewFrontiersWorldData data;
    private final CreateRailwayAdapter adapter;
    private final RailwayStationVisitRecorder recorder;
    private final MinecraftServer server;

    public RailwayStationVisitService(NewFrontiersWorldData data, CreateRailwayAdapter adapter,
            RailwayStationVisitRecorder recorder, MinecraftServer server) {
        if (data == null || adapter == null || recorder == null) {
            throw new IllegalArgumentException("station visit dependencies are required");
        }
        this.data = data;
        this.adapter = adapter;
        this.recorder = recorder;
        this.server = server;
        for (RailwayStationVisitRecorder.Visit visit : data.railwayStationVisits()) {
            recorder.restore(visit);
        }
    }

    /**
     * One observation pass. Returns true when the recorder changed and its snapshot was persisted.
     */
    public boolean poll(long tick) throws SettlementDataException {
        boolean pruned = false;
        java.util.Set<UUID> currentStationIds = new java.util.HashSet<>();
        for (RailwayStation association : data.railwayStations()) {
            currentStationIds.add(association.createStationId());
        }
        pruned = recorder.retainStations(currentStationIds) > 0;
        if (recorder.trimClosed(MAX_VISITS) > 0) {
            pruned = true;
        }
        List<CreateRailwayAdapter.StationSnapshot> live = adapter.stations();
        if (live.isEmpty()) {
            // No Create graph is loaded: absence must not be read as a departure.
            if (pruned) {
                data.setRailwayStationVisits(recorder.all());
            }
            return pruned;
        }
        Map<UUID, CreateRailwayAdapter.StationSnapshot> byStation = new HashMap<>();
        Map<UUID, UUID> presentTrain = new HashMap<>();
        for (CreateRailwayAdapter.StationSnapshot station : live) {
            byStation.put(station.id(), station);
            if (station.presentTrainId() != null) {
                presentTrain.put(station.id(), station.presentTrainId());
            }
        }

        boolean changed = pruned;
        int before = recorder.all().size();
        for (CreateRailwayAdapter.StationSnapshot station : live) {
            if (!currentStationIds.contains(station.id())) {
                continue;
            }
            UUID trainId = station.presentTrainId();
            if (trainId == null || !chunkLoaded(station.dimension(), station.position())) {
                continue;
            }
            if (adapter.train(trainId).isEmpty()) {
                continue;
            }
            recorder.arrive(trainId, station.id(), journeyFor(trainId), tick);
        }
        if (recorder.all().size() != before) {
            changed = true;
        }

        for (RailwayStationVisitRecorder.Visit visit : recorder.openVisits()) {
            if (visit.trainId().equals(presentTrain.get(visit.stationId()))) {
                continue;
            }
            CreateRailwayAdapter.StationSnapshot station = byStation.get(visit.stationId());
            if (station == null || !chunkLoaded(station.dimension(), station.position())) {
                continue;
            }
            if (adapter.train(visit.trainId()).isEmpty()) {
                // The real train is gone: drop the open visit without inventing a departure.
                recorder.forget(visit.trainId());
                changed = true;
                continue;
            }
            BlockPos position = adapter.trainPosition(visit.trainId());
            CreateRailwayAdapter.EdgeSnapshot edge = adapter.trainLeadingEdge(visit.trainId())
                    .orElse(null);
            if (recorder.depart(visit.trainId(), visit.stationId(), tick, position,
                    edge == null ? null : edge.from(), edge == null ? null : edge.to())
                    .isPresent()) {
                changed = true;
            }
        }

        if (changed) {
            data.setRailwayStationVisits(recorder.all());
        }
        return changed;
    }

    /** The journey a visit belongs to: the train's live non-terminal assignment, else a stable
     * synthetic journey derived from the train id so an idle train does not create a new journey on
     * every poll or restart.
     */
    private UUID journeyFor(UUID trainId) {
        return data.railwayAssignments().stream()
                .filter(assignment -> trainId.equals(assignment.trainId()))
                .filter(assignment -> !assignment.status().isTerminal())
                .max(Comparator.comparingLong(RailwayAssignment::updatedTick)
                        .thenComparing(assignment -> assignment.id().toString()))
                .map(RailwayAssignment::id)
                .orElseGet(() -> UUID.nameUUIDFromBytes(
                        ("nf-railway-idle:" + trainId).getBytes(StandardCharsets.UTF_8)));
    }

    private boolean chunkLoaded(net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension,
            BlockPos position) {
        if (server == null || dimension == null || position == null) {
            return false;
        }
        ServerLevel level = server.getLevel(dimension);
        return level != null && level.isLoaded(position);
    }

    public RailwayStationVisitRecorder recorder() {
        return recorder;
    }
}

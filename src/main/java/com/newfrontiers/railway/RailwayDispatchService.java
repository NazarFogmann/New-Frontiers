// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.logistics.LogisticsRequest;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** Creates bounded railway assignments and advances them from real train/cargo observations. */
public final class RailwayDispatchService {
    private final NewFrontiersWorldData data;
    private final CreateRailwayAdapter adapter;
    private final RailwayRouteService routes;
    private final RailwayCargoService cargo;
    private final RailwayTrainService trains;
    private final RailwayDeliveryVerifier verifier;
    private final RailwayTariffService tariffs;

    public RailwayDispatchService(NewFrontiersWorldData data, CreateRailwayAdapter adapter,
            RailwayRouteService routes, RailwayCargoService cargo, RailwayTrainService trains,
            RailwayDeliveryVerifier verifier, RailwayTariffService tariffs) {
        this.data = Objects.requireNonNull(data, "data");
        this.adapter = Objects.requireNonNull(adapter, "adapter");
        this.routes = Objects.requireNonNull(routes, "routes");
        this.cargo = Objects.requireNonNull(cargo, "cargo");
        this.trains = Objects.requireNonNull(trains, "trains");
        this.verifier = Objects.requireNonNull(verifier, "verifier");
        this.tariffs = Objects.requireNonNull(tariffs, "tariffs");
    }

    public RailwayAssignment create(UUID requestId, long tick) throws SettlementDataException {
        LogisticsRequest request = data.logisticsRequest(requestId)
                .orElseThrow(() -> new SettlementDataException("unknown logistics request: " + requestId));
        if (request.isTerminal()) {
            throw new SettlementDataException("logistics request is already " + request.status());
        }
        RailwayRouteService.Assessment assessment = routes.assess(requestId);
        if (!assessment.feasible() || !assessment.trainReady()) {
            throw new SettlementDataException("railway dispatch prerequisites are not ready: "
                    + assessment.reason());
        }
        CargoManifest manifest = data.cargoManifests().stream()
                .filter(candidate -> candidate.requestId().equals(requestId))
                .filter(candidate -> candidate.state() == RailwayCargoState.RESERVED
                        || candidate.state() == RailwayCargoState.LOADING
                        || candidate.state() == RailwayCargoState.LOADED
                        || candidate.state() == RailwayCargoState.PARTIALLY_LOADED)
                .sorted(Comparator.comparing(CargoManifest::createdTick).reversed())
                .findFirst().orElseThrow(() -> new SettlementDataException(
                        "stage physical cargo for this request before dispensing"));
        if (!manifest.sourceStationId().equals(assessment.sourceStationId())
                || !manifest.destinationStationId().equals(assessment.destinationStationId())) {
            throw new SettlementDataException("manifest stations do not match the validated route");
        }
        RailwayStation destination = data.railwayStation(manifest.destinationStationId())
                .orElseThrow(() -> new SettlementDataException("destination station is missing"));
        RailwayStation source = data.railwayStation(manifest.sourceStationId())
                .orElseThrow(() -> new SettlementDataException("source station is missing"));
        CreateRailwayAdapter.StationSnapshot destinationLive = adapter.station(destination.createStationId())
                .orElseThrow(() -> new SettlementDataException("destination Create station is unavailable"));
        CreateRailwayAdapter.StationSnapshot sourceLive = adapter.station(source.createStationId())
                .orElseThrow(() -> new SettlementDataException("source Create station is unavailable"));
        if (!adapter.canApproachStation(assessment.trainId(), destinationLive.id())) {
            throw new SettlementDataException("live Create graph: the selected train cannot reach "
                    + destinationLive.name() + " through its approach side; dispatch refused");
        }

        int distanceBlocks = adapter.routeDistanceBlocks(assessment.trainId(), destinationLive.id());
        if (distanceBlocks < 0) {
            throw new SettlementDataException(
                    "live Create route distance is unavailable; dispatch refused");
        }
        if (data.get(payerSettlementId(request)).isEmpty()) {
            throw new SettlementDataException("dispatch requester is not a known settlement");
        }
        UUID assignmentId = UUID.randomUUID();
        RailwayTariffReservation tariff = tariffs.reserve(requestId, assignmentId,
                payerSettlementId(request), destination.settlementId(), distanceBlocks,
                manifest.requestedQuantity(), tick);
        try {
            return completeDispatch(request, manifest, source, destination, assessment,
                    destinationLive, sourceLive, assignmentId, tariff, tick);
        } catch (SettlementDataException | RuntimeException e) {
            try {
                tariffs.release(tariff.id(), tick, "dispatch failed before completion: "
                        + e.getMessage());
            } catch (SettlementDataException ignored) {
                // the reservation stays open; reconcile releases it once the assignment is absent
            }
            throw e;
        }
    }

    private UUID payerSettlementId(LogisticsRequest request) throws SettlementDataException {
        String raw = request.requesterId() == null ? "" : request.requesterId().trim();
        String value = raw.startsWith("settlement:")
                ? raw.substring("settlement:".length()) : raw;
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            throw new SettlementDataException("dispatch requester is not a settlement id: " + raw);
        }
    }

    private RailwayAssignment completeDispatch(LogisticsRequest request, CargoManifest manifest,            RailwayStation source, RailwayStation destination,
            RailwayRouteService.Assessment assessment,
            CreateRailwayAdapter.StationSnapshot destinationLive,
            CreateRailwayAdapter.StationSnapshot sourceLive, UUID assignmentId,
            RailwayTariffReservation tariff, long tick) throws SettlementDataException {
        adapter.runMailTransfer(sourceLive.id());
        data.updateCargoManifest(manifest.withTrain(assessment.trainId(), tick,
                "physical package observed on the selected real Create train"));
        CargoManifest loaded = cargo.poll(manifest.id(), tick);
        if (loaded.loadedQuantity() < manifest.requestedQuantity()) {
            throw new SettlementDataException("cargo is not physically loaded on the train yet; observed "
                    + loaded.loadedQuantity() + "/" + manifest.requestedQuantity());
        }
        LogisticsRequest liveRequest = data.logisticsRequest(request.id())
                .orElseThrow(() -> new SettlementDataException("logistics request disappeared"));
        if (liveRequest.status() == com.newfrontiers.logistics.LogisticsStatus.PENDING) {
            com.newfrontiers.logistics.RouteSnapshot snapshot =
                    new com.newfrontiers.logistics.RouteSnapshot(
                            List.of(liveRequest.sourceWaypoint(), liveRequest.destinationWaypoint()),
                            List.of(manifest.sourceStationId()), 0.0, 0L, true,
                            java.util.Set.of(com.newfrontiers.logistics.TransportModes.RAIL),
                            java.util.Set.of());
            liveRequest = liveRequest.planned(snapshot, tick,
                    "physical railway route, stations and train assessed");
        }
        if (liveRequest.status() == com.newfrontiers.logistics.LogisticsStatus.ROUTE_AVAILABLE
                || liveRequest.status() == com.newfrontiers.logistics.LogisticsStatus.WAITING_FOR_CAPACITY) {
            liveRequest = liveRequest.withStatus(
                    com.newfrontiers.logistics.LogisticsStatus.IN_TRANSIT, tick,
                    "physical railway dispatch started");
        }
        data.updateLogisticsRequest(liveRequest);
        trains.applyDestination(assessment.trainId(), destinationLive.name(), tick);
        CargoManifest inTransit = loaded.withTrain(assessment.trainId(), tick,
                        "physical package loaded on real Create train")
                .withState(RailwayCargoState.IN_TRANSIT, tick, "real train schedule installed");
        data.updateCargoManifest(inTransit);

        RailwayAssignment assignment = new RailwayAssignment(assignmentId, request.id(),
                assessment.trainId(), assessment.sourceStationId(), assessment.destinationStationId(),
                inTransit.id(), RailwayAssignmentStatus.SCHEDULE_PENDING, tick, tick,
                "real Create schedule installed");
        data.addRailwayAssignment(assignment);
        RailwayAssignment inTransitAssignment = assignment.withStatus(RailwayAssignmentStatus.IN_TRANSIT,
                tick, "real train in transit");
        data.updateRailwayAssignment(inTransitAssignment);
        return inTransitAssignment;
    }

    public RailwayAssignment poll(UUID assignmentId, long tick) throws SettlementDataException {
        RailwayAssignment assignment = data.railwayAssignment(assignmentId)
                .orElseThrow(() -> new SettlementDataException("unknown railway assignment: " + assignmentId));
        if (assignment.status().isTerminal()) {
            return assignment;
        }
        CargoManifest manifest = data.cargoManifest(assignment.manifestId())
                .orElseThrow(() -> new SettlementDataException("assignment manifest is missing"));
        if (assignment.trainId() != null
                && adapter.train(assignment.trainId()).isEmpty()) {
            RailwayAssignment recovery = assignment.status().canTransitionTo(
                    RailwayAssignmentStatus.RECOVERY_REQUIRED)
                    ? assignment.withStatus(RailwayAssignmentStatus.RECOVERY_REQUIRED, tick,
                            "real Create train disappeared")
                    : assignment;
            data.updateRailwayAssignment(recovery);
            return recovery;
        }
        cargo.poll(manifest.id(), tick);
        if (assignment.trainId() != null) {
            RailwayStation destination = data.railwayStation(assignment.destinationStationId())
                    .orElse(null);
            if (destination != null
                    && adapter.trainAtStation(assignment.trainId(), destination.createStationId())) {
                adapter.runMailTransfer(destination.createStationId());
                RailwayAssignment ready = assignment.status().canTransitionTo(
                        RailwayAssignmentStatus.ARRIVAL_PENDING_VERIFICATION)
                        ? assignment.withStatus(RailwayAssignmentStatus.ARRIVAL_PENDING_VERIFICATION, tick,
                                "real train present at destination station")
                        : assignment;
                data.updateRailwayAssignment(ready);
                verifier.verify(assignment.id(), tick);
                return data.railwayAssignment(assignment.id()).orElse(ready);
            }
        }
        return assignment;
    }

    public RailwayAssignment cancel(UUID assignmentId, long tick) throws SettlementDataException {
        RailwayAssignment assignment = data.railwayAssignment(assignmentId)
                .orElseThrow(() -> new SettlementDataException("unknown railway assignment: " + assignmentId));
        if (assignment.status().isTerminal()) {
            throw new SettlementDataException("assignment is already " + assignment.status());
        }
        RailwayAssignment cancelled = assignment.withStatus(RailwayAssignmentStatus.CANCELLED, tick,
                "cancelled by command; physical packages are not duplicated");
        data.updateRailwayAssignment(cancelled);
        tariffs.forAssignment(assignmentId).ifPresent(reservation -> {
            try {
                tariffs.release(reservation.id(), tick, "dispatch cancelled");
            } catch (SettlementDataException ignored) {
                // reconcile releases the open reservation on the next poll
            }
        });
        if (assignment.trainId() != null) {
            try {
                trains.release(assignment.trainId(), tick);
            } catch (SettlementDataException ignored) {
                // the train may have an external schedule change or another assignment; preserve its state
            }
        }
        return cancelled;
    }

    public Optional<RailwayAssignment> get(UUID id) {
        return data.railwayAssignment(id);
    }

    public List<RailwayAssignment> list() {
        return data.railwayAssignments().stream()
                .sorted(Comparator.comparing(assignment -> assignment.id().toString()))
                .toList();
    }
}

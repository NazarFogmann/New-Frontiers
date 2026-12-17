// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.logistics.LogisticsRequest;
import com.newfrontiers.logistics.LogisticsStatus;
import com.newfrontiers.logistics.RouteSnapshot;
import com.newfrontiers.logistics.TransportModes;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Creates bounded railway assignments and advances them from real train/cargo observations. */
public final class RailwayDispatchService {
    private static final Logger LOGGER = LoggerFactory.getLogger(RailwayDispatchService.class);
    private static final int ORPHAN_RELEASE_LIMIT = 4;
    private final NewFrontiersWorldData data;
    private final CreateRailwayAdapter adapter;
    private final RailwayRouteService routes;
    private final RailwayCargoService cargo;
    private final RailwayTrainService trains;
    private final RailwayDeliveryVerifier verifier;
    private final RailwayTariffService tariffs;
    private String orphanTrainCursor = "";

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
        if (hasActiveAssignment(requestId)) {
            throw new SettlementDataException("logistics request already has an active railway assignment");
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
        UUID payerId = payerSettlementId(request);
        if (data.get(payerId).isEmpty()) {
            throw new SettlementDataException("dispatch requester is not a known settlement");
        }
        if (!data.isSettlementActive(payerId)) {
            throw new SettlementDataException("dispatch requester settlement is not active");
        }
        if (data.isEconomyQuarantined(payerId)) {
            throw new SettlementDataException("dispatch requester settlement economy is quarantined");
        }
        requireInfrastructureSafe(request, source, destination);
        UUID assignmentId = UUID.randomUUID();
        RailwayTariffReservation tariff = tariffs.reserve(requestId, assignmentId,
                payerId, destination.settlementId(), distanceBlocks,
                manifest.requestedQuantity(), tick);
        try {
            return completeDispatch(request, manifest, source, destination, assessment,
                    destinationLive, sourceLive, assignmentId, tariff, tick);
        } catch (SettlementDataException | RuntimeException e) {
            try {
                terminalizeFailure(assignmentId, tick, "dispatch failed: " + describe(e));
            } catch (SettlementDataException | RuntimeException cancelError) {
                LOGGER.error("Railway dispatch failure could not terminalize assignment {}: {}, state={}",
                        assignmentId, describe(cancelError), assignmentState(assignmentId));
            }
            try {
                tariffs.release(tariff.id(), tick, "dispatch failed before completion: "
                        + bounded(describe(e), 400));
            } catch (SettlementDataException | RuntimeException releaseError) {
                LOGGER.error("Railway tariff release failed after dispatch failure for reservation {}; "
                        + "reconcile will retry: {}", tariff.id(), describe(releaseError));
            }
            throw e;
        }
    }

    private boolean hasActiveAssignment(UUID requestId) {
        return data.railwayAssignments().stream()
                .filter(assignment -> assignment.requestId().equals(requestId))
                .anyMatch(assignment -> !assignment.status().isTerminal());
    }

    /**
     * Fails closed when monitored source/destination stations or the matching persisted operational
     * route segments are confirmed damaged/unavailable, have an open incident or active maintenance.
     * UNKNOWN/unloaded monitoring never blocks dispatch.
     */
    private void requireInfrastructureSafe(LogisticsRequest request, RailwayStation source,
            RailwayStation destination) throws SettlementDataException {
        Optional<String> restriction = RailwayInfrastructureService.dispatchRestriction(data,
                source == null ? null : source.id(), destination == null ? null : destination.id(),
                request == null ? null : request.sourceWaypoint(),
                request == null ? null : request.destinationWaypoint());
        if (restriction.isPresent()) {
            throw new SettlementDataException("railway infrastructure restriction: " + restriction.get());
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

    private RailwayAssignment completeDispatch(LogisticsRequest request, CargoManifest manifest,
            RailwayStation source, RailwayStation destination,
            RailwayRouteService.Assessment assessment,
            CreateRailwayAdapter.StationSnapshot destinationLive,
            CreateRailwayAdapter.StationSnapshot sourceLive, UUID assignmentId,
            RailwayTariffReservation tariff, long tick) throws SettlementDataException {
        RailwayTrain train = data.railwayTrain(assessment.trainId())
                .orElseThrow(() -> new SettlementDataException("selected train is not registered"));
        if (train.status() != RailwayTrainStatus.AVAILABLE) {
            throw new SettlementDataException("selected train is no longer available: " + train.status());
        }
        if (trains.hasActiveAssignment(assessment.trainId())) {
            throw new SettlementDataException("selected train is used by an active railway assignment");
        }
        CreateRailwayAdapter.TrainSnapshot liveTrain = adapter.train(assessment.trainId())
                .orElseThrow(() -> new SettlementDataException("selected real Create train is unavailable"));
        if (!liveTrain.hasConductor()) {
            throw new SettlementDataException("selected train has no present conductor");
        }
        if (!adapter.trainAtStation(assessment.trainId(), source.createStationId())) {
            throw new SettlementDataException("selected train is not present at the source station");
        }
        CargoManifest originalManifest = data.cargoManifest(manifest.id()).orElse(manifest);
        LogisticsRequest originalRequest = data.logisticsRequest(request.id())
                .orElseThrow(() -> new SettlementDataException("logistics request disappeared"));
        if (originalRequest.isTerminal()) {
            throw new SettlementDataException("logistics request is already " + originalRequest.status());
        }
        requireInfrastructureSafe(originalRequest, source, destination);
        LogisticsRequest preparedRequest = prepareRequest(originalRequest, originalManifest, tick);

        boolean manifestTouched = false;
        boolean requestTouched = false;
        boolean assignmentStored = false;
        boolean trainApplied = false;
        try {
            if (!adapter.runMailTransfer(sourceLive.id())) {
                throw new SettlementDataException("source Create station mail transfer failed");
            }
            manifestTouched = true;
            data.updateCargoManifest(originalManifest.withTrain(assessment.trainId(), tick,
                    "physical package observed on the selected real Create train"));
            CargoManifest loaded = cargo.poll(manifest.id(), tick);
            if (loaded.loadedQuantity() < originalManifest.requestedQuantity()) {
                throw new SettlementDataException("cargo is not physically loaded on the train yet; observed "
                        + loaded.loadedQuantity() + "/" + originalManifest.requestedQuantity());
            }
            requestTouched = true;
            data.updateLogisticsRequest(preparedRequest);
            // applyDestination rejects trains referenced by any active assignment, so the assignment
            // is persisted immediately after the schedule installs; any later failure is compensated.
            trains.applyDestination(assessment.trainId(), destinationLive.name(), tick);
            trainApplied = true;
            RailwayAssignment assignment = new RailwayAssignment(assignmentId, request.id(),
                    assessment.trainId(), assessment.sourceStationId(), assessment.destinationStationId(),
                    loaded.id(), RailwayAssignmentStatus.SCHEDULE_PENDING, tick, tick,
                    "real Create schedule installed");
            data.addRailwayAssignment(assignment);
            assignmentStored = true;
            CargoManifest inTransit = loaded.withTrain(assessment.trainId(), tick,
                            "physical package loaded on real Create train")
                    .withState(RailwayCargoState.IN_TRANSIT, tick, "real train schedule installed");
            data.updateCargoManifest(inTransit);
            RailwayAssignment inTransitAssignment = assignment.withStatus(RailwayAssignmentStatus.IN_TRANSIT,
                    tick, "real train in transit");
            data.updateRailwayAssignment(inTransitAssignment);
            return inTransitAssignment;
        } catch (SettlementDataException | RuntimeException e) {
            compensateDispatch(assignmentId, assessment.trainId(), originalManifest, originalRequest,
                    manifestTouched, requestTouched, assignmentStored, trainApplied, tick, e);
            throw e;
        }
    }

    private static LogisticsRequest prepareRequest(LogisticsRequest request, CargoManifest manifest, long tick)
            throws SettlementDataException {
        try {
            LogisticsRequest live = request;
            if (live.status() == LogisticsStatus.PENDING) {
                RouteSnapshot snapshot = new RouteSnapshot(
                        List.of(live.sourceWaypoint(), live.destinationWaypoint()),
                        List.of(manifest.sourceStationId()), 0.0, 0L, true,
                        Set.of(TransportModes.RAIL), Set.of());
                live = live.planned(snapshot, tick, "physical railway route, stations and train assessed");
            }
            if (live.status() == LogisticsStatus.ROUTE_AVAILABLE
                    || live.status() == LogisticsStatus.WAITING_FOR_CAPACITY) {
                live = live.withStatus(LogisticsStatus.IN_TRANSIT, tick,
                        "physical railway dispatch started");
            }
            return live;
        } catch (RuntimeException e) {
            throw new SettlementDataException("logistics request cannot enter transit: " + describe(e), e);
        }
    }

    private void compensateDispatch(UUID assignmentId, UUID trainId, CargoManifest originalManifest,
            LogisticsRequest originalRequest, boolean manifestTouched, boolean requestTouched,
            boolean assignmentStored, boolean trainApplied, long tick, Throwable cause) {
        String failure = "dispatch failed: " + describe(cause);
        if (assignmentStored) {
            try {
                terminalizeFailure(assignmentId, tick, failure);
            } catch (SettlementDataException | RuntimeException e) {
                LOGGER.error("Railway dispatch compensation could not mark assignment {} terminal; "
                        + "state={}: {}", assignmentId, assignmentState(assignmentId), describe(e), e);
                cause.addSuppressed(e);
            }
        }
        if (manifestTouched) {
            try {
                CargoManifest restored = originalManifest.withQuantities(
                        originalManifest.reservedQuantity(), originalManifest.loadedQuantity(),
                        originalManifest.deliveredQuantity(), tick,
                        bounded("dispatch failed; restored previous manifest state: " + failure, 512));
                data.updateCargoManifest(restored);
            } catch (SettlementDataException | RuntimeException e) {
                LOGGER.error("Railway dispatch compensation could not restore manifest {} for assignment {}; "
                        + "manifestState={}: {}", originalManifest.id(), assignmentId,
                        data.cargoManifest(originalManifest.id()).map(CargoManifest::state).orElse(null),
                        describe(e), e);
                cause.addSuppressed(e);
            }
        }
        if (requestTouched) {
            try {
                LogisticsRequest restored = originalRequest.withCounts(originalRequest.reservedQuantity(),
                        originalRequest.dispatchedQuantity(), originalRequest.deliveredQuantity(), tick,
                        bounded("dispatch failed; restored previous request state: " + failure, 256));
                data.updateLogisticsRequest(restored);
            } catch (SettlementDataException | RuntimeException e) {
                LOGGER.error("Railway dispatch compensation could not restore logistics request {} "
                        + "for assignment {}; requestState={}: {}", originalRequest.id(), assignmentId,
                        data.logisticsRequest(originalRequest.id()).map(LogisticsRequest::status).orElse(null),
                        describe(e), e);
                cause.addSuppressed(e);
            }
        }
        if (trainApplied) {
            try {
                trains.release(trainId, tick);
            } catch (SettlementDataException | RuntimeException e) {
                LOGGER.error("Railway dispatch compensation could not release train {} after assignment {} "
                        + "failure; orphan reconciliation will retry: {}", trainId, assignmentId, describe(e), e);
                cause.addSuppressed(e);
            }
        }
    }

    private void terminalizeFailure(UUID assignmentId, long tick, String message)
            throws SettlementDataException {
        RailwayAssignment current = data.railwayAssignment(assignmentId).orElse(null);
        if (current == null || current.status().isTerminal()) {
            return;
        }
        data.updateRailwayAssignment(terminalCancelled(current, tick, bounded(message, 512)));
    }

    private String assignmentState(UUID assignmentId) {
        return data.railwayAssignment(assignmentId)
                .map(assignment -> assignment.status().name())
                .orElse("absent");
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
            if (assignment.status() == RailwayAssignmentStatus.RECOVERY_REQUIRED
                    || !assignment.status().canTransitionTo(RailwayAssignmentStatus.RECOVERY_REQUIRED)) {
                return assignment;
            }
            RailwayAssignment recovery = assignment.withStatus(RailwayAssignmentStatus.RECOVERY_REQUIRED,
                    tick, "real Create train disappeared");
            data.updateRailwayAssignment(recovery);
            return recovery;
        }
        CargoManifest polled = cargo.poll(manifest.id(), tick);
        RailwayAssignment current = propagateManifestState(assignment, polled, tick);
        if (current.status().isTerminal()
                || polled.state() == RailwayCargoState.FAILED
                || polled.state() == RailwayCargoState.CANCELLED) {
            return current;
        }
        if (current.trainId() != null) {
            RailwayStation destination = data.railwayStation(current.destinationStationId())
                    .orElse(null);
            if (destination != null
                    && adapter.trainAtStation(current.trainId(), destination.createStationId())) {
                adapter.runMailTransfer(destination.createStationId());
                RailwayAssignment ready = current;
                if (current.status() != RailwayAssignmentStatus.ARRIVAL_PENDING_VERIFICATION
                        && current.status().canTransitionTo(
                                RailwayAssignmentStatus.ARRIVAL_PENDING_VERIFICATION)) {
                    ready = current.withStatus(RailwayAssignmentStatus.ARRIVAL_PENDING_VERIFICATION, tick,
                            "real train present at destination station");
                    data.updateRailwayAssignment(ready);
                }
                try {
                    verifier.verify(assignment.id(), tick);
                } catch (SettlementDataException | RuntimeException e) {
                    LOGGER.warn("Railway delivery verification failed for assignment {} at tick {}; "
                            + "the assignment remains retryable: {}", assignmentId, tick, describe(e));
                }
                return data.railwayAssignment(assignmentId).orElse(ready);
            }
        }
        return current;
    }

    private RailwayAssignment propagateManifestState(RailwayAssignment assignment, CargoManifest manifest,
            long tick) throws SettlementDataException {
        RailwayAssignmentStatus target = switch (manifest.state()) {
            case RECOVERY_REQUIRED -> RailwayAssignmentStatus.RECOVERY_REQUIRED;
            case FAILED -> RailwayAssignmentStatus.FAILED;
            case CANCELLED -> RailwayAssignmentStatus.CANCELLED;
            default -> null;
        };
        if (target == null || assignment.status() == target
                || assignment.status().isTerminal()) {
            return assignment;
        }
        if (!assignment.status().canTransitionTo(target)) {
            if ((target == RailwayAssignmentStatus.FAILED || target == RailwayAssignmentStatus.CANCELLED)
                    && assignment.status().canTransitionTo(RailwayAssignmentStatus.FAILED)) {
                target = RailwayAssignmentStatus.FAILED;
            } else {
                return assignment;
            }
        }
        String message = "manifest " + manifest.state().name().toLowerCase(java.util.Locale.ROOT)
                + ": " + manifest.message();
        RailwayAssignment updated = assignment.withStatus(target, tick, bounded(message, 512));
        data.updateRailwayAssignment(updated);
        return updated;
    }

    public RailwayAssignment cancel(UUID assignmentId, long tick) throws SettlementDataException {
        RailwayAssignment assignment = data.railwayAssignment(assignmentId)
                .orElseThrow(() -> new SettlementDataException("unknown railway assignment: " + assignmentId));
        if (assignment.status().isTerminal()) {
            throw new SettlementDataException("assignment is already " + assignment.status());
        }
        RailwayAssignment cancelled;
        try {
            cancelled = terminalCancelled(assignment, tick,
                    "cancelled by command; physical packages are not duplicated");
        } catch (IllegalStateException e) {
            throw new SettlementDataException("assignment cannot be cancelled: " + describe(e), e);
        }
        data.updateRailwayAssignment(cancelled);
        CargoManifest manifest = data.cargoManifest(assignment.manifestId()).orElse(null);
        int delivered = manifest == null ? 0 : manifest.deliveredQuantity();
        tariffs.forAssignment(assignmentId).ifPresent(reservation -> {
            try {
                if (delivered > 0) {
                    tariffs.settle(reservation.id(), delivered, tick);
                } else {
                    tariffs.release(reservation.id(), tick, "dispatch cancelled");
                }
            } catch (SettlementDataException | RuntimeException e) {
                LOGGER.error("Railway tariff settlement failed after cancel for assignment {}; "
                        + "reconcile will retry: {}", assignmentId, describe(e));
            }
        });
        try {
            terminalizeManifest(manifest, tick);
            terminalizeRequest(assignment.requestId(), manifest, tick);
        } finally {
            if (assignment.trainId() != null) {
                try {
                    trains.release(assignment.trainId(), tick);
                } catch (SettlementDataException | RuntimeException e) {
                    LOGGER.warn("Railway train release failed after cancel for assignment {}; "
                            + "orphan reconciliation will retry: {}", assignmentId, describe(e));
                }
            }
        }
        return cancelled;
    }

    private void terminalizeManifest(CargoManifest manifest, long tick) throws SettlementDataException {
        if (manifest == null) {
            return;
        }
        CargoManifest current = data.cargoManifest(manifest.id()).orElse(null);
        if (current == null || current.state().isTerminal()) {
            return;
        }
        String message = bounded("cancelled railway dispatch; physical package "
                + current.packageOrderId() + " at " + current.packageAddress()
                + " remains in the world: " + current.message(), 512);
        if (current.state().canTransitionTo(RailwayCargoState.FAILED)) {
            data.updateCargoManifest(current.withState(RailwayCargoState.FAILED, tick, message));
            return;
        }
        if (!current.state().canTransitionTo(RailwayCargoState.RECOVERY_REQUIRED)) {
            return;
        }
        CargoManifest recovery = current.withState(RailwayCargoState.RECOVERY_REQUIRED, tick, message);
        data.updateCargoManifest(recovery);
        if (recovery.state().canTransitionTo(RailwayCargoState.FAILED)) {
            data.updateCargoManifest(recovery.withState(RailwayCargoState.FAILED, tick, message));
        } else if (recovery.state().canTransitionTo(RailwayCargoState.CANCELLED)) {
            data.updateCargoManifest(recovery.withState(RailwayCargoState.CANCELLED, tick, message));
        }
    }

    private void terminalizeRequest(UUID requestId, CargoManifest manifest, long tick)
            throws SettlementDataException {
        LogisticsRequest request = data.logisticsRequest(requestId).orElse(null);
        if (request == null || request.isTerminal()) {
            return;
        }
        String message = bounded("cancelled railway dispatch; physical package "
                + (manifest == null ? "manifest" : "manifest " + manifest.id())
                + " and its items remain in the world", 256);
        LogisticsStatus target = request.status().canTransitionTo(LogisticsStatus.CANCELLED)
                ? LogisticsStatus.CANCELLED : LogisticsStatus.FAILED;
        try {
            data.updateLogisticsRequest(request.withStatus(target, tick, message));
        } catch (IllegalStateException e) {
            data.updateLogisticsRequest(request.withStatus(LogisticsStatus.FAILED, tick, message));
        }
    }

    /**
     * Bounded fair reconciliation of trains left ASSIGNED without any non-terminal assignment.
     * Uses a deterministic cursor so a persistently failing train cannot starve the others.
     */
    public int reconcileOrphanTrains(long tick) {
        Set<UUID> activeTrainIds = data.railwayAssignments().stream()
                .filter(assignment -> !assignment.status().isTerminal())
                .map(RailwayAssignment::trainId)
                .filter(Objects::nonNull)
                .collect(java.util.stream.Collectors.toSet());
        List<UUID> orphanIds = data.railwayTrains().stream()
                .filter(train -> train.status() == RailwayTrainStatus.ASSIGNED)
                .map(RailwayTrain::trainId)
                .filter(id -> !activeTrainIds.contains(id))
                .sorted(Comparator.comparing(UUID::toString))
                .toList();
        if (orphanIds.isEmpty()) {
            orphanTrainCursor = "";
            return 0;
        }
        List<UUID> batch = orphanBatch(orphanIds, orphanTrainCursor, ORPHAN_RELEASE_LIMIT);
        int released = 0;
        for (UUID trainId : batch) {
            try {
                trains.release(trainId, tick);
                released++;
            } catch (SettlementDataException | RuntimeException e) {
                LOGGER.error("Railway orphan train release failed for {}: {}",
                        trainId, describe(e), e);
            }
        }
        if (!batch.isEmpty()) {
            orphanTrainCursor = batch.getLast().toString();
        }
        return released;
    }

    private static List<UUID> orphanBatch(List<UUID> sortedIds, String cursor, int limit) {
        String after = cursor == null ? "" : cursor;
        List<UUID> batch = new java.util.ArrayList<>(Math.min(limit, sortedIds.size()));
        for (UUID id : sortedIds) {
            if (batch.size() >= limit) break;
            if (id.toString().compareTo(after) > 0) batch.add(id);
        }
        if (batch.size() < limit) {
            for (UUID id : sortedIds) {
                if (batch.size() >= limit) break;
                if (!batch.contains(id)) batch.add(id);
            }
        }
        return List.copyOf(batch);
    }

    private static RailwayAssignment terminalCancelled(RailwayAssignment assignment, long tick, String message) {
        RailwayAssignment current = assignment;
        if (!current.status().canTransitionTo(RailwayAssignmentStatus.CANCELLED)) {
            if (current.status().canTransitionTo(RailwayAssignmentStatus.RECOVERY_REQUIRED)) {
                current = current.withStatus(RailwayAssignmentStatus.RECOVERY_REQUIRED, tick, message);
            } else if (current.status().canTransitionTo(RailwayAssignmentStatus.FAILED)) {
                return current.withStatus(RailwayAssignmentStatus.FAILED, tick, message);
            } else {
                throw new IllegalStateException("assignment cannot be cancelled from " + current.status());
            }
        }
        return current.withStatus(RailwayAssignmentStatus.CANCELLED, tick, message);
    }

    private static String describe(Throwable error) {
        if (error == null) return "unknown error";
        String message = error.getMessage();
        return message == null || message.isBlank() ? error.getClass().getSimpleName() : message;
    }

    private static String bounded(String text, int max) {
        if (text == null) return "";
        String cleaned = text.replaceAll("\\p{Cntrl}", " ");
        return cleaned.length() <= max ? cleaned : cleaned.substring(0, max);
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

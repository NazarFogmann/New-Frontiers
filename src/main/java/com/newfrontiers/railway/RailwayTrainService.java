// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Registers real Create trains and manages reversible schedule ownership. */
public final class RailwayTrainService {
    private static final Logger LOGGER = LoggerFactory.getLogger(RailwayTrainService.class);
    private final NewFrontiersWorldData data;
    private final CreateRailwayAdapter adapter;

    public RailwayTrainService(NewFrontiersWorldData data, CreateRailwayAdapter adapter) {
        this.data = Objects.requireNonNull(data, "data");
        this.adapter = Objects.requireNonNull(adapter, "adapter");
    }

    public RailwayTrain register(UUID trainId, long tick) throws SettlementDataException {
        if (trainId == null) {
            throw new SettlementDataException("train id is required");
        }
        if (data.railwayTrain(trainId).isPresent()) {
            throw new SettlementDataException("train is already registered");
        }
        CreateRailwayAdapter.TrainSnapshot live = adapter.train(trainId)
                .orElseThrow(() -> new SettlementDataException("real Create train not found: " + trainId));
        CompoundTag original = adapter.scheduleTag(trainId);
        RailwayTrainStatus status = live.hasConductor() ? RailwayTrainStatus.AVAILABLE
                : RailwayTrainStatus.UNAVAILABLE;
        RailwayTrain train = new RailwayTrain(trainId, live.name(), status, false, original,
                new CompoundTag(), tick, tick, live.hasConductor()
                        ? "train registered; schedule snapshot captured"
                        : "train registered but has no present conductor");
        data.addRailwayTrain(train);
        return train;
    }

    /** True when a non-terminal assignment still references this train. */
    public boolean hasActiveAssignment(UUID trainId) {
        if (trainId == null) {
            return false;
        }
        return data.railwayAssignments().stream()
                .filter(assignment -> trainId.equals(assignment.trainId()))
                .anyMatch(assignment -> !assignment.status().isTerminal());
    }

    public RailwayTrain applyDestination(UUID trainId, String stationName, long tick)
            throws SettlementDataException {
        RailwayTrain train = data.railwayTrain(trainId)
                .orElseThrow(() -> new SettlementDataException("train is not registered"));
        if (hasActiveAssignment(trainId)) {
            throw new SettlementDataException("train is used by an active railway assignment");
        }
        CreateRailwayAdapter.TrainSnapshot live = adapter.train(trainId)
                .orElseThrow(() -> new SettlementDataException("real Create train is unavailable"));
        if (!live.hasConductor()) {
            throw new SettlementDataException("train has no present conductor; Create cannot execute the schedule");
        }
        if (train.status() != RailwayTrainStatus.AVAILABLE) {
            // A registered train whose conductor arrived later may still be marked UNAVAILABLE;
            // refresh it only when no ownership conflict is recorded. ASSIGNED or conflicted
            // trains are never hijacked.
            boolean staleUnavailable = train.status() == RailwayTrainStatus.UNAVAILABLE
                    && !train.scheduleOwned();
            if (!staleUnavailable) {
                throw new SettlementDataException("train is not available for a new assignment: " + train.status());
            }
        }
        CompoundTag current = adapter.scheduleTag(trainId);
        CompoundTag previous = current;
        CompoundTag original = train.originalSchedule();
        if (train.scheduleOwned()) {
            if (!sameTag(current, train.installedSchedule())) {
                RailwayTrain conflict = train.withStatus(RailwayTrainStatus.UNAVAILABLE, tick,
                        "schedule changed outside New Frontiers; ownership conflict");
                data.updateRailwayTrain(conflict);
                throw new SettlementDataException("train schedule changed outside New Frontiers; refusing to overwrite");
            }
            previous = train.installedSchedule();
        } else {
            original = current;
        }
        CreateRailwayAdapter.ScheduleApplyResult result = adapter.applyDestination(trainId, stationName);
        if (!result.applied()) {
            throw new SettlementDataException("Create rejected the schedule: " + result.message());
        }
        if (!adapter.startSchedule(trainId)) {
            CreateRailwayAdapter.ScheduleApplyResult restore = adapter.restoreSchedule(trainId, previous);
            String restoreSummary = (restore.applied() ? "restored" : "restore failed")
                    + " (" + restore.message() + ")";
            if (!restore.applied()) {
                LOGGER.error("Train {} schedule start failed and previous schedule restore failed: {}",
                        trainId, restore.message());
            }
            throw new SettlementDataException("Create could not start the installed schedule; "
                    + "the train may lack a valid path; previous schedule " + restoreSummary);
        }
        CompoundTag installed = adapter.scheduleTag(trainId);
        RailwayTrain assigned = train.withSchedule(true, original, installed, tick,
                        "destination schedule installed for " + stationName)
                .withStatus(RailwayTrainStatus.ASSIGNED, tick, "assigned to " + stationName);
        data.updateRailwayTrain(assigned);
        return assigned;
    }

    public RailwayTrain validate(UUID trainId, long tick) throws SettlementDataException {
        RailwayTrain train = data.railwayTrain(trainId)
                .orElseThrow(() -> new SettlementDataException("train is not registered"));
        Optional<CreateRailwayAdapter.TrainSnapshot> live = adapter.train(trainId);
        if (live.isEmpty()) {
            RailwayTrain unavailable = train.withStatus(RailwayTrainStatus.UNAVAILABLE, tick,
                    "real Create train no longer exists");
            data.updateRailwayTrain(unavailable);
            return unavailable;
        }
        if (train.scheduleOwned()
                && !sameTag(adapter.scheduleTag(trainId), train.installedSchedule())) {
            RailwayTrain conflict = train.withStatus(RailwayTrainStatus.UNAVAILABLE, tick,
                    "schedule changed outside New Frontiers");
            data.updateRailwayTrain(conflict);
            return conflict;
        }
        RailwayTrainStatus status = train.status() == RailwayTrainStatus.ASSIGNED
                ? RailwayTrainStatus.ASSIGNED
                : (live.get().hasConductor() ? RailwayTrainStatus.AVAILABLE : RailwayTrainStatus.UNAVAILABLE);
        RailwayTrain valid = train.withStatus(status, tick, "real Create train validated");
        data.updateRailwayTrain(valid);
        return valid;
    }

    public RailwayTrain release(UUID trainId, long tick) throws SettlementDataException {
        RailwayTrain train = data.railwayTrain(trainId)
                .orElseThrow(() -> new SettlementDataException("train is not registered"));
        boolean active = data.railwayAssignments().stream()
                .filter(assignment -> trainId.equals(assignment.trainId()))
                .anyMatch(assignment -> !assignment.status().isTerminal());
        if (active) {
            throw new SettlementDataException("train is used by an active railway assignment");
        }
        if (train.scheduleOwned()) {
            CompoundTag current = adapter.scheduleTag(trainId);
            if (!sameTag(current, train.installedSchedule())) {
                RailwayTrain conflict = train.withStatus(RailwayTrainStatus.UNAVAILABLE, tick,
                        "schedule changed outside New Frontiers; refusing to restore");
                data.updateRailwayTrain(conflict);
                throw new SettlementDataException(
                        "schedule changed outside New Frontiers; restore refused to protect player data");
            }
            CreateRailwayAdapter.ScheduleApplyResult restored;
            try {
                restored = adapter.restoreSchedule(trainId, train.originalSchedule());
            } catch (RuntimeException e) {
                markRestoreRetryable(train, tick, e.getMessage(), e);
                throw e;
            }
            if (!restored.applied()) {
                markRestoreRetryable(train, tick, restored.message(), null);
                throw new SettlementDataException("schedule restoration failed: " + restored.message());
            }
        }
        boolean present = adapter.train(trainId).isPresent();
        boolean usable = adapter.train(trainId)
                .map(CreateRailwayAdapter.TrainSnapshot::hasConductor)
                .orElse(false);
        if (!present) {
            // The real Create train is gone; a registration without a train would be a phantom.
            data.removeRailwayTrain(trainId);
            return train.withStatus(RailwayTrainStatus.UNAVAILABLE, tick,
                    "released; real Create train no longer exists");
        }
        RailwayTrain released = train.released(usable ? RailwayTrainStatus.AVAILABLE
                : RailwayTrainStatus.UNAVAILABLE, tick, usable
                ? "released; available for a new assignment"
                : "released; no conductor present");
        data.updateRailwayTrain(released);
        return released;
    }

    /** Summary of a bounded discovery pass. */
    public record Discovery(int registered, int alreadyRegistered, int failed) {
    }

    /**
     * Registers every real Create train that New Frontiers does not yet know about. Idempotent: a
     * second pass registers nothing because each train is looked up by its stable Create UUID.
     */
    public Discovery discoverAndRegister(long tick) {
        int registered = 0;
        int already = 0;
        int failed = 0;
        for (CreateRailwayAdapter.TrainSnapshot snapshot : adapter.trains()) {
            if (data.railwayTrain(snapshot.id()).isPresent()) {
                already++;
                continue;
            }
            try {
                register(snapshot.id(), tick);
                registered++;
            } catch (SettlementDataException e) {
                failed++;
            }
        }
        return new Discovery(registered, already, failed);
    }

    public RailwayTrain markAssigned(UUID trainId, long tick, String message)
            throws SettlementDataException {
        RailwayTrain train = data.railwayTrain(trainId)
                .orElseThrow(() -> new SettlementDataException("train is not registered"));
        RailwayTrain assigned = train.withStatus(RailwayTrainStatus.ASSIGNED, tick, message);
        data.updateRailwayTrain(assigned);
        return assigned;
    }

    public RailwayTrain markAvailable(UUID trainId, long tick, String message)
            throws SettlementDataException {
        RailwayTrain train = data.railwayTrain(trainId)
                .orElseThrow(() -> new SettlementDataException("train is not registered"));
        if (hasActiveAssignment(trainId)) {
            throw new SettlementDataException("train is used by an active railway assignment");
        }
        RailwayTrain available = train.withStatus(RailwayTrainStatus.AVAILABLE, tick, message);
        data.updateRailwayTrain(available);
        return available;
    }

    private void markRestoreRetryable(RailwayTrain train, long tick, String reason, Throwable cause) {
        try {
            RailwayTrain failed = train.withStatus(RailwayTrainStatus.ASSIGNED, tick,
                    "schedule restoration failed; orphan reconciliation will retry: "
                            + (reason == null || reason.isBlank() ? "unknown error" : reason));
            data.updateRailwayTrain(failed);
        } catch (SettlementDataException | RuntimeException rollback) {
            if (cause != null) {
                cause.addSuppressed(rollback);
            }
            LOGGER.error("Train {} schedule restore failure could not be persisted; "
                    + "state remains retryable: {}", train.trainId(), rollback.getMessage());
        }
    }

    private static boolean sameTag(CompoundTag a, CompoundTag b) {
        CompoundTag left = a == null ? new CompoundTag() : a;
        CompoundTag right = b == null ? new CompoundTag() : b;
        return left.equals(right);
    }

    public Optional<RailwayTrain> get(UUID trainId) {
        return data.railwayTrain(trainId);
    }

    public List<RailwayTrain> list() {
        return data.railwayTrains().stream()
                .sorted(Comparator.comparing(train -> train.trainId().toString()))
                .toList();
    }

    public List<RailwayTrain> available() {
        return data.railwayTrains().stream()
                .filter(train -> train.status() == RailwayTrainStatus.AVAILABLE)
                .sorted(Comparator.comparing(train -> train.trainId().toString()))
                .toList();
    }
}

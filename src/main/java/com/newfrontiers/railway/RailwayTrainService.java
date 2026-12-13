package com.newfrontiers.railway;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;

/** Registers real Create trains and manages reversible schedule ownership. */
public final class RailwayTrainService {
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

    public RailwayTrain applyDestination(UUID trainId, String stationName, long tick)
            throws SettlementDataException {
        RailwayTrain train = data.railwayTrain(trainId)
                .orElseThrow(() -> new SettlementDataException("train is not registered"));
        CreateRailwayAdapter.TrainSnapshot live = adapter.train(trainId)
                .orElseThrow(() -> new SettlementDataException("real Create train is unavailable"));
        if (!live.hasConductor()) {
            throw new SettlementDataException("train has no present conductor; Create cannot execute the schedule");
        }
        CompoundTag current = adapter.scheduleTag(trainId);
        CompoundTag original = train.originalSchedule();
        if (train.scheduleOwned()) {
            if (!sameTag(current, train.installedSchedule())) {
                RailwayTrain conflict = train.withStatus(RailwayTrainStatus.UNAVAILABLE, tick,
                        "schedule changed outside New Frontiers; ownership conflict");
                data.updateRailwayTrain(conflict);
                throw new SettlementDataException("train schedule changed outside New Frontiers; refusing to overwrite");
            }
        } else {
            original = current;
        }
        CreateRailwayAdapter.ScheduleApplyResult result = adapter.applyDestination(trainId, stationName);
        if (!result.applied()) {
            throw new SettlementDataException("Create rejected the schedule: " + result.message());
        }
        if (!adapter.startSchedule(trainId)) {
            throw new SettlementDataException(
                    "Create could not start the installed schedule; the train may lack a valid path");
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
            CreateRailwayAdapter.ScheduleApplyResult restored = adapter.restoreSchedule(trainId,
                    train.originalSchedule());
            if (!restored.applied()) {
                RailwayTrain failed = train.withStatus(RailwayTrainStatus.UNAVAILABLE, tick,
                        "schedule restoration failed: " + restored.message());
                data.updateRailwayTrain(failed);
                throw new SettlementDataException("schedule restoration failed: " + restored.message());
            }
        }
        data.removeRailwayTrain(trainId);
        return train;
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
        RailwayTrain available = train.withStatus(RailwayTrainStatus.AVAILABLE, tick, message);
        data.updateRailwayTrain(available);
        return available;
    }

    private static boolean sameTag(CompoundTag a, CompoundTag b) {
        CompoundTag left = a == null ? new CompoundTag() : a;
        CompoundTag right = b == null ? new CompoundTag() : b;
        return left.toString().equals(right.toString());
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

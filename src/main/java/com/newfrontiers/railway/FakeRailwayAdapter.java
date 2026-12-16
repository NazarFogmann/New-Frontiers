// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;

/** Deterministic adapter used by isolated unit tests; it is not a Create implementation. */
final class FakeRailwayAdapter implements CreateRailwayAdapter {
    final Map<UUID, TrainSnapshot> trains = new LinkedHashMap<>();
    final Map<UUID, StationSnapshot> stations = new LinkedHashMap<>();
    final Map<UUID, Map<BlockPos, List<PackageSnapshot>>> ports = new LinkedHashMap<>();
    final Map<UUID, CompoundTag> schedules = new LinkedHashMap<>();
    final Map<UUID, List<PackageSnapshot>> trainPackages = new LinkedHashMap<>();
    final Map<UUID, UUID> currentStation = new LinkedHashMap<>();
    boolean available = true;
    boolean trackGraphAvailable = true;
    boolean assemblySucceeds = true;
    private PackageSnapshot pendingPackage;

    @Override
    public boolean available() {
        return available;
    }

    @Override
    public List<TrainSnapshot> trains() {
        return List.copyOf(trains.values());
    }

    @Override
    public Optional<TrainSnapshot> train(UUID trainId) {
        return Optional.ofNullable(trains.get(trainId));
    }

    @Override
    public List<StationSnapshot> stations() {
        return List.copyOf(stations.values());
    }

    @Override
    public Optional<StationSnapshot> station(UUID stationId) {
        return Optional.ofNullable(stations.get(stationId));
    }

    @Override
    public Optional<StationSnapshot> stationAt(ResourceKey<Level> dimension, BlockPos position) {
        return stations.values().stream()
                .filter(station -> station.dimension().equals(dimension)
                        && station.position().equals(position))
                .findFirst();
    }

    @Override
    public CompoundTag scheduleTag(UUID trainId) {
        return schedules.getOrDefault(trainId, new CompoundTag()).copy();
    }

    @Override
    public ScheduleApplyResult applyDestination(UUID trainId, String stationName) {
        CompoundTag tag = new CompoundTag();
        tag.putString("destination", stationName);
        schedules.put(trainId, tag);
        return ScheduleApplyResult.applied("installed");
    }

    @Override
    public ScheduleApplyResult restoreSchedule(UUID trainId, CompoundTag schedule) {
        schedules.put(trainId, schedule == null ? new CompoundTag() : schedule.copy());
        return ScheduleApplyResult.applied("restored");
    }

    @Override
    public boolean startSchedule(UUID trainId) {
        return true;
    }

    @Override
    public List<PortSnapshot> ports(UUID stationId) {
        Map<BlockPos, List<PackageSnapshot>> stationPorts = ports.getOrDefault(stationId, Map.of());
        return stationPorts.entrySet().stream()
                .map(entry -> new PortSnapshot(stationId, entry.getKey(), "station-address",
                        entry.getValue().size(), entry.getValue().size()))
                .toList();
    }

    @Override
    public List<ItemStack> packagesAt(UUID stationId, BlockPos portPosition) {
        return packageSnapshotsAt(stationId, portPosition).stream()
                .map(snapshot -> new ItemStack(Items.PAPER))
                .toList();
    }

    @Override
    public boolean insertPackage(UUID stationId, BlockPos portPosition, ItemStack packageStack) {
        if (pendingPackage == null) {
            return false;
        }
        ports.computeIfAbsent(stationId, key -> new LinkedHashMap<>())
                .computeIfAbsent(portPosition, key -> new ArrayList<>())
                .add(pendingPackage);
        pendingPackage = null;
        return true;
    }

    @Override
    public Optional<ItemStack> createPackage(List<ItemStack> contents, String address, int orderId) {
        pendingPackage = new PackageSnapshot(address, orderId, contents);
        return Optional.of(new ItemStack(Items.PAPER));
    }

    @Override
    public List<PackageSnapshot> packageSnapshotsAt(UUID stationId, BlockPos portPosition) {
        return List.copyOf(ports.getOrDefault(stationId, Map.of())
                .getOrDefault(portPosition, List.of()));
    }

    @Override
    public List<ItemStack> trainPackages(UUID trainId) {
        return trainPackageSnapshots(trainId).stream().map(snapshot -> new ItemStack(Items.PAPER)).toList();
    }

    @Override
    public List<PackageSnapshot> trainPackageSnapshots(UUID trainId) {
        return List.copyOf(trainPackages.getOrDefault(trainId, List.of()));
    }

    @Override
    public boolean runMailTransfer(UUID stationId) {
        return true;
    }

    @Override
    public boolean trainAtStation(UUID trainId, UUID stationId) {
        return stationId.equals(currentStation.get(trainId));
    }

    @Override
    public boolean trackGraphAt(ResourceKey<Level> dimension, BlockPos position) {
        return trackGraphAvailable;
    }

    @Override
    public boolean nameStationAt(ResourceKey<Level> dimension, BlockPos stationPosition, String name) {
        return true;
    }

    @Override
    public Optional<UUID> assembleTrainAt(ResourceKey<Level> dimension, BlockPos stationPosition,
            UUID owner) {
        if (!assemblySucceeds) {
            return Optional.empty();
        }
        UUID trainId = UUID.randomUUID();
        trains.put(trainId, new TrainSnapshot(trainId, "Assembled", null, null, false, false, "",
                true, 1, null, "assembled"));
        return Optional.of(trainId);
    }

    @Override
    public boolean attachPackagePortAt(ResourceKey<Level> dimension, BlockPos stationPosition,
            BlockPos portPosition) {
        return true;
    }

    @Override
    public boolean setPackagePortAddressAt(ResourceKey<Level> dimension, BlockPos portPosition,
            String address) {
        return true;
    }

    @Override
    public boolean configureStationAt(ResourceKey<Level> dimension, BlockPos stationPosition,
            BlockPos trackPosition, boolean primaryEast) {
        return true;
    }

    @Override
    public boolean glueArea(ResourceKey<Level> dimension, BlockPos first, BlockPos second) {
        return true;
    }

    @Override
    public boolean placeCurve(ResourceKey<Level> dimension, BlockPos startPosition,
            BlockPos endPosition, net.minecraft.world.phys.Vec3 startLook,
            net.minecraft.world.phys.Vec3 endLook) {
        return true;
    }

    @Override
    public boolean curveConnected(ResourceKey<Level> dimension, BlockPos startPosition,
            BlockPos endPosition) {
        return true;
    }

    @Override
    public String trackGraphReport(ResourceKey<Level> dimension, BlockPos center, int radius) {
        return "fake graph";
    }

    @Override
    public String stationApproachReport(ResourceKey<Level> dimension, BlockPos center, int radius) {
        return "fake approach";
    }

    @Override
    public int curveConnectionCount(ResourceKey<Level> dimension, BlockPos trackPosition) {
        return 0;
    }

    @Override
    public boolean canApproachStation(java.util.UUID trainId, java.util.UUID createStationId) {
        return true;
    }

    @Override
    public int routeDistanceBlocks(java.util.UUID trainId, java.util.UUID createStationId) {
        return -1;
    }

    @Override
    public List<BlockPos> trackGraphNodes(ResourceKey<Level> dimension, BlockPos center, int radius) {
        return List.of();
    }

    @Override
    public BlockPos trainPosition(UUID trainId) {
        return null;
    }

    @Override
    public Optional<EdgeSnapshot> trainLeadingEdge(UUID trainId) {
        return Optional.empty();
    }

    @Override
    public boolean packagePortLoaded(UUID stationId, BlockPos portPosition) {
        return true;
    }

    @Override
    public boolean restorePackagePortBuffer(UUID stationId, BlockPos portPosition) {
        return true;
    }

    void movePackageToTrain(UUID stationId, BlockPos portPosition, UUID trainId) {
        List<PackageSnapshot> source = ports.getOrDefault(stationId, Map.of())
                .getOrDefault(portPosition, new ArrayList<>());
        if (!source.isEmpty()) {
            trainPackages.computeIfAbsent(trainId, key -> new ArrayList<>()).add(source.removeFirst());
        }
    }

    void movePackageToStation(UUID trainId, UUID stationId, BlockPos portPosition) {
        List<PackageSnapshot> train = trainPackages.getOrDefault(trainId, new ArrayList<>());
        if (!train.isEmpty()) {
            ports.computeIfAbsent(stationId, key -> new LinkedHashMap<>())
                    .computeIfAbsent(portPosition, key -> new ArrayList<>())
                    .add(train.removeFirst());
        }
    }
}

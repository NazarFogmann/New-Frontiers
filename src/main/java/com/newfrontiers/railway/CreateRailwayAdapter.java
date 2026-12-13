package com.newfrontiers.railway;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/**
 * Narrow boundary over Create railway internals.
 *
 * <p>Implementations are the only railway classes allowed to reference Create types. The rest of
 * New Frontiers consumes snapshots and explicit operations; it never simulates train movement or
 * invents station/train identities.</p>
 */
public interface CreateRailwayAdapter {
    boolean available();

    List<TrainSnapshot> trains();

    Optional<TrainSnapshot> train(UUID trainId);

    List<StationSnapshot> stations();

    Optional<StationSnapshot> station(UUID stationId);

    Optional<StationSnapshot> stationAt(ResourceKey<Level> dimension, BlockPos position);

    /** Serialized actual Create schedule, or an empty tag when the train has no schedule. */
    CompoundTag scheduleTag(UUID trainId);

    /** Installs a one-destination Create schedule. */
    ScheduleApplyResult applyDestination(UUID trainId, String stationName);

    /** Restores a previously captured schedule tag, or clears it when the tag is empty. */
    ScheduleApplyResult restoreSchedule(UUID trainId, CompoundTag schedule);

    List<PortSnapshot> ports(UUID stationId);

    List<ItemStack> packagesAt(UUID stationId, BlockPos portPosition);

    /** Inserts a real Create package into a station package port; true when fully inserted. */
    boolean insertPackage(UUID stationId, BlockPos portPosition, ItemStack packageStack);

    /** Creates a real Create package containing the supplied stacks and destination address. */
    Optional<ItemStack> createPackage(List<ItemStack> contents, String address, int orderId);

    List<PackageSnapshot> packageSnapshotsAt(UUID stationId, BlockPos portPosition);

    List<PackageSnapshot> trainPackageSnapshots(UUID trainId);

    List<ItemStack> trainPackages(UUID trainId);

    boolean runMailTransfer(UUID stationId);

    boolean trainAtStation(UUID trainId, UUID stationId);

    record TrainSnapshot(
            UUID id,
            String name,
            UUID currentStationId,
            UUID navigationDestinationId,
            boolean navigationActive,
            boolean hasSchedule,
            String scheduleState,
            boolean hasConductor,
            int carriageCount,
            UUID graphId,
            String status) {
        public TrainSnapshot {
            name = name == null ? "" : name;
            scheduleState = scheduleState == null ? "" : scheduleState;
            status = status == null ? "" : status;
        }
    }

    record StationSnapshot(
            UUID id,
            String name,
            ResourceKey<Level> dimension,
            BlockPos position,
            UUID graphId,
            int connectedPorts,
            UUID presentTrainId) {
        public StationSnapshot {
            name = name == null ? "" : name;
        }
    }

    record PortSnapshot(UUID stationId, BlockPos position, String address, int slots, int packages) {
        public PortSnapshot {
            address = address == null ? "" : address;
        }
    }

    record PackageSnapshot(String address, int orderId, List<ItemStack> contents) {
        public PackageSnapshot {
            address = address == null ? "" : address;
            contents = contents == null ? List.of() : List.copyOf(contents);
        }

        public int totalItems() {
            return contents.stream().mapToInt(ItemStack::getCount).sum();
        }
    }

    record ScheduleApplyResult(boolean applied, String message) {
        public ScheduleApplyResult {
            message = message == null ? "" : message;
        }

        public static ScheduleApplyResult applied(String message) {
            return new ScheduleApplyResult(true, message);
        }

        public static ScheduleApplyResult rejected(String message) {
            return new ScheduleApplyResult(false, message);
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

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

    /** Starts the current Create schedule instruction and navigation when a conductor is present. */
    boolean startSchedule(UUID trainId);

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

    /** True when a real Create track graph has a node near {@code position} in this dimension. */
    boolean trackGraphAt(ResourceKey<Level> dimension, BlockPos position);

    /** Renames the real Create station block entity at a position. */
    boolean nameStationAt(ResourceKey<Level> dimension, BlockPos stationPosition, String name);

    /**
     * Runs Create's genuine station assembly and returns the UUID of a train that appeared as a
     * result. Returns empty when Create did not produce a train.
     */
    Optional<UUID> assembleTrainAt(ResourceKey<Level> dimension, BlockPos stationPosition, UUID owner);

    /** Attaches a real package port block entity to the station at this position. */
    boolean attachPackagePortAt(ResourceKey<Level> dimension, BlockPos stationPosition,
            BlockPos portPosition);

    /** Sets a real package port address filter. */
    boolean setPackagePortAddressAt(ResourceKey<Level> dimension, BlockPos portPosition, String address);

    /** Configures a real station's track target and primary direction. */
    boolean configureStationAt(ResourceKey<Level> dimension, BlockPos stationPosition,
            BlockPos trackPosition, boolean primaryEast);

    /** Places a real Create super-glue entity spanning two positions. */
    boolean glueArea(ResourceKey<Level> dimension, BlockPos first, BlockPos second);

    /**
     * Places a genuine Create curve between two existing track endpoints. The look vectors select
     * the track axes at each endpoint. Returns true only when Create accepted the connection.
     */
    boolean placeCurve(ResourceKey<Level> dimension, BlockPos startPosition, BlockPos endPosition,
            net.minecraft.world.phys.Vec3 startLook, net.minecraft.world.phys.Vec3 endLook);

    /** True when both real Create endpoint block entities contain each other's connection. */
    boolean curveConnected(ResourceKey<Level> dimension, BlockPos startPosition,
            BlockPos endPosition);

    /** True when the real package-port block entity is loaded and available. */
    boolean packagePortLoaded(UUID stationId, BlockPos portPosition);

    /** Flushes Create's GlobalPackagePort offline buffer into a loaded postbox. */
    boolean restorePackagePortBuffer(UUID stationId, BlockPos portPosition);

    /** Real graph node positions near a position, used for diagnostics. */
    List<BlockPos> trackGraphNodes(ResourceKey<Level> dimension, BlockPos center, int radius);

    /** Real leading-point block position of a train, or null when unavailable or unloaded. */
    BlockPos trainPosition(UUID trainId);

    /** Directed graph edge the train's leading point is currently traversing, if available. */
    Optional<EdgeSnapshot> trainLeadingEdge(UUID trainId);

    record EdgeSnapshot(BlockPos from, BlockPos to) {
    }

    /** Bounded graph connectivity report for diagnostics. */
    String trackGraphReport(ResourceKey<Level> dimension, BlockPos center, int radius);

    /**
     * Bounded report of Create's own pathfinding gates: each station's primary edge side,
     * whether it can be approached from either adjacent node, and the per-joint
     * {@code TrackEdge.canTravelTo} dot products used by {@code Navigation.search}.
     */
    String stationApproachReport(ResourceKey<Level> dimension, BlockPos center, int radius);

    /**
     * Number of Bézier connections stored on the real track block entity at a position, used to
     * prove whether a turnout block keeps two curves.
     */
    int curveConnectionCount(ResourceKey<Level> dimension, BlockPos trackPosition);

    /**
     * Live-graph dispatch gate: true only when the train's actual leading point can reach the
     * station's edge in the direction that ends at the station's primary side. Fails closed when the
     * train, its graph, or the station is unavailable.
     */
    boolean canApproachStation(java.util.UUID trainId, java.util.UUID createStationId);

    /**
     * Shortest directed live-graph route distance in blocks from the train's leading point to the
     * station's primary edge, or -1 when unreachable or unavailable. Uses real TrackEdge lengths.
     */
    int routeDistanceBlocks(java.util.UUID trainId, java.util.UUID createStationId);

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

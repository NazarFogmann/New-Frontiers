// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Autonomous station and rolling-stock construction using real Create blocks and real assembly.
 *
 * <p>Carriage geometry comes from the versioned {@link RailwayRollingStockCatalog}. The default
 * preset is the original single locomotive, but freight compositions such as locomotive + boxcar +
 * tanker are described entirely by data. Presets are placed on a contiguous straight segment and
 * assembled through Create's genuine station assembly. Unsupported geometry fails closed instead of
 * placing an unassemblable structure.</p>
 */
public final class RailwayRollingStockService {
    /** Path positions needed by the original locomotive-only preset, including the station track. */
    public static final int LOCOMOTIVE_LENGTH = 7;
    public static final String STATION_BLOCK = "create:track_station";
    public static final String TRACK_BLOCK = RailwayTrackBuilder.TRACK_BLOCK;
    public static final String CASING_BLOCK = "create:railway_casing";
    public static final String POSTBOX_BLOCK = "create:white_postbox[facing=south]";
    private static final Logger LOGGER = LoggerFactory.getLogger(RailwayRollingStockService.class);

    private final NewFrontiersWorldData data;
    private final RailwayWorld world;
    private final CreateRailwayAdapter adapter;
    private final RailwayStationService stations;
    private final RailwayTrainService trains;
    private final RailwayRollingStockCatalog catalog;

    public RailwayRollingStockService(NewFrontiersWorldData data, RailwayWorld world,
            CreateRailwayAdapter adapter, RailwayStationService stations, RailwayTrainService trains) {
        this(data, world, adapter, stations, trains, RailwayRollingStockCatalog.loadBundled());
    }

    public RailwayRollingStockService(NewFrontiersWorldData data, RailwayWorld world,
            CreateRailwayAdapter adapter, RailwayStationService stations, RailwayTrainService trains,
            RailwayRollingStockCatalog catalog) {
        if (data == null || world == null || adapter == null || stations == null || trains == null
                || catalog == null) {
            throw new IllegalArgumentException("rolling stock service dependencies are required");
        }
        this.data = data;
        this.world = world;
        this.adapter = adapter;
        this.stations = stations;
        this.trains = trains;
        this.catalog = catalog;
    }

    public RailwayRollingStockCatalog catalog() {
        return catalog;
    }

    public StationBuildResult buildStation(UUID settlementId, UUID waypointId, BlockPos stationPosition,
            BlockPos trackPosition, BlockPos portPosition, String name, RailwayStationRole role,
            long tick) throws SettlementDataException {
        return buildStation(settlementId, waypointId, stationPosition, trackPosition, portPosition,
                name, role, role != RailwayStationRole.DESTINATION, tick);
    }

    public StationBuildResult buildStation(UUID settlementId, UUID waypointId, BlockPos stationPosition,
            BlockPos trackPosition, BlockPos portPosition, String name, RailwayStationRole role,
            boolean primaryPositive, long tick) throws SettlementDataException {
        if (data.get(settlementId).isEmpty()) {
            throw new SettlementDataException("unknown settlement: " + settlementId);
        }
        if (!data.isSettlementActive(settlementId)) {
            throw new SettlementDataException("settlement is not active: " + settlementId);
        }
        Waypoint waypoint = data.waypoint(waypointId)
                .orElseThrow(() -> new SettlementDataException("unknown waypoint: " + waypointId));
        if (!waypoint.settlementId().equals(settlementId)) {
            throw new SettlementDataException("waypoint does not belong to settlement " + settlementId);
        }
        if (data.railwayStations().stream()
                .anyMatch(existing -> existing.waypointId().equals(waypointId))) {
            throw new SettlementDataException("waypoint is already associated with a railway station");
        }
        ResourceKey<Level> dimension = waypoint.dimension();
        if (stationPosition == null || trackPosition == null || portPosition == null) {
            throw new SettlementDataException("station, track and port positions are required");
        }
        if (!world.isChunkLoaded(dimension, stationPosition) || !world.isChunkLoaded(dimension, portPosition)
                || !world.isChunkLoaded(dimension, trackPosition)) {
            throw new SettlementDataException("station/port/track chunks are not loaded");
        }
        preflightPlaceable(dimension, stationPosition, STATION_BLOCK, "station position", true);
        preflightPlaceable(dimension, portPosition, POSTBOX_BLOCK, "station port position", true);
        java.util.Map<BlockPos, String> originals = new java.util.LinkedHashMap<>();
        if (!world.matchesState(dimension, stationPosition, STATION_BLOCK)) {
            originals.put(stationPosition, world.blockStateAt(dimension, stationPosition));
        }
        if (!world.matchesState(dimension, portPosition, POSTBOX_BLOCK)) {
            originals.put(portPosition, world.blockStateAt(dimension, portPosition));
        }
        try {
            if (!world.place(dimension, stationPosition, STATION_BLOCK)) {
                throw new SettlementDataException("could not place Create station block");
            }
            boolean primaryEast = primaryPositive;
            if (!adapter.configureStationAt(dimension, stationPosition, trackPosition, primaryEast)) {
                throw new SettlementDataException("could not configure Create station track target");
            }
            if (!adapter.nameStationAt(dimension, stationPosition, name)) {
                throw new SettlementDataException("could not name Create station");
            }
            Optional<CreateRailwayAdapter.StationSnapshot> snapshot = adapter.stationAt(dimension,
                    stationPosition);
            if (snapshot.isEmpty()) {
                throw new SettlementDataException("Create did not register the constructed station");
            }
            if (!world.place(dimension, portPosition, POSTBOX_BLOCK)
                    || !adapter.setPackagePortAddressAt(dimension, portPosition, name)
                    || !adapter.attachPackagePortAt(dimension, stationPosition, portPosition)) {
                throw new SettlementDataException("could not construct and attach the station package port");
            }
            RailwayStation association = stations.register(settlementId, waypointId, snapshot.get().id(),
                    role, tick);
            return new StationBuildResult(association, snapshot.get(), portPosition);
        } catch (SettlementDataException | RuntimeException e) {
            rollbackToOriginals(dimension, originals, e);
            throw e;
        }
    }

    public TrainBuildResult buildTrain(UUID segmentId, boolean fromStart, UUID settlementId,
            String name, long tick) throws SettlementDataException {
        return buildTrain(segmentId, fromStart, settlementId, catalog.defaultTrainPreset(), name, tick);
    }

    public TrainBuildResult buildTrain(UUID segmentId, boolean fromStart, UUID settlementId,
            String presetId, String name, long tick) throws SettlementDataException {
        if (data.get(settlementId).isEmpty()) {
            throw new SettlementDataException("unknown settlement: " + settlementId);
        }
        if (!data.isSettlementActive(settlementId)) {
            throw new SettlementDataException("settlement is not active: " + settlementId);
        }
        RailwaySegment segment = data.railwaySegment(segmentId)
                .orElseThrow(() -> new SettlementDataException("unknown railway segment: " + segmentId));
        RailwayTrainPreset preset = catalog.train(presetId);
        List<BlockPos> path = fromStart ? segment.path() : segment.path().reversed();
        int required = catalog.totalPathLength(preset);
        if (path.size() < required) {
            throw new SettlementDataException("segment is too short for train preset " + presetId
                    + " (needs " + required + " positions, has " + path.size() + ")");
        }
        boolean alongX = isStraight(path, true);
        boolean alongZ = isStraight(path, false);
        if (!alongX && !alongZ) {
            throw new SettlementDataException(
                    "rolling-stock presets require a contiguous straight segment");
        }
        RailwayStation station = data.railwayStations().stream()
                .filter(candidate -> candidate.waypointId().equals(
                        fromStart ? segment.sourceWaypointId() : segment.destinationWaypointId()))
                .filter(candidate -> candidate.status() == RailwayStationStatus.VALID)
                .findFirst()
                .orElseThrow(() -> new SettlementDataException(
                        "no valid station association exists at the selected segment end"));
        if (!station.settlementId().equals(settlementId)) {
            throw new SettlementDataException("station does not belong to settlement " + settlementId);
        }
        CreateRailwayAdapter.StationSnapshot stationSnapshot = adapter.station(station.createStationId())
                .orElseThrow(() -> new SettlementDataException("real Create station is unavailable"));
        BlockPos stationTrack = nearestPathPoint(path, stationSnapshot.position());
        if (stationTrack == null) {
            throw new SettlementDataException("station is not adjacent to the segment path");
        }
        int start = path.indexOf(stationTrack);
        if (start < 0 || start + required > path.size()) {
            throw new SettlementDataException("not enough track beyond the station for train preset "
                    + presetId);
        }
        int direction = direction(path, start);
        ResourceKey<Level> dimension = segment.dimension();
        List<CarriageBlock> carriageBlocks = new ArrayList<>();
        List<GlueSpan> glueSpans = new ArrayList<>();
        int carriageOffset = 1;
        for (String carriageId : preset.carriages()) {
            RailwayCarriagePreset carriage = catalog.carriage(carriageId);
            for (RailwayCarriagePreset.BlockPlacement block : carriage.blocks()) {
                BlockPos position = offset(stationTrack, alongX, direction,
                        carriageOffset + block.forward(), block.up());
                String state = orient(block.state(), alongX, direction);
                carriageBlocks.add(new CarriageBlock(position, state, baseBlockId(state)));
            }
            for (RailwayCarriagePreset.GlueSpan span : carriage.glue()) {
                glueSpans.add(new GlueSpan(carriageId,
                        offset(stationTrack, alongX, direction,
                                carriageOffset + span.fromForward(), 1),
                        offset(stationTrack, alongX, direction,
                                carriageOffset + span.toForward(), 1)));
            }
            carriageOffset += carriage.length() + carriage.gapAfter();
        }
        for (CarriageBlock block : carriageBlocks) {
            preflightPlaceable(dimension, block.position(), block.blockId(),
                    "carriage block at " + block.position().toShortString(), false);
        }
        List<BlockPos> placed = new ArrayList<>();
        List<BlockPos> newlyPlaced = new ArrayList<>();
        try {
            for (CarriageBlock block : carriageBlocks) {
                boolean alreadyPresent = world.blockIdAt(dimension, block.position())
                        .equals(block.blockId());
                if (!alreadyPresent) {
                    if (!place(dimension, block.position(), block.state())) {
                        throw new SettlementDataException("could not place carriage block at "
                                + block.position().toShortString());
                    }
                    newlyPlaced.add(block.position());
                }
                placed.add(block.position());
            }
            for (GlueSpan span : glueSpans) {
                if (!adapter.glueArea(dimension, span.first(), span.last())) {
                    throw new SettlementDataException("could not glue carriage " + span.carriageId());
                }
            }
            Optional<UUID> assembled = adapter.assembleTrainAt(dimension, stationSnapshot.position(),
                    UUID.randomUUID());
            if (assembled.isEmpty()) {
                throw new SettlementDataException("Create did not assemble train preset " + presetId);
            }
            RailwayTrain train = trains.register(assembled.get(), tick);
            if (name != null && !name.isBlank()) {
                // The adapter has no display-name API; keep the legacy direct Create reflection for
                // this cosmetic-only field write and ignore failures.
                try {
                    Class<?> create = Class.forName("com.simibubi.create.Create");
                    Object manager = create.getField("RAILWAYS").get(null);
                    Object raw = ((java.util.Map<?, ?>) manager.getClass().getField("trains").get(manager))
                            .get(assembled.get());
                    if (raw != null) {
                        java.lang.reflect.Field nameField = raw.getClass().getField("name");
                        nameField.set(raw, net.minecraft.network.chat.Component.literal(name));
                    }
                } catch (ReflectiveOperationException ignored) {
                    // The train is still real and registered; only its display name is cosmetic.
                }
            }
            return new TrainBuildResult(train, station, List.copyOf(placed));
        } catch (SettlementDataException | RuntimeException e) {
            rollbackNewlyPlaced(dimension, newlyPlaced, e);
            throw e;
        }
    }

    private record CarriageBlock(BlockPos position, String state, String blockId) {
    }

    private record GlueSpan(String carriageId, BlockPos first, BlockPos last) {
    }

    private void preflightPlaceable(ResourceKey<Level> dimension, BlockPos position, String expectedState,
            String label, boolean strictStationState) throws SettlementDataException {
        if (!world.isChunkLoaded(dimension, position)) {
            throw new SettlementDataException(label + " chunk is not loaded");
        }
        String existing = world.blockIdAt(dimension, position);
        if (existing.isEmpty()) {
            throw new SettlementDataException(label + " chunk is not loaded");
        }
        String expectedId = expectedState;
        int bracket = expectedId.indexOf('[');
        if (bracket >= 0) expectedId = expectedId.substring(0, bracket);
        boolean expected = strictStationState
                ? world.matchesState(dimension, position, expectedState)
                : existing.equals(expectedId);
        // Existing station/postbox block entities must never be mutated or overwritten.
        if (world.hasBlockEntity(dimension, position) && (strictStationState || !expected)) {
            throw new SettlementDataException(label + " is occupied by a block entity: " + existing);
        }
        if (!world.isReplaceable(dimension, position) && !expected) {
            throw new SettlementDataException(label + " is obstructed by non-replaceable block "
                    + world.blockStateAt(dimension, position));
        }
    }

    private void rollbackToOriginals(ResourceKey<Level> dimension,
            java.util.Map<BlockPos, String> originals, Throwable cause) {
        List<BlockPos> positions = new ArrayList<>(originals.keySet());
        for (int index = positions.size() - 1; index >= 0; index--) {
            BlockPos position = positions.get(index);
            String original = originals.get(position);
            try {
                if (!world.place(dimension, position, original)) {
                    LOGGER.error("Railway station rollback could not restore {} at {} after {}",
                            original, position.toShortString(), cause.getMessage());
                }
            } catch (RuntimeException rollback) {
                LOGGER.error("Railway station rollback threw restoring {} at {}: {}", original,
                        position.toShortString(), rollback.getMessage());
            }
        }
    }

    private void rollbackNewlyPlaced(ResourceKey<Level> dimension, List<BlockPos> newlyPlaced,
            Throwable cause) {
        for (int index = newlyPlaced.size() - 1; index >= 0; index--) {
            BlockPos position = newlyPlaced.get(index);
            try {
                if (!world.place(dimension, position, "minecraft:air")) {
                    LOGGER.error("Railway rolling-stock rollback could not clear {} at {} after {}",
                            position.toShortString(), dimension.location(), cause.getMessage());
                }
            } catch (RuntimeException rollback) {
                LOGGER.error("Railway rolling-stock rollback threw clearing {} at {}: {}",
                        position.toShortString(), dimension.location(), rollback.getMessage());
            }
        }
    }

    private static String baseBlockId(String state) {
        int bracket = state.indexOf('[');
        return bracket >= 0 ? state.substring(0, bracket) : state;
    }

    private static BlockPos offset(BlockPos stationTrack, boolean alongX, int direction,
            int forward, int up) {
        return alongX
                ? new BlockPos(stationTrack.getX() + direction * forward, stationTrack.getY() + up,
                        stationTrack.getZ())
                : new BlockPos(stationTrack.getX(), stationTrack.getY() + up,
                        stationTrack.getZ() + direction * forward);
    }

    private static int direction(List<BlockPos> path, int index) {
        BlockPos current = path.get(index);
        BlockPos next = path.get(Math.min(index + 1, path.size() - 1));
        if (next.getX() != current.getX()) {
            return next.getX() > current.getX() ? 1 : -1;
        }
        return next.getZ() > current.getZ() ? 1 : -1;
    }

    /**
     * Rewrites a preset state for the live axis and travel direction. Preset states are authored for
     * an east-west line travelling east; east is the forward direction and west the backward one.
     */
    static String orient(String state, boolean alongX, int direction) {
        String oriented = state.replace("facing=east", "facing=__FWD__")
                .replace("facing=west", "facing=__BACK__");
        String forward;
        String backward;
        if (alongX) {
            forward = direction > 0 ? "east" : "west";
            backward = direction > 0 ? "west" : "east";
        } else {
            oriented = oriented.replace("axis=x", "axis=z");
            forward = direction > 0 ? "south" : "north";
            backward = direction > 0 ? "north" : "south";
        }
        return oriented.replace("__FWD__", forward).replace("__BACK__", backward);
    }

    private boolean place(ResourceKey<Level> dimension, BlockPos pos, String state) {
        return world.isChunkLoaded(dimension, pos) && world.place(dimension, pos, state);
    }

    /** True when the path is contiguous and runs along a single horizontal axis. */
    private static boolean isStraight(List<BlockPos> path, boolean alongX) {
        if (path.size() < 2) {
            return false;
        }
        for (int index = 1; index < path.size(); index++) {
            BlockPos previous = path.get(index - 1);
            BlockPos current = path.get(index);
            int dx = Math.abs(current.getX() - previous.getX());
            int dz = Math.abs(current.getZ() - previous.getZ());
            if (dx + dz != 1 || current.getY() != previous.getY()) {
                return false;
            }
        }
        int fixedZ = path.getFirst().getZ();
        int fixedX = path.getFirst().getX();
        return alongX
                ? path.stream().allMatch(point -> point.getZ() == fixedZ)
                : path.stream().allMatch(point -> point.getX() == fixedX);
    }

    private static BlockPos nearestPathPoint(List<BlockPos> path, BlockPos station) {
        return path.stream()
                .filter(point -> Math.abs(point.getX() - station.getX()) <= 2
                        && Math.abs(point.getZ() - station.getZ()) <= 2)
                .min(Comparator.comparingInt(point -> point.distManhattan(station)))
                .orElse(null);
    }

    public record StationBuildResult(RailwayStation association,
            CreateRailwayAdapter.StationSnapshot snapshot, BlockPos portPosition) {
    }

    public record TrainBuildResult(RailwayTrain train, RailwayStation station, List<BlockPos> placed) {
    }
}

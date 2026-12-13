package com.newfrontiers.railway;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/**
 * Autonomous station and rolling-stock construction using real Create blocks and real assembly.
 *
 * <p>The initial locomotive preset is intentionally narrow: it is a genuine one-carriage train with
 * two small bogeys, a cargo barrel, forward/backward train controls and a lit blaze burner
 * conductor. It requires an east-west track with at least seven planned positions. Unsupported
 * geometry fails closed instead of placing an unassemblable structure.</p>
 */
public final class RailwayRollingStockService {
    public static final int LOCOMOTIVE_LENGTH = 7;
    public static final String STATION_BLOCK = "create:track_station";
    public static final String TRACK_BLOCK = RailwayTrackBuilder.TRACK_BLOCK;
    public static final String CASING_BLOCK = "create:railway_casing";
    public static final String POSTBOX_BLOCK = "create:white_postbox[facing=south]";

    private final NewFrontiersWorldData data;
    private final RailwayWorld world;
    private final CreateRailwayAdapter adapter;
    private final RailwayStationService stations;
    private final RailwayTrainService trains;

    public RailwayRollingStockService(NewFrontiersWorldData data, RailwayWorld world,
            CreateRailwayAdapter adapter, RailwayStationService stations, RailwayTrainService trains) {
        if (data == null || world == null || adapter == null || stations == null || trains == null) {
            throw new IllegalArgumentException("rolling stock service dependencies are required");
        }
        this.data = data;
        this.world = world;
        this.adapter = adapter;
        this.stations = stations;
        this.trains = trains;
    }

    public StationBuildResult buildStation(UUID settlementId, UUID waypointId, BlockPos stationPosition,
            BlockPos trackPosition, BlockPos portPosition, String name, RailwayStationRole role,
            long tick) throws SettlementDataException {
        if (data.get(settlementId).isEmpty()) {
            throw new SettlementDataException("unknown settlement: " + settlementId);
        }
        Waypoint waypoint = data.waypoint(waypointId)
                .orElseThrow(() -> new SettlementDataException("unknown waypoint: " + waypointId));
        ResourceKey<Level> dimension = waypoint.dimension();
        if (!world.isChunkLoaded(dimension, stationPosition) || !world.isChunkLoaded(dimension, portPosition)) {
            throw new SettlementDataException("station/port chunks are not loaded");
        }
        if (!world.place(dimension, stationPosition, STATION_BLOCK)) {
            throw new SettlementDataException("could not place Create station block");
        }
        if (!adapter.configureStationAt(dimension, stationPosition, trackPosition, true)) {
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
    }

    public TrainBuildResult buildTrain(UUID segmentId, boolean fromStart, UUID settlementId,
            String name, long tick) throws SettlementDataException {
        RailwaySegment segment = data.railwaySegment(segmentId)
                .orElseThrow(() -> new SettlementDataException("unknown railway segment: " + segmentId));
        List<BlockPos> path = fromStart ? segment.path() : segment.path().reversed();
        if (path.size() < LOCOMOTIVE_LENGTH) {
            throw new SettlementDataException("segment is too short for the locomotive preset");
        }
        if (!isEastWest(path)) {
            throw new SettlementDataException(
                    "the initial locomotive preset requires an east-west straight segment");
        }
        RailwayStation station = data.railwayStations().stream()
                .filter(candidate -> candidate.waypointId().equals(
                        fromStart ? segment.sourceWaypointId() : segment.destinationWaypointId()))
                .findFirst()
                .orElseThrow(() -> new SettlementDataException(
                        "no station association exists at the selected segment end"));
        CreateRailwayAdapter.StationSnapshot stationSnapshot = adapter.station(station.createStationId())
                .orElseThrow(() -> new SettlementDataException("real Create station is unavailable"));
        BlockPos stationTrack = nearestPathPoint(path, stationSnapshot.position());
        if (stationTrack == null) {
            throw new SettlementDataException("station is not adjacent to the segment path");
        }
        int start = path.indexOf(stationTrack);
        if (start < 0 || start + LOCOMOTIVE_LENGTH > path.size()) {
            throw new SettlementDataException("not enough track beyond the station for the locomotive");
        }
        int direction = path.get(start + 1).getX() > stationTrack.getX() ? 1 : -1;
        int y = stationTrack.getY();
        BlockPos bogeyA = new BlockPos(stationTrack.getX() + direction, y + 1, stationTrack.getZ());
        BlockPos bogeyB = new BlockPos(stationTrack.getX() + direction * 6, y + 1, stationTrack.getZ());
        BlockPos cargo = new BlockPos(stationTrack.getX() + direction * 2, y + 1, stationTrack.getZ());
        BlockPos controlsForward = new BlockPos(stationTrack.getX() + direction * 3, y + 1,
                stationTrack.getZ());
        BlockPos conductor = new BlockPos(stationTrack.getX() + direction * 4, y + 1,
                stationTrack.getZ());
        BlockPos controlsBackward = new BlockPos(stationTrack.getX() + direction * 5, y + 1,
                stationTrack.getZ());
        ResourceKey<Level> dimension = segment.dimension();
        if (!place(dimension, bogeyA, "create:small_bogey[axis=x,waterlogged=false]")
                || !place(dimension, bogeyB, "create:small_bogey[axis=x,waterlogged=false]")
                || !place(dimension, cargo, "minecraft:barrel[facing=up]")
                || !place(dimension, controlsForward, "create:controls[facing="
                        + (direction > 0 ? "east" : "west")
                        + ",open=false,virtual=false,waterlogged=false]")
                || !place(dimension, conductor, "create:blaze_burner[facing="
                        + (direction > 0 ? "west" : "east") + ",blaze=kindled]")
                || !place(dimension, controlsBackward, "create:controls[facing="
                        + (direction > 0 ? "west" : "east")
                        + ",open=false,virtual=false,waterlogged=false]")) {
            throw new SettlementDataException("could not place the locomotive preset");
        }
        if (!adapter.glueArea(dimension, bogeyA, bogeyB)) {
            throw new SettlementDataException("could not glue the locomotive carriage");
        }
        Optional<UUID> assembled = adapter.assembleTrainAt(dimension, stationSnapshot.position(),
                UUID.randomUUID());
        if (assembled.isEmpty()) {
            throw new SettlementDataException("Create did not assemble the locomotive");
        }
        RailwayTrain train = trains.register(assembled.get(), tick);
        if (name != null && !name.isBlank()) {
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
        return new TrainBuildResult(train, station, List.of(bogeyA, bogeyB, cargo, controlsForward,
                conductor, controlsBackward));
    }

    private boolean place(ResourceKey<Level> dimension, BlockPos pos, String state) {
        return world.isChunkLoaded(dimension, pos) && world.place(dimension, pos, state);
    }

    private static boolean isEastWest(List<BlockPos> path) {
        int z = path.getFirst().getZ();
        return path.stream().allMatch(point -> point.getZ() == z);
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

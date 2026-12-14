package com.newfrontiers.railway.create;

import com.newfrontiers.integration.IntegrationRegistry;
import com.newfrontiers.railway.CreateRailwayAdapter;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.IItemHandlerModifiable;
import net.neoforged.neoforge.items.ItemHandlerHelper;

/**
 * Reflective Create 6.0.10 railway adapter.
 *
 * <p>Create is a runtime-only mandatory dependency in this project and is not on the compile
 * classpath. All Create class, field and method names are therefore centralized here, validated
 * against the installed jar, and fail closed when unavailable. No other package references Create.</p>
 *
 * <p>Researched against Create 6.0.10: {@code Create.RAILWAYS.trains/trackNetworks},
 * {@code TrackGraph.getPoints(EdgePointType.STATION)}, {@code Train.runtime/navigation/graph},
 * {@code ScheduleRuntime.setSchedule/discardSchedule}, {@code Schedule.write/fromTag},
 * {@code GlobalStation.connectedPorts/runMailTransfer} and {@code PackageItem}.</p>
 */
public final class CreateRailwayAdapterImpl implements CreateRailwayAdapter {
    private static final Class<?> CREATE = load("com.simibubi.create.Create");
    private static final Class<?> MANAGER = load("com.simibubi.create.content.trains.GlobalRailwayManager");
    private static final Class<?> TRAIN = load("com.simibubi.create.content.trains.entity.Train");
    private static final Class<?> NAVIGATION = load("com.simibubi.create.content.trains.entity.Navigation");
    private static final Class<?> RUNTIME = load("com.simibubi.create.content.trains.schedule.ScheduleRuntime");
    private static final Class<?> DISCOVERED_PATH =
            load("com.simibubi.create.content.trains.graph.DiscoveredPath");
    private static final Class<?> SCHEDULE = load("com.simibubi.create.content.trains.schedule.Schedule");
    private static final Class<?> SCHEDULE_ENTRY = load("com.simibubi.create.content.trains.schedule.ScheduleEntry");
    private static final Class<?> INSTRUCTION =
            load("com.simibubi.create.content.trains.schedule.destination.DestinationInstruction");
    private static final Class<?> EDGE_POINT_TYPE = load("com.simibubi.create.content.trains.graph.EdgePointType");
    private static final Class<?> GRAPH = load("com.simibubi.create.content.trains.graph.TrackGraph");
    private static final Class<?> TRACK_NODE = load("com.simibubi.create.content.trains.graph.TrackNode");
    private static final Class<?> NODE_LOCATION =
            load("com.simibubi.create.content.trains.graph.TrackNodeLocation");
    private static final Class<?> STATION = load("com.simibubi.create.content.trains.station.GlobalStation");
    private static final Class<?> STATION_BE =
            load("com.simibubi.create.content.trains.station.StationBlockEntity");
    private static final Class<?> SUPER_GLUE =
            load("com.simibubi.create.content.contraptions.glue.SuperGlueEntity");
    private static final Class<?> TRACK_ITEM =
            load("com.simibubi.create.content.trains.track.TrackBlockItem");
    private static final Class<?> TRACK_PLACEMENT =
            load("com.simibubi.create.content.trains.track.TrackPlacement");
    private static final Class<?> TRACK_BE =
            load("com.simibubi.create.content.trains.track.TrackBlockEntity");
    private static final Class<?> TRACK_INTERFACE =
            load("com.simibubi.create.content.trains.track.ITrackBlock");
    private static final Class<?> PLACEMENT_INFO =
            load("com.simibubi.create.content.trains.track.TrackPlacement$PlacementInfo");
    private static final Class<?> PACKAGE_PORT = load("com.simibubi.create.content.trains.station.GlobalPackagePort");
    private static final Class<?> PACKAGE_ITEM = load("com.simibubi.create.content.logistics.box.PackageItem");
    private static final Class<?> PACKAGE_PORT_BE =
            load("com.simibubi.create.content.logistics.packagePort.PackagePortBlockEntity");
    private static final Class<?> CARRIAGE = load("com.simibubi.create.content.trains.entity.Carriage");
    private static final Class<?> COMPONENT = load("net.minecraft.network.chat.Component");

    private static final Field CREATE_RAILWAYS = field(CREATE, "RAILWAYS");
    private static final Field MANAGER_TRAINS = field(MANAGER, "trains");
    private static final Field MANAGER_GRAPHS = field(MANAGER, "trackNetworks");
    private static final Method MANAGER_DIRTY = method(MANAGER, "markTracksDirty");
    private static final Field TRAIN_ID = field(TRAIN, "id");
    private static final Field TRAIN_NAME = field(TRAIN, "name");
    private static final Field TRAIN_NAVIGATION = field(TRAIN, "navigation");
    private static final Field TRAIN_RUNTIME = field(TRAIN, "runtime");
    private static final Field TRAIN_GRAPH = field(TRAIN, "graph");
    private static final Field TRAIN_CARRIAGES = field(TRAIN, "carriages");
    private static final Field TRAIN_STATUS = field(TRAIN, "status");
    private static final Method TRAIN_CURRENT_STATION = method(TRAIN, "getCurrentStation");
    private static final Method TRAIN_FORWARD_CONDUCTOR = method(TRAIN, "hasForwardConductor");
    private static final Method TRAIN_BACKWARD_CONDUCTOR = method(TRAIN, "hasBackwardConductor");
    private static final Field TRAIN_DOUBLE_ENDED = field(TRAIN, "doubleEnded");
    private static final Field NAV_DESTINATION = field(NAVIGATION, "destination");
    private static final Method NAV_ACTIVE = method(NAVIGATION, "isActive");
    private static final Field RUNTIME_STATE = field(RUNTIME, "state");
    private static final Method RUNTIME_GET_SCHEDULE = method(RUNTIME, "getSchedule");
    private static final Method RUNTIME_SET_SCHEDULE = method(RUNTIME, "setSchedule", SCHEDULE, boolean.class);
    private static final Method RUNTIME_DISCARD = method(RUNTIME, "discardSchedule");
    private static final Method RUNTIME_START = method(RUNTIME, "startCurrentInstruction", Level.class);
    private static final Method NAV_START = method(NAVIGATION, "startNavigation", DISCOVERED_PATH);
    private static final Field GRAPH_ID = field(GRAPH, "id");
    private static final Field STATUS_NAVIGATION = field(TRAIN_STATUS == null ? null : TRAIN_STATUS.getType(),
            "navigation");
    private static final Field STATUS_TRACK = field(TRAIN_STATUS == null ? null : TRAIN_STATUS.getType(), "track");
    private static final Field STATUS_CONDUCTOR = field(TRAIN_STATUS == null ? null : TRAIN_STATUS.getType(),
            "conductor");
    private static final Method GRAPH_POINTS = method(GRAPH, "getPoints", EDGE_POINT_TYPE);
    private static final Method GRAPH_NODES = method(GRAPH, "getNodes");
    private static final Method GRAPH_LOCATE_NODE = method(GRAPH, "locateNode", NODE_LOCATION);
    private static final Method GRAPH_CONNECTIONS = method(GRAPH, "getConnectionsFrom",
            TRACK_NODE);
    private static final Method NODE_GET_LOCATION = method(TRACK_NODE, "getLocation");
    private static final Method NODE_DIMENSION = method(NODE_LOCATION, "getDimension");
    private static final Method NODE_LOCATION_VEC = method(NODE_LOCATION, "getLocation");
    private static final Field EDGE_STATION = field(EDGE_POINT_TYPE, "STATION");
    private static final Field STATION_ID = field(STATION, "id");
    private static final Field STATION_NAME = field(STATION, "name");
    private static final Field STATION_PORTS = field(STATION, "connectedPorts");
    private static final Field STATION_DIMENSION = field(STATION, "blockEntityDimension");
    private static final Field STATION_POS = field(STATION, "blockEntityPos");
    private static final Method STATION_PRESENT_TRAIN = method(STATION, "getPresentTrain");
    private static final Method STATION_MAIL = method(STATION, "runMailTransfer");
    private static final Field PORT_ADDRESS = field(PACKAGE_PORT, "address");
    private static final Field PORT_OFFLINE = field(PACKAGE_PORT, "offlineBuffer");
    private static final Method PORT_RESTORE = method(PACKAGE_PORT, "restoreOfflineBuffer",
            IItemHandlerModifiable.class);
    private static final Field PORT_PRIMED = field(PACKAGE_PORT, "primed");
    private static final Field PORT_BE_INVENTORY = field(PACKAGE_PORT_BE, "inventory");
    private static final Field PORT_BE_FILTER = field(PACKAGE_PORT_BE, "addressFilter");
    private static final Field PORT_BE_ACCEPTS = field(PACKAGE_PORT_BE, "acceptsPackages");
    private static final Method PORT_BE_FILTER_CHANGED = method(PACKAGE_PORT_BE, "filterChanged");
    private static final Method STATION_BE_UPDATE_NAME = method(STATION_BE, "updateName", String.class);
    private static final Method STATION_BE_GET_STATION = method(STATION_BE, "getStation");
    private static final Method STATION_BE_REFRESH = method(STATION_BE, "refreshAssemblyInfo");
    private static final Method STATION_BE_TICK = method(STATION_BE, "tick");
    private static final Method STATION_BE_ASSEMBLE = method(STATION_BE, "assemble", UUID.class);
    private static final Method STATION_BE_ATTACH = method(STATION_BE, "attachPackagePort",
            PACKAGE_PORT_BE);
    private static final Method TRACK_SELECT = method(TRACK_ITEM, "select",
            net.minecraft.world.level.LevelAccessor.class, BlockPos.class,
            net.minecraft.world.phys.Vec3.class, ItemStack.class);
    private static final Method TRACK_TRY_CONNECT = method(TRACK_PLACEMENT, "tryConnect",
            Level.class, net.minecraft.world.entity.player.Player.class, BlockPos.class,
            net.minecraft.world.level.block.state.BlockState.class, ItemStack.class, boolean.class,
            boolean.class);
    private static final Method TRACK_BE_CONNECTIONS = method(TRACK_BE, "getConnections");
    private static final Field PLACEMENT_VALID = declaredField(PLACEMENT_INFO, "valid");
    private static final Field PLACEMENT_MESSAGE = declaredField(PLACEMENT_INFO, "message");
    private static final Field CARRIAGE_STORAGE = field(CARRIAGE, "storage");
    private static final Method STORAGE_ITEMS = method(CARRIAGE_STORAGE == null ? null
            : CARRIAGE_STORAGE.getType(), "getAllItems");
    private static final Method SCHEDULE_WRITE = method(SCHEDULE, "write", HolderLookup.Provider.class);
    private static final Method SCHEDULE_FROM_TAG = method(SCHEDULE, "fromTag", HolderLookup.Provider.class,
            CompoundTag.class);
    private static final Method INSTRUCTION_SET_DATA = method(INSTRUCTION, "setData",
            HolderLookup.Provider.class, CompoundTag.class);
    private static final Constructor<?> ENTRY_CONSTRUCTOR = constructor(SCHEDULE_ENTRY,
            findClass("com.simibubi.create.content.trains.schedule.destination.ScheduleInstruction"), List.class);
    private static final Constructor<?> SCHEDULE_CONSTRUCTOR = constructor(SCHEDULE, List.class, boolean.class,
            int.class);
    private static final Constructor<?> INSTRUCTION_CONSTRUCTOR = constructor(INSTRUCTION);
    private static final Method PACKAGE_IS_PACKAGE = method(PACKAGE_ITEM, "isPackage", ItemStack.class);
    private static final Method PACKAGE_CONTAINING = method(PACKAGE_ITEM, "containing", List.class);
    private static final Method PACKAGE_ADDRESS = method(PACKAGE_ITEM, "addAddress", ItemStack.class, String.class);
    private static final Method PACKAGE_SET_ORDER = method(PACKAGE_ITEM, "setOrder", ItemStack.class,
            int.class, int.class, boolean.class, int.class, boolean.class,
            findClass("com.simibubi.create.content.logistics.stockTicker.PackageOrderWithCrafts"));
    private static final Method PACKAGE_GET_ORDER = method(PACKAGE_ITEM, "getOrderId", ItemStack.class);
    private static final Method PACKAGE_GET_ADDRESS = method(PACKAGE_ITEM, "getAddress", ItemStack.class);
    private static final Method PACKAGE_GET_CONTENTS = method(PACKAGE_ITEM, "getContents", ItemStack.class);
    private static final Method COMPONENT_STRING = method(COMPONENT, "getString");

    private final MinecraftServer server;

    public CreateRailwayAdapterImpl(MinecraftServer server) {
        this.server = server;
    }

    private Object manager() {
        return read(null, CREATE_RAILWAYS);
    }

    @Override
    public boolean available() {
        return IntegrationRegistry.isLoaded(IntegrationRegistry.CREATE) && server != null
                && CREATE_RAILWAYS != null && manager() != null;
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<TrainSnapshot> trains() {
        Object manager = manager();
        if (!available() || manager == null) {
            return List.of();
        }
        Object value = read(manager, MANAGER_TRAINS);
        if (!(value instanceof Map<?, ?> map)) {
            return List.of();
        }
        List<TrainSnapshot> result = new ArrayList<>();
        for (Object train : map.values()) {
            TrainSnapshot snapshot = snapshot(train);
            if (snapshot != null) {
                result.add(snapshot);
            }
        }
        result.sort((a, b) -> a.id().toString().compareTo(b.id().toString()));
        return List.copyOf(result);
    }

    @Override
    public Optional<TrainSnapshot> train(UUID trainId) {
        Object manager = manager();
        if (!available() || trainId == null || manager == null) {
            return Optional.empty();
        }
        Object value = read(manager, MANAGER_TRAINS);
        if (!(value instanceof Map<?, ?> map)) {
            return Optional.empty();
        }
        return Optional.ofNullable(snapshot(map.get(trainId)));
    }

    private TrainSnapshot snapshot(Object train) {
        if (train == null || TRAIN_ID == null) {
            return null;
        }
        UUID id = (UUID) read(train, TRAIN_ID);
        if (id == null) {
            return null;
        }
        Object current = invoke(train, TRAIN_CURRENT_STATION);
        UUID currentStationId = current == null ? null : (UUID) read(current, STATION_ID);
        Object navigation = read(train, TRAIN_NAVIGATION);
        Object destination = navigation == null ? null : read(navigation, NAV_DESTINATION);
        UUID destinationId = destination == null ? null : (UUID) read(destination, STATION_ID);
        boolean navigationActive = navigation != null && Boolean.TRUE.equals(invoke(navigation, NAV_ACTIVE));
        Object runtime = read(train, TRAIN_RUNTIME);
        Object schedule = runtime == null ? null : invoke(runtime, RUNTIME_GET_SCHEDULE);
        Object state = runtime == null ? null : read(runtime, RUNTIME_STATE);
        boolean forward = Boolean.TRUE.equals(invoke(train, TRAIN_FORWARD_CONDUCTOR));
        boolean backward = Boolean.TRUE.equals(invoke(train, TRAIN_BACKWARD_CONDUCTOR));
        Object carriages = read(train, TRAIN_CARRIAGES);
        int carriageCount = carriages instanceof Collection<?> collection ? collection.size() : 0;
        Object graph = read(train, TRAIN_GRAPH);
        UUID graphId = graph == null ? null : (UUID) read(graph, GRAPH_ID);
        String status = statusString(read(train, TRAIN_STATUS));
        String name = componentString(read(train, TRAIN_NAME));
        return new TrainSnapshot(id, name, currentStationId, destinationId, navigationActive,
                schedule != null, state == null ? "" : state.toString(), forward || backward,
                carriageCount, graphId, status);
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<StationSnapshot> stations() {
        Object manager = manager();
        if (!available() || manager == null || EDGE_STATION == null) {
            return List.of();
        }
        Object value = read(manager, MANAGER_GRAPHS);
        if (!(value instanceof Map<?, ?> map)) {
            return List.of();
        }
        Map<UUID, StationSnapshot> stations = new LinkedHashMap<>();
        for (Object graph : map.values()) {
            Object points = invoke(graph, GRAPH_POINTS, read(null, EDGE_STATION));
            if (!(points instanceof Collection<?> collection)) {
                continue;
            }
            for (Object station : collection) {
                StationSnapshot snapshot = stationSnapshot(graph, station);
                if (snapshot != null) {
                    stations.putIfAbsent(snapshot.id(), snapshot);
                }
            }
        }
        return stations.values().stream()
                .sorted((a, b) -> a.id().toString().compareTo(b.id().toString()))
                .toList();
    }

    @Override
    public Optional<StationSnapshot> station(UUID stationId) {
        if (stationId == null) {
            return Optional.empty();
        }
        return stations().stream().filter(station -> station.id().equals(stationId)).findFirst();
    }

    @Override
    public Optional<StationSnapshot> stationAt(ResourceKey<Level> dimension, BlockPos position) {
        if (dimension == null || position == null) {
            return Optional.empty();
        }
        return stations().stream()
                .filter(station -> dimension.equals(station.dimension()) && position.equals(station.position()))
                .findFirst();
    }

    private StationSnapshot stationSnapshot(Object graph, Object station) {
        if (station == null) {
            return null;
        }
        UUID id = (UUID) read(station, STATION_ID);
        ResourceKey<Level> dimension = (ResourceKey<Level>) read(station, STATION_DIMENSION);
        BlockPos position = (BlockPos) read(station, STATION_POS);
        if (id == null || dimension == null || position == null) {
            return null;
        }
        Object ports = read(station, STATION_PORTS);
        int portCount = ports instanceof Map<?, ?> map ? map.size() : 0;
        Object present = invoke(station, STATION_PRESENT_TRAIN);
        UUID presentId = present == null ? null : (UUID) read(present, TRAIN_ID);
        return new StationSnapshot(id, (String) read(station, STATION_NAME), dimension, position,
                graph == null ? null : (UUID) read(graph, GRAPH_ID), portCount, presentId);
    }

    @Override
    public CompoundTag scheduleTag(UUID trainId) {
        Object train = rawTrain(trainId);
        Object runtime = train == null ? null : read(train, TRAIN_RUNTIME);
        Object schedule = runtime == null ? null : invoke(runtime, RUNTIME_GET_SCHEDULE);
        if (schedule == null) {
            return new CompoundTag();
        }
        Object tag = invoke(schedule, SCHEDULE_WRITE, provider());
        return tag instanceof CompoundTag compound ? compound.copy() : new CompoundTag();
    }

    @Override
    public ScheduleApplyResult applyDestination(UUID trainId, String stationName) {
        Object train = rawTrain(trainId);
        if (train == null) {
            return ScheduleApplyResult.rejected("real Create train is unavailable");
        }
        boolean forward = Boolean.TRUE.equals(invoke(train, TRAIN_FORWARD_CONDUCTOR));
        boolean backward = Boolean.TRUE.equals(invoke(train, TRAIN_BACKWARD_CONDUCTOR));
        if (!forward && !backward) {
            return ScheduleApplyResult.rejected("train has no present conductor; Create schedules will not run");
        }
        Object graph = read(train, TRAIN_GRAPH);
        if (graph == null) {
            return ScheduleApplyResult.rejected("train has no railway graph");
        }
        Object station = findStationByName(graph, stationName);
        if (station == null) {
            return ScheduleApplyResult.rejected("destination station is not on the train's graph");
        }
        Object instruction = instantiate(INSTRUCTION_CONSTRUCTOR);
        CompoundTag data = new CompoundTag();
        data.putString("Text", stationName);
        invoke(instruction, INSTRUCTION_SET_DATA, provider(), data);
        Object entry = instantiate(ENTRY_CONSTRUCTOR, instruction, new ArrayList<>());
        Object schedule = instantiate(SCHEDULE_CONSTRUCTOR, List.of(entry), false, 0);
        Object runtime = read(train, TRAIN_RUNTIME);
        invoke(runtime, RUNTIME_SET_SCHEDULE, schedule, false);
        if (scheduleTag(trainId).isEmpty()) {
            return ScheduleApplyResult.rejected("Create did not retain the installed schedule");
        }
        return ScheduleApplyResult.applied("destination schedule installed");
    }

    @Override
    public boolean startSchedule(UUID trainId) {
        Object train = rawTrain(trainId);
        if (train == null || RUNTIME_START == null || NAV_START == null || TRAIN_NAVIGATION == null) {
            return false;
        }
        boolean forward = Boolean.TRUE.equals(invoke(train, TRAIN_FORWARD_CONDUCTOR));
        boolean backward = Boolean.TRUE.equals(invoke(train, TRAIN_BACKWARD_CONDUCTOR));
        if (!forward && !backward) {
            return false;
        }
        Object runtime = read(train, TRAIN_RUNTIME);
        Object navigation = read(train, TRAIN_NAVIGATION);
        if (runtime == null || navigation == null) {
            com.newfrontiers.NewFrontiers.LOGGER.warn(
                    "Create startSchedule: runtime={} navigation={} for {}", runtime, navigation,
                    trainId);
            return false;
        }
        net.minecraft.server.level.ServerLevel level = server == null ? null : server.overworld();
        Object currentStation = invoke(train, TRAIN_CURRENT_STATION);
        if (currentStation != null && STATION_DIMENSION != null) {
            Object dimension = read(currentStation, STATION_DIMENSION);
            if (dimension instanceof ResourceKey<?> key && server != null) {
                @SuppressWarnings("unchecked")
                ResourceKey<Level> levelKey = (ResourceKey<Level>) key;
                net.minecraft.server.level.ServerLevel stationLevel = server.getLevel(levelKey);
                if (stationLevel != null) {
                    level = stationLevel;
                }
            }
        }
        if (level == null) {
            return false;
        }
        try {
            Object path = invoke(runtime, RUNTIME_START, level);
            if (path == null) {
                com.newfrontiers.NewFrontiers.LOGGER.warn(
                        "Create startSchedule: no path for {} forward={} backward={} doubleEnded={} "
                                + "state={} current={}",
                        trainId, forward, backward, read(train, TRAIN_DOUBLE_ENDED),
                        read(runtime, RUNTIME_STATE), invoke(train, TRAIN_CURRENT_STATION));
                return false;
            }
            invoke(navigation, NAV_START, path);
            return true;
        } catch (RuntimeException e) {
            com.newfrontiers.NewFrontiers.LOGGER.warn("Create startSchedule threw for {}: {}",
                    trainId, e.toString());
            return false;
        }
    }

    @Override
    public ScheduleApplyResult restoreSchedule(UUID trainId, CompoundTag schedule) {
        Object train = rawTrain(trainId);
        Object runtime = train == null ? null : read(train, TRAIN_RUNTIME);
        if (runtime == null) {
            return ScheduleApplyResult.rejected("train or schedule runtime is unavailable");
        }
        if (schedule == null || schedule.isEmpty()) {
            invoke(runtime, RUNTIME_DISCARD);
            return ScheduleApplyResult.applied("schedule cleared");
        }
        Object restored = invokeStatic(SCHEDULE_FROM_TAG, provider(), schedule.copy());
        if (restored == null) {
            return ScheduleApplyResult.rejected("stored schedule could not be decoded");
        }
        invoke(runtime, RUNTIME_SET_SCHEDULE, restored, false);
        return ScheduleApplyResult.applied("schedule restored");
    }

    @Override
    public List<PortSnapshot> ports(UUID stationId) {
        Object station = rawStation(stationId);
        if (station == null) {
            return List.of();
        }
        Object value = read(station, STATION_PORTS);
        if (!(value instanceof Map<?, ?> map)) {
            return List.of();
        }
        List<PortSnapshot> ports = new ArrayList<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!(entry.getKey() instanceof BlockPos position) || entry.getValue() == null) {
                continue;
            }
            Object port = entry.getValue();
            IItemHandlerModifiable inventory = portInventory(station, position, port);
            if (inventory == null) {
                continue;
            }
            ports.add(new PortSnapshot(stationId, position, (String) read(port, PORT_ADDRESS),
                    inventory.getSlots(), countPackages(inventory)));
        }
        ports.sort((a, b) -> a.position().compareTo(b.position()));
        return List.copyOf(ports);
    }

    @Override
    public List<ItemStack> packagesAt(UUID stationId, BlockPos portPosition) {
        Object station = rawStation(stationId);
        if (station == null || portPosition == null) {
            return List.of();
        }
        Object value = read(station, STATION_PORTS);
        if (!(value instanceof Map<?, ?> map)) {
            return List.of();
        }
        Object port = map.get(portPosition);
        if (port == null) {
            return List.of();
        }
        IItemHandlerModifiable inventory = portInventory(station, portPosition, port);
        if (inventory == null) {
            return List.of();
        }
        List<ItemStack> packages = new ArrayList<>();
        for (int slot = 0; slot < inventory.getSlots(); slot++) {
            ItemStack stack = inventory.getStackInSlot(slot);
            if (isPackage(stack)) {
                packages.add(stack.copy());
            }
        }
        return List.copyOf(packages);
    }

    @Override
    public boolean insertPackage(UUID stationId, BlockPos portPosition, ItemStack packageStack) {
        Object station = rawStation(stationId);
        if (station == null || portPosition == null || packageStack == null || !isPackage(packageStack)) {
            return false;
        }
        Object value = read(station, STATION_PORTS);
        if (!(value instanceof Map<?, ?> map)) {
            return false;
        }
        Object port = map.get(portPosition);
        if (port == null) {
            return false;
        }
        IItemHandlerModifiable inventory = portInventory(station, portPosition, port);
        if (inventory == null) {
            return false;
        }
        ItemStack remainder = ItemHandlerHelper.insertItemStacked(inventory, packageStack.copy(), false);
        if (!remainder.isEmpty()) {
            return false;
        }
        write(port, PORT_PRIMED, true);
        if (server != null) {
            var level = server.getLevel((ResourceKey<Level>) read(station, STATION_DIMENSION));
            if (level != null && level.isLoaded(portPosition)) {
                var be = level.getBlockEntity(portPosition);
                if (be != null && PACKAGE_PORT_BE != null && PACKAGE_PORT_BE.isInstance(be)) {
                    invoke(be, method(be.getClass(), "setChanged"));
                }
            }
        }
        invoke(manager(), MANAGER_DIRTY);
        return true;
    }

    @Override
    public Optional<ItemStack> createPackage(List<ItemStack> contents, String address, int orderId) {
        if (contents == null || contents.isEmpty() || address == null || address.isBlank()) {
            return Optional.empty();
        }
        Object stack = invokeStatic(PACKAGE_CONTAINING, contents);
        if (!(stack instanceof ItemStack packageStack)) {
            return Optional.empty();
        }
        invokeStatic(PACKAGE_ADDRESS, packageStack, address);
        invokeStatic(PACKAGE_SET_ORDER, packageStack, orderId, 0, true, 0, true, null);
        return Optional.of(packageStack);
    }

    @Override
    public List<PackageSnapshot> packageSnapshotsAt(UUID stationId, BlockPos portPosition) {
        Object station = rawStation(stationId);
        if (station == null || portPosition == null) {
            return List.of();
        }
        Object value = read(station, STATION_PORTS);
        if (!(value instanceof Map<?, ?> map)) {
            return List.of();
        }
        Object port = map.get(portPosition);
        if (port == null) {
            return List.of();
        }
        IItemHandlerModifiable inventory = portInventory(station, portPosition, port);
        return inventory == null ? List.of() : packageSnapshots(inventory);
    }

    @Override
    public List<PackageSnapshot> trainPackageSnapshots(UUID trainId) {
        Object train = rawTrain(trainId);
        if (train == null) {
            return List.of();
        }
        Object carriages = read(train, TRAIN_CARRIAGES);
        if (!(carriages instanceof Collection<?> collection)) {
            return List.of();
        }
        List<PackageSnapshot> packages = new ArrayList<>();
        for (Object carriage : collection) {
            Object storage = carriage == null ? null : read(carriage, CARRIAGE_STORAGE);
            Object items = storage == null ? null : invoke(storage, STORAGE_ITEMS);
            if (items instanceof IItemHandler handler) {
                packages.addAll(packageSnapshots(handler));
            }
        }
        return List.copyOf(packages);
    }

    private List<PackageSnapshot> packageSnapshots(IItemHandler inventory) {
        List<PackageSnapshot> packages = new ArrayList<>();
        for (int slot = 0; slot < inventory.getSlots(); slot++) {
            ItemStack stack = inventory.getStackInSlot(slot);
            if (!isPackage(stack)) {
                continue;
            }
            Object address = invokeStatic(PACKAGE_GET_ADDRESS, stack);
            Object order = invokeStatic(PACKAGE_GET_ORDER, stack);
            int orderId = order instanceof Number number ? number.intValue() : 0;
            Object contents = invokeStatic(PACKAGE_GET_CONTENTS, stack);
            List<ItemStack> stacks = new ArrayList<>();
            if (contents instanceof IItemHandler handler) {
                for (int contentSlot = 0; contentSlot < handler.getSlots(); contentSlot++) {
                    ItemStack content = handler.getStackInSlot(contentSlot);
                    if (!content.isEmpty()) {
                        stacks.add(content.copy());
                    }
                }
            }
            packages.add(new PackageSnapshot(address == null ? "" : address.toString(), orderId,
                    List.copyOf(stacks)));
        }
        return List.copyOf(packages);
    }

    @Override
    public List<ItemStack> trainPackages(UUID trainId) {
        Object train = rawTrain(trainId);
        if (train == null) {
            return List.of();
        }
        Object carriages = read(train, TRAIN_CARRIAGES);
        if (!(carriages instanceof Collection<?> collection)) {
            return List.of();
        }
        List<ItemStack> packages = new ArrayList<>();
        for (Object carriage : collection) {
            Object storage = carriage == null ? null : read(carriage, CARRIAGE_STORAGE);
            Object items = storage == null ? null : invoke(storage, STORAGE_ITEMS);
            if (!(items instanceof IItemHandler handler)) {
                continue;
            }
            for (int slot = 0; slot < handler.getSlots(); slot++) {
                ItemStack stack = handler.getStackInSlot(slot);
                if (isPackage(stack)) {
                    packages.add(stack.copy());
                }
            }
        }
        return List.copyOf(packages);
    }

    @Override
    public boolean runMailTransfer(UUID stationId) {
        Object station = rawStation(stationId);
        if (station == null) {
            return false;
        }
        Object result = invoke(station, STATION_MAIL);
        return result == null || result instanceof Boolean bool && bool;
    }

    @Override
    public boolean trainAtStation(UUID trainId, UUID stationId) {
        Object train = rawTrain(trainId);
        if (train == null) {
            return false;
        }
        Object current = invoke(train, TRAIN_CURRENT_STATION);
        return current != null && stationId != null && stationId.equals(read(current, STATION_ID));
    }

    @Override
    public boolean trackGraphAt(ResourceKey<Level> dimension, BlockPos position) {
        if (!available() || dimension == null || position == null || MANAGER_GRAPHS == null
                || GRAPH_NODES == null) {
            return false;
        }
        Object graphs = read(manager(), MANAGER_GRAPHS);
        if (!(graphs instanceof Map<?, ?> map)) {
            return false;
        }
        for (Object graph : map.values()) {
            Object nodes = invoke(graph, GRAPH_NODES);
            if (!(nodes instanceof java.util.Collection<?> collection)) {
                continue;
            }
            for (Object node : collection) {
                try {
                    Object nodeDimension = invoke(node, NODE_DIMENSION);
                    Object location = invoke(node, NODE_LOCATION_VEC);
                    if (!dimension.equals(nodeDimension)
                            || !(location instanceof net.minecraft.world.phys.Vec3 vec)) {
                        continue;
                    }
                    double dx = vec.x - position.getX();
                    double dy = vec.y - position.getY();
                    double dz = vec.z - position.getZ();
                    if (dx * dx + dy * dy + dz * dz <= 64.0) {
                        return true;
                    }
                } catch (RuntimeException ignored) {
                    // A malformed/unloaded node does not prove connectivity.
                }
            }
        }
        return false;
    }

    @Override
    public boolean nameStationAt(ResourceKey<Level> dimension, BlockPos stationPosition, String name) {
        Object blockEntity = blockEntity(dimension, stationPosition);
        if (blockEntity == null || STATION_BE_UPDATE_NAME == null
                || !STATION_BE.isInstance(blockEntity) || name == null || name.isBlank()) {
            return false;
        }
        try {
            Object result = invoke(blockEntity, STATION_BE_UPDATE_NAME, name);
            if (!Boolean.TRUE.equals(result)) {
                Object station = invoke(blockEntity, STATION_BE_GET_STATION);
                com.newfrontiers.NewFrontiers.LOGGER.warn(
                        "Create station rename returned {} at {}; edgePointStation={} snapshot={}",
                        result, stationPosition, station,
                        stationAt(dimension, stationPosition).orElse(null));
                return false;
            }
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    @Override
    public Optional<UUID> assembleTrainAt(ResourceKey<Level> dimension, BlockPos stationPosition,
            UUID owner) {
        Object blockEntity = blockEntity(dimension, stationPosition);
        if (blockEntity == null || STATION_BE_REFRESH == null || STATION_BE_ASSEMBLE == null
                || !STATION_BE.isInstance(blockEntity)) {
            return Optional.empty();
        }
        java.util.Set<UUID> before = new java.util.LinkedHashSet<>();
        for (TrainSnapshot snapshot : trains()) {
            before.add(snapshot.id());
        }
        try {
            invoke(blockEntity, STATION_BE_REFRESH);
            invoke(blockEntity, STATION_BE_ASSEMBLE, owner == null ? UUID.randomUUID() : owner);
        } catch (RuntimeException e) {
            return Optional.empty();
        }
        return trains().stream().map(TrainSnapshot::id).filter(id -> !before.contains(id))
                .findFirst();
    }

    @Override
    public boolean attachPackagePortAt(ResourceKey<Level> dimension, BlockPos stationPosition,
            BlockPos portPosition) {
        Object stationEntity = blockEntity(dimension, stationPosition);
        Object portEntity = blockEntity(dimension, portPosition);
        if (stationEntity == null || portEntity == null || STATION_BE_ATTACH == null
                || !STATION_BE.isInstance(stationEntity) || !PACKAGE_PORT_BE.isInstance(portEntity)) {
            return false;
        }
        try {
            invoke(stationEntity, STATION_BE_ATTACH, portEntity);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    @Override
    public boolean setPackagePortAddressAt(ResourceKey<Level> dimension, BlockPos portPosition,
            String address) {
        Object portEntity = blockEntity(dimension, portPosition);
        if (portEntity == null || PORT_BE_FILTER == null || !PACKAGE_PORT_BE.isInstance(portEntity)
                || address == null || address.isBlank()) {
            return false;
        }
        try {
            write(portEntity, PORT_BE_FILTER, address);
            if (PORT_BE_ACCEPTS != null) {
                write(portEntity, PORT_BE_ACCEPTS, Boolean.TRUE);
            }
            if (PORT_BE_FILTER_CHANGED != null) {
                invoke(portEntity, PORT_BE_FILTER_CHANGED);
            }
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    @Override
    public boolean configureStationAt(ResourceKey<Level> dimension, BlockPos stationPosition,
            BlockPos trackPosition, boolean primaryEast) {
        Object blockEntity = blockEntity(dimension, stationPosition);
        if (blockEntity == null || !STATION_BE.isInstance(blockEntity) || trackPosition == null) {
            return false;
        }
        try {
            java.lang.reflect.Field edgePointField = STATION_BE.getField("edgePoint");
            Object edgePoint = edgePointField.get(blockEntity);
            java.lang.reflect.Field targetTrack = edgePoint.getClass().getDeclaredField("targetTrack");
            targetTrack.setAccessible(true);
            targetTrack.set(edgePoint, trackPosition.subtract(stationPosition));
            java.lang.reflect.Field targetDirection = edgePoint.getClass()
                    .getDeclaredField("targetDirection");
            targetDirection.setAccessible(true);
            Class<?> axisDirection = Class.forName("net.minecraft.core.Direction$AxisDirection");
            targetDirection.set(edgePoint, Enum.valueOf((Class) axisDirection,
                    primaryEast ? "POSITIVE" : "NEGATIVE"));
            java.lang.reflect.Method createEdgePoint = edgePoint.getClass()
                    .getMethod("createEdgePoint");
            try {
                java.lang.reflect.Method invalidate = edgePoint.getClass()
                        .getMethod("invalidateEdgePoint", CompoundTag.class);
                invalidate.invoke(edgePoint, new CompoundTag());
            } catch (ReflectiveOperationException ignored) {
                // Older/newer Create may not expose the invalidation hook.
            }
            java.lang.reflect.Field currentEdgePoint = edgePoint.getClass()
                    .getDeclaredField("edgePoint");
            currentEdgePoint.setAccessible(true);
            currentEdgePoint.set(edgePoint, null);
            Object created = createEdgePoint.invoke(edgePoint);
            if (created != null) {
                currentEdgePoint.set(edgePoint, created);
            }
            if (STATION_BE_TICK != null) {
                invoke(blockEntity, STATION_BE_TICK);
            }
            invoke(blockEntity, STATION_BE_REFRESH);
            return true;
        } catch (ReflectiveOperationException e) {
            return false;
        }
    }

    @Override
    public boolean glueArea(ResourceKey<Level> dimension, BlockPos first, BlockPos second) {
        if (SUPER_GLUE == null || server == null || dimension == null || first == null || second == null) {
            return false;
        }
        net.minecraft.server.level.ServerLevel level = server.getLevel(dimension);
        if (level == null || !level.isLoaded(first) || !level.isLoaded(second)) {
            return false;
        }
        try {
            java.lang.reflect.Method spanMethod = method(SUPER_GLUE, "span", BlockPos.class,
                    BlockPos.class);
            java.lang.reflect.Constructor<?> glueConstructor = constructor(SUPER_GLUE, Level.class,
                    net.minecraft.world.phys.AABB.class);
            if (spanMethod == null || glueConstructor == null) {
                return false;
            }
            Object span = invokeStatic(spanMethod, first, second);
            Object entity = instantiate(glueConstructor, level, span);
            return entity instanceof net.minecraft.world.entity.Entity glueEntity
                    && level.addFreshEntity(glueEntity);
        } catch (RuntimeException e) {
            return false;
        }
    }

    @Override
    public boolean placeCurve(ResourceKey<Level> dimension, BlockPos startPosition,
            BlockPos endPosition, net.minecraft.world.phys.Vec3 startLook,
            net.minecraft.world.phys.Vec3 endLook) {
        if (!available() || dimension == null || startPosition == null || endPosition == null
                || startLook == null || endLook == null || TRACK_SELECT == null
                || TRACK_TRY_CONNECT == null || PLACEMENT_VALID == null) {
            com.newfrontiers.NewFrontiers.LOGGER.warn(
                    "Create curve unavailable: available={} select={} connect={} valid={}",
                    available(), TRACK_SELECT != null, TRACK_TRY_CONNECT != null,
                    PLACEMENT_VALID != null);
            return false;
        }
        net.minecraft.server.level.ServerLevel level = server.getLevel(dimension);
        if (level == null || !level.isLoaded(startPosition) || !level.isLoaded(endPosition)) {
            com.newfrontiers.NewFrontiers.LOGGER.warn("Create curve positions are not loaded");
            return false;
        }
        net.minecraft.world.level.block.state.BlockState endState = level.getBlockState(endPosition);
        if (!TRACK_INTERFACE.isInstance(endState.getBlock())) {
            com.newfrontiers.NewFrontiers.LOGGER.warn("Create curve end block is not track: {}",
                    endState);
            return false;
        }
        try {
            net.minecraft.world.item.ItemStack stack = new net.minecraft.world.item.ItemStack(
                    net.minecraft.core.registries.BuiltInRegistries.ITEM.get(
                            net.minecraft.resources.ResourceLocation.parse("create:track")), 64);
            com.mojang.authlib.GameProfile profile = new com.mojang.authlib.GameProfile(
                    UUID.randomUUID(), "NewFrontiersCurveBuilder");
            net.minecraft.server.level.ServerPlayer player = new net.minecraft.server.level.ServerPlayer(
                    server, level, profile, net.minecraft.server.level.ClientInformation.createDefault());
            player.getAbilities().instabuild = true;
            player.setPos(endPosition.getX() + 0.5, endPosition.getY(), endPosition.getZ() + 0.5);
            net.minecraft.world.phys.Vec3 normalized = endLook.normalize();
            player.setYRot((float) Math.toDegrees(Math.atan2(-normalized.x, normalized.z)));
            player.setXRot((float) -Math.toDegrees(Math.asin(normalized.y)));
            player.getInventory().selected = 0;
            player.getInventory().setItem(0, stack);
            Object selected = invokeStatic(TRACK_SELECT, level, startPosition, startLook, stack);
            if (!Boolean.TRUE.equals(selected)) {
                com.newfrontiers.NewFrontiers.LOGGER.warn(
                        "Create curve selection failed at {}", startPosition);
                return false;
            }
            Object info = invokeStatic(TRACK_TRY_CONNECT, level, player, endPosition, endState, stack,
                    false, false);
            if (info == null) {
                com.newfrontiers.NewFrontiers.LOGGER.warn(
                        "Create curve tryConnect threw for {} -> {}", startPosition, endPosition);
                return false;
            }
            boolean valid = Boolean.TRUE.equals(read(info, PLACEMENT_VALID));
            if (!valid) {
                com.newfrontiers.NewFrontiers.LOGGER.warn(
                        "Create curve rejected {} -> {}: {}", startPosition, endPosition,
                        read(info, PLACEMENT_MESSAGE));
            } else {
                Object manager = manager();
                if (manager != null) {
                    invoke(manager, MANAGER_DIRTY);
                }
            }
            return valid;
        } catch (RuntimeException e) {
            return false;
        }
    }

    @Override
    public boolean curveConnected(ResourceKey<Level> dimension, BlockPos startPosition,
            BlockPos endPosition) {        if (server == null || dimension == null || startPosition == null || endPosition == null
                || TRACK_BE_CONNECTIONS == null) {
            return false;
        }
        net.minecraft.server.level.ServerLevel level = server.getLevel(dimension);
        if (level == null || !level.isLoaded(startPosition) || !level.isLoaded(endPosition)) {
            return false;
        }
        net.minecraft.world.level.block.entity.BlockEntity start = level.getBlockEntity(startPosition);
        net.minecraft.world.level.block.entity.BlockEntity end = level.getBlockEntity(endPosition);
        if (!TRACK_BE.isInstance(start) || !TRACK_BE.isInstance(end)) {
            return false;
        }
        Object startConnections = invoke(start, TRACK_BE_CONNECTIONS);
        Object endConnections = invoke(end, TRACK_BE_CONNECTIONS);
        return startConnections instanceof Map<?, ?> startMap && startMap.containsKey(endPosition)
                && endConnections instanceof Map<?, ?> endMap && endMap.containsKey(startPosition);
    }

    @Override
    public boolean restorePackagePortBuffer(UUID stationId, BlockPos portPosition) {
        if (!packagePortLoaded(stationId, portPosition) || PORT_RESTORE == null) {
            return false;
        }
        Object station = rawStation(stationId);
        if (station == null) {
            return false;
        }
        Object ports = read(station, STATION_PORTS);
        if (!(ports instanceof Map<?, ?> map)) {
            return false;
        }
        Object port = map.get(portPosition);
        if (port == null) {
            return false;
        }
        ResourceKey<Level> dimension = (ResourceKey<Level>) read(station, STATION_DIMENSION);
        var level = dimension == null ? null : server.getLevel(dimension);
        if (level == null) {
            return false;
        }
        var blockEntity = level.getBlockEntity(portPosition);
        Object inventory = blockEntity == null ? null : read(blockEntity, PORT_BE_INVENTORY);
        if (!(inventory instanceof IItemHandlerModifiable handler)) {
            return false;
        }
        invoke(port, PORT_RESTORE, handler);
        return true;
    }

    @Override
    public boolean packagePortLoaded(UUID stationId, BlockPos portPosition) {
        Object station = rawStation(stationId);
        if (station == null || portPosition == null || server == null) {
            return false;
        }
        ResourceKey<Level> dimension = (ResourceKey<Level>) read(station, STATION_DIMENSION);
        var level = dimension == null ? null : server.getLevel(dimension);
        if (level == null || !level.isLoaded(portPosition)) {
            return false;
        }
        var blockEntity = level.getBlockEntity(portPosition);
        return blockEntity != null && PACKAGE_PORT_BE != null
                && PACKAGE_PORT_BE.isInstance(blockEntity);
    }

    @Override
    public List<BlockPos> trackGraphNodes(ResourceKey<Level> dimension, BlockPos center, int radius) {        List<BlockPos> result = new ArrayList<>();
        Object manager = manager();
        if (!available() || manager == null || dimension == null || center == null
                || GRAPH_NODES == null) {
            return result;
        }
        Object graphs = read(manager, MANAGER_GRAPHS);
        if (!(graphs instanceof Map<?, ?> map)) {
            return result;
        }
        double maxDistance = (double) radius * radius;
        for (Object graph : map.values()) {
            Object nodes = invoke(graph, GRAPH_NODES);
            if (!(nodes instanceof Iterable<?> nodeMap)) {
                continue;
            }
            for (Object nodeLocation : nodeMap) {
                Object nodeDimension = invoke(nodeLocation, NODE_DIMENSION);
                Object location = invoke(nodeLocation, NODE_LOCATION_VEC);
                if (!dimension.equals(nodeDimension) || !(location instanceof net.minecraft.world.phys.Vec3 vec)) {
                    continue;
                }
                if (vec.distanceToSqr(center.getX() + 0.5, center.getY(), center.getZ() + 0.5)
                        > maxDistance) {
                    continue;
                }
                BlockPos pos = BlockPos.containing(vec);
                if (!result.contains(pos)) {
                    result.add(pos);
                }
            }
        }
        return result;
    }

    @Override
    public String trackGraphReport(ResourceKey<Level> dimension, BlockPos center, int radius) {
        StringBuilder report = new StringBuilder();
        Object manager = manager();
        if (!available() || manager == null || dimension == null || center == null
                || GRAPH_NODES == null || GRAPH_LOCATE_NODE == null || GRAPH_CONNECTIONS == null) {
            return "graph diagnostics unavailable";
        }
        Object graphs = read(manager, MANAGER_GRAPHS);
        if (!(graphs instanceof Map<?, ?> map)) {
            return "graph map unavailable";
        }
        double maxDistance = (double) radius * radius;
        for (Object graph : map.values()) {
            Object nodes = invoke(graph, GRAPH_NODES);
            if (!(nodes instanceof Iterable<?> locations)) {
                continue;
            }
            for (Object location : locations) {
                Object dim = invoke(location, NODE_DIMENSION);
                Object vec = invoke(location, NODE_LOCATION_VEC);
                if (!dimension.equals(dim) || !(vec instanceof net.minecraft.world.phys.Vec3 point)
                        || point.distanceToSqr(center.getX() + 0.5, center.getY(),
                                center.getZ() + 0.5) > maxDistance) {
                    continue;
                }
                Object node = invoke(graph, GRAPH_LOCATE_NODE, location);
                Object connections = node == null ? null : invoke(graph, GRAPH_CONNECTIONS, node);
                int count = connections instanceof Map<?, ?> connectionMap
                        ? connectionMap.size() : -1;
                report.append(BlockPos.containing(point).toShortString()).append("=").append(count)
                        .append("(");
                if (connections instanceof Map<?, ?> connectionMap) {
                    for (Object neighbor : connectionMap.keySet()) {
                        Object neighborLocation = invoke(neighbor, NODE_GET_LOCATION);
                        Object neighborVec = neighborLocation == null ? null
                                : invoke(neighborLocation, NODE_LOCATION_VEC);
                        if (neighborVec instanceof net.minecraft.world.phys.Vec3 nv) {
                            report.append(BlockPos.containing(nv).toShortString()).append(' ');
                        }
                    }
                }
                report.append(") ");
            }
        }
        return report.length() == 0 ? "no graph nodes" : report.toString().trim();
    }

    private Object blockEntity(ResourceKey<Level> dimension, BlockPos position) {
        if (server == null || dimension == null || position == null) {
            return null;
        }
        net.minecraft.server.level.ServerLevel level = server.getLevel(dimension);
        return level == null || !level.isLoaded(position) ? null : level.getBlockEntity(position);
    }

    private Object rawTrain(UUID trainId) {
        Object manager = manager();
        if (!available() || trainId == null || manager == null) {
            return null;
        }
        Object value = read(manager, MANAGER_TRAINS);
        return value instanceof Map<?, ?> map ? map.get(trainId) : null;
    }

    private Object rawStation(UUID stationId) {
        if (stationId == null) {
            return null;
        }
        for (StationSnapshot snapshot : stations()) {
            if (snapshot.id().equals(stationId)) {
                return findStationById(snapshot.id());
            }
        }
        return null;
    }

    private Object findStationById(UUID id) {
        Object manager = manager();
        if (manager == null) {
            return null;
        }
        Object value = read(manager, MANAGER_GRAPHS);
        if (!(value instanceof Map<?, ?> map)) {
            return null;
        }
        Object stationType = read(null, EDGE_STATION);
        for (Object graph : map.values()) {
            Object points = invoke(graph, GRAPH_POINTS, stationType);
            if (points instanceof Collection<?> collection) {
                for (Object station : collection) {
                    if (id.equals(read(station, STATION_ID))) {
                        return station;
                    }
                }
            }
        }
        return null;
    }

    private Object findStationByName(Object graph, String name) {
        Object points = invoke(graph, GRAPH_POINTS, read(null, EDGE_STATION));
        if (points instanceof Collection<?> collection) {
            for (Object station : collection) {
                if (name != null && name.equals(read(station, STATION_NAME))) {
                    return station;
                }
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private IItemHandlerModifiable portInventory(Object station, BlockPos position, Object port) {
        if (server != null) {
            ResourceKey<Level> dimension = (ResourceKey<Level>) read(station, STATION_DIMENSION);
            var level = dimension == null ? null : server.getLevel(dimension);
            if (level != null && level.isLoaded(position)) {
                var be = level.getBlockEntity(position);
                if (be != null && PACKAGE_PORT_BE != null && PACKAGE_PORT_BE.isInstance(be)) {
                    Object inventory = read(be, PORT_BE_INVENTORY);
                    if (inventory instanceof IItemHandlerModifiable handler) {
                        return handler;
                    }
                }
            }
        }
        Object offline = read(port, PORT_OFFLINE);
        return offline instanceof IItemHandlerModifiable handler ? handler : null;
    }

    private boolean isPackage(ItemStack stack) {
        Object result = invokeStatic(PACKAGE_IS_PACKAGE, stack);
        return Boolean.TRUE.equals(result);
    }

    private static int countPackages(IItemHandler inventory) {
        int count = 0;
        for (int slot = 0; slot < inventory.getSlots(); slot++) {
            Object result = invokeStatic(PACKAGE_IS_PACKAGE, inventory.getStackInSlot(slot));
            if (Boolean.TRUE.equals(result)) {
                count++;
            }
        }
        return count;
    }

    private String statusString(Object status) {
        if (status == null) {
            return "";
        }
        return "nav=" + read(status, STATUS_NAVIGATION)
                + " track=" + read(status, STATUS_TRACK)
                + " conductor=" + read(status, STATUS_CONDUCTOR);
    }

    private String componentString(Object component) {
        if (component == null) {
            return "";
        }
        Object value = invoke(component, COMPONENT_STRING);
        return value == null ? "" : value.toString();
    }

    private HolderLookup.Provider provider() {
        return server.registryAccess();
    }

    private static Class<?> load(String name) {
        try {
            return Class.forName(name, false, CreateRailwayAdapterImpl.class.getClassLoader());
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Field field(Class<?> owner, String name) {
        if (owner == null) {
            return null;
        }
        try {
            return owner.getField(name);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Field declaredField(Class<?> owner, String name) {
        if (owner == null) {
            return null;
        }
        try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Method method(Class<?> owner, String name, Class<?>... parameterTypes) {        if (owner == null) {
            return null;
        }
        try {
            return owner.getMethod(name, parameterTypes);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Constructor<?> constructor(Class<?> owner, Class<?>... parameterTypes) {
        if (owner == null) {
            return null;
        }
        try {
            return owner.getConstructor(parameterTypes);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Class<?> findClass(String name) {
        return load(name);
    }

    private static Object read(Object target, Field field) {
        if (field == null) {
            return null;
        }
        try {
            return field.get(target);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void write(Object target, Field field, Object value) {
        if (field == null) {
            return;
        }
        try {
            field.set(target, value);
        } catch (Throwable ignored) {
            // fail closed; callers do not claim success when a write fails
        }
    }

    private static Object invoke(Object target, Method method, Object... args) {
        if (method == null || target == null) {
            return null;
        }
        try {
            return method.invoke(target, args);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object invokeStatic(Method method, Object... args) {
        if (method == null) {
            return null;
        }
        try {
            return method.invoke(null, args);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object instantiate(Constructor<?> constructor, Object... args) {
        if (constructor == null) {
            return null;
        }
        try {
            return constructor.newInstance(args);
        } catch (Throwable ignored) {
            return null;
        }
    }
}

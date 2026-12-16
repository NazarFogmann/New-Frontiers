// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.logistics.LogisticsRequest;
import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;

/**
 * Physical package-based cargo staging and verification.
 *
 * <p>Items are extracted from a real source Container, placed into a real Create package, and inserted
 * into a real station package port. Create's mail transfer moves packages onto and off real trains.
 * No abstract stock is changed and no package is fabricated.</p>
 */
public final class RailwayCargoService {
    private final NewFrontiersWorldData data;
    private final CreateRailwayAdapter adapter;
    private final RailwayStationService stations;
    private final MinecraftServer server;

    public RailwayCargoService(NewFrontiersWorldData data, CreateRailwayAdapter adapter,
            RailwayStationService stations, MinecraftServer server) {
        this.data = Objects.requireNonNull(data, "data");
        this.adapter = Objects.requireNonNull(adapter, "adapter");
        this.stations = Objects.requireNonNull(stations, "stations");
        this.server = server;
    }

    public CargoManifest stage(UUID requestId, BlockPos sourceContainer, int quantity, long tick)
            throws SettlementDataException {
        LogisticsRequest request = data.logisticsRequest(requestId)
                .orElseThrow(() -> new SettlementDataException("unknown logistics request: " + requestId));
        if (request.isTerminal()) {
            throw new SettlementDataException("request is already " + request.status());
        }
        Waypoint sourceWaypoint = data.waypoint(request.sourceWaypoint())
                .orElseThrow(() -> new SettlementDataException("source waypoint is missing"));
        Waypoint destinationWaypoint = data.waypoint(request.destinationWaypoint())
                .orElseThrow(() -> new SettlementDataException("destination waypoint is missing"));
        RailwayStation source = stations.byWaypoint(sourceWaypoint.id(), RailwayStationRole.SOURCE)
                .or(() -> stations.byWaypoint(sourceWaypoint.id(), null))
                .orElseThrow(() -> new SettlementDataException("source station is not registered"));
        RailwayStation destination = stations.byWaypoint(destinationWaypoint.id(), RailwayStationRole.DESTINATION)
                .or(() -> stations.byWaypoint(destinationWaypoint.id(), null))
                .orElseThrow(() -> new SettlementDataException("destination station is not registered"));
        List<CreateRailwayAdapter.PortSnapshot> sourcePorts = adapter.ports(source.createStationId());
        if (sourcePorts.isEmpty()) {
            throw new SettlementDataException("source station has no real package port");
        }
        var destinationLive = adapter.station(destination.createStationId())
                .orElseThrow(() -> new SettlementDataException("destination Create station is unavailable"));
        String address = destinationLive.name();
        if (address == null || address.isBlank()) {
            throw new SettlementDataException("destination Create station has no package address");
        }
        UUID manifestId = UUID.randomUUID();
        int orderId = manifestId.hashCode() & 0x7fffffff;
        Container container = container(source, sourceContainer);
        if (container == null) {
            throw new SettlementDataException("source container is missing or its chunk is unloaded");
        }
        int available = countMatching(container, request.resource());
        if (available < quantity) {
            throw new SettlementDataException("source container has " + available + " matching item(s), requested "
                    + quantity);
        }
        List<ItemStack> extracted = extract(container, request.resource(), quantity);
        if (extracted.stream().mapToInt(ItemStack::getCount).sum() != quantity) {
            restore(container, extracted);
            throw new SettlementDataException("source extraction failed; no cargo was reserved");
        }
        Optional<ItemStack> packageStack = adapter.createPackage(extracted, address, orderId);
        if (packageStack.isEmpty()) {
            restore(container, extracted);
            throw new SettlementDataException("Create package creation failed");
        }
        BlockPos port = sourcePorts.getFirst().position();
        if (!adapter.insertPackage(source.createStationId(), port, packageStack.get())) {
            restore(container, extracted);
            throw new SettlementDataException("Create package port rejected the package");
        }
        CargoManifest manifest = new CargoManifest(manifestId, requestId, source.id(), destination.id(),
                request.resource(), quantity, quantity, 0, 0, RailwayCargoState.RESERVED, null, address,
                orderId, tick, tick, "physical cargo package staged in source port");
        data.addCargoManifest(manifest);
        return manifest;
    }

    private boolean stationLoaded(RailwayStation station) {
        if (server == null || station == null) {
            return false;
        }
        ServerLevel level = server.getLevel(station.dimension());
        return level != null && level.isLoaded(station.position());
    }

    /** Polls actual package locations; never infers delivery from a route or schedule. */
    public CargoManifest poll(UUID manifestId, long tick) throws SettlementDataException {
        CargoManifest manifest = data.cargoManifest(manifestId)
                .orElseThrow(() -> new SettlementDataException("unknown cargo manifest: " + manifestId));
        if (manifest.state().isTerminal()) {
            return manifest;
        }
        RailwayStation source = data.railwayStation(manifest.sourceStationId())
                .orElseThrow(() -> new SettlementDataException("manifest source station is missing"));
        RailwayStation destination = data.railwayStation(manifest.destinationStationId())
                .orElseThrow(() -> new SettlementDataException("manifest destination station is missing"));
        List<CreateRailwayAdapter.PortSnapshot> sourcePorts = adapter.ports(source.createStationId());
        List<CreateRailwayAdapter.PortSnapshot> destinationPorts = adapter.ports(destination.createStationId());
        if (sourcePorts.isEmpty() || destinationPorts.isEmpty()) {
            if (!stationLoaded(source) || !stationLoaded(destination)) {
                // Unloaded chunks are deferred, never interpreted as empty ports or lost cargo.
                return manifest;
            }
            return transition(manifest, RailwayCargoState.RECOVERY_REQUIRED, tick,
                    "source or destination package port is unavailable");
        }
        if (!adapter.packagePortLoaded(destination.createStationId(),
                destinationPorts.getFirst().position())) {
            return manifest;
        }
        adapter.restorePackagePortBuffer(destination.createStationId(),
                destinationPorts.getFirst().position());
        boolean inSource = hasOrder(adapter.packageSnapshotsAt(source.createStationId(),
                sourcePorts.getFirst().position()), manifest.packageOrderId());
        List<CreateRailwayAdapter.PackageSnapshot> trainPackages = manifest.trainId() == null
                ? List.of() : adapter.trainPackageSnapshots(manifest.trainId());
        boolean onTrain = hasOrder(trainPackages, manifest.packageOrderId());
        List<CreateRailwayAdapter.PackageSnapshot> destinationPackages =
                adapter.packageSnapshotsAt(destination.createStationId(), destinationPorts.getFirst().position());
        CreateRailwayAdapter.PackageSnapshot atDestination = findOrder(destinationPackages,
                manifest.packageOrderId());
        if (atDestination != null) {
            int delivered = matchingQuantity(atDestination, manifest.resource());
            if (delivered == manifest.requestedQuantity()) {
                CargoManifest deliveredManifest = manifest.withQuantities(manifest.reservedQuantity(),
                        manifest.loadedQuantity(), delivered, tick,
                        "physical package verified in destination port");
                return advanceTo(deliveredManifest, RailwayCargoState.DELIVERED, tick,
                        "physical package verified in destination port");
            }
            if (delivered > 0) {
                CargoManifest partial = manifest.withQuantities(manifest.reservedQuantity(),
                        manifest.loadedQuantity(), delivered, tick, "partial package contents observed");
                return advanceTo(partial, RailwayCargoState.PARTIALLY_DELIVERED, tick,
                        "destination package is physically short");
            }
        }
        if (onTrain) {
            CargoManifest loaded = manifest.withQuantities(manifest.reservedQuantity(),
                    manifest.requestedQuantity(), 0, tick, "package physically present on train");
            if (loaded.state() == RailwayCargoState.LOADED) {
                return loaded;
            }
            if (loaded.state() == RailwayCargoState.RESERVED
                    || loaded.state() == RailwayCargoState.LOADING) {
                CargoManifest loading = transition(loaded, RailwayCargoState.LOADING, tick,
                        "package observed on train");
                return transition(loading, RailwayCargoState.LOADED, tick,
                        "package physically loaded on train");
            }
            return loaded;
        }
        if (inSource) {
            return manifest;
        }
        return transition(manifest, RailwayCargoState.RECOVERY_REQUIRED, tick,
                "package is no longer in source port, train or destination port");
    }

    public boolean verifyDestination(UUID manifestId) throws SettlementDataException {
        CargoManifest manifest = data.cargoManifest(manifestId)
                .orElseThrow(() -> new SettlementDataException("unknown cargo manifest: " + manifestId));
        RailwayStation destination = data.railwayStation(manifest.destinationStationId())
                .orElseThrow(() -> new SettlementDataException("destination station is missing"));
        List<CreateRailwayAdapter.PortSnapshot> ports = adapter.ports(destination.createStationId());
        if (ports.isEmpty()) {
            return false;
        }
        if (!adapter.packagePortLoaded(destination.createStationId(), ports.getFirst().position())) {
            return false;
        }
        adapter.restorePackagePortBuffer(destination.createStationId(), ports.getFirst().position());
        CreateRailwayAdapter.PackageSnapshot packageSnapshot = findOrder(
                adapter.packageSnapshotsAt(destination.createStationId(), ports.getFirst().position()),
                manifest.packageOrderId());
        return packageSnapshot != null
                && matchingQuantity(packageSnapshot, manifest.resource()) == manifest.requestedQuantity();
    }

    public CargoManifest manifest(UUID id) {
        return data.cargoManifest(id).orElse(null);
    }

    public List<CargoManifest> manifests() {
        return data.cargoManifests();
    }

    private CargoManifest transition(CargoManifest manifest, RailwayCargoState next, long tick, String message)
            throws SettlementDataException {
        if (manifest.state() == next) {
            return manifest;
        }
        if (!manifest.state().canTransitionTo(next)) {
            return manifest;
        }
        CargoManifest updated = manifest.withState(next, tick, message);
        data.updateCargoManifest(updated);
        return updated;
    }

    private CargoManifest advanceTo(CargoManifest manifest, RailwayCargoState target, long tick,
            String message) throws SettlementDataException {
        CargoManifest current = manifest;
        for (RailwayCargoState step : List.of(RailwayCargoState.LOADING, RailwayCargoState.LOADED,
                RailwayCargoState.IN_TRANSIT, RailwayCargoState.UNLOADING, target)) {
            if (current.state() == target) {
                break;
            }
            if (current.state().canTransitionTo(step)) {
                current = transition(current, step, tick, message);
            }
        }
        return current;
    }

    private Container container(RailwayStation station, BlockPos position) {
        if (position == null) {
            return null;
        }
        ServerLevel level = server.getLevel(station.dimension());
        if (level == null || !level.isLoaded(position)) {
            return null;
        }
        return level.getBlockEntity(position) instanceof Container container ? container : null;
    }

    private static int countMatching(Container container, ItemResource resource) {
        int count = 0;
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            ItemStack stack = container.getItem(slot);
            if (!stack.isEmpty() && ItemResource.fromStack(stack).equals(resource)) {
                count += stack.getCount();
            }
        }
        return count;
    }

    private static List<ItemStack> extract(Container container, ItemResource resource, int quantity) {
        List<ItemStack> extracted = new ArrayList<>();
        int remaining = quantity;
        for (int slot = 0; slot < container.getContainerSize() && remaining > 0; slot++) {
            ItemStack stack = container.getItem(slot);
            if (stack.isEmpty() || !ItemResource.fromStack(stack).equals(resource)) {
                continue;
            }
            int take = Math.min(remaining, stack.getCount());
            ItemStack copy = stack.copy();
            copy.setCount(take);
            extracted.add(copy);
            stack.shrink(take);
            container.setItem(slot, stack.isEmpty() ? ItemStack.EMPTY : stack);
            remaining -= take;
        }
        container.setChanged();
        return extracted;
    }

    private static void restore(Container container, List<ItemStack> stacks) {
        for (ItemStack stack : stacks) {
            ItemStack remaining = stack.copy();
            for (int slot = 0; slot < container.getContainerSize() && !remaining.isEmpty(); slot++) {
                ItemStack existing = container.getItem(slot);
                if (existing.isEmpty()) {
                    container.setItem(slot, remaining);
                    remaining = ItemStack.EMPTY;
                } else if (ItemStack.isSameItemSameComponents(existing, remaining)
                        && existing.getCount() < existing.getMaxStackSize()) {
                    int space = existing.getMaxStackSize() - existing.getCount();
                    int move = Math.min(space, remaining.getCount());
                    existing.grow(move);
                    remaining.shrink(move);
                    container.setItem(slot, existing);
                }
            }
        }
        container.setChanged();
    }

    private static boolean hasOrder(List<CreateRailwayAdapter.PackageSnapshot> packages, int orderId) {
        return packages.stream().anyMatch(packageSnapshot -> packageSnapshot.orderId() == orderId);
    }

    private static CreateRailwayAdapter.PackageSnapshot findOrder(
            List<CreateRailwayAdapter.PackageSnapshot> packages, int orderId) {
        return packages.stream().filter(packageSnapshot -> packageSnapshot.orderId() == orderId)
                .findFirst().orElse(null);
    }

    private static int matchingQuantity(CreateRailwayAdapter.PackageSnapshot packageSnapshot,
            ItemResource resource) {
        int count = 0;
        for (ItemStack stack : packageSnapshot.contents()) {
            if (!stack.isEmpty() && ItemResource.fromStack(stack).equals(resource)) {
                count += stack.getCount();
            }
        }
        return count;
    }
}

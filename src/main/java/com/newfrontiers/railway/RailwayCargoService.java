// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.logistics.LogisticsRequest;
import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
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
    private static final int ORDER_ID_ATTEMPTS = 64;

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
        if (quantity <= 0) {
            throw new SettlementDataException("cargo stage quantity must be positive");
        }
        LogisticsRequest request = data.logisticsRequest(requestId)
                .orElseThrow(() -> new SettlementDataException("unknown logistics request: " + requestId));
        if (request.isTerminal()) {
            throw new SettlementDataException("request is already " + request.status());
        }
        if (quantity != request.requestedQuantity()) {
            throw new SettlementDataException("staged quantity " + quantity
                    + " must equal logistics request quantity " + request.requestedQuantity());
        }
        if (data.cargoManifests().stream()
                .anyMatch(existing -> existing.requestId().equals(requestId)
                        && !existing.state().isTerminal())) {
            throw new SettlementDataException(
                    "a non-terminal cargo manifest already exists for this request");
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
        List<CreateRailwayAdapter.PortSnapshot> sourcePorts = sortedPorts(
                adapter.ports(source.createStationId()));
        if (sourcePorts.isEmpty()) {
            throw new SettlementDataException("source station has no real package port");
        }
        var destinationLive = adapter.station(destination.createStationId())
                .orElseThrow(() -> new SettlementDataException("destination Create station is unavailable"));
        String address = destinationLive.name();
        if (address == null || address.isBlank()) {
            throw new SettlementDataException("destination Create station has no package address");
        }
        CreateRailwayAdapter.PortSnapshot stagingPort = sourcePorts.stream()
                .filter(port -> adapter.packagePortLoaded(source.createStationId(), port.position()))
                .findFirst().orElse(null);
        if (stagingPort == null) {
            throw new SettlementDataException(
                    "source package port is not loaded; refusing to stage into the offline buffer");
        }
        UUID manifestId = UUID.randomUUID();
        Set<Integer> usedOrderIds = new HashSet<>();
        for (CargoManifest existing : data.cargoManifests()) {
            usedOrderIds.add(existing.packageOrderId());
        }
        int orderId = allocateOrderId(manifestId, usedOrderIds);
        CargoManifest manifest = new CargoManifest(manifestId, requestId, source.id(), destination.id(),
                request.resource(), quantity, quantity, 0, 0, RailwayCargoState.RESERVED, null, address,
                orderId, tick, tick, "physical cargo package staged in source port");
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
        boolean manifestAdded = false;
        try {
            data.addCargoManifest(manifest);
            manifestAdded = true;
            Optional<ItemStack> packageStack = adapter.createPackage(extracted, address, orderId);
            if (packageStack.isEmpty()) {
                throw new SettlementDataException("Create package creation failed");
            }
            if (!adapter.insertPackage(source.createStationId(), stagingPort.position(),
                    packageStack.get())) {
                throw new SettlementDataException("Create package port rejected the package");
            }
            return manifest;
        } catch (SettlementDataException | RuntimeException e) {
            restore(container, extracted);
            if (manifestAdded) {
                try {
                    data.removeCargoManifest(manifestId);
                } catch (SettlementDataException | RuntimeException rollback) {
                    e.addSuppressed(rollback);
                }
            }
            throw e;
        }
    }

    /** Deterministic bounded order-id allocation that avoids every persisted package order id. */
    static int allocateOrderId(UUID seed, Set<Integer> usedOrderIds) throws SettlementDataException {
        int candidate = seed.hashCode() & 0x7fffffff;
        for (int attempt = 0; attempt < ORDER_ID_ATTEMPTS; attempt++) {
            if (!usedOrderIds.contains(candidate)) {
                return candidate;
            }
            candidate = (candidate + 1) & 0x7fffffff;
        }
        throw new SettlementDataException(
                "could not allocate a unique package order id after " + ORDER_ID_ATTEMPTS + " attempts");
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
        List<CreateRailwayAdapter.PortSnapshot> sourcePorts = sortedPorts(
                adapter.ports(source.createStationId()));
        List<CreateRailwayAdapter.PortSnapshot> destinationPorts = sortedPorts(
                adapter.ports(destination.createStationId()));
        if (sourcePorts.isEmpty() || destinationPorts.isEmpty()) {
            if (!stationLoaded(source) || !stationLoaded(destination)) {
                // Unloaded chunks are deferred, never interpreted as empty ports or lost cargo.
                return manifest;
            }
            return transition(manifest, RailwayCargoState.RECOVERY_REQUIRED, tick,
                    "source or destination package port is unavailable");
        }
        boolean destinationObserved = false;
        boolean allDestinationPortsObserved = true;
        CreateRailwayAdapter.PackageSnapshot atDestination = null;
        for (CreateRailwayAdapter.PortSnapshot port : destinationPorts) {
            if (!adapter.packagePortLoaded(destination.createStationId(), port.position())) {
                allDestinationPortsObserved = false;
                continue;
            }
            destinationObserved = true;
            adapter.restorePackagePortBuffer(destination.createStationId(), port.position());
            CreateRailwayAdapter.PackageSnapshot found = findPackage(
                    adapter.packageSnapshotsAt(destination.createStationId(), port.position()), manifest);
            if (found != null) {
                atDestination = found;
                break;
            }
        }
        if (!destinationObserved) {
            return manifest;
        }
        List<CreateRailwayAdapter.PackageSnapshot> trainPackages = manifest.trainId() == null
                ? List.of() : adapter.trainPackageSnapshots(manifest.trainId());
        boolean onTrain = findPackage(trainPackages, manifest) != null;
        if (atDestination != null) {
            int delivered = Math.min(matchingQuantity(atDestination, manifest.resource()),
                    manifest.requestedQuantity());
            if (delivered > 0) {
                return observeDestination(manifest, delivered, tick);
            }
        }
        if (onTrain) {
            int loadedQuantity = Math.max(manifest.loadedQuantity(), manifest.requestedQuantity());
            CargoManifest loaded = manifest.withQuantities(manifest.reservedQuantity(), loadedQuantity,
                    manifest.deliveredQuantity(), tick, "package physically present on train");
            if (loaded.state() == RailwayCargoState.LOADED) {
                return persistQuantitiesIfChanged(manifest, loaded);
            }
            if (loaded.state() == RailwayCargoState.RESERVED
                    || loaded.state() == RailwayCargoState.LOADING) {
                CargoManifest loading = transition(loaded, RailwayCargoState.LOADING, tick,
                        "package observed on train");
                return transition(loading, RailwayCargoState.LOADED, tick,
                        "package physically loaded on train");
            }
            return persistQuantitiesIfChanged(manifest, loaded);
        }
        boolean sourceObserved = true;
        boolean inSource = false;
        for (CreateRailwayAdapter.PortSnapshot port : sourcePorts) {
            if (!adapter.packagePortLoaded(source.createStationId(), port.position())) {
                sourceObserved = false;
                continue;
            }
            adapter.restorePackagePortBuffer(source.createStationId(), port.position());
            if (findPackage(adapter.packageSnapshotsAt(source.createStationId(), port.position()),
                    manifest) != null) {
                inSource = true;
            }
        }
        if (inSource) {
            return manifest;
        }
        if (!sourceObserved || !allDestinationPortsObserved) {
            // A loaded train/destination snapshot did not show the package, but an unloaded source
            // or destination port is unknown state, never evidence of loss.
            return manifest;
        }
        return transition(manifest, RailwayCargoState.RECOVERY_REQUIRED, tick,
                "package is no longer in source port, train or destination port");
    }

    private CargoManifest observeDestination(CargoManifest manifest, int delivered, long tick)
            throws SettlementDataException {
        boolean full = delivered >= manifest.requestedQuantity();
        RailwayCargoState target = full ? RailwayCargoState.DELIVERED
                : RailwayCargoState.PARTIALLY_DELIVERED;
        String message = full ? "physical package verified in destination port"
                : "destination package is physically short";
        int loaded = Math.max(manifest.loadedQuantity(), delivered);
        int reserved = manifest.reservedQuantity();
        if (manifest.state() == target) {
            if (manifest.deliveredQuantity() == delivered && manifest.loadedQuantity() == loaded) {
                return manifest;
            }
            CargoManifest updated = manifest.withQuantities(reserved, loaded, delivered, tick, message);
            data.updateCargoManifest(updated);
            return updated;
        }
        if (manifest.state() == RailwayCargoState.PARTIALLY_DELIVERED
                && target == RailwayCargoState.DELIVERED) {
            CargoManifest updated = new CargoManifest(manifest.id(), manifest.requestId(),
                    manifest.sourceStationId(), manifest.destinationStationId(), manifest.resource(),
                    manifest.requestedQuantity(), reserved, loaded, delivered, target, manifest.trainId(),
                    manifest.packageAddress(), manifest.packageOrderId(), manifest.createdTick(),
                    Math.max(tick, manifest.createdTick()), message);
            data.updateCargoManifest(updated);
            return updated;
        }
        CargoManifest base = manifest.withQuantities(reserved, loaded, delivered, tick, message);
        CargoManifest advanced = advanceToPersisted(base, target, tick, message);
        if (advanced.state() == manifest.state()) {
            return persistQuantitiesIfChanged(manifest, advanced);
        }
        return advanced;
    }

    private CargoManifest persistQuantitiesIfChanged(CargoManifest original, CargoManifest candidate)
            throws SettlementDataException {
        if (candidate.state() == original.state()
                && candidate.reservedQuantity() == original.reservedQuantity()
                && candidate.loadedQuantity() == original.loadedQuantity()
                && candidate.deliveredQuantity() == original.deliveredQuantity()) {
            return original;
        }
        data.updateCargoManifest(candidate);
        return candidate;
    }

    public boolean verifyDestination(UUID manifestId) throws SettlementDataException {
        CargoManifest manifest = data.cargoManifest(manifestId)
                .orElseThrow(() -> new SettlementDataException("unknown cargo manifest: " + manifestId));
        RailwayStation destination = data.railwayStation(manifest.destinationStationId())
                .orElseThrow(() -> new SettlementDataException("destination station is missing"));
        List<CreateRailwayAdapter.PortSnapshot> ports = sortedPorts(
                adapter.ports(destination.createStationId()));
        if (ports.isEmpty()) {
            return false;
        }
        for (CreateRailwayAdapter.PortSnapshot port : ports) {
            if (!adapter.packagePortLoaded(destination.createStationId(), port.position())) {
                continue;
            }
            adapter.restorePackagePortBuffer(destination.createStationId(), port.position());
            CreateRailwayAdapter.PackageSnapshot packageSnapshot = findPackage(
                    adapter.packageSnapshotsAt(destination.createStationId(), port.position()), manifest);
            if (packageSnapshot != null
                    && matchingQuantity(packageSnapshot, manifest.resource())
                            == manifest.requestedQuantity()) {
                return true;
            }
        }
        return false;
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

    private CargoManifest advanceToPersisted(CargoManifest manifest, RailwayCargoState target, long tick,
            String message) throws SettlementDataException {
        CargoManifest current = manifest;
        for (RailwayCargoState step : List.of(RailwayCargoState.LOADING, RailwayCargoState.LOADED,
                RailwayCargoState.IN_TRANSIT, RailwayCargoState.UNLOADING, target)) {
            if (current.state() == target) {
                break;
            }
            if (current.state().canTransitionTo(step) && current.state() != step) {
                current = transition(current, step, tick, message);
            }
        }
        return current;
    }

    private Container container(RailwayStation station, BlockPos position) {
        if (position == null || server == null) {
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

    private static List<CreateRailwayAdapter.PortSnapshot> sortedPorts(
            List<CreateRailwayAdapter.PortSnapshot> ports) {
        if (ports == null || ports.isEmpty()) {
            return List.of();
        }
        List<CreateRailwayAdapter.PortSnapshot> ordered = new ArrayList<>(ports);
        ordered.sort(Comparator.comparingLong(
                (CreateRailwayAdapter.PortSnapshot port) -> port.position().asLong())
                .thenComparing(port -> port.position().toString()));
        return List.copyOf(ordered);
    }

    private static CreateRailwayAdapter.PackageSnapshot findPackage(
            List<CreateRailwayAdapter.PackageSnapshot> packages, CargoManifest manifest) {
        for (CreateRailwayAdapter.PackageSnapshot packageSnapshot : packages) {
            if (packageSnapshot.orderId() != manifest.packageOrderId()) {
                continue;
            }
            String address = packageSnapshot.address();
            if (address != null && !address.isBlank()
                    && !address.equals(manifest.packageAddress())) {
                continue;
            }
            return packageSnapshot;
        }
        return null;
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

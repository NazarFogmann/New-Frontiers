// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.logistics.LogisticsRequest;
import com.newfrontiers.logistics.LogisticsService;
import com.newfrontiers.logistics.LogisticsStatus;
import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.logistics.WaypointCategory;
import com.newfrontiers.logistics.WaypointService;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class RailwaySchedulerNetTest {
    private static final ItemResource STONE = ItemResource.of(ResourceLocation.parse("minecraft:stone"));

    private static final class FaultyRailwayAdapter implements CreateRailwayAdapter {
        final FakeRailwayAdapter delegate;
        boolean failRunMailTransfer;
        boolean rejectApplyDestination;
        boolean failStartSchedule;
        boolean throwOnRestoreSchedule;

        FaultyRailwayAdapter(FakeRailwayAdapter delegate) {
            this.delegate = delegate;
        }

        @Override public boolean available() { return delegate.available(); }
        @Override public List<TrainSnapshot> trains() { return delegate.trains(); }
        @Override public Optional<TrainSnapshot> train(UUID trainId) { return delegate.train(trainId); }
        @Override public List<StationSnapshot> stations() { return delegate.stations(); }
        @Override public Optional<StationSnapshot> station(UUID stationId) { return delegate.station(stationId); }
        @Override public Optional<StationSnapshot> stationAt(ResourceKey<Level> dimension, BlockPos position) {
            return delegate.stationAt(dimension, position);
        }
        @Override public CompoundTag scheduleTag(UUID trainId) { return delegate.scheduleTag(trainId); }
        @Override public ScheduleApplyResult applyDestination(UUID trainId, String stationName) {
            if (rejectApplyDestination) return ScheduleApplyResult.rejected("injected apply rejection");
            return delegate.applyDestination(trainId, stationName);
        }
        @Override public boolean startSchedule(UUID trainId) {
            if (failStartSchedule) return false;
            return delegate.startSchedule(trainId);
        }
        @Override public ScheduleApplyResult restoreSchedule(UUID trainId, CompoundTag schedule) {
            if (throwOnRestoreSchedule) throw new IllegalStateException("injected restore failure");
            return delegate.restoreSchedule(trainId, schedule);
        }
        @Override public List<PortSnapshot> ports(UUID stationId) { return delegate.ports(stationId); }
        @Override public List<ItemStack> packagesAt(UUID stationId, BlockPos portPosition) {
            return delegate.packagesAt(stationId, portPosition);
        }
        @Override public boolean insertPackage(UUID stationId, BlockPos portPosition, ItemStack packageStack) {
            return delegate.insertPackage(stationId, portPosition, packageStack);
        }
        @Override public Optional<ItemStack> createPackage(List<ItemStack> contents, String address, int orderId) {
            return delegate.createPackage(contents, address, orderId);
        }
        @Override public List<PackageSnapshot> packageSnapshotsAt(UUID stationId, BlockPos portPosition) {
            return delegate.packageSnapshotsAt(stationId, portPosition);
        }
        @Override public List<PackageSnapshot> trainPackageSnapshots(UUID trainId) {
            return delegate.trainPackageSnapshots(trainId);
        }
        @Override public List<ItemStack> trainPackages(UUID trainId) { return delegate.trainPackages(trainId); }
        @Override public boolean runMailTransfer(UUID stationId) {
            if (failRunMailTransfer) return false;
            return delegate.runMailTransfer(stationId);
        }
        @Override public boolean trainAtStation(UUID trainId, UUID stationId) {
            return delegate.trainAtStation(trainId, stationId);
        }
        @Override public boolean trackGraphAt(ResourceKey<Level> dimension, BlockPos position) {
            return delegate.trackGraphAt(dimension, position);
        }
        @Override public boolean nameStationAt(ResourceKey<Level> dimension, BlockPos stationPosition, String name) {
            return delegate.nameStationAt(dimension, stationPosition, name);
        }
        @Override public Optional<UUID> assembleTrainAt(ResourceKey<Level> dimension, BlockPos stationPosition,
                UUID owner) {
            return delegate.assembleTrainAt(dimension, stationPosition, owner);
        }
        @Override public boolean attachPackagePortAt(ResourceKey<Level> dimension, BlockPos stationPosition,
                BlockPos portPosition) {
            return delegate.attachPackagePortAt(dimension, stationPosition, portPosition);
        }
        @Override public boolean setPackagePortAddressAt(ResourceKey<Level> dimension, BlockPos portPosition,
                String address) {
            return delegate.setPackagePortAddressAt(dimension, portPosition, address);
        }
        @Override public boolean configureStationAt(ResourceKey<Level> dimension, BlockPos stationPosition,
                BlockPos trackPosition, boolean primaryEast) {
            return delegate.configureStationAt(dimension, stationPosition, trackPosition, primaryEast);
        }
        @Override public boolean glueArea(ResourceKey<Level> dimension, BlockPos first, BlockPos second) {
            return delegate.glueArea(dimension, first, second);
        }
        @Override public boolean placeCurve(ResourceKey<Level> dimension, BlockPos startPosition,
                BlockPos endPosition, Vec3 startLook, Vec3 endLook) {
            return delegate.placeCurve(dimension, startPosition, endPosition, startLook, endLook);
        }
        @Override public boolean curveConnected(ResourceKey<Level> dimension, BlockPos startPosition,
                BlockPos endPosition) {
            return delegate.curveConnected(dimension, startPosition, endPosition);
        }
        @Override public boolean packagePortLoaded(UUID stationId, BlockPos portPosition) {
            return delegate.packagePortLoaded(stationId, portPosition);
        }
        @Override public boolean restorePackagePortBuffer(UUID stationId, BlockPos portPosition) {
            return delegate.restorePackagePortBuffer(stationId, portPosition);
        }
        @Override public List<BlockPos> trackGraphNodes(ResourceKey<Level> dimension, BlockPos center, int radius) {
            return delegate.trackGraphNodes(dimension, center, radius);
        }
        @Override public BlockPos trainPosition(UUID trainId) { return delegate.trainPosition(trainId); }
        @Override public Optional<EdgeSnapshot> trainLeadingEdge(UUID trainId) {
            return delegate.trainLeadingEdge(trainId);
        }
        @Override public String trackGraphReport(ResourceKey<Level> dimension, BlockPos center, int radius) {
            return delegate.trackGraphReport(dimension, center, radius);
        }
        @Override public String stationApproachReport(ResourceKey<Level> dimension, BlockPos center, int radius) {
            return delegate.stationApproachReport(dimension, center, radius);
        }
        @Override public int curveConnectionCount(ResourceKey<Level> dimension, BlockPos trackPosition) {
            return delegate.curveConnectionCount(dimension, trackPosition);
        }
        @Override public boolean canApproachStation(UUID trainId, UUID createStationId) {
            return delegate.canApproachStation(trainId, createStationId);
        }
        @Override public int routeDistanceBlocks(UUID trainId, UUID createStationId) {
            return 10;
        }
    }

    private static final class Fixture {
        final NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        final FakeRailwayAdapter fake = new FakeRailwayAdapter();
        final FaultyRailwayAdapter adapter = new FaultyRailwayAdapter(fake);
        final SettlementRecord settlement;
        final Waypoint sourceWaypoint;
        final Waypoint destinationWaypoint;
        final UUID sourceCreate = UUID.randomUUID();
        final UUID destinationCreate = UUID.randomUUID();
        final UUID graphId = UUID.randomUUID();
        final UUID trainId = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
        final RailwayStation sourceStation;
        final RailwayStation destinationStation;
        final RailwayStationService stations;
        final RailwayTrainService trains;
        final RailwayRouteService routes;
        final RailwayCargoService cargo;
        final RailwayDeliveryVerifier verifier;
        final RailwayTariffService tariffs;
        final RailwayDispatchService dispatches;
        final LogisticsRequest request;
        final CargoManifest manifest;

        Fixture() throws Exception {
            settlement = new SettlementRecord(UUID.randomUUID(), "Rail Town", "newfrontiers:north_american",
                    "newfrontiers:new_world_union", Level.OVERWORLD, new BlockPos(0, 64, 0),
                    SettlementStage.VILLAGE, 4, 0L);
            data.add(settlement);
            sourceWaypoint = new Waypoint(UUID.randomUUID(), "Source", Level.OVERWORLD,
                    new BlockPos(0, 64, 0), settlement.id(), WaypointCategory.STORAGE, true, 0L, 0L, "");
            destinationWaypoint = new Waypoint(UUID.randomUUID(), "Destination", Level.OVERWORLD,
                    new BlockPos(20, 64, 0), settlement.id(), WaypointCategory.PRODUCTION, true, 0L, 0L, "");
            data.addWaypoint(sourceWaypoint);
            data.addWaypoint(destinationWaypoint);
            fake.stations.put(sourceCreate, new CreateRailwayAdapter.StationSnapshot(sourceCreate, "Source",
                    Level.OVERWORLD, sourceWaypoint.position(), graphId, 1, null));
            fake.stations.put(destinationCreate, new CreateRailwayAdapter.StationSnapshot(destinationCreate,
                    "Destination", Level.OVERWORLD, destinationWaypoint.position(), graphId, 1, null));
            fake.ports.put(sourceCreate, new LinkedHashMap<>(Map.of(sourceWaypoint.position(), new ArrayList<>())));
            fake.ports.put(destinationCreate,
                    new LinkedHashMap<>(Map.of(destinationWaypoint.position(), new ArrayList<>())));
            stations = new RailwayStationService(data, adapter, WaypointService.forData(data));
            stations.register(settlement.id(), sourceWaypoint.id(), sourceCreate, RailwayStationRole.SOURCE, 1L);
            stations.register(settlement.id(), destinationWaypoint.id(), destinationCreate,
                    RailwayStationRole.DESTINATION, 1L);
            sourceStation = stations.byWaypoint(sourceWaypoint.id(), RailwayStationRole.SOURCE).orElseThrow();
            destinationStation = stations.byWaypoint(destinationWaypoint.id(),
                    RailwayStationRole.DESTINATION).orElseThrow();
            trains = new RailwayTrainService(data, adapter);
            routes = new RailwayRouteService(data, adapter, stations, trains);
            cargo = new RailwayCargoService(data, adapter, stations, null);
            verifier = new RailwayDeliveryVerifier(data, cargo, LogisticsService.forData(data));
            tariffs = new RailwayTariffService(data);
            dispatches = new RailwayDispatchService(data, adapter, routes, cargo, trains, verifier, tariffs);
            request = new LogisticsRequest(UUID.randomUUID(), sourceWaypoint.id(), destinationWaypoint.id(),
                    STONE, 4, 0, 0, 0, settlement.id().toString(), 1L, 1L, LogisticsStatus.PENDING, 0, 0L,
                    null, "");
            data.addLogisticsRequest(request);
            manifest = new CargoManifest(UUID.randomUUID(), request.id(), sourceStation.id(),
                    destinationStation.id(), STONE, 4, 4, 0, 0, RailwayCargoState.RESERVED, null,
                    "Destination", 7, 1L, 1L, "staged");
            data.addCargoManifest(manifest);
        }

        UUID registerTrain(UUID id, UUID atStation) throws Exception {
            fake.trains.put(id, new CreateRailwayAdapter.TrainSnapshot(id, "Train-" + id, atStation, null,
                    false, false, "", true, 1, graphId, "ok"));
            CompoundTag original = new CompoundTag();
            original.putString("player", "schedule");
            fake.schedules.put(id, original);
            trains.register(id, 1L);
            fake.currentStation.put(id, atStation);
            return id;
        }

        void registerTrain() throws Exception {
            registerTrain(trainId, sourceCreate);
        }

        void prepareLoadedTrainPackage(UUID id) {
            fake.trainPackages.put(id, new ArrayList<>(List.of(
                    new CreateRailwayAdapter.PackageSnapshot("Destination", 7, List.of()))));
        }

        UUID addActiveAssignment(UUID train) throws Exception {
            UUID id = UUID.randomUUID();
            data.addRailwayAssignment(new RailwayAssignment(id, request.id(), train, sourceStation.id(),
                    destinationStation.id(), manifest.id(), RailwayAssignmentStatus.ELIGIBILITY_CHECK,
                    1L, 1L, "active"));
            return id;
        }
    }

    @Test
    void routeSelectsDeterministicAvailableTrainAtSourceAndExcludesActiveAssignments() throws Exception {
        Fixture f = new Fixture();
        UUID low = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID high = UUID.fromString("00000000-0000-0000-0000-000000000002");
        f.registerTrain(low, f.destinationCreate);
        f.registerTrain(high, f.sourceCreate);

        RailwayRouteService.Assessment ready = f.routes.assess(f.request.id());
        assertTrue(ready.feasible());
        assertTrue(ready.trainReady());
        assertEquals(high, ready.trainId(), "must select the train present at the source, not lexicographic first");

        // Lexicographically first train sits at source but is referenced by an active assignment.
        f.fake.currentStation.put(low, f.sourceCreate);
        f.fake.currentStation.put(high, f.destinationCreate);
        UUID assignmentId = f.addActiveAssignment(low);
        RailwayRouteService.Assessment waiting = f.routes.assess(f.request.id());
        assertTrue(waiting.feasible());
        assertFalse(waiting.trainReady());
        assertNull(waiting.trainId());
        assertTrue(waiting.reason().contains("none is present at the source station"));

        f.data.removeRailwayAssignment(assignmentId);
        RailwayRouteService.Assessment readyAgain = f.routes.assess(f.request.id());
        assertTrue(readyAgain.trainReady());
        assertEquals(low, readyAgain.trainId());
    }

    @Test
    void routeDistinguishesNoAvailableTrainFromAvailableTrainNotAtSource() throws Exception {
        Fixture empty = new Fixture();
        RailwayRouteService.Assessment none = empty.routes.assess(empty.request.id());
        assertTrue(none.feasible());
        assertFalse(none.trainReady());
        assertEquals("no available registered train on the railway graph", none.reason());

        Fixture away = new Fixture();
        away.registerTrain(away.trainId, away.destinationCreate);
        RailwayRouteService.Assessment elsewhere = away.routes.assess(away.request.id());
        assertTrue(elsewhere.feasible());
        assertFalse(elsewhere.trainReady());
        assertTrue(elsewhere.reason().contains("none is present at the source station"));
    }

    @Test
    void applyDestinationRejectsNonAvailableOrAssignedTrainAndRestoresOnStartFailure() throws Exception {
        Fixture f = new Fixture();
        f.registerTrain();
        f.trains.markAssigned(f.trainId, 5L, "busy");
        assertThrows(SettlementDataException.class,
                () -> f.trains.applyDestination(f.trainId, "Destination", 6L));
        assertEquals("schedule", f.fake.schedules.get(f.trainId).getString("player"));
        f.trains.release(f.trainId, 7L);

        UUID assignmentId = f.addActiveAssignment(f.trainId);
        assertThrows(SettlementDataException.class,
                () -> f.trains.applyDestination(f.trainId, "Destination", 8L));
        assertThrows(SettlementDataException.class, () -> f.trains.markAvailable(f.trainId, 9L, "free"));
        f.data.removeRailwayAssignment(assignmentId);

        f.adapter.rejectApplyDestination = true;
        assertThrows(SettlementDataException.class,
                () -> f.trains.applyDestination(f.trainId, "Destination", 10L));
        assertEquals("schedule", f.fake.schedules.get(f.trainId).getString("player"));
        f.adapter.rejectApplyDestination = false;

        f.adapter.failStartSchedule = true;
        SettlementDataException error = assertThrows(SettlementDataException.class,
                () -> f.trains.applyDestination(f.trainId, "Destination", 11L));
        assertTrue(error.getMessage().contains("previous schedule restored"));
        assertEquals("schedule", f.fake.schedules.get(f.trainId).getString("player"));
        RailwayTrain afterFailure = f.data.railwayTrain(f.trainId).orElseThrow();
        assertEquals(RailwayTrainStatus.AVAILABLE, afterFailure.status());
        assertFalse(afterFailure.scheduleOwned());

        f.adapter.failStartSchedule = false;
        RailwayTrain assigned = f.trains.applyDestination(f.trainId, "Destination", 12L);
        assertEquals(RailwayTrainStatus.ASSIGNED, assigned.status());
        assertTrue(assigned.scheduleOwned());
    }

    private static void assertDispatchRolledBack(Fixture f) throws Exception {
        CargoManifest manifest = f.data.cargoManifest(f.manifest.id()).orElseThrow();
        assertEquals(RailwayCargoState.RESERVED, manifest.state());
        assertEquals(0, manifest.loadedQuantity());
        assertNull(manifest.trainId());
        assertTrue(manifest.message().equals("staged")
                || manifest.message().contains("restored previous manifest state"));
        LogisticsRequest request = f.data.logisticsRequest(f.request.id()).orElseThrow();
        assertEquals(LogisticsStatus.PENDING, request.status());
        assertEquals(0, request.dispatchedQuantity());
        assertTrue(request.note().isEmpty() || request.note().contains("restored previous request state"));
        assertTrue(f.data.railwayAssignments().stream().allMatch(a -> a.status().isTerminal()),
                "persisted assignment must be terminal after dispatch failure");
        assertTrue(f.data.railwayTrains().stream()
                        .noneMatch(train -> train.status() == RailwayTrainStatus.ASSIGNED),
                "dispatch failure must not leave an ASSIGNED orphan train");
        assertTrue(f.tariffs.list().stream().noneMatch(r -> r.status().isOpen()),
                "tariff reservation must be released after dispatch failure");
    }

    @Test
    void dispatchFailureAtEachAdapterStageRollsBackConsistentState() throws Exception {
        Fixture mailFailure = new Fixture();
        mailFailure.registerTrain();
        mailFailure.prepareLoadedTrainPackage(mailFailure.trainId);
        mailFailure.adapter.failRunMailTransfer = true;
        assertThrows(SettlementDataException.class,
                () -> mailFailure.dispatches.create(mailFailure.request.id(), 10L));
        assertDispatchRolledBack(mailFailure);
        assertTrue(mailFailure.data.railwayAssignments().isEmpty());

        Fixture applyFailure = new Fixture();
        applyFailure.registerTrain();
        applyFailure.prepareLoadedTrainPackage(applyFailure.trainId);
        applyFailure.adapter.rejectApplyDestination = true;
        assertThrows(SettlementDataException.class,
                () -> applyFailure.dispatches.create(applyFailure.request.id(), 10L));
        assertDispatchRolledBack(applyFailure);
        assertTrue(applyFailure.data.railwayAssignments().isEmpty(),
                "failure before assignment persistence must not leave an assignment record");

        Fixture startFailure = new Fixture();
        startFailure.registerTrain();
        startFailure.prepareLoadedTrainPackage(startFailure.trainId);
        startFailure.adapter.failStartSchedule = true;
        assertThrows(SettlementDataException.class,
                () -> startFailure.dispatches.create(startFailure.request.id(), 10L));
        assertDispatchRolledBack(startFailure);
        assertTrue(startFailure.data.railwayAssignments().isEmpty());
        assertEquals("schedule", startFailure.fake.schedules.get(startFailure.trainId).getString("player"));
        RailwayTrain train = startFailure.data.railwayTrain(startFailure.trainId).orElseThrow();
        assertEquals(RailwayTrainStatus.AVAILABLE, train.status());
        assertFalse(train.scheduleOwned());
    }

    @Test
    void dispatchFailureAfterTrainApplyTerminalizesAssignmentAndReleasesTrain() throws Exception {
        Fixture f = new Fixture();
        f.registerTrain();
        f.prepareLoadedTrainPackage(f.trainId);
        // A PARTIALLY_LOADED manifest passes the loaded-quantity check but cannot transition to
        // IN_TRANSIT after the schedule is installed, exercising post-apply compensation.
        CargoManifest partial = new CargoManifest(UUID.randomUUID(), f.request.id(), f.sourceStation.id(),
                f.destinationStation.id(), STONE, 4, 4, 0, 0, RailwayCargoState.PARTIALLY_LOADED, null,
                "Destination", 7, 2L, 2L, "partial staged");
        f.data.addCargoManifest(partial);

        assertThrows(IllegalStateException.class, () -> f.dispatches.create(f.request.id(), 10L));

        CargoManifest restoredManifest = f.data.cargoManifest(partial.id()).orElseThrow();
        assertEquals(RailwayCargoState.PARTIALLY_LOADED, restoredManifest.state());
        assertNull(restoredManifest.trainId());
        assertTrue(restoredManifest.message().contains("restored previous manifest state"));
        assertEquals(LogisticsStatus.PENDING,
                f.data.logisticsRequest(f.request.id()).orElseThrow().status());
        assertEquals(1, f.data.railwayAssignments().size());
        assertEquals(RailwayAssignmentStatus.CANCELLED,
                f.data.railwayAssignments().getFirst().status());
        assertTrue(f.tariffs.list().stream().noneMatch(r -> r.status().isOpen()));
        RailwayTrain train = f.data.railwayTrain(f.trainId).orElseThrow();
        assertEquals(RailwayTrainStatus.AVAILABLE, train.status());
        assertFalse(train.scheduleOwned());
        assertEquals("schedule", f.fake.schedules.get(f.trainId).getString("player"));
    }

    @Test
    void healthyDispatchTransitionsConsistentlyAndCancelReconcilesFailedRelease() throws Exception {
        Fixture f = new Fixture();
        f.registerTrain();
        f.prepareLoadedTrainPackage(f.trainId);
        RailwayAssignment assignment = f.dispatches.create(f.request.id(), 10L);
        assertEquals(RailwayAssignmentStatus.IN_TRANSIT, assignment.status());
        assertEquals(RailwayTrainStatus.ASSIGNED, f.data.railwayTrain(f.trainId).orElseThrow().status());
        assertEquals(RailwayCargoState.IN_TRANSIT,
                f.data.cargoManifest(f.manifest.id()).orElseThrow().state());
        assertEquals(LogisticsStatus.IN_TRANSIT,
                f.data.logisticsRequest(f.request.id()).orElseThrow().status());
        assertTrue(f.tariffs.list().stream().anyMatch(r -> r.status().isOpen()));

        f.adapter.throwOnRestoreSchedule = true;
        RailwayAssignment cancelled = f.dispatches.cancel(assignment.id(), 20L);
        assertEquals(RailwayAssignmentStatus.CANCELLED, cancelled.status());
        assertEquals(RailwayAssignmentStatus.CANCELLED,
                f.data.railwayAssignment(assignment.id()).orElseThrow().status());
        assertTrue(f.tariffs.list().stream().noneMatch(r -> r.status().isOpen()));
        assertEquals(RailwayTrainStatus.ASSIGNED, f.data.railwayTrain(f.trainId).orElseThrow().status(),
                "failed train release leaves the train for orphan reconciliation");

        f.adapter.throwOnRestoreSchedule = false;
        assertEquals(1, f.dispatches.reconcileOrphanTrains(30L));
        RailwayTrain released = f.data.railwayTrain(f.trainId).orElseThrow();
        assertEquals(RailwayTrainStatus.AVAILABLE, released.status());
        assertFalse(released.scheduleOwned());
        assertEquals("schedule", f.fake.schedules.get(f.trainId).getString("player"));
    }

    @Test
    void fairBatchCyclesThroughMoreThanFourIdsDeterministically() {
        List<UUID> ids = new ArrayList<>();
        for (int i = 1; i <= 11; i++) {
            ids.add(UUID.fromString(String.format("00000000-0000-0000-0000-%012d", i)));
        }
        List<UUID> shuffled = new ArrayList<>(ids);
        java.util.Collections.reverse(shuffled);
        String cursor = "";
        List<UUID> visited = new ArrayList<>();
        for (int pass = 0; pass < 3; pass++) {
            List<UUID> batch = RailwayService.nextFairBatch(shuffled, cursor, 4);
            assertTrue(batch.size() <= 4);
            assertFalse(batch.isEmpty());
            if (pass == 0) {
                assertEquals(ids.subList(0, 4), batch);
            }
            visited.addAll(batch);
            cursor = batch.getLast().toString();
        }
        assertEquals(new HashSet<>(ids), new HashSet<>(visited));
        assertTrue(RailwayService.nextFairBatch(List.of(), cursor, 4).isEmpty());
    }
}

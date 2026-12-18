// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.construction.BlockKind;
import com.newfrontiers.construction.CentralWarehouse;
import com.newfrontiers.construction.ConstructionProject;
import com.newfrontiers.construction.ConstructionWorld;
import com.newfrontiers.construction.MaterialReservation;
import com.newfrontiers.construction.MaterialStore;
import com.newfrontiers.construction.MaterialSupply;
import com.newfrontiers.construction.ProjectStatus;
import com.newfrontiers.core.persistence.EconomyQuarantine;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.persistence.OperationReceipt;
import com.newfrontiers.diplomacy.AgreementStatus;
import com.newfrontiers.diplomacy.AgreementTerms;
import com.newfrontiers.diplomacy.AgreementType;
import com.newfrontiers.diplomacy.ConflictStatus;
import com.newfrontiers.diplomacy.ConflictType;
import com.newfrontiers.diplomacy.DiplomaticAgreement;
import com.newfrontiers.diplomacy.DiplomaticConflict;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.economy.TreasuryOperations;
import com.newfrontiers.lifecycle.SettlementLifecycleRecord;
import com.newfrontiers.lifecycle.SettlementLifecycleState;
import com.newfrontiers.logistics.LogisticsRequest;
import com.newfrontiers.logistics.LogisticsService;
import com.newfrontiers.logistics.LogisticsStatus;
import com.newfrontiers.logistics.RouteSnapshot;
import com.newfrontiers.logistics.TransportModes;
import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.logistics.WaypointCategory;
import com.newfrontiers.logistics.WaypointService;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class RailwayReliabilityHardeningTest {
    private static final ItemResource STONE = ItemResource.of(ResourceLocation.parse("minecraft:stone"));
    private static final ItemResource IRON = ItemResource.of(ResourceLocation.parse("minecraft:iron_ingot"));
    private static final ItemResource ANDESITE = ItemResource.of(ResourceLocation.parse("minecraft:andesite"));
    private static final ItemResource STONE_BRICKS =
            ItemResource.of(ResourceLocation.parse("minecraft:stone_bricks"));
    private static final ItemResource PLANKS = ItemResource.of(ResourceLocation.parse("minecraft:oak_planks"));

    @org.junit.jupiter.api.BeforeAll
    static void bootstrapRegistries() {
        try {
            Class<?> loadingModList = Class.forName("net.neoforged.fml.loading.LoadingModList");
            Field instance = loadingModList.getDeclaredField("INSTANCE");
            instance.setAccessible(true);
            if (instance.get(null) == null) {
                var of = loadingModList.getMethod("of", List.class, List.class, List.class,
                        List.class, Map.class);
                instance.set(null, of.invoke(null, List.of(), List.of(), List.of(), List.of(),
                        Map.of()));
            }
            net.minecraft.SharedConstants.tryDetectVersion();
            net.minecraft.server.Bootstrap.bootStrap();
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new RuntimeException(e);
        }
    }

    private static final class TestAdapter implements CreateRailwayAdapter {
        final FakeRailwayAdapter delegate = new FakeRailwayAdapter();
        final Set<BlockPos> unloadedPorts = new HashSet<>();
        boolean rejectRestoreSchedule;
        boolean rejectCreatePackage;
        boolean rejectInsertPackage;
        boolean rejectConfigureStation;
        boolean rejectAttachPort;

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
            return delegate.applyDestination(trainId, stationName);
        }
        @Override public boolean startSchedule(UUID trainId) { return delegate.startSchedule(trainId); }
        @Override public ScheduleApplyResult restoreSchedule(UUID trainId, CompoundTag schedule) {
            if (rejectRestoreSchedule) {
                return ScheduleApplyResult.rejected("injected restore rejection");
            }
            return delegate.restoreSchedule(trainId, schedule);
        }
        @Override public List<PortSnapshot> ports(UUID stationId) { return delegate.ports(stationId); }
        @Override public List<ItemStack> packagesAt(UUID stationId, BlockPos portPosition) {
            return delegate.packagesAt(stationId, portPosition);
        }
        @Override public boolean insertPackage(UUID stationId, BlockPos portPosition, ItemStack packageStack) {
            if (rejectInsertPackage) {
                return false;
            }
            return delegate.insertPackage(stationId, portPosition, packageStack);
        }
        @Override public Optional<ItemStack> createPackage(List<ItemStack> contents, String address, int orderId) {
            if (rejectCreatePackage) {
                return Optional.empty();
            }
            return delegate.createPackage(contents, address, orderId);
        }
        @Override public List<PackageSnapshot> packageSnapshotsAt(UUID stationId, BlockPos portPosition) {
            return delegate.packageSnapshotsAt(stationId, portPosition);
        }
        @Override public List<PackageSnapshot> trainPackageSnapshots(UUID trainId) {
            return delegate.trainPackageSnapshots(trainId);
        }
        @Override public List<ItemStack> trainPackages(UUID trainId) { return delegate.trainPackages(trainId); }
        @Override public boolean runMailTransfer(UUID stationId) { return delegate.runMailTransfer(stationId); }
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
            if (rejectAttachPort) return false;
            return delegate.attachPackagePortAt(dimension, stationPosition, portPosition);
        }
        @Override public boolean setPackagePortAddressAt(ResourceKey<Level> dimension, BlockPos portPosition,
                String address) {
            return delegate.setPackagePortAddressAt(dimension, portPosition, address);
        }
        @Override public boolean configureStationAt(ResourceKey<Level> dimension, BlockPos stationPosition,
                BlockPos trackPosition, boolean primaryEast) {
            if (rejectConfigureStation) return false;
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
            return !unloadedPorts.contains(portPosition) && delegate.packagePortLoaded(stationId, portPosition);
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

    private static UUID settlement(NewFrontiersWorldData data, String name) throws Exception {
        UUID id = UUID.randomUUID();
        data.add(new SettlementRecord(id, name, "newfrontiers:north_american",
                "newfrontiers:new_world_union", Level.OVERWORLD, new BlockPos(0, 64, 0),
                SettlementStage.TOWN, 10, 0L));
        data.ensureEconomy(id);
        return id;
    }

    private static UUID settlement(NewFrontiersWorldData data, String name, String bloc,
            ResourceKey<Level> level) throws Exception {
        UUID id = UUID.randomUUID();
        data.add(new SettlementRecord(id, name, "newfrontiers:north_american", bloc, level,
                new BlockPos(0, 64, 0), SettlementStage.TOWN, 10, 0L));
        data.ensureEconomy(id);
        return id;
    }

    @SuppressWarnings("unchecked")
    private static <T> T privateField(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return (T) field.get(target);
    }

    private static void setPrivateField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static void quarantine(NewFrontiersWorldData data, UUID settlementId) throws Exception {
        Map<UUID, EconomyQuarantine> quarantines = privateField(data, "economyQuarantines");
        quarantines.put(settlementId, new EconomyQuarantine(settlementId, "injected quarantine", 1L));
    }

    private static CargoManifest manifestWith(CargoManifest manifest, RailwayCargoState state,
            int reserved, int loaded, int delivered, long tick, String message) {
        return new CargoManifest(manifest.id(), manifest.requestId(), manifest.sourceStationId(),
                manifest.destinationStationId(), manifest.resource(), manifest.requestedQuantity(),
                reserved, loaded, delivered, state, manifest.trainId(), manifest.packageAddress(),
                manifest.packageOrderId(), manifest.createdTick(), Math.max(tick, manifest.createdTick()),
                message);
    }

    private static final class DispatchFixture {
        final NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        final TestAdapter adapter = new TestAdapter();
        final SettlementRecord settlement;
        final Waypoint sourceWaypoint;
        final Waypoint destinationWaypoint;
        final UUID sourceCreate = UUID.randomUUID();
        final UUID destinationCreate = UUID.randomUUID();
        final UUID graphId = UUID.randomUUID();
        final UUID trainId = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
        final BlockPos sourcePort;
        final BlockPos destinationPort;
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

        DispatchFixture() throws Exception {
            settlement = new SettlementRecord(UUID.randomUUID(), "Rail Town", "newfrontiers:north_american",
                    "newfrontiers:new_world_union", Level.OVERWORLD, new BlockPos(0, 64, 0),
                    SettlementStage.VILLAGE, 4, 0L);
            data.add(settlement);
            data.ensureEconomy(settlement.id());
            sourceWaypoint = new Waypoint(UUID.randomUUID(), "Source", Level.OVERWORLD,
                    new BlockPos(0, 64, 0), settlement.id(), WaypointCategory.STORAGE, true, 0L, 0L, "");
            destinationWaypoint = new Waypoint(UUID.randomUUID(), "Destination", Level.OVERWORLD,
                    new BlockPos(20, 64, 0), settlement.id(), WaypointCategory.PRODUCTION, true, 0L, 0L, "");
            data.addWaypoint(sourceWaypoint);
            data.addWaypoint(destinationWaypoint);
            sourcePort = sourceWaypoint.position();
            destinationPort = destinationWaypoint.position();
            adapter.delegate.stations.put(sourceCreate, new CreateRailwayAdapter.StationSnapshot(sourceCreate,
                    "Source", Level.OVERWORLD, sourceWaypoint.position(), graphId, 1, null));
            adapter.delegate.stations.put(destinationCreate, new CreateRailwayAdapter.StationSnapshot(
                    destinationCreate, "Destination", Level.OVERWORLD, destinationWaypoint.position(), graphId,
                    1, null));
            adapter.delegate.ports.put(sourceCreate,
                    new LinkedHashMap<>(Map.of(sourcePort, new ArrayList<>())));
            adapter.delegate.ports.put(destinationCreate,
                    new LinkedHashMap<>(Map.of(destinationPort, new ArrayList<>())));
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

        UUID registerTrain() throws Exception {
            return registerTrain(trainId, sourceCreate);
        }

        UUID registerTrain(UUID id, UUID atStation) throws Exception {
            adapter.delegate.trains.put(id, new CreateRailwayAdapter.TrainSnapshot(id, "Train-" + id,
                    atStation, null, false, false, "", true, 1, graphId, "ok"));
            CompoundTag original = new CompoundTag();
            original.putString("player", "schedule");
            adapter.delegate.schedules.put(id, original);
            trains.register(id, 1L);
            adapter.delegate.currentStation.put(id, atStation);
            return id;
        }

        void prepareLoadedTrainPackage(UUID id) {
            adapter.delegate.trainPackages.put(id, new ArrayList<>(List.of(
                    new CreateRailwayAdapter.PackageSnapshot("Destination", 7, List.of()))));
        }

        void addDestinationPackage(BlockPos port, String address, int count) {
            adapter.delegate.ports.computeIfAbsent(destinationCreate, key -> new LinkedHashMap<>())
                    .computeIfAbsent(port, key -> new ArrayList<>())
                    .add(new CreateRailwayAdapter.PackageSnapshot(address, 7,
                            count <= 0 ? List.of() : List.of(new ItemStack(Items.STONE, count))));
        }

        void addSourcePackage(BlockPos port) {
            adapter.delegate.ports.computeIfAbsent(sourceCreate, key -> new LinkedHashMap<>())
                    .computeIfAbsent(port, key -> new ArrayList<>())
                    .add(new CreateRailwayAdapter.PackageSnapshot("Destination", 7, List.of()));
        }

        void moveRequestInTransit() throws Exception {
            RouteSnapshot route = new RouteSnapshot(
                    List.of(sourceWaypoint.id(), destinationWaypoint.id()),
                    List.of(sourceStation.id()), 0.0, 0L, true,
                    Set.of(TransportModes.RAIL), Set.of());
            LogisticsRequest planned = request.planned(route, 1L, "route");
            data.updateLogisticsRequest(planned.withStatus(LogisticsStatus.IN_TRANSIT, 2L, "transit"));
        }

        UUID addAssignment(RailwayAssignmentStatus status, UUID assignedTrainId) throws Exception {
            UUID id = UUID.randomUUID();
            data.addRailwayAssignment(new RailwayAssignment(id, request.id(), assignedTrainId,
                    sourceStation.id(), destinationStation.id(), manifest.id(), status, 1L, 1L, "test"));
            return id;
        }
    }

    // --- Tariff settle/reconcile ---------------------------------------------------------------

    private record Chain(UUID requestId, UUID manifestId, UUID assignmentId,
            UUID sourceStationId, UUID destinationStationId) {
    }

    private static Chain addChain(NewFrontiersWorldData data, UUID settlementId,
            RailwayAssignmentStatus assignmentStatus, RailwayCargoState cargoState, int requested,
            int loaded, int delivered) throws Exception {
        UUID sourceWp = UUID.randomUUID();
        UUID destinationWp = UUID.randomUUID();
        BlockPos sourcePos = new BlockPos(0, 64, 0);
        BlockPos destinationPos = new BlockPos(20, 64, 0);
        data.addWaypoint(new Waypoint(sourceWp, "Source", Level.OVERWORLD, sourcePos, settlementId,
                WaypointCategory.STORAGE, true, 0L, 0L, ""));
        data.addWaypoint(new Waypoint(destinationWp, "Destination", Level.OVERWORLD, destinationPos,
                settlementId, WaypointCategory.PRODUCTION, true, 0L, 0L, ""));
        UUID sourceStationId = UUID.randomUUID();
        UUID destinationStationId = UUID.randomUUID();
        data.addRailwayStation(new RailwayStation(sourceStationId, settlementId, sourceWp,
                UUID.randomUUID(), Level.OVERWORLD, sourcePos, RailwayStationRole.SOURCE,
                RailwayStationStatus.VALID, 1L, 1L, "source"));
        data.addRailwayStation(new RailwayStation(destinationStationId, settlementId, destinationWp,
                UUID.randomUUID(), Level.OVERWORLD, destinationPos, RailwayStationRole.DESTINATION,
                RailwayStationStatus.VALID, 1L, 1L, "destination"));
        UUID requestId = UUID.randomUUID();
        data.addLogisticsRequest(new LogisticsRequest(requestId, sourceWp, destinationWp, STONE,
                requested, 0, 0, 0, settlementId.toString(), 1L, 1L, LogisticsStatus.PENDING, 0, 0L,
                null, "test"));
        UUID manifestId = UUID.randomUUID();
        data.addCargoManifest(new CargoManifest(manifestId, requestId, sourceStationId,
                destinationStationId, STONE, requested, requested, loaded, delivered, cargoState, null,
                "Destination", manifestId.hashCode() & 0x7fffffff, 1L, 1L, "test"));
        UUID assignmentId = UUID.randomUUID();
        data.addRailwayAssignment(new RailwayAssignment(assignmentId, requestId, null,
                sourceStationId, destinationStationId, manifestId, assignmentStatus, 1L, 1L, "test"));
        return new Chain(requestId, manifestId, assignmentId, sourceStationId, destinationStationId);
    }

    @Test
    void tariffSettlementClampsChargedToReservedAmount() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID payer = settlement(data, "ClampPayer");
        UUID payee = settlement(data, "ClampPayee");
        RailwayTariffReservation reservation = new RailwayTariffReservation(UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), payer, payee, 10, 100, 25L, 0L,
                RailwayTariffStatus.RESERVED, 1L, 1L, "manual under-reserved");
        data.addRailwayTariffReservation(reservation);
        RailwayTariffService tariffs = new RailwayTariffService(data);
        RailwayTariffReservation settled = tariffs.settle(reservation.id(), 100, 2L);
        assertEquals(RailwayTariffStatus.SETTLED, settled.status());
        assertEquals(25L, settled.settledAmount());
        assertEquals(10_000L - 25L, data.economy(payer).orElseThrow().currencyBalance());
        assertEquals(10_000L + 25L, data.economy(payee).orElseThrow().currencyBalance());
    }

    @Test
    void tariffSettlementFailureRemovesRecordedReceiptsAndRetriesCleanly() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID payer = settlement(data, "ReceiptPayer");
        UUID payee = settlement(data, "ReceiptPayee");
        RailwayTariffService tariffs = new RailwayTariffService(data);
        RailwayTariffReservation reservation = tariffs.reserve(UUID.randomUUID(), UUID.randomUUID(),
                payer, payee, 10, 3, 1L);
        String payerKey = TreasuryOperations.currencyKey(payer, "tariff:" + reservation.id() + ":payer");
        String payeeKey = TreasuryOperations.currencyKey(payee, "tariff:" + reservation.id() + ":payee");
        String[] failKey = new String[1];
        failKey[0] = payeeKey;
        Map<String, OperationReceipt> real = privateField(data, "operationReceipts");
        Map<String, OperationReceipt> injecting = new LinkedHashMap<>() {
            @Override
            public OperationReceipt put(String key, OperationReceipt value) {
                if (key != null && key.equals(failKey[0])) {
                    throw new IllegalStateException("injected receipt failure");
                }
                return super.put(key, value);
            }

            @Override
            public OperationReceipt putIfAbsent(String key, OperationReceipt value) {
                if (key != null && key.equals(failKey[0])) {
                    throw new IllegalStateException("injected receipt failure");
                }
                return super.putIfAbsent(key, value);
            }
        };
        real.clear();
        setPrivateField(data, "operationReceipts", injecting);
        assertThrows(SettlementDataException.class, () -> tariffs.settle(reservation.id(), 3, 2L));
        assertFalse(data.isOperationApplied(payerKey), "payer receipt from failed attempt must be removed");
        assertFalse(data.isOperationApplied(payeeKey));
        assertEquals(10_000L, data.economy(payer).orElseThrow().currencyBalance());
        assertEquals(10_000L, data.economy(payee).orElseThrow().currencyBalance());
        assertTrue(data.economy(payer).orElseThrow().currencyTransactions().isEmpty());
        assertTrue(data.economy(payee).orElseThrow().currencyTransactions().isEmpty());
        assertEquals(RailwayTariffStatus.RESERVED,
                data.railwayTariffReservation(reservation.id()).orElseThrow().status());

        failKey[0] = null;
        RailwayTariffReservation settled = tariffs.settle(reservation.id(), 3, 3L);
        assertEquals(RailwayTariffStatus.SETTLED, settled.status());
        assertEquals(10_000L - 36L, data.economy(payer).orElseThrow().currencyBalance());
        assertEquals(10_000L + 36L, data.economy(payee).orElseThrow().currencyBalance());
        assertEquals(1, data.economy(payer).orElseThrow().currencyTransactions().stream()
                .filter(transaction -> transaction.reference().startsWith("tariff:")).count());
        assertEquals(1, data.economy(payee).orElseThrow().currencyTransactions().stream()
                .filter(transaction -> transaction.reference().startsWith("tariff:")).count());
    }

    @Test
    void tariffReconcileKeepsPartialAndRecoveryOpenThenSettlesFullDelivery() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID payer = settlement(data, "ReconcilePartialPayer");
        UUID payee = settlement(data, "ReconcilePartialPayee");
        RailwayTariffService tariffs = new RailwayTariffService(data);
        Chain partial = addChain(data, payer, RailwayAssignmentStatus.PARTIALLY_DELIVERED,
                RailwayCargoState.PARTIALLY_DELIVERED, 4, 4, 2);
        Chain recovery = addChain(data, payer, RailwayAssignmentStatus.RECOVERY_REQUIRED,
                RailwayCargoState.RECOVERY_REQUIRED, 4, 4, 0);
        RailwayTariffReservation partialReservation = tariffs.reserve(partial.requestId(),
                partial.assignmentId(), payer, payee, 10, 4, 1L);
        RailwayTariffReservation recoveryReservation = tariffs.reserve(recovery.requestId(),
                recovery.assignmentId(), payer, payee, 10, 4, 1L);
        tariffs.reconcile(2L);
        assertEquals(RailwayTariffStatus.RESERVED, data.railwayTariffReservation(partialReservation.id())
                .orElseThrow().status(), "partial delivery must not settle reservation terminally");
        assertEquals(RailwayTariffStatus.RESERVED, data.railwayTariffReservation(recoveryReservation.id())
                .orElseThrow().status(), "recovery must not release tariff");
        assertEquals(10_000L, data.economy(payer).orElseThrow().currencyBalance());
        assertEquals(10_000L, data.economy(payee).orElseThrow().currencyBalance());

        CargoManifest partialManifest = data.cargoManifest(partial.manifestId()).orElseThrow();
        data.updateCargoManifest(manifestWith(partialManifest, RailwayCargoState.DELIVERED, 4, 4, 4, 3L,
                "completed later"));
        RailwayAssignment partialAssignment = data.railwayAssignment(partial.assignmentId()).orElseThrow();
        data.updateRailwayAssignment(partialAssignment.withStatus(RailwayAssignmentStatus.DELIVERED, 3L,
                "delivered"));
        tariffs.reconcile(4L);
        RailwayTariffReservation settled = data.railwayTariffReservation(partialReservation.id())
                .orElseThrow();
        assertEquals(RailwayTariffStatus.SETTLED, settled.status());
        assertEquals(38L, settled.settledAmount());
        assertEquals(RailwayTariffStatus.RESERVED, data.railwayTariffReservation(recoveryReservation.id())
                .orElseThrow().status());
    }

    @Test
    void tariffReconcileTerminalPartialSettlesDeliveredAndZeroReleases() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID payer = settlement(data, "TerminalPartialPayer");
        UUID payee = settlement(data, "TerminalPartialPayee");
        RailwayTariffService tariffs = new RailwayTariffService(data);
        Chain cancelledPartial = addChain(data, payer, RailwayAssignmentStatus.CANCELLED,
                RailwayCargoState.PARTIALLY_DELIVERED, 4, 4, 2);
        Chain failedPartial = addChain(data, payer, RailwayAssignmentStatus.FAILED,
                RailwayCargoState.PARTIALLY_DELIVERED, 4, 4, 2);
        Chain failedZero = addChain(data, payer, RailwayAssignmentStatus.FAILED,
                RailwayCargoState.FAILED, 4, 0, 0);
        RailwayTariffReservation cancelledReservation = tariffs.reserve(cancelledPartial.requestId(),
                cancelledPartial.assignmentId(), payer, payee, 10, 4, 1L);
        RailwayTariffReservation failedPartialReservation = tariffs.reserve(failedPartial.requestId(),
                failedPartial.assignmentId(), payer, payee, 10, 4, 1L);
        RailwayTariffReservation zeroReservation = tariffs.reserve(failedZero.requestId(),
                failedZero.assignmentId(), payer, payee, 10, 4, 1L);
        tariffs.reconcile(2L);
        RailwayTariffReservation cancelled = data.railwayTariffReservation(cancelledReservation.id())
                .orElseThrow();
        assertEquals(RailwayTariffStatus.SETTLED, cancelled.status());
        assertEquals(RailwayOperatingCost.delivered(10, 2), cancelled.settledAmount());
        RailwayTariffReservation failed = data.railwayTariffReservation(failedPartialReservation.id())
                .orElseThrow();
        assertEquals(RailwayTariffStatus.SETTLED, failed.status());
        assertEquals(RailwayOperatingCost.delivered(10, 2), failed.settledAmount());
        RailwayTariffReservation zero = data.railwayTariffReservation(zeroReservation.id()).orElseThrow();
        assertEquals(RailwayTariffStatus.RELEASED, zero.status());
        assertEquals(0L, zero.settledAmount());
        long charged = RailwayOperatingCost.delivered(10, 2) * 2L;
        assertEquals(10_000L - charged, data.economy(payer).orElseThrow().currencyBalance());
        assertEquals(10_000L + charged, data.economy(payee).orElseThrow().currencyBalance());
    }

    @Test
    void assignmentRecoveryMayTransitionToArrivalPendingVerification() {
        assertTrue(RailwayAssignmentStatus.RECOVERY_REQUIRED.canTransitionTo(
                RailwayAssignmentStatus.ARRIVAL_PENDING_VERIFICATION));
        assertTrue(RailwayAssignmentStatus.RECOVERY_REQUIRED.canTransitionTo(RailwayAssignmentStatus.FAILED));
        assertTrue(RailwayAssignmentStatus.RECOVERY_REQUIRED.canTransitionTo(RailwayAssignmentStatus.CANCELLED));
        assertFalse(RailwayAssignmentStatus.RECOVERY_REQUIRED.canTransitionTo(
                RailwayAssignmentStatus.DELIVERED));
        assertFalse(RailwayAssignmentStatus.DELIVERED.canTransitionTo(
                RailwayAssignmentStatus.RECOVERY_REQUIRED));
    }

    // --- Dispatch create/poll/cancel ----------------------------------------------------------

    @Test
    void dispatchCreateRejectsDuplicateActiveAssignmentAndUnusablePayer() throws Exception {
        DispatchFixture duplicate = new DispatchFixture();
        duplicate.registerTrain();
        duplicate.addAssignment(RailwayAssignmentStatus.ELIGIBILITY_CHECK, duplicate.trainId);
        SettlementDataException duplicateError = assertThrows(SettlementDataException.class,
                () -> duplicate.dispatches.create(duplicate.request.id(), 10L));
        assertTrue(duplicateError.getMessage().contains("active railway assignment"));
        assertTrue(duplicate.tariffs.list().isEmpty());

        DispatchFixture missingPayer = new DispatchFixture();
        missingPayer.registerTrain();
        // Replace with a request whose requester is an unknown settlement id.
        missingPayer.data.updateLogisticsRequest(new LogisticsRequest(missingPayer.request.id(),
                missingPayer.sourceWaypoint.id(), missingPayer.destinationWaypoint.id(), STONE, 4, 0, 0, 0,
                UUID.randomUUID().toString(), 1L, 2L, LogisticsStatus.PENDING, 0, 0L, null, ""));
        assertThrows(SettlementDataException.class,
                () -> missingPayer.dispatches.create(missingPayer.request.id(), 10L));
        assertTrue(missingPayer.tariffs.list().isEmpty());

        DispatchFixture destroyedPayer = new DispatchFixture();
        destroyedPayer.registerTrain();
        UUID destroyed = settlement(destroyedPayer.data, "Destroyed Requester");
        destroyedPayer.data.putLifecycle(SettlementLifecycleRecord.initial(destroyed, 1L)
                .withState(SettlementLifecycleState.DESTROYED, UUID.randomUUID(), "destroyed", 2L));
        destroyedPayer.data.updateLogisticsRequest(new LogisticsRequest(destroyedPayer.request.id(),
                destroyedPayer.sourceWaypoint.id(), destroyedPayer.destinationWaypoint.id(), STONE, 4,
                0, 0, 0, destroyed.toString(), 1L, 2L, LogisticsStatus.PENDING, 0, 0L, null, ""));
        SettlementDataException destroyedError = assertThrows(SettlementDataException.class,
                () -> destroyedPayer.dispatches.create(destroyedPayer.request.id(), 10L));
        assertTrue(destroyedError.getMessage().contains("not active"));
        assertTrue(destroyedPayer.tariffs.list().isEmpty());

        DispatchFixture quarantinedPayer = new DispatchFixture();
        quarantinedPayer.registerTrain();
        UUID quarantined = settlement(quarantinedPayer.data, "Quarantined Requester");
        quarantine(quarantinedPayer.data, quarantined);
        quarantinedPayer.data.updateLogisticsRequest(new LogisticsRequest(quarantinedPayer.request.id(),
                quarantinedPayer.sourceWaypoint.id(), quarantinedPayer.destinationWaypoint.id(), STONE, 4,
                0, 0, 0, quarantined.toString(), 1L, 2L, LogisticsStatus.PENDING, 0, 0L, null, ""));
        SettlementDataException quarantinedError = assertThrows(SettlementDataException.class,
                () -> quarantinedPayer.dispatches.create(quarantinedPayer.request.id(), 10L));
        assertTrue(quarantinedError.getMessage().contains("quarantined"));
        assertTrue(quarantinedPayer.tariffs.list().isEmpty());
    }

    @Test
    void dispatchIsRefusedBeforeTariffReservationWhenMonitoredInfrastructureIsUnsafe() throws Exception {
        DispatchFixture fixture = new DispatchFixture();
        fixture.registerTrain();
        RailwayInfrastructureRecord damaged = new RailwayInfrastructureRecord(UUID.randomUUID(),
                RailwayInfrastructureKind.STATION, fixture.settlement.id(),
                fixture.settlement.blocId(), Level.OVERWORLD, fixture.sourceWaypoint.position(),
                fixture.sourceStation.id(), RailwayInfrastructureStatus.DAMAGED, 1L, 1L, 0L, 1L,
                "station block missing");
        fixture.data.addRailwayInfrastructure(damaged);
        SettlementDataException refused = assertThrows(SettlementDataException.class,
                () -> fixture.dispatches.create(fixture.request.id(), 10L));
        assertTrue(refused.getMessage().contains("railway infrastructure restriction"),
                () -> "unexpected refusal: " + refused.getMessage());
        assertTrue(fixture.tariffs.list().isEmpty());
        assertTrue(fixture.data.railwayAssignments().isEmpty());
        assertEquals(RailwayCargoState.RESERVED, fixture.data.cargoManifest(fixture.manifest.id())
                .orElseThrow().state());

        // UNKNOWN/unloaded status must not be treated as confirmed destruction.
        fixture.data.updateRailwayInfrastructure(new RailwayInfrastructureRecord(damaged.id(),
                damaged.kind(), damaged.settlementId(), damaged.factionId(), damaged.dimension(),
                damaged.anchor(), damaged.sourceId(), RailwayInfrastructureStatus.UNKNOWN, 2L, 2L,
                0L, 2L, "chunk unloaded; status unknown"));
        assertTrue(RailwayInfrastructureService.dispatchRestriction(fixture.data,
                fixture.sourceStation.id(), fixture.destinationStation.id(),
                fixture.sourceWaypoint.id(), fixture.destinationWaypoint.id()).isEmpty());
    }

    @Test
    void dispatchPollTransitionsRecoveryOnceForMissingTrainAndManifestRecovery() throws Exception {
        DispatchFixture missingTrain = new DispatchFixture();
        UUID missingAssignment = missingTrain.addAssignment(RailwayAssignmentStatus.IN_TRANSIT,
                UUID.randomUUID());
        RailwayAssignment first = missingTrain.dispatches.poll(missingAssignment, 10L);
        assertEquals(RailwayAssignmentStatus.RECOVERY_REQUIRED, first.status());
        assertEquals(10L, first.updatedTick());
        RailwayAssignment second = missingTrain.dispatches.poll(missingAssignment, 20L);
        assertEquals(RailwayAssignmentStatus.RECOVERY_REQUIRED, second.status());
        assertEquals(10L, second.updatedTick(), "recovery status must not be rewritten every poll");
        assertEquals(first.message(), second.message());

        DispatchFixture manifestRecovery = new DispatchFixture();
        manifestRecovery.registerTrain();
        UUID recoveryAssignment = manifestRecovery.addAssignment(RailwayAssignmentStatus.IN_TRANSIT,
                manifestRecovery.trainId);
        RailwayAssignment manifestFirst = manifestRecovery.dispatches.poll(recoveryAssignment, 10L);
        assertEquals(RailwayAssignmentStatus.RECOVERY_REQUIRED, manifestFirst.status());
        assertEquals(RailwayCargoState.RECOVERY_REQUIRED,
                manifestRecovery.data.cargoManifest(manifestRecovery.manifest.id()).orElseThrow().state());
        assertEquals(10L, manifestFirst.updatedTick());
        RailwayAssignment manifestSecond = manifestRecovery.dispatches.poll(recoveryAssignment, 20L);
        assertEquals(RailwayAssignmentStatus.RECOVERY_REQUIRED, manifestSecond.status());
        assertEquals(10L, manifestSecond.updatedTick(),
                "manifest recovery must persist the assignment state once");
        assertEquals(manifestFirst.message(), manifestSecond.message());

        DispatchFixture terminalManifest = new DispatchFixture();
        terminalManifest.registerTrain();
        UUID failedAssignment = terminalManifest.addAssignment(RailwayAssignmentStatus.IN_TRANSIT,
                terminalManifest.trainId);
        terminalManifest.data.updateCargoManifest(terminalManifest.manifest
                .withState(RailwayCargoState.FAILED, 2L, "package failed"));
        RailwayAssignment failed = terminalManifest.dispatches.poll(failedAssignment, 10L);
        assertEquals(RailwayAssignmentStatus.FAILED, failed.status());
        assertEquals(10L, failed.updatedTick());
        RailwayAssignment failedAgain = terminalManifest.dispatches.poll(failedAssignment, 20L);
        assertEquals(RailwayAssignmentStatus.FAILED, failedAgain.status());
        assertEquals(10L, failedAgain.updatedTick());
    }

    @Test
    void dispatchPollVerifiesWhenRecoveredTrainReappearsAtDestination() throws Exception {
        DispatchFixture fixture = new DispatchFixture();
        fixture.registerTrain();
        fixture.moveRequestInTransit();
        CargoManifest inTransit = new CargoManifest(fixture.manifest.id(), fixture.request.id(),
                fixture.sourceStation.id(), fixture.destinationStation.id(), STONE, 4, 4, 4, 0,
                RailwayCargoState.IN_TRANSIT, fixture.trainId, "Destination", 7, 1L, 3L, "in transit");
        fixture.data.updateCargoManifest(inTransit);
        fixture.addDestinationPackage(fixture.destinationPort, "Destination", 4);
        fixture.adapter.delegate.currentStation.put(fixture.trainId, fixture.destinationCreate);
        UUID assignmentId = fixture.addAssignment(RailwayAssignmentStatus.RECOVERY_REQUIRED,
                fixture.trainId);
        RailwayAssignment result = fixture.dispatches.poll(assignmentId, 10L);
        assertEquals(RailwayAssignmentStatus.DELIVERED, result.status());
        assertEquals(LogisticsStatus.DELIVERED,
                fixture.data.logisticsRequest(fixture.request.id()).orElseThrow().status());
        assertEquals(RailwayCargoState.DELIVERED,
                fixture.data.cargoManifest(fixture.manifest.id()).orElseThrow().state());
    }

    @Test
    void dispatchCancelSettlesDeliveredQuantityAndTerminalizesManifestAndRequest() throws Exception {
        DispatchFixture fixture = new DispatchFixture();
        fixture.registerTrain();
        fixture.prepareLoadedTrainPackage(fixture.trainId);
        RailwayAssignment assignment = fixture.dispatches.create(fixture.request.id(), 10L);
        CargoManifest current = fixture.data.cargoManifest(fixture.manifest.id()).orElseThrow();
        assertNotNull(current.trainId());
        CargoManifest partial = current.withQuantities(4, 4, 2, 11L, "partial physical delivery");
        fixture.data.updateCargoManifest(partial);
        RailwayAssignment cancelled = fixture.dispatches.cancel(assignment.id(), 20L);
        assertEquals(RailwayAssignmentStatus.CANCELLED, cancelled.status());
        RailwayTariffReservation reservation = fixture.tariffs.forAssignment(assignment.id())
                .orElseThrow();
        assertEquals(RailwayTariffStatus.SETTLED, reservation.status());
        assertEquals(RailwayOperatingCost.delivered(10, 2), reservation.settledAmount());
        assertEquals(10_000L - 34L, fixture.data.economy(fixture.settlement.id()).orElseThrow()
                .currencyBalance());
        CargoManifest ended = fixture.data.cargoManifest(fixture.manifest.id()).orElseThrow();
        assertEquals(RailwayCargoState.FAILED, ended.state());
        assertEquals(2, ended.deliveredQuantity());
        assertTrue(ended.message().contains("remains"));
        LogisticsRequest request = fixture.data.logisticsRequest(fixture.request.id()).orElseThrow();
        assertTrue(request.isTerminal());
        assertTrue(request.note().contains("cancelled railway dispatch"));
        assertTrue(request.note().contains("remain"));
        assertEquals(RailwayTrainStatus.AVAILABLE,
                fixture.data.railwayTrain(fixture.trainId).orElseThrow().status());
        assertEquals(1, fixture.adapter.delegate.trainPackages.get(fixture.trainId).size(),
                "cancel must never destroy the physical package");
    }

    @Test
    void dispatchCancelZeroDeliveredReleasesTariffAndIsNotRepeatable() throws Exception {
        DispatchFixture fixture = new DispatchFixture();
        fixture.registerTrain();
        fixture.prepareLoadedTrainPackage(fixture.trainId);
        RailwayAssignment assignment = fixture.dispatches.create(fixture.request.id(), 10L);
        RailwayAssignment cancelled = fixture.dispatches.cancel(assignment.id(), 20L);
        assertEquals(RailwayAssignmentStatus.CANCELLED, cancelled.status());
        RailwayTariffReservation reservation = fixture.tariffs.forAssignment(assignment.id())
                .orElseThrow();
        assertEquals(RailwayTariffStatus.RELEASED, reservation.status());
        assertEquals(0L, reservation.settledAmount());
        assertEquals(10_000L, fixture.data.economy(fixture.settlement.id()).orElseThrow()
                .currencyBalance());
        assertEquals(RailwayCargoState.FAILED,
                fixture.data.cargoManifest(fixture.manifest.id()).orElseThrow().state());
        assertTrue(fixture.data.logisticsRequest(fixture.request.id()).orElseThrow().isTerminal());
        assertEquals(RailwayTrainStatus.AVAILABLE,
                fixture.data.railwayTrain(fixture.trainId).orElseThrow().status());
        assertThrows(SettlementDataException.class, () -> fixture.dispatches.cancel(assignment.id(), 21L));
    }

    // --- Cargo staging/polling ----------------------------------------------------------------

    @Test
    void cargoStageValidatesQuantityDuplicateAndOrderIdAllocation() throws Exception {
        DispatchFixture fixture = new DispatchFixture();
        assertThrows(SettlementDataException.class,
                () -> fixture.cargo.stage(fixture.request.id(), BlockPos.ZERO, 0, 2L));
        SettlementDataException mismatch = assertThrows(SettlementDataException.class,
                () -> fixture.cargo.stage(fixture.request.id(), BlockPos.ZERO, 2, 2L));
        assertTrue(mismatch.getMessage().contains("must equal"));
        SettlementDataException duplicate = assertThrows(SettlementDataException.class,
                () -> fixture.cargo.stage(fixture.request.id(), BlockPos.ZERO, 4, 2L));
        assertTrue(duplicate.getMessage().contains("non-terminal cargo manifest"));

        UUID seed = UUID.randomUUID();
        int base = seed.hashCode() & 0x7fffffff;
        Set<Integer> used = new HashSet<>();
        used.add(base);
        used.add((base + 1) & 0x7fffffff);
        assertEquals((base + 2) & 0x7fffffff, RailwayCargoService.allocateOrderId(seed, used));
        for (int attempt = 0; attempt < 64; attempt++) {
            used.add((base + attempt) & 0x7fffffff);
        }
        assertThrows(SettlementDataException.class, () -> RailwayCargoService.allocateOrderId(seed, used));
    }

    @Test
    void cargoPollObservesAllPortsMatchesAddressAndNormalizesLoaded() throws Exception {
        DispatchFixture fixture = new DispatchFixture();
        BlockPos firstDestination = fixture.destinationPort;
        BlockPos secondDestination = new BlockPos(22, 64, 0);
        fixture.adapter.delegate.ports.get(fixture.destinationCreate)
                .put(secondDestination, new ArrayList<>());
        fixture.addDestinationPackage(secondDestination, "Destination", 4);
        assertTrue(fixture.cargo.verifyDestination(fixture.manifest.id()),
                "verifyDestination must inspect every connected destination port");
        CargoManifest delivered = fixture.cargo.poll(fixture.manifest.id(), 5L);
        assertEquals(RailwayCargoState.DELIVERED, delivered.state());
        assertEquals(4, delivered.loadedQuantity(),
                "loaded quantity must normalize to observed destination quantity");
        assertEquals(4, delivered.deliveredQuantity());
        assertTrue(fixture.adapter.delegate.packageSnapshotsAt(fixture.destinationCreate, firstDestination)
                .isEmpty());

        DispatchFixture sourceSecondPort = new DispatchFixture();
        BlockPos secondSource = new BlockPos(2, 64, 0);
        sourceSecondPort.adapter.delegate.ports.get(sourceSecondPort.sourceCreate)
                .put(secondSource, new ArrayList<>());
        sourceSecondPort.addSourcePackage(secondSource);
        CargoManifest stillStaged = sourceSecondPort.cargo.poll(sourceSecondPort.manifest.id(), 5L);
        assertEquals(RailwayCargoState.RESERVED, stillStaged.state(),
                "a package in a non-first source port must prevent false recovery");

        DispatchFixture wrongAddress = new DispatchFixture();
        wrongAddress.addDestinationPackage(wrongAddress.destinationPort, "Elsewhere", 4);
        CargoManifest recovered = wrongAddress.cargo.poll(wrongAddress.manifest.id(), 5L);
        assertEquals(RailwayCargoState.RECOVERY_REQUIRED, recovered.state());

        DispatchFixture blankAddress = new DispatchFixture();
        blankAddress.addDestinationPackage(blankAddress.destinationPort, "", 4);
        assertEquals(RailwayCargoState.DELIVERED,
                blankAddress.cargo.poll(blankAddress.manifest.id(), 5L).state());
    }

    @Test
    void cargoPollDefersWhenSourcePortIsUnloaded() throws Exception {
        DispatchFixture fixture = new DispatchFixture();
        fixture.registerTrain();
        CargoManifest inTransit = new CargoManifest(fixture.manifest.id(), fixture.request.id(),
                fixture.sourceStation.id(), fixture.destinationStation.id(), STONE, 4, 4, 4, 0,
                RailwayCargoState.IN_TRANSIT, fixture.trainId, "Destination", 7, 1L, 2L, "in transit");
        fixture.data.updateCargoManifest(inTransit);
        fixture.adapter.unloadedPorts.add(fixture.sourcePort);
        CargoManifest deferred = fixture.cargo.poll(fixture.manifest.id(), 5L);
        assertEquals(RailwayCargoState.IN_TRANSIT, deferred.state(),
                "unloaded source port is unknown state, not loss evidence");
        fixture.adapter.unloadedPorts.clear();
        CargoManifest lost = fixture.cargo.poll(fixture.manifest.id(), 6L);
        assertEquals(RailwayCargoState.RECOVERY_REQUIRED, lost.state());
    }

    // --- Verifier idempotency ----------------------------------------------------------------

    @Test
    void verifierSkipsDuplicateRequestWritesAndConvergesRecoveryAssignment() throws Exception {
        DispatchFixture replay = new DispatchFixture();
        replay.moveRequestInTransit();
        replay.addDestinationPackage(replay.destinationPort, "Destination", 4);
        RouteSnapshot route = new RouteSnapshot(
                List.of(replay.sourceWaypoint.id(), replay.destinationWaypoint.id()),
                List.of(replay.sourceStation.id()), 0.0, 0L, true,
                Set.of(TransportModes.RAIL), Set.of());
        LogisticsRequest deliveredRequest = new LogisticsRequest(replay.request.id(),
                replay.sourceWaypoint.id(), replay.destinationWaypoint.id(), STONE, 4, 0, 4, 4,
                replay.settlement.id().toString(), 1L, 3L, LogisticsStatus.DELIVERED, 0, 0L, route,
                "already delivered");
        replay.data.updateLogisticsRequest(deliveredRequest);
        CargoManifest inTransit = new CargoManifest(replay.manifest.id(), replay.request.id(),
                replay.sourceStation.id(), replay.destinationStation.id(), STONE, 4, 4, 4, 0,
                RailwayCargoState.IN_TRANSIT, replay.trainId, "Destination", 7, 1L, 2L, "in transit");
        replay.data.updateCargoManifest(inTransit);
        UUID replayAssignment = replay.addAssignment(RailwayAssignmentStatus.IN_TRANSIT,
                replay.trainId);
        RailwayDeliveryVerifier.Result replayResult = replay.verifier.verify(replayAssignment, 10L);
        assertTrue(replayResult.delivered());
        assertEquals(RailwayAssignmentStatus.DELIVERED,
                replay.data.railwayAssignment(replayAssignment).orElseThrow().status());
        assertEquals("already delivered",
                replay.data.logisticsRequest(replay.request.id()).orElseThrow().note(),
                "duplicate request delivery write must be skipped");

        DispatchFixture recovery = new DispatchFixture();
        recovery.moveRequestInTransit();
        recovery.addDestinationPackage(recovery.destinationPort, "Destination", 4);
        CargoManifest recoveryManifest = new CargoManifest(recovery.manifest.id(), recovery.request.id(),
                recovery.sourceStation.id(), recovery.destinationStation.id(), STONE, 4, 4, 4, 0,
                RailwayCargoState.IN_TRANSIT, recovery.trainId, "Destination", 7, 1L, 2L, "in transit");
        recovery.data.updateCargoManifest(recoveryManifest);
        UUID recoveryAssignment = recovery.addAssignment(RailwayAssignmentStatus.RECOVERY_REQUIRED,
                recovery.trainId);
        RailwayDeliveryVerifier.Result recoveryResult = recovery.verifier.verify(recoveryAssignment, 10L);
        assertTrue(recoveryResult.delivered());
        assertEquals(RailwayAssignmentStatus.DELIVERED,
                recovery.data.railwayAssignment(recoveryAssignment).orElseThrow().status());
        assertEquals(LogisticsStatus.DELIVERED,
                recovery.data.logisticsRequest(recovery.request.id()).orElseThrow().status());

        DispatchFixture failedRequest = new DispatchFixture();
        failedRequest.addDestinationPackage(failedRequest.destinationPort, "Destination", 4);
        failedRequest.data.updateLogisticsRequest(failedRequest.request.withStatus(LogisticsStatus.FAILED,
                2L, "failed earlier"));
        UUID failedAssignment = failedRequest.addAssignment(RailwayAssignmentStatus.IN_TRANSIT,
                failedRequest.trainId);
        RailwayDeliveryVerifier.Result failedResult = failedRequest.verifier.verify(failedAssignment, 10L);
        assertFalse(failedResult.delivered());
        assertEquals(RailwayAssignmentStatus.FAILED,
                failedRequest.data.railwayAssignment(failedAssignment).orElseThrow().status());
        assertEquals(LogisticsStatus.FAILED,
                failedRequest.data.logisticsRequest(failedRequest.request.id()).orElseThrow().status());

        DispatchFixture partial = new DispatchFixture();
        partial.moveRequestInTransit();
        partial.addDestinationPackage(partial.destinationPort, "Destination", 2);
        RouteSnapshot partialRoute = new RouteSnapshot(
                List.of(partial.sourceWaypoint.id(), partial.destinationWaypoint.id()),
                List.of(partial.sourceStation.id()), 0.0, 0L, true,
                Set.of(TransportModes.RAIL), Set.of());
        LogisticsRequest partialRequest = new LogisticsRequest(partial.request.id(),
                partial.sourceWaypoint.id(), partial.destinationWaypoint.id(), STONE, 4, 0, 4, 2,
                partial.settlement.id().toString(), 1L, 3L, LogisticsStatus.PARTIALLY_DELIVERED, 0, 0L,
                partialRoute, "partial note");
        partial.data.updateLogisticsRequest(partialRequest);
        CargoManifest partialManifest = new CargoManifest(partial.manifest.id(), partial.request.id(),
                partial.sourceStation.id(), partial.destinationStation.id(), STONE, 4, 4, 4, 0,
                RailwayCargoState.IN_TRANSIT, partial.trainId, "Destination", 7, 1L, 2L, "in transit");
        partial.data.updateCargoManifest(partialManifest);
        UUID partialAssignment = partial.addAssignment(RailwayAssignmentStatus.IN_TRANSIT,
                partial.trainId);
        RailwayDeliveryVerifier.Result partialResult = partial.verifier.verify(partialAssignment, 10L);
        assertFalse(partialResult.delivered());
        assertEquals(2, partialResult.deliveredQuantity());
        assertEquals("partial note", partial.data.logisticsRequest(partial.request.id()).orElseThrow().note(),
                "same partial count must skip a duplicate delivery write");
        assertEquals(RailwayAssignmentStatus.PARTIALLY_DELIVERED,
                partial.data.railwayAssignment(partialAssignment).orElseThrow().status());
    }

    // --- Train release -----------------------------------------------------------------------

    @Test
    void trainReleaseFailureRemainsRetryableAndRetryRestoresSchedule() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        TestAdapter adapter = new TestAdapter();
        RailwayTrainService service = new RailwayTrainService(data, adapter);
        UUID trainId = UUID.randomUUID();
        adapter.delegate.trains.put(trainId, new CreateRailwayAdapter.TrainSnapshot(trainId, "Retry Train",
                null, null, false, false, "", true, 1, UUID.randomUUID(), "ok"));
        CompoundTag original = new CompoundTag();
        original.putString("player", "schedule");
        adapter.delegate.schedules.put(trainId, original.copy());
        service.register(trainId, 10L);
        service.applyDestination(trainId, "Destination", 20L);
        adapter.rejectRestoreSchedule = true;
        assertThrows(SettlementDataException.class, () -> service.release(trainId, 30L));
        RailwayTrain failed = data.railwayTrain(trainId).orElseThrow();
        assertEquals(RailwayTrainStatus.ASSIGNED, failed.status(),
                "restore failure must stay retryable as ASSIGNED");
        assertTrue(failed.scheduleOwned());
        assertTrue(failed.message().contains("restoration failed"));
        adapter.rejectRestoreSchedule = false;
        RailwayTrain released = service.release(trainId, 40L);
        assertEquals(RailwayTrainStatus.AVAILABLE, released.status());
        assertFalse(released.scheduleOwned());
        assertEquals("schedule", adapter.delegate.schedules.get(trainId).getString("player"));
    }

    // --- Route trade permission --------------------------------------------------------------

    private static final class RouteFixture {
        final NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        final TestAdapter adapter = new TestAdapter();
        final SettlementRecord settlementA;
        final SettlementRecord settlementB;
        final Waypoint sourceWaypoint;
        final Waypoint destinationWaypoint;
        final UUID sourceCreate = UUID.randomUUID();
        final UUID destinationCreate = UUID.randomUUID();
        final UUID graphId = UUID.randomUUID();
        final RailwayStationService stations;
        final RailwayTrainService trains;
        final RailwayRouteService routes;
        final LogisticsRequest request;

        RouteFixture(String blocA, String blocB, ResourceKey<Level> dimensionB) throws Exception {
            UUID idA = UUID.randomUUID();
            UUID idB = UUID.randomUUID();
            settlementA = new SettlementRecord(idA, "Route A", "newfrontiers:north_american", blocA,
                    Level.OVERWORLD, new BlockPos(0, 64, 0), SettlementStage.TOWN, 10, 0L);
            settlementB = new SettlementRecord(idB, "Route B", "newfrontiers:north_american", blocB,
                    dimensionB, new BlockPos(0, 64, 0), SettlementStage.TOWN, 10, 0L);
            data.add(settlementA);
            data.add(settlementB);
            data.ensureEconomy(idA);
            data.ensureEconomy(idB);
            sourceWaypoint = new Waypoint(UUID.randomUUID(), "Source", Level.OVERWORLD,
                    new BlockPos(0, 64, 0), idA, WaypointCategory.STORAGE, true, 0L, 0L, "");
            destinationWaypoint = new Waypoint(UUID.randomUUID(), "Destination", dimensionB,
                    new BlockPos(20, 64, 0), idB, WaypointCategory.PRODUCTION, true, 0L, 0L, "");
            data.addWaypoint(sourceWaypoint);
            data.addWaypoint(destinationWaypoint);
            adapter.delegate.stations.put(sourceCreate, new CreateRailwayAdapter.StationSnapshot(sourceCreate,
                    "Source", Level.OVERWORLD, sourceWaypoint.position(), graphId, 1, null));
            adapter.delegate.stations.put(destinationCreate, new CreateRailwayAdapter.StationSnapshot(
                    destinationCreate, "Destination", dimensionB, destinationWaypoint.position(), graphId,
                    1, null));
            adapter.delegate.ports.put(sourceCreate,
                    new LinkedHashMap<>(Map.of(sourceWaypoint.position(), new ArrayList<>())));
            adapter.delegate.ports.put(destinationCreate,
                    new LinkedHashMap<>(Map.of(destinationWaypoint.position(), new ArrayList<>())));
            stations = new RailwayStationService(data, adapter, WaypointService.forData(data));
            stations.register(idA, sourceWaypoint.id(), sourceCreate, RailwayStationRole.SOURCE, 1L);
            stations.register(idB, destinationWaypoint.id(), destinationCreate,
                    RailwayStationRole.DESTINATION, 1L);
            trains = new RailwayTrainService(data, adapter);
            UUID trainId = UUID.randomUUID();
            adapter.delegate.trains.put(trainId, new CreateRailwayAdapter.TrainSnapshot(trainId, "Train",
                    sourceCreate, null, false, false, "", true, 1, graphId, "ok"));
            adapter.delegate.schedules.put(trainId, new CompoundTag());
            trains.register(trainId, 1L);
            adapter.delegate.currentStation.put(trainId, sourceCreate);
            routes = new RailwayRouteService(data, adapter, stations, trains);
            request = new LogisticsRequest(UUID.randomUUID(), sourceWaypoint.id(),
                    destinationWaypoint.id(), STONE, 4, 0, 0, 0, idA.toString(), 1L, 1L,
                    LogisticsStatus.PENDING, 0, 0L, null, "");
            data.addLogisticsRequest(request);
        }

        void addTradeTreaty() throws Exception {
            data.addAgreement(new DiplomaticAgreement(UUID.randomUUID(), AgreementType.TRADE_TREATY,
                    Set.of(ResourceLocation.parse(settlementA.blocId()),
                            ResourceLocation.parse(settlementB.blocId())),
                    AgreementStatus.ACTIVE, AgreementTerms.tradeAll(), 1L, 1L, 0L, 0L, "trade"));
        }

        void addActiveConflict() throws Exception {
            ResourceLocation blocA = ResourceLocation.parse(settlementA.blocId());
            data.addConflict(new DiplomaticConflict(UUID.randomUUID(), ConflictType.DIPLOMATIC_TENSION,
                    ConflictStatus.ACTIVE, blocA, Set.of(blocA,
                            ResourceLocation.parse(settlementB.blocId())), 1L, 1L, 0L, "conflict"));
        }
    }

    @Test
    void routeDeniesHostileInactiveAndQuarantinedBlocsEvenWithTreaty() throws Exception {
        RouteFixture hostile = new RouteFixture("newfrontiers:new_world_union", "newfrontiers:other_bloc",
                Level.OVERWORLD);
        assertFalse(hostile.routes.assess(hostile.request.id()).feasible(),
                "cross-bloc route requires a trade treaty");
        hostile.addTradeTreaty();
        assertTrue(hostile.routes.assess(hostile.request.id()).feasible());
        hostile.addActiveConflict();
        assertFalse(hostile.routes.assess(hostile.request.id()).feasible(),
                "active diplomatic hostility overrides a trade treaty");

        RouteFixture destroyed = new RouteFixture("newfrontiers:new_world_union",
                "newfrontiers:other_bloc", Level.OVERWORLD);
        destroyed.addTradeTreaty();
        destroyed.data.putLifecycle(SettlementLifecycleRecord.initial(destroyed.settlementB.id(), 1L)
                .withState(SettlementLifecycleState.DESTROYED, UUID.randomUUID(), "destroyed", 2L));
        assertFalse(destroyed.routes.assess(destroyed.request.id()).feasible());

        RouteFixture quarantined = new RouteFixture("newfrontiers:new_world_union",
                "newfrontiers:other_bloc", Level.OVERWORLD);
        quarantined.addTradeTreaty();
        quarantine(quarantined.data, quarantined.settlementB.id());
        assertFalse(quarantined.routes.assess(quarantined.request.id()).feasible());

        RouteFixture sameBlocQuarantined = new RouteFixture("newfrontiers:new_world_union",
                "newfrontiers:new_world_union", Level.OVERWORLD);
        assertTrue(sameBlocQuarantined.routes.assess(sameBlocQuarantined.request.id()).feasible());
        quarantine(sameBlocQuarantined.data, sameBlocQuarantined.settlementA.id());
        assertFalse(sameBlocQuarantined.routes.assess(sameBlocQuarantined.request.id()).feasible());
    }

    // --- Station service ---------------------------------------------------------------------

    @Test
    void stationRegistrationRequiresOwnershipRejectsDuplicateWaypointAndTerminalRefsUnregister()
            throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        TestAdapter adapter = new TestAdapter();
        UUID settlementA = settlement(data, "Station A");
        UUID settlementB = settlement(data, "Station B");
        Waypoint waypointA = new Waypoint(UUID.randomUUID(), "Waypoint A", Level.OVERWORLD,
                new BlockPos(0, 64, 0), settlementA, WaypointCategory.STORAGE, true, 0L, 0L, "");
        data.addWaypoint(waypointA);
        UUID createA = UUID.randomUUID();
        UUID createA2 = UUID.randomUUID();
        adapter.delegate.stations.put(createA, new CreateRailwayAdapter.StationSnapshot(createA, "A",
                Level.OVERWORLD, waypointA.position(), UUID.randomUUID(), 1, null));
        adapter.delegate.stations.put(createA2, new CreateRailwayAdapter.StationSnapshot(createA2, "A2",
                Level.OVERWORLD, waypointA.position(), UUID.randomUUID(), 1, null));
        RailwayStationService stations = new RailwayStationService(data, adapter,
                WaypointService.forData(data));
        SettlementDataException ownership = assertThrows(SettlementDataException.class,
                () -> stations.register(settlementB, waypointA.id(), createA2,
                        RailwayStationRole.SOURCE, 1L));
        assertTrue(ownership.getMessage().contains("waypoint does not belong to settlement"));
        RailwayStation registered = stations.register(settlementA, waypointA.id(), createA,
                RailwayStationRole.SOURCE, 1L);
        SettlementDataException duplicateWaypoint = assertThrows(SettlementDataException.class,
                () -> stations.register(settlementA, waypointA.id(), createA2,
                        RailwayStationRole.SOURCE, 1L));
        assertTrue(duplicateWaypoint.getMessage().contains("waypoint is already associated"));

        Waypoint destinationWp = new Waypoint(UUID.randomUUID(), "Destination", Level.OVERWORLD,
                new BlockPos(20, 64, 0), settlementA, WaypointCategory.PRODUCTION, true, 0L, 0L, "");
        data.addWaypoint(destinationWp);
        UUID requestId = UUID.randomUUID();
        data.addLogisticsRequest(new LogisticsRequest(requestId, waypointA.id(), destinationWp.id(),
                STONE, 4, 0, 0, 0, settlementA.toString(), 1L, 1L, LogisticsStatus.PENDING, 0, 0L,
                null, ""));
        UUID manifestId = UUID.randomUUID();
        data.addCargoManifest(new CargoManifest(manifestId, requestId, registered.id(), registered.id(),
                STONE, 4, 4, 0, 0, RailwayCargoState.RECOVERY_REQUIRED, null, "A", 1, 1L, 1L, "open"));
        assertThrows(SettlementDataException.class, () -> stations.unregister(registered.id()),
                "non-terminal manifest reference blocks unregister");
        CargoManifest terminalManifest = manifestWith(data.cargoManifest(manifestId).orElseThrow(),
                RailwayCargoState.FAILED, 4, 0, 0, 2L, "closed");
        data.updateCargoManifest(terminalManifest);
        UUID assignmentId = UUID.randomUUID();
        data.addRailwayAssignment(new RailwayAssignment(assignmentId, requestId, null, registered.id(),
                registered.id(), manifestId, RailwayAssignmentStatus.IN_TRANSIT, 1L, 1L, "open"));
        assertThrows(SettlementDataException.class, () -> stations.unregister(registered.id()),
                "non-terminal assignment reference blocks unregister");
        RailwayAssignment failedAssignment = data.railwayAssignment(assignmentId).orElseThrow();
        data.updateRailwayAssignment(failedAssignment.withStatus(RailwayAssignmentStatus.FAILED, 2L,
                "closed"));
        RailwayStation removed = stations.unregister(registered.id());
        assertEquals(registered.id(), removed.id());
        assertTrue(data.railwayStations().stream().noneMatch(station -> station.id().equals(registered.id())));
    }

    // --- Construction funding/crew/plan/reconcile --------------------------------------------

    private static final class BuildFixture {
        final NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        final SettlementRecord settlement;
        final Waypoint source;
        final Waypoint destination;
        final FakeRailwayWorld world;
        final TestAdapter adapter = new TestAdapter();
        final RailwayCostModel costModel = RailwayCostModel.defaults();
        final RailwayFundingService funding;
        final RailwayConstructionService service;

        BuildFixture() throws Exception {
            this(new RailwayRoutePlanner.Options(2, 512, 16, 1024, 512, 512,
                    new int[] {8, 16}, 2, 0, true));
        }

        BuildFixture(RailwayRoutePlanner.Options options) throws Exception {
            settlement = new SettlementRecord(UUID.randomUUID(), "Rail Builders",
                    "newfrontiers:north_american", "newfrontiers:new_world_union", Level.OVERWORLD,
                    new BlockPos(0, 64, 0), SettlementStage.TOWN, 50, 0L);
            data.add(settlement);
            source = new Waypoint(UUID.randomUUID(), "Source", Level.OVERWORLD, new BlockPos(0, 64, 0),
                    settlement.id(), WaypointCategory.STORAGE, true, 0L, 0L, "");
            destination = new Waypoint(UUID.randomUUID(), "Destination", Level.OVERWORLD,
                    new BlockPos(64, 64, 0), settlement.id(), WaypointCategory.PRODUCTION, true, 0L, 0L,
                    "");
            data.addWaypoint(source);
            data.addWaypoint(destination);
            world = new FakeRailwayWorld((x, z) -> 64);
            funding = new RailwayFundingService(data, costModel);
            seedProduction(funding, settlement.id());
            service = new RailwayConstructionService(data, world, funding, costModel, options, adapter);
        }

        private static void seedProduction(RailwayFundingService funding, UUID settlementId)
                throws Exception {
            funding.addProductionRule(settlementId, "newfrontiers:iron_mine", IRON, 256, 200);
            funding.addProductionRule(settlementId, "newfrontiers:andesite_quarry", ANDESITE, 256, 200);
            funding.addProductionRule(settlementId, "newfrontiers:stone_brick_works", STONE_BRICKS,
                    256, 200);
            funding.addProductionRule(settlementId, "newfrontiers:planks_works", PLANKS, 256, 200);
            for (String rule : new String[] {"newfrontiers:iron_mine",
                    "newfrontiers:andesite_quarry", "newfrontiers:stone_brick_works",
                    "newfrontiers:planks_works"}) {
                funding.produceOnce(settlementId, rule);
            }
        }

        RailwayConstructionProject plannedAndApproved() throws Exception {
            RailwayConstructionService.PlanResult plan = service.plan(settlement.id(), source.id(),
                    destination.id(), 10L);
            assertTrue(plan.feasible());
            service.approve(plan.project().id(), 11L);
            return data.railwayConstructionProject(plan.project().id()).orElseThrow();
        }
    }

    @Test
    void fundingFundRollsBackReservationAndProjectOnPersistenceFailure() throws Exception {
        BuildFixture fixture = new BuildFixture();
        RailwayConstructionProject project = fixture.plannedAndApproved();
        RailwaySegment segment = fixture.data.railwaySegment(project.segmentId()).orElseThrow();
        Map<UUID, RailwaySegment> realSegments = privateField(fixture.data, "railwaySegments");
        boolean[] fail = {true};
        Map<UUID, RailwaySegment> failing = new LinkedHashMap<>(realSegments) {
            @Override
            public RailwaySegment put(UUID key, RailwaySegment value) {
                if (fail[0] && segment.id().equals(key)) {
                    throw new IllegalStateException("injected segment write failure");
                }
                return super.put(key, value);
            }
        };
        setPrivateField(fixture.data, "railwaySegments", failing);
        try {
            assertThrows(IllegalStateException.class, () -> fixture.service.fund(project.id(), 12L));
        } finally {
            setPrivateField(fixture.data, "railwaySegments", realSegments);
        }
        assertTrue(fixture.data.railwayFundingReservations().stream()
                .allMatch(reservation -> reservation.status() == RailwayFundingStatus.RELEASED),
                "failed funding must not leave an orphan RESERVED funding record");
        assertTrue(fixture.data.economy(fixture.settlement.id()).orElseThrow().ledger().reservations()
                .isEmpty());
        RailwayConstructionProject restored = fixture.data.railwayConstructionProject(project.id())
                .orElseThrow();
        assertEquals(RailwayConstructionStatus.WAITING_FOR_FUNDING, restored.status());
        assertNull(restored.reservationId());
        assertEquals(RailwaySegmentStatus.PLANNED,
                fixture.data.railwaySegment(segment.id()).orElseThrow().status());
    }

    @Test
    void zeroCostRouteFundsAndStartsWithoutReservation() throws Exception {
        BuildFixture fixture = new BuildFixture();
        UUID decisionId = UUID.randomUUID();
        fixture.data.addRailwayRouteDecision(new RailwayRouteDecision(decisionId,
                fixture.source.id(), fixture.destination.id(), Level.OVERWORLD, fixture.source.position(),
                fixture.destination.position(), List.of(), "", Map.of(), 1, 1L,
                RailwayRouteStatus.APPROVED, "zero-cost"));
        RailwaySegment segment = new RailwaySegment(UUID.randomUUID(), decisionId, fixture.source.id(),
                fixture.destination.id(), Level.OVERWORLD, RailwaySegmentKind.TRACK,
                RailwaySegmentStatus.PLANNED, List.of(BlockPos.ZERO, new BlockPos(1, 64, 0)), 1, 0, 0,
                0, 1L, 1L, "zero-cost");
        fixture.data.addRailwaySegment(segment);
        UUID projectId = UUID.randomUUID();
        fixture.data.addRailwayConstructionProject(new RailwayConstructionProject(projectId,
                segment.id(), fixture.settlement.id(), decisionId,
                RailwayConstructionStatus.WAITING_FOR_FUNDING, null, 0, 0, 2, null, Map.of(),
                RailwayRouteGeometry.empty(segment.id()), -1, "", 1L, 1L, 0L, "zero-cost"));
        RailwayConstructionProject funded = fixture.service.fund(projectId, 2L);
        assertEquals(RailwayConstructionStatus.FUNDED, funded.status());
        assertNull(funded.reservationId());
        assertTrue(fixture.service.estimate(projectId).fundable());
        fixture.service.createAndAssignCrew(projectId, "Zero Crew", 3L);
        RailwayConstructionProject started = fixture.service.start(projectId, 4L);
        assertEquals(RailwayConstructionStatus.IN_PROGRESS, started.status());
        assertTrue(fixture.data.economy(fixture.settlement.id()).orElseThrow().ledger().reservations()
                .isEmpty());
    }

    @Test
    void crewInvariantsRejectBadAssignmentsPauseOnlyMatchingProjectAndRequireLiveCrew()
            throws Exception {
        BuildFixture fixture = new BuildFixture();
        RailwayConstructionProject projectA = fixture.plannedAndApproved();
        fixture.service.fund(projectA.id(), 12L);
        RailwayCrew crew = fixture.service.createCrew(fixture.settlement.id(), "Crew A",
                Level.OVERWORLD, BlockPos.ZERO, 13L);
        fixture.service.assignCrew(projectA.id(), crew.id(), 14L);
        RailwayCrew second = fixture.service.createCrew(fixture.settlement.id(), "Crew B",
                Level.OVERWORLD, BlockPos.ZERO, 14L);
        SettlementDataException alreadyCrew = assertThrows(SettlementDataException.class,
                () -> fixture.service.assignCrew(projectA.id(), second.id(), 15L));
        assertTrue(alreadyCrew.getMessage().contains("already has"));
        assertEquals(RailwayCrewStatus.IDLE,
                fixture.data.railwayCrew(second.id()).orElseThrow().status());
        assertEquals(crew.id(), fixture.data.railwayConstructionProject(projectA.id()).orElseThrow()
                .crewId());

        fixture.data.updateRailwayCrew(second.withStatus(RailwayCrewStatus.RELEASED, 16L, "retired"));
        assertThrows(SettlementDataException.class,
                () -> fixture.service.assignCrew(projectA.id(), second.id(), 16L));

        RailwayConstructionProject projectB = fixture.plannedAndApproved();
        fixture.service.fund(projectB.id(), 12L);
        RailwayConstructionProject fundedA = fixture.data.railwayConstructionProject(projectA.id())
                .orElseThrow();
        fixture.service.start(projectA.id(), 17L);
        RailwayCrew constructing = fixture.data.railwayCrew(crew.id()).orElseThrow();
        assertEquals(RailwayCrewStatus.CONSTRUCTING, constructing.status());
        // A stale crew pointer must not pause an unrelated project on release.
        fixture.data.updateRailwayCrew(constructing.withAssignment(projectB.id(),
                RailwayCrewStatus.ASSIGNED, constructing.position(), 18L, "stale pointer"));
        fixture.service.releaseCrew(crew.id(), 19L);
        assertEquals(RailwayConstructionStatus.FUNDED,
                fixture.data.railwayConstructionProject(projectB.id()).orElseThrow().status());
        assertNull(fixture.data.railwayConstructionProject(projectB.id()).orElseThrow().crewId());
        assertEquals(RailwayConstructionStatus.IN_PROGRESS,
                fixture.data.railwayConstructionProject(projectA.id()).orElseThrow().status(),
                "project whose crew pointer was overwritten is not paused by the stale release");

        RailwayConstructionProject terminal = fixture.plannedAndApproved();
        fixture.service.cancel(terminal.id(), 20L);
        assertThrows(SettlementDataException.class,
                () -> fixture.service.assignCrew(terminal.id(), second.id(), 21L));

        BuildFixture startFixture = new BuildFixture();
        RailwayConstructionProject startProject = startFixture.plannedAndApproved();
        startFixture.service.fund(startProject.id(), 12L);
        RailwayCrew startCrew = startFixture.service.createAndAssignCrew(startProject.id(), "Live",
                13L);
        startFixture.data.updateRailwayCrew(startCrew.withStatus(RailwayCrewStatus.RELEASED, 14L,
                "released"));
        assertThrows(SettlementDataException.class,
                () -> startFixture.service.start(startProject.id(), 15L));
        RailwayConstructionProject waiting = startFixture.data
                .railwayConstructionProject(startProject.id()).orElseThrow();
        assertEquals(RailwayConstructionStatus.WAITING_FOR_CREW, waiting.status());
        assertNull(waiting.crewId());
        assertTrue(startFixture.data.railwayFundingReservations().stream()
                .allMatch(reservation -> reservation.status() == RailwayFundingStatus.RESERVED));
        assertNotNull(fundedA);
    }

    @Test
    void planGeometryFailureRemovesSegmentAndCancelsDecision() throws Exception {
        BuildFixture fixture = new BuildFixture(new RailwayRoutePlanner.Options(16, 512, 16, 1024,
                512, 512, new int[] {8}, 2, 0, true));
        fixture.world.unloaded(3, 0);
        RailwayConstructionService.PlanResult result = fixture.service.plan(fixture.settlement.id(),
                fixture.source.id(), fixture.destination.id(), 10L);
        assertFalse(result.feasible());
        assertNull(result.segment());
        assertTrue(fixture.data.railwaySegments().isEmpty(), "geometry failure must not orphan a segment");
        assertTrue(fixture.data.railwayConstructionProjects().isEmpty());
        assertEquals(1, fixture.data.railwayRouteDecisions().size());
        RailwayRouteDecision decision = fixture.data.railwayRouteDecisions().getFirst();
        assertEquals(RailwayRouteStatus.CANCELLED, decision.status());
        assertTrue(decision.message().contains("selected route geometry rejected"));
    }

    @Test
    void constructionReconcileGuardsStatusesAndUpdatesLastProcessedTick() throws Exception {
        BuildFixture fixture = new BuildFixture();
        RailwayConstructionProject project = fixture.plannedAndApproved();
        fixture.service.fund(project.id(), 12L);
        fixture.service.createAndAssignCrew(project.id(), "Crew", 13L);
        fixture.service.start(project.id(), 14L);
        RailwayConstructionService.AdvanceResult one = fixture.service.advance(project.id(), 1, 15L);
        assertEquals(RailwayConstructionStatus.IN_PROGRESS, one.project().status());
        assertEquals(1, one.project().cursor());
        assertEquals(15L, one.project().lastProcessedTick());
        RailwaySegment segment = fixture.data.railwaySegment(project.segmentId()).orElseThrow();
        fixture.service.pause(project.id(), 16L);
        RailwayConstructionProject paused = fixture.data.railwayConstructionProject(project.id())
                .orElseThrow();
        assertEquals(RailwayConstructionStatus.PAUSED, paused.status());
        RailwayConstructionProject afterReconcile = fixture.service.reconcile(project.id(), 17L);
        assertEquals(RailwayConstructionStatus.PAUSED, afterReconcile.status());
        assertEquals(1, afterReconcile.cursor());
        assertEquals("minecraft:air",
                fixture.world.blockIdAt(segment.dimension(), segment.path().get(1)),
                "paused project must never place blocks during reconcile");
        fixture.service.resume(project.id(), 18L);
        RailwayConstructionService.AdvanceResult finished = fixture.service.advance(project.id(), 1000,
                19L);
        assertEquals(RailwayConstructionStatus.VALIDATING, finished.project().status());
        assertEquals(19L, finished.project().lastProcessedTick());
        RailwayConstructionProject completed = fixture.service.validate(project.id(), 20L);
        assertEquals(RailwayConstructionStatus.COMPLETED, completed.status());
        assertEquals(20L, completed.lastProcessedTick());

        BuildFixture cancelledFixture = new BuildFixture();
        RailwayConstructionProject cancelled = cancelledFixture.plannedAndApproved();
        cancelledFixture.service.fund(cancelled.id(), 21L);
        RailwayConstructionProject cancelledProject = cancelledFixture.service.cancel(cancelled.id(), 22L);
        RailwaySegment cancelledSegment = cancelledFixture.data
                .railwaySegment(cancelledProject.segmentId()).orElseThrow();
        RailwayConstructionProject reconciledCancelled = cancelledFixture.service.reconcile(cancelled.id(),
                23L);
        assertEquals(RailwayConstructionStatus.CANCELLED, reconciledCancelled.status());
        assertEquals(0, reconciledCancelled.cursor());
        assertEquals("minecraft:air", cancelledFixture.world.blockIdAt(cancelledSegment.dimension(),
                cancelledSegment.path().getFirst()), "cancelled project must never place blocks");
    }

    // --- MaterialSupply dimension-aware keys --------------------------------------------------

    private static final class SimpleStore implements MaterialStore {
        final Map<ItemResource, Integer> counts = new LinkedHashMap<>();

        SimpleStore add(ItemResource resource, int amount) {
            counts.merge(resource, amount, Integer::sum);
            return this;
        }

        @Override public boolean accessible() { return true; }
        @Override public long count(ItemResource resource) { return counts.getOrDefault(resource, 0); }
        @Override public int extract(ItemResource resource, int amount) {
            int have = counts.getOrDefault(resource, 0);
            int take = Math.min(have, amount);
            if (take > 0) {
                counts.put(resource, have - take);
            }
            return take;
        }
        @Override public int insert(ItemResource resource, int amount) {
            counts.merge(resource, amount, Integer::sum);
            return amount;
        }
        @Override public int slotCount() { return 64; }
    }

    private static final class DimConstructionWorld implements ConstructionWorld {
        final Map<String, SimpleStore> stores = new HashMap<>();

        SimpleStore put(ResourceKey<Level> dimension, BlockPos position, SimpleStore store) {
            stores.put(key(dimension, position), store);
            return store;
        }

        private static String key(ResourceKey<Level> dimension, BlockPos position) {
            return dimension.location() + "@" + position.asLong();
        }

        @Override public boolean isChunkLoaded(ResourceKey<Level> dimension, BlockPos pos) { return true; }
        @Override public BlockKind kindAt(ResourceKey<Level> dimension, BlockPos pos) {
            return BlockKind.AIR;
        }
        @Override public boolean matches(ResourceKey<Level> dimension, BlockPos pos, String expectedState) {
            return false;
        }
        @Override public boolean place(ResourceKey<Level> dimension, BlockPos pos, String blockState) {
            return true;
        }
        @Override public MaterialStore materialStore(ResourceKey<Level> dimension, BlockPos pos) {
            return stores.get(key(dimension, pos));
        }
        @Override public int minBuildHeight(ResourceKey<Level> dimension) { return -64; }
        @Override public int maxBuildHeight(ResourceKey<Level> dimension) { return 320; }
    }

    @Test
    void materialSupplyActiveReservationKeysAreDimensionAware() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID overworldSettlement = UUID.randomUUID();
        UUID netherSettlement = UUID.randomUUID();
        BlockPos sourcePos = new BlockPos(10, 64, 0);
        data.add(new SettlementRecord(overworldSettlement, "Overworld Town",
                "newfrontiers:north_american", "newfrontiers:new_world_union", Level.OVERWORLD,
                new BlockPos(100, 64, 0), SettlementStage.CAMP, 1, 0L));
        data.add(new SettlementRecord(netherSettlement, "Nether Town",
                "newfrontiers:north_american", "newfrontiers:new_world_union", Level.NETHER,
                new BlockPos(100, 64, 0), SettlementStage.CAMP, 1, 0L));
        DimConstructionWorld world = new DimConstructionWorld();
        world.put(Level.OVERWORLD, sourcePos, new SimpleStore().add(STONE, 1));
        world.put(Level.NETHER, sourcePos, new SimpleStore().add(STONE, 1));
        data.putCentralWarehouse(new CentralWarehouse(overworldSettlement,
                ResourceLocation.parse("newfrontiers:test_hall"), null, Level.OVERWORLD,
                new BlockPos(100, 64, 0), List.of(sourcePos), CentralWarehouse.Status.ACTIVE, "test", 0L));
        data.putCentralWarehouse(new CentralWarehouse(netherSettlement,
                ResourceLocation.parse("newfrontiers:test_hall"), null, Level.NETHER,
                new BlockPos(100, 64, 0), List.of(sourcePos), CentralWarehouse.Status.ACTIVE, "test", 0L));
        UUID overworldProjectId = UUID.randomUUID();
        UUID netherProjectId = UUID.randomUUID();
        ConstructionProject overworldProject = new ConstructionProject(overworldProjectId,
                overworldSettlement, ResourceLocation.parse("newfrontiers:test_hall"), Level.OVERWORLD,
                new BlockPos(0, 64, 0), sourcePos, ProjectStatus.PLANNED, 0, Map.of(STONE, 1), Map.of(),
                1L, 1L, "", 0, true, List.of(), 0, List.of());
        overworldProject = MaterialSupply.initialReservation(data, world, null, overworldProject, 2L);
        assertEquals(ProjectStatus.READY, overworldProject.status());
        assertEquals(1, overworldProject.totalReserved(STONE));
        data.addProject(overworldProject);
        ConstructionProject netherProject = new ConstructionProject(netherProjectId, netherSettlement,
                ResourceLocation.parse("newfrontiers:test_hall"), Level.NETHER, new BlockPos(0, 64, 0),
                sourcePos, ProjectStatus.PLANNED, 0, Map.of(STONE, 1), Map.of(), 1L, 1L, "", 0, true,
                List.of(), 0, List.of());
        netherProject = MaterialSupply.initialReservation(data, world, null, netherProject, 3L);
        assertEquals(ProjectStatus.READY, netherProject.status(),
                "same coordinates in another dimension must not consume overworld reservations");
        assertEquals(1, netherProject.totalReserved(STONE));
        List<MaterialReservation> reservations = netherProject.reservations();
        assertTrue(reservations.stream().anyMatch(reservation -> reservation.source().equals(sourcePos)));
    }

    // --- Track builder obstruction -----------------------------------------------------------

    @Test
    void trackBuilderRejectsNonReplaceableRailCellObstruction() {
        FakeRailwayWorld world = new FakeRailwayWorld((x, z) -> 64);
        BlockPos rail = new BlockPos(5, 64, 0);
        world.setBlock(rail, "minecraft:stone");
        RailwayTrackBuilder builder = new RailwayTrackBuilder(world);
        RailwayTrackBuilder.Result result = builder.placeStraight(Level.OVERWORLD,
                RailwaySegmentKind.TRACK, rail, false, 0);
        assertEquals(RailwayTrackBuilder.Outcome.BLOCKED_OBSTRUCTION, result.outcome());
        assertEquals("minecraft:stone", world.blockIdAt(Level.OVERWORLD, rail));
        assertEquals("minecraft:air", world.blockIdAt(Level.OVERWORLD, rail.below()),
                "obstruction check must run before any terrain placement");
        world.setBlock(rail, "create:track[shape=zo,waterlogged=false]");
        RailwayTrackBuilder.Result wrongShape = builder.placeStraight(Level.OVERWORLD,
                RailwaySegmentKind.TRACK, rail, false, 0);
        assertEquals(RailwayTrackBuilder.Outcome.BLOCKED_OBSTRUCTION, wrongShape.outcome(),
                "wrong-orientation existing track must not be accepted as already present");
        world.setBlock(rail, "create:track[shape=xo,waterlogged=false]");
        assertEquals(RailwayTrackBuilder.Outcome.ALREADY_PRESENT,
                builder.placeStraight(Level.OVERWORLD, RailwaySegmentKind.TRACK, rail, false, 0).outcome());
    }

    // --- Rolling stock safety ----------------------------------------------------------------

    private static final class RollingFixture {
        final SettlementRecord settlement;
        final Waypoint sourceWaypoint;
        final Waypoint destinationWaypoint;
        final FakeRailwayWorld world = new FakeRailwayWorld((x, z) -> 64);
        final TestAdapter adapter = new TestAdapter();
        final RailwayStationService stations;
        final RailwayTrainService trains;
        final RailwayRollingStockService rolling;

        RollingFixture(NewFrontiersWorldData data) throws Exception {
            settlement = new SettlementRecord(UUID.randomUUID(), "Rolling Town",
                    "newfrontiers:north_american", "newfrontiers:new_world_union", Level.OVERWORLD,
                    new BlockPos(0, 64, 0), SettlementStage.TOWN, 10, 0L);
            data.add(settlement);
            data.ensureEconomy(settlement.id());
            sourceWaypoint = new Waypoint(UUID.randomUUID(), "Source", Level.OVERWORLD,
                    new BlockPos(0, 64, 0), settlement.id(), WaypointCategory.STORAGE, true, 0L, 0L, "");
            destinationWaypoint = new Waypoint(UUID.randomUUID(), "Destination", Level.OVERWORLD,
                    new BlockPos(20, 64, 0), settlement.id(), WaypointCategory.PRODUCTION, true, 0L, 0L,
                    "");
            data.addWaypoint(sourceWaypoint);
            data.addWaypoint(destinationWaypoint);
            stations = new RailwayStationService(data, adapter, WaypointService.forData(data));
            trains = new RailwayTrainService(data, adapter);
            rolling = new RailwayRollingStockService(data, world, adapter, stations, trains);
        }

        RailwayStation registerSourceStation(NewFrontiersWorldData data) throws Exception {
            UUID createId = UUID.randomUUID();
            adapter.delegate.stations.put(createId, new CreateRailwayAdapter.StationSnapshot(createId,
                    "Source", Level.OVERWORLD, sourceWaypoint.position(), UUID.randomUUID(), 1, null));
            return stations.register(settlement.id(), sourceWaypoint.id(), createId,
                    RailwayStationRole.SOURCE, 1L);
        }

        void addSegment(NewFrontiersWorldData data) throws Exception {
            UUID decisionId = UUID.randomUUID();
            data.addRailwayRouteDecision(new RailwayRouteDecision(decisionId, sourceWaypoint.id(),
                    destinationWaypoint.id(), Level.OVERWORLD, sourceWaypoint.position(),
                    destinationWaypoint.position(), List.of(), "", Map.of(), 1, 1L,
                    RailwayRouteStatus.APPROVED, "rolling"));
            List<BlockPos> path = new ArrayList<>();
            for (int x = 0; x <= 20; x++) {
                path.add(new BlockPos(x, 64, 0));
            }
            data.addRailwaySegment(new RailwaySegment(UUID.randomUUID(), decisionId, sourceWaypoint.id(),
                    destinationWaypoint.id(), Level.OVERWORLD, RailwaySegmentKind.TRACK,
                    RailwaySegmentStatus.OPERATIONAL, path, path.size() - 1, 0, 0, 0, 1L, 1L,
                    "rolling"));
        }
    }

    @Test
    void buildStationPreflightRejectsObstructionAndInactiveSettlementWithoutChanges() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        RollingFixture fixture = new RollingFixture(data);
        BlockPos stationPos = new BlockPos(5, 64, 5);
        BlockPos trackPos = new BlockPos(5, 64, 4);
        BlockPos portPos = new BlockPos(7, 64, 5);
        fixture.world.setBlock(stationPos, "minecraft:stone");
        SettlementDataException obstruction = assertThrows(SettlementDataException.class,
                () -> fixture.rolling.buildStation(fixture.settlement.id(), fixture.sourceWaypoint.id(),
                        stationPos, trackPos, portPos, "Test Station", RailwayStationRole.SOURCE, 2L));
        assertTrue(obstruction.getMessage().contains("obstructed"));
        assertEquals("minecraft:stone", fixture.world.blockIdAt(Level.OVERWORLD, stationPos));
        assertEquals("minecraft:air", fixture.world.blockIdAt(Level.OVERWORLD, portPos));
        assertTrue(data.railwayStations().isEmpty());

        fixture.world.setBlock(stationPos, "minecraft:air");
        fixture.world.blockEntityAt(portPos);
        assertThrows(SettlementDataException.class,
                () -> fixture.rolling.buildStation(fixture.settlement.id(), fixture.sourceWaypoint.id(),
                        stationPos, trackPos, portPos, "Test Station", RailwayStationRole.SOURCE, 3L));
        assertEquals("minecraft:air", fixture.world.blockIdAt(Level.OVERWORLD, stationPos));
        assertTrue(data.railwayStations().isEmpty());

        NewFrontiersWorldData destroyedData = NewFrontiersWorldData.empty();
        RollingFixture destroyed = new RollingFixture(destroyedData);
        destroyedData.putLifecycle(SettlementLifecycleRecord.initial(destroyed.settlement.id(), 1L)
                .withState(SettlementLifecycleState.DESTROYED, UUID.randomUUID(), "destroyed", 2L));
        assertThrows(SettlementDataException.class,
                () -> destroyed.rolling.buildStation(destroyed.settlement.id(),
                        destroyed.sourceWaypoint.id(), stationPos, trackPos, portPos, "Destroyed",
                        RailwayStationRole.SOURCE, 4L));
        assertEquals("minecraft:air", destroyed.world.blockIdAt(Level.OVERWORLD, stationPos));
    }

    @Test
    void buildStationRollsBackPlacedBlocksWhenCreateConfigurationOrPortAttachFails() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        RollingFixture fixture = new RollingFixture(data);
        BlockPos stationPos = new BlockPos(5, 64, 5);
        BlockPos trackPos = new BlockPos(5, 64, 4);
        BlockPos portPos = new BlockPos(7, 64, 5);
        fixture.world.setBlock(stationPos, "minecraft:dirt");
        SettlementDataException naturalGround = assertThrows(SettlementDataException.class,
                () -> fixture.rolling.buildStation(fixture.settlement.id(), fixture.sourceWaypoint.id(),
                        stationPos, trackPos, portPos, "Ground Station", RailwayStationRole.SOURCE, 2L));
        assertTrue(naturalGround.getMessage().contains("obstructed"));
        assertEquals("minecraft:dirt", fixture.world.blockIdAt(Level.OVERWORLD, stationPos),
                "station placement must not overwrite player/terrain dirt");

        fixture.world.setBlock(stationPos, "minecraft:air");
        fixture.adapter.rejectConfigureStation = true;
        assertThrows(SettlementDataException.class,
                () -> fixture.rolling.buildStation(fixture.settlement.id(), fixture.sourceWaypoint.id(),
                        stationPos, trackPos, portPos, "Broken Config", RailwayStationRole.SOURCE, 3L));
        assertEquals("minecraft:air", fixture.world.blockIdAt(Level.OVERWORLD, stationPos),
                "failed station configuration must roll back the placed station block");
        assertEquals("minecraft:air", fixture.world.blockIdAt(Level.OVERWORLD, portPos));
        assertTrue(data.railwayStations().isEmpty());

        fixture.adapter.rejectConfigureStation = false;
        fixture.adapter.rejectAttachPort = true;
        assertThrows(SettlementDataException.class,
                () -> fixture.rolling.buildStation(fixture.settlement.id(), fixture.sourceWaypoint.id(),
                        stationPos, trackPos, portPos, "Broken Port", RailwayStationRole.SOURCE, 4L));
        assertEquals("minecraft:air", fixture.world.blockIdAt(Level.OVERWORLD, stationPos),
                "failed port attach must roll back station and port blocks");
        assertEquals("minecraft:air", fixture.world.blockIdAt(Level.OVERWORLD, portPos));
        assertTrue(data.railwayStations().isEmpty());

        // Existing postbox with another facing must not be overwritten or mutated.
        fixture.adapter.rejectAttachPort = false;
        fixture.world.setBlock(portPos, "create:white_postbox[facing=north]");
        assertThrows(SettlementDataException.class,
                () -> fixture.rolling.buildStation(fixture.settlement.id(), fixture.sourceWaypoint.id(),
                        stationPos, trackPos, portPos, "Wrong Port State", RailwayStationRole.SOURCE, 5L));
        assertEquals("create:white_postbox[facing=north]",
                fixture.world.blockStateAt(Level.OVERWORLD, portPos));
        fixture.world.setBlock(portPos, "minecraft:air");

        // Rollback restores the full original replaceable block state, not only its block id.
        fixture.world.setBlock(stationPos, "minecraft:oak_leaves[persistent=true]");
        fixture.adapter.rejectConfigureStation = true;
        assertThrows(SettlementDataException.class,
                () -> fixture.rolling.buildStation(fixture.settlement.id(), fixture.sourceWaypoint.id(),
                        stationPos, trackPos, portPos, "Leaves Rollback", RailwayStationRole.SOURCE, 6L));
        assertEquals("minecraft:oak_leaves[persistent=true]",
                fixture.world.blockStateAt(Level.OVERWORLD, stationPos));
        assertTrue(data.railwayStations().isEmpty());
    }

    @Test
    void buildTrainPreflightsTargetsAndRollsBackNewlyPlacedCarriageBlocks() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        RollingFixture fixture = new RollingFixture(data);
        fixture.registerSourceStation(data);
        fixture.addSegment(data);
        RailwaySegment segment = data.railwaySegments().getFirst();
        BlockPos obstructed = new BlockPos(2, 65, 0);
        fixture.world.setBlock(obstructed, "minecraft:stone");
        SettlementDataException blocked = assertThrows(SettlementDataException.class,
                () -> fixture.rolling.buildTrain(segment.id(), true, fixture.settlement.id(), "Train",
                        5L));
        assertTrue(blocked.getMessage().contains("obstructed"));
        for (int x = 1; x <= 6; x++) {
            String id = fixture.world.blockIdAt(Level.OVERWORLD, new BlockPos(x, 65, 0));
            if (x == 2) {
                assertEquals("minecraft:stone", id);
            } else {
                assertEquals("minecraft:air", id, "preflight failure must not partially place carriage blocks");
            }
        }
        assertTrue(data.railwayTrains().isEmpty());

        fixture.world.setBlock(obstructed, "minecraft:air");
        fixture.adapter.delegate.assemblySucceeds = false;
        SettlementDataException assemblyFailure = assertThrows(SettlementDataException.class,
                () -> fixture.rolling.buildTrain(segment.id(), true, fixture.settlement.id(), "Train",
                        6L));
        assertTrue(assemblyFailure.getMessage().contains("assemble"));
        for (int x = 1; x <= 6; x++) {
            assertEquals("minecraft:air",
                    fixture.world.blockIdAt(Level.OVERWORLD, new BlockPos(x, 65, 0)),
                    "failed assembly must roll back newly placed carriage blocks");
        }

        fixture.world.setBlock(new BlockPos(1, 65, 0), "create:small_bogey");
        fixture.world.setBlock(obstructed, "minecraft:stone");
        assertThrows(SettlementDataException.class,
                () -> fixture.rolling.buildTrain(segment.id(), true, fixture.settlement.id(), "Train",
                        7L));
        assertEquals("create:small_bogey",
                fixture.world.blockIdAt(Level.OVERWORLD, new BlockPos(1, 65, 0)),
                "pre-existing expected carriage block is not removed by preflight failure");
        assertEquals("minecraft:stone", fixture.world.blockIdAt(Level.OVERWORLD, obstructed));

        fixture.world.setBlock(obstructed, "minecraft:air");
        fixture.adapter.delegate.assemblySucceeds = false;
        assertThrows(SettlementDataException.class,
                () -> fixture.rolling.buildTrain(segment.id(), true, fixture.settlement.id(), "Train",
                        8L));
        assertEquals("create:small_bogey",
                fixture.world.blockIdAt(Level.OVERWORLD, new BlockPos(1, 65, 0)),
                "idempotent pre-existing carriage block survives assembly rollback");
        for (int x = 2; x <= 6; x++) {
            assertEquals("minecraft:air",
                    fixture.world.blockIdAt(Level.OVERWORLD, new BlockPos(x, 65, 0)),
                    "newly placed blocks are rolled back to air");
        }
    }

    // --- End-to-end item conservation helper ------------------------------------------------

    // Ensures the tariff helper manifest arithmetic remains explicit in this suite.
    private static void assertNoReservedLedger(NewFrontiersWorldData data) {
        for (var economy : data.economies()) {
            assertTrue(economy.ledger().reservations().isEmpty());
        }
    }
}

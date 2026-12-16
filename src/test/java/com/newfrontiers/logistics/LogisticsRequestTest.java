// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.logistics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class LogisticsRequestTest {
    private static final ItemResource WHEAT = ItemResource.of(ResourceLocation.parse("minecraft:wheat"));

    private static LogisticsRequest pending(UUID source, UUID destination, int quantity) {
        return new LogisticsRequest(UUID.randomUUID(), source, destination, WHEAT, quantity, 0, 0, 0,
                "console", 100L, 100L, LogisticsStatus.PENDING, 0, 0L, null, "");
    }

    private static RouteSnapshot snapshot(UUID source, UUID destination, UUID connection) {
        return new RouteSnapshot(List.of(source, destination), List.of(connection), 1.0, 5L, true,
                Set.of(TransportModes.ROAD), Set.of());
    }

    private static NewFrontiersWorldData dataWithSettlementAndWaypoints() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        data.add(new SettlementRecord(UUID.randomUUID(), "Town", "newfrontiers:north_american",
                "newfrontiers:new_world_union", Level.OVERWORLD, BlockPos.ZERO, SettlementStage.CAMP, 1, 0L));
        return data;
    }

    @Test
    void pendingRequestStartsWithoutMovement() {
        LogisticsRequest request = pending(UUID.randomUUID(), UUID.randomUUID(), 10);
        assertEquals(LogisticsStatus.PENDING, request.status());
        assertEquals(0, request.reservedQuantity());
        assertEquals(0, request.dispatchedQuantity());
        assertEquals(0, request.deliveredQuantity());
        assertEquals(10, request.remainingQuantity());
        assertFalse(request.isTerminal());
    }

    @Test
    void validLifecycleReachesPartialAndDelivered() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID edge = UUID.randomUUID();
        LogisticsRequest request = pending(a, b, 10);
        LogisticsRequest planned = request.planned(snapshot(a, b, edge), 110L, "planned");
        assertEquals(LogisticsStatus.ROUTE_AVAILABLE, planned.status());
        assertEquals(0, planned.deliveredQuantity());

        LogisticsRequest inTransit = planned.withStatus(LogisticsStatus.IN_TRANSIT, 120L, "dispatch");
        LogisticsRequest partial = inTransit.withProgress(4, 2, 130L, "partial");
        assertEquals(LogisticsStatus.PARTIALLY_DELIVERED, partial.status());
        assertEquals(4, partial.dispatchedQuantity());
        assertEquals(2, partial.deliveredQuantity());
        assertEquals(8, partial.remainingQuantity());

        LogisticsRequest delivered = partial.withProgress(10, 10, 140L, "verified");
        assertEquals(LogisticsStatus.DELIVERED, delivered.status());
        assertEquals(10, delivered.deliveredQuantity());
        assertEquals(0, delivered.remainingQuantity());
        assertTrue(delivered.isTerminal());
    }

    @Test
    void invalidTransitionsAreRejected() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID edge = UUID.randomUUID();
        LogisticsRequest request = pending(a, b, 5);
        assertThrows(IllegalStateException.class,
                () -> request.withStatus(LogisticsStatus.DELIVERED, 101L, "skip"));
        LogisticsRequest delivered = request.planned(snapshot(a, b, edge), 101L, "planned")
                .withStatus(LogisticsStatus.IN_TRANSIT, 102L, "transit")
                .withProgress(5, 5, 103L, "done");
        assertThrows(IllegalStateException.class,
                () -> delivered.withStatus(LogisticsStatus.IN_TRANSIT, 104L, "backwards"));
    }

    @Test
    void deliveredAndPartialStatusesRequireConsistentQuantities() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID edge = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class, () -> new LogisticsRequest(UUID.randomUUID(), a, b,
                WHEAT, 10, 0, 10, 5, "console", 100L, 100L, LogisticsStatus.DELIVERED, 0, 0L,
                snapshot(a, b, edge), ""));
        assertThrows(IllegalArgumentException.class, () -> new LogisticsRequest(UUID.randomUUID(), a, b,
                WHEAT, 10, 0, 10, 0, "console", 100L, 100L, LogisticsStatus.PARTIALLY_DELIVERED, 0, 0L,
                snapshot(a, b, edge), ""));
        assertThrows(IllegalArgumentException.class, () -> new LogisticsRequest(UUID.randomUUID(), a, b,
                WHEAT, 10, 0, 10, 10, "console", 100L, 100L, LogisticsStatus.PARTIALLY_DELIVERED, 0, 0L,
                snapshot(a, b, edge), ""));
    }

    @Test
    void routeBackedStatusesRequireARouteSnapshot() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class, () -> new LogisticsRequest(UUID.randomUUID(), a, b,
                WHEAT, 10, 0, 0, 0, "console", 100L, 100L, LogisticsStatus.ROUTE_AVAILABLE, 0, 0L, null, ""));
    }

    @Test
    void quantitiesAndEndpointsAreValidated() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class, () -> pending(a, a, 1));
        assertThrows(IllegalArgumentException.class, () -> pending(a, b, 0));
        assertThrows(IllegalArgumentException.class, () -> new LogisticsRequest(UUID.randomUUID(), a, b,
                WHEAT, 10, 11, 0, 0, "console", 100L, 100L, LogisticsStatus.PENDING, 0, 0L, null, ""));
        assertThrows(IllegalArgumentException.class, () -> new LogisticsRequest(UUID.randomUUID(), a, b,
                WHEAT, 10, 0, 5, 6, "console", 100L, 100L, LogisticsStatus.PENDING, 0, 0L, null, ""));
        assertThrows(IllegalArgumentException.class, () -> new LogisticsRequest(UUID.randomUUID(), a, b,
                WHEAT, 10, 0, 0, 0, " ", 100L, 100L, LogisticsStatus.PENDING, 0, 0L, null, ""));
        assertThrows(IllegalArgumentException.class, () -> new LogisticsRequest(UUID.randomUUID(), a, b,
                WHEAT, 10, 0, 0, 0, "console", 100L, 99L, LogisticsStatus.PENDING, 0, 0L, null, ""));
        assertThrows(IllegalArgumentException.class, () -> new LogisticsRequest(UUID.randomUUID(), a, b,
                WHEAT, 10, 0, 0, 0, "console", 100L, 100L, LogisticsStatus.PENDING, 1001, 0L, null, ""));
        assertThrows(IllegalArgumentException.class, () -> new LogisticsRequest(UUID.randomUUID(), a, b,
                WHEAT, 10, 0, 0, 0, "console", 100L, 100L, LogisticsStatus.PENDING, 0, 100L, null, ""));
    }

    @Test
    void cancellationIsTerminal() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        LogisticsRequest request = pending(a, b, 4);
        LogisticsRequest cancelled = request.withStatus(LogisticsStatus.CANCELLED, 110L, "user");
        assertEquals(LogisticsStatus.CANCELLED, cancelled.status());
        assertTrue(cancelled.isTerminal());
        assertThrows(IllegalStateException.class,
                () -> cancelled.withStatus(LogisticsStatus.ROUTE_AVAILABLE, 111L, "revive"));
    }

    @Test
    void expiryRequiresAConfiguredTickAndNonTerminalState() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        LogisticsRequest expiring = new LogisticsRequest(UUID.randomUUID(), a, b, WHEAT, 4, 0, 0, 0,
                "console", 100L, 100L, LogisticsStatus.PENDING, 0, 150L, null, "");
        assertFalse(expiring.isExpired(149L));
        assertTrue(expiring.isExpired(150L));
        LogisticsRequest cancelled = expiring.withStatus(LogisticsStatus.CANCELLED, 120L, "user");
        assertFalse(cancelled.isExpired(500L));
    }

    @Test
    void requestRoundTripsThroughTagWithRoute() throws Exception {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID edge = UUID.randomUUID();
        LogisticsRequest original = pending(a, b, 12)
                .planned(snapshot(a, b, edge), 120L, "planned")
                .withStatus(LogisticsStatus.IN_TRANSIT, 130L, "transit")
                .withProgress(6, 4, 140L, "progress");
        LogisticsRequest restored = LogisticsRequest.fromTag(original.toTag());
        assertEquals(original, restored);
        assertNotNull(restored.route());
    }

    @Test
    void malformedTagIsRejected() {
        LogisticsRequest original = pending(UUID.randomUUID(), UUID.randomUUID(), 2);
        CompoundTag tag = original.toTag();
        tag.putString("status", "NOT_A_STATUS");
        assertThrows(SettlementDataException.class, () -> LogisticsRequest.fromTag(tag));

        CompoundTag badResource = original.toTag();
        badResource.putString("resource", "broken");
        assertThrows(SettlementDataException.class, () -> LogisticsRequest.fromTag(badResource));
    }

    @Test
    void servicePlanningDoesNotMutateStockOrConfirmDelivery() throws Exception {
        NewFrontiersWorldData data = dataWithSettlementAndWaypoints();
        UUID settlementId = data.settlements().getFirst().id();
        SettlementEconomy economy = data.economy(settlementId).orElseThrow();
        economy.ledger().add(WHEAT, 10);
        data.updateEconomy(economy);

        WaypointService waypoints = WaypointService.forData(data);
        NetworkService network = NetworkService.forData(data);
        LogisticsService logistics = LogisticsService.forData(data).withClock(() -> 100L);
        Waypoint a = waypoints.create("A", Level.OVERWORLD, new BlockPos(0, 64, 0), settlementId,
                WaypointCategory.STORAGE, 0L);
        Waypoint b = waypoints.create("B", Level.OVERWORLD, new BlockPos(10, 64, 0), settlementId,
                WaypointCategory.PRODUCTION, 0L);
        network.connect(a.id(), b.id(), TransportModes.ROAD, 1.0, 0, 0L, true, "", 0L);

        LogisticsRequest request = logistics.create(a.id(), b.id(), WHEAT, 6,
                "settlement:" + settlementId);
        LogisticsService.PlanResult result = logistics.plan(request.id());

        assertTrue(result.planned());
        LogisticsRequest planned = logistics.get(request.id()).orElseThrow();
        assertEquals(LogisticsStatus.ROUTE_AVAILABLE, planned.status());
        assertEquals(0, planned.deliveredQuantity());
        assertFalse(planned.isTerminal());
        assertEquals(10, data.economy(settlementId).orElseThrow().ledger().balance(WHEAT));
        assertEquals(0, data.economy(settlementId).orElseThrow().ledger().reserved(WHEAT));
    }

    @Test
    void serviceLeavesRequestPendingWhenDestinationIsUnreachable() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        WaypointService waypoints = WaypointService.forData(data);
        LogisticsService logistics = LogisticsService.forData(data).withClock(() -> 10L);
        Waypoint a = waypoints.create("A", Level.OVERWORLD, new BlockPos(0, 64, 0), null,
                WaypointCategory.GENERIC, 0L);
        Waypoint b = waypoints.create("B", Level.OVERWORLD, new BlockPos(10, 64, 0), null,
                WaypointCategory.GENERIC, 0L);

        LogisticsRequest request = logistics.create(a.id(), b.id(), WHEAT, 3, "console");
        LogisticsService.PlanResult result = logistics.plan(request.id());

        assertFalse(result.planned());
        assertEquals(RoutePlan.Status.UNREACHABLE, result.route().status());
        assertEquals(LogisticsStatus.PENDING, logistics.get(request.id()).orElseThrow().status());
    }

    @Test
    void repeatedPlanningDoesNotCreateDuplicateRecords() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        WaypointService waypoints = WaypointService.forData(data);
        NetworkService network = NetworkService.forData(data);
        LogisticsService logistics = LogisticsService.forData(data).withClock(() -> 10L);
        Waypoint a = waypoints.create("A", Level.OVERWORLD, new BlockPos(0, 64, 0), null,
                WaypointCategory.GENERIC, 0L);
        Waypoint b = waypoints.create("B", Level.OVERWORLD, new BlockPos(10, 64, 0), null,
                WaypointCategory.GENERIC, 0L);
        network.connect(a.id(), b.id(), TransportModes.ROAD, 1.0, 0, 0L, true, "", 0L);

        LogisticsRequest request = logistics.create(a.id(), b.id(), WHEAT, 3, "console");
        logistics.plan(request.id());
        RouteSnapshot first = logistics.get(request.id()).orElseThrow().route();
        LogisticsService.PlanResult second = logistics.plan(request.id());

        assertTrue(second.planned());
        assertEquals("route unchanged", second.message());
        assertEquals(1, logistics.count());
        assertEquals(first, logistics.get(request.id()).orElseThrow().route());
    }

    @Test
    void expiryPassFailsOnlyDueNonTerminalRequests() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        WaypointService waypoints = WaypointService.forData(data);
        AtomicLong now = new AtomicLong(10L);
        LogisticsService logistics = LogisticsService.forData(data).withClock(now::get);
        Waypoint a = waypoints.create("A", Level.OVERWORLD, new BlockPos(0, 64, 0), null,
                WaypointCategory.GENERIC, 0L);
        Waypoint b = waypoints.create("B", Level.OVERWORLD, new BlockPos(10, 64, 0), null,
                WaypointCategory.GENERIC, 0L);

        LogisticsRequest expiring = logistics.create(a.id(), b.id(), WHEAT, 3, "console", 0, 50L);
        LogisticsRequest cancelled = logistics.create(a.id(), b.id(), WHEAT, 2, "console");
        logistics.cancel(cancelled.id(), "test");

        now.set(100L);
        assertEquals(1, logistics.expireDue(now.get(), 32));
        assertEquals(LogisticsStatus.FAILED, logistics.get(expiring.id()).orElseThrow().status());
        assertEquals(LogisticsStatus.CANCELLED, logistics.get(cancelled.id()).orElseThrow().status());
    }

    @Test
    void statusAndRequesterQueriesAreDeterministic() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        WaypointService waypoints = WaypointService.forData(data);
        LogisticsService logistics = LogisticsService.forData(data).withClock(() -> 10L);
        Waypoint a = waypoints.create("A", Level.OVERWORLD, new BlockPos(0, 64, 0), null,
                WaypointCategory.GENERIC, 0L);
        Waypoint b = waypoints.create("B", Level.OVERWORLD, new BlockPos(10, 64, 0), null,
                WaypointCategory.GENERIC, 0L);
        logistics.create(a.id(), b.id(), WHEAT, 1, "settlement:one");
        logistics.create(a.id(), b.id(), WHEAT, 1, "settlement:one");
        logistics.create(a.id(), b.id(), WHEAT, 1, "settlement:two");

        assertEquals(3, logistics.byStatus(LogisticsStatus.PENDING).size());
        assertEquals(2, logistics.byRequester("settlement:one").size());
        assertEquals(1, logistics.byRequester("settlement:two").size());
        assertTrue(logistics.byStatus(LogisticsStatus.DELIVERED).isEmpty());
    }

    @Test
    void sessionClockRollbackDoesNotInvalidatePersistedTimestamps() {
        LogisticsRequest request = pending(UUID.randomUUID(), UUID.randomUUID(), 10);
        LogisticsRequest planned = request.planned(snapshot(request.sourceWaypoint(),
                request.destinationWaypoint(), UUID.randomUUID()), 0L, "after restart");
        assertEquals(request.createdTick(), planned.updatedTick());
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.logistics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class RoutePlannerTest {
    private static Waypoint waypoint(NewFrontiersWorldData data, String name, int x, boolean enabled)
            throws Exception {
        Waypoint waypoint = new Waypoint(UUID.randomUUID(), name, Level.OVERWORLD, new BlockPos(x, 64, 0),
                null, WaypointCategory.GENERIC, enabled, 0L, 0L, "");
        data.addWaypoint(waypoint);
        return waypoint;
    }

    private static NetworkConnection edge(NewFrontiersWorldData data, Waypoint source, Waypoint destination,
            ResourceLocation mode, double cost, boolean bidirectional, boolean enabled, long travelTime,
            String restrictions) throws Exception {
        NetworkConnection connection = new NetworkConnection(UUID.randomUUID(), source.id(), destination.id(),
                mode, bidirectional, enabled, cost, 0, travelTime, restrictions, 0L);
        data.addConnection(connection);
        return connection;
    }

    private static RoutePlan plan(NewFrontiersWorldData data, Waypoint source, Waypoint destination) {
        return new RoutePlanner(data).plan(source.id(), destination.id(), RouteOptions.all());
    }

    @Test
    void directRouteIsFoundWithTravelTimeWhenEveryEdgeProvidesOne() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        Waypoint a = waypoint(data, "A", 0, true);
        Waypoint b = waypoint(data, "B", 100, true);
        NetworkConnection connection = edge(data, a, b, TransportModes.ROAD, 5.0, false, true, 7L, "");

        RoutePlan plan = plan(data, a, b);
        assertTrue(plan.isFound());
        assertEquals(RoutePlan.Status.FOUND, plan.status());
        assertEquals(5.0, plan.totalCost(), 1.0e-9);
        assertEquals(1, plan.hops());
        assertEquals(java.util.List.of(a.id(), b.id()), plan.waypoints());
        assertEquals(java.util.List.of(connection.id()), plan.connections());
        assertEquals(7L, plan.estimatedTravelTime().orElseThrow());
        assertEquals(Set.of(TransportModes.ROAD), plan.modes());
    }

    @Test
    void travelTimeIsUnknownWhenAnyEdgeLacksAnEstimate() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        Waypoint a = waypoint(data, "A", 0, true);
        Waypoint b = waypoint(data, "B", 100, true);
        Waypoint c = waypoint(data, "C", 200, true);
        edge(data, a, b, TransportModes.ROAD, 1.0, false, true, 5L, "");
        edge(data, b, c, TransportModes.ROAD, 1.0, false, true, 0L, "");

        RoutePlan plan = plan(data, a, c);
        assertTrue(plan.isFound());
        assertFalse(plan.travelTimeComplete());
        assertTrue(plan.estimatedTravelTime().isEmpty());
    }

    @Test
    void multiHopRouteReconstructsWaypointsAndConnectionsInOrder() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        Waypoint a = waypoint(data, "A", 0, true);
        Waypoint b = waypoint(data, "B", 100, true);
        Waypoint c = waypoint(data, "C", 200, true);
        NetworkConnection first = edge(data, a, b, TransportModes.ROAD, 2.0, false, true, 3L, "");
        NetworkConnection second = edge(data, b, c, TransportModes.ROAD, 3.0, false, true, 4L, "");

        RoutePlan plan = plan(data, a, c);
        assertEquals(java.util.List.of(a.id(), b.id(), c.id()), plan.waypoints());
        assertEquals(java.util.List.of(first.id(), second.id()), plan.connections());
        assertEquals(5.0, plan.totalCost(), 1.0e-9);
        assertEquals(7L, plan.estimatedTravelTime().orElseThrow());
    }

    @Test
    void shortestRouteWinsOverLongerAlternative() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        Waypoint a = waypoint(data, "A", 0, true);
        Waypoint b = waypoint(data, "B", 100, true);
        Waypoint c = waypoint(data, "C", 50, true);
        edge(data, a, b, TransportModes.ROAD, 5.0, false, true, 1L, "");
        edge(data, a, c, TransportModes.ROAD, 1.0, false, true, 1L, "");
        edge(data, c, b, TransportModes.ROAD, 1.0, false, true, 1L, "");

        RoutePlan plan = plan(data, a, b);
        assertEquals(2.0, plan.totalCost(), 1.0e-9);
        assertEquals(java.util.List.of(a.id(), c.id(), b.id()), plan.waypoints());
    }

    @Test
    void equalCostRoutesAreDeterministicAndInsertionOrderIndependent() throws Exception {
        Waypoint a = new Waypoint(UUID.randomUUID(), "A", Level.OVERWORLD, new BlockPos(0, 64, 0),
                null, WaypointCategory.GENERIC, true, 0L, 0L, "");
        Waypoint b = new Waypoint(UUID.randomUUID(), "B", Level.OVERWORLD, new BlockPos(100, 64, 0),
                null, WaypointCategory.GENERIC, true, 0L, 0L, "");
        Waypoint c = new Waypoint(UUID.randomUUID(), "C", Level.OVERWORLD, new BlockPos(50, 64, 0),
                null, WaypointCategory.GENERIC, true, 0L, 0L, "");
        Waypoint d = new Waypoint(UUID.randomUUID(), "D", Level.OVERWORLD, new BlockPos(200, 64, 0),
                null, WaypointCategory.GENERIC, true, 0L, 0L, "");

        NetworkConnection ab = new NetworkConnection(UUID.randomUUID(), a.id(), b.id(),
                TransportModes.ROAD, false, true, 1.0, 0, 0L, "", 0L);
        NetworkConnection bd = new NetworkConnection(UUID.randomUUID(), b.id(), d.id(),
                TransportModes.ROAD, false, true, 1.0, 0, 0L, "", 0L);
        NetworkConnection ac = new NetworkConnection(UUID.randomUUID(), a.id(), c.id(),
                TransportModes.ROAD, false, true, 1.0, 0, 0L, "", 0L);
        NetworkConnection cd = new NetworkConnection(UUID.randomUUID(), c.id(), d.id(),
                TransportModes.ROAD, false, true, 1.0, 0, 0L, "", 0L);

        NewFrontiersWorldData forward = NewFrontiersWorldData.empty();
        forward.addWaypoint(a);
        forward.addWaypoint(b);
        forward.addWaypoint(c);
        forward.addWaypoint(d);
        forward.addConnection(ab);
        forward.addConnection(bd);
        forward.addConnection(ac);
        forward.addConnection(cd);

        // Same records and UUIDs, reverse insertion order.
        NewFrontiersWorldData reverse = NewFrontiersWorldData.empty();
        reverse.addWaypoint(d);
        reverse.addWaypoint(c);
        reverse.addWaypoint(b);
        reverse.addWaypoint(a);
        reverse.addConnection(cd);
        reverse.addConnection(ac);
        reverse.addConnection(bd);
        reverse.addConnection(ab);

        RoutePlan first = new RoutePlanner(forward).plan(a.id(), d.id(), RouteOptions.all());
        RoutePlan repeated = new RoutePlanner(forward).plan(a.id(), d.id(), RouteOptions.all());
        RoutePlan reversed = new RoutePlanner(reverse).plan(a.id(), d.id(), RouteOptions.all());

        assertEquals(first.waypoints(), repeated.waypoints());
        assertEquals(first.connections(), repeated.connections());
        assertEquals(first.waypoints(), reversed.waypoints());
        assertEquals(first.connections(), reversed.connections());
        assertEquals(2.0, first.totalCost(), 1.0e-9);
        assertEquals(2, first.hops());
    }

    @Test
    void unreachableDestinationReturnsExplicitStatus() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        Waypoint a = waypoint(data, "A", 0, true);
        Waypoint b = waypoint(data, "B", 100, true);

        RoutePlan plan = plan(data, a, b);
        assertEquals(RoutePlan.Status.UNREACHABLE, plan.status());
        assertFalse(plan.isFound());
        assertTrue(plan.waypoints().isEmpty());
        assertTrue(plan.connections().isEmpty());
    }

    @Test
    void disabledWaypointsAndEdgesAreExcludedUnlessRequested() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        Waypoint a = waypoint(data, "A", 0, true);
        Waypoint b = waypoint(data, "B", 100, false);
        edge(data, a, b, TransportModes.ROAD, 1.0, false, true, 1L, "");

        assertEquals(RoutePlan.Status.DISABLED_ENDPOINT, plan(data, a, b).status());
        RoutePlan includeDisabled = new RoutePlanner(data).plan(a.id(), b.id(),
                new RouteOptions(Set.of(), true, false, 1024));
        assertTrue(includeDisabled.isFound());

        Waypoint c = waypoint(data, "C", 200, true);
        edge(data, b, c, TransportModes.ROAD, 1.0, false, false, 1L, "");
        RoutePlan disabledEdge = new RoutePlanner(data).plan(b.id(), c.id(),
                new RouteOptions(Set.of(), true, false, 1024));
        assertEquals(RoutePlan.Status.UNREACHABLE, disabledEdge.status());
        RoutePlan includeEdge = new RoutePlanner(data).plan(b.id(), c.id(),
                new RouteOptions(Set.of(), true, true, 1024));
        assertTrue(includeEdge.isFound());
    }

    @Test
    void disabledEdgeMakesDestinationUnreachable() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        Waypoint a = waypoint(data, "A", 0, true);
        Waypoint b = waypoint(data, "B", 100, true);
        edge(data, a, b, TransportModes.ROAD, 1.0, false, false, 1L, "");

        assertEquals(RoutePlan.Status.UNREACHABLE, plan(data, a, b).status());
        RoutePlan includeDisabled = new RoutePlanner(data).plan(a.id(), b.id(),
                new RouteOptions(Set.of(), false, true, 1024));
        assertTrue(includeDisabled.isFound());
    }

    @Test
    void transportModeFilterConstrainsTheRoute() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        Waypoint a = waypoint(data, "A", 0, true);
        Waypoint b = waypoint(data, "B", 100, true);
        Waypoint c = waypoint(data, "C", 50, true);
        Waypoint d = waypoint(data, "D", 200, true);
        edge(data, a, b, TransportModes.ROAD, 1.0, false, true, 1L, "");
        edge(data, b, d, TransportModes.ROAD, 1.0, false, true, 1L, "");
        edge(data, a, c, TransportModes.RAIL, 1.0, false, true, 1L, "");
        edge(data, c, d, TransportModes.RAIL, 1.0, false, true, 1L, "");

        RoutePlan road = new RoutePlanner(data).plan(a.id(), d.id(),
                RouteOptions.singleMode(TransportModes.ROAD));
        RoutePlan rail = new RoutePlanner(data).plan(a.id(), d.id(),
                RouteOptions.singleMode(TransportModes.RAIL));
        assertEquals(java.util.List.of(a.id(), b.id(), d.id()), road.waypoints());
        assertEquals(java.util.List.of(a.id(), c.id(), d.id()), rail.waypoints());
        assertEquals(Set.of(TransportModes.ROAD), road.modes());
        assertEquals(Set.of(TransportModes.RAIL), rail.modes());
    }

    @Test
    void sameOriginAndDestinationReturnsAnEmptyFoundRoute() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        Waypoint a = waypoint(data, "A", 0, true);

        RoutePlan plan = plan(data, a, a);
        assertTrue(plan.isFound());
        assertEquals(java.util.List.of(a.id()), plan.waypoints());
        assertTrue(plan.connections().isEmpty());
        assertEquals(0.0, plan.totalCost(), 1.0e-9);
        assertEquals(0L, plan.estimatedTravelTime().orElseThrow());
    }

    @Test
    void unknownEndpointReturnsInvalidStatus() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        Waypoint a = waypoint(data, "A", 0, true);

        RoutePlan plan = new RoutePlanner(data).plan(a.id(), UUID.randomUUID(), RouteOptions.all());
        assertEquals(RoutePlan.Status.INVALID_ENDPOINT, plan.status());
    }

    @Test
    void cyclesTerminateAndHopLimitBoundsSearch() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        Waypoint a = waypoint(data, "A", 0, true);
        Waypoint b = waypoint(data, "B", 100, true);
        Waypoint c = waypoint(data, "C", 200, true);
        edge(data, a, b, TransportModes.ROAD, 1.0, false, true, 1L, "");
        edge(data, b, c, TransportModes.ROAD, 1.0, false, true, 1L, "");
        edge(data, c, a, TransportModes.ROAD, 1.0, false, true, 1L, "");

        RoutePlan cycle = plan(data, a, c);
        assertTrue(cycle.isFound());
        assertEquals(3, cycle.waypoints().size());

        RoutePlan limited = new RoutePlanner(data).plan(a.id(), c.id(),
                new RouteOptions(Set.of(), false, false, 1));
        assertEquals(RoutePlan.Status.UNREACHABLE, limited.status());
    }

    @Test
    void restrictionsAreReported() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        Waypoint a = waypoint(data, "A", 0, true);
        Waypoint b = waypoint(data, "B", 100, true);
        edge(data, a, b, TransportModes.ROAD, 1.0, false, true, 1L, "no-hazmat");

        RoutePlan plan = plan(data, a, b);
        assertEquals(Set.of("no-hazmat"), plan.restrictions());
    }

    @Test
    void largeGraphRemainsBoundedAndDeterministic() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        int count = 1500;
        Waypoint[] nodes = new Waypoint[count];
        for (int i = 0; i < count; i++) {
            nodes[i] = waypoint(data, "n" + i, i * 10, true);
        }
        Set<UUID> edgeIds = new HashSet<>();
        for (int i = 0; i < count - 1; i++) {
            edgeIds.add(edge(data, nodes[i], nodes[i + 1], TransportModes.ROAD, 1.0, false, true, 1L, "")
                    .id());
        }

        long start = System.nanoTime();
        RoutePlan plan = new RoutePlanner(data).plan(nodes[0].id(), nodes[count - 1].id(),
                new RouteOptions(Set.of(), false, false, count + 10));
        long elapsedMs = (System.nanoTime() - start) / 1_000_000L;

        assertTrue(plan.isFound());
        assertEquals(count, plan.waypoints().size());
        assertEquals(count - 1, plan.connections().size());
        assertEquals(count - 1, plan.totalCost(), 1.0e-9);
        assertEquals(count - 1, plan.estimatedTravelTime().orElseThrow());
        assertTrue(edgeIds.containsAll(plan.connections()));
        System.out.println("route synthetic: " + count + " nodes, " + (count - 1)
                + " edges, " + elapsedMs + " ms");
    }
}

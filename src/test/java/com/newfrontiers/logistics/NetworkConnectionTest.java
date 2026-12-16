// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.logistics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class NetworkConnectionTest {
    private static final ItemResource WHEAT = ItemResource.of(ResourceLocation.parse("minecraft:wheat"));

    private static NewFrontiersWorldData emptyData() {
        return NewFrontiersWorldData.empty();
    }

    private static Waypoint waypoint(NewFrontiersWorldData data, String name,
            net.minecraft.resources.ResourceKey<Level> dimension, int x) throws Exception {
        Waypoint waypoint = new Waypoint(UUID.randomUUID(), name, dimension, new BlockPos(x, 64, 0), null,
                WaypointCategory.GENERIC, true, 0L, 0L, "");
        data.addWaypoint(waypoint);
        return waypoint;
    }

    private static NetworkConnection connection(UUID source, UUID destination, boolean bidirectional,
            boolean enabled, double cost) {
        return new NetworkConnection(UUID.randomUUID(), source, destination, TransportModes.ROAD,
                bidirectional, enabled, cost, 0, 0L, "", 0L);
    }

    @Test
    void directedConnectionTraversesOnlySourceToDestination() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        NetworkConnection directed = connection(a, b, false, true, 1.0);
        assertTrue(directed.connects(a, b));
        assertFalse(directed.connects(b, a));
    }

    @Test
    void bidirectionalConnectionTraversesBothWays() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        NetworkConnection bidirectional = connection(a, b, true, true, 1.0);
        assertTrue(bidirectional.connects(a, b));
        assertTrue(bidirectional.connects(b, a));
    }

    @Test
    void invalidConnectionValuesAreRejected() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class,
                () -> new NetworkConnection(UUID.randomUUID(), a, a, TransportModes.ROAD, false, true,
                        1.0, 0, 0L, "", 0L));
        assertThrows(IllegalArgumentException.class, () -> connection(a, b, false, true, 0.0));
        assertThrows(IllegalArgumentException.class, () -> connection(a, b, false, true, -1.0));
        assertThrows(IllegalArgumentException.class, () -> connection(a, b, false, true, Double.NaN));
        assertThrows(IllegalArgumentException.class,
                () -> connection(a, b, false, true, Double.POSITIVE_INFINITY));
        assertThrows(IllegalArgumentException.class,
                () -> new NetworkConnection(UUID.randomUUID(), a, b, TransportModes.ROAD, false, true,
                        1.0, -1, 0L, "", 0L));
        assertThrows(IllegalArgumentException.class,
                () -> new NetworkConnection(UUID.randomUUID(), a, b, TransportModes.ROAD, false, true,
                        1.0, 0, -1L, "", 0L));
        assertThrows(NullPointerException.class,
                () -> new NetworkConnection(UUID.randomUUID(), a, b, null, false, true, 1.0, 0, 0L, "", 0L));
    }

    @Test
    void serviceRejectsUnknownEndpointsAndCrossDimensionConnections() throws Exception {
        NewFrontiersWorldData data = emptyData();
        NetworkService service = NetworkService.forData(data);
        Waypoint overworld = waypoint(data, "Overworld", Level.OVERWORLD, 0);
        Waypoint nether = waypoint(data, "Nether", Level.NETHER, 0);

        assertThrows(SettlementDataException.class, () -> service.connect(UUID.randomUUID(), overworld.id(),
                TransportModes.ROAD, 1.0, 0, 0L, true, "", 0L));
        assertThrows(SettlementDataException.class, () -> service.connect(overworld.id(), UUID.randomUUID(),
                TransportModes.ROAD, 1.0, 0, 0L, true, "", 0L));
        assertThrows(SettlementDataException.class, () -> service.connect(overworld.id(), nether.id(),
                TransportModes.ROAD, 1.0, 0, 0L, true, "", 0L));
        assertEquals(0, service.count());
    }

    @Test
    void duplicateConnectionsAreRejectedButOppositeDirectedEdgesAreAllowed() throws Exception {
        NewFrontiersWorldData data = emptyData();
        NetworkService service = NetworkService.forData(data);
        Waypoint a = waypoint(data, "A", Level.OVERWORLD, 0);
        Waypoint b = waypoint(data, "B", Level.OVERWORLD, 10);

        service.connect(a.id(), b.id(), TransportModes.ROAD, 1.0, 0, 0L, false, "", 0L);
        assertThrows(SettlementDataException.class, () -> service.connect(a.id(), b.id(),
                TransportModes.ROAD, 2.0, 0, 0L, false, "", 0L));
        service.connect(b.id(), a.id(), TransportModes.ROAD, 1.0, 0, 0L, false, "", 0L);

        service.connect(a.id(), b.id(), TransportModes.RAIL, 1.0, 0, 0L, true, "", 0L);
        assertThrows(SettlementDataException.class, () -> service.connect(b.id(), a.id(),
                TransportModes.RAIL, 5.0, 0, 0L, true, "", 0L));
        assertEquals(3, service.count());
    }

    @Test
    void connectionRoundTripsThroughTag() throws Exception {
        UUID source = UUID.randomUUID();
        UUID destination = UUID.randomUUID();
        NetworkConnection original = new NetworkConnection(UUID.randomUUID(), source, destination,
                TransportModes.RAIL, true, false, 2.5, 64, 120L, "no-hazmat", 7L);
        NetworkConnection restored = NetworkConnection.fromTag(original.toTag());
        assertEquals(original, restored);
    }

    @Test
    void disconnectIsRejectedWhileAnActiveRouteUsesTheConnection() throws Exception {
        NewFrontiersWorldData data = emptyData();
        WaypointService waypoints = WaypointService.forData(data);
        NetworkService network = NetworkService.forData(data);
        LogisticsService logistics = LogisticsService.forData(data).withClock(() -> 5L);

        Waypoint a = waypoints.create("A", Level.OVERWORLD, new BlockPos(0, 64, 0), null,
                WaypointCategory.GENERIC, 0L);
        Waypoint b = waypoints.create("B", Level.OVERWORLD, new BlockPos(10, 64, 0), null,
                WaypointCategory.GENERIC, 0L);
        NetworkConnection connection = network.connect(a.id(), b.id(), TransportModes.ROAD, 1.0, 0, 0L,
                true, "", 0L);
        LogisticsRequest request = logistics.create(a.id(), b.id(), WHEAT, 2, "console");
        assertTrue(logistics.plan(request.id()).planned());

        assertThrows(SettlementDataException.class, () -> network.disconnect(connection.id()));
        logistics.cancel(request.id(), "test");
        network.disconnect(connection.id());
        assertEquals(0, network.count());
    }

    @Test
    void filterByModeAndEnabledState() throws Exception {
        NewFrontiersWorldData data = emptyData();
        NetworkService service = NetworkService.forData(data);
        Waypoint a = waypoint(data, "A", Level.OVERWORLD, 0);
        Waypoint b = waypoint(data, "B", Level.OVERWORLD, 10);
        NetworkConnection road = service.connect(a.id(), b.id(), TransportModes.ROAD, 1.0, 0, 0L,
                true, "", 0L);
        service.connect(a.id(), b.id(), TransportModes.RAIL, 2.0, 0, 0L, true, "", 0L);
        service.setEnabled(road.id(), false);

        assertEquals(1, service.filter("newfrontiers:road", null).size());
        assertEquals(1, service.filter(null, false).size());
        assertEquals(2, service.filter(null, null).size());
    }
}

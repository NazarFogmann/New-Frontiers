// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.logistics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import java.util.UUID;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

/**
 * Bounded synthetic checks for the Phase 6 core. These are functional scale observations, not a
 * large-scale profiling or soak-test claim.
 */
class LogisticsPerformanceTest {
    private static final ItemResource WHEAT = ItemResource.of(ResourceLocation.parse("minecraft:wheat"));

    @Test
    void largeGraphRoutePlanningAndBoundedExpiryStayBounded() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        int nodeCount = 2000;
        Waypoint[] nodes = new Waypoint[nodeCount];
        for (int i = 0; i < nodeCount; i++) {
            nodes[i] = new Waypoint(UUID.randomUUID(), "n" + i, Level.OVERWORLD,
                    new BlockPos(i * 10, 64, 0), null, WaypointCategory.GENERIC, true, 0L, 0L, "");
            data.addWaypoint(nodes[i]);
        }
        for (int i = 0; i < nodeCount - 1; i++) {
            data.addConnection(new NetworkConnection(UUID.randomUUID(), nodes[i].id(), nodes[i + 1].id(),
                    TransportModes.ROAD, false, true, 1.0, 0, 1L, "", 0L));
        }

        long start = System.nanoTime();
        RoutePlan route = new RoutePlanner(data).plan(nodes[0].id(), nodes[nodeCount - 1].id(),
                new RouteOptions(Set.of(), false, false, nodeCount + 10));
        long routeMs = (System.nanoTime() - start) / 1_000_000L;
        assertTrue(route.isFound());
        assertEquals(nodeCount, route.waypoints().size());
        assertEquals(nodeCount - 1, route.totalCost(), 1.0e-9);

        AtomicLong now = new AtomicLong(0L);
        LogisticsService logistics = LogisticsService.forData(data).withClock(now::get);

        for (int i = 0; i < 100; i++) {
            logistics.create(nodes[0].id(), nodes[nodeCount - 1].id(), WHEAT, 1, "perf");
        }
        long planStart = System.nanoTime();
        int planned = 0;
        RouteOptions options = new RouteOptions(Set.of(), false, false, nodeCount + 10);
        for (LogisticsRequest request : logistics.byStatus(LogisticsStatus.PENDING)) {
            if (logistics.plan(request.id(), options).planned()) {
                planned++;
            }
        }
        long planMs = (System.nanoTime() - planStart) / 1_000_000L;
        assertEquals(100, planned);
        assertEquals(100, logistics.byStatus(LogisticsStatus.ROUTE_AVAILABLE).size());

        int requestCount = 500;
        for (int i = 0; i < requestCount; i++) {
            logistics.create(nodes[0].id(), nodes[1].id(), WHEAT, 1, "console", 0, 5L);
        }
        now.set(10L);
        int firstPass = logistics.expireDue(now.get(), 32);
        assertEquals(32, firstPass);
        int total = firstPass;
        for (int pass = 0; pass < 15; pass++) {
            total += logistics.expireDue(now.get(), 32);
        }
        assertEquals(requestCount, total);
        assertEquals(requestCount, logistics.byStatus(LogisticsStatus.FAILED).size());

        System.out.println("logistics synthetic: " + nodeCount + " waypoints, " + (nodeCount - 1)
                + " connections, route=" + routeMs + " ms, 100 plans=" + planMs + " ms, "
                + requestCount + " expiry-bounded requests");
    }
}

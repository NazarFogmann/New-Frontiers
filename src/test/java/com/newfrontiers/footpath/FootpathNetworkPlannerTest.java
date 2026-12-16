// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.footpath;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class FootpathNetworkPlannerTest {
    private static FootpathNetworkPlanner.Node node(String id, int x, int z, String dim) {
        UUID uuid = UUID.nameUUIDFromBytes(id.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return new FootpathNetworkPlanner.Node(uuid, id, dim,
                new FootpathRoute.Point(x, 64, z), new FootpathRoute.Point(x, 64, z));
    }

    @Test
    void compactMstIsDeterministicConnectedAndAvoidsDuplicates() {
        var a = node("A", 0, 0, "minecraft:overworld");
        var b = node("B", 10, 0, "minecraft:overworld");
        var c = node("C", 10, 10, "minecraft:overworld");
        var d = node("D", 30, 0, "minecraft:overworld");
        List<FootpathNetworkPlanner.Edge> first = FootpathNetworkPlanner.planMst(List.of(d, b, a, c));
        List<FootpathNetworkPlanner.Edge> second = FootpathNetworkPlanner.planMst(List.of(a, c, d, b));
        assertEquals(3, first.size(), "n nodes must produce n-1 compact routes, not all pairs");
        assertEquals(first, second, "same settlements must produce identical topology deterministically");
        long uniquePairs = first.stream().map(e -> e.routeId()).distinct().count();
        assertEquals(first.size(), uniquePairs);
        assertTrue(first.stream().anyMatch(e -> e.routeId().equals(FootpathRoute.stableId(a.settlementId(), b.settlementId(),
                "minecraft:overworld"))));
        // MST never takes the long A-D edge while A-B/B-C/C-D is cheaper.
        assertTrue(first.stream().noneMatch(e -> e.routeId().equals(FootpathRoute.stableId(a.settlementId(),
                d.settlementId(), "minecraft:overworld"))));
    }

    @Test
    void stableRouteIdIsOrderIndependentAndDimensionScoped() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID id1 = FootpathRoute.stableId(a, b, "minecraft:overworld");
        UUID id2 = FootpathRoute.stableId(b, a, "minecraft:overworld");
        UUID nether = FootpathRoute.stableId(a, b, "minecraft:the_nether");
        assertEquals(id1, id2);
        assertNotEquals(id1, nether);
    }

    @Test
    void groupsDifferentDimensionsSeparately() {
        var a = node("A", 0, 0, "minecraft:overworld");
        var b = node("B", 20, 0, "minecraft:overworld");
        var c = node("C", 0, 0, "minecraft:the_nether");
        var d = node("D", 20, 0, "minecraft:the_nether");
        var edges = FootpathNetworkPlanner.planMst(List.of(a, b, c, d));
        assertEquals(2, edges.size());
        assertEquals(1, edges.stream().filter(e -> e.dimension().equals("minecraft:overworld")).count());
        assertEquals(1, edges.stream().filter(e -> e.dimension().equals("minecraft:the_nether")).count());
    }
}

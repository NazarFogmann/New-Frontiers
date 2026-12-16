// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.footpath;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Deterministic compact inter-settlement footpath topology: one minimum spanning tree per
 * dimension (no duplicate pairwise routes, no all-pairs automatic expansion).
 */
public final class FootpathNetworkPlanner {
    public record Node(UUID settlementId, String name, String dimension, FootpathRoute.Point center,
                       FootpathRoute.Point connection) {
        public Node {
            if (settlementId == null || center == null || connection == null) {
                throw new IllegalArgumentException("footpath node identity/points required");
            }
            name = name == null ? "" : name;
            dimension = dimension == null || dimension.isBlank() ? "minecraft:overworld" : dimension;
        }
    }

    public record Edge(UUID routeId, Node a, Node b, String dimension, double distanceBlocks) {
    }

    private FootpathNetworkPlanner() {
    }

    public static List<Edge> planMst(List<Node> nodes) {
        if (nodes == null || nodes.size() < 2) return List.of();
        Map<String, List<Node>> byDimension = new LinkedHashMap<>();
        List<Node> sorted = new ArrayList<>(nodes);
        sorted.sort(Comparator.comparing((Node n) -> n.dimension())
                .thenComparing(n -> n.settlementId().toString()));
        for (Node node : sorted) byDimension.computeIfAbsent(node.dimension(), k -> new ArrayList<>()).add(node);
        List<Edge> edges = new ArrayList<>();
        for (List<Node> group : byDimension.values()) {
            if (group.size() < 2) continue;
            List<Node> remaining = new ArrayList<>(group);
            Node start = remaining.remove(0);
            List<Node> selected = new ArrayList<>();
            selected.add(start);
            while (!remaining.isEmpty()) {
                Edge best = null;
                for (Node a : selected) {
                    for (Node b : remaining) {
                        Edge candidate = edge(a, b);
                        if (best == null || compareEdges(candidate, best) < 0) best = candidate;
                    }
                }
                if (best == null) break;
                edges.add(best);
                Node added = selected.contains(best.a()) ? best.b() : best.a();
                remaining.remove(added);
                selected.add(added);
            }
        }
        edges.sort(Comparator.comparing((Edge e) -> e.dimension())
                .thenComparing(e -> e.a().settlementId().toString())
                .thenComparing(e -> e.b().settlementId().toString()));
        return edges;
    }

    private static Edge edge(Node a, Node b) {
        Node first = a.settlementId().toString().compareTo(b.settlementId().toString()) <= 0 ? a : b;
        Node second = first == a ? b : a;
        long dx = (long) first.connection().x() - second.connection().x();
        long dz = (long) first.connection().z() - second.connection().z();
        double distance = Math.sqrt((double) dx * dx + (double) dz * dz);
        UUID id = FootpathRoute.stableId(first.settlementId(), second.settlementId(), first.dimension());
        return new Edge(id, first, second, first.dimension(), distance);
    }

    private static int compareEdges(Edge left, Edge right) {
        int byDistance = Double.compare(left.distanceBlocks(), right.distanceBlocks());
        if (byDistance != 0) return byDistance;
        int byA = left.a().settlementId().toString().compareTo(right.a().settlementId().toString());
        if (byA != 0) return byA;
        return left.b().settlementId().toString().compareTo(right.b().settlementId().toString());
    }
}

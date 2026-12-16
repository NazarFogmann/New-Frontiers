// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.logistics;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.UUID;
import net.minecraft.resources.ResourceLocation;

/**
 * Deterministic logical route planner.
 *
 * <p>Uses Dijkstra's algorithm over persisted waypoint and connection records. It reads bounded
 * in-memory data only: it never loads a chunk, creates or moves an entity, teleports items, touches
 * an inventory, reserves physical capacity or force-loads a chunk.</p>
 *
 * <p>Equal-cost paths are resolved deterministically by hop count, waypoint UUID order and
 * connection UUID order. The planner is stateless; repeated planning over unchanged data returns the
 * same result.</p>
 */
public final class RoutePlanner {
    private static final double EPSILON = 1.0e-9;

    private final NewFrontiersWorldData data;

    public RoutePlanner(NewFrontiersWorldData data) {
        this.data = java.util.Objects.requireNonNull(data, "data");
    }

    public RoutePlan plan(UUID sourceId, UUID destinationId, RouteOptions options) {
        RouteOptions effective = options == null ? RouteOptions.all() : options;
        if (sourceId == null || destinationId == null) {
            return RoutePlan.invalidEndpoint("both waypoint ids are required");
        }
        Waypoint source = data.waypoint(sourceId).orElse(null);
        if (source == null) {
            return RoutePlan.invalidEndpoint("unknown source waypoint " + sourceId);
        }
        Waypoint destination = data.waypoint(destinationId).orElse(null);
        if (destination == null) {
            return RoutePlan.invalidEndpoint("unknown destination waypoint " + destinationId);
        }
        if (!effective.includeDisabledWaypoints() && !source.enabled()) {
            return RoutePlan.disabledEndpoint("source waypoint is disabled");
        }
        if (!effective.includeDisabledWaypoints() && !destination.enabled()) {
            return RoutePlan.disabledEndpoint("destination waypoint is disabled");
        }
        if (sourceId.equals(destinationId)) {
            return RoutePlan.found(List.of(sourceId), List.of(), 0.0, 0L, true, Set.of(), Set.of(),
                    "origin and destination are the same waypoint");
        }

        Map<UUID, List<Arc>> adjacency = buildAdjacency(effective);
        Map<UUID, Double> best = new HashMap<>();
        Map<UUID, Previous> previous = new HashMap<>();
        PriorityQueue<QueueEntry> queue = new PriorityQueue<>(QueueEntry.ORDER);

        best.put(sourceId, 0.0);
        queue.add(new QueueEntry(sourceId, 0.0, 0, null));
        boolean reached = false;

        while (!queue.isEmpty()) {
            QueueEntry current = queue.poll();
            double known = best.getOrDefault(current.waypoint(), Double.POSITIVE_INFINITY);
            if (current.cost() > known + EPSILON) {
                continue;
            }
            if (current.waypoint().equals(destinationId)) {
                reached = true;
                break;
            }
            if (current.hops() >= effective.maxHops()) {
                continue;
            }
            for (Arc arc : adjacency.getOrDefault(current.waypoint(), List.of())) {
                double candidate = current.cost() + arc.edge().cost();
                Double existing = best.get(arc.to());
                if (existing == null || candidate < existing - EPSILON) {
                    best.put(arc.to(), candidate);
                    previous.put(arc.to(), new Previous(current.waypoint(), arc.edge()));
                    queue.add(new QueueEntry(arc.to(), candidate, current.hops() + 1, arc.edge().id()));
                }
            }
        }

        if (!reached) {
            return RoutePlan.unreachable("no route from " + sourceId + " to " + destinationId
                    + " with the selected options");
        }

        Deque<UUID> waypointOrder = new ArrayDeque<>();
        Deque<NetworkConnection> edgeOrder = new ArrayDeque<>();
        Set<UUID> visited = new LinkedHashSet<>();
        UUID cursor = destinationId;
        while (!cursor.equals(sourceId)) {
            if (!visited.add(cursor)) {
                return RoutePlan.unreachable("cycle detected while reconstructing the route");
            }
            Previous step = previous.get(cursor);
            if (step == null) {
                return RoutePlan.unreachable("broken predecessor chain in route reconstruction");
            }
            waypointOrder.addFirst(cursor);
            edgeOrder.addFirst(step.edge());
            cursor = step.from();
            if (edgeOrder.size() > effective.maxHops()) {
                return RoutePlan.unreachable("route exceeds the configured hop limit");
            }
        }
        waypointOrder.addFirst(sourceId);

        List<UUID> waypoints = List.copyOf(waypointOrder);
        List<UUID> connections = new ArrayList<>();
        Set<ResourceLocation> modes = new LinkedHashSet<>();
        Set<String> restrictions = new LinkedHashSet<>();
        long travelTime = 0L;
        boolean complete = true;
        for (NetworkConnection edge : edgeOrder) {
            connections.add(edge.id());
            modes.add(edge.mode());
            if (!edge.restrictions().isBlank()) {
                restrictions.add(edge.restrictions());
            }
            if (edge.travelTimeTicks() > 0) {
                travelTime += edge.travelTimeTicks();
            } else {
                complete = false;
            }
        }

        return RoutePlan.found(waypoints, connections, best.get(destinationId), travelTime, complete,
                modes, restrictions, connections.isEmpty() ? "origin and destination are identical"
                        : "shortest logical route");
    }

    private Map<UUID, List<Arc>> buildAdjacency(RouteOptions options) {
        Map<UUID, List<Arc>> adjacency = new HashMap<>();
        for (NetworkConnection connection : data.connections()) {
            if (!connection.enabled() && !options.includeDisabledConnections()) {
                continue;
            }
            if (!options.allowsMode(connection.mode())) {
                continue;
            }
            Waypoint source = data.waypoint(connection.source()).orElse(null);
            Waypoint destination = data.waypoint(connection.destination()).orElse(null);
            if (source == null || destination == null) {
                continue;
            }
            if (!options.includeDisabledWaypoints() && (!source.enabled() || !destination.enabled())) {
                continue;
            }
            adjacency.computeIfAbsent(connection.source(), key -> new ArrayList<>())
                    .add(new Arc(connection, connection.source(), connection.destination()));
            if (connection.bidirectional()) {
                adjacency.computeIfAbsent(connection.destination(), key -> new ArrayList<>())
                        .add(new Arc(connection, connection.destination(), connection.source()));
            }
        }
        for (List<Arc> arcs : adjacency.values()) {
            arcs.sort(Arc.ORDER);
        }
        return adjacency;
    }

    private record Arc(NetworkConnection edge, UUID from, UUID to) {
        private static final Comparator<Arc> ORDER = Comparator
                .comparingDouble((Arc arc) -> arc.edge().cost())
                .thenComparing(arc -> arc.to().toString())
                .thenComparing(arc -> arc.edge().id().toString());
    }

    private record Previous(UUID from, NetworkConnection edge) {
    }

    private record QueueEntry(UUID waypoint, double cost, int hops, UUID viaEdge) {
        private static final Comparator<QueueEntry> ORDER = Comparator
                .comparingDouble(QueueEntry::cost)
                .thenComparingInt(QueueEntry::hops)
                .thenComparing(entry -> entry.waypoint().toString())
                .thenComparing(entry -> entry.viaEdge() == null ? "" : entry.viaEdge().toString());
    }
}

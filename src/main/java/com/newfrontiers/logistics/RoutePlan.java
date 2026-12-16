// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.logistics;

import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import net.minecraft.resources.ResourceLocation;

/**
 * Result of a logical route search.
 *
 * <p>The plan contains waypoint and connection UUIDs in traversal order. It never contains chunk
 * coordinates that were loaded, entities or item stacks. Travel time is reported only when every
 * traversed connection supplied a positive estimate; otherwise {@link #estimatedTravelTime()} is
 * empty rather than fabricated.</p>
 */
public record RoutePlan(
        Status status,
        List<UUID> waypoints,
        List<UUID> connections,
        double totalCost,
        long travelTimeTicks,
        boolean travelTimeComplete,
        Set<ResourceLocation> modes,
        Set<String> restrictions,
        String detail) {

    public enum Status {
        FOUND,
        UNREACHABLE,
        INVALID_ENDPOINT,
        DISABLED_ENDPOINT
    }

    public RoutePlan {
        Objects.requireNonNull(status, "status");
        waypoints = waypoints == null ? List.of() : List.copyOf(waypoints);
        connections = connections == null ? List.of() : List.copyOf(connections);
        modes = canonicalModes(modes);
        restrictions = canonicalStrings(restrictions);
        detail = detail == null ? "" : detail;
        if (status == Status.FOUND && waypoints.isEmpty()) {
            throw new IllegalArgumentException("a found route requires at least one waypoint");
        }
        if (status != Status.FOUND && !waypoints.isEmpty()) {
            throw new IllegalArgumentException("a non-found route must not contain waypoints");
        }
        if (travelTimeTicks < 0) {
            throw new IllegalArgumentException("route travel time must not be negative");
        }
    }

    private static Set<ResourceLocation> canonicalModes(Set<ResourceLocation> values) {
        if (values == null || values.isEmpty()) {
            return Set.of();
        }
        return Collections.unmodifiableSet(new LinkedHashSet<>(values.stream()
                .sorted(Comparator.comparing(ResourceLocation::toString))
                .toList()));
    }

    private static Set<String> canonicalStrings(Set<String> values) {
        if (values == null || values.isEmpty()) {
            return Set.of();
        }
        return Collections.unmodifiableSet(new LinkedHashSet<>(values.stream()
                .filter(Objects::nonNull)
                .sorted()
                .toList()));
    }

    public static RoutePlan found(List<UUID> waypoints, List<UUID> connections, double totalCost,
            long travelTimeTicks, boolean travelTimeComplete, Set<ResourceLocation> modes,
            Set<String> restrictions, String detail) {
        return new RoutePlan(Status.FOUND, waypoints, connections, totalCost, travelTimeTicks,
                travelTimeComplete, modes, restrictions, detail);
    }

    public static RoutePlan unreachable(String detail) {
        return new RoutePlan(Status.UNREACHABLE, List.of(), List.of(), 0.0, 0L, false, Set.of(),
                Set.of(), detail);
    }

    public static RoutePlan invalidEndpoint(String detail) {
        return new RoutePlan(Status.INVALID_ENDPOINT, List.of(), List.of(), 0.0, 0L, false, Set.of(),
                Set.of(), detail);
    }

    public static RoutePlan disabledEndpoint(String detail) {
        return new RoutePlan(Status.DISABLED_ENDPOINT, List.of(), List.of(), 0.0, 0L, false, Set.of(),
                Set.of(), detail);
    }

    public boolean isFound() {
        return status == Status.FOUND;
    }

    public OptionalLong estimatedTravelTime() {
        if (!isFound() || !travelTimeComplete) {
            return OptionalLong.empty();
        }
        return OptionalLong.of(travelTimeTicks);
    }

    public int hops() {
        return connections.size();
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.logistics;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import net.minecraft.resources.ResourceLocation;

/**
 * Route search options.
 *
 * <p>An empty {@code allowedModes} set means "all modes". Disabled waypoints and connections are
 * excluded by default. {@code maxHops} bounds pathological chains; it is not a gameplay limit.</p>
 */
public record RouteOptions(
        Set<ResourceLocation> allowedModes,
        boolean includeDisabledWaypoints,
        boolean includeDisabledConnections,
        int maxHops) {

    public static final int DEFAULT_MAX_HOPS = 1024;
    public static final int MAX_HOPS_LIMIT = 100_000;

    public RouteOptions {
        allowedModes = canonicalModes(allowedModes);
        if (maxHops <= 0) {
            maxHops = DEFAULT_MAX_HOPS;
        }
        if (maxHops > MAX_HOPS_LIMIT) {
            throw new IllegalArgumentException("maxHops exceeds " + MAX_HOPS_LIMIT);
        }
    }

    private static Set<ResourceLocation> canonicalModes(Set<ResourceLocation> values) {
        if (values == null || values.isEmpty()) {
            return Set.of();
        }
        return Collections.unmodifiableSet(new LinkedHashSet<>(values.stream()
                .filter(java.util.Objects::nonNull)
                .sorted(java.util.Comparator.comparing(ResourceLocation::toString))
                .toList()));
    }

    public static RouteOptions all() {
        return new RouteOptions(Set.of(), false, false, DEFAULT_MAX_HOPS);
    }

    public static RouteOptions modes(Set<ResourceLocation> modes) {
        return new RouteOptions(modes, false, false, DEFAULT_MAX_HOPS);
    }

    public static RouteOptions singleMode(ResourceLocation mode) {
        return modes(mode == null ? Set.of() : Set.of(mode));
    }

    public boolean allowsMode(ResourceLocation mode) {
        return allowedModes.isEmpty() || allowedModes.contains(mode);
    }
}

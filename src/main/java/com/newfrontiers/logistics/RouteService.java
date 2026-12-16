// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.logistics;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.settlement.SettlementService;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.resources.ResourceLocation;

/**
 * Server-side facade for deterministic logical route planning.
 *
 * <p>Planning is read-only. It never loads chunks, creates or moves entities, teleports items,
 * modifies inventories, reserves capacity or force-loads chunks.</p>
 */
public final class RouteService {
    private static RouteService current;

    private final RoutePlanner planner;

    private RouteService(NewFrontiersWorldData data) {
        this.planner = new RoutePlanner(data);
    }

    public static RouteService load(SettlementService settlements) {
        return install(new RouteService(settlements.worldData()));
    }

    public static RouteService forData(NewFrontiersWorldData data) {
        return install(new RouteService(data));
    }

    private static RouteService install(RouteService service) {
        current = service;
        return service;
    }

    public static Optional<RouteService> current() {
        return Optional.ofNullable(current);
    }

    public static void clear() {
        current = null;
    }

    public RoutePlan plan(UUID sourceId, UUID destinationId, RouteOptions options) {
        return planner.plan(sourceId, destinationId, options);
    }

    public RoutePlan plan(UUID sourceId, UUID destinationId, ResourceLocation mode) {
        return planner.plan(sourceId, destinationId,
                mode == null ? RouteOptions.all() : RouteOptions.modes(Set.of(mode)));
    }
}

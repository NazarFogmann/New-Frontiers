// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.logistics;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementService;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/**
 * Server-side waypoint registry facade.
 *
 * <p>All methods run on the server thread and operate on persisted logical records. No method loads
 * a chunk, creates a block, spawns an entity or derives a physical structure. Removing a waypoint is
 * rejected while any connection or logistics request still references it.</p>
 */
public final class WaypointService {
    private static final Comparator<Waypoint> DISPLAY_ORDER =
            Comparator.comparing(Waypoint::name, String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(waypoint -> waypoint.id().toString());

    private static WaypointService current;

    private final NewFrontiersWorldData data;

    private WaypointService(NewFrontiersWorldData data) {
        this.data = data;
    }

    public static WaypointService load(SettlementService settlements) {
        return install(new WaypointService(settlements.worldData()));
    }

    public static WaypointService forData(NewFrontiersWorldData data) {
        return install(new WaypointService(data));
    }

    private static WaypointService install(WaypointService service) {
        current = service;
        return service;
    }

    public static Optional<WaypointService> current() {
        return Optional.ofNullable(current);
    }

    public static void clear() {
        current = null;
    }

    public NewFrontiersWorldData data() {
        return data;
    }

    public Waypoint create(String name, ResourceKey<Level> dimension, BlockPos position,
            UUID settlementId, WaypointCategory category, long tick) throws SettlementDataException {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(category, "category");
        if (settlementId != null && data.get(settlementId).isEmpty()) {
            throw new SettlementDataException("unknown settlement: " + settlementId);
        }
        Waypoint candidate = new Waypoint(UUID.randomUUID(), name, dimension, position, settlementId,
                category, true, Math.max(0L, tick), Math.max(0L, tick), "");
        ensureNoDuplicate(candidate);
        data.addWaypoint(candidate);
        return candidate;
    }

    public Waypoint update(UUID id, String name, WaypointCategory category, UUID settlementId,
            String note, long tick) throws SettlementDataException {
        Waypoint existing = data.waypoint(id)
                .orElseThrow(() -> new SettlementDataException("unknown waypoint: " + id));
        if (settlementId != null && data.get(settlementId).isEmpty()) {
            throw new SettlementDataException("unknown settlement: " + settlementId);
        }
        Waypoint updated = existing.withMetadata(name, category, settlementId, note, tick);
        ensureNoDuplicate(updated);
        data.updateWaypoint(updated);
        return updated;
    }

    public Waypoint setEnabled(UUID id, boolean enabled, long tick) throws SettlementDataException {
        Waypoint existing = data.waypoint(id)
                .orElseThrow(() -> new SettlementDataException("unknown waypoint: " + id));
        Waypoint updated = existing.withEnabled(enabled, tick);
        data.updateWaypoint(updated);
        return updated;
    }

    /** Moves a logical waypoint to a surveyed physical site without changing its identity. */
    public Waypoint moveTo(UUID id, BlockPos position, long tick) throws SettlementDataException {
        Objects.requireNonNull(position, "position");
        Waypoint existing = data.waypoint(id)
                .orElseThrow(() -> new SettlementDataException("unknown waypoint: " + id));
        Waypoint updated = existing.withPosition(position, tick);
        ensureNoDuplicate(updated);
        data.updateWaypoint(updated);
        return updated;
    }

    public Optional<Waypoint> get(UUID id) {
        return data.waypoint(id);
    }

    public List<Waypoint> list() {
        return data.waypoints().stream().sorted(DISPLAY_ORDER).toList();
    }

    public List<Waypoint> forSettlement(UUID settlementId) {
        return data.waypointsForSettlement(settlementId).stream().sorted(DISPLAY_ORDER).toList();
    }

    /**
     * Filters by dimension id, category and enabled state. A null filter means "any".
     */
    public List<Waypoint> filter(String dimensionId, WaypointCategory category, Boolean enabled) {
        return data.waypoints().stream()
                .filter(waypoint -> dimensionId == null
                        || waypoint.dimension().location().toString().equals(dimensionId))
                .filter(waypoint -> category == null || waypoint.category() == category)
                .filter(waypoint -> enabled == null || waypoint.enabled() == enabled)
                .sorted(DISPLAY_ORDER)
                .toList();
    }

    /**
     * Removes a waypoint. Removal is rejected while any connection or non-terminal logistics request
     * still references it. Terminal logistics requests are historical records; they are removed with
     * the waypoint so that reload cannot quarantine them as broken references.
     */
    public Waypoint remove(UUID id) throws SettlementDataException {
        Waypoint existing = data.waypoint(id)
                .orElseThrow(() -> new SettlementDataException("unknown waypoint: " + id));
        List<NetworkConnection> dependentConnections = data.connectionsForWaypoint(id);
        List<LogisticsRequest> dependentRequests = data.logisticsRequestsForWaypoint(id);
        List<LogisticsRequest> activeRequests = dependentRequests.stream()
                .filter(request -> !request.isTerminal())
                .toList();
        if (!dependentConnections.isEmpty() || !activeRequests.isEmpty()) {
            throw new SettlementDataException("waypoint " + id + " is still referenced by "
                    + dependentConnections.size() + " connection(s) and "
                    + activeRequests.size() + " active logistics request(s); disconnect or cancel them first");
        }
        for (LogisticsRequest terminal : dependentRequests) {
            data.removeLogisticsRequest(terminal.id());
        }
        data.removeWaypoint(id);
        return existing;
    }

    public int count() {
        return data.waypoints().size();
    }

    public int connectionCount(UUID waypointId) {
        return data.connectionsForWaypoint(waypointId).size();
    }

    public int requestCount(UUID waypointId) {
        return data.logisticsRequestsForWaypoint(waypointId).size();
    }

    private void ensureNoDuplicate(Waypoint candidate) throws SettlementDataException {
        for (Waypoint existing : data.waypoints()) {
            if (existing.id().equals(candidate.id())) {
                continue;
            }
            if (existing.dimension().equals(candidate.dimension())
                    && existing.position().equals(candidate.position())
                    && existing.category() == candidate.category()
                    && Objects.equals(existing.settlementId(), candidate.settlementId())) {
                throw new SettlementDataException("duplicate waypoint identity at "
                        + candidate.dimension().location() + " " + candidate.position().toShortString()
                        + " category=" + candidate.category().id());
            }
        }
    }
}

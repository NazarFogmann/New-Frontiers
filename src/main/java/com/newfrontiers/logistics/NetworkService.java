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
import net.minecraft.resources.ResourceLocation;

/**
 * Server-side transport-independent network registry facade.
 *
 * <p>Connections describe logical graph edges. Registering one never creates a road, railway,
 * bridge, station, vehicle, chunk ticket or physical transport capability. Cross-dimension edges are
 * rejected in Phase 6 because no current transport integration can service them.</p>
 */
public final class NetworkService {
    private static final Comparator<NetworkConnection> DISPLAY_ORDER =
            Comparator.comparing((NetworkConnection connection) -> connection.mode().toString())
                    .thenComparing(connection -> connection.source().toString())
                    .thenComparing(connection -> connection.destination().toString())
                    .thenComparing(connection -> connection.id().toString());

    private static NetworkService current;

    private final NewFrontiersWorldData data;

    private NetworkService(NewFrontiersWorldData data) {
        this.data = data;
    }

    public static NetworkService load(SettlementService settlements) {
        return install(new NetworkService(settlements.worldData()));
    }

    public static NetworkService forData(NewFrontiersWorldData data) {
        return install(new NetworkService(data));
    }

    private static NetworkService install(NetworkService service) {
        current = service;
        return service;
    }

    public static Optional<NetworkService> current() {
        return Optional.ofNullable(current);
    }

    public static void clear() {
        current = null;
    }

    public NewFrontiersWorldData data() {
        return data;
    }

    public NetworkConnection connect(UUID sourceId, UUID destinationId, ResourceLocation mode,
            double cost, int capacity, long travelTimeTicks, boolean bidirectional, String restrictions,
            long tick) throws SettlementDataException {
        Objects.requireNonNull(mode, "mode");
        Waypoint source = data.waypoint(sourceId)
                .orElseThrow(() -> new SettlementDataException("unknown source waypoint: " + sourceId));
        Waypoint destination = data.waypoint(destinationId)
                .orElseThrow(() -> new SettlementDataException("unknown destination waypoint: " + destinationId));
        if (!source.dimension().equals(destination.dimension())) {
            throw new SettlementDataException("cross-dimension network connections are not supported in Phase 6");
        }
        NetworkConnection candidate = new NetworkConnection(UUID.randomUUID(), sourceId, destinationId,
                mode, bidirectional, true, cost, capacity, travelTimeTicks, restrictions,
                Math.max(0L, tick));
        ensureNoDuplicate(candidate);
        data.addConnection(candidate);
        return candidate;
    }

    public NetworkConnection setEnabled(UUID id, boolean enabled) throws SettlementDataException {
        NetworkConnection existing = data.connection(id)
                .orElseThrow(() -> new SettlementDataException("unknown network connection: " + id));
        NetworkConnection updated = existing.withEnabled(enabled);
        data.updateConnection(updated);
        return updated;
    }

    public Optional<NetworkConnection> get(UUID id) {
        return data.connection(id);
    }

    public List<NetworkConnection> list() {
        return data.connections().stream().sorted(DISPLAY_ORDER).toList();
    }

    public List<NetworkConnection> forWaypoint(UUID waypointId) {
        return data.connectionsForWaypoint(waypointId).stream().sorted(DISPLAY_ORDER).toList();
    }

    public List<NetworkConnection> filter(String modeId, Boolean enabled) {
        return data.connections().stream()
                .filter(connection -> modeId == null || connection.mode().toString().equals(modeId))
                .filter(connection -> enabled == null || connection.enabled() == enabled)
                .sorted(DISPLAY_ORDER)
                .toList();
    }

    /**
     * Removes a connection. Removal is rejected while any non-terminal logistics request still holds
     * a route snapshot that traverses it; such requests must be cancelled or replanned first.
     */
    public NetworkConnection disconnect(UUID id) throws SettlementDataException {
        NetworkConnection existing = data.connection(id)
                .orElseThrow(() -> new SettlementDataException("unknown network connection: " + id));
        for (LogisticsRequest request : data.logisticsRequests()) {
            if (request.isTerminal()) {
                continue;
            }
            if (request.route() != null && request.route().connections().contains(id)) {
                throw new SettlementDataException("network connection " + id
                        + " is used by active logistics request " + request.id()
                        + "; cancel or replan that request first");
            }
        }
        data.removeConnection(id);
        return existing;
    }

    public int count() {
        return data.connections().size();
    }

    private void ensureNoDuplicate(NetworkConnection candidate) throws SettlementDataException {
        for (NetworkConnection existing : data.connections()) {
            if (existing.id().equals(candidate.id())) {
                continue;
            }
            if (existing.connectionKey().equals(candidate.connectionKey())) {
                throw new SettlementDataException("duplicate " + (candidate.bidirectional() ? "bidirectional"
                        : "directed") + " connection for mode " + candidate.mode());
            }
        }
    }
}

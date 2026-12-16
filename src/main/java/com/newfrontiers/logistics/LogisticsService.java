// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.logistics;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementService;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Server-side logistics request facade.
 *
 * <p>The service tracks desired transfers and their explicit lifecycle. It does not move items,
 * mutate stock or inventories, reserve physical capacity, spawn vehicles or confirm a delivery.
 * A successful plan only sets {@link LogisticsStatus#ROUTE_AVAILABLE}; delivery requires verified
 * evidence from a future {@link com.newfrontiers.logistics.transport.TransportAdapter}.</p>
 */
public final class LogisticsService {
    private static final Logger LOGGER = LoggerFactory.getLogger(LogisticsService.class);
    private static LogisticsService current;

    private final NewFrontiersWorldData data;
    private final RoutePlanner planner;

    private LongSupplier clock = () -> 0L;
    private boolean active = true;

    private LogisticsService(NewFrontiersWorldData data) {
        this.data = data;
        this.planner = new RoutePlanner(data);
    }

    public static LogisticsService load(SettlementService settlements) {
        return install(new LogisticsService(settlements.worldData()));
    }

    public static LogisticsService forData(NewFrontiersWorldData data) {
        return install(new LogisticsService(data));
    }

    private static LogisticsService install(LogisticsService service) {
        current = service;
        return service;
    }

    public static Optional<LogisticsService> current() {
        return Optional.ofNullable(current);
    }

    public static void clear() {
        current = null;
    }

    public NewFrontiersWorldData data() {
        return data;
    }

    public LogisticsService withClock(LongSupplier clock) {
        this.clock = clock == null ? () -> 0L : clock;
        return this;
    }

    public long now() {
        return Math.max(0L, clock.getAsLong());
    }

    public void stop() {
        active = false;
    }

    public LogisticsRequest create(UUID sourceWaypoint, UUID destinationWaypoint, ItemResource resource,
            int quantity, String requesterId, int priority, long expiresTick) throws SettlementDataException {
        Objects.requireNonNull(resource, "resource");
        if (data.waypoint(sourceWaypoint).isEmpty()) {
            throw new SettlementDataException("unknown source waypoint: " + sourceWaypoint);
        }
        if (data.waypoint(destinationWaypoint).isEmpty()) {
            throw new SettlementDataException("unknown destination waypoint: " + destinationWaypoint);
        }
        long tick = now();
        String requester = requesterId == null || requesterId.isBlank() ? "console" : requesterId;
        LogisticsRequest request = new LogisticsRequest(UUID.randomUUID(), sourceWaypoint,
                destinationWaypoint, resource, quantity, 0, 0, 0, requester, tick, tick,
                LogisticsStatus.PENDING, priority, expiresTick, null, "");
        data.addLogisticsRequest(request);
        return request;
    }

    public LogisticsRequest create(UUID sourceWaypoint, UUID destinationWaypoint, ItemResource resource,
            int quantity, String requesterId) throws SettlementDataException {
        return create(sourceWaypoint, destinationWaypoint, resource, quantity, requesterId, 0, 0L);
    }

    public Optional<LogisticsRequest> get(UUID id) {
        return data.logisticsRequest(id);
    }

    public List<LogisticsRequest> list() {
        return data.logisticsRequests().stream().sorted(DisplayOrder.INSTANCE).toList();
    }

    public List<LogisticsRequest> byStatus(LogisticsStatus status) {
        return data.logisticsRequests().stream()
                .filter(request -> status == null || request.status() == status)
                .sorted(DisplayOrder.INSTANCE)
                .toList();
    }

    public List<LogisticsRequest> byRequester(String requesterId) {
        return data.logisticsRequests().stream()
                .filter(request -> requesterId != null && request.requesterId().equals(requesterId))
                .sorted(DisplayOrder.INSTANCE)
                .toList();
    }

    public List<LogisticsRequest> forWaypoint(UUID waypointId) {
        return data.logisticsRequestsForWaypoint(waypointId).stream().sorted(DisplayOrder.INSTANCE).toList();
    }

    /**
     * Evaluates a request against the current network. On success the request moves to
     * {@link LogisticsStatus#ROUTE_AVAILABLE} with a deterministic route snapshot. On failure the
     * request stays in its current state so that it can be retried; no delivery or stock change is
     * recorded.
     */
    public PlanResult plan(UUID requestId, RouteOptions options) throws SettlementDataException {
        LogisticsRequest request = data.logisticsRequest(requestId)
                .orElseThrow(() -> new SettlementDataException("unknown logistics request: " + requestId));
        if (request.isTerminal()) {
            throw new SettlementDataException("logistics request " + requestId + " is terminal ("
                    + request.status() + ")");
        }
        RoutePlan route = planner.plan(request.sourceWaypoint(), request.destinationWaypoint(), options);
        if (!route.isFound()) {
            return new PlanResult(false, request.status(), route.detail(), route);
        }
        RouteSnapshot snapshot = RouteSnapshot.fromPlan(route);
        if (request.status() == LogisticsStatus.ROUTE_AVAILABLE && snapshot.equals(request.route())) {
            return new PlanResult(true, request.status(), "route unchanged", route);
        }
        LogisticsRequest updated = request.planned(snapshot, now(), "planned logical route");
        data.updateLogisticsRequest(updated);
        return new PlanResult(true, updated.status(), "route available", route);
    }

    public PlanResult plan(UUID requestId) throws SettlementDataException {
        return plan(requestId, RouteOptions.all());
    }

    public LogisticsRequest cancel(UUID requestId, String reason) throws SettlementDataException {
        LogisticsRequest request = data.logisticsRequest(requestId)
                .orElseThrow(() -> new SettlementDataException("unknown logistics request: " + requestId));
        if (request.isTerminal()) {
            throw new SettlementDataException("logistics request " + requestId + " is already terminal ("
                    + request.status() + ")");
        }
        LogisticsRequest cancelled = request.withStatus(LogisticsStatus.CANCELLED, now(),
                reason == null || reason.isBlank() ? "cancelled by command" : reason);
        data.updateLogisticsRequest(cancelled);
        return cancelled;
    }

    /**
     * External physical transport verification hook. Only a transport integration that has checked a
     * real destination inventory may call this. A logical route alone must never call it.
     */
    public LogisticsRequest recordPhysicalDelivery(UUID requestId, int dispatched, int delivered,
            long tick, String evidence) throws SettlementDataException {
        LogisticsRequest request = data.logisticsRequest(requestId)
                .orElseThrow(() -> new SettlementDataException("unknown logistics request: " + requestId));
        if (request.isTerminal()) {
            throw new SettlementDataException("logistics request is already " + request.status());
        }
        if (request.status() == LogisticsStatus.PENDING) {
            throw new SettlementDataException("logistics request has no route; plan it before physical dispatch");
        }
        if (request.status() == LogisticsStatus.ROUTE_AVAILABLE
                || request.status() == LogisticsStatus.WAITING_FOR_CAPACITY) {
            request = request.withStatus(LogisticsStatus.IN_TRANSIT, Math.max(tick, 0L),
                    "physical railway transport started");
        }
        LogisticsRequest updated = request.withProgress(dispatched, delivered, Math.max(tick, 0L),
                evidence == null || evidence.isBlank() ? "verified physical delivery" : evidence);
        data.updateLogisticsRequest(updated);
        return updated;
    }

    /** Bounded expiry pass. Expired non-terminal requests fail; no delivery is fabricated. */
    public int expireDue(long now, int maxToProcess) throws SettlementDataException {
        int bounded = Math.max(1, maxToProcess);
        int processed = 0;
        for (LogisticsRequest request : data.logisticsRequests()) {
            if (processed >= bounded) {
                break;
            }
            if (!request.isExpired(now)) {
                continue;
            }
            LogisticsRequest expired = request.withStatus(LogisticsStatus.FAILED, now,
                    "expired at tick " + request.expiresTick());
            data.updateLogisticsRequest(expired);
            processed++;
        }
        return processed;
    }

    public void scheduleExpiry(SimulationScheduler scheduler) {
        if (!active || scheduler == null) {
            return;
        }
        scheduler.scheduleUnique(200L, 16, "logistics:expiry", () -> {
            if (!active) {
                return;
            }
            try {
                int count = expireDue(now(), 32);
                if (count > 0) {
                    LOGGER.info("Expired {} logistics request(s)", count);
                }
            } catch (SettlementDataException | RuntimeException e) {
                LOGGER.error("Logistics expiry pass failed", e);
            } finally {
                scheduleExpiry(scheduler);
            }
        });
    }

    public int count() {
        return data.logisticsRequests().size();
    }

    private static final class DisplayOrder implements Comparator<LogisticsRequest> {
        private static final DisplayOrder INSTANCE = new DisplayOrder();

        @Override
        public int compare(LogisticsRequest a, LogisticsRequest b) {
            int byStatus = a.status().compareTo(b.status());
            if (byStatus != 0) {
                return byStatus;
            }
            int byCreated = Long.compare(a.createdTick(), b.createdTick());
            if (byCreated != 0) {
                return byCreated;
            }
            return a.id().compareTo(b.id());
        }
    }

    /** Result of one planning attempt. */
    public record PlanResult(boolean planned, LogisticsStatus status, String message, RoutePlan route) {
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.logistics;

import com.newfrontiers.economy.EconomyDataException;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

/**
 * Immutable persisted logistics request.
 *
 * <p>Quantities are deliberately separate: requested, reserved, dispatched, delivered and remaining.
 * All quantities in Phase 6 are logical tracking values. A logical reservation never reserves real
 * inventory and a route never implies dispatch or delivery. Only a future transport adapter may
 * supply verified delivery evidence to advance the state machine.</p>
 */
public record LogisticsRequest(
        UUID id,
        UUID sourceWaypoint,
        UUID destinationWaypoint,
        ItemResource resource,
        int requestedQuantity,
        int reservedQuantity,
        int dispatchedQuantity,
        int deliveredQuantity,
        String requesterId,
        long createdTick,
        long updatedTick,
        LogisticsStatus status,
        int priority,
        long expiresTick,
        RouteSnapshot route,
        String note) {

    public static final int MAX_REQUESTER_LENGTH = 128;
    public static final int MAX_NOTE_LENGTH = 256;
    public static final int MIN_PRIORITY = -1000;
    public static final int MAX_PRIORITY = 1000;

    public LogisticsRequest {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(sourceWaypoint, "sourceWaypoint");
        Objects.requireNonNull(destinationWaypoint, "destinationWaypoint");
        Objects.requireNonNull(resource, "resource");
        Objects.requireNonNull(status, "status");
        if (sourceWaypoint.equals(destinationWaypoint)) {
            throw new IllegalArgumentException("logistics request endpoints must differ");
        }
        if (requestedQuantity <= 0) {
            throw new IllegalArgumentException("requested quantity must be greater than zero");
        }
        if (reservedQuantity < 0 || dispatchedQuantity < 0 || deliveredQuantity < 0) {
            throw new IllegalArgumentException("logistics quantities must not be negative");
        }
        if (reservedQuantity > requestedQuantity) {
            throw new IllegalArgumentException("reserved quantity exceeds requested quantity");
        }
        if (dispatchedQuantity > requestedQuantity) {
            throw new IllegalArgumentException("dispatched quantity exceeds requested quantity");
        }
        if (deliveredQuantity > dispatchedQuantity) {
            throw new IllegalArgumentException("delivered quantity exceeds dispatched quantity");
        }
        requesterId = requesterId == null ? "" : requesterId.trim();
        if (requesterId.isBlank()) {
            throw new IllegalArgumentException("requester id is required");
        }
        if (requesterId.length() > MAX_REQUESTER_LENGTH) {
            throw new IllegalArgumentException("requester id exceeds " + MAX_REQUESTER_LENGTH + " characters");
        }
        note = note == null ? "" : note;
        if (note.length() > MAX_NOTE_LENGTH) {
            throw new IllegalArgumentException("logistics note exceeds " + MAX_NOTE_LENGTH + " characters");
        }
        if (note.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("logistics note must not contain control characters");
        }
        if (createdTick < 0 || updatedTick < createdTick) {
            throw new IllegalArgumentException("logistics ticks are invalid");
        }
        if (priority < MIN_PRIORITY || priority > MAX_PRIORITY) {
            throw new IllegalArgumentException("priority must be in [" + MIN_PRIORITY + ", "
                    + MAX_PRIORITY + "]");
        }
        if (expiresTick != 0 && expiresTick <= createdTick) {
            throw new IllegalArgumentException("expiry must be after the creation tick");
        }
        if (status == LogisticsStatus.DELIVERED && deliveredQuantity != requestedQuantity) {
            throw new IllegalArgumentException("a delivered request must have delivered all requested units");
        }
        if (status == LogisticsStatus.PARTIALLY_DELIVERED
                && (deliveredQuantity <= 0 || deliveredQuantity >= requestedQuantity)) {
            throw new IllegalArgumentException(
                    "a partially delivered request must have delivered between one and requested-1 units");
        }
        if (requiresRoute(status) && route == null) {
            throw new IllegalArgumentException("status " + status + " requires a route snapshot");
        }
    }

    public static boolean requiresRoute(LogisticsStatus status) {
        return status == LogisticsStatus.ROUTE_AVAILABLE
                || status == LogisticsStatus.WAITING_FOR_CAPACITY
                || status == LogisticsStatus.IN_TRANSIT
                || status == LogisticsStatus.PARTIALLY_DELIVERED
                || status == LogisticsStatus.DELIVERED;
    }

    public int remainingQuantity() {
        return Math.max(0, requestedQuantity - deliveredQuantity);
    }

    public boolean isTerminal() {
        return status.isTerminal();
    }

    public boolean isExpired(long now) {
        return expiresTick > 0 && now >= expiresTick && !isTerminal();
    }

    /** Attaches a deterministic planning result. This is not a shipment or a delivery. */
    public LogisticsRequest planned(RouteSnapshot snapshot, long tick, String message) {
        Objects.requireNonNull(snapshot, "snapshot");
        if (isTerminal()) {
            throw new IllegalStateException("cannot plan a terminal logistics request");
        }
        if (status != LogisticsStatus.PENDING && status != LogisticsStatus.ROUTE_AVAILABLE
                && status != LogisticsStatus.WAITING_FOR_CAPACITY) {
            throw new IllegalStateException("cannot replan a request in status " + status);
        }
        return new LogisticsRequest(id, sourceWaypoint, destinationWaypoint, resource, requestedQuantity,
                reservedQuantity, dispatchedQuantity, deliveredQuantity, requesterId, createdTick, Math.max(tick, createdTick),
                LogisticsStatus.ROUTE_AVAILABLE, priority, expiresTick, snapshot, message);
    }

    public LogisticsRequest withStatus(LogisticsStatus next, long tick, String message) {
        if (!status.canTransitionTo(next)) {
            throw new IllegalStateException("invalid logistics transition " + status + " -> " + next);
        }
        return new LogisticsRequest(id, sourceWaypoint, destinationWaypoint, resource, requestedQuantity,
                reservedQuantity, dispatchedQuantity, deliveredQuantity, requesterId, createdTick, Math.max(tick, createdTick),
                next, priority, expiresTick, route, message);
    }

    /**
     * Updates logical quantities without changing the status. Physical dispatch and delivery must
     * only be reported by a transport adapter that has verified evidence.
     */
    public LogisticsRequest withCounts(int reserved, int dispatched, int delivered, long tick,
            String message) {
        return new LogisticsRequest(id, sourceWaypoint, destinationWaypoint, resource, requestedQuantity,
                reserved, dispatched, delivered, requesterId, createdTick, Math.max(tick, createdTick), status, priority,
                expiresTick, route, message);
    }

    /**
     * Adapter-facing progress update. Derives the next status from delivered/dispatched quantities
     * and rejects transitions the state machine does not permit.
     */
    public LogisticsRequest withProgress(int dispatched, int delivered, long tick, String message) {
        int clampedDispatched = Math.max(0, Math.min(requestedQuantity, dispatched));
        int clampedDelivered = Math.max(0, Math.min(clampedDispatched, delivered));
        LogisticsStatus next;
        if (clampedDelivered == requestedQuantity) {
            next = LogisticsStatus.DELIVERED;
        } else if (clampedDelivered > 0) {
            next = LogisticsStatus.PARTIALLY_DELIVERED;
        } else if (clampedDispatched > 0) {
            next = LogisticsStatus.IN_TRANSIT;
        } else {
            next = status;
        }
        if (next != status && !status.canTransitionTo(next)) {
            throw new IllegalStateException("invalid logistics progress transition " + status + " -> " + next);
        }
        return new LogisticsRequest(id, sourceWaypoint, destinationWaypoint, resource, requestedQuantity,
                reservedQuantity, clampedDispatched, clampedDelivered, requesterId, createdTick, Math.max(tick, createdTick), next,
                priority, expiresTick, route, message);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("source", sourceWaypoint);
        tag.putUUID("destination", destinationWaypoint);
        tag.put("resource", resource.toTag());
        tag.putInt("requested", requestedQuantity);
        tag.putInt("reserved", reservedQuantity);
        tag.putInt("dispatched", dispatchedQuantity);
        tag.putInt("delivered", deliveredQuantity);
        tag.putString("requester", requesterId);
        tag.putLong("createdTick", createdTick);
        tag.putLong("updatedTick", updatedTick);
        tag.putString("status", status.name());
        tag.putInt("priority", priority);
        tag.putLong("expiresTick", expiresTick);
        if (route != null) {
            tag.put("route", route.toTag());
        }
        tag.putString("note", note);
        return tag;
    }

    public static LogisticsRequest fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) {
            throw new SettlementDataException("logistics request tag is missing");
        }
        try {
            ItemResource resource;
            try {
                resource = ItemResource.fromTag(tag.getCompound("resource"));
            } catch (EconomyDataException e) {
                throw new SettlementDataException("invalid logistics resource: " + e.getMessage(), e);
            }
            RouteSnapshot route = tag.contains("route", Tag.TAG_COMPOUND)
                    ? RouteSnapshot.fromTag(tag.getCompound("route"))
                    : null;
            return new LogisticsRequest(
                    tag.getUUID("id"),
                    tag.getUUID("source"),
                    tag.getUUID("destination"),
                    resource,
                    tag.getInt("requested"),
                    tag.getInt("reserved"),
                    tag.getInt("dispatched"),
                    tag.getInt("delivered"),
                    tag.getString("requester"),
                    tag.getLong("createdTick"),
                    tag.getLong("updatedTick"),
                    LogisticsStatus.parse(tag.getString("status")),
                    tag.getInt("priority"),
                    tag.getLong("expiresTick"),
                    route,
                    tag.getString("note"));
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed logistics request: " + e.getMessage(), e);
        }
    }
}

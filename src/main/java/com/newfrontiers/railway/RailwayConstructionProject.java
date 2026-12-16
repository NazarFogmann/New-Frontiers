// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

/**
 * Persistent railway construction project.
 *
 * <p>The cursor is the number of successfully verified route positions. A pending operation is
 * persisted before a destructive/placement step and cleared only after verification. The crew may
 * never advance beyond {@link #cursor()}.</p>
 */
public record RailwayConstructionProject(
        UUID id,
        UUID segmentId,
        UUID settlementId,
        UUID routeDecisionId,
        RailwayConstructionStatus status,
        UUID crewId,
        int cursor,
        int placed,
        int total,
        UUID reservationId,
        Map<ItemResource, Long> estimatedCost,
        RailwayRouteGeometry geometry,
        int pendingIndex,
        String pendingOperation,
        long createdTick,
        long updatedTick,
        long lastProcessedTick,
        String message) {

    public RailwayConstructionProject {
        if (id == null || segmentId == null || settlementId == null || routeDecisionId == null
                || status == null) {
            throw new IllegalArgumentException("railway construction identity fields are required");
        }
        if (cursor < 0 || placed < 0 || total < 0) {
            throw new IllegalArgumentException("railway construction counters must not be negative");
        }
        if (cursor > total || placed > cursor) {
            throw new IllegalArgumentException("invalid railway construction progress");
        }
        if (pendingIndex < -1) {
            throw new IllegalArgumentException("pending index must be -1 or non-negative");
        }
        if (pendingIndex >= 0 && pendingIndex != cursor) {
            throw new IllegalArgumentException("pending index must equal the current cursor");
        }
        if (pendingIndex >= 0 && (pendingOperation == null || pendingOperation.isBlank())) {
            throw new IllegalArgumentException("pending operation requires a description");
        }
        if (pendingIndex < 0 && pendingOperation != null && !pendingOperation.isBlank()) {
            throw new IllegalArgumentException("pending operation requires a pending index");
        }
        estimatedCost = copyCost(estimatedCost);
        geometry = geometry == null ? RailwayRouteGeometry.empty(segmentId) : geometry;
        if (!geometry.isEmpty() && !geometry.segmentId().equals(segmentId)) {
            throw new IllegalArgumentException("geometry belongs to another segment");
        }
        if (createdTick < 0 || updatedTick < createdTick || lastProcessedTick < 0) {
            throw new IllegalArgumentException("invalid railway construction ticks");
        }
        pendingOperation = pendingOperation == null ? "" : pendingOperation;
        message = message == null ? "" : message;
        if (message.length() > 512) {
            throw new IllegalArgumentException("railway construction message is too long");
        }
    }

    private static Map<ItemResource, Long> copyCost(Map<ItemResource, Long> source) {
        Map<ItemResource, Long> copy = new LinkedHashMap<>();
        if (source != null) {
            for (Map.Entry<ItemResource, Long> entry : source.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null || entry.getValue() <= 0L) {
                    throw new IllegalArgumentException("invalid construction cost");
                }
                copy.put(entry.getKey(), entry.getValue());
            }
        }
        return Map.copyOf(copy);
    }

    public boolean isComplete() {
        return status == RailwayConstructionStatus.COMPLETED;
    }

    public boolean isTerminal() {
        return status.isTerminal();
    }

    public RailwayConstructionProject withStatus(RailwayConstructionStatus next, long tick,
            String nextMessage) {
        return new RailwayConstructionProject(id, segmentId, settlementId, routeDecisionId, next,
                crewId, cursor, placed, total, reservationId, estimatedCost, geometry, pendingIndex,
                pendingOperation, createdTick, Math.max(tick, updatedTick), lastProcessedTick,
                nextMessage);
    }

    public RailwayConstructionProject withCrew(UUID newCrewId, RailwayConstructionStatus next,
            long tick, String nextMessage) {
        return new RailwayConstructionProject(id, segmentId, settlementId, routeDecisionId, next,
                newCrewId, cursor, placed, total, reservationId, estimatedCost, geometry, pendingIndex,
                pendingOperation, createdTick, Math.max(tick, updatedTick), lastProcessedTick,
                nextMessage);
    }

    public RailwayConstructionProject withReservation(UUID newReservationId,
            RailwayConstructionStatus next, long tick, String nextMessage) {
        return new RailwayConstructionProject(id, segmentId, settlementId, routeDecisionId, next,
                crewId, cursor, placed, total, newReservationId, estimatedCost, geometry, pendingIndex,
                pendingOperation, createdTick, Math.max(tick, updatedTick), lastProcessedTick,
                nextMessage);
    }

    public RailwayConstructionProject withPending(int index, String operation, long tick,
            String nextMessage) {
        return new RailwayConstructionProject(id, segmentId, settlementId, routeDecisionId, status,
                crewId, cursor, placed, total, reservationId, estimatedCost, geometry, index, operation,
                createdTick, Math.max(tick, updatedTick), lastProcessedTick, nextMessage);
    }

    public RailwayConstructionProject withClearedPending(int newCursor, int newPlaced, long tick,
            String nextMessage) {
        return new RailwayConstructionProject(id, segmentId, settlementId, routeDecisionId, status,
                crewId, newCursor, newPlaced, total, reservationId, estimatedCost, geometry, -1, "",
                createdTick, Math.max(tick, updatedTick), tick, nextMessage);
    }

    public RailwayConstructionProject withLastProcessed(long tick) {
        return new RailwayConstructionProject(id, segmentId, settlementId, routeDecisionId, status,
                crewId, cursor, placed, total, reservationId, estimatedCost, geometry, pendingIndex,
                pendingOperation, createdTick, updatedTick, Math.max(0L, tick), message);
    }

    public RailwayConstructionProject withGeometry(RailwayRouteGeometry nextGeometry, long tick,
            String nextMessage) {
        return new RailwayConstructionProject(id, segmentId, settlementId, routeDecisionId, status,
                crewId, cursor, placed, total, reservationId, estimatedCost, nextGeometry,
                pendingIndex, pendingOperation, createdTick, Math.max(tick, updatedTick),
                lastProcessedTick, nextMessage);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("segment", segmentId);
        tag.putUUID("settlement", settlementId);
        tag.putUUID("routeDecision", routeDecisionId);
        tag.putString("status", status.name());
        RailwayTags.putUuid(tag, "crew", crewId);
        tag.putInt("cursor", cursor);
        tag.putInt("placed", placed);
        tag.putInt("total", total);
        RailwayTags.putUuid(tag, "reservation", reservationId);
        RailwayTags.putCost(tag, "cost", estimatedCost);
        tag.put("geometry", geometry.toTag());
        tag.putInt("pendingIndex", pendingIndex);
        tag.putString("pendingOperation", pendingOperation);
        tag.putLong("createdTick", createdTick);
        tag.putLong("updatedTick", updatedTick);
        tag.putLong("lastProcessedTick", lastProcessedTick);
        tag.putString("message", message);
        return tag;
    }

    public static RailwayConstructionProject fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) {
            throw new SettlementDataException("railway construction tag is missing");
        }
        try {
            return new RailwayConstructionProject(
                    tag.getUUID("id"),
                    tag.getUUID("segment"),
                    tag.getUUID("settlement"),
                    tag.getUUID("routeDecision"),
                    RailwayConstructionStatus.parse(tag.getString("status")),
                    RailwayTags.getUuid(tag, "crew"),
                    tag.getInt("cursor"),
                    tag.getInt("placed"),
                    tag.getInt("total"),
                    RailwayTags.getUuid(tag, "reservation"),
                    RailwayTags.getCost(tag, "cost"),
                    tag.contains("geometry", Tag.TAG_COMPOUND)
                            ? RailwayRouteGeometry.fromTag(tag.getCompound("geometry"))
                            : RailwayRouteGeometry.empty(tag.getUUID("segment")),
                    tag.getInt("pendingIndex"),
                    tag.getString("pendingOperation"),
                    tag.getLong("createdTick"),
                    tag.getLong("updatedTick"),
                    tag.getLong("lastProcessedTick"),
                    tag.getString("message"));
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed railway construction: " + e.getMessage(), e);
        }
    }
}

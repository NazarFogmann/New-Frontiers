// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/**
 * Logical railway segment. A completed segment must correspond to physically verified track; a
 * planned segment is never operational.
 */
public record RailwaySegment(
        UUID id,
        UUID routeDecisionId,
        UUID sourceWaypointId,
        UUID destinationWaypointId,
        ResourceKey<Level> dimension,
        RailwaySegmentKind kind,
        RailwaySegmentStatus status,
        List<BlockPos> path,
        int length,
        int bridgeLength,
        int tunnelLength,
        int progress,
        long createdTick,
        long updatedTick,
        String message) {

    public RailwaySegment {
        if (id == null || routeDecisionId == null || sourceWaypointId == null
                || destinationWaypointId == null || dimension == null || kind == null || status == null) {
            throw new IllegalArgumentException("railway segment identity fields are required");
        }
        path = path == null ? List.of() : List.copyOf(path);
        if (path.size() > RailwayRouteCandidate.MAX_PATH_POINTS) {
            throw new IllegalArgumentException("railway segment path is too long");
        }
        if (length < 0 || bridgeLength < 0 || tunnelLength < 0 || progress < 0) {
            throw new IllegalArgumentException("railway segment lengths/progress must not be negative");
        }
        if (!path.isEmpty() && length < path.size() - 1) {
            throw new IllegalArgumentException("railway segment path length mismatch");
        }
        if (progress > path.size()) {
            throw new IllegalArgumentException("railway segment progress exceeds physical path");
        }        if (createdTick < 0 || updatedTick < createdTick) {
            throw new IllegalArgumentException("invalid railway segment ticks");
        }
        message = message == null ? "" : message;
        if (message.length() > 512) {
            throw new IllegalArgumentException("railway segment message is too long");
        }
    }

    public boolean isComplete() {
        return status == RailwaySegmentStatus.COMPLETED || status == RailwaySegmentStatus.OPERATIONAL;
    }

    public RailwaySegment withStatus(RailwaySegmentStatus next, long tick, String nextMessage) {
        return new RailwaySegment(id, routeDecisionId, sourceWaypointId, destinationWaypointId, dimension,
                kind, next, path, length, bridgeLength, tunnelLength, progress, createdTick,
                Math.max(tick, updatedTick), nextMessage);
    }

    public RailwaySegment withProgress(int newProgress, long tick, String nextMessage) {
        return new RailwaySegment(id, routeDecisionId, sourceWaypointId, destinationWaypointId, dimension,
                kind, status, path, length, bridgeLength, tunnelLength, newProgress, createdTick,
                Math.max(tick, updatedTick), nextMessage);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("routeDecision", routeDecisionId);
        tag.putUUID("sourceWaypoint", sourceWaypointId);
        tag.putUUID("destinationWaypoint", destinationWaypointId);
        RailwayTags.putDimension(tag, "dimension", dimension);
        tag.putString("kind", kind.name());
        tag.putString("status", status.name());
        RailwayTags.putPath(tag, "path", path);
        tag.putInt("length", length);
        tag.putInt("bridgeLength", bridgeLength);
        tag.putInt("tunnelLength", tunnelLength);
        tag.putInt("progress", progress);
        tag.putLong("createdTick", createdTick);
        tag.putLong("updatedTick", updatedTick);
        tag.putString("message", message);
        return tag;
    }

    public static RailwaySegment fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) {
            throw new SettlementDataException("railway segment tag is missing");
        }
        try {
            return new RailwaySegment(
                    tag.getUUID("id"),
                    tag.getUUID("routeDecision"),
                    tag.getUUID("sourceWaypoint"),
                    tag.getUUID("destinationWaypoint"),
                    RailwayTags.getDimension(tag, "dimension"),
                    RailwaySegmentKind.parse(tag.getString("kind")),
                    RailwaySegmentStatus.parse(tag.getString("status")),
                    RailwayTags.getPath(tag, "path"),
                    tag.getInt("length"),
                    tag.getInt("bridgeLength"),
                    tag.getInt("tunnelLength"),
                    tag.getInt("progress"),
                    tag.getLong("createdTick"),
                    tag.getLong("updatedTick"),
                    tag.getString("message"));
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed railway segment: " + e.getMessage(), e);
        }
    }
}

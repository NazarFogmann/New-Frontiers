// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/**
 * Persisted railway patrol assignment for an NPC along an ordered route of 1..32 unique anchors.
 */
public record RailwayPatrolRecord(
        UUID id,
        UUID npcId,
        UUID settlementId,
        String factionId,
        ResourceKey<Level> dimension,
        List<BlockPos> route,
        int routeIndex,
        RailwayPatrolStatus status,
        long createdTick,
        long updatedTick,
        long lastProgressTick,
        String message) {

    public static final int MAX_MESSAGE_LENGTH = 240;
    public static final int MAX_ROUTE_POINTS = 32;

    public RailwayPatrolRecord {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(npcId, "npcId");
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(status, "status");
        if (route == null || route.isEmpty()) {
            throw new IllegalArgumentException("railway patrol route must not be empty");
        }
        if (route.size() > MAX_ROUTE_POINTS) {
            throw new IllegalArgumentException("railway patrol route exceeds " + MAX_ROUTE_POINTS + " points");
        }
        route = List.copyOf(route);
        Set<BlockPos> unique = new HashSet<>();
        for (BlockPos point : route) {
            if (point == null) {
                throw new IllegalArgumentException("railway patrol route position is required");
            }
            if (Math.abs((long) point.getX()) > 30_000_000L || point.getY() < -2048
                    || point.getY() > 2048 || Math.abs((long) point.getZ()) > 30_000_000L) {
                throw new IllegalArgumentException("railway patrol route position is out of bounds");
            }
            if (!unique.add(point)) {
                throw new IllegalArgumentException("railway patrol route positions must be unique");
            }
        }
        if (routeIndex < 0 || routeIndex >= route.size()) {
            throw new IllegalArgumentException("railway patrol routeIndex is out of bounds");
        }
        factionId = factionId == null ? "" : factionId;
        message = message == null ? "" : message;
        if (message.length() > MAX_MESSAGE_LENGTH) {
            throw new IllegalArgumentException("railway patrol message is too long");
        }
        if (createdTick < 0L || updatedTick < 0L || lastProgressTick < 0L) {
            throw new IllegalArgumentException("railway patrol ticks must not be negative");
        }
        if (updatedTick < createdTick) {
            throw new IllegalArgumentException("railway patrol updatedTick precedes createdTick");
        }
    }

    public RailwayPatrolRecord withRouteIndex(int nextRouteIndex, long tick, String nextMessage) {
        return new RailwayPatrolRecord(id, npcId, settlementId, factionId, dimension, route,
                nextRouteIndex, status, createdTick, Math.max(tick, updatedTick), tick, nextMessage);
    }

    public RailwayPatrolRecord withStatus(RailwayPatrolStatus next, long tick, String nextMessage) {
        if (next == null) {
            throw new IllegalArgumentException("railway patrol status is required");
        }
        return new RailwayPatrolRecord(id, npcId, settlementId, factionId, dimension, route, routeIndex,
                next, createdTick, Math.max(tick, updatedTick), lastProgressTick, nextMessage);
    }

    public RailwayPatrolRecord released(long tick, String nextMessage) {
        return withStatus(RailwayPatrolStatus.RELEASED, tick, nextMessage);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("npcId", npcId);
        tag.putUUID("settlementId", settlementId);
        tag.putString("factionId", factionId);
        RailwayTags.putDimension(tag, "dimension", dimension);
        RailwayTags.putPath(tag, "route", route);
        tag.putInt("routeIndex", routeIndex);
        tag.putString("status", status.name());
        tag.putLong("createdTick", createdTick);
        tag.putLong("updatedTick", updatedTick);
        tag.putLong("lastProgressTick", lastProgressTick);
        tag.putString("message", message);
        return tag;
    }

    public static RailwayPatrolRecord fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) {
            throw new SettlementDataException("railway patrol tag is missing");
        }
        try {
            UUID id = requiredUuid(tag, "id");
            UUID npcId = requiredUuid(tag, "npcId");
            UUID settlementId = requiredUuid(tag, "settlementId");
            String factionId = RailwayTags.requireString(tag, "factionId");
            RailwayTags.requireString(tag, "dimension");
            ResourceKey<Level> dimension = RailwayTags.getDimension(tag, "dimension");
            if (!tag.contains("route", Tag.TAG_LONG_ARRAY)) {
                throw new SettlementDataException("missing or invalid railway patrol route");
            }
            long[] packedRoute = tag.getLongArray("route");
            if (packedRoute.length == 0 || packedRoute.length > MAX_ROUTE_POINTS) {
                throw new SettlementDataException("railway patrol route size is out of bounds");
            }
            List<BlockPos> route = new java.util.ArrayList<>(packedRoute.length);
            for (long packed : packedRoute) {
                route.add(BlockPos.of(packed));
            }
            RailwayPatrolStatus status = RailwayPatrolStatus.parse(
                    RailwayTags.requireString(tag, "status"));
            return new RailwayPatrolRecord(
                    id,
                    npcId,
                    settlementId,
                    factionId,
                    dimension,
                    route,
                    RailwayTags.requireInt(tag, "routeIndex"),
                    status,
                    RailwayTags.requireLong(tag, "createdTick"),
                    RailwayTags.requireLong(tag, "updatedTick"),
                    RailwayTags.requireLong(tag, "lastProgressTick"),
                    RailwayTags.requireString(tag, "message"));
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed railway patrol record: " + e.getMessage(), e);
        }
    }

    private static UUID requiredUuid(CompoundTag tag, String key) throws SettlementDataException {
        if (!tag.hasUUID(key)) {
            throw new SettlementDataException("missing railway uuid field: " + key);
        }
        UUID value = tag.getUUID(key);
        if (value == null) {
            throw new SettlementDataException("invalid railway uuid field: " + key);
        }
        return value;
    }
}

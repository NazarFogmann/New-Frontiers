// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

/**
 * One evaluated route alternative. The path is a bounded sequence of horizontal samples (one point
 * per planned rail block on the sampled grid), with an explicit engineering classification.
 */
public record RailwayRouteCandidate(
        String id,
        RailwaySegmentKind kind,
        List<BlockPos> path,
        int length,
        int bridgeLength,
        int tunnelLength,
        int maxGradient,
        Map<ItemResource, Long> cost,
        boolean feasible,
        String reason) {

    public static final int MAX_PATH_POINTS = 1024;

    public RailwayRouteCandidate {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("route candidate id must not be blank");
        }
        if (kind == null) {
            throw new IllegalArgumentException("route candidate kind is required");
        }
        path = path == null ? List.of() : List.copyOf(path);
        if (path.size() > MAX_PATH_POINTS) {
            throw new IllegalArgumentException("route candidate path exceeds " + MAX_PATH_POINTS + " points");
        }
        if (length < 0 || bridgeLength < 0 || tunnelLength < 0 || maxGradient < 0) {
            throw new IllegalArgumentException("route candidate lengths/gradient must not be negative");
        }
        if (!path.isEmpty() && length < path.size() - 1) {
            throw new IllegalArgumentException("route candidate length is shorter than its physical path");
        }
        if (bridgeLength + tunnelLength > length + 2) {
            throw new IllegalArgumentException("route candidate engineering length exceeds total length");
        }
        cost = copyCost(cost);
        reason = reason == null ? "" : reason;
        if (reason.length() > 512 || reason.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("invalid route candidate reason");
        }
    }

    private static Map<ItemResource, Long> copyCost(Map<ItemResource, Long> source) {
        Map<ItemResource, Long> copy = new LinkedHashMap<>();
        if (source != null) {
            for (Map.Entry<ItemResource, Long> entry : source.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null || entry.getValue() <= 0L) {
                    throw new IllegalArgumentException("invalid route candidate cost");
                }
                copy.put(entry.getKey(), entry.getValue());
            }
        }
        return Map.copyOf(copy);
    }

    public long totalCost() {
        long total = 0L;
        for (long value : cost.values()) {
            total = Math.addExact(total, value);
        }
        return total;
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putString("id", id);
        tag.putString("kind", kind.name());
        RailwayTags.putPath(tag, "path", path);
        tag.putInt("length", length);
        tag.putInt("bridgeLength", bridgeLength);
        tag.putInt("tunnelLength", tunnelLength);
        tag.putInt("maxGradient", maxGradient);
        RailwayTags.putCost(tag, "cost", cost);
        tag.putBoolean("feasible", feasible);
        tag.putString("reason", reason);
        return tag;
    }

    public static RailwayRouteCandidate fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) {
            throw new SettlementDataException("route candidate tag is missing");
        }
        try {
            return new RailwayRouteCandidate(
                    tag.getString("id"),
                    RailwaySegmentKind.parse(tag.getString("kind")),
                    RailwayTags.getPath(tag, "path"),
                    tag.getInt("length"),
                    tag.getInt("bridgeLength"),
                    tag.getInt("tunnelLength"),
                    tag.getInt("maxGradient"),
                    RailwayTags.getCost(tag, "cost"),
                    tag.getBoolean("feasible"),
                    tag.getString("reason"));
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed route candidate: " + e.getMessage(), e);
        }
    }

    public boolean hasTerrainEngineering() {
        return bridgeLength > 0 || tunnelLength > 0;
    }

    public boolean hasBridge() {
        return bridgeLength > 0;
    }

    public boolean hasTunnel() {
        return tunnelLength > 0;
    }

    /** True when the stored path is complete enough to build physically. */
    public boolean isBuildable() {
        return feasible && path.size() >= 2;
    }

    @Override
    public String toString() {
        return "RouteCandidate[" + id + " " + kind + " len=" + length + " bridge=" + bridgeLength
                + " tunnel=" + tunnelLength + " cost=" + totalCost() + " feasible=" + feasible + "]";
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.logistics;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

/**
 * Immutable snapshot of a logical route attached to a logistics request.
 *
 * <p>The snapshot is evidence of a deterministic planning result, not a shipment, capacity
 * reservation or delivery. It becomes stale when the network changes and must be replanned
 * explicitly.</p>
 */
public record RouteSnapshot(
        List<UUID> waypoints,
        List<UUID> connections,
        double totalCost,
        long travelTimeTicks,
        boolean travelTimeComplete,
        Set<ResourceLocation> modes,
        Set<String> restrictions) {

    public RouteSnapshot {
        waypoints = waypoints == null ? List.of() : List.copyOf(waypoints);
        connections = connections == null ? List.of() : List.copyOf(connections);
        if (waypoints.isEmpty()) {
            throw new IllegalArgumentException("route snapshot requires at least one waypoint");
        }
        if (connections.size() != Math.max(0, waypoints.size() - 1)) {
            throw new IllegalArgumentException("route snapshot connection count does not match waypoints");
        }
        if (!Double.isFinite(totalCost) || totalCost < 0.0) {
            throw new IllegalArgumentException("route snapshot cost must be finite and non-negative");
        }
        if (travelTimeTicks < 0) {
            throw new IllegalArgumentException("route snapshot travel time must not be negative");
        }
        modes = canonicalModes(modes);
        restrictions = canonicalStrings(restrictions);
    }

    private static Set<ResourceLocation> canonicalModes(Set<ResourceLocation> values) {
        if (values == null || values.isEmpty()) {
            return Set.of();
        }
        return Collections.unmodifiableSet(new LinkedHashSet<>(values.stream()
                .sorted(Comparator.comparing(ResourceLocation::toString))
                .toList()));
    }

    private static Set<String> canonicalStrings(Set<String> values) {
        if (values == null || values.isEmpty()) {
            return Set.of();
        }
        return Collections.unmodifiableSet(new LinkedHashSet<>(values.stream()
                .filter(Objects::nonNull)
                .sorted()
                .toList()));
    }

    public static RouteSnapshot fromPlan(RoutePlan plan) {
        Objects.requireNonNull(plan, "plan");
        if (!plan.isFound()) {
            throw new IllegalArgumentException("only a found route can be snapshotted");
        }
        return new RouteSnapshot(plan.waypoints(), plan.connections(), plan.totalCost(),
                plan.travelTimeTicks(), plan.travelTimeComplete(), plan.modes(), plan.restrictions());
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.put("waypoints", uuidList(waypoints));
        tag.put("connections", uuidList(connections));
        tag.putDouble("totalCost", totalCost);
        tag.putLong("travelTimeTicks", travelTimeTicks);
        tag.putBoolean("travelTimeComplete", travelTimeComplete);
        ListTag modeList = new ListTag();
        modes.stream().map(ResourceLocation::toString).forEach(value -> modeList.add(StringTag.valueOf(value)));
        tag.put("modes", modeList);
        ListTag restrictionList = new ListTag();
        restrictions.forEach(value -> restrictionList.add(StringTag.valueOf(value)));
        tag.put("restrictions", restrictionList);
        return tag;
    }

    public static RouteSnapshot fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) {
            throw new SettlementDataException("route snapshot tag is missing");
        }
        try {
            List<UUID> waypoints = readUuids(tag.getList("waypoints", Tag.TAG_STRING), "waypoint");
            List<UUID> connections = readUuids(tag.getList("connections", Tag.TAG_STRING), "connection");
            Set<ResourceLocation> modes = new LinkedHashSet<>();
            ListTag modeList = tag.getList("modes", Tag.TAG_STRING);
            for (int i = 0; i < modeList.size(); i++) {
                ResourceLocation mode = ResourceLocation.tryParse(modeList.getString(i));
                if (mode == null) {
                    throw new SettlementDataException("invalid route snapshot mode");
                }
                modes.add(mode);
            }
            Set<String> restrictions = new LinkedHashSet<>();
            ListTag restrictionList = tag.getList("restrictions", Tag.TAG_STRING);
            for (int i = 0; i < restrictionList.size(); i++) {
                restrictions.add(restrictionList.getString(i));
            }
            return new RouteSnapshot(waypoints, connections, tag.getDouble("totalCost"),
                    tag.getLong("travelTimeTicks"), tag.getBoolean("travelTimeComplete"), modes,
                    restrictions);
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed route snapshot: " + e.getMessage(), e);
        }
    }

    private static ListTag uuidList(List<UUID> values) {
        ListTag list = new ListTag();
        values.stream().map(UUID::toString).forEach(value -> list.add(StringTag.valueOf(value)));
        return list;
    }

    private static List<UUID> readUuids(ListTag list, String label) throws SettlementDataException {
        java.util.List<UUID> result = new java.util.ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            try {
                result.add(UUID.fromString(list.getString(i)));
            } catch (IllegalArgumentException e) {
                throw new SettlementDataException("invalid route snapshot " + label + " id");
            }
        }
        return result;
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;

/**
 * Read-only projection of persisted construction material reservations used to keep extraction from
 * consuming physical items promised to an active construction project.
 */
public final class WarehouseReservations {
    private WarehouseReservations() {
    }

    public record Key(BlockPos source, ItemResource resource) {
        public Key {
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(resource, "resource");
        }
    }

    /** Aggregated reservations for all non-terminal construction projects. */
    public static Map<Key, Long> snapshot(NewFrontiersWorldData data) {
        Map<Key, Long> result = new LinkedHashMap<>();
        if (data == null) {
            return Map.of();
        }
        for (ConstructionProject project : data.projects()) {
            if (project == null || project.status().isTerminal() || project.reservations().isEmpty()) {
                continue;
            }
            for (MaterialReservation reservation : project.reservations()) {
                Key key = new Key(reservation.source(), reservation.resource());
                result.merge(key, (long) reservation.amount(), WarehouseReservations::safeAdd);
            }
        }
        return Map.copyOf(result);
    }

    private static long safeAdd(long a, long b) {
        try {
            return Math.addExact(a, b);
        } catch (ArithmeticException e) {
            return Long.MAX_VALUE;
        }
    }

    public static long reserved(Map<Key, Long> reservations, BlockPos source, ItemResource resource) {
        if (reservations == null || reservations.isEmpty() || source == null || resource == null) {
            return 0L;
        }
        return reservations.getOrDefault(new Key(source, resource), 0L);
    }

    /** Sums reservations for one item id at a source position regardless of component variants. */
    public static long reservedForItem(NewFrontiersWorldData data, BlockPos source, ResourceLocation itemId) {
        if (data == null || source == null || itemId == null) {
            return 0L;
        }
        long total = 0L;
        for (Map.Entry<Key, Long> entry : snapshot(data).entrySet()) {
            if (entry.getKey().source().equals(source) && entry.getKey().resource().itemId().equals(itemId)) {
                total = safeAdd(total, entry.getValue());
            }
        }
        return total;
    }

    public static long reservedForItem(Map<Key, Long> reservations, BlockPos source, ResourceLocation itemId) {
        if (reservations == null || reservations.isEmpty() || source == null || itemId == null) {
            return 0L;
        }
        long total = 0L;
        for (Map.Entry<Key, Long> entry : reservations.entrySet()) {
            if (entry.getKey().source().equals(source) && entry.getKey().resource().itemId().equals(itemId)) {
                total = safeAdd(total, entry.getValue());
            }
        }
        return total;
    }

    /** Physical amount left available for unreserved withdrawal after honoring reservations. */
    public static long available(long physicalCount, long reserved) {
        if (physicalCount <= 0L) {
            return 0L;
        }
        long safeReserved = Math.max(0L, reserved);
        return Math.max(0L, physicalCount - safeReserved);
    }
}

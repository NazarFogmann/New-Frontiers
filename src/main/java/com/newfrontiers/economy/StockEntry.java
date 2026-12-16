// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy;

import java.util.Map;

/** Immutable quantity attributed to one resource and representation. */
public record StockEntry(
        ItemResource resource,
        long quantity,
        StockRepresentation representation,
        StorageRef storage) {

    public StockEntry {
        if (resource == null) {
            throw new IllegalArgumentException("resource must not be null");
        }
        if (quantity < 0L) {
            throw new IllegalArgumentException("quantity must not be negative");
        }
        if (representation == null) {
            throw new IllegalArgumentException("representation must not be null");
        }
        if (representation == StockRepresentation.PHYSICAL && storage == null) {
            throw new IllegalArgumentException("physical stock requires a storage reference");
        }
        if (representation == StockRepresentation.ABSTRACT && storage != null) {
            throw new IllegalArgumentException("abstract stock must not carry a storage reference");
        }
    }

    public enum StockRepresentation {
        ABSTRACT,
        PHYSICAL
    }

    /** Immutable measurement of one physical container. */
    public record PhysicalSnapshot(StorageRef storage, Map<ItemResource, Long> quantities) {
        public PhysicalSnapshot {
            if (storage == null) {
                throw new IllegalArgumentException("storage must not be null");
            }
            quantities = quantities == null ? Map.of() : Map.copyOf(quantities);
        }

        public long total() {
            long total = 0L;
            for (long value : quantities.values()) {
                total = Math.addExact(total, value);
            }
            return total;
        }
    }
}

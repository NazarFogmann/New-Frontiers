// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import com.newfrontiers.economy.ItemResource;

/**
 * Transactional view of a physical inventory.
 *
 * <p>Implementations must operate on the server thread and must never invent items. Extraction
 * returns the number of items actually removed; insertion returns the number actually accepted.
 * Callers treat a short extraction as "materials unavailable" and roll back by re-inserting.</p>
 */
public interface MaterialStore {
    boolean accessible();

    long count(ItemResource resource);

    int extract(ItemResource resource, int amount);

    int insert(ItemResource resource, int amount);

    /** Number of slots scanned by this store; 0 when unknown. Used to bound supply scans. */
    default int slotCount() {
        return 0;
    }
}

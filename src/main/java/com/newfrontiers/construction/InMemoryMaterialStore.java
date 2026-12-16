// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import com.newfrontiers.economy.ItemResource;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Deterministic in-memory material store used by unit tests and by read-only simulations.
 *
 * <p>This is not used to place blocks in a live world; production construction always resolves a
 * real container-backed store.</p>
 */
public final class InMemoryMaterialStore implements MaterialStore {
    private final Map<ItemResource, Integer> quantities = new LinkedHashMap<>();
    private boolean accessible = true;

    public InMemoryMaterialStore add(ItemResource resource, int amount) {
        quantities.merge(resource, amount, Integer::sum);
        return this;
    }

    public void setAccessible(boolean accessible) {
        this.accessible = accessible;
    }

    public Map<ItemResource, Integer> snapshot() {
        return Map.copyOf(quantities);
    }

    public int total() {
        return quantities.values().stream().mapToInt(Integer::intValue).sum();
    }

    @Override
    public boolean accessible() {
        return accessible;
    }

    @Override
    public long count(ItemResource resource) {
        return accessible ? quantities.getOrDefault(resource, 0) : 0L;
    }

    @Override
    public int extract(ItemResource resource, int amount) {
        if (!accessible || amount <= 0) {
            return 0;
        }
        int available = quantities.getOrDefault(resource, 0);
        int taken = Math.min(available, amount);
        if (taken <= 0) {
            return 0;
        }
        if (taken == available) {
            quantities.remove(resource);
        } else {
            quantities.put(resource, available - taken);
        }
        return taken;
    }

    @Override
    public int insert(ItemResource resource, int amount) {
        if (!accessible || amount <= 0) {
            return 0;
        }
        quantities.merge(resource, amount, Integer::sum);
        return amount;
    }
}

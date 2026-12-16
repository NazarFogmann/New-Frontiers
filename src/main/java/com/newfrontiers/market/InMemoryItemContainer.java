// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.market;

import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.resources.ResourceLocation;

/** Deterministic in-memory container for unit tests and economic simulations. */
public final class InMemoryItemContainer implements ItemContainer {
    private final Map<ResourceLocation, Integer> items = new LinkedHashMap<>();
    private final int capacityPerItem;
    private final boolean valid;

    public InMemoryItemContainer(int capacityPerItem) {
        this(capacityPerItem, true);
    }

    public InMemoryItemContainer(int capacityPerItem, boolean valid) {
        this.capacityPerItem = Math.max(1, capacityPerItem);
        this.valid = valid;
    }

    @Override
    public boolean valid() {
        return valid;
    }

    @Override
    public int count(ResourceLocation itemId) {
        return items.getOrDefault(itemId, 0);
    }

    @Override
    public boolean canInsert(ResourceLocation itemId, int quantity) {
        return valid && itemId != null && quantity > 0 && count(itemId) + quantity <= capacityPerItem;
    }

    @Override
    public boolean canExtract(ResourceLocation itemId, int quantity) {
        return valid && itemId != null && quantity > 0 && count(itemId) >= quantity;
    }

    @Override
    public int insert(ResourceLocation itemId, int quantity) {
        if (!valid || itemId == null || quantity <= 0) {
            return 0;
        }
        int allowed = Math.max(0, Math.min(quantity, capacityPerItem - count(itemId)));
        if (allowed > 0) {
            items.merge(itemId, allowed, Integer::sum);
        }
        return allowed;
    }

    @Override
    public int extract(ResourceLocation itemId, int quantity) {
        if (!valid || itemId == null || quantity <= 0) {
            return 0;
        }
        int current = count(itemId);
        int taken = Math.min(current, quantity);
        if (taken == current) {
            items.remove(itemId);
        } else if (taken > 0) {
            items.put(itemId, current - taken);
        }
        return taken;
    }
}

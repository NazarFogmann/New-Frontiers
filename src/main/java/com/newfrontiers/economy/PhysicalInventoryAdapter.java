// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy;

import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;

/**
 * Read-only adapter from a real Minecraft {@link Container} to physical stock entries.
 *
 * <p>This measures actual stacks. It never changes the ledger and never creates items. A write
 * bridge from abstract stock to a container is intentionally not implemented in Phase 2; see
 * {@code docs/ECONOMY_AND_STOCK_LEDGER.md}.</p>
 */
public final class PhysicalInventoryAdapter {
    private PhysicalInventoryAdapter() {
    }

    public static StockEntry.PhysicalSnapshot measure(StorageRef storage, Container container) {
        if (storage == null) {
            throw new IllegalArgumentException("storage must not be null");
        }
        if (container == null) {
            throw new IllegalArgumentException("container must not be null");
        }
        Map<ItemResource, Long> quantities = new LinkedHashMap<>();
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            ItemStack stack = container.getItem(slot);
            if (stack == null || stack.isEmpty()) {
                continue;
            }
            ItemResource resource = ItemResource.fromStack(stack);
            quantities.merge(resource, (long) stack.getCount(), Math::addExact);
        }
        return new StockEntry.PhysicalSnapshot(storage, quantities);
    }
}

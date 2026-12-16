// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import com.newfrontiers.economy.ItemResource;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;

/**
 * Transactional adapter over a NeoForge {@link IItemHandler}.
 *
 * <p>Used for inventories that are not vanilla {@code Container}s, including optional-mod
 * inventories. Only the supported capability is used; no class from an optional mod is referenced.</p>
 */
public final class ItemHandlerMaterialStore implements MaterialStore {
    private final IItemHandler handler;

    public ItemHandlerMaterialStore(IItemHandler handler) {
        this.handler = handler;
    }

    @Override
    public boolean accessible() {
        return handler != null;
    }

    @Override
    public int slotCount() {
        return handler == null ? 0 : handler.getSlots();
    }

    @Override
    public long count(ItemResource resource) {
        if (handler == null || resource == null) {
            return 0L;
        }
        long total = 0L;
        for (int slot = 0; slot < handler.getSlots(); slot++) {
            ItemStack stack = handler.getStackInSlot(slot);
            if (!stack.isEmpty() && ItemResource.fromStack(stack).equals(resource)) {
                total += stack.getCount();
            }
        }
        return total;
    }

    @Override
    public int extract(ItemResource resource, int amount) {
        if (handler == null || resource == null || amount <= 0) {
            return 0;
        }
        int remaining = amount;
        int taken = 0;
        for (int slot = 0; slot < handler.getSlots() && remaining > 0; slot++) {
            ItemStack stack = handler.getStackInSlot(slot);
            if (stack.isEmpty() || !ItemResource.fromStack(stack).equals(resource)) {
                continue;
            }
            ItemStack extracted = handler.extractItem(slot, remaining, false);
            if (!extracted.isEmpty()) {
                remaining -= extracted.getCount();
                taken += extracted.getCount();
            }
        }
        return taken;
    }

    @Override
    public int insert(ItemResource resource, int amount) {
        if (handler == null || resource == null || amount <= 0) {
            return 0;
        }
        net.minecraft.world.item.Item item =
                net.minecraft.core.registries.BuiltInRegistries.ITEM.get(resource.itemId());
        if (item == null) {
            return 0;
        }
        ItemStack template = new ItemStack(item, 1);
        template.applyComponents(resource.components());
        if (template.isEmpty()) {
            return 0;
        }
        ItemStack remaining = template.copy();
        remaining.setCount(amount);
        ItemStack leftover = ItemHandlerHelper.insertItemStacked(handler, remaining, false);
        return amount - leftover.getCount();
    }
}

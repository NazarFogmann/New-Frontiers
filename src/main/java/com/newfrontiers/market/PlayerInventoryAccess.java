// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.market;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** Real player inventory adapter for market deliveries and raw-good consumption. */
public final class PlayerInventoryAccess implements ItemContainer {
    private final Inventory inventory;

    public PlayerInventoryAccess(Inventory inventory) {
        this.inventory = inventory;
    }

    @Override
    public boolean valid() {
        return inventory != null;
    }

    private Item item(ResourceLocation id) {
        if (id == null) {
            return null;
        }
        return BuiltInRegistries.ITEM.get(id);
    }

    @Override
    public int count(ResourceLocation itemId) {
        Item item = item(itemId);
        if (inventory == null || item == null) {
            return 0;
        }
        int total = 0;
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (!stack.isEmpty() && stack.is(item)) {
                total += stack.getCount();
            }
        }
        return total;
    }

    @Override
    public boolean canInsert(ResourceLocation itemId, int quantity) {
        Item item = item(itemId);
        if (inventory == null || item == null || quantity <= 0) {
            return false;
        }
        int remaining = quantity;
        int max = new ItemStack(item).getMaxStackSize();
        for (int slot = 0; slot < inventory.getContainerSize() && remaining > 0; slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (!inventory.canPlaceItem(slot, new ItemStack(item))) {
                continue;
            }
            if (stack.isEmpty()) {
                remaining -= Math.min(remaining, max);
            } else if (stack.is(item)) {
                remaining -= Math.min(remaining, Math.max(0, max - stack.getCount()));
            }
        }
        return remaining <= 0;
    }

    @Override
    public boolean canExtract(ResourceLocation itemId, int quantity) {
        return count(itemId) >= quantity;
    }

    @Override
    public int insert(ResourceLocation itemId, int quantity) {
        Item item = item(itemId);
        if (inventory == null || item == null || quantity <= 0) {
            return 0;
        }
        int remaining = quantity;
        int max = new ItemStack(item).getMaxStackSize();
        for (int slot = 0; slot < inventory.getContainerSize() && remaining > 0; slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (!stack.isEmpty() && stack.is(item) && stack.getCount() < max) {
                int move = Math.min(remaining, max - stack.getCount());
                stack.grow(move);
                remaining -= move;
            }
        }
        for (int slot = 0; slot < inventory.getContainerSize() && remaining > 0; slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (stack.isEmpty() && inventory.canPlaceItem(slot, new ItemStack(item))) {
                int move = Math.min(remaining, max);
                inventory.setItem(slot, new ItemStack(item, move));
                remaining -= move;
            }
        }
        inventory.setChanged();
        return quantity - remaining;
    }

    @Override
    public int extract(ResourceLocation itemId, int quantity) {
        Item item = item(itemId);
        if (inventory == null || item == null || quantity <= 0) {
            return 0;
        }
        int remaining = quantity;
        for (int slot = 0; slot < inventory.getContainerSize() && remaining > 0; slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (!stack.isEmpty() && stack.is(item)) {
                int take = Math.min(remaining, stack.getCount());
                stack.shrink(take);
                remaining -= take;
                if (stack.isEmpty()) {
                    inventory.setItem(slot, ItemStack.EMPTY);
                }
            }
        }
        inventory.setChanged();
        return quantity - remaining;
    }
}

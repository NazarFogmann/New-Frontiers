// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.market;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** Real block-entity container adapter for market transfers. */
public final class MinecraftContainerAccess implements ItemContainer {
    private final Container container;

    public MinecraftContainerAccess(Container container) {
        this.container = container;
    }

    @Override
    public boolean valid() {
        return container != null;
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
        if (container == null || item == null) {
            return 0;
        }
        int total = 0;
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            ItemStack stack = container.getItem(slot);
            if (!stack.isEmpty() && stack.is(item)) {
                total += stack.getCount();
            }
        }
        return total;
    }

    @Override
    public boolean canInsert(ResourceLocation itemId, int quantity) {
        Item item = item(itemId);
        if (container == null || item == null || quantity <= 0) {
            return false;
        }
        int remaining = quantity;
        ItemStack probe = new ItemStack(item);
        for (int slot = 0; slot < container.getContainerSize() && remaining > 0; slot++) {
            ItemStack stack = container.getItem(slot);
            if (stack.isEmpty()) {
                if (container.canPlaceItem(slot, probe)) {
                    remaining -= Math.min(remaining, Math.min(probe.getMaxStackSize(), container.getMaxStackSize(probe)));
                }
            } else if (stack.is(item) && container.canPlaceItem(slot, stack)) {
                remaining -= Math.min(remaining, Math.max(0, Math.min(probe.getMaxStackSize(),
                        container.getMaxStackSize(stack)) - stack.getCount()));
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
        if (container == null || item == null || quantity <= 0) {
            return 0;
        }
        int remaining = quantity;
        for (int slot = 0; slot < container.getContainerSize() && remaining > 0; slot++) {
            ItemStack stack = container.getItem(slot);
            if (!stack.isEmpty() && stack.is(item) && stack.getCount() < stack.getMaxStackSize()) {
                int move = Math.min(remaining, stack.getMaxStackSize() - stack.getCount());
                stack.grow(move);
                container.setItem(slot, stack);
                remaining -= move;
            }
        }
        for (int slot = 0; slot < container.getContainerSize() && remaining > 0; slot++) {
            ItemStack stack = container.getItem(slot);
            if (stack.isEmpty()) {
                int move = Math.min(remaining, new ItemStack(item).getMaxStackSize());
                ItemStack placed = new ItemStack(item, move);
                if (!container.canPlaceItem(slot, placed)) {
                    continue;
                }
                container.setItem(slot, placed);
                remaining -= move;
            }
        }
        container.setChanged();
        return quantity - remaining;
    }

    @Override
    public int extract(ResourceLocation itemId, int quantity) {
        Item item = item(itemId);
        if (container == null || item == null || quantity <= 0) {
            return 0;
        }
        int remaining = quantity;
        for (int slot = 0; slot < container.getContainerSize() && remaining > 0; slot++) {
            ItemStack stack = container.getItem(slot);
            if (!stack.isEmpty() && stack.is(item)) {
                int take = Math.min(remaining, stack.getCount());
                stack.shrink(take);
                remaining -= take;
                if (stack.isEmpty()) {
                    container.setItem(slot, ItemStack.EMPTY);
                } else {
                    container.setItem(slot, stack);
                }
            }
        }
        container.setChanged();
        return quantity - remaining;
    }
}

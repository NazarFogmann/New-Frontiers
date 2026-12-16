// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import com.newfrontiers.economy.ItemResource;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * Transactional adapter over a real vanilla {@link Container}.
 *
 * <p>Every operation mutates actual slots and calls {@link Container#setChanged()}. Extraction
 * returns only what was truly removed; a failed block placement is rolled back with
 * {@link #insert(ItemResource, int)}. No item is ever created from an abstract ledger.</p>
 */
public final class ContainerMaterialStore implements MaterialStore {
    private final Container container;

    public ContainerMaterialStore(Container container) {
        this.container = container;
    }

    @Override
    public boolean accessible() {
        return container != null;
    }

    @Override
    public int slotCount() {
        return container == null ? 0 : container.getContainerSize();
    }

    @Override
    public long count(ItemResource resource) {
        if (container == null || resource == null) {
            return 0L;
        }
        long total = 0L;
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            ItemStack stack = container.getItem(slot);
            if (!stack.isEmpty() && ItemResource.fromStack(stack).equals(resource)) {
                total += stack.getCount();
            }
        }
        return total;
    }

    @Override
    public int extract(ItemResource resource, int amount) {
        if (container == null || resource == null || amount <= 0) {
            return 0;
        }
        int remaining = amount;
        int taken = 0;
        boolean changed = false;
        for (int slot = 0; slot < container.getContainerSize() && remaining > 0; slot++) {
            ItemStack stack = container.getItem(slot);
            if (stack.isEmpty() || !ItemResource.fromStack(stack).equals(resource)) {
                continue;
            }
            int remove = Math.min(stack.getCount(), remaining);
            ItemStack updated = stack.copy();
            updated.shrink(remove);
            container.setItem(slot, updated.isEmpty() ? ItemStack.EMPTY : updated);
            remaining -= remove;
            taken += remove;
            changed = true;
        }
        if (changed) {
            container.setChanged();
        }
        return taken;
    }

    @Override
    public int insert(ItemResource resource, int amount) {
        if (container == null || resource == null || amount <= 0) {
            return 0;
        }
        Item item = BuiltInRegistries.ITEM.get(resource.itemId());
        if (item == null) {
            return 0;
        }
        ItemStack template = new ItemStack(item, 1);
        template.applyComponents(resource.components());
        if (template.isEmpty()) {
            return 0;
        }
        int maxStack = Math.min(container.getMaxStackSize(), template.getMaxStackSize());
        int inserted = 0;

        for (int slot = 0; slot < container.getContainerSize() && inserted < amount; slot++) {
            ItemStack existing = container.getItem(slot);
            if (existing.isEmpty() || !ItemResource.fromStack(existing).equals(resource)) {
                continue;
            }
            int room = Math.min(maxStack, existing.getMaxStackSize()) - existing.getCount();
            if (room <= 0) {
                continue;
            }
            int move = Math.min(room, amount - inserted);
            ItemStack updated = existing.copy();
            updated.grow(move);
            container.setItem(slot, updated);
            inserted += move;
        }
        for (int slot = 0; slot < container.getContainerSize() && inserted < amount; slot++) {
            if (!container.getItem(slot).isEmpty()) {
                continue;
            }
            int move = Math.min(maxStack, amount - inserted);
            ItemStack updated = template.copy();
            updated.setCount(move);
            container.setItem(slot, updated);
            inserted += move;
        }
        if (inserted > 0) {
            container.setChanged();
        }
        return inserted;
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy;

import com.mojang.serialization.DataResult;
import java.util.Objects;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

/**
 * Stable identity for a physical or abstract resource.
 *
 * <p>The item registry id is the base identity; {@link DataComponentPatch} distinguishes variants
 * (for example potion contents or custom data). Display names are never used for identity.</p>
 */
public record ItemResource(ResourceLocation itemId, DataComponentPatch components) {
    public ItemResource {
        if (itemId == null) {
            throw new IllegalArgumentException("itemId must not be null");
        }
        components = components == null ? DataComponentPatch.EMPTY : components;
    }

    public static ItemResource of(ResourceLocation itemId) {
        return new ItemResource(itemId, DataComponentPatch.EMPTY);
    }

    public static ItemResource parse(String value) {
        if (value == null) {
            throw new IllegalArgumentException("resource id must not be null");
        }
        ResourceLocation id = ResourceLocation.tryParse(value.trim());
        if (id == null) {
            throw new IllegalArgumentException("invalid resource id: '" + value + "'");
        }
        return of(id);
    }

    public static ItemResource fromStack(ItemStack stack) {
        Objects.requireNonNull(stack, "stack");
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (id == null) {
            throw new IllegalArgumentException("item is not registered");
        }
        return new ItemResource(id, stack.getComponentsPatch());
    }

    public boolean hasComponents() {
        return !components.isEmpty();
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putString("item", itemId.toString());
        if (hasComponents()) {
            Tag encoded = DataComponentPatch.CODEC.encodeStart(NbtOps.INSTANCE, components).getOrThrow();
            tag.put("components", encoded);
        }
        return tag;
    }

    public static ItemResource fromTag(CompoundTag tag) throws EconomyDataException {
        if (tag == null || !tag.contains("item", Tag.TAG_STRING)) {
            throw new EconomyDataException("resource item id is missing");
        }
        ResourceLocation id = ResourceLocation.tryParse(tag.getString("item"));
        if (id == null) {
            throw new EconomyDataException("invalid resource item id: '" + tag.getString("item") + "'");
        }
        DataComponentPatch patch = DataComponentPatch.EMPTY;
        if (tag.contains("components", Tag.TAG_COMPOUND)) {
            DataResult<DataComponentPatch> decoded = DataComponentPatch.CODEC.parse(
                    NbtOps.INSTANCE, tag.getCompound("components"));
            patch = decoded.getOrThrow(message ->
                    new IllegalArgumentException("invalid resource components: " + message));
        }
        return new ItemResource(id, patch);
    }

    @Override
    public String toString() {
        return itemId.toString();
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.economy.EconomyDataException;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

/** Shared NBT helpers for the Phase 8 railway construction records. */
final class RailwayTags {
    private RailwayTags() {
    }

    static void putBlockPos(CompoundTag tag, String key, BlockPos pos) {
        if (pos != null) {
            tag.putLong(key, pos.asLong());
        }
    }

    static BlockPos getBlockPos(CompoundTag tag, String key) {
        return tag.contains(key, Tag.TAG_LONG) ? BlockPos.of(tag.getLong(key)) : null;
    }

    static void putPath(CompoundTag tag, String key, List<BlockPos> path) {
        long[] values = new long[path == null ? 0 : path.size()];
        for (int index = 0; index < values.length; index++) {
            values[index] = path.get(index).asLong();
        }
        tag.put(key, new LongArrayTag(values));
    }

    static List<BlockPos> getPath(CompoundTag tag, String key) {
        if (!tag.contains(key, Tag.TAG_LONG_ARRAY)) {
            return List.of();
        }
        long[] values = tag.getLongArray(key);
        List<BlockPos> result = new ArrayList<>(values.length);
        for (long value : values) {
            result.add(BlockPos.of(value));
        }
        return List.copyOf(result);
    }

    static void putCost(CompoundTag tag, String key, Map<ItemResource, Long> cost) {
        ListTag list = new ListTag();
        if (cost != null) {
            for (Map.Entry<ItemResource, Long> entry : cost.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null || entry.getValue() <= 0L) {
                    continue;
                }
                CompoundTag item = new CompoundTag();
                item.put("resource", entry.getKey().toTag());
                item.putLong("amount", entry.getValue());
                list.add(item);
            }
        }
        tag.put(key, list);
    }

    static Map<ItemResource, Long> getCost(CompoundTag tag, String key) throws SettlementDataException {
        Map<ItemResource, Long> cost = new LinkedHashMap<>();
        if (!tag.contains(key, Tag.TAG_LIST)) {
            return Map.of();
        }
        ListTag list = tag.getList(key, Tag.TAG_COMPOUND);
        for (int index = 0; index < list.size(); index++) {
            CompoundTag item = list.getCompound(index);
            try {
                if (!item.contains("resource", Tag.TAG_COMPOUND)) {
                    throw new SettlementDataException("railway cost entry is missing its resource");
                }
                ItemResource resource = ItemResource.fromTag(item.getCompound("resource"));
                long amount = item.getLong("amount");
                if (amount <= 0L) {
                    throw new SettlementDataException("railway cost amount must be positive");
                }
                if (cost.putIfAbsent(resource, amount) != null) {
                    throw new SettlementDataException("duplicate railway cost resource: " + resource);
                }
            } catch (EconomyDataException e) {
                throw new SettlementDataException("invalid railway cost resource: " + e.getMessage(), e);
            }
        }
        return Map.copyOf(cost);
    }

    static void putDimension(CompoundTag tag, String key, ResourceKey<Level> dimension) {
        if (dimension != null) {
            tag.putString(key, dimension.location().toString());
        }
    }

    static ResourceKey<Level> getDimension(CompoundTag tag, String key) throws SettlementDataException {
        ResourceLocation id = ResourceLocation.tryParse(tag.getString(key));
        if (id == null) {
            throw new SettlementDataException("invalid railway dimension: " + tag.getString(key));
        }
        return ResourceKey.create(Registries.DIMENSION, id);
    }

    static void putUuid(CompoundTag tag, String key, java.util.UUID value) {
        if (value != null) {
            tag.putUUID(key, value);
        }
    }

    static java.util.UUID getUuid(CompoundTag tag, String key) {
        return tag.contains(key, Tag.TAG_INT_ARRAY) ? tag.getUUID(key) : null;
    }

    static String requireString(CompoundTag tag, String key) throws SettlementDataException {
        if (!tag.contains(key, Tag.TAG_STRING)) {
            throw new SettlementDataException("missing railway string field: " + key);
        }
        return tag.getString(key);
    }

    static int requireInt(CompoundTag tag, String key) throws SettlementDataException {
        if (!tag.contains(key, Tag.TAG_INT)) {
            throw new SettlementDataException("missing railway int field: " + key);
        }
        return tag.getInt(key);
    }

    static long requireLong(CompoundTag tag, String key) throws SettlementDataException {
        if (!tag.contains(key, Tag.TAG_LONG)) {
            throw new SettlementDataException("missing railway long field: " + key);
        }
        return tag.getLong(key);
    }
}

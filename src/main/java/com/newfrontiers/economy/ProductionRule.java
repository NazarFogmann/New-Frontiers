// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy;

import com.newfrontiers.settlement.ContentIds;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/** Immutable production or consumption rule bound to one settlement. */
public record ProductionRule(
        UUID settlementId,
        String id,
        Map<ItemResource, Long> inputs,
        Map<ItemResource, Long> outputs,
        int intervalTicks,
        boolean enabled) {

    public ProductionRule {
        Objects.requireNonNull(settlementId, "settlementId");
        id = ContentIds.normalize(id);
        inputs = copyQuantities(inputs);
        outputs = copyQuantities(outputs);
        if (inputs.isEmpty() && outputs.isEmpty()) {
            throw new IllegalArgumentException("a rule needs at least one input or output");
        }
        if (intervalTicks <= 0) {
            throw new IllegalArgumentException("intervalTicks must be positive");
        }
    }

    public ProductionRule withEnabled(boolean newEnabled) {
        return new ProductionRule(settlementId, id, inputs, outputs, intervalTicks, newEnabled);
    }

    public static List<ProductionRule> defaultsFor(UUID settlementId) {
        ItemResource wheat = ItemResource.parse("minecraft:wheat");
        ItemResource bread = ItemResource.parse("minecraft:bread");
        return List.of(
                new ProductionRule(settlementId, "newfrontiers:grain_to_bread",
                        Map.of(wheat, 3L), Map.of(bread, 1L), 200, true),
                new ProductionRule(settlementId, "newfrontiers:bread_consumption",
                        Map.of(bread, 1L), Map.of(), 400, true));
    }

    private static Map<ItemResource, Long> copyQuantities(Map<ItemResource, Long> source) {
        if (source == null || source.isEmpty()) {
            return Map.of();
        }
        Map<ItemResource, Long> copy = new LinkedHashMap<>();
        for (Map.Entry<ItemResource, Long> entry : source.entrySet()) {
            if (entry.getKey() == null) {
                throw new IllegalArgumentException("resource must not be null");
            }
            if (entry.getValue() == null || entry.getValue() <= 0L) {
                throw new IllegalArgumentException("rule quantities must be positive");
            }
            copy.put(entry.getKey(), entry.getValue());
        }
        return Collections.unmodifiableMap(copy);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("settlementId", settlementId);
        tag.putString("id", id);
        tag.put("inputs", quantitiesToTag(inputs));
        tag.put("outputs", quantitiesToTag(outputs));
        tag.putInt("intervalTicks", intervalTicks);
        tag.putBoolean("enabled", enabled);
        return tag;
    }

    public static ProductionRule fromTag(CompoundTag tag) throws EconomyDataException {
        if (tag == null) {
            throw new EconomyDataException("production rule is missing");
        }
        try {
            if (!tag.contains("settlementId", Tag.TAG_INT_ARRAY)) {
                throw new EconomyDataException("production rule settlement id is missing");
            }
            UUID settlementId = tag.getUUID("settlementId");
            String id = tag.getString("id");
            Map<ItemResource, Long> inputs = quantitiesFromTag(tag, "inputs");
            Map<ItemResource, Long> outputs = quantitiesFromTag(tag, "outputs");
            int interval = tag.getInt("intervalTicks");
            boolean enabled = !tag.contains("enabled") || tag.getBoolean("enabled");
            return new ProductionRule(settlementId, id, inputs, outputs, interval, enabled);
        } catch (EconomyDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new EconomyDataException("malformed production rule: " + e.getMessage(), e);
        }
    }

    private static ListTag quantitiesToTag(Map<ItemResource, Long> values) {
        ListTag list = new ListTag();
        for (Map.Entry<ItemResource, Long> entry : values.entrySet()) {
            CompoundTag item = new CompoundTag();
            item.put("resource", entry.getKey().toTag());
            item.putLong("amount", entry.getValue());
            list.add(item);
        }
        return list;
    }

    private static Map<ItemResource, Long> quantitiesFromTag(CompoundTag tag, String key) throws EconomyDataException {
        Map<ItemResource, Long> values = new LinkedHashMap<>();
        if (!tag.contains(key, Tag.TAG_LIST)) {
            return values;
        }
        ListTag list = tag.getList(key, Tag.TAG_COMPOUND);
        for (int index = 0; index < list.size(); index++) {
            CompoundTag item = list.getCompound(index);
            if (!item.contains("resource", Tag.TAG_COMPOUND)) {
                throw new EconomyDataException("rule quantity is missing its resource");
            }
            ItemResource resource = ItemResource.fromTag(item.getCompound("resource"));
            long amount = item.getLong("amount");
            if (amount <= 0L) {
                throw new EconomyDataException("rule quantity must be positive");
            }
            if (values.putIfAbsent(resource, amount) != null) {
                throw new EconomyDataException("duplicate rule resource: " + resource);
            }
        }
        return values;
    }

    @Override
    public String toString() {
        return "ProductionRule[" + id + " " + inputs + " -> " + outputs + " every " + intervalTicks + " ticks"
                + (enabled ? "" : " disabled") + "]";
    }
}

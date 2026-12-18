// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.persistence;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

public record SettlementMarketPriceState(
        UUID settlementId,
        Map<String, Double> priceAdjustments,
        long updatedTick) {

    public SettlementMarketPriceState {
        Objects.requireNonNull(settlementId, "settlementId");
        priceAdjustments = normalize(priceAdjustments);
        if (updatedTick < 0L) throw new IllegalArgumentException("updatedTick must not be negative");
    }

    private static Map<String, Double> normalize(Map<String, Double> source) {
        if (source == null || source.isEmpty()) return Map.of();
        Map<String, Double> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Double> e : source.entrySet()) {
            if (e.getKey() == null || e.getValue() == null) throw new IllegalArgumentException("price adjustment entries must not be null");
            copy.put(e.getKey(), e.getValue());
        }
        return Map.copyOf(copy);
    }
    private static Map<String, Double> convert(Map<?, ?> source) {
        if (source == null || source.isEmpty()) return Map.of();
        Map<String, Double> copy = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : source.entrySet()) {
            double val = e.getValue() instanceof Number n ? n.doubleValue() : Double.parseDouble(String.valueOf(e.getValue()));
            copy.put(String.valueOf(e.getKey()), val);
        }
        return Map.copyOf(copy);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("settlementId", settlementId);
        ListTag list = new ListTag();
        for (Map.Entry<String, Double> e : priceAdjustments.entrySet()) {
            CompoundTag entry = new CompoundTag();
            entry.putString("key", e.getKey());
            entry.putDouble("value", e.getValue());
            list.add(entry);
        }
        tag.put("priceAdjustments", list);
        tag.putLong("updatedTick", updatedTick);
        return tag;
    }

    public static SettlementMarketPriceState fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) throw new SettlementDataException("settlement market price state is missing");
        if (!tag.contains("settlementId", Tag.TAG_INT_ARRAY)) throw new SettlementDataException("market price settlement id missing");
        try {
            Map<String, Double> map = new LinkedHashMap<>();
            if (tag.get("priceAdjustments") instanceof ListTag list) {
                for (int i = 0; i < list.size(); i++) {
                    if (!(list.get(i) instanceof CompoundTag e)) throw new SettlementDataException("bad price entry");
                    String key = e.getString("key");
                    if (!e.contains("value", Tag.TAG_DOUBLE)) throw new SettlementDataException("bad price value");
                    if (map.putIfAbsent(key, e.getDouble("value")) != null) throw new SettlementDataException("duplicate price key");
                }
            } else if (tag.contains("priceAdjustments")) {
                throw new SettlementDataException("priceAdjustments has wrong type");
            }
            return new SettlementMarketPriceState(tag.getUUID("settlementId"), map, reqLong(tag, "updatedTick"));
        } catch (SettlementDataException e) { throw e; }
        catch (RuntimeException e) { throw new SettlementDataException("malformed settlement market price state: " + e.getMessage(), e); }
    }

    private static long reqLong(CompoundTag tag, String key) throws SettlementDataException {
        if (!tag.contains(key, Tag.TAG_LONG)) throw new SettlementDataException("missing long " + key);
        return tag.getLong(key);
    }
}

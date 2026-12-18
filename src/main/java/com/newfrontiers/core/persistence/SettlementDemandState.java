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

public record SettlementDemandState(
        UUID settlementId,
        Map<String, Integer> productionPriorities,
        List<String> shortageFlags,
        List<String> surplusFlags,
        long updatedTick) {

    public SettlementDemandState {
        Objects.requireNonNull(settlementId, "settlementId");
        productionPriorities = normalizeMap(productionPriorities);
        shortageFlags = normalizeList(shortageFlags);
        surplusFlags = normalizeList(surplusFlags);
        if (updatedTick < 0L) throw new IllegalArgumentException("updatedTick must not be negative");
    }

    private static Map<String, Integer> normalizeMap(Map<String, Integer> source) {
        if (source == null || source.isEmpty()) return Map.of();
        Map<String, Integer> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> e : source.entrySet()) {
            if (e.getKey() == null || e.getValue() == null) throw new IllegalArgumentException("demand map entries must not be null");
            if (e.getValue() < 0) throw new IllegalArgumentException("priority must not be negative");
            copy.put(e.getKey(), e.getValue());
        }
        return Map.copyOf(copy);
    }
    private static Map<String, Integer> convertMap(Map<?, ?> source) {
        if (source == null || source.isEmpty()) return Map.of();
        Map<String, Integer> copy = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : source.entrySet()) {
            String key = String.valueOf(e.getKey());
            int val = e.getValue() instanceof Number n ? n.intValue() : Integer.parseInt(String.valueOf(e.getValue()));
            if (val < 0) throw new IllegalArgumentException("priority must not be negative");
            copy.put(key, val);
        }
        return Map.copyOf(copy);
    }
    private static List<String> normalizeList(List<String> source) {
        if (source == null || source.isEmpty()) return List.of();
        List<String> copy = new ArrayList<>(source.size());
        for (String s : source) {
            if (s == null) throw new IllegalArgumentException("flag must not be null");
            copy.add(s.trim());
        }
        return List.copyOf(copy);
    }
    private static List<String> convertList(List<?> source) {
        if (source == null || source.isEmpty()) return List.of();
        List<String> copy = new ArrayList<>(source.size());
        for (Object o : source) {
            if (o == null) throw new IllegalArgumentException("flag must not be null");
            copy.add(String.valueOf(o).trim());
        }
        return List.copyOf(copy);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("settlementId", settlementId);
        ListTag priorities = new ListTag();
        for (Map.Entry<String, Integer> e : productionPriorities.entrySet()) {
            CompoundTag entry = new CompoundTag();
            entry.putString("key", e.getKey());
            entry.putInt("value", e.getValue());
            priorities.add(entry);
        }
        tag.put("productionPriorities", priorities);
        ListTag shortage = new ListTag();
        for (String s : shortageFlags) { CompoundTag e = new CompoundTag(); e.putString("value", s); shortage.add(e); }
        tag.put("shortageFlags", shortage);
        ListTag surplus = new ListTag();
        for (String s : surplusFlags) { CompoundTag e = new CompoundTag(); e.putString("value", s); surplus.add(e); }
        tag.put("surplusFlags", surplus);
        tag.putLong("updatedTick", updatedTick);
        return tag;
    }

    public static SettlementDemandState fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) throw new SettlementDataException("settlement demand state is missing");
        if (!tag.contains("settlementId", Tag.TAG_INT_ARRAY)) throw new SettlementDataException("demand settlement id missing");
        try {
            Map<String, Integer> priorities = new LinkedHashMap<>();
            if (tag.get("productionPriorities") instanceof ListTag list) {
                for (int i = 0; i < list.size(); i++) {
                    if (!(list.get(i) instanceof CompoundTag e)) throw new SettlementDataException("bad priority entry");
                    String key = e.getString("key");
                    if (key == null) throw new SettlementDataException("missing priority key");
                    if (priorities.putIfAbsent(key, e.getInt("value")) != null) throw new SettlementDataException("duplicate priority key");
                }
            } else if (tag.contains("productionPriorities")) {
                throw new SettlementDataException("productionPriorities has wrong type");
            }
            List<String> shortage = readStringList(tag, "shortageFlags");
            List<String> surplus = readStringList(tag, "surplusFlags");
            return new SettlementDemandState(tag.getUUID("settlementId"), priorities, shortage, surplus,
                    reqLong(tag, "updatedTick"));
        } catch (SettlementDataException e) { throw e; }
        catch (RuntimeException e) { throw new SettlementDataException("malformed settlement demand state: " + e.getMessage(), e); }
    }

    private static List<String> readStringList(CompoundTag tag, String key) throws SettlementDataException {
        if (!tag.contains(key)) return List.of();
        if (!(tag.get(key) instanceof ListTag list)) throw new SettlementDataException(key + " has wrong type");
        List<String> out = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            if (!(list.get(i) instanceof CompoundTag e) || !e.contains("value", Tag.TAG_STRING)) throw new SettlementDataException("bad flag entry");
            out.add(e.getString("value"));
        }
        return List.copyOf(out);
    }
    private static long reqLong(CompoundTag tag, String key) throws SettlementDataException {
        if (!tag.contains(key, Tag.TAG_LONG)) throw new SettlementDataException("missing long " + key);
        return tag.getLong(key);
    }
}

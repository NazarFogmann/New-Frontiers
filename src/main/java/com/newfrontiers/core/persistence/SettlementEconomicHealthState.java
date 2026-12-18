// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.persistence;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

public record SettlementEconomicHealthState(
        UUID settlementId,
        HealthState healthState,
        double score,
        long updatedTick,
        List<String> reasons) {

    public enum HealthState { EXCELLENT, HEALTHY, STABLE, WARNING, POOR, CRITICAL, COLLAPSED, UNKNOWN }
    public enum State { EXCELLENT, HEALTHY, STABLE, WARNING, POOR, CRITICAL, COLLAPSED, UNKNOWN }
    public enum Status { EXCELLENT, HEALTHY, STABLE, WARNING, POOR, CRITICAL, COLLAPSED, UNKNOWN }

    public SettlementEconomicHealthState {
        Objects.requireNonNull(settlementId, "settlementId");
        if (healthState == null) healthState = HealthState.UNKNOWN;
        if (score < 0.0) throw new IllegalArgumentException("score must not be negative");
        if (updatedTick < 0L) throw new IllegalArgumentException("updatedTick must not be negative");
        reasons = normalizeReasons(reasons);
    }

    public SettlementEconomicHealthState(UUID settlementId, State healthState, double score,
            long updatedTick, List<String> reasons) {
        this(settlementId, toHealthState(healthState), score, updatedTick, reasons);
    }
    public SettlementEconomicHealthState(UUID settlementId, Status healthState, double score,
            long updatedTick, List<String> reasons) {
        this(settlementId, toHealthState(healthState), score, updatedTick, reasons);
    }
    public SettlementEconomicHealthState(UUID settlementId, Object healthState, double score,
            long updatedTick, List<?> reasons) {
        this(settlementId, toHealthState(healthState), score, updatedTick, convertReasons(reasons));
    }
    public SettlementEconomicHealthState(UUID settlementId, Object healthState, int score,
            long updatedTick, List<?> reasons) {
        this(settlementId, toHealthState(healthState), (double) score, updatedTick, convertReasons(reasons));
    }

    private static HealthState toHealthState(Object value) {
        if (value == null) return HealthState.UNKNOWN;
        if (value instanceof HealthState h) return h;
        if (value instanceof State s) return HealthState.valueOf(s.name());
        if (value instanceof Status s) return HealthState.valueOf(s.name());
        try { return HealthState.valueOf(String.valueOf(value).trim().toUpperCase(java.util.Locale.ROOT)); }
        catch (IllegalArgumentException e) { return HealthState.UNKNOWN; }
    }

    private static List<String> normalizeReasons(List<String> source) {
        if (source == null || source.isEmpty()) return List.of();
        List<String> copy = new ArrayList<>(source.size());
        for (String s : source) {
            if (s == null) throw new IllegalArgumentException("reason must not be null");
            String t = s.trim();
            if (t.length() > 256) throw new IllegalArgumentException("reason too long");
            copy.add(t);
        }
        return List.copyOf(copy);
    }
    private static List<String> convertReasons(List<?> source) {
        if (source == null || source.isEmpty()) return List.of();
        List<String> copy = new ArrayList<>(source.size());
        for (Object o : source) {
            if (o == null) throw new IllegalArgumentException("reason must not be null");
            String t = String.valueOf(o).trim();
            if (t.length() > 256) throw new IllegalArgumentException("reason too long");
            copy.add(t);
        }
        return List.copyOf(copy);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("settlementId", settlementId);
        tag.putString("healthState", healthState.name());
        tag.putDouble("score", score);
        tag.putLong("updatedTick", updatedTick);
        ListTag list = new ListTag();
        for (String r : reasons) {
            CompoundTag e = new CompoundTag();
            e.putString("value", r);
            list.add(e);
        }
        tag.put("reasons", list);
        return tag;
    }

    public static SettlementEconomicHealthState fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) throw new SettlementDataException("settlement economic health state is missing");
        if (!tag.contains("settlementId", Tag.TAG_INT_ARRAY)) throw new SettlementDataException("economic health settlement id missing");
        try {
            HealthState state;
            try { state = HealthState.valueOf(reqString(tag, "healthState").trim().toUpperCase(java.util.Locale.ROOT)); }
            catch (IllegalArgumentException e) { throw new SettlementDataException("unknown economic health state"); }
            List<String> reasons = new ArrayList<>();
            if (tag.get("reasons") instanceof ListTag list) {
                for (int i = 0; i < list.size(); i++) {
                    if (!(list.get(i) instanceof CompoundTag e) || !e.contains("value", Tag.TAG_STRING)) throw new SettlementDataException("bad reason entry");
                    reasons.add(e.getString("value"));
                }
            } else if (tag.contains("reasons")) {
                throw new SettlementDataException("reasons has wrong type");
            }
            return new SettlementEconomicHealthState(tag.getUUID("settlementId"), state,
                    reqDouble(tag, "score"), reqLong(tag, "updatedTick"), reasons);
        } catch (SettlementDataException e) { throw e; }
        catch (RuntimeException e) { throw new SettlementDataException("malformed settlement economic health state: " + e.getMessage(), e); }
    }

    private static String reqString(CompoundTag tag, String key) throws SettlementDataException {
        if (!tag.contains(key, Tag.TAG_STRING)) throw new SettlementDataException("missing string " + key);
        return tag.getString(key);
    }
    private static double reqDouble(CompoundTag tag, String key) throws SettlementDataException {
        if (!tag.contains(key, Tag.TAG_DOUBLE)) throw new SettlementDataException("missing double " + key);
        return tag.getDouble(key);
    }
    private static long reqLong(CompoundTag tag, String key) throws SettlementDataException {
        if (!tag.contains(key, Tag.TAG_LONG)) throw new SettlementDataException("missing long " + key);
        return tag.getLong(key);
    }
}

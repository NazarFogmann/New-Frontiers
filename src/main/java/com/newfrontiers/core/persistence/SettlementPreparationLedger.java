// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.persistence;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Durable per-settlement preparation operation ledger.
 *
 * <p>Operation identity is {@code worldX|worldY|worldZ|targetBlockState}; revisions that repeat an
 * already completed or superseded operation never execute it again. The ledger is bounded and
 * serializes compactly as JSON for the compressed world-data payload.</p>
 */
public final class SettlementPreparationLedger {
    public static final int MAX_ENTRIES = 250_000;
    public static final int MAX_PROJECT_ID_LENGTH = 64;

    public enum Status {
        /** Planned by a durable preparation project but not yet reconciled as started. */
        PLANNED,
        /** Preparation project is active/resumable. */
        PENDING,
        /** Achieved directly (world already matched the target during reconciliation). */
        APPLIED,
        /** Executed by a completed preparation project. */
        COMPLETED,
        /** Preparation project failed or was cancelled; eligible for a later safe re-plan. */
        FAILED,
        /** Conflicting or legacy operation preserved without execution. */
        SUPERSEDED;

        public boolean satisfied() {
            return this == APPLIED || this == COMPLETED;
        }

        public boolean blocksRepeat() {
            return this == APPLIED || this == COMPLETED || this == SUPERSEDED;
        }
    }

    public record Entry(Status status, String projectId, int revision) {
        public Entry {
            status = status == null ? Status.PLANNED : status;
            projectId = projectId == null ? "" : projectId;
            if (projectId.length() > MAX_PROJECT_ID_LENGTH) {
                throw new IllegalArgumentException("preparation project id exceeds bound");
            }
            revision = Math.max(0, revision);
        }
    }

    private final LinkedHashMap<String, Entry> entries;

    public SettlementPreparationLedger() {
        this.entries = new LinkedHashMap<>();
    }

    public SettlementPreparationLedger(Map<String, Entry> source) {
        this.entries = new LinkedHashMap<>();
        if (source != null) {
            for (Map.Entry<String, Entry> e : source.entrySet()) {
                if (e.getKey() == null || e.getKey().isBlank() || e.getValue() == null) continue;
                entries.put(e.getKey(), e.getValue());
                if (entries.size() > MAX_ENTRIES) {
                    throw new IllegalArgumentException("preparation ledger exceeds bounded entry count");
                }
            }
        }
    }

    public static String key(int x, int y, int z, String targetState) {
        return x + "|" + y + "|" + z + "|" + (targetState == null ? "" : targetState);
    }

    public int size() {
        return entries.size();
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    public boolean hasCapacityFor(int additional) {
        return additional <= 0 || entries.size() + additional <= MAX_ENTRIES;
    }

    public long approximateJsonLength() {
        long total = 32;
        for (Map.Entry<String, Entry> e : entries.entrySet()) {
            total += e.getKey().length() + e.getValue().projectId().length() + 64L;
        }
        return total;
    }

    public Map<String, Entry> entries() {
        return Collections.unmodifiableMap(entries);
    }

    public Entry entry(String key) {
        return key == null ? null : entries.get(key);
    }

    public Status status(String key) {
        Entry entry = entry(key);
        return entry == null ? null : entry.status();
    }

    public boolean isSatisfied(String key) {
        Entry entry = entry(key);
        return entry != null && entry.status().satisfied();
    }

    public boolean blocksRepeat(String key) {
        Entry entry = entry(key);
        return entry != null && entry.status().blocksRepeat();
    }

    public boolean isSuperseded(String key) {
        Entry entry = entry(key);
        return entry != null && entry.status() == Status.SUPERSEDED;
    }

    /** Returns true when the entry was created or changed. */
    public boolean put(String key, Status status, String projectId, int revision) {
        if (key == null || key.isBlank()) return false;
        Entry next = new Entry(status, projectId, revision);
        Entry previous = entries.get(key);
        if (next.equals(previous)) return false;
        if (previous == null && entries.size() >= MAX_ENTRIES) {
            // Bounded ledger: evict only oldest superseded entries, never satisfied/active ones.
            String evict = null;
            for (Map.Entry<String, Entry> e : entries.entrySet()) {
                if (e.getValue().status() == Status.SUPERSEDED) { evict = e.getKey(); break; }
            }
            if (evict == null) return false;
            entries.remove(evict);
        }
        entries.put(key, next);
        return true;
    }

    public boolean recordProjectOutcome(String projectId, Status status) {
        if (projectId == null || projectId.isBlank() || status == null) return false;
        boolean changed = false;
        List<String> keys = new ArrayList<>();
        for (Map.Entry<String, Entry> e : entries.entrySet()) {
            if (projectId.equals(e.getValue().projectId()) && e.getValue().status() != status) {
                keys.add(e.getKey());
            }
        }
        for (String key : keys) {
            Entry current = entries.get(key);
            entries.put(key, new Entry(status, current.projectId(), current.revision()));
            changed = true;
        }
        return changed;
    }

    public String toJsonString() {
        JsonObject root = new JsonObject();
        root.addProperty("v", 1);
        JsonArray rows = new JsonArray();
        TreeMap<String, Entry> sorted = new TreeMap<>(entries);
        for (Map.Entry<String, Entry> e : sorted.entrySet()) {
            JsonArray row = new JsonArray();
            row.add(e.getKey());
            row.add(e.getValue().status().name());
            row.add(e.getValue().projectId());
            row.add(e.getValue().revision());
            rows.add(row);
        }
        root.add("e", rows);
        return root.toString();
    }

    public static SettlementPreparationLedger fromJson(String json) throws SettlementDataException {
        SettlementPreparationLedger ledger = new SettlementPreparationLedger();
        if (json == null || json.isBlank()) return ledger;
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            if (!root.has("v") || !root.get("v").isJsonPrimitive() || root.get("v").getAsInt() != 1) {
                throw new SettlementDataException("unsupported preparation ledger version");
            }
            if (!root.has("e") || !root.get("e").isJsonArray()) {
                throw new SettlementDataException("preparation ledger entries missing");
            }
            JsonArray rows = root.getAsJsonArray("e");
            if (rows.size() > MAX_ENTRIES) {
                throw new SettlementDataException("preparation ledger exceeds bounded entry count");
            }
            for (JsonElement element : rows) {
                if (!element.isJsonArray()) {
                    throw new SettlementDataException("malformed preparation ledger row (not an array)");
                }
                JsonArray row = element.getAsJsonArray();
                if (row.size() < 2) throw new SettlementDataException("malformed preparation ledger row");
                String key = row.get(0).getAsString();
                Status status = Status.valueOf(row.get(1).getAsString());
                String projectId = row.size() > 2 && !row.get(2).isJsonNull() ? row.get(2).getAsString() : "";
                int revision = row.size() > 3 && !row.get(3).isJsonNull() ? row.get(3).getAsInt() : 0;
                if (ledger.entries.containsKey(key)) {
                    throw new SettlementDataException("duplicate preparation operation in ledger");
                }
                ledger.entries.put(key, new Entry(status, projectId, revision));
            }
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed preparation ledger: " + e.getMessage(), e);
        }
        return ledger;
    }
}

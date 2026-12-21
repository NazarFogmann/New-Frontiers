// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.planning;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Durable immutable-revision blueprint archive + lifecycle record persisted in world data. */
public record CityBlueprintArchive(
        int archiveSchemaVersion,
        UUID settlementId,
        int currentRevision,
        Stage stage,
        String prepProjectId,
        boolean preparationComplete,
        boolean preparationAppliedOnce,
        String lastError,
        String updatedAt,
        int reconciliationCount,
        List<RevisionEntry> revisions) {

    public static final int ARCHIVE_SCHEMA_VERSION = 1;
    private static final int MAX_REVISIONS = 12;

    public enum Stage {
        PLANNED, VALIDATED, PREPARATION_PLANNED, PREPARING, PREPARED, BUILDING, POPULATED, INFEASIBLE, FAILED
    }

    public record RevisionEntry(int revision, String createdAt, String changeSummary,
            CityBlueprint blueprint, Map<String, String> diffFromPrevious) {
        public RevisionEntry {
            diffFromPrevious = diffFromPrevious == null ? Map.of()
                    : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(diffFromPrevious));
        }
    }

    public CityBlueprintArchive {
        archiveSchemaVersion = archiveSchemaVersion <= 0 ? ARCHIVE_SCHEMA_VERSION : archiveSchemaVersion;
        revisions = revisions == null ? List.of() : List.copyOf(revisions);
        stage = stage == null ? Stage.PLANNED : stage;
        prepProjectId = prepProjectId == null ? "" : prepProjectId;
        lastError = lastError == null ? "" : lastError;
        updatedAt = updatedAt == null ? "" : updatedAt;
    }

    public static CityBlueprintArchive empty(UUID settlementId) {
        return new CityBlueprintArchive(ARCHIVE_SCHEMA_VERSION, settlementId, 0, Stage.PLANNED,
                "", false, false, "", "", 0, List.of());
    }

    public static CityBlueprintArchive fromJson(String json) {
        JsonObject o = JsonParser.parseString(json).getAsJsonObject();
        UUID sid = parseUuid(str(o, "settlementId"));
        List<RevisionEntry> entries = new ArrayList<>();
        if (o.has("revisions") && o.get("revisions").isJsonArray()) {
            for (JsonElement e : o.getAsJsonArray("revisions")) {
                JsonObject r = e.getAsJsonObject();
                CityBlueprint bp = CityBlueprint.fromJson(r.getAsJsonObject("blueprint"));
                Map<String, String> diff = new LinkedHashMap<>();
                if (r.has("diffFromPrevious") && r.get("diffFromPrevious").isJsonObject()) {
                    r.getAsJsonObject("diffFromPrevious").entrySet()
                            .forEach(x -> diff.put(x.getKey(), x.getValue().getAsString()));
                }
                entries.add(new RevisionEntry(intOf(r, "revision"), str(r, "createdAt"),
                        str(r, "changeSummary"), bp, diff));
            }
        }
        Stage stage;
        try {
            stage = Stage.valueOf(str(o, "stage"));
        } catch (Exception e) {
            stage = Stage.PLANNED;
        }
        return new CityBlueprintArchive(intOf(o, "archiveSchemaVersion"), sid, intOf(o, "currentRevision"),
                stage, str(o, "prepProjectId"), boolOf(o, "preparationComplete"),
                boolOf(o, "preparationAppliedOnce"), str(o, "lastError"), str(o, "updatedAt"),
                intOf(o, "reconciliationCount"), entries);
    }

    public RevisionEntry currentEntry() {
        if (revisions.isEmpty()) return null;
        for (int i = revisions.size() - 1; i >= 0; i--) {
            if (revisions.get(i).revision() == currentRevision) return revisions.get(i);
        }
        return revisions.get(revisions.size() - 1);
    }

    public CityBlueprint currentBlueprint() {
        RevisionEntry entry = currentEntry();
        return entry == null ? null : entry.blueprint();
    }

    public CityBlueprintArchive addRevision(CityBlueprint blueprint, String changeSummary) {
        int nextRevision = currentRevision + 1;
        CityBlueprint previous = currentBlueprint();
        CityBlueprint stamped = blueprint.withRevision(nextRevision, blueprint.status(), System.currentTimeMillis());
        Map<String, String> diff = previous == null ? Map.of("revision", "initial blueprint")
                : diff(previous, stamped);
        List<RevisionEntry> next = new ArrayList<>(revisions);
        next.add(new RevisionEntry(nextRevision, Instant.now().toString(),
                changeSummary == null ? "generated blueprint revision" : changeSummary, stamped, diff));
        if (next.size() > MAX_REVISIONS) next = new ArrayList<>(next.subList(next.size() - MAX_REVISIONS, next.size()));
        Stage nextStage = stamped.validation() != null && stamped.validation().valid()
                ? (stamped.status().equals("INFEASIBLE") ? Stage.INFEASIBLE : Stage.PLANNED)
                : Stage.INFEASIBLE;
        return new CityBlueprintArchive(ARCHIVE_SCHEMA_VERSION, settlementId, nextRevision, nextStage,
                "", false, false, "", Instant.now().toString(), reconciliationCount, next);
    }

    /** Retains only the newest {@code keep} revisions, preserving archive lifecycle metadata. */
    public CityBlueprintArchive keepLatestRevisions(int keep) {
        int bounded = Math.max(1, Math.min(keep, revisions.size()));
        List<RevisionEntry> kept = revisions.size() <= bounded ? revisions
                : List.copyOf(revisions.subList(revisions.size() - bounded, revisions.size()));
        return new CityBlueprintArchive(archiveSchemaVersion, settlementId, currentRevision, stage,
                prepProjectId, preparationComplete, preparationAppliedOnce, lastError, updatedAt,
                reconciliationCount, kept);
    }

    public CityBlueprintArchive withLifecycle(Stage nextStage, String projectId, boolean prepComplete,
            boolean appliedOnce, String error, String updated) {
        return new CityBlueprintArchive(archiveSchemaVersion, settlementId, currentRevision, nextStage,
                projectId == null ? prepProjectId : projectId, prepComplete, appliedOnce,
                error == null ? "" : error, updated == null ? Instant.now().toString() : updated,
                reconciliationCount, revisions);
    }

    public CityBlueprintArchive reconciled(Stage nextStage, boolean prepComplete, boolean appliedOnce,
            String error, String updated) {
        return new CityBlueprintArchive(archiveSchemaVersion, settlementId, currentRevision, nextStage,
                prepProjectId, prepComplete, appliedOnce, error == null ? "" : error,
                updated == null ? Instant.now().toString() : updated, reconciliationCount + 1, revisions);
    }

    public static Map<String, String> diff(CityBlueprint previous, CityBlueprint next) {
        Map<String, String> d = new LinkedHashMap<>();
        if (previous == null) {
            d.put("revision", next == null ? "none" : "initial");
            return d;
        }
        if (next == null) {
            d.put("blueprint", "removed");
            return d;
        }
        addIfChanged(d, "seed", String.valueOf(previous.seed()), String.valueOf(next.seed()));
        addIfChanged(d, "configFingerprint", previous.configFingerprint(), next.configFingerprint());
        addIfChanged(d, "status", previous.status(), next.status());
        addIfChanged(d, "capacity", String.valueOf(previous.capacity()), String.valueOf(next.capacity()));
        addIfChanged(d, "envelope", previous.envelope() == null ? "" : previous.envelope().candidateId() + ":" + previous.envelope().area(),
                next.envelope() == null ? "" : next.envelope().candidateId() + ":" + next.envelope().area());
        addIfChanged(d, "plots", String.valueOf(previous.plots().size()), String.valueOf(next.plots().size()));
        addIfChanged(d, "productionPlots", String.valueOf(previous.productionPlots().size()), String.valueOf(next.productionPlots().size()));
        addIfChanged(d, "roadCells", previous.roads() == null ? "0" : String.valueOf(previous.roads().cellCount()),
                next.roads() == null ? "0" : String.valueOf(next.roads().cellCount()));
        addIfChanged(d, "wallLength", previous.perimeter() == null ? "0" : String.valueOf(previous.perimeter().wallLength()),
                next.perimeter() == null ? "0" : String.valueOf(next.perimeter().wallLength()));
        addIfChanged(d, "siteOps", previous.sitework() == null ? "0" : String.valueOf(previous.sitework().operations().size()),
                next.sitework() == null ? "0" : String.valueOf(next.sitework().operations().size()));
        addIfChanged(d, "score", previous.metrics() == null ? "" : String.valueOf(previous.metrics().score()),
                next.metrics() == null ? "" : String.valueOf(next.metrics().score()));
        if (d.isEmpty()) d.put("change", "geometry and metrics unchanged (metadata/lifecycle only)");
        return d;
    }

    private static void addIfChanged(Map<String, String> d, String key, String a, String b) {
        if (!java.util.Objects.equals(a, b)) d.put(key, a + " -> " + b);
    }

    public JsonObject toJson() {
        JsonObject o = new JsonObject();
        o.addProperty("archiveSchemaVersion", archiveSchemaVersion);
        o.addProperty("settlementId", settlementId == null ? "" : settlementId.toString());
        o.addProperty("currentRevision", currentRevision);
        o.addProperty("stage", stage.name());
        o.addProperty("prepProjectId", prepProjectId);
        o.addProperty("preparationComplete", preparationComplete);
        o.addProperty("preparationAppliedOnce", preparationAppliedOnce);
        o.addProperty("lastError", lastError);
        o.addProperty("updatedAt", updatedAt);
        o.addProperty("reconciliationCount", reconciliationCount);
        JsonArray revs = new JsonArray();
        for (RevisionEntry entry : revisions) {
            JsonObject r = new JsonObject();
            r.addProperty("revision", entry.revision());
            r.addProperty("createdAt", entry.createdAt());
            r.addProperty("changeSummary", entry.changeSummary());
            JsonObject diff = new JsonObject();
            if (entry.diffFromPrevious() != null) entry.diffFromPrevious().forEach(diff::addProperty);
            r.add("diffFromPrevious", diff);
            r.add("blueprint", entry.blueprint().toJson());
            revs.add(r);
        }
        o.add("revisions", revs);
        return o;
    }

    public String toJsonString() {
        return toJson().toString();
    }

    private static String str(JsonObject o, String key) {
        return o != null && o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : "";
    }
    private static int intOf(JsonObject o, String key) {
        return o != null && o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsInt() : 0;
    }
    private static boolean boolOf(JsonObject o, String key) {
        return o != null && o.has(key) && !o.get(key).isJsonNull() && o.get(key).getAsBoolean();
    }
    private static UUID parseUuid(String value) {
        try { return UUID.fromString(value); } catch (Exception e) { return new UUID(0, 0); }
    }
}

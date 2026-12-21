// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.bootstrap;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Durable world bootstrap job: global 9-slot settlement plan, creation, economy initialization,
 * preparation and development-start cursor. Persisted in {@code NewFrontiersWorldData} before any
 * world mutation so bootstrap is restart-resumable and idempotent.
 */
public final class WorldBootstrapJob {
    public static final int VERSION = 1;
    public static final int SLOT_COUNT = 9;
    public static final int FACTION_COUNT = 3;
    public static final int SETTLEMENTS_PER_FACTION = 3;
    public static final int GRID = 3;
    public static final String NEW_WORLD_UNION = "newfrontiers:new_world_union";
    public static final String EUROPEAN_COLONIAL_LEAGUE = "newfrontiers:european_colonial_league";
    public static final String EASTERN_PACT = "newfrontiers:eastern_pact";
    public static final List<String> CANONICAL_FACTIONS = List.of(
            NEW_WORLD_UNION, EUROPEAN_COLONIAL_LEAGUE, EASTERN_PACT);
    /** Canonical culture per faction (all are validated against PoliticalRegistry at preflight). */
    public static final Map<String, String> CANONICAL_CULTURES = Map.of(
            NEW_WORLD_UNION, "newfrontiers:north_american",
            EUROPEAN_COLONIAL_LEAGUE, "newfrontiers:european",
            EASTERN_PACT, "newfrontiers:chinese");
    public static final Map<String, String> FACTION_NAMES = Map.of(
            NEW_WORLD_UNION, "New World Union",
            EUROPEAN_COLONIAL_LEAGUE, "European Colonial League",
            EASTERN_PACT, "Eastern Pact");

    public enum Phase {
        PREFLIGHT,
        PLANNING,
        PLAN_VALIDATED,
        CREATING_SETTLEMENTS,
        INITIALIZING_ECONOMIES,
        PREPARING_SETTLEMENTS,
        STARTING_DEVELOPMENT,
        COMPLETED,
        FAILED;

        public boolean terminal() {
            return this == COMPLETED || this == FAILED;
        }

        public boolean active() {
            return !terminal();
        }
    }

    public static final class Slot {
        public int index;
        public int row;
        public int col;
        public String factionId = "";
        public String cultureId = "";
        public String name = "";
        public int centerX;
        public int centerZ;
        public boolean planned;
        public boolean accepted;
        public int anchorX;
        public int anchorY;
        public int anchorZ;
        public int envelopeMinX;
        public int envelopeMaxX;
        public int envelopeMinZ;
        public int envelopeMaxZ;
        public String planHash = "";
        public int attempts;
        public String settlementId = "";
        public int archiveRevision;
        public boolean created;
        public boolean economyInitialized;
        public boolean testProvisioned;
        public int prepAttempts;
        public boolean prepComplete;
        public boolean developmentStarted;
        public String error = "";

        public JsonObject toJson() {
            JsonObject o = new JsonObject();
            o.addProperty("index", index);
            o.addProperty("row", row);
            o.addProperty("col", col);
            o.addProperty("factionId", bound(factionId, 128));
            o.addProperty("cultureId", bound(cultureId, 128));
            o.addProperty("name", bound(name, 128));
            o.addProperty("centerX", centerX);
            o.addProperty("centerZ", centerZ);
            o.addProperty("planned", planned);
            o.addProperty("accepted", accepted);
            o.addProperty("anchorX", anchorX);
            o.addProperty("anchorY", anchorY);
            o.addProperty("anchorZ", anchorZ);
            o.addProperty("envelopeMinX", envelopeMinX);
            o.addProperty("envelopeMaxX", envelopeMaxX);
            o.addProperty("envelopeMinZ", envelopeMinZ);
            o.addProperty("envelopeMaxZ", envelopeMaxZ);
            o.addProperty("planHash", bound(planHash, 128));
            o.addProperty("attempts", attempts);
            o.addProperty("settlementId", bound(settlementId, 64));
            o.addProperty("archiveRevision", archiveRevision);
            o.addProperty("created", created);
            o.addProperty("economyInitialized", economyInitialized);
            o.addProperty("testProvisioned", testProvisioned);
            o.addProperty("prepAttempts", prepAttempts);
            o.addProperty("prepComplete", prepComplete);
            o.addProperty("developmentStarted", developmentStarted);
            o.addProperty("error", bound(error, 512));
            return o;
        }

        public static Slot fromJson(JsonObject o) {
            Slot s = new Slot();
            s.index = intOf(o, "index", 0);
            s.row = intOf(o, "row", 0);
            s.col = intOf(o, "col", 0);
            s.factionId = boundedString(o, "factionId", 128);
            s.cultureId = boundedString(o, "cultureId", 128);
            s.name = boundedString(o, "name", 128);
            s.centerX = intOf(o, "centerX", 0);
            s.centerZ = intOf(o, "centerZ", 0);
            s.planned = boolOf(o, "planned", false);
            s.accepted = boolOf(o, "accepted", false);
            s.anchorX = intOf(o, "anchorX", 0);
            s.anchorY = intOf(o, "anchorY", 0);
            s.anchorZ = intOf(o, "anchorZ", 0);
            s.envelopeMinX = intOf(o, "envelopeMinX", 0);
            s.envelopeMaxX = intOf(o, "envelopeMaxX", 0);
            s.envelopeMinZ = intOf(o, "envelopeMinZ", 0);
            s.envelopeMaxZ = intOf(o, "envelopeMaxZ", 0);
            s.planHash = boundedString(o, "planHash", 128);
            s.attempts = intOf(o, "attempts", 0);
            s.settlementId = boundedString(o, "settlementId", 64);
            s.archiveRevision = intOf(o, "archiveRevision", 0);
            s.created = boolOf(o, "created", false);
            s.economyInitialized = boolOf(o, "economyInitialized", false);
            s.testProvisioned = boolOf(o, "testProvisioned", false);
            s.prepAttempts = intOf(o, "prepAttempts", 0);
            s.prepComplete = boolOf(o, "prepComplete", false);
            s.developmentStarted = boolOf(o, "developmentStarted", false);
            s.error = boundedString(o, "error", 512);
            return s;
        }
    }

    public int version = VERSION;
    public Phase phase = Phase.PREFLIGHT;
    public String message = "";
    public long worldSeed;
    public String configFingerprint = "";
    public int regionSize = 5000;
    public int spacing = 750;
    public int centerX;
    public int centerZ;
    public int edgeMargin = 350;
    public int currentSlot;
    public int candidateCursor;
    public long startedTick;
    public long updatedTick;
    public List<Slot> slots = new ArrayList<>();

    public static WorldBootstrapJob newJob(long worldSeed, int regionSize, int spacing,
            int centerX, int centerZ, int edgeMargin, long tick) {
        WorldBootstrapJob job = new WorldBootstrapJob();
        job.worldSeed = worldSeed;
        job.regionSize = regionSize;
        job.spacing = spacing;
        job.centerX = centerX;
        job.centerZ = centerZ;
        job.edgeMargin = edgeMargin;
        job.startedTick = tick;
        job.updatedTick = tick;
        job.phase = Phase.PREFLIGHT;
        job.slots = buildSlots();
        job.configFingerprint = job.computeConfigFingerprint();
        return job;
    }

    /** Deterministic 3x3 Latin-square faction assignment: every row/column has each faction once. */
    public static List<Slot> buildSlots() {
        List<Slot> out = new ArrayList<>(SLOT_COUNT);
        int[][] latin = {{0, 1, 2}, {1, 2, 0}, {2, 0, 1}};
        int index = 0;
        for (int row = 0; row < GRID; row++) {
            for (int col = 0; col < GRID; col++) {
                Slot slot = new Slot();
                slot.index = index;
                slot.row = row;
                slot.col = col;
                String faction = CANONICAL_FACTIONS.get(latin[row][col]);
                slot.factionId = faction;
                slot.cultureId = CANONICAL_CULTURES.get(faction);
                slot.name = FACTION_NAMES.get(faction) + " " + (settlementOrdinal(latin[row][col], row, col));
                out.add(slot);
                index++;
            }
        }
        return out;
    }

    private static int settlementOrdinal(int factionIndex, int row, int col) {
        return ((row * GRID + col) / GRID) + 1;
    }

    public String computeConfigFingerprint() {
        return "v" + VERSION + "|seed=" + worldSeed + "|region=" + regionSize + "|spacing=" + spacing
                + "|center=" + centerX + "," + centerZ + "|margin=" + edgeMargin;
    }

    public int countPlanned() {
        int n = 0;
        for (Slot s : slots) if (s.planned && s.accepted) n++;
        return n;
    }

    public int countCreated() {
        int n = 0;
        for (Slot s : slots) if (s.created) n++;
        return n;
    }

    public int countEconomyInitialized() {
        int n = 0;
        for (Slot s : slots) if (s.economyInitialized) n++;
        return n;
    }

    public int countPrepared() {
        int n = 0;
        for (Slot s : slots) if (s.prepComplete) n++;
        return n;
    }

    public int countDevelopmentStarted() {
        int n = 0;
        for (Slot s : slots) if (s.developmentStarted) n++;
        return n;
    }

    private static String bound(String value, int max) {
        if (value == null) return "";
        return value.length() <= max ? value : value.substring(0, max);
    }
    public String toJsonString() {
        JsonObject o = new JsonObject();
        o.addProperty("version", version);
        o.addProperty("phase", phase.name());
        o.addProperty("message", bound(message, 1024));
        o.addProperty("worldSeed", worldSeed);
        o.addProperty("configFingerprint", bound(configFingerprint, 256));
        o.addProperty("regionSize", regionSize);
        o.addProperty("spacing", spacing);
        o.addProperty("centerX", centerX);
        o.addProperty("centerZ", centerZ);
        o.addProperty("edgeMargin", edgeMargin);
        o.addProperty("currentSlot", currentSlot);
        o.addProperty("candidateCursor", candidateCursor);
        o.addProperty("startedTick", startedTick);
        o.addProperty("updatedTick", updatedTick);
        JsonArray array = new JsonArray();
        for (Slot slot : slots) array.add(slot.toJson());
        o.add("slots", array);
        return o.toString();
    }

    public static WorldBootstrapJob fromJson(String json) {
        if (json == null || json.isBlank()) throw new IllegalArgumentException("bootstrap job json is empty");
        JsonObject o = JsonParser.parseString(json).getAsJsonObject();
        int version = intOf(o, "version", 0);
        if (version != VERSION) throw new IllegalArgumentException("unsupported bootstrap job version " + version);
        WorldBootstrapJob job = new WorldBootstrapJob();
        job.version = version;
        try {
            job.phase = Phase.valueOf(requiredString(o, "phase"));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("invalid bootstrap phase", e);
        }
        job.message = boundedString(o, "message", 1024);
        job.worldSeed = longOf(o, "worldSeed");
        job.configFingerprint = boundedString(o, "configFingerprint", 256);
        job.regionSize = intOf(o, "regionSize", 0);
        job.spacing = intOf(o, "spacing", 0);
        job.centerX = intOf(o, "centerX", 0);
        job.centerZ = intOf(o, "centerZ", 0);
        job.edgeMargin = intOf(o, "edgeMargin", 0);
        job.currentSlot = Math.max(0, intOf(o, "currentSlot", 0));
        job.candidateCursor = Math.max(0, intOf(o, "candidateCursor", 0));
        job.startedTick = longOf(o, "startedTick");
        job.updatedTick = longOf(o, "updatedTick");
        JsonArray array = o.getAsJsonArray("slots");
        if (array == null) throw new IllegalArgumentException("bootstrap slots missing");
        if (array.size() > SLOT_COUNT) throw new IllegalArgumentException("bootstrap job exceeds bounded slot count");
        for (JsonElement e : array) {
            if (!e.isJsonObject()) throw new IllegalArgumentException("malformed bootstrap slot");
            job.slots.add(Slot.fromJson(e.getAsJsonObject()));
        }
        return job;
    }

    private static String requiredString(JsonObject o, String key) {
        if (!o.has(key) || !o.get(key).isJsonPrimitive()) throw new IllegalArgumentException("missing " + key);
        return o.get(key).getAsString();
    }

    private static String boundedString(JsonObject o, String key, int max) {
        if (!o.has(key) || o.get(key).isJsonNull()) return "";
        String value = o.get(key).getAsString();
        if (value.length() > max) throw new IllegalArgumentException(key + " exceeds bound");
        return value;
    }

    private static int intOf(JsonObject o, String key, int fallback) {
        return o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsInt() : fallback;
    }

    private static long longOf(JsonObject o, String key) {
        if (!o.has(key) || !o.get(key).isJsonPrimitive()) throw new IllegalArgumentException("missing " + key);
        return o.get(key).getAsLong();
    }

    private static boolean boolOf(JsonObject o, String key, boolean fallback) {
        return o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsBoolean() : fallback;
    }
}

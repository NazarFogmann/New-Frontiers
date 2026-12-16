// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.newfrontiers.NewFrontiers;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Versioned, data-driven rolling-stock catalog.
 *
 * <p>The bundled JSON resource is the production source of truth. A built-in copy is used only when
 * the resource is absent so a packaging mistake cannot break autonomous construction. All presets
 * are validated before use: ids are canonical, geometry is bounded, every carriage is glued, every
 * train starts with exactly one locomotive and every referenced carriage exists.</p>
 */
public final class RailwayRollingStockCatalog {
    public static final int CURRENT_VERSION = 1;
    public static final String RESOURCE = "/data/newfrontiers/railway/rolling_stock.json";

    private final int version;
    private final String defaultTrainPreset;
    private final Map<String, RailwayCarriagePreset> carriages;
    private final Map<String, RailwayTrainPreset> trains;

    private RailwayRollingStockCatalog(int version, String defaultTrainPreset,
            Map<String, RailwayCarriagePreset> carriages, Map<String, RailwayTrainPreset> trains) {
        if (version <= 0 || version > 1000) {
            throw new IllegalArgumentException("rolling stock catalog version is invalid");
        }
        if (carriages == null || carriages.isEmpty()) {
            throw new IllegalArgumentException("rolling stock catalog has no carriages");
        }
        if (trains == null || trains.isEmpty()) {
            throw new IllegalArgumentException("rolling stock catalog has no train presets");
        }
        this.version = version;
        this.defaultTrainPreset = RailwayPresetIds.requireId(defaultTrainPreset, "default train preset");
        this.carriages = Map.copyOf(carriages);
        this.trains = Map.copyOf(trains);
        if (!this.trains.containsKey(this.defaultTrainPreset)) {
            throw new IllegalArgumentException("default train preset is missing: " + this.defaultTrainPreset);
        }
        for (RailwayTrainPreset train : this.trains.values()) {
            for (String carriageId : train.carriages()) {
                if (!this.carriages.containsKey(carriageId)) {
                    throw new IllegalArgumentException("train preset " + train.id()
                            + " references unknown carriage " + carriageId);
                }
            }
            RailwayCarriagePreset first = this.carriages.get(train.carriages().getFirst());
            if (first.kind() != RailwayCarriagePreset.Kind.LOCOMOTIVE) {
                throw new IllegalArgumentException("train preset " + train.id()
                        + " must start with a locomotive");
            }
            long locomotives = train.carriages().stream()
                    .map(this.carriages::get)
                    .filter(carriage -> carriage.kind() == RailwayCarriagePreset.Kind.LOCOMOTIVE)
                    .count();
            if (locomotives != 1) {
                throw new IllegalArgumentException("train preset " + train.id()
                        + " must contain exactly one locomotive");
            }
            if (!first.hasConductorBlock()) {
                throw new IllegalArgumentException("locomotive " + first.id()
                        + " has no blaze burner conductor");
            }
        }
    }

    /** Loads the bundled JSON resource, falling back to the built-in copy when it is unavailable. */
    public static RailwayRollingStockCatalog loadBundled() {
        try (InputStream stream = RailwayRollingStockCatalog.class.getResourceAsStream(RESOURCE)) {
            if (stream != null) {
                return fromJson(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            }
        } catch (Exception e) {
            NewFrontiers.LOGGER.warn("Could not load bundled rolling-stock presets; using built-in copy: {}",
                    e.getMessage());
        }
        return defaults();
    }

    public static RailwayRollingStockCatalog defaults() {
        return fromJson(DEFAULT_JSON);
    }

    public static RailwayRollingStockCatalog fromJson(String json) {
        if (json == null || json.isBlank()) {
            throw new IllegalArgumentException("rolling stock catalog JSON is empty");
        }
        try {
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            int version = requireInt(root, "version");
            String defaultTrain = requireString(root, "default_train");
            Map<String, RailwayCarriagePreset> carriages = new LinkedHashMap<>();
            for (JsonElement element : requireArray(root, "carriages")) {
                RailwayCarriagePreset carriage = parseCarriage(element.getAsJsonObject());
                if (carriages.putIfAbsent(carriage.id(), carriage) != null) {
                    throw new IllegalArgumentException("duplicate carriage preset id: " + carriage.id());
                }
            }
            Map<String, RailwayTrainPreset> trains = new LinkedHashMap<>();
            for (JsonElement element : requireArray(root, "trains")) {
                RailwayTrainPreset train = parseTrain(element.getAsJsonObject());
                if (trains.putIfAbsent(train.id(), train) != null) {
                    throw new IllegalArgumentException("duplicate train preset id: " + train.id());
                }
            }
            return new RailwayRollingStockCatalog(version, defaultTrain, carriages, trains);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("malformed rolling stock preset JSON: " + e.getMessage(), e);
        }
    }

    private static RailwayCarriagePreset parseCarriage(JsonObject object) {
        String id = requireString(object, "id");
        int version = requireInt(object, "version");
        RailwayCarriagePreset.Kind kind = RailwayCarriagePreset.Kind.parse(
                requireString(object, "kind"));
        int length = requireInt(object, "length");
        int gapAfter = object.has("gap_after") ? requireInt(object, "gap_after") : 0;
        boolean requiresConductor = object.has("requires_conductor")
                && object.get("requires_conductor").getAsBoolean();
        List<RailwayCarriagePreset.BlockPlacement> blocks = new ArrayList<>();
        for (JsonElement element : requireArray(object, "blocks")) {
            JsonObject block = element.getAsJsonObject();
            blocks.add(new RailwayCarriagePreset.BlockPlacement(
                    requireInt(block, "forward"), requireInt(block, "up"),
                    requireString(block, "state")));
        }
        List<RailwayCarriagePreset.GlueSpan> glue = new ArrayList<>();
        for (JsonElement element : requireArray(object, "glue")) {
            JsonObject span = element.getAsJsonObject();
            glue.add(new RailwayCarriagePreset.GlueSpan(
                    requireInt(span, "from_forward"), requireInt(span, "to_forward")));
        }
        return new RailwayCarriagePreset(id, version, kind, length, gapAfter, requiresConductor,
                blocks, glue);
    }

    private static RailwayTrainPreset parseTrain(JsonObject object) {
        String id = requireString(object, "id");
        int version = requireInt(object, "version");
        List<String> carriages = new ArrayList<>();
        for (JsonElement element : requireArray(object, "carriages")) {
            carriages.add(element.getAsString());
        }
        return new RailwayTrainPreset(id, version, carriages);
    }

    private static JsonArray requireArray(JsonObject object, String name) {
        JsonElement element = object.get(name);
        if (element == null || !element.isJsonArray()) {
            throw new IllegalArgumentException("catalog field is not an array: " + name);
        }
        return element.getAsJsonArray();
    }

    private static String requireString(JsonObject object, String name) {
        JsonElement element = object.get(name);
        if (element == null || !element.isJsonPrimitive()) {
            throw new IllegalArgumentException("catalog field is missing: " + name);
        }
        return element.getAsString();
    }

    private static int requireInt(JsonObject object, String name) {
        JsonElement element = object.get(name);
        if (element == null || !element.isJsonPrimitive()) {
            throw new IllegalArgumentException("catalog field is missing: " + name);
        }
        return element.getAsInt();
    }

    public int version() {
        return version;
    }

    public String defaultTrainPreset() {
        return defaultTrainPreset;
    }

    public RailwayTrainPreset train(String id) {
        RailwayTrainPreset preset = trains.get(id);
        if (preset == null) {
            throw new IllegalArgumentException("unknown train preset: " + id);
        }
        return preset;
    }

    public RailwayCarriagePreset carriage(String id) {
        RailwayCarriagePreset preset = carriages.get(id);
        if (preset == null) {
            throw new IllegalArgumentException("unknown carriage preset: " + id);
        }
        return preset;
    }

    public Optional<RailwayTrainPreset> optionalTrain(String id) {
        return Optional.ofNullable(trains.get(id));
    }

    public List<RailwayCarriagePreset> carriages() {
        return List.copyOf(carriages.values());
    }

    public List<RailwayTrainPreset> trains() {
        return List.copyOf(trains.values());
    }

    /**
     * Number of track positions needed from (and including) the assembly station's own track
     * position to the last block of the last carriage.
     */
    public int totalPathLength(RailwayTrainPreset preset) {
        int start = 1;
        int end = 0;
        for (String carriageId : preset.carriages()) {
            RailwayCarriagePreset carriage = carriage(carriageId);
            end = start + carriage.lastForwardOffset();
            start = end + carriage.gapAfter() + 1;
        }
        return end + 1;
    }

    private static final String DEFAULT_JSON = """
            {
              "version": 1,
              "default_train": "newfrontiers:locomotive_only",
              "carriages": [
                {
                  "id": "newfrontiers:locomotive",
                  "version": 1,
                  "kind": "LOCOMOTIVE",
                  "length": 6,
                  "gap_after": 2,
                  "requires_conductor": true,
                  "blocks": [
                    {"forward": 0, "up": 1, "state": "create:small_bogey[axis=x,waterlogged=false]"},
                    {"forward": 1, "up": 1, "state": "minecraft:barrel[facing=up]"},
                    {"forward": 2, "up": 1, "state": "create:controls[facing=east,open=false,virtual=false,waterlogged=false]"},
                    {"forward": 3, "up": 1, "state": "create:blaze_burner[facing=west,blaze=kindled]"},
                    {"forward": 4, "up": 1, "state": "create:controls[facing=west,open=false,virtual=false,waterlogged=false]"},
                    {"forward": 5, "up": 1, "state": "create:small_bogey[axis=x,waterlogged=false]"}
                  ],
                  "glue": [{"from_forward": 0, "to_forward": 5}]
                },
                {
                  "id": "newfrontiers:boxcar",
                  "version": 1,
                  "kind": "FREIGHT",
                  "length": 6,
                  "gap_after": 2,
                  "blocks": [
                    {"forward": 0, "up": 1, "state": "create:small_bogey[axis=x,waterlogged=false]"},
                    {"forward": 1, "up": 1, "state": "create:railway_casing"},
                    {"forward": 2, "up": 1, "state": "minecraft:barrel[facing=up]"},
                    {"forward": 3, "up": 1, "state": "minecraft:barrel[facing=up]"},
                    {"forward": 4, "up": 1, "state": "create:railway_casing"},
                    {"forward": 5, "up": 1, "state": "create:small_bogey[axis=x,waterlogged=false]"}
                  ],
                  "glue": [{"from_forward": 0, "to_forward": 5}]
                },
                {
                  "id": "newfrontiers:tanker",
                  "version": 1,
                  "kind": "TANKER",
                  "length": 6,
                  "gap_after": 2,
                  "blocks": [
                    {"forward": 0, "up": 1, "state": "create:small_bogey[axis=x,waterlogged=false]"},
                    {"forward": 1, "up": 1, "state": "create:railway_casing"},
                    {"forward": 2, "up": 1, "state": "create:fluid_tank"},
                    {"forward": 3, "up": 1, "state": "create:fluid_tank"},
                    {"forward": 4, "up": 1, "state": "create:railway_casing"},
                    {"forward": 5, "up": 1, "state": "create:small_bogey[axis=x,waterlogged=false]"}
                  ],
                  "glue": [{"from_forward": 0, "to_forward": 5}]
                },
                {
                  "id": "newfrontiers:one_way_locomotive",
                  "version": 1,
                  "kind": "LOCOMOTIVE",
                  "length": 6,
                  "gap_after": 2,
                  "requires_conductor": true,
                  "blocks": [
                    {"forward": 0, "up": 1, "state": "create:small_bogey[axis=x,waterlogged=false]"},
                    {"forward": 1, "up": 1, "state": "minecraft:barrel[facing=up]"},
                    {"forward": 2, "up": 1, "state": "create:controls[facing=east,open=false,virtual=false,waterlogged=false]"},
                    {"forward": 3, "up": 1, "state": "create:blaze_burner[facing=west,blaze=kindled]"},
                    {"forward": 4, "up": 1, "state": "create:railway_casing"},
                    {"forward": 5, "up": 1, "state": "create:small_bogey[axis=x,waterlogged=false]"}
                  ],
                  "glue": [{"from_forward": 0, "to_forward": 5}]
                }
              ],
              "trains": [
                {"id": "newfrontiers:locomotive_only", "version": 1,
                 "carriages": ["newfrontiers:locomotive"]},
                {"id": "newfrontiers:light_freight", "version": 1,
                 "carriages": ["newfrontiers:locomotive", "newfrontiers:boxcar"]},
                {"id": "newfrontiers:one_way_freight", "version": 1,
                 "carriages": ["newfrontiers:one_way_locomotive", "newfrontiers:boxcar"]},
                {"id": "newfrontiers:standard_freight", "version": 1,
                 "carriages": ["newfrontiers:locomotive", "newfrontiers:boxcar", "newfrontiers:tanker"]}
              ]
            }
            """;
}

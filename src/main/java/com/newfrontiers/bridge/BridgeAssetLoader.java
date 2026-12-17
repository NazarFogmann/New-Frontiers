// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.bridge;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.newfrontiers.NewFrontiers;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;

/** Loads and validates original New Frontiers bridge asset JSON definitions. */
public final class BridgeAssetLoader {
    public static final int MAX_DEFINITIONS = 32;
    private static final List<String> BUNDLED_IDS = List.of(
            "suspension_timber", "suspension_masonry", "suspension_iron");

    private BridgeAssetLoader() {
    }

    public static BridgeAssetRegistry load(ResourceManager resources) {
        Map<ResourceLocation, BridgeAssetDefinition> definitions = new LinkedHashMap<>();
        List<String> diagnostics = new ArrayList<>();
        Map<ResourceLocation, Resource> listed = resources.listResources("bridges",
                id -> id.getNamespace().equals(NewFrontiers.MODID) && id.getPath().endsWith(".json"));
        for (Map.Entry<ResourceLocation, Resource> entry : listed.entrySet()) {
            try (Reader reader = entry.getValue().openAsReader()) {
                BridgeAssetDefinition definition = parse(JsonParser.parseReader(reader).getAsJsonObject());
                if (definitions.size() >= MAX_DEFINITIONS) {
                    diagnostics.add("bridge definition limit reached at " + entry.getKey());
                    break;
                }
                if (definitions.putIfAbsent(definition.id(), definition) != null) {
                    diagnostics.add("duplicate bridge asset id " + definition.id());
                }
            } catch (Exception e) {
                diagnostics.add("could not parse bridge asset " + entry.getKey() + ": " + e.getMessage());
            }
        }
        return new BridgeAssetRegistry(definitions, diagnostics);
    }

    /** Loads the bundled classpath assets for unit tests and pre-reload builders. */
    public static BridgeAssetRegistry loadBundled() {
        Map<ResourceLocation, BridgeAssetDefinition> definitions = new LinkedHashMap<>();
        List<String> diagnostics = new ArrayList<>();
        for (String name : BUNDLED_IDS) {
            String path = "/data/newfrontiers/bridges/" + name + ".json";
            try (var stream = BridgeAssetLoader.class.getResourceAsStream(path)) {
                if (stream == null) {
                    diagnostics.add("missing bundled bridge asset " + path);
                    continue;
                }
                try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                    BridgeAssetDefinition definition = parse(JsonParser.parseReader(reader).getAsJsonObject());
                    definitions.put(definition.id(), definition);
                }
            } catch (Exception e) {
                diagnostics.add("could not parse bundled bridge asset " + path + ": " + e.getMessage());
            }
        }
        if (definitions.isEmpty()) {
            BridgeAssetDefinition fallback = defaultTimber();
            definitions.put(fallback.id(), fallback);
            diagnostics.add("bundled bridge assets unavailable; installed built-in timber fallback");
        }
        return new BridgeAssetRegistry(definitions, diagnostics);
    }

    public static BridgeAssetDefinition parse(JsonObject json) {
        if (json == null) throw new IllegalArgumentException("bridge asset json is missing");
        JsonObject palette = object(json, "palette");
        JsonObject parameters = object(json, "parameters");
        return new BridgeAssetDefinition(
                ResourceLocation.parse(required(json, "id")),
                required(json, "display_name"),
                optional(json, "description", ""),
                optional(json, "source", "Original New Frontiers bridge asset"),
                optional(json, "license", "CC-BY-SA-4.0"),
                required(palette, "deck"),
                required(palette, "deck_edge"),
                required(palette, "deck_stair"),
                required(palette, "railing"),
                required(palette, "tower"),
                required(palette, "tower_cap"),
                required(palette, "beam"),
                required(palette, "cable"),
                required(palette, "hanger"),
                required(palette, "foundation"),
                required(palette, "anchor"),
                required(palette, "light"),
                integer(parameters, "deck_width"),
                integer(parameters, "tower_height"),
                integer(parameters, "railing_height"),
                integer(parameters, "cable_sag"),
                integer(parameters, "hanger_spacing"),
                integer(parameters, "min_span"),
                integer(parameters, "max_span"),
                integer(parameters, "max_foundation_depth"));
    }

    private static JsonObject object(JsonObject parent, String key) {
        JsonElement element = parent.get(key);
        if (element == null || !element.isJsonObject()) {
            throw new IllegalArgumentException(key + " object is required");
        }
        return element.getAsJsonObject();
    }

    private static String required(JsonObject object, String key) {
        if (!object.has(key) || !object.get(key).isJsonPrimitive()) {
            throw new IllegalArgumentException(key + " is required");
        }
        return object.get(key).getAsString();
    }

    private static String optional(JsonObject object, String key, String fallback) {
        return object.has(key) && object.get(key).isJsonPrimitive() ? object.get(key).getAsString() : fallback;
    }

    private static int integer(JsonObject object, String key) {
        if (!object.has(key) || !object.get(key).isJsonPrimitive()) {
            throw new IllegalArgumentException(key + " is required");
        }
        return object.get(key).getAsInt();
    }

    private static BridgeAssetDefinition defaultTimber() {
        return new BridgeAssetDefinition(ResourceLocation.parse("newfrontiers:suspension_timber"),
                "Timber Suspension Bridge", "Built-in fallback timber suspension asset",
                "Original New Frontiers pre-2.8 bridge asset", "CC-BY-SA-4.0",
                "minecraft:spruce_planks", "minecraft:dark_oak_planks", "minecraft:spruce_stairs",
                "minecraft:spruce_fence", "minecraft:stripped_spruce_log", "minecraft:stripped_dark_oak_log",
                "minecraft:stripped_oak_log", "minecraft:chain", "minecraft:iron_bars",
                "minecraft:cobblestone", "minecraft:stone_bricks", "minecraft:lantern",
                3, 5, 1, 3, 2, 3, 32, 32);
    }
}

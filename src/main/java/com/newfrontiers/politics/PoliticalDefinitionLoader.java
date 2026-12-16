// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.politics;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.newfrontiers.NewFrontiers;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;

/** Loads and validates bloc/culture/diplomacy definitions from data-pack JSON. */
public final class PoliticalDefinitionLoader {
    private PoliticalDefinitionLoader() {
    }

    public static PoliticalRegistry load(ResourceManager resources) {
        List<Diagnostic> diagnostics = new ArrayList<>();
        Map<ResourceLocation, PoliticalBloc> blocs = new LinkedHashMap<>();
        Map<ResourceLocation, CultureProfile> cultures = new LinkedHashMap<>();
        Map<DiplomacyKey, Integer> defaults = new LinkedHashMap<>();
        boolean foundBlocs = false;
        boolean foundCultures = false;
        boolean foundDiplomacy = false;

        for (Map.Entry<ResourceLocation, Resource> entry : resources.listResources(
                "blocs", id -> id.getNamespace().equals(NewFrontiers.MODID) && id.getPath().endsWith(".json"))
                .entrySet()) {
            foundBlocs = true;
            try (Reader reader = entry.getValue().openAsReader()) {
                PoliticalBloc bloc = parseBloc(JsonParser.parseReader(reader).getAsJsonObject(), diagnostics);
                if (bloc != null) {
                    if (blocs.putIfAbsent(bloc.id(), bloc) != null) {
                        diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, bloc.id().toString(),
                                "duplicate bloc definition"));
                    }
                }
            } catch (IOException | RuntimeException e) {
                diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, entry.getKey().toString(),
                        "could not parse bloc: " + e.getMessage()));
            }
        }

        for (Map.Entry<ResourceLocation, Resource> entry : resources.listResources(
                "cultures", id -> id.getNamespace().equals(NewFrontiers.MODID) && id.getPath().endsWith(".json"))
                .entrySet()) {
            foundCultures = true;
            try (Reader reader = entry.getValue().openAsReader()) {
                CultureProfile culture = parseCulture(JsonParser.parseReader(reader).getAsJsonObject(), diagnostics);
                if (culture != null) {
                    if (cultures.putIfAbsent(culture.id(), culture) != null) {
                        diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, culture.id().toString(),
                                "duplicate culture definition"));
                    }
                }
            } catch (IOException | RuntimeException e) {
                diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, entry.getKey().toString(),
                        "could not parse culture: " + e.getMessage()));
            }
        }

        for (Map.Entry<ResourceLocation, Resource> entry : resources.listResources(
                "diplomacy", id -> id.getNamespace().equals(NewFrontiers.MODID) && id.getPath().endsWith(".json"))
                .entrySet()) {
            foundDiplomacy = true;
            try (Reader reader = entry.getValue().openAsReader()) {
                parseDiplomacy(JsonParser.parseReader(reader).getAsJsonObject(), defaults, diagnostics);
            } catch (IOException | RuntimeException e) {
                diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, entry.getKey().toString(),
                        "could not parse diplomacy defaults: " + e.getMessage()));
            }
        }

        if (!foundBlocs && !foundCultures) {
            return PoliticalRegistry.builtInDefaults();
        }
        if (!foundDiplomacy) {
            defaults.putAll(PoliticalRegistry.builtInDefaults().defaultRelations());
            diagnostics.add(new Diagnostic(DiagnosticSeverity.INFO, "diplomacy",
                    "no diplomacy defaults data found; built-in technical defaults used"));
        }
        return PoliticalRegistry.validate(blocs, cultures, defaults, diagnostics);
    }

    private static PoliticalBloc parseBloc(JsonObject json, List<Diagnostic> diagnostics) {
        ResourceLocation id = requiredId(json, "id", "bloc", diagnostics);
        if (id == null) {
            return null;
        }
        String name = requiredString(json, "display_name", id, diagnostics);
        if (name == null) {
            return null;
        }
        String description = string(json, "description", "");
        String source = string(json, "source", "");
        int version = integer(json, "version", 1, id, diagnostics);
        List<ResourceLocation> cultures = new ArrayList<>();
        if (!json.has("cultures") || !json.get("cultures").isJsonArray()) {
            diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, id.toString(),
                    "bloc cultures must be an array"));
            return null;
        }
        JsonArray array = json.getAsJsonArray("cultures");
        for (JsonElement element : array) {
            ResourceLocation culture = parseId(element.getAsString());
            if (culture == null) {
                diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, id.toString(),
                        "invalid culture id: " + element));
            } else if (cultures.contains(culture)) {
                diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, id.toString(),
                        "duplicate culture member: " + culture));
            } else {
                cultures.add(culture);
            }
        }
        try {
            return new PoliticalBloc(id, name, description, cultures, source, version);
        } catch (RuntimeException e) {
            diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, id.toString(), e.getMessage()));
            return null;
        }
    }

    private static CultureProfile parseCulture(JsonObject json, List<Diagnostic> diagnostics) {
        ResourceLocation id = requiredId(json, "id", "culture", diagnostics);
        if (id == null) {
            return null;
        }
        String name = requiredString(json, "display_name", id, diagnostics);
        ResourceLocation bloc = requiredId(json, "bloc", "culture", diagnostics);
        if (name == null || bloc == null) {
            return null;
        }
        String description = string(json, "description", "");
        String source = string(json, "source", "");
        int version = integer(json, "version", 1, id, diagnostics);
        Map<ResourceLocation, Integer> preferences = new LinkedHashMap<>();
        if (json.has("preferences")) {
            if (!json.get("preferences").isJsonObject()) {
                diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, id.toString(),
                        "preferences must be an object"));
                return null;
            }
            for (Map.Entry<String, JsonElement> entry : json.getAsJsonObject("preferences").entrySet()) {
                ResourceLocation resource = parseId(entry.getKey());
                if (resource == null) {
                    diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, id.toString(),
                            "invalid preference resource id: " + entry.getKey()));
                    continue;
                }
                if (!entry.getValue().isJsonPrimitive() || !entry.getValue().getAsJsonPrimitive().isNumber()) {
                    diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, id.toString(),
                            "preference weight is not a number: " + resource));
                    continue;
                }
                preferences.put(resource, entry.getValue().getAsInt());
            }
        }
        try {
            return new CultureProfile(id, name, description, bloc, preferences, source, version);
        } catch (RuntimeException e) {
            diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, id.toString(), e.getMessage()));
            return null;
        }
    }

    private static void parseDiplomacy(
            JsonObject json,
            Map<DiplomacyKey, Integer> defaults,
            List<Diagnostic> diagnostics) {
        if (!json.has("defaults") || !json.get("defaults").isJsonArray()) {
            diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, "diplomacy",
                    "diplomacy file must contain a defaults array"));
            return;
        }
        for (JsonElement element : json.getAsJsonArray("defaults")) {
            if (!element.isJsonObject()) {
                diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, "diplomacy",
                        "default entry is not an object"));
                continue;
            }
            JsonObject pair = element.getAsJsonObject();
            ResourceLocation a = requiredId(pair, "a", "diplomacy", diagnostics);
            ResourceLocation b = requiredId(pair, "b", "diplomacy", diagnostics);
            if (a == null || b == null) {
                continue;
            }
            if (!pair.has("value") || !pair.get("value").isJsonPrimitive()
                    || !pair.get("value").getAsJsonPrimitive().isNumber()) {
                diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, "diplomacy",
                        "relation value is not a number for " + a + " and " + b));
                continue;
            }
            int value = pair.get("value").getAsInt();
            DiplomacyKey key = DiplomacyKey.of(a, b);
            if (defaults.putIfAbsent(key, value) != null) {
                diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, key.display(),
                        "duplicate diplomatic default"));
            }
        }
    }

    private static ResourceLocation requiredId(
            JsonObject json, String field, String subject, List<Diagnostic> diagnostics) {
        if (!json.has(field) || !json.get(field).isJsonPrimitive()) {
            diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, subject,
                    "missing required id field: " + field));
            return null;
        }
        ResourceLocation id = parseId(json.get(field).getAsString());
        if (id == null) {
            diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, subject,
                    "invalid resource location in " + field));
        }
        return id;
    }

    private static String requiredString(
            JsonObject json, String field, ResourceLocation id, List<Diagnostic> diagnostics) {
        if (!json.has(field) || !json.get(field).isJsonPrimitive()) {
            diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, id.toString(),
                    "missing required string field: " + field));
            return null;
        }
        return json.get(field).getAsString();
    }

    private static String string(JsonObject json, String field, String fallback) {
        return json.has(field) && json.get(field).isJsonPrimitive() ? json.get(field).getAsString() : fallback;
    }

    private static int integer(
            JsonObject json, String field, int fallback, ResourceLocation id, List<Diagnostic> diagnostics) {
        if (!json.has(field)) {
            return fallback;
        }
        if (!json.get(field).isJsonPrimitive() || !json.get(field).getAsJsonPrimitive().isNumber()) {
            diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, id.toString(),
                    "field " + field + " is not a number"));
            return fallback;
        }
        return json.get(field).getAsInt();
    }

    private static ResourceLocation parseId(String value) {
        return value == null ? null : ResourceLocation.tryParse(value);
    }
}

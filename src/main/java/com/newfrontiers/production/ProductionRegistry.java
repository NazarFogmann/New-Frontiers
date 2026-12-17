// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.production;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.newfrontiers.NewFrontiers;
import com.newfrontiers.economy.ItemResource;
import java.io.IOException;
import java.io.InputStream;
import java.net.JarURLConnection;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Immutable registry of validated production definitions loaded from classpath JSON. */
public final class ProductionRegistry {
    public static final String RESOURCE_DIR = "data/newfrontiers/production";
    public static final int MAX_DEFINITIONS = 64;
    private static final Logger LOGGER = LoggerFactory.getLogger(ProductionRegistry.class);

    private static volatile ProductionRegistry current = new ProductionRegistry(Map.of(), List.of());

    private final Map<ResourceLocation, ProductionDefinition> definitions;
    private final List<Diagnostic> diagnostics;

    private ProductionRegistry(Map<ResourceLocation, ProductionDefinition> definitions,
            List<Diagnostic> diagnostics) {
        this.definitions = Collections.unmodifiableMap(new LinkedHashMap<>(definitions));
        this.diagnostics = List.copyOf(diagnostics);
    }

    public static ProductionRegistry current() {
        return current;
    }

    public static synchronized boolean install(ProductionRegistry candidate) {
        boolean failed = candidate.diagnostics.stream()
                .anyMatch(diagnostic -> diagnostic.severity() == DiagnosticSeverity.ERROR);
        if (failed) {
            candidate.diagnostics.stream()
                    .filter(diagnostic -> diagnostic.severity() == DiagnosticSeverity.ERROR)
                    .forEach(diagnostic -> LOGGER.error("Rejected production definition: {}", diagnostic));
            return false;
        }
        current = candidate;
        LOGGER.info("Production registry published: {} definition(s)", candidate.definitions.size());
        candidate.diagnostics.forEach(diagnostic -> LOGGER.warn("Production diagnostic: {}", diagnostic));
        return true;
    }

    /** Loads classpath definitions and installs them, falling back to valid entries on errors. */
    public static synchronized ProductionRegistry loadAndInstall() {
        return installOrFallback(loadClasspath());
    }

    /** Loads classpath definitions and installs them, using the server resource manager when present. */
    public static synchronized ProductionRegistry loadAndInstall(
            net.minecraft.server.packs.resources.ResourceManager resources) {
        ProductionRegistry candidate = resources == null ? loadClasspath() : load(resources);
        return installOrFallback(candidate);
    }

    private static ProductionRegistry installOrFallback(ProductionRegistry candidate) {
        if (install(candidate)) {
            return current;
        }
        ProductionRegistry fallback = candidate.withoutErrors();
        if (!fallback.definitions.isEmpty()) {
            current = fallback;
            LOGGER.warn("Production registry published {} valid definition(s) after rejecting errors",
                    fallback.definitions.size());
        }
        return current;
    }

    /**
     * Loads definitions from the server resource manager (works in the NeoForge mod resource
     * environment where mod resources are not exposed as plain classloader directories).
     */
    public static ProductionRegistry load(net.minecraft.server.packs.resources.ResourceManager resources) {
        if (resources == null) {
            return loadClasspath();
        }
        Map<String, String> sources = new TreeMap<>();
        for (Map.Entry<ResourceLocation, net.minecraft.server.packs.resources.Resource> entry
                : resources.listResources("production",
                id -> id.getNamespace().equals(NewFrontiers.MODID) && id.getPath().endsWith(".json"))
                .entrySet()) {
            try (java.io.Reader reader = entry.getValue().openAsReader()) {
                StringBuilder text = new StringBuilder();
                char[] buffer = new char[4096];
                int read;
                while ((read = reader.read(buffer)) >= 0) {
                    text.append(buffer, 0, read);
                }
                sources.put(RESOURCE_DIR + "/" + entry.getKey().getPath(), text.toString());
            } catch (IOException e) {
                LOGGER.error("Could not read production definition {}: {}",
                        entry.getKey(), e.getMessage());
            }
        }
        if (sources.isEmpty()) {
            return loadClasspath();
        }
        return parseSources(sources);
    }

    public static ProductionRegistry of(Map<ResourceLocation, ProductionDefinition> definitions) {
        return new ProductionRegistry(definitions == null ? Map.of() : definitions, List.of());
    }

    public static ProductionRegistry validate(Map<ResourceLocation, ProductionDefinition> definitions,
            List<Diagnostic> diagnostics) {
        return new ProductionRegistry(definitions, diagnostics);
    }

    public static synchronized void reset() {
        current = new ProductionRegistry(Map.of(), List.of());
    }

    public ProductionRegistry withoutErrors() {
        return new ProductionRegistry(definitions, diagnostics.stream()
                .filter(diagnostic -> diagnostic.severity() != DiagnosticSeverity.ERROR)
                .toList());
    }

    public Optional<ProductionDefinition> get(ResourceLocation id) {
        return id == null ? Optional.empty() : Optional.ofNullable(definitions.get(id));
    }

    public List<ProductionDefinition> definitions() {
        return definitions.values().stream()
                .sorted((a, b) -> a.id().toString().compareTo(b.id().toString()))
                .toList();
    }

    public List<Diagnostic> diagnostics() {
        return diagnostics;
    }

    public enum DiagnosticSeverity {
        INFO,
        WARNING,
        ERROR
    }

    public record Diagnostic(DiagnosticSeverity severity, String subject, String message) {
        @Override
        public String toString() {
            return "[" + severity + "] " + subject + ": " + message;
        }
    }

    /** Loads and validates classpath definitions. */
    public static ProductionRegistry load() {
        return loadClasspath();
    }

    /** Discovers and parses all classpath JSON definitions deterministically by resource path. */
    public static ProductionRegistry loadClasspath() {
        return parseSources(discoverClasspathSources());
    }

    private static ProductionRegistry parseSources(Map<String, String> sources) {
        Map<ResourceLocation, ProductionDefinition> definitions = new LinkedHashMap<>();
        List<Diagnostic> diagnostics = new ArrayList<>();
        for (Map.Entry<String, String> source : sources.entrySet()) {
            try {
                ProductionDefinition definition = parse(JsonParser.parseString(source.getValue()).getAsJsonObject());
                if (definitions.size() >= MAX_DEFINITIONS) {
                    diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, source.getKey(),
                            "production definition limit reached"));
                    break;
                }
                if (definitions.putIfAbsent(definition.id(), definition) != null) {
                    diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, source.getKey(),
                            "duplicate production definition " + definition.id()));
                }
            } catch (RuntimeException e) {
                diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, source.getKey(),
                        "could not parse production definition: " + e.getMessage()));
            }
        }
        return new ProductionRegistry(definitions, diagnostics);
    }

    private static Map<String, String> discoverClasspathSources() {
        Map<String, String> found = new TreeMap<>();
        ClassLoader loader = ProductionRegistry.class.getClassLoader();
        try {
            Enumeration<URL> urls = loader.getResources(RESOURCE_DIR);
            while (urls.hasMoreElements()) {
                URL url = urls.nextElement();
                if ("file".equals(url.getProtocol())) {
                    readDirectory(url, loader, found);
                } else if ("jar".equals(url.getProtocol())) {
                    readJar(url, found);
                }
            }
        } catch (IOException | URISyntaxException e) {
            LOGGER.error("Could not scan production definitions from classpath", e);
        }
        return found;
    }

    private static void readDirectory(URL url, ClassLoader loader, Map<String, String> found)
            throws IOException, URISyntaxException {
        Path directory = Path.of(url.toURI());
        if (!Files.isDirectory(directory)) {
            return;
        }
        try (Stream<Path> files = Files.list(directory)) {
            for (Path file : files.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".json"))
                    .sorted()
                    .toList()) {
                String entryName = RESOURCE_DIR + "/" + file.getFileName();
                found.put(entryName, Files.readString(file, StandardCharsets.UTF_8));
            }
        }
    }

    private static void readJar(URL url, Map<String, String> found) throws IOException {
        JarURLConnection connection = (JarURLConnection) url.openConnection();
        JarFile jar = connection.getJarFile();
        List<String> entries = new ArrayList<>();
        Enumeration<JarEntry> enumeration = jar.entries();
        while (enumeration.hasMoreElements()) {
            JarEntry entry = enumeration.nextElement();
            String name = entry.getName();
            if (!entry.isDirectory() && name.startsWith(RESOURCE_DIR + "/")
                    && name.endsWith(".json")) {
                entries.add(name);
            }
        }
        entries.sort(String::compareTo);
        for (String entryName : entries) {
            try (InputStream stream = jar.getInputStream(jar.getJarEntry(entryName))) {
                found.put(entryName, new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
    }

    private static ProductionDefinition parse(JsonObject json) {
        ResourceLocation id = ResourceLocation.tryParse(requireString(json, "id"));
        if (id == null) {
            throw new IllegalArgumentException("invalid production definition id");
        }
        String displayName = string(json, "display_name", string(json, "displayName", null));
        if (displayName == null) {
            throw new IllegalArgumentException("display_name is required");
        }
        String industry = string(json, "industry", "");
        Geography geography = Geography.valueOf(
                requireString(json, "geography").trim().toUpperCase(Locale.ROOT));
        String professionRaw = string(json, "profession_id", string(json, "profession", null));
        if (professionRaw == null) {
            throw new IllegalArgumentException("profession_id is required");
        }
        ResourceLocation professionId = ResourceLocation.tryParse(professionRaw.trim());
        if (professionId == null) {
            throw new IllegalArgumentException("invalid profession_id: " + professionRaw);
        }
        if (!json.has("outputs") || !json.get("outputs").isJsonArray()) {
            throw new IllegalArgumentException("outputs array is required");
        }
        List<ProductionDefinition.Output> outputs = new ArrayList<>();
        for (JsonElement element : json.getAsJsonArray("outputs")) {
            if (!element.isJsonObject()) {
                throw new IllegalArgumentException("output entry must be an object");
            }
            JsonObject output = element.getAsJsonObject();
            String itemRaw = string(output, "item", string(output, "resource",
                    string(output, "id", null)));
            if (itemRaw == null) {
                throw new IllegalArgumentException("output item is required");
            }
            ItemResource item = ItemResource.parse(itemRaw);
            long rate;
            if (output.has("per_worker_per_day")) {
                rate = output.get("per_worker_per_day").getAsLong();
            } else if (output.has("perWorkerPerDay")) {
                rate = output.get("perWorkerPerDay").getAsLong();
            } else if (output.has("count")) {
                rate = output.get("count").getAsLong();
            } else {
                throw new IllegalArgumentException("output per_worker_per_day is required");
            }
            outputs.add(new ProductionDefinition.Output(item, rate));
        }
        int workplaceJobs = intValue(json, "workplace_jobs", intValue(json, "workplaceJobs", -1));
        int dormitoryCapacity = intValue(json, "dormitory_capacity",
                intValue(json, "dormitoryCapacity", -1));
        long storageCapacity = longValue(json, "storage_capacity",
                longValue(json, "storageCapacity", -1L));
        String buildingsKey = json.has("allowed_building_ids") ? "allowed_building_ids"
                : json.has("allowed_buildings") ? "allowed_buildings" : "building_ids";
        if (!json.has(buildingsKey) || !json.get(buildingsKey).isJsonArray()) {
            throw new IllegalArgumentException("allowed_building_ids array is required");
        }
        List<ResourceLocation> buildingIds = new ArrayList<>();
        for (JsonElement element : json.getAsJsonArray(buildingsKey)) {
            ResourceLocation buildingId = ResourceLocation.tryParse(element.getAsString());
            if (buildingId == null) {
                throw new IllegalArgumentException("invalid allowed building id: " + element.getAsString());
            }
            buildingIds.add(buildingId);
        }
        SpecialRule specialRule;
        try {
            specialRule = SpecialRule.valueOf(string(json, "special_rule",
                    string(json, "specialRule", "NONE")).trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown special_rule");
        }
        int lapis = 0;
        int gold = 0;
        int diamond = 0;
        JsonObject gems = object(json, "gem_probabilities_basis_points");
        if (gems == null) gems = object(json, "gem_probabilities");
        if (gems != null) {
            lapis = intValue(gems, "lapis", intValue(gems, "lapis_basis_points", 0));
            gold = intValue(gems, "gold", intValue(gems, "gold_basis_points", 0));
            diamond = intValue(gems, "diamond", intValue(gems, "diamond_basis_points", 0));
        } else {
            lapis = intValue(json, "gem_lapis_basis_points", 0);
            gold = intValue(json, "gem_gold_basis_points", 0);
            diamond = intValue(json, "gem_diamond_basis_points", 0);
        }
        long fuelCapacity = longValue(json, "fuel_deposit_capacity", -1L);
        long fuelRegen = longValue(json, "fuel_deposit_regen_per_day", -1L);
        JsonObject fuel = object(json, "fuel_deposit");
        if (fuel != null) {
            fuelCapacity = longValue(fuel, "capacity", 0L);
            fuelRegen = longValue(fuel, "regen_per_day",
                    longValue(fuel, "regenPerDay", 0L));
        } else if (fuelCapacity < 0L) {
            fuelCapacity = 0L;
            fuelRegen = 0L;
        }
        if (fuelRegen < 0L) {
            fuelRegen = 0L;
        }
        return new ProductionDefinition(id, displayName, industry, geography, professionId, outputs,
                workplaceJobs, dormitoryCapacity, storageCapacity, buildingIds, specialRule,
                lapis, gold, diamond, fuelCapacity, fuelRegen);
    }

    private static String requireString(JsonObject json, String key) {
        if (!json.has(key) || !json.get(key).isJsonPrimitive()) {
            throw new IllegalArgumentException(key + " is required");
        }
        return json.get(key).getAsString();
    }

    private static String string(JsonObject json, String key, String fallback) {
        if (!json.has(key) || json.get(key).isJsonNull()) {
            return fallback;
        }
        return json.get(key).getAsString();
    }

    private static int intValue(JsonObject json, String key, int fallback) {
        if (!json.has(key) || json.get(key).isJsonNull()) {
            return fallback;
        }
        return json.get(key).getAsInt();
    }

    private static long longValue(JsonObject json, String key, long fallback) {
        if (!json.has(key) || json.get(key).isJsonNull()) {
            return fallback;
        }
        return json.get(key).getAsLong();
    }

    private static JsonObject object(JsonObject json, String key) {
        if (!json.has(key) || !json.get(key).isJsonObject()) {
            return null;
        }
        return json.getAsJsonObject(key);
    }
}

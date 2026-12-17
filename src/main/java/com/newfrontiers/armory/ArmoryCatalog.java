// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.armory;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.resources.ResourceLocation;

/**
 * Maintained faction procurement eligibility/role table (kind, roles, ammo, recipe provenance)
 * derived from actual Superb Warfare recipes. At runtime {@link ArmoryService#procurementUnitPrice}
 * resolves the authoritative unit price through the active item catalogue; {@link Entry#unitPrice()}
 * is only a compatibility fallback when no catalogue service is initialized.
 */
public final class ArmoryCatalog {
    public static final String RESOURCE = "/data/newfrontiers/armory/procurement_catalog.json";
    private static final ArmoryCatalog DEFAULT = load(RESOURCE);

    public enum Kind { WEAPON, AMMUNITION, MELEE, OTHER }

    public record Entry(ResourceLocation itemId, String displayName, Kind kind, String category,
                        long unitPrice, long materialCost, long processingCost, long procurementOverhead,
                        String recipeSource, String ammoId, List<String> roles) {
        public Entry {
            if (itemId == null || displayName == null || displayName.isBlank() || kind == null) {
                throw new IllegalArgumentException("invalid catalogue entry");
            }
            if (unitPrice <= 0L || materialCost < 0L || processingCost < 0L || procurementOverhead < 0L) {
                throw new IllegalArgumentException("procurement price components must not be negative");
            }
            recipeSource = recipeSource == null ? "" : recipeSource;
            ammoId = ammoId == null ? "" : ammoId;
            roles = roles == null ? List.of() : List.copyOf(roles);
        }
    }

    private final int version;
    private final Map<ResourceLocation, Entry> entries;

    private ArmoryCatalog(int version, Map<ResourceLocation, Entry> entries) {
        this.version = version;
        this.entries = Collections.unmodifiableMap(new LinkedHashMap<>(entries));
    }

    public static ArmoryCatalog defaultCatalog() {
        return DEFAULT;
    }

    public static ArmoryCatalog load(String path) {
        try (InputStream stream = ArmoryCatalog.class.getResourceAsStream(path)) {
            if (stream == null) throw new IllegalStateException("missing armory catalogue " + path);
            JsonObject root = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8))
                    .getAsJsonObject();
            int version = root.get("version").getAsInt();
            Map<ResourceLocation, Entry> map = new LinkedHashMap<>();
            for (JsonElement element : root.getAsJsonArray("entries")) {
                JsonObject json = element.getAsJsonObject();
                ResourceLocation id = ResourceLocation.tryParse(json.get("item").getAsString());
                if (id == null) throw new IllegalArgumentException("invalid armory item id");
                Kind kind = Kind.valueOf(json.get("kind").getAsString().toUpperCase(java.util.Locale.ROOT));
                JsonArray roleArray = json.has("roles") ? json.getAsJsonArray("roles") : new JsonArray();
                List<String> roles = new java.util.ArrayList<>();
                for (JsonElement role : roleArray) roles.add(role.getAsString());
                Entry entry = new Entry(id, json.get("display_name").getAsString(), kind,
                        json.get("category").getAsString(), json.get("unit_price").getAsLong(),
                        json.get("material_cost").getAsLong(), json.get("processing_cost").getAsLong(),
                        json.get("procurement_overhead").getAsLong(),
                        json.has("recipe") ? json.get("recipe").getAsString() : "",
                        json.has("ammo") ? json.get("ammo").getAsString() : "", roles);
                if (map.putIfAbsent(id, entry) != null) {
                    throw new IllegalArgumentException("duplicate armory catalogue item " + id);
                }
            }
            return new ArmoryCatalog(version, map);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("could not load armory catalogue: " + e.getMessage(), e);
        }
    }

    public int version() {
        return version;
    }

    public List<Entry> entries() {
        return entries.values().stream().sorted(java.util.Comparator.comparing(e -> e.itemId().toString())).toList();
    }

    public Optional<Entry> find(ResourceLocation itemId) {
        return itemId == null ? Optional.empty() : Optional.ofNullable(entries.get(itemId));
    }

    public Entry require(ResourceLocation itemId) {
        return find(itemId).orElseThrow(() -> new IllegalArgumentException("unsupported armory item: " + itemId));
    }
}

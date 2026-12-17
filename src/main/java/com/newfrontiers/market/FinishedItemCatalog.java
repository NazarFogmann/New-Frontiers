// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.market;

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
 * Explicit, versioned, bounded finished-item eligibility catalogue.
 *
 * <p>At runtime the active item catalogue is the price authority; {@link Entry#basePrice()} is
 * only a compatibility fallback when no catalogue service is initialized (static unit tests).</p>
 */
public final class FinishedItemCatalog {
    public static final String RESOURCE = "/data/newfrontiers/market/finished_items.json";
    private static final FinishedItemCatalog DEFAULT = load(RESOURCE);

    private final int version;
    private final String currency;
    private final Map<ResourceLocation, Entry> entries;

    private FinishedItemCatalog(int version, String currency, Map<ResourceLocation, Entry> entries) {
        if (version <= 0) {
            throw new IllegalArgumentException("catalogue version must be positive");
        }
        if (currency == null || currency.isBlank()) {
            throw new IllegalArgumentException("catalogue currency is required");
        }
        this.version = version;
        this.currency = currency;
        this.entries = Collections.unmodifiableMap(new LinkedHashMap<>(entries));
    }

    public static FinishedItemCatalog defaultCatalog() {
        return DEFAULT;
    }

    public static FinishedItemCatalog load(String resourcePath) {
        try (InputStream stream = FinishedItemCatalog.class.getResourceAsStream(resourcePath)) {
            if (stream == null) {
                throw new IllegalStateException("missing finished item catalogue resource: " + resourcePath);
            }
            JsonObject root = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8))
                    .getAsJsonObject();
            int version = root.get("version").getAsInt();
            String currency = root.get("currency").getAsString();
            Map<ResourceLocation, Entry> map = new LinkedHashMap<>();
            for (JsonElement element : root.getAsJsonArray("items")) {
                JsonObject json = element.getAsJsonObject();
                ResourceLocation id = ResourceLocation.tryParse(json.get("item").getAsString());
                if (id == null) {
                    throw new IllegalArgumentException("invalid catalogue item id");
                }
                Entry entry = new Entry(id, json.get("display_name").getAsString(),
                        json.has("translation_key") ? json.get("translation_key").getAsString()
                                : "item." + id.getNamespace() + "." + id.getPath(),
                        json.get("category").getAsString(),
                        json.get("base_price").getAsLong(),
                        json.get("min_price").getAsLong(),
                        json.get("max_price").getAsLong(),
                        currency, version);
                if (map.putIfAbsent(id, entry) != null) {
                    throw new IllegalArgumentException("duplicate catalogue item: " + id);
                }
            }
            return new FinishedItemCatalog(version, currency, map);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("could not load finished item catalogue: " + e.getMessage(), e);
        }
    }

    public int version() {
        return version;
    }

    public String currency() {
        return currency;
    }

    public List<Entry> entries() {
        return entries.values().stream().sorted(java.util.Comparator.comparing(e -> e.itemId().toString())).toList();
    }

    public Optional<Entry> find(ResourceLocation id) {
        return id == null ? Optional.empty() : Optional.ofNullable(entries.get(id));
    }

    public Optional<Entry> find(String itemId) {
        if (itemId == null) {
            return Optional.empty();
        }
        ResourceLocation id = ResourceLocation.tryParse(itemId.trim());
        return id == null ? Optional.empty() : find(id);
    }

    public Entry require(ResourceLocation id) {
        return find(id).orElseThrow(() -> new IllegalArgumentException("item has no explicit price: " + id));
    }

    public record Entry(ResourceLocation itemId, String displayName, String translationKey, String category,
            long basePrice, long minPrice, long maxPrice, String currency, int catalogueVersion) {
        public Entry {
            if (itemId == null) {
                throw new IllegalArgumentException("item id is required");
            }
            if (displayName == null || displayName.isBlank()) {
                throw new IllegalArgumentException("display name is required");
            }
            category = category == null ? "UNCLASSIFIED" : category.trim().toUpperCase(java.util.Locale.ROOT);
            if (basePrice <= 0L || minPrice <= 0L || maxPrice < minPrice || basePrice < minPrice
                    || basePrice > maxPrice) {
                throw new IllegalArgumentException("price bounds are invalid for " + itemId);
            }
            if (currency == null || currency.isBlank()) {
                throw new IllegalArgumentException("currency is required");
            }
            if (catalogueVersion <= 0) {
                throw new IllegalArgumentException("version must be positive");
            }
        }

        public long clampPrice(long price) {
            return Math.max(minPrice, Math.min(maxPrice, price));
        }
    }
}

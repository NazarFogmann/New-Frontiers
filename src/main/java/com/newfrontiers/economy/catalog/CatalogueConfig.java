// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy.catalog;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import net.minecraft.resources.ResourceLocation;

/**
 * Versioned curated catalogue configuration loaded from
 * {@code /data/newfrontiers/market/item_catalogue_overrides.json}.
 *
 * <p>Invalid prices, unknown categories, missing reasons and duplicate ids are rejected at load
 * time. Override ids that do not exist in the runtime registry are reported by
 * {@link CatalogueValidator} as missing overrides.</p>
 */
public final class CatalogueConfig {
    public static final String RESOURCE = "/data/newfrontiers/market/item_catalogue_overrides.json";
    public static final int SUPPORTED_VERSION = 1;
    public static final long MAX_PRICE = CatalogueEntry.MAX_UNIT_PRICE;

    private static final Map<CatalogueCategory, Long> BUILTIN_ANCHORS = builtinAnchors();
    private static final Set<CatalogueCategory> NON_TRADEABLE_CATEGORIES = EnumSet.of(
            CatalogueCategory.SPAWN_EGG, CatalogueCategory.TECHNICAL_NON_TRADEABLE,
            CatalogueCategory.SPECIAL_NON_TRADEABLE);
    private static final Set<CatalogueCategory> DEFAULT_ANCHOR_CATEGORIES = EnumSet.of(
            CatalogueCategory.WEAPON, CatalogueCategory.AMMUNITION, CatalogueCategory.ATTACHMENT,
            CatalogueCategory.ARMOR, CatalogueCategory.MILITARY, CatalogueCategory.RARE_RESOURCE,
            CatalogueCategory.PRECIOUS);
    private static final CatalogueConfig DEFAULT = load(RESOURCE);

    public record Formula(long defaultBasePrice, int recipeMarginPercent, int maxIterations,
            long nearZeroThreshold, int divergenceRatioPercent, long maxPrice) {
        public Formula {
            if (defaultBasePrice < 1L || defaultBasePrice > MAX_PRICE) {
                throw new IllegalArgumentException("defaultBasePrice must be 1.." + MAX_PRICE);
            }
            if (recipeMarginPercent < 0 || recipeMarginPercent > 1000) {
                throw new IllegalArgumentException("recipeMarginPercent must be 0..1000");
            }
            if (maxIterations < 1 || maxIterations > 256) {
                throw new IllegalArgumentException("maxIterations must be 1..256");
            }
            if (nearZeroThreshold < 1L || nearZeroThreshold > 1000L) {
                throw new IllegalArgumentException("nearZeroThreshold must be 1..1000");
            }
            if (divergenceRatioPercent < 100 || divergenceRatioPercent > 100_000) {
                throw new IllegalArgumentException("divergenceRatioPercent must be 100..100000");
            }
            if (maxPrice < 1L || maxPrice > MAX_PRICE) {
                throw new IllegalArgumentException("maxPrice must be 1.." + MAX_PRICE);
            }
        }

        public static Formula defaults() {
            return new Formula(8L, 25, 64, 1L, 300, MAX_PRICE);
        }
    }

    public record OverrideSpec(ResourceLocation itemId, CatalogueCategory category, long price,
            String rationale, String displayName) {
        public OverrideSpec {
            if (itemId == null) {
                throw new IllegalArgumentException("override item id is required");
            }
            if (price < CatalogueEntry.MIN_TRADEABLE_PRICE || price > MAX_PRICE) {
                throw new IllegalArgumentException("override price out of bounds for " + itemId + ": " + price);
            }
            if (rationale == null || rationale.isBlank()) {
                throw new IllegalArgumentException("override rationale is required for " + itemId);
            }
        }
    }

    public record NonTradeableSpec(ResourceLocation itemId, CatalogueCategory category, String reason,
            String displayName) {
        public NonTradeableSpec {
            if (itemId == null) {
                throw new IllegalArgumentException("non-tradeable item id is required");
            }
            if (reason == null || reason.isBlank()) {
                throw new IllegalArgumentException("non-tradeable reason is required for " + itemId);
            }
        }
    }

    private final int version;
    private final String catalogueId;
    private final Formula formula;
    private final Map<CatalogueCategory, Long> categoryAnchors;
    private final Set<CatalogueCategory> anchorCategories;
    private final Map<ResourceLocation, OverrideSpec> overrides;
    private final Map<ResourceLocation, NonTradeableSpec> nonTradeable;
    private final ComponentPolicy componentPolicy;

    private CatalogueConfig(int version, String catalogueId, Formula formula,
            Map<CatalogueCategory, Long> categoryAnchors, Set<CatalogueCategory> anchorCategories,
            Map<ResourceLocation, OverrideSpec> overrides,
            Map<ResourceLocation, NonTradeableSpec> nonTradeable,
            ComponentPolicy componentPolicy) {
        if (version <= 0 || version > SUPPORTED_VERSION) {
            throw new IllegalArgumentException("unsupported catalogue version: " + version);
        }
        if (catalogueId == null || catalogueId.isBlank()) {
            throw new IllegalArgumentException("catalogue id is required");
        }
        this.version = version;
        this.catalogueId = catalogueId;
        this.formula = formula;
        EnumMap<CatalogueCategory, Long> anchors = new EnumMap<>(CatalogueCategory.class);
        anchors.putAll(BUILTIN_ANCHORS);
        anchors.putAll(categoryAnchors);
        for (Map.Entry<CatalogueCategory, Long> anchor : anchors.entrySet()) {
            long price = anchor.getValue() == null ? 0L : anchor.getValue();
            if (price < 0L || price > MAX_PRICE) {
                throw new IllegalArgumentException("category anchor out of bounds for " + anchor.getKey());
            }
            if (price == 0L && !NON_TRADEABLE_CATEGORIES.contains(anchor.getKey())) {
                throw new IllegalArgumentException("tradeable category anchor must be positive: " + anchor.getKey());
            }
            anchors.put(anchor.getKey(), price);
        }
        this.categoryAnchors = Collections.unmodifiableMap(anchors);
        this.anchorCategories = Collections.unmodifiableSet(EnumSet.copyOf(
                anchorCategories.isEmpty() ? DEFAULT_ANCHOR_CATEGORIES : anchorCategories));
        this.overrides = Collections.unmodifiableMap(new LinkedHashMap<>(sorted(overrides)));
        this.nonTradeable = Collections.unmodifiableMap(new LinkedHashMap<>(sorted(nonTradeable)));
        this.componentPolicy = componentPolicy;
    }

    public static CatalogueConfig defaults() {
        return DEFAULT;
    }

    public static CatalogueConfig empty() {
        return builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public static CatalogueConfig parse(String json) {
        if (json == null || json.isBlank()) {
            throw new IllegalArgumentException("catalogue config JSON is empty");
        }
        JsonElement parsed;
        try {
            parsed = JsonParser.parseString(json);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("invalid catalogue config JSON: " + e.getMessage(), e);
        }
        if (!parsed.isJsonObject()) {
            throw new IllegalArgumentException("catalogue config must be a JSON object");
        }
        JsonObject root = parsed.getAsJsonObject();
        if (!root.has("version")) {
            throw new IllegalArgumentException("catalogue config version is required");
        }
        int version = requireInt(root, "version");
        if (version <= 0 || version > SUPPORTED_VERSION) {
            throw new IllegalArgumentException("unsupported catalogue config version: " + version);
        }
        String catalogueId = optionalString(root, "catalogue", "newfrontiers:item_catalogue");
        if (catalogueId.isBlank()) {
            throw new IllegalArgumentException("catalogue id must not be blank");
        }
        Formula formula = parseFormula(root);
        EnumMap<CatalogueCategory, Long> anchors = new EnumMap<>(CatalogueCategory.class);
        if (root.has("category_anchors")) {
            JsonObject anchorObject = requireObject(root.get("category_anchors"), "category_anchors");
            for (Map.Entry<String, JsonElement> entry : anchorObject.entrySet()) {
                CatalogueCategory category = parseCategory(entry.getKey(), "category_anchors");
                long value = requireLong(entry.getValue(), "category_anchors." + entry.getKey());
                if (value < 0L || value > MAX_PRICE) {
                    throw new IllegalArgumentException("category anchor out of bounds: " + category);
                }
                if (value == 0L && !NON_TRADEABLE_CATEGORIES.contains(category)) {
                    throw new IllegalArgumentException("tradeable category anchor must be positive: " + category);
                }
                anchors.put(category, value);
            }
        }
        EnumSet<CatalogueCategory> anchorCategories = EnumSet.noneOf(CatalogueCategory.class);
        if (root.has("anchor_categories")) {
            JsonArray array = requireArray(root.get("anchor_categories"), "anchor_categories");
            for (JsonElement element : array) {
                if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
                    throw new IllegalArgumentException("anchor_categories entries must be strings");
                }
                anchorCategories.add(parseCategory(element.getAsString(), "anchor_categories"));
            }
            if (anchorCategories.isEmpty()) {
                anchorCategories.addAll(DEFAULT_ANCHOR_CATEGORIES);
            }
        } else {
            anchorCategories.addAll(DEFAULT_ANCHOR_CATEGORIES);
        }
        ComponentPolicy policy = parseComponentPolicy(root);
        Map<ResourceLocation, OverrideSpec> overrides = new LinkedHashMap<>();
        Map<ResourceLocation, NonTradeableSpec> nonTradeable = new LinkedHashMap<>();
        Set<ResourceLocation> seen = new TreeSet<>(java.util.Comparator.comparing(ResourceLocation::toString));
        if (root.has("non_tradeable")) {
            JsonArray array = requireArray(root.get("non_tradeable"), "non_tradeable");
            for (JsonElement element : array) {
                JsonObject object = requireObject(element, "non_tradeable entry");
                ResourceLocation id = parseId(requireString(object, "id"), "non_tradeable");
                String reason = requireString(object, "reason");
                if (reason.isBlank()) {
                    throw new IllegalArgumentException("non-tradeable reason must not be blank for " + id);
                }
                CatalogueCategory category = object.has("category")
                        ? parseCategory(requireString(object, "category"), "non_tradeable")
                        : null;
                String displayName = object.has("display_name")
                        ? requireString(object, "display_name") : null;
                if (!seen.add(id)) {
                    throw new IllegalArgumentException("duplicate catalogue override id: " + id);
                }
                nonTradeable.put(id, new NonTradeableSpec(id, category, reason, displayName));
            }
        }
        if (root.has("overrides")) {
            JsonArray array = requireArray(root.get("overrides"), "overrides");
            for (JsonElement element : array) {
                JsonObject object = requireObject(element, "override entry");
                ResourceLocation id = parseId(requireString(object, "id"), "overrides");
                if (!object.has("price")) {
                    throw new IllegalArgumentException("override price is required for " + id);
                }
                long price = requireLong(object.get("price"), "overrides.price");
                if (price < CatalogueEntry.MIN_TRADEABLE_PRICE || price > MAX_PRICE) {
                    throw new IllegalArgumentException("override price out of bounds for " + id + ": " + price);
                }
                CatalogueCategory category = object.has("category")
                        ? parseCategory(requireString(object, "category"), "overrides")
                        : null;
                String rationale = requireString(object, "rationale");
                if (rationale.isBlank()) {
                    throw new IllegalArgumentException("override rationale must not be blank for " + id);
                }
                String displayName = object.has("display_name")
                        ? requireString(object, "display_name") : null;
                if (!seen.add(id)) {
                    throw new IllegalArgumentException("duplicate catalogue override id: " + id);
                }
                overrides.put(id, new OverrideSpec(id, category, price, rationale, displayName));
            }
        }
        return new CatalogueConfig(version, catalogueId, formula, anchors, anchorCategories,
                overrides, nonTradeable, policy);
    }

    public static CatalogueConfig load(String resourcePath) {
        try (InputStream stream = CatalogueConfig.class.getResourceAsStream(resourcePath)) {
            if (stream == null) {
                throw new IllegalStateException("missing item catalogue config resource: " + resourcePath);
            }
            String json = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            return parse(json);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("could not load item catalogue config: " + e.getMessage(), e);
        }
    }

    public CatalogueConfig retainNamespaces(Set<String> namespaces) {
        Set<String> keep = namespaces == null ? Set.of() : Set.copyOf(namespaces);
        Map<ResourceLocation, OverrideSpec> filteredOverrides = new LinkedHashMap<>();
        for (Map.Entry<ResourceLocation, OverrideSpec> entry : overrides.entrySet()) {
            if (keep.contains(entry.getKey().getNamespace())) {
                filteredOverrides.put(entry.getKey(), entry.getValue());
            }
        }
        Map<ResourceLocation, NonTradeableSpec> filteredNonTradeable = new LinkedHashMap<>();
        for (Map.Entry<ResourceLocation, NonTradeableSpec> entry : nonTradeable.entrySet()) {
            if (keep.contains(entry.getKey().getNamespace())) {
                filteredNonTradeable.put(entry.getKey(), entry.getValue());
            }
        }
        return new CatalogueConfig(version, catalogueId, formula, categoryAnchors, anchorCategories,
                filteredOverrides, filteredNonTradeable, componentPolicy);
    }

    public int version() {
        return version;
    }

    public String catalogueId() {
        return catalogueId;
    }

    public Formula formula() {
        return formula;
    }

    public Map<CatalogueCategory, Long> categoryAnchors() {
        return categoryAnchors;
    }

    public Set<CatalogueCategory> anchorCategories() {
        return anchorCategories;
    }

    public Map<ResourceLocation, OverrideSpec> overrides() {
        return overrides;
    }

    public Map<ResourceLocation, NonTradeableSpec> nonTradeable() {
        return nonTradeable;
    }

    public ComponentPolicy componentPolicy() {
        return componentPolicy;
    }

    public Set<ResourceLocation> overrideIds() {
        TreeSet<ResourceLocation> ids = new TreeSet<>(java.util.Comparator.comparing(ResourceLocation::toString));
        ids.addAll(overrides.keySet());
        ids.addAll(nonTradeable.keySet());
        return Collections.unmodifiableSet(ids);
    }

    public long anchorFor(CatalogueCategory category) {
        Long value = categoryAnchors.get(category);
        if (value == null || value <= 0L) {
            return formula.defaultBasePrice();
        }
        return Math.min(MAX_PRICE, Math.max(CatalogueEntry.MIN_TRADEABLE_PRICE, value));
    }

    public boolean isAnchorCategory(CatalogueCategory category) {
        return anchorCategories.contains(category);
    }

    private static Map<CatalogueCategory, Long> builtinAnchors() {
        EnumMap<CatalogueCategory, Long> anchors = new EnumMap<>(CatalogueCategory.class);
        anchors.put(CatalogueCategory.RAW_MATERIAL, 2L);
        anchors.put(CatalogueCategory.AGRICULTURE, 4L);
        anchors.put(CatalogueCategory.FOOD, 5L);
        anchors.put(CatalogueCategory.TIMBER, 3L);
        anchors.put(CatalogueCategory.CONSTRUCTION, 4L);
        anchors.put(CatalogueCategory.ORE_AND_INGOT, 12L);
        anchors.put(CatalogueCategory.INDUSTRIAL_INTERMEDIATE, 16L);
        anchors.put(CatalogueCategory.CREATE_COMPONENT, 24L);
        anchors.put(CatalogueCategory.MACHINERY, 80L);
        anchors.put(CatalogueCategory.TOOL_EQUIPMENT, 18L);
        anchors.put(CatalogueCategory.WEAPON, 120L);
        anchors.put(CatalogueCategory.AMMUNITION, 8L);
        anchors.put(CatalogueCategory.ATTACHMENT, 40L);
        anchors.put(CatalogueCategory.ARMOR, 60L);
        anchors.put(CatalogueCategory.MILITARY, 60L);
        anchors.put(CatalogueCategory.RARE_RESOURCE, 90L);
        anchors.put(CatalogueCategory.PRECIOUS, 150L);
        anchors.put(CatalogueCategory.CONSUMABLE, 6L);
        anchors.put(CatalogueCategory.SPAWN_EGG, 0L);
        anchors.put(CatalogueCategory.TECHNICAL_NON_TRADEABLE, 0L);
        anchors.put(CatalogueCategory.SPECIAL_NON_TRADEABLE, 0L);
        anchors.put(CatalogueCategory.OTHER, 8L);
        return Collections.unmodifiableMap(anchors);
    }

    private static Formula parseFormula(JsonObject root) {
        Formula defaults = Formula.defaults();
        if (!root.has("formula")) {
            return defaults;
        }
        JsonObject formula = requireObject(root.get("formula"), "formula");
        long defaultBase = formula.has("default_base_price")
                ? requireLong(formula.get("default_base_price"), "formula.default_base_price")
                : defaults.defaultBasePrice();
        int margin = formula.has("recipe_margin_percent")
                ? requireInt(formula, "recipe_margin_percent") : defaults.recipeMarginPercent();
        int maxIterations = formula.has("max_iterations")
                ? requireInt(formula, "max_iterations") : defaults.maxIterations();
        long nearZero = formula.has("near_zero_threshold")
                ? requireLong(formula.get("near_zero_threshold"), "formula.near_zero_threshold")
                : defaults.nearZeroThreshold();
        int divergence = formula.has("divergence_ratio_percent")
                ? requireInt(formula, "divergence_ratio_percent") : defaults.divergenceRatioPercent();
        long maxPrice = formula.has("max_price")
                ? requireLong(formula.get("max_price"), "formula.max_price") : defaults.maxPrice();
        return new Formula(defaultBase, margin, maxIterations, nearZero, divergence, maxPrice);
    }

    private static ComponentPolicy parseComponentPolicy(JsonObject root) {
        if (!root.has("component_policy")) {
            return ComponentPolicy.STANDARD;
        }
        JsonObject policy = requireObject(root.get("component_policy"), "component_policy");
        boolean durability = !policy.has("durability_adjusted")
                || requireBoolean(policy.get("durability_adjusted"), "component_policy.durability_adjusted");
        boolean gun = !policy.has("gun_state_priced")
                || requireBoolean(policy.get("gun_state_priced"), "component_policy.gun_state_priced");
        int maxGun = policy.has("max_gun_premium_percent")
                ? requireInt(policy, "max_gun_premium_percent")
                : ComponentPolicy.STANDARD.maxGunPremiumPercent();
        int maxEnchant = policy.has("max_enchantment_premium_percent")
                ? requireInt(policy, "max_enchantment_premium_percent")
                : ComponentPolicy.STANDARD.maxEnchantmentPremiumPercent();
        return new ComponentPolicy(durability, gun, maxGun, maxEnchant);
    }

    private static CatalogueCategory parseCategory(String raw, String context) {
        CatalogueCategory category;
        try {
            category = CatalogueCategory.valueOf(raw.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("unknown category '" + raw + "' in " + context);
        }
        return category;
    }

    private static ResourceLocation parseId(String raw, String context) {
        ResourceLocation id = ResourceLocation.tryParse(raw.trim());
        if (id == null) {
            throw new IllegalArgumentException("invalid item id '" + raw + "' in " + context);
        }
        return id;
    }

    private static JsonObject requireObject(JsonElement element, String context) {
        if (element == null || !element.isJsonObject()) {
            throw new IllegalArgumentException(context + " must be a JSON object");
        }
        return element.getAsJsonObject();
    }

    private static JsonArray requireArray(JsonElement element, String context) {
        if (element == null || !element.isJsonArray()) {
            throw new IllegalArgumentException(context + " must be a JSON array");
        }
        return element.getAsJsonArray();
    }

    private static String requireString(JsonObject object, String key) {
        if (!object.has(key) || !object.get(key).isJsonPrimitive()
                || !object.get(key).getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("missing string field: " + key);
        }
        return object.get(key).getAsString();
    }

    private static String optionalString(JsonObject object, String key, String fallback) {
        if (!object.has(key)) {
            return fallback;
        }
        JsonElement value = object.get(key);
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException(key + " must be a string");
        }
        return value.getAsString();
    }

    private static int requireInt(JsonObject object, String key) {
        if (!object.has(key)) {
            throw new IllegalArgumentException("missing integer field: " + key);
        }
        return requireInt(object.get(key), key);
    }

    private static int requireInt(JsonElement element, String context) {
        long value = requireLong(element, context);
        if (value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(context + " must be a 32-bit integer");
        }
        return (int) value;
    }

    private static long requireLong(JsonElement element, String context) {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException(context + " must be an integer");
        }
        try {
            java.math.BigDecimal decimal = element.getAsBigDecimal();
            if (decimal.stripTrailingZeros().scale() > 0) {
                throw new IllegalArgumentException(context + " must be an integral number");
            }
            return decimal.longValueExact();
        } catch (ArithmeticException | NumberFormatException e) {
            throw new IllegalArgumentException(context + " must be an integer");
        }
    }

    private static boolean requireBoolean(JsonElement element, String context) {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isBoolean()) {
            throw new IllegalArgumentException(context + " must be a boolean");
        }
        return element.getAsBoolean();
    }

    private static <T> Map<ResourceLocation, T> sorted(Map<ResourceLocation, T> input) {
        TreeMap<ResourceLocation, T> result = new TreeMap<>(java.util.Comparator.comparing(ResourceLocation::toString));
        result.putAll(input == null ? Map.of() : input);
        return result;
    }

    public static final class Builder {
        private int version = SUPPORTED_VERSION;
        private String catalogueId = "newfrontiers:item_catalogue";
        private Formula formula = Formula.defaults();
        private final EnumMap<CatalogueCategory, Long> anchors = new EnumMap<>(BUILTIN_ANCHORS);
        private EnumSet<CatalogueCategory> anchorCategories = EnumSet.copyOf(DEFAULT_ANCHOR_CATEGORIES);
        private final Map<ResourceLocation, OverrideSpec> overrides = new LinkedHashMap<>();
        private final Map<ResourceLocation, NonTradeableSpec> nonTradeable = new LinkedHashMap<>();
        private ComponentPolicy componentPolicy = ComponentPolicy.STANDARD;

        private Builder() {
        }

        public Builder version(int version) {
            this.version = version;
            return this;
        }

        public Builder catalogueId(String catalogueId) {
            this.catalogueId = catalogueId;
            return this;
        }

        public Builder formula(Formula formula) {
            this.formula = formula;
            return this;
        }

        public Builder anchor(CatalogueCategory category, long price) {
            anchors.put(category, price);
            return this;
        }

        public Builder anchorCategories(Set<CatalogueCategory> categories) {
            this.anchorCategories = EnumSet.noneOf(CatalogueCategory.class);
            this.anchorCategories.addAll(categories);
            return this;
        }

        public Builder override(ResourceLocation id, CatalogueCategory category, long price,
                String rationale) {
            return override(id, category, price, rationale, null);
        }

        public Builder override(ResourceLocation id, CatalogueCategory category, long price,
                String rationale, String displayName) {
            if (overrides.containsKey(id) || nonTradeable.containsKey(id)) {
                throw new IllegalArgumentException("duplicate catalogue override id: " + id);
            }
            overrides.put(id, new OverrideSpec(id, category, price, rationale, displayName));
            return this;
        }

        public Builder nonTradeable(ResourceLocation id, CatalogueCategory category, String reason) {
            return nonTradeable(id, category, reason, null);
        }

        public Builder nonTradeable(ResourceLocation id, CatalogueCategory category, String reason,
                String displayName) {
            if (overrides.containsKey(id) || nonTradeable.containsKey(id)) {
                throw new IllegalArgumentException("duplicate catalogue override id: " + id);
            }
            nonTradeable.put(id, new NonTradeableSpec(id, category, reason, displayName));
            return this;
        }

        public Builder componentPolicy(ComponentPolicy policy) {
            this.componentPolicy = policy;
            return this;
        }

        public CatalogueConfig build() {
            return new CatalogueConfig(version, catalogueId, formula, anchors, anchorCategories,
                    overrides, nonTradeable, componentPolicy);
        }
    }
}

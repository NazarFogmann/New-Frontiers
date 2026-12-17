// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy.catalog;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import net.minecraft.resources.ResourceLocation;

/**
 * Pure catalogue builder accepting only registry ids, configuration and an optional recipe
 * snapshot, so it runs without Create/Superb Warfare jars or a running server.
 */
public final class ItemCatalogueBuilder {
    private static final Comparator<ResourceLocation> ID_ORDER =
            Comparator.comparing(ResourceLocation::toString);

    private ItemCatalogueBuilder() {
    }

    public static ItemCatalogue build(Collection<ResourceLocation> registeredIds,
            CatalogueConfig config, RecipeSnapshot recipes) {
        CatalogueConfig cfg = config == null ? CatalogueConfig.empty() : config;
        RecipeSnapshot snapshot = recipes == null ? RecipeSnapshot.EMPTY : recipes;
        TreeSet<ResourceLocation> ids = new TreeSet<>(ID_ORDER);
        if (registeredIds != null) {
            for (ResourceLocation id : registeredIds) {
                if (id != null) {
                    ids.add(id);
                }
            }
        }
        Map<ResourceLocation, Decision> decisions = new TreeMap<>(ID_ORDER);
        TreeSet<ResourceLocation> tradeableIds = new TreeSet<>(ID_ORDER);
        TreeSet<ResourceLocation> recipeEligible = new TreeSet<>(ID_ORDER);
        Map<ResourceLocation, Long> initialPrices = new TreeMap<>(ID_ORDER);
        for (ResourceLocation id : ids) {
            CatalogueConfig.OverrideSpec override = cfg.overrides().get(id);
            CatalogueConfig.NonTradeableSpec nonTradeable = cfg.nonTradeable().get(id);
            CategoryClassifier.NonTradeableRule rule = CategoryClassifier.nonTradeableRule(id);
            CatalogueCategory category = resolveCategory(id, cfg, override, nonTradeable, rule);
            String displayName = resolveDisplayName(id, override, nonTradeable);
            Decision decision;
            if (override != null) {
                decision = new Decision(category, displayName, true, false, override.price(),
                        PricingSource.OVERRIDE, override.rationale(), null);
            } else if (nonTradeable != null) {
                decision = new Decision(category, displayName, false, true, 0L,
                        PricingSource.OVERRIDE, nonTradeable.reason(), null);
            } else if (rule != null) {
                decision = new Decision(category, displayName, false, true, 0L,
                        PricingSource.DEFAULT, rule.reason(), null);
            } else {
                long fallback = clamp(cfg.anchorFor(category),
                        Math.min(cfg.formula().maxPrice(), CatalogueEntry.MAX_UNIT_PRICE));
                decision = new Decision(category, displayName, true, false, fallback,
                        category == CatalogueCategory.OTHER ? PricingSource.DEFAULT : PricingSource.FORMULA,
                        category == CatalogueCategory.OTHER
                                ? "default fallback price for unclassified item"
                                : "category formula anchor for " + category, null);
            }
            decisions.put(id, decision);
            if (decision.tradeable()) {
                tradeableIds.add(id);
                initialPrices.put(id, decision.price());
                if (!decision.explicitOverride() && !cfg.isAnchorCategory(category)) {
                    recipeEligible.add(id);
                }
            }
        }
        RecipeValuator.Result valuation = RecipeValuator.evaluate(recipeEligible, initialPrices,
                tradeableIds, snapshot, cfg.formula());
        List<CatalogueEntry> entries = new ArrayList<>();
        int anchorFormulaCount = 0;
        for (Map.Entry<ResourceLocation, Decision> item : decisions.entrySet()) {
            ResourceLocation id = item.getKey();
            Decision decision = item.getValue();
            if (!decision.tradeable()) {
                entries.add(CatalogueEntry.nonTradeable(id, decision.displayName(), decision.category(),
                        decision.source(), decision.rationale(), ComponentPolicy.NONE));
                continue;
            }
            long price = decision.price();
            PricingSource source = decision.source();
            String rationale = decision.rationale();
            Long recipePrice = valuation.recipePrices().get(id);
            if (recipePrice != null) {
                price = recipePrice;
                source = PricingSource.RECIPE;
                rationale = "recipe-derived from " + valuation.usedRecipes().get(id);
            }
            price = clamp(price, Math.min(cfg.formula().maxPrice(), CatalogueEntry.MAX_UNIT_PRICE));
            if (decision.explicitOverride()) {
                price = decision.price();
                source = PricingSource.OVERRIDE;
                rationale = decision.rationale();
            }
            if (cfg.isAnchorCategory(decision.category())
                    && (source == PricingSource.FORMULA || source == PricingSource.DEFAULT)) {
                anchorFormulaCount++;
            }
            entries.add(CatalogueEntry.tradeable(id, decision.displayName(), decision.category(), price,
                    source, rationale, cfg.componentPolicy()));
        }
        CatalogueReport report = CatalogueValidator.validate(cfg.version(), ids, entries,
                cfg.overrideIds(), anchorFormulaCount, valuation.report());
        return new ItemCatalogue(cfg.version(), cfg.catalogueId(), entries, report);
    }

    private static CatalogueCategory resolveCategory(ResourceLocation id, CatalogueConfig config,
            CatalogueConfig.OverrideSpec override, CatalogueConfig.NonTradeableSpec nonTradeable,
            CategoryClassifier.NonTradeableRule rule) {
        if (override != null && override.category() != null) {
            return override.category();
        }
        if (nonTradeable != null && nonTradeable.category() != null) {
            return nonTradeable.category();
        }
        if (rule != null) {
            return rule.category();
        }
        return CategoryClassifier.classify(id);
    }

    private static String resolveDisplayName(ResourceLocation id, CatalogueConfig.OverrideSpec override,
            CatalogueConfig.NonTradeableSpec nonTradeable) {
        if (override != null && override.displayName() != null && !override.displayName().isBlank()) {
            return override.displayName();
        }
        if (nonTradeable != null && nonTradeable.displayName() != null
                && !nonTradeable.displayName().isBlank()) {
            return nonTradeable.displayName();
        }
        return CatalogueEntry.defaultDisplayName(id);
    }

    private static long clamp(long price, long maxPrice) {
        long max = Math.max(CatalogueEntry.MIN_TRADEABLE_PRICE, Math.min(maxPrice,
                CatalogueEntry.MAX_UNIT_PRICE));
        return Math.max(CatalogueEntry.MIN_TRADEABLE_PRICE, Math.min(max, price));
    }

    private record Decision(CatalogueCategory category, String displayName, boolean tradeable,
            boolean nonTradeable, long price, PricingSource source, String rationale,
            ResourceLocation recipeId) {
        boolean explicitOverride() {
            return source == PricingSource.OVERRIDE;
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy.catalog;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import com.newfrontiers.economy.catalog.CatalogueReport.NamespaceReport;
import net.minecraft.resources.ResourceLocation;

/** Deterministic catalogue validation report builder. */
public final class CatalogueValidator {
    private CatalogueValidator() {
    }

    public static CatalogueReport validate(int catalogueVersion,
            Collection<ResourceLocation> registeredIds,
            Collection<CatalogueEntry> entries,
            Collection<ResourceLocation> overrideIds,
            int anchorFormulaCount,
            CatalogueReport.RecipeReport recipeReport) {
        Set<ResourceLocation> registered = new TreeSet<>(Comparator.comparing(ResourceLocation::toString));
        if (registeredIds != null) {
            for (ResourceLocation id : registeredIds) {
                if (id != null) {
                    registered.add(id);
                }
            }
        }
        List<CatalogueEntry> safeEntries = new ArrayList<>();
        if (entries != null) {
            for (CatalogueEntry entry : entries) {
                if (entry != null) {
                    safeEntries.add(entry);
                }
            }
        }
        Map<ResourceLocation, Integer> occurrences = new HashMap<>();
        for (CatalogueEntry entry : safeEntries) {
            occurrences.merge(entry.itemId(), 1, Integer::sum);
        }
        TreeSet<String> duplicateIds = new TreeSet<>();
        for (Map.Entry<ResourceLocation, Integer> item : occurrences.entrySet()) {
            if (item.getValue() > 1) {
                duplicateIds.add(item.getKey().toString());
            }
        }
        TreeSet<String> unresolvedIds = new TreeSet<>();
        for (ResourceLocation id : registered) {
            if (!occurrences.containsKey(id)) {
                unresolvedIds.add(id.toString());
            }
        }
        Set<ResourceLocation> entryIds = occurrences.keySet();
        TreeSet<String> invalidPriceIds = new TreeSet<>();
        TreeSet<String> unknownCategoryIds = new TreeSet<>();
        int tradeable = 0;
        int nonTradeable = 0;
        int recipePriced = 0;
        for (CatalogueEntry entry : safeEntries) {
            if (entry.category() == null) {
                unknownCategoryIds.add(entry.itemId().toString());
            }
            boolean invalidPrice;
            if (entry.status() == CatalogueStatus.TRADEABLE) {
                invalidPrice = entry.unitPrice() < CatalogueEntry.MIN_TRADEABLE_PRICE
                        || entry.unitPrice() > CatalogueEntry.MAX_UNIT_PRICE;
                if (registered.contains(entry.itemId())) {
                    tradeable++;
                }
                if (entry.source() == PricingSource.RECIPE) {
                    recipePriced++;
                }
            } else if (entry.status() == CatalogueStatus.NON_TRADEABLE) {
                invalidPrice = entry.unitPrice() != 0L;
                if (registered.contains(entry.itemId())) {
                    nonTradeable++;
                }
            } else {
                invalidPrice = true;
            }
            if (invalidPrice) {
                invalidPriceIds.add(entry.itemId().toString());
            }
        }
        TreeSet<String> missingOverrideIds = new TreeSet<>();
        if (overrideIds != null) {
            for (ResourceLocation overrideId : overrideIds) {
                if (overrideId != null && !registered.contains(overrideId)) {
                    missingOverrideIds.add(overrideId.toString());
                }
            }
        }
        TreeMap<String, NamespaceReport> namespaces = buildNamespaceReports(registered, safeEntries,
                unresolvedIds, duplicateIds, invalidPriceIds, unknownCategoryIds, overrideIds);
        int duplicateCount = duplicateIds.size();
        int invalidPriceCount = invalidPriceIds.size();
        int unknownCategoryCount = unknownCategoryIds.size();
        int missingOverrideCount = missingOverrideIds.size();
        int totalEntries = safeEntries.size();
        int totalRegistered = registered.size();
        return new CatalogueReport(catalogueVersion, totalRegistered, totalEntries, tradeable,
                nonTradeable, namespaces, unresolvedIds.size(), List.copyOf(unresolvedIds),
                duplicateCount, List.copyOf(duplicateIds), invalidPriceCount,
                List.copyOf(invalidPriceIds), unknownCategoryCount, List.copyOf(unknownCategoryIds),
                missingOverrideCount, List.copyOf(missingOverrideIds), anchorFormulaCount,
                recipePriced, recipeReport == null ? CatalogueReport.RecipeReport.EMPTY : recipeReport);
    }

    private static TreeMap<String, NamespaceReport> buildNamespaceReports(
            Set<ResourceLocation> registered, List<CatalogueEntry> entries,
            Set<String> unresolvedIds, Set<String> duplicateIds, Set<String> invalidPriceIds,
            Set<String> unknownCategoryIds, Collection<ResourceLocation> overrideIds) {
        TreeMap<String, MutableNamespace> stats = new TreeMap<>();
        for (ResourceLocation id : registered) {
            stats.computeIfAbsent(id.getNamespace(), key -> new MutableNamespace()).total++;
        }
        for (CatalogueEntry entry : entries) {
            String namespace = entry.itemId().getNamespace();
            MutableNamespace bucket = stats.computeIfAbsent(namespace, key -> new MutableNamespace());
            if (registered.contains(entry.itemId())) {
                if (entry.status() == CatalogueStatus.TRADEABLE) {
                    bucket.priced++;
                } else if (entry.status() == CatalogueStatus.NON_TRADEABLE) {
                    bucket.nonTradeable++;
                }
            }
        }
        countByNamespace(stats, unresolvedIds, (bucket) -> bucket.unresolved++);
        countByNamespace(stats, duplicateIds, (bucket) -> bucket.duplicates++);
        countByNamespace(stats, invalidPriceIds, (bucket) -> bucket.invalidPrices++);
        countByNamespace(stats, unknownCategoryIds, (bucket) -> bucket.unknownCategories++);
        if (overrideIds != null) {
            for (ResourceLocation id : overrideIds) {
                if (id != null) {
                    stats.computeIfAbsent(id.getNamespace(), key -> new MutableNamespace());
                }
            }
        }
        TreeMap<String, NamespaceReport> result = new TreeMap<>();
        for (Map.Entry<String, MutableNamespace> entry : stats.entrySet()) {
            MutableNamespace value = entry.getValue();
            result.put(entry.getKey(), new NamespaceReport(value.total, value.priced, value.nonTradeable,
                    value.unresolved, value.duplicates, value.invalidPrices, value.unknownCategories));
        }
        return result;
    }

    private static void countByNamespace(TreeMap<String, MutableNamespace> stats,
            Set<String> ids, java.util.function.Consumer<MutableNamespace> action) {
        for (String id : ids) {
            int colon = id.indexOf(':');
            String namespace = colon > 0 ? id.substring(0, colon) : "minecraft";
            action.accept(stats.computeIfAbsent(namespace, key -> new MutableNamespace()));
        }
    }

    private static final class MutableNamespace {
        int total;
        int priced;
        int nonTradeable;
        int unresolved;
        int duplicates;
        int invalidPrices;
        int unknownCategories;
    }
}

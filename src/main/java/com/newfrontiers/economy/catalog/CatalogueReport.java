// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy.catalog;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Deterministic validation/report snapshot for a built item catalogue. */
public record CatalogueReport(
        int catalogueVersion,
        int totalRegistered,
        int totalEntries,
        int tradeableCount,
        int nonTradeableCount,
        Map<String, NamespaceReport> namespaces,
        int unresolvedCount,
        List<String> unresolvedIds,
        int duplicateCount,
        List<String> duplicateIds,
        int invalidPriceCount,
        List<String> invalidPriceIds,
        int unknownCategoryCount,
        List<String> unknownCategoryIds,
        int missingOverrideCount,
        List<String> missingOverrideIds,
        int anchorFormulaCount,
        int recipePricedCount,
        RecipeReport recipeReport) {

    public record NamespaceReport(int total, int priced, int nonTradeable, int unresolved,
            int duplicates, int invalidPrices, int unknownCategories) {
    }

    public record RecipeReport(
            int recipesConsidered,
            int recipesUsed,
            int multiOutputRecipes,
            int unavailableIngredientRecipes,
            List<String> unavailableIngredientRecipeIds,
            int divergentAlternativeRecipes,
            List<String> divergentAlternativeRecipeIds,
            int divergentAlternativeItems,
            List<String> divergentAlternativeItemIds,
            int cycleItems,
            List<String> cycleItemIds,
            int zeroLoopRecipes,
            List<String> zeroLoopRecipeIds,
            int nonConvergentItems,
            List<String> nonConvergentItemIds,
            int skippedRecipes,
            List<String> skippedRecipeEntries) {
        public static final RecipeReport EMPTY = new RecipeReport(0, 0, 0, 0, List.of(), 0, List.of(),
                0, List.of(), 0, List.of(), 0, List.of(), 0, List.of(), 0, List.of());

        public RecipeReport {
            unavailableIngredientRecipeIds = sortedCopy(unavailableIngredientRecipeIds);
            divergentAlternativeRecipeIds = sortedCopy(divergentAlternativeRecipeIds);
            divergentAlternativeItemIds = sortedCopy(divergentAlternativeItemIds);
            cycleItemIds = sortedCopy(cycleItemIds);
            zeroLoopRecipeIds = sortedCopy(zeroLoopRecipeIds);
            nonConvergentItemIds = sortedCopy(nonConvergentItemIds);
            skippedRecipeEntries = sortedCopy(skippedRecipeEntries);
        }
    }

    public CatalogueReport {
        TreeMap<String, NamespaceReport> sortedNamespaces = new TreeMap<>(
                namespaces == null ? Map.of() : namespaces);
        namespaces = Collections.unmodifiableMap(sortedNamespaces);
        unresolvedIds = sortedCopy(unresolvedIds);
        duplicateIds = sortedCopy(duplicateIds);
        invalidPriceIds = sortedCopy(invalidPriceIds);
        unknownCategoryIds = sortedCopy(unknownCategoryIds);
        missingOverrideIds = sortedCopy(missingOverrideIds);
        recipeReport = recipeReport == null ? RecipeReport.EMPTY : recipeReport;
    }

    public boolean valid() {
        return unresolvedCount == 0
                && duplicateCount == 0
                && invalidPriceCount == 0
                && unknownCategoryCount == 0
                && missingOverrideCount == 0
                && totalEntries == totalRegistered
                && tradeableCount + nonTradeableCount == totalEntries;
    }

    public List<String> summaryLines() {
        List<String> lines = new ArrayList<>();
        lines.add("ItemCatalogue report valid=" + valid() + " version=" + catalogueVersion);
        lines.add("totals: registered=" + totalRegistered + " entries=" + totalEntries
                + " tradeable=" + tradeableCount + " nonTradeable=" + nonTradeableCount
                + " unresolved=" + unresolvedCount + " duplicates=" + duplicateCount
                + " invalidPrices=" + invalidPriceCount + " unknownCategories=" + unknownCategoryCount
                + " missingOverrides=" + missingOverrideCount
                + " anchorFormula=" + anchorFormulaCount + " recipePriced=" + recipePricedCount);
        lines.add("recipes: considered=" + recipeReport.recipesConsidered()
                + " used=" + recipeReport.recipesUsed()
                + " multiOutput=" + recipeReport.multiOutputRecipes()
                + " unavailable=" + recipeReport.unavailableIngredientRecipes()
                + " divergentRecipes=" + recipeReport.divergentAlternativeRecipes()
                + " divergentItems=" + recipeReport.divergentAlternativeItems()
                + " cycles=" + recipeReport.cycleItems()
                + " zeroLoops=" + recipeReport.zeroLoopRecipes()
                + " nonConvergent=" + recipeReport.nonConvergentItems()
                + " skipped=" + recipeReport.skippedRecipes());
        for (Map.Entry<String, NamespaceReport> entry : namespaces.entrySet()) {
            NamespaceReport stats = entry.getValue();
            lines.add("namespace " + entry.getKey() + ": total=" + stats.total()
                    + " priced=" + stats.priced() + " tradeable=" + stats.priced()
                    + " nonTradeable=" + stats.nonTradeable() + " unresolved=" + stats.unresolved()
                    + " duplicates=" + stats.duplicates() + " invalidPrices=" + stats.invalidPrices()
                    + " unknownCategories=" + stats.unknownCategories());
        }
        for (String id : unresolvedIds) {
            lines.add("unresolved: " + id);
        }
        for (String id : duplicateIds) {
            lines.add("duplicate: " + id);
        }
        for (String id : invalidPriceIds) {
            lines.add("invalidPrice: " + id);
        }
        for (String id : unknownCategoryIds) {
            lines.add("unknownCategory: " + id);
        }
        for (String id : missingOverrideIds) {
            lines.add("missingOverride: " + id);
        }
        for (String id : recipeReport.unavailableIngredientRecipeIds()) {
            lines.add("recipeUnavailableIngredient: " + id);
        }
        for (String id : recipeReport.divergentAlternativeRecipeIds()) {
            lines.add("recipeDivergentAlternatives: " + id);
        }
        for (String id : recipeReport.divergentAlternativeItemIds()) {
            lines.add("itemDivergentAlternatives: " + id);
        }
        for (String id : recipeReport.cycleItemIds()) {
            lines.add("recipeCycle: " + id);
        }
        for (String id : recipeReport.zeroLoopRecipeIds()) {
            lines.add("recipeZeroLoop: " + id);
        }
        for (String id : recipeReport.nonConvergentItemIds()) {
            lines.add("recipeNonConvergent: " + id);
        }
        for (String entry : recipeReport.skippedRecipeEntries()) {
            lines.add("recipeSkipped: " + entry);
        }
        int omittedSkipped = recipeReport.skippedRecipes() - recipeReport.skippedRecipeEntries().size();
        if (omittedSkipped > 0) {
            lines.add("recipeSkippedTruncated: " + omittedSkipped
                    + " additional skipped recipe diagnostics omitted");
        }
        return List.copyOf(lines);
    }

    public String summary() {
        return String.join("\n", summaryLines());
    }

    static List<String> sortedCopy(List<String> values) {
        ArrayList<String> copy = new ArrayList<>(values == null ? List.of() : values);
        copy.sort(String::compareTo);
        return List.copyOf(copy);
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy.catalog;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import net.minecraft.resources.ResourceLocation;

/**
 * Fixed-point recipe-aware valuation with bounded iterations and exploit diagnostics.
 *
 * <p>Recipe evaluation is valuation only: it never performs conversion or mints currency.
 * Explicit overrides and anchor-category entries are fixed inputs and are never replaced by a
 * derived recipe price. Cyclic, near-zero, unavailable, divergent and non-convergent recipes are
 * excluded from derivation and reported deterministically.</p>
 */
final class RecipeValuator {
    private static final Comparator<ResourceLocation> ID_ORDER =
            Comparator.comparing(ResourceLocation::toString);

    record Result(Map<ResourceLocation, Long> recipePrices,
            Map<ResourceLocation, ResourceLocation> usedRecipes,
            CatalogueReport.RecipeReport report) {
    }

    private record Candidate(long price, ResourceLocation recipeId) {
    }

    private static final class EvalRecipe {
        final ResourceLocation id;
        final List<List<ResourceLocation>> ingredients;
        final LinkedHashMap<ResourceLocation, Long> outputCounts;
        final Set<ResourceLocation> eligibleOutputs;

        EvalRecipe(ResourceLocation id, List<List<ResourceLocation>> ingredients,
                LinkedHashMap<ResourceLocation, Long> outputCounts, Set<ResourceLocation> eligibleOutputs) {
            this.id = id;
            this.ingredients = ingredients;
            this.outputCounts = outputCounts;
            this.eligibleOutputs = eligibleOutputs;
        }
    }

    private RecipeValuator() {
    }

    static Result evaluate(Set<ResourceLocation> eligibleIds,
            Map<ResourceLocation, Long> initialPrices,
            Set<ResourceLocation> tradeableIds,
            RecipeSnapshot snapshot,
            CatalogueConfig.Formula formula) {
        TreeSet<ResourceLocation> eligible = new TreeSet<>(ID_ORDER);
        eligible.addAll(eligibleIds);
        TreeSet<ResourceLocation> tradeable = new TreeSet<>(ID_ORDER);
        tradeable.addAll(tradeableIds);

        TreeSet<String> unavailableIds = new TreeSet<>();
        TreeSet<String> zeroLoopIds = new TreeSet<>();
        TreeSet<String> divergentRecipeIds = new TreeSet<>();
        TreeSet<String> divergentItemIds = new TreeSet<>();
        TreeSet<String> multiOutputIds = new TreeSet<>();
        int considered = 0;
        List<EvalRecipe> usable = new ArrayList<>();

        for (RecipeSnapshot.RecipeDef recipe : snapshot.recipes()) {
            LinkedHashMap<ResourceLocation, Long> outputCounts = new LinkedHashMap<>();
            for (RecipeSnapshot.OutputDef output : recipe.outputs()) {
                outputCounts.merge(output.itemId(), (long) output.count(), RecipeValuator::saturatingAdd);
            }
            TreeSet<ResourceLocation> eligibleOutputs = new TreeSet<>(ID_ORDER);
            for (ResourceLocation outputId : outputCounts.keySet()) {
                if (eligible.contains(outputId)) {
                    eligibleOutputs.add(outputId);
                }
            }
            if (eligibleOutputs.isEmpty()) {
                continue;
            }
            considered++;
            if (outputCounts.size() > 1) {
                multiOutputIds.add(recipe.id().toString());
            }
            if (recipe.ingredients().isEmpty()) {
                zeroLoopIds.add(recipe.id().toString());
                continue;
            }
            boolean unavailable = false;
            List<List<ResourceLocation>> groups = new ArrayList<>();
            for (List<ResourceLocation> group : recipe.ingredients()) {
                TreeSet<ResourceLocation> pricedAlternatives = new TreeSet<>(ID_ORDER);
                for (ResourceLocation alternative : group) {
                    if (tradeable.contains(alternative)) {
                        pricedAlternatives.add(alternative);
                    }
                }
                if (pricedAlternatives.isEmpty()) {
                    unavailable = true;
                    break;
                }
                groups.add(List.copyOf(pricedAlternatives));
            }
            if (unavailable) {
                unavailableIds.add(recipe.id().toString());
                continue;
            }
            usable.add(new EvalRecipe(recipe.id(), List.copyOf(groups), outputCounts, eligibleOutputs));
        }

        TreeSet<ResourceLocation> cycleItems = detectCycleItems(eligible, usable);
        TreeSet<String> cycleIds = new TreeSet<>();
        for (ResourceLocation id : cycleItems) {
            cycleIds.add(id.toString());
        }

        TreeMap<ResourceLocation, Long> prices = new TreeMap<>(ID_ORDER);
        prices.putAll(initialPrices);
        TreeMap<ResourceLocation, Candidate> chosen = new TreeMap<>(ID_ORDER);
        boolean converged = false;
        TreeSet<String> lastChanged = new TreeSet<>();
        for (int iteration = 0; iteration < formula.maxIterations(); iteration++) {
            Map<ResourceLocation, List<Candidate>> candidates = new HashMap<>();
            for (EvalRecipe recipe : usable) {
                evaluateRecipe(recipe, prices, tradeable, eligible, cycleItems, formula,
                        divergentRecipeIds, zeroLoopIds, candidates);
            }
            chosen = new TreeMap<>(ID_ORDER);
            List<ResourceLocation> candidateItems = new ArrayList<>(candidates.keySet());
            candidateItems.sort(ID_ORDER);
            for (ResourceLocation itemId : candidateItems) {
                List<Candidate> list = candidates.get(itemId);
                if (list == null || list.isEmpty()) {
                    continue;
                }
                long minPrice = Long.MAX_VALUE;
                long maxPrice = 0L;
                Candidate best = null;
                for (Candidate candidate : list) {
                    minPrice = Math.min(minPrice, candidate.price());
                    maxPrice = Math.max(maxPrice, candidate.price());
                    if (best == null || candidate.price() < best.price()
                            || (candidate.price() == best.price()
                                    && ID_ORDER.compare(candidate.recipeId(), best.recipeId()) < 0)) {
                        best = candidate;
                    }
                }
                if (list.size() > 1 && maxPrice * 100L > minPrice * formula.divergenceRatioPercent()) {
                    divergentItemIds.add(itemId.toString());
                    continue;
                }
                chosen.put(itemId, best);
            }
            TreeMap<ResourceLocation, Long> next = new TreeMap<>(ID_ORDER);
            next.putAll(prices);
            lastChanged.clear();
            for (ResourceLocation itemId : eligible) {
                long fallback = initialPrices.getOrDefault(itemId, formula.defaultBasePrice());
                long value = fallback;
                if (!cycleItems.contains(itemId) && !divergentItemIds.contains(itemId.toString())) {
                    Candidate candidate = chosen.get(itemId);
                    if (candidate != null) {
                        value = clamp(candidate.price(), formula);
                    }
                }
                if (prices.getOrDefault(itemId, fallback) != value) {
                    lastChanged.add(itemId.toString());
                }
                next.put(itemId, value);
            }
            if (next.equals(prices)) {
                converged = true;
                break;
            }
            prices = next;
        }

        Map<ResourceLocation, Long> recipePrices = new TreeMap<>(ID_ORDER);
        Map<ResourceLocation, ResourceLocation> usedRecipes = new TreeMap<>(ID_ORDER);
        TreeSet<String> nonConvergentIds = new TreeSet<>();
        if (!converged) {
            nonConvergentIds.addAll(lastChanged);
        } else {
            for (Map.Entry<ResourceLocation, Candidate> entry : chosen.entrySet()) {
                ResourceLocation itemId = entry.getKey();
                if (cycleItems.contains(itemId) || divergentItemIds.contains(itemId.toString())) {
                    continue;
                }
                long price = prices.getOrDefault(itemId,
                        initialPrices.getOrDefault(itemId, formula.defaultBasePrice()));
                recipePrices.put(itemId, price);
                usedRecipes.put(itemId, entry.getValue().recipeId());
            }
        }
        TreeSet<String> usedRecipeIds = new TreeSet<>();
        for (ResourceLocation recipeId : usedRecipes.values()) {
            usedRecipeIds.add(recipeId.toString());
        }
        CatalogueReport.RecipeReport report = new CatalogueReport.RecipeReport(
                considered,
                usedRecipeIds.size(),
                multiOutputIds.size(),
                unavailableIds.size(), List.copyOf(unavailableIds),
                divergentRecipeIds.size(), List.copyOf(divergentRecipeIds),
                divergentItemIds.size(), List.copyOf(divergentItemIds),
                cycleIds.size(), List.copyOf(cycleIds),
                zeroLoopIds.size(), List.copyOf(zeroLoopIds),
                nonConvergentIds.size(), List.copyOf(nonConvergentIds),
                snapshot.skipped().size(), snapshot.skipped());
        return new Result(Map.copyOf(recipePrices), Map.copyOf(usedRecipes), report);
    }

    private static void evaluateRecipe(EvalRecipe recipe, Map<ResourceLocation, Long> prices,
            Set<ResourceLocation> tradeable, Set<ResourceLocation> eligible,
            Set<ResourceLocation> cycleItems, CatalogueConfig.Formula formula,
            Set<String> divergentRecipeIds, Set<String> zeroLoopIds,
            Map<ResourceLocation, List<Candidate>> candidates) {
        boolean hasNonCycleOutput = false;
        for (ResourceLocation outputId : recipe.eligibleOutputs) {
            if (!cycleItems.contains(outputId)) {
                hasNonCycleOutput = true;
                break;
            }
        }
        if (!hasNonCycleOutput) {
            return;
        }
        long cost = 0L;
        for (List<ResourceLocation> group : recipe.ingredients) {
            long minPrice = Long.MAX_VALUE;
            long maxPrice = 0L;
            for (ResourceLocation alternative : group) {
                if (!tradeable.contains(alternative)) {
                    continue;
                }
                Long price = prices.get(alternative);
                if (price == null) {
                    continue;
                }
                minPrice = Math.min(minPrice, price);
                maxPrice = Math.max(maxPrice, price);
            }
            if (minPrice == Long.MAX_VALUE || minPrice <= 0L) {
                return;
            }
            if (maxPrice * 100L > minPrice * formula.divergenceRatioPercent()) {
                divergentRecipeIds.add(recipe.id.toString());
                return;
            }
            cost = saturatingAdd(cost, minPrice);
        }
        if (cost <= 0L) {
            zeroLoopIds.add(recipe.id.toString());
            return;
        }
        long withMargin = saturatingMultiply(cost, 100L + formula.recipeMarginPercent()) / 100L;
        if (withMargin <= 0L) {
            zeroLoopIds.add(recipe.id.toString());
            return;
        }
        int outputKinds = recipe.outputCounts.size();
        List<Long> units = new ArrayList<>();
        List<ResourceLocation> outputIds = new ArrayList<>();
        for (Map.Entry<ResourceLocation, Long> output : recipe.outputCounts.entrySet()) {
            long denominator = saturatingMultiply(outputKinds, output.getValue());
            long unit = denominator <= 0L ? 0L : withMargin / denominator;
            if (unit < formula.nearZeroThreshold()) {
                zeroLoopIds.add(recipe.id.toString());
                return;
            }
            units.add(clamp(unit, formula));
            outputIds.add(output.getKey());
        }
        for (int index = 0; index < outputIds.size(); index++) {
            ResourceLocation outputId = outputIds.get(index);
            if (!eligible.contains(outputId) || cycleItems.contains(outputId)) {
                continue;
            }
            candidates.computeIfAbsent(outputId, key -> new ArrayList<>())
                    .add(new Candidate(units.get(index), recipe.id));
        }
    }

    private static TreeSet<ResourceLocation> detectCycleItems(Set<ResourceLocation> eligible,
            List<EvalRecipe> usable) {
        TreeMap<ResourceLocation, SortedSet<ResourceLocation>> graph = new TreeMap<>(ID_ORDER);
        for (ResourceLocation id : eligible) {
            graph.put(id, new TreeSet<>(ID_ORDER));
        }
        for (EvalRecipe recipe : usable) {
            for (ResourceLocation outputId : recipe.eligibleOutputs) {
                SortedSet<ResourceLocation> edges = graph.get(outputId);
                if (edges == null) {
                    continue;
                }
                for (List<ResourceLocation> group : recipe.ingredients) {
                    for (ResourceLocation alternative : group) {
                        if (eligible.contains(alternative)) {
                            edges.add(alternative);
                        }
                    }
                }
            }
        }
        TreeSet<ResourceLocation> cycle = new TreeSet<>(ID_ORDER);
        Map<ResourceLocation, Integer> index = new HashMap<>();
        Map<ResourceLocation, Integer> low = new HashMap<>();
        TreeSet<ResourceLocation> onStack = new TreeSet<>(ID_ORDER);
        ArrayList<ResourceLocation> stack = new ArrayList<>();
        int[] counter = {0};
        for (ResourceLocation node : graph.keySet()) {
            if (!index.containsKey(node)) {
                strongConnect(node, graph, index, low, onStack, stack, counter, cycle);
            }
        }
        return cycle;
    }

    private static void strongConnect(ResourceLocation node,
            TreeMap<ResourceLocation, SortedSet<ResourceLocation>> graph,
            Map<ResourceLocation, Integer> index, Map<ResourceLocation, Integer> low,
            Set<ResourceLocation> onStack, ArrayList<ResourceLocation> stack, int[] counter,
            TreeSet<ResourceLocation> cycle) {
        index.put(node, counter[0]);
        low.put(node, counter[0]);
        counter[0]++;
        stack.add(node);
        onStack.add(node);
        for (ResourceLocation next : graph.getOrDefault(node, new TreeSet<>(ID_ORDER))) {
            if (!index.containsKey(next)) {
                strongConnect(next, graph, index, low, onStack, stack, counter, cycle);
                low.put(node, Math.min(low.get(node), low.get(next)));
            } else if (onStack.contains(next)) {
                low.put(node, Math.min(low.get(node), index.get(next)));
            }
        }
        if (low.get(node).equals(index.get(node))) {
            ArrayList<ResourceLocation> component = new ArrayList<>();
            while (true) {
                ResourceLocation member = stack.remove(stack.size() - 1);
                onStack.remove(member);
                component.add(member);
                if (member.equals(node)) {
                    break;
                }
            }
            boolean selfLoop = component.size() == 1
                    && graph.getOrDefault(node, new TreeSet<>(ID_ORDER)).contains(node);
            if (component.size() > 1 || selfLoop) {
                cycle.addAll(component);
            }
        }
    }

    private static long clamp(long price, CatalogueConfig.Formula formula) {
        long max = Math.min(formula.maxPrice(), CatalogueEntry.MAX_UNIT_PRICE);
        return Math.max(CatalogueEntry.MIN_TRADEABLE_PRICE, Math.min(max, price));
    }

    static long saturatingAdd(long left, long right) {
        if (left < 0L || right < 0L) {
            return Long.MAX_VALUE;
        }
        if (left > Long.MAX_VALUE - right) {
            return Long.MAX_VALUE;
        }
        return left + right;
    }

    static long saturatingMultiply(long left, long right) {
        if (left <= 0L || right <= 0L) {
            return 0L;
        }
        if (left > Long.MAX_VALUE / right) {
            return Long.MAX_VALUE;
        }
        return left * right;
    }
}

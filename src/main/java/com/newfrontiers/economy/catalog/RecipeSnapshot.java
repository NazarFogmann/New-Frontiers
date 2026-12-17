// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy.catalog;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.resources.ResourceLocation;

/**
 * Pure, deterministic recipe snapshot used for recipe-aware valuation.
 *
 * <p>Each recipe lists ingredient groups (OR alternatives within a group, AND across groups) and
 * one or more outputs. Output order is preserved with the primary product first; additional
 * outputs are by-products. The runtime extractor fills this with safely extractable vanilla and
 * reflective processing/multi-output recipes; unsupported classes are recorded in
 * {@link #skipped()} (bounded to representative entries, with the full count in
 * {@link #skippedTotal()}).</p>
 */
public record RecipeSnapshot(List<RecipeDef> recipes, List<String> skipped, int skippedTotal) {
    public static final RecipeSnapshot EMPTY = new RecipeSnapshot(List.of(), List.of(), 0);

    public RecipeSnapshot(List<RecipeDef> recipes, List<String> skipped) {
        this(recipes, skipped, skipped == null ? 0 : skipped.size());
    }

    public RecipeSnapshot {
        List<RecipeDef> sorted = new ArrayList<>(recipes == null ? List.of() : recipes);
        sorted.sort(Comparator.comparing(recipe -> recipe.id().toString()));
        recipes = List.copyOf(sorted);
        List<String> skippedCopy = new ArrayList<>(skipped == null ? List.of() : skipped);
        skippedCopy.sort(String::compareTo);
        skipped = List.copyOf(skippedCopy);
        skippedTotal = Math.max(skipped.size(), skippedTotal);
    }

    public record RecipeDef(ResourceLocation id, String type,
            List<List<ResourceLocation>> ingredients, List<OutputDef> outputs) {
        public RecipeDef {
            if (id == null) {
                throw new IllegalArgumentException("recipe id is required");
            }
            type = type == null ? "unknown" : type;
            List<List<ResourceLocation>> ingredientCopy = new ArrayList<>();
            for (List<ResourceLocation> group : ingredients == null ? List.<List<ResourceLocation>>of() : ingredients) {
                List<ResourceLocation> alternatives = new ArrayList<>();
                if (group != null) {
                    for (ResourceLocation alternative : group) {
                        if (alternative != null) {
                            alternatives.add(alternative);
                        }
                    }
                }
                alternatives.sort(Comparator.comparing(ResourceLocation::toString));
                ingredientCopy.add(List.copyOf(alternatives));
            }
            ingredients = List.copyOf(ingredientCopy);
            if (outputs == null || outputs.isEmpty()) {
                throw new IllegalArgumentException("recipe " + id + " requires at least one output");
            }
            outputs = List.copyOf(outputs);
        }
    }

    public record OutputDef(ResourceLocation itemId, int count) {
        public OutputDef {
            if (itemId == null) {
                throw new IllegalArgumentException("output item id is required");
            }
            if (count < 1 || count > 1000) {
                throw new IllegalArgumentException("output count out of bounds: " + count);
            }
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy.catalog;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.economy.ItemResource;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.item.crafting.SmithingTransformRecipe;
import net.minecraft.world.item.crafting.StonecutterRecipe;

/**
 * Lazy runtime item catalogue service enumerating {@link BuiltInRegistries#ITEM} for the in-scope
 * namespaces ({@code minecraft}, {@code create}, {@code superbwarfare}) by registry id only.
 *
 * <p>Recipe extraction is defensive and reflective: vanilla shaped/shapeless/cooking/
 * stonecutting/smithing-transform recipes and mod processing/multi-output recipes (Create 6.0.10
 * {@code getRollableResults}/{@code getResults} adapters) are read; unknown mod recipe classes are
 * skipped and deterministically reported with bounded diagnostics. Unit tests use
 * {@link ItemCatalogueBuilder} directly with synthetic ids.</p>
 */
public final class ItemCatalogueService {
    public static final Set<String> SCOPE_NAMESPACES = Set.of("minecraft", "create", "superbwarfare");
    public static final int MAX_SKIPPED_RECIPE_DIAGNOSTICS = 64;
    private static final Comparator<ResourceLocation> ID_ORDER =
            Comparator.comparing(ResourceLocation::toString);

    private static volatile ItemCatalogueService current;
    private static volatile MinecraftServer boundServer;

    private final ItemCatalogue catalogue;
    private final CatalogueLookup lookup;

    private ItemCatalogueService(ItemCatalogue catalogue) {
        this.catalogue = catalogue;
        this.lookup = new CatalogueLookup(catalogue);
    }

    public ItemCatalogue catalogue() {
        return catalogue;
    }

    public CatalogueLookup lookup() {
        return lookup;
    }

    public CatalogueReport report() {
        return catalogue.report();
    }

    public Optional<StackValuation> value(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return Optional.empty();
        }
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        Optional<CatalogueEntry> entry = catalogue.find(id);
        if (entry.isEmpty() || !entry.get().isTradeable()) {
            return Optional.empty();
        }
        return Optional.of(ItemValuator.stack(entry.get(), stack));
    }

    public Optional<ItemValuation> value(ItemResource resource) {
        if (resource == null) {
            return Optional.empty();
        }
        Optional<CatalogueEntry> entry = catalogue.find(resource.itemId());
        if (entry.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(ItemValuator.value(entry.get(), resource));
    }

    /** Lazy entry point: builds once per server instance and logs the validation summary. */
    public static synchronized ItemCatalogueService ensure(MinecraftServer server) {
        if (current == null || boundServer != server) {
            ItemCatalogueService built = build(server);
            current = built;
            boundServer = server;
            for (String line : built.report().summaryLines()) {
                NewFrontiers.LOGGER.info("ItemCatalogue: {}", line);
            }
        }
        return current;
    }

    public static Optional<ItemCatalogueService> current() {
        return Optional.ofNullable(current);
    }

    /** Test hook: installs a synthetic service as the active runtime authority until {@link #clear()}. */
    static synchronized void activate(ItemCatalogueService service) {
        current = service;
        boundServer = null;
    }

    public static synchronized void clear() {
        current = null;
        boundServer = null;
    }

    public static ItemCatalogueService build(MinecraftServer server) {
        List<ResourceLocation> ids = extractRegisteredIds();
        RecipeSnapshot snapshot = extractRecipes(server);
        CatalogueConfig config = CatalogueConfig.defaults();
        ItemCatalogue catalogue = ItemCatalogueBuilder.build(ids, config, snapshot);
        return new ItemCatalogueService(catalogue);
    }

    public static ItemCatalogueService withConfig(Collection<ResourceLocation> ids,
            CatalogueConfig config, RecipeSnapshot recipes) {
        return new ItemCatalogueService(ItemCatalogueBuilder.build(ids, config, recipes));
    }

    public static List<ResourceLocation> extractRegisteredIds() {
        TreeSet<ResourceLocation> ids = new TreeSet<>(ID_ORDER);
        for (ResourceLocation id : BuiltInRegistries.ITEM.keySet()) {
            if (id != null && SCOPE_NAMESPACES.contains(id.getNamespace())) {
                ids.add(id);
            }
        }
        return List.copyOf(ids);
    }

    public static RecipeSnapshot extractRecipes(MinecraftServer server) {
        if (server == null) {
            return RecipeSnapshot.EMPTY;
        }
        try {
            var manager = server.getRecipeManager();
            if (manager == null) {
                return RecipeSnapshot.EMPTY;
            }
            var registries = server.registryAccess();
            Collection<RecipeHolder<?>> holders = manager.getRecipes();
            List<RecipeSnapshot.RecipeDef> defs = new ArrayList<>();
            List<String> skipped = new ArrayList<>();
            for (RecipeHolder<?> holder : holders) {
                if (holder == null || holder.id() == null || holder.value() == null) {
                    continue;
                }
                String recipeId = holder.id().toString();
                try {
                    Recipe<?> recipe = holder.value();
                    ResourceLocation typeKey = BuiltInRegistries.RECIPE_TYPE.getKey(recipe.getType());
                    String type = typeKey == null ? "unknown" : typeKey.toString();
                    boolean vanilla = isSupportedVanillaRecipe(recipe);
                    boolean reflective = ReflectiveRecipeAdapter.supports(recipe);
                    if (!vanilla && !reflective) {
                        skipped.add(recipeId + " (" + type + "): unsupported or mod recipe class "
                                + recipe.getClass().getSimpleName());
                        continue;
                    }
                    List<RecipeSnapshot.OutputDef> outputs = new ArrayList<>();
                    if (reflective) {
                        outputs.addAll(ReflectiveRecipeAdapter.outputs(recipe));
                    }
                    if (outputs.isEmpty()) {
                        ItemStack result = recipe.getResultItem(registries);
                        if (result != null && !result.isEmpty()) {
                            ReflectiveRecipeAdapter.addOutput(result, 1F, outputs);
                        }
                    }
                    if (outputs.isEmpty()) {
                        skipped.add(recipeId + " (" + type + "): empty or dynamic result");
                        continue;
                    }
                    List<List<ResourceLocation>> ingredients = new ArrayList<>();
                    boolean badIngredient = false;
                    String badReason = "";
                    if (recipe instanceof SmithingTransformRecipe smithing) {
                        for (String fieldName : List.of("template", "base", "addition")) {
                            Object raw = readField(smithing, fieldName);
                            if (!(raw instanceof Ingredient ingredient)) {
                                badIngredient = true;
                                badReason = "missing smithing " + fieldName + " ingredient";
                                break;
                            }
                            if (ingredient.isEmpty()) {
                                badIngredient = true;
                                badReason = "empty smithing " + fieldName + " ingredient";
                                break;
                            }
                            List<ResourceLocation> alternatives = ingredientIds(ingredient);
                            if (alternatives.isEmpty()) {
                                badIngredient = true;
                                badReason = "unresolved smithing " + fieldName + " ingredient";
                                break;
                            }
                            ingredients.add(alternatives);
                        }
                    } else {
                        NonNullList<Ingredient> list = recipe.getIngredients();
                        if (list != null) {
                            for (Ingredient ingredient : list) {
                                if (ingredient == null || ingredient.isEmpty()) {
                                    continue;
                                }
                                List<ResourceLocation> alternatives = ingredientIds(ingredient);
                                if (alternatives.isEmpty()) {
                                    badIngredient = true;
                                    badReason = "unresolved ingredient";
                                    break;
                                }
                                ingredients.add(alternatives);
                            }
                        }
                    }
                    if (badIngredient) {
                        skipped.add(recipeId + " (" + type + "): " + badReason);
                        continue;
                    }
                    if (ingredients.isEmpty()) {
                        skipped.add(recipeId + " (" + type + "): no ingredients");
                        continue;
                    }
                    defs.add(new RecipeSnapshot.RecipeDef(holder.id(), type, ingredients, outputs));
                } catch (Throwable error) {
                    skipped.add(recipeId + ": extraction failed ("
                            + error.getClass().getSimpleName() + ")");
                }
            }
            int skippedTotal = skipped.size();
            java.util.Collections.sort(skipped);
            List<String> boundedSkipped = skipped.size() <= MAX_SKIPPED_RECIPE_DIAGNOSTICS
                    ? skipped
                    : new ArrayList<>(skipped.subList(0, MAX_SKIPPED_RECIPE_DIAGNOSTICS));
            return new RecipeSnapshot(defs, boundedSkipped, skippedTotal);
        } catch (Throwable error) {
            return RecipeSnapshot.EMPTY;
        }
    }

    private static boolean isSupportedVanillaRecipe(Recipe<?> recipe) {
        return recipe instanceof ShapedRecipe
                || recipe instanceof ShapelessRecipe
                || recipe instanceof AbstractCookingRecipe
                || recipe instanceof StonecutterRecipe
                || recipe instanceof SmithingTransformRecipe;
    }

    private static List<ResourceLocation> ingredientIds(Ingredient ingredient) {
        TreeSet<ResourceLocation> ids = new TreeSet<>(ID_ORDER);
        try {
            ItemStack[] stacks = ingredient.getItems();
            if (stacks != null) {
                for (ItemStack stack : stacks) {
                    if (stack == null || stack.isEmpty()) {
                        continue;
                    }
                    ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
                    if (id != null) {
                        ids.add(id);
                    }
                }
            }
        } catch (Throwable ignored) {
            return List.of();
        }
        return List.copyOf(ids);
    }

    private static Object readField(Object target, String name) throws ReflectiveOperationException {
        Class<?> cursor = target.getClass();
        while (cursor != null) {
            try {
                Field field = cursor.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(target);
            } catch (NoSuchFieldException ignored) {
                cursor = cursor.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name);
    }
}

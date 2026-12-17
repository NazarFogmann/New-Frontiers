// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class RecipeAdapterTest {
    @BeforeAll
    static void bootstrapRegistries() {
        try {
            Class<?> loadingModList = Class.forName("net.neoforged.fml.loading.LoadingModList");
            java.lang.reflect.Field instance = loadingModList.getDeclaredField("INSTANCE");
            instance.setAccessible(true);
            if (instance.get(null) == null) {
                var of = loadingModList.getMethod("of", List.class, List.class, List.class,
                        List.class, Map.class);
                instance.set(null, of.invoke(null, List.of(), List.of(), List.of(), List.of(), Map.of()));
            }
            net.minecraft.SharedConstants.tryDetectVersion();
            net.minecraft.server.Bootstrap.bootStrap();
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new RuntimeException(e);
        }
    }

    private static ResourceLocation id(String value) {
        return ResourceLocation.parse(value);
    }

    static final class FakeOutput {
        private final ItemStack stack;
        private final float chance;

        FakeOutput(ItemStack stack, float chance) {
            this.stack = stack;
            this.chance = chance;
        }

        public ItemStack getStack() {
            return stack;
        }

        public float getChance() {
            return chance;
        }
    }

    static final class FakeProcessingRecipe {
        private final List<FakeOutput> results;

        FakeProcessingRecipe(List<FakeOutput> results) {
            this.results = results;
        }

        public List<FakeOutput> getRollableResults() {
            return results;
        }
    }

    static final class FakeResultsRecipe {
        private final List<ItemStack> results;

        FakeResultsRecipe(List<ItemStack> results) {
            this.results = results;
        }

        public List<ItemStack> getResults() {
            return results;
        }
    }

    static final class FakeBothRecipes {
        public List<FakeOutput> getRollableResults() {
            return List.of();
        }

        public List<ItemStack> getResults() {
            return List.of(new ItemStack(Items.APPLE, 2));
        }
    }

    static final class FieldOutput {
        private final ItemStack stack = new ItemStack(Items.COAL, 3);
        private final float chance = 0.25F;
    }

    static final class FakeFieldRecipe {
        public List<FieldOutput> getRollableResults() {
            return List.of(new FieldOutput());
        }
    }

    static final class FakeUnsupportedRecipe {
        public String getResults() {
            return "not a collection";
        }
    }

    @Test
    void processingAdapterExtractsAllOutputsCountsAndChanceSafely() throws Exception {
        FakeProcessingRecipe recipe = new FakeProcessingRecipe(List.of(
                new FakeOutput(new ItemStack(Items.IRON_INGOT, 2), 1F),
                new FakeOutput(new ItemStack(Items.GRAVEL, 4), 0.5F),
                new FakeOutput(new ItemStack(Items.COBBLESTONE, 1), 0F),
                new FakeOutput(new ItemStack(Items.DIRT, 1), Float.NaN)));
        assertTrue(ReflectiveRecipeAdapter.supports(recipe));
        List<RecipeSnapshot.OutputDef> outputs = ReflectiveRecipeAdapter.outputs(recipe);
        assertEquals(2, outputs.size());
        assertEquals(id("minecraft:iron_ingot"), outputs.get(0).itemId());
        assertEquals(2, outputs.get(0).count());
        assertEquals(id("minecraft:gravel"), outputs.get(1).itemId());
        assertEquals(2, outputs.get(1).count());
    }

    @Test
    void getResultsAndRollableFallbackAdaptersWork() throws Exception {
        FakeResultsRecipe resultsRecipe = new FakeResultsRecipe(List.of(
                new ItemStack(Items.OAK_PLANKS, 4), new ItemStack(Items.STICK, 2)));
        assertTrue(ReflectiveRecipeAdapter.supports(resultsRecipe));
        List<RecipeSnapshot.OutputDef> planks = ReflectiveRecipeAdapter.outputs(resultsRecipe);
        assertEquals(2, planks.size());
        assertEquals(id("minecraft:oak_planks"), planks.get(0).itemId());
        assertEquals(4, planks.get(0).count());
        assertEquals(id("minecraft:stick"), planks.get(1).itemId());
        assertEquals(2, planks.get(1).count());

        FakeBothRecipes both = new FakeBothRecipes();
        List<RecipeSnapshot.OutputDef> fallback = ReflectiveRecipeAdapter.outputs(both);
        assertEquals(1, fallback.size());
        assertEquals(id("minecraft:apple"), fallback.get(0).itemId());
        assertEquals(2, fallback.get(0).count());
    }

    @Test
    void fieldBasedProcessingOutputUsesDefaultSafeChanceScaling() throws Exception {
        List<RecipeSnapshot.OutputDef> outputs = ReflectiveRecipeAdapter.outputs(new FakeFieldRecipe());
        assertEquals(1, outputs.size());
        assertEquals(id("minecraft:coal"), outputs.get(0).itemId());
        assertEquals(1, outputs.get(0).count());
    }

    @Test
    void unsupportedOutputShapesAreDeterministicallyRejected() {
        assertFalse(ReflectiveRecipeAdapter.supports(new Object()));
        assertSlow(assertThrows(ReflectiveOperationException.class,
                () -> ReflectiveRecipeAdapter.outputs(new FakeUnsupportedRecipe())));
    }

    private static void assertSlow(ReflectiveOperationException error) {
        assertTrue(error.getMessage().contains("unsupported recipe output collection"),
                error.getMessage());
    }

    @Test
    void skippedDiagnosticsAreDeterministicallyBoundedAndReported() {
        RecipeSnapshot snapshot = new RecipeSnapshot(List.of(),
                List.of("z:recipe (z:type): skipped", "a:recipe (a:type): skipped",
                        "m:recipe (m:type): skipped"), 10);
        assertEquals(List.of("a:recipe (a:type): skipped", "m:recipe (m:type): skipped",
                "z:recipe (z:type): skipped"), snapshot.skipped());
        assertEquals(10, snapshot.skippedTotal());
        ItemCatalogue catalogue = ItemCatalogueBuilder.build(List.of(id("minecraft:bread")),
                CatalogueConfig.builder()
                        .override(id("minecraft:bread"), CatalogueCategory.FOOD, 5L, "bread")
                        .build(), snapshot);
        CatalogueReport report = catalogue.report();
        assertEquals(10, report.recipeReport().skippedRecipes());
        assertEquals(3, report.recipeReport().skippedRecipeEntries().size());
        assertTrue(report.summaryLines().stream()
                .anyMatch(line -> line.contains("recipeSkippedTruncated: 7")));
    }
}

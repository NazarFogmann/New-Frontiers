// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class VanillaCatalogueBootstrapTest {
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

    @Test
    void allVanillaItemsAreClassifiedWithNoUnresolvedEntries() {
        List<ResourceLocation> ids = new ArrayList<>();
        for (ResourceLocation id : BuiltInRegistries.ITEM.keySet()) {
            if (id != null && id.getNamespace().equals("minecraft")) {
                ids.add(id);
            }
        }
        assertTrue(ids.size() > 500, "vanilla registry unexpectedly small: " + ids.size());
        CatalogueConfig config = CatalogueConfig.defaults().retainNamespaces(Set.of("minecraft"));
        ItemCatalogue catalogue = ItemCatalogueBuilder.build(ids, config, RecipeSnapshot.EMPTY);
        CatalogueReport report = catalogue.report();
        assertEquals(ids.size(), catalogue.size());
        assertEquals(ids.size(), report.totalEntries());
        assertEquals(ids.size(), report.totalRegistered());
        assertEquals(0, report.unresolvedCount());
        assertEquals(0, report.duplicateCount());
        assertEquals(0, report.invalidPriceCount());
        assertEquals(0, report.unknownCategoryCount());
        assertEquals(0, report.missingOverrideCount());
        assertTrue(report.valid(), report.summary());

        for (ResourceLocation id : ids) {
            CatalogueEntry entry = catalogue.find(id).orElse(null);
            assertNotNull(entry, "missing " + id);
            assertEquals(id, entry.itemId());
            assertNotNull(entry.displayKey());
            assertNotNull(entry.displayName());
            assertNotNull(entry.category());
            assertNotNull(entry.source());
            assertNotNull(entry.componentPolicy());
            assertFalse(entry.rationale().isBlank());
            if (entry.isTradeable()) {
                assertTrue(entry.unitPrice() >= 1L && entry.unitPrice() <= CatalogueEntry.MAX_UNIT_PRICE,
                        "bad price for " + id);
            } else {
                assertEquals(0L, entry.unitPrice());
                assertFalse(entry.reason().isBlank());
                assertTrue(entry.category() == CatalogueCategory.SPAWN_EGG
                        || entry.category() == CatalogueCategory.TECHNICAL_NON_TRADEABLE
                        || entry.category() == CatalogueCategory.SPECIAL_NON_TRADEABLE,
                        "non-tradeable category mismatch for " + id + ": " + entry.category());
            }
        }

        CatalogueEntry bread = catalogue.require(ResourceLocation.parse("minecraft:bread"));
        assertEquals(5L, bread.unitPrice());
        assertEquals(PricingSource.OVERRIDE, bread.source());
        CatalogueEntry diamond = catalogue.require(ResourceLocation.parse("minecraft:diamond"));
        assertEquals(150L, diamond.unitPrice());
        assertEquals(CatalogueCategory.PRECIOUS, diamond.category());

        for (String technical : List.of("minecraft:air", "minecraft:barrier", "minecraft:command_block",
                "minecraft:debug_stick", "minecraft:structure_block", "minecraft:light")) {
            CatalogueEntry entry = catalogue.require(ResourceLocation.parse(technical));
            assertEquals(CatalogueStatus.NON_TRADEABLE, entry.status(), technical);
            assertEquals(CatalogueCategory.TECHNICAL_NON_TRADEABLE, entry.category(), technical);
        }
        CatalogueEntry spawnEgg = catalogue.require(ResourceLocation.parse("minecraft:zombie_spawn_egg"));
        assertEquals(CatalogueStatus.NON_TRADEABLE, spawnEgg.status());
        assertEquals(CatalogueCategory.SPAWN_EGG, spawnEgg.category());

        CatalogueReport.NamespaceReport minecraft = report.namespaces().get("minecraft");
        assertNotNull(minecraft);
        assertEquals(ids.size(), minecraft.total());
        assertEquals(minecraft.total(), minecraft.priced() + minecraft.nonTradeable());
        assertTrue(minecraft.nonTradeable() > 0);
        assertTrue(minecraft.priced() > 500);

        ItemCatalogue rebuilt = ItemCatalogueBuilder.build(ids, config, RecipeSnapshot.EMPTY);
        assertEquals(catalogue.dumpLines(), rebuilt.dumpLines());
        assertEquals(catalogue.report().summaryLines(), rebuilt.report().summaryLines());
    }

    @Test
    void vanillaRecipesProduceDeterministicRecipePricedEntries() {
        List<ResourceLocation> ids = new ArrayList<>();
        for (ResourceLocation id : BuiltInRegistries.ITEM.keySet()) {
            if (id != null && id.getNamespace().equals("minecraft")) {
                ids.add(id);
            }
        }
        CatalogueConfig config = CatalogueConfig.defaults().retainNamespaces(Set.of("minecraft"));
        RecipeSnapshot recipes = new RecipeSnapshot(List.of(
                new RecipeSnapshot.RecipeDef(ResourceLocation.parse("test:oak_planks_from_log"),
                        "minecraft:crafting",
                        List.of(List.of(ResourceLocation.parse("minecraft:oak_log"))),
                        List.of(new RecipeSnapshot.OutputDef(ResourceLocation.parse("minecraft:oak_planks"), 4))),
                new RecipeSnapshot.RecipeDef(ResourceLocation.parse("test:sticks"),
                        "minecraft:crafting",
                        List.of(List.of(ResourceLocation.parse("minecraft:oak_planks")),
                                List.of(ResourceLocation.parse("minecraft:oak_planks"))),
                        List.of(new RecipeSnapshot.OutputDef(ResourceLocation.parse("minecraft:stick"), 4)))),
                List.of());
        ItemCatalogue catalogue = ItemCatalogueBuilder.build(ids, config, recipes);
        CatalogueReport report = catalogue.report();
        assertTrue(report.valid(), report.summary());
        assertEquals(PricingSource.RECIPE, catalogue.require(ResourceLocation.parse("minecraft:stick")).source());
        assertEquals(1L, catalogue.require(ResourceLocation.parse("minecraft:stick")).unitPrice());
        assertTrue(report.recipePricedCount() >= 1);
        assertTrue(report.recipeReport().recipesConsidered() >= 1);
    }
}

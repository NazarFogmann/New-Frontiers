// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import com.newfrontiers.economy.ItemResource;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

class CatalogueBuilderTest {
    private static ResourceLocation id(String value) {
        return ResourceLocation.parse(value);
    }

    private static CatalogueEntry entry(ItemCatalogue catalogue, String id) {
        return catalogue.require(id(id));
    }

    @Test
    void syntheticRegistryClassifiesEveryItemExactlyOnceWithCountsAndReasons() {
        List<ResourceLocation> ids = List.of(
                id("minecraft:bread"), id("minecraft:wheat"), id("minecraft:oak_log"),
                id("minecraft:iron_ingot"), id("minecraft:diamond"), id("minecraft:apple"),
                id("minecraft:zombie_spawn_egg"), id("minecraft:command_block"),
                id("minecraft:debug_stick"), id("minecraft:air"), id("minecraft:dirt"),
                id("create:cogwheel"), id("create:mechanical_press"), id("create:shaft"),
                id("superbwarfare:glock_17"), id("superbwarfare:vehicle_gun"),
                id("superbwarfare:empty_gun"), id("superbwarfare:potion_mortar_shell"),
                id("unknownmod:mystery_widget"));
        CatalogueConfig config = CatalogueConfig.builder()
                .override(id("minecraft:bread"), CatalogueCategory.FOOD, 5L, "bread anchor")
                .override(id("minecraft:diamond"), CatalogueCategory.PRECIOUS, 150L, "diamond anchor")
                .override(id("create:cogwheel"), CatalogueCategory.CREATE_COMPONENT, 18L, "cog anchor")
                .override(id("superbwarfare:glock_17"), CatalogueCategory.WEAPON, 280L, "gun anchor")
                .nonTradeable(id("superbwarfare:vehicle_gun"), CatalogueCategory.TECHNICAL_NON_TRADEABLE,
                        "hidden superbwarfare holder")
                .build();
        ItemCatalogue catalogue = ItemCatalogueBuilder.build(ids, config, RecipeSnapshot.EMPTY);
        CatalogueReport report = catalogue.report();

        assertEquals(ids.size(), catalogue.size());
        assertEquals(ids.size(), report.totalEntries());
        assertEquals(ids.size(), report.totalRegistered());
        assertTrue(report.valid(), report.summary());
        assertEquals(0, report.unresolvedCount());
        assertEquals(0, report.duplicateCount());
        assertEquals(0, report.invalidPriceCount());
        assertEquals(0, report.unknownCategoryCount());
        assertEquals(0, report.missingOverrideCount());
        assertEquals(ids.size(), new HashSet<>(catalogue.ids()).size());
        for (CatalogueEntry item : catalogue.entries()) {
            if (item.isTradeable()) {
                assertTrue(item.unitPrice() >= 1L && item.unitPrice() <= CatalogueEntry.MAX_UNIT_PRICE);
                assertNotNull(item.componentPolicy());
            } else {
                assertEquals(0L, item.unitPrice());
                assertFalse(item.reason().isBlank());
            }
        }
        assertEquals(5L, entry(catalogue, "minecraft:bread").unitPrice());
        assertEquals(PricingSource.OVERRIDE, entry(catalogue, "minecraft:bread").source());
        assertEquals(CatalogueCategory.FOOD, entry(catalogue, "minecraft:bread").category());
        assertEquals(CatalogueCategory.AGRICULTURE, entry(catalogue, "minecraft:wheat").category());
        assertEquals(CatalogueCategory.TIMBER, entry(catalogue, "minecraft:oak_log").category());
        assertEquals(CatalogueCategory.ORE_AND_INGOT, entry(catalogue, "minecraft:iron_ingot").category());
        assertEquals(CatalogueCategory.PRECIOUS, entry(catalogue, "minecraft:diamond").category());
        assertEquals(CatalogueCategory.CREATE_COMPONENT, entry(catalogue, "create:cogwheel").category());
        assertEquals(CatalogueCategory.MACHINERY, entry(catalogue, "create:mechanical_press").category());
        assertEquals(CatalogueCategory.WEAPON, entry(catalogue, "superbwarfare:glock_17").category());
        assertEquals(CatalogueCategory.OTHER, entry(catalogue, "unknownmod:mystery_widget").category());
        assertEquals(PricingSource.DEFAULT, entry(catalogue, "unknownmod:mystery_widget").source());
        assertEquals(8L, entry(catalogue, "unknownmod:mystery_widget").unitPrice());

        CatalogueEntry spawnEgg = entry(catalogue, "minecraft:zombie_spawn_egg");
        assertEquals(CatalogueStatus.NON_TRADEABLE, spawnEgg.status());
        assertEquals(CatalogueCategory.SPAWN_EGG, spawnEgg.category());
        assertTrue(spawnEgg.reason().contains("spawn egg"));

        for (String technical : List.of("minecraft:command_block", "minecraft:debug_stick", "minecraft:air")) {
            CatalogueEntry item = entry(catalogue, technical);
            assertEquals(CatalogueStatus.NON_TRADEABLE, item.status());
            assertEquals(CatalogueCategory.TECHNICAL_NON_TRADEABLE, item.category());
            assertFalse(item.reason().isBlank());
        }
        for (String hidden : List.of("superbwarfare:vehicle_gun", "superbwarfare:empty_gun",
                "superbwarfare:potion_mortar_shell")) {
            CatalogueEntry item = entry(catalogue, hidden);
            assertEquals(CatalogueStatus.NON_TRADEABLE, item.status());
            assertEquals(CatalogueCategory.TECHNICAL_NON_TRADEABLE, item.category());
            assertFalse(item.reason().isBlank());
        }
        assertEquals(ComponentPolicy.NONE, entry(catalogue, "minecraft:zombie_spawn_egg").componentPolicy());
        assertEquals(config.componentPolicy(), entry(catalogue, "minecraft:bread").componentPolicy());

        CatalogueReport.NamespaceReport minecraft = report.namespaces().get("minecraft");
        assertNotNull(minecraft);
        assertEquals(11, minecraft.total());
        assertEquals(minecraft.total(), minecraft.priced() + minecraft.nonTradeable());
        assertTrue(minecraft.nonTradeable() >= 4);
        assertNotNull(report.namespaces().get("create"));
        assertNotNull(report.namespaces().get("superbwarfare"));
        assertNotNull(report.namespaces().get("unknownmod"));
        assertTrue(report.summary().contains("namespace minecraft:"));
        assertTrue(report.summary().contains("valid=true"));
    }

    @Test
    void overridePrecedenceWinsOverRecipeAndFormula() {
        List<ResourceLocation> ids = List.of(id("testmod:raw"), id("testmod:crafted"),
                id("testmod:overridden"));
        CatalogueConfig config = CatalogueConfig.builder()
                .override(id("testmod:raw"), null, 10L, "raw anchor")
                .override(id("testmod:overridden"), CatalogueCategory.OTHER, 999L, "explicit override")
                .build();
        RecipeSnapshot recipes = new RecipeSnapshot(List.of(
                new RecipeSnapshot.RecipeDef(id("testmod:crafted_recipe"), "minecraft:crafting",
                        List.of(List.of(id("testmod:raw"))),
                        List.of(new RecipeSnapshot.OutputDef(id("testmod:crafted"), 1))),
                new RecipeSnapshot.RecipeDef(id("testmod:overridden_recipe"), "minecraft:crafting",
                        List.of(List.of(id("testmod:raw"))),
                        List.of(new RecipeSnapshot.OutputDef(id("testmod:overridden"), 1)))), List.of());
        ItemCatalogue catalogue = ItemCatalogueBuilder.build(ids, config, recipes);

        CatalogueEntry raw = entry(catalogue, "testmod:raw");
        assertEquals(10L, raw.unitPrice());
        assertEquals(PricingSource.OVERRIDE, raw.source());

        CatalogueEntry crafted = entry(catalogue, "testmod:crafted");
        assertEquals(12L, crafted.unitPrice());
        assertEquals(PricingSource.RECIPE, crafted.source());
        assertTrue(crafted.rationale().contains("testmod:crafted_recipe"));

        CatalogueEntry overridden = entry(catalogue, "testmod:overridden");
        assertEquals(999L, overridden.unitPrice());
        assertEquals(PricingSource.OVERRIDE, overridden.source());
        assertTrue(catalogue.report().valid(), catalogue.report().summary());
    }

    @Test
    void missingOverrideIdIsReportedAndInvalidConfigsAreRejected() {
        ItemCatalogue catalogue = ItemCatalogueBuilder.build(List.of(id("testmod:real")),
                CatalogueConfig.builder().override(id("testmod:missing"), null, 5L, "ghost").build(),
                RecipeSnapshot.EMPTY);
        CatalogueReport report = catalogue.report();
        assertEquals(1, report.missingOverrideCount());
        assertEquals(List.of("testmod:missing"), report.missingOverrideIds());
        assertFalse(report.valid());

        String prefix = "{\"version\":1,";
        assertThrows(IllegalArgumentException.class, () -> CatalogueConfig.parse(prefix
                + "\"overrides\":[{\"id\":\"a:b\",\"price\":5},{\"id\":\"a:b\",\"price\":6}]}"));
        assertThrows(IllegalArgumentException.class, () -> CatalogueConfig.parse(prefix
                + "\"overrides\":[{\"id\":\"a:b\",\"price\":0}]}"));
        assertThrows(IllegalArgumentException.class, () -> CatalogueConfig.parse(prefix
                + "\"overrides\":[{\"id\":\"a:b\",\"price\":-4}]}"));
        assertThrows(IllegalArgumentException.class, () -> CatalogueConfig.parse(prefix
                + "\"overrides\":[{\"id\":\"a:b\",\"price\":1000001}]}"));
        assertThrows(IllegalArgumentException.class, () -> CatalogueConfig.parse(prefix
                + "\"overrides\":[{\"id\":\"a:b\",\"price\":5,\"category\":\"MAGIC\"}]}"));
        assertThrows(IllegalArgumentException.class, () -> CatalogueConfig.parse(prefix
                + "\"non_tradeable\":[{\"id\":\"a:b\"}]}"));
        assertThrows(IllegalArgumentException.class, () -> CatalogueConfig.parse(prefix
                + "\"non_tradeable\":[{\"id\":\"a:b\",\"reason\":\"x\"},"
                + "{\"id\":\"a:b\",\"reason\":\"y\"}]}"));
        assertThrows(IllegalArgumentException.class, () -> CatalogueConfig.parse(prefix
                + "\"overrides\":[{\"id\":\"a:b\",\"price\":5}],"
                + "\"non_tradeable\":[{\"id\":\"a:b\",\"reason\":\"x\"}]}"));
        assertThrows(IllegalArgumentException.class, () -> CatalogueConfig.parse(prefix + "\"category_anchors\":{\"NOPE\":1}}"));
        assertThrows(IllegalArgumentException.class, () -> CatalogueConfig.parse(prefix
                + "\"category_anchors\":{\"FOOD\":0}}"));
        assertThrows(IllegalArgumentException.class, () -> CatalogueConfig.parse(
                "{\"version\":99,\"overrides\":[]}"));
        assertThrows(IllegalArgumentException.class, () -> CatalogueConfig.parse("{not json}"));
    }

    @Test
    void defaultCuratedConfigLoadsWithRepresentativeAnchors() {
        CatalogueConfig config = CatalogueConfig.defaults();
        assertEquals(CatalogueConfig.SUPPORTED_VERSION, config.version());
        assertTrue(config.overrides().containsKey(id("minecraft:bread")));
        assertTrue(config.overrides().containsKey(id("minecraft:diamond")));
        assertTrue(config.overrides().containsKey(id("create:cogwheel")));
        assertTrue(config.overrides().containsKey(id("superbwarfare:glock_17")));
        assertTrue(config.nonTradeable().containsKey(id("superbwarfare:vehicle_gun")));
        assertTrue(config.overrides().size() >= 60);
        assertTrue(config.isAnchorCategory(CatalogueCategory.WEAPON));
        assertTrue(config.isAnchorCategory(CatalogueCategory.PRECIOUS));
        assertTrue(config.isAnchorCategory(CatalogueCategory.MILITARY));
        assertTrue(config.isAnchorCategory(CatalogueCategory.RARE_RESOURCE));
        assertEquals(5L, config.overrides().get(id("minecraft:bread")).price());
        assertTrue(config.retainNamespaces(Set.of("minecraft")).overrides().keySet().stream()
                .allMatch(item -> item.getNamespace().equals("minecraft")));
    }

    @Test
    void deterministicRebuildIgnoresInputOrder() {
        List<ResourceLocation> ids = new ArrayList<>(List.of(id("testmod:raw"), id("testmod:alpha"),
                id("testmod:beta"), id("testmod:gamma"), id("minecraft:oak_log"),
                id("minecraft:oak_planks")));
        CatalogueConfig config = CatalogueConfig.builder()
                .override(id("testmod:raw"), null, 10L, "raw")
                .build();
        RecipeSnapshot recipes = new RecipeSnapshot(List.of(
                new RecipeSnapshot.RecipeDef(id("testmod:alpha_recipe"), "minecraft:crafting",
                        List.of(List.of(id("testmod:raw"))),
                        List.of(new RecipeSnapshot.OutputDef(id("testmod:alpha"), 1))),
                new RecipeSnapshot.RecipeDef(id("testmod:beta_recipe"), "minecraft:crafting",
                        List.of(List.of(id("testmod:alpha"), id("testmod:gamma"))),
                        List.of(new RecipeSnapshot.OutputDef(id("testmod:beta"), 1)))), List.of());
        List<ResourceLocation> reversed = new ArrayList<>(ids);
        Collections.reverse(reversed);
        ItemCatalogue first = ItemCatalogueBuilder.build(ids, config, recipes);
        ItemCatalogue second = ItemCatalogueBuilder.build(reversed, config, recipes);
        assertEquals(first.dumpLines(), second.dumpLines());
        assertEquals(first.report().summaryLines(), second.report().summaryLines());
        assertEquals(first.ids(), second.ids());
        assertTrue(first.report().valid());
    }

    @Test
    void recipeProductCountsAndMultiOutputByProductsShareCostConservatively() {
        List<ResourceLocation> ids = List.of(id("testmod:input"), id("testmod:double"),
                id("testmod:primary"), id("testmod:byproduct"));
        CatalogueConfig config = CatalogueConfig.builder()
                .override(id("testmod:input"), null, 10L, "input")
                .build();
        RecipeSnapshot recipes = new RecipeSnapshot(List.of(
                new RecipeSnapshot.RecipeDef(id("testmod:double_recipe"), "minecraft:crafting",
                        List.of(List.of(id("testmod:input"))),
                        List.of(new RecipeSnapshot.OutputDef(id("testmod:double"), 2))),
                new RecipeSnapshot.RecipeDef(id("testmod:multi_recipe"), "minecraft:crafting",
                        List.of(List.of(id("testmod:input"))),
                        List.of(new RecipeSnapshot.OutputDef(id("testmod:primary"), 1),
                                new RecipeSnapshot.OutputDef(id("testmod:byproduct"), 1)))), List.of());
        ItemCatalogue catalogue = ItemCatalogueBuilder.build(ids, config, recipes);
        CatalogueEntry doubled = entry(catalogue, "testmod:double");
        assertEquals(6L, doubled.unitPrice());
        assertEquals(PricingSource.RECIPE, doubled.source());
        CatalogueEntry primary = entry(catalogue, "testmod:primary");
        CatalogueEntry byproduct = entry(catalogue, "testmod:byproduct");
        assertEquals(6L, primary.unitPrice());
        assertEquals(6L, byproduct.unitPrice());
        assertEquals(PricingSource.RECIPE, primary.source());
        assertEquals(PricingSource.RECIPE, byproduct.source());
        assertEquals(1, catalogue.report().recipeReport().multiOutputRecipes());
        assertTrue(catalogue.report().valid(), catalogue.report().summary());
        // no currency minting: total derived value never exceeds input cost plus margin
        assertTrue(doubled.unitPrice() * 2L <= 10L * 125L / 100L);
        assertTrue(primary.unitPrice() + byproduct.unitPrice() <= 10L * 125L / 100L);
    }

    @Test
    void recipeCyclesAreDetectedAndFallBackToFormula() {
        List<ResourceLocation> ids = List.of(id("testmod:cycle_a"), id("testmod:cycle_b"),
                id("testmod:self_loop"));
        RecipeSnapshot recipes = new RecipeSnapshot(List.of(
                new RecipeSnapshot.RecipeDef(id("testmod:cycle_a_recipe"), "minecraft:crafting",
                        List.of(List.of(id("testmod:cycle_b"))),
                        List.of(new RecipeSnapshot.OutputDef(id("testmod:cycle_a"), 1))),
                new RecipeSnapshot.RecipeDef(id("testmod:cycle_b_recipe"), "minecraft:crafting",
                        List.of(List.of(id("testmod:cycle_a"))),
                        List.of(new RecipeSnapshot.OutputDef(id("testmod:cycle_b"), 1))),
                new RecipeSnapshot.RecipeDef(id("testmod:self_recipe"), "minecraft:crafting",
                        List.of(List.of(id("testmod:self_loop"))),
                        List.of(new RecipeSnapshot.OutputDef(id("testmod:self_loop"), 1)))), List.of());
        ItemCatalogue catalogue = ItemCatalogueBuilder.build(ids, CatalogueConfig.empty(), recipes);
        CatalogueReport report = catalogue.report();
        assertTrue(report.valid(), report.summary());
        assertTrue(report.recipeReport().cycleItems() >= 3);
        assertTrue(report.recipeReport().cycleItemIds().contains("testmod:cycle_a"));
        assertTrue(report.recipeReport().cycleItemIds().contains("testmod:cycle_b"));
        assertTrue(report.recipeReport().cycleItemIds().contains("testmod:self_loop"));
        for (String item : List.of("testmod:cycle_a", "testmod:cycle_b", "testmod:self_loop")) {
            CatalogueEntry entry = entry(catalogue, item);
            assertEquals(PricingSource.DEFAULT, entry.source());
            assertEquals(8L, entry.unitPrice());
        }
    }

    @Test
    void zeroAndNearZeroLoopsAreRejectedAndReported() {
        List<ResourceLocation> ids = List.of(id("minecraft:oak_log"), id("minecraft:oak_planks"),
                id("testmod:free_item"));
        CatalogueConfig config = CatalogueConfig.builder()
                .override(id("minecraft:oak_log"), CatalogueCategory.TIMBER, 3L, "log")
                .build();
        RecipeSnapshot recipes = new RecipeSnapshot(List.of(
                new RecipeSnapshot.RecipeDef(id("minecraft:oak_planks_recipe"), "minecraft:crafting",
                        List.of(List.of(id("minecraft:oak_log"))),
                        List.of(new RecipeSnapshot.OutputDef(id("minecraft:oak_planks"), 4))),
                new RecipeSnapshot.RecipeDef(id("testmod:free_recipe"), "minecraft:crafting",
                        List.of(), List.of(new RecipeSnapshot.OutputDef(id("testmod:free_item"), 1)))), List.of());
        ItemCatalogue catalogue = ItemCatalogueBuilder.build(ids, config, recipes);
        CatalogueReport report = catalogue.report();
        assertTrue(report.valid(), report.summary());
        assertEquals(PricingSource.FORMULA, entry(catalogue, "minecraft:oak_planks").source());
        assertEquals(3L, entry(catalogue, "minecraft:oak_planks").unitPrice());
        assertTrue(report.recipeReport().zeroLoopRecipes() >= 2);
        assertTrue(report.recipeReport().zeroLoopRecipeIds().contains("minecraft:oak_planks_recipe"));
        assertTrue(report.recipeReport().zeroLoopRecipeIds().contains("testmod:free_recipe"));
        assertEquals(PricingSource.DEFAULT, entry(catalogue, "testmod:free_item").source());
    }

    @Test
    void unavailableIngredientsDivergentAlternativesAndSkippedModRecipesAreReported() {
        List<ResourceLocation> ids = List.of(id("testmod:cheap"), id("testmod:expensive"),
                id("testmod:divergent_recipe_out"), id("testmod:divergent_item_out"),
                id("testmod:unavailable_out"), id("testmod:two_routes"));
        CatalogueConfig config = CatalogueConfig.builder()
                .override(id("testmod:cheap"), null, 1L, "cheap")
                .override(id("testmod:expensive"), null, 100L, "expensive")
                .build();
        RecipeSnapshot recipes = new RecipeSnapshot(List.of(
                new RecipeSnapshot.RecipeDef(id("testmod:divergent_recipe"), "minecraft:crafting",
                        List.of(List.of(id("testmod:cheap"), id("testmod:expensive"))),
                        List.of(new RecipeSnapshot.OutputDef(id("testmod:divergent_recipe_out"), 1))),
                new RecipeSnapshot.RecipeDef(id("testmod:route_a"), "minecraft:crafting",
                        List.of(List.of(id("testmod:cheap"))),
                        List.of(new RecipeSnapshot.OutputDef(id("testmod:divergent_item_out"), 1))),
                new RecipeSnapshot.RecipeDef(id("testmod:route_b"), "minecraft:crafting",
                        List.of(List.of(id("testmod:expensive"))),
                        List.of(new RecipeSnapshot.OutputDef(id("testmod:divergent_item_out"), 1))),
                new RecipeSnapshot.RecipeDef(id("testmod:unavailable_recipe"), "minecraft:crafting",
                        List.of(List.of(id("testmod:not_registered"))),
                        List.of(new RecipeSnapshot.OutputDef(id("testmod:unavailable_out"), 1))),
                new RecipeSnapshot.RecipeDef(id("testmod:two_routes_a"), "minecraft:crafting",
                        List.of(List.of(id("testmod:cheap"))),
                        List.of(new RecipeSnapshot.OutputDef(id("testmod:two_routes"), 1))),
                new RecipeSnapshot.RecipeDef(id("testmod:two_routes_b"), "minecraft:crafting",
                        List.of(List.of(id("testmod:cheap")), List.of(id("testmod:cheap"))),
                        List.of(new RecipeSnapshot.OutputDef(id("testmod:two_routes"), 1)))), 
                List.of("create:some_custom_recipe (create:crushing): unsupported or mod recipe class"));
        ItemCatalogue catalogue = ItemCatalogueBuilder.build(ids, config, recipes);
        CatalogueReport report = catalogue.report();
        assertTrue(report.valid(), report.summary());
        assertTrue(report.recipeReport().divergentAlternativeRecipeIds()
                .contains("testmod:divergent_recipe"));
        assertTrue(report.recipeReport().divergentAlternativeItemIds()
                .contains("testmod:divergent_item_out"));
        assertEquals(PricingSource.DEFAULT, entry(catalogue, "testmod:divergent_recipe_out").source());
        assertEquals(PricingSource.DEFAULT, entry(catalogue, "testmod:divergent_item_out").source());
        assertTrue(report.recipeReport().unavailableIngredientRecipeIds()
                .contains("testmod:unavailable_recipe"));
        assertEquals(PricingSource.DEFAULT, entry(catalogue, "testmod:unavailable_out").source());
        assertTrue(report.recipeReport().skippedRecipeEntries().stream()
                .anyMatch(line -> line.contains("create:some_custom_recipe")));
        // two equal-cost routes are not divergent and use the cheaper recipe deterministically
        assertEquals(PricingSource.RECIPE, entry(catalogue, "testmod:two_routes").source());
    }

    @Test
    void boundedIterationsReportNonConvergenceAndFallBack() {
        List<ResourceLocation> ids = List.of(id("testmod:raw"), id("testmod:step1"), id("testmod:step2"));
        CatalogueConfig config = CatalogueConfig.builder()
                .override(id("testmod:raw"), null, 10L, "raw")
                .formula(new CatalogueConfig.Formula(8L, 25, 1, 1L, 300, 1_000_000L))
                .build();
        RecipeSnapshot recipes = new RecipeSnapshot(List.of(
                new RecipeSnapshot.RecipeDef(id("testmod:step1_recipe"), "minecraft:crafting",
                        List.of(List.of(id("testmod:raw"))),
                        List.of(new RecipeSnapshot.OutputDef(id("testmod:step1"), 1))),
                new RecipeSnapshot.RecipeDef(id("testmod:step2_recipe"), "minecraft:crafting",
                        List.of(List.of(id("testmod:step1"))),
                        List.of(new RecipeSnapshot.OutputDef(id("testmod:step2"), 1)))), List.of());
        ItemCatalogue catalogue = ItemCatalogueBuilder.build(ids, config, recipes);
        CatalogueReport report = catalogue.report();
        assertTrue(report.valid(), report.summary());
        assertTrue(report.recipeReport().nonConvergentItems() >= 2);
        assertTrue(report.recipeReport().nonConvergentItemIds().contains("testmod:step1"));
        assertEquals(PricingSource.DEFAULT, entry(catalogue, "testmod:step1").source());
        assertEquals(PricingSource.DEFAULT, entry(catalogue, "testmod:step2").source());
        assertEquals(8L, entry(catalogue, "testmod:step1").unitPrice());
        assertEquals(0, report.recipePricedCount());
    }

    @Test
    void anchorCategoriesNeverUseRecipeDerivation() {
        List<ResourceLocation> ids = List.of(id("minecraft:diamond"), id("minecraft:stick"),
                id("minecraft:diamond_sword"));
        CatalogueConfig config = CatalogueConfig.builder()
                .override(id("minecraft:diamond"), CatalogueCategory.PRECIOUS, 150L, "diamond")
                .build();
        RecipeSnapshot recipes = new RecipeSnapshot(List.of(
                new RecipeSnapshot.RecipeDef(id("minecraft:diamond_sword_recipe"), "minecraft:crafting",
                        List.of(List.of(id("minecraft:diamond")), List.of(id("minecraft:diamond")),
                                List.of(id("minecraft:stick"))),
                        List.of(new RecipeSnapshot.OutputDef(id("minecraft:diamond_sword"), 1)))), List.of());
        ItemCatalogue catalogue = ItemCatalogueBuilder.build(ids, config, recipes);
        CatalogueEntry sword = entry(catalogue, "minecraft:diamond_sword");
        assertEquals(CatalogueCategory.WEAPON, sword.category());
        assertEquals(PricingSource.FORMULA, sword.source());
        assertEquals(120L, sword.unitPrice());
        assertEquals(1, catalogue.report().anchorFormulaCount());
        assertTrue(catalogue.report().valid(), catalogue.report().summary());
    }

    @Test
    void lookupAdapterFallsBackToExistingPricingForOutOfScopeIds() {
        ItemCatalogue catalogue = ItemCatalogueBuilder.build(List.of(), CatalogueConfig.empty(),
                RecipeSnapshot.EMPTY);
        CatalogueLookup lookup = new CatalogueLookup(catalogue);
        assertEquals(5L, lookup.price(id("minecraft:bread")).orElse(-1L));
        assertEquals(24L, lookup.price(id("superbwarfare:small_shell_ap")).orElse(-1L));
        assertEquals(35L, lookup.price(id("minecraft:iron_sword")).orElse(-1L));
        assertTrue(lookup.price(id("unknownmod:never_priced")).isEmpty());
        assertTrue(lookup.unitPrice(ItemResource.of(id("unknownmod:never_priced"))).isEmpty());
        assertEquals(5L, lookup.unitPrice(ItemResource.of(id("minecraft:bread"))).orElse(-1L));
    }

    @Test
    void categoryAndNonTradeableHeuristicsCoverRepresentativeItems() {
        List<ResourceLocation> ids = List.of(id("minecraft:apple"), id("minecraft:iron_pickaxe"),
                id("minecraft:diamond_chestplate"), id("minecraft:shield"), id("minecraft:arrow"),
                id("minecraft:stone"), id("minecraft:budding_amethyst"),
                id("create:mechanical_press"), id("create:unknown_widget"),
                id("superbwarfare:ak_47"), id("superbwarfare:unknown_thing"));
        CatalogueConfig config = CatalogueConfig.builder()
                .override(id("superbwarfare:ak_47"), CatalogueCategory.WEAPON, 1200L, "ak")
                .build();
        ItemCatalogue catalogue = ItemCatalogueBuilder.build(ids, config, RecipeSnapshot.EMPTY);
        assertEquals(CatalogueCategory.FOOD, entry(catalogue, "minecraft:apple").category());
        assertEquals(CatalogueCategory.TOOL_EQUIPMENT, entry(catalogue, "minecraft:iron_pickaxe").category());
        assertEquals(CatalogueCategory.ARMOR, entry(catalogue, "minecraft:diamond_chestplate").category());
        assertEquals(CatalogueCategory.ARMOR, entry(catalogue, "minecraft:shield").category());
        assertEquals(CatalogueCategory.AMMUNITION, entry(catalogue, "minecraft:arrow").category());
        assertEquals(CatalogueCategory.RAW_MATERIAL, entry(catalogue, "minecraft:stone").category());
        assertEquals(CatalogueStatus.NON_TRADEABLE, entry(catalogue, "minecraft:budding_amethyst").status());
        assertEquals(CatalogueCategory.SPECIAL_NON_TRADEABLE,
                entry(catalogue, "minecraft:budding_amethyst").category());
        assertEquals(CatalogueCategory.MACHINERY, entry(catalogue, "create:mechanical_press").category());
        assertEquals(CatalogueCategory.CREATE_COMPONENT, entry(catalogue, "create:unknown_widget").category());
        assertEquals(CatalogueCategory.MILITARY, entry(catalogue, "superbwarfare:unknown_thing").category());
        assertTrue(catalogue.report().valid(), catalogue.report().summary());
    }
}

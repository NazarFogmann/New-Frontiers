// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.economy.ItemResource;
import java.util.List;
import java.util.Map;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemContainerContents;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class ComponentValuationTest {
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

    private static ItemCatalogue catalogue() {
        CatalogueConfig config = CatalogueConfig.builder()
                .override(id("minecraft:iron_pickaxe"), CatalogueCategory.TOOL_EQUIPMENT, 100L, "pickaxe")
                .override(id("minecraft:diamond_sword"), CatalogueCategory.WEAPON, 100L, "sword")
                .override(id("minecraft:bread"), CatalogueCategory.FOOD, 5L, "bread")
                .override(id("minecraft:shulker_box"), CatalogueCategory.CONSTRUCTION, 50L, "shulker")
                .override(id("minecraft:diamond"), CatalogueCategory.PRECIOUS, 150L, "diamond")
                .override(id("unknownmod:not_real"), CatalogueCategory.OTHER, 7L, "synthetic")
                .build();
        return ItemCatalogueBuilder.build(List.of(
                id("minecraft:iron_pickaxe"), id("minecraft:diamond_sword"), id("minecraft:bread"),
                id("minecraft:shulker_box"), id("minecraft:zombie_spawn_egg"),
                id("minecraft:diamond"), id("unknownmod:not_real")), config, RecipeSnapshot.EMPTY);
    }

    @Test
    void durabilityConditionScalesPriceAndIsBoundedAtOne() {
        ItemCatalogue catalogue = catalogue();
        CatalogueEntry pickaxe = catalogue.require(id("minecraft:iron_pickaxe"));

        ItemStack full = new ItemStack(Items.IRON_PICKAXE);
        ItemValuation fullValue = ItemValuator.value(pickaxe, full);
        assertEquals(100L, fullValue.adjustedUnitPrice());
        assertEquals(0L, fullValue.durabilityAdjustment());

        ItemStack half = new ItemStack(Items.IRON_PICKAXE);
        half.set(DataComponents.DAMAGE, 125);
        ItemValuation halfValue = ItemValuator.value(pickaxe, half);
        assertEquals(50L, halfValue.adjustedUnitPrice());
        assertEquals(-50L, halfValue.durabilityAdjustment());

        ItemStack nearlyBroken = new ItemStack(Items.IRON_PICKAXE);
        nearlyBroken.set(DataComponents.DAMAGE, 249);
        ItemValuation brokenValue = ItemValuator.value(pickaxe, nearlyBroken);
        assertEquals(1L, brokenValue.adjustedUnitPrice());
        assertEquals(-99L, brokenValue.durabilityAdjustment());

        ItemStack overDamaged = new ItemStack(Items.IRON_PICKAXE);
        overDamaged.set(DataComponents.MAX_DAMAGE, 250);
        overDamaged.set(DataComponents.DAMAGE, 10_000);
        ItemValuation overValue = ItemValuator.value(pickaxe, overDamaged);
        assertEquals(1L, overValue.adjustedUnitPrice());
    }

    @Test
    void maliciousComponentsAreIgnoredOrCapped() {
        ItemCatalogue catalogue = catalogue();
        CatalogueEntry pickaxe = catalogue.require(id("minecraft:iron_pickaxe"));

        ItemStack hugeMaxDamage = new ItemStack(Items.IRON_PICKAXE);
        hugeMaxDamage.set(DataComponents.MAX_DAMAGE, 2_000_000);
        hugeMaxDamage.set(DataComponents.DAMAGE, 1_000_000);
        ItemValuation hugeValue = ItemValuator.value(pickaxe, hugeMaxDamage);
        assertEquals(100L, hugeValue.adjustedUnitPrice());
        assertEquals(0L, hugeValue.durabilityAdjustment());
        assertTrue(hugeValue.notes().stream().anyMatch(note -> note.contains("max_damage")));

        ItemStack customData = new ItemStack(Items.IRON_PICKAXE);
        CompoundTag tag = new CompoundTag();
        tag.putLong("valuation", Long.MAX_VALUE);
        tag.putString("ammo", "999");
        tag.putDouble("price_multiplier", 1_000_000.0D);
        customData.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        customData.set(DataComponents.CUSTOM_NAME, Component.literal("Totally Real Pickaxe"));
        ItemValuation customValue = ItemValuator.value(pickaxe, customData);
        assertEquals(100L, customValue.adjustedUnitPrice());
        assertEquals(0L, customValue.gunStateAdjustment());
        assertFalse(customValue.gunStateBridgeApplied());

        ItemStack mismatched = new ItemStack(Items.IRON_PICKAXE);
        ItemValuation breadWithPickaxe = ItemValuator.value(catalogue.require(id("minecraft:bread")),
                mismatched);
        assertEquals(5L, breadWithPickaxe.adjustedUnitPrice());
        assertTrue(breadWithPickaxe.notes().stream().anyMatch(note -> note.contains("mismatched")));
    }

    @Test
    void containerContentsAreExcludedAndValuedSeparately() {
        ItemCatalogue catalogue = catalogue();
        CatalogueEntry shulkerEntry = catalogue.require(id("minecraft:shulker_box"));
        ItemStack empty = new ItemStack(Items.SHULKER_BOX);
        ItemValuation emptyValue = ItemValuator.value(shulkerEntry, empty);
        assertEquals(50L, emptyValue.adjustedUnitPrice());
        ItemValuation breadValue = ItemValuator.value(catalogue.require(id("minecraft:bread")),
                new ItemStack(Items.BREAD));
        assertFalse(breadValue.containerContentsExcluded());

        ItemStack filled = new ItemStack(Items.SHULKER_BOX);
        filled.set(DataComponents.CONTAINER,
                ItemContainerContents.fromItems(List.of(new ItemStack(Items.DIAMOND, 64))));
        ItemValuation filledValue = ItemValuator.value(shulkerEntry, filled);
        assertEquals(50L, filledValue.adjustedUnitPrice());
        assertEquals(emptyValue.adjustedUnitPrice(), filledValue.adjustedUnitPrice());
        assertTrue(filledValue.containerContentsExcluded());
        assertTrue(filledValue.notes().stream().anyMatch(note -> note.contains("valued separately")));

        StackValuation stackValue = ItemValuator.stack(shulkerEntry, filled);
        assertEquals(50L, stackValue.totalValue());
        assertTrue(stackValue.containerContentsExcluded());

        // Contents are valued separately; no double counting into the container base value.
        CatalogueEntry diamond = catalogue.require(id("minecraft:diamond"));
        ItemValuation diamondValue = ItemValuator.value(diamond, new ItemStack(Items.DIAMOND));
        StackValuation contentsValue = StackValuation.of(diamondValue, 64);
        assertEquals(150L * 64L, contentsValue.totalValue());
        assertEquals(50L, filledValue.adjustedUnitPrice());
        assertTrue(filledValue.containerContentsExcluded());

        ItemResource containerResource = ItemResource.fromStack(filled);
        ItemValuation resourceValue = ItemValuator.value(shulkerEntry, containerResource);
        assertEquals(50L, resourceValue.adjustedUnitPrice());
        assertTrue(resourceValue.containerContentsExcluded());
    }

    @Test
    void resourceValuationAndNonTradeableAndUnregisteredPathsAreSafe() {
        ItemCatalogue catalogue = catalogue();
        CatalogueEntry pickaxe = catalogue.require(id("minecraft:iron_pickaxe"));
        ItemStack half = new ItemStack(Items.IRON_PICKAXE);
        half.set(DataComponents.DAMAGE, 125);
        ItemResource resource = ItemResource.fromStack(half);
        ItemValuation resourceValue = ItemValuator.value(pickaxe, resource);
        assertEquals(50L, resourceValue.adjustedUnitPrice());

        CatalogueEntry spawnEgg = catalogue.require(id("minecraft:zombie_spawn_egg"));
        ItemStack eggStack = new ItemStack(Items.ZOMBIE_SPAWN_EGG, 16);
        ItemValuation eggValue = ItemValuator.value(spawnEgg, eggStack);
        assertEquals(CatalogueStatus.NON_TRADEABLE, eggValue.status());
        assertEquals(0L, eggValue.adjustedUnitPrice());
        assertEquals(0L, eggValue.gunStateAdjustment());
        assertTrue(eggValue.notes().stream().anyMatch(note -> note.contains("non-tradeable")));
        StackValuation eggStackValue = ItemValuator.stack(spawnEgg, eggStack);
        assertEquals(0L, eggStackValue.totalValue());
        assertEquals(16, eggStackValue.count());

        CatalogueEntry unregistered = catalogue.require(id("unknownmod:not_real"));
        ItemResource missing = ItemResource.of(id("unknownmod:not_real"));
        ItemValuation missingValue = ItemValuator.value(unregistered, missing);
        assertEquals(7L, missingValue.adjustedUnitPrice());
        assertTrue(missingValue.notes().stream().anyMatch(note -> note.contains("not registered")));
    }

    @Test
    void stackValuationIsOverflowSafeAndNonNegative() {
        ItemCatalogue catalogue = catalogue();
        CatalogueEntry bread = catalogue.require(id("minecraft:bread"));
        ItemValuation breadValue = ItemValuator.value(bread, new ItemStack(Items.BREAD));
        StackValuation normal = StackValuation.of(breadValue, 3);
        assertEquals(15L, normal.totalValue());
        assertEquals(5L, normal.unitValue());
        assertEquals(0L, StackValuation.of(breadValue, 0).totalValue());
        assertThrows(IllegalArgumentException.class, () -> StackValuation.of(breadValue, -1));

        StackValuation saturated = new StackValuation(id("minecraft:bread"), 4, Long.MAX_VALUE / 2,
                0L, breadValue, false);
        assertEquals(Long.MAX_VALUE, saturated.totalValue());
        assertEquals(Long.MAX_VALUE, StackValuation.saturatedAdd(Long.MAX_VALUE, 1L));
        assertEquals(Long.MAX_VALUE, StackValuation.saturatedMultiply(Long.MAX_VALUE / 2L, 4L));
        assertEquals(0L, StackValuation.saturatedMultiply(0L, Long.MAX_VALUE));
        assertThrows(IllegalArgumentException.class,
                () -> StackValuation.saturatedAdd(-1L, 1L));
        StackValuation largeCount = StackValuation.of(breadValue, Integer.MAX_VALUE);
        assertEquals(5L * Integer.MAX_VALUE, largeCount.totalValue());
        assertTrue(largeCount.totalValue() > 0L);
    }
}

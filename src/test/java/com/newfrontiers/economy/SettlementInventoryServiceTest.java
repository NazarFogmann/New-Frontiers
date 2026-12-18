// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class SettlementInventoryServiceTest {
    @BeforeAll
    static void bootstrap() {
        try {
            Class<?> loadingModList = Class.forName("net.neoforged.fml.loading.LoadingModList");
            java.lang.reflect.Field instance = loadingModList.getDeclaredField("INSTANCE");
            instance.setAccessible(true);
            if (instance.get(null) == null) {
                var of = loadingModList.getMethod("of", java.util.List.class, java.util.List.class,
                        java.util.List.class, java.util.List.class, java.util.Map.class);
                instance.set(null, of.invoke(null, java.util.List.of(), java.util.List.of(),
                        java.util.List.of(), java.util.List.of(), java.util.Map.of()));
            }
            SharedConstants.tryDetectVersion();
            net.minecraft.server.Bootstrap.bootStrap();
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void measureCountsRealContainerStacksWithoutCreatingItems() {
        SimpleContainer container = new SimpleContainer(4);
        container.setItem(0, new ItemStack(Items.IRON_INGOT, 12));
        container.setItem(1, new ItemStack(Items.IRON_INGOT, 8));
        container.setItem(2, new ItemStack(Items.BREAD, 3));
        Map<ItemResource, Long> measured = SettlementInventoryService.measure(container);
        ItemResource iron = ItemResource.of(ResourceLocation.withDefaultNamespace("iron_ingot"));
        ItemResource bread = ItemResource.of(ResourceLocation.withDefaultNamespace("bread"));
        assertEquals(20L, measured.get(iron));
        assertEquals(3L, measured.get(bread));
        assertEquals(2, measured.size());
    }

    @Test
    void projectionSeparatesPhysicalReservedAndAvailable() {
        SettlementInventoryService.Projection projection = new SettlementInventoryService.Projection(
                Map.of(ItemResource.of(ResourceLocation.withDefaultNamespace("iron_ingot")), 100L),
                Map.of(ItemResource.of(ResourceLocation.withDefaultNamespace("iron_ingot")), 20L),
                Map.of(ItemResource.of(ResourceLocation.withDefaultNamespace("iron_ingot")), 80L),
                1, 0);
        ItemResource iron = ItemResource.of(ResourceLocation.withDefaultNamespace("iron_ingot"));
        assertEquals(100L, projection.physical(iron));
        assertEquals(20L, projection.reserved(iron));
        assertEquals(80L, projection.available(iron));
        assertTrue(projection.physical(ItemResource.of(ResourceLocation.withDefaultNamespace("coal"))) == 0L);
    }
}
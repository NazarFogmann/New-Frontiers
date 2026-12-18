// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.lifecycle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.economy.ItemResource;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class SettlementLiquidationServiceTest {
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
    void toStacksSplitsLargeQuantitiesByMaxStackSize() {
        ItemResource iron = ItemResource.of(ResourceLocation.withDefaultNamespace("iron_ingot"));
        List<ItemStack> stacks = SettlementLiquidationService.toStacks(Map.of(iron, 100L));
        int total = 0;
        for (ItemStack stack : stacks) {
            total += stack.getCount();
            assertTrue(stack.getCount() <= stack.getMaxStackSize());
        }
        assertEquals(100, total);
        assertTrue(stacks.size() > 1);
    }

    @Test
    void toStacksRejectsUnsupportedResource() {
        ItemResource unknown = ItemResource.of(ResourceLocation.parse("newfrontiers:totally_unknown"));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> SettlementLiquidationService.toStacks(Map.of(unknown, 1L)));
    }
}
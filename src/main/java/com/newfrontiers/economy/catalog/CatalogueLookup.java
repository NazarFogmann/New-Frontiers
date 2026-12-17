// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy.catalog;

import com.newfrontiers.armory.ArmoryCatalog;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.market.FinishedItemCatalog;
import com.newfrontiers.market.MarketPricing;
import java.util.Optional;
import java.util.OptionalLong;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

/**
 * Compatibility lookup adapter over the item catalogue with fallback to existing market/armory
 * pricing for ids outside the catalogue scope. Existing pricing services are not modified.
 */
public final class CatalogueLookup {
    private final ItemCatalogue catalogue;

    public CatalogueLookup(ItemCatalogue catalogue) {
        if (catalogue == null) {
            throw new IllegalArgumentException("catalogue is required");
        }
        this.catalogue = catalogue;
    }

    public ItemCatalogue catalogue() {
        return catalogue;
    }

    public Optional<CatalogueEntry> entry(ResourceLocation itemId) {
        return catalogue.find(itemId);
    }

    public Optional<CatalogueEntry> entry(ItemResource resource) {
        return resource == null ? Optional.empty() : catalogue.find(resource.itemId());
    }

    public OptionalLong basePrice(ResourceLocation itemId) {
        if (itemId == null) {
            return OptionalLong.empty();
        }
        Optional<CatalogueEntry> entry = catalogue.find(itemId);
        if (entry.isPresent()) {
            return entry.get().isTradeable()
                    ? OptionalLong.of(entry.get().unitPrice()) : OptionalLong.empty();
        }
        return fallbackPrice(itemId);
    }

    public OptionalLong price(ResourceLocation itemId) {
        return basePrice(itemId);
    }

    public OptionalLong unitPrice(ItemResource resource) {
        if (resource == null) {
            return OptionalLong.empty();
        }
        Optional<CatalogueEntry> entry = catalogue.find(resource.itemId());
        if (entry.isPresent()) {
            if (!entry.get().isTradeable()) {
                return OptionalLong.empty();
            }
            try {
                return OptionalLong.of(ItemValuator.value(entry.get(), resource).adjustedUnitPrice());
            } catch (Throwable ignored) {
                return OptionalLong.of(entry.get().unitPrice());
            }
        }
        return fallbackPrice(resource.itemId());
    }

    public OptionalLong unitPrice(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return OptionalLong.empty();
        }
        ResourceLocation itemId = BuiltInRegistriesHelper.key(stack);
        if (itemId == null) {
            return OptionalLong.empty();
        }
        Optional<CatalogueEntry> entry = catalogue.find(itemId);
        if (entry.isPresent()) {
            if (!entry.get().isTradeable()) {
                return OptionalLong.empty();
            }
            try {
                return OptionalLong.of(ItemValuator.value(entry.get(), stack).adjustedUnitPrice());
            } catch (Throwable ignored) {
                return OptionalLong.of(entry.get().unitPrice());
            }
        }
        return fallbackPrice(itemId);
    }

    public OptionalLong stackValue(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return OptionalLong.empty();
        }
        OptionalLong unit = unitPrice(stack);
        if (unit.isEmpty()) {
            return OptionalLong.empty();
        }
        long total = StackValuation.saturatedMultiply(unit.getAsLong(), Math.max(0, stack.getCount()));
        return OptionalLong.of(total);
    }

    private static OptionalLong fallbackPrice(ResourceLocation itemId) {
        try {
            OptionalLong raw = MarketPricing.rawBasePrice(itemId);
            if (raw.isPresent()) {
                return raw;
            }
        } catch (Throwable ignored) {
        }
        try {
            Optional<FinishedItemCatalog.Entry> finished = FinishedItemCatalog.defaultCatalog().find(itemId);
            if (finished.isPresent()) {
                return OptionalLong.of(finished.get().basePrice());
            }
        } catch (Throwable ignored) {
        }
        try {
            Optional<ArmoryCatalog.Entry> armory = ArmoryCatalog.defaultCatalog().find(itemId);
            if (armory.isPresent()) {
                return OptionalLong.of(armory.get().unitPrice());
            }
        } catch (Throwable ignored) {
        }
        return OptionalLong.empty();
    }

    private static final class BuiltInRegistriesHelper {
        static ResourceLocation key(ItemStack stack) {
            try {
                return net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem());
            } catch (Throwable ignored) {
                return null;
            }
        }
    }
}

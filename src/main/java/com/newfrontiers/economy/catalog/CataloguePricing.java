// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy.catalog;

import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.Supplier;
import net.minecraft.resources.ResourceLocation;

/**
 * Shared runtime price/tradeability resolver backed by the active {@link ItemCatalogueService}.
 *
 * <p>When a catalogue service is initialized it is authoritative: tradeable entries return their
 * unit price; non-tradeable and unregistered ids return empty. The legacy fallback supplier is
 * only consulted when no catalogue service is initialized (static unit-test contexts), so market
 * and armory paths cannot silently disagree with the runtime catalogue.</p>
 */
public final class CataloguePricing {
    private CataloguePricing() {
    }

    public static OptionalLong unitPrice(ResourceLocation itemId) {
        return unitPrice(itemId, null);
    }

    public static OptionalLong unitPrice(ResourceLocation itemId, Supplier<OptionalLong> legacyFallback) {
        if (itemId == null) {
            return OptionalLong.empty();
        }
        Optional<ItemCatalogueService> service = ItemCatalogueService.current();
        if (service.isPresent()) {
            return cataloguePrice(service.get().catalogue(), itemId);
        }
        if (legacyFallback == null) {
            return OptionalLong.empty();
        }
        OptionalLong fallback = legacyFallback.get();
        return fallback == null ? OptionalLong.empty() : fallback;
    }

    public static OptionalLong cataloguePrice(ItemCatalogue catalogue, ResourceLocation itemId) {
        if (catalogue == null || itemId == null) {
            return OptionalLong.empty();
        }
        Optional<CatalogueEntry> entry = catalogue.find(itemId);
        if (entry.isEmpty() || !entry.get().isTradeable()) {
            return OptionalLong.empty();
        }
        return OptionalLong.of(entry.get().unitPrice());
    }
}

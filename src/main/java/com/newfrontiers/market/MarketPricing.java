// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.market;

import com.newfrontiers.economy.catalog.CataloguePricing;
import java.util.OptionalLong;
import net.minecraft.resources.ResourceLocation;

/**
 * Deterministic bounded Phase 11 market pricing; never produces negative or unbounded prices.
 *
 * <p>Raw base prices and tradeability resolve through the active item catalogue. The legacy
 * {@link #RAW_BASE} table below is only a compatibility fallback when no catalogue service is
 * initialized (static unit-test contexts).</p>
 */
public final class MarketPricing {
    public static final long MIN_RAW_PRICE = 1L;
    public static final long MAX_RAW_PRICE = 40L;
    public static final int MIN_DEMAND_LEVEL = 1;
    public static final int MAX_DEMAND_LEVEL = 5;

    private static final java.util.Map<String, Long> RAW_BASE = java.util.Map.ofEntries(
            java.util.Map.entry("minecraft:bread", 5L),
            java.util.Map.entry("minecraft:wheat", 4L),
            java.util.Map.entry("minecraft:potato", 3L),
            java.util.Map.entry("minecraft:carrot", 3L),
            java.util.Map.entry("minecraft:oak_planks", 2L),
            java.util.Map.entry("minecraft:cobblestone", 1L),
            java.util.Map.entry("minecraft:gravel", 1L),
            java.util.Map.entry("minecraft:stone", 2L),
            java.util.Map.entry("minecraft:oak_log", 3L),
            java.util.Map.entry("minecraft:coal", 6L),
            java.util.Map.entry("minecraft:iron_ingot", 14L),
            java.util.Map.entry("minecraft:glass", 4L));

    private MarketPricing() {
    }

    public static OptionalLong rawBasePrice(ResourceLocation item) {
        return CataloguePricing.unitPrice(item, () -> {
            Long value = RAW_BASE.get(item.toString());
            return value == null ? OptionalLong.empty() : OptionalLong.of(value);
        });
    }

    public static boolean isSupportedRawItem(ResourceLocation item) {
        return rawBasePrice(item).isPresent();
    }

    public static int demandLevel(int stock, int desiredStock, int recentVolume) {
        int desired = Math.max(1, desiredStock);
        int stockNorm = Math.max(0, stock);
        int level;
        if (stockNorm == 0) {
            level = 5;
        } else if (stockNorm * 2 < desired) {
            level = 4;
        } else if (stockNorm < desired) {
            level = 3;
        } else if (stockNorm <= desired * 2) {
            level = 2;
        } else {
            level = 1;
        }
        if (recentVolume > desired * 4) {
            level = Math.max(1, level - 1);
        }
        return Math.max(MIN_DEMAND_LEVEL, Math.min(MAX_DEMAND_LEVEL, level));
    }

    /** Price per single raw item. Demand level raises price linearly; scarcity and bounds are clamped. */
    public static long rawUnitPrice(ResourceLocation item, int demandLevel, int stock, int desiredStock) {
        long base = rawBasePrice(item).orElseThrow(() ->
                new IllegalArgumentException("unsupported raw market item: " + item));
        int level = Math.max(MIN_DEMAND_LEVEL, Math.min(MAX_DEMAND_LEVEL, demandLevel));
        long price = (base * (100L + 20L * level)) / 100L;
        int desired = Math.max(1, desiredStock);
        if (stock <= 0) {
            price += base;
        } else if (stock < desired) {
            price += base / 2L;
        }
        return Math.max(MIN_RAW_PRICE, Math.min(MAX_RAW_PRICE, price));
    }

    /** Raw quantity the settlement asks for one finished item, bounded to [1, 16]. */
    public static int finishedExchangeRawQuantity(FinishedItemCatalog.Entry entry,
            ResourceLocation rawItem, int desiredStock, int stock) {
        long finishedPrice = CataloguePricing.unitPrice(entry.itemId(),
                () -> OptionalLong.of(entry.basePrice())).orElseThrow(() ->
                new IllegalArgumentException("finished item is not tradeable: " + entry.itemId()));
        long rawPrice = rawUnitPrice(rawItem, demandLevel(stock, desiredStock, 0), stock, desiredStock);
        long qty = (finishedPrice + rawPrice - 1L) / Math.max(1L, rawPrice);
        return (int) Math.max(1L, Math.min(16L, qty));
    }

    /** Budget cap a settlement may commit to one raw-purchase offer (bounded fraction, never negative). */
    public static long boundedOfferBudget(long treasuryBalance, int units, long unitPrice) {
        if (treasuryBalance <= 0L || units <= 0 || unitPrice <= 0L) {
            return 0L;
        }
        long cap = Math.max(0L, treasuryBalance / 3L);
        long desired = 0L;
        try {
            desired = Math.multiplyExact((long) units, unitPrice);
        } catch (ArithmeticException ignored) {
            desired = Long.MAX_VALUE / 2L;
        }
        return Math.min(Math.min(cap, desired), 50_000L);
    }

    public static int boundedUnitsFromStock(int stock, int desiredStock, int maxCap) {
        int excess = Math.max(0, stock - Math.max(0, desiredStock));
        return Math.min(Math.max(1, maxCap), excess);
    }

    public static long boundedFinishedBarterValue(int rawQuantity, long rawUnitPrice) {
        return Math.max(1L, (long) rawQuantity * Math.max(1L, rawUnitPrice));
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy.catalog;

import net.minecraft.resources.ResourceLocation;

/** Overflow-safe valuation of a stack count using a deterministic unit valuation. */
public record StackValuation(
        ResourceLocation itemId,
        int count,
        long unitValue,
        long totalValue,
        ItemValuation itemValuation,
        boolean containerContentsExcluded) {

    public StackValuation {
        if (itemId == null) {
            throw new IllegalArgumentException("item id is required");
        }
        if (itemValuation == null) {
            throw new IllegalArgumentException("item valuation is required");
        }
        if (count < 0) {
            throw new IllegalArgumentException("stack count must not be negative");
        }
        if (unitValue < 0L) {
            throw new IllegalArgumentException("unit value must not be negative");
        }
        totalValue = saturatedMultiply(unitValue, count);
    }

    public static StackValuation of(ItemValuation valuation, int count) {
        return new StackValuation(valuation.itemId(), count, valuation.adjustedUnitPrice(), 0L,
                valuation, valuation.containerContentsExcluded());
    }

    public static long saturatedAdd(long left, long right) {
        if (left < 0L || right < 0L) {
            throw new IllegalArgumentException("saturatedAdd requires non-negative inputs");
        }
        if (left > Long.MAX_VALUE - right) {
            return Long.MAX_VALUE;
        }
        return left + right;
    }

    public static long saturatedMultiply(long left, long right) {
        if (left < 0L || right < 0L) {
            throw new IllegalArgumentException("saturatedMultiply requires non-negative inputs");
        }
        if (left == 0L || right == 0L) {
            return 0L;
        }
        if (left > Long.MAX_VALUE / right) {
            return Long.MAX_VALUE;
        }
        return left * right;
    }
}

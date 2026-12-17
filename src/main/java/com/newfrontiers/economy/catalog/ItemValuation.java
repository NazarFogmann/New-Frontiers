// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy.catalog;

import java.util.List;
import net.minecraft.resources.ResourceLocation;

/**
 * Component-aware valuation of one unit of an item. Only whitelisted component rules may adjust
 * the base price; container contents are never included in the base container value.
 */
public record ItemValuation(
        ResourceLocation itemId,
        CatalogueStatus status,
        long baseUnitPrice,
        long adjustedUnitPrice,
        long durabilityAdjustment,
        long gunStateAdjustment,
        long customComponentAdjustment,
        boolean containerContentsExcluded,
        boolean gunStateBridgeApplied,
        List<String> notes) {

    public ItemValuation {
        if (itemId == null) {
            throw new IllegalArgumentException("item id is required");
        }
        status = status == null ? CatalogueStatus.NON_TRADEABLE : status;
        if (baseUnitPrice < 0L || adjustedUnitPrice < 0L) {
            throw new IllegalArgumentException("valuation prices must be non-negative");
        }
        if (durabilityAdjustment > 0L || gunStateAdjustment < 0L || customComponentAdjustment < 0L) {
            throw new IllegalArgumentException("component adjustment bounds violated");
        }
        notes = notes == null ? List.of() : List.copyOf(notes);
    }

    public long unitValue() {
        return adjustedUnitPrice;
    }

    public boolean tradeable() {
        return status == CatalogueStatus.TRADEABLE;
    }
}

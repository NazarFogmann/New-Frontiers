// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy.catalog;

import java.util.Objects;
import net.minecraft.resources.ResourceLocation;

/**
 * Immutable validated catalogue entry keyed by stable registry id.
 *
 * <p>Tradeable entries require a positive bounded unit price; non-tradeable entries require a
 * zero unit price and a non-blank rationale/reason. Display names are never used as identity.</p>
 */
public record CatalogueEntry(ResourceLocation itemId, String displayKey, String displayName,
        CatalogueCategory category, long unitPrice, CatalogueStatus status, PricingSource source,
        String rationale, ComponentPolicy componentPolicy) {
    public static final long MIN_TRADEABLE_PRICE = 1L;
    public static final long MAX_UNIT_PRICE = 1_000_000L;

    public CatalogueEntry {
        Objects.requireNonNull(itemId, "itemId");
        Objects.requireNonNull(category, "category");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(componentPolicy, "componentPolicy");
        if (displayKey == null || displayKey.isBlank()) {
            throw new IllegalArgumentException("display key is required for " + itemId);
        }
        if (displayName == null || displayName.isBlank()) {
            throw new IllegalArgumentException("display name is required for " + itemId);
        }
        if (rationale == null || rationale.isBlank()) {
            throw new IllegalArgumentException("rationale is required for " + itemId);
        }
        if (status == CatalogueStatus.TRADEABLE) {
            if (unitPrice < MIN_TRADEABLE_PRICE || unitPrice > MAX_UNIT_PRICE) {
                throw new IllegalArgumentException("tradeable unit price out of bounds for " + itemId + ": " + unitPrice);
            }
        } else if (unitPrice != 0L) {
            throw new IllegalArgumentException("non-tradeable entry must have zero price: " + itemId);
        }
    }

    public static CatalogueEntry tradeable(ResourceLocation itemId, String displayName,
            CatalogueCategory category, long unitPrice, PricingSource source, String rationale,
            ComponentPolicy componentPolicy) {
        return new CatalogueEntry(itemId, translationKey(itemId), displayName, category, unitPrice,
                CatalogueStatus.TRADEABLE, source, rationale, componentPolicy);
    }

    public static CatalogueEntry nonTradeable(ResourceLocation itemId, String displayName,
            CatalogueCategory category, PricingSource source, String reason, ComponentPolicy componentPolicy) {
        return new CatalogueEntry(itemId, translationKey(itemId), displayName, category, 0L,
                CatalogueStatus.NON_TRADEABLE, source, reason, componentPolicy);
    }

    public boolean isTradeable() {
        return status == CatalogueStatus.TRADEABLE;
    }

    public String reason() {
        return status == CatalogueStatus.NON_TRADEABLE ? rationale : "";
    }

    public static String translationKey(ResourceLocation itemId) {
        return "item." + itemId.getNamespace() + "." + itemId.getPath();
    }

    public static String defaultDisplayName(ResourceLocation itemId) {
        String[] parts = itemId.getPath().split("_");
        StringBuilder builder = new StringBuilder();
        for (String part : parts) {
            if (part.isEmpty()) {
                continue;
            }
            if (!builder.isEmpty()) {
                builder.append(' ');
            }
            builder.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
        }
        String name = builder.isEmpty() ? itemId.getPath() : builder.toString();
        if (!"minecraft".equals(itemId.getNamespace())) {
            return name + " (" + itemId.getNamespace() + ")";
        }
        return name;
    }
}

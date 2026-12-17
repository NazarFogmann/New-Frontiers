// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy.catalog;

/**
 * Whitelist-only component valuation policy attached to a catalogue entry.
 *
 * <p>Only durability condition, Superb Warfare gun state (loaded ammunition) and bounded
 * enchantment levels may modify the base price. Unknown or extra components are ignored and
 * container contents are never folded into the container price.</p>
 */
public record ComponentPolicy(boolean durabilityAdjusted, boolean gunStatePriced,
        int maxGunPremiumPercent, int maxEnchantmentPremiumPercent) {
    public static final ComponentPolicy NONE = new ComponentPolicy(false, false, 0, 0);
    public static final ComponentPolicy STANDARD = new ComponentPolicy(true, true, 25, 20);

    public ComponentPolicy {
        if (maxGunPremiumPercent < 0 || maxGunPremiumPercent > 100) {
            throw new IllegalArgumentException("maxGunPremiumPercent must be 0..100");
        }
        if (maxEnchantmentPremiumPercent < 0 || maxEnchantmentPremiumPercent > 100) {
            throw new IllegalArgumentException("maxEnchantmentPremiumPercent must be 0..100");
        }
    }
}

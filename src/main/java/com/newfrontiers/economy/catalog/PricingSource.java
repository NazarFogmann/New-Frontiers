// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy.catalog;

/** How the unit price of a catalogue entry was derived. Overrides always win. */
public enum PricingSource {
    OVERRIDE,
    RECIPE,
    FORMULA,
    DEFAULT
}

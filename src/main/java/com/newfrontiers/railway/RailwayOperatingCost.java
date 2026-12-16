// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

/**
 * Deterministic railway operating-cost tariff.
 *
 * <p>The tariff uses only data the system actually has at dispatch time: the directed live-graph
 * distance from the train to the destination station, and the requested cargo quantity.</p>
 *
 * <pre>
 *   cost = BASE_FEE + PER_BLOCK * distanceBlocks + PER_ITEM * quantity
 * </pre>
 *
 * <p>Units are whole settlement credits. All arithmetic is integer; negative inputs are rejected and
 * overflow raises instead of wrapping. A partial delivery settles the fixed fee plus the per-block
 * charge once and applies the per-item charge only to the verified delivered quantity; the remainder
 * of the reservation is released.</p>
 */
public final class RailwayOperatingCost {
    /** Fixed service component charged once per dispatch. */
    public static final long BASE_FEE = 20L;
    /** Charge per block of directed live-graph route distance. */
    public static final long PER_BLOCK = 1L;
    /** Charge per item of requested cargo. */
    public static final long PER_ITEM = 2L;

    private RailwayOperatingCost() {
    }

    public static long calculate(int distanceBlocks, int quantity) {
        if (distanceBlocks < 0 || quantity < 0) {
            throw new IllegalArgumentException("tariff inputs must not be negative");
        }
        try {
            long distancePart = Math.multiplyExact((long) distanceBlocks, PER_BLOCK);
            long itemPart = Math.multiplyExact((long) quantity, PER_ITEM);
            return Math.addExact(BASE_FEE, Math.addExact(distancePart, itemPart));
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("tariff cost overflow", e);
        }
    }

    /** Cost for the quantity actually delivered; the fixed and distance components stay once. */
    public static long delivered(int distanceBlocks, int deliveredQuantity) {
        return calculate(distanceBlocks, deliveredQuantity);
    }

    public static String formula() {
        return "cost = " + BASE_FEE + " + " + PER_BLOCK + "*distanceBlocks + "
                + PER_ITEM + "*quantity credits";
    }
}

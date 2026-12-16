// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class RailwayOperatingCostTest {
    @Test
    void formulaIsFixedAndDeterministic() {
        assertEquals(20L, RailwayOperatingCost.calculate(0, 0));
        assertEquals(36L, RailwayOperatingCost.calculate(10, 3));
        assertEquals(36L, RailwayOperatingCost.calculate(10, 3));
        assertEquals(20L + 120L + 40L, RailwayOperatingCost.calculate(120, 20));
    }

    @Test
    void deliveredUsesTheSameFormulaOnTheDeliveredQuantity() {
        assertEquals(RailwayOperatingCost.calculate(10, 2),
                RailwayOperatingCost.delivered(10, 2));
        assertEquals(20L + 10L, RailwayOperatingCost.delivered(10, 0));
    }

    @Test
    void negativeInputsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> RailwayOperatingCost.calculate(-1, 0));
        assertThrows(IllegalArgumentException.class, () -> RailwayOperatingCost.calculate(0, -1));
    }

    @Test
    void largeInputsDoNotWrap() {
        long cost = RailwayOperatingCost.calculate(Integer.MAX_VALUE, Integer.MAX_VALUE);
        assertEquals(20L + Integer.MAX_VALUE + 2L * Integer.MAX_VALUE, cost);
    }
}

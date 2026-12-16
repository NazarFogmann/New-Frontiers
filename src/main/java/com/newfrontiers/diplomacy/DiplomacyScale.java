// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.diplomacy;

/** Documented relation scale shared by APIs and commands. */
public final class DiplomacyScale {
    public static final int MIN = -100;
    public static final int MAX = 100;

    private DiplomacyScale() {
    }

    public enum RelationCategory {
        HOSTILE,
        UNFRIENDLY,
        NEUTRAL,
        FRIENDLY,
        ALLIED
    }

    public static RelationCategory category(int value) {
        int clamped = clamp(value);
        if (clamped <= -50) {
            return RelationCategory.HOSTILE;
        }
        if (clamped <= -10) {
            return RelationCategory.UNFRIENDLY;
        }
        if (clamped <= 9) {
            return RelationCategory.NEUTRAL;
        }
        if (clamped <= 49) {
            return RelationCategory.FRIENDLY;
        }
        return RelationCategory.ALLIED;
    }

    public static int clamp(int value) {
        return Math.max(MIN, Math.min(MAX, value));
    }

    public static boolean isInRange(int value) {
        return value >= MIN && value <= MAX;
    }

    public static boolean atLeast(int value, int threshold) {
        return clamp(value) >= threshold;
    }
}

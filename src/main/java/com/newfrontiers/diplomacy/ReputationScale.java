// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.diplomacy;

/** Documented 0..100 reputation scale. Reputation is directional bloc-to-bloc standing. */
public final class ReputationScale {
    public static final int MIN = 0;
    public static final int MAX = 100;
    public static final int DEFAULT = 50;
    public static final int SELF = 100;

    private ReputationScale() {
    }

    public enum ReputationCategory {
        HOSTILE,
        DISTRUSTED,
        NEUTRAL,
        TRUSTED,
        RESPECTED
    }

    public static ReputationCategory category(int value) {
        int clamped = clamp(value);
        if (clamped <= 19) {
            return ReputationCategory.HOSTILE;
        }
        if (clamped <= 39) {
            return ReputationCategory.DISTRUSTED;
        }
        if (clamped <= 59) {
            return ReputationCategory.NEUTRAL;
        }
        if (clamped <= 79) {
            return ReputationCategory.TRUSTED;
        }
        return ReputationCategory.RESPECTED;
    }

    public static int clamp(int value) {
        return Math.max(MIN, Math.min(MAX, value));
    }

    public static boolean isInRange(int value) {
        return value >= MIN && value <= MAX;
    }

    public static boolean meets(int value, int minimum) {
        return clamp(value) >= minimum;
    }
}

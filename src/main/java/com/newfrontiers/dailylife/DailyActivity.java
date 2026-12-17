// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.dailylife;

/** Server-authoritative NPC daily-life activity state. */
public enum DailyActivity {
    IDLE,
    TRAVEL_TO_WORK,
    WORKING,
    TRAVEL_TO_BED,
    SLEEPING,
    RESTING,
    COMBAT,
    WORK_UNAVAILABLE,
    SLEEP_UNAVAILABLE;

    public static DailyActivity parse(String raw) {
        if (raw == null || raw.isBlank()) return IDLE;
        try {
            return valueOf(raw.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return IDLE;
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.npc;

/**
 * Minimal extensible need types for Phase 2.
 *
 * <p>Values are integers in {@code [0, 1000]}. The decay rate is expressed per full Minecraft day
 * (24,000 ticks) and is only applied by an explicit caller; nothing decays while the server is
 * stopped. The set is intentionally small; new needs must be added here with a stable id.</p>
 */
public enum NpcNeed {
    FOOD("food", 0, 100, 100, 20),
    REST("rest", 0, 100, 100, 20);

    public static final long TICKS_PER_DAY = 24_000L;

    private final String id;
    private final int min;
    private final int max;
    private final int initial;
    private final int decayPerDay;

    NpcNeed(String id, int min, int max, int initial, int decayPerDay) {
        this.id = id;
        this.min = min;
        this.max = max;
        this.initial = initial;
        this.decayPerDay = decayPerDay;
    }

    public String id() {
        return id;
    }

    public int min() {
        return min;
    }

    public int max() {
        return max;
    }

    public int initial() {
        return initial;
    }

    public int decayPerDay() {
        return decayPerDay;
    }

    public int clamp(int value) {
        return Math.max(min, Math.min(max, value));
    }

    public static NpcNeed byIdOrNull(String id) {
        if (id == null) {
            return null;
        }
        for (NpcNeed need : values()) {
            if (need.id.equals(id)) {
                return need;
            }
        }
        return null;
    }
}

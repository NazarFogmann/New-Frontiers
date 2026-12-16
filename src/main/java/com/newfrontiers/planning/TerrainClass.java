// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.planning;

/** Explicit, explainable terrain classification used by the settlement planner. */
public enum TerrainClass {
    BUILDABLE(true, false),
    ROAD_SUITABLE(true, false),
    ADAPTABLE(true, false),
    STEEP(true, false),
    WATER(true, true),
    DEEP_OBSTACLE(false, true),
    PROTECTED(false, true),
    UNSAFE_GROUND(false, true),
    UNCLASSIFIED(false, true);

    private final boolean adaptable;
    private final boolean permanent;

    TerrainClass(boolean adaptable, boolean permanent) {
        this.adaptable = adaptable;
        this.permanent = permanent;
    }

    public boolean adaptable() {
        return adaptable;
    }

    public boolean permanent() {
        return permanent;
    }
}

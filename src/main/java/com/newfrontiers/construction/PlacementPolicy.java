// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

/** Explicit policy controlling which existing blocks a building may replace. */
public enum PlacementPolicy {
    /** Only air, cave air and replaceable ground cover may occupy the footprint. */
    AIR_ONLY,
    /**
     * Air, ground cover and common natural terrain (dirt, grass, sand, gravel, stone, deepslate,
     * snow) may be occupied. Block entities, fluids, logs, leaves and player structures still block
     * placement. No current built-in definition uses this policy.
     */
    NATURAL_REPLACEABLE;

    public boolean allows(BlockKind kind) {
        if (kind == null || kind == BlockKind.UNLOADED) {
            return false;
        }
        return kind == BlockKind.AIR
                || kind == BlockKind.REPLACEABLE
                || (this == NATURAL_REPLACEABLE && kind == BlockKind.SOFT_NATURAL);
    }
}

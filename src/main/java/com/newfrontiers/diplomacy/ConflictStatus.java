// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.diplomacy;

import java.util.EnumSet;
import java.util.Set;

/** Explicit diplomatic-conflict state machine. No combat is implied or started. */
public enum ConflictStatus {
    PROPOSED,
    ACTIVE,
    CEASEFIRE,
    RESOLVED,
    TERMINATED;

    public boolean canTransitionTo(ConflictStatus next) {
        if (next == null) {
            return false;
        }
        if (next == this) {
            return true;
        }
        return switch (this) {
            case PROPOSED -> EnumSet.of(ACTIVE, TERMINATED).contains(next);
            case ACTIVE -> EnumSet.of(CEASEFIRE, RESOLVED, TERMINATED).contains(next);
            case CEASEFIRE -> EnumSet.of(ACTIVE, RESOLVED, TERMINATED).contains(next);
            case RESOLVED, TERMINATED -> Set.of().contains(next);
        };
    }

    public boolean isTerminal() {
        return this == RESOLVED || this == TERMINATED;
    }

    public boolean isOngoing() {
        return this == ACTIVE || this == CEASEFIRE;
    }
}

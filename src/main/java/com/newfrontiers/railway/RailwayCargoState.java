// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

/** Physical cargo state for a railway manifest. */
public enum RailwayCargoState {
    PLANNED,
    RESERVED,
    LOADING,
    PARTIALLY_LOADED,
    LOADED,
    IN_TRANSIT,
    UNLOADING,
    DELIVERED,
    PARTIALLY_DELIVERED,
    FAILED,
    CANCELLED,
    RECOVERY_REQUIRED;

    public boolean isTerminal() {
        return this == DELIVERED || this == FAILED || this == CANCELLED;
    }

    public Set<RailwayCargoState> allowedTransitions() {
        return switch (this) {
            case PLANNED -> EnumSet.of(RESERVED, CANCELLED, FAILED);
            case RESERVED -> EnumSet.of(LOADING, RECOVERY_REQUIRED, CANCELLED, FAILED);
            case LOADING -> EnumSet.of(LOADED, PARTIALLY_LOADED, RECOVERY_REQUIRED, FAILED);
            case PARTIALLY_LOADED -> EnumSet.of(LOADING, LOADED, RECOVERY_REQUIRED, FAILED);
            case LOADED -> EnumSet.of(IN_TRANSIT, RECOVERY_REQUIRED, FAILED);
            case IN_TRANSIT -> EnumSet.of(UNLOADING, RECOVERY_REQUIRED, FAILED);
            case UNLOADING -> EnumSet.of(DELIVERED, PARTIALLY_DELIVERED, RECOVERY_REQUIRED, FAILED);
            case PARTIALLY_DELIVERED -> EnumSet.of(DELIVERED, FAILED);
            case RECOVERY_REQUIRED -> EnumSet.of(LOADING, LOADED, IN_TRANSIT, UNLOADING, DELIVERED,
                    PARTIALLY_DELIVERED, FAILED, CANCELLED);
            case DELIVERED, FAILED, CANCELLED -> EnumSet.noneOf(RailwayCargoState.class);
        };
    }

    public boolean canTransitionTo(RailwayCargoState next) {
        return next != null && (next == this || allowedTransitions().contains(next));
    }

    public static RailwayCargoState parse(String value) {
        if (value == null) {
            throw new IllegalArgumentException("railway cargo state is required");
        }
        try {
            return valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown railway cargo state: '" + value + "'");
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.lifecycle;

/** Persisted, explicit cause of a settlement destruction. */
public enum DestructionCause {
    HOSTILE_FACTION,
    ECONOMIC_COLLAPSE,
    POPULATION_EXTINCTION,
    ADMINISTRATIVE,
    OTHER,
    /** Migration-only marker for pre-cause records: never auto-pays. */
    UNRECORDED_LEGACY;

    public boolean hostile() {
        return this == HOSTILE_FACTION;
    }

    public static DestructionCause require(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("destruction cause is required");
        }
        try {
            return valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown destruction cause: " + value);
        }
    }
}
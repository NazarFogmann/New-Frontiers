// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

/** Lifecycle state of a persisted railway patrol assignment. */
public enum RailwayPatrolStatus {
    ACTIVE,
    RELEASED;

    public boolean isTerminal() {
        return this == RELEASED;
    }

    public static RailwayPatrolStatus parse(String value) {
        if (value == null) {
            throw new IllegalArgumentException("railway patrol status is required");
        }
        try {
            return valueOf(value);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown railway patrol status: " + value);
        }
    }
}

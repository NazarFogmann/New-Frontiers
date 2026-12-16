// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

/** Persistent lifecycle of a logical railway segment. */
public enum RailwaySegmentStatus {
    PLANNED,
    APPROVED,
    FUNDED,
    CONSTRUCTING,
    COMPLETED,
    OPERATIONAL,
    PAUSED,
    BLOCKED,
    FAILED,
    CANCELLED,
    RECOVERY_REQUIRED;

    public boolean isTerminal() {
        return this == COMPLETED || this == OPERATIONAL || this == FAILED || this == CANCELLED;
    }

    public boolean isOperational() {
        return this == OPERATIONAL;
    }

    public static RailwaySegmentStatus parse(String value) {
        if (value == null) {
            return PLANNED;
        }
        try {
            return valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return PLANNED;
        }
    }
}

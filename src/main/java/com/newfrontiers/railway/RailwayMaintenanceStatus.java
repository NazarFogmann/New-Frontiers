// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

/** Lifecycle state of a persisted railway maintenance request. */
public enum RailwayMaintenanceStatus {
    OPEN,
    AWAITING_MATERIALS,
    IN_PROGRESS,
    BLOCKED,
    VALIDATING,
    COMPLETED,
    CANCELLED,
    MANUAL_REQUIRED;

    public boolean isTerminal() {
        return this == COMPLETED || this == CANCELLED || this == MANUAL_REQUIRED;
    }

    public boolean isActive() {
        return !isTerminal();
    }

    public static RailwayMaintenanceStatus parse(String value) {
        if (value == null) {
            throw new IllegalArgumentException("railway maintenance status is required");
        }
        try {
            return valueOf(value);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown railway maintenance status: " + value);
        }
    }
}

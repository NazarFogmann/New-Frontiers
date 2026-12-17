// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

/** Lifecycle state of a reported railway incident. */
public enum RailwayIncidentStatus {
    OPEN,
    RESOLVED;

    public boolean isTerminal() {
        return this == RESOLVED;
    }

    public boolean open() {
        return this == OPEN;
    }

    public static RailwayIncidentStatus parse(String value) {
        if (value == null) {
            throw new IllegalArgumentException("railway incident status is required");
        }
        try {
            return valueOf(value);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown railway incident status: " + value);
        }
    }
}

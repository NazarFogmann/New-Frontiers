// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

/** Priority level of a reported railway incident. */
public enum RailwayIncidentSeverity {
    LOW,
    MEDIUM,
    HIGH,
    CRITICAL;

    public static RailwayIncidentSeverity parse(String value) {
        if (value == null) {
            throw new IllegalArgumentException("railway incident severity is required");
        }
        try {
            return valueOf(value);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown railway incident severity: " + value);
        }
    }
}

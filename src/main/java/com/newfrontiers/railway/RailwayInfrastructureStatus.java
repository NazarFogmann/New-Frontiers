// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

/** Operational condition of a tracked railway infrastructure asset. */
public enum RailwayInfrastructureStatus {
    UNKNOWN,
    OPERATIONAL,
    DAMAGED,
    UNAVAILABLE;

    public static RailwayInfrastructureStatus parse(String value) {
        if (value == null) {
            throw new IllegalArgumentException("railway infrastructure status is required");
        }
        try {
            return valueOf(value);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown railway infrastructure status: " + value);
        }
    }
}

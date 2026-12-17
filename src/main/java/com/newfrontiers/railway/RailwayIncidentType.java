// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

/** Classification of a reported railway security or maintenance incident. */
public enum RailwayIncidentType {
    TRACK_DAMAGE,
    MISSING_TRACK,
    STATION_UNAVAILABLE,
    INFRASTRUCTURE_DAMAGE,
    HOSTILE_PRESENCE,
    TRAIN_DISRUPTION,
    MAINTENANCE_FAILURE,
    BLOCKED_SECTION;

    public static RailwayIncidentType parse(String value) {
        if (value == null) {
            throw new IllegalArgumentException("railway incident type is required");
        }
        try {
            return valueOf(value);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown railway incident type: " + value);
        }
    }
}

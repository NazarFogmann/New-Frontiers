// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

/** Origin of a reported railway incident observation. */
public enum RailwayIncidentSource {
    INFRASTRUCTURE_SCAN,
    PATROL_OBSERVATION,
    TRAIN_OBSERVATION,
    MAINTENANCE,
    OPERATOR;

    public static RailwayIncidentSource parse(String value) {
        if (value == null) {
            throw new IllegalArgumentException("railway incident source is required");
        }
        try {
            return valueOf(value);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown railway incident source: " + value);
        }
    }
}

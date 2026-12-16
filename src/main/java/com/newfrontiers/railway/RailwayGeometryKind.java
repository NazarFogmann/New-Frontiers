// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

/** Ordered physical geometry of a planned railway route. */
public enum RailwayGeometryKind {
    STATION_APPROACH,
    STRAIGHT,
    CURVE,
    BRIDGE,
    TUNNEL;

    public boolean isCurve() {
        return this == CURVE;
    }

    public boolean isEngineeringSpan() {
        return this == BRIDGE || this == TUNNEL;
    }

    public static RailwayGeometryKind parse(String value) {
        if (value == null) {
            return STRAIGHT;
        }
        try {
            return valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return STRAIGHT;
        }
    }
}

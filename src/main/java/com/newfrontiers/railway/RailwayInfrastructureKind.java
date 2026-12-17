// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

/** Physical kind of a tracked railway infrastructure asset. */
public enum RailwayInfrastructureKind {
    TRACK_SECTION,
    BRIDGE,
    JUNCTION,
    STATION,
    DEPOT,
    SECURITY_POST;

    public static RailwayInfrastructureKind parse(String value) {
        if (value == null) {
            throw new IllegalArgumentException("railway infrastructure kind is required");
        }
        try {
            return valueOf(value);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown railway infrastructure kind: " + value);
        }
    }
}

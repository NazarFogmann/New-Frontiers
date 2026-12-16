// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import java.util.Locale;

/** Logical role of a railway station association. */
public enum RailwayStationRole {
    SOURCE,
    DESTINATION,
    BOTH;

    public boolean canSource() {
        return this == SOURCE || this == BOTH;
    }

    public boolean canDestination() {
        return this == DESTINATION || this == BOTH;
    }

    public static RailwayStationRole parse(String value) {
        if (value == null) {
            throw new IllegalArgumentException("railway station role is required");
        }
        try {
            return valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown railway station role: '" + value + "'");
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

/** Persistent lifecycle of an economic reservation for railway construction. */
public enum RailwayFundingStatus {
    RESERVED,
    CONSUMED,
    RELEASED,
    REFUNDED,
    FAILED;

    public boolean isOpen() {
        return this == RESERVED;
    }

    public static RailwayFundingStatus parse(String value) {
        if (value == null) {
            return RESERVED;
        }
        try {
            return valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return RESERVED;
        }
    }
}

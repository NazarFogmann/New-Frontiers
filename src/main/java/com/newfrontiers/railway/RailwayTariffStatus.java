// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

/** Lifecycle of a railway operating-cost reservation. */
public enum RailwayTariffStatus {
    RESERVED,
    SETTLED,
    RELEASED;

    public boolean isOpen() {
        return this == RESERVED;
    }

    public boolean isTerminal() {
        return this != RESERVED;
    }

    public static RailwayTariffStatus parse(String value) {
        if (value == null) {
            throw new IllegalArgumentException("tariff status is required");
        }
        return valueOf(value);
    }
}

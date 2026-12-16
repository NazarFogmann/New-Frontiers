// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.infrastructure;

import java.util.Locale;

/** Logical category of a persistent infrastructure object. */
public enum InfrastructureCategory {
    ROAD("road"),
    STORAGE("storage"),
    PRODUCTION("production");

    private final String id;

    InfrastructureCategory(String id) {
        this.id = id;
    }

    public String id() {
        return id;
    }

    public static InfrastructureCategory parse(String value) {
        if (value == null) {
            throw new IllegalArgumentException("infrastructure category is required");
        }
        try {
            return valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown infrastructure category: '" + value + "'");
        }
    }
}

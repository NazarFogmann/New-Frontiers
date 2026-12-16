// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.urban;

import java.util.Locale;

public enum ZoneType {
    RESIDENTIAL,
    AGRICULTURAL,
    COMMERCIAL,
    INDUSTRIAL,
    STORAGE,
    PUBLIC,
    MILITARY,
    INFRASTRUCTURE;

    public static ZoneType parse(String value) {
        if (value == null) {
            return INFRASTRUCTURE;
        }
        try {
            return ZoneType.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return INFRASTRUCTURE;
        }
    }
}

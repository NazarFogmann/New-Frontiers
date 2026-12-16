// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.logistics;

import java.util.Locale;

/**
 * Logical role of a {@link Waypoint}.
 *
 * <p>Categories describe intent only. They never create blocks, entities, inventories, stations or
 * transport infrastructure. A {@code STORAGE} waypoint, for example, does not assert that a chest
 * exists at the position.</p>
 */
public enum WaypointCategory {
    SETTLEMENT_CENTER("settlement_center"),
    STORAGE("storage"),
    PRODUCTION("production"),
    CONSTRUCTION_SITE("construction_site"),
    TRANSPORT_INTERCHANGE("transport_interchange"),
    GENERIC("generic");

    private final String id;

    WaypointCategory(String id) {
        this.id = id;
    }

    public String id() {
        return id;
    }

    public static WaypointCategory parse(String value) {
        if (value == null) {
            throw new IllegalArgumentException("waypoint category is required");
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        try {
            return valueOf(normalized);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown waypoint category: '" + value + "'");
        }
    }
}

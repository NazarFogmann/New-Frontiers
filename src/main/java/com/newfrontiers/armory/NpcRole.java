// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.armory;

import java.util.Locale;

/** Explode role taxonomy for faction armory loadouts. Derived from existing NPC profession data. */
public enum NpcRole {
    CIVILIAN,
    GUARD,
    RIFLEMAN,
    SNIPER,
    ANTI_ARMOR;

    public static final String RAILWAY_GUARD_PROFESSION = "newfrontiers:railway_guard";
    public static final String RAILWAY_MAINTAINER_PROFESSION = "newfrontiers:railway_maintainer";

    public static NpcRole fromProfession(String professionId) {
        String value = professionId == null ? "" : professionId.toLowerCase(Locale.ROOT);
        if (matchesProfession(value, RAILWAY_GUARD_PROFESSION)) return GUARD;
        if (matchesProfession(value, RAILWAY_MAINTAINER_PROFESSION)) return CIVILIAN;
        if (value.contains("anti_armor") || value.contains("antiarmor") || value.contains("rpg")) {
            return ANTI_ARMOR;
        }
        if (value.contains("sniper")) return SNIPER;
        if (value.contains("rifle") || value.contains("soldier") || value.contains("infantry")
                || value.contains("military")) {
            return RIFLEMAN;
        }
        if (value.contains("guard") || value.contains("militia")) return GUARD;
        return CIVILIAN;
    }

    /** Railway maintainers are explicitly non-combat and never auto-armed. */
    public static boolean isRailwayMaintainer(String professionId) {
        String value = professionId == null ? "" : professionId.toLowerCase(Locale.ROOT);
        return matchesProfession(value, RAILWAY_MAINTAINER_PROFESSION);
    }

    private static boolean matchesProfession(String value, String canonicalId) {
        return value.equals(canonicalId)
                || value.equals(canonicalId.substring(canonicalId.indexOf(':') + 1));
    }

    public static NpcRole parse(String raw) {
        if (raw == null || raw.isBlank()) return CIVILIAN;
        try {
            return valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return CIVILIAN;
        }
    }

    public boolean military() {
        return this == RIFLEMAN || this == SNIPER || this == ANTI_ARMOR;
    }
}

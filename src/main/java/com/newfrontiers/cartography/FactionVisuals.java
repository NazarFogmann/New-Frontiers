// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.cartography;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Deterministic, restart-stable faction visual identity (ARGB color, short symbol). */
public final class FactionVisuals {
    private static final int[] PALETTE = {
            0x3B82F6, 0xEF4444, 0x22C55E, 0xF59E0B, 0xA855F7, 0x14B8A6,
            0xEC4899, 0x6366F1, 0x84CC16, 0xF97316, 0x06B6D4, 0xF43F5E
    };

    private FactionVisuals() {
    }

    public static int colorFor(String factionId) {
        if (factionId == null || factionId.isBlank()) return 0x94A3B8;
        return switch (factionId) {
            case "newfrontiers:new_world_union" -> PALETTE[0];
            case "newfrontiers:european_colonial_league" -> PALETTE[1];
            case "newfrontiers:eastern_pact" -> PALETTE[2];
            default -> PALETTE[Math.floorMod(stableHash(factionId), PALETTE.length)];
        };
    }

    public static int fillArgb(String factionId) {
        return 0x38000000 | (colorFor(factionId) & 0x00FFFFFF);
    }

    public static int borderArgb(String factionId) {
        return 0xE0000000 | (colorFor(factionId) & 0x00FFFFFF);
    }

    public static int brightBorderArgb(String factionId) {
        int rgb = colorFor(factionId) & 0x00FFFFFF;
        int r = Math.min(255, ((rgb >> 16) & 0xFF) + 48);
        int g = Math.min(255, ((rgb >> 8) & 0xFF) + 48);
        int b = Math.min(255, (rgb & 0xFF) + 48);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /** Converts standard 0xAARRGGBB to Xaero's 0xBBGGRRAA little-endian pixel color layout. */
    public static int toXaeroColor(int argb) {
        int a = (argb >>> 24) & 0xFF;
        int r = (argb >>> 16) & 0xFF;
        int g = (argb >>> 8) & 0xFF;
        int b = argb & 0xFF;
        return (b << 24) | (g << 16) | (r << 8) | a;
    }

    public static String symbolFor(String factionId, String displayName) {
        if (factionId == null || factionId.isBlank() || "neutral".equalsIgnoreCase(factionId)) return "N";
        String[] known = switch (factionId) {
            case "newfrontiers:new_world_union" -> new String[] {"NW", "N"};
            case "newfrontiers:european_colonial_league" -> new String[] {"EC", "E"};
            case "newfrontiers:eastern_pact" -> new String[] {"EP", "P"};
            default -> null;
        };
        if (known != null) return known[0];
        String source = displayName == null || displayName.isBlank() ? factionId : displayName;
        String[] words = source.replace('_', ' ').split("\\s+");
        StringBuilder sb = new StringBuilder();
        for (String word : words) {
            if (word.isBlank()) continue;
            char c = word.charAt(0);
            if (Character.isLetterOrDigit(c) && sb.length() < 2) sb.append(Character.toUpperCase(c));
            if (sb.length() == 2) break;
        }
        if (sb.isEmpty()) return "F";
        if (sb.length() == 1 && source.length() > 1) {
            char next = source.charAt(1);
            if (Character.isLetterOrDigit(next)) sb.append(Character.toUpperCase(next));
        }
        return sb.substring(0, Math.min(2, sb.length()));
    }

    /** Xaero waypoint color palette ordinal; deterministic and stable across restarts. */
    public static int waypointColorIndex(String factionId) {
        if (factionId == null || factionId.isBlank()
                || "newfrontiers:unaffiliated".equals(factionId) || "neutral".equals(factionId)) return 15; // WHITE
        return switch (factionId) {
            case "newfrontiers:new_world_union" -> 9; // BLUE
            case "newfrontiers:european_colonial_league" -> 12; // RED
            case "newfrontiers:eastern_pact" -> 10; // GREEN
            default -> Math.floorMod(stableHash(factionId), 16);
        };
    }

    private static int stableHash(String value) {
        int hash = 0x811C9DC5;
        for (byte b : value.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8)) {
            hash ^= (b & 0xFF);
            hash *= 0x01000193;
        }
        return hash;
    }
}

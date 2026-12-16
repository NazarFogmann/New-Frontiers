// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;

/** Pure coordinate and block-state rotation for construction projects (clockwise quarter turns). */
public final class BlueprintRotation {
    private static final String[] DIRECTIONS = {"north", "east", "south", "west"};
    private static final Map<String, String> TRACK_CLOCKWISE = Map.ofEntries(
            Map.entry("pd", "nd"), Map.entry("nd", "pd"),
            Map.entry("xo", "zo"), Map.entry("zo", "xo"),
            Map.entry("ae", "as"), Map.entry("as", "aw"),
            Map.entry("aw", "an"), Map.entry("an", "ae"),
            Map.entry("cr_pdx", "cr_ndz"), Map.entry("cr_ndx", "cr_pdz"),
            Map.entry("cr_pdz", "cr_ndx"), Map.entry("cr_ndz", "cr_pdx"));

    private BlueprintRotation() {
    }

    public static int normalize(int steps) {
        return Math.floorMod(steps, 4);
    }

    public static int rotatedWidth(int width, int depth, int steps) {
        return normalize(steps) % 2 == 1 ? depth : width;
    }

    public static int rotatedDepth(int width, int depth, int steps) {
        return normalize(steps) % 2 == 1 ? width : depth;
    }

    public static int[] rotateOffset(int x, int y, int z, int width, int depth, int steps) {
        return switch (normalize(steps)) {
            case 1 -> new int[] {depth - 1 - z, y, x};
            case 2 -> new int[] {width - 1 - x, y, depth - 1 - z};
            case 3 -> new int[] {z, y, width - 1 - x};
            default -> new int[] {x, y, z};
        };
    }

    public static BlockPos rotateOffset(BlockPos local, int width, int depth, int steps) {
        int[] rotated = rotateOffset(local.getX(), local.getY(), local.getZ(), width, depth, steps);
        return new BlockPos(rotated[0], rotated[1], rotated[2]);
    }

    public static List<BlockPos> rotateOffsets(List<BlockPos> localOffsets, int width, int depth, int steps) {
        List<BlockPos> rotated = new ArrayList<>();
        for (BlockPos offset : localOffsets) {
            rotated.add(rotateOffset(offset, width, depth, steps));
        }
        return List.copyOf(rotated);
    }

    public static String rotateState(String state, int steps) {
        int turns = normalize(steps);
        if (state == null || turns == 0 || !state.contains("[") || !state.endsWith("]")) {
            return state;
        }
        int bracket = state.indexOf('[');
        String base = state.substring(0, bracket);
        String properties = state.substring(bracket + 1, state.length() - 1);
        java.util.TreeMap<String, String> sorted = new java.util.TreeMap<>();
        for (String pair : properties.split(",")) {
            int equals = pair.indexOf('=');
            if (equals < 0) {
                sorted.put(pair, null);
                continue;
            }
            String key = pair.substring(0, equals);
            String value = pair.substring(equals + 1);
            String newKey = key;
            String newValue = value;
            if (key.equals("facing") && directionIndex(value) >= 0) {
                newValue = DIRECTIONS[(directionIndex(value) + turns) % 4];
            } else if (key.equals("axis") && turns % 2 == 1) {
                newValue = value.equals("x") ? "z" : value.equals("z") ? "x" : value;
            } else if (key.equals("shape") && base.equals("create:track")) {
                for (int i = 0; i < turns; i++) {
                    newValue = TRACK_CLOCKWISE.getOrDefault(newValue, newValue);
                }
            } else if (directionIndex(key) >= 0) {
                newKey = DIRECTIONS[(directionIndex(key) + turns) % 4];
            }
            sorted.put(newKey, newValue);
        }
        List<String> pairs = new ArrayList<>();
        for (var entry : sorted.entrySet()) {
            pairs.add(entry.getValue() == null ? entry.getKey() : entry.getKey() + "=" + entry.getValue());
        }
        return base + "[" + String.join(",", pairs) + "]";
    }

    private static int directionIndex(String value) {
        for (int i = 0; i < DIRECTIONS.length; i++) {
            if (DIRECTIONS[i].equals(value)) {
                return i;
            }
        }
        return -1;
    }
}

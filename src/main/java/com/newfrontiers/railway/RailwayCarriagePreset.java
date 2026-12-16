// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * One physical carriage design stored as data rather than code.
 *
 * <p>A carriage is described relative to the first track position after the assembly station:
 * {@code forward} counts track positions away from the station, {@code up} counts blocks above the
 * rail. Block-state strings may use the axis and facing attributes of the default east-west design;
 * the builder rotates them for north-south track. Every carriage must declare at least one Super
 * Glue span so Create can assemble it as a real carriage.</p>
 */
public record RailwayCarriagePreset(
        String id,
        int version,
        Kind kind,
        int length,
        int gapAfter,
        boolean requiresConductor,
        List<BlockPlacement> blocks,
        List<GlueSpan> glue) {

    public static final int MAX_LENGTH = 32;
    public static final int MAX_GAP_AFTER = 8;
    public static final int MAX_BLOCKS = 64;
    public static final int MAX_GLUE_SPANS = 8;

    public RailwayCarriagePreset {
        id = RailwayPresetIds.requireId(id, "carriage preset id");
        if (version <= 0 || version > 1000) {
            throw new IllegalArgumentException("carriage preset version must be 1..1000: " + id);
        }
        if (kind == null) {
            throw new IllegalArgumentException("carriage preset kind is required: " + id);
        }
        if (length < 2 || length > MAX_LENGTH) {
            throw new IllegalArgumentException("carriage length must be 2.." + MAX_LENGTH + ": " + id);
        }
        if (gapAfter < 0 || gapAfter > MAX_GAP_AFTER) {
            throw new IllegalArgumentException("carriage gap must be 0.." + MAX_GAP_AFTER + ": " + id);
        }
        blocks = blocks == null ? List.of() : List.copyOf(blocks);
        if (blocks.isEmpty() || blocks.size() > MAX_BLOCKS) {
            throw new IllegalArgumentException("carriage must have 1.." + MAX_BLOCKS + " blocks: " + id);
        }
        Set<String> occupied = new HashSet<>();
        for (BlockPlacement block : blocks) {
            if (block == null) {
                throw new IllegalArgumentException("carriage contains a null block: " + id);
            }
            if (block.forward() < 0 || block.forward() >= length) {
                throw new IllegalArgumentException("carriage block forward offset out of bounds: " + id);
            }
            if (block.up() < 0 || block.up() > 4) {
                throw new IllegalArgumentException("carriage block height out of bounds: " + id);
            }
            if (!occupied.add(block.forward() + ":" + block.up())) {
                throw new IllegalArgumentException("carriage has two blocks at the same position: " + id);
            }
        }
        glue = glue == null ? List.of() : List.copyOf(glue);
        if (glue.isEmpty() || glue.size() > MAX_GLUE_SPANS) {
            throw new IllegalArgumentException("carriage must have 1.." + MAX_GLUE_SPANS
                    + " glue spans: " + id);
        }
        for (GlueSpan span : glue) {
            if (span == null || span.fromForward() < 0 || span.toForward() < span.fromForward()
                    || span.toForward() >= length) {
                throw new IllegalArgumentException("carriage glue span out of bounds: " + id);
            }
        }
        if (requiresConductor && kind != Kind.LOCOMOTIVE) {
            throw new IllegalArgumentException("only a locomotive may require a conductor: " + id);
        }
        if (kind == Kind.LOCOMOTIVE && !requiresConductor) {
            throw new IllegalArgumentException("a locomotive must require a conductor: " + id);
        }
    }

    public boolean hasConductorBlock() {
        return blocks.stream().anyMatch(block -> block.state().contains("blaze_burner"));
    }

    public int lastForwardOffset() {
        return length - 1;
    }

    public enum Kind {
        LOCOMOTIVE,
        FREIGHT,
        TANKER,
        PASSENGER;

        public static Kind parse(String value) {
            if (value == null) {
                throw new IllegalArgumentException("carriage kind is required");
            }
            try {
                return valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("unknown carriage kind: " + value);
            }
        }
    }

    /** One block at a track-relative position. */
    public record BlockPlacement(int forward, int up, String state) {
        public BlockPlacement {
            state = state == null ? "" : state.trim();
            if (state.isEmpty() || state.length() > 192) {
                throw new IllegalArgumentException("carriage block state is empty or too long");
            }
        }
    }

    /** Inclusive Super Glue span measured in forward offsets. */
    public record GlueSpan(int fromForward, int toForward) {
    }
}

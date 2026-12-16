// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.railway.RailwayCurveGeometry.Direction;
import com.newfrontiers.railway.RailwayRouteTraversal.Segment;
import java.util.ArrayList;
import java.util.List;

/**
 * Generated throat-and-balloon P-terminal route.
 *
 * <p>Implements the topology fixed in {@code docs/PHASE8_P_TERMINAL_TOPOLOGY.md}: a stem, a
 * three-way throat at {@code J1}, a chord to {@code J2}, a 180-degree balloon through which the
 * single station is passed exactly once, and the reverse stem as the return route.</p>
 *
 * <p>Segment order mirrors the train's forward movement:</p>
 * <pre>
 *   stem.in (north) -> J1 -> balloon.1..balloon.n (180 deg) -> J2 -> chord (south) -> J1 -> stem.out (south)
 * </pre>
 *
 * <p>The layout is validated by {@link RailwayRouteTraversal}: every joint must beat the Create
 * {@code 7/8} threshold, no directed segment may repeat, the station must sit on exactly one balloon
 * segment, and the exit heading must be the opposite of the entry heading.</p>
 */
public final class RailwayPTerminalGeometry {
    /** Station placed anywhere except the balloon is a topology violation. */
    public static final String STATION_MUST_BE_ON_BALLOON =
            "station must be placed on a balloon segment, not on the stem or chord";

    private RailwayPTerminalGeometry() {
    }

    /**
     * @param balloonSegments number of quarter-turn segments in the balloon; must be {@code 2 mod 4}
     *                        so the balloon nets a 180-degree turn
     */
    public record Layout(int balloonSegments, int stationSegmentIndex) {
        public Layout {
            if (balloonSegments < 2 || balloonSegments % 4 != 2) {
                throw new IllegalArgumentException("balloonSegments must be 2 mod 4 (2, 6, 10, ...)");
            }
            if (stationSegmentIndex < 0 || stationSegmentIndex >= balloonSegments) {
                throw new IllegalArgumentException("station segment must be inside the balloon");
            }
        }
    }

    /** Segment keys in traversal order. */
    public static List<String> segmentKeys(Layout layout) {
        List<String> keys = new ArrayList<>();
        keys.add("stem.in");
        for (int i = 0; i < layout.balloonSegments(); i++) {
            keys.add("balloon." + (i + 1));
        }
        keys.add("chord");
        keys.add("stem.out");
        return List.copyOf(keys);
    }

    /**
     * Builds the ordered traversal. The balloon alternates between forward and lateral headings, so
     * its arrival heading after the last segment is the opposite of its first departure heading —
     * a genuine 180-degree turn produced by track geometry, not by reversing the train.
     */
    public static List<Segment> route(Layout layout, String stationId) {
        List<Segment> segments = new ArrayList<>();
        segments.add(Segment.of("stem.in", Direction.NORTH, Direction.NORTH));

        // Balloon: a chain of quarter turns with a consistent handedness. Two quarter turns net a
        // 180-degree heading change, which is what makes the terminal a turnaround rather than a
        // closed loop.
        Direction current = Direction.NORTH;
        for (int i = 0; i < layout.balloonSegments(); i++) {
            Direction next = current.left();
            Segment segment = Segment.of("balloon." + (i + 1), current, next);
            segments.add(i == layout.stationSegmentIndex() ? segment.withStation(stationId) : segment);
            current = next;
        }

        segments.add(Segment.of("chord", Direction.SOUTH, Direction.SOUTH));
        segments.add(Segment.of("stem.out", Direction.SOUTH, Direction.SOUTH));
        return List.copyOf(segments);
    }

    /**
     * Validates the generated terminal, including the terminal-specific rule that the station may
     * not sit on the shared stem or the throat chord.
     */
    public static RailwayRouteTraversal.Result validate(Layout layout, String stationId) {
        List<Segment> route = route(layout, stationId);
        RailwayRouteTraversal.Result traversal = RailwayRouteTraversal.validate(route, true);
        List<String> problems = new ArrayList<>(traversal.problems());
        for (Segment segment : route) {
            if (!segment.passesStation()) {
                continue;
            }
            if (segment.key().equals("chord") || segment.key().startsWith("stem")) {
                problems.add(STATION_MUST_BE_ON_BALLOON);
            }
        }
        return new RailwayRouteTraversal.Result(problems.isEmpty(), List.copyOf(problems),
                traversal.stationVisits(), traversal.turnaround(), traversal.entryHeading(),
                traversal.exitHeading());
    }
}

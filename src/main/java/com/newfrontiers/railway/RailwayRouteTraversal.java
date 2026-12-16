// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.railway.RailwayCurveGeometry.Direction;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Forward-only traversal validator for a planned railway route or terminal.
 *
 * <p>It encodes the Create 6.0.10 rules established in
 * {@code docs/research/PHASE_8_CREATE_6_0_10_PATHFINDING_ANALYSIS.md}:</p>
 *
 * <ul>
 *   <li>{@code TrackEdge.canTravelTo} requires the dot product of the travel direction leaving one
 *       segment and the tangent entering the next to exceed {@code 7/8};</li>
 *   <li>{@code Navigation.search} never reuses a directed edge;</li>
 *   <li>a station may be passed only once, because a second pass is exactly the failure mode the
 *       P-shaped terminal must avoid.</li>
 * </ul>
 *
 * <p>A route is represented as the ordered list of segments the train will actually traverse. Each
 * segment carries the tangent at which the train enters it and the tangent at which it leaves it, so
 * a route that only appears connected still fails when a joint is too sharp.</p>
 */
public final class RailwayRouteTraversal {
    private RailwayRouteTraversal() {
    }

    /**
     * One directed piece of track as the train will traverse it.
     *
     * @param key        identity of the directed segment; a repeated key is a reused directed edge
     * @param departure  tangent at which the train enters the segment
     * @param arrival    tangent at which the train leaves the segment
     * @param stationId  station passed on this segment, or {@code null}
     */
    public record Segment(String key, Direction departure, Direction arrival, String stationId) {
        public Segment {
            if (key == null || key.isBlank()) {
                throw new IllegalArgumentException("segment key is required");
            }
            if (departure == null || arrival == null) {
                throw new IllegalArgumentException("segment tangents are required");
            }
        }

        public boolean passesStation() {
            return stationId != null && !stationId.isBlank();
        }

        public static Segment of(String key, Direction departure, Direction arrival) {
            return new Segment(key, departure, arrival, null);
        }

        public Segment withStation(String id) {
            return new Segment(key, departure, arrival, id);
        }
    }

    /**
     * @param feasible      all Create and Phase 8 acceptance rules hold
     * @param problems      every violated rule, in traversal order
     * @param stationVisits number of traversed segments that carry a station
     * @param turnaround    the exit heading is the opposite of the entry heading
     */
    public record Result(boolean feasible, List<String> problems, int stationVisits,
            boolean turnaround, Direction entryHeading, Direction exitHeading) {

        public boolean visitsStationOnce() {
            return stationVisits <= 1;
        }
    }

    /**
     * Validates a forward traversal.
     *
     * @param route            ordered segments the train will traverse
     * @param expectTurnaround true when the route must reverse the travel heading (a terminal)
     */
    public static Result validate(List<Segment> route, boolean expectTurnaround) {
        List<String> problems = new ArrayList<>();
        if (route == null || route.isEmpty()) {
            return new Result(false, List.of("route is empty"), 0, false, null, null);
        }

        Set<String> usedKeys = new HashSet<>();
        java.util.Map<String, Integer> stationPasses = new java.util.HashMap<>();
        int stationVisits = 0;
        for (int i = 0; i < route.size(); i++) {
            Segment segment = route.get(i);
            if (!usedKeys.add(segment.key())) {
                problems.add("directed segment reused: " + segment.key());
            }
            if (segment.passesStation()) {
                stationVisits++;
                int passes = stationPasses.merge(segment.stationId(), 1, Integer::sum);
                if (passes > 1) {
                    problems.add("station " + segment.stationId()
                            + " is passed " + passes + " times");
                }
            }
            if (i > 0) {
                Segment previous = route.get(i - 1);
                double dot = RailwayCurveGeometry.jointDot(previous.arrival(),
                        segment.departure());
                if (!(dot > RailwayCurveGeometry.MIN_JOINT_DOT)) {
                    problems.add("joint " + i + " blocked: "
                            + previous.key() + " -> " + segment.key()
                            + " dot=" + String.format(java.util.Locale.ROOT, "%.3f", dot));
                }
            }
        }

        Direction entry = route.get(0).departure();
        Direction exit = route.get(route.size() - 1).arrival();
        boolean turnaround = exit == entry.opposite();
        if (expectTurnaround && !turnaround) {
            problems.add("route must turn the train through 180 degrees (entry " + entry
                    + ", exit " + exit + ")");
        }
        if (!expectTurnaround && exit != entry) {
            problems.add("through route must keep its heading (entry " + entry + ", exit "
                    + exit + ")");
        }

        return new Result(problems.isEmpty(), List.copyOf(problems), stationVisits, turnaround,
                entry, exit);
    }
}

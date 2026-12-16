// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.railway.RailwayCurveGeometry.Direction;
import com.newfrontiers.railway.RailwayRouteTraversal.Result;
import com.newfrontiers.railway.RailwayRouteTraversal.Segment;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Proves the P-shaped terminal acceptance rules: a forward-only route whose station is passed
 * exactly once, and the rejection of the two tempting but invalid topologies.
 */
class RailwayRouteTraversalTest {

    /** Throat-and-balloon terminal: the station sits on the balloon. */
    private static List<Segment> throatAndBalloon(String stationSegmentKey) {
        List<Segment> route = new ArrayList<>();
        route.add(Segment.of("stem.in", Direction.NORTH, Direction.NORTH));
        route.add(Segment.of("balloon.1", Direction.NORTH, Direction.EAST));
        Segment second = Segment.of("balloon.2", Direction.EAST, Direction.SOUTH);
        route.add(stationSegmentKey.equals("balloon.2") ? second.withStation("terminal") : second);
        route.add(Segment.of("chord", Direction.SOUTH, Direction.SOUTH));
        route.add(Segment.of("stem.out", Direction.SOUTH, Direction.SOUTH));
        return route;
    }

    @Test
    void throatAndBalloonWithStationOnBalloonIsFeasible() {
        Result result = RailwayRouteTraversal.validate(throatAndBalloon("balloon.2"), true);
        assertTrue(result.feasible(), result.problems().toString());
        assertEquals(1, result.stationVisits());
        assertTrue(result.visitsStationOnce());
        assertTrue(result.turnaround());
        assertEquals(Direction.NORTH, result.entryHeading());
        assertEquals(Direction.SOUTH, result.exitHeading());
    }

    @Test
    void stationOnTheStemIsRejectedBecauseItIsPassedTwice() {
        List<Segment> route = new ArrayList<>();
        route.add(Segment.of("stem.in", Direction.NORTH, Direction.NORTH).withStation("terminal"));
        route.add(Segment.of("balloon.1", Direction.NORTH, Direction.EAST));
        route.add(Segment.of("balloon.2", Direction.EAST, Direction.SOUTH));
        route.add(Segment.of("chord", Direction.SOUTH, Direction.SOUTH));
        route.add(Segment.of("stem.out", Direction.SOUTH, Direction.SOUTH).withStation("terminal"));

        Result result = RailwayRouteTraversal.validate(route, true);
        assertFalse(result.feasible());
        assertEquals(2, result.stationVisits());
        assertTrue(result.problems().stream().anyMatch(p -> p.contains("passed 2 times")),
                result.problems().toString());
    }

    @Test
    void singleJunctionRingIsRejectedByTheJointRule() {
        List<Segment> route = new ArrayList<>();
        route.add(Segment.of("stem.in", Direction.NORTH, Direction.NORTH));
        route.add(Segment.of("ring.1", Direction.NORTH, Direction.EAST));
        route.add(Segment.of("ring.2", Direction.EAST, Direction.SOUTH));
        route.add(Segment.of("ring.3", Direction.SOUTH, Direction.WEST));
        route.add(Segment.of("ring.4", Direction.WEST, Direction.NORTH));
        route.add(Segment.of("stem.out", Direction.SOUTH, Direction.SOUTH));

        Result result = RailwayRouteTraversal.validate(route, true);
        assertFalse(result.feasible(), "a ring joined at one junction must be refused");
        assertTrue(result.problems().stream()
                        .anyMatch(p -> p.contains("joint 5 blocked") && p.contains("-1.000")),
                result.problems().toString());
    }

    @Test
    void ninetyDegreeKinkIsRejected() {
        Result result = RailwayRouteTraversal.validate(List.of(
                Segment.of("a", Direction.NORTH, Direction.NORTH),
                Segment.of("b", Direction.EAST, Direction.EAST)), false);
        assertFalse(result.feasible());
        assertTrue(result.problems().stream().anyMatch(p -> p.contains("joint 1 blocked")));
    }

    @Test
    void throughRouteMustKeepItsHeading() {
        Result result = RailwayRouteTraversal.validate(List.of(
                Segment.of("a", Direction.EAST, Direction.EAST),
                Segment.of("b", Direction.EAST, Direction.EAST)), false);
        assertTrue(result.feasible(), result.problems().toString());
        assertEquals(0, result.stationVisits());
        assertFalse(result.turnaround());
    }

    @Test
    void turnIsRequiredWhenTheTerminalIsDeclaredAsOne() {
        Result result = RailwayRouteTraversal.validate(List.of(
                Segment.of("a", Direction.EAST, Direction.EAST),
                Segment.of("b", Direction.EAST, Direction.EAST)), true);
        assertFalse(result.feasible());
        assertTrue(result.problems().stream().anyMatch(p -> p.contains("180 degrees")));
    }

    @Test
    void reusedDirectedSegmentIsRejected() {
        Result result = RailwayRouteTraversal.validate(List.of(
                Segment.of("a", Direction.NORTH, Direction.NORTH),
                Segment.of("a", Direction.NORTH, Direction.NORTH)), false);
        assertFalse(result.feasible());
        assertTrue(result.problems().stream().anyMatch(p -> p.contains("reused")));
    }

    @Test
    void emptyRouteIsRejected() {
        Result result = RailwayRouteTraversal.validate(List.of(), true);
        assertFalse(result.feasible());
        assertEquals("route is empty", result.problems().get(0));
    }
}

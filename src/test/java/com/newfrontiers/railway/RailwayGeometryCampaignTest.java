// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.railway.RailwayCurveGeometry.Direction;
import com.newfrontiers.railway.RailwayCurveGeometry.Point;
import com.newfrontiers.railway.RailwayRouteTraversal.Segment;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Campaign tests: generated P-terminal route, S-curves and junction reachability. */
class RailwayGeometryCampaignTest {

    // ---------------------------------------------------------------- P-terminal

    @Test
    void generatedTerminalIsFeasibleAndVisitsTheStationOnce() {
        RailwayPTerminalGeometry.Layout layout = new RailwayPTerminalGeometry.Layout(2, 0);
        RailwayRouteTraversal.Result result = RailwayPTerminalGeometry.validate(layout, "S");
        assertTrue(result.feasible(), result.problems().toString());
        assertEquals(1, result.stationVisits());
        assertTrue(result.turnaround());
        assertEquals(Direction.NORTH, result.entryHeading());
        assertEquals(Direction.SOUTH, result.exitHeading());
    }

    @Test
    void sixSegmentBalloonAlsoTurnsTheTrainThrough180Degrees() {
        RailwayPTerminalGeometry.Layout layout = new RailwayPTerminalGeometry.Layout(6, 5);
        RailwayRouteTraversal.Result result = RailwayPTerminalGeometry.validate(layout, "S");
        assertTrue(result.feasible(), result.problems().toString());
        assertEquals(1, result.stationVisits());
        assertTrue(result.turnaround());
    }

    @Test
    void stationMarkerLandsOnExactlyOneBalloonSegment() {
        List<Segment> route = RailwayPTerminalGeometry.route(
                new RailwayPTerminalGeometry.Layout(6, 3), "S");
        assertEquals(1, route.stream().filter(Segment::passesStation).count());
        Segment station = route.stream().filter(Segment::passesStation).findFirst().orElseThrow();
        assertTrue(station.key().startsWith("balloon."), station.key());
    }

    @Test
    void generatedTerminalReusesNoDirectedSegment() {
        List<Segment> route = RailwayPTerminalGeometry.route(
                new RailwayPTerminalGeometry.Layout(6, 0), "S");
        List<String> keys = route.stream().map(Segment::key).toList();
        assertEquals(keys.size(), keys.stream().distinct().count());
        assertEquals("stem.in", keys.get(0));
        assertEquals("chord", keys.get(keys.size() - 2));
        assertEquals("stem.out", keys.get(keys.size() - 1));
    }

    @Test
    void stationOnTheSharedStemIsRejectedAsASecondPass() {
        List<Segment> route = List.of(
                Segment.of("stem.in", Direction.NORTH, Direction.NORTH).withStation("S"),
                Segment.of("balloon.1", Direction.NORTH, Direction.WEST),
                Segment.of("balloon.2", Direction.WEST, Direction.SOUTH),
                Segment.of("chord", Direction.SOUTH, Direction.SOUTH),
                Segment.of("stem.out", Direction.SOUTH, Direction.SOUTH).withStation("S"));
        RailwayRouteTraversal.Result result = RailwayRouteTraversal.validate(route, true);
        assertFalse(result.feasible());
        assertEquals(2, result.stationVisits());
    }

    @Test
    void balloonSegmentCountMustNetAHalfTurn() {
        assertThrows(IllegalArgumentException.class,
                () -> new RailwayPTerminalGeometry.Layout(4, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new RailwayPTerminalGeometry.Layout(3, 0));
    }

    // ---------------------------------------------------------------- S-curves

    @Test
    void sCurveShiftsLaterallyAndKeepsItsHeading() {
        List<RailwaySCurveGeometry.Arc> arcs =
                RailwaySCurveGeometry.arcs(new Point(0, 0), Direction.NORTH, 8, true);
        assertEquals(2, arcs.size());
        assertEquals(new Point(8, 8), arcs.get(0).to());
        assertEquals(new Point(16, 16), arcs.get(1).to());
        assertEquals(Direction.NORTH, arcs.get(1).arrival());
        assertTrue(RailwaySCurveGeometry.validate(new Point(0, 0), Direction.NORTH, 8, true)
                .isEmpty());
    }

    @Test
    void leftFirstSCurveMirrorsTheRightFirstOne() {
        assertEquals(new Point(-16, 16),
                RailwaySCurveGeometry.end(new Point(0, 0), Direction.NORTH, 8, false));
        assertTrue(RailwaySCurveGeometry.validate(new Point(0, 0), Direction.NORTH, 8, false)
                .isEmpty());
    }

    @Test
    void sCurveJointsAreTangentContinuousAndRadiusIsRequired() {
        List<RailwaySCurveGeometry.Arc> arcs =
                RailwaySCurveGeometry.arcs(new Point(0, 0), Direction.EAST, 8, true);
        assertEquals(1.0, RailwayCurveGeometry.jointDot(arcs.get(0).arrival(),
                arcs.get(1).departure()), 1e-9);
        assertTrue(RailwaySCurveGeometry.validate(new Point(0, 0), Direction.EAST, 0, true)
                .contains("radius must be positive"));
        assertThrows(IllegalArgumentException.class,
                () -> RailwaySCurveGeometry.arcs(new Point(0, 0), Direction.EAST, 0, true));
    }

    // ---------------------------------------------------------------- junctions

    private static final List<RailwayJunction.Arm> MEASURED_TURNOUT = List.of(
            new RailwayJunction.Arm("stem", 270),
            new RailwayJunction.Arm("east", 90),
            new RailwayJunction.Arm("west", 90));

    @Test
    void turnoutAllowsStemToEitherBranchButNotBranchToBranch() {
        assertTrue(RailwayJunction.canTransition(MEASURED_TURNOUT, "stem", "east"));
        assertTrue(RailwayJunction.canTransition(MEASURED_TURNOUT, "stem", "west"));
        assertTrue(RailwayJunction.canTransition(MEASURED_TURNOUT, "east", "stem"));
        assertFalse(RailwayJunction.canTransition(MEASURED_TURNOUT, "east", "west"));
        assertFalse(RailwayJunction.canSwitch(MEASURED_TURNOUT, "east", "west"));
        assertEquals(List.of("east", "west"),
                RailwayJunction.reachableFrom(MEASURED_TURNOUT, "stem"));
    }

    @Test
    void shallowBranchIsSelectableButSteepBranchIsNot() {
        List<RailwayJunction.Arm> shallow = List.of(
                new RailwayJunction.Arm("main", 270),
                new RailwayJunction.Arm("branch", 70));
        assertEquals(0.9397, RailwayJunction.dot(shallow.get(0), shallow.get(1)), 0.001);
        assertTrue(RailwayJunction.canSwitch(shallow, "main", "branch"));

        List<RailwayJunction.Arm> steep = List.of(
                new RailwayJunction.Arm("main", 270),
                new RailwayJunction.Arm("branch", 50));
        assertFalse(RailwayJunction.canTransition(steep, "main", "branch"));
    }

    @Test
    void transitionListCoversEveryOrderedPair() {
        assertEquals(6, RailwayJunction.transitions(MEASURED_TURNOUT).size());
        assertEquals(1.0, RailwayJunction.dot(MEASURED_TURNOUT.get(0),
                MEASURED_TURNOUT.get(1)), 1e-9);
        assertEquals(-1.0, RailwayJunction.dot(MEASURED_TURNOUT.get(1),
                MEASURED_TURNOUT.get(2)), 1e-9);
    }
}

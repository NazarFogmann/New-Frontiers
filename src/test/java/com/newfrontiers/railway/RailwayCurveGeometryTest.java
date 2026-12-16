// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.railway.RailwayCurveGeometry.Direction;
import com.newfrontiers.railway.RailwayCurveGeometry.Point;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Locks in the Create 6.0.10 geometry rules validated on the dedicated-server return loop:
 * quarter-circle corners tangent to both straights, and Create's {@code 7/8} joint threshold.
 */
class RailwayCurveGeometryTest {
    private static final int RADIUS = 8;
    private static final int LENGTH = 48;
    private static final int WIDTH = 32;

    @Test
    void referenceLoopCornersAreTrueQuarterCircles() {
        // The validated 48x32 rounded rectangle with radius 8, corners turning left.
        List<String> problems = List.of();
        assertEquals(problems, RailwayCurveGeometry.validateCorner(
                new Point(LENGTH - RADIUS, 0), Direction.EAST,
                new Point(LENGTH, RADIUS), RADIUS, true));
        assertEquals(problems, RailwayCurveGeometry.validateCorner(
                new Point(LENGTH, WIDTH - RADIUS), Direction.NORTH,
                new Point(LENGTH - RADIUS, WIDTH), RADIUS, true));
        assertEquals(problems, RailwayCurveGeometry.validateCorner(
                new Point(RADIUS * 2, WIDTH), Direction.WEST,
                new Point(RADIUS, WIDTH - RADIUS), RADIUS, true));
        assertEquals(problems, RailwayCurveGeometry.validateCorner(
                new Point(RADIUS, RADIUS), Direction.SOUTH,
                new Point(RADIUS * 2, 0), RADIUS, true));
    }

    @Test
    void cornerEndMatchesHandComputedLayout() {
        assertEquals(new Point(48, 8),
                RailwayCurveGeometry.cornerEnd(new Point(40, 0), Direction.EAST, 8, true));
        assertEquals(new Point(40, 32),
                RailwayCurveGeometry.cornerEnd(new Point(48, 24), Direction.NORTH, 8, true));
        assertEquals(new Point(8, 24),
                RailwayCurveGeometry.cornerEnd(new Point(16, 32), Direction.WEST, 8, true));
        assertEquals(new Point(16, 0),
                RailwayCurveGeometry.cornerEnd(new Point(8, 8), Direction.SOUTH, 8, true));
    }

    @Test
    void rightTurnMirrorsLeftTurn() {
        assertEquals(Direction.SOUTH, RailwayCurveGeometry.cornerExit(Direction.EAST, false));
        assertEquals(new Point(56, -8),
                RailwayCurveGeometry.cornerEnd(new Point(48, 0), Direction.EAST, 8, false));
    }

    @Test
    void cornerExitIsPerpendicularToIncomingStraight() {
        for (Direction incoming : Direction.values()) {
            Direction left = RailwayCurveGeometry.cornerExit(incoming, true);
            Direction right = RailwayCurveGeometry.cornerExit(incoming, false);
            assertEquals(0.0, incoming.dx() * (double) left.dx()
                    + incoming.dz() * (double) left.dz(), 1e-9);
            assertEquals(left.opposite(), right);
        }
    }

    @Test
    void abruptCornerIsRejected() {
        // The original defect: the arc started at the outer corner and ended one radius backwards.
        List<String> problems = RailwayCurveGeometry.validateCorner(new Point(48, 0),
                Direction.EAST, new Point(40, 8), RADIUS, true);
        assertFalse(problems.isEmpty(), "a backwards corner must not validate");
        assertTrue(problems.stream().anyMatch(p -> p.startsWith("corner must end at")),
                problems.toString());
    }

    @Test
    void createJointThresholdRejectsRightAnglesAndReversals() {
        assertTrue(RailwayCurveGeometry.isTraversableJoint(Direction.EAST, Direction.EAST));
        assertFalse(RailwayCurveGeometry.isTraversableJoint(Direction.EAST, Direction.NORTH),
                "a bare 90 degree joint has dot 0 and must be refused");
        assertFalse(RailwayCurveGeometry.isTraversableJoint(Direction.EAST, Direction.WEST),
                "a doubled-back tangent must be refused");
        assertEquals(-1.0, RailwayCurveGeometry.jointDot(Direction.EAST, Direction.WEST));
        assertEquals(RailwayCurveGeometry.MIN_JOINT_DOT, 7.0 / 8.0);
    }

    @Test
    void quarterCircleChordScoresAboveThreshold() {
        // Create samples a quarter of each edge, so a true 90 degree Bezier scores about 0.98.
        double quarterCircleChord = Math.cos(Math.toRadians(11.25));
        assertTrue(quarterCircleChord > RailwayCurveGeometry.MIN_JOINT_DOT);
        assertFalse(Math.cos(Math.toRadians(45)) > RailwayCurveGeometry.MIN_JOINT_DOT);
    }

    @Test
    void straightToCurveOnlyAcceptsTheCurveStartTangent() {
        assertTrue(RailwayCurveGeometry.isSmoothStraightToCurve(Direction.EAST, Direction.EAST));
        assertFalse(RailwayCurveGeometry.isSmoothStraightToCurve(Direction.EAST, Direction.WEST));
    }

    @Test
    void radiusMustBePositive() {
        assertThrows(IllegalArgumentException.class,
                () -> RailwayCurveGeometry.cornerEnd(new Point(0, 0), Direction.EAST, 0, true));
        assertTrue(RailwayCurveGeometry.validateCorner(new Point(0, 0), Direction.EAST,
                new Point(0, 0), 0, true).contains("radius must be positive"));
    }
}

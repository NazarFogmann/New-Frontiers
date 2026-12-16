// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

/**
 * Validated Create 6.0.10 railway curve geometry rules.
 *
 * <p>These rules are derived from Create's own pathfinding code, not from guesswork:</p>
 *
 * <ul>
 *   <li>{@code TrackEdge.canTravelTo} accepts the transition between two consecutive edges only
 *       when the dot product of the finite-difference chord directions is above {@code 7/8}, i.e.
 *       the joint turns less than about 29 degrees. The chord is sampled over a quarter of each
 *       edge ({@code getDirection}), so a genuine quarter-circle Bezier scores about 0.98 at both
 *       of its straight joints. A corner whose tangent points back down the incoming straight
 *       scores about -0.98 and is refused outright, even though the graph is connected.</li>
 *   <li>{@code Navigation.search} never reuses a directed edge, so a layout may not rely on
 *       driving through the same track in the same direction twice.</li>
 *   <li>A station is only accepted as a destination when the train leaves the station's edge
 *       through {@code edgeLocation.getSecond()} ({@code GlobalStation.canApproachFrom} ->
 *       {@code isPrimary}), which is the end opposite the marker's target direction.</li>
 * </ul>
 *
 * <p>The corner helpers below describe the reference layout validated on a dedicated server: a
 * rounded rectangle whose straights stop exactly one radius short of the outer box, joined by true
 * quarter-circle corners that are tangent to both straights.</p>
 */
public final class RailwayCurveGeometry {
    /** Create's {@code TrackEdge.canTravelTo} acceptance threshold (dot product). */
    public static final double MIN_JOINT_DOT = 7.0 / 8.0;

    private RailwayCurveGeometry() {
    }

    /** A horizontal block coordinate on the track plane. */
    public record Point(int x, int z) {
        public Point offset(int dx, int dz) {
            return new Point(x + dx, z + dz);
        }
    }

    /** Horizontal unit direction of travel or of a curve tangent. */
    public enum Direction {
        EAST(1, 0),
        NORTH(0, 1),
        WEST(-1, 0),
        SOUTH(0, -1);

        private final int dx;
        private final int dz;

        Direction(int dx, int dz) {
            this.dx = dx;
            this.dz = dz;
        }

        public int dx() {
            return dx;
        }

        public int dz() {
            return dz;
        }

        /** 90 degrees counter-clockwise in the x/z plane. */
        public Direction left() {
            return of(-dz, dx);
        }

        /** 90 degrees clockwise in the x/z plane. */
        public Direction right() {
            return of(dz, -dx);
        }

        public Direction opposite() {
            return of(-dx, -dz);
        }

        private static Direction of(int dx, int dz) {
            for (Direction direction : values()) {
                if (direction.dx == dx && direction.dz == dz) {
                    return direction;
                }
            }
            throw new IllegalArgumentException("not an axis direction: " + dx + "," + dz);
        }
    }

    /**
     * End point of a quarter-circle corner that starts at {@code start} travelling
     * {@code incoming} and turns 90 degrees to the left or right with the given radius.
     *
     * <p>For a left turn from {@code +x} with radius {@code r} the corner ends one radius ahead and
     * one radius to the left, which keeps the arc tangent to both straights.</p>
     */
    public static Point cornerEnd(Point start, Direction incoming, int radius, boolean left) {
        if (radius <= 0) {
            throw new IllegalArgumentException("radius must be positive");
        }
        Direction perpendicular = left ? incoming.left() : incoming.right();
        return start.offset(perpendicular.dx() * radius + incoming.dx() * radius,
                perpendicular.dz() * radius + incoming.dz() * radius);
    }

    /** Tangent direction leaving a quarter-circle corner. */
    public static Direction cornerExit(Direction incoming, boolean left) {
        return left ? incoming.left() : incoming.right();
    }

    /**
     * Checks that a planned corner really is the quarter circle described by
     * {@link #cornerEnd}. Returns an empty list when valid, otherwise the violated rules.
     */
    public static java.util.List<String> validateCorner(Point start, Direction incoming,
            Point end, int radius, boolean left) {
        java.util.List<String> problems = new java.util.ArrayList<>();
        if (radius <= 0) {
            problems.add("radius must be positive");
            return problems;
        }
        Point expected = cornerEnd(start, incoming, radius, left);
        if (!expected.equals(end)) {
            problems.add("corner must end at " + expected + " but ends at " + end);
        }
        Direction exit = cornerExit(incoming, left);
        if (exit == incoming || exit == incoming.opposite()) {
            problems.add("corner exit tangent is not perpendicular to the straight");
        }
        return java.util.List.copyOf(problems);
    }

    /**
     * Dot product between the tangents meeting at a joint, following Create's
     * {@code TrackEdge.canTravelTo} rule ({@code > 7/8} is traversable).
     */
    public static double jointDot(Direction incoming, Direction outgoing) {
        return incoming.dx() * (double) outgoing.dx()
                + incoming.dz() * (double) outgoing.dz();
    }

    /** True when Create's pathfinder would accept this joint. */
    public static boolean isTraversableJoint(Direction incoming, Direction outgoing) {
        return jointDot(incoming, outgoing) > MIN_JOINT_DOT;
    }

    /**
     * True when a straight continuing into a curve keeps the train's heading. Create samples each
     * edge over a quarter of its length, so a true quarter circle scores about 0.98; a corner whose
     * tangent doubles back scores about -0.98 and is refused.
     */
    public static boolean isSmoothStraightToCurve(Direction straight, Direction curveStart) {
        return isTraversableJoint(straight, curveStart);
    }
}

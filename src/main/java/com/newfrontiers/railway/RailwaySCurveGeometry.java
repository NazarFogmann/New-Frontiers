// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.railway.RailwayCurveGeometry.Direction;
import com.newfrontiers.railway.RailwayCurveGeometry.Point;
import java.util.ArrayList;
import java.util.List;

/**
 * Reusable S-curve geometry: two quarter-circle arcs of opposite handedness that shift the track
 * laterally by {@code 2 * radius} while keeping the original heading.
 *
 * <p>Every point is derived with {@link RailwayCurveGeometry#cornerEnd}, so the entry, the middle and
 * the exit joints are tangent-continuous by construction. A valid S-curve therefore needs no special
 * casing in Create's {@code 7/8} joint rule.</p>
 */
public final class RailwaySCurveGeometry {
    private RailwaySCurveGeometry() {
    }

    /** One arc of the S, as the train traverses it. */
    public record Arc(Point from, Point to, Direction departure, Direction arrival) {
    }

    /**
     * @param start      entry tangent point
     * @param heading    heading the train keeps across the S-curve
     * @param radius     arc radius; must be positive
     * @param rightFirst true to shift to the right of the heading, false to shift left
     */
    public static List<Arc> arcs(Point start, Direction heading, int radius, boolean rightFirst) {
        if (start == null || heading == null) {
            throw new IllegalArgumentException("start point and heading are required");
        }
        if (radius <= 0) {
            throw new IllegalArgumentException("radius must be positive");
        }
        Point middle = RailwayCurveGeometry.cornerEnd(start, heading, radius, !rightFirst);
        Direction lateral = RailwayCurveGeometry.cornerExit(heading, !rightFirst);
        Point end = RailwayCurveGeometry.cornerEnd(middle, lateral, radius, rightFirst);
        Direction exit = RailwayCurveGeometry.cornerExit(lateral, rightFirst);
        if (exit != heading) {
            throw new IllegalStateException("S-curve must preserve the heading");
        }
        List<Arc> arcs = new ArrayList<>();
        arcs.add(new Arc(start, middle, heading, lateral));
        arcs.add(new Arc(middle, end, lateral, exit));
        return List.copyOf(arcs);
    }

    /** Exit tangent point of the S-curve. */
    public static Point end(Point start, Direction heading, int radius, boolean rightFirst) {
        return arcs(start, heading, radius, rightFirst).get(1).to();
    }

    /**
     * Validates the S-curve as a through route: both arcs present, the ends meet, and both joints
     * beat Create's {@code 7/8} threshold.
     */
    public static List<String> validate(Point start, Direction heading, int radius,
            boolean rightFirst) {
        List<String> problems = new ArrayList<>();
        if (radius <= 0) {
            problems.add("radius must be positive");
            return List.copyOf(problems);
        }
        List<Arc> arcs = arcs(start, heading, radius, rightFirst);
        Arc first = arcs.get(0);
        Arc second = arcs.get(1);
        if (!first.to().equals(second.from())) {
            problems.add("S-curve arcs do not meet");
        }
        if (!(RailwayCurveGeometry.jointDot(heading, first.departure())
                > RailwayCurveGeometry.MIN_JOINT_DOT)) {
            problems.add("entry joint is not tangent-continuous");
        }
        if (!(RailwayCurveGeometry.jointDot(first.arrival(), second.departure())
                > RailwayCurveGeometry.MIN_JOINT_DOT)) {
            problems.add("middle joint is not tangent-continuous");
        }
        if (second.arrival() != heading) {
            problems.add("S-curve does not preserve the heading");
        }
        return List.copyOf(problems);
    }
}

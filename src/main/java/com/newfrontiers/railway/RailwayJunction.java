// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import java.util.ArrayList;
import java.util.List;

/**
 * Junction reachability model.
 *
 * <p>Multiple Bezier connections stored on one track block are <em>not</em> mutually reachable. The
 * measured J1 turnout, for example, allows stem-to-branch transitions at {@code 0.980} but refuses
 * branch-to-branch transitions at {@code -0.922}. This class makes that distinction explicit so
 * routing decisions never assume that a connected branch can be selected.</p>
 *
 * <p>An arm is one physical connection leaving the junction, described by the heading at which a
 * train leaves the junction along it. A train arriving via one arm travels at
 * {@code departure + 180}, so the transition dot product into another arm is
 * {@code -cos(a - b)}. The transition is usable only when that value exceeds Create's
 * {@code 7/8} threshold.</p>
 */
public final class RailwayJunction {
    private RailwayJunction() {
    }

    /** One connection leaving a junction, in departure heading degrees (0 = east, 90 = north). */
    public record Arm(String name, double departureDegrees) {
        public Arm {
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("arm name is required");
            }
        }
    }

    /** Directed transition from the arm the train arrives on to the arm it leaves on. */
    public record Transition(String from, String to, double dot, boolean traversable) {
    }

    /** All ordered transitions between distinct arms. */
    public static List<Transition> transitions(List<Arm> arms) {
        List<Transition> result = new ArrayList<>();
        for (Arm from : arms) {
            for (Arm to : arms) {
                if (from == to || from.name().equals(to.name())) {
                    continue;
                }
                double dot = dot(from, to);
                result.add(new Transition(from.name(), to.name(), dot,
                        dot > RailwayCurveGeometry.MIN_JOINT_DOT));
            }
        }
        return List.copyOf(result);
    }

    /** Transition dot product: arriving via {@code from} and leaving via {@code to}. */
    public static double dot(Arm from, Arm to) {
        return -Math.cos(Math.toRadians(from.departureDegrees() - to.departureDegrees()));
    }

    /** True when a train arriving on {@code from} may leave on {@code to}. */
    public static boolean canTransition(List<Arm> arms, String from, String to) {
        Arm a = find(arms, from);
        Arm b = find(arms, to);
        return a != null && b != null && dot(a, b) > RailwayCurveGeometry.MIN_JOINT_DOT;
    }

    /** True when the two arms can be used in either order (a real switch between them). */
    public static boolean canSwitch(List<Arm> arms, String a, String b) {
        return canTransition(arms, a, b) && canTransition(arms, b, a);
    }

    /** Arms reachable in one transition from the given arm. */
    public static List<String> reachableFrom(List<Arm> arms, String from) {
        List<String> names = new ArrayList<>();
        for (Transition transition : transitions(arms)) {
            if (transition.from().equals(from) && transition.traversable()) {
                names.add(transition.to());
            }
        }
        return List.copyOf(names);
    }

    private static Arm find(List<Arm> arms, String name) {
        for (Arm arm : arms) {
            if (arm.name().equals(name)) {
                return arm;
            }
        }
        return null;
    }
}

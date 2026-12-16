// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.territory;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class RoadWalkabilityValidatorTest {
    private static RoadWalkabilityValidator.Cell land(int x, int y, int z, boolean network) {
        return new RoadWalkabilityValidator.Cell(x, y, z, "minecraft:dirt_path",
                false, false, false, null, true, network);
    }

    private static RoadWalkabilityValidator.Cell bridge(int x, int y, int z, boolean support) {
        return new RoadWalkabilityValidator.Cell(x, y, z, "minecraft:dirt_path",
                true, false, false, y - 1, support, false);
    }

    private static List<RoadWalkabilityValidator.Cell> validCrossing() {
        List<RoadWalkabilityValidator.Cell> path = new ArrayList<>();
        path.add(land(0, 64, 0, true));
        path.add(land(1, 64, 0, false));
        path.add(bridge(2, 64, 0, true));
        path.add(bridge(3, 64, 0, true));
        path.add(land(4, 64, 0, false));
        path.add(land(5, 64, 0, true));
        return path;
    }

    @Test
    void acceptsDrySupportedBidirectionalCrossingConnectedAtBothEnds() {
        RoadWalkabilityValidator.Result result = RoadWalkabilityValidator.validate(validCrossing(), Set.of());
        assertTrue(result.valid(), result.errors().toString());
    }

    @Test
    void rejectsSubmergedBridgeEndpoint() {
        List<RoadWalkabilityValidator.Cell> path = new ArrayList<>(validCrossing());
        path.set(2, new RoadWalkabilityValidator.Cell(2, 64, 0, "minecraft:dirt_path",
                true, false, false, 65, true, false));
        RoadWalkabilityValidator.Result result = RoadWalkabilityValidator.validate(path, Set.of());
        assertFalse(result.valid());
        assertTrue(result.errors().stream().anyMatch(e -> e.contains("submerged")));
    }

    @Test
    void rejectsWaterloggedDeckAndApproachBlocks() {
        List<RoadWalkabilityValidator.Cell> path = new ArrayList<>(validCrossing());
        path.set(3, new RoadWalkabilityValidator.Cell(3, 64, 0, "minecraft:oak_stairs[waterlogged=true]",
                true, false, true, 63, true, false));
        assertFalse(RoadWalkabilityValidator.validate(path, Set.of()).valid());

        List<RoadWalkabilityValidator.Cell> approach = new ArrayList<>(validCrossing());
        approach.set(1, new RoadWalkabilityValidator.Cell(1, 64, 0, "minecraft:dirt_path",
                false, false, true, null, true, false));
        RoadWalkabilityValidator.Result result = RoadWalkabilityValidator.validate(approach, Set.of());
        assertFalse(result.valid());
        assertTrue(result.errors().stream().anyMatch(e -> e.contains("waterlogged")));
    }

    @Test
    void rejectsBridgeConnectedOnOnlyOneSide() {
        List<RoadWalkabilityValidator.Cell> path = new ArrayList<>(validCrossing());
        // Remote start is no longer near the settlement network.
        path.set(0, land(0, 64, 0, false));
        RoadWalkabilityValidator.Result result = RoadWalkabilityValidator.validate(path, Set.of());
        assertFalse(result.valid());
        assertTrue(result.errors().stream().anyMatch(e -> e.contains("start")));
    }

    @Test
    void rejectsGeometricallyConnectedButPhysicallyImpassableCrossing() {
        List<RoadWalkabilityValidator.Cell> path = new ArrayList<>(validCrossing());
        path.set(3, land(3, 66, 0, false));
        RoadWalkabilityValidator.Result jump = RoadWalkabilityValidator.validate(path, Set.of());
        assertFalse(jump.valid());
        assertTrue(jump.errors().stream().anyMatch(e -> e.contains("vertical discontinuity")));

        List<RoadWalkabilityValidator.Cell> fullStep = new ArrayList<>(validCrossing());
        fullStep.set(3, land(3, 65, 0, false));
        RoadWalkabilityValidator.Result step = RoadWalkabilityValidator.validate(fullStep, Set.of());
        assertFalse(step.valid());
        assertTrue(step.errors().stream().anyMatch(e -> e.contains("impassable full-block step")));

        List<RoadWalkabilityValidator.Cell> stairs = new ArrayList<>(validCrossing());
        stairs.set(3, new RoadWalkabilityValidator.Cell(3, 65, 0, "minecraft:oak_stairs",
                true, true, false, 63, true, false));
        assertTrue(RoadWalkabilityValidator.validate(stairs, Set.of()).valid());
    }

    @Test
    void rejectsMissingSupportBelowBridgeDeckSection() {
        List<RoadWalkabilityValidator.Cell> path = new ArrayList<>(validCrossing());
        path.set(2, bridge(2, 64, 0, false));
        RoadWalkabilityValidator.Result result = RoadWalkabilityValidator.validate(path, Set.of());
        assertFalse(result.valid());
        assertTrue(result.errors().stream().anyMatch(e -> e.contains("missing solid support")));
    }

    @Test
    void rejectsDiscontinuityBetweenDeckAndApproach() {
        List<RoadWalkabilityValidator.Cell> path = new ArrayList<>(validCrossing());
        path.remove(3);
        RoadWalkabilityValidator.Result result = RoadWalkabilityValidator.validate(path, Set.of());
        assertFalse(result.valid());
        assertTrue(result.errors().stream().anyMatch(e -> e.contains("discontinuous surface gap")));
    }
}

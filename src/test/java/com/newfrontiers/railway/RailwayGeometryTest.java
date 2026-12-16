// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class RailwayGeometryTest {
    private static List<BlockPos> lPath(int xLength, int zLength) {
        List<BlockPos> path = new ArrayList<>();
        for (int x = 0; x <= xLength; x++) {
            path.add(new BlockPos(x, 64, 0));
        }
        for (int z = 1; z <= zLength; z++) {
            path.add(new BlockPos(xLength, 64, z));
        }
        return path;
    }

    @Test
    void straightCurveStraightDecompositionHasRealTangentsAndBackLooks() {
        RailwayRouteGeometry geometry = RailwayGeometryPlanner.plan(UUID.randomUUID(),
                lPath(20, 20), 8);
        assertEquals(3, geometry.segments().size());
        RailwayGeometrySegment before = geometry.segments().get(0);
        RailwayGeometrySegment curve = geometry.segments().get(1);
        RailwayGeometrySegment after = geometry.segments().get(2);
        assertFalse(before.isCurve());
        assertTrue(curve.isCurve());
        assertFalse(after.isCurve());
        assertEquals(0, before.startIndex());
        assertEquals(12, before.endIndex());
        assertEquals(12, curve.startIndex());
        assertEquals(28, curve.endIndex());
        assertEquals(28, after.startIndex());
        assertEquals(40, after.endIndex());
        assertEquals(new Vec3(-1, 0, 0), curve.startLook());
        assertEquals(new Vec3(0, 0, -1), curve.endLook());
        assertEquals(1, geometry.curveCount());
    }

    @Test
    void geometryRoundTripsThroughNbt() throws Exception {
        RailwayRouteGeometry geometry = RailwayGeometryPlanner.plan(UUID.randomUUID(),
                lPath(20, 20), 8);
        RailwayRouteGeometry restored = RailwayRouteGeometry.fromTag(geometry.toTag());
        assertEquals(geometry, restored);
        assertNotNull(restored.segmentAt(20));
        assertTrue(restored.segmentAt(20).isCurve());
    }

    @Test
    void shortLegsAndDiagonalsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> RailwayGeometryPlanner.plan(
                UUID.randomUUID(), lPath(2, 2), 8));
        List<BlockPos> diagonal = List.of(new BlockPos(0, 64, 0), new BlockPos(1, 64, 1));
        assertThrows(IllegalArgumentException.class, () -> RailwayGeometryPlanner.plan(
                UUID.randomUUID(), diagonal, 8));
        assertFalse(RailwayGeometryPlanner.isCurveCompatible(diagonal, 8));
    }

    @Test
    void uShapedRouteProducesTwoIndependentCurves() {
        List<BlockPos> path = new ArrayList<>();
        for (int x = 0; x <= 30; x++) {
            path.add(new BlockPos(x, 64, 0));
        }
        for (int z = 1; z <= 30; z++) {
            path.add(new BlockPos(30, 64, z));
        }
        for (int x = 29; x >= 0; x--) {
            path.add(new BlockPos(x, 64, 30));
        }
        RailwayRouteGeometry geometry = RailwayGeometryPlanner.plan(UUID.randomUUID(), path, 8);
        assertEquals(2, geometry.curveCount());
        assertEquals(5, geometry.segments().size());
    }

    @Test
    void terrainClassifiesBridgeTunnelAndApproachSegments() {
        FakeRailwayWorld world = new FakeRailwayWorld((x, z) -> x >= 10 && x <= 20 ? 50
                : x >= 30 && x <= 40 ? 80 : 64);
        List<BlockPos> path = new ArrayList<>();
        for (int x = 0; x <= 50; x++) {
            path.add(new BlockPos(x, 64, 0));
        }
        RailwayRouteGeometry geometry = RailwayGeometryPlanner.plan(UUID.randomUUID(), path, 8,
                world, Level.OVERWORLD, RailwaySegmentKind.TRACK);
        assertTrue(geometry.segments().stream()
                .anyMatch(segment -> segment.kind() == RailwayGeometryKind.BRIDGE));
        assertTrue(geometry.segments().stream()
                .anyMatch(segment -> segment.kind() == RailwayGeometryKind.TUNNEL));
        assertTrue(geometry.segments().stream()
                .anyMatch(segment -> segment.kind() == RailwayGeometryKind.STATION_APPROACH));
        assertFalse(geometry.isEmpty());
    }

    @Test
    void constructionProjectRoundTripsGeometryAndMigratesLegacyRecords() throws Exception {
        UUID segmentId = UUID.randomUUID();
        RailwayRouteGeometry geometry = RailwayGeometryPlanner.plan(segmentId, lPath(20, 20), 8);
        RailwayConstructionProject project = new RailwayConstructionProject(UUID.randomUUID(),
                segmentId, UUID.randomUUID(), UUID.randomUUID(),
                RailwayConstructionStatus.IN_PROGRESS, null, 0, 0, 40, null,
                java.util.Map.of(), geometry, -1, "", 1L, 1L, 0L, "test");
        RailwayConstructionProject restored = RailwayConstructionProject.fromTag(project.toTag());
        assertEquals(geometry, restored.geometry());
        assertEquals(1, restored.geometry().curveCount());

        var legacyTag = project.toTag();
        legacyTag.remove("geometry");
        RailwayConstructionProject legacy = RailwayConstructionProject.fromTag(legacyTag);
        assertTrue(legacy.geometry().isEmpty());
    }
}

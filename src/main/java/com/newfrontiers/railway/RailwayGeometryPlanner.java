// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * Deterministic route geometry decomposition.
 *
 * <p>The planner keeps straight approaches on the original per-block path and replaces every 90°
 * corner with an ordered straight/curve/straight sequence. Curve tangent length is bounded by the
 * available straight runs and by the configured maximum. A curve is represented by its two endpoint
 * track blocks and the direction looking back along each straight; Create places the Bezier between
 * them. A curve that would overlap another curve or consume an entire endpoint run is rejected.</p>
 */
public final class RailwayGeometryPlanner {
    public static final int PLANNER_VERSION = 1;
    public static final int DEFAULT_TANGENT = 8;
    public static final int MIN_TANGENT = 2;
    public static final int APPROACH_LENGTH = 8;

    private RailwayGeometryPlanner() {
    }

    public static RailwayRouteGeometry plan(UUID segmentId, List<BlockPos> path, int maxTangent) {
        return plan(segmentId, path, maxTangent, null, null, RailwaySegmentKind.TRACK);
    }

    public static RailwayRouteGeometry plan(UUID segmentId, List<BlockPos> path, int maxTangent,
            RailwayWorld world, ResourceKey<Level> dimension, RailwaySegmentKind requestedKind) {
        if (segmentId == null) {
            throw new IllegalArgumentException("geometry segment id is required");
        }
        if (path == null || path.size() < 2) {
            throw new IllegalArgumentException("route geometry needs at least two path positions");
        }
        validatePath(path);
        int tangent = Math.max(MIN_TANGENT, maxTangent);
        List<Corner> corners = corners(path);
        List<RailwayGeometrySegment> segments = new ArrayList<>();
        int previousEnd = -1;
        for (int cornerIndex = 0; cornerIndex < corners.size(); cornerIndex++) {
            Corner corner = corners.get(cornerIndex);
            int nextBoundary = cornerIndex + 1 < corners.size()
                    ? corners.get(cornerIndex + 1).index() : path.size() - 1;
            int before = corner.index() - previousEnd;
            int after = nextBoundary - corner.index();
            int available = Math.min(tangent, Math.min(before / 2, after / 2));
            if (available < MIN_TANGENT) {
                throw new IllegalArgumentException(
                        "curve tangent is too short at path index " + corner.index());
            }
            int startIndex = corner.index() - available;
            int endIndex = corner.index() + available;
            if (startIndex <= previousEnd) {
                throw new IllegalArgumentException(
                        "curve needs a straight approach at path index " + corner.index());
            }
            if (endIndex >= path.size() - 1) {
                throw new IllegalArgumentException(
                        "curve needs a straight departure at path index " + corner.index());
            }
            addStraight(segments, path, previousEnd < 0 ? 0 : previousEnd, startIndex, world,
                    dimension, requestedKind, path.size());
            BlockPos start = path.get(startIndex);
            BlockPos end = path.get(endIndex);
            Vec3 startLook = vectorBetween(path.get(startIndex + 1), start);
            Vec3 endLook = vectorBetween(path.get(endIndex + 1), end);
            segments.add(new RailwayGeometrySegment(RailwayGeometryKind.CURVE, startIndex, endIndex,
                    start, end, startLook, endLook,
                    "real Create Bezier curve tangent=" + available));
            previousEnd = endIndex;
        }
        addStraight(segments, path, previousEnd < 0 ? 0 : previousEnd, path.size() - 1, world,
                dimension, requestedKind, path.size());
        if (segments.isEmpty()) {
            throw new IllegalArgumentException("route geometry produced no segments");
        }
        return new RailwayRouteGeometry(segmentId, PLANNER_VERSION, segments);
    }

    public static boolean isCurveCompatible(List<BlockPos> path, int maxTangent) {
        try {
            plan(UUID.randomUUID(), path, maxTangent);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static void validatePath(List<BlockPos> path) {
        for (int index = 1; index < path.size(); index++) {
            BlockPos previous = path.get(index - 1);
            BlockPos current = path.get(index);
            int dx = Math.abs(current.getX() - previous.getX());
            int dz = Math.abs(current.getZ() - previous.getZ());
            if (dx + dz != 1 || current.getY() != previous.getY()) {
                throw new IllegalArgumentException(
                        "route path is not contiguous and axis-aligned at index " + index);
            }
        }
    }

    private static List<Corner> corners(List<BlockPos> path) {
        List<Corner> corners = new ArrayList<>();
        for (int index = 1; index < path.size() - 1; index++) {
            BlockPos previous = path.get(index - 1);
            BlockPos current = path.get(index);
            BlockPos next = path.get(index + 1);
            int inX = Integer.signum(current.getX() - previous.getX());
            int inZ = Integer.signum(current.getZ() - previous.getZ());
            int outX = Integer.signum(next.getX() - current.getX());
            int outZ = Integer.signum(next.getZ() - current.getZ());
            if (inX == outX && inZ == outZ) {
                continue;
            }
            if (inX == -outX && inZ == -outZ) {
                throw new IllegalArgumentException("route reverses direction at index " + index);
            }
            corners.add(new Corner(index));
        }
        return corners;
    }

    private static void addStraight(List<RailwayGeometrySegment> segments, List<BlockPos> path,
            int startIndex, int endIndex, RailwayWorld world, ResourceKey<Level> dimension,
            RailwaySegmentKind requestedKind, int total) {
        if (endIndex < startIndex) {
            return;
        }
        if (endIndex == startIndex) {
            return;
        }
        int cursor = startIndex;
        while (cursor < endIndex) {
            RailwayGeometryKind kind = classify(path, cursor, world, dimension, requestedKind, total);
            int runEnd = cursor;
            while (runEnd < endIndex
                    && classify(path, runEnd + 1, world, dimension, requestedKind, total) == kind) {
                runEnd++;
            }
            segments.add(new RailwayGeometrySegment(kind, cursor, runEnd,
                    path.get(cursor), path.get(runEnd), Vec3.ZERO, Vec3.ZERO,
                    "straight " + kind.name().toLowerCase(java.util.Locale.ROOT)));
            cursor = runEnd + 1;
        }
    }

    private static RailwayGeometryKind classify(List<BlockPos> path, int index, RailwayWorld world,
            ResourceKey<Level> dimension, RailwaySegmentKind requestedKind, int total) {
        if (dimension == null || world == null) {
            return RailwayGeometryKind.STRAIGHT;
        }
        BlockPos point = path.get(index);
        TerrainSample sample = world.sample(dimension, point.getX(), point.getZ());
        if (!sample.loaded()) {
            throw new IllegalArgumentException("unloaded terrain at path index " + index);
        }
        if (sample.surfaceY() < point.getY() - 1) {
            return RailwayGeometryKind.BRIDGE;
        }
        if (sample.surfaceY() > point.getY() + 1) {
            return RailwayGeometryKind.TUNNEL;
        }
        if (index < APPROACH_LENGTH || index >= total - APPROACH_LENGTH) {
            return RailwayGeometryKind.STATION_APPROACH;
        }
        return RailwayGeometryKind.STRAIGHT;
    }

    private static Vec3 vectorBetween(BlockPos from, BlockPos to) {
        return new Vec3(to.getX() - from.getX(), 0, to.getZ() - from.getZ()).normalize();
    }

    private record Corner(int index) {
    }
}

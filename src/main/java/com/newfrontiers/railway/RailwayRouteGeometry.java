// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/** Persistent ordered geometry plan for one railway segment. */
public record RailwayRouteGeometry(
        UUID segmentId,
        int plannerVersion,
        List<RailwayGeometrySegment> segments) {

    public static final int CURRENT_VERSION = 1;
    public static final int MAX_SEGMENTS = 256;

    public RailwayRouteGeometry {
        Objects.requireNonNull(segmentId, "segmentId");
        if (plannerVersion <= 0) {
            throw new IllegalArgumentException("geometry planner version must be positive");
        }
        segments = segments == null ? List.of() : List.copyOf(segments);
        if (segments.size() > MAX_SEGMENTS) {
            throw new IllegalArgumentException("geometry has too many segments");
        }
        RailwayGeometrySegment previous = null;
        for (RailwayGeometrySegment segment : segments) {
            if (segment == null) {
                throw new IllegalArgumentException("geometry contains a null segment");
            }
            if (previous != null) {
                int delta = segment.startIndex() - previous.endIndex();
                if (delta == 0) {
                    if (!segment.start().equals(previous.end())) {
                        throw new IllegalArgumentException(
                                "geometry curve endpoints are not shared");
                    }
                } else if (delta == 1) {
                    if (segment.start().distManhattan(previous.end()) != 1) {
                        throw new IllegalArgumentException(
                                "adjacent geometry segments are not contiguous");
                    }
                } else {
                    throw new IllegalArgumentException("geometry segments are not contiguous");
                }
            }
            previous = segment;
        }
    }

    public static RailwayRouteGeometry empty(UUID segmentId) {
        return new RailwayRouteGeometry(segmentId, CURRENT_VERSION, List.of());
    }

    public boolean isEmpty() {
        return segments.isEmpty();
    }

    public long curveCount() {
        return segments.stream().filter(RailwayGeometrySegment::isCurve).count();
    }

    public RailwayGeometrySegment segmentAt(int pathIndex) {
        for (RailwayGeometrySegment segment : segments) {
            if (pathIndex >= segment.startIndex() && pathIndex <= segment.endIndex()) {
                return segment;
            }
        }
        return null;
    }

    public RailwayGeometrySegment nextCurveFrom(int pathIndex) {
        for (RailwayGeometrySegment segment : segments) {
            if (segment.isCurve() && segment.endIndex() >= pathIndex) {
                return segment;
            }
        }
        return null;
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("segment", segmentId);
        tag.putInt("plannerVersion", plannerVersion);
        ListTag list = new ListTag();
        for (RailwayGeometrySegment segment : segments) {
            list.add(segment.toTag());
        }
        tag.put("segments", list);
        return tag;
    }

    public static RailwayRouteGeometry fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) {
            throw new SettlementDataException("route geometry tag is missing");
        }
        try {
            List<RailwayGeometrySegment> segments = new java.util.ArrayList<>();
            if (tag.contains("segments", Tag.TAG_LIST)) {
                ListTag list = tag.getList("segments", Tag.TAG_COMPOUND);
                for (int index = 0; index < list.size(); index++) {
                    segments.add(RailwayGeometrySegment.fromTag(list.getCompound(index)));
                }
            }
            return new RailwayRouteGeometry(tag.getUUID("segment"),
                    tag.getInt("plannerVersion"), segments);
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed route geometry: " + e.getMessage(), e);
        }
    }
}

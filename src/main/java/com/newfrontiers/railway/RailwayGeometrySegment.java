// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.phys.Vec3;

/**
 * One ordered geometry segment of a route.
 *
 * <p>{@code startIndex}/{@code endIndex} are inclusive positions in the segment path. A straight
 * segment builds every path position. A curve segment builds only its two endpoint track blocks and
 * then asks Create to place the real Bezier connection between them; the path positions between the
 * endpoints are intentionally not built.</p>
 */
public record RailwayGeometrySegment(
        RailwayGeometryKind kind,
        int startIndex,
        int endIndex,
        BlockPos start,
        BlockPos end,
        Vec3 startLook,
        Vec3 endLook,
        String message) {

    public RailwayGeometrySegment {
        Objects.requireNonNull(kind, "kind");
        if (startIndex < 0 || endIndex < startIndex) {
            throw new IllegalArgumentException("invalid geometry segment indices");
        }
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(end, "end");
        startLook = startLook == null ? Vec3.ZERO : startLook;
        endLook = endLook == null ? Vec3.ZERO : endLook;
        message = message == null ? "" : message;
        if (message.length() > 256) {
            throw new IllegalArgumentException("geometry segment message is too long");
        }
        if (kind.isCurve()) {
            if (startIndex == endIndex || start.equals(end)) {
                throw new IllegalArgumentException("a curve needs two distinct endpoints");
            }
            if (startLook.lengthSqr() < 0.99 || endLook.lengthSqr() < 0.99) {
                throw new IllegalArgumentException("a curve needs endpoint look directions");
            }
            if (start.getY() != end.getY()) {
                throw new IllegalArgumentException("curves must stay on one rail height");
            }
        } else if (!start.equals(end) && startIndex == endIndex) {
            throw new IllegalArgumentException("a straight segment needs an index range");
        }
    }

    public boolean isCurve() {
        return kind.isCurve();
    }

    public int length() {
        return endIndex - startIndex;
    }

    /** Axis of the track at the curve start/entry. */
    public boolean entryAxisX() {
        return Math.abs(startLook.x()) >= Math.abs(startLook.z());
    }

    /** Axis of the track at the curve end/exit. */
    public boolean exitAxisX() {
        return Math.abs(endLook.x()) >= Math.abs(endLook.z());
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putString("kind", kind.name());
        tag.putInt("startIndex", startIndex);
        tag.putInt("endIndex", endIndex);
        tag.putLong("start", start.asLong());
        tag.putLong("end", end.asLong());
        tag.putDouble("startLookX", startLook.x());
        tag.putDouble("startLookY", startLook.y());
        tag.putDouble("startLookZ", startLook.z());
        tag.putDouble("endLookX", endLook.x());
        tag.putDouble("endLookY", endLook.y());
        tag.putDouble("endLookZ", endLook.z());
        tag.putString("message", message);
        return tag;
    }

    public static RailwayGeometrySegment fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) {
            throw new SettlementDataException("geometry segment tag is missing");
        }
        try {
            return new RailwayGeometrySegment(
                    RailwayGeometryKind.parse(tag.getString("kind")),
                    tag.getInt("startIndex"),
                    tag.getInt("endIndex"),
                    BlockPos.of(tag.getLong("start")),
                    BlockPos.of(tag.getLong("end")),
                    new Vec3(tag.getDouble("startLookX"), tag.getDouble("startLookY"),
                            tag.getDouble("startLookZ")),
                    new Vec3(tag.getDouble("endLookX"), tag.getDouble("endLookY"),
                            tag.getDouble("endLookZ")),
                    tag.getString("message"));
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed geometry segment: " + e.getMessage(), e);
        }
    }
}

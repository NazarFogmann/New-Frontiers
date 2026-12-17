// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.footpath;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/** Persistent inter-settlement pedestrian (minecraft:dirt_path) route record. */
public record FootpathRoute(
        UUID id,
        UUID settlementA,
        UUID settlementB,
        String dimension,
        Point start,
        Point end,
        List<PathPoint> points,
        Status status,
        UUID projectId,
        String message,
        long createdTick,
        long updatedTick) {

    public static final int MAX_POINTS = 4096;

    public enum Status {
        PLANNED, IN_PROGRESS, COMPLETED, BLOCKED
    }

    public record Point(int x, int y, int z) {
        public CompoundTag toTag() {
            CompoundTag tag = new CompoundTag();
            tag.putInt("x", x);
            tag.putInt("y", y);
            tag.putInt("z", z);
            return tag;
        }

        public static Point fromTag(CompoundTag tag) throws SettlementDataException {
            if (tag == null || !tag.contains("x", Tag.TAG_INT) || !tag.contains("y", Tag.TAG_INT)
                    || !tag.contains("z", Tag.TAG_INT)) {
                throw new SettlementDataException("footpath point is malformed");
            }
            return new Point(tag.getInt("x"), tag.getInt("y"), tag.getInt("z"));
        }
    }

    public record PathPoint(int x, int y, int z, boolean bridge, int waterDepth, boolean suspension) {
        /** Backward-compatible constructor for legacy/ordinary bridge points. */
        public PathPoint(int x, int y, int z, boolean bridge, int waterDepth) {
            this(x, y, z, bridge, waterDepth, false);
        }

        public CompoundTag toTag() {
            CompoundTag tag = new CompoundTag();
            tag.putInt("x", x);
            tag.putInt("y", y);
            tag.putInt("z", z);
            tag.putBoolean("bridge", bridge);
            tag.putInt("waterDepth", Math.max(0, waterDepth));
            if (suspension) tag.putBoolean("suspension", true);
            return tag;
        }

        public static PathPoint fromTag(CompoundTag tag) throws SettlementDataException {
            if (tag == null || !tag.contains("x", Tag.TAG_INT) || !tag.contains("y", Tag.TAG_INT)
                    || !tag.contains("z", Tag.TAG_INT)) {
                throw new SettlementDataException("footpath path point is malformed");
            }
            return new PathPoint(tag.getInt("x"), tag.getInt("y"), tag.getInt("z"),
                    tag.getBoolean("bridge"), Math.max(0, tag.getInt("waterDepth")),
                    tag.getBoolean("suspension"));
        }
    }

    public FootpathRoute {
        if (id == null || settlementA == null || settlementB == null) {
            throw new IllegalArgumentException("footpath identity is required");
        }
        if (settlementA.equals(settlementB)) {
            throw new IllegalArgumentException("footpath must connect two distinct settlements");
        }
        dimension = dimension == null || dimension.isBlank() ? "minecraft:overworld" : dimension;
        if (start == null || end == null) {
            throw new IllegalArgumentException("footpath endpoints are required");
        }
        points = points == null ? List.of() : List.copyOf(points);
        if (points.size() > MAX_POINTS) {
            throw new IllegalArgumentException("footpath exceeds bounded " + MAX_POINTS + " points");
        }
        status = status == null ? Status.PLANNED : status;
        message = message == null ? "" : message;
        if (createdTick < 0 || updatedTick < 0) {
            throw new IllegalArgumentException("footpath ticks must not be negative");
        }
    }

    /** Stable route identity for an unordered settlement pair in one dimension. */
    public static UUID stableId(UUID a, UUID b, String dimension) {
        String first = a.toString().compareTo(b.toString()) <= 0 ? a.toString() : b.toString();
        String second = first.equals(a.toString()) ? b.toString() : a.toString();
        String dim = dimension == null || dimension.isBlank() ? "minecraft:overworld" : dimension;
        return UUID.nameUUIDFromBytes(("newfrontiers:footpath:" + first + ":" + second + ":" + dim)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    public FootpathRoute withStatus(Status next, String nextMessage, long tick) {
        return new FootpathRoute(id, settlementA, settlementB, dimension, start, end, points,
                next, projectId, nextMessage, createdTick, tick);
    }

    public FootpathRoute withProject(UUID nextProject, Status nextStatus, String nextMessage, long tick) {
        return new FootpathRoute(id, settlementA, settlementB, dimension, start, end, points,
                nextStatus, nextProject, nextMessage, createdTick, tick);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("settlementA", settlementA);
        tag.putUUID("settlementB", settlementB);
        tag.putString("dimension", dimension);
        tag.put("start", start.toTag());
        tag.put("end", end.toTag());
        ListTag list = new ListTag();
        for (PathPoint point : points) list.add(point.toTag());
        tag.put("points", list);
        tag.putString("status", status.name());
        if (projectId != null) tag.putUUID("projectId", projectId);
        tag.putString("message", message);
        tag.putLong("createdTick", createdTick);
        tag.putLong("updatedTick", updatedTick);
        return tag;
    }

    public static FootpathRoute fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) throw new SettlementDataException("footpath record is missing");
        try {
            if (!tag.contains("id", Tag.TAG_INT_ARRAY) || !tag.contains("settlementA", Tag.TAG_INT_ARRAY)
                    || !tag.contains("settlementB", Tag.TAG_INT_ARRAY)) {
                throw new SettlementDataException("footpath identity fields missing");
            }
            if (!(tag.get("start") instanceof CompoundTag startTag)
                    || !(tag.get("end") instanceof CompoundTag endTag)) {
                throw new SettlementDataException("footpath endpoints missing");
            }
            List<PathPoint> points = new ArrayList<>();
            if (tag.get("points") instanceof ListTag list) {
                for (int i = 0; i < list.size(); i++) {
                    if (!(list.get(i) instanceof CompoundTag pointTag)) {
                        throw new SettlementDataException("footpath point list entry is not a compound");
                    }
                    points.add(PathPoint.fromTag(pointTag));
                }
            }
            Status status;
            try {
                status = Status.valueOf(tag.getString("status"));
            } catch (RuntimeException e) {
                throw new SettlementDataException("unknown footpath status: " + tag.getString("status"));
            }
            UUID project = tag.contains("projectId", Tag.TAG_INT_ARRAY) ? tag.getUUID("projectId") : null;
            return new FootpathRoute(tag.getUUID("id"), tag.getUUID("settlementA"),
                    tag.getUUID("settlementB"), tag.getString("dimension"),
                    Point.fromTag(startTag), Point.fromTag(endTag), points, status, project,
                    tag.getString("message"), Math.max(0L, tag.getLong("createdTick")),
                    Math.max(0L, tag.getLong("updatedTick")));
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed footpath record: " + e.getMessage(), e);
        }
    }
}

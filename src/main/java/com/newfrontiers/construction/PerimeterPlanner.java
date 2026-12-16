// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;

/**
 * Deterministic settlement-shape perimeter planner.
 *
 * <p>Expands the actual union of outermost building footprints by a safety margin and derives a
 * boundary on the 9-block module lattice: straight, corner, tee, crossing, end, pedestrian gate,
 * railway passage, terrain transition and tower/reinforced modules. Unsafe or unloaded segments are
 * deferred rather than fabricated or force-loaded.</p>
 */
public final class PerimeterPlanner {
    public static final int DEFAULT_MARGIN = 25;
    public static final int TILE_STEP = 9;
    public static final int MODULE_HALF = 4;
    public static final int ANCHOR_MATCH_RADIUS = 13;

    private PerimeterPlanner() {
    }

    public record Footprint(int minX, int maxX, int minZ, int maxZ) {
        public Footprint {
            if (minX > maxX || minZ > maxZ) {
                throw new IllegalArgumentException("invalid footprint bounds");
            }
        }

        public static Footprint of(BlockPos origin, Vec3i size) {
            return new Footprint(origin.getX(), origin.getX() + size.getX() - 1,
                    origin.getZ(), origin.getZ() + size.getZ() - 1);
        }
    }

    public record Options(
            int margin,
            String family,
            List<BlockPos> pedestrianGateAnchors,
            List<BlockPos> towerAnchors,
            boolean autoPedestrianGate,
            boolean autoRailwayPassage) {
        /** Backwards-compatible options without an automatic reserved railway passage. */
        public Options(int margin, String family, List<BlockPos> pedestrianGateAnchors,
                List<BlockPos> towerAnchors, boolean autoPedestrianGate) {
            this(margin, family, pedestrianGateAnchors, towerAnchors, autoPedestrianGate, false);
        }

        public Options {
            if (margin < 6 || margin > 96) {
                throw new IllegalArgumentException("perimeter margin must be in [6, 96]");
            }
            family = family == null || family.isBlank() ? "earthwork" : family.trim().toLowerCase(java.util.Locale.ROOT);
            if (!family.equals("earthwork") && !family.equals("stone")) {
                throw new IllegalArgumentException("perimeter family must be earthwork or stone");
            }
            pedestrianGateAnchors = pedestrianGateAnchors == null ? List.of() : List.copyOf(pedestrianGateAnchors);
            towerAnchors = towerAnchors == null ? List.of() : List.copyOf(towerAnchors);
        }

        public static Options defaults(String family) {
            return new Options(DEFAULT_MARGIN, family, List.of(), List.of(), true);
        }
    }

    public enum Status { PLANNED, DEFERRED }

    public record Inspection(
            boolean loaded,
            int surfaceY,
            int minTopY,
            int maxTopY,
            boolean hasRail,
            String reason) {
        public Inspection {
            reason = reason == null ? "" : reason;
        }

        public int heightVariation() {
            return Math.max(0, maxTopY - minTopY);
        }
    }

    public record Safety(boolean safe, String reason) {
        public Safety {
            reason = reason == null ? "" : reason;
        }

        public static Safety ok() {
            return new Safety(true, "");
        }

        public static Safety unsafe(String reason) {
            return new Safety(false, reason == null ? "unsafe" : reason);
        }
    }

    /** Server or test adapter: terrain inspection and final placement validation. */
    public interface WorldProbe {
        Inspection inspect(int centerX, int centerZ);

        Safety validate(BlockPos origin, Vec3i rotatedSize, String layout, int rotation);
    }

    public record Segment(
            BlockPos origin,
            int rotation,
            String family,
            String layout,
            Status status,
            String reason,
            int distanceToFootprint,
            int centerX,
            int centerZ) {
        public String definitionPath() {
            return "infra_perimeter_" + family + "_" + layout;
        }
    }

    public record Plan(
            int margin,
            int tileStep,
            List<Footprint> footprints,
            List<Segment> segments) {
        public Plan {
            footprints = footprints == null ? List.of() : List.copyOf(footprints);
            segments = segments == null ? List.of() : List.copyOf(segments);
        }

        public long plannedCount() {
            return segments.stream().filter(s -> s.status() == Status.PLANNED).count();
        }

        public long deferredCount() {
            return segments.stream().filter(s -> s.status() == Status.DEFERRED).count();
        }

        public java.util.Map<String, Long> layoutCounts() {
            Map<String, Long> counts = new LinkedHashMap<>();
            for (Segment segment : segments) {
                counts.merge(segment.layout(), 1L, Long::sum);
            }
            return counts;
        }

        public List<Segment> planned() {
            return segments.stream().filter(s -> s.status() == Status.PLANNED).toList();
        }

        public List<Segment> deferred() {
            return segments.stream().filter(s -> s.status() == Status.DEFERRED).toList();
        }
    }

    private record Cell(int i, int j, int cx, int cz, List<String> connectionSides) {
    }

    public static Plan plan(BlockPos center, List<Footprint> footprints, Options options, WorldProbe probe) {
        if (center == null) {
            throw new IllegalArgumentException("center must not be null");
        }
        List<Footprint> actual = footprints == null ? List.of() : List.copyOf(footprints);
        Options opts = options == null ? Options.defaults("earthwork") : options;
        if (actual.isEmpty()) {
            return new Plan(opts.margin(), TILE_STEP, actual, List.of());
        }
        int margin = opts.margin();
        List<int[]> expanded = new ArrayList<>();
        int minX = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (Footprint footprint : actual) {
            int[] rect = {footprint.minX() - margin, footprint.maxX() + margin,
                    footprint.minZ() - margin, footprint.maxZ() + margin};
            expanded.add(rect);
            minX = Math.min(minX, rect[0]);
            maxX = Math.max(maxX, rect[1]);
            minZ = Math.min(minZ, rect[2]);
            maxZ = Math.max(maxZ, rect[3]);
        }
        int minI = Math.floorDiv(minX - center.getX(), TILE_STEP) - 1;
        int maxI = Math.floorDiv(maxX - center.getX(), TILE_STEP) + 2;
        int minJ = Math.floorDiv(minZ - center.getZ(), TILE_STEP) - 1;
        int maxJ = Math.floorDiv(maxZ - center.getZ(), TILE_STEP) + 2;
        Map<Long, Boolean> inside = new LinkedHashMap<>();
        for (int i = minI; i <= maxI; i++) {
            int cx = center.getX() + i * TILE_STEP;
            for (int j = minJ; j <= maxJ; j++) {
                int cz = center.getZ() + j * TILE_STEP;
                boolean covered = false;
                for (int[] rect : expanded) {
                    if (cx >= rect[0] && cx <= rect[1] && cz >= rect[2] && cz <= rect[3]) {
                        covered = true;
                        break;
                    }
                }
                if (covered) {
                    inside.put(key(i, j), Boolean.TRUE);
                }
            }
        }
        // Flood-fill the exterior air on the lattice so interior holes are not walled accidentally.
        int pad = 2;
        java.util.Set<Long> exterior = new java.util.HashSet<>();
        java.util.ArrayDeque<int[]> queue = new java.util.ArrayDeque<>();
        int startI = minI - pad;
        int startJ = minJ - pad;
        exterior.add(key(startI, startJ));
        queue.add(new int[] {startI, startJ});
        int lowI = minI - pad;
        int highI = maxI + pad;
        int lowJ = minJ - pad;
        int highJ = maxJ + pad;
        while (!queue.isEmpty()) {
            int[] current = queue.poll();
            int[][] steps = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}};
            for (int[] step : steps) {
                int ni = current[0] + step[0];
                int nj = current[1] + step[1];
                if (ni < lowI || ni > highI || nj < lowJ || nj > highJ) {
                    continue;
                }
                long nk = key(ni, nj);
                if (inside.containsKey(nk) || !exterior.add(nk)) {
                    continue;
                }
                queue.add(new int[] {ni, nj});
            }
        }
        java.util.Set<Long> boundaryKeys = new java.util.HashSet<>();
        for (long key : inside.keySet()) {
            int i = (int) (key >> 32);
            int j = (int) key;
            if (exterior.contains(key(i, j - 1)) || exterior.contains(key(i + 1, j))
                    || exterior.contains(key(i, j + 1)) || exterior.contains(key(i - 1, j))) {
                boundaryKeys.add(key);
            }
        }
        List<Cell> cells = new ArrayList<>();
        for (long key : boundaryKeys) {
            int i = (int) (key >> 32);
            int j = (int) key;
            List<String> connections = new ArrayList<>();
            if (boundaryKeys.contains(key(i, j - 1))) {
                connections.add("north");
            }
            if (boundaryKeys.contains(key(i + 1, j))) {
                connections.add("east");
            }
            if (boundaryKeys.contains(key(i, j + 1))) {
                connections.add("south");
            }
            if (boundaryKeys.contains(key(i - 1, j))) {
                connections.add("west");
            }
            cells.add(new Cell(i, j, center.getX() + i * TILE_STEP,
                    center.getZ() + j * TILE_STEP, connections));
        }
        cells.sort(Comparator.comparingInt((Cell c) -> c.cz()).thenComparingInt(c -> c.cx()));

        BlockPos autoGateAnchor = center.offset(0, 0, -TILE_STEP * 4);
        Cell autoGateCell = null;
        if (opts.autoPedestrianGate() && opts.pedestrianGateAnchors().isEmpty()) {
            Cell best = null;
            long bestDistance = Long.MAX_VALUE;
            for (Cell cell : cells) {
                BaseModule base = baseModule(cell.connectionSides());
                if (!base.layout().equals("straight")) {
                    continue;
                }
                long distance = horizontalDistanceSquared(cell.cx(), cell.cz(), autoGateAnchor);
                if (distance < bestDistance
                        || (distance == bestDistance && best != null
                                && compareCell(cell, best) < 0)) {
                    bestDistance = distance;
                    best = cell;
                }
            }
            autoGateCell = best;
        }

        Cell autoRailCell = null;
        if (opts.autoRailwayPassage() && !opts.family().isEmpty()) {
            Cell bestRail = null;
            long bestRailDistance = Long.MAX_VALUE;
            BlockPos autoRailAnchor = center.offset(0, 0, TILE_STEP * 4);
            for (Cell cell : cells) {
                BaseModule base = baseModule(cell.connectionSides());
                if (!base.layout().equals("straight")) {
                    continue;
                }
                if (autoGateCell != null && cell.i() == autoGateCell.i() && cell.j() == autoGateCell.j()) {
                    continue;
                }
                long distance = horizontalDistanceSquared(cell.cx(), cell.cz(), autoRailAnchor);
                if (distance < bestRailDistance
                        || (distance == bestRailDistance && bestRail != null
                                && compareCell(cell, bestRail) < 0)) {
                    bestRailDistance = distance;
                    bestRail = cell;
                }
            }
            autoRailCell = bestRail;
        }

        List<Segment> segments = new ArrayList<>();
        for (Cell cell : cells) {
            BaseModule base = baseModule(cell.connectionSides());
            if (base == null) {
                continue;
            }
            Inspection inspection = probe == null ? new Inspection(true, 64, 64, 64, false, "")
                    : probe.inspect(cell.cx(), cell.cz());
            if (!inspection.loaded()) {
                segments.add(deferredSegment(cell, base, opts.family(), inspection.surfaceY(),
                        "chunk_unloaded: " + inspection.reason(), actual));
                continue;
            }
            String layout = base.layout();
            int rotation = base.rotation();
            boolean railway = false;
            if (layout.equals("straight")) {
                if (inspection.hasRail()
                        || (autoRailCell != null && autoRailCell.i() == cell.i() && autoRailCell.j() == cell.j())) {
                    layout = "railway_passage";
                    railway = true;
                } else if (matchesAnchor(cell, opts.pedestrianGateAnchors())
                        || (autoGateCell != null && autoGateCell.i() == cell.i() && autoGateCell.j() == cell.j())) {
                    layout = "pedestrian_gate";
                } else if (inspection.heightVariation() >= 2) {
                    layout = "terrain_transition";
                } else if (opts.family().equals("stone") && matchesAnchor(cell, opts.towerAnchors())) {
                    layout = "tower";
                }
            }
            BlockPos origin = new BlockPos(cell.cx() - MODULE_HALF, inspection.surfaceY(),
                    cell.cz() - MODULE_HALF);
            Vec3i size = moduleSize(layout);
            Safety safety = probe == null ? Safety.ok()
                    : probe.validate(origin, size, layout, rotation);
            int distance = distanceToFootprint(cell.cx(), cell.cz(), actual);
            Status status = safety.safe() ? Status.PLANNED : Status.DEFERRED;
            String reason = safety.safe() ? "" : safety.reason();
            segments.add(new Segment(origin, rotation, opts.family(), layout, status, reason, distance,
                    cell.cx(), cell.cz()));
        }
        return new Plan(margin, TILE_STEP, actual, segments);
    }

    public static Vec3i moduleSize(String layout) {
        return switch (layout) {
            case "earthwork" -> new Vec3i(9, 4, 9);
            default -> switch (layout) {
                case "pedestrian_gate" -> new Vec3i(9, 9, 9);
                case "railway_passage" -> new Vec3i(9, 10, 9);
                case "tower" -> new Vec3i(9, 12, 9);
                default -> new Vec3i(9, 8, 9);
            };
        };
    }

    private static Segment deferredSegment(Cell cell, BaseModule base, String family, int y,
            String reason, List<Footprint> footprints) {
        BlockPos origin = new BlockPos(cell.cx() - MODULE_HALF, Math.max(0, y), cell.cz() - MODULE_HALF);
        return new Segment(origin, base.rotation(), family, base.layout(), Status.DEFERRED,
                reason == null || reason.isBlank() ? "deferred" : reason,
                distanceToFootprint(cell.cx(), cell.cz(), footprints), cell.cx(), cell.cz());
    }

    private static boolean matchesAnchor(Cell cell, List<BlockPos> anchors) {
        for (BlockPos anchor : anchors) {
            if (anchor != null && horizontalDistanceSquared(cell.cx(), cell.cz(), anchor)
                    <= (long) ANCHOR_MATCH_RADIUS * ANCHOR_MATCH_RADIUS) {
                return true;
            }
        }
        return false;
    }

    private static long horizontalDistanceSquared(int x, int z, BlockPos anchor) {
        long dx = x - anchor.getX();
        long dz = z - anchor.getZ();
        return dx * dx + dz * dz;
    }

    private static int compareCell(Cell a, Cell b) {
        int byZ = Integer.compare(a.cz(), b.cz());
        return byZ != 0 ? byZ : Integer.compare(a.cx(), b.cx());
    }

    private static int distanceToFootprint(int cx, int cz, List<Footprint> footprints) {
        int best = Integer.MAX_VALUE;
        for (Footprint footprint : footprints) {
            int dx = cx < footprint.minX() ? footprint.minX() - cx
                    : cx > footprint.maxX() ? cx - footprint.maxX() : 0;
            int dz = cz < footprint.minZ() ? footprint.minZ() - cz
                    : cz > footprint.maxZ() ? cz - footprint.maxZ() : 0;
            best = Math.min(best, Math.max(dx, dz));
        }
        return best == Integer.MAX_VALUE ? 0 : best;
    }

    private record BaseModule(String layout, int rotation) {
    }

    private static BaseModule baseModule(List<String> openSides) {
        java.util.Set<String> open = new java.util.HashSet<>(openSides);
        int count = open.size();
        if (count == 4) {
            return new BaseModule("crossing", 0);
        }
        if (count == 3) {
            String missing = missingDirection(open);
            return new BaseModule("tee", switch (missing) {
                case "south" -> 0;
                case "west" -> 1;
                case "north" -> 2;
                case "east" -> 3;
                default -> 0;
            });
        }
        if (count == 2) {
            if (open.contains("west") && open.contains("east")) {
                return new BaseModule("straight", 0);
            }
            if (open.contains("north") && open.contains("south")) {
                return new BaseModule("straight", 1);
            }
            if (open.contains("north") && open.contains("east")) {
                return new BaseModule("corner", 0);
            }
            if (open.contains("east") && open.contains("south")) {
                return new BaseModule("corner", 1);
            }
            if (open.contains("south") && open.contains("west")) {
                return new BaseModule("corner", 2);
            }
            if (open.contains("west") && open.contains("north")) {
                return new BaseModule("corner", 3);
            }
        }
        if (count == 1) {
            String side = open.iterator().next();
            return new BaseModule("end", switch (side) {
                case "north" -> 1;
                case "east" -> 2;
                case "south" -> 3;
                case "west" -> 0;
                default -> 0;
            });
        }
        if (count == 0) {
            return new BaseModule("end", 0);
        }
        return null;
    }

    private static String missingDirection(java.util.Set<String> open) {
        for (String direction : List.of("north", "east", "south", "west")) {
            if (!open.contains(direction)) {
                return direction;
            }
        }
        return "south";
    }

    private static long key(int i, int j) {
        return (((long) i) << 32) ^ (j & 0xffffffffL);
    }
}

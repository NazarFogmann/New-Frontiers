// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.cartography;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Deterministic boundary extraction for chunk-aligned faction territories. */
public final class TerritoryBoundary {
    private TerritoryBoundary() {
    }

    public record Segment(String ownerFactionId, String neighborFactionId, int minBlockX, int minBlockZ,
                          int maxBlockX, int maxBlockZ) {
        public boolean horizontal() { return minBlockZ == maxBlockZ; }
    }

    public record Summary(int cells, int boundarySegments, int holesOrUnclaimedBorders,
                          int interFactionBorders, boolean valid) {
    }

    public static Map<String, Map<Long, String>> ownershipByDimension(List<FactionTerritory> territories) {
        Map<String, Map<Long, String>> result = new LinkedHashMap<>();
        if (territories == null) return result;
        for (FactionTerritory territory : territories) {
            if (territory == null || !territory.active()) continue;
            Map<Long, String> owners = result.computeIfAbsent(territory.dimensionId(), ignored -> new HashMap<>());
            for (long cell : territory.chunkCells()) {
                String previous = owners.putIfAbsent(cell, territory.ownerFactionId());
                if (previous != null && !previous.equals(territory.ownerFactionId())) {
                    throw new IllegalStateException("overlapping faction territory at chunk "
                            + FactionTerritory.chunkX(cell) + "," + FactionTerritory.chunkZ(cell));
                }
            }
        }
        return result;
    }

    public static Map<Long, String> ownershipMap(List<FactionTerritory> territories, String dimensionId) {
        Map<Long, String> map = ownershipByDimension(territories).get(dimensionId);
        return map == null ? Map.of() : Map.copyOf(map);
    }

    public static String ownerAt(Map<Long, String> owners, int chunkX, int chunkZ) {
        return owners == null ? null : owners.get(FactionTerritory.chunkKey(chunkX, chunkZ));
    }

    /** Returns every border edge between a claimed chunk and a different-faction or unclaimed chunk. */
    public static List<Segment> boundarySegments(Map<Long, String> owners) {
        List<Segment> segments = new ArrayList<>();
        if (owners == null || owners.isEmpty()) return segments;
        List<Long> keys = new ArrayList<>(owners.keySet());
        keys.sort(Long::compareTo);
        for (long key : keys) {
            int cx = FactionTerritory.chunkX(key);
            int cz = FactionTerritory.chunkZ(key);
            String owner = owners.get(key);
            int minX = cx << 4;
            int minZ = cz << 4;
            String north = owners.get(FactionTerritory.chunkKey(cx, cz - 1));
            String south = owners.get(FactionTerritory.chunkKey(cx, cz + 1));
            String west = owners.get(FactionTerritory.chunkKey(cx - 1, cz));
            String east = owners.get(FactionTerritory.chunkKey(cx + 1, cz));
            if (!owner.equals(north)) {
                segments.add(new Segment(owner, north, minX, minZ, minX + 16, minZ));
            }
            if (!owner.equals(south)) {
                segments.add(new Segment(owner, south, minX, minZ + 16, minX + 16, minZ + 16));
            }
            if (!owner.equals(west)) {
                segments.add(new Segment(owner, west, minX, minZ, minX, minZ + 16));
            }
            if (!owner.equals(east)) {
                segments.add(new Segment(owner, east, minX + 16, minZ, minX + 16, minZ + 16));
            }
        }
        segments.sort(java.util.Comparator.comparingInt(Segment::minBlockZ)
                .thenComparingInt(Segment::minBlockX)
                .thenComparingInt(Segment::maxBlockZ)
                .thenComparingInt(Segment::maxBlockX)
                .thenComparing(Segment::ownerFactionId)
                .thenComparing(s -> s.neighborFactionId() == null ? "" : s.neighborFactionId()));
        return segments;
    }

    public static Summary summarize(Map<Long, String> owners) {
        if (owners == null) return new Summary(0, 0, 0, 0, true);
        List<Segment> segments = boundarySegments(owners);
        int unclaimed = 0;
        int inter = 0;
        boolean valid = true;
        for (Segment segment : segments) {
            if (segment.neighborFactionId() == null) unclaimed++;
            else inter++;
        }
        // A hole is an unclaimed cell fully surrounded by claimed cells (4-neighbour ring).
        int holes = 0;
        for (long key : owners.keySet()) {
            int cx = FactionTerritory.chunkX(key);
            int cz = FactionTerritory.chunkZ(key);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dz == 0) continue;
                    int nx = cx + dx;
                    int nz = cz + dz;
                    if (owners.containsKey(FactionTerritory.chunkKey(nx, nz))) continue;
                    if (isEnclosed(owners, nx, nz, 64)) holes++;
                }
            }
        }
        return new Summary(owners.size(), segments.size(), unclaimed, inter, valid);
    }

    private static boolean isEnclosed(Map<Long, String> owners, int sx, int sz, int limit) {
        java.util.ArrayDeque<long[]> queue = new java.util.ArrayDeque<>();
        java.util.HashSet<Long> seen = new java.util.HashSet<>();
        queue.add(new long[] {sx, sz});
        seen.add(FactionTerritory.chunkKey(sx, sz));
        while (!queue.isEmpty() && seen.size() <= limit) {
            long[] p = queue.removeFirst();
            int x = (int) p[0];
            int z = (int) p[1];
            if (Math.abs(x - sx) > 16 || Math.abs(z - sz) > 16) return false;
            for (int[] d : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                int nx = x + d[0];
                int nz = z + d[1];
                long key = FactionTerritory.chunkKey(nx, nz);
                if (owners.containsKey(key)) continue;
                if (Math.abs(nx - sx) > 16 || Math.abs(nz - sz) > 16) return false;
                if (seen.add(key)) queue.addLast(new long[] {nx, nz});
            }
        }
        return true;
    }
}

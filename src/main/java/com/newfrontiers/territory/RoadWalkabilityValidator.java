// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.territory;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Physical dry-landing/walkability audit for a road or pedestrian crossing.
 *
 * <p>Unlike coordinate-only connectivity checks, this validates surface dryness, waterlogging,
 * bridge deck support, step continuity and endpoint connections in both directions.</p>
 */
public final class RoadWalkabilityValidator {
    public record Cell(
            int x,
            int y,
            int z,
            String blockId,
            boolean bridgeDeck,
            boolean stair,
            boolean waterlogged,
            Integer waterSurfaceY,
            boolean supportBelow,
            boolean networkCell) {
        public Cell {
            blockId = blockId == null ? "" : blockId.trim();
        }
    }

    public record Result(boolean valid, List<String> errors) {
        public Result {
            errors = errors == null ? List.of() : List.copyOf(errors);
        }
    }

    private RoadWalkabilityValidator() {
    }

    public static Result validate(List<Cell> path, Set<Long> networkCells) {
        List<String> errors = new ArrayList<>();
        if (path == null || path.isEmpty()) {
            return new Result(false, List.of("route has no surface cells"));
        }
        Set<Long> network = new HashSet<>();
        if (networkCells != null) network.addAll(networkCells);
        for (Cell cell : path) if (cell.networkCell()) network.add(key(cell.x(), cell.z()));
        for (int i = 0; i < path.size(); i++) {
            Cell cell = path.get(i);
            String where = cell.x() + "," + cell.y() + "," + cell.z();
            String block = cell.blockId().toLowerCase(java.util.Locale.ROOT);
            String blockBase = block.split("\\[", 2)[0];
            if (blockBase.equals("minecraft:water") || block.contains("waterlogged=true")) {
                errors.add("water surface block at " + where);
            }
            if (cell.waterlogged()) {
                errors.add("waterlogged surface block at " + where);
            }
            if (cell.waterSurfaceY() != null && cell.y() <= cell.waterSurfaceY()) {
                errors.add("submerged surface at " + where + " y=" + cell.y()
                        + " waterSurfaceY=" + cell.waterSurfaceY());
            }
            if (cell.bridgeDeck() && !cell.supportBelow()) {
                errors.add("missing solid support below bridge deck at " + where);
            }
            if (i == 0) continue;
            Cell prev = path.get(i - 1);
            if (Math.abs(cell.x() - prev.x()) + Math.abs(cell.z() - prev.z()) != 1) {
                errors.add("discontinuous surface gap between " + prev.x() + "," + prev.z()
                        + " and " + cell.x() + "," + cell.z());
            }
            int rise = Math.abs(cell.y() - prev.y());
            if (rise > 1) {
                errors.add("vertical discontinuity " + rise + " blocks between " + prev.x() + "," + prev.z()
                        + " and " + cell.x() + "," + cell.z());
            } else if (rise == 1 && !cell.stair() && !prev.stair()) {
                errors.add("impassable full-block step between " + prev.x() + "," + prev.z()
                        + " and " + cell.x() + "," + cell.z());
            }
        }
        if (network.isEmpty()) {
            errors.add("route is not connected to a settlement road/footpath network");
        } else {
            if (!adjacentToNetwork(path.get(0), network)) {
                errors.add("route start is not connected to a settlement road/footpath network");
            }
            if (!adjacentToNetwork(path.get(path.size() - 1), network)) {
                errors.add("route end is not connected to a settlement road/footpath network");
            }
        }
        return new Result(errors.isEmpty(), errors);
    }

    private static boolean adjacentToNetwork(Cell cell, Set<Long> network) {
        if (network.contains(key(cell.x(), cell.z()))) return true;
        return network.contains(key(cell.x() + 1, cell.z()))
                || network.contains(key(cell.x() - 1, cell.z()))
                || network.contains(key(cell.x(), cell.z() + 1))
                || network.contains(key(cell.x(), cell.z() - 1));
    }

    public static long key(int x, int z) {
        return (((long) x) << 32) ^ (z & 0xffffffffL);
    }
}

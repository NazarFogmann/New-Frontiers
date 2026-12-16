// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.planning;

import java.util.List;
import java.util.Map;

/** Immutable plot-facing building definition extracted from authoritative building metadata. */
public record PlotBuilding(
        String id,
        String category,
        int width,
        int height,
        int depth,
        int entranceLocalX,
        int entranceLocalY,
        int entranceLocalZ,
        boolean unique,
        boolean requiresCreate,
        Map<String, Integer> materials,
        List<String> dependencies,
        int priority,
        String sourceMetadata) {

    public PlotBuilding {
        materials = materials == null ? Map.of() : Map.copyOf(materials);
        dependencies = dependencies == null ? List.of() : List.copyOf(dependencies);
        sourceMetadata = sourceMetadata == null ? "" : sourceMetadata;
    }

    public boolean hasValidEntranceMetadata() {
        if (entranceLocalX < 0 || entranceLocalX >= width || entranceLocalZ < 0 || entranceLocalZ >= depth) {
            return false;
        }
        if (entranceLocalY < 0 || entranceLocalY >= height) return false;
        boolean onNorth = entranceLocalZ == 0;
        boolean onSouth = entranceLocalZ == depth - 1;
        boolean onWest = entranceLocalX == 0;
        boolean onEast = entranceLocalX == width - 1;
        int edges = (onNorth ? 1 : 0) + (onSouth ? 1 : 0) + (onWest ? 1 : 0) + (onEast ? 1 : 0);
        return edges == 1;
    }

    public String invalidEntranceReason() {
        return "entrance_offset [" + entranceLocalX + "," + entranceLocalY + "," + entranceLocalZ
                + "] is not a unique footprint boundary/door edge for size " + width + "x" + height + "x" + depth;
    }

    /** Front direction (dx,dz) of the local entrance: north=(0,-1), east=(1,0), south=(0,1), west=(-1,0). */
    public int[] localFrontDirection() {
        if (entranceLocalZ == 0) return new int[] {0, -1};
        if (entranceLocalZ == depth - 1) return new int[] {0, 1};
        if (entranceLocalX == 0) return new int[] {-1, 0};
        return new int[] {1, 0};
    }
}

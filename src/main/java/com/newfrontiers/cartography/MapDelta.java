// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.cartography;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/** Incremental authoritative update from baseRevision to revision. */
public record MapDelta(long baseRevision, long revision, List<MapMarker> changedMarkers,
                       List<UUID> removedMarkers, List<FactionTerritory> changedTerritories,
                       List<UUID> removedTerritories, Map<String, String> factionNames) {
    public MapDelta {
        changedMarkers = changedMarkers == null ? List.of() : List.copyOf(changedMarkers);
        removedMarkers = removedMarkers == null ? List.of() : List.copyOf(removedMarkers);
        changedTerritories = changedTerritories == null ? List.of() : List.copyOf(changedTerritories);
        removedTerritories = removedTerritories == null ? List.of() : List.copyOf(removedTerritories);
        Map<String, String> copy = new TreeMap<>();
        if (factionNames != null) copy.putAll(factionNames);
        factionNames = Map.copyOf(copy);
    }

    public boolean isEmpty() {
        return changedMarkers.isEmpty() && removedMarkers.isEmpty() && changedTerritories.isEmpty()
                && removedTerritories.isEmpty();
    }
}

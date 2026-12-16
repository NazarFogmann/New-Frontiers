// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.cartography;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Immutable server-authoritative map snapshot for all dimensions. */
public record MapSnapshot(long revision, List<MapMarker> markers, List<FactionTerritory> territories,
                          Map<String, String> factionNames) {
    public MapSnapshot {
        markers = markers == null ? List.of() : List.copyOf(markers);
        territories = territories == null ? List.of() : List.copyOf(territories);
        Map<String, String> copy = new TreeMap<>();
        if (factionNames != null) copy.putAll(factionNames);
        factionNames = Map.copyOf(copy);
    }

    public MapSnapshot withRevision(long nextRevision) {
        return new MapSnapshot(nextRevision, markers.stream().map(m -> m.withRevision(nextRevision)).toList(),
                territories, factionNames);
    }
}

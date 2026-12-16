// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.cartography;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.lifecycle.SettlementLifecycleRecord;
import com.newfrontiers.lifecycle.SettlementLifecycleState;
import com.newfrontiers.politics.PoliticalRegistry;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.cartography.CartographyService;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.resources.ResourceLocation;

/** Builds deterministic immutable map snapshots from authoritative world data only. */
public final class MapSnapshotBuilder {
    public static final String UNAFFILIATED = "newfrontiers:unaffiliated";

    private MapSnapshotBuilder() {
    }

    public static MapSnapshot build(NewFrontiersWorldData data) {
        long revision = data.mapRevision();
        List<MapMarker> markers = new ArrayList<>();
        for (SettlementRecord settlement : data.settlements()) {
            SettlementLifecycleRecord lifecycle = data.lifecycle(settlement.id()).orElse(null);
            if (lifecycle != null && lifecycle.state() == SettlementLifecycleState.DESTROYED) continue;
            String state = lifecycle == null ? SettlementLifecycleState.ACTIVE.name() : lifecycle.state().name();
            String factionId = settlement.factionId() == null ? "" : settlement.factionId();
            String factionName = factionName(factionId);
            boolean neutral = factionId.isBlank() || UNAFFILIATED.equals(factionId) || factionName.isBlank();
            String category = neutral ? MapMarker.CATEGORY_NEUTRAL : MapMarker.CATEGORY_SETTLEMENT;
            int color = FactionVisuals.colorFor(neutral ? "" : factionId);
            String symbol = FactionVisuals.symbolFor(neutral ? "" : factionId, factionName);
            markers.add(new MapMarker(settlement.id(), settlement.dimension().location().toString(),
                    settlement.center().getX(), settlement.center().getY(), settlement.center().getZ(),
                    settlement.name(), factionId, factionName, category, settlement.stage().id(), state,
                    color, symbol, revision));
        }
        markers.sort(Comparator.comparing(m -> m.settlementId().toString()));
        List<FactionTerritory> territories = new ArrayList<>();
        for (FactionTerritory territory : data.factionTerritories()) {
            if (territory.active()) territories.add(territory);
        }
        territories.sort(Comparator.comparing(t -> t.id().toString()));
        Map<String, String> names = new java.util.TreeMap<>();
        for (var bloc : PoliticalRegistry.current().blocs()) {
            names.put(bloc.id().toString(), bloc.displayName());
        }
        names.putIfAbsent("neutral", "Unaffiliated");
        names.putIfAbsent(UNAFFILIATED, "Unaffiliated");
        for (MapMarker marker : markers) {
            if (!marker.factionId().isBlank() && !marker.factionName().isBlank()) {
                names.putIfAbsent(marker.factionId(), marker.factionName());
            }
        }
        for (FactionTerritory territory : territories) {
            names.putIfAbsent(territory.ownerFactionId(), factionName(territory.ownerFactionId()));
        }
        return new MapSnapshot(revision, markers, territories, names);
    }

    private static String factionName(String factionId) {
        if (factionId == null || factionId.isBlank()) return "";
        if (UNAFFILIATED.equals(factionId) || "newfrontiers:neutral".equals(factionId)) return "Unaffiliated";
        ResourceLocation id = ResourceLocation.tryParse(factionId);
        if (id == null) return "";
        return PoliticalRegistry.current().bloc(id).map(bloc -> bloc.displayName()).orElse("");
    }

    public static MapMarker markerFor(NewFrontiersWorldData data, UUID settlementId) {
        for (MapMarker marker : build(data).markers()) {
            if (marker.settlementId().equals(settlementId)) return marker;
        }
        return null;
    }
}

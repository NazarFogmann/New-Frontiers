// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.cartography;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.lifecycle.SettlementLifecycleRecord;
import com.newfrontiers.lifecycle.SettlementLifecycleState;
import com.newfrontiers.politics.PoliticalRegistry;
import com.newfrontiers.core.persistence.ProductionSiteRecord;
import com.newfrontiers.production.ProductionRegistry;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.cartography.CartographyService;
import com.newfrontiers.railway.RailwayIncidentRecord;
import com.newfrontiers.railway.RailwayIncidentStatus;
import com.newfrontiers.railway.RailwayInfrastructureKind;
import com.newfrontiers.railway.RailwayInfrastructureRecord;
import com.newfrontiers.railway.RailwayInfrastructureStatus;
import com.newfrontiers.railway.RailwayMaintenanceRecord;
import com.newfrontiers.railway.RailwayMaintenanceStatus;
import com.newfrontiers.railway.RailwayPatrolRecord;
import com.newfrontiers.railway.RailwayPatrolStatus;
import com.newfrontiers.railway.RailwayStation;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

/** Builds deterministic immutable map snapshots from authoritative world data only. */
public final class MapSnapshotBuilder {
    public static final String UNAFFILIATED = "newfrontiers:unaffiliated";
    public static final int MAX_RAILWAY_MARKERS = 160;
    public static final int MAX_RAILWAY_STRING_BYTES = 120;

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
        for (ProductionSiteRecord site : data.productionSites()) {
            if (site.status() == ProductionSiteRecord.Status.QUARANTINED
                    || site.status() == ProductionSiteRecord.Status.LEGACY_DISABLED) {
                continue;
            }
            SettlementRecord owner = site.ownerSettlementId() == null ? null
                    : data.get(site.ownerSettlementId()).orElse(null);
            if (site.status() == ProductionSiteRecord.Status.ACTIVE
                    && (owner == null || !data.isSettlementActive(owner.id()))) {
                continue;
            }
            String factionId = site.factionId() == null ? "" : site.factionId();
            String factionName = factionName(factionId);
            String displayName = ProductionRegistry.current().get(site.typeId())
                    .map(definition -> definition.displayName())
                    .orElseGet(() -> prettyType(site.typeId()));
            String shortId = site.id().toString().substring(0, 8);
            UUID markerId = UUID.nameUUIDFromBytes(("newfrontiers:production-marker:" + site.id())
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            String statusName = site.status().name();
            if (site.status() == ProductionSiteRecord.Status.INACTIVE) statusName = "UNDER_CONSTRUCTION";
            markers.add(new MapMarker(markerId, site.dimension(),
                    site.position().getX(), site.position().getY(), site.position().getZ(),
                    displayName + " [" + shortId + "]", factionId, factionName,
                    MapMarker.CATEGORY_PRODUCTION, site.typeId().toString(), statusName,
                    FactionVisuals.colorFor(factionId), "P", revision));
        }
        appendRailwayMarkers(data, revision, markers);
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

    private record RailwayCandidate(int priority, String sortId, MapMarker marker) {
    }

    private record RailwayFaction(String id, String name, int color) {
    }

    private static void appendRailwayMarkers(NewFrontiersWorldData data, long revision,
            List<MapMarker> markers) {
        int capacity = Math.min(MAX_RAILWAY_MARKERS,
                Math.max(0, MapCodec.MAX_MARKERS - markers.size()));
        if (capacity <= 0) return;
        List<RailwayCandidate> candidates = new ArrayList<>();
        for (RailwayIncidentRecord incident : data.railwayIncidents()) {
            if (incident.status() != RailwayIncidentStatus.OPEN) continue;
            RailwayFaction faction = railwayFaction(data, incident.settlementId(), incident.factionId());
            candidates.add(new RailwayCandidate(0, incident.id().toString(),
                    railwayMarker(markerId("incident", incident.id()), incident.dimension(),
                            incident.position(), "Railway Incident", faction, incident.type().name(),
                            incident.severity().name() + "_OPEN", "!", revision)));
        }
        for (RailwayMaintenanceRecord maintenance : data.railwayMaintenances()) {
            if (maintenance.status() != RailwayMaintenanceStatus.MANUAL_REQUIRED
                    && !maintenance.status().isActive()) {
                continue;
            }
            RailwayFaction faction = railwayFaction(data, maintenance.settlementId(), "");
            candidates.add(new RailwayCandidate(1, maintenance.id().toString(),
                    railwayMarker(markerId("maintenance", maintenance.id()), maintenance.dimension(),
                            maintenance.anchor(), "Railway Repair", faction, "REPAIR",
                            maintenance.status().name(), "M", revision)));
        }
        for (RailwayPatrolRecord patrol : data.railwayPatrols()) {
            if (patrol.status() != RailwayPatrolStatus.ACTIVE) continue;
            RailwayFaction faction = railwayFaction(data, patrol.settlementId(), patrol.factionId());
            candidates.add(new RailwayCandidate(2, patrol.id().toString(),
                    railwayMarker(markerId("patrol", patrol.id()), patrol.dimension(),
                            patrol.route().getFirst(), "Railway Patrol", faction, "PATROL",
                            "ACTIVE", "G", revision)));
        }
        for (RailwayStation station : data.railwayStations()) {
            RailwayFaction faction = railwayFaction(data, station.settlementId(), "");
            candidates.add(new RailwayCandidate(3, station.id().toString(),
                    railwayMarker(markerId("station", station.id()), station.dimension(),
                            station.position(), "Railway Station", faction, "STATION",
                            station.status().name(), "R", revision)));
        }
        for (RailwayInfrastructureRecord record : data.railwayInfrastructures()) {
            if (record.kind() == RailwayInfrastructureKind.STATION) continue;
            int priority;
            if (record.kind() == RailwayInfrastructureKind.DEPOT
                    || record.kind() == RailwayInfrastructureKind.SECURITY_POST) {
                priority = 4;
            } else if (record.status() == RailwayInfrastructureStatus.DAMAGED
                    || record.status() == RailwayInfrastructureStatus.UNAVAILABLE) {
                priority = 5;
            } else if (record.kind() == RailwayInfrastructureKind.BRIDGE
                    || record.kind() == RailwayInfrastructureKind.JUNCTION) {
                priority = 6;
            } else {
                priority = 7;
            }
            RailwayFaction faction = railwayFaction(data, record.settlementId(), record.factionId());
            candidates.add(new RailwayCandidate(priority, record.id().toString(),
                    railwayMarker(markerId("infrastructure", record.id()), record.dimension(),
                            record.anchor(), railwayKindName(record.kind()), faction,
                            record.kind().name(), record.status().name(),
                            railwayKindSymbol(record.kind()), revision)));
        }
        candidates.sort(Comparator.comparingInt(RailwayCandidate::priority)
                .thenComparing(RailwayCandidate::sortId));
        Set<UUID> usedIds = new HashSet<>();
        for (MapMarker marker : markers) usedIds.add(marker.settlementId());
        int added = 0;
        for (RailwayCandidate candidate : candidates) {
            if (added >= capacity) break;
            MapMarker marker = candidate.marker();
            if (!usedIds.add(marker.settlementId())) continue;
            markers.add(marker);
            added++;
        }
    }

    private static UUID markerId(String kind, UUID recordId) {
        return UUID.nameUUIDFromBytes(("newfrontiers:railway-marker:" + kind + ":" + recordId)
                .getBytes(StandardCharsets.UTF_8));
    }

    private static String railwayKindName(RailwayInfrastructureKind kind) {
        return switch (kind) {
            case TRACK_SECTION -> "Railway Track";
            case BRIDGE -> "Railway Bridge";
            case JUNCTION -> "Railway Junction";
            case STATION -> "Railway Station";
            case DEPOT -> "Railway Depot";
            case SECURITY_POST -> "Railway Security Post";
        };
    }

    private static String railwayKindSymbol(RailwayInfrastructureKind kind) {
        return switch (kind) {
            case DEPOT -> "D";
            case SECURITY_POST -> "P";
            case TRACK_SECTION, BRIDGE, JUNCTION, STATION -> "T";
        };
    }

    private static RailwayFaction railwayFaction(NewFrontiersWorldData data, UUID settlementId,
            String explicitFactionId) {
        String rawId = explicitFactionId == null ? "" : explicitFactionId;
        if (rawId.isBlank() && settlementId != null) {
            SettlementRecord settlement = data.get(settlementId).orElse(null);
            if (settlement != null && settlement.blocId() != null) rawId = settlement.blocId();
        }
        String id = sanitize(rawId, MAX_RAILWAY_STRING_BYTES);
        String name = sanitize(factionName(rawId), MAX_RAILWAY_STRING_BYTES);
        boolean neutral = id.isBlank() || UNAFFILIATED.equals(id) || name.isBlank();
        return new RailwayFaction(id, name, FactionVisuals.colorFor(neutral ? "" : id));
    }

    private static MapMarker railwayMarker(UUID markerId, ResourceKey<Level> dimension,
            BlockPos position, String name, RailwayFaction faction, String stage,
            String lifecycleState, String symbol, long revision) {
        return new MapMarker(markerId,
                sanitize(dimension.location().toString(), MAX_RAILWAY_STRING_BYTES),
                position.getX(), position.getY(), position.getZ(),
                sanitize(name, MAX_RAILWAY_STRING_BYTES), faction.id(), faction.name(),
                MapMarker.CATEGORY_RAILWAY, sanitize(stage, MAX_RAILWAY_STRING_BYTES),
                sanitize(lifecycleState, MAX_RAILWAY_STRING_BYTES), faction.color(),
                sanitize(symbol, MAX_RAILWAY_STRING_BYTES), revision);
    }

    /** Strips control characters and bounds UTF-8 output so MapCodec's string limit cannot fail. */
    private static String sanitize(String value, int maxBytes) {
        if (value == null || value.isEmpty()) return "";
        StringBuilder cleaned = new StringBuilder();
        for (int i = 0; i < value.length(); ) {
            int cp = value.codePointAt(i);
            i += Character.charCount(cp);
            if (!Character.isISOControl(cp)) cleaned.appendCodePoint(cp);
        }
        if (cleaned.toString().getBytes(StandardCharsets.UTF_8).length <= maxBytes) {
            return cleaned.toString();
        }
        StringBuilder bounded = new StringBuilder();
        int used = 0;
        for (int i = 0; i < cleaned.length(); ) {
            int cp = cleaned.codePointAt(i);
            i += Character.charCount(cp);
            int cpBytes = new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_8).length;
            if (used + cpBytes > maxBytes) break;
            bounded.appendCodePoint(cp);
            used += cpBytes;
        }
        return bounded.toString();
    }

    private static String prettyType(ResourceLocation typeId) {
        if (typeId == null) return "Production Site";
        String path = typeId.getPath().replace('_', ' ');
        return path.isEmpty() ? typeId.toString() : Character.toUpperCase(path.charAt(0)) + path.substring(1);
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

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.UUID;

/** Hard per-settlement building cap: 30 settlement buildings, excluding roads/walls/gates/bridges/decor. */
public final class SettlementBuildingCap {
    public static final int MAX_SETTLEMENT_BUILDINGS = 30;

    private SettlementBuildingCap() {
    }

    public record Usage(int used, int limit, int completed, int activeProjects, int remaining) {
        public boolean hasCapacityForOneMore() {
            return used < limit;
        }
    }

    public static boolean counts(BuildingRegistry registry, net.minecraft.resources.ResourceLocation buildingId) {
        if (registry == null || buildingId == null) {
            return true;
        }
        BuildingDefinition definition = registry.get(buildingId).orElse(null);
        return definition == null || definition.countsTowardSettlementBuildingCap();
    }

    /**
     * Legacy settlements keep the hard 30 cap. A Generation 2 blueprint explicitly reserves plot
     * capacity (30 main + central barn + 3 production by default); the persisted plot count is the
     * enforceable cap and grows when CityPlanner appends development expansion plots.
     */
    public static int limitFor(NewFrontiersWorldData data, UUID settlementId) {
        if (data == null || settlementId == null) return MAX_SETTLEMENT_BUILDINGS;
        String archive = data.settlementBlueprintArchive(settlementId).orElse(null);
        if (archive == null || archive.isBlank()) return MAX_SETTLEMENT_BUILDINGS;
        // Revisions are serialized oldest-first and only blueprints carry totalReserved, so the
        // last unescaped occurrence is the current blueprint capacity. Linear index scanning avoids
        // reparsing (or regex-scanning) multi-MB archives on the server thread.
        String marker = "\"totalReserved\"";
        int index = archive.lastIndexOf(marker);
        while (index > 0 && archive.charAt(index - 1) == '\\') {
            index = archive.lastIndexOf(marker, index - 1);
        }
        if (index >= 0) {
            int colon = archive.indexOf(':', index + marker.length());
            if (colon > 0) {
                int p = colon + 1;
                while (p < archive.length() && Character.isWhitespace(archive.charAt(p))) p++;
                int start = p;
                while (p < archive.length() && Character.isDigit(archive.charAt(p))) p++;
                if (p > start) {
                    try {
                        int current = Integer.parseInt(archive.substring(start, p));
                        if (current > MAX_SETTLEMENT_BUILDINGS) return Math.min(current, 2048);
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        }
        return MAX_SETTLEMENT_BUILDINGS;
    }

    public static Usage usage(NewFrontiersWorldData data, BuildingRegistry registry, UUID settlementId) {
        int limit = limitFor(data, settlementId);
        int completed = 0;
        for (BuildingInstance building : data.buildingsForSettlement(settlementId)) {
            if (counts(registry, building.buildingId())) {
                completed++;
            }
        }
        int active = 0;
        for (ConstructionProject project : data.projectsForSettlement(settlementId)) {
            if (!project.status().isTerminal() && counts(registry, project.buildingId())) {
                active++;
            }
        }
        int used = completed + active;
        return new Usage(used, limit, completed, active,
                Math.max(0, limit - used));
    }

    public static void requireCapacity(NewFrontiersWorldData data, BuildingRegistry registry,
            UUID settlementId, BuildingDefinition candidate) throws SettlementDataException {
        if (candidate != null && !candidate.countsTowardSettlementBuildingCap()) {
            return;
        }
        Usage usage = usage(data, registry, settlementId);
        if (!usage.hasCapacityForOneMore()) {
            throw new SettlementDataException("settlement building cap reached: " + usage.used() + "/"
                    + usage.limit() + " (completed=" + usage.completed() + ", active="
                    + usage.activeProjects() + "; legacy limit 30 applies unless a Generation 2 blueprint reserves capacity)");
        }
    }

    public static String describe(NewFrontiersWorldData data, BuildingRegistry registry, UUID settlementId) {
        Usage usage = usage(data, registry, settlementId);
        return "settlement=" + settlementId + " used=" + usage.used() + "/" + usage.limit()
                + " completed=" + usage.completed() + " active=" + usage.activeProjects()
                + " remaining=" + usage.remaining()
                + " policy=hard_max_30_legacy_or_persisted_gen2_capacity_excludes_roads_walls_gates_bridges_decor";
    }
}

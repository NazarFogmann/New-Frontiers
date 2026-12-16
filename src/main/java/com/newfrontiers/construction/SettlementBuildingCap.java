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
     * Legacy settlements keep the hard 30 cap. A Generation 2 blueprint explicitly reserves
     * 30 main plots plus central anchor and production plots, so its persisted capacity total is
     * the enforceable cap (34 for the default 30+1+3 profile) without loosening legacy policy.
     */
    public static int limitFor(NewFrontiersWorldData data, UUID settlementId) {
        if (data == null || settlementId == null) return MAX_SETTLEMENT_BUILDINGS;
        String archive = data.settlementBlueprintArchive(settlementId).orElse(null);
        if (archive == null || archive.isBlank()) return MAX_SETTLEMENT_BUILDINGS;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\\"totalReserved\\\"\\s*:\\s*(\\d+)")
                .matcher(archive);
        if (m.find()) {
            try {
                int reserved = Integer.parseInt(m.group(1));
                if (reserved > MAX_SETTLEMENT_BUILDINGS && reserved <= 64) return reserved;
            } catch (NumberFormatException ignored) {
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

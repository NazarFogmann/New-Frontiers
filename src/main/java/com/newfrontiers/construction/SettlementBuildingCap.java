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

    public static Usage usage(NewFrontiersWorldData data, BuildingRegistry registry, UUID settlementId) {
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
        return new Usage(used, MAX_SETTLEMENT_BUILDINGS, completed, active,
                Math.max(0, MAX_SETTLEMENT_BUILDINGS - used));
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
                    + usage.activeProjects() + ")");
        }
    }

    public static String describe(NewFrontiersWorldData data, BuildingRegistry registry, UUID settlementId) {
        Usage usage = usage(data, registry, settlementId);
        return "settlement=" + settlementId + " used=" + usage.used() + "/" + usage.limit()
                + " completed=" + usage.completed() + " active=" + usage.activeProjects()
                + " remaining=" + usage.remaining() + " policy=hard_max_30_excludes_roads_walls_gates_bridges_decor";
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.minecraft.resources.ResourceLocation;

/**
 * Deterministic, needs-driven building selection.
 *
 * <p>The planner is intentionally small. It derives needs from durable state only (completed
 * buildings, active projects, stage, culture/bloc and Create availability). It never reads the
 * world and never invents population requirements. The assumption table is documented in
 * {@code docs/PHASE4_CONSTRUCTION_SYSTEM.md}.</p>
 */
public final class SettlementPlanner {
    /** Category order used when several categories are missing. */
    public static final List<BuildingCategory> CATEGORY_ORDER = List.of(
            BuildingCategory.HOUSING,
            BuildingCategory.FOOD_PRODUCTION,
            BuildingCategory.AGRICULTURE,
            BuildingCategory.STORAGE,
            BuildingCategory.WORKSHOP,
            BuildingCategory.COMMERCIAL,
            BuildingCategory.PUBLIC,
            BuildingCategory.INFRASTRUCTURE,
            BuildingCategory.MILITARY);

    public static final int DEFAULT_MAX_ACTIVE_PROJECTS = 3;
    public static final int DEFAULT_MAX_BUILDINGS_PER_CATEGORY = 3;

    private SettlementPlanner() {
    }

    public record Context(
            SettlementRecord settlement,
            Set<ResourceLocation> completedBuildingIds,
            Set<ResourceLocation> activeBuildingIds,
            boolean createPresent,
            int activeProjects,
            int maxActiveProjects,
            int maxBuildingsPerCategory) {
        public Context {
            completedBuildingIds = completedBuildingIds == null ? Set.of() : Set.copyOf(completedBuildingIds);
            activeBuildingIds = activeBuildingIds == null ? Set.of() : Set.copyOf(activeBuildingIds);
            if (activeProjects < 0) {
                throw new IllegalArgumentException("activeProjects must not be negative");
            }
            if (maxActiveProjects < 1) {
                throw new IllegalArgumentException("maxActiveProjects must be positive");
            }
            if (maxBuildingsPerCategory < 1) {
                throw new IllegalArgumentException("maxBuildingsPerCategory must be positive");
            }
        }

        public static Context of(SettlementRecord settlement, BuildingRegistry registry,
                List<BuildingInstance> buildings, List<ConstructionProject> projects, boolean createPresent) {
            Set<ResourceLocation> completed = buildings.stream()
                    .filter(building -> building.settlementId().equals(settlement.id()))
                    .map(BuildingInstance::buildingId)
                    .collect(java.util.stream.Collectors.toUnmodifiableSet());
            Set<ResourceLocation> active = projects.stream()
                    .filter(project -> project.settlementId().equals(settlement.id()))
                    .filter(project -> !project.status().isTerminal())
                    .map(ConstructionProject::buildingId)
                    .collect(java.util.stream.Collectors.toUnmodifiableSet());
            int activeCount = (int) projects.stream()
                    .filter(project -> project.settlementId().equals(settlement.id()))
                    .filter(project -> !project.status().isTerminal())
                    .count();
            return new Context(settlement, completed, active, createPresent, activeCount,
                    DEFAULT_MAX_ACTIVE_PROJECTS, DEFAULT_MAX_BUILDINGS_PER_CATEGORY);
        }
    }

    public static Optional<BuildingDefinition> choose(BuildingRegistry registry, Context context) {
        if (registry == null || context == null) {
            return Optional.empty();
        }
        if (context.activeProjects() >= context.maxActiveProjects()) {
            return Optional.empty();
        }
        List<BuildingDefinition> candidates = candidates(registry, context);
        if (candidates.isEmpty()) {
            return Optional.empty();
        }

        boolean hasCentralWarehouse = registry.definitions().stream()
                .filter(definition -> context.completedBuildingIds().contains(definition.id())
                        || context.activeBuildingIds().contains(definition.id()))
                .anyMatch(BuildingDefinition::isCentralWarehouse);
        if (!hasCentralWarehouse) {
            Optional<BuildingDefinition> warehouse = candidates.stream()
                    .filter(BuildingDefinition::isCentralWarehouse)
                    .min(Comparator.comparingInt(BuildingDefinition::priority)
                            .thenComparing(definition -> definition.id().toString()));
            if (warehouse.isPresent()) {
                return warehouse;
            }
        }

        java.util.Map<BuildingCategory, Long> completedByCategory = registry.definitions().stream()
                .filter(definition -> context.completedBuildingIds().contains(definition.id()))
                .collect(java.util.stream.Collectors.groupingBy(
                        BuildingDefinition::category, java.util.stream.Collectors.counting()));
        java.util.Map<BuildingCategory, Long> activeByCategory = registry.definitions().stream()
                .filter(definition -> context.activeBuildingIds().contains(definition.id()))
                .collect(java.util.stream.Collectors.groupingBy(
                        BuildingDefinition::category, java.util.stream.Collectors.counting()));

        for (BuildingCategory category : CATEGORY_ORDER) {
            long present = completedByCategory.getOrDefault(category, 0L)
                    + activeByCategory.getOrDefault(category, 0L);
            if (present >= context.maxBuildingsPerCategory()) {
                continue;
            }
            Optional<BuildingDefinition> best = candidates.stream()
                    .filter(definition -> definition.category() == category)
                    .filter(definition -> !definition.unique()
                            || !context.completedBuildingIds().contains(definition.id()))
                    .min(Comparator.comparingInt(BuildingDefinition::priority)
                            .thenComparing(definition -> definition.id().toString()));
            if (best.isPresent()) {
                return best;
            }
        }
        return Optional.empty();
    }

    /** Definitions passing culture/bloc/stage/availability, Create, active and unique filters. */
    public static List<BuildingDefinition> candidates(BuildingRegistry registry, Context context) {
        if (registry == null || context == null) {
            return List.of();
        }
        SettlementRecord settlement = context.settlement();
        ResourceLocation culture = settlement.cultureId() == null
                ? null : ResourceLocation.tryParse(settlement.cultureId());
        ResourceLocation bloc = settlement.blocId() == null
                ? null : ResourceLocation.tryParse(settlement.blocId());
        if (culture == null || bloc == null) {
            return List.of();
        }
        return registry.compatible(culture, bloc, settlement.stage()).stream()
                .filter(definition -> !definition.isPerimeter())
                .filter(definition -> !definition.id().getPath().equals("terrain_works"))
                .filter(definition -> !definition.requiresCreate() || context.createPresent())
                .filter(definition -> !context.activeBuildingIds().contains(definition.id()))
                .filter(definition -> !definition.unique() || !context.completedBuildingIds().contains(definition.id()))
                .toList();
    }

    /** Deterministic explanation of why a definition is eligible or rejected for a settlement. */
    public static String rejectionReason(BuildingDefinition definition, Context context) {
        if (definition == null || context == null) {
            return "missing definition or context";
        }
        SettlementRecord settlement = context.settlement();
        ResourceLocation culture = settlement.cultureId() == null
                ? null : ResourceLocation.tryParse(settlement.cultureId());
        ResourceLocation bloc = settlement.blocId() == null
                ? null : ResourceLocation.tryParse(settlement.blocId());
        if (culture == null || bloc == null) {
            return "settlement culture/bloc missing";
        }
        if (!definition.isCompatible(culture, bloc)) {
            return "culture/bloc incompatible";
        }
        if (!definition.isAvailableAt(settlement.stage())) {
            if (definition.requiredStage().ordinal() > settlement.stage().ordinal()) {
                return "requires later stage " + definition.requiredStage().id();
            }
            return "available only up to stage " + definition.maxStage().id();
        }
        if (definition.requiresCreate() && !context.createPresent()) {
            return "requires Create which is unavailable";
        }
        if (context.activeBuildingIds().contains(definition.id())) {
            return "already active for settlement";
        }
        if (definition.unique() && context.completedBuildingIds().contains(definition.id())) {
            return "unique building already completed";
        }
        return "eligible";
    }

    /** Human-readable reason why no plan is available, for diagnostics. */
    public static String describe(BuildingRegistry registry, Context context) {
        if (context.activeProjects() >= context.maxActiveProjects()) {
            return "settlement already has " + context.activeProjects() + " active project(s)";
        }
        if (registry.definitions().isEmpty()) {
            return "building registry is empty";
        }
        SettlementStage stage = context.settlement().stage();
        long compatible = registry.compatible(
                        ResourceLocation.tryParse(context.settlement().cultureId()),
                        ResourceLocation.tryParse(context.settlement().blocId()),
                        stage)
                .size();
        if (compatible == 0) {
            return "no building definitions are compatible with culture/bloc/stage";
        }
        return "all compatible buildings are already completed, active, or capacity-capped";
    }
}

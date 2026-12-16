// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.infrastructure;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.politics.PoliticalRegistry;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.resources.ResourceLocation;

/**
 * Deterministic infrastructure-need evaluation.
 *
 * <p>The rules are deliberately small and durable-state-only. They never read the world and never
 * generate projects as a side effect. A need is one category per settlement, with a stable key.</p>
 *
 * <p>Policy: every settlement needs local road access; outposts and larger settlements need storage;
 * villages and larger settlements (or population 4+) need a production workshop.</p>
 */
public final class InfrastructureNeeds {
    private InfrastructureNeeds() {
    }

    public static List<InfrastructureNeed> evaluate(NewFrontiersWorldData data,
            InfrastructureRegistry registry, int maxActiveProjects) {
        if (data == null || registry == null) {
            return List.of();
        }
        List<InfrastructureNeed> needs = new ArrayList<>();
        List<SettlementRecord> settlements = data.settlements().stream()
                .sorted(Comparator.comparing(record -> record.id().toString()))
                .toList();
        for (SettlementRecord settlement : settlements) {
            for (InfrastructureCategory category : requiredCategories(settlement)) {
                needs.add(evaluateOne(data, registry, settlement, category, maxActiveProjects));
            }
        }
        needs.sort(Comparator.comparingInt(InfrastructureNeed::priority)
                .thenComparing(need -> need.settlementId().toString())
                .thenComparing(need -> need.category().ordinal()));
        return List.copyOf(needs);
    }

    public static List<InfrastructureCategory> requiredCategories(SettlementRecord settlement) {
        List<InfrastructureCategory> categories = new ArrayList<>();
        categories.add(InfrastructureCategory.ROAD);
        if (settlement.stage().ordinal() >= SettlementStage.OUTPOST.ordinal()
                || settlement.population() >= 2) {
            categories.add(InfrastructureCategory.STORAGE);
        }
        if (settlement.stage().ordinal() >= SettlementStage.VILLAGE.ordinal()
                || settlement.population() >= 4) {
            categories.add(InfrastructureCategory.PRODUCTION);
        }
        return List.copyOf(categories);
    }

    public static Optional<InfrastructureNeed> find(List<InfrastructureNeed> needs, UUID settlementId,
            InfrastructureCategory category) {
        if (needs == null || settlementId == null || category == null) {
            return Optional.empty();
        }
        return needs.stream()
                .filter(need -> need.settlementId().equals(settlementId) && need.category() == category)
                .findFirst();
    }

    private static InfrastructureNeed evaluateOne(NewFrontiersWorldData data,
            InfrastructureRegistry registry, SettlementRecord settlement, InfrastructureCategory category,
            int maxActiveProjects) {
        InfrastructureNeed.Key key = new InfrastructureNeed.Key(settlement.id(), category);
        List<InfrastructureRecord> records = data.infrastructureRecords().stream()
                .filter(record -> record.settlementId().equals(settlement.id()))
                .filter(record -> record.category() == category)
                .filter(record -> record.status() != InfrastructureStatus.DECOMMISSIONED)
                .toList();
        if (!records.isEmpty()) {
            return need(key, category, 0, "existing verified infrastructure", NeedStatus.SATISFIED,
                    null, null, "records=" + records.size());
        }
        List<InfrastructureProject> projects = data.infrastructureProjects().stream()
                .filter(project -> project.settlementId().equals(settlement.id()))
                .filter(project -> project.category() == category)
                .sorted(Comparator.comparing(project -> project.id().toString()))
                .toList();
        InfrastructureProject active = projects.stream()
                .filter(project -> !project.status().isTerminal())
                .findFirst().orElse(null);
        if (active != null) {
            return need(key, category, 0, "project already active", NeedStatus.PROJECT_ACTIVE,
                    active.id(), active.definitionId(), "status=" + active.status());
        }
        InfrastructureProject terminal = projects.stream()
                .filter(project -> project.status().isTerminal())
                .findFirst().orElse(null);
        if (terminal != null) {
            return need(key, category, 0, "previous project is terminal", NeedStatus.RETRY_REQUIRED,
                    terminal.id(), terminal.definitionId(),
                    "status=" + terminal.status() + "; use project retry to create a new project");
        }
        ResourceLocation culture = ResourceLocation.tryParse(settlement.cultureId());
        ResourceLocation bloc = ResourceLocation.tryParse(settlement.blocId());
        List<InfrastructureDefinition> compatible = registry.compatible(category, culture, bloc,
                        settlement.stage())
                .stream()
                .sorted(Comparator.comparingInt(InfrastructureDefinition::priority)
                        .thenComparing(definition -> definition.id().toString()))
                .toList();
        if (compatible.isEmpty()) {
            return need(key, category, priority(category), "no compatible infrastructure definition",
                    NeedStatus.MISSING_DEFINITION, null, null,
                    "culture=" + culture + " bloc=" + bloc + " stage=" + settlement.stage().id());
        }
        long activeProjects = data.infrastructureProjects().stream()
                .filter(project -> !project.status().isTerminal())
                .count();
        if (activeProjects >= Math.max(1, maxActiveProjects)) {
            return need(key, category, priority(category), "active infrastructure project limit reached",
                    NeedStatus.BLOCKED_PROJECT_CAP, null, compatible.getFirst().id(),
                    "active=" + activeProjects + " cap=" + maxActiveProjects);
        }
        InfrastructureDefinition definition = compatible.getFirst();
        return need(key, category, priority(category), "infrastructure is missing",
                NeedStatus.AVAILABLE, null, definition.id(),
                "definition=" + definition.id() + " stage=" + definition.requiredStage().id());
    }

    private static InfrastructureNeed need(InfrastructureNeed.Key key, InfrastructureCategory category,
            int priority, String reason, NeedStatus status, UUID projectId, ResourceLocation definitionId,
            String detail) {
        return new InfrastructureNeed(key, key.settlementId(), category, Math.max(0, priority), reason,
                status, projectId, definitionId, detail);
    }

    private static int priority(InfrastructureCategory category) {
        return switch (category) {
            case ROAD -> 10;
            case STORAGE -> 20;
            case PRODUCTION -> 30;
        };
    }
}

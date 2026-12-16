// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.construction.PlacementPolicy;
import com.newfrontiers.construction.StructureBlueprint;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.logistics.TransportModes;
import com.newfrontiers.logistics.WaypointCategory;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class InfrastructureNeedsTest {
    private static final ItemResource STONE = ItemResource.of(ResourceLocation.parse("minecraft:stone"));

    private static InfrastructureDefinition definition(InfrastructureCategory category) {
        String id = "newfrontiers:test_" + category.id();
        boolean road = category == InfrastructureCategory.ROAD;
        StructureBlueprint structure = new StructureBlueprint(new Vec3i(road ? 1 : 1, 1, road ? 2 : 1),
                List.of(new StructureBlueprint.Operation(0, 0, 0, road ? 0 : 0, 0, road ? 1 : 0,
                        "minecraft:stone", false)));
        List<BlockPos> offsets = road
                ? List.of(new BlockPos(0, 0, 0), new BlockPos(0, 0, 1))
                : List.of(new BlockPos(0, 0, 0));
        return new InfrastructureDefinition(
                ResourceLocation.parse(id), category.id(), "", category, SettlementStage.CAMP,
                Set.of(), Set.of(), PlacementPolicy.AIR_ONLY, "NONE", structure, Map.of(STONE, road ? 2 : 1),
                1, 0, 1, 100, "test", WaypointCategory.GENERIC, offsets,
                road ? TransportModes.ROAD : null, road ? 1.0 : 0.0,
                category == InfrastructureCategory.STORAGE ? new BlockPos(0, 0, 0) : null,
                List.of(), "test");
    }

    private static InfrastructureRegistry registry() {
        java.util.Map<ResourceLocation, InfrastructureDefinition> definitions = new java.util.LinkedHashMap<>();
        for (InfrastructureCategory category : InfrastructureCategory.values()) {
            InfrastructureDefinition definition = definition(category);
            definitions.put(definition.id(), definition);
        }
        return InfrastructureRegistry.of(definitions);
    }

    private static SettlementRecord settlement(String name, SettlementStage stage, int population) {
        return new SettlementRecord(UUID.randomUUID(), name, "newfrontiers:north_american",
                "newfrontiers:new_world_union", Level.OVERWORLD, BlockPos.ZERO, stage, population, 0L);
    }

    private static InfrastructureProject project(SettlementRecord settlement, InfrastructureCategory category,
            InfrastructureProjectStatus status) {
        InfrastructureDefinition definition = definition(category);
        return new InfrastructureProject(UUID.randomUUID(), settlement.id(), definition.id(), 1, category,
                Level.OVERWORLD, null, null, status, 0, 0, definition.materials(), Map.of(), 0, -1, null,
                1L, 1L, 0L, "", 100);
    }

    private static InfrastructureRecord record(SettlementRecord settlement, InfrastructureCategory category) {
        InfrastructureDefinition definition = definition(category);
        return new InfrastructureRecord(UUID.randomUUID(), settlement.id(), definition.id(), 1, category,
                UUID.randomUUID(), Level.OVERWORLD, BlockPos.ZERO, definition.size(),
                InfrastructureStatus.OPERATIONAL, InfrastructureValidationStatus.VALID, List.of(), null,
                1L, 2L, 2L, "");
    }

    @Test
    void requiredCategoriesFollowStageAndPopulation() {
        assertEquals(List.of(InfrastructureCategory.ROAD),
                InfrastructureNeeds.requiredCategories(settlement("Camp", SettlementStage.CAMP, 1)));
        assertEquals(List.of(InfrastructureCategory.ROAD, InfrastructureCategory.STORAGE),
                InfrastructureNeeds.requiredCategories(settlement("Outpost", SettlementStage.OUTPOST, 1)));
        assertEquals(List.of(InfrastructureCategory.ROAD, InfrastructureCategory.STORAGE,
                        InfrastructureCategory.PRODUCTION),
                InfrastructureNeeds.requiredCategories(settlement("Village", SettlementStage.VILLAGE, 1)));
        assertEquals(3, InfrastructureNeeds.requiredCategories(
                settlement("Pop", SettlementStage.CAMP, 5)).size());
    }

    @Test
    void evaluationIsDeterministicAndMatchesStageNeeds() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord camp = settlement("Camp", SettlementStage.CAMP, 1);
        SettlementRecord outpost = settlement("Outpost", SettlementStage.OUTPOST, 1);
        SettlementRecord village = settlement("Village", SettlementStage.VILLAGE, 1);
        data.add(camp);
        data.add(outpost);
        data.add(village);

        List<InfrastructureNeed> first = InfrastructureNeeds.evaluate(data, registry(), 8);
        List<InfrastructureNeed> second = InfrastructureNeeds.evaluate(data, registry(), 8);
        assertEquals(first, second);
        assertEquals(6, first.size());
        assertTrue(first.stream().anyMatch(need -> need.settlementId().equals(camp.id())
                && need.category() == InfrastructureCategory.ROAD
                && need.status() == NeedStatus.AVAILABLE));
        assertTrue(first.stream().anyMatch(need -> need.settlementId().equals(outpost.id())
                && need.category() == InfrastructureCategory.STORAGE));
        assertTrue(first.stream().anyMatch(need -> need.settlementId().equals(village.id())
                && need.category() == InfrastructureCategory.PRODUCTION));
    }

    @Test
    void existingRecordSuppressesTheNeed() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord settlement = settlement("Recorded", SettlementStage.OUTPOST, 1);
        data.add(settlement);
        data.addInfrastructureRecord(record(settlement, InfrastructureCategory.ROAD));

        InfrastructureNeed road = InfrastructureNeeds.find(
                InfrastructureNeeds.evaluate(data, registry(), 8), settlement.id(),
                InfrastructureCategory.ROAD).orElseThrow();
        assertEquals(NeedStatus.SATISFIED, road.status());
    }

    @Test
    void activeAndTerminalProjectsProduceDistinctStatuses() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord settlement = settlement("Projected", SettlementStage.OUTPOST, 1);
        data.add(settlement);
        data.addInfrastructureProject(project(settlement, InfrastructureCategory.ROAD,
                InfrastructureProjectStatus.PROPOSED));
        data.addInfrastructureProject(project(settlement, InfrastructureCategory.STORAGE,
                InfrastructureProjectStatus.FAILED));

        List<InfrastructureNeed> needs = InfrastructureNeeds.evaluate(data, registry(), 8);
        assertEquals(NeedStatus.PROJECT_ACTIVE, InfrastructureNeeds.find(needs, settlement.id(),
                InfrastructureCategory.ROAD).orElseThrow().status());
        assertEquals(NeedStatus.RETRY_REQUIRED, InfrastructureNeeds.find(needs, settlement.id(),
                InfrastructureCategory.STORAGE).orElseThrow().status());
    }

    @Test
    void missingDefinitionAndProjectCapAreVisible() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord settlement = settlement("Missing", SettlementStage.CAMP, 1);
        data.add(settlement);
        InfrastructureNeed missing = InfrastructureNeeds.find(
                InfrastructureNeeds.evaluate(data, InfrastructureRegistry.of(Map.of()), 8),
                settlement.id(), InfrastructureCategory.ROAD).orElseThrow();
        assertEquals(NeedStatus.MISSING_DEFINITION, missing.status());

        NewFrontiersWorldData cappedData = NewFrontiersWorldData.empty();
        SettlementRecord camp = settlement("Capped", SettlementStage.CAMP, 1);
        SettlementRecord other = settlement("Other", SettlementStage.CAMP, 1);
        cappedData.add(camp);
        cappedData.add(other);
        try {
            cappedData.addInfrastructureProject(project(other, InfrastructureCategory.ROAD,
                    InfrastructureProjectStatus.PROPOSED));
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        InfrastructureNeed capped = InfrastructureNeeds.find(
                InfrastructureNeeds.evaluate(cappedData, registry(), 1), camp.id(),
                InfrastructureCategory.ROAD).orElseThrow();
        assertEquals(NeedStatus.BLOCKED_PROJECT_CAP, capped.status());
    }
}

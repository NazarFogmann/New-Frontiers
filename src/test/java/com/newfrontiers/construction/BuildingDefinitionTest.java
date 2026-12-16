// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.settlement.SettlementStage;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

class BuildingDefinitionTest {
    private static final ResourceLocation HOUSE = id("newfrontiers:test_house");
    private static final ResourceLocation NORTH_AMERICAN = id("newfrontiers:north_american");
    private static final ResourceLocation SOUTH_AMERICAN = id("newfrontiers:south_american");
    private static final ResourceLocation NWU = id("newfrontiers:new_world_union");
    private static final ResourceLocation EASTERN_PACT = id("newfrontiers:eastern_pact");

    private static ResourceLocation id(String value) {
        return ResourceLocation.parse(value);
    }

    private static StructureBlueprint structure(String block) {
        return new StructureBlueprint(new Vec3i(1, 1, 1),
                List.of(new StructureBlueprint.Operation(0, 0, 0, 0, 0, 0, block, false)));
    }

    private static BuildingDefinition definition(
            Set<ResourceLocation> cultures, Set<ResourceLocation> blocs) {
        return new BuildingDefinition(HOUSE, "Test House", "desc", SettlementStage.CAMP,
                cultures, blocs, structure("minecraft:oak_planks"),
                Map.of(ItemResource.of(id("minecraft:oak_planks")), 1),
                BuildingCategory.HOUSING, PlacementPolicy.AIR_ONLY, "housing", true, false,
                null, "test", 1, 100);
    }

    @Test
    void blocOnlyCompatibilityAllowsAllMemberCultures() {
        BuildingDefinition definition = definition(Set.of(), Set.of(NWU));
        assertTrue(definition.isCompatible(NORTH_AMERICAN, NWU));
        assertTrue(definition.isCompatible(SOUTH_AMERICAN, NWU));
        assertFalse(definition.isCompatible(NORTH_AMERICAN, EASTERN_PACT));
    }

    @Test
    void cultureAndBlocCompatibilityBothMustMatch() {
        BuildingDefinition definition = definition(Set.of(SOUTH_AMERICAN), Set.of(NWU));
        assertTrue(definition.isCompatible(SOUTH_AMERICAN, NWU));
        assertFalse(definition.isCompatible(NORTH_AMERICAN, NWU));
    }

    @Test
    void emptyCompatibilityMeansUniversal() {
        BuildingDefinition definition = definition(Set.of(), Set.of());
        assertTrue(definition.isCompatible(NORTH_AMERICAN, EASTERN_PACT));
    }

    @Test
    void rejectsEmptyStructureAndInvalidMaterials() {
        assertThrows(IllegalArgumentException.class, () -> new BuildingDefinition(
                HOUSE, "Test", "", SettlementStage.CAMP, Set.of(), Set.of(),
                new StructureBlueprint(new Vec3i(1, 1, 1), List.of()),
                Map.of(), BuildingCategory.HOUSING, PlacementPolicy.AIR_ONLY, "", true, false,
                null, "", 1, 100));
        assertThrows(IllegalArgumentException.class, () -> new BuildingDefinition(
                HOUSE, "Test", "", SettlementStage.CAMP, Set.of(), Set.of(),
                structure("minecraft:oak_planks"),
                Map.of(ItemResource.of(id("minecraft:oak_planks")), 0),
                BuildingCategory.HOUSING, PlacementPolicy.AIR_ONLY, "", true, false,
                null, "", 1, 100));
    }

    @Test
    void maxStageBoundsPlanningEligibility() {
        BuildingDefinition shared = new BuildingDefinition(HOUSE, "Shared", "", SettlementStage.CAMP,
                Set.of(), Set.of(NWU), structure("minecraft:oak_planks"),
                Map.of(ItemResource.of(id("minecraft:oak_planks")), 1),
                BuildingCategory.HOUSING, PlacementPolicy.AIR_ONLY, "", false, false, null,
                "test", 1, 60, new BlockPos(0, 0, 0), List.of(), 1, 0, "residential",
                SettlementStage.VILLAGE);
        assertTrue(shared.isAvailableAt(SettlementStage.CAMP));
        assertTrue(shared.isAvailableAt(SettlementStage.VILLAGE));
        assertFalse(shared.isAvailableAt(SettlementStage.TOWN));
        assertThrows(IllegalArgumentException.class, () -> new BuildingDefinition(HOUSE, "Bad", "",
                SettlementStage.TOWN, Set.of(), Set.of(NWU), structure("minecraft:oak_planks"),
                Map.of(ItemResource.of(id("minecraft:oak_planks")), 1),
                BuildingCategory.HOUSING, PlacementPolicy.AIR_ONLY, "", false, false, null,
                "test", 1, 60, new BlockPos(0, 0, 0), List.of(), 1, 0, "residential",
                SettlementStage.VILLAGE));
    }

    @Test
    void farmSpecIsOptionalAndDetected() {
        BuildingDefinition plain = definition(Set.of(), Set.of());
        assertFalse(plain.isFarm());
        BuildingDefinition farm = new BuildingDefinition(HOUSE, "Farm", "", SettlementStage.VILLAGE,
                Set.of(), Set.of(), structure("minecraft:oak_planks"),
                Map.of(ItemResource.of(id("minecraft:oak_planks")), 1),
                BuildingCategory.AGRICULTURE, PlacementPolicy.AIR_ONLY, "farm", true, true,
                new BuildingDefinition.FarmSpec(BlockPos.ZERO, List.of(BlockPos.ZERO),
                        Set.of(id("create:millstone")), List.of(ItemResource.of(id("create:wheat_flour")))),
                "test", 1, 100);
        assertTrue(farm.isFarm());
        assertEquals(BlockPos.ZERO, farm.farmSpec().outputOffset());
    }
}

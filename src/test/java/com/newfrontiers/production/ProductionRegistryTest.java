// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.production;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.economy.ItemResource;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

class ProductionRegistryTest {
    private static ResourceLocation id(String value) {
        return ResourceLocation.parse(value);
    }

    private static Map<String, Long> outputs(ProductionDefinition definition) {
        Map<String, Long> result = new LinkedHashMap<>();
        for (ProductionDefinition.Output output : definition.outputs()) {
            result.put(output.item().itemId().toString(), output.perWorkerPerDay());
        }
        return result;
    }

    @Test
    void classpathLoadsNineDeterministicValidatedDefinitions() {
        ProductionRegistry first = ProductionRegistry.loadClasspath();
        ProductionRegistry second = ProductionRegistry.loadClasspath();
        assertTrue(first.diagnostics().stream()
                .noneMatch(d -> d.severity() == ProductionRegistry.DiagnosticSeverity.ERROR));
        assertEquals(9, first.definitions().size());
        assertEquals(first.definitions().stream().map(ProductionDefinition::id).toList(),
                second.definitions().stream().map(ProductionDefinition::id).toList());
        for (ProductionDefinition definition : first.definitions()) {
            assertFalse(definition.allowedBuildingIds().isEmpty());
            for (ResourceLocation building : definition.allowedBuildingIds()) {
                assertEquals("newfrontiers", building.getNamespace(),
                        "building contract ids must be in newfrontiers namespace: " + building);
            }
        }
    }

    @Test
    void definitionsMatchBuildingContractValues() {
        ProductionRegistry registry = ProductionRegistry.loadClasspath();
        ProductionDefinition sawmill = registry.get(id("newfrontiers:sawmill")).orElseThrow();
        assertEquals(Geography.FOREST, sawmill.geography());
        assertEquals(id("newfrontiers:lumberjack"), sawmill.professionId());
        assertEquals(4, sawmill.workplaceJobs());
        assertEquals(4, sawmill.dormitoryCapacity());
        assertEquals(512L, sawmill.storageCapacity());
        assertEquals(Map.of("minecraft:oak_log", 4L, "minecraft:spruce_log", 2L,
                "minecraft:oak_planks", 2L), outputs(sawmill));
        assertEquals(List.of(id("newfrontiers:sawmill_nwu"), id("newfrontiers:sawmill_european"),
                id("newfrontiers:sawmill_eastern")), sawmill.allowedBuildingIds());

        ProductionDefinition coal = registry.get(id("newfrontiers:coal_mine")).orElseThrow();
        assertEquals(Geography.MINING, coal.geography());
        assertEquals(id("newfrontiers:miner"), coal.professionId());
        assertEquals(SpecialRule.GEM_BYPRODUCTS, coal.specialRule());
        assertEquals(Map.of("minecraft:coal", 4L), outputs(coal));
        assertEquals(200, coal.gemLapisBasisPoints());
        assertEquals(100, coal.gemGoldBasisPoints());
        assertEquals(25, coal.gemDiamondBasisPoints());

        ProductionDefinition iron = registry.get(id("newfrontiers:iron_mine")).orElseThrow();
        assertEquals(SpecialRule.COPPER_BYPRODUCT, iron.specialRule());
        assertEquals(Map.of("minecraft:raw_iron", 4L), outputs(iron));
        assertEquals(100, iron.gemLapisBasisPoints());
        assertEquals(150, iron.gemGoldBasisPoints());
        assertEquals(50, iron.gemDiamondBasisPoints());

        ProductionDefinition lava = registry.get(id("newfrontiers:lava_lake")).orElseThrow();
        assertEquals(Geography.MINING, lava.geography());
        assertEquals(id("newfrontiers:miner"), lava.professionId());
        assertEquals(SpecialRule.NONE, lava.specialRule());
        assertEquals(Map.of("minecraft:coal", 4L), outputs(lava));
        assertEquals(3L, lava.multiplierNumerator());
        assertEquals(2L, lava.multiplierDenominator());
        assertTrue(lava.hasProductionMultiplier());
        assertEquals(4, lava.workplaceJobs());
        assertEquals(4, lava.dormitoryCapacity());
        assertEquals(512L, lava.storageCapacity());
        assertEquals(List.of(id("newfrontiers:lava_lake_nwu"), id("newfrontiers:lava_lake_european"),
                id("newfrontiers:lava_lake_eastern")), lava.allowedBuildingIds());
        assertTrue(registry.get(id("newfrontiers:fuel_site")).isEmpty());

        ProductionDefinition wheat = registry.get(id("newfrontiers:wheat_farm")).orElseThrow();
        assertEquals(Geography.FARMLAND, wheat.geography());
        assertEquals(id("newfrontiers:farmer"), wheat.professionId());
        assertEquals(Map.of("minecraft:wheat", 6L), outputs(wheat));
        assertEquals(4, wheat.workplaceJobs());
        assertEquals(512L, wheat.storageCapacity());

        ProductionDefinition dairy = registry.get(id("newfrontiers:dairy_farm")).orElseThrow();
        assertEquals(Geography.PASTURE, dairy.geography());
        assertEquals(id("newfrontiers:rancher"), dairy.professionId());
        assertEquals(Map.of("minecraft:milk_bucket", 3L), outputs(dairy));
        assertEquals(3, dairy.workplaceJobs());
        assertEquals(256L, dairy.storageCapacity());

        ProductionDefinition meat = registry.get(id("newfrontiers:meat_ranch")).orElseThrow();
        assertEquals(Geography.PASTURE, meat.geography());
        assertEquals(id("newfrontiers:rancher"), meat.professionId());
        assertEquals(Map.of("minecraft:beef", 2L, "minecraft:porkchop", 2L, "minecraft:chicken", 1L),
                outputs(meat));

        ProductionDefinition river = registry.get(id("newfrontiers:river_fishery")).orElseThrow();
        assertEquals(Geography.RIVER, river.geography());
        assertEquals(id("newfrontiers:fisher"), river.professionId());
        assertEquals(Map.of("minecraft:cod", 3L, "minecraft:salmon", 1L), outputs(river));
        assertEquals(3, river.workplaceJobs());
        assertEquals(256L, river.storageCapacity());

        ProductionDefinition ocean = registry.get(id("newfrontiers:ocean_fishery")).orElseThrow();
        assertEquals(Geography.OCEAN, ocean.geography());
        assertEquals(id("newfrontiers:fisher"), ocean.professionId());
        assertEquals(Map.of("minecraft:cod", 4L, "minecraft:salmon", 2L), outputs(ocean));
        assertEquals(4, ocean.workplaceJobs());
        assertEquals(384L, ocean.storageCapacity());

        List<String> suffixes = registry.definitions().stream()
                .flatMap(definition -> definition.allowedBuildingIds().stream())
                .map(building -> building.getPath().substring(building.getPath().lastIndexOf('_') + 1))
                .distinct().sorted().toList();
        assertEquals(List.of("eastern", "european", "nwu"), suffixes);
    }

    private static ProductionDefinition definition(String idValue, List<ProductionDefinition.Output> outputs,
            int jobs, int dorm, long storage, List<ResourceLocation> buildings, SpecialRule rule,
            int lapis, int gold, int diamond, long multNum, long multDenom) {
        return new ProductionDefinition(id(idValue), "Test", "test", Geography.FOREST,
                id("newfrontiers:lumberjack"), outputs, jobs, dorm, storage, buildings, rule,
                lapis, gold, diamond, multNum, multDenom);
    }

    @Test
    void invalidDefinitionsAreRejected() {
        List<ProductionDefinition.Output> one = List.of(
                new ProductionDefinition.Output(ItemResource.parse("minecraft:wheat"), 1L));
        List<ResourceLocation> buildings = List.of(id("newfrontiers:test_nwu"));
        assertThrows(IllegalArgumentException.class, () -> definition("newfrontiers:t", one, 0, 1, 10,
                buildings, SpecialRule.NONE, 0, 0, 0, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> definition("newfrontiers:t", one, 4, 3, 10,
                buildings, SpecialRule.NONE, 0, 0, 0, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> definition("newfrontiers:t", one, 1, 1, 0,
                buildings, SpecialRule.NONE, 0, 0, 0, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> definition("newfrontiers:t", one, 1, 1, 10,
                List.of(), SpecialRule.NONE, 0, 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> definition("newfrontiers:t", List.of(),
                1, 1, 10, buildings, SpecialRule.NONE, 0, 0, 0, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> definition("newfrontiers:t", one, 1, 1, 10,
                buildings, SpecialRule.GEM_BYPRODUCTS, 10_001, 0, 0, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> definition("newfrontiers:t", one, 1, 1, 10,
                buildings, SpecialRule.NONE, 100, 0, 0, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> definition("newfrontiers:t", one, 1, 1, 10,
                buildings, SpecialRule.NONE, 0, 0, 0, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> definition("newfrontiers:t", one, 1, 1, 10,
                buildings, SpecialRule.NONE, 0, 0, 0, 1, 0));
        assertThrows(IllegalArgumentException.class, () -> definition("newfrontiers:t",
                List.of(new ProductionDefinition.Output(ItemResource.parse("minecraft:wheat"), 1L),
                        new ProductionDefinition.Output(ItemResource.parse("minecraft:coal"), 1L)),
                1, 1, 10, buildings, SpecialRule.NONE, 0, 0, 0, 3, 2));
        assertThrows(IllegalArgumentException.class, () -> definition("newfrontiers:t",
                List.of(new ProductionDefinition.Output(ItemResource.parse("minecraft:wheat"), 1L),
                        new ProductionDefinition.Output(ItemResource.parse("minecraft:wheat"), 2L)),
                1, 1, 10, buildings, SpecialRule.NONE, 0, 0, 0, 1, 1));
    }

    @Test
    void registryRejectsCandidateWithErrorsAndKeepsPrevious() {
        ProductionRegistry previous = ProductionRegistry.current();
        try {
            ProductionRegistry valid = ProductionRegistry.of(Map.of(id("newfrontiers:test"),
                    definition("newfrontiers:test", List.of(new ProductionDefinition.Output(
                            ItemResource.parse("minecraft:wheat"), 1L)), 1, 1, 10,
                            List.of(id("newfrontiers:test_nwu")), SpecialRule.NONE, 0, 0, 0, 1, 1)));
            assertTrue(ProductionRegistry.install(valid));
            assertTrue(ProductionRegistry.current().get(id("newfrontiers:test")).isPresent());
            ProductionRegistry broken = ProductionRegistry.validate(Map.of(),
                    List.of(new ProductionRegistry.Diagnostic(
                            ProductionRegistry.DiagnosticSeverity.ERROR, "broken", "invalid")));
            assertFalse(ProductionRegistry.install(broken));
            assertTrue(ProductionRegistry.current().get(id("newfrontiers:test")).isPresent());
        } finally {
            ProductionRegistry.install(previous);
        }
        assertNotNull(ProductionRegistry.current());
    }
}

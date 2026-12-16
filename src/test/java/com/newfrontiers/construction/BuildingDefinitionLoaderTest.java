// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.politics.PoliticalDefinitionLoader;
import com.newfrontiers.politics.PoliticalRegistry;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class BuildingDefinitionLoaderTest {
    private static final ResourceLocation TEST_ID = id("newfrontiers:test_house");

    @BeforeAll
    static void installPoliticalRegistry() {
        Map<String, Map<ResourceLocation, Resource>> folders = new LinkedHashMap<>();
        Map<ResourceLocation, Resource> blocs = new LinkedHashMap<>();
        for (String name : new String[]{"new_world_union", "european_colonial_league", "eastern_pact"}) {
            blocs.put(id("newfrontiers:blocs/" + name + ".json"), resource("/data/newfrontiers/blocs/" + name + ".json"));
        }
        folders.put("blocs", blocs);
        Map<ResourceLocation, Resource> cultures = new LinkedHashMap<>();
        for (String name : new String[]{"north_american", "south_american", "european", "chinese", "soviet"}) {
            cultures.put(id("newfrontiers:cultures/" + name + ".json"),
                    resource("/data/newfrontiers/cultures/" + name + ".json"));
        }
        folders.put("cultures", cultures);
        Map<ResourceLocation, Resource> diplomacy = new LinkedHashMap<>();
        diplomacy.put(id("newfrontiers:diplomacy/defaults.json"), resource("/data/newfrontiers/diplomacy/defaults.json"));
        folders.put("diplomacy", diplomacy);
        PoliticalRegistry.install(PoliticalDefinitionLoader.load(manager(folders)));
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.parse(path);
    }

    private static Resource resource(String classpath) {
        return new Resource(null, () -> {
            InputStream stream = BuildingDefinitionLoaderTest.class.getResourceAsStream(classpath);
            if (stream == null) {
                throw new IllegalStateException("missing test resource " + classpath);
            }
            return stream;
        });
    }

    private static Resource jsonResource(String json) {
        return new Resource(null, () -> new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));
    }

    private static ResourceManager manager(Map<String, Map<ResourceLocation, Resource>> folders) {
        return (ResourceManager) Proxy.newProxyInstance(
                ResourceManager.class.getClassLoader(),
                new Class<?>[]{ResourceManager.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("listResources")) {
                        return folders.getOrDefault((String) args[0], Map.of());
                    }
                    return null;
                });
    }

    private static Map<String, Map<ResourceLocation, Resource>> shippedBuildings() {
        Map<String, Map<ResourceLocation, Resource>> folders = new LinkedHashMap<>();
        Map<ResourceLocation, Resource> buildings = new LinkedHashMap<>();
        for (String name : new String[]{"frontier_house", "nwu_frontier_farm", "european_estate_farm",
                "chinese_collective_farm", "soviet_collective_farm", "nwu_frontier_aggregate_mill",
                "nwu_frontier_clay_works", "gen_shared_port_warehouse"}) {
            buildings.put(id("newfrontiers:buildings/" + name + ".json"),
                    resource("/data/newfrontiers/buildings/" + name + ".json"));
        }
        folders.put("buildings", buildings);
        return folders;
    }

    private static Map<String, Map<ResourceLocation, Resource>> singleBuilding(String json) {
        Map<String, Map<ResourceLocation, Resource>> folders = new LinkedHashMap<>();
        folders.put("buildings", Map.of(id("newfrontiers:buildings/test.json"), jsonResource(json)));
        return folders;
    }

    private static String validJson() {
        return """
                {
                  "id": "newfrontiers:test_house",
                  "display_name": "Test House",
                  "category": "HOUSING",
                  "stage": "camp",
                  "structure": {"size": [1,1,1], "operations": [
                    {"from": [0,0,0], "to": [0,0,0], "block": "minecraft:oak_planks"}
                  ]}
                }
                """;
    }

    @Test
    void loadsShippedDefinitionsAndFarms() {
        BuildingRegistry registry = BuildingDefinitionLoader.load(manager(shippedBuildings()));
        assertFalse(registry.diagnostics().stream()
                .anyMatch(diagnostic -> diagnostic.severity() == BuildingRegistry.BuildingDiagnosticSeverity.ERROR));
        assertEquals(8, registry.definitions().size());
        assertTrue(registry.get(id("newfrontiers:nwu_frontier_farm")).orElseThrow().isFarm());
        assertEquals(1, registry.get(id("newfrontiers:nwu_frontier_farm")).orElseThrow()
                .farmSpec().expectedOutputs().size());
        BuildingDefinition aggregate = registry.get(id("newfrontiers:nwu_frontier_aggregate_mill")).orElseThrow();
        assertTrue(aggregate.isFarm() && aggregate.requiresCreate() && aggregate.unique());
        assertEquals("minecraft:gravel",
                aggregate.farmSpec().expectedOutputs().getFirst().itemId().toString());
        BuildingDefinition clay = registry.get(id("newfrontiers:nwu_frontier_clay_works")).orElseThrow();
        assertTrue(clay.isFarm() && clay.requiresCreate() && clay.unique());
        assertEquals("minecraft:clay_ball",
                clay.farmSpec().expectedOutputs().getFirst().itemId().toString());
        assertEquals(new BlockPos(5, 1, 0), aggregate.entranceOffset());
        assertEquals(new BlockPos(5, 1, 0), clay.entranceOffset());
        BuildingDefinition warehouse = registry.get(id("newfrontiers:gen_shared_port_warehouse")).orElseThrow();
        assertTrue(warehouse.isCentralWarehouse());
        assertEquals(16, warehouse.warehouseContainers().size());
    }

    @Test
    void loadsValidMinimalDefinition() {
        BuildingRegistry registry = BuildingDefinitionLoader.load(manager(singleBuilding(validJson())));
        assertTrue(registry.get(TEST_ID).isPresent());
        assertEquals(1, registry.get(TEST_ID).orElseThrow().materials().size());
    }

    @Test
    void rejectsMalformedJson() {
        BuildingRegistry registry = BuildingDefinitionLoader.load(manager(singleBuilding("{ not json")));
        assertTrue(registry.diagnostics().stream().anyMatch(diagnostic ->
                diagnostic.severity() == BuildingRegistry.BuildingDiagnosticSeverity.ERROR));
        assertTrue(registry.definitions().isEmpty());
    }

    @Test
    void rejectsUnknownCultureReference() {
        String json = validJson().replace("\"stage\": \"camp\",",
                "\"stage\": \"camp\", \"cultures\": [\"newfrontiers:martian\"],");
        BuildingRegistry registry = BuildingDefinitionLoader.load(manager(singleBuilding(json)));
        assertTrue(registry.diagnostics().stream().anyMatch(diagnostic ->
                diagnostic.severity() == BuildingRegistry.BuildingDiagnosticSeverity.ERROR
                        && diagnostic.message().contains("unknown culture")));
    }

    @Test
    void rejectsDeclaredMaterialsThatDoNotMatchStructure() {
        String json = validJson().replace("\"stage\": \"camp\",",
                "\"stage\": \"camp\", \"materials\": {\"minecraft:oak_planks\": 5},");
        BuildingRegistry registry = BuildingDefinitionLoader.load(manager(singleBuilding(json)));
        assertTrue(registry.diagnostics().stream().anyMatch(diagnostic ->
                diagnostic.message().contains("declared materials do not match")));
    }

    @Test
    void validSubsetFallbackKeepsParseableDefinitions() {
        BuildingRegistry valid = BuildingDefinitionLoader.load(manager(singleBuilding(validJson())));
        assertTrue(BuildingRegistry.install(valid));
        BuildingRegistry before = BuildingRegistry.current();

        Map<ResourceLocation, Resource> mixed = new LinkedHashMap<>();
        mixed.put(id("newfrontiers:buildings/good.json"), jsonResource(validJson()));
        mixed.put(id("newfrontiers:buildings/bad.json"), jsonResource("{ bad json"));
        Map<String, Map<ResourceLocation, Resource>> folders = new LinkedHashMap<>();
        folders.put("buildings", mixed);

        BuildingRegistry candidate = BuildingDefinitionLoader.load(manager(folders));
        assertFalse(BuildingRegistry.install(candidate));
        assertEquals(before, BuildingRegistry.current());
        assertEquals(1, candidate.withoutErrors().definitions().size());
    }

    private static String productionJson(String id, String expectedOutput, String requiredBlock, String outputOffset) {
        return """
                {
                  "id": "%s",
                  "display_name": "Test Production",
                  "category": "WORKSHOP",
                  "stage": "camp",
                  "unique": true,
                  "requires_create": true,
                  "structure": {"size": [1,1,1], "operations": [
                    {"from": [0,0,0], "to": [0,0,0], "block": "create:millstone"}
                  ]},
                  "farm": {
                    "output_offset": %s,
                    "kinetic_offsets": [[0,0,0]],
                    "required_blocks": ["%s"],
                    "expected_outputs": [%s],
                    "expected_inputs": ["minecraft:cobblestone"]
                  }
                }
                """.formatted(id, outputOffset, requiredBlock,
                expectedOutput == null ? "" : "\"" + expectedOutput + "\"");
    }

    @Test
    void rejectsDecorativeOrMalformedFarmMetadata() {
        String missingOutput = productionJson("newfrontiers:bad_farm_a", null, "create:millstone", "[0,0,0]");
        BuildingRegistry noOutputs = BuildingDefinitionLoader.load(manager(singleBuilding(missingOutput)));
        assertTrue(noOutputs.diagnostics().stream().anyMatch(diagnostic ->
                diagnostic.message().contains("expected_outputs must not be empty")));

        String missingBlock = productionJson("newfrontiers:bad_farm_b", "minecraft:gravel",
                "create:gearbox", "[0,0,0]");
        BuildingRegistry absentRequired = BuildingDefinitionLoader.load(manager(singleBuilding(missingBlock)));
        assertTrue(absentRequired.diagnostics().stream().anyMatch(diagnostic ->
                diagnostic.message().contains("required block create:gearbox is not present")));

        String outside = productionJson("newfrontiers:bad_farm_c", "minecraft:gravel",
                "create:millstone", "[1,0,0]");
        BuildingRegistry outsideOutput = BuildingDefinitionLoader.load(manager(singleBuilding(outside)));
        assertTrue(outsideOutput.diagnostics().stream().anyMatch(diagnostic ->
                diagnostic.message().contains("output_offset is outside structure bounds")));

        String missingInputs = productionJson("newfrontiers:bad_farm_d", "minecraft:gravel",
                "create:millstone", "[0,0,0]").replace("\"expected_inputs\": [\"minecraft:cobblestone\"]",
                "\"expected_inputs\": []");
        BuildingRegistry noInputs = BuildingDefinitionLoader.load(manager(singleBuilding(missingInputs)));
        assertTrue(noInputs.diagnostics().stream().anyMatch(diagnostic ->
                diagnostic.message().contains("expected_inputs must not be empty")));
    }

    @Test
    void rejectsSameProductionAssetUnderDifferentIds() {
        Map<ResourceLocation, Resource> buildings = new LinkedHashMap<>();
        buildings.put(id("newfrontiers:buildings/dup_a.json"), jsonResource(
                productionJson("newfrontiers:dup_mill_a", "minecraft:gravel", "create:millstone", "[0,0,0]")));
        buildings.put(id("newfrontiers:buildings/dup_b.json"), jsonResource(
                productionJson("newfrontiers:dup_mill_b", "minecraft:gravel", "create:millstone", "[0,0,0]")));
        Map<String, Map<ResourceLocation, Resource>> folders = new LinkedHashMap<>();
        folders.put("buildings", buildings);
        BuildingRegistry registry = BuildingDefinitionLoader.load(manager(folders));
        assertTrue(registry.diagnostics().stream().anyMatch(diagnostic ->
                diagnostic.message().contains("duplicate production structure asset")));
        assertEquals(1, registry.definitions().size());
    }

    @Test
    void duplicateIdIsRejectedAndPreviousRegistryRetained() {
        BuildingRegistry valid = BuildingDefinitionLoader.load(manager(singleBuilding(validJson())));
        assertTrue(BuildingRegistry.install(valid));
        BuildingRegistry before = BuildingRegistry.current();

        Map<ResourceLocation, Resource> duplicates = new LinkedHashMap<>();
        duplicates.put(id("newfrontiers:buildings/a.json"), jsonResource(validJson()));
        duplicates.put(id("newfrontiers:buildings/b.json"), jsonResource(validJson()));
        Map<String, Map<ResourceLocation, Resource>> folders = new LinkedHashMap<>();
        folders.put("buildings", duplicates);

        BuildingRegistry candidate = BuildingDefinitionLoader.load(manager(folders));
        assertTrue(candidate.diagnostics().stream().anyMatch(diagnostic ->
                diagnostic.message().contains("duplicate building definition")));
        assertFalse(BuildingRegistry.install(candidate));
        assertEquals(before, BuildingRegistry.current());
    }
}

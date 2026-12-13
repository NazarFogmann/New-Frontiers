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
                "chinese_collective_farm", "soviet_collective_farm"}) {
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
        assertEquals(5, registry.definitions().size());
        assertTrue(registry.get(id("newfrontiers:nwu_frontier_farm")).orElseThrow().isFarm());
        assertEquals(1, registry.get(id("newfrontiers:nwu_frontier_farm")).orElseThrow()
                .farmSpec().expectedOutputs().size());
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

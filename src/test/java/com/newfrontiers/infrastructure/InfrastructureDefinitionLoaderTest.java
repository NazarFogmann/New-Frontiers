// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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

class InfrastructureDefinitionLoaderTest {
    private static final ResourceLocation ROAD = id("newfrontiers:packed_road");
    private static final ResourceLocation STORAGE = id("newfrontiers:storage_depot");
    private static final ResourceLocation WORKSHOP = id("newfrontiers:workshop");

    @BeforeAll
    static void installPoliticalRegistry() {
        Map<String, Map<ResourceLocation, Resource>> folders = new LinkedHashMap<>();
        Map<ResourceLocation, Resource> blocs = new LinkedHashMap<>();
        for (String name : new String[]{"new_world_union", "european_colonial_league", "eastern_pact"}) {
            blocs.put(id("newfrontiers:blocs/" + name + ".json"),
                    resource("/data/newfrontiers/blocs/" + name + ".json"));
        }
        folders.put("blocs", blocs);
        Map<ResourceLocation, Resource> cultures = new LinkedHashMap<>();
        for (String name : new String[]{"north_american", "south_american", "european", "chinese", "soviet"}) {
            cultures.put(id("newfrontiers:cultures/" + name + ".json"),
                    resource("/data/newfrontiers/cultures/" + name + ".json"));
        }
        folders.put("cultures", cultures);
        Map<ResourceLocation, Resource> diplomacy = new LinkedHashMap<>();
        diplomacy.put(id("newfrontiers:diplomacy/defaults.json"),
                resource("/data/newfrontiers/diplomacy/defaults.json"));
        folders.put("diplomacy", diplomacy);
        PoliticalRegistry.install(PoliticalDefinitionLoader.load(manager(folders)));
    }

    private static ResourceLocation id(String value) {
        return ResourceLocation.parse(value);
    }

    private static Resource resource(String classpath) {
        return new Resource(null, () -> {
            InputStream stream = InfrastructureDefinitionLoaderTest.class.getResourceAsStream(classpath);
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

    private static Map<String, Map<ResourceLocation, Resource>> shipped() {
        Map<String, Map<ResourceLocation, Resource>> folders = new LinkedHashMap<>();
        Map<ResourceLocation, Resource> definitions = new LinkedHashMap<>();
        for (String name : new String[]{"packed_road", "storage_depot", "workshop"}) {
            definitions.put(id("newfrontiers:infrastructure/" + name + ".json"),
                    resource("/data/newfrontiers/infrastructure/" + name + ".json"));
        }
        folders.put("infrastructure", definitions);
        return folders;
    }

    private static Map<String, Map<ResourceLocation, Resource>> single(String json) {
        Map<String, Map<ResourceLocation, Resource>> folders = new LinkedHashMap<>();
        folders.put("infrastructure", Map.of(id("newfrontiers:infrastructure/test.json"), jsonResource(json)));
        return folders;
    }

    private static String validJson() {
        return """
                {
                  "id": "newfrontiers:test_road",
                  "display_name": "Test Road",
                  "category": "ROAD",
                  "stage": "camp",
                  "waypoint_category": "TRANSPORT_INTERCHANGE",
                  "waypoint_offsets": [[0,0,0],[0,0,1]],
                  "network_mode": "newfrontiers:road",
                  "network_cost": 2.0,
                  "structure": {"size": [1,1,2], "operations": [
                    {"from": [0,0,0], "to": [0,0,1], "block": "minecraft:gravel"}
                  ]}
                }
                """;
    }

    @Test
    void loadsShippedDefinitions() {
        InfrastructureRegistry registry = InfrastructureDefinitionLoader.load(manager(shipped()));
        assertFalse(registry.diagnostics().stream().anyMatch(diagnostic ->
                diagnostic.severity() == InfrastructureRegistry.DiagnosticSeverity.ERROR));
        assertEquals(3, registry.definitions().size());
        InfrastructureDefinition road = registry.get(ROAD).orElseThrow();
        assertEquals(InfrastructureCategory.ROAD, road.category());
        assertEquals(2, road.waypointOffsets().size());
        assertEquals(21, road.materials().values().stream().mapToInt(Integer::intValue).sum());
        assertTrue(road.requiresNetworkConnection());
        InfrastructureDefinition storage = registry.get(STORAGE).orElseThrow();
        assertNotNull(storage.containerOffset());
        assertEquals(1, storage.minWorkers());
        InfrastructureDefinition workshop = registry.get(WORKSHOP).orElseThrow();
        assertEquals(InfrastructureCategory.PRODUCTION, workshop.category());
        assertEquals(1, workshop.functionalOffsets().size());
    }

    @Test
    void loadsValidMinimalDefinition() {
        InfrastructureRegistry registry = InfrastructureDefinitionLoader.load(manager(single(validJson())));
        assertTrue(registry.get(id("newfrontiers:test_road")).isPresent());
    }

    @Test
    void rejectsMalformedJsonAndMissingFields() {
        InfrastructureRegistry malformed = InfrastructureDefinitionLoader.load(manager(single("{ bad")));
        assertTrue(malformed.diagnostics().stream().anyMatch(diagnostic ->
                diagnostic.severity() == InfrastructureRegistry.DiagnosticSeverity.ERROR));

        InfrastructureRegistry missing = InfrastructureDefinitionLoader.load(manager(single("""
                {"id":"newfrontiers:no_structure","display_name":"No","category":"ROAD",
                 "waypoint_category":"GENERIC","waypoint_offsets":[[0,0,0]],
                 "network_mode":"newfrontiers:road","network_cost":1.0}
                """)));
        assertTrue(missing.diagnostics().stream().anyMatch(diagnostic ->
                diagnostic.message().contains("structure object is required")));
    }

    @Test
    void rejectsUnknownCategoryAndCulture() {
        InfrastructureRegistry badCategory = InfrastructureDefinitionLoader.load(manager(single(
                validJson().replace("\"ROAD\"", "\"NOT_A_CATEGORY\""))));
        assertTrue(badCategory.diagnostics().stream().anyMatch(diagnostic ->
                diagnostic.message().contains("unknown infrastructure category")));

        InfrastructureRegistry badCulture = InfrastructureDefinitionLoader.load(manager(single(
                validJson().replace("\"stage\": \"camp\",",
                        "\"stage\": \"camp\", \"cultures\": [\"newfrontiers:martian\"],"))));
        assertTrue(badCulture.diagnostics().stream().anyMatch(diagnostic ->
                diagnostic.message().contains("unknown culture")));
    }

    @Test
    void rejectsUnsupportedRotationAndUpgrades() {
        InfrastructureRegistry rotation = InfrastructureDefinitionLoader.load(manager(single(
                validJson().replace("\"stage\": \"camp\",", "\"stage\": \"camp\", \"rotation\": \"ROTATE_90\","))));
        assertTrue(rotation.diagnostics().stream().anyMatch(diagnostic ->
                diagnostic.message().contains("fixed NONE rotation")));

        InfrastructureRegistry upgrades = InfrastructureDefinitionLoader.load(manager(single(
                validJson().replace("\"stage\": \"camp\",",
                        "\"stage\": \"camp\", \"upgrades\": [\"newfrontiers:extension\"],"))));
        assertTrue(upgrades.diagnostics().stream().anyMatch(diagnostic ->
                diagnostic.message().contains("upgrades are not implemented")));
    }

    @Test
    void rejectsDeclaredMaterialsThatDoNotMatchStructure() {
        InfrastructureRegistry registry = InfrastructureDefinitionLoader.load(manager(single(
                validJson().replace("\"stage\": \"camp\",",
                        "\"stage\": \"camp\", \"materials\": {\"minecraft:gravel\": 5},"))));
        assertTrue(registry.diagnostics().stream().anyMatch(diagnostic ->
                diagnostic.message().contains("declared materials do not match")));
    }

    @Test
    void rejectsStorageWithoutContainerAndRoadWithoutNetwork() {
        InfrastructureRegistry storage = InfrastructureDefinitionLoader.load(manager(single("""
                {"id":"newfrontiers:bad_storage","display_name":"Bad","category":"STORAGE",
                 "waypoint_category":"STORAGE","waypoint_offsets":[[0,0,0]],
                 "structure":{"size":[1,1,1],"operations":[
                   {"from":[0,0,0],"to":[0,0,0],"block":"minecraft:barrel"}]}}
                """)));
        assertTrue(storage.diagnostics().stream().anyMatch(diagnostic ->
                diagnostic.message().contains("container offset")));

        InfrastructureRegistry road = InfrastructureDefinitionLoader.load(manager(single("""
                {"id":"newfrontiers:bad_road","display_name":"Bad","category":"ROAD",
                 "waypoint_category":"GENERIC","waypoint_offsets":[[0,0,0],[0,0,1]],
                 "structure":{"size":[1,1,2],"operations":[
                   {"from":[0,0,0],"to":[0,0,1],"block":"minecraft:gravel"}]}}
                """)));
        assertTrue(road.diagnostics().stream().anyMatch(diagnostic ->
                diagnostic.message().contains("network mode")));
    }

    @Test
    void duplicateDefinitionsAreRejectedAndPreviousRegistryRetained() {
        InfrastructureRegistry valid = InfrastructureDefinitionLoader.load(manager(single(validJson())));
        assertTrue(InfrastructureRegistry.install(valid));
        InfrastructureRegistry before = InfrastructureRegistry.current();

        Map<ResourceLocation, Resource> duplicateResources = new LinkedHashMap<>();
        duplicateResources.put(id("newfrontiers:infrastructure/a.json"), jsonResource(validJson()));
        duplicateResources.put(id("newfrontiers:infrastructure/b.json"), jsonResource(validJson()));
        Map<String, Map<ResourceLocation, Resource>> folders = new LinkedHashMap<>();
        folders.put("infrastructure", duplicateResources);
        InfrastructureRegistry candidate = InfrastructureDefinitionLoader.load(manager(folders));

        assertTrue(candidate.diagnostics().stream().anyMatch(diagnostic ->
                diagnostic.message().contains("duplicate infrastructure definition")));
        assertFalse(InfrastructureRegistry.install(candidate));
        assertEquals(before, InfrastructureRegistry.current());
    }
}

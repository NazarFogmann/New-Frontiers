// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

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
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class Generation23AssetsTest {
    private static final String[] ALL_BUILDINGS = {
        "artisan_workshop", "chinese_collective_farm", "civic_hall", "european_estate_farm",
        "frontier_cottage", "frontier_house", "garrison_barracks", "gen_shared_port_warehouse",
        "market_stall", "mine_coal_industrial", "mine_coal_preindustrial", "mine_iron_industrial",
        "mine_iron_preindustrial", "nwu_frontier_aggregate_mill", "nwu_frontier_clay_works",
        "nwu_frontier_farm", "nwu_frontier_flint_works", "nwu_frontier_sand_mill",
        "nwu_frontier_terracotta_mill", "observation_tower_industrial",
        "observation_tower_preindustrial", "outpost_industrial", "outpost_preindustrial",
        "settlement_warehouse", "soviet_collective_farm", "terrain_works"
    };

    @BeforeAll
    static void installPoliticalRegistry() {
        Map<String, Map<ResourceLocation, Resource>> folders = new LinkedHashMap<>();
        Map<ResourceLocation, Resource> blocs = new LinkedHashMap<>();
        for (String name : new String[]{"new_world_union", "european_colonial_league", "eastern_pact"}) {
            blocs.put(ResourceLocation.parse("newfrontiers:blocs/" + name + ".json"),
                    resource("/data/newfrontiers/blocs/" + name + ".json"));
        }
        folders.put("blocs", blocs);
        Map<ResourceLocation, Resource> cultures = new LinkedHashMap<>();
        for (String name : new String[]{"north_american", "south_american", "european", "chinese", "soviet"}) {
            cultures.put(ResourceLocation.parse("newfrontiers:cultures/" + name + ".json"),
                    resource("/data/newfrontiers/cultures/" + name + ".json"));
        }
        folders.put("cultures", cultures);
        Map<ResourceLocation, Resource> diplomacy = new LinkedHashMap<>();
        diplomacy.put(ResourceLocation.parse("newfrontiers:diplomacy/defaults.json"),
                resource("/data/newfrontiers/diplomacy/defaults.json"));
        folders.put("diplomacy", diplomacy);
        PoliticalRegistry.install(PoliticalDefinitionLoader.load(manager(folders)));
    }

    private static Resource resource(String classpath) {
        return new Resource(null, () -> {
            InputStream stream = Generation23AssetsTest.class.getResourceAsStream(classpath);
            if (stream == null) throw new IllegalStateException("missing resource " + classpath);
            return stream;
        });
    }

    private static Resource jsonResource(String json) {
        return new Resource(null, () -> new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));
    }

    private static ResourceManager manager(Map<String, Map<ResourceLocation, Resource>> folders) {
        return (ResourceManager) Proxy.newProxyInstance(ResourceManager.class.getClassLoader(),
                new Class<?>[]{ResourceManager.class}, (proxy, method, args) -> {
                    if (method.getName().equals("listResources")) {
                        return folders.getOrDefault((String) args[0], Map.of());
                    }
                    return null;
                });
    }

    private static BuildingRegistry allShipped() {
        Map<String, Map<ResourceLocation, Resource>> folders = new LinkedHashMap<>();
        Map<ResourceLocation, Resource> buildings = new LinkedHashMap<>();
        for (String name : ALL_BUILDINGS) {
            buildings.put(ResourceLocation.parse("newfrontiers:buildings/" + name + ".json"),
                    resource("/data/newfrontiers/buildings/" + name + ".json"));
        }
        folders.put("buildings", buildings);
        BuildingRegistry registry = BuildingDefinitionLoader.load(manager(folders));
        assertFalse(registry.diagnostics().stream()
                .anyMatch(d -> d.severity() == BuildingRegistry.BuildingDiagnosticSeverity.ERROR));
        return registry;
    }

    private static Map<String, String> blocksById(BuildingDefinition def) {
        Map<String, String> blocks = new HashMap<>();
        for (StructureBlueprint.BlockPlacement p : def.structure().blocks()) {
            blocks.put(p.x() + "|" + p.y() + "|" + p.z(), p.blockState());
        }
        return blocks;
    }

    private static BuildingDefinition require(BuildingRegistry registry, String id) {
        return registry.get(ResourceLocation.parse("newfrontiers:" + id)).orElseThrow();
    }

    @Test
    void allShippedDefinitionsLoadAndNewProductionHasExplicitAccounting() {
        BuildingRegistry registry = allShipped();
        assertEquals(ALL_BUILDINGS.length, registry.definitions().size());
        var newIds = new String[]{"nwu_frontier_flint_works", "nwu_frontier_sand_mill",
                "nwu_frontier_terracotta_mill"};
        var expectedInputs = new String[]{"minecraft:gravel", "minecraft:sandstone", "minecraft:terracotta"};
        var expectedOutputs = new String[]{"minecraft:flint", "minecraft:sand", "minecraft:red_sand"};
        int productionCount = 0;
        for (BuildingDefinition def : registry.definitions()) {
            if (!def.requiresCreate()) continue;
            productionCount++;
            assertNotNull(def.farmSpec());
            assertFalse(def.farmSpec().expectedInputs().isEmpty(), def.id() + " inputs missing");
            assertFalse(def.farmSpec().expectedOutputs().isEmpty(), def.id() + " outputs missing");
        }
        assertTrue(productionCount >= 9);
        for (int i = 0; i < newIds.length; i++) {
            BuildingDefinition def = require(registry, newIds[i]);
            assertTrue(def.requiresCreate() && def.unique() && def.isFarm());
            assertEquals(expectedInputs[i], def.farmSpec().expectedInputs().getFirst().itemId().toString());
            assertEquals(expectedOutputs[i], def.farmSpec().expectedOutputs().getFirst().itemId().toString());
            assertTrue(def.farmSpec().requiredBlocks().contains(ResourceLocation.parse("create:millstone")));
            assertTrue(def.farmSpec().requiredBlocks().contains(ResourceLocation.parse("create:water_wheel")));
            assertNotNull(def.farmSpec().waterSourceOffset());
        }
    }

    @Test
    void fourMinePresetsDifferByResourceAndEraWithoutFabricatedOreBlocks() {
        BuildingRegistry registry = allShipped();
        String[] ids = {"mine_iron_preindustrial", "mine_iron_industrial",
                "mine_coal_preindustrial", "mine_coal_industrial"};
        String[] resources = {"iron", "iron", "coal", "coal"};
        String[] eras = {"preindustrial", "industrial", "preindustrial", "industrial"};
        java.util.Set<String> signatures = new java.util.HashSet<>();
        for (int i = 0; i < ids.length; i++) {
            BuildingDefinition def = require(registry, ids[i]);
            assertTrue(def.isMine(), ids[i]);
            assertEquals(resources[i], def.mineResource());
            assertEquals(eras[i], def.presetEra());
            assertTrue(def.entranceOffset() != null);
            StringBuilder sig = new StringBuilder();
            for (var block : def.structure().blocks()) {
                String id = StructureBlueprint.itemIdFor(block.blockState());
                assertFalse(id.equals("minecraft:iron_ore") || id.equals("minecraft:deepslate_iron_ore")
                        || id.equals("minecraft:coal_ore") || id.equals("minecraft:deepslate_coal_ore"),
                        ids[i] + " must not fabricate ore deposits");
                sig.append(block.x()).append(',').append(block.y()).append(',').append(block.z())
                        .append('=').append(block.blockState()).append('|');
            }
            assertTrue(signatures.add(sig.toString()), ids[i] + " must be structurally distinct");
            assertTrue(def.purpose().contains("no_extraction"));
        }
        // Iron/coal and pre-industrial/industrial guards must reject unknown fixed roles.
        String badRole = """
                {"id":"newfrontiers:bad_mine","display_name":"Bad Mine","category":"WORKSHOP",
                 "stage":"camp","role":"mine_iron_medieval","structure":{"size":[1,1,1],
                 "operations":[{"from":[0,0,0],"to":[0,0,0],"block":"minecraft:stone"}]}}
                """;
        Map<String, Map<ResourceLocation, Resource>> folders = Map.of("buildings",
                Map.of(ResourceLocation.parse("newfrontiers:buildings/bad.json"), jsonResource(badRole)));
        BuildingRegistry bad = BuildingDefinitionLoader.load(manager(folders));
        assertTrue(bad.definitions().isEmpty());
        assertTrue(bad.diagnostics().stream().anyMatch(d -> d.message().contains("unknown mine preset role")));
    }

    private static void assertUsableEntrance(BuildingDefinition def) {
        Map<String, String> blocks = blocksById(def);
        BlockPos e = def.entranceOffset();
        String door = blocks.get(e.getX() + "|" + e.getY() + "|" + e.getZ());
        assertNotNull(door, def.id() + " entrance must be an explicit structure cell");
        assertTrue(door.contains("air"), def.id() + " entrance must be open air: " + door);
        String head = blocks.get(e.getX() + "|" + (e.getY() + 1) + "|" + e.getZ());
        assertTrue(head != null && head.contains("air"), def.id() + " door headroom must be open");
    }

    @Test
    void twoObservationTowersHaveUsableAccessibleObservationPlatforms() {
        BuildingRegistry registry = allShipped();
        String[] ids = {"observation_tower_preindustrial", "observation_tower_industrial"};
        String[] eras = {"preindustrial", "industrial"};
        for (int i = 0; i < ids.length; i++) {
            BuildingDefinition def = require(registry, ids[i]);
            assertTrue(def.isObservationTower());
            assertEquals(eras[i], def.presetEra());
            assertUsableEntrance(def);
            Map<String, String> blocks = blocksById(def);
            int ladderMinY = Integer.MAX_VALUE, ladderMaxY = Integer.MIN_VALUE;
            int ladderX = -1, ladderZ = -1;
            for (var e : blocks.entrySet()) {
                if (!e.getValue().contains("minecraft:ladder")) continue;
                String[] p = e.getKey().split("\\|");
                int x = Integer.parseInt(p[0]), y = Integer.parseInt(p[1]), z = Integer.parseInt(p[2]);
                if (ladderX < 0) { ladderX = x; ladderZ = z; }
                assertEquals(ladderX, x);
                assertEquals(ladderZ, z);
                ladderMinY = Math.min(ladderMinY, y);
                ladderMaxY = Math.max(ladderMaxY, y);
            }
            assertEquals(1, ladderMinY, ids[i] + " ladder must start at floor level");
            for (int y = ladderMinY; y <= ladderMaxY; y++) {
                assertTrue(blocks.get(ladderX + "|" + y + "|" + ladderZ).contains("ladder"),
                        ids[i] + " ladder column discontinuous at y=" + y);
                String backing = blocks.get(ladderX + "|" + y + "|" + (ladderZ + 1));
                assertNotNull(backing, ids[i] + " ladder needs solid wall backing at y=" + y);
                assertFalse(backing.contains("air") || backing.contains("ladder") || backing.contains("glass"),
                        ids[i] + " ladder backing must be solid at y=" + y);
            }
            // A railed open platform exists at the top and has a real floor around the ladder hatch.
            String topLadder = blocks.get(ladderX + "|" + ladderMaxY + "|" + ladderZ);
            assertTrue(topLadder.contains("ladder"));
            int platformY = ladderMaxY;
            long railCount = blocks.entrySet().stream()
                    .filter(e -> e.getValue().contains("fence") || e.getValue().contains("iron_bars"))
                    .filter(e -> Integer.parseInt(e.getKey().split("\\|")[1]) == platformY + 1)
                    .count();
            assertTrue(railCount >= 8, ids[i] + " platform needs railing");
            long solidFloor = blocks.entrySet().stream()
                    .filter(e -> Integer.parseInt(e.getKey().split("\\|")[1]) == platformY)
                    .filter(e -> !e.getValue().contains("ladder") && !e.getValue().contains("air"))
                    .count();
            assertTrue(solidFloor >= 20, ids[i] + " platform floor too small/missing");
        }
    }

    @Test
    void twoOutpostsHaveGateDefensivePerimeterStorageSleepingAndWatchPlatform() {
        BuildingRegistry registry = allShipped();
        String[] ids = {"outpost_preindustrial", "outpost_industrial"};
        String[] eras = {"preindustrial", "industrial"};
        for (int i = 0; i < ids.length; i++) {
            BuildingDefinition def = require(registry, ids[i]);
            assertTrue(def.isOutpost());
            assertEquals(eras[i], def.presetEra());
            assertUsableEntrance(def);
            Map<String, String> blocks = blocksById(def);
            assertTrue(blocks.values().stream().anyMatch(b -> b.contains("minecraft:chest")), ids[i] + " storage missing");
            long bedParts = blocks.values().stream().filter(b -> b.contains("minecraft:red_bed")).count();
            assertTrue(bedParts >= 2, ids[i] + " sleeping facility missing");
            long ladderBlocks = blocks.values().stream().filter(b -> b.contains("minecraft:ladder")).count();
            assertTrue(ladderBlocks >= 2, ids[i] + " watch platform ladder access missing");
            long rails = blocks.values().stream()
                    .filter(b -> b.contains("fence") || b.contains("iron_bars")).count();
            assertTrue(rails >= 8, ids[i] + " defensive railing missing");
            long wallBlocks = blocks.values().stream()
                    .filter(b -> b.contains("oak_log") || b.contains("stone_bricks")
                            || b.contains("polished_andesite") || b.contains("iron_block"))
                    .count();
            assertTrue(wallBlocks >= 20, ids[i] + " defensive perimeter missing");
            assertTrue(def.entranceOffset().getZ() == 0);
        }
    }
}

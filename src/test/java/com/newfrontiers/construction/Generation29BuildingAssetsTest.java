// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.politics.PoliticalDefinitionLoader;
import com.newfrontiers.politics.PoliticalRegistry;
import com.newfrontiers.settlement.SettlementStage;
import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class Generation29BuildingAssetsTest {
    private static final List<String> FAMILIES = List.of(
            "sawmill", "coal_mine", "iron_mine", "fuel_site", "wheat_farm", "dairy_farm",
            "meat_ranch", "river_fishery", "ocean_fishery", "worker_dormitory");
    private static final List<String> VARIANTS = List.of("nwu", "european", "eastern");
    private static final List<String> EXISTING = List.of(
            "artisan_workshop", "chinese_collective_farm", "civic_hall", "european_estate_farm",
            "frontier_cottage", "frontier_house", "garrison_barracks", "gen_shared_port_warehouse",
            "market_stall", "mine_coal_industrial", "mine_coal_preindustrial",
            "mine_iron_industrial", "mine_iron_preindustrial", "nwu_frontier_aggregate_mill",
            "nwu_frontier_clay_works", "nwu_frontier_farm", "nwu_frontier_flint_works",
            "nwu_frontier_sand_mill", "nwu_frontier_terracotta_mill", "observation_tower_industrial",
            "observation_tower_preindustrial", "outpost_industrial", "outpost_preindustrial",
            "settlement_warehouse", "soviet_collective_farm", "terrain_works");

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
            InputStream stream = Generation29BuildingAssetsTest.class.getResourceAsStream(classpath);
            if (stream == null) {
                throw new IllegalStateException("missing test resource " + classpath);
            }
            return stream;
        });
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

    private static BuildingRegistry loadAllShippedBuildings() {
        List<String> names = new ArrayList<>(EXISTING);
        for (String family : FAMILIES) {
            for (String variant : VARIANTS) {
                names.add(family + "_" + variant);
            }
        }
        Map<ResourceLocation, Resource> buildings = new LinkedHashMap<>();
        for (String name : names) {
            buildings.put(id("newfrontiers:buildings/" + name + ".json"),
                    resource("/data/newfrontiers/buildings/" + name + ".json"));
        }
        Map<String, Map<ResourceLocation, Resource>> folders = new LinkedHashMap<>();
        folders.put("buildings", buildings);
        return BuildingDefinitionLoader.load(manager(folders));
    }

    private static int expectedJobs(String family) {
        return switch (family) {
            case "sawmill", "coal_mine", "iron_mine", "wheat_farm", "ocean_fishery" -> 4;
            case "dairy_farm", "meat_ranch", "river_fishery" -> 3;
            case "fuel_site" -> 2;
            case "worker_dormitory" -> 0;
            default -> throw new IllegalArgumentException("unknown family " + family);
        };
    }

    private static int expectedCapacity(String family) {
        return "worker_dormitory".equals(family) ? 4 : expectedJobs(family);
    }

    private static BuildingCategory expectedCategory(String family) {
        return switch (family) {
            case "sawmill", "coal_mine", "iron_mine" -> BuildingCategory.WORKSHOP;
            case "fuel_site" -> BuildingCategory.INFRASTRUCTURE;
            case "wheat_farm", "dairy_farm", "meat_ranch" -> BuildingCategory.AGRICULTURE;
            case "river_fishery", "ocean_fishery" -> BuildingCategory.FOOD_PRODUCTION;
            case "worker_dormitory" -> BuildingCategory.HOUSING;
            default -> throw new IllegalArgumentException("unknown family " + family);
        };
    }

    private static Set<ResourceLocation> expectedCultures(String variant) {
        return switch (variant) {
            case "nwu" -> Set.of(id("newfrontiers:north_american"), id("newfrontiers:south_american"));
            case "european" -> Set.of(id("newfrontiers:european"));
            case "eastern" -> Set.of(id("newfrontiers:soviet"), id("newfrontiers:chinese"));
            default -> throw new IllegalArgumentException("unknown variant " + variant);
        };
    }

    private static ResourceLocation expectedBloc(String variant) {
        return switch (variant) {
            case "nwu" -> id("newfrontiers:new_world_union");
            case "european" -> id("newfrontiers:european_colonial_league");
            case "eastern" -> id("newfrontiers:eastern_pact");
            default -> throw new IllegalArgumentException("unknown variant " + variant);
        };
    }

    private static Map<BlockPos, String> blockStates(BuildingDefinition definition) {
        Map<BlockPos, String> states = new LinkedHashMap<>();
        for (StructureBlueprint.BlockPlacement block : definition.structure().blocks()) {
            states.put(new BlockPos(block.x(), block.y(), block.z()), block.blockState());
        }
        return states;
    }

    private static boolean inside(BlockPos pos, Vec3i size) {
        return pos.getX() >= 0 && pos.getY() >= 0 && pos.getZ() >= 0
                && pos.getX() < size.getX() && pos.getY() < size.getY() && pos.getZ() < size.getZ();
    }

    private static String structureSignature(BuildingDefinition definition) {
        Vec3i size = definition.structure().size();
        StringBuilder signature = new StringBuilder();
        signature.append(size.getX()).append('x').append(size.getY()).append('x').append(size.getZ());
        for (StructureBlueprint.BlockPlacement block : definition.structure().blocks()) {
            signature.append('|').append(block.x()).append(',').append(block.y()).append(',')
                    .append(block.z()).append('=').append(block.blockState());
        }
        return signature.toString();
    }

    @Test
    void loadsAllGeneration29AssetsAndPreservesExistingCatalogue() {
        BuildingRegistry registry = loadAllShippedBuildings();
        assertFalse(registry.diagnostics().stream()
                .anyMatch(diagnostic -> diagnostic.severity() == BuildingRegistry.BuildingDiagnosticSeverity.ERROR),
                () -> registry.diagnostics().toString());
        assertEquals(56, registry.definitions().size());
        for (String name : EXISTING) {
            assertTrue(registry.get(id("newfrontiers:" + name)).isPresent(), "missing existing building " + name);
        }
        for (String family : FAMILIES) {
            for (String variant : VARIANTS) {
                String assetId = family + "_" + variant;
                assertTrue(registry.get(id("newfrontiers:" + assetId)).isPresent(), "missing " + assetId);
            }
        }
    }

    @Test
    void generation29AssetsDeclareExpectedCultureCapacityAndPlacementMetadata() {
        BuildingRegistry registry = loadAllShippedBuildings();
        for (String family : FAMILIES) {
            for (String variant : VARIANTS) {
                String assetId = family + "_" + variant;
                BuildingDefinition definition = registry.get(id("newfrontiers:" + assetId)).orElseThrow();
                assertEquals(SettlementStage.OUTPOST, definition.requiredStage(), assetId);
                assertEquals(PlacementPolicy.AIR_ONLY, definition.placementPolicy(), assetId);
                assertEquals(expectedCategory(family), definition.category(), assetId);
                assertFalse(definition.unique(), assetId + " must not be unique");
                assertFalse(definition.requiresCreate(), assetId + " must not require Create");
                assertFalse(definition.isFarm(), assetId + " must not declare farm metadata");
                assertEquals(expectedJobs(family), definition.workplaceJobs(), assetId);
                assertEquals(expectedCapacity(family), definition.residentialCapacity(), assetId);
                assertEquals(expectedCultures(variant), definition.compatibleCultures(), assetId);
                assertEquals(Set.of(expectedBloc(variant)), definition.compatibleBlocs(), assetId);
                assertFalse(definition.displayName().isBlank(), assetId);
                assertFalse(definition.description().isBlank(), assetId);
                assertTrue(definition.source().contains("CC-BY-SA-4.0"), assetId + " source license marker");
            }
        }
    }

    @Test
    void generation29AssetsHaveValidEntrancesFunctionalOffsetsBedsAndStorage() {
        BuildingRegistry registry = loadAllShippedBuildings();
        for (String family : FAMILIES) {
            for (String variant : VARIANTS) {
                String assetId = family + "_" + variant;
                BuildingDefinition definition = registry.get(id("newfrontiers:" + assetId)).orElseThrow();
                Vec3i size = definition.structure().size();
                assertTrue(size.getX() >= 7 && size.getX() <= 13, assetId + " width");
                assertTrue(size.getY() >= 5 && size.getY() <= 9, assetId + " height");
                assertTrue(size.getZ() >= 7 && size.getZ() <= 13, assetId + " depth");
                Map<BlockPos, String> states = blockStates(definition);

                BlockPos entrance = definition.entranceOffset();
                assertNotNull(entrance, assetId + " entrance");
                assertTrue(inside(entrance, size), assetId + " entrance outside structure");
                assertEquals(1, entrance.getY(), assetId + " entrance must be ground-level");
                String entranceState = states.get(entrance);
                assertNotNull(entranceState, assetId + " entrance has no block");
                assertTrue(StructureBlueprint.isAirState(StructureBlueprint.itemIdFor(entranceState)),
                        assetId + " entrance must be an open doorway");

                assertFalse(definition.functionalOffsets().isEmpty(), assetId + " functional offsets required");
                for (BlockPos offset : definition.functionalOffsets()) {
                    assertTrue(inside(offset, size), assetId + " functional offset outside structure: " + offset);
                    String state = states.get(offset);
                    assertNotNull(state, assetId + " functional offset points at empty space: " + offset);
                    String itemId = StructureBlueprint.itemIdFor(state);
                    assertFalse(StructureBlueprint.isAirState(itemId) || StructureBlueprint.isFluidState(itemId),
                            assetId + " functional offset points at air/fluid: " + offset);
                }

                long bedHeads = states.values().stream()
                        .filter(state -> StructureBlueprint.itemIdFor(state).endsWith("_bed"))
                        .filter(state -> state.contains("part=head"))
                        .count();
                long bedFeet = states.values().stream()
                        .filter(state -> StructureBlueprint.itemIdFor(state).endsWith("_bed"))
                        .filter(state -> state.contains("part=foot"))
                        .count();
                assertTrue(bedHeads >= definition.residentialCapacity(),
                        assetId + " has fewer bed head blocks than residential capacity");
                assertTrue(bedFeet >= definition.residentialCapacity(),
                        assetId + " has fewer bed foot blocks than residential capacity");
                assertEquals(bedHeads, bedFeet, assetId + " bed pairs must be complete");

                long chests = states.values().stream()
                        .filter(state -> StructureBlueprint.itemIdFor(state).equals("minecraft:chest"))
                        .count();
                assertTrue(chests >= 1, assetId + " must include storage chests");
            }
        }
    }

    @Test
    void generation29StructuresAreDistinctFromEachOtherAndExistingAssets() {
        BuildingRegistry registry = loadAllShippedBuildings();
        Map<String, ResourceLocation> seen = new LinkedHashMap<>();
        for (BuildingDefinition definition : registry.definitions()) {
            String signature = structureSignature(definition);
            ResourceLocation previous = seen.putIfAbsent(signature, definition.id());
            assertTrue(previous == null, () -> "duplicate structure asset "
                    + definition.id() + " duplicates " + previous);
        }
        assertEquals(56, seen.size());
        assertEquals(56, registry.definitions().size());
    }
}

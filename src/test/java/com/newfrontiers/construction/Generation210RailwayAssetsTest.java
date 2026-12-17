// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.politics.PoliticalDefinitionLoader;
import com.newfrontiers.politics.PoliticalRegistry;
import java.io.InputStream;
import java.lang.reflect.Proxy;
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

/** Generation 2.10 railway maintenance depot and security post asset validation. */
class Generation210RailwayAssetsTest {
    private static final List<String> VARIANTS = List.of("nwu", "european", "eastern");
    private static final List<String> FAMILIES = List.of("railway_maintenance_depot", "railway_security_post");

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
            InputStream stream = Generation210RailwayAssetsTest.class.getResourceAsStream(classpath);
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

    private static BuildingRegistry loadNewBuildings() {
        Map<ResourceLocation, Resource> buildings = new LinkedHashMap<>();
        for (String family : FAMILIES) {
            for (String variant : VARIANTS) {
                String name = family + "_" + variant;
                buildings.put(id("newfrontiers:buildings/" + name + ".json"),
                        resource("/data/newfrontiers/buildings/" + name + ".json"));
            }
        }
        Map<String, Map<ResourceLocation, Resource>> folders = new LinkedHashMap<>();
        folders.put("buildings", buildings);
        return BuildingDefinitionLoader.load(manager(folders));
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

    private static String signature(BuildingDefinition definition) {
        Vec3i size = definition.structure().size();
        StringBuilder text = new StringBuilder().append(size.getX()).append('x').append(size.getY())
                .append('x').append(size.getZ());
        for (StructureBlueprint.BlockPlacement block : definition.structure().blocks()) {
            text.append('|').append(block.x()).append(',').append(block.y()).append(',')
                    .append(block.z()).append('=').append(block.blockState());
        }
        return text.toString();
    }

    @Test
    void loadsSixDistinctRailwayFacilityAssetsWithValidMetadata() {
        BuildingRegistry registry = loadNewBuildings();
        assertFalse(registry.diagnostics().stream()
                .anyMatch(diagnostic -> diagnostic.severity() == BuildingRegistry.BuildingDiagnosticSeverity.ERROR),
                () -> registry.diagnostics().toString());
        assertEquals(6, registry.definitions().size());
        Map<String, ResourceLocation> signatures = new LinkedHashMap<>();
        for (String family : FAMILIES) {
            for (String variant : VARIANTS) {
                String name = family + "_" + variant;
                BuildingDefinition def = registry.get(id("newfrontiers:" + name)).orElseThrow();
                assertEquals(family.equals("railway_security_post")
                        ? BuildingCategory.MILITARY : BuildingCategory.WORKSHOP, def.category(), name);
                assertEquals(family.equals("railway_security_post") ? "railway_security" : "railway_maintenance",
                        def.purpose(), name);
                assertEquals(PlacementPolicy.AIR_ONLY, def.placementPolicy(), name);
                assertEquals(2, def.workplaceJobs(), name);
                assertEquals(0, def.residentialCapacity(), name);
                assertFalse(def.unique(), name);
                assertFalse(def.requiresCreate(), name);
                assertTrue(def.source().contains("CC-BY-SA-4.0"), name);
                Set<ResourceLocation> expectedCultures = switch (variant) {
                    case "nwu" -> Set.of(id("newfrontiers:north_american"), id("newfrontiers:south_american"));
                    case "european" -> Set.of(id("newfrontiers:european"));
                    default -> Set.of(id("newfrontiers:soviet"), id("newfrontiers:chinese"));
                };
                assertEquals(expectedCultures, def.compatibleCultures(), name);
                ResourceLocation expectedBloc = switch (variant) {
                    case "nwu" -> id("newfrontiers:new_world_union");
                    case "european" -> id("newfrontiers:european_colonial_league");
                    default -> id("newfrontiers:eastern_pact");
                };
                assertEquals(Set.of(expectedBloc), def.compatibleBlocs(), name);
                String sig = signature(def);
                ResourceLocation previous = signatures.putIfAbsent(sig, def.id());
                assertTrue(previous == null, () -> "duplicate railway facility structure " + def.id()
                        + " duplicates " + previous);
            }
        }
    }

    @Test
    void railwayFacilitiesHaveRealMaterialsEntrancesWorksitesAndStorage() {
        BuildingRegistry registry = loadNewBuildings();
        for (String family : FAMILIES) {
            for (String variant : VARIANTS) {
                String name = family + "_" + variant;
                BuildingDefinition def = registry.get(id("newfrontiers:" + name)).orElseThrow();
                assertFalse(def.materials().isEmpty(), name + " must derive real materials");
                assertTrue(def.materials().values().stream().allMatch(amount -> amount > 0), name);
                Vec3i size = def.structure().size();
                assertTrue(size.getX() >= 7 && size.getY() >= 4 && size.getZ() >= 5, name);
                Map<BlockPos, String> states = blockStates(def);
                BlockPos entrance = def.entranceOffset();
                assertNotNull(entrance, name + " entrance");
                assertTrue(inside(entrance, size), name + " entrance outside");
                assertEquals(1, entrance.getY(), name + " ground-level entrance");
                String entranceState = states.get(entrance);
                assertNotNull(entranceState, name + " entrance block");
                assertTrue(StructureBlueprint.isAirState(StructureBlueprint.itemIdFor(entranceState)),
                        name + " entrance must be air");
                assertFalse(def.functionalOffsets().isEmpty(), name + " functional offsets");
                for (BlockPos offset : def.functionalOffsets()) {
                    assertTrue(inside(offset, size), name + " functional offset outside");
                    String state = states.get(offset);
                    assertNotNull(state, name + " functional offset empty");
                    assertFalse(StructureBlueprint.isAirState(StructureBlueprint.itemIdFor(state)),
                            name + " functional offset must point at a real block");
                }
                long chests = states.values().stream()
                        .filter(state -> StructureBlueprint.itemIdFor(state).equals("minecraft:chest"))
                        .count();
                assertTrue(chests >= 1, name + " must include at least one chest");
            }
        }
    }
}

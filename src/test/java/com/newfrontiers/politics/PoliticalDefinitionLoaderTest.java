// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.politics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import org.junit.jupiter.api.Test;

class PoliticalDefinitionLoaderTest {
    private static Resource resource(String classpath) {
        return new Resource(null, () -> {
            InputStream stream = PoliticalDefinitionLoaderTest.class.getResourceAsStream(classpath);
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

    private static Map<String, Map<ResourceLocation, Resource>> completeData() {
        Map<String, Map<ResourceLocation, Resource>> folders = new LinkedHashMap<>();
        Map<ResourceLocation, Resource> blocs = new LinkedHashMap<>();
        for (String name : new String[]{"new_world_union", "european_colonial_league", "eastern_pact"}) {
            blocs.put(id("blocs/" + name + ".json"), resource("/data/newfrontiers/blocs/" + name + ".json"));
        }
        folders.put("blocs", blocs);

        Map<ResourceLocation, Resource> cultures = new LinkedHashMap<>();
        for (String name : new String[]{"north_american", "south_american", "european", "chinese", "soviet"}) {
            cultures.put(id("cultures/" + name + ".json"),
                    resource("/data/newfrontiers/cultures/" + name + ".json"));
        }
        folders.put("cultures", cultures);

        Map<ResourceLocation, Resource> diplomacy = new LinkedHashMap<>();
        diplomacy.put(id("diplomacy/defaults.json"), resource("/data/newfrontiers/diplomacy/defaults.json"));
        folders.put("diplomacy", diplomacy);
        return folders;
    }

    @Test
    void loadsShippedDefinitionsAndMembership() {
        PoliticalRegistry registry = PoliticalDefinitionLoader.load(manager(completeData()));
        assertEquals(3, registry.blocs().size());
        assertEquals(5, registry.cultures().size());
        assertFalse(registry.diagnostics().stream()
                .anyMatch(diagnostic -> diagnostic.severity() == DiagnosticSeverity.ERROR));
        assertEquals(PoliticalRegistry.EASTERN_PACT,
                registry.culture(PoliticalRegistry.CHINESE).orElseThrow().blocId());
        assertEquals(PoliticalRegistry.NEW_WORLD_UNION,
                registry.culture(PoliticalRegistry.SOUTH_AMERICAN).orElseThrow().blocId());
    }

    @Test
    void missingRequiredCultureIsRejectedAndDoesNotPublish() {
        Map<String, Map<ResourceLocation, Resource>> data = completeData();
        data.get("cultures").remove(id("cultures/chinese.json"));

        PoliticalRegistry candidate = PoliticalDefinitionLoader.load(manager(data));
        assertTrue(candidate.diagnostics().stream()
                .anyMatch(diagnostic -> diagnostic.severity() == DiagnosticSeverity.ERROR
                        && diagnostic.message().contains("required initial culture")));
        PoliticalRegistry before = PoliticalRegistry.current();
        assertFalse(PoliticalRegistry.install(candidate));
        assertEquals(before, PoliticalRegistry.current());
    }

    @Test
    void duplicateDefinitionFileIsReported() {
        Map<String, Map<ResourceLocation, Resource>> data = completeData();
        data.get("cultures").put(id("cultures/copy.json"),
                resource("/data/newfrontiers/cultures/north_american.json"));

        PoliticalRegistry candidate = PoliticalDefinitionLoader.load(manager(data));
        assertTrue(candidate.diagnostics().stream()
                .anyMatch(diagnostic -> diagnostic.severity() == DiagnosticSeverity.ERROR
                        && diagnostic.message().contains("duplicate culture definition")));
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath("newfrontiers", path);
    }
}

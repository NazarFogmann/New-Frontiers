// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.politics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

class PoliticalRegistryTest {
    private static Map<ResourceLocation, PoliticalBloc> blocMap(PoliticalRegistry registry) {
        Map<ResourceLocation, PoliticalBloc> map = new LinkedHashMap<>();
        registry.blocs().forEach(bloc -> map.put(bloc.id(), bloc));
        return map;
    }

    private static Map<ResourceLocation, CultureProfile> cultureMap(PoliticalRegistry registry) {
        Map<ResourceLocation, CultureProfile> map = new LinkedHashMap<>();
        registry.cultures().forEach(culture -> map.put(culture.id(), culture));
        return map;
    }

    @Test
    void builtInRegistryHasThreeBlocsAndFiveCultures() {
        PoliticalRegistry registry = PoliticalRegistry.builtInDefaults();
        assertEquals(3, registry.blocs().size());
        assertEquals(5, registry.cultures().size());
        assertEquals(PoliticalRegistry.NEW_WORLD_UNION,
                registry.culture(PoliticalRegistry.NORTH_AMERICAN).orElseThrow().blocId());
        assertEquals(PoliticalRegistry.NEW_WORLD_UNION,
                registry.culture(PoliticalRegistry.SOUTH_AMERICAN).orElseThrow().blocId());
        assertEquals(PoliticalRegistry.EUROPEAN_COLONIAL_LEAGUE,
                registry.culture(PoliticalRegistry.EUROPEAN).orElseThrow().blocId());
        assertEquals(PoliticalRegistry.EASTERN_PACT,
                registry.culture(PoliticalRegistry.CHINESE).orElseThrow().blocId());
        assertEquals(PoliticalRegistry.EASTERN_PACT,
                registry.culture(PoliticalRegistry.SOVIET).orElseThrow().blocId());
    }

    @Test
    void identityValidationRejectsContradictionsAndResolvesLegacyAlias() {
        PoliticalRegistry registry = PoliticalRegistry.builtInDefaults();
        assertTrue(registry.validateIdentity(
                PoliticalRegistry.NORTH_AMERICAN, PoliticalRegistry.NEW_WORLD_UNION).isValid());
        assertEquals(PoliticalRegistry.IdentityStatus.CONTRADICTORY,
                registry.validateIdentity(
                        PoliticalRegistry.NORTH_AMERICAN, PoliticalRegistry.EASTERN_PACT).status());
        assertEquals(PoliticalRegistry.IdentityStatus.UNKNOWN_CULTURE,
                registry.validateIdentity(
                        ResourceLocation.parse("newfrontiers:missing"),
                        PoliticalRegistry.NEW_WORLD_UNION).status());

        PoliticalRegistry.IdentityResult legacy = registry.validateIdentity(
                ResourceLocation.parse("newfrontiers:european_colonial"),
                PoliticalRegistry.EUROPEAN_COLONIAL_LEAGUE);
        assertTrue(legacy.isValid());
        assertEquals(PoliticalRegistry.IdentityStatus.LEGACY_RESOLVED, legacy.status());
        assertEquals(PoliticalRegistry.EUROPEAN, legacy.resolvedCulture());
    }

    @Test
    void preferenceLookupIsDeterministicAndSafeForUnknowns() {
        PoliticalRegistry registry = PoliticalRegistry.builtInDefaults();
        ResourceLocation wheat = ResourceLocation.parse("minecraft:wheat");
        assertEquals(3, registry.preferenceWeight(PoliticalRegistry.NORTH_AMERICAN, wheat));
        assertTrue(registry.isPreferred(PoliticalRegistry.NORTH_AMERICAN, wheat));
        assertEquals(0.03D, registry.normalizedPreference(PoliticalRegistry.NORTH_AMERICAN, wheat), 0.0001);
        assertEquals(0, registry.preferenceWeight(
                ResourceLocation.parse("newfrontiers:missing"), wheat));
        assertEquals(0, registry.preferenceWeight(
                PoliticalRegistry.NORTH_AMERICAN, ResourceLocation.parse("minecraft:missing")));
    }

    @Test
    void defaultRelationsAreSymmetricNeutralAndSameBlocAllied() {
        PoliticalRegistry registry = PoliticalRegistry.builtInDefaults();
        assertEquals(0, registry.defaultRelation(
                PoliticalRegistry.NEW_WORLD_UNION, PoliticalRegistry.EASTERN_PACT));
        assertEquals(0, registry.defaultRelation(
                PoliticalRegistry.EASTERN_PACT, PoliticalRegistry.NEW_WORLD_UNION));
        assertEquals(100, registry.defaultRelation(
                PoliticalRegistry.NEW_WORLD_UNION, PoliticalRegistry.NEW_WORLD_UNION));
    }

    @Test
    void validationRejectsMissingRequiredDefinitionsAndDuplicateMembership() {
        PoliticalRegistry builtIn = PoliticalRegistry.builtInDefaults();
        Map<ResourceLocation, PoliticalBloc> blocs = blocMap(builtIn);
        Map<ResourceLocation, CultureProfile> cultures = cultureMap(builtIn);
        Map<DiplomacyKey, Integer> defaults = new LinkedHashMap<>(builtIn.defaultRelations());

        blocs.remove(PoliticalRegistry.EASTERN_PACT);
        PoliticalRegistry missing = PoliticalRegistry.validate(blocs, cultures, defaults);
        assertTrue(missing.diagnostics().stream()
                .anyMatch(d -> d.severity() == DiagnosticSeverity.ERROR
                        && d.message().contains("required initial political bloc")));

        PoliticalBloc extra = new PoliticalBloc(
                ResourceLocation.parse("newfrontiers:extra_bloc"), "Extra", "",
                List.of(PoliticalRegistry.NORTH_AMERICAN), "test", 1);
        blocs = blocMap(PoliticalRegistry.builtInDefaults());
        blocs.put(extra.id(), extra);
        PoliticalRegistry duplicate = PoliticalRegistry.validate(blocs, cultures, defaults);
        assertTrue(duplicate.diagnostics().stream()
                .anyMatch(d -> d.severity() == DiagnosticSeverity.ERROR
                        && d.message().contains("belongs to two blocs")));
    }

    @Test
    void validationAllowsFutureBlocsAndCultures() {
        PoliticalRegistry builtIn = PoliticalRegistry.builtInDefaults();
        Map<ResourceLocation, PoliticalBloc> blocs = blocMap(builtIn);
        Map<ResourceLocation, CultureProfile> cultures = cultureMap(builtIn);
        ResourceLocation futureBloc = ResourceLocation.parse("newfrontiers:future_bloc");
        ResourceLocation futureCulture = ResourceLocation.parse("newfrontiers:future_culture");
        blocs.put(futureBloc, new PoliticalBloc(futureBloc, "Future", "", List.of(futureCulture), "test", 1));
        cultures.put(futureCulture, new CultureProfile(
                futureCulture, "Future Culture", "", futureBloc, Map.of(), "test", 1));

        PoliticalRegistry validated = PoliticalRegistry.validate(blocs, cultures,
                new LinkedHashMap<>(builtIn.defaultRelations()));
        assertFalse(validated.diagnostics().stream()
                .anyMatch(d -> d.severity() == DiagnosticSeverity.ERROR));
        assertEquals(4, validated.blocs().size());
        assertEquals(6, validated.cultures().size());
    }

    @Test
    void invalidInstallKeepsPreviousRegistry() {
        PoliticalRegistry before = PoliticalRegistry.current();
        PoliticalRegistry bad = PoliticalRegistry.validate(Map.of(), Map.of(), Map.of());
        assertFalse(PoliticalRegistry.install(bad));
        assertSame(before, PoliticalRegistry.current());
    }
}

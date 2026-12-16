// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.politics;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Immutable validated registry of political blocs, cultural profiles and default diplomatic
 * relations.
 *
 * <p>World persistence stores stable identifiers only. A reload replaces this registry atomically;
 * it never mutates world data. The registry starts with built-in canonical definitions so a missing
 * or invalid data pack cannot prevent the server from starting, then a validated data pack may
 * replace it.</p>
 */
public final class PoliticalRegistry {
    public static final ResourceLocation NEW_WORLD_UNION = id("new_world_union");
    public static final ResourceLocation EUROPEAN_COLONIAL_LEAGUE = id("european_colonial_league");
    public static final ResourceLocation EASTERN_PACT = id("eastern_pact");
    /** Explicit neutral marker already used by settlement/cartography visuals; not a military bloc. */
    public static final ResourceLocation UNAFFILIATED = id("unaffiliated");

    public static final ResourceLocation NORTH_AMERICAN = id("north_american");
    public static final ResourceLocation SOUTH_AMERICAN = id("south_american");
    public static final ResourceLocation EUROPEAN = id("european");
    public static final ResourceLocation CHINESE = id("chinese");
    public static final ResourceLocation SOVIET = id("soviet");

    public static final Set<ResourceLocation> REQUIRED_BLOCS = Set.of(
            NEW_WORLD_UNION, EUROPEAN_COLONIAL_LEAGUE, EASTERN_PACT);
    public static final Set<ResourceLocation> REQUIRED_CULTURES = Set.of(
            NORTH_AMERICAN, SOUTH_AMERICAN, EUROPEAN, CHINESE, SOVIET);

    /** Explicit compatibility mapping; original persistent identifiers are never rewritten. */
    public static final Map<ResourceLocation, ResourceLocation> LEGACY_CULTURE_ALIASES =
            Map.of(id("european_colonial"), EUROPEAN);

    private static final Logger LOGGER = LoggerFactory.getLogger(PoliticalRegistry.class);

    private static volatile PoliticalRegistry current = builtInDefaults();

    private final Map<ResourceLocation, PoliticalBloc> blocs;
    private final Map<ResourceLocation, CultureProfile> cultures;
    private final Map<DiplomacyKey, Integer> defaultRelations;
    private final List<Diagnostic> diagnostics;

    public PoliticalRegistry(
            Map<ResourceLocation, PoliticalBloc> blocs,
            Map<ResourceLocation, CultureProfile> cultures,
            Map<DiplomacyKey, Integer> defaultRelations) {
        this(blocs, cultures, defaultRelations, List.of());
    }

    private PoliticalRegistry(
            Map<ResourceLocation, PoliticalBloc> blocs,
            Map<ResourceLocation, CultureProfile> cultures,
            Map<DiplomacyKey, Integer> defaultRelations,
            List<Diagnostic> diagnostics) {
        this.blocs = Collections.unmodifiableMap(new LinkedHashMap<>(blocs));
        this.cultures = Collections.unmodifiableMap(new LinkedHashMap<>(cultures));
        this.defaultRelations = Collections.unmodifiableMap(new LinkedHashMap<>(defaultRelations));
        this.diagnostics = List.copyOf(diagnostics);
    }

    public static PoliticalRegistry current() {
        return current;
    }

    /** Installs a candidate only when it has no ERROR diagnostics. */
    public static synchronized boolean install(PoliticalRegistry candidate) {
        List<Diagnostic> errors = candidate.diagnostics.stream()
                .filter(diagnostic -> diagnostic.severity() == DiagnosticSeverity.ERROR)
                .toList();
        if (!errors.isEmpty()) {
            for (Diagnostic error : errors) {
                LOGGER.error("Rejected political definitions: {}", error);
            }
            return false;
        }
        current = candidate;
        LOGGER.info("Political registry published: {} bloc(s), {} culture(s), {} default pair(s)",
                candidate.blocs.size(), candidate.cultures.size(), candidate.defaultRelations.size());
        for (Diagnostic diagnostic : candidate.diagnostics) {
            LOGGER.warn("Political definition diagnostic: {}", diagnostic);
        }
        return true;
    }

    public static PoliticalRegistry builtInDefaults() {
        Map<ResourceLocation, PoliticalBloc> blocs = new LinkedHashMap<>();
        blocs.put(NEW_WORLD_UNION, new PoliticalBloc(
                NEW_WORLD_UNION, "New World Union",
                "Frontier union of North American and South American settlements.",
                List.of(NORTH_AMERICAN, SOUTH_AMERICAN), "built-in Phase 3 defaults", 1));
        blocs.put(EUROPEAN_COLONIAL_LEAGUE, new PoliticalBloc(
                EUROPEAN_COLONIAL_LEAGUE, "European Colonial League",
                "Trading companies, fortified ports, metallurgy and colonial administration.",
                List.of(EUROPEAN), "built-in Phase 3 defaults", 1));
        blocs.put(EASTERN_PACT, new PoliticalBloc(
                EASTERN_PACT, "Eastern Pact",
                "Political bloc of the distinct Chinese and Soviet cultural branches.",
                List.of(CHINESE, SOVIET), "built-in Phase 3 defaults", 1));

        Map<ResourceLocation, CultureProfile> cultures = new LinkedHashMap<>();
        cultures.put(NORTH_AMERICAN, culture(NORTH_AMERICAN, "North American",
                "Frontier towns, ranches, lumber camps, mines, workshops and railway depots.",
                NEW_WORLD_UNION, Map.of(
                        item("wheat"), 3,
                        item("oak_log"), 2,
                        item("beef"), 2,
                        item("iron_ingot"), 2,
                        item("coal"), 2)));
        cultures.put(SOUTH_AMERICAN, culture(SOUTH_AMERICAN, "South American",
                "River ports, plantations, agricultural settlements, tropical goods, mining and trade.",
                NEW_WORLD_UNION, Map.of(
                        item("cocoa_beans"), 3,
                        item("sugar"), 3,
                        item("copper_ingot"), 3)));
        cultures.put(EUROPEAN, culture(EUROPEAN, "European",
                "Trading companies, colonial ports, forts, factories, metallurgy, textiles, glass and ceramics.",
                EUROPEAN_COLONIAL_LEAGUE, Map.of(
                        item("iron_ingot"), 3,
                        item("glass"), 2,
                        item("brick"), 2,
                        item("white_wool"), 2)));
        cultures.put(CHINESE, culture(CHINESE, "Chinese",
                "Dense settlements, markets, rice, tea, silk, porcelain, paper, canals and specialised crafts.",
                EASTERN_PACT, Map.of(
                        item("paper"), 3,
                        item("book"), 2)));
        cultures.put(SOVIET, culture(SOVIET, "Soviet",
                "Industrial towns, mines, factories, railway hubs, large stores and centralised planning.",
                EASTERN_PACT, Map.of(
                        item("iron_ingot"), 3,
                        item("coal"), 3,
                        item("copper_ingot"), 2)));

        Map<DiplomacyKey, Integer> defaults = new LinkedHashMap<>();
        defaults.put(DiplomacyKey.of(NEW_WORLD_UNION, EUROPEAN_COLONIAL_LEAGUE), 0);
        defaults.put(DiplomacyKey.of(NEW_WORLD_UNION, EASTERN_PACT), 0);
        defaults.put(DiplomacyKey.of(EUROPEAN_COLONIAL_LEAGUE, EASTERN_PACT), 0);
        return new PoliticalRegistry(blocs, cultures, defaults);
    }

    private static CultureProfile culture(
            ResourceLocation id,
            String displayName,
            String description,
            ResourceLocation bloc,
            Map<ResourceLocation, Integer> preferences) {
        return new CultureProfile(id, displayName, description, bloc, preferences, "built-in Phase 3 defaults", 1);
    }

    private static ResourceLocation item(String path) {
        return ResourceLocation.withDefaultNamespace(path);
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath("newfrontiers", path);
    }

    public Optional<PoliticalBloc> bloc(ResourceLocation id) {
        return id == null ? Optional.empty() : Optional.ofNullable(blocs.get(id));
    }

    public Optional<CultureProfile> culture(ResourceLocation rawId) {
        ResourceLocation id = resolveCultureId(rawId);
        return id == null ? Optional.empty() : Optional.ofNullable(cultures.get(id));
    }

    public Optional<ResourceLocation> resolveBlocForCulture(ResourceLocation rawCulture) {
        return culture(rawCulture).map(CultureProfile::blocId);
    }

    public ResourceLocation resolveCultureId(ResourceLocation rawId) {
        if (rawId == null) {
            return null;
        }
        ResourceLocation canonical = LEGACY_CULTURE_ALIASES.getOrDefault(rawId, rawId);
        return cultures.containsKey(canonical) ? canonical : rawId;
    }

    public boolean isLegacyCultureAlias(ResourceLocation rawId) {
        return rawId != null && LEGACY_CULTURE_ALIASES.containsKey(rawId);
    }

    public int preferenceWeight(ResourceLocation cultureId, ResourceLocation resourceId) {
        return culture(cultureId).map(profile -> profile.preferenceWeight(resourceId)).orElse(0);
    }

    public boolean isPreferred(ResourceLocation cultureId, ResourceLocation resourceId) {
        return preferenceWeight(cultureId, resourceId) > 0;
    }

    public double normalizedPreference(ResourceLocation cultureId, ResourceLocation resourceId) {
        return culture(cultureId).map(profile -> profile.normalizedPreference(resourceId)).orElse(0.0D);
    }

    public int defaultRelation(ResourceLocation blocA, ResourceLocation blocB) {
        if (blocA == null || blocB == null) {
            return 0;
        }
        if (blocA.equals(blocB)) {
            return 100;
        }
        return defaultRelations.getOrDefault(DiplomacyKey.of(blocA, blocB), 0);
    }

    public Map<DiplomacyKey, Integer> defaultRelations() {
        return defaultRelations;
    }

    public List<PoliticalBloc> blocs() {
        return blocs.values().stream()
                .sorted((a, b) -> a.id().toString().compareTo(b.id().toString()))
                .toList();
    }

    public List<CultureProfile> cultures() {
        return cultures.values().stream()
                .sorted((a, b) -> a.id().toString().compareTo(b.id().toString()))
                .toList();
    }

    public List<Diagnostic> diagnostics() {
        return diagnostics;
    }

    public IdentityResult validateIdentity(ResourceLocation rawCulture, ResourceLocation rawBloc) {
        if (rawCulture == null || rawBloc == null) {
            return new IdentityResult(IdentityStatus.UNRESOLVED, null, null,
                    "culture and bloc are required");
        }
        if (isLegacyCultureAlias(rawCulture)) {
            ResourceLocation resolvedCulture = resolveCultureId(rawCulture);
            CultureProfile profile = cultures.get(resolvedCulture);
            if (profile == null) {
                return new IdentityResult(IdentityStatus.UNKNOWN_CULTURE, null, rawBloc,
                        "legacy culture alias has no canonical definition");
            }
            if (!profile.blocId().equals(rawBloc) && !UNAFFILIATED.equals(rawBloc)) {
                return new IdentityResult(IdentityStatus.CONTRADICTORY, resolvedCulture, rawBloc,
                        "legacy culture resolves to " + resolvedCulture + " but bloc is " + rawBloc);
            }
            return new IdentityResult(IdentityStatus.LEGACY_RESOLVED, resolvedCulture, rawBloc,
                    "legacy alias maps to " + resolvedCulture);
        }
        CultureProfile profile = cultures.get(rawCulture);
        if (profile == null) {
            return new IdentityResult(IdentityStatus.UNKNOWN_CULTURE, null, rawBloc,
                    "unknown culture " + rawCulture);
        }
        if (!blocs.containsKey(rawBloc) && !UNAFFILIATED.equals(rawBloc)) {
            return new IdentityResult(IdentityStatus.UNKNOWN_BLOC, profile.id(), null,
                    "unknown political bloc " + rawBloc);
        }
        if (!profile.blocId().equals(rawBloc) && !UNAFFILIATED.equals(rawBloc)) {
            return new IdentityResult(IdentityStatus.CONTRADICTORY, profile.id(), rawBloc,
                    "culture " + profile.id() + " belongs to " + profile.blocId() + ", not " + rawBloc);
        }
        return new IdentityResult(IdentityStatus.VALID, profile.id(), rawBloc, "");
    }

    /**
     * Validates definition consistency. Returns a registry with diagnostics rather than throwing, so
     * the caller can reject a bad candidate while preserving the previous registry.
     */
    public static PoliticalRegistry validate(
            Map<ResourceLocation, PoliticalBloc> blocs,
            Map<ResourceLocation, CultureProfile> cultures,
            Map<DiplomacyKey, Integer> defaultRelations) {
        return validate(blocs, cultures, defaultRelations, List.of());
    }

    public static PoliticalRegistry validate(
            Map<ResourceLocation, PoliticalBloc> blocs,
            Map<ResourceLocation, CultureProfile> cultures,
            Map<DiplomacyKey, Integer> defaultRelations,
            List<Diagnostic> initialDiagnostics) {
        List<Diagnostic> diagnostics = new ArrayList<>(initialDiagnostics == null ? List.of() : initialDiagnostics);
        for (ResourceLocation required : REQUIRED_BLOCS) {
            if (!blocs.containsKey(required)) {
                diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, required.toString(),
                        "required initial political bloc is missing"));
            }
        }
        for (ResourceLocation required : REQUIRED_CULTURES) {
            if (!cultures.containsKey(required)) {
                diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, required.toString(),
                        "required initial culture is missing"));
            }
        }

        Map<ResourceLocation, ResourceLocation> membership = new HashMap<>();
        for (PoliticalBloc bloc : blocs.values()) {
            for (ResourceLocation cultureId : bloc.cultures()) {
                if (!cultures.containsKey(cultureId)) {
                    diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, bloc.id().toString(),
                            "references missing culture " + cultureId));
                }
                ResourceLocation previous = membership.putIfAbsent(cultureId, bloc.id());
                if (previous != null && !previous.equals(bloc.id())) {
                    diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, cultureId.toString(),
                            "belongs to two blocs: " + previous + " and " + bloc.id()));
                }
            }
        }
        for (CultureProfile culture : cultures.values()) {
            PoliticalBloc bloc = blocs.get(culture.blocId());
            if (bloc == null) {
                diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, culture.id().toString(),
                        "references missing bloc " + culture.blocId()));
                continue;
            }
            if (!bloc.cultures().contains(culture.id())) {
                diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, culture.id().toString(),
                        "is not listed in its bloc's member cultures"));
            }
            ResourceLocation previous = membership.get(culture.id());
            if (previous == null) {
                diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, culture.id().toString(),
                        "has no bloc membership"));
            } else if (!previous.equals(culture.blocId())) {
                diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, culture.id().toString(),
                        "membership contradiction between " + previous + " and " + culture.blocId()));
            }
            for (ResourceLocation resource : culture.preferences().keySet()) {
                if (resource == null) {
                    diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, culture.id().toString(),
                            "null preference resource"));
                }
            }
        }

        Set<DiplomacyKey> seen = new HashSet<>();
        for (Map.Entry<DiplomacyKey, Integer> entry : defaultRelations.entrySet()) {
            DiplomacyKey key = entry.getKey();
            if (key.isSelfPair()) {
                diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, key.display(),
                        "self-pair default relation is not stored"));
            }
            if (!blocs.containsKey(key.first()) || !blocs.containsKey(key.second())) {
                diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, key.display(),
                        "default relation references an unknown bloc"));
            }
            if (entry.getValue() == null || entry.getValue() < -100 || entry.getValue() > 100) {
                diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, key.display(),
                        "default relation outside -100..100"));
            }
            if (!seen.add(key)) {
                diagnostics.add(new Diagnostic(DiagnosticSeverity.ERROR, key.display(),
                        "duplicate default relation pair"));
            }
        }
        return new PoliticalRegistry(blocs, cultures, defaultRelations, diagnostics);
    }

    public enum IdentityStatus {
        VALID,
        LEGACY_RESOLVED,
        UNKNOWN_CULTURE,
        UNKNOWN_BLOC,
        CONTRADICTORY,
        UNRESOLVED
    }

    public record IdentityResult(
            IdentityStatus status,
            ResourceLocation resolvedCulture,
            ResourceLocation bloc,
            String message) {
        public boolean isValid() {
            return status == IdentityStatus.VALID || status == IdentityStatus.LEGACY_RESOLVED;
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Immutable registry of validated building definitions. */
public final class BuildingRegistry {
    private static final Logger LOGGER = LoggerFactory.getLogger(BuildingRegistry.class);

    private static volatile BuildingRegistry current = new BuildingRegistry(Map.of(), List.of());

    private final Map<ResourceLocation, BuildingDefinition> definitions;
    private final List<DiagnosticBuilding> diagnostics;

    private BuildingRegistry(Map<ResourceLocation, BuildingDefinition> definitions, List<DiagnosticBuilding> diagnostics) {
        this.definitions = Collections.unmodifiableMap(new LinkedHashMap<>(definitions));
        this.diagnostics = List.copyOf(diagnostics);
    }

    public static BuildingRegistry current() {
        return current;
    }

    public static synchronized boolean install(BuildingRegistry candidate) {
        boolean failed = candidate.diagnostics.stream()
                .anyMatch(diagnostic -> diagnostic.severity() == BuildingDiagnosticSeverity.ERROR);
        if (failed) {
            candidate.diagnostics.forEach(diagnostic -> LOGGER.error("Rejected building definition: {}", diagnostic));
            return false;
        }
        current = candidate;
        LOGGER.info("Building registry published: {} definition(s)", candidate.definitions.size());
        candidate.diagnostics.forEach(diagnostic -> LOGGER.warn("Building diagnostic: {}", diagnostic));
        return true;
    }

    public static BuildingRegistry of(Map<ResourceLocation, BuildingDefinition> definitions) {
        return new BuildingRegistry(definitions, List.of());
    }

    /** Resets the published registry. Used only when the server stops. */
    public static synchronized void reset() {
        current = new BuildingRegistry(Map.of(), List.of());
    }

    public static BuildingRegistry validate(Map<ResourceLocation, BuildingDefinition> definitions,
            List<DiagnosticBuilding> diagnostics) {
        return new BuildingRegistry(definitions, diagnostics);
    }

    /**
     * A registry containing only the successfully parsed definitions and no error diagnostics.
     *
     * <p>Used only as a startup fallback when a broken external data pack would otherwise leave the
     * server with an empty building registry. A reload during a live session never uses this path:
     * it keeps the previous complete registry instead.</p>
     */
    public BuildingRegistry withoutErrors() {
        return new BuildingRegistry(definitions, diagnostics.stream()
                .filter(diagnostic -> diagnostic.severity() != BuildingDiagnosticSeverity.ERROR)
                .toList());
    }

    public Optional<BuildingDefinition> get(ResourceLocation id) {
        return id == null ? Optional.empty() : Optional.ofNullable(definitions.get(id));
    }

    public List<BuildingDefinition> definitions() {
        return definitions.values().stream()
                .sorted((a, b) -> a.id().toString().compareTo(b.id().toString()))
                .toList();
    }

    public List<BuildingDefinition> compatible(
            ResourceLocation cultureId, ResourceLocation blocId, com.newfrontiers.settlement.SettlementStage stage) {
        return definitions().stream()
                .filter(definition -> definition.isAvailableAt(stage))
                .filter(definition -> definition.isCompatible(cultureId, blocId))
                .toList();
    }

    public List<DiagnosticBuilding> diagnostics() {
        return diagnostics;
    }

    public enum BuildingDiagnosticSeverity {
        INFO,
        WARNING,
        ERROR
    }

    public record DiagnosticBuilding(BuildingDiagnosticSeverity severity, String subject, String message) {
        @Override
        public String toString() {
            return "[" + severity + "] " + subject + ": " + message;
        }
    }
}

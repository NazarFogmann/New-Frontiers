// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.infrastructure;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Immutable registry of validated infrastructure definitions. */
public final class InfrastructureRegistry {
    private static final Logger LOGGER = LoggerFactory.getLogger(InfrastructureRegistry.class);

    private static volatile InfrastructureRegistry current = new InfrastructureRegistry(Map.of(), List.of());

    private final Map<ResourceLocation, InfrastructureDefinition> definitions;
    private final List<DiagnosticInfrastructure> diagnostics;

    private InfrastructureRegistry(Map<ResourceLocation, InfrastructureDefinition> definitions,
            List<DiagnosticInfrastructure> diagnostics) {
        this.definitions = Collections.unmodifiableMap(new LinkedHashMap<>(definitions));
        this.diagnostics = List.copyOf(diagnostics);
    }

    public static InfrastructureRegistry current() {
        return current;
    }

    public static synchronized boolean install(InfrastructureRegistry candidate) {
        boolean failed = candidate.diagnostics.stream()
                .anyMatch(diagnostic -> diagnostic.severity() == DiagnosticSeverity.ERROR);
        if (failed) {
            candidate.diagnostics.forEach(diagnostic ->
                    LOGGER.error("Rejected infrastructure definition: {}", diagnostic));
            return false;
        }
        current = candidate;
        LOGGER.info("Infrastructure registry published: {} definition(s)", candidate.definitions.size());
        candidate.diagnostics.forEach(diagnostic ->
                LOGGER.warn("Infrastructure diagnostic: {}", diagnostic));
        return true;
    }

    public static InfrastructureRegistry of(Map<ResourceLocation, InfrastructureDefinition> definitions) {
        return new InfrastructureRegistry(definitions, List.of());
    }

    public static InfrastructureRegistry validate(Map<ResourceLocation, InfrastructureDefinition> definitions,
            List<DiagnosticInfrastructure> diagnostics) {
        return new InfrastructureRegistry(definitions, diagnostics);
    }

    public static synchronized void reset() {
        current = new InfrastructureRegistry(Map.of(), List.of());
    }

    public InfrastructureRegistry withoutErrors() {
        return new InfrastructureRegistry(definitions, diagnostics.stream()
                .filter(diagnostic -> diagnostic.severity() != DiagnosticSeverity.ERROR)
                .toList());
    }

    public Optional<InfrastructureDefinition> get(ResourceLocation id) {
        return id == null ? Optional.empty() : Optional.ofNullable(definitions.get(id));
    }

    public List<InfrastructureDefinition> definitions() {
        return definitions.values().stream()
                .sorted((a, b) -> a.id().toString().compareTo(b.id().toString()))
                .toList();
    }

    public List<InfrastructureDefinition> compatible(InfrastructureCategory category,
            ResourceLocation cultureId, ResourceLocation blocId,
            com.newfrontiers.settlement.SettlementStage stage) {
        return definitions().stream()
                .filter(definition -> definition.category() == category)
                .filter(definition -> definition.requiredStage().ordinal() <= stage.ordinal())
                .filter(definition -> definition.isCompatible(cultureId, blocId))
                .toList();
    }

    public List<DiagnosticInfrastructure> diagnostics() {
        return diagnostics;
    }

    public enum DiagnosticSeverity {
        INFO,
        WARNING,
        ERROR
    }

    public record DiagnosticInfrastructure(DiagnosticSeverity severity, String subject, String message) {
        @Override
        public String toString() {
            return "[" + severity + "] " + subject + ": " + message;
        }
    }
}

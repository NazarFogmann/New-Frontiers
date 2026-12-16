// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.integration;

import java.util.List;
import java.util.Optional;
import net.neoforged.fml.ModList;
import org.slf4j.Logger;

/**
 * Reports integration dependencies without referencing their classes.
 *
 * <p>Create and Kotlin for Forge are required by the supported New Frontiers profile. Superb
 * Warfare is an optional military integration: when absent, the core simulation runs normally
 * and Phase 10 military actions that require Superb Warfare entities or combat events report an
 * explicit unavailable diagnostic. NeoForge's dependency metadata enforces the required mods;
 * this registry exists for diagnostics and for isolating optional-class boundaries. Integration
 * packages under {@code com.newfrontiers.integration.create} and
 * {@code com.newfrontiers.integration.superbwarfare} are never loaded unless their mod is present.</p>
 */
public final class IntegrationRegistry {
    public static final String CREATE = "create";
    public static final String SUPERB_WARFARE = "superbwarfare";
    public static final String KOTLIN_FOR_FORGE = "kotlinforforge";

    private static final List<String> REQUIRED_MODS = List.of(CREATE, KOTLIN_FOR_FORGE);
    private static final List<String> OPTIONAL_MODS = List.of(SUPERB_WARFARE);

    private IntegrationRegistry() {
    }

    public static List<IntegrationStatus> detect() {
        ModList modList = ModList.get();
        return java.util.stream.Stream.concat(REQUIRED_MODS.stream(), OPTIONAL_MODS.stream())
                .map(id -> new IntegrationStatus(id, modList.isLoaded(id), versionOf(modList, id),
                        REQUIRED_MODS.contains(id)))
                .toList();
    }

    public static boolean isLoaded(String modId) {
        return ModList.get().isLoaded(modId);
    }

    private static String versionOf(ModList modList, String modId) {
        return modList.getModContainerById(modId)
                .map(container -> container.getModInfo().getVersion().toString())
                .orElse("");
    }

    public static void logStatus(Logger logger) {
        for (IntegrationStatus status : detect()) {
            if (status.loaded()) {
                logger.info("{} detected: {} {}", status.required() ? "Required dependency" : "Optional integration",
                        status.modId(), status.version());
            } else if (status.required()) {
                logger.error("Required dependency missing: {} — New Frontiers is not supported without it",
                        status.modId());
            } else {
                logger.info("Optional integration {} absent — military combat actions degrade gracefully",
                        status.modId());
            }
        }
    }

    public record IntegrationStatus(String modId, boolean loaded, String version, boolean required) {
        public Optional<String> versionOptional() {
            return version.isBlank() ? Optional.empty() : Optional.of(version);
        }
    }
}

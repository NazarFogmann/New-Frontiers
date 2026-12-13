package com.newfrontiers.integration;

import java.util.List;
import java.util.Optional;
import net.neoforged.fml.ModList;
import org.slf4j.Logger;

/**
 * Reports the mandatory integration dependencies without referencing their classes.
 *
 * <p>Create, Superb Warfare and Kotlin for Forge are required by the supported New Frontiers
 * profile. NeoForge's dependency metadata prevents a normal launch when any is missing; this
 * registry exists for diagnostics and for isolating optional-class boundaries. Integration
 * packages under {@code com.newfrontiers.integration.create} and
 * {@code com.newfrontiers.integration.superbwarfare} are never loaded unless their mod is present.</p>
 */
public final class IntegrationRegistry {
    public static final String CREATE = "create";
    public static final String SUPERB_WARFARE = "superbwarfare";
    public static final String KOTLIN_FOR_FORGE = "kotlinforforge";

    private static final List<String> REQUIRED_MODS = List.of(CREATE, SUPERB_WARFARE, KOTLIN_FOR_FORGE);

    private IntegrationRegistry() {
    }

    public static List<IntegrationStatus> detect() {
        ModList modList = ModList.get();
        return REQUIRED_MODS.stream()
                .map(id -> new IntegrationStatus(id, modList.isLoaded(id), versionOf(modList, id)))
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
                logger.info("Required dependency detected: {} {}", status.modId(), status.version());
            } else {
                logger.error("Required dependency missing: {} — New Frontiers is not supported without it",
                        status.modId());
            }
        }
    }

    public record IntegrationStatus(String modId, boolean loaded, String version) {
        public Optional<String> versionOptional() {
            return version.isBlank() ? Optional.empty() : Optional.of(version);
        }
    }
}

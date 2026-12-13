package com.newfrontiers.integration;

import java.util.List;
import java.util.Optional;
import net.neoforged.fml.ModList;
import org.slf4j.Logger;

/**
 * Detects optional integrations without referencing any of their classes.
 *
 * <p>This is the only place in Phase 0 that reads the mod list. Integration packages under
 * {@code com.newfrontiers.integration.create} and
 * {@code com.newfrontiers.integration.superbwarfare} must never be loaded unless the corresponding
 * mod is present; keeping the check in this class guarantees the core can start on a vanilla
 * NeoForge server.</p>
 */
public final class IntegrationRegistry {
    public static final String CREATE = "create";
    public static final String SUPERB_WARFARE = "superbwarfare";

    private static final List<String> OPTIONAL_MODS = List.of(CREATE, SUPERB_WARFARE);

    private IntegrationRegistry() {
    }

    public static List<IntegrationStatus> detect() {
        ModList modList = ModList.get();
        return OPTIONAL_MODS.stream()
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
                logger.info("Optional integration detected: {} {}", status.modId(), status.version());
            } else {
                logger.info("Optional integration absent: {} (related features stay disabled)", status.modId());
            }
        }
    }

    public record IntegrationStatus(String modId, boolean loaded, String version) {
        public Optional<String> optionalVersion() {
            return version.isBlank() ? Optional.empty() : Optional.of(version);
        }
    }
}

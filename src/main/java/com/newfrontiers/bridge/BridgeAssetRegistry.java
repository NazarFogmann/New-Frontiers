// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.bridge;

import com.newfrontiers.settlement.SettlementStage;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Immutable registry of validated suspension bridge assets. */
public final class BridgeAssetRegistry {
    private static final Logger LOGGER = LoggerFactory.getLogger(BridgeAssetRegistry.class);
    private static volatile BridgeAssetRegistry current = BridgeAssetLoader.loadBundled();

    private final Map<ResourceLocation, BridgeAssetDefinition> definitions;
    private final List<String> diagnostics;

    public BridgeAssetRegistry(Map<ResourceLocation, BridgeAssetDefinition> definitions, List<String> diagnostics) {
        this.definitions = Collections.unmodifiableMap(new LinkedHashMap<>(
                definitions == null ? Map.of() : definitions));
        this.diagnostics = List.copyOf(diagnostics == null ? List.of() : diagnostics);
    }

    public static BridgeAssetRegistry current() {
        return current;
    }

    public static synchronized boolean install(BridgeAssetRegistry candidate) {
        if (candidate == null || candidate.definitions.isEmpty()) {
            LOGGER.error("Rejected empty bridge asset registry");
            return false;
        }
        current = candidate;
        LOGGER.info("Bridge asset registry published: {} definition(s)", candidate.definitions.size());
        candidate.diagnostics.forEach(message -> LOGGER.warn("Bridge asset diagnostic: {}", message));
        return true;
    }

    public static synchronized void reset() {
        current = BridgeAssetLoader.loadBundled();
    }

    public Optional<BridgeAssetDefinition> get(ResourceLocation id) {
        return id == null ? Optional.empty() : Optional.ofNullable(definitions.get(id));
    }

    public Optional<BridgeAssetDefinition> get(String id) {
        return get(ResourceLocation.tryParse(id == null ? "" : id));
    }

    public List<BridgeAssetDefinition> definitions() {
        return definitions.values().stream()
                .sorted(Comparator.comparing(definition -> definition.id().toString()))
                .toList();
    }

    public List<String> diagnostics() {
        return diagnostics;
    }

    public BridgeAssetDefinition defaultAsset() {
        return definitions().stream()
                .filter(definition -> definition.id().getPath().equals("suspension_timber"))
                .findFirst()
                .orElseGet(() -> definitions().stream().findFirst()
                        .orElseGet(() -> {
                            BridgeAssetRegistry fallback = BridgeAssetLoader.loadBundled();
                            return fallback.definitions().getFirst();
                        }));
    }

    /** Deterministic cultural/era asset selection; falls back to the default asset if absent. */
    public BridgeAssetDefinition selectFor(String cultureA, String cultureB, SettlementStage stageA,
                                           SettlementStage stageB) {
        String cultures = ((cultureA == null ? "" : cultureA) + " "
                + (cultureB == null ? "" : cultureB)).toLowerCase(java.util.Locale.ROOT);
        SettlementStage higher = stageA != null && stageB != null
                ? (stageA.ordinal() >= stageB.ordinal() ? stageA : stageB)
                : (stageA != null ? stageA : stageB);
        String candidate;
        if (higher == SettlementStage.INDUSTRIAL_CENTER) {
            candidate = "newfrontiers:suspension_iron";
        } else if (cultures.contains("european")) {
            candidate = "newfrontiers:suspension_masonry";
        } else {
            candidate = "newfrontiers:suspension_timber";
        }
        return get(candidate).orElseGet(this::defaultAsset);
    }
}

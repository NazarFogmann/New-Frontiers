// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.bridge;

import java.util.Objects;
import net.minecraft.resources.ResourceLocation;

/** Validated reusable data-driven suspension bridge asset definition. */
public record BridgeAssetDefinition(
        ResourceLocation id,
        String displayName,
        String description,
        String source,
        String license,
        String deckBlock,
        String deckEdgeBlock,
        String deckStairBlock,
        String railBlock,
        String towerBlock,
        String towerCapBlock,
        String beamBlock,
        String cableBlock,
        String hangerBlock,
        String foundationBlock,
        String anchorBlock,
        String lightBlock,
        int deckWidth,
        int towerHeight,
        int railingHeight,
        int cableSag,
        int hangerSpacing,
        int minSpan,
        int maxSpan,
        int maxFoundationDepth) {

    public BridgeAssetDefinition {
        Objects.requireNonNull(id, "id");
        displayName = requireText(displayName, "display_name");
        description = description == null ? "" : description.trim();
        source = source == null || source.isBlank() ? "Original New Frontiers bridge asset" : source.trim();
        license = license == null || license.isBlank() ? "CC-BY-SA-4.0" : license.trim();
        deckBlock = requireBlock(deckBlock, "deck");
        deckEdgeBlock = requireBlock(deckEdgeBlock, "deck_edge");
        deckStairBlock = requireBlock(deckStairBlock, "deck_stair");
        railBlock = requireBlock(railBlock, "railing");
        towerBlock = requireBlock(towerBlock, "tower");
        towerCapBlock = requireBlock(towerCapBlock, "tower_cap");
        beamBlock = requireBlock(beamBlock, "beam");
        cableBlock = requireBlock(cableBlock, "cable");
        hangerBlock = requireBlock(hangerBlock, "hanger");
        foundationBlock = requireBlock(foundationBlock, "foundation");
        anchorBlock = requireBlock(anchorBlock, "anchor");
        lightBlock = requireBlock(lightBlock, "light");
        if (deckWidth < 1 || deckWidth > 7 || deckWidth % 2 == 0) {
            throw new IllegalArgumentException("deck_width must be an odd integer 1..7");
        }
        if (towerHeight < 4 || towerHeight > 16) {
            throw new IllegalArgumentException("tower_height must be 4..16");
        }
        if (railingHeight < 1 || railingHeight > 2) {
            throw new IllegalArgumentException("railing_height must be 1..2");
        }
        if (cableSag < 0 || cableSag > 12) {
            throw new IllegalArgumentException("cable_sag must be 0..12");
        }
        if (hangerSpacing < 1 || hangerSpacing > 4) {
            throw new IllegalArgumentException("hanger_spacing must be 1..4");
        }
        if (minSpan < 3 || minSpan > 48) {
            throw new IllegalArgumentException("min_span must be 3..48");
        }
        if (maxSpan < minSpan || maxSpan > 48) {
            throw new IllegalArgumentException("max_span must be min_span..48");
        }
        if (maxFoundationDepth < 1 || maxFoundationDepth > 96) {
            throw new IllegalArgumentException("max_foundation_depth must be 1..96");
        }
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(field + " is required");
        return value.trim();
    }

    private static String requireBlock(String value, String field) {
        String trimmed = requireText(value, field);
        if (ResourceLocation.tryParse(trimmed) == null) {
            throw new IllegalArgumentException("invalid block id for " + field + ": " + trimmed);
        }
        return trimmed;
    }
}

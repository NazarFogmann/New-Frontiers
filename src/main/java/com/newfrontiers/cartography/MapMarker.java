// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.cartography;

import java.util.Objects;
import java.util.UUID;

/** Authoritative settlement marker derived from persisted settlement/lifecycle records. */
public record MapMarker(
        UUID settlementId,
        String dimensionId,
        int x,
        int y,
        int z,
        String name,
        String factionId,
        String factionName,
        String category,
        String stage,
        String lifecycleState,
        int colorArgb,
        String symbol,
        long revision) {

    public static final String CATEGORY_NEUTRAL = "NEUTRAL";
    public static final String CATEGORY_SETTLEMENT = "SETTLEMENT";
    public static final String CATEGORY_PRODUCTION = "PRODUCTION";
    public static final String CATEGORY_RAILWAY = "RAILWAY";

    public MapMarker {
        Objects.requireNonNull(settlementId, "settlementId");
        dimensionId = dimensionId == null ? "minecraft:overworld" : dimensionId;
        name = name == null ? "" : name;
        factionId = factionId == null ? "" : factionId;
        factionName = factionName == null ? "" : factionName;
        category = category == null ? CATEGORY_NEUTRAL : category;
        stage = stage == null ? "" : stage;
        lifecycleState = lifecycleState == null ? "ACTIVE" : lifecycleState;
        symbol = symbol == null ? "S" : symbol;
    }

    public MapMarker withRevision(long nextRevision) {
        return new MapMarker(settlementId, dimensionId, x, y, z, name, factionId, factionName, category,
                stage, lifecycleState, colorArgb, symbol, nextRevision);
    }

    public boolean sameContent(MapMarker other) {
        return other != null && settlementId.equals(other.settlementId)
                && dimensionId.equals(other.dimensionId) && x == other.x && y == other.y && z == other.z
                && name.equals(other.name) && factionId.equals(other.factionId)
                && factionName.equals(other.factionName) && category.equals(other.category)
                && stage.equals(other.stage) && lifecycleState.equals(other.lifecycleState)
                && colorArgb == other.colorArgb && symbol.equals(other.symbol);
    }

    public String label() {
        if (factionId.isBlank() || CATEGORY_NEUTRAL.equals(category)) return "[" + symbol + "] " + name;
        return "[" + symbol + "] " + name + " (" + factionName + ")";
    }

    /** Multi-line-safe tooltip summary including identity, owner, type and status. */
    public String tooltip() {
        StringBuilder text = new StringBuilder(label());
        if (CATEGORY_PRODUCTION.equals(category) || CATEGORY_RAILWAY.equals(category)) {
            text.append(" | type=").append(stage).append(" | status=").append(lifecycleState);
        } else if (!stage.isBlank() || !lifecycleState.isBlank()) {
            text.append(" | stage=").append(stage).append(" | state=").append(lifecycleState);
        }
        return text.toString();
    }
}

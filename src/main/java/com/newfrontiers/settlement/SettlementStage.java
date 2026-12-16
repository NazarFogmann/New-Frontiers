// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.settlement;

import java.util.Arrays;
import java.util.Optional;

/**
 * Settlement development stages from the Design Bible.
 *
 * <p>The persisted identifier is the explicit {@link #id()} string, never the ordinal. Unknown
 * identifiers are rejected during load rather than silently mapped to a default stage.</p>
 */
public enum SettlementStage {
    CAMP("camp", "Expedition Camp"),
    OUTPOST("outpost", "Outpost"),
    VILLAGE("village", "Village"),
    TOWN("town", "Town"),
    INDUSTRIAL_CENTER("industrial_center", "Industrial Centre");

    private final String id;
    private final String displayName;

    SettlementStage(String id, String displayName) {
        this.id = id;
        this.displayName = displayName;
    }

    public String id() {
        return id;
    }

    public String displayName() {
        return displayName;
    }

    public static Optional<SettlementStage> byId(String id) {
        if (id == null) {
            return Optional.empty();
        }
        return Arrays.stream(values())
                .filter(stage -> stage.id.equals(id))
                .findFirst();
    }

    public static SettlementStage require(String id) throws SettlementDataException {
        return byId(id).orElseThrow(() -> new SettlementDataException("unknown settlement stage: '" + id + "'"));
    }
}

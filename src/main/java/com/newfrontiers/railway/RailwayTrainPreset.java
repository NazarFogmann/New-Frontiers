// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import java.util.List;
import net.minecraft.resources.ResourceLocation;

/** Ordered composition of carriage presets that forms one real Create train. */
public record RailwayTrainPreset(String id, int version, List<String> carriages) {

    public static final int MAX_CARRIAGES = 8;

    public RailwayTrainPreset {
        id = RailwayPresetIds.requireId(id, "train preset id");
        if (version <= 0 || version > 1000) {
            throw new IllegalArgumentException("train preset version must be 1..1000: " + id);
        }
        carriages = carriages == null ? List.of() : List.copyOf(carriages);
        if (carriages.isEmpty() || carriages.size() > MAX_CARRIAGES) {
            throw new IllegalArgumentException("train must have 1.." + MAX_CARRIAGES
                    + " carriages: " + id);
        }
        for (String carriage : carriages) {
            RailwayPresetIds.requireId(carriage, "train carriage reference");
        }
    }
}

/** Shared id validation for versioned railway presets. */
final class RailwayPresetIds {
    private RailwayPresetIds() {
    }

    static String requireId(String value, String what) {
        String trimmed = value == null ? "" : value.trim();
        if (trimmed.isEmpty() || trimmed.length() > 128) {
            throw new IllegalArgumentException(what + " is empty or too long");
        }
        ResourceLocation parsed = ResourceLocation.tryParse(trimmed);
        if (parsed == null || !parsed.toString().equals(trimmed)) {
            throw new IllegalArgumentException(what + " is not a canonical resource location: " + trimmed);
        }
        return trimmed;
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.politics;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import net.minecraft.resources.ResourceLocation;

/**
 * Immutable cultural profile. Economic preferences are metadata only; they never mutate stock or
 * production in Phase 3.
 */
public record CultureProfile(
        ResourceLocation id,
        String displayName,
        String description,
        ResourceLocation blocId,
        Map<ResourceLocation, Integer> preferences,
        String source,
        int version) {

    public static final int MIN_PREFERENCE = -100;
    public static final int MAX_PREFERENCE = 100;

    public CultureProfile {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(blocId, "blocId");
        if (displayName == null || displayName.isBlank()) {
            throw new IllegalArgumentException("culture display name must not be empty");
        }
        description = description == null ? "" : description.trim();
        Map<ResourceLocation, Integer> copy = new LinkedHashMap<>();
        if (preferences != null) {
            for (Map.Entry<ResourceLocation, Integer> entry : preferences.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null) {
                    throw new IllegalArgumentException("culture preference key/value must not be null");
                }
                int weight = entry.getValue();
                if (weight < MIN_PREFERENCE || weight > MAX_PREFERENCE) {
                    throw new IllegalArgumentException(
                            "preference for " + entry.getKey() + " outside [" + MIN_PREFERENCE + ", "
                                    + MAX_PREFERENCE + "]");
                }
                if (weight != 0) {
                    copy.put(entry.getKey(), weight);
                }
            }
        }
        preferences = Collections.unmodifiableMap(copy);
        source = source == null ? "" : source.trim();
        if (version <= 0) {
            throw new IllegalArgumentException("culture version must be positive");
        }
    }

    public int preferenceWeight(ResourceLocation resource) {
        return resource == null ? 0 : preferences.getOrDefault(resource, 0);
    }

    public boolean isPreferred(ResourceLocation resource) {
        return preferenceWeight(resource) > 0;
    }

    public double normalizedPreference(ResourceLocation resource) {
        return preferenceWeight(resource) / (double) MAX_PREFERENCE;
    }

    public CultureProfile withBloc(ResourceLocation replacement) {
        return new CultureProfile(id, displayName, description, replacement, preferences, source, version);
    }
}

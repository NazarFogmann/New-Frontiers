// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.politics;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.resources.ResourceLocation;

/** Immutable political bloc definition: identity and culture membership only. */
public record PoliticalBloc(
        ResourceLocation id,
        String displayName,
        String description,
        List<ResourceLocation> cultures,
        String source,
        int version) {

    public PoliticalBloc {
        Objects.requireNonNull(id, "id");
        if (displayName == null || displayName.isBlank()) {
            throw new IllegalArgumentException("bloc display name must not be empty");
        }
        description = description == null ? "" : description.trim();
        List<ResourceLocation> copy = new ArrayList<>();
        if (cultures != null) {
            for (ResourceLocation culture : cultures) {
                if (culture == null) {
                    throw new IllegalArgumentException("bloc culture must not be null");
                }
                if (copy.contains(culture)) {
                    throw new IllegalArgumentException("duplicate culture in bloc " + id + ": " + culture);
                }
                copy.add(culture);
            }
        }
        cultures = List.copyOf(copy);
        source = source == null ? "" : source.trim();
        if (version <= 0) {
            throw new IllegalArgumentException("bloc version must be positive");
        }
    }

    public PoliticalBloc withCultures(List<ResourceLocation> replacement) {
        return new PoliticalBloc(id, displayName, description, replacement, source, version);
    }
}

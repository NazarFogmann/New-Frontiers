// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.settlement;

import java.util.Locale;
import net.minecraft.resources.ResourceLocation;

/**
 * Validation and normalisation for data-driven content identifiers used by Phase 1.
 *
 * <p>Culture and faction registries do not exist yet. Until they do, settlement records store
 * fully qualified {@link ResourceLocation} strings in the {@code newfrontiers} namespace. A bare
 * value such as {@code north_american} is normalised to {@code newfrontiers:north_american}.
 * {@link #UNASSIGNED} is the explicit placeholder for "not assigned yet".</p>
 */
public final class ContentIds {
    public static final String DEFAULT_NAMESPACE = "newfrontiers";
    public static final String UNASSIGNED = DEFAULT_NAMESPACE + ":unassigned";

    private ContentIds() {
    }

    /**
     * Normalises a culture/faction identifier.
     *
     * @throws IllegalArgumentException if the value is blank or not a valid resource location
     */
    public static String normalize(String raw) {
        if (raw == null) {
            throw new IllegalArgumentException("identifier must not be null");
        }
        String value = raw.trim().toLowerCase(Locale.ROOT);
        if (value.isEmpty()) {
            throw new IllegalArgumentException("identifier must not be empty");
        }
        if (!value.contains(":")) {
            value = DEFAULT_NAMESPACE + ":" + value;
        }
        ResourceLocation parsed = ResourceLocation.tryParse(value);
        if (parsed == null) {
            throw new IllegalArgumentException("invalid identifier: '" + raw + "'");
        }
        return parsed.toString();
    }
}

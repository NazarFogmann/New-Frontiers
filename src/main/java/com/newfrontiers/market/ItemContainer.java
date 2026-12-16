// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.market;

import net.minecraft.resources.ResourceLocation;

/**
 * Narrow physical inventory boundary used by Phase 11 market transactions. Implementations operate
 * on real Minecraft containers or player inventories; tests use an explicit in-memory container.
 */
public interface ItemContainer {
    boolean valid();

    int count(ResourceLocation itemId);

    boolean canInsert(ResourceLocation itemId, int quantity);

    boolean canExtract(ResourceLocation itemId, int quantity);

    /** Inserts up to quantity; returns the number actually inserted. */
    int insert(ResourceLocation itemId, int quantity);

    /** Extracts up to quantity; returns the number actually extracted. */
    int extract(ResourceLocation itemId, int quantity);
}

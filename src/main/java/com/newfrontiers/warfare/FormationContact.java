// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.warfare;

import java.util.UUID;
import net.minecraft.core.BlockPos;

/** In-memory shared visual contact for one military formation (cleared on restart/disband). */
public record FormationContact(
        UUID targetEntityId,
        BlockPos lastKnownPosition,
        UUID detectorEntityId,
        long detectedTick,
        long updatedTick) {
}

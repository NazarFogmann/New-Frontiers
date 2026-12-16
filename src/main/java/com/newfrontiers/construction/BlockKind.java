// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

/**
 * Coarse, registry-free block classification used by site validation.
 *
 * <p>Keeping the selector independent of {@code BlockState} and Minecraft registries makes the
 * search deterministic and unit-testable without booting a game. The server adapter performs the
 * real classification.</p>
 */
public enum BlockKind {
    /** Air, cave air or void air. */
    AIR,
    /** Ground cover that may be replaced by a building without destroying player work. */
    REPLACEABLE,
    /** Water or lava. Buildings never replace fluids by default. */
    FLUID,
    /** Common soft terrain (dirt, grass block, sand, gravel, snow block). */
    SOFT_NATURAL,
    /** A normal solid block such as stone, wood, glass or a player-placed block. */
    SOLID,
    /** A solid block with a block entity (chest, machine, sign, ...). Never replaceable. */
    BLOCK_ENTITY,
    /** The chunk containing the position is not loaded. */
    UNLOADED
}

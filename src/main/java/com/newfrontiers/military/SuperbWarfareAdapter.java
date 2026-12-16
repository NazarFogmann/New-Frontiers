// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.military;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;

/**
 * Narrow boundary over Superb Warfare 0.8.9.2. The core military domain consumes only these
 * snapshots and never references Superb Warfare classes directly, so the version-sensitive
 * reflection lives in one adapter.
 */
public interface SuperbWarfareAdapter {
    boolean available();

    /** Entity type ids (registry paths) of real auto-aim turrets verified in the installed mod. */
    List<String> autoAimTowerTypes();

    /**
     * Spawns a real Superb Warfare auto-aim turret, owned by an online player, active and charged.
     * Returns the observed snapshot of the spawned entity, or empty when the type is unavailable or
     * the entity could not be configured.
     */
    Optional<AssetSnapshot> spawnAutoAimTower(ServerLevel level, BlockPos pos, UUID ownerPlayerId,
            String preferredType);

    /** Observes a real entity by UUID in this level, or empty when it is not loaded here. */
    Optional<AssetSnapshot> inspect(ServerLevel level, UUID entityId);

    /** Observes a loaded entity object. */
    Optional<AssetSnapshot> inspectEntity(Entity entity);

    /** True when the entity belongs to the Superb Warfare mod. */
    boolean isSuperbWarfareEntity(Entity entity);

    record AssetSnapshot(UUID entityId, String entityTypeId, BlockPos position, float health,
            float maxHealth, int energy, int maxEnergy, boolean active, boolean wreck,
            boolean hasPassenger, UUID ownerPlayerId, String weaponSummary, int ammoCount) {
        public AssetSnapshot(UUID entityId, String entityTypeId, BlockPos position, float health,
                float maxHealth, int energy, int maxEnergy, boolean active, boolean wreck,
                boolean hasPassenger, UUID ownerPlayerId, String weaponSummary) {
            this(entityId, entityTypeId, position, health, maxHealth, energy, maxEnergy, active, wreck,
                    hasPassenger, ownerPlayerId, weaponSummary, 0);
        }
    }
}

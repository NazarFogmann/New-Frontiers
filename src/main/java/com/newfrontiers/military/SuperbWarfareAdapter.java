// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.military;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;

/**
 * Narrow boundary over Superb Warfare 0.8.9.2. The core military domain consumes only these
 * snapshots and never references Superb Warfare classes directly, so the version-sensitive
 * reflection lives in one adapter.
 */
public interface SuperbWarfareAdapter {
    /** Actual ammunition item ids referenced by Superb Warfare 0.8.9.2 vehicle/mortar configs. */
    Set<String> VERIFIED_AMMUNITION_IDS = Set.of(
            "superbwarfare:small_shell_ap", "superbwarfare:small_shell_he",
            "superbwarfare:small_shell_gs", "superbwarfare:small_shell_aa",
            "superbwarfare:medium_shell_ap", "superbwarfare:medium_shell_he",
            "superbwarfare:large_shell_ap", "superbwarfare:large_shell_he",
            "superbwarfare:large_shell_cm", "superbwarfare:large_shell_gs",
            "superbwarfare:large_shell_wp", "superbwarfare:small_rocket",
            "superbwarfare:medium_rocket_ap", "superbwarfare:medium_rocket_he",
            "superbwarfare:mortar_shell", "superbwarfare:mortar_shell_smoke",
            "superbwarfare:mortar_shell_wp", "superbwarfare:potion_mortar_shell",
            "superbwarfare:medium_anti_air_missile", "superbwarfare:medium_anti_ground_missile",
            "superbwarfare:large_anti_air_missile", "superbwarfare:large_anti_ground_missile",
            "superbwarfare:extra_large_anti_ground_missile", "superbwarfare:small_aerial_bomb",
            "superbwarfare:medium_aerial_bomb", "superbwarfare:large_aerial_bomb",
            "superbwarfare:swarm_drone", "superbwarfare:rifle_ammo");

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

    /** Observes a real Superb Warfare vehicle or mortar installation (never loads chunks). */
    default Optional<VehicleSnapshot> inspectVehicle(ServerLevel level, UUID entityId) {
        return Optional.empty();
    }

    default Optional<VehicleSnapshot> inspectVehicleEntity(Entity entity) {
        return Optional.empty();
    }

    /** Spawns a real registered Superb Warfare vehicle at a loaded position. */
    default Optional<VehicleSnapshot> spawnVehicle(ServerLevel level, String vehicleTypeId, BlockPos pos) {
        return Optional.empty();
    }

    /** Actual container/ammo compatibility check; returns the number of items loaded. */
    default int replenishAmmo(ServerLevel level, UUID entityId, String ammoId, int requested) {
        return 0;
    }

    /** Raises (never lowers) native health/energy toward the supplied targets. */
    default Optional<VehicleSnapshot> raiseCondition(ServerLevel level, UUID entityId, float targetHealth,
            int targetEnergy) {
        return Optional.empty();
    }

    /** Administrative test fixture: sets native health/energy after service bounds validation. */
    default Optional<VehicleSnapshot> setCondition(ServerLevel level, UUID entityId, float health,
            int energy) {
        return Optional.empty();
    }

    /** Issues a mortar shot through the native server-side firing path. */
    default FireResult fireMortar(ServerLevel level, UUID entityId, BlockPos target) {
        return new FireResult(false, false, "Superb Warfare mortar integration unavailable");
    }

    /** True for real Superb Warfare ammunition item identifiers verified by this adapter. */
    default boolean isAmmunitionItem(ItemStack stack) {
        return false;
    }

    /**
     * Seat index (>0) that Superb Warfare natively auto-aims for a Mob passenger weapon controller, or -1
     * when the vehicle has no separate AI-aimable weapon station (driver seat 0 is never returned).
     */
    default int aiGunnerSeatIndex(ServerLevel level, UUID entityId) {
        return -1;
    }

    /** Native weapon station identifier for a seat (e.g. "MG1"); empty when the seat has no weapon. */
    default Optional<String> seatWeaponName(ServerLevel level, UUID entityId, int seatIndex) {
        return Optional.empty();
    }

    /** Sets the native Superb Warfare AI target UUID for the gunner station; null clears it. */
    default boolean setAiGunnerTarget(ServerLevel level, UUID entityId, int seatIndex, String targetUuid) {
        return false;
    }

    /** Native station shooting origin (barrel position) for a weapon. */
    default Optional<net.minecraft.world.phys.Vec3> stationShootPos(ServerLevel level, UUID entityId,
            net.minecraft.world.entity.LivingEntity gunner, String weaponName) {
        return Optional.empty();
    }

    /** Native station barrel direction vector. */
    default Optional<net.minecraft.world.phys.Vec3> stationShootVec(ServerLevel level, UUID entityId,
            String weaponName) {
        return Optional.empty();
    }

    /** Angle alignment dot between the native station aim direction and the target aim point. */
    default Optional<Double> gunnerAimDot(ServerLevel level, UUID entityId,
            net.minecraft.world.entity.LivingEntity gunner, net.minecraft.world.phys.Vec3 aimPoint) {
        return Optional.empty();
    }

    /** Native GunData readiness/ammunition state for a station weapon. */
    default StationState stationState(ServerLevel level, UUID entityId, String weaponName) {
        return StationState.UNAVAILABLE;
    }

    /** Requests one native Superb Warfare vehicle weapon shot through VehicleEntity.vehicleShoot. */
    default FireResult fireStation(ServerLevel level, UUID entityId,
            net.minecraft.world.entity.LivingEntity shooter, String weaponName,
            net.minecraft.world.phys.Vec3 aimPoint) {
        return new FireResult(false, false, "vehicle station firing unavailable");
    }

    record StationState(boolean available, boolean canShoot, boolean reloading, int loadedAmmo,
            int backupAmmo, String detail) {
        public static final StationState UNAVAILABLE = new StationState(false, false, false, 0, 0,
                "unavailable");
    }

    record VehicleSnapshot(UUID entityId, String entityTypeId, BlockPos position, float health,
            float maxHealth, int energy, int maxEnergy, boolean hasEnergyStorage, boolean wreck,
            boolean mortar, int seatCapacity, List<String> supportedRoles, int ammoCount) {
        public VehicleSnapshot {
            supportedRoles = supportedRoles == null ? List.of() : List.copyOf(supportedRoles);
        }
    }

    record FireResult(boolean supported, boolean fired, String detail) {
    }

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

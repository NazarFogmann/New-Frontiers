// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.military;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

/**
 * Persistent New Frontiers association for a real Superb Warfare vehicle or mortar installation.
 * Crew members are virtual records only; no entity or settlement job is derived from them.
 */
public record MilitaryVehicleRecord(
        UUID id,
        UUID organizationId,
        UUID settlementId,
        UUID assetId,
        UUID entityId,
        String vehicleTypeId,
        String kind,
        ResourceKey<Level> dimension,
        String factionId,
        Status status,
        List<VirtualCrewMember> crew,
        BlockPos position,
        BlockPos tacticalTarget,
        float health,
        float maxHealth,
        int energy,
        int maxEnergy,
        boolean hasEnergyStorage,
        int ammoCount,
        int seatCapacity,
        List<String> supportedRoles,
        UUID maintenanceOutpostId,
        int maintenanceProgressTicks,
        float maintenanceStartHealth,
        int maintenanceStartEnergy,
        long maintenanceLastGameTime,
        long maintenanceCompletedGameTime,
        long createdGameTime,
        long updatedGameTime,
        String message) {

    public static final int MAINTENANCE_DURATION_TICKS = 24000;
    public static final int MAX_CREW = 32;

    public enum Status {
        ACTIVE,
        UNLOADED,
        DEAD,
        DECOMMISSIONED
    }

    public MilitaryVehicleRecord {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(organizationId, "organizationId");
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(assetId, "assetId");
        Objects.requireNonNull(entityId, "entityId");
        vehicleTypeId = vehicleTypeId == null ? "" : vehicleTypeId;
        kind = kind == null || kind.isBlank() ? "VEHICLE" : kind.trim().toUpperCase(Locale.ROOT);
        if (!kind.equals("VEHICLE") && !kind.equals("MORTAR")) {
            throw new IllegalArgumentException("vehicle kind must be VEHICLE or MORTAR");
        }
        Objects.requireNonNull(dimension, "dimension");
        factionId = factionId == null ? "" : factionId;
        Objects.requireNonNull(status, "status");
        crew = crew == null ? List.of() : List.copyOf(crew);
        if (crew.size() > MAX_CREW) {
            throw new IllegalArgumentException("vehicle crew is too large");
        }
        Objects.requireNonNull(position, "position");
        tacticalTarget = tacticalTarget == null ? BlockPos.ZERO : tacticalTarget;
        maxHealth = Math.max(0.0f, maxHealth);
        health = Math.max(0.0f, health);
        maxEnergy = Math.max(0, maxEnergy);
        energy = Math.max(0, energy);
        ammoCount = Math.max(0, ammoCount);
        seatCapacity = Math.max(0, Math.min(MAX_CREW, seatCapacity));
        List<String> normalizedRoles = new ArrayList<>();
        if (supportedRoles != null) {
            for (String role : supportedRoles) {
                String normalized = VirtualCrewMember.normalizeRole(role);
                if (normalized.isEmpty()) {
                    throw new IllegalArgumentException("supported vehicle role must not be empty");
                }
                normalizedRoles.add(normalized);
            }
        }
        supportedRoles = List.copyOf(normalizedRoles);
        if (crew.size() > seatCapacity || supportedRoles.size() != seatCapacity) {
            throw new IllegalArgumentException("crew does not match vehicle seat capacity");
        }
        if (!hasEnergyStorage && (energy != 0 || maxEnergy != 0)) {
            throw new IllegalArgumentException("non-energy vehicle must not carry energy values");
        }
        if (maxEnergy > 0 && energy > maxEnergy) {
            throw new IllegalArgumentException("vehicle energy exceeds maximum");
        }
        Set<UUID> crewIds = new HashSet<>();
        boolean[] seats = new boolean[seatCapacity];
        for (VirtualCrewMember member : crew) {
            if (member == null || !crewIds.add(member.id())) {
                throw new IllegalArgumentException("duplicate or null virtual crew member");
            }
            if (member.seatIndex() >= seatCapacity || seats[member.seatIndex()]) {
                throw new IllegalArgumentException("duplicate or out-of-range virtual crew seat");
            }
            if (!supportedRoles.get(member.seatIndex()).equals(member.role())) {
                throw new IllegalArgumentException("virtual crew role does not match supported seat role");
            }
            seats[member.seatIndex()] = true;
        }
        maintenanceProgressTicks = Math.max(0, Math.min(MAINTENANCE_DURATION_TICKS, maintenanceProgressTicks));
        maintenanceStartHealth = Math.max(0.0f, maintenanceStartHealth);
        maintenanceStartEnergy = Math.max(0, maintenanceStartEnergy);
        if (maintenanceLastGameTime < 0L || maintenanceCompletedGameTime < 0L
                || createdGameTime < 0L || updatedGameTime < 0L) {
            throw new IllegalArgumentException("vehicle times must not be negative");
        }
        message = message == null ? "" : message;
    }

    /** Backwards-free constructor helper with empty crew/service state. */
    public static MilitaryVehicleRecord newVehicle(UUID id, UUID organizationId, UUID settlementId,
            UUID assetId, UUID entityId, String vehicleTypeId, String kind, ResourceKey<Level> dimension,
            String factionId, BlockPos position, SuperbWarfareAdapter.VehicleSnapshot snapshot,
            long now, int seatCapacity, List<String> supportedRoles) {
        return new MilitaryVehicleRecord(id, organizationId, settlementId, assetId, entityId,
                vehicleTypeId, kind, dimension, factionId, Status.ACTIVE, List.of(), position,
                BlockPos.ZERO, snapshot.health(), snapshot.maxHealth(), snapshot.energy(),
                snapshot.maxEnergy(), snapshot.hasEnergyStorage(), snapshot.ammoCount(), seatCapacity,
                supportedRoles, null, 0, snapshot.health(), snapshot.energy(), 0L, 0L, now, now,
                "associated real Superb Warfare " + vehicleTypeId + "; virtual crew capacity="
                        + seatCapacity);
    }

    public MilitaryVehicleRecord withObservation(Status nextStatus, BlockPos nextPosition,
            float nextHealth, float nextMaxHealth, int nextEnergy, int nextMaxEnergy,
            boolean nextHasEnergy, int nextAmmo, String nextFaction, int nextSeatCapacity,
            List<String> nextRoles, long gameTime, String nextMessage) {
        return new MilitaryVehicleRecord(id, organizationId, settlementId, assetId, entityId,
                vehicleTypeId, kind, dimension, nextFaction == null ? factionId : nextFaction,
                nextStatus, crew, nextPosition == null ? position : nextPosition, tacticalTarget,
                nextHealth, nextMaxHealth, nextEnergy, nextMaxEnergy, nextHasEnergy, nextAmmo,
                nextSeatCapacity, nextRoles, maintenanceOutpostId, maintenanceProgressTicks,
                maintenanceStartHealth, maintenanceStartEnergy, maintenanceLastGameTime,
                maintenanceCompletedGameTime, createdGameTime, Math.max(gameTime, updatedGameTime),
                nextMessage);
    }

    public MilitaryVehicleRecord withCrew(List<VirtualCrewMember> nextCrew, long gameTime,
            String nextMessage) {
        return new MilitaryVehicleRecord(id, organizationId, settlementId, assetId, entityId,
                vehicleTypeId, kind, dimension, factionId, status, nextCrew, position, tacticalTarget,
                health, maxHealth, energy, maxEnergy, hasEnergyStorage, ammoCount, seatCapacity,
                supportedRoles, maintenanceOutpostId, maintenanceProgressTicks,
                maintenanceStartHealth, maintenanceStartEnergy, maintenanceLastGameTime,
                maintenanceCompletedGameTime, createdGameTime, Math.max(gameTime, updatedGameTime),
                nextMessage);
    }

    public MilitaryVehicleRecord withOwnership(UUID nextOrganizationId, UUID nextSettlementId,
            String nextFaction, long gameTime, String nextMessage) {
        return new MilitaryVehicleRecord(id, nextOrganizationId, nextSettlementId, assetId, entityId,
                vehicleTypeId, kind, dimension, nextFaction, status, crew, position, tacticalTarget,
                health, maxHealth, energy, maxEnergy, hasEnergyStorage, ammoCount, seatCapacity,
                supportedRoles, null, 0, health, energy, 0L, maintenanceCompletedGameTime,
                createdGameTime, Math.max(gameTime, updatedGameTime), nextMessage);
    }

    public MilitaryVehicleRecord withMaintenance(UUID outpostId, int progress, float startHealth,
            int startEnergy, long lastGameTime, long completedGameTime, long gameTime,
            String nextMessage) {
        return new MilitaryVehicleRecord(id, organizationId, settlementId, assetId, entityId,
                vehicleTypeId, kind, dimension, factionId, status, crew, position, tacticalTarget,
                health, maxHealth, energy, maxEnergy, hasEnergyStorage, ammoCount, seatCapacity,
                supportedRoles, outpostId, progress, startHealth, startEnergy, lastGameTime,
                completedGameTime, createdGameTime, Math.max(gameTime, updatedGameTime), nextMessage);
    }

    public MilitaryVehicleRecord withTacticalTarget(BlockPos target, long gameTime,
            String nextMessage) {
        return new MilitaryVehicleRecord(id, organizationId, settlementId, assetId, entityId,
                vehicleTypeId, kind, dimension, factionId, status, crew, position, target,
                health, maxHealth, energy, maxEnergy, hasEnergyStorage, ammoCount, seatCapacity,
                supportedRoles, maintenanceOutpostId, maintenanceProgressTicks,
                maintenanceStartHealth, maintenanceStartEnergy, maintenanceLastGameTime,
                maintenanceCompletedGameTime, createdGameTime, Math.max(gameTime, updatedGameTime),
                nextMessage);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("organizationId", organizationId);
        tag.putUUID("settlementId", settlementId);
        tag.putUUID("assetId", assetId);
        tag.putUUID("entityId", entityId);
        tag.putString("vehicleTypeId", vehicleTypeId);
        tag.putString("kind", kind);
        tag.putString("dimension", dimension.location().toString());
        tag.putString("factionId", factionId);
        tag.putString("status", status.name());
        ListTag crewList = new ListTag();
        for (VirtualCrewMember member : crew) {
            crewList.add(member.toTag());
        }
        tag.put("crew", crewList);
        tag.putLong("position", position.asLong());
        tag.putLong("tacticalTarget", tacticalTarget.asLong());
        tag.putFloat("health", health);
        tag.putFloat("maxHealth", maxHealth);
        tag.putInt("energy", energy);
        tag.putInt("maxEnergy", maxEnergy);
        tag.putBoolean("hasEnergyStorage", hasEnergyStorage);
        tag.putInt("ammoCount", ammoCount);
        tag.putInt("seatCapacity", seatCapacity);
        ListTag roleList = new ListTag();
        for (String role : supportedRoles) {
            CompoundTag entry = new CompoundTag();
            entry.putString("role", role);
            roleList.add(entry);
        }
        tag.put("supportedRoles", roleList);
        if (maintenanceOutpostId != null) {
            tag.putUUID("maintenanceOutpostId", maintenanceOutpostId);
        }
        tag.putInt("maintenanceProgressTicks", maintenanceProgressTicks);
        tag.putFloat("maintenanceStartHealth", maintenanceStartHealth);
        tag.putInt("maintenanceStartEnergy", maintenanceStartEnergy);
        tag.putLong("maintenanceLastGameTime", maintenanceLastGameTime);
        tag.putLong("maintenanceCompletedGameTime", maintenanceCompletedGameTime);
        tag.putLong("createdGameTime", createdGameTime);
        tag.putLong("updatedGameTime", updatedGameTime);
        tag.putString("message", message);
        return tag;
    }

    public static MilitaryVehicleRecord fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null || !tag.hasUUID("id") || !tag.hasUUID("entityId")
                || !tag.hasUUID("organizationId") || !tag.hasUUID("settlementId")) {
            throw new SettlementDataException("vehicle record identity is missing");
        }
        try {
            ResourceLocation dim = ResourceLocation.tryParse(tag.getString("dimension"));
            if (dim == null) {
                throw new SettlementDataException("vehicle record dimension is invalid");
            }
            List<VirtualCrewMember> crew = new ArrayList<>();
            ListTag crewList = tag.getList("crew", 10);
            for (int index = 0; index < crewList.size(); index++) {
                crew.add(VirtualCrewMember.fromTag(crewList.getCompound(index)));
            }
            List<String> roles = new ArrayList<>();
            ListTag roleList = tag.getList("supportedRoles", 10);
            for (int index = 0; index < roleList.size(); index++) {
                roles.add(VirtualCrewMember.normalizeRole(
                        roleList.getCompound(index).getString("role")));
            }
            return new MilitaryVehicleRecord(tag.getUUID("id"), tag.getUUID("organizationId"),
                    tag.getUUID("settlementId"), tag.getUUID("assetId"), tag.getUUID("entityId"),
                    tag.getString("vehicleTypeId"), tag.getString("kind"),
                    ResourceKey.create(Registries.DIMENSION, dim), tag.getString("factionId"),
                    Status.valueOf(tag.getString("status")), crew, BlockPos.of(tag.getLong("position")),
                    BlockPos.of(tag.getLong("tacticalTarget")), tag.getFloat("health"),
                    tag.getFloat("maxHealth"), tag.getInt("energy"), tag.getInt("maxEnergy"),
                    tag.getBoolean("hasEnergyStorage"), tag.getInt("ammoCount"),
                    tag.getInt("seatCapacity"), roles,
                    tag.hasUUID("maintenanceOutpostId") ? tag.getUUID("maintenanceOutpostId") : null,
                    tag.getInt("maintenanceProgressTicks"), tag.getFloat("maintenanceStartHealth"),
                    tag.getInt("maintenanceStartEnergy"), tag.getLong("maintenanceLastGameTime"),
                    tag.getLong("maintenanceCompletedGameTime"), tag.getLong("createdGameTime"),
                    tag.getLong("updatedGameTime"), tag.getString("message"));
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed vehicle record: " + e.getMessage(), e);
        }
    }
}

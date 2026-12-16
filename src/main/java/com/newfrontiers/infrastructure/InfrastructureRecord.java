// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.infrastructure;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

/**
 * Persistent record of a physically validated infrastructure object.
 *
 * <p>The record is created only after the complete structure and its functional blocks have been
 * validated in the world. It never represents merely planned or partially constructed blocks.</p>
 */
public record InfrastructureRecord(
        UUID id,
        UUID settlementId,
        ResourceLocation definitionId,
        int definitionVersion,
        InfrastructureCategory category,
        UUID projectId,
        ResourceKey<Level> dimension,
        BlockPos origin,
        Vec3i size,
        InfrastructureStatus status,
        InfrastructureValidationStatus validationStatus,
        List<UUID> waypointIds,
        UUID connectionId,
        long createdTick,
        long completedTick,
        long validatedTick,
        String message) {

    public InfrastructureRecord {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(definitionId, "definitionId");
        Objects.requireNonNull(category, "category");
        Objects.requireNonNull(projectId, "projectId");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(size, "size");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(validationStatus, "validationStatus");
        if (definitionVersion <= 0) {
            throw new IllegalArgumentException("definition version must be positive");
        }
        if (size.getX() <= 0 || size.getY() <= 0 || size.getZ() <= 0) {
            throw new IllegalArgumentException("infrastructure size must be positive");
        }
        Set<UUID> uniqueWaypoints = new LinkedHashSet<>();
        if (waypointIds != null) {
            for (UUID waypointId : waypointIds) {
                if (waypointId == null) {
                    throw new IllegalArgumentException("waypoint id must not be null");
                }
                uniqueWaypoints.add(waypointId);
            }
        }
        waypointIds = List.copyOf(uniqueWaypoints);
        if (createdTick < 0 || completedTick < createdTick || validatedTick < 0) {
            throw new IllegalArgumentException("invalid infrastructure record ticks");
        }
        message = message == null ? "" : message;
        if (message.length() > 512) {
            throw new IllegalArgumentException("infrastructure record message is too long");
        }
        if (message.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("infrastructure record message must not contain control characters");
        }
    }

    public InfrastructureRecord withValidation(InfrastructureStatus nextStatus,
            InfrastructureValidationStatus nextValidation, long tick, String newMessage) {
        return new InfrastructureRecord(id, settlementId, definitionId, definitionVersion, category, projectId,
                dimension, origin, size, nextStatus, nextValidation, waypointIds, connectionId, createdTick,
                completedTick, Math.max(0L, tick), newMessage);
    }

    public InfrastructureRecord withStatus(InfrastructureStatus nextStatus, long tick, String newMessage) {
        return withValidation(nextStatus, validationStatus, tick, newMessage);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("settlementId", settlementId);
        tag.putString("definitionId", definitionId.toString());
        tag.putInt("definitionVersion", definitionVersion);
        tag.putString("category", category.name());
        tag.putUUID("projectId", projectId);
        tag.putString("dimension", dimension.location().toString());
        tag.putLong("origin", origin.asLong());
        tag.putInt("sizeX", size.getX());
        tag.putInt("sizeY", size.getY());
        tag.putInt("sizeZ", size.getZ());
        tag.putString("status", status.name());
        tag.putString("validationStatus", validationStatus.name());
        ListTag waypointList = new ListTag();
        waypointIds.stream().map(UUID::toString).forEach(value -> waypointList.add(StringTag.valueOf(value)));
        tag.put("waypoints", waypointList);
        if (connectionId != null) {
            tag.putUUID("connectionId", connectionId);
        }
        tag.putLong("createdTick", createdTick);
        tag.putLong("completedTick", completedTick);
        tag.putLong("validatedTick", validatedTick);
        tag.putString("message", message);
        return tag;
    }

    public static InfrastructureRecord fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) {
            throw new SettlementDataException("infrastructure record tag is missing");
        }
        try {
            ResourceLocation definition = ResourceLocation.tryParse(tag.getString("definitionId"));
            ResourceLocation dimension = ResourceLocation.tryParse(tag.getString("dimension"));
            if (definition == null || dimension == null) {
                throw new SettlementDataException("invalid infrastructure definition/dimension id");
            }
            ListTag waypointList = tag.getList("waypoints", Tag.TAG_STRING);
            java.util.List<UUID> waypoints = new java.util.ArrayList<>();
            for (int i = 0; i < waypointList.size(); i++) {
                try {
                    waypoints.add(UUID.fromString(waypointList.getString(i)));
                } catch (IllegalArgumentException e) {
                    throw new SettlementDataException("invalid infrastructure waypoint id");
                }
            }
            UUID connection = tag.contains("connectionId", Tag.TAG_INT_ARRAY)
                    ? tag.getUUID("connectionId") : null;
            return new InfrastructureRecord(
                    tag.getUUID("id"),
                    tag.getUUID("settlementId"),
                    definition,
                    tag.getInt("definitionVersion"),
                    InfrastructureCategory.parse(tag.getString("category")),
                    tag.getUUID("projectId"),
                    ResourceKey.create(Registries.DIMENSION, dimension),
                    BlockPos.of(tag.getLong("origin")),
                    new Vec3i(tag.getInt("sizeX"), tag.getInt("sizeY"), tag.getInt("sizeZ")),
                    InfrastructureStatus.valueOf(tag.getString("status")),
                    InfrastructureValidationStatus.valueOf(tag.getString("validationStatus")),
                    waypoints,
                    connection,
                    tag.getLong("createdTick"),
                    tag.getLong("completedTick"),
                    tag.getLong("validatedTick"),
                    tag.getString("message"));
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed infrastructure record: " + e.getMessage(), e);
        }
    }
}

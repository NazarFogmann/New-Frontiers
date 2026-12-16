// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

/** Persisted planned/completed perimeter wall or passage segment. */
public record PerimeterSegment(
        UUID id,
        UUID settlementId,
        ResourceLocation definitionId,
        ResourceKey<Level> dimension,
        BlockPos origin,
        int rotation,
        String family,
        String layout,
        Status status,
        String message,
        long updatedTick) {
    public enum Status { PLANNED, DEFERRED, COMPLETED, NATURAL_OPENING, FAILED, CANCELLED }

    public PerimeterSegment {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(definitionId, "definitionId");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(status, "status");
        rotation = Math.floorMod(rotation, 4);
        family = family == null ? "" : family.trim().toLowerCase(java.util.Locale.ROOT);
        layout = layout == null ? "" : layout.trim().toLowerCase(java.util.Locale.ROOT);
        message = message == null ? "" : message;
        if (updatedTick < 0) {
            throw new IllegalArgumentException("updatedTick must not be negative");
        }
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("settlementId", settlementId);
        tag.putString("definitionId", definitionId.toString());
        tag.putString("dimension", dimension.location().toString());
        tag.putLong("origin", origin.asLong());
        tag.putInt("rotation", rotation);
        tag.putString("family", family);
        tag.putString("layout", layout);
        tag.putString("status", status.name());
        tag.putString("message", message);
        tag.putLong("updatedTick", updatedTick);
        return tag;
    }

    public static PerimeterSegment fromTag(CompoundTag tag) throws ConstructionDataException {
        try {
            if (tag == null) {
                throw new ConstructionDataException("perimeter segment is missing");
            }
            ResourceLocation definition = ResourceLocation.tryParse(tag.getString("definitionId"));
            ResourceLocation dimension = ResourceLocation.tryParse(tag.getString("dimension"));
            if (definition == null || dimension == null) {
                throw new ConstructionDataException("invalid perimeter definition/dimension id");
            }
            return new PerimeterSegment(
                    tag.getUUID("id"),
                    tag.getUUID("settlementId"),
                    definition,
                    ResourceKey.create(Registries.DIMENSION, dimension),
                    BlockPos.of(tag.getLong("origin")),
                    tag.getInt("rotation"),
                    tag.getString("family"),
                    tag.getString("layout"),
                    Status.valueOf(tag.getString("status").toUpperCase(java.util.Locale.ROOT)),
                    tag.getString("message"),
                    tag.getLong("updatedTick"));
        } catch (ConstructionDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new ConstructionDataException("malformed perimeter segment: " + e.getMessage(), e);
        }
    }
}

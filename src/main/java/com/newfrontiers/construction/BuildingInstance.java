// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

/** Persistent completed building instance. */
public record BuildingInstance(
        UUID id,
        UUID settlementId,
        ResourceLocation buildingId,
        ResourceKey<Level> dimension,
        BlockPos origin,
        long completedTick) {

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("settlementId", settlementId);
        tag.putString("buildingId", buildingId.toString());
        tag.putString("dimension", dimension.location().toString());
        tag.putLong("origin", origin.asLong());
        tag.putLong("completedTick", completedTick);
        return tag;
    }

    public static BuildingInstance fromTag(CompoundTag tag) throws ConstructionDataException {
        try {
            ResourceLocation building = ResourceLocation.tryParse(tag.getString("buildingId"));
            ResourceLocation dimension = ResourceLocation.tryParse(tag.getString("dimension"));
            if (building == null || dimension == null) {
                throw new ConstructionDataException("invalid building instance id");
            }
            return new BuildingInstance(tag.getUUID("id"), tag.getUUID("settlementId"), building,
                    ResourceKey.create(Registries.DIMENSION, dimension), BlockPos.of(tag.getLong("origin")),
                    tag.getLong("completedTick"));
        } catch (RuntimeException e) {
            throw new ConstructionDataException("malformed building instance", e);
        }
    }
}

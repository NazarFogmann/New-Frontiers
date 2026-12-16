// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

/**
 * One persisted logical central warehouse per settlement.
 *
 * <p>While the first central warehouse is under construction the record is {@link Status#STAGED}
 * and points at the real temporary supply containers financing that build. On completion the same
 * record is activated and points at the warehouse building's own physical containers. Construction
 * material supply reads this record only and never scans arbitrary containers.</p>
 */
public record CentralWarehouse(
        UUID settlementId,
        ResourceLocation buildingId,
        UUID buildingInstanceId,
        ResourceKey<Level> dimension,
        BlockPos origin,
        List<BlockPos> containers,
        Status status,
        String message,
        long updatedTick) {

    public static final int MAX_CONTAINERS = 32;

    public enum Status {
        STAGED,
        ACTIVE,
        MISSING,
        DESTROYED,
        RELOCATED
    }

    public CentralWarehouse {
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(buildingId, "buildingId");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(status, "status");
        List<BlockPos> normalized = new ArrayList<>();
        if (containers != null) {
            Set<BlockPos> seen = new LinkedHashSet<>();
            for (BlockPos pos : containers) {
                if (pos == null) {
                    throw new IllegalArgumentException("warehouse container position must not be null");
                }
                if (seen.add(pos)) {
                    normalized.add(pos);
                }
            }
        }
        if (normalized.size() > MAX_CONTAINERS) {
            throw new IllegalArgumentException("warehouse container list exceeds " + MAX_CONTAINERS);
        }
        containers = List.copyOf(normalized);
        message = message == null ? "" : message;
        if (updatedTick < 0) {
            throw new IllegalArgumentException("warehouse updatedTick must not be negative");
        }
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("settlementId", settlementId);
        tag.putString("buildingId", buildingId.toString());
        if (buildingInstanceId != null) {
            tag.putUUID("buildingInstanceId", buildingInstanceId);
        }
        tag.putString("dimension", dimension.location().toString());
        tag.putLong("origin", origin.asLong());
        ListTag containerList = new ListTag();
        for (BlockPos container : containers) {
            containerList.add(net.minecraft.nbt.LongTag.valueOf(container.asLong()));
        }
        tag.put("containers", containerList);
        tag.putString("status", status.name());
        tag.putString("message", message);
        tag.putLong("updatedTick", updatedTick);
        return tag;
    }

    public static CentralWarehouse fromTag(CompoundTag tag) throws ConstructionDataException {
        try {
            if (tag == null) {
                throw new ConstructionDataException("warehouse record is missing");
            }
            ResourceLocation building = ResourceLocation.tryParse(tag.getString("buildingId"));
            ResourceLocation dimension = ResourceLocation.tryParse(tag.getString("dimension"));
            if (building == null || dimension == null) {
                throw new ConstructionDataException("invalid warehouse building/dimension id");
            }
            UUID instance = tag.contains("buildingInstanceId", Tag.TAG_INT_ARRAY)
                    ? tag.getUUID("buildingInstanceId") : null;
            List<BlockPos> containers = new ArrayList<>();
            if (tag.contains("containers", Tag.TAG_LIST)) {
                ListTag list = tag.getList("containers", Tag.TAG_LONG);
                for (int i = 0; i < list.size(); i++) {
                    containers.add(BlockPos.of(((net.minecraft.nbt.LongTag) list.get(i)).getAsLong()));
                }
            }
            return new CentralWarehouse(
                    tag.getUUID("settlementId"),
                    building,
                    instance,
                    ResourceKey.create(Registries.DIMENSION, dimension),
                    BlockPos.of(tag.getLong("origin")),
                    containers,
                    Status.valueOf(tag.getString("status").toUpperCase(java.util.Locale.ROOT)),
                    tag.getString("message"),
                    tag.getLong("updatedTick"));
        } catch (ConstructionDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new ConstructionDataException("malformed warehouse record: " + e.getMessage(), e);
        }
    }
}

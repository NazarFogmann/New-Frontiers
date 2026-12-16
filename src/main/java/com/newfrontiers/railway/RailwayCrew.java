// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/** Persistent NPC railway construction crew. Progress never exceeds physically constructed track. */
public record RailwayCrew(
        UUID id,
        String name,
        UUID settlementId,
        UUID projectId,
        RailwayCrewStatus status,
        ResourceKey<Level> dimension,
        BlockPos position,
        int progress,
        long createdTick,
        long updatedTick,
        String message) {

    public RailwayCrew {
        if (id == null || settlementId == null || status == null || dimension == null) {
            throw new IllegalArgumentException("railway crew identity fields are required");
        }
        name = name == null ? "" : name.trim();
        if (name.isEmpty() || name.length() > 64) {
            throw new IllegalArgumentException("railway crew name is invalid");
        }
        if (progress < 0) {
            throw new IllegalArgumentException("crew progress must not be negative");
        }
        if (createdTick < 0 || updatedTick < createdTick) {
            throw new IllegalArgumentException("invalid railway crew ticks");
        }
        message = message == null ? "" : message;
        if (status == RailwayCrewStatus.ASSIGNED && projectId == null) {
            throw new IllegalArgumentException("assigned railway crew requires a project");
        }
    }

    public static RailwayCrew create(String name, UUID settlementId, ResourceKey<Level> dimension,
            BlockPos position, long tick) {
        return new RailwayCrew(UUID.randomUUID(), name, settlementId, null, RailwayCrewStatus.IDLE,
                dimension, position, 0, tick, tick, "created");
    }

    public RailwayCrew withAssignment(UUID newProjectId, RailwayCrewStatus next, BlockPos newPosition,
            long tick, String nextMessage) {
        return new RailwayCrew(id, name, settlementId, newProjectId, next, dimension,
                newPosition == null ? position : newPosition, progress, createdTick,
                Math.max(tick, updatedTick), nextMessage);
    }

    public RailwayCrew withProgress(int newProgress, BlockPos newPosition, long tick, String nextMessage) {
        if (newProgress < progress) {
            throw new IllegalArgumentException("crew progress cannot move backwards");
        }
        return new RailwayCrew(id, name, settlementId, projectId, status, dimension,
                newPosition == null ? position : newPosition, newProgress, createdTick,
                Math.max(tick, updatedTick), nextMessage);
    }

    public RailwayCrew withStatus(RailwayCrewStatus next, long tick, String nextMessage) {
        return new RailwayCrew(id, name, settlementId, projectId, next, dimension, position, progress,
                createdTick, Math.max(tick, updatedTick), nextMessage);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putString("name", name);
        tag.putUUID("settlement", settlementId);
        RailwayTags.putUuid(tag, "project", projectId);
        tag.putString("status", status.name());
        RailwayTags.putDimension(tag, "dimension", dimension);
        RailwayTags.putBlockPos(tag, "position", position);
        tag.putInt("progress", progress);
        tag.putLong("createdTick", createdTick);
        tag.putLong("updatedTick", updatedTick);
        tag.putString("message", message);
        return tag;
    }

    public static RailwayCrew fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) {
            throw new SettlementDataException("railway crew tag is missing");
        }
        try {
            return new RailwayCrew(
                    tag.getUUID("id"),
                    tag.getString("name"),
                    tag.getUUID("settlement"),
                    RailwayTags.getUuid(tag, "project"),
                    RailwayCrewStatus.parse(tag.getString("status")),
                    RailwayTags.getDimension(tag, "dimension"),
                    RailwayTags.getBlockPos(tag, "position"),
                    tag.getInt("progress"),
                    tag.getLong("createdTick"),
                    tag.getLong("updatedTick"),
                    tag.getString("message"));
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed railway crew: " + e.getMessage(), e);
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/**
 * Persisted railway maintenance request linked to an infrastructure asset and optionally to a
 * construction project, incident and maintenance worker NPC.
 */
public record RailwayMaintenanceRecord(
        UUID id,
        UUID infrastructureId,
        UUID incidentId,
        UUID settlementId,
        ResourceKey<Level> dimension,
        BlockPos anchor,
        RailwayMaintenanceStatus status,
        UUID projectId,
        UUID workerNpcId,
        int priority,
        long createdTick,
        long updatedTick,
        long completedTick,
        String message) {

    public static final int MAX_MESSAGE_LENGTH = 240;
    public static final int MIN_PRIORITY = -100;
    public static final int MAX_PRIORITY = 100;

    public RailwayMaintenanceRecord {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(infrastructureId, "infrastructureId");
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(anchor, "anchor");
        Objects.requireNonNull(status, "status");
        if (priority < MIN_PRIORITY || priority > MAX_PRIORITY) {
            throw new IllegalArgumentException("railway maintenance priority must be -100..100");
        }
        if (createdTick < 0L || updatedTick < 0L || completedTick < 0L) {
            throw new IllegalArgumentException("railway maintenance ticks must not be negative");
        }
        if (updatedTick < createdTick) {
            throw new IllegalArgumentException("railway maintenance updatedTick precedes createdTick");
        }
        if (status.isTerminal()) {
            if (completedTick < updatedTick) {
                throw new IllegalArgumentException(
                        "terminal railway maintenance completedTick precedes updatedTick");
            }
        } else if (completedTick != 0L) {
            throw new IllegalArgumentException(
                    "active railway maintenance must not have a completedTick");
        }
        message = message == null ? "" : message;
        if (message.length() > MAX_MESSAGE_LENGTH) {
            throw new IllegalArgumentException("railway maintenance message is too long");
        }
    }

    public RailwayMaintenanceRecord withStatus(RailwayMaintenanceStatus next, long tick,
            String nextMessage) {
        if (next == null) {
            throw new IllegalArgumentException("railway maintenance status is required");
        }
        long updated = Math.max(tick, updatedTick);
        long completed;
        if (!next.isTerminal()) {
            completed = 0L;
        } else if (status.isTerminal() && status == next && completedTick > 0L) {
            completed = Math.max(completedTick, updated);
        } else {
            completed = updated;
        }
        return new RailwayMaintenanceRecord(id, infrastructureId, incidentId, settlementId, dimension,
                anchor, next, projectId, workerNpcId, priority, createdTick, updated, completed,
                nextMessage);
    }

    public RailwayMaintenanceRecord withProjectId(UUID nextProjectId, long tick, String nextMessage) {
        return new RailwayMaintenanceRecord(id, infrastructureId, incidentId, settlementId, dimension,
                anchor, status, nextProjectId, workerNpcId, priority, createdTick,
                Math.max(tick, updatedTick), completedTick, nextMessage);
    }

    public RailwayMaintenanceRecord withWorkerNpcId(UUID nextWorkerNpcId, long tick,
            String nextMessage) {
        return new RailwayMaintenanceRecord(id, infrastructureId, incidentId, settlementId, dimension,
                anchor, status, projectId, nextWorkerNpcId, priority, createdTick,
                Math.max(tick, updatedTick), completedTick, nextMessage);
    }

    public RailwayMaintenanceRecord withPriority(int nextPriority, long tick, String nextMessage) {
        return new RailwayMaintenanceRecord(id, infrastructureId, incidentId, settlementId, dimension,
                anchor, status, projectId, workerNpcId, nextPriority, createdTick,
                Math.max(tick, updatedTick), completedTick, nextMessage);
    }

    public RailwayMaintenanceRecord withMessage(String nextMessage) {
        return new RailwayMaintenanceRecord(id, infrastructureId, incidentId, settlementId, dimension,
                anchor, status, projectId, workerNpcId, priority, createdTick, updatedTick,
                completedTick, nextMessage);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("infrastructureId", infrastructureId);
        RailwayTags.putUuid(tag, "incidentId", incidentId);
        tag.putUUID("settlementId", settlementId);
        RailwayTags.putDimension(tag, "dimension", dimension);
        tag.putLong("anchor", anchor.asLong());
        tag.putString("status", status.name());
        RailwayTags.putUuid(tag, "projectId", projectId);
        RailwayTags.putUuid(tag, "workerNpcId", workerNpcId);
        tag.putInt("priority", priority);
        tag.putLong("createdTick", createdTick);
        tag.putLong("updatedTick", updatedTick);
        tag.putLong("completedTick", completedTick);
        tag.putString("message", message);
        return tag;
    }

    public static RailwayMaintenanceRecord fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) {
            throw new SettlementDataException("railway maintenance tag is missing");
        }
        try {
            UUID id = requiredUuid(tag, "id");
            UUID infrastructureId = requiredUuid(tag, "infrastructureId");
            UUID incidentId = optionalUuid(tag, "incidentId");
            UUID settlementId = requiredUuid(tag, "settlementId");
            RailwayTags.requireString(tag, "dimension");
            ResourceKey<Level> dimension = RailwayTags.getDimension(tag, "dimension");
            BlockPos anchor = BlockPos.of(RailwayTags.requireLong(tag, "anchor"));
            RailwayMaintenanceStatus status = RailwayMaintenanceStatus.parse(
                    RailwayTags.requireString(tag, "status"));
            UUID projectId = optionalUuid(tag, "projectId");
            UUID workerNpcId = optionalUuid(tag, "workerNpcId");
            int priority = RailwayTags.requireInt(tag, "priority");
            return new RailwayMaintenanceRecord(
                    id,
                    infrastructureId,
                    incidentId,
                    settlementId,
                    dimension,
                    anchor,
                    status,
                    projectId,
                    workerNpcId,
                    priority,
                    RailwayTags.requireLong(tag, "createdTick"),
                    RailwayTags.requireLong(tag, "updatedTick"),
                    RailwayTags.requireLong(tag, "completedTick"),
                    RailwayTags.requireString(tag, "message"));
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException(
                    "malformed railway maintenance record: " + e.getMessage(), e);
        }
    }

    private static UUID requiredUuid(CompoundTag tag, String key) throws SettlementDataException {
        if (!tag.hasUUID(key)) {
            throw new SettlementDataException("missing railway uuid field: " + key);
        }
        UUID value = tag.getUUID(key);
        if (value == null) {
            throw new SettlementDataException("invalid railway uuid field: " + key);
        }
        return value;
    }

    private static UUID optionalUuid(CompoundTag tag, String key) throws SettlementDataException {
        if (!tag.contains(key)) {
            return null;
        }
        if (!tag.hasUUID(key)) {
            throw new SettlementDataException("invalid railway uuid field: " + key);
        }
        UUID value = tag.getUUID(key);
        if (value == null) {
            throw new SettlementDataException("invalid railway uuid field: " + key);
        }
        return value;
    }
}

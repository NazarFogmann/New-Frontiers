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
 * Persisted railway incident report. Open incidents carry no resolution; resolving records the
 * resolution tick and a bounded non-blank explanation.
 */
public record RailwayIncidentRecord(
        UUID id,
        RailwayIncidentType type,
        RailwayIncidentSeverity severity,
        RailwayIncidentSource source,
        RailwayIncidentStatus status,
        UUID infrastructureId,
        UUID referenceId,
        UUID settlementId,
        String factionId,
        ResourceKey<Level> dimension,
        BlockPos position,
        long detectedTick,
        long resolvedTick,
        long createdTick,
        long updatedTick,
        String message,
        String resolution) {

    public static final int MAX_MESSAGE_LENGTH = 240;
    public static final int MAX_RESOLUTION_LENGTH = 240;

    public RailwayIncidentRecord {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(severity, "severity");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(position, "position");
        factionId = factionId == null ? "" : factionId;
        message = message == null ? "" : message;
        resolution = resolution == null ? "" : resolution;
        if (message.length() > MAX_MESSAGE_LENGTH) {
            throw new IllegalArgumentException("railway incident message is too long");
        }
        if (resolution.length() > MAX_RESOLUTION_LENGTH) {
            throw new IllegalArgumentException("railway incident resolution is too long");
        }
        if (detectedTick < 0L || resolvedTick < 0L || createdTick < 0L || updatedTick < 0L) {
            throw new IllegalArgumentException("railway incident ticks must not be negative");
        }
        if (updatedTick < createdTick) {
            throw new IllegalArgumentException("railway incident updatedTick precedes createdTick");
        }
        if (status == RailwayIncidentStatus.OPEN) {
            if (resolvedTick != 0L) {
                throw new IllegalArgumentException("open railway incident must not have a resolved tick");
            }
            if (!resolution.isEmpty()) {
                throw new IllegalArgumentException("open railway incident must not have a resolution");
            }
        } else {
            if (resolvedTick < detectedTick) {
                throw new IllegalArgumentException("railway incident resolvedTick precedes detectedTick");
            }
            if (resolution.isBlank()) {
                throw new IllegalArgumentException("resolved railway incident requires a resolution");
            }
        }
    }

    public RailwayIncidentRecord resolved(long tick, String nextResolution) {
        if (status == RailwayIncidentStatus.RESOLVED) {
            return this;
        }
        return new RailwayIncidentRecord(id, type, severity, source, RailwayIncidentStatus.RESOLVED,
                infrastructureId, referenceId, settlementId, factionId, dimension, position,
                detectedTick, tick, createdTick, Math.max(tick, updatedTick), message, nextResolution);
    }

    public RailwayIncidentRecord withSeverity(RailwayIncidentSeverity next, long tick,
            String nextMessage) {
        if (next == null) {
            throw new IllegalArgumentException("railway incident severity is required");
        }
        return new RailwayIncidentRecord(id, type, next, source, status, infrastructureId,
                referenceId, settlementId, factionId, dimension, position, detectedTick, resolvedTick,
                createdTick, Math.max(tick, updatedTick), nextMessage, resolution);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putString("type", type.name());
        tag.putString("severity", severity.name());
        tag.putString("source", source.name());
        tag.putString("status", status.name());
        RailwayTags.putUuid(tag, "infrastructureId", infrastructureId);
        RailwayTags.putUuid(tag, "referenceId", referenceId);
        RailwayTags.putUuid(tag, "settlementId", settlementId);
        tag.putString("factionId", factionId);
        RailwayTags.putDimension(tag, "dimension", dimension);
        tag.putLong("position", position.asLong());
        tag.putLong("detectedTick", detectedTick);
        tag.putLong("resolvedTick", resolvedTick);
        tag.putLong("createdTick", createdTick);
        tag.putLong("updatedTick", updatedTick);
        tag.putString("message", message);
        tag.putString("resolution", resolution);
        return tag;
    }

    public static RailwayIncidentRecord fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) {
            throw new SettlementDataException("railway incident tag is missing");
        }
        try {
            UUID id = requiredUuid(tag, "id");
            RailwayIncidentType type = RailwayIncidentType.parse(
                    RailwayTags.requireString(tag, "type"));
            RailwayIncidentSeverity severity = RailwayIncidentSeverity.parse(
                    RailwayTags.requireString(tag, "severity"));
            RailwayIncidentSource source = RailwayIncidentSource.parse(
                    RailwayTags.requireString(tag, "source"));
            RailwayIncidentStatus status = RailwayIncidentStatus.parse(
                    RailwayTags.requireString(tag, "status"));
            UUID infrastructureId = optionalUuid(tag, "infrastructureId");
            UUID referenceId = optionalUuid(tag, "referenceId");
            UUID settlementId = optionalUuid(tag, "settlementId");
            String factionId = RailwayTags.requireString(tag, "factionId");
            RailwayTags.requireString(tag, "dimension");
            ResourceKey<Level> dimension = RailwayTags.getDimension(tag, "dimension");
            BlockPos position = BlockPos.of(RailwayTags.requireLong(tag, "position"));
            return new RailwayIncidentRecord(
                    id,
                    type,
                    severity,
                    source,
                    status,
                    infrastructureId,
                    referenceId,
                    settlementId,
                    factionId,
                    dimension,
                    position,
                    RailwayTags.requireLong(tag, "detectedTick"),
                    RailwayTags.requireLong(tag, "resolvedTick"),
                    RailwayTags.requireLong(tag, "createdTick"),
                    RailwayTags.requireLong(tag, "updatedTick"),
                    RailwayTags.requireString(tag, "message"),
                    RailwayTags.requireString(tag, "resolution"));
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed railway incident record: " + e.getMessage(), e);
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

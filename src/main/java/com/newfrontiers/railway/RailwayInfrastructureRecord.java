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
 * Persisted railway infrastructure asset tracked for security and maintenance.
 *
 * <p>Identity, ownership, anchor and status are durable; a missing owner settlement is allowed for
 * historical or unowned infrastructure while still being validated by the world registry on write.
 * Malformed NBT is rejected strictly and quarantined by the world data reader.</p>
 */
public record RailwayInfrastructureRecord(
        UUID id,
        RailwayInfrastructureKind kind,
        UUID settlementId,
        String factionId,
        ResourceKey<Level> dimension,
        BlockPos anchor,
        UUID sourceId,
        RailwayInfrastructureStatus status,
        long lastCheckedTick,
        long lastChangedTick,
        long createdTick,
        long updatedTick,
        String message) {

    public static final int MAX_MESSAGE_LENGTH = 240;

    public RailwayInfrastructureRecord {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(anchor, "anchor");
        Objects.requireNonNull(status, "status");
        factionId = factionId == null ? "" : factionId;
        message = message == null ? "" : message;
        if (message.length() > MAX_MESSAGE_LENGTH) {
            throw new IllegalArgumentException("railway infrastructure message is too long");
        }
        if (lastCheckedTick < 0L || lastChangedTick < 0L || createdTick < 0L || updatedTick < 0L) {
            throw new IllegalArgumentException("railway infrastructure ticks must not be negative");
        }
        if (updatedTick < createdTick) {
            throw new IllegalArgumentException("railway infrastructure updatedTick precedes createdTick");
        }
    }

    public RailwayInfrastructureRecord withStatus(RailwayInfrastructureStatus next, long tick,
            String nextMessage) {
        if (next == null) {
            throw new IllegalArgumentException("railway infrastructure status is required");
        }
        long changed = next == status ? lastChangedTick : tick;
        return new RailwayInfrastructureRecord(id, kind, settlementId, factionId, dimension, anchor,
                sourceId, next, lastCheckedTick, changed, createdTick, Math.max(tick, updatedTick),
                nextMessage);
    }

    public RailwayInfrastructureRecord withChecked(RailwayInfrastructureStatus next, long tick,
            String nextMessage) {
        if (next == null) {
            throw new IllegalArgumentException("railway infrastructure status is required");
        }
        long changed = next == status ? lastChangedTick : tick;
        return new RailwayInfrastructureRecord(id, kind, settlementId, factionId, dimension, anchor,
                sourceId, next, tick, changed, createdTick, Math.max(tick, updatedTick), nextMessage);
    }

    public RailwayInfrastructureRecord withOwner(UUID nextSettlementId, String nextFactionId,
            long tick, String nextMessage) {
        return new RailwayInfrastructureRecord(id, kind, nextSettlementId, nextFactionId, dimension,
                anchor, sourceId, status, lastCheckedTick, lastChangedTick, createdTick,
                Math.max(tick, updatedTick), nextMessage);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putString("kind", kind.name());
        RailwayTags.putUuid(tag, "settlementId", settlementId);
        tag.putString("factionId", factionId);
        RailwayTags.putDimension(tag, "dimension", dimension);
        tag.putLong("anchor", anchor.asLong());
        RailwayTags.putUuid(tag, "sourceId", sourceId);
        tag.putString("status", status.name());
        tag.putLong("lastCheckedTick", lastCheckedTick);
        tag.putLong("lastChangedTick", lastChangedTick);
        tag.putLong("createdTick", createdTick);
        tag.putLong("updatedTick", updatedTick);
        tag.putString("message", message);
        return tag;
    }

    public static RailwayInfrastructureRecord fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) {
            throw new SettlementDataException("railway infrastructure tag is missing");
        }
        try {
            UUID id = requiredUuid(tag, "id");
            RailwayInfrastructureKind kind = RailwayInfrastructureKind.parse(
                    RailwayTags.requireString(tag, "kind"));
            UUID settlementId = optionalUuid(tag, "settlementId");
            String factionId = RailwayTags.requireString(tag, "factionId");
            RailwayTags.requireString(tag, "dimension");
            ResourceKey<Level> dimension = RailwayTags.getDimension(tag, "dimension");
            BlockPos anchor = BlockPos.of(RailwayTags.requireLong(tag, "anchor"));
            UUID sourceId = optionalUuid(tag, "sourceId");
            RailwayInfrastructureStatus status = RailwayInfrastructureStatus.parse(
                    RailwayTags.requireString(tag, "status"));
            return new RailwayInfrastructureRecord(
                    id,
                    kind,
                    settlementId,
                    factionId,
                    dimension,
                    anchor,
                    sourceId,
                    status,
                    RailwayTags.requireLong(tag, "lastCheckedTick"),
                    RailwayTags.requireLong(tag, "lastChangedTick"),
                    RailwayTags.requireLong(tag, "createdTick"),
                    RailwayTags.requireLong(tag, "updatedTick"),
                    RailwayTags.requireString(tag, "message"));
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException(
                    "malformed railway infrastructure record: " + e.getMessage(), e);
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

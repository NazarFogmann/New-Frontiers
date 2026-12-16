// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

/** Persistent railway assignment connecting one logistics request to real stations, train and manifest. */
public record RailwayAssignment(
        UUID id,
        UUID requestId,
        UUID trainId,
        UUID sourceStationId,
        UUID destinationStationId,
        UUID manifestId,
        RailwayAssignmentStatus status,
        long createdTick,
        long updatedTick,
        String message) {

    public RailwayAssignment {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(requestId, "requestId");
        Objects.requireNonNull(sourceStationId, "sourceStationId");
        Objects.requireNonNull(destinationStationId, "destinationStationId");
        Objects.requireNonNull(manifestId, "manifestId");
        Objects.requireNonNull(status, "status");
        if (createdTick < 0 || updatedTick < createdTick) {
            throw new IllegalArgumentException("invalid railway assignment ticks");
        }
        message = message == null ? "" : message;
        if (message.length() > 512) {
            throw new IllegalArgumentException("railway assignment message is too long");
        }
    }

    public RailwayAssignment withStatus(RailwayAssignmentStatus next, long tick, String newMessage) {
        if (!status.canTransitionTo(next)) {
            throw new IllegalStateException("invalid railway assignment transition " + status + " -> " + next);
        }
        return new RailwayAssignment(id, requestId, trainId, sourceStationId, destinationStationId,
                manifestId, next, createdTick, Math.max(tick, createdTick), newMessage);
    }

    public RailwayAssignment withTrain(UUID nextTrainId, long tick, String newMessage) {
        return new RailwayAssignment(id, requestId, nextTrainId, sourceStationId, destinationStationId,
                manifestId, status, createdTick, Math.max(tick, createdTick), newMessage);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("requestId", requestId);
        if (trainId != null) {
            tag.putUUID("trainId", trainId);
        }
        tag.putUUID("sourceStationId", sourceStationId);
        tag.putUUID("destinationStationId", destinationStationId);
        tag.putUUID("manifestId", manifestId);
        tag.putString("status", status.name());
        tag.putLong("createdTick", createdTick);
        tag.putLong("updatedTick", updatedTick);
        tag.putString("message", message);
        return tag;
    }

    public static RailwayAssignment fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) {
            throw new SettlementDataException("railway assignment tag is missing");
        }
        try {
            UUID trainId = tag.contains("trainId", Tag.TAG_INT_ARRAY) ? tag.getUUID("trainId") : null;
            return new RailwayAssignment(tag.getUUID("id"), tag.getUUID("requestId"), trainId,
                    tag.getUUID("sourceStationId"), tag.getUUID("destinationStationId"),
                    tag.getUUID("manifestId"), RailwayAssignmentStatus.parse(tag.getString("status")),
                    tag.getLong("createdTick"), tag.getLong("updatedTick"), tag.getString("message"));
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed railway assignment: " + e.getMessage(), e);
        }
    }
}

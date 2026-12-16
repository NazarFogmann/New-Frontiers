// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

/**
 * Persistent New Frontiers association with a real Create train UUID.
 *
 * <p>Schedule ownership stores the original Create schedule and the schedule New Frontiers installed.
 * Restoration is only allowed when the live schedule still matches the installed snapshot.</p>
 */
public record RailwayTrain(
        UUID trainId,
        String name,
        RailwayTrainStatus status,
        boolean scheduleOwned,
        CompoundTag originalSchedule,
        CompoundTag installedSchedule,
        long createdTick,
        long updatedTick,
        String message) {

    public RailwayTrain {
        Objects.requireNonNull(trainId, "trainId");
        name = name == null ? "" : name;
        Objects.requireNonNull(status, "status");
        originalSchedule = originalSchedule == null ? new CompoundTag() : originalSchedule.copy();
        installedSchedule = installedSchedule == null ? new CompoundTag() : installedSchedule.copy();
        if (createdTick < 0 || updatedTick < createdTick) {
            throw new IllegalArgumentException("invalid railway train ticks");
        }
        message = message == null ? "" : message;
        if (message.length() > 512) {
            throw new IllegalArgumentException("railway train message is too long");
        }
    }

    public RailwayTrain withStatus(RailwayTrainStatus next, long tick, String newMessage) {
        return new RailwayTrain(trainId, name, next, scheduleOwned, originalSchedule, installedSchedule,
                createdTick, Math.max(tick, createdTick), newMessage);
    }

    /**
     * Released state: the train keeps its registration so it can be reassigned, but schedule
     * ownership and the captured schedules are cleared.
     */
    public RailwayTrain released(RailwayTrainStatus next, long tick, String newMessage) {
        return new RailwayTrain(trainId, name, next, false, new CompoundTag(), new CompoundTag(),
                createdTick, Math.max(tick, createdTick), newMessage);
    }

    public RailwayTrain withSchedule(boolean owned, CompoundTag original, CompoundTag installed,
            long tick, String newMessage) {
        return new RailwayTrain(trainId, name, status, owned, original, installed, createdTick,
                Math.max(tick, createdTick), newMessage);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("trainId", trainId);
        tag.putString("name", name);
        tag.putString("status", status.name());
        tag.putBoolean("scheduleOwned", scheduleOwned);
        tag.put("originalSchedule", originalSchedule.copy());
        tag.put("installedSchedule", installedSchedule.copy());
        tag.putLong("createdTick", createdTick);
        tag.putLong("updatedTick", updatedTick);
        tag.putString("message", message);
        return tag;
    }

    public static RailwayTrain fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) {
            throw new SettlementDataException("railway train tag is missing");
        }
        try {
            CompoundTag original = tag.contains("originalSchedule", Tag.TAG_COMPOUND)
                    ? tag.getCompound("originalSchedule").copy() : new CompoundTag();
            CompoundTag installed = tag.contains("installedSchedule", Tag.TAG_COMPOUND)
                    ? tag.getCompound("installedSchedule").copy() : new CompoundTag();
            return new RailwayTrain(tag.getUUID("trainId"), tag.getString("name"),
                    RailwayTrainStatus.valueOf(tag.getString("status")),
                    tag.getBoolean("scheduleOwned"), original, installed,
                    tag.getLong("createdTick"), tag.getLong("updatedTick"), tag.getString("message"));
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed railway train: " + e.getMessage(), e);
        }
    }
}

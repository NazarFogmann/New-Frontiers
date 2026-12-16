// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import java.util.UUID;
import net.minecraft.nbt.CompoundTag;

/** Administrative worker assignment. It does not imply physical NPC carrying or AI. */
public record WorkerAssignment(
        UUID id,
        UUID npcId,
        UUID projectId,
        String role,
        Status status,
        long createdTick) {

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("npcId", npcId);
        tag.putUUID("projectId", projectId);
        tag.putString("role", role == null ? "builder" : role);
        tag.putString("status", status.name());
        tag.putLong("createdTick", createdTick);
        return tag;
    }

    public static WorkerAssignment fromTag(CompoundTag tag) {
        return new WorkerAssignment(tag.getUUID("id"), tag.getUUID("npcId"), tag.getUUID("projectId"),
                tag.getString("role"), Status.valueOf(tag.getString("status")), tag.getLong("createdTick"));
    }

    public enum Status {
        ASSIGNED,
        ACTIVE,
        RELEASED
    }
}

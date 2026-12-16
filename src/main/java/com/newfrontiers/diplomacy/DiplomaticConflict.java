// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.diplomacy;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

/** Immutable persisted diplomatic conflict. No military simulation is attached. */
public record DiplomaticConflict(
        UUID id,
        ConflictType type,
        ConflictStatus status,
        ResourceLocation initiator,
        Set<ResourceLocation> participants,
        long createdTick,
        long startedTick,
        long endedTick,
        String note) {

    public DiplomaticConflict {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(initiator, "initiator");
        participants = canonical(participants);
        if (participants.size() < 2) {
            throw new IllegalArgumentException("conflict needs at least two participants");
        }
        if (!participants.contains(initiator)) {
            throw new IllegalArgumentException("initiator must be a participant");
        }
        if (createdTick < 0 || startedTick < 0 || endedTick < 0) {
            throw new IllegalArgumentException("conflict ticks must not be negative");
        }
        note = note == null ? "" : note;
    }

    private static Set<ResourceLocation> canonical(Set<ResourceLocation> values) {
        if (values == null) {
            throw new IllegalArgumentException("participants are required");
        }
        return Collections.unmodifiableSet(new LinkedHashSet<>(values.stream()
                .sorted((a, b) -> a.toString().compareTo(b.toString()))
                .toList()));
    }

    public boolean includes(ResourceLocation bloc) {
        return bloc != null && participants.contains(bloc);
    }

    public boolean involves(ResourceLocation a, ResourceLocation b) {
        return a != null && b != null && participants.contains(a) && participants.contains(b);
    }

    public DiplomaticConflict withStatus(ConflictStatus next, long tick, String message) {
        if (!status.canTransitionTo(next)) {
            throw new IllegalStateException("invalid conflict transition " + status + " -> " + next);
        }
        long started = startedTick;
        long ended = endedTick;
        if (next == ConflictStatus.ACTIVE && started == 0) {
            started = tick;
        }
        if (next == ConflictStatus.RESOLVED || next == ConflictStatus.TERMINATED) {
            ended = tick;
        }
        return new DiplomaticConflict(id, type, next, initiator, participants, createdTick,
                started, ended, message);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putString("type", type.name());
        tag.putString("status", status.name());
        tag.putString("initiator", initiator.toString());
        ListTag list = new ListTag();
        participants.stream().map(ResourceLocation::toString)
                .forEach(value -> list.add(StringTag.valueOf(value)));
        tag.put("participants", list);
        tag.putLong("createdTick", createdTick);
        tag.putLong("startedTick", startedTick);
        tag.putLong("endedTick", endedTick);
        tag.putString("note", note);
        return tag;
    }

    public static DiplomaticConflict fromTag(CompoundTag tag) throws SettlementDataException {
        try {
            ResourceLocation initiator = ResourceLocation.tryParse(tag.getString("initiator"));
            if (initiator == null) {
                throw new SettlementDataException("invalid conflict initiator");
            }
            Set<ResourceLocation> participants = new LinkedHashSet<>();
            ListTag list = tag.getList("participants", Tag.TAG_STRING);
            for (int i = 0; i < list.size(); i++) {
                ResourceLocation id = ResourceLocation.tryParse(list.getString(i));
                if (id == null) {
                    throw new SettlementDataException("invalid conflict participant");
                }
                participants.add(id);
            }
            return new DiplomaticConflict(tag.getUUID("id"),
                    ConflictType.valueOf(tag.getString("type")),
                    ConflictStatus.valueOf(tag.getString("status")),
                    initiator, participants, tag.getLong("createdTick"),
                    tag.getLong("startedTick"), tag.getLong("endedTick"), tag.getString("note"));
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed diplomatic conflict: " + e.getMessage(), e);
        }
    }
}

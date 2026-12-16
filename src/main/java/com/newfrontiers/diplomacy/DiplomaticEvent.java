// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.diplomacy;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

/** Immutable persisted diplomatic history event. */
public record DiplomaticEvent(
        UUID id,
        DiplomaticEventType type,
        String subjectId,
        Set<ResourceLocation> participants,
        long tick,
        String before,
        String after,
        String detail) {

    public DiplomaticEvent {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(type, "type");
        subjectId = subjectId == null ? "" : subjectId;
        participants = participants == null ? Set.of() : Set.copyOf(participants);
        before = before == null ? "" : before;
        after = after == null ? "" : after;
        detail = detail == null ? "" : detail;
        if (tick < 0) {
            throw new IllegalArgumentException("event tick must not be negative");
        }
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putString("type", type.name());
        tag.putString("subject", subjectId);
        ListTag participantList = new ListTag();
        participants.stream().map(ResourceLocation::toString).sorted()
                .forEach(value -> participantList.add(StringTag.valueOf(value)));
        tag.put("participants", participantList);
        tag.putLong("tick", tick);
        tag.putString("before", before);
        tag.putString("after", after);
        tag.putString("detail", detail);
        return tag;
    }

    public static DiplomaticEvent fromTag(CompoundTag tag) throws SettlementDataException {
        try {
            UUID id = tag.getUUID("id");
            DiplomaticEventType type = DiplomaticEventType.valueOf(tag.getString("type"));
            Set<ResourceLocation> participants = new LinkedHashSet<>();
            ListTag list = tag.getList("participants", Tag.TAG_STRING);
            for (int i = 0; i < list.size(); i++) {
                ResourceLocation idValue = ResourceLocation.tryParse(list.getString(i));
                if (idValue == null) {
                    throw new SettlementDataException("invalid diplomatic event participant");
                }
                participants.add(idValue);
            }
            return new DiplomaticEvent(id, type, tag.getString("subject"), participants,
                    tag.getLong("tick"), tag.getString("before"), tag.getString("after"),
                    tag.getString("detail"));
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed diplomatic event: " + e.getMessage(), e);
        }
    }
}

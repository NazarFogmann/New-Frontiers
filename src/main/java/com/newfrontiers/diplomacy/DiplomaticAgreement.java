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

/** Immutable persisted diplomatic agreement. Participants are canonicalised by bloc id. */
public record DiplomaticAgreement(
        UUID id,
        AgreementType type,
        Set<ResourceLocation> participants,
        AgreementStatus status,
        AgreementTerms terms,
        long proposedTick,
        long activatedTick,
        long expiresTick,
        long terminatedTick,
        String note) {

    public DiplomaticAgreement {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(terms, "terms");
        participants = canonical(participants);
        if (participants.size() < 2) {
            throw new IllegalArgumentException("agreement needs at least two participants");
        }
        if (proposedTick < 0 || activatedTick < 0 || expiresTick < 0 || terminatedTick < 0) {
            throw new IllegalArgumentException("agreement ticks must not be negative");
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

    public boolean isActive() {
        return status == AgreementStatus.ACTIVE;
    }

    public boolean isPending() {
        return status == AgreementStatus.PROPOSED;
    }

    public boolean isExpired(long now) {
        return isActive() && expiresTick > 0 && now >= expiresTick;
    }

    public boolean includes(ResourceLocation bloc) {
        return bloc != null && participants.contains(bloc);
    }

    public DiplomaticAgreement withStatus(AgreementStatus next, long tick, String message) {
        if (!status.canTransitionTo(next)) {
            throw new IllegalStateException("invalid agreement transition " + status + " -> " + next);
        }
        long activated = activatedTick;
        long terminated = terminatedTick;
        if (next == AgreementStatus.ACTIVE) {
            activated = tick;
        } else if (next == AgreementStatus.EXPIRED || next == AgreementStatus.TERMINATED
                || next == AgreementStatus.REJECTED) {
            terminated = tick;
        }
        return new DiplomaticAgreement(id, type, participants, next, terms, proposedTick,
                activated, expiresTick, terminated, message);
    }

    public DiplomaticAgreement withParticipants(Set<ResourceLocation> next, long tick, String message) {
        return new DiplomaticAgreement(id, type, next, status, terms, proposedTick,
                activatedTick, expiresTick, terminatedTick, message);
    }

    public DiplomaticAgreement withTerms(AgreementTerms nextTerms) {
        return new DiplomaticAgreement(id, type, participants, status, nextTerms, proposedTick,
                activatedTick, expiresTick, terminatedTick, note);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putString("type", type.name());
        ListTag list = new ListTag();
        participants.stream().map(ResourceLocation::toString)
                .forEach(value -> list.add(StringTag.valueOf(value)));
        tag.put("participants", list);
        tag.putString("status", status.name());
        tag.put("terms", terms.toTag());
        tag.putLong("proposedTick", proposedTick);
        tag.putLong("activatedTick", activatedTick);
        tag.putLong("expiresTick", expiresTick);
        tag.putLong("terminatedTick", terminatedTick);
        tag.putString("note", note);
        return tag;
    }

    public static DiplomaticAgreement fromTag(CompoundTag tag) throws SettlementDataException {
        try {
            Set<ResourceLocation> participants = new LinkedHashSet<>();
            ListTag list = tag.getList("participants", Tag.TAG_STRING);
            for (int i = 0; i < list.size(); i++) {
                ResourceLocation id = ResourceLocation.tryParse(list.getString(i));
                if (id == null) {
                    throw new SettlementDataException("invalid agreement participant");
                }
                participants.add(id);
            }
            return new DiplomaticAgreement(
                    tag.getUUID("id"),
                    AgreementType.valueOf(tag.getString("type")),
                    participants,
                    AgreementStatus.valueOf(tag.getString("status")),
                    AgreementTerms.fromTag(tag.getCompound("terms")),
                    tag.getLong("proposedTick"),
                    tag.getLong("activatedTick"),
                    tag.getLong("expiresTick"),
                    tag.getLong("terminatedTick"),
                    tag.getString("note"));
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed diplomatic agreement: " + e.getMessage(), e);
        }
    }
}

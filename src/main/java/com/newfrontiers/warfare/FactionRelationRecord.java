// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.warfare;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;

public record FactionRelationRecord(
        UUID id,
        ResourceLocation blocA,
        ResourceLocation blocB,
        RelationState state,
        int relationScore,
        UUID warId,
        long updatedTick,
        String reason) {

    public enum RelationState {
        ALLIED,
        NEUTRAL,
        HOSTILE,
        WAR,
        CEASEFIRE
    }

    public FactionRelationRecord {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(blocA, "blocA");
        Objects.requireNonNull(blocB, "blocB");
        if (blocA.equals(blocB)) {
            throw new IllegalArgumentException("faction relation cannot reference the same bloc");
        }
        Objects.requireNonNull(state, "state");
        relationScore = Math.max(-100, Math.min(100, relationScore));
        if (updatedTick < 0L) {
            throw new IllegalArgumentException("updatedTick must not be negative");
        }
        reason = reason == null ? "" : reason;
    }

    public static String canonicalKey(ResourceLocation a, ResourceLocation b) {
        if (a == null || b == null || a.equals(b)) {
            return null;
        }
        return a.toString().compareTo(b.toString()) <= 0
                ? a.toString() + "|" + b.toString()
                : b.toString() + "|" + a.toString();
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putString("blocA", blocA.toString());
        tag.putString("blocB", blocB.toString());
        tag.putString("state", state.name());
        tag.putInt("relationScore", relationScore);
        if (warId != null) {
            tag.putUUID("warId", warId);
        }
        tag.putLong("updatedTick", updatedTick);
        tag.putString("reason", reason);
        return tag;
    }

    public static FactionRelationRecord fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null || !tag.hasUUID("id")) {
            throw new SettlementDataException("faction relation identity is missing");
        }
        try {
            ResourceLocation a = ResourceLocation.tryParse(tag.getString("blocA"));
            ResourceLocation b = ResourceLocation.tryParse(tag.getString("blocB"));
            if (a == null || b == null) {
                throw new SettlementDataException("faction relation bloc id is invalid");
            }
            return new FactionRelationRecord(tag.getUUID("id"), a, b,
                    RelationState.valueOf(tag.getString("state")), tag.getInt("relationScore"),
                    tag.hasUUID("warId") ? tag.getUUID("warId") : null,
                    tag.getLong("updatedTick"), tag.getString("reason"));
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed faction relation: " + e.getMessage(), e);
        }
    }
}

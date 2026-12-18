// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.warfare;

import com.newfrontiers.settlement.SettlementDataException;
import net.minecraft.core.BlockPos;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

public record BattleRecord(
        UUID id,
        UUID campaignId,
        ResourceLocation attackerFaction,
        ResourceLocation defenderFaction,
        BattleStatus status,
        ResourceKey<Level> dimension,
        BlockPos center,
        int radius,
        List<UUID> formationIds,
        UUID forwardHeadquartersId,
        long startTick,
        long updatedTick,
        long endedTick,
        String outcome,
        String message) {

    public enum BattleStatus {
        ACTIVE,
        PAUSED,
        RESOLVED,
        CANCELLED
    }

    public BattleRecord {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(attackerFaction, "attackerFaction");
        Objects.requireNonNull(defenderFaction, "defenderFaction");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(center, "center");
        if (radius <= 0 || radius > 128) {
            throw new IllegalArgumentException("battle radius must be in [1, 128]");
        }
        formationIds = formationIds == null ? List.of() : List.copyOf(formationIds);
        if (startTick < 0L || updatedTick < 0L || endedTick < 0L) {
            throw new IllegalArgumentException("battle times must not be negative");
        }
        outcome = outcome == null ? "" : outcome;
        message = message == null ? "" : message;
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        if (campaignId != null) tag.putUUID("campaignId", campaignId);
        tag.putString("attackerFaction", attackerFaction.toString());
        tag.putString("defenderFaction", defenderFaction.toString());
        tag.putString("status", status.name());
        tag.putString("dimension", dimension.location().toString());
        tag.putLong("center", center.asLong());
        tag.putInt("radius", radius);
        ListTag formations = new ListTag();
        for (UUID id : formationIds) {
            CompoundTag entry = new CompoundTag();
            entry.putUUID("id", id);
            formations.add(entry);
        }
        tag.put("formations", formations);
        if (forwardHeadquartersId != null) tag.putUUID("forwardHeadquartersId", forwardHeadquartersId);
        tag.putLong("startTick", startTick);
        tag.putLong("updatedTick", updatedTick);
        tag.putLong("endedTick", endedTick);
        tag.putString("outcome", outcome);
        tag.putString("message", message);
        return tag;
    }

    public static BattleRecord fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null || !tag.hasUUID("id")) {
            throw new SettlementDataException("battle identity is missing");
        }
        try {
            ResourceLocation dim = ResourceLocation.tryParse(tag.getString("dimension"));
            if (dim == null) {
                throw new SettlementDataException("battle dimension is invalid");
            }
            List<UUID> formations = new ArrayList<>();
            ListTag list = tag.getList("formations", 10);
            for (int i = 0; i < list.size(); i++) formations.add(list.getCompound(i).getUUID("id"));
            return new BattleRecord(tag.getUUID("id"),
                    tag.hasUUID("campaignId") ? tag.getUUID("campaignId") : null,
                    ResourceLocation.tryParse(tag.getString("attackerFaction")),
                    ResourceLocation.tryParse(tag.getString("defenderFaction")),
                    BattleStatus.valueOf(tag.getString("status")),
                    ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION, dim),
                    BlockPos.of(tag.getLong("center")), tag.getInt("radius"), formations,
                    tag.hasUUID("forwardHeadquartersId") ? tag.getUUID("forwardHeadquartersId") : null,
                    tag.getLong("startTick"), tag.getLong("updatedTick"), tag.getLong("endedTick"),
                    tag.getString("outcome"), tag.getString("message"));
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed battle record: " + e.getMessage(), e);
        }
    }
}

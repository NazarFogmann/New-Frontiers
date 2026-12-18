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

public record CampaignRecord(
        UUID id,
        UUID warId,
        ResourceLocation attackerFaction,
        ResourceLocation defenderFaction,
        CampaignType type,
        CampaignStatus status,
        UUID targetSettlementId,
        UUID targetOutpostId,
        UUID targetFormationId,
        ResourceKey<Level> dimension,
        BlockPos objective,
        List<UUID> formationIds,
        int attempt,
        long retryAfterTick,
        long occupationProgressTicks,
        long occupationRequiredTicks,
        long createdTick,
        long updatedTick,
        long completedTick,
        String outcome,
        String message) {

    public enum CampaignType {
        CAPTURE_SETTLEMENT,
        CAPTURE_OUTPOST,
        DEFEND_SETTLEMENT,
        DEFEND_OUTPOST,
        DESTROY_MILITARY_FORCE
    }

    public enum CampaignStatus {
        PLANNING,
        MOBILIZING,
        MARCHING,
        ENGAGING,
        SECURING,
        COMPLETED,
        FAILED,
        PAUSED,
        CANCELLED,
        WAITING_FOR_LOADED_AREA
    }

    public CampaignRecord {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(warId, "warId");
        Objects.requireNonNull(attackerFaction, "attackerFaction");
        Objects.requireNonNull(defenderFaction, "defenderFaction");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(objective, "objective");
        formationIds = formationIds == null ? List.of() : List.copyOf(formationIds);
        if (attempt < 0 || retryAfterTick < 0L || occupationProgressTicks < 0L
                || occupationRequiredTicks <= 0L || createdTick < 0L || updatedTick < 0L
                || completedTick < 0L) {
            throw new IllegalArgumentException("campaign counters/ticks must not be negative");
        }
        outcome = outcome == null ? "" : outcome;
        message = message == null ? "" : message;
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("warId", warId);
        tag.putString("attackerFaction", attackerFaction.toString());
        tag.putString("defenderFaction", defenderFaction.toString());
        tag.putString("type", type.name());
        tag.putString("status", status.name());
        if (targetSettlementId != null) tag.putUUID("targetSettlementId", targetSettlementId);
        if (targetOutpostId != null) tag.putUUID("targetOutpostId", targetOutpostId);
        if (targetFormationId != null) tag.putUUID("targetFormationId", targetFormationId);
        tag.putString("dimension", dimension.location().toString());
        tag.putLong("objective", objective.asLong());
        ListTag formations = new ListTag();
        for (UUID formationId : formationIds) {
            CompoundTag entry = new CompoundTag();
            entry.putUUID("id", formationId);
            formations.add(entry);
        }
        tag.put("formations", formations);
        tag.putInt("attempt", attempt);
        tag.putLong("retryAfterTick", retryAfterTick);
        tag.putLong("occupationProgressTicks", occupationProgressTicks);
        tag.putLong("occupationRequiredTicks", occupationRequiredTicks);
        tag.putLong("createdTick", createdTick);
        tag.putLong("updatedTick", updatedTick);
        tag.putLong("completedTick", completedTick);
        tag.putString("outcome", outcome);
        tag.putString("message", message);
        return tag;
    }

    public static CampaignRecord fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null || !tag.hasUUID("id") || !tag.hasUUID("warId")) {
            throw new SettlementDataException("campaign identity is missing");
        }
        try {
            ResourceLocation attacker = ResourceLocation.tryParse(tag.getString("attackerFaction"));
            ResourceLocation defender = ResourceLocation.tryParse(tag.getString("defenderFaction"));
            ResourceLocation dim = ResourceLocation.tryParse(tag.getString("dimension"));
            if (attacker == null || defender == null || dim == null) {
                throw new SettlementDataException("campaign faction or dimension is invalid");
            }
            List<UUID> formations = new ArrayList<>();
            ListTag list = tag.getList("formations", 10);
            for (int i = 0; i < list.size(); i++) {
                formations.add(list.getCompound(i).getUUID("id"));
            }
            return new CampaignRecord(tag.getUUID("id"), tag.getUUID("warId"), attacker, defender,
                    CampaignType.valueOf(tag.getString("type")),
                    CampaignStatus.valueOf(tag.getString("status")),
                    tag.hasUUID("targetSettlementId") ? tag.getUUID("targetSettlementId") : null,
                    tag.hasUUID("targetOutpostId") ? tag.getUUID("targetOutpostId") : null,
                    tag.hasUUID("targetFormationId") ? tag.getUUID("targetFormationId") : null,
                    ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION, dim),
                    BlockPos.of(tag.getLong("objective")), formations, tag.getInt("attempt"),
                    tag.getLong("retryAfterTick"), tag.getLong("occupationProgressTicks"),
                    tag.getLong("occupationRequiredTicks"), tag.getLong("createdTick"),
                    tag.getLong("updatedTick"), tag.getLong("completedTick"), tag.getString("outcome"),
                    tag.getString("message"));
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed campaign record: " + e.getMessage(), e);
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.warfare;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;

public record WarRecord(
        UUID id,
        ResourceLocation aggressorFaction,
        ResourceLocation defenderFaction,
        WarCause cause,
        WarStatus status,
        long startTick,
        long updatedTick,
        List<UUID> campaignIds,
        String outcome,
        long endedTick,
        String message) {

    public enum WarCause {
        TERRITORIAL_CLAIM,
        STRATEGIC_OBJECTIVE,
        BORDER_INCIDENT,
        RETALIATION,
        ADMINISTRATIVE,
        OTHER
    }

    public enum WarStatus {
        DECLARED,
        ACTIVE,
        CEASEFIRE,
        ENDED
    }

    public WarRecord {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(aggressorFaction, "aggressorFaction");
        Objects.requireNonNull(defenderFaction, "defenderFaction");
        if (aggressorFaction.equals(defenderFaction)) {
            throw new IllegalArgumentException("war factions must differ");
        }
        Objects.requireNonNull(cause, "cause");
        Objects.requireNonNull(status, "status");
        campaignIds = campaignIds == null ? List.of() : List.copyOf(campaignIds);
        if (startTick < 0L || updatedTick < 0L || endedTick < 0L) {
            throw new IllegalArgumentException("war times must not be negative");
        }
        outcome = outcome == null ? "" : outcome;
        message = message == null ? "" : message;
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putString("aggressorFaction", aggressorFaction.toString());
        tag.putString("defenderFaction", defenderFaction.toString());
        tag.putString("cause", cause.name());
        tag.putString("status", status.name());
        tag.putLong("startTick", startTick);
        tag.putLong("updatedTick", updatedTick);
        ListTag campaigns = new ListTag();
        for (UUID campaignId : campaignIds) {
            CompoundTag entry = new CompoundTag();
            entry.putUUID("id", campaignId);
            campaigns.add(entry);
        }
        tag.put("campaigns", campaigns);
        tag.putString("outcome", outcome);
        tag.putLong("endedTick", endedTick);
        tag.putString("message", message);
        return tag;
    }

    public static WarRecord fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null || !tag.hasUUID("id")) {
            throw new SettlementDataException("war identity is missing");
        }
        try {
            ResourceLocation aggressor = ResourceLocation.tryParse(tag.getString("aggressorFaction"));
            ResourceLocation defender = ResourceLocation.tryParse(tag.getString("defenderFaction"));
            if (aggressor == null || defender == null) {
                throw new SettlementDataException("war faction id is invalid");
            }
            List<UUID> campaigns = new ArrayList<>();
            for (int i = 0; i < tag.getList("campaigns", 10).size(); i++) {
                campaigns.add(tag.getList("campaigns", 10).getCompound(i).getUUID("id"));
            }
            return new WarRecord(tag.getUUID("id"), aggressor, defender,
                    WarCause.valueOf(tag.getString("cause")), WarStatus.valueOf(tag.getString("status")),
                    tag.getLong("startTick"), tag.getLong("updatedTick"), campaigns,
                    tag.getString("outcome"), tag.getLong("endedTick"), tag.getString("message"));
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed war record: " + e.getMessage(), e);
        }
    }
}

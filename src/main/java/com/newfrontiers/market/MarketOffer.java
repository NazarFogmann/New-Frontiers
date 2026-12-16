// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.market;

import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;

/** Persistent bounded player-facing market offer created by a settlement. */
public record MarketOffer(
        UUID id,
        UUID settlementId,
        OfferType type,
        ResourceLocation requestItem,
        int rawQuantity,
        ResourceLocation rewardItem,
        int rewardItemCount,
        long creditPrice,
        long budgetRemaining,
        int maxUnits,
        int remainingUnits,
        int demandLevel,
        BlockPos storagePos,
        OfferStatus status,
        long createdTick,
        long updatedTick,
        long expiresTick,
        String message) {

    public MarketOffer {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(requestItem, "requestItem");
        Objects.requireNonNull(storagePos, "storagePos");
        Objects.requireNonNull(status, "status");
        if (rawQuantity <= 0 || maxUnits <= 0 || maxUnits > 64 || remainingUnits < 0
                || remainingUnits > maxUnits) {
            throw new IllegalArgumentException("market offer quantities are out of bounds");
        }
        if (rewardItemCount < 0) {
            throw new IllegalArgumentException("reward item count must not be negative");
        }
        if (creditPrice < 0L || budgetRemaining < 0L) {
            throw new IllegalArgumentException("market prices/budget must not be negative");
        }
        if (type == OfferType.RAW_FOR_FINISHED) {
            if (rewardItem == null || rewardItemCount != 1 || creditPrice != 0L) {
                throw new IllegalArgumentException("finished exchange requires one finished reward item and no credits");
            }
        } else if (rewardItem != null || rewardItemCount != 0 || creditPrice <= 0L) {
            throw new IllegalArgumentException("credit offers require a positive credit price and no item reward");
        }
        demandLevel = Math.max(1, Math.min(5, demandLevel));
        createdTick = Math.max(0L, createdTick);
        updatedTick = Math.max(createdTick, updatedTick);
        expiresTick = Math.max(0L, expiresTick);
        message = message == null ? "" : message;
    }

    public boolean isExpired(long now) {
        return expiresTick > 0L && now >= expiresTick;
    }

    public int totalRequestedQuantity(int units) {
        try {
            return Math.multiplyExact(rawQuantity, units);
        } catch (ArithmeticException e) {
            return Integer.MAX_VALUE;
        }
    }

    public long creditCost(int units) {
        try {
            return Math.multiplyExact(creditPrice, (long) units);
        } catch (ArithmeticException e) {
            return Long.MAX_VALUE;
        }
    }

    public MarketOffer afterTrade(int units, long now, String note) {
        int nextRemaining = Math.max(0, remainingUnits - units);
        long nextBudget = type == OfferType.SETTLEMENT_BUYS_RAW
                ? Math.max(0L, budgetRemaining - creditCost(units)) : budgetRemaining;
        OfferStatus nextStatus = nextRemaining == 0 ? OfferStatus.EXHAUSTED : status;
        return new MarketOffer(id, settlementId, type, requestItem, rawQuantity, rewardItem, rewardItemCount,
                creditPrice, nextBudget, maxUnits, nextRemaining, demandLevel, storagePos, nextStatus,
                createdTick, Math.max(updatedTick, now), expiresTick, note);
    }

    public MarketOffer withState(OfferStatus nextStatus, int nextRemaining, long nextBudget,
            long nextPrice, int nextDemand, long nextExpires, long now, String note) {
        return new MarketOffer(id, settlementId, type, requestItem, rawQuantity, rewardItem, rewardItemCount,
                nextPrice, nextBudget, maxUnits, nextRemaining, nextDemand, storagePos, nextStatus,
                createdTick, Math.max(updatedTick, now), nextExpires, note);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("settlementId", settlementId);
        tag.putString("type", type.name());
        tag.putString("requestItem", requestItem.toString());
        tag.putInt("rawQuantity", rawQuantity);
        if (rewardItem != null) {
            tag.putString("rewardItem", rewardItem.toString());
        }
        tag.putInt("rewardItemCount", rewardItemCount);
        tag.putLong("creditPrice", creditPrice);
        tag.putLong("budgetRemaining", budgetRemaining);
        tag.putInt("maxUnits", maxUnits);
        tag.putInt("remainingUnits", remainingUnits);
        tag.putInt("demandLevel", demandLevel);
        tag.putLong("storagePos", storagePos.asLong());
        tag.putString("status", status.name());
        tag.putLong("createdTick", createdTick);
        tag.putLong("updatedTick", updatedTick);
        tag.putLong("expiresTick", expiresTick);
        tag.putString("message", message);
        return tag;
    }

    public static MarketOffer fromTag(CompoundTag tag) {
        if (tag == null || !tag.hasUUID("id") || !tag.hasUUID("settlementId")) {
            throw new IllegalArgumentException("market offer identity is missing");
        }
        ResourceLocation request = ResourceLocation.tryParse(tag.getString("requestItem"));
        ResourceLocation reward = tag.contains("rewardItem") ? ResourceLocation.tryParse(tag.getString("rewardItem")) : null;
        if (request == null || (tag.contains("rewardItem") && reward == null)) {
            throw new IllegalArgumentException("market offer item id is invalid");
        }
        try {
            return new MarketOffer(tag.getUUID("id"), tag.getUUID("settlementId"),
                    OfferType.valueOf(tag.getString("type")), request, tag.getInt("rawQuantity"),
                    reward, tag.getInt("rewardItemCount"), tag.getLong("creditPrice"),
                    tag.getLong("budgetRemaining"), tag.getInt("maxUnits"), tag.getInt("remainingUnits"),
                    tag.getInt("demandLevel"), BlockPos.of(tag.getLong("storagePos")),
                    OfferStatus.valueOf(tag.getString("status")), tag.getLong("createdTick"),
                    tag.getLong("updatedTick"), tag.getLong("expiresTick"), tag.getString("message"));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("malformed market offer: " + e.getMessage(), e);
        }
    }
}

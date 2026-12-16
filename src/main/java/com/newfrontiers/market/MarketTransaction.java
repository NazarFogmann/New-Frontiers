// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.market;

import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;

/** Replay-safe audit record for a completed physical market transfer. */
public record MarketTransaction(
        UUID id,
        UUID offerId,
        UUID settlementId,
        UUID playerId,
        OfferType type,
        ResourceLocation requestItem,
        int requestQuantity,
        ResourceLocation rewardItem,
        int rewardQuantity,
        long credits,
        long tick,
        String detail) {

    public MarketTransaction {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(offerId, "offerId");
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(playerId, "playerId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(requestItem, "requestItem");
        if (requestQuantity <= 0 || rewardQuantity < 0 || credits < 0L || tick < 0L) {
            throw new IllegalArgumentException("market transaction quantities/prices are invalid");
        }
        detail = detail == null ? "" : detail;
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("offerId", offerId);
        tag.putUUID("settlementId", settlementId);
        tag.putUUID("playerId", playerId);
        tag.putString("type", type.name());
        tag.putString("requestItem", requestItem.toString());
        tag.putInt("requestQuantity", requestQuantity);
        if (rewardItem != null) {
            tag.putString("rewardItem", rewardItem.toString());
        }
        tag.putInt("rewardQuantity", rewardQuantity);
        tag.putLong("credits", credits);
        tag.putLong("tick", tick);
        tag.putString("detail", detail);
        return tag;
    }

    public static MarketTransaction fromTag(CompoundTag tag) {
        if (tag == null || !tag.hasUUID("id") || !tag.hasUUID("offerId")
                || !tag.hasUUID("settlementId") || !tag.hasUUID("playerId")) {
            throw new IllegalArgumentException("market transaction identity is missing");
        }
        try {
            ResourceLocation request = ResourceLocation.tryParse(tag.getString("requestItem"));
            ResourceLocation reward = tag.contains("rewardItem")
                    ? ResourceLocation.tryParse(tag.getString("rewardItem")) : null;
            if (request == null) {
                throw new IllegalArgumentException("request item id is invalid");
            }
            return new MarketTransaction(tag.getUUID("id"), tag.getUUID("offerId"),
                    tag.getUUID("settlementId"), tag.getUUID("playerId"),
                    OfferType.valueOf(tag.getString("type")), request, tag.getInt("requestQuantity"),
                    reward, tag.getInt("rewardQuantity"), tag.getLong("credits"), tag.getLong("tick"),
                    tag.getString("detail"));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("malformed market transaction: " + e.getMessage(), e);
        }
    }
}

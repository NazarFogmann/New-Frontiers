// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.market;

import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;

/** Persistent finished-item purchase with explicit debit and delivery state for replay-safe recovery. */
public record FinishedPurchase(
        UUID id,
        UUID settlementId,
        ResourceLocation itemId,
        int quantity,
        long unitPrice,
        long totalCost,
        BlockPos destinationPos,
        boolean debited,
        PurchaseStatus status,
        long createdTick,
        long updatedTick,
        String message) {

    public enum PurchaseStatus {
        PENDING,
        COMPLETED,
        REFUNDED,
        FAILED
    }

    public FinishedPurchase {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(itemId, "itemId");
        Objects.requireNonNull(destinationPos, "destinationPos");
        Objects.requireNonNull(status, "status");
        if (quantity <= 0 || quantity > 4096) {
            throw new IllegalArgumentException("purchase quantity is out of bounds");
        }
        if (unitPrice <= 0L || totalCost != safeTotal(unitPrice, quantity)) {
            throw new IllegalArgumentException("purchase price is invalid");
        }
        createdTick = Math.max(0L, createdTick);
        updatedTick = Math.max(createdTick, updatedTick);
        message = message == null ? "" : message;
    }

    private static long safeTotal(long unitPrice, int quantity) {
        try {
            return Math.multiplyExact(unitPrice, (long) quantity);
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("purchase total overflow");
        }
    }

    public FinishedPurchase withState(boolean nowDebited, PurchaseStatus next, long now, String note) {
        return new FinishedPurchase(id, settlementId, itemId, quantity, unitPrice, totalCost, destinationPos,
                nowDebited, next, createdTick, Math.max(updatedTick, now), note);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("settlementId", settlementId);
        tag.putString("itemId", itemId.toString());
        tag.putInt("quantity", quantity);
        tag.putLong("unitPrice", unitPrice);
        tag.putLong("totalCost", totalCost);
        tag.putLong("destinationPos", destinationPos.asLong());
        tag.putBoolean("debited", debited);
        tag.putString("status", status.name());
        tag.putLong("createdTick", createdTick);
        tag.putLong("updatedTick", updatedTick);
        tag.putString("message", message);
        return tag;
    }

    public static FinishedPurchase fromTag(CompoundTag tag) {
        if (tag == null || !tag.hasUUID("id") || !tag.hasUUID("settlementId")) {
            throw new IllegalArgumentException("finished purchase identity is missing");
        }
        try {
            ResourceLocation item = ResourceLocation.tryParse(tag.getString("itemId"));
            if (item == null) {
                throw new IllegalArgumentException("finished purchase item id is invalid");
            }
            return new FinishedPurchase(tag.getUUID("id"), tag.getUUID("settlementId"), item,
                    tag.getInt("quantity"), tag.getLong("unitPrice"), tag.getLong("totalCost"),
                    BlockPos.of(tag.getLong("destinationPos")), tag.getBoolean("debited"),
                    PurchaseStatus.valueOf(tag.getString("status")), tag.getLong("createdTick"),
                    tag.getLong("updatedTick"), tag.getString("message"));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("malformed finished purchase: " + e.getMessage(), e);
        }
    }
}

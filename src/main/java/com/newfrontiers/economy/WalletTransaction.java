// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy;

import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;

/** One auditable movement on a player wallet (non-physical credits). */
public record WalletTransaction(
        UUID id,
        UUID playerId,
        long amount,
        String reason,
        String reference,
        long tick,
        long balanceAfter) {

    public WalletTransaction {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(playerId, "playerId");
        if (amount == 0L) {
            throw new IllegalArgumentException("wallet transaction amount must not be zero");
        }
        if (tick < 0L || balanceAfter < 0L) {
            throw new IllegalArgumentException("wallet transaction values must not be negative");
        }
        reason = reason == null ? "" : reason;
        reference = reference == null ? "" : reference;
        if (reason.length() > 128 || reference.length() > 128) {
            throw new IllegalArgumentException("wallet transaction text is too long");
        }
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("player", playerId);
        tag.putLong("amount", amount);
        tag.putString("reason", reason);
        tag.putString("reference", reference);
        tag.putLong("tick", tick);
        tag.putLong("balanceAfter", balanceAfter);
        return tag;
    }

    public static WalletTransaction fromTag(CompoundTag tag) {
        if (tag == null || !tag.hasUUID("id") || !tag.hasUUID("player")) {
            throw new IllegalArgumentException("wallet transaction identity is missing");
        }
        return new WalletTransaction(tag.getUUID("id"), tag.getUUID("player"), tag.getLong("amount"),
                tag.getString("reason"), tag.getString("reference"), tag.getLong("tick"),
                tag.getLong("balanceAfter"));
    }
}

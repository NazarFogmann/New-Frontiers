// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.lifecycle;

import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;

/** One idempotent journal movement on a faction/neutral conquest estate account. */
public record EstateTransaction(
        UUID id,
        String accountKey,
        long amount,
        String reason,
        String reference,
        long tick,
        long balanceAfter) {

    public EstateTransaction {
        Objects.requireNonNull(id, "id");
        accountKey = accountKey == null ? "" : accountKey.trim();
        if (accountKey.isEmpty()) throw new IllegalArgumentException("estate account key is required");
        if (amount == 0L) throw new IllegalArgumentException("estate amount must not be zero");
        if (tick < 0L || balanceAfter < 0L) throw new IllegalArgumentException("estate values invalid");
        reason = reason == null ? "" : reason;
        reference = reference == null ? "" : reference;
        if (reference.isEmpty() || reference.length() > 128) {
            throw new IllegalArgumentException("estate transaction reference required (max 128)");
        }
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putString("accountKey", accountKey);
        tag.putLong("amount", amount);
        tag.putString("reason", reason);
        tag.putString("reference", reference);
        tag.putLong("tick", tick);
        tag.putLong("balanceAfter", balanceAfter);
        return tag;
    }

    public static EstateTransaction fromTag(CompoundTag tag) {
        if (tag == null || !tag.hasUUID("id")) throw new IllegalArgumentException("estate transaction id missing");
        return new EstateTransaction(tag.getUUID("id"), tag.getString("accountKey"), tag.getLong("amount"),
                tag.getString("reason"), tag.getString("reference"), tag.getLong("tick"),
                tag.getLong("balanceAfter"));
    }
}

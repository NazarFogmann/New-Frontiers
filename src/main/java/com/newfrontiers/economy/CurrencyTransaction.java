// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy;

import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;

/**
 * One auditable currency movement on a settlement account.
 *
 * <p>The amount is signed (negative for a debit), never zero, and always recorded together with the
 * resulting balance so a reload cannot silently diverge from the journal. {@code reference} links the
 * movement to the business object (for example {@code tariff:<reservation-id>}), which makes
 * settlement and refund idempotent across retries and restarts.</p>
 */
public record CurrencyTransaction(
        UUID id,
        UUID settlementId,
        long amount,
        String reason,
        String reference,
        long tick,
        long balanceAfter) {

    public CurrencyTransaction {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(settlementId, "settlementId");
        if (amount == 0L) {
            throw new IllegalArgumentException("currency transaction amount must not be zero");
        }
        if (tick < 0L) {
            throw new IllegalArgumentException("currency transaction tick must not be negative");
        }
        if (balanceAfter < 0L) {
            throw new IllegalArgumentException("currency balance must not be negative");
        }
        reason = reason == null ? "" : reason;
        reference = reference == null ? "" : reference;
        if (reason.length() > 128 || reference.length() > 128) {
            throw new IllegalArgumentException("currency transaction text is too long");
        }
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("settlement", settlementId);
        tag.putLong("amount", amount);
        tag.putString("reason", reason);
        tag.putString("reference", reference);
        tag.putLong("tick", tick);
        tag.putLong("balanceAfter", balanceAfter);
        return tag;
    }

    public static CurrencyTransaction fromTag(CompoundTag tag) {
        if (tag == null || !tag.hasUUID("id") || !tag.hasUUID("settlement")) {
            throw new IllegalArgumentException("currency transaction identity is missing");
        }
        return new CurrencyTransaction(tag.getUUID("id"), tag.getUUID("settlement"),
                tag.getLong("amount"), tag.getString("reason"), tag.getString("reference"),
                tag.getLong("tick"), tag.getLong("balanceAfter"));
    }
}

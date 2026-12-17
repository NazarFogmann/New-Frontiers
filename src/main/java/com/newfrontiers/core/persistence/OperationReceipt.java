// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.persistence;

import com.newfrontiers.settlement.SettlementDataException;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

/**
 * Durable identity of an applied critical operation, kept outside the bounded diagnostic journals.
 *
 * <p>Receipts are never evicted automatically: an operation key stays recorded until an explicit
 * operator repair rewrites the store. The store therefore grows with the number of critical
 * financial and item operations, not with the diagnostic journal window.</p>
 */
public record OperationReceipt(String operationKey, String kind, long tick) {
    public static final int MAX_OPERATION_KEY_LENGTH = 192;
    public static final int MAX_KIND_LENGTH = 48;

    public OperationReceipt {
        operationKey = operationKey == null ? "" : operationKey.trim();
        if (operationKey.isEmpty() || operationKey.length() > MAX_OPERATION_KEY_LENGTH) {
            throw new IllegalArgumentException(
                    "operation key must be non-blank and at most " + MAX_OPERATION_KEY_LENGTH + " chars");
        }
        kind = kind == null ? "" : kind.trim();
        if (kind.isEmpty() || kind.length() > MAX_KIND_LENGTH) {
            throw new IllegalArgumentException(
                    "operation kind must be non-blank and at most " + MAX_KIND_LENGTH + " chars");
        }
        if (tick < 0L) {
            throw new IllegalArgumentException("operation receipt tick must not be negative");
        }
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putString("operationKey", operationKey);
        tag.putString("kind", kind);
        tag.putLong("tick", tick);
        return tag;
    }

    public static OperationReceipt fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) {
            throw new SettlementDataException("operation receipt is missing");
        }
        if (!tag.contains("operationKey", Tag.TAG_STRING) || !tag.contains("kind", Tag.TAG_STRING)
                || !tag.contains("tick", Tag.TAG_LONG)) {
            throw new SettlementDataException("operation receipt fields are missing or have the wrong type");
        }
        try {
            return new OperationReceipt(tag.getString("operationKey"), tag.getString("kind"),
                    tag.getLong("tick"));
        } catch (IllegalArgumentException e) {
            throw new SettlementDataException("malformed operation receipt: " + e.getMessage(), e);
        }
    }
}

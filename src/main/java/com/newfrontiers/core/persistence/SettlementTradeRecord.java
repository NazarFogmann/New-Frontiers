// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.persistence;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

public record SettlementTradeRecord(
        UUID id,
        UUID sourceSettlementId,
        UUID destinationSettlementId,
        String itemId,
        long quantity,
        long currency,
        Status status,
        long createdTick,
        long updatedTick,
        long deliveredTick,
        String message) {

    public enum Status { PENDING, IN_TRANSIT, DELIVERED, CANCELLED, FAILED, LOST }

    public SettlementTradeRecord {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(sourceSettlementId, "sourceSettlementId");
        Objects.requireNonNull(destinationSettlementId, "destinationSettlementId");
        if (itemId == null || itemId.isBlank()) throw new IllegalArgumentException("itemId must not be blank");
        itemId = itemId.trim();
        if (quantity < 0L || currency < 0L) throw new IllegalArgumentException("quantity/currency must not be negative");
        if (status == null) status = Status.PENDING;
        if (createdTick < 0L || updatedTick < 0L || deliveredTick < 0L) throw new IllegalArgumentException("ticks must not be negative");
        message = message == null ? "" : message.trim();
        if (message.length() > 256) throw new IllegalArgumentException("message too long");
    }

    public SettlementTradeRecord(UUID id, UUID sourceSettlementId, UUID destinationSettlementId,
            Object itemId, long quantity, long currency, Object status, long createdTick,
            long updatedTick, long deliveredTick, String message) {
        this(id, sourceSettlementId, destinationSettlementId,
                itemId == null ? "" : String.valueOf(itemId).trim(),
                quantity, currency, toStatus(status), createdTick, updatedTick, deliveredTick, message);
    }

    private static Status toStatus(Object value) {
        if (value == null) return Status.PENDING;
        if (value instanceof Status s) return s;
        try { return Status.valueOf(String.valueOf(value).trim().toUpperCase(java.util.Locale.ROOT)); }
        catch (IllegalArgumentException e) { return Status.PENDING; }
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("sourceSettlementId", sourceSettlementId);
        tag.putUUID("destinationSettlementId", destinationSettlementId);
        tag.putString("itemId", itemId);
        tag.putLong("quantity", quantity);
        tag.putLong("currency", currency);
        tag.putString("status", status.name());
        tag.putLong("createdTick", createdTick);
        tag.putLong("updatedTick", updatedTick);
        tag.putLong("deliveredTick", deliveredTick);
        tag.putString("message", message);
        return tag;
    }

    public static SettlementTradeRecord fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) throw new SettlementDataException("settlement trade record is missing");
        if (!tag.contains("id", Tag.TAG_INT_ARRAY) || !tag.contains("sourceSettlementId", Tag.TAG_INT_ARRAY)
                || !tag.contains("destinationSettlementId", Tag.TAG_INT_ARRAY)) {
            throw new SettlementDataException("settlement trade record identity is missing");
        }
        try {
            Status status;
            try { status = Status.valueOf(reqString(tag, "status").trim().toUpperCase(java.util.Locale.ROOT)); }
            catch (IllegalArgumentException e) { throw new SettlementDataException("unknown trade status"); }
            return new SettlementTradeRecord(
                    tag.getUUID("id"),
                    tag.getUUID("sourceSettlementId"),
                    tag.getUUID("destinationSettlementId"),
                    reqString(tag, "itemId"),
                    reqLong(tag, "quantity"),
                    reqLong(tag, "currency"),
                    status,
                    reqLong(tag, "createdTick"),
                    reqLong(tag, "updatedTick"),
                    reqLong(tag, "deliveredTick"),
                    tag.getString("message"));
        } catch (SettlementDataException e) { throw e; }
        catch (RuntimeException e) { throw new SettlementDataException("malformed settlement trade record: " + e.getMessage(), e); }
    }

    private static String reqString(CompoundTag tag, String key) throws SettlementDataException {
        if (!tag.contains(key, Tag.TAG_STRING)) throw new SettlementDataException("missing string " + key);
        return tag.getString(key);
    }
    private static long reqLong(CompoundTag tag, String key) throws SettlementDataException {
        if (!tag.contains(key, Tag.TAG_LONG)) throw new SettlementDataException("missing long " + key);
        return tag.getLong(key);
    }
}

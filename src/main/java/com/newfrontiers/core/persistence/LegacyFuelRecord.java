// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.persistence;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

/**
 * Immutable audit record for a legacy liquid-fuel payload disabled during the schema 20 fuel
 * correction. The original payload is never converted to coal or silently deleted; active
 * economic circulation is stopped and the original amount/identity is retained here.
 */
public record LegacyFuelRecord(
        UUID id,
        UUID sourceSettlementId,
        UUID sourceSiteId,
        String itemId,
        long amount,
        String originalType,
        String note,
        long migratedTick) {

    public static final int MAX_TEXT = 240;
    public static final long MAX_AMOUNT = Long.MAX_VALUE / 4L;

    public LegacyFuelRecord {
        if (id == null) throw new IllegalArgumentException("legacy fuel record id is required");
        if (itemId == null || itemId.isBlank() || itemId.length() > MAX_TEXT) {
            throw new IllegalArgumentException("legacy fuel record item id is invalid");
        }
        if (amount < 0L || amount > MAX_AMOUNT) {
            throw new IllegalArgumentException("legacy fuel record amount is invalid");
        }
        originalType = bounded(originalType);
        note = bounded(note);
        if (migratedTick < 0L) throw new IllegalArgumentException("migrated tick must not be negative");
    }

    private static String bounded(String value) {
        String text = value == null ? "" : value.trim();
        return text.length() <= MAX_TEXT ? text : text.substring(0, MAX_TEXT);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        if (sourceSettlementId != null) tag.putUUID("sourceSettlementId", sourceSettlementId);
        if (sourceSiteId != null) tag.putUUID("sourceSiteId", sourceSiteId);
        tag.putString("itemId", itemId);
        tag.putLong("amount", amount);
        tag.putString("originalType", originalType);
        tag.putString("note", note);
        tag.putLong("migratedTick", migratedTick);
        return tag;
    }

    public static LegacyFuelRecord fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) throw new SettlementDataException("legacy fuel record is missing");
        try {
            if (!tag.contains("id", Tag.TAG_INT_ARRAY) || !tag.contains("itemId", Tag.TAG_STRING)
                    || !tag.contains("amount", Tag.TAG_LONG) || !tag.contains("migratedTick", Tag.TAG_LONG)) {
                throw new SettlementDataException("legacy fuel record fields are missing");
            }
            UUID id = tag.getUUID("id");
            UUID settlement = tag.contains("sourceSettlementId", Tag.TAG_INT_ARRAY)
                    ? tag.getUUID("sourceSettlementId") : null;
            UUID site = tag.contains("sourceSiteId", Tag.TAG_INT_ARRAY)
                    ? tag.getUUID("sourceSiteId") : null;
            return new LegacyFuelRecord(id, settlement, site, tag.getString("itemId"),
                    tag.getLong("amount"), tag.getString("originalType"), tag.getString("note"),
                    tag.getLong("migratedTick"));
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed legacy fuel record: " + e.getMessage(), e);
        }
    }
}

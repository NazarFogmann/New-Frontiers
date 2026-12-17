// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.persistence;

import com.newfrontiers.settlement.ContentIds;
import com.newfrontiers.settlement.SettlementDataException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

/**
 * Durable audit of one production site ownership capture/reassignment (schema 19).
 */
public record ProductionOwnershipTransferRecord(
        UUID id,
        UUID siteId,
        String fromFaction,
        String toFaction,
        UUID fromSettlement,
        UUID toSettlement,
        int fromOwnershipRevision,
        int toOwnershipRevision,
        long tick,
        String source,
        long inventoryUnitCount,
        String message) {

    public static final int MAX_SOURCE_LENGTH = 64;
    public static final int MAX_TEXT_LENGTH = 256;

    public ProductionOwnershipTransferRecord {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(siteId, "siteId");
        fromFaction = ContentIds.normalize(fromFaction);
        toFaction = ContentIds.normalize(toFaction);
        if (fromOwnershipRevision < 1 || toOwnershipRevision <= fromOwnershipRevision) {
            throw new IllegalArgumentException("ownership transfer revisions must increase");
        }
        if (tick < 0L) {
            throw new IllegalArgumentException("transfer tick must not be negative");
        }
        source = source == null ? "" : source.trim();
        if (source.isEmpty() || source.length() > MAX_SOURCE_LENGTH) {
            throw new IllegalArgumentException("transfer source must be 1.." + MAX_SOURCE_LENGTH + " chars");
        }
        if (inventoryUnitCount < 0L) {
            throw new IllegalArgumentException("inventory unit count must not be negative");
        }
        message = message == null ? "" : message.trim();
        if (message.length() > MAX_TEXT_LENGTH) {
            throw new IllegalArgumentException("transfer message must be at most " + MAX_TEXT_LENGTH + " chars");
        }
    }

    public static UUID deterministicId(UUID siteId, int ownershipRevision) {
        Objects.requireNonNull(siteId, "siteId");
        return UUID.nameUUIDFromBytes(("newfrontiers:production-ownership-transfer:" + siteId + ":"
                + ownershipRevision).getBytes(StandardCharsets.UTF_8));
    }

    public UUID fromSettlementId() {
        return fromSettlement;
    }

    public UUID toSettlementId() {
        return toSettlement;
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("siteId", siteId);
        tag.putString("fromFaction", fromFaction);
        tag.putString("toFaction", toFaction);
        if (fromSettlement != null) tag.putUUID("fromSettlement", fromSettlement);
        if (toSettlement != null) tag.putUUID("toSettlement", toSettlement);
        tag.putInt("fromOwnershipRevision", fromOwnershipRevision);
        tag.putInt("toOwnershipRevision", toOwnershipRevision);
        tag.putLong("tick", tick);
        tag.putString("source", source);
        tag.putLong("inventoryUnitCount", inventoryUnitCount);
        tag.putString("message", message);
        return tag;
    }

    public static ProductionOwnershipTransferRecord fromTag(CompoundTag tag)
            throws SettlementDataException {
        if (tag == null) {
            throw new SettlementDataException("production ownership transfer record is missing");
        }
        try {
            UUID id = requireUuid(tag, "id");
            UUID siteId = requireUuid(tag, "siteId");
            String fromFaction = requireString(tag, "fromFaction");
            String toFaction = requireString(tag, "toFaction");
            UUID fromSettlement = optionalUuid(tag, "fromSettlement");
            UUID toSettlement = optionalUuid(tag, "toSettlement");
            int fromRevision = requireInt(tag, "fromOwnershipRevision");
            int toRevision = requireInt(tag, "toOwnershipRevision");
            long tick = requireLong(tag, "tick");
            String source = requireString(tag, "source");
            long inventoryUnitCount = requireLong(tag, "inventoryUnitCount");
            String message = requireString(tag, "message");
            return new ProductionOwnershipTransferRecord(id, siteId, fromFaction, toFaction,
                    fromSettlement, toSettlement, fromRevision, toRevision, tick, source,
                    inventoryUnitCount, message);
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed production ownership transfer record: "
                    + e.getMessage(), e);
        }
    }

    private static UUID requireUuid(CompoundTag tag, String key) throws SettlementDataException {
        if (!tag.contains(key, Tag.TAG_INT_ARRAY)) {
            throw new SettlementDataException("missing or invalid uuid field: " + key);
        }
        UUID value = tag.getUUID(key);
        if (value == null) {
            throw new SettlementDataException("missing uuid value: " + key);
        }
        return value;
    }

    private static UUID optionalUuid(CompoundTag tag, String key) throws SettlementDataException {
        if (!tag.contains(key)) {
            return null;
        }
        if (!tag.contains(key, Tag.TAG_INT_ARRAY)) {
            throw new SettlementDataException("optional uuid field has the wrong type: " + key);
        }
        return tag.getUUID(key);
    }

    private static String requireString(CompoundTag tag, String key) throws SettlementDataException {
        if (!tag.contains(key, Tag.TAG_STRING)) {
            throw new SettlementDataException("missing or invalid string field: " + key);
        }
        return tag.getString(key);
    }

    private static long requireLong(CompoundTag tag, String key) throws SettlementDataException {
        if (!tag.contains(key, Tag.TAG_LONG)) {
            throw new SettlementDataException("missing or invalid long field: " + key);
        }
        return tag.getLong(key);
    }

    private static int requireInt(CompoundTag tag, String key) throws SettlementDataException {
        if (!tag.contains(key, Tag.TAG_INT)) {
            throw new SettlementDataException("missing or invalid int field: " + key);
        }
        return tag.getInt(key);
    }
}

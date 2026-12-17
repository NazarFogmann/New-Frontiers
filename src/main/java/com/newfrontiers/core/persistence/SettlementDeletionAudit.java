// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.persistence;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

/** Durable accounting record of one administrative settlement deletion. */
public record SettlementDeletionAudit(
        UUID auditId,
        UUID deletedSettlementId,
        String settlementName,
        long tick,
        int resolvedShipments,
        String terminalStages,
        long currencyTransferredToSurvivingSettlement,
        long currencyRefundedToSurvivingSettlement,
        long currencyForfeited,
        int cargoStackCountForfeited,
        long cargoItemCountForfeited,
        int releasedTariffReservations,
        int removedStaleRecords,
        String message) {

    public static final int MAX_TEXT_LENGTH = 256;
    public static final int MAX_LIST_SIZE = 512;

    public SettlementDeletionAudit {
        Objects.requireNonNull(auditId, "auditId");
        Objects.requireNonNull(deletedSettlementId, "deletedSettlementId");
        settlementName = settlementName == null ? "" : settlementName.trim();
        if (settlementName.length() > 64) {
            throw new IllegalArgumentException("deleted settlement name is too long");
        }
        if (tick < 0L) {
            throw new IllegalArgumentException("deletion audit tick must not be negative");
        }
        if (resolvedShipments < 0 || currencyTransferredToSurvivingSettlement < 0L
                || currencyRefundedToSurvivingSettlement < 0L || currencyForfeited < 0L
                || cargoStackCountForfeited < 0 || cargoItemCountForfeited < 0L
                || releasedTariffReservations < 0 || removedStaleRecords < 0) {
            throw new IllegalArgumentException("deletion audit amounts and counts must not be negative");
        }
        terminalStages = terminalStages == null ? "" : terminalStages.trim();
        if (terminalStages.length() > MAX_TEXT_LENGTH) {
            throw new IllegalArgumentException("deletion audit terminal stages text is too long");
        }
        message = message == null ? "" : message.trim();
        if (message.length() > MAX_TEXT_LENGTH) {
            throw new IllegalArgumentException("deletion audit message is too long");
        }
    }

    /** Alias for the bounded terminal stage description. */
    public String description() {
        return terminalStages;
    }

    /** Alias for the bounded audit message. */
    public String reason() {
        return message;
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("auditId", auditId);
        tag.putUUID("deletedSettlementId", deletedSettlementId);
        tag.putString("settlementName", settlementName);
        tag.putLong("tick", tick);
        tag.putInt("resolvedShipments", resolvedShipments);
        tag.putString("terminalStages", terminalStages);
        tag.putLong("currencyTransferred", currencyTransferredToSurvivingSettlement);
        tag.putLong("currencyRefunded", currencyRefundedToSurvivingSettlement);
        tag.putLong("currencyForfeited", currencyForfeited);
        tag.putInt("cargoStacksForfeited", cargoStackCountForfeited);
        tag.putLong("cargoItemsForfeited", cargoItemCountForfeited);
        tag.putInt("releasedTariffReservations", releasedTariffReservations);
        tag.putInt("removedStaleRecords", removedStaleRecords);
        tag.putString("message", message);
        return tag;
    }

    public static SettlementDeletionAudit fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) {
            throw new SettlementDataException("settlement deletion audit is missing");
        }
        if (!tag.contains("auditId", Tag.TAG_INT_ARRAY)
                || !tag.contains("deletedSettlementId", Tag.TAG_INT_ARRAY)) {
            throw new SettlementDataException("settlement deletion audit identity is missing");
        }
        try {
            return new SettlementDeletionAudit(
                    tag.getUUID("auditId"),
                    tag.getUUID("deletedSettlementId"),
                    tag.getString("settlementName"),
                    tag.getLong("tick"),
                    tag.getInt("resolvedShipments"),
                    tag.getString("terminalStages"),
                    tag.getLong("currencyTransferred"),
                    tag.getLong("currencyRefunded"),
                    tag.getLong("currencyForfeited"),
                    tag.getInt("cargoStacksForfeited"),
                    tag.getLong("cargoItemsForfeited"),
                    tag.getInt("releasedTariffReservations"),
                    tag.getInt("removedStaleRecords"),
                    tag.getString("message"));
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed settlement deletion audit: " + e.getMessage(), e);
        }
    }
}

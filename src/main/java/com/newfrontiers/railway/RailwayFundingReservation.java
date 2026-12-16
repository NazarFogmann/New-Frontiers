// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;

/**
 * Persistent economic reservation for one railway construction project.
 *
 * <p>The reserved quantities are held against the settlement ledger. A project is only allowed to
 * begin after the full reservation exists. Consumption and release are explicit, auditable
 * transitions; a consumed reservation is never refunded silently.</p>
 */
public record RailwayFundingReservation(
        UUID id,
        UUID projectId,
        UUID settlementId,
        Map<ItemResource, Long> reserved,
        Map<ItemResource, Long> consumed,
        RailwayFundingStatus status,
        long createdTick,
        long updatedTick,
        String message) {

    public RailwayFundingReservation {
        if (id == null || projectId == null || settlementId == null || status == null) {
            throw new IllegalArgumentException("funding reservation identities are required");
        }
        reserved = copy(reserved);
        consumed = copy(consumed);
        for (Map.Entry<ItemResource, Long> entry : consumed.entrySet()) {
            Long limit = reserved.get(entry.getKey());
            if (limit == null || entry.getValue() > limit) {
                throw new IllegalArgumentException("consumed funding exceeds reservation");
            }
        }
        if (status == RailwayFundingStatus.CONSUMED && !consumed.equals(reserved)) {
            throw new IllegalArgumentException("consumed reservation must equal the reserved amounts");
        }
        if (createdTick < 0 || updatedTick < createdTick) {
            throw new IllegalArgumentException("invalid funding reservation ticks");
        }
        message = message == null ? "" : message;
    }

    private static Map<ItemResource, Long> copy(Map<ItemResource, Long> source) {
        Map<ItemResource, Long> copy = new LinkedHashMap<>();
        if (source != null) {
            for (Map.Entry<ItemResource, Long> entry : source.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null || entry.getValue() <= 0L) {
                    throw new IllegalArgumentException("invalid funding reservation quantity");
                }
                copy.put(entry.getKey(), entry.getValue());
            }
        }
        return Map.copyOf(copy);
    }

    public long totalReserved() {
        return reserved.values().stream().mapToLong(Long::longValue).sum();
    }

    public boolean isOpen() {
        return status.isOpen();
    }

    public RailwayFundingReservation withConsumed(long tick, String nextMessage) {
        return new RailwayFundingReservation(id, projectId, settlementId, reserved, reserved,
                RailwayFundingStatus.CONSUMED, createdTick, Math.max(tick, updatedTick), nextMessage);
    }

    public RailwayFundingReservation withStatus(RailwayFundingStatus next, long tick, String nextMessage) {
        return new RailwayFundingReservation(id, projectId, settlementId, reserved, consumed, next,
                createdTick, Math.max(tick, updatedTick), nextMessage);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("project", projectId);
        tag.putUUID("settlement", settlementId);
        RailwayTags.putCost(tag, "reserved", reserved);
        RailwayTags.putCost(tag, "consumed", consumed);
        tag.putString("status", status.name());
        tag.putLong("createdTick", createdTick);
        tag.putLong("updatedTick", updatedTick);
        tag.putString("message", message);
        return tag;
    }

    public static RailwayFundingReservation fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) {
            throw new SettlementDataException("funding reservation tag is missing");
        }
        try {
            return new RailwayFundingReservation(
                    tag.getUUID("id"),
                    tag.getUUID("project"),
                    tag.getUUID("settlement"),
                    RailwayTags.getCost(tag, "reserved"),
                    RailwayTags.getCost(tag, "consumed"),
                    RailwayFundingStatus.parse(tag.getString("status")),
                    tag.getLong("createdTick"),
                    tag.getLong("updatedTick"),
                    tag.getString("message"));
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed funding reservation: " + e.getMessage(), e);
        }
    }
}

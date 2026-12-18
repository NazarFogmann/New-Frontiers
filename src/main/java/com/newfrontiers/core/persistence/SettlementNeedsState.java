// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.persistence;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

public record SettlementNeedsState(
        UUID settlementId,
        int population,
        int foodDemand,
        int essentialDemand,
        long reserveTarget,
        int shortage,
        int surplus,
        long lastConsumptionTick,
        long lastDemandTick,
        long updatedTick) {

    public SettlementNeedsState {
        Objects.requireNonNull(settlementId, "settlementId");
        if (population < 0 || foodDemand < 0 || essentialDemand < 0 || reserveTarget < 0L
                || shortage < 0 || surplus < 0) {
            throw new IllegalArgumentException("needs state values must not be negative");
        }
        if (lastConsumptionTick < 0L || lastDemandTick < 0L || updatedTick < 0L) {
            throw new IllegalArgumentException("ticks must not be negative");
        }
    }

    // Convenience overloads for long demand values.
    public SettlementNeedsState(UUID settlementId, long population, long foodDemand, long essentialDemand,
            long reserveTarget, long shortage, long surplus, long lastConsumptionTick,
            long lastDemandTick, long updatedTick) {
        this(settlementId, (int) population, (int) foodDemand, (int) essentialDemand, reserveTarget,
                (int) shortage, (int) surplus, lastConsumptionTick, lastDemandTick, updatedTick);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("settlementId", settlementId);
        tag.putInt("population", population);
        tag.putInt("foodDemand", foodDemand);
        tag.putInt("essentialDemand", essentialDemand);
        tag.putLong("reserveTarget", reserveTarget);
        tag.putInt("shortage", shortage);
        tag.putInt("surplus", surplus);
        tag.putLong("lastConsumptionTick", lastConsumptionTick);
        tag.putLong("lastDemandTick", lastDemandTick);
        tag.putLong("updatedTick", updatedTick);
        return tag;
    }

    public static SettlementNeedsState fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) throw new SettlementDataException("settlement needs state is missing");
        if (!tag.contains("settlementId", Tag.TAG_INT_ARRAY)) throw new SettlementDataException("needs settlement id missing");
        try {
            return new SettlementNeedsState(
                    tag.getUUID("settlementId"),
                    reqInt(tag, "population"),
                    reqInt(tag, "foodDemand"),
                    reqInt(tag, "essentialDemand"),
                    reqLong(tag, "reserveTarget"),
                    reqInt(tag, "shortage"),
                    reqInt(tag, "surplus"),
                    reqLong(tag, "lastConsumptionTick"),
                    reqLong(tag, "lastDemandTick"),
                    reqLong(tag, "updatedTick"));
        } catch (SettlementDataException e) { throw e; }
        catch (RuntimeException e) { throw new SettlementDataException("malformed settlement needs state: " + e.getMessage(), e); }
    }

    private static int reqInt(CompoundTag tag, String key) throws SettlementDataException {
        if (!tag.contains(key, Tag.TAG_INT)) throw new SettlementDataException("missing int " + key);
        return tag.getInt(key);
    }
    private static long reqLong(CompoundTag tag, String key) throws SettlementDataException {
        if (!tag.contains(key, Tag.TAG_LONG)) throw new SettlementDataException("missing long " + key);
        return tag.getLong(key);
    }
}

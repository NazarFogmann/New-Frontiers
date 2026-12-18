// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.persistence;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

public record SettlementPopulationState(
        UUID settlementId,
        int totalPopulation,
        int availableWorkforce,
        int assignedWorkforce,
        int unavailableWorkforce,
        int housingCapacity,
        int occupiedHousing,
        int populationCapacity,
        long updatedTick) {

    public SettlementPopulationState {
        Objects.requireNonNull(settlementId, "settlementId");
        if (totalPopulation < 0 || availableWorkforce < 0 || assignedWorkforce < 0
                || unavailableWorkforce < 0 || housingCapacity < 0 || occupiedHousing < 0
                || populationCapacity < 0) {
            throw new IllegalArgumentException("population state counts must not be negative");
        }
        if (occupiedHousing > housingCapacity && housingCapacity > 0) {
            // allow but clamp not; validation only non-negative
        }
        if (updatedTick < 0L) {
            throw new IllegalArgumentException("updatedTick must not be negative");
        }
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("settlementId", settlementId);
        tag.putInt("totalPopulation", totalPopulation);
        tag.putInt("availableWorkforce", availableWorkforce);
        tag.putInt("assignedWorkforce", assignedWorkforce);
        tag.putInt("unavailableWorkforce", unavailableWorkforce);
        tag.putInt("housingCapacity", housingCapacity);
        tag.putInt("occupiedHousing", occupiedHousing);
        tag.putInt("populationCapacity", populationCapacity);
        tag.putLong("updatedTick", updatedTick);
        return tag;
    }

    public static SettlementPopulationState fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) {
            throw new SettlementDataException("settlement population state is missing");
        }
        if (!tag.contains("settlementId", Tag.TAG_INT_ARRAY)) {
            throw new SettlementDataException("settlement population state settlement id is missing");
        }
        try {
            return new SettlementPopulationState(
                    tag.getUUID("settlementId"),
                    reqInt(tag, "totalPopulation"),
                    reqInt(tag, "availableWorkforce"),
                    reqInt(tag, "assignedWorkforce"),
                    reqInt(tag, "unavailableWorkforce"),
                    reqInt(tag, "housingCapacity"),
                    reqInt(tag, "occupiedHousing"),
                    reqInt(tag, "populationCapacity"),
                    reqLong(tag, "updatedTick"));
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed settlement population state: " + e.getMessage(), e);
        }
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

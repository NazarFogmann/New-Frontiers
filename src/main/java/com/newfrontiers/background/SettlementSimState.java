// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.background;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;

/**
 * Persistent background simulation state of one settlement.
 *
 * <p>The record stores how far the numeric simulation has progressed and the last observed
 * active/background mode. It owns no Minecraft world objects and can be processed when every chunk
 * of the settlement is unloaded. {@code lastProcessedGameTime} is the overworld game time (which
 * only advances while the server runs), never wall-clock time, so a restart cannot convert offline
 * time into production.</p>
 */
public record SettlementSimState(
        UUID settlementId,
        SimulationMode mode,
        long lastProcessedGameTime,
        long lastModeChangeGameTime,
        long passes,
        long productionApplied,
        long consumptionApplied,
        long insufficientInput,
        boolean foodLowLatched) {

    public enum SimulationMode {
        ACTIVE,
        BACKGROUND
    }

    public SettlementSimState {
        Objects.requireNonNull(settlementId, "settlementId");
        Objects.requireNonNull(mode, "mode");
        if (lastProcessedGameTime < 0L || lastModeChangeGameTime < 0L || passes < 0L
                || productionApplied < 0L || consumptionApplied < 0L || insufficientInput < 0L) {
            throw new IllegalArgumentException("simulation state counters must not be negative");
        }
    }

    public static SettlementSimState initial(UUID settlementId, long gameTime) {
        return new SettlementSimState(settlementId, SimulationMode.BACKGROUND, gameTime, gameTime,
                0L, 0L, 0L, 0L, false);
    }

    public SettlementSimState withMode(SimulationMode next, long gameTime) {
        if (next == mode) {
            return this;
        }
        return new SettlementSimState(settlementId, next, lastProcessedGameTime, gameTime, passes,
                productionApplied, consumptionApplied, insufficientInput, foodLowLatched);
    }

    public SettlementSimState processed(long gameTime, long production, long consumption,
            long insufficient, boolean lowLatched) {
        try {
            return new SettlementSimState(settlementId, mode, Math.max(gameTime, lastProcessedGameTime),
                    lastModeChangeGameTime, Math.addExact(passes, 1L),
                    Math.addExact(productionApplied, production),
                    Math.addExact(consumptionApplied, consumption),
                    Math.addExact(insufficientInput, insufficient), lowLatched);
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("simulation state counter overflow", e);
        }
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("settlementId", settlementId);
        tag.putString("mode", mode.name());
        tag.putLong("lastProcessedGameTime", lastProcessedGameTime);
        tag.putLong("lastModeChangeGameTime", lastModeChangeGameTime);
        tag.putLong("passes", passes);
        tag.putLong("productionApplied", productionApplied);
        tag.putLong("consumptionApplied", consumptionApplied);
        tag.putLong("insufficientInput", insufficientInput);
        tag.putBoolean("foodLowLatched", foodLowLatched);
        return tag;
    }

    public static SettlementSimState fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null || !tag.hasUUID("settlementId")) {
            throw new SettlementDataException("background state is missing its settlement id");
        }
        try {
            return new SettlementSimState(tag.getUUID("settlementId"),
                    SimulationMode.valueOf(tag.getString("mode")),
                    tag.getLong("lastProcessedGameTime"), tag.getLong("lastModeChangeGameTime"),
                    tag.getLong("passes"), tag.getLong("productionApplied"),
                    tag.getLong("consumptionApplied"), tag.getLong("insufficientInput"),
                    tag.getBoolean("foodLowLatched"));
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed background state: " + e.getMessage(), e);
        }
    }
}

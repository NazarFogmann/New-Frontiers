package com.newfrontiers.background;

import com.newfrontiers.core.config.NewFrontiersConfig;
import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * Safe accessors for Phase 9 configuration. Falls back to documented defaults when the NeoForge
 * config spec is not loaded (unit tests, early lifecycle).
 */
public final class SimulationConfig {
    private SimulationConfig() {
    }

    private static int read(ModConfigSpec.IntValue value, int fallback) {
        try {
            return value.get();
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    public static int backgroundIntervalTicks() {
        return read(NewFrontiersConfig.BACKGROUND_INTERVAL_TICKS, 20);
    }

    public static int settlementsPerPass() {
        return read(NewFrontiersConfig.BACKGROUND_SETTLEMENTS_PER_PASS, 32);
    }

    public static int passBudgetMicros() {
        return read(NewFrontiersConfig.BACKGROUND_PASS_BUDGET_MICROS, 1000);
    }

    public static int eventsPerPass() {
        return read(NewFrontiersConfig.SIMULATION_EVENTS_PER_PASS, 32);
    }

    public static int caravanSpeedMilliblocksPerTick() {
        return read(NewFrontiersConfig.CARAVAN_SPEED_MILLIBLOCKS_PER_TICK, 500);
    }

    public static int caravanMaxActive() {
        return read(NewFrontiersConfig.CARAVAN_MAX_ACTIVE, 128);
    }
}

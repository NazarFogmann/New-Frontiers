package com.newfrontiers.core.config;

import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * Phase 0 common configuration.
 *
 * <p>Only diagnostics and integration-detection switches live here. Simulation, settlement and
 * logistics settings will be added per subsystem once their behaviour is implemented and can be
 * documented as verified. Configuration values are read through the static fields at runtime;
 * never cache them across config reloads.</p>
 */
public final class NewFrontiersConfig {
    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();

    public static final ModConfigSpec.BooleanValue DEBUG_LOGGING = BUILDER
            .comment("Enables verbose New Frontiers diagnostics in the server log.")
            .define("debugLogging", false);

    public static final ModConfigSpec.BooleanValue LOG_INTEGRATION_STATUS = BUILDER
            .comment("Logs which optional integrations (Create, Superb Warfare) were detected at server start.")
            .define("logIntegrationStatus", true);

    public static final ModConfigSpec.BooleanValue LOG_SIMULATION_CLOCK = BUILDER
            .comment("Logs a low-frequency heartbeat from the server-only simulation clock.")
            .define("logSimulationClock", false);

    public static final ModConfigSpec.IntValue SCHEDULER_BUDGET_MICROS = BUILDER
            .comment("Maximum time per server tick spent running scheduled simulation tasks, in microseconds.",
                    "Zero disables task execution. This is a safety budget, not a performance claim.")
            .defineInRange("schedulerBudgetMicros", 2000, 0, 20_000);

    public static final ModConfigSpec.IntValue SCHEDULER_MAX_QUEUE_SIZE = BUILDER
            .comment("Upper bound on pending scheduled tasks. Scheduling fails rather than growing without limit.")
            .defineInRange("schedulerMaxQueueSize", 4096, 16, 65_536);

    public static final ModConfigSpec SPEC = BUILDER.build();

    private NewFrontiersConfig() {
    }
}

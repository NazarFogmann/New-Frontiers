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
            .comment("Logs which required dependencies (Create, Superb Warfare, Kotlin for Forge) were detected at server start.")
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

    // --- Phase 4 construction -------------------------------------------------------------

    public static final ModConfigSpec.IntValue CONSTRUCTION_INTERVAL_TICKS = BUILDER
            .comment("Ticks between construction batches. Construction never runs faster than this.")
            .defineInRange("constructionIntervalTicks", 20, 1, 1200);

    public static final ModConfigSpec.IntValue CONSTRUCTION_BLOCKS_PER_BATCH = BUILDER
            .comment("Maximum block placements processed per construction batch.")
            .defineInRange("constructionBlocksPerBatch", 8, 1, 128);

    public static final ModConfigSpec.IntValue CONSTRUCTION_PROJECTS_PER_BATCH = BUILDER
            .comment("Maximum construction projects advanced per construction batch.")
            .defineInRange("constructionProjectsPerBatch", 4, 1, 64);

    public static final ModConfigSpec.IntValue CONSTRUCTION_MAX_ACTIVE_PROJECTS = BUILDER
            .comment("Maximum non-terminal construction projects in the world.")
            .defineInRange("constructionMaxActiveProjects", 16, 1, 256);

    public static final ModConfigSpec.IntValue BUILDING_MAX_DEFINITIONS = BUILDER
            .comment("Maximum number of loaded building definitions. Excess definitions are rejected.")
            .defineInRange("buildingMaxDefinitions", 256, 1, 4096);

    // --- Phase 4 site selection -----------------------------------------------------------

    public static final ModConfigSpec.IntValue SITE_SEARCH_RADIUS = BUILDER
            .comment("Horizontal chunk-local search radius around a settlement centre, in blocks.")
            .defineInRange("siteSearchRadius", 24, 1, 96);

    public static final ModConfigSpec.IntValue SITE_SEARCH_STEP = BUILDER
            .comment("Grid step for site candidates. Larger values reduce search cost.")
            .defineInRange("siteSearchStep", 4, 1, 16);

    public static final ModConfigSpec.IntValue SITE_MAX_CANDIDATES = BUILDER
            .comment("Maximum candidate columns evaluated for one site search.")
            .defineInRange("siteMaxCandidates", 256, 1, 2048);

    // --- Phase 4 farm monitoring ----------------------------------------------------------

    public static final ModConfigSpec.IntValue FARM_MONITOR_INTERVAL_TICKS = BUILDER
            .comment("Ticks between farm monitoring passes.")
            .defineInRange("farmMonitorIntervalTicks", 100, 20, 2400);

    public static final ModConfigSpec.IntValue FARM_MONITOR_MAX_PER_PASS = BUILDER
            .comment("Maximum farms inspected per monitoring pass.")
            .defineInRange("farmMonitorMaxPerPass", 8, 1, 64);

    // --- Phase 7 autonomous infrastructure -------------------------------------------------

    public static final ModConfigSpec.IntValue INFRASTRUCTURE_INTERVAL_TICKS = BUILDER
            .comment("Ticks between bounded infrastructure need/project passes.")
            .defineInRange("infrastructureIntervalTicks", 40, 5, 2400);

    public static final ModConfigSpec.IntValue INFRASTRUCTURE_NEEDS_PER_BATCH = BUILDER
            .comment("Maximum actionable infrastructure needs converted into projects per pass.")
            .defineInRange("infrastructureNeedsPerBatch", 2, 0, 32);

    public static final ModConfigSpec.IntValue INFRASTRUCTURE_PROJECTS_PER_BATCH = BUILDER
            .comment("Maximum infrastructure projects advanced per pass.")
            .defineInRange("infrastructureProjectsPerBatch", 2, 1, 32);

    public static final ModConfigSpec.IntValue INFRASTRUCTURE_BLOCKS_PER_BATCH = BUILDER
            .comment("Maximum infrastructure block operations executed per project per pass.")
            .defineInRange("infrastructureBlocksPerBatch", 4, 1, 128);

    public static final ModConfigSpec.IntValue INFRASTRUCTURE_MAX_ACTIVE_PROJECTS = BUILDER
            .comment("Maximum non-terminal infrastructure projects in the world.")
            .defineInRange("infrastructureMaxActiveProjects", 8, 1, 128);

    public static final ModConfigSpec SPEC = BUILDER.build();

    private NewFrontiersConfig() {
    }
}

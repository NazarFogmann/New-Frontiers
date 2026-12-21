// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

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

    // --- Phase 9 background simulation --------------------------------------------------------

    public static final ModConfigSpec.IntValue SCHEDULER_MAX_TASKS_PER_TICK = BUILDER
            .comment("Maximum scheduled tasks executed in one server tick, independent of the time budget.")
            .defineInRange("schedulerMaxTasksPerTick", 64, 1, 4096);

    public static final ModConfigSpec.IntValue BACKGROUND_INTERVAL_TICKS = BUILDER
            .comment("Ticks between background settlement simulation passes.")
            .defineInRange("backgroundIntervalTicks", 20, 1, 1200);

    public static final ModConfigSpec.IntValue BACKGROUND_SETTLEMENTS_PER_PASS = BUILDER
            .comment("Maximum settlements examined in one background pass. A round-robin cursor guarantees fairness.")
            .defineInRange("backgroundSettlementsPerPass", 32, 1, 2048);

    public static final ModConfigSpec.IntValue BACKGROUND_PASS_BUDGET_MICROS = BUILDER
            .comment("Time budget inside one background pass, in microseconds. Remaining work is deferred to the next pass.")
            .defineInRange("backgroundPassBudgetMicros", 1000, 100, 20_000);

    public static final ModConfigSpec.IntValue SIMULATION_EVENTS_PER_PASS = BUILDER
            .comment("Maximum pending simulation events processed per background pass.")
            .defineInRange("simulationEventsPerPass", 32, 1, 4096);

    public static final ModConfigSpec.IntValue CARAVAN_SPEED_MILLIBLOCKS_PER_TICK = BUILDER
            .comment("Overland caravan speed in 1/1000 block per server tick (500 = 0.5 block/tick).")
            .defineInRange("caravanSpeedMilliblocksPerTick", 500, 1, 100_000);

    public static final ModConfigSpec.IntValue CARAVAN_MAX_ACTIVE = BUILDER
            .comment("Maximum non-terminal virtual caravans in the world.")
            .defineInRange("caravanMaxActive", 128, 1, 4096);

    public static final ModConfigSpec.IntValue METRICS_WINDOW_TICKS = BUILDER
            .comment("Rolling window of server ticks used for tick-duration percentiles.")
            .defineInRange("metricsWindowTicks", 1200, 20, 72000);

    // --- Phase 10 military integration -------------------------------------------------------

    public static final ModConfigSpec.IntValue MILITARY_TICK_INTERVAL_TICKS = BUILDER
            .comment("Ticks between bounded military asset/mission observation passes.")
            .defineInRange("militaryTickIntervalTicks", 20, 5, 1200);

    public static final ModConfigSpec.IntValue MILITARY_SCAN_RADIUS = BUILDER
            .comment("Maximum radius for hostile-entity observation around a mission or settlement.")
            .defineInRange("militaryScanRadius", 48, 4, 128);

    public static final ModConfigSpec.IntValue MILITARY_MISSION_MAX_TICKS = BUILDER
            .comment("Maximum server-running duration of an active mission before it is closed as failed or unengaged.")
            .defineInRange("militaryMissionMaxTicks", 2400, 200, 72_000);

    public static final ModConfigSpec.IntValue MILITARY_MAX_ACTIVE_MISSIONS = BUILDER
            .comment("Maximum non-terminal military missions in the world.")
            .defineInRange("militaryMaxActiveMissions", 16, 1, 128);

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

    // --- Generation 2.6 armory -------------------------------------------------------------
    public static final ModConfigSpec.IntValue ARMORY_PREINDUSTRIAL_PISTOL_PERCENT = BUILDER
            .comment("Deterministic percentage (0-10) of eligible preindustrial NPCs allowed a basic pistol.")
            .defineInRange("armoryPreindustrialPistolPercent", 5, 0, 10);

    public static final ModConfigSpec.IntValue ARMORY_RECONCILE_INTERVAL_TICKS = BUILDER
            .comment("Ticks between bounded armory procurement/recovery reconciliation passes.")
            .defineInRange("armoryReconcileIntervalTicks", 20, 5, 1200);

    public static final ModConfigSpec.IntValue ARMORY_MAX_LOADOUTS_PER_PASS = BUILDER
            .comment("Maximum NPC loadouts reconciled in one bounded armory pass.")
            .defineInRange("armoryMaxLoadoutsPerPass", 16, 1, 128);

    // --- Generation 2.7 NPC daily life -------------------------------------------------------
    public static final ModConfigSpec.IntValue SCHEDULE_INTERVAL_TICKS = BUILDER
            .comment("Ticks between bounded NPC daily schedule reconciliation passes.")
            .defineInRange("scheduleIntervalTicks", 20, 5, 1200);

    public static final ModConfigSpec.IntValue SCHEDULE_MAX_NPCS_PER_PASS = BUILDER
            .comment("Maximum NPC schedule records examined in one bounded pass.")
            .defineInRange("scheduleMaxNpcsPerPass", 32, 1, 512);

    public static final ModConfigSpec.IntValue SCHEDULE_MORNING_START = BUILDER
            .comment("World day-time tick where morning begins (wraps through 24000 to work start).")
            .defineInRange("scheduleMorningStart", 23000, 0, 23999);

    public static final ModConfigSpec.IntValue SCHEDULE_WORK_START = BUILDER
            .comment("World day-time tick where the work phase begins.")
            .defineInRange("scheduleWorkStart", 1000, 0, 23999);

    public static final ModConfigSpec.IntValue SCHEDULE_EVENING_START = BUILDER
            .comment("World day-time tick where evening begins.")
            .defineInRange("scheduleEveningStart", 11000, 0, 23999);

    public static final ModConfigSpec.IntValue SCHEDULE_NIGHT_START = BUILDER
            .comment("World day-time tick where night begins.")
            .defineInRange("scheduleNightStart", 13000, 0, 23999);

    public static final ModConfigSpec.IntValue SCHEDULE_BED_SEARCH_RADIUS = BUILDER
            .comment("Bounded horizontal radius around an NPC home for loaded-chunk bed discovery.")
            .defineInRange("scheduleBedSearchRadius", 16, 2, 48);

    public static final ModConfigSpec.IntValue SCHEDULE_BED_SEARCH_VERTICAL = BUILDER
            .comment("Bounded vertical radius around an NPC home for loaded-chunk bed discovery.")
            .defineInRange("scheduleBedSearchVerticalRadius", 6, 1, 32);

    public static final ModConfigSpec.IntValue SCHEDULE_PATH_RETRY_COOLDOWN_TICKS = BUILDER
            .comment("Ticks between bounded navigation path retries for schedule travel.")
            .defineInRange("schedulePathRetryCooldownTicks", 40, 5, 400);

    public static final ModConfigSpec.IntValue SCHEDULE_MAX_PATH_FAILURES = BUILDER
            .comment("Failed path attempts before reconciling/clearing an unreachable schedule destination.")
            .defineInRange("scheduleMaxPathFailures", 3, 1, 10);

    // --- Generation 2.8 physical trade caravans ---
    public static final ModConfigSpec.IntValue TRADE_CARAVAN_MAX_ACTIVE = BUILDER
            .comment("Maximum active physical trade shipments simulated at once.")
            .defineInRange("tradeCaravanMaxActive", 4, 1, 32);

    public static final ModConfigSpec.IntValue TRADE_CARAVAN_ESCORTS_PER_CARAVAN = BUILDER
            .comment("Default number of physical NPC escorts requested per caravan.")
            .defineInRange("caravanEscortsPerCaravan", 2, 0, 6);

    public static final ModConfigSpec.IntValue TRADE_CARAVAN_CARGO_CAPACITY_SLOTS = BUILDER
            .comment("Usable cargo slots of a physical trade caravan (max 27).")
            .defineInRange("caravanCargoCapacitySlots", 18, 1, 27);

    public static final ModConfigSpec.IntValue TRADE_CARAVAN_MAX_SHIPMENT_ITEMS = BUILDER
            .comment("Maximum total item quantity in a single caravan shipment.")
            .defineInRange("caravanMaxShipmentItems", 2048, 1, 16384);

    public static final ModConfigSpec.IntValue TRADE_CARAVAN_MAX_ROUTE_POINTS = BUILDER
            .comment("Maximum persisted route waypoints per caravan shipment.")
            .defineInRange("caravanMaxRoutePoints", 512, 16, 4096);

    public static final ModConfigSpec.IntValue TRADE_CARAVAN_TICK_INTERVAL_TICKS = BUILDER
            .comment("Ticks between bounded physical caravan reconciliation passes.")
            .defineInRange("caravanTickIntervalTicks", 20, 5, 200);

    public static final ModConfigSpec.IntValue TRADE_CARAVAN_MAX_PER_PASS = BUILDER
            .comment("Maximum active caravan shipments examined in one scheduled pass.")
            .defineInRange("caravanMaxPerPass", 8, 1, 32);

    public static final ModConfigSpec.DoubleValue TRADE_CARAVAN_WAYPOINT_RADIUS = BUILDER
            .comment("Horizontal arrival radius in blocks for caravan route waypoints.")
            .defineInRange("caravanWaypointRadius", 3.0D, 1.0D, 8.0D);

    public static final ModConfigSpec.IntValue TRADE_CARAVAN_PATH_RETRY_TICKS = BUILDER
            .comment("Cooldown ticks between caravan navigation path retries.")
            .defineInRange("caravanPathRetryTicks", 40, 5, 400);

    public static final ModConfigSpec.IntValue TRADE_CARAVAN_MAX_PATH_FAILURES = BUILDER
            .comment("Failed path attempts before marking a caravan stuck/recovery-required.")
            .defineInRange("caravanMaxPathFailures", 5, 1, 20);

    public static final ModConfigSpec.DoubleValue TRADE_CARAVAN_ESCORT_FOLLOW_DISTANCE = BUILDER
            .comment("Distance in blocks beyond which an escort re-paths toward its caravan.")
            .defineInRange("caravanEscortFollowDistance", 5.0D, 2.0D, 16.0D);

    public static final ModConfigSpec.DoubleValue TRADE_CARAVAN_HOSTILE_RADIUS = BUILDER
            .comment("Loaded hostile-NPC search radius around a caravan for robbery/combat processing.")
            .defineInRange("caravanHostileRadius", 16.0D, 4.0D, 32.0D);

    public static final ModConfigSpec.DoubleValue TRADE_CARAVAN_ROBBERY_RANGE = BUILDER
            .comment("Physical proximity in blocks required for a hostile NPC to rob a caravan.")
            .defineInRange("caravanRobberyRange", 4.0D, 1.5D, 12.0D);

    public static final ModConfigSpec.IntValue TRADE_CARAVAN_ROBBERY_PERCENT = BUILDER
            .comment("Percentage of remaining physical cargo/payment stolen per successful robbery (1-100).")
            .defineInRange("caravanRobberyPercent", 50, 1, 100);

    public static final ModConfigSpec.IntValue TRADE_CARAVAN_ROBBERY_COOLDOWN_TICKS = BUILDER
            .comment("Minimum ticks between robberies against the same shipment.")
            .defineInRange("caravanRobberyCooldownTicks", 100, 20, 1200);

    public static final ModConfigSpec.DoubleValue TRADE_CARAVAN_MAX_HEALTH = BUILDER
            .comment("Maximum health of a physical trade caravan carrier.")
            .defineInRange("caravanMaxHealth", 60.0D, 10.0D, 500.0D);

    // --- Generation 2.9 production sites -----------------------------------------------------
    public static final ModConfigSpec.IntValue PRODUCTION_INTERVAL_TICKS = BUILDER
            .comment("Ticks between bounded production site passes. No chunk is loaded by a pass.")
            .defineInRange("productionIntervalTicks", 200, 20, 2400);

    public static final ModConfigSpec.IntValue PRODUCTION_MAX_PER_PASS = BUILDER
            .comment("Maximum production sites examined in one bounded pass using a round-robin cursor.")
            .defineInRange("productionMaxPerPass", 32, 1, 256);

    public static final ModConfigSpec.IntValue PRODUCTION_MAX_DAYS_PER_PASS = BUILDER
            .comment("Maximum missed game days processed for one production site in a single pass.")
            .defineInRange("productionMaxDaysPerPass", 3, 1, 30);

    public static final ModConfigSpec.IntValue PRODUCTION_MAX_SITES = BUILDER
            .comment("Maximum number of persisted production sites.")
            .defineInRange("productionMaxSites", 512, 1, 512);

    // --- World bootstrap (/nf start, /nf status) ---------------------------------------------
    public static final ModConfigSpec.IntValue BOOTSTRAP_REGION_SIZE = BUILDER
            .comment("Square world bootstrap region size in blocks centred on BOOTSTRAP_CENTER_X/Z.")
            .defineInRange("bootstrapRegionSize", 5000, 1500, 30000);

    public static final ModConfigSpec.IntValue BOOTSTRAP_SPACING = BUILDER
            .comment("Minimum centre-to-centre spacing in blocks between globally planned settlements.")
            .defineInRange("bootstrapSpacing", 750, 500, 1000);

    public static final ModConfigSpec.BooleanValue BOOTSTRAP_CENTER_AT_SPAWN = BUILDER
            .comment("Centre the bootstrap region on the Overworld spawn by default; false uses BOOTSTRAP_CENTER_X/Z.")
            .define("bootstrapCenterAtSpawn", true);

    public static final ModConfigSpec.IntValue BOOTSTRAP_CENTER_X = BUILDER
            .comment("Explicit world bootstrap region centre X when BOOTSTRAP_CENTER_AT_SPAWN is false.")
            .defineInRange("bootstrapCenterX", 0, -30_000_000, 30_000_000);

    public static final ModConfigSpec.IntValue BOOTSTRAP_CENTER_Z = BUILDER
            .comment("Explicit world bootstrap region centre Z when BOOTSTRAP_CENTER_AT_SPAWN is false.")
            .defineInRange("bootstrapCenterZ", 0, -30_000_000, 30_000_000);

    public static final ModConfigSpec.IntValue BOOTSTRAP_EDGE_MARGIN = BUILDER
            .comment("Safe inset margin in blocks for candidate centres/anchors/envelopes; must be at least bootstrapPlanRadiusChunks*16+128.")
            .defineInRange("bootstrapEdgeMargin", 350, 200, 1000);

    public static final ModConfigSpec.IntValue BOOTSTRAP_PLAN_RADIUS_CHUNKS = BUILDER
            .comment("Bounded chunk ticket radius used while planning/creating/preparing one bootstrap site.")
            .defineInRange("bootstrapPlanRadiusChunks", 13, 8, 20);

    public static final ModConfigSpec.ConfigValue<String> BOOTSTRAP_TEST_PROVISION_STOCK = BUILDER
            .comment("TEST ACCELERATION ONLY (default empty): comma-separated resource=amount pairs provisioned "
                    + "through the real StockLedger after bootstrap creates each settlement. Never set in production.")
            .define("bootstrapTestProvisionStock", "");

    public static final ModConfigSpec SPEC = BUILDER.build();

    private NewFrontiersConfig() {
    }
}

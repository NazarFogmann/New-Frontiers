// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.server;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.background.BackgroundSimulationService;
import com.newfrontiers.bootstrap.WorldBootstrapService;
import com.newfrontiers.background.SimulationEventService;
import com.newfrontiers.background.SimulationRuntime;
import com.newfrontiers.caravan.CaravanService;
import com.newfrontiers.economy.WalletService;
import com.newfrontiers.military.MilitaryRuntime;
import com.newfrontiers.military.MilitaryService;
import com.newfrontiers.military.ReflectiveSuperbWarfareAdapter;
import com.newfrontiers.military.SuperbWarfareEventBridge;
import com.newfrontiers.construction.BuildingReloadListener;
import com.newfrontiers.construction.ConstructionService;
import com.newfrontiers.construction.FarmService;
import com.newfrontiers.core.config.NewFrontiersConfig;
import com.newfrontiers.core.simulation.SimulationClock;
import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.economy.EconomyService;
import com.newfrontiers.integration.IntegrationRegistry;
import com.newfrontiers.infrastructure.InfrastructureReloadListener;
import com.newfrontiers.infrastructure.InfrastructureService;
import com.newfrontiers.logistics.LogisticsService;
import com.newfrontiers.logistics.NetworkService;
import com.newfrontiers.logistics.RouteService;
import com.newfrontiers.logistics.WaypointService;
import com.newfrontiers.railway.RailwayService;
import com.newfrontiers.npc.NpcService;
import com.newfrontiers.politics.DiplomacyService;
import com.newfrontiers.politics.IdentityValidator;
import com.newfrontiers.politics.PoliticalRegistry;
import com.newfrontiers.settlement.SettlementService;
import net.minecraft.server.MinecraftServer;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Server lifecycle glue for the common (logical server) side.
 *
 * <p>All world simulation in New Frontiers is server-authoritative. This class only coordinates
 * lifecycle and the Phase 1 scheduler/registry; it performs no chunk loading.</p>
 */
public final class ServerLifecycle {
    private static SimulationScheduler scheduler;

    private ServerLifecycle() {
    }

    public static void onServerStarting(ServerStartingEvent event) {
        MinecraftServer server = event.getServer();
        NewFrontiers.LOGGER.info(
                "New Frontiers attaching to server '{}' (dedicated={})",
                server.getWorldData().getLevelName(),
                server.isDedicatedServer());
    }

    public static void onServerStarted(ServerStartedEvent event) {
        SimulationClock.start(event.getServer());
        com.newfrontiers.core.simulation.SimulationMetrics.configureWindow(
                NewFrontiersConfig.METRICS_WINDOW_TICKS.get());
        scheduler = new SimulationScheduler(NewFrontiersConfig.SCHEDULER_MAX_QUEUE_SIZE.get(),
                NewFrontiersConfig.SCHEDULER_MAX_TASKS_PER_TICK.get());

        try {
            SettlementService settlements = SettlementService.load(event.getServer());
            NpcService.load(settlements, event.getServer());
            EconomyService.start(settlements, scheduler);
            com.newfrontiers.lifecycle.SettlementLifecycleService.start(settlements, event.getServer(), scheduler);
            com.newfrontiers.protection.ProtectionService protection =
                    com.newfrontiers.protection.ProtectionService.start(settlements.worldData(), event.getServer());
            String worldEditVersion = net.neoforged.fml.ModList.get().getModContainerById("worldedit")
                    .map(container -> container.getModInfo().getVersion().toString()).orElse(null);
            com.newfrontiers.protection.WorldEditAdapter.start(protection, event.getServer(), worldEditVersion);
            com.newfrontiers.protection.SuperbWarfareExplosionProtection.initialize();
            com.newfrontiers.cartography.CartographyService.start(settlements, event.getServer(), scheduler);
            com.newfrontiers.production.ProductionSiteService.start(settlements, scheduler, event.getServer());
            com.newfrontiers.economy.catalog.ItemCatalogueService.ensure(event.getServer());
            com.newfrontiers.armory.ArmoryService.start(settlements, event.getServer(), scheduler);
            com.newfrontiers.dailylife.DailyLifeService.start(settlements, event.getServer(), scheduler);
            com.newfrontiers.tradecaravan.TradeCaravanService.start(settlements, event.getServer(), scheduler);
            DiplomacyService diplomacy = DiplomacyService.load(settlements)
                    .withClock(() -> event.getServer().overworld().getGameTime());
            diplomacy.scheduleExpirations(scheduler);
            WaypointService.load(settlements);
            NetworkService.load(settlements);
            RouteService.load(settlements);
            LogisticsService logistics = LogisticsService.load(settlements)
                    .withClock(() -> event.getServer().overworld().getGameTime());
            logistics.scheduleExpiry(scheduler);
            RailwayService.start(settlements, event.getServer(), WaypointService.current().orElseThrow(),
                    logistics, scheduler);
            InfrastructureService.start(settlements, scheduler, event.getServer(),
                    WaypointService.current().orElseThrow(),
                    NetworkService.current().orElseThrow());
            ConstructionService constructionService = ConstructionService.start(settlements, scheduler, event.getServer());
            com.newfrontiers.construction.SettlementDevelopmentConstructionService.start(settlements,
                    event.getServer(), scheduler);
            com.newfrontiers.planning.CityPlanService cityPlanService =
                    com.newfrontiers.planning.CityPlanService.start(settlements, constructionService, scheduler, event.getServer());
            WorldBootstrapService.start(settlements, constructionService, cityPlanService, scheduler, event.getServer());
            com.newfrontiers.footpath.FootpathService.start(settlements, constructionService, event.getServer());
            FarmService.start(settlements, scheduler, event.getServer());

            // Phase 9: persistent background simulation, virtual caravans and player wallets.
            SimulationEventService eventService = new SimulationEventService(settlements.worldData());
            CaravanService caravanService = new CaravanService(settlements.worldData(), eventService);
            WalletService walletService = new WalletService(settlements.worldData());
            BackgroundSimulationService backgroundService = new BackgroundSimulationService(
                    settlements.worldData(), eventService, caravanService, scheduler,
                    () -> event.getServer().overworld().getGameTime(),
                    record -> {
                        var level = event.getServer().getLevel(record.dimension());
                        return level != null && level.isLoaded(record.center());
                    });
            SimulationRuntime.set(backgroundService, eventService, caravanService, walletService);
            backgroundService.start();

            // Phase 10: military organizations, real Superb Warfare turret association and missions.
            MilitaryService militaryService = new MilitaryService(settlements.worldData(),
                    event.getServer(), new ReflectiveSuperbWarfareAdapter(), scheduler);
            MilitaryRuntime.set(militaryService);
            SuperbWarfareEventBridge.register(militaryService);
            militaryService.start();
            com.newfrontiers.military.MilitarySupportService.start(settlements, scheduler,
                    event.getServer());
            com.newfrontiers.warfare.FactionWarfareService.start(settlements, scheduler,
                    event.getServer());
            NewFrontiers.LOGGER.info("Military service ready: Superb Warfare available={}",
                    militaryService.adapter().available());

            // Phase 11: urban development, physical markets, regional simulation and faction warfare.
            com.newfrontiers.market.MarketService marketService = com.newfrontiers.market.MarketService.start(
                    settlements, scheduler, event.getServer(), walletService);
            com.newfrontiers.urban.UrbanService urbanService = com.newfrontiers.urban.UrbanService.start(
                    settlements, scheduler, event.getServer(), ConstructionService.current().orElse(null));
            com.newfrontiers.regional.RegionalService regionalService =
                    com.newfrontiers.regional.RegionalService.start(settlements, scheduler, event.getServer());
            com.newfrontiers.lifecycle.SettlementLiquidationService.start(settlements, event.getServer());
            com.newfrontiers.warfare.FactionCombatService factionCombatService =
                    com.newfrontiers.warfare.FactionCombatService.start(settlements, scheduler, event.getServer());
            com.newfrontiers.settlement.SettlementPopulationService.load(settlements);
            com.newfrontiers.economy.SettlementNeedsService.start(settlements,
                    com.newfrontiers.economy.catalog.ItemCatalogueService.current()
                            .map(com.newfrontiers.economy.catalog.ItemCatalogueService::catalogue).orElse(null));
            com.newfrontiers.economy.SettlementDemandService.start(settlements);
            com.newfrontiers.economy.SettlementMarketPriceService.start(settlements);
            com.newfrontiers.economy.SettlementTradeService.start(settlements, caravanService);
            com.newfrontiers.economy.SettlementEconomicHealthService.start(settlements);
            com.newfrontiers.economy.SettlementDevelopmentService.start(settlements,
                    ConstructionService.current().orElse(null));
            com.newfrontiers.economy.LivingSettlementScheduler.start(settlements, scheduler,
                    () -> event.getServer().overworld().getGameTime());
            NewFrontiers.LOGGER.info("Phase 11 world simulation ready: urban={}, market={}, regional={}, warfare={}",
                    urbanService != null, marketService != null, regionalService != null,
                    factionCombatService != null);
            com.newfrontiers.operations.CivilizationOperationsService operationsService =
                    com.newfrontiers.operations.CivilizationOperationsService.start(
                            settlements, scheduler, event.getServer());
            NewFrontiers.LOGGER.info("Phase 12 operations coordination ready: coordinator={}",
                    operationsService != null);

            PoliticalRegistry registry = PoliticalRegistry.current();
            NewFrontiers.LOGGER.info("Political registry: {} bloc(s), {} culture(s), {} default relation pair(s)",
                    registry.blocs().size(), registry.cultures().size(), registry.defaultRelations().size());
            for (var diagnostic : IdentityValidator.inspect(settlements.worldData(), registry)) {
                NewFrontiers.LOGGER.warn("Identity diagnostic: {}", diagnostic);
            }
        } catch (RuntimeException e) {
            NewFrontiers.LOGGER.error("Settlement/NPC/economy services could not be loaded; commands may be unavailable", e);
        }

        if (NewFrontiersConfig.LOG_INTEGRATION_STATUS.get()) {
            IntegrationRegistry.logStatus(NewFrontiers.LOGGER);
        }
    }

    private static long tickWorkStartNanos;

    public static void onServerTickPre(ServerTickEvent.Pre event) {
        tickWorkStartNanos = System.nanoTime();
    }

    public static void onServerTick(ServerTickEvent.Post event) {
        SimulationClock.onServerTick(event);
        if (scheduler == null) {
            return;
        }
        long budgetNanos = NewFrontiersConfig.SCHEDULER_BUDGET_MICROS.get() * 1_000L;
        long passStart = System.nanoTime();
        SimulationScheduler.TickResult result = scheduler.tick(SimulationClock.ticksThisSession(), budgetNanos);
        long passNanos = Math.max(0L, System.nanoTime() - passStart);
        long tickWorkNanos = tickWorkStartNanos == 0L ? 0L
                : Math.max(0L, System.nanoTime() - tickWorkStartNanos);
        com.newfrontiers.core.simulation.SimulationMetrics.recordTick(passNanos, tickWorkNanos,
                result.totalProcessed());
    }

    public static SimulationScheduler scheduler() {
        return scheduler;
    }

    public static void onServerStopping(ServerStoppingEvent event) {
        SimulationClock.stop();
        SimulationRuntime.background().ifPresent(BackgroundSimulationService::stop);
        SimulationRuntime.clear();
        com.newfrontiers.operations.CivilizationOperationsService.current().ifPresent(
                com.newfrontiers.operations.CivilizationOperationsService::stop);
        com.newfrontiers.operations.CivilizationOperationsService.clear();
        com.newfrontiers.warfare.FactionCombatService.current().ifPresent(
                com.newfrontiers.warfare.FactionCombatService::stop);
        com.newfrontiers.warfare.FactionCombatService.clear();
        com.newfrontiers.regional.RegionalService.current().ifPresent(
                com.newfrontiers.regional.RegionalService::stop);
        com.newfrontiers.regional.RegionalService.clear();
        com.newfrontiers.lifecycle.SettlementLiquidationService.current().ifPresent(
                com.newfrontiers.lifecycle.SettlementLiquidationService::stop);
        com.newfrontiers.lifecycle.SettlementLiquidationService.clear();
        com.newfrontiers.economy.SettlementNeedsService.clear();
        com.newfrontiers.economy.SettlementDemandService.clear();
        com.newfrontiers.economy.SettlementMarketPriceService.clear();
        com.newfrontiers.economy.SettlementTradeService.clear();
        com.newfrontiers.economy.SettlementEconomicHealthService.clear();
        com.newfrontiers.economy.SettlementDevelopmentService.clear();
        com.newfrontiers.economy.LivingSettlementScheduler.clear();
        com.newfrontiers.market.MarketService.current().ifPresent(com.newfrontiers.market.MarketService::stop);
        com.newfrontiers.market.MarketService.clear();
        com.newfrontiers.urban.UrbanService.current().ifPresent(com.newfrontiers.urban.UrbanService::stop);
        com.newfrontiers.urban.UrbanService.clear();
        com.newfrontiers.military.MilitarySupportService.current().ifPresent(
                com.newfrontiers.military.MilitarySupportService::stop);
        com.newfrontiers.military.MilitarySupportService.clear();
        com.newfrontiers.warfare.FactionWarfareService.current().ifPresent(
                com.newfrontiers.warfare.FactionWarfareService::stop);
        com.newfrontiers.warfare.FactionWarfareService.clear();
        MilitaryRuntime.current().ifPresent(MilitaryService::stop);
        MilitaryRuntime.clear();
        FarmService.current().ifPresent(FarmService::stop);
        com.newfrontiers.footpath.FootpathService.current().ifPresent(
                com.newfrontiers.footpath.FootpathService::stop);
        com.newfrontiers.footpath.FootpathService.clear();
        WorldBootstrapService.current().ifPresent(WorldBootstrapService::stop);
        WorldBootstrapService.clear();
        com.newfrontiers.planning.CityPlanService.current().ifPresent(com.newfrontiers.planning.CityPlanService::stop);
        com.newfrontiers.planning.CityPlanService.clear();
        com.newfrontiers.construction.SettlementDevelopmentConstructionService.current().ifPresent(
                com.newfrontiers.construction.SettlementDevelopmentConstructionService::stop);
        com.newfrontiers.construction.SettlementDevelopmentConstructionService.clear();
        ConstructionService.current().ifPresent(ConstructionService::stop);
        EconomyService.current().ifPresent(EconomyService::stop);
        com.newfrontiers.lifecycle.SettlementLifecycleService.current().ifPresent(
                com.newfrontiers.lifecycle.SettlementLifecycleService::stop);
        com.newfrontiers.lifecycle.SettlementLifecycleService.clear();
        com.newfrontiers.protection.ProtectionService.current().ifPresent(
                com.newfrontiers.protection.ProtectionService::stop);
        com.newfrontiers.protection.ProtectionService.clear();
        com.newfrontiers.protection.WorldEditAdapter.clear();
        com.newfrontiers.cartography.CartographyService.current().ifPresent(
                com.newfrontiers.cartography.CartographyService::stop);
        com.newfrontiers.cartography.CartographyService.clear();
        com.newfrontiers.armory.ArmoryService.current().ifPresent(
                com.newfrontiers.armory.ArmoryService::stop);
        com.newfrontiers.armory.ArmoryService.clear();
        com.newfrontiers.dailylife.DailyLifeService.current().ifPresent(
                com.newfrontiers.dailylife.DailyLifeService::stop);
        com.newfrontiers.dailylife.DailyLifeService.clear();
        com.newfrontiers.tradecaravan.TradeCaravanService.current().ifPresent(
                com.newfrontiers.tradecaravan.TradeCaravanService::stop);
        com.newfrontiers.tradecaravan.TradeCaravanService.clear();
        com.newfrontiers.production.ProductionSiteService.current().ifPresent(
                com.newfrontiers.production.ProductionSiteService::stop);
        com.newfrontiers.production.ProductionSiteService.clear();
        com.newfrontiers.economy.catalog.ItemCatalogueService.clear();
        com.newfrontiers.production.ProductionRegistry.reset();
        NpcService.clear();
        RailwayService.current().ifPresent(RailwayService::stop);
        RailwayService.clear();
        InfrastructureService.current().ifPresent(InfrastructureService::stop);
        InfrastructureService.clear();
        LogisticsService.current().ifPresent(LogisticsService::stop);
        LogisticsService.clear();
        RouteService.clear();
        NetworkService.clear();
        WaypointService.clear();
        DiplomacyService.current().ifPresent(DiplomacyService::stop);
        DiplomacyService.clear();
        if (scheduler != null) {
            NewFrontiers.LOGGER.info("Stopping scheduler with {} pending task(s)", scheduler.pendingCount());
            scheduler.clear();
            scheduler = null;
        }
        NewFrontiers.LOGGER.info("New Frontiers simulation clock stopped; no offline progress will be applied.");
    }

    public static void onServerStopped(ServerStoppedEvent event) {
        SettlementService.clear();
        BuildingReloadListener.clear();
        InfrastructureReloadListener.clear();
        NewFrontiers.LOGGER.debug("New Frontiers detached from server.");
    }
}

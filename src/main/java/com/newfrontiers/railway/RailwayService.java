// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.logistics.LogisticsService;
import com.newfrontiers.logistics.WaypointService;
import com.newfrontiers.railway.create.CreateRailwayAdapterImpl;
import com.newfrontiers.settlement.SettlementService;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Server-side railway facade. All Create access is behind the adapter. */
public final class RailwayService {
    private static final Logger LOGGER = LoggerFactory.getLogger(RailwayService.class);
    private static RailwayService current;

    private final CreateRailwayAdapter adapter;
    private final RailwayStationService stations;
    private final RailwayTrainService trains;
    private final RailwayRouteService routes;
    private final RailwayCargoService cargo;
    private final RailwayDeliveryVerifier verifier;
    private final RailwayDispatchService dispatches;
    private final RailwayConstructionService construction;
    private final RailwayRollingStockService rollingStock;
    private final RailwayStationSurveyService stationSurveys;
    private final RailwayStationVisitRecorder visits;
    private final RailwayStationVisitService visitService;
    private final RailwayTariffService tariffs;
    private final RailwayInfrastructureService infrastructure;
    private final RailwayMaintenanceService maintenance;
    private final RailwaySecurityService security;
    private final com.newfrontiers.core.persistence.NewFrontiersWorldData data;
    private final SimulationScheduler scheduler;
    private final MinecraftServer server;
    private boolean active = true;
    private String assignmentPollCursor = "";

    private RailwayService(CreateRailwayAdapter adapter, RailwayStationService stations,
            RailwayTrainService trains, RailwayRouteService routes, RailwayCargoService cargo,
            RailwayDeliveryVerifier verifier, RailwayDispatchService dispatches,
            RailwayConstructionService construction, RailwayRollingStockService rollingStock,
            RailwayStationSurveyService stationSurveys, RailwayStationVisitRecorder visits,
            RailwayStationVisitService visitService, RailwayTariffService tariffs,
            RailwayInfrastructureService infrastructure, RailwayMaintenanceService maintenance,
            RailwaySecurityService security,
            com.newfrontiers.core.persistence.NewFrontiersWorldData data,
            SimulationScheduler scheduler, MinecraftServer server) {
        this.adapter = adapter;
        this.stations = stations;
        this.trains = trains;
        this.routes = routes;
        this.cargo = cargo;
        this.verifier = verifier;
        this.dispatches = dispatches;
        this.construction = construction;
        this.rollingStock = rollingStock;
        this.stationSurveys = stationSurveys;
        this.visits = visits;
        this.visitService = visitService;
        this.tariffs = tariffs;
        this.infrastructure = infrastructure;
        this.maintenance = maintenance;
        this.security = security;
        this.data = data;
        this.scheduler = scheduler;
        this.server = server;
    }

    public static RailwayService start(SettlementService settlements, MinecraftServer server,
            WaypointService waypoints, LogisticsService logistics, SimulationScheduler scheduler) {
        CreateRailwayAdapter adapter = new CreateRailwayAdapterImpl(server);
        RailwayStationService stationService = new RailwayStationService(settlements.worldData(), adapter,
                waypoints);
        RailwayTrainService trainService = new RailwayTrainService(settlements.worldData(), adapter);
        RailwayRouteService routeService = new RailwayRouteService(settlements.worldData(), adapter,
                stationService, trainService);
        RailwayCargoService cargoService = new RailwayCargoService(settlements.worldData(), adapter,
                stationService, server);
        RailwayDeliveryVerifier deliveryVerifier = new RailwayDeliveryVerifier(settlements.worldData(),
                cargoService, logistics);
        RailwayTariffService tariffService = new RailwayTariffService(settlements.worldData());
        RailwayDispatchService dispatchService = new RailwayDispatchService(settlements.worldData(), adapter,
                routeService, cargoService, trainService, deliveryVerifier, tariffService);
        ServerRailwayWorld world = new ServerRailwayWorld(server);
        RailwayCostModel costModel = RailwayCostModel.defaults();
        RailwayFundingService funding = new RailwayFundingService(settlements.worldData(), costModel);
        RailwayConstructionService constructionService = new RailwayConstructionService(
                settlements.worldData(), world, funding, costModel,
                RailwayRoutePlanner.Options.defaults(), adapter);
        RailwayRollingStockService rollingStockService = new RailwayRollingStockService(
                settlements.worldData(), world, adapter, stationService, trainService);
        RailwayStationSurveyService surveyService = new RailwayStationSurveyService(
                settlements.worldData(), world, adapter, rollingStockService);
        RailwayStationVisitRecorder visitRecorder = new RailwayStationVisitRecorder();
        RailwayStationVisitService visitService = new RailwayStationVisitService(
                settlements.worldData(), adapter, visitRecorder, server);
        RailwayInfrastructureService infrastructureService = new RailwayInfrastructureService(
                settlements.worldData(), server, adapter);
        RailwayMaintenanceService maintenanceService = new RailwayMaintenanceService(
                settlements.worldData(), server, infrastructureService);
        infrastructureService.bindMaintenance(maintenanceService);
        RailwaySecurityService securityService = new RailwaySecurityService(server,
                settlements.worldData());
        securityService.start();
        RailwayService service = new RailwayService(adapter, stationService, trainService, routeService,
                cargoService, deliveryVerifier, dispatchService, constructionService, rollingStockService,
                surveyService, visitRecorder, visitService, tariffService, infrastructureService,
                maintenanceService, securityService, settlements.worldData(), scheduler, server);
        current = service;
        infrastructureService.syncAssets(service.nowTick());
        service.schedule();
        LOGGER.info("Railway service ready: Create available={}, {} station(s), {} train(s), "
                        + "{} assignment(s), {} manifest(s), {} station visit(s), {} infrastructure(s), "
                        + "{} maintenance(s), {} incident(s), {} patrol(s)",
                adapter.available(), settlements.worldData().railwayStations().size(),
                settlements.worldData().railwayTrains().size(),
                settlements.worldData().railwayAssignments().size(),
                settlements.worldData().cargoManifests().size(),
                settlements.worldData().railwayStationVisits().size(),
                settlements.worldData().railwayInfrastructures().size(),
                settlements.worldData().railwayMaintenances().size(),
                settlements.worldData().railwayIncidents().size(),
                settlements.worldData().railwayPatrols().size());
        return service;
    }

    public static Optional<RailwayService> current() {
        return Optional.ofNullable(current);
    }

    public static void clear() {
        current = null;
    }

    public void stop() {
        active = false;
        if (security != null) {
            security.stop();
        }
        current = null;
    }

    private void schedule() {
        if (!active || scheduler == null) {
            return;
        }
        scheduler.scheduleUnique(40L, 14, "railway:poll", this::poll);
        scheduler.scheduleUnique(10L, 14, "railway:visits", this::pollVisits);
        scheduler.scheduleUnique(60L, 15, "railway:construction", this::advanceConstruction);
        scheduler.scheduleUnique(80L, 15, "railway:infrastructure", this::monitorInfrastructure);
        scheduler.scheduleUnique(60L, 16, "railway:maintenance", this::advanceMaintenance);
        scheduler.scheduleUnique(40L, 14, "railway:security", this::pollSecurity);
    }

    private void pollSecurity() {
        if (!active) return;
        try {
            security.poll(now());
        } catch (RuntimeException e) {
            LOGGER.error("Railway security pass failed", e);
        } finally {
            if (active && scheduler != null) {
                scheduler.scheduleUnique(40L, 14, "railway:security", this::pollSecurity);
            }
        }
    }

    private void monitorInfrastructure() {
        if (!active) return;
        try {
            infrastructure.scanBatch(now(), 4);
        } catch (RuntimeException e) {
            LOGGER.error("Railway infrastructure monitoring failed", e);
        } finally {
            if (active && scheduler != null) {
                scheduler.scheduleUnique(80L, 15, "railway:infrastructure", this::monitorInfrastructure);
            }
        }
    }

    private void advanceMaintenance() {
        if (!active) return;
        try {
            maintenance.scheduledPass(now());
        } catch (RuntimeException e) {
            LOGGER.error("Railway maintenance pass failed", e);
        } finally {
            if (active && scheduler != null) {
                scheduler.scheduleUnique(60L, 16, "railway:maintenance", this::advanceMaintenance);
            }
        }
    }

    private void pollVisits() {
        if (!active) {
            return;
        }
        try {
            visitService.poll(now());
        } catch (Exception e) {
            LOGGER.error("Railway station visit observation failed", e);
        } finally {
            if (active && scheduler != null) {
                scheduler.scheduleUnique(10L, 14, "railway:visits", this::pollVisits);
            }
        }
    }

    private void advanceConstruction() {
        if (!active) {
            return;
        }
        try {
            long tick = now();
            var validating = construction.projects().stream()
                    .filter(project -> project.status()
                            == RailwayConstructionStatus.VALIDATING)
                    .filter(project -> project.updatedTick() + 20L <= tick)
                    .sorted(Comparator.comparingLong(RailwayConstructionProject::updatedTick)
                            .thenComparing(project -> project.id().toString()))
                    .findFirst();
            if (validating.isPresent()) {
                try {
                    construction.validate(validating.get().id(), tick);
                } catch (Exception e) {
                    LOGGER.error("Railway construction validation failed for {}",
                            validating.get().id(), e);
                }
                return;
            }
            construction.projects().stream()
                    .filter(project -> project.status()
                            == RailwayConstructionStatus.IN_PROGRESS)
                    .sorted(Comparator.comparingLong(RailwayConstructionProject::lastProcessedTick)
                            .thenComparing(project -> project.id().toString()))
                    .findFirst()
                    .ifPresent(project -> {
                        try {
                            construction.advance(project.id(), 1, tick);
                        } catch (Exception e) {
                            LOGGER.error("Railway construction advance failed for {}", project.id(), e);
                        }
                    });
        } finally {
            if (active && scheduler != null) {
                scheduler.scheduleUnique(60L, 15, "railway:construction", this::advanceConstruction);
            }
        }
    }

    private void poll() {
        if (!active) {
            return;
        }
        try {
            List<UUID> activeIds = dispatches.list().stream()
                    .filter(assignment -> !assignment.status().isTerminal())
                    .map(RailwayAssignment::id)
                    .toList();
            List<UUID> ids = nextFairBatch(activeIds, assignmentPollCursor, 4);
            if (!ids.isEmpty()) {
                assignmentPollCursor = ids.getLast().toString();
            }
            for (UUID id : ids) {
                try {
                    dispatches.poll(id, now());
                } catch (com.newfrontiers.settlement.SettlementDataException | RuntimeException e) {
                    LOGGER.error("Railway assignment poll failed for {}", id, e);
                }
            }
            try {
                dispatches.reconcileOrphanTrains(now());
            } catch (RuntimeException e) {
                LOGGER.error("Railway orphan train reconciliation failed", e);
            }
            try {
                tariffs.reconcile(now());
            } catch (com.newfrontiers.settlement.SettlementDataException | RuntimeException e) {
                LOGGER.error("Railway tariff reconcile failed", e);
            }
        } finally {
            if (active && scheduler != null) {
                scheduler.scheduleUnique(40L, 14, "railway:poll", this::poll);
            }
        }
    }

    /**
     * Deterministic round-robin batch over sorted ids: continues after {@code cursor}, wrapping
     * around, so repeated calls with more than {@code limit} ids visit every id fairly.
     */
    static List<UUID> nextFairBatch(Collection<UUID> ids, String cursor, int limit) {
        if (ids == null || ids.isEmpty() || limit <= 0) {
            return List.of();
        }
        String after = cursor == null ? "" : cursor;
        List<UUID> sorted = ids.stream()
                .distinct()
                .sorted(Comparator.comparing(UUID::toString))
                .toList();
        List<UUID> batch = new ArrayList<>(Math.min(limit, sorted.size()));
        for (UUID id : sorted) {
            if (batch.size() >= limit) break;
            if (id.toString().compareTo(after) > 0) batch.add(id);
        }
        if (batch.size() < limit) {
            for (UUID id : sorted) {
                if (batch.size() >= limit) break;
                if (!batch.contains(id)) batch.add(id);
            }
        }
        return List.copyOf(batch);
    }

    private long now() {
        return server == null ? 0L : server.overworld().getGameTime();
    }

    public long nowTick() {
        return now();
    }

    public com.newfrontiers.core.persistence.NewFrontiersWorldData data() {
        return data;
    }

    public void setAssignmentPollCursorForTest(String cursor) {
        this.assignmentPollCursor = cursor == null ? "" : cursor;
    }

    public RailwayInfrastructureService infrastructure() {
        return infrastructure;
    }

    public RailwayMaintenanceService maintenance() {
        return maintenance;
    }

    public RailwaySecurityService security() {
        return security;
    }

    public int scanInfrastructureNow(int maxAssets) {
        return infrastructure.scanBatch(now(), maxAssets);
    }

    public CreateRailwayAdapter adapter() {
        return adapter;
    }

    public com.newfrontiers.core.simulation.SimulationScheduler scheduler() {
        return scheduler;
    }

    public RailwayStationService stations() {
        return stations;
    }

    public RailwayTrainService trains() {
        return trains;
    }

    public RailwayRouteService routes() {
        return routes;
    }

    public RailwayCargoService cargo() {
        return cargo;
    }

    public RailwayDeliveryVerifier verifier() {
        return verifier;
    }

    public RailwayDispatchService dispatches() {
        return dispatches;
    }

    public RailwayConstructionService construction() {
        return construction;
    }

    public RailwayRollingStockService rollingStock() {
        return rollingStock;
    }

    public RailwayStationSurveyService stationSurveys() {
        return stationSurveys;
    }

    public RailwayStationVisitRecorder visits() {
        return visits;
    }

    public RailwayStationVisitService visitService() {
        return visitService;
    }

    public RailwayTariffService tariffs() {
        return tariffs;
    }
}

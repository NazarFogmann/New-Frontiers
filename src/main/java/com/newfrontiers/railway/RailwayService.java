package com.newfrontiers.railway;

import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.logistics.LogisticsService;
import com.newfrontiers.logistics.WaypointService;
import com.newfrontiers.railway.create.CreateRailwayAdapterImpl;
import com.newfrontiers.settlement.SettlementService;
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
    private final SimulationScheduler scheduler;
    private boolean active = true;

    private RailwayService(CreateRailwayAdapter adapter, RailwayStationService stations,
            RailwayTrainService trains, RailwayRouteService routes, RailwayCargoService cargo,
            RailwayDeliveryVerifier verifier, RailwayDispatchService dispatches,
            SimulationScheduler scheduler) {
        this.adapter = adapter;
        this.stations = stations;
        this.trains = trains;
        this.routes = routes;
        this.cargo = cargo;
        this.verifier = verifier;
        this.dispatches = dispatches;
        this.scheduler = scheduler;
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
        RailwayDispatchService dispatchService = new RailwayDispatchService(settlements.worldData(), adapter,
                routeService, cargoService, trainService, deliveryVerifier);
        RailwayService service = new RailwayService(adapter, stationService, trainService, routeService,
                cargoService, deliveryVerifier, dispatchService, scheduler);
        current = service;
        service.schedule();
        LOGGER.info("Railway service ready: Create available={}, {} station(s), {} train(s), "
                        + "{} assignment(s), {} manifest(s)",
                adapter.available(), settlements.worldData().railwayStations().size(),
                settlements.worldData().railwayTrains().size(),
                settlements.worldData().railwayAssignments().size(),
                settlements.worldData().cargoManifests().size());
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
        current = null;
    }

    private void schedule() {
        if (!active || scheduler == null) {
            return;
        }
        scheduler.scheduleUnique(40L, 14, "railway:poll", this::poll);
    }

    private void poll() {
        if (!active) {
            return;
        }
        try {
            List<UUID> ids = dispatches.list().stream()
                    .filter(assignment -> !assignment.status().isTerminal())
                    .sorted(Comparator.comparingLong(RailwayAssignment::updatedTick)
                            .thenComparing(assignment -> assignment.id().toString()))
                    .limit(4)
                    .map(RailwayAssignment::id)
                    .toList();
            for (UUID id : ids) {
                try {
                    long tick = scheduler == null ? 0L : scheduler.currentTick();
                    dispatches.poll(id, tick);
                } catch (com.newfrontiers.settlement.SettlementDataException | RuntimeException e) {
                    LOGGER.error("Railway assignment poll failed for {}", id, e);
                }
            }
        } finally {
            schedule();
        }
    }

    public CreateRailwayAdapter adapter() {
        return adapter;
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
}

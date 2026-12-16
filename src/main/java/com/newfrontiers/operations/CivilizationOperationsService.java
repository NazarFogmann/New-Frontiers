// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.operations;

import com.newfrontiers.background.SimulationEventService;
import com.newfrontiers.background.SimulationRuntime;
import com.newfrontiers.caravan.CaravanService;
import com.newfrontiers.caravan.CaravanStatus;
import com.newfrontiers.caravan.VirtualCaravan;
import com.newfrontiers.construction.BuildingDefinition;
import com.newfrontiers.construction.BuildingInstance;
import com.newfrontiers.construction.BuildingRegistry;
import com.newfrontiers.construction.ConstructionProject;
import com.newfrontiers.construction.ProjectStatus;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.diplomacy.AgreementStatus;
import com.newfrontiers.diplomacy.AgreementType;
import com.newfrontiers.diplomacy.DiplomaticAgreement;
import com.newfrontiers.diplomacy.DiplomaticConflict;
import com.newfrontiers.diplomacy.ConflictStatus;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.logistics.RouteOptions;
import com.newfrontiers.logistics.RoutePlan;
import com.newfrontiers.logistics.RoutePlanner;
import com.newfrontiers.logistics.TransportModes;
import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.market.MarketOffer;
import com.newfrontiers.market.OfferStatus;
import com.newfrontiers.railway.RailwayCargoState;
import com.newfrontiers.railway.RailwayStation;
import com.newfrontiers.railway.CargoManifest;
import com.newfrontiers.regional.RegionalEventRecord;
import com.newfrontiers.regional.SettlementProfile;
import com.newfrontiers.regional.Specialization;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import com.newfrontiers.settlement.SettlementStage;
import com.newfrontiers.urban.UrbanService;
import com.newfrontiers.warfare.FactionDiplomacy;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Phase 12 civilization operations coordinator.
 *
 * <p>Connects existing settlement needs, durable stock/treasury state, logical network routing,
 * diplomacy and the Phase 9 virtual caravan service. It never fabricates cargo, money or routes:
 * a supply dispatch uses real abstract ledger stock (removed atomically by {@link CaravanService})
 * and is allowed only when a same-dimension road/abstract waypoint route, diplomatic trade
 * permission, origin surplus reserve and destination deficit exist. Decisions are bounded by a
 * persisted recent-caravan cooldown and written as bounded regional events. All diagnostics are
 * read-only.</p>
 */
public final class CivilizationOperationsService {
    private static final Logger LOGGER = LoggerFactory.getLogger(CivilizationOperationsService.class);
    public static final String TASK_KEY = "operations:pass";
    public static final String CATEGORY = "operations";
    public static final ItemResource BREAD = ItemResource.parse("minecraft:bread");
    public static final int MAX_CARAVAN_CARGO = 16;
    public static final long SUPPLY_COOLDOWN_TICKS = 2400L;
    public static final long BLOCK_EVENT_COOLDOWN_TICKS = 1200L;
    public static final String EVENT_DISPATCHED = "OPERATIONS_DISPATCH";
    public static final String EVENT_BLOCKED = "OPERATIONS_BLOCKED";

    private static CivilizationOperationsService current;
    private final NewFrontiersWorldData data;
    private final MinecraftServer server;
    private final SimulationScheduler scheduler;
    private final CaravanService caravans;
    private final RoutePlanner routePlanner;
    private LongSupplier clock = () -> 0L;
    private boolean active = true;
    private int settlementCursor;
    private long passes;
    private long evaluated;
    private long dispatched;
    private long blocked;
    private long failed;

    public CivilizationOperationsService(NewFrontiersWorldData data, MinecraftServer server,
            SimulationScheduler scheduler, CaravanService caravans) {
        this.data = Objects.requireNonNull(data, "data");
        this.server = server;
        this.scheduler = scheduler;
        this.caravans = caravans;
        this.routePlanner = new RoutePlanner(data);
    }

    public static CivilizationOperationsService start(SettlementService settlements,
            SimulationScheduler scheduler, MinecraftServer server) {
        CivilizationOperationsService service = new CivilizationOperationsService(
                settlements.worldData(), server, scheduler, SimulationRuntime.caravans().orElse(null))
                .withClock(() -> server == null ? 0L : server.overworld().getGameTime());
        current = service;
        service.schedule();
        LOGGER.info("Civilization operations service ready: caravans={} settlements={}",
                service.caravans != null, service.data.settlements().size());
        return service;
    }

    public static Optional<CivilizationOperationsService> current() {
        return Optional.ofNullable(current);
    }

    public static void clear() {
        current = null;
    }

    public CivilizationOperationsService withClock(LongSupplier supplier) {
        this.clock = supplier == null ? () -> 0L : supplier;
        return this;
    }

    public long now() {
        return Math.max(0L, clock.getAsLong());
    }

    public void stop() {
        active = false;
        current = null;
    }

    private void schedule() {
        if (!active || scheduler == null) {
            return;
        }
        scheduler.scheduleUnique(100, 32, TASK_KEY, CATEGORY, this::tick);
    }

    private void tick() {
        if (!active) {
            return;
        }
        try {
            processOnce(2, 1);
        } catch (RuntimeException e) {
            LOGGER.error("Operations pass failed", e);
        } finally {
            schedule();
        }
    }

    /**
     * Bounded, cursor-fair operations pass. Returns counts and never throws for per-settlement
     * failures; those are counted and recorded as bounded diagnostics.
     */
    public PassResult processOnce(int maxSettlements, int maxDispatches) {
        long now = now();
        long blockedStart = blocked;
        int processed = 0;
        int dispatchedNow = 0;
        List<SettlementRecord> settlements = data.settlements().stream()
                .sorted(Comparator.comparing(s -> s.id().toString())).toList();
        int total = settlements.size();
        int start = total == 0 ? 0 : Math.floorMod(settlementCursor, total);
        int limit = Math.min(Math.max(1, maxSettlements), total);
        for (int k = 0; k < limit; k++) {
            SettlementRecord destination = settlements.get((start + k) % total);
            processed++;
            evaluated++;
            try {
                long deficit = breadDeficit(destination);
                if (deficit <= 0L) {
                    continue;
                }
                if (caravans == null) {
                    block(destination.id(), "operations disabled: caravan service unavailable", now);
                    continue;
                }
                if (recentCaravan(destination.id(), now)) {
                    continue;
                }
                OriginChoice choice = selectOrigin(destination, deficit, now);
                if (choice == null) {
                    block(destination.id(), "bread shortage=" + deficit
                            + " but no eligible origin with surplus, trade permission and road/abstract route",
                            now);
                    continue;
                }
                if (dispatchedNow >= Math.max(1, maxDispatches)) {
                    continue;
                }
                dispatch(destination, choice, now);
                dispatchedNow++;
            } catch (RuntimeException e) {
                failed++;
                LOGGER.warn("Operations evaluation failed for {}: {}", destination.id(), e.getMessage());
                block(destination.id(), "operation failed: " + bounded(e.getMessage()), now);
            }
        }
        if (total > 0) {
            settlementCursor = (start + processed) % total;
        }
        passes++;
        return new PassResult(processed, dispatchedNow, (int) Math.max(0L, blocked - blockedStart), failed);
    }

    private void dispatch(SettlementRecord destination, OriginChoice choice, long now) {
        try {
            VirtualCaravan caravan = caravans.dispatch(choice.origin().id(), destination.id(),
                    choice.origin().id(), Map.of(BREAD, choice.quantity()), now);
            dispatched++;
            addEvent(destination.id(), EVENT_DISPATCHED,
                    "bread deficit=" + breadDeficit(destination) + "; origin=" + choice.origin().name()
                            + " surplus available=" + choice.available(),
                    "caravan=" + caravan.id() + " dispatched " + choice.quantity() + " bread over "
                            + caravan.distanceBlocks() + " blocks (route=" + choice.detail() + ")",
                    "arrival credits destination once; cancel/fail refunds origin once", now);
        } catch (SettlementDataException e) {
            blocked++;
            failed++;
            addBlockedEvent(destination.id(), "caravan dispatch rejected: " + bounded(e.getMessage()), now);
        }
    }

    private void block(UUID settlementId, String reason, long now) {
        blocked++;
        addBlockedEvent(settlementId, reason, now);
    }

    private void addBlockedEvent(UUID settlementId, String reason, long now) {
        if (recentEvent(settlementId, EVENT_BLOCKED, now)) {
            return;
        }
        addEvent(settlementId, EVENT_BLOCKED, reason,
                "no supply operation dispatched; stock and reservations unchanged",
                "restore surplus origin, trade permission, waypoint route or wait for cooldown", now);
    }

    private void addEvent(UUID settlementId, String type, String cause, String effect,
            String recovery, long now) {
        try {
            data.addRegionalEvent(new RegionalEventRecord(UUID.randomUUID(), settlementId, type,
                    bounded(cause, 256), bounded(effect, 256), bounded(recovery, 256), now));
        } catch (SettlementDataException e) {
            LOGGER.debug("Could not record operations event for {}: {}", settlementId, e.getMessage());
        }
    }

    private static String bounded(String value) {
        return bounded(value == null ? "" : value, 256);
    }

    private static String bounded(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }

    private long breadDeficit(SettlementRecord settlement) {
        SettlementEconomy economy = data.economy(settlement.id()).orElse(null);
        long balance = economy == null ? 0L : economy.ledger().balance(BREAD);
        long desired = Math.max(4L, settlement.population() * 2L);
        return Math.max(0L, desired - balance);
    }

    private boolean recentCaravan(UUID destinationId, long now) {
        for (VirtualCaravan caravan : data.caravans()) {
            if (!caravan.destinationSettlementId().equals(destinationId)
                    || !caravan.cargo().containsKey(BREAD)) {
                continue;
            }
            if (caravan.active()) {
                return true;
            }
            if (Math.max(0L, now - caravan.createdGameTime()) < SUPPLY_COOLDOWN_TICKS) {
                return true;
            }
        }
        return false;
    }

    private boolean recentEvent(UUID settlementId, String type, long now) {
        List<RegionalEventRecord> events = data.regionalEvents();
        for (int i = events.size() - 1; i >= 0 && i >= events.size() - 64; i--) {
            RegionalEventRecord event = events.get(i);
            if (type.equals(event.type()) && settlementId.equals(event.settlementId())
                    && Math.max(0L, now - event.tick()) < BLOCK_EVENT_COOLDOWN_TICKS) {
                return true;
            }
        }
        return false;
    }

    private OriginChoice selectOrigin(SettlementRecord destination, long deficit, long now) {
        if (!destination.dimension().equals(data.get(destination.id()).map(SettlementRecord::dimension)
                .orElse(destination.dimension()))) {
            return null;
        }
        List<Waypoint> destinationWaypoints = data.waypointsForSettlement(destination.id()).stream()
                .filter(Waypoint::enabled).sorted(Comparator.comparing(w -> w.id().toString())).toList();
        if (destinationWaypoints.isEmpty()) {
            return null;
        }
        List<SettlementRecord> candidates = new ArrayList<>(data.settlements());
        candidates.sort(Comparator.comparing(s -> s.id().toString()));
        String lastReason = null;
        for (SettlementRecord origin : candidates) {
            if (origin.id().equals(destination.id())
                    || !origin.dimension().equals(destination.dimension())) {
                continue;
            }
            SettlementEconomy economy = data.economy(origin.id()).orElse(null);
            if (economy == null) {
                continue;
            }
            long reserve = Math.max(2L, origin.population());
            long available = economy.ledger().available(BREAD);
            long surplus = available - reserve;
            if (surplus < 1L) {
                continue;
            }
            FactionDiplomacy.Relation relation = FactionDiplomacy.classify(data,
                    origin.blocId(), destination.blocId());
            if (relation == FactionDiplomacy.Relation.AT_WAR) {
                lastReason = "hostile bloc conflict";
                continue;
            }
            if (relation != FactionDiplomacy.Relation.SAME && !activeTradeTreaty(
                    origin.blocId(), destination.blocId())) {
                lastReason = "no active trade treaty";
                continue;
            }
            List<Waypoint> originWaypoints = data.waypointsForSettlement(origin.id()).stream()
                    .filter(Waypoint::enabled).sorted(Comparator.comparing(w -> w.id().toString())).toList();
            if (originWaypoints.isEmpty()) {
                lastReason = "origin has no enabled waypoint";
                continue;
            }
            RoutePlan route = null;
            for (Waypoint originWaypoint : originWaypoints) {
                for (Waypoint destinationWaypoint : destinationWaypoints) {
                    RoutePlan candidate = routePlanner.plan(originWaypoint.id(), destinationWaypoint.id(),
                            RouteOptions.modes(Set.of(TransportModes.ROAD, TransportModes.ABSTRACT)));
                    if (candidate.isFound()) {
                        route = candidate;
                        break;
                    }
                }
                if (route != null) {
                    break;
                }
            }
            if (route == null) {
                lastReason = "no enabled road/abstract logical route";
                continue;
            }
            long quantity = Math.min(MAX_CARAVAN_CARGO, Math.min(deficit, surplus));
            if (quantity <= 0L) {
                continue;
            }
            return new OriginChoice(origin, quantity, surplus,
                    "hops=" + route.hops() + " cost=" + String.format(java.util.Locale.ROOT, "%.2f",
                            route.totalCost()));
        }
        return null;
    }

    private boolean activeTradeTreaty(String blocA, String blocB) {
        ResourceLocation a = ResourceLocation.tryParse(blocA);
        ResourceLocation b = ResourceLocation.tryParse(blocB);
        if (a == null || b == null) {
            return false;
        }
        for (DiplomaticAgreement agreement : data.agreements()) {
            if (agreement.type() == AgreementType.TRADE_TREATY
                    && agreement.status() == AgreementStatus.ACTIVE
                    && agreement.participants().size() == 2
                    && agreement.includes(a) && agreement.includes(b)
                    && agreement.terms().allows(BREAD)) {
                return true;
            }
        }
        return false;
    }

    /** Read-only settlement operations diagnostic; bounded and non-mutating. */
    public SettlementDiagnostic diagnose(UUID settlementId) {
        SettlementRecord settlement = data.get(settlementId).orElse(null);
        if (settlement == null) {
            return null;
        }
        long now = now();
        SettlementEconomy economy = data.economy(settlementId).orElse(null);
        long treasury = economy == null ? 0L : economy.currencyBalance();
        long bread = economy == null ? 0L : economy.ledger().balance(BREAD);
        long desiredBread = Math.max(4L, settlement.population() * 2L);
        int housing = UrbanService.current().map(u -> u.residentialCapacity(settlementId)).orElse(0);
        int jobs = UrbanService.current().map(u -> u.workplaceCapacity(settlementId)).orElse(0);
        int activeProjects = 0;
        int blockedProjects = 0;
        List<String> blockers = new ArrayList<>();
        for (ConstructionProject project : data.projectsForSettlement(settlementId)) {
            if (project.status().isTerminal()) {
                continue;
            }
            activeProjects++;
            if (project.status() == ProjectStatus.WAITING_FOR_MATERIALS
                    || project.status() == ProjectStatus.WAITING_FOR_SITE
                    || project.status() == ProjectStatus.PAUSED) {
                blockedProjects++;
                if (blockers.size() < 4) {
                    blockers.add("construction " + project.buildingId().getPath() + ": " + project.status()
                            + (project.message().isBlank() ? "" : " - " + bounded(project.message(), 100)));
                }
            }
        }
        int openOffers = (int) data.marketOffersForSettlement(settlementId).stream()
                .filter(o -> o.status() == OfferStatus.OPEN && !o.isExpired(now)).count();
        boolean hasCommercial = hasCategory(settlementId, BuildingRegistry.current(),
                com.newfrontiers.construction.BuildingCategory.COMMERCIAL);
        if (!hasCommercial) {
            blockers.add("market: no completed commercial building");
        } else if (openOffers == 0) {
            blockers.add("market: no open physical offers (market container/stock/refresh needed)");
        }
        int waypointCount = data.waypointsForSettlement(settlementId).size();
        if (waypointCount == 0) {
            blockers.add("transport: no settlement waypoint for logical routing");
        }
        int inbound = 0;
        int outbound = 0;
        int recovery = 0;
        for (VirtualCaravan caravan : data.caravans()) {
            if (!caravan.active()) {
                continue;
            }
            if (caravan.status() == CaravanStatus.RECOVERY_REQUIRED) {
                recovery++;
                if (caravan.originSettlementId().equals(settlementId)
                        || caravan.destinationSettlementId().equals(settlementId)) {
                    blockers.add("transport: caravan " + caravan.id() + " RECOVERY_REQUIRED ("
                            + bounded(caravan.message(), 80) + ")");
                }
            }
            if (caravan.destinationSettlementId().equals(settlementId) && caravan.active()) {
                inbound++;
            }
            if (caravan.originSettlementId().equals(settlementId) && caravan.active()) {
                outbound++;
            }
        }
        boolean atWar = data.conflicts().stream()
                .anyMatch(c -> c.status() == ConflictStatus.ACTIVE
                        && c.participants().stream().anyMatch(p -> p.toString().equals(settlement.blocId())));
        if (atWar) {
            blockers.add("diplomacy: active conflict for " + settlement.blocId() + " (hostile routes blocked)");
        }
        int treaties = 0;
        ResourceLocation bloc = ResourceLocation.tryParse(settlement.blocId());
        if (bloc != null) {
            for (DiplomaticAgreement agreement : data.agreements()) {
                if (agreement.type() == AgreementType.TRADE_TREATY
                        && agreement.status() == AgreementStatus.ACTIVE
                        && agreement.includes(bloc)) {
                    treaties++;
                }
            }
        }
        int activeMissions = 0;
        for (var mission : data.militaryMissions()) {
            if (mission.settlementId().equals(settlementId) && !mission.status().isTerminal()) {
                activeMissions++;
                if (mission.status() == com.newfrontiers.military.MilitaryMissionStatus.WAITING_FOR_SUPPLIES) {
                    blockers.add("military: mission " + mission.id() + " WAITING_FOR_SUPPLIES");
                }
            }
        }
        int railStations = 0;
        for (RailwayStation station : data.railwayStations()) {
            if (station.settlementId().equals(settlementId)) {
                railStations++;
            }
        }
        int pendingRailCargo = 0;
        for (CargoManifest manifest : data.cargoManifests()) {
            if (!manifest.state().isTerminal()) {
                pendingRailCargo++;
                if (manifest.state() == RailwayCargoState.RECOVERY_REQUIRED && blockers.size() < 6) {
                    blockers.add("railway: manifest " + manifest.id() + " RECOVERY_REQUIRED");
                }
            }
        }
        if (bread < desiredBread) {
            blockers.add("food: bread=" + bread + " below desired=" + desiredBread);
        }
        if (treasury <= 0L) {
            blockers.add("treasury: no available credits");
        }
        SettlementProfile profile = data.settlementProfile(settlementId).orElse(null);
        Specialization specialization = profile == null ? Specialization.MIXED : profile.specialization();
        return new SettlementDiagnostic(settlementId, settlement.name(), settlement.stage(),
                settlement.population(), treasury, bread, desiredBread, housing, jobs,
                activeProjects, blockedProjects, openOffers, waypointCount, inbound, outbound,
                recovery, railStations, pendingRailCargo, activeMissions, atWar, treaties,
                specialization, List.copyOf(blockers));
    }

    public List<SettlementDiagnostic> diagnoseAll(int maxSettlements) {
        int limit = Math.max(1, Math.min(maxSettlements, 32));
        return data.settlements().stream().sorted(Comparator.comparing(s -> s.id().toString()))
                .limit(limit).map(s -> diagnose(s.id())).filter(Objects::nonNull).toList();
    }

    private boolean hasCategory(UUID settlementId, BuildingRegistry registry,
            com.newfrontiers.construction.BuildingCategory category) {
        for (BuildingInstance building : data.buildingsForSettlement(settlementId)) {
            BuildingDefinition def = registry.get(building.buildingId()).orElse(null);
            if (def != null && def.category() == category) {
                return true;
            }
        }
        return false;
    }

    public Metrics metrics() {
        return new Metrics(passes, evaluated, dispatched, blocked, failed);
    }

    public record PassResult(int evaluated, int dispatched, int blocked, long failed) {
    }

    public record Metrics(long passes, long evaluated, long dispatched, long blocked, long failed) {
    }

    public record OriginChoice(SettlementRecord origin, long quantity, long available, String detail) {
    }

    public record SettlementDiagnostic(
            UUID settlementId,
            String name,
            SettlementStage stage,
            int population,
            long treasury,
            long bread,
            long desiredBread,
            int housingCapacity,
            int jobs,
            int activeProjects,
            int blockedProjects,
            int openMarketOffers,
            int waypointCount,
            int activeCaravansInbound,
            int activeCaravansOutbound,
            int recoveryCaravans,
            int railwayStations,
            int pendingRailCargo,
            int activeMilitaryMissions,
            boolean atWar,
            int activeTradeTreaties,
            Specialization specialization,
            List<String> blockers) {
    }
}

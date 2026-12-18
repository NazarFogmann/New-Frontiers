// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.regional;

import com.newfrontiers.construction.BlockKind;
import com.newfrontiers.construction.BuildingCategory;
import com.newfrontiers.construction.BuildingDefinition;
import com.newfrontiers.construction.BuildingInstance;
import com.newfrontiers.construction.BuildingRegistry;
import com.newfrontiers.construction.ConstructionWorld;
import com.newfrontiers.construction.MaterialStore;
import com.newfrontiers.construction.ServerConstructionWorld;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.settlement.ContentIds;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementPopulationService;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import com.newfrontiers.settlement.SettlementStage;
import com.newfrontiers.urban.UrbanService;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.levelgen.Heightmap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Phase 11 regional civilization service: condition-driven growth/stages, specialization,
 * idempotent abstract migration (never teleports or duplicates entities), recoverable physical
 * settlement founding and bounded grounded regional events.
 */
public final class RegionalService {
    private static final Logger LOGGER = LoggerFactory.getLogger(RegionalService.class);
    private static final int FOUNDING_RADIUS = 64;

    private static RegionalService current;

    private final NewFrontiersWorldData data;
    private final MinecraftServer server;
    private final SimulationScheduler scheduler;
    private final ConstructionWorld world;
    private LongSupplier clock = () -> 0L;
    private boolean active = true;
    private long migrationSpeedBlocksPerTick = 1;
    private int settlementCursor;

    public RegionalService(NewFrontiersWorldData data, MinecraftServer server, SimulationScheduler scheduler,
            ConstructionWorld world) {
        this.data = data;
        this.server = server;
        this.scheduler = scheduler;
        this.world = world;
    }

    public static RegionalService start(SettlementService settlements, SimulationScheduler scheduler,
            MinecraftServer server) {
        RegionalService service = new RegionalService(settlements.worldData(), server, scheduler,
                server == null ? null : new ServerConstructionWorld(server))
                .withClock(() -> com.newfrontiers.core.simulation.SimulationClock.ticksThisSession());
        current = service;
        service.schedule();
        LOGGER.info("Regional service ready: {} profile(s), {} migration(s), {} event(s)",
                service.data.settlementProfiles().size(), service.data.migrations().size(),
                service.data.regionalEvents().size());
        return service;
    }

    public static Optional<RegionalService> current() {
        return Optional.ofNullable(current);
    }

    public static void clear() {
        current = null;
    }

    public RegionalService withClock(LongSupplier supplier) {
        this.clock = supplier == null ? () -> 0L : supplier;
        return this;
    }

    public void stop() {
        active = false;
        current = null;
    }

    public long now() {
        return Math.max(0L, clock.getAsLong());
    }

    private void schedule() {
        if (!active || scheduler == null) {
            return;
        }
        scheduler.scheduleUnique(60, 30, "regional:tick", "regional", this::tick);
    }

    private void tick() {
        if (!active) {
            return;
        }
        try {
            processOnce(4, 60);
        } catch (RuntimeException e) {
            LOGGER.error("Regional pass failed", e);
        } finally {
            schedule();
        }
    }

    public PassResult processOnce(int maxSettlements, int tickDelta) {
        long now = now();
        int profiled = 0;
        int events = 0;
        int growth = 0;
        List<SettlementRecord> settlements = data.settlements().stream()
                .sorted(Comparator.comparing(s -> s.id().toString())).toList();
        int processed = 0;
        int total = settlements.size();
        int start = total == 0 ? 0 : Math.floorMod(settlementCursor, total);
        for (int k = 0; k < Math.min(Math.max(1, maxSettlements), total); k++) {
            SettlementRecord settlement = settlements.get((start + k) % total);
            try {
                SettlementProfile profile = evaluateAndStoreProfile(settlement, now);
                profiled++;
                GrowthOutcome outcome = applyGrowth(settlement, profile, now, events);
                events += outcome.events();
                growth += outcome.changed() ? 1 : 0;
            } catch (SettlementDataException | RuntimeException e) {
                LOGGER.debug("Regional evaluation failed for {}: {}", settlement.id(), e.getMessage());
            }
            processed++;
        }
        if (total > 0) {
            settlementCursor = (start + processed) % total;
        }
        int migrated = 0;
        for (MigrationRecord migration : data.migrations().stream()
                .filter(m -> !m.status().isTerminal()).limit(4).toList()) {
            try {
                if (advanceMigrationInternal(migration.id(), tickDelta, now)) {
                    migrated++;
                    events++;
                }
            } catch (SettlementDataException e) {
                LOGGER.warn("Migration {} failed: {}", migration.id(), e.getMessage());
            }
        }
        int founded = 0;
        for (SettlementFounding founding : data.foundings().stream()
                .filter(f -> !f.status().isTerminal()).limit(2).toList()) {
            try {
                if (advanceFoundingInternal(founding.id(), 8, now)) {
                    founded++;
                    events++;
                }
            } catch (SettlementDataException e) {
                LOGGER.warn("Founding {} failed: {}", founding.id(), e.getMessage());
            }
        }
        maybeAutoSettle(now);
        return new PassResult(profiled, growth, migrated, founded, events);
    }

    // --- specialization ----------------------------------------------------------------------

    public SettlementProfile evaluateAndStoreProfile(SettlementRecord settlement, long now)
            throws SettlementDataException {
        SettlementProfile previous = data.settlementProfile(settlement.id()).orElse(null);
        SettlementProfile candidate = evaluateProfile(settlement, now);
        if (previous == null || previous.specialization() != candidate.specialization()) {
            data.putSettlementProfile(candidate);
            if (previous != null) {
                addEvent(settlement.id(), "SPECIALIZATION_CHANGED",
                        "observed economic activity shifted specialization",
                        previous.specialization() + " -> " + candidate.specialization(),
                        "verify physical buildings, production and transport remain operational", now);
            }
        }
        return candidate;
    }

    public SettlementProfile evaluateProfile(SettlementRecord settlement, long now) {
        BuildingRegistry registry = BuildingRegistry.current();
        int farms = 0;
        int workshops = 0;
        int commercial = 0;
        int warehouses = 0;
        int publicBuildings = 0;
        for (BuildingInstance building : data.buildingsForSettlement(settlement.id())) {
            BuildingDefinition def = registry.get(building.buildingId()).orElse(null);
            if (def == null) {
                continue;
            }
            switch (def.category()) {
                case AGRICULTURE, FOOD_PRODUCTION -> farms++;
                case WORKSHOP -> workshops++;
                case COMMERCIAL -> commercial++;
                case STORAGE -> warehouses++;
                case PUBLIC -> publicBuildings++;
                default -> {
                }
            }
        }
        int foodProductionRules = 0;
        int otherProductionRules = 0;
        SettlementEconomy economy = data.economy(settlement.id()).orElse(null);
        if (economy != null) {
            for (var rule : economy.rules()) {
                boolean food = rule.outputs().keySet().stream()
                        .anyMatch(r -> SettlementGrowth.isFoodItem(r.itemId().toString()));
                if (food) {
                    foodProductionRules++;
                } else {
                    otherProductionRules++;
                }
            }
        }
        int militaryPresence = (int) data.militaryOrganizations().stream()
                .filter(o -> o.settlementId().equals(settlement.id())).count();
        int militaryBuildings = 0;
        for (BuildingInstance building : data.buildingsForSettlement(settlement.id())) {
            if (registry.get(building.buildingId()).map(d -> d.category() == BuildingCategory.MILITARY).orElse(false)) {
                militaryBuildings++;
            }
        }
        boolean hasWaypoint = data.waypoints().stream().anyMatch(w -> settlement.id().equals(w.settlementId()));
        boolean hasLogistics = connectionCount(settlement.id()) > 0
                && data.infrastructureRecords().stream().anyMatch(r -> r.settlementId().equals(settlement.id()));
        Specialization chosen = Specialization.MIXED;
        String reason = "no dominant physical specialization observed";
        if (militaryBuildings > 0 || militaryPresence > 0) {
            chosen = Specialization.MILITARY;
            reason = "military buildings=" + militaryBuildings + ", organizations=" + militaryPresence;
        } else if (workshops >= 2 || (workshops >= 1 && otherProductionRules > 0)) {
            chosen = Specialization.INDUSTRIAL;
            reason = "workshops=" + workshops + ", non-food production rules=" + otherProductionRules;
        } else if (commercial >= 1) {
            chosen = Specialization.COMMERCIAL;
            reason = "commercial buildings=" + commercial + ", warehouses=" + warehouses;
        } else if (farms > 0 || foodProductionRules >= 2) {
            chosen = Specialization.AGRICULTURAL;
            reason = "farm buildings=" + farms + ", food production rules=" + foodProductionRules;
        } else if (hasWaypoint && (data.railwayStations().stream().anyMatch(s -> settlement.id().equals(s.settlementId()))
                || data.infrastructureRecords().stream().anyMatch(r -> r.settlementId().equals(settlement.id())))) {
            chosen = Specialization.LOGISTICS;
            reason = "waypoint, station or infrastructure records present";
        }
        return new SettlementProfile(settlement.id(), chosen, reason, now);
    }

    // --- growth and regional events ----------------------------------------------------------

    private GrowthOutcome applyGrowth(SettlementRecord settlement, SettlementProfile profile, long now, int events)
            throws SettlementDataException {
        BuildingRegistry registry = BuildingRegistry.current();
        int residentialCapacity = residentialCapacity(settlement.id(), registry);
        int jobs = workplaceJobs(settlement.id(), registry);
        int food = foodStock(settlement.id());
        int completed = data.buildingsForSettlement(settlement.id()).size();
        boolean hasMarket = hasCategory(settlement.id(), BuildingCategory.COMMERCIAL, registry);
        boolean hasWorkshop = hasCategory(settlement.id(), BuildingCategory.WORKSHOP, registry);
        SettlementEconomy economy = data.economy(settlement.id()).orElse(null);
        long treasury = economy == null ? 0L : economy.currencyBalance();
        boolean conflict = hasActiveConflict(settlement);
        int links = connectionCount(settlement.id());
        SettlementGrowth.Conditions conditions = new SettlementGrowth.Conditions(food, residentialCapacity, jobs,
                completed, hasMarket, hasWorkshop, treasury, conflict, links);
        SettlementGrowth.Decision decision = SettlementGrowth.evaluate(settlement, conditions);
        boolean changed = false;
        if (decision.stageChanged()) {
            SettlementRecord updated = settlement.withStage(decision.nextStage());
            data.update(updated);
            settlement = updated;
            addEvent(settlement.id(), "STAGE_CHANGED", decision.reason(),
                    settlement.stage().id(), "maintain conditions to support continued development", now);
            changed = true;
        }
        if (decision.canGrowPopulation()) {
            int newPop = settlement.population() + 1;
            SettlementRecord updated = new SettlementRecord(settlement.id(), settlement.name(),
                    settlement.cultureId(), settlement.factionId(), settlement.dimension(), settlement.center(),
                    settlement.stage(), newPop, settlement.foundedTick());
            data.update(updated);
            // Every new resident receives a unique durable NPC identity; no existing entity is teleported.
            NpcRecord resident = new NpcRecord(UUID.randomUUID(), settlement.id(),
                    uniqueResidentName(settlement.id(), "Resident", newPop), settlement.cultureId(),
                    settlement.blocId(), "", settlement.dimension(), settlement.center(), null, NpcNeeds.initial(),
                    NpcLifeState.ALIVE, null, now);
            data.addNpc(resident);
            SettlementPopulationService.syncPopulation(data, settlement.id(), now);
            addEvent(settlement.id(), "POPULATION_GREW", decision.reason(),
                    "population " + (newPop - 1) + " -> " + newPop + "; durable resident identity created",
                    "housing and food must keep pace with population", now);
            changed = true;
        }
        if (food < settlement.population() && events < 6) {
            if (recentEventAbsent(settlement.id(), "FOOD_SHORTAGE", now, 1200L)) {
                addEvent(settlement.id(), "FOOD_SHORTAGE",
                        "ledger food stock " + food + " below population " + settlement.population(),
                        "growth suspended; residents at risk",
                        "produce food or accept market raw-good offers", now);
                events++;
                changed = true;
            }
        }
        if (treasury < 200L && events < 6) {
            if (recentEventAbsent(settlement.id(), "TREASURY_LOW", now, 1200L)) {
                addEvent(settlement.id(), "TREASURY_LOW", "treasury balance " + treasury + " credits",
                        "finished-item procurement pauses",
                        "sell market surplus or finish goods for credits", now);
                events++;
                changed = true;
            }
        }
        return new GrowthOutcome(changed, events);
    }

    public int residentialCapacity(UUID settlementId, BuildingRegistry registry) {
        int total = 0;
        for (BuildingInstance building : data.buildingsForSettlement(settlementId)) {
            BuildingDefinition def = registry.get(building.buildingId()).orElse(null);
            if (def != null && def.category() == BuildingCategory.HOUSING) {
                total += def.residentialCapacity();
            }
        }
        return total;
    }

    public int workplaceJobs(UUID settlementId, BuildingRegistry registry) {
        int total = 0;
        for (BuildingInstance building : data.buildingsForSettlement(settlementId)) {
            BuildingDefinition def = registry.get(building.buildingId()).orElse(null);
            if (def != null) {
                total += def.workplaceJobs();
            }
        }
        return total;
    }

    private boolean hasCategory(UUID settlementId, BuildingCategory category, BuildingRegistry registry) {
        return data.buildingsForSettlement(settlementId).stream()
                .anyMatch(b -> registry.get(b.buildingId()).map(d -> d.category() == category).orElse(false));
    }

    public int foodStock(UUID settlementId) {
        SettlementEconomy economy = data.economy(settlementId).orElse(null);
        if (economy == null) {
            return 0;
        }
        long total = 0L;
        for (Map.Entry<ItemResource, Long> entry : economy.ledger().balances().entrySet()) {
            if (SettlementGrowth.isFoodItem(entry.getKey().itemId().toString())) {
                total += entry.getValue();
            }
        }
        return (int) Math.min(Integer.MAX_VALUE, total);
    }

    private int connectionCount(UUID settlementId) {
        int count = 0;
        for (var waypoint : data.waypointsForSettlement(settlementId)) {
            count += data.connectionsForWaypoint(waypoint.id()).size();
        }
        return count;
    }

    public boolean hasActiveConflict(SettlementRecord settlement) {
        ResourceLocation bloc = ResourceLocation.tryParse(settlement.blocId());
        if (bloc == null) {
            return false;
        }
        return data.conflicts().stream().anyMatch(c -> c.status() == com.newfrontiers.diplomacy.ConflictStatus.ACTIVE
                && c.participants().contains(bloc));
    }

    public boolean recentEventAbsent(UUID settlementId, String type, long now, long cooldown) {
        for (int i = data.regionalEvents().size() - 1; i >= 0; i--) {
            RegionalEventRecord event = data.regionalEvents().get(i);
            if (type.equals(event.type()) && (settlementId == null || settlementId.equals(event.settlementId()))) {
                return now - event.tick() > cooldown;
            }
        }
        return true;
    }

    public void addEvent(UUID settlementId, String type, String cause, String effect, String recovery, long tick)
            throws SettlementDataException {
        data.addRegionalEvent(new RegionalEventRecord(UUID.randomUUID(), settlementId, type, cause, effect,
                recovery, tick));
    }

    // --- migration ---------------------------------------------------------------------------

    public MigrationRecord planMigration(UUID originId, UUID destinationId, int population, long tick)
            throws SettlementDataException {
        SettlementRecord origin = data.get(originId)
                .orElseThrow(() -> new SettlementDataException("unknown origin settlement: " + originId));
        SettlementRecord destination = data.get(destinationId)
                .orElseThrow(() -> new SettlementDataException("unknown destination settlement: " + destinationId));
        if (population <= 0 || population > 16) {
            throw new SettlementDataException("migration population must be in [1,16]");
        }
        if (!origin.dimension().equals(destination.dimension())) {
            throw new SettlementDataException("migration requires settlements in the same dimension");
        }
        if (origin.population() - population < 1) {
            throw new SettlementDataException("origin settlement must retain at least one resident");
        }
        if (origin.id().equals(destination.id())) {
            throw new SettlementDataException("origin and destination must differ");
        }
        if (hasActiveConflict(origin) || hasActiveConflict(destination)) {
            throw new SettlementDataException("migration deferred during active conflict");
        }
        int food = foodStock(originId);
        if (food < population) {
            throw new SettlementDataException("origin lacks food stock for migration: have " + food);
        }
        BuildingRegistry registry = BuildingRegistry.current();
        int spareHousing = residentialCapacity(destinationId, registry) - destination.population();
        if (spareHousing < population) {
            throw new SettlementDataException("destination lacks spare residential capacity: spare=" + spareHousing);
        }
        int distance = (int) Math.ceil(Math.sqrt(origin.center().distSqr(destination.center())));
        int duration = Math.max(20, Math.min(12000, distance / (int) Math.max(1L, migrationSpeedBlocksPerTick)));
        UUID id = UUID.randomUUID();
        MigrationRecord migration = new MigrationRecord(id, originId, destinationId, population, duration,
                duration, MigrationStatus.IN_PROGRESS, tick, tick,
                "planned idempotent demographic transfer over " + distance + " blocks; no entity teleport");
        data.putMigration(migration);
        addEvent(originId, "MIGRATION_STARTED", "route distance " + distance + " blocks, population " + population,
                "migration " + id + " in progress", "arrival updates both settlements atomically", tick);
        return migration;
    }

    public MigrationRecord advanceMigration(UUID migrationId, int deltaTicks, long tick)
            throws SettlementDataException {
        MigrationRecord before = data.migration(migrationId)
                .orElseThrow(() -> new SettlementDataException("unknown migration: " + migrationId));
        if (before.status().isTerminal()) {
            return before;
        }
        advanceMigrationInternal(migrationId, deltaTicks, tick);
        return data.migration(migrationId).orElseThrow();
    }

    private boolean advanceMigrationInternal(UUID migrationId, int deltaTicks, long now)
            throws SettlementDataException {
        MigrationRecord migration = data.migration(migrationId).orElse(null);
        if (migration == null || migration.status().isTerminal()) {
            return false;
        }
        if (migration.status() == MigrationStatus.PLANNED) {
            migration = migration.withProgress(migration.remainingTicks(), MigrationStatus.IN_PROGRESS, now,
                    "migration in progress");
            data.putMigration(migration);
        }
        int remaining = Math.max(0, migration.remainingTicks() - Math.max(0, deltaTicks));
        if (remaining > 0) {
            data.putMigration(migration.withProgress(remaining, MigrationStatus.IN_PROGRESS, now,
                    "migration remaining " + remaining + " ticks"));
            return false;
        }
        SettlementRecord origin = data.get(migration.originSettlementId()).orElse(null);
        SettlementRecord destination = data.get(migration.destinationSettlementId()).orElse(null);
        if (origin == null || destination == null) {
            data.putMigration(migration.withProgress(0, MigrationStatus.FAILED, now,
                    "settlement disappeared before migration arrival"));
            return true;
        }
        BuildingRegistry registry = BuildingRegistry.current();
        int spare = residentialCapacity(destination.id(), registry) - destination.population();
        if (origin.population() < migration.population() || spare < migration.population()) {
            data.putMigration(migration.withProgress(0, MigrationStatus.FAILED, now,
                    "origin/destination conditions changed before arrival; no population moved"));
            addEvent(origin.id(), "MIGRATION_FAILED", "conditions changed",
                    "no population transferred", "review housing and origin population", now);
            return true;
        }
        SettlementRecord newOrigin = new SettlementRecord(origin.id(), origin.name(), origin.cultureId(),
                origin.factionId(), origin.dimension(), origin.center(), origin.stage(),
                origin.population() - migration.population(), origin.foundedTick());
        SettlementRecord newDestination = new SettlementRecord(destination.id(), destination.name(),
                destination.cultureId(), destination.factionId(), destination.dimension(), destination.center(),
                destination.stage(), destination.population() + migration.population(),
                destination.foundedTick());
        data.update(newOrigin);
        data.update(newDestination);
        for (int i = 0; i < migration.population(); i++) {
            transferOrCreateResident(origin.id(), destination, "Migrant",
                    newDestination.population() - migration.population() + i + 1, now);
        }
        SettlementPopulationService.syncPopulation(data, origin.id(), now);
        SettlementPopulationService.syncPopulation(data, destination.id(), now);
        data.putMigration(migration.withProgress(0, MigrationStatus.COMPLETED, now,
                "migration arrived; population moved once; no entity teleported"));
        addEvent(destination.id(), "MIGRATION_COMPLETED", "migration " + migration.id() + " arrived",
                "population " + destination.population() + " -> " + newDestination.population(),
                "assign housing/workplaces from existing buildings", now);
        return true;
    }

    // --- settlement founding -----------------------------------------------------------------

    public SettlementFounding planFounding(UUID sourceSettlementId, String name, BlockPos targetCenter,
            long tick) throws SettlementDataException {
        SettlementRecord source = data.get(sourceSettlementId)
                .orElseThrow(() -> new SettlementDataException("unknown source settlement: " + sourceSettlementId));
        if (targetCenter == null) {
            throw new SettlementDataException("founding target position is required");
        }
        ServerLevel level = server == null ? null : server.getLevel(source.dimension());
        if (level == null || !level.isLoaded(targetCenter)) {
            throw new SettlementDataException("founding target chunk is not loaded; never force-loading");
        }
        int distance = (int) Math.ceil(Math.sqrt(source.center().distSqr(targetCenter)));
        if (distance < FOUNDING_RADIUS) {
            throw new SettlementDataException("founding target must be at least " + FOUNDING_RADIUS
                    + " blocks from the source settlement");
        }
        for (SettlementRecord other : data.settlements()) {
            if (other.dimension().equals(source.dimension())
                    && Math.sqrt(other.center().distSqr(targetCenter)) < 48.0) {
                throw new SettlementDataException("target is too close to settlement " + other.name());
            }
        }
        if (source.population() < 2) {
            throw new SettlementDataException("source settlement needs at least two residents for founding");
        }
        if (hasActiveConflict(source)) {
            throw new SettlementDataException("founding deferred during active conflict");
        }
        if (foodStock(source.id()) < 2) {
            throw new SettlementDataException("source settlement lacks food reserve for a founding expedition");
        }
        BlockPos storagePos = findContainer(level, source.center(), 8);
        if (storagePos == null) {
            throw new SettlementDataException("source settlement has no loaded physical material container");
        }
        // Validate 3x3 flat terrain and air at target before accepting the project.
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                BlockPos ground = targetCenter.offset(dx, -1, dz);
                BlockPos air = targetCenter.offset(dx, -1, dz);
                BlockPos feet = targetCenter.offset(dx, 0, dz);
                BlockPos head = targetCenter.offset(dx, 1, dz);
                BlockKind groundKind = world.kindAt(source.dimension(), ground);
                if (groundKind != BlockKind.SOLID && groundKind != BlockKind.SOFT_NATURAL) {
                    throw new SettlementDataException("founding terrain is not supported at " + ground.toShortString());
                }
                if (world.kindAt(source.dimension(), feet) != BlockKind.AIR
                        || world.kindAt(source.dimension(), head) != BlockKind.AIR) {
                    throw new SettlementDataException("founding terrain is obstructed at " + feet.toShortString());
                }
            }
        }
        SettlementFounding founding = new SettlementFounding(UUID.randomUUID(), source.id(), name.trim(),
                source.cultureId(), source.blocId(), source.dimension().location().toString(), targetCenter,
                storagePos, 0, 10, FoundingStatus.PLANNED, tick, tick,
                "founding camp planned; consumes 9 oak planks and 1 campfire from source container");
        data.putFounding(founding);
        return founding;
    }

    public SettlementFounding advanceFounding(UUID foundingId, int maxBlocks, long tick)
            throws SettlementDataException {
        SettlementFounding before = data.founding(foundingId)
                .orElseThrow(() -> new SettlementDataException("unknown founding: " + foundingId));
        if (before.status().isTerminal()) {
            return before;
        }
        advanceFoundingInternal(foundingId, maxBlocks, tick);
        return data.founding(foundingId).orElseThrow();
    }

    private boolean advanceFoundingInternal(UUID foundingId, int maxBlocks, long now)
            throws SettlementDataException {
        SettlementFounding founding = data.founding(foundingId).orElse(null);
        if (founding == null || founding.status().isTerminal()) {
            return false;
        }
        SettlementRecord source = data.get(founding.sourceSettlementId()).orElse(null);
        if (source == null) {
            data.putFounding(founding.withProgress(founding.blockIndex(), FoundingStatus.FAILED, now,
                    "source settlement disappeared"));
            return true;
        }
        ServerLevel level = server == null ? null : server.getLevel(source.dimension());
        if (level == null || !level.isLoaded(founding.targetCenter())
                || !level.isLoaded(founding.storagePos())) {
            data.putFounding(founding.withProgress(founding.blockIndex(), FoundingStatus.WAITING_FOR_CHUNK, now,
                    "founding target/source chunk unloaded; waiting without force-loading"));
            return false;
        }
        MaterialStore store = world.materialStore(source.dimension(), founding.storagePos());
        if (store == null || !store.accessible()) {
            data.putFounding(founding.withProgress(founding.blockIndex(), FoundingStatus.WAITING_FOR_MATERIALS,
                    now, "source material container unavailable"));
            return false;
        }
        List<FoundingBlock> plan = foundingPlan(founding.targetCenter());
        int index = founding.blockIndex();
        int placed = 0;
        int budget = Math.max(1, maxBlocks);
        while (index < plan.size() && placed < budget) {
            FoundingBlock block = plan.get(index);
            if (world.matchesState(source.dimension(), block.pos(), block.state())) {
                index++;
                continue;
            }
            BlockKind kind = world.kindAt(source.dimension(), block.pos());
            if (kind != BlockKind.AIR && kind != BlockKind.REPLACEABLE) {
                data.putFounding(founding.withProgress(index, FoundingStatus.FAILED, now,
                        "founding site blocked by " + kind + " at " + block.pos().toShortString()));
                return true;
            }
            ItemResource material = ItemResource.of(ResourceLocation.parse(block.itemId()));
            if (store.extract(material, 1) != 1) {
                data.putFounding(founding.withProgress(index, FoundingStatus.WAITING_FOR_MATERIALS, now,
                        "waiting for real material " + material + " in source container"));
                return false;
            }
            if (!world.place(source.dimension(), block.pos(), block.state())) {
                store.insert(material, 1);
                data.putFounding(founding.withProgress(index, FoundingStatus.WAITING_FOR_MATERIALS, now,
                        "could not place founding block at " + block.pos().toShortString()));
                return false;
            }
            index++;
            placed++;
            data.putFounding(founding.withProgress(index, FoundingStatus.IN_PROGRESS, now,
                    "foundation camp constructing " + index + "/" + plan.size()));
        }
        if (index >= plan.size()) {
            for (FoundingBlock block : plan) {
                if (!world.matchesState(source.dimension(), block.pos(), block.state())) {
                    data.putFounding(founding.withProgress(index, FoundingStatus.FAILED, now,
                            "founding physical verification failed"));
                    return true;
                }
            }
            if (source.population() < 1) {
                data.putFounding(founding.withProgress(index, FoundingStatus.FAILED, now,
                        "source population insufficient at completion"));
                return true;
            }
            UUID newId = UUID.randomUUID();
            SettlementRecord founded = new SettlementRecord(newId, founding.name(), founding.cultureId(),
                    founding.blocId(), source.dimension(), founding.targetCenter(), SettlementStage.CAMP, 1, now);
            data.add(founded);
            data.ensureEconomy(newId);
            SettlementRecord updatedSource = new SettlementRecord(source.id(), source.name(), source.cultureId(),
                    source.factionId(), source.dimension(), source.center(), source.stage(),
                    Math.max(0, source.population() - 1), source.foundedTick());
            data.update(updatedSource);
            transferOrCreateFounder(source.id(), founded, founding.name(), now);
            SettlementPopulationService.syncPopulation(data, source.id(), now);
            SettlementPopulationService.syncPopulation(data, founded.id(), now);
            data.putFounding(founding.withProgress(index, FoundingStatus.COMPLETED, now,
                    "founding completed: physical camp verified; settlement " + newId + " created"));
            addEvent(newId, "SETTLEMENT_FOUNDED", "founding expedition from " + source.id(),
                    "physical camp verified and settlement record created",
                    "assign housing/workplaces and connect regional transport", now);
            return true;
        }
        return false;
    }

    /**
     * Moves one existing unlinked NPC identity to the destination settlement when possible so
     * population growth/migration/founding keeps durable identities aligned with population.
     * Never teleports a live entity: only the abstract NpcRecord changes settlement/home.
     */
    private void transferOrCreateResident(UUID originId, SettlementRecord destination, String prefix,
            int ordinal, long now) {
        NpcRecord existing = data.npcsForSettlement(originId).stream()
                .filter(record -> record.isAlive() && record.isResident() && !record.hasEntityLink())
                .sorted(Comparator.comparing(NpcRecord::name, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(record -> record.id().toString()))
                .findFirst().orElse(null);
        String name = existing != null && destinationNameFree(destination.id(), existing.name(), existing.id())
                ? existing.name()
                : uniqueResidentName(destination.id(), prefix, ordinal);
        try {
            if (existing != null) {
                NpcRecord moved = new NpcRecord(existing.id(), destination.id(), name,
                        destination.cultureId(), destination.blocId(), existing.professionId(),
                        destination.dimension(), destination.center(), null, NpcNeeds.initial(),
                        NpcLifeState.ALIVE, null, existing.createdTick());
                data.updateNpc(moved);
            } else {
                data.addNpc(new NpcRecord(UUID.randomUUID(), destination.id(), name,
                        destination.cultureId(), destination.blocId(), "", destination.dimension(),
                        destination.center(), null, NpcNeeds.initial(), NpcLifeState.ALIVE, null, now));
            }
        } catch (SettlementDataException e) {
            LOGGER.warn("Could not create resident identity for {}: {}", destination.id(), e.getMessage());
        }
    }

    private void transferOrCreateFounder(UUID sourceId, SettlementRecord founded, String settlementName, long now) {
        NpcRecord existing = data.npcsForSettlement(sourceId).stream()
                .filter(record -> record.isAlive() && record.isResident() && !record.hasEntityLink())
                .sorted(Comparator.comparing(NpcRecord::name, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(record -> record.id().toString()))
                .findFirst().orElse(null);
        String fallback = "Founder-" + settlementName;
        if (fallback.length() > NpcRecord.MAX_NAME_LENGTH) {
            fallback = fallback.substring(0, NpcRecord.MAX_NAME_LENGTH);
        }
        String name = fallback;
        try {
            if (existing != null) {
                name = destinationNameFree(founded.id(), existing.name(), existing.id())
                        ? existing.name() : fallback;
                data.updateNpc(new NpcRecord(existing.id(), founded.id(), name, founded.cultureId(),
                        founded.blocId(), existing.professionId(), founded.dimension(), founded.center(), null,
                        NpcNeeds.initial(), NpcLifeState.ALIVE, null, existing.createdTick()));
            } else {
                data.addNpc(new NpcRecord(UUID.randomUUID(), founded.id(), name, founded.cultureId(),
                        founded.blocId(), "", founded.dimension(), founded.center(), null, NpcNeeds.initial(),
                        NpcLifeState.ALIVE, null, now));
            }
        } catch (SettlementDataException e) {
            LOGGER.warn("Could not create founder identity for {}: {}", founded.id(), e.getMessage());
        }
    }

    private boolean destinationNameFree(UUID settlementId, String candidate, UUID movingId) {
        return data.npcsForSettlement(settlementId).stream()
                .filter(record -> !record.id().equals(movingId))
                .noneMatch(record -> record.name().equalsIgnoreCase(candidate));
    }

    private String uniqueResidentName(UUID settlementId, String prefix, int preferredOrdinal) {
        Set<String> names = new LinkedHashSet<>();
        for (NpcRecord record : data.npcsForSettlement(settlementId)) {
            names.add(record.name().toLowerCase(java.util.Locale.ROOT));
        }
        int ordinal = Math.max(1, preferredOrdinal);
        while (true) {
            String candidate = prefix + "-" + ordinal;
            if (!names.contains(candidate.toLowerCase(java.util.Locale.ROOT))) {
                return candidate;
            }
            ordinal++;
        }
    }

    private static List<FoundingBlock> foundingPlan(BlockPos center) {
        List<FoundingBlock> blocks = new ArrayList<>();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                blocks.add(new FoundingBlock(center.offset(dx, 0, dz), "minecraft:oak_planks"));
            }
        }
        blocks.add(new FoundingBlock(center.above(), "minecraft:campfire"));
        return blocks;
    }

    private record FoundingBlock(BlockPos pos, String state) {
        String itemId() {
            return state;
        }
    }

    private static BlockPos findContainer(ServerLevel level, BlockPos center, int radius) {
        for (BlockPos pos : BlockPos.betweenClosed(center.offset(-radius, -3, -radius),
                center.offset(radius, 3, radius))) {
            if (level.isLoaded(pos) && level.getBlockEntity(pos) instanceof Container) {
                return pos.immutable();
            }
        }
        return null;
    }

    private void maybeAutoSettle(long now) {
        // Founder auto-planning is intentionally bounded to one attempt per pass and requires
        // prepared loaded terrain; manual command uses the same recoverable planFounding pipeline.
        for (SettlementRecord settlement : data.settlements().stream()
                .sorted(Comparator.comparing(s -> s.id().toString())).toList()) {
            if (settlement.population() < 18 || settlement.stage().ordinal() < SettlementStage.TOWN.ordinal()
                    || hasActiveConflict(settlement)) {
                continue;
            }
            boolean planning = data.foundings().stream().anyMatch(f ->
                    f.sourceSettlementId().equals(settlement.id())
                            && (!f.status().isTerminal() || now - f.createdTick() < 24000L));
            if (planning) {
                continue;
            }
            boolean hasMarket = data.buildingsForSettlement(settlement.id()).stream().anyMatch(b ->
                    BuildingRegistry.current().get(b.buildingId())
                            .map(d -> d.category() == BuildingCategory.COMMERCIAL).orElse(false));
            if (!hasMarket) {
                continue;
            }
            if (server == null) {
                continue;
            }
            ServerLevel level = server.getLevel(settlement.dimension());
            if (level == null) {
                continue;
            }
            // Try only one bounded nearby candidate per pass; never force-loads.
            for (int[] dir : new int[][] {{1, 0}, {0, 1}, {-1, 0}, {0, -1}}) {
                BlockPos candidate = settlement.center().offset(dir[0] * 72, 0, dir[1] * 72);
                if (!level.isLoaded(candidate)) {
                    continue;
                }
                int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                        candidate.getX(), candidate.getZ());
                BlockPos target = new BlockPos(candidate.getX(), y, candidate.getZ());
                try {
                    planFounding(settlement.id(), settlement.name() + " Outpost", target, now);
                    return;
                } catch (SettlementDataException ignored) {
                    // candidate not suitable this pass
                }
            }
        }
    }

    private static boolean isKnownFaction(String bloc) {
        ResourceLocation id = ResourceLocation.tryParse(bloc);
        return id != null && com.newfrontiers.politics.PoliticalRegistry.current().bloc(id).isPresent();
    }

    public record PassResult(int profilesUpdated, int settlementsGrown, int migrationsCompleted,
            int foundingsCompleted, int events) {
    }

    private record GrowthOutcome(boolean changed, int events) {
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.production;

import com.newfrontiers.construction.BuildingInstance;
import com.newfrontiers.construction.BuildingRegistry;
import com.newfrontiers.construction.ConstructionProject;
import com.newfrontiers.core.config.NewFrontiersConfig;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.persistence.ProductionOwnershipTransferRecord;
import com.newfrontiers.core.persistence.ProductionSiteRecord;
import com.newfrontiers.core.persistence.ProductionSiteRecord.Status;
import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.cartography.TerritoryBoundary;
import com.newfrontiers.economy.EconomyDataException;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.economy.StockLedger;
import com.newfrontiers.economy.TreasuryOperations;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.npc.NpcService;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.common.ModConfigSpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Generic Generation 2.9 production-site framework: placement, ownership capture/reassignment,
 * bounded workforce reconciliation, deterministic daily production, storage caps and transactional
 * delivery to the owning settlement's stock ledger.
 *
 * <p>All state is persisted in {@link NewFrontiersWorldData}; no chunk is loaded or force-loaded
 * during scheduled passes. Day progress and delivery are guarded by durable operation receipts and
 * deterministic ledger transaction ids.</p>
 */
public final class ProductionSiteService {
    public static final String TASK_KEY = "production:tick";
    public static final String CATEGORY = "production";
    public static final long TICKS_PER_DAY = 24000L;
    public static final int DEFAULT_INTERVAL_TICKS = 200;
    public static final int DEFAULT_MAX_PER_PASS = 32;
    public static final int DEFAULT_MAX_DAYS_PER_PASS = 3;
    public static final int MAX_CREATIONS_PER_PASS = 2;

    private static final Logger LOGGER = LoggerFactory.getLogger(ProductionSiteService.class);
    private static final ItemResource RAW_IRON = ItemResource.parse("minecraft:raw_iron");
    private static final ItemResource COPPER_INGOT = ItemResource.parse("minecraft:copper_ingot");
    private static final ItemResource LAPIS = ItemResource.parse("minecraft:lapis_lazuli");
    private static final ItemResource GOLD_INGOT = ItemResource.parse("minecraft:gold_ingot");
    private static final ItemResource DIAMOND = ItemResource.parse("minecraft:diamond");
    private static final ItemResource LIQUID_FUEL = ItemResource.of(ProductionDefinition.LIQUID_FUEL);
    private static final Comparator<ItemResource> RESOURCE_ORDER = Comparator
            .comparing((ItemResource resource) -> resource.itemId().toString())
            .thenComparing(resource -> resource.toTag().toString());

    private static ProductionSiteService current;

    @FunctionalInterface
    public interface WorkerFactory {
        NpcRecord create(UUID ownerSettlementId, String name, ResourceKey<Level> dimension,
                BlockPos position, long createdTick) throws Exception;
    }

    private final NewFrontiersWorldData data;
    private final ProductionRegistry registry;
    private final LongSupplier gameTime;
    private final MinecraftServer server;
    private final SimulationScheduler scheduler;
    private final WorkerFactory workerFactory;
    private boolean active = true;
    private int cursor;
    private int maxPerPassOverride = -1;
    private int maxDaysOverride = -1;
    private long passes;
    private long sitesWorked;
    private int lastWork;
    private long lastPassNanos;

    public ProductionSiteService(NewFrontiersWorldData data, ProductionRegistry registry,
            LongSupplier gameTime, MinecraftServer server, SimulationScheduler scheduler) {
        this(data, registry, gameTime, server, scheduler, null);
    }

    public ProductionSiteService(NewFrontiersWorldData data, ProductionRegistry registry,
            LongSupplier gameTime, MinecraftServer server, SimulationScheduler scheduler,
            WorkerFactory workerFactory) {
        this.data = java.util.Objects.requireNonNull(data, "data");
        this.registry = registry == null ? ProductionRegistry.current() : registry;
        this.gameTime = java.util.Objects.requireNonNull(gameTime, "gameTime");
        this.server = server;
        this.scheduler = scheduler;
        this.workerFactory = workerFactory;
    }

    public static ProductionSiteService start(SettlementService settlements, SimulationScheduler scheduler,
            MinecraftServer server) {
        ProductionRegistry.loadAndInstall(server == null ? null : server.getResourceManager());
        ProductionSiteService service = new ProductionSiteService(settlements.worldData(),
                ProductionRegistry.current(),
                () -> server == null ? 0L : server.overworld().getGameTime(),
                server, scheduler);
        current = service;
        service.schedule();
        LOGGER.info("Production service ready: {} site(s), {} definition(s)",
                service.data.productionSites().size(), service.registry.definitions().size());
        return service;
    }

    public static Optional<ProductionSiteService> current() {
        return Optional.ofNullable(current);
    }

    public static void clear() {
        current = null;
    }

    public void stop() {
        active = false;
        if (current == this) {
            current = null;
        }
    }

    public NewFrontiersWorldData data() {
        return data;
    }

    public ProductionRegistry registry() {
        return registry;
    }

    public ProductionSiteService configureLimits(int maxPerPass, int maxDaysPerPass) {
        this.maxPerPassOverride = Math.max(1, maxPerPass);
        this.maxDaysOverride = Math.max(1, maxDaysPerPass);
        return this;
    }

    private static int configInt(ModConfigSpec.IntValue value, int fallback) {
        try {
            return value.get();
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private int maxPerPass() {
        return maxPerPassOverride > 0 ? maxPerPassOverride
                : configInt(NewFrontiersConfig.PRODUCTION_MAX_PER_PASS, DEFAULT_MAX_PER_PASS);
    }

    private int maxDaysPerPass() {
        return maxDaysOverride > 0 ? maxDaysOverride
                : configInt(NewFrontiersConfig.PRODUCTION_MAX_DAYS_PER_PASS, DEFAULT_MAX_DAYS_PER_PASS);
    }

    private int maxSites() {
        return configInt(NewFrontiersConfig.PRODUCTION_MAX_SITES, NewFrontiersWorldData.MAX_PRODUCTION_SITES);
    }

    private void schedule() {
        if (!active || scheduler == null) {
            return;
        }
        int interval = Math.max(20, configInt(NewFrontiersConfig.PRODUCTION_INTERVAL_TICKS,
                DEFAULT_INTERVAL_TICKS));
        scheduler.scheduleUnique(interval, 14, TASK_KEY, CATEGORY, this::tick);
    }

    private void tick() {
        if (!active) {
            return;
        }
        try {
            runPass();
        } catch (RuntimeException e) {
            LOGGER.error("Production scheduled pass failed", e);
        } finally {
            schedule();
        }
    }

    public String metricsSummary() {
        long pending = data.productionSites().stream()
                .filter(site -> site.status() == Status.PENDING_REASSIGNMENT).count();
        return String.format(Locale.ROOT, "passes=%d passMs=%.3f work=%d cursor=%d pending=%d",
                passes, lastPassNanos / 1_000_000.0D, sitesWorked, cursor, pending);
    }

    public int cursor() {
        return cursor;
    }

    public long passes() {
        return passes;
    }

    /** Runs one bounded fair round-robin pass over production sites sorted by id. */
    public void runPass() {
        long started = System.nanoTime();
        long rawNow = gameTime.getAsLong();
        long now = Math.max(0L, rawNow);
        long currentDay = Math.floorDiv(rawNow, TICKS_PER_DAY);
        List<ProductionSiteRecord> sites = new ArrayList<>(data.productionSites());
        sites.sort(Comparator.comparing(site -> site.id().toString()));
        Map<String, Map<Long, String>> ownerCache = new HashMap<>();
        int[] creationBudget = {MAX_CREATIONS_PER_PASS};
        int processed = 0;
        int limit = Math.min(maxPerPass(), sites.size());
        try {
            for (int i = 0; i < limit; i++) {
                int index = (cursor + i) % sites.size();
                ProductionSiteRecord listed = sites.get(index);
                try {
                    processSite(listed.id(), currentDay, now, ownerCache, creationBudget);
                } catch (SettlementDataException | RuntimeException e) {
                    LOGGER.error("Production pass failed for site {}", listed.id(), e);
                }
                processed++;
            }
        } finally {
            if (!sites.isEmpty()) {
                cursor = (cursor + processed) % sites.size();
            } else {
                cursor = 0;
            }
            long elapsed = Math.max(0L, System.nanoTime() - started);
            passes++;
            lastWork = processed;
            sitesWorked += processed;
            lastPassNanos = elapsed;
        }
    }

    public void pass() {
        runPass();
    }

    private Map<Long, String> ownersFor(String dimension, Map<String, Map<Long, String>> cache) {
        return cache.computeIfAbsent(dimension,
                key -> TerritoryBoundary.ownershipMap(data.factionTerritories(), key));
    }

    private void processSite(UUID siteId, long currentDay, long nowTick,
            Map<String, Map<Long, String>> ownerCache, int[] creationBudget)
            throws SettlementDataException {
        ProductionSiteRecord site = data.productionSite(siteId).orElse(null);
        if (site == null) return;
        Map<Long, String> owners = ownersFor(site.dimension(), ownerCache);
        site = captureIfNeeded(site, owners, nowTick);
        if (site == null) return;
        if (site.status() == Status.QUARANTINED || site.status() == Status.DAMAGED) return;
        if (site.status() != Status.ACTIVE) return;
        if (site.ownerSettlementId() == null) return;
        SettlementRecord owner = data.get(site.ownerSettlementId()).orElse(null);
        if (owner == null || !data.isSettlementActive(owner.id())
                || !owner.factionId().equals(site.factionId())
                || !owner.dimension().location().toString().equals(site.dimension())) {
            return;
        }
        String territory = TerritoryBoundary.ownerAt(owners, site.position().getX() >> 4,
                site.position().getZ() >> 4);
        if (territory == null || !territory.equals(site.factionId())) {
            return;
        }
        ProductionDefinition definition = registry.get(site.typeId()).orElse(null);
        if (definition == null) {
            LOGGER.warn("Production site {} references unknown type {}; retained without processing",
                    site.id(), site.typeId());
            return;
        }
        if (!physicalSiteReady(site, owner)) {
            return; // building project still under construction; production/workforce wait
        }
        site = reconcileWorkforce(site, owner, definition, nowTick, creationBudget);
        if (site == null || site.status() != Status.ACTIVE) return;
        int workers = countWorkers(site, owner.id(), definition);
        site = processDays(site, definition, workers, currentDay, nowTick);
        if (site == null) return;
        deliverIfDue(site, owners, nowTick);
    }

    /**
     * A construction-planned site must wait for its linked project/building to complete before
     * producing or recruiting workers. Sites without any linked project (legacy/synthetic tests)
     * are treated as physical-ready.
     */
    private boolean physicalSiteReady(ProductionSiteRecord site, SettlementRecord owner) {
        if (server == null) return true;
        boolean hasProject = false;
        boolean hasBuilding = false;
        for (ConstructionProject project : data.projectsForSettlement(owner.id())) {
            if (project.buildingId().equals(site.buildingId())
                    && project.origin().equals(site.position())
                    && project.dimension().equals(owner.dimension())) {
                hasProject = true;
                if (!project.status().isTerminal()) return false;
            }
        }
        for (BuildingInstance building : data.buildingsForSettlement(owner.id())) {
            if (building.buildingId().equals(site.buildingId())
                    && building.origin().equals(site.position())
                    && building.dimension().equals(owner.dimension())) {
                hasBuilding = true;
                break;
            }
        }
        if (hasProject && !hasBuilding) {
            LOGGER.warn("Production site {} construction project ended without completed building; "
                    + "site paused", site.id());
            return false;
        }
        return true;
    }

    // --- Ownership capture / reassignment -----------------------------------------------------

    private ProductionSiteRecord captureIfNeeded(ProductionSiteRecord site, Map<Long, String> owners,
            long nowTick) throws SettlementDataException {
        if (site.status() == Status.QUARANTINED) {
            return site;
        }
        String territoryFaction = TerritoryBoundary.ownerAt(owners, site.position().getX() >> 4,
                site.position().getZ() >> 4);
        if (territoryFaction == null || territoryFaction.isBlank()) {
            // Territory removed: no faction controls the site; pause without churning ownership.
            if (site.status() != Status.PENDING_REASSIGNMENT || site.ownerSettlementId() != null) {
                int newRevision = site.ownershipRevision() + 1;
                ProductionSiteRecord pending = site.withOwnership(site.factionId(), null,
                        Status.PENDING_REASSIGNMENT, newRevision, nowTick,
                        "pending reassignment: territory no longer claimed by any faction");
                data.updateProductionSite(pending);
                recordCaptureReceipt(pending.id(), newRevision, nowTick);
                return pending;
            }
            return site;
        }
        boolean territoryMatches = !territoryFaction.isBlank()
                && territoryFaction.equals(site.factionId());
        SettlementRecord owner = site.ownerSettlementId() == null ? null
                : data.get(site.ownerSettlementId()).orElse(null);
        boolean ownerValid = owner != null && data.isSettlementActive(owner.id())
                && owner.factionId().equals(site.factionId())
                && owner.dimension().location().toString().equals(site.dimension());
        if (territoryMatches && ownerValid) {
            return site;
        }
        String newFaction = territoryFaction != null && !territoryFaction.isBlank()
                ? normalizeFaction(territoryFaction) : site.factionId();
        SettlementRecord found = findEligibleOwner(newFaction, site.dimension(), site.position());
        if (found == null) {
            boolean factionChanged = !newFaction.equals(site.factionId());
            int newRevision = site.ownershipRevision() + (factionChanged ? 1 : 0);
            if (site.status() == Status.PENDING_REASSIGNMENT && site.ownerSettlementId() == null
                    && site.factionId().equals(newFaction)
                    && site.ownershipRevision() == newRevision) {
                return site;
            }
            ProductionSiteRecord pending = site.withOwnership(newFaction, null,
                    Status.PENDING_REASSIGNMENT, newRevision, nowTick,
                    "pending reassignment: no eligible settlement in faction " + newFaction);
            data.updateProductionSite(pending);
            recordCaptureReceipt(pending.id(), newRevision, nowTick);
            LOGGER.info("Production site {} pending reassignment (faction {}, no eligible city)",
                    site.id(), newFaction);
            return pending;
        }
        if (found.id().equals(site.ownerSettlementId()) && found.factionId().equals(site.factionId())
                && site.status() == Status.ACTIVE) {
            return site;
        }
        int fromRevision = site.ownershipRevision();
        int newRevision = fromRevision + 1;
        UUID fromSettlement = site.ownerSettlementId();
        String fromFaction = site.factionId();
        if (fromSettlement == null && found.factionId().equals(fromFaction)) {
            // Discover the previous owner from worker residency when reassigning from pending.
            for (UUID workerId : site.workerNpcIds()) {
                NpcRecord previous = data.npc(workerId).orElse(null);
                if (previous != null && !previous.settlementId().equals(found.id())) {
                    fromSettlement = previous.settlementId();
                    break;
                }
            }
        }
        Map<UUID, NpcRecord> originals = new LinkedHashMap<>();
        List<NpcRecord> moved = new ArrayList<>();
        Set<UUID> oldSettlements = new LinkedHashSet<>();
        if (fromSettlement != null) oldSettlements.add(fromSettlement);
        for (UUID workerId : site.workerNpcIds()) {
            NpcRecord npc = data.npc(workerId).orElse(null);
            if (npc == null) continue;
            oldSettlements.add(npc.settlementId());
            if (npc.settlementId().equals(found.id()) && npc.cultureId().equals(found.cultureId())
                    && npc.factionId().equals(found.factionId())) {
                continue;
            }
            originals.put(npc.id(), npc);
            moved.add(new NpcRecord(npc.id(), found.id(), npc.name(), found.cultureId(),
                    found.factionId(), npc.professionId(), npc.dimension(), npc.homePosition(),
                    npc.workplacePosition(), npc.needs(), npc.lifeState(), npc.entityUuid(),
                    npc.createdTick()));
        }
        ProductionSiteRecord updatedSite = site.withOwnership(newFaction, found.id(), Status.ACTIVE,
                newRevision, nowTick, "ownership captured to " + found.name());
        try {
            for (NpcRecord npc : moved) {
                data.updateNpc(npc);
            }
            data.updateProductionSite(updatedSite);
            transferPhysicalAsset(fromSettlement, found, site);
            for (UUID oldId : oldSettlements) {
                if (!oldId.equals(found.id())) syncPopulation(oldId);
            }
            syncPopulation(found.id());
            UUID transferId = ProductionOwnershipTransferRecord.deterministicId(site.id(), newRevision);
            if (data.productionOwnershipTransfer(transferId).isEmpty()) {
                String message = "captured to " + found.name();
                if (message.length() > ProductionOwnershipTransferRecord.MAX_TEXT_LENGTH) {
                    message = message.substring(0, ProductionOwnershipTransferRecord.MAX_TEXT_LENGTH);
                }
                data.addProductionOwnershipTransfer(new ProductionOwnershipTransferRecord(
                        transferId, site.id(), fromFaction, newFaction, fromSettlement, found.id(),
                        fromRevision, newRevision, Math.max(0L, nowTick), "territory-capture",
                        site.inventoryTotal(), message));
            }
            recordCaptureReceipt(site.id(), newRevision, nowTick);
        } catch (SettlementDataException | RuntimeException e) {
            for (Map.Entry<UUID, NpcRecord> entry : originals.entrySet()) {
                try {
                    data.updateNpc(entry.getValue());
                } catch (SettlementDataException | RuntimeException rollback) {
                    e.addSuppressed(rollback);
                }
            }
            throw e;
        }
        LOGGER.info("Production site {} reassigned from {} to {} (ownership revision {})",
                site.id(), fromSettlement, found.id(), newRevision);
        return updatedSite;
    }

    private static String normalizeFaction(String faction) {
        try {
            return com.newfrontiers.settlement.ContentIds.normalize(faction);
        } catch (RuntimeException e) {
            return faction;
        }
    }

    private SettlementRecord findEligibleOwner(String faction, String dimension, BlockPos position) {
        List<SettlementRecord> candidates = new ArrayList<>();
        for (SettlementRecord settlement : data.settlements()) {
            if (!data.isSettlementActive(settlement.id())) continue;
            if (!settlement.dimension().location().toString().equals(dimension)) continue;
            if (!settlement.factionId().equals(faction)) continue;
            candidates.add(settlement);
        }
        candidates.sort(Comparator.comparingLong((SettlementRecord settlement) ->
                        distanceSquared(settlement.center(), position))
                .thenComparing(settlement -> settlement.id().toString()));
        return candidates.isEmpty() ? null : candidates.getFirst();
    }

    private static long distanceSquared(BlockPos a, BlockPos b) {
        long dx = (long) a.getX() - b.getX();
        long dz = (long) a.getZ() - b.getZ();
        return dx * dx + dz * dz;
    }

    /** Transfers linked construction project/completed building records to the captured owner. */
    private void transferPhysicalAsset(UUID fromSettlement, SettlementRecord toOwner, ProductionSiteRecord site)
            throws SettlementDataException {
        if (fromSettlement == null || fromSettlement.equals(toOwner.id())) return;
        for (ConstructionProject project : List.copyOf(data.projectsForSettlement(fromSettlement))) {
            if (!project.buildingId().equals(site.buildingId())
                    || !project.origin().equals(site.position())) continue;
            data.updateProject(new ConstructionProject(project.id(), toOwner.id(), project.buildingId(),
                    project.dimension(), project.origin(), project.storagePos(), project.status(),
                    project.blockIndex(), project.requiredMaterials(), project.consumedMaterials(),
                    project.createdTick(), project.updatedTick(), project.message(), project.priority(),
                    project.multiSourceSupply(), project.reservations(), project.rotation(),
                    project.adaptationOperations()));
        }
        for (BuildingInstance building : List.copyOf(data.buildingsForSettlement(fromSettlement))) {
            if (!building.buildingId().equals(site.buildingId())
                    || !building.origin().equals(site.position())) continue;
            data.removeBuilding(building.id());
            data.addBuilding(new BuildingInstance(building.id(), toOwner.id(), building.buildingId(),
                    building.dimension(), building.origin(), building.completedTick(), building.rotation()));
        }
    }

    private void syncPopulation(UUID settlementId) throws SettlementDataException {
        SettlementRecord settlement = data.get(settlementId).orElse(null);
        if (settlement == null) return;
        int alive = 0;
        for (NpcRecord npc : data.npcsForSettlement(settlementId)) {
            if (npc.isAlive() && npc.isResident()) alive++;
        }
        if (settlement.population() != alive) {
            data.update(new SettlementRecord(settlement.id(), settlement.name(), settlement.cultureId(),
                    settlement.factionId(), settlement.dimension(), settlement.center(),
                    settlement.stage(), alive, settlement.foundedTick()));
        }
    }

    private void recordCaptureReceipt(UUID siteId, int ownershipRevision, long tick)
            throws SettlementDataException {
        String key = TreasuryOperations.boundedKey(
                "production:" + siteId + ":capture:" + ownershipRevision);
        data.recordOperationApplied(key, "production-capture", Math.max(0L, tick));
    }

    // --- Workforce reconciliation -------------------------------------------------------------

    private ProductionSiteRecord reconcileWorkforce(ProductionSiteRecord site, SettlementRecord owner,
            ProductionDefinition definition, long nowTick, int[] creationBudget)
            throws SettlementDataException {
        int desired = Math.min(Math.min(site.workplaceJobs(), site.dormitoryCapacity()),
                Math.min(definition.workplaceJobs(), definition.dormitoryCapacity()));
        desired = Math.max(0, desired);
        Map<UUID, UUID> claimedBy = new HashMap<>();
        List<ProductionSiteRecord> allSites = new ArrayList<>(data.productionSites());
        allSites.sort(Comparator.comparing(record -> record.id().toString()));
        for (ProductionSiteRecord record : allSites) {
            for (UUID worker : record.workerNpcIds()) {
                claimedBy.putIfAbsent(worker, record.id());
            }
        }
        String profession = definition.professionId().toString();
        boolean changed = false;
        List<UUID> kept = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        for (UUID workerId : site.workerNpcIds()) {
            UUID claimant = claimedBy.get(workerId);
            if ((claimant != null && !claimant.equals(site.id())) || !seen.add(workerId)) {
                changed = true;
                continue;
            }
            NpcRecord npc = data.npc(workerId).orElse(null);
            if (npc == null || !npc.isAlive() || !npc.isResident()
                    || !npc.settlementId().equals(owner.id())
                    || !npc.dimension().location().toString().equals(site.dimension())) {
                changed = true;
                continue;
            }
            kept.add(workerId);
            boolean needsAssignment = !npc.professionId().equals(profession)
                    || !npc.homePosition().equals(site.position())
                    || npc.workplacePosition() == null
                    || !npc.workplacePosition().equals(site.position());
            if (needsAssignment) {
                data.updateNpc(new NpcRecord(npc.id(), owner.id(), npc.name(), owner.cultureId(),
                        owner.factionId(), profession, npc.dimension(), site.position(), site.position(),
                        npc.needs(), npc.lifeState(), npc.entityUuid(), npc.createdTick()));
            }
        }
        if (kept.size() != site.workerNpcIds().size()) {
            changed = true;
        }
        if (kept.size() > desired) {
            kept = new ArrayList<>(kept.subList(0, desired));
            changed = true;
        }
        Set<UUID> assigned = new HashSet<>();
        for (ProductionSiteRecord record : data.productionSites()) {
            assigned.addAll(record.workerNpcIds());
        }
        assigned.addAll(kept);
        int vacancies = desired - kept.size();
        if (vacancies > 0 && data.isSettlementActive(owner.id())) {
            Set<UUID> constructionWorkers = new HashSet<>();
            for (var assignment : data.workers()) {
                constructionWorkers.add(assignment.npcId());
            }
            List<NpcRecord> candidates = new ArrayList<>();
            for (NpcRecord npc : data.npcsForSettlement(owner.id())) {
                if (!npc.isAlive() || !npc.isResident()) continue;
                if (!npc.dimension().location().toString().equals(site.dimension())) continue;
                if (assigned.contains(npc.id()) || constructionWorkers.contains(npc.id())) continue;
                candidates.add(npc);
            }
            candidates.sort(Comparator
                    .comparing((NpcRecord npc) -> npc.professionId().isEmpty() ? 0 : 1)
                    .thenComparing(npc -> npc.id().toString()));
            for (NpcRecord npc : candidates) {
                if (vacancies <= 0) break;
                data.updateNpc(new NpcRecord(npc.id(), owner.id(), npc.name(), owner.cultureId(),
                        owner.factionId(), profession, npc.dimension(), site.position(), site.position(),
                        npc.needs(), npc.lifeState(), npc.entityUuid(), npc.createdTick()));
                kept.add(npc.id());
                assigned.add(npc.id());
                vacancies--;
                changed = true;
            }
        }
        while (vacancies > 0 && creationBudget[0] > 0 && data.isSettlementActive(owner.id())) {
            String name = definition.displayName() + " Worker";
            if (name.length() > NpcRecord.MAX_NAME_LENGTH) {
                name = name.substring(0, NpcRecord.MAX_NAME_LENGTH);
            }
            NpcRecord created;
            try {
                created = createWorker(owner.id(), name, owner.dimension(), site.position(),
                        Math.max(0L, nowTick));
            } catch (Exception e) {
                LOGGER.warn("Production site {} could not create worker: {}", site.id(), e.getMessage());
                break;
            }
            if (created == null) {
                break;
            }
            try {
                data.updateNpc(new NpcRecord(created.id(), owner.id(), created.name(), owner.cultureId(),
                        owner.factionId(), profession, created.dimension(), site.position(),
                        site.position(), created.needs(), created.lifeState(), created.entityUuid(),
                        created.createdTick()));
            } catch (SettlementDataException | RuntimeException e) {
                LOGGER.warn("Production site {} created worker {} but could not assign it: {}",
                        site.id(), created.id(), e.getMessage());
                try {
                    data.removeNpc(created.id());
                } catch (SettlementDataException | RuntimeException cleanup) {
                    e.addSuppressed(cleanup);
                }
                break;
            }
            kept.add(created.id());
            assigned.add(created.id());
            vacancies--;
            changed = true;
            creationBudget[0]--;
        }
        kept.sort(Comparator.comparing(UUID::toString));
        if (!changed && kept.equals(site.workerNpcIds())) {
            return site;
        }
        ProductionSiteRecord updated = site.withWorkerNpcIds(kept);
        data.updateProductionSite(updated);
        return updated;
    }

    private NpcRecord createWorker(UUID ownerSettlementId, String name, ResourceKey<Level> dimension,
            BlockPos position, long createdTick) throws Exception {
        if (workerFactory != null) {
            return workerFactory.create(ownerSettlementId, name, dimension, position, createdTick);
        }
        NpcService service = NpcService.current().orElse(null);
        if (service == null) {
            LOGGER.warn("Production worker creation skipped for settlement {}: NpcService is not loaded",
                    ownerSettlementId);
            return null;
        }
        ServerLevel level = server == null ? null : server.getLevel(dimension);
        if (level == null) {
            LOGGER.warn("Production worker creation skipped for settlement {}: dimension {} is not loaded",
                    ownerSettlementId, dimension.location());
            return null;
        }
        return service.create(ownerSettlementId, name, level, position, createdTick);
    }

    private int countWorkers(ProductionSiteRecord site, UUID ownerId, ProductionDefinition definition) {
        String profession = definition.professionId().toString();
        int count = 0;
        for (UUID workerId : site.workerNpcIds()) {
            NpcRecord npc = data.npc(workerId).orElse(null);
            if (npc == null || !npc.isAlive() || !npc.isResident()) continue;
            if (!npc.settlementId().equals(ownerId)) continue;
            if (!npc.professionId().equals(profession)) continue;
            count++;
        }
        return Math.min(count, Math.min(definition.workplaceJobs(), definition.dormitoryCapacity()));
    }

    // --- Daily production and delivery --------------------------------------------------------

    private ProductionSiteRecord processDays(ProductionSiteRecord site, ProductionDefinition definition,
            int workers, long currentDay, long nowTick) throws SettlementDataException {
        long last = site.lastProcessedDay();
        if (last >= currentDay) {
            return site;
        }
        long maxDays = maxDaysPerPass();
        long end;
        try {
            end = Math.min(currentDay, Math.addExact(last, maxDays));
        } catch (ArithmeticException e) {
            end = currentDay;
        }
        ProductionSiteRecord current = site;
        for (long day = last + 1L; day <= end; day++) {
            String processKey = TreasuryOperations.boundedKey(
                    "production:" + site.id() + ":day:" + day + ":process");
            if (data.isOperationApplied(processKey)) {
                if (current.lastProcessedDay() < day) {
                    ProductionSiteRecord advanced = current.withProductionDay(day, current.inventory(),
                            current.copperRemainder(), current.depositRemaining(), Math.max(0L, nowTick),
                            current.message());
                    data.updateProductionSite(advanced);
                    current = advanced;
                }
                continue;
            }
            Map<ItemResource, Long> produced = new LinkedHashMap<>();
            for (ProductionDefinition.Output output : definition.outputs()) {
                long amount = safeMultiply(output.perWorkerPerDay(), workers);
                if (amount > 0L) {
                    produced.merge(output.item(), amount, ProductionSiteService::safeAdd);
                }
            }
            long copperRemainder = current.copperRemainder();
            if (definition.specialRule() == SpecialRule.COPPER_BYPRODUCT) {
                long ironProduced = produced.getOrDefault(RAW_IRON, 0L);
                long total = safeAdd(copperRemainder, ironProduced);
                long copper = total / 5L;
                copperRemainder = total % 5L;
                if (copper > 0L) {
                    produced.merge(COPPER_INGOT, copper, ProductionSiteService::safeAdd);
                }
            }
            if (workers > 0 && definition.hasGemRolls()) {
                if (rollGem(site.id(), day, "lapis", definition.gemLapisBasisPoints())) {
                    produced.merge(LAPIS, 1L, ProductionSiteService::safeAdd);
                }
                if (rollGem(site.id(), day, "gold", definition.gemGoldBasisPoints())) {
                    produced.merge(GOLD_INGOT, 1L, ProductionSiteService::safeAdd);
                }
                if (rollGem(site.id(), day, "diamond", definition.gemDiamondBasisPoints())) {
                    produced.merge(DIAMOND, 1L, ProductionSiteService::safeAdd);
                }
            }
            long depositRemaining = current.depositRemaining();
            if (definition.specialRule() == SpecialRule.FUEL_DEPOSIT) {
                long capacity = current.depositCapacity() > 0L ? current.depositCapacity()
                        : definition.fuelDepositCapacity();
                long regen = definition.fuelDepositRegenPerDay();
                if (regen > 0L) {
                    depositRemaining = Math.min(capacity, safeAdd(depositRemaining, regen));
                }
                long fuelProduced = produced.getOrDefault(LIQUID_FUEL, 0L);
                long actual = Math.min(fuelProduced, depositRemaining);
                if (actual > 0L) {
                    produced.put(LIQUID_FUEL, actual);
                } else {
                    produced.remove(LIQUID_FUEL);
                }
                depositRemaining -= actual;
            }
            long producedTotal = totalUnits(produced);
            Map<ItemResource, Long> newInventory = applyStorageCap(current.inventory(),
                    current.storageCapacity(), produced);
            long accepted = totalUnits(newInventory) - current.inventoryTotal();
            String message = "day " + day + " processed with " + workers + " worker(s)";
            if (producedTotal > accepted) {
                message = "day " + day + " processed; storage cap discarded " + (producedTotal - accepted);
            }
            ProductionSiteRecord processed = current.withProductionDay(day, newInventory,
                    copperRemainder, depositRemaining, Math.max(0L, nowTick), message);
            data.updateProductionSite(processed);
            data.recordOperationApplied(processKey, "production-process", Math.max(0L, nowTick));
            current = processed;
        }
        return current;
    }

    private static long safeMultiply(long left, long right) {
        if (left <= 0L || right <= 0L) return 0L;
        try {
            return Math.multiplyExact(left, right);
        } catch (ArithmeticException e) {
            return Long.MAX_VALUE / 4L;
        }
    }

    private static long safeAdd(long left, long right) {
        if (right <= 0L) return left;
        if (left > Long.MAX_VALUE / 4L - right) return Long.MAX_VALUE / 4L;
        return left + right;
    }

    private static long totalUnits(Map<ItemResource, Long> inventory) {
        long total = 0L;
        for (long amount : inventory.values()) {
            total = safeAdd(total, amount);
        }
        return total;
    }

    private static Map<ItemResource, Long> applyStorageCap(Map<ItemResource, Long> existing,
            long storageCapacity, Map<ItemResource, Long> produced) {
        Map<ItemResource, Long> result = new LinkedHashMap<>(existing);
        long used = totalUnits(existing);
        long remaining = Math.max(0L, storageCapacity - used);
        List<Map.Entry<ItemResource, Long>> entries = new ArrayList<>(produced.entrySet());
        entries.sort(Map.Entry.comparingByKey(RESOURCE_ORDER));
        for (Map.Entry<ItemResource, Long> entry : entries) {
            if (entry.getValue() == null || entry.getValue() <= 0L) continue;
            if (remaining <= 0L) break;
            long accepted = Math.min(entry.getValue(), remaining);
            if (accepted <= 0L) break;
            result.merge(entry.getKey(), accepted, ProductionSiteService::safeAdd);
            remaining -= accepted;
        }
        return result;
    }

    private static boolean rollGem(UUID siteId, long day, String gemKey, int basisPoints) {
        if (basisPoints <= 0) return false;
        long seed = siteId.getMostSignificantBits() * 31L + siteId.getLeastSignificantBits();
        seed = seed * 31L + day;
        seed = seed * 31L + gemKey.hashCode();
        return new java.util.Random(seed).nextInt(ProductionDefinition.BASIS_POINTS) < basisPoints;
    }

    private void deliverIfDue(ProductionSiteRecord site, Map<Long, String> owners, long nowTick)
            throws SettlementDataException {
        if (site.inventory().isEmpty()) return;
        // Daily transfer happens at most once per processed game day; captured/pending inventory
        // stays preserved until the next production day.
        if (site.lastProcessedDay() <= site.lastTransferDay()) return;
        long day = Math.max(site.lastProcessedDay(), 0L);
        UUID ownerId = site.ownerSettlementId();
        SettlementRecord owner = ownerId == null ? null : data.get(ownerId).orElse(null);
        String territory = TerritoryBoundary.ownerAt(owners, site.position().getX() >> 4,
                site.position().getZ() >> 4);
        boolean eligible = owner != null && data.isSettlementActive(ownerId)
                && owner.factionId().equals(site.factionId())
                && owner.dimension().location().toString().equals(site.dimension())
                && territory != null && territory.equals(site.factionId())
                && !data.isEconomyQuarantined(ownerId);
        SettlementEconomy economy = eligible ? data.economy(ownerId).orElse(null) : null;
        if (economy == null) {
            String reason = !eligible ? "owner unavailable or territory mismatch"
                    : "owner economy unavailable";
            String message = "pending transfer day=" + day + ": " + reason;
            if (site.pendingTransferDay() != day || !site.message().equals(message)) {
                data.updateProductionSite(site.withPendingTransfer(day, message, Math.max(0L, nowTick)));
            }
            return;
        }
        String transferKey = TreasuryOperations.boundedKey(
                "production:" + site.id() + ":day:" + day + ":transfer:" + site.ownershipRevision());
        long units = site.inventoryTotal();
        String summary = "day=" + day + " owner=" + ownerId + " units=" + units
                + " entries=" + site.inventory().size();
        if (summary.length() > ProductionSiteRecord.MAX_TEXT_LENGTH) {
            summary = summary.substring(0, ProductionSiteRecord.MAX_TEXT_LENGTH);
        }
        if (data.isOperationApplied(transferKey)) {
            data.updateProductionSite(site.withDelivered(Map.of(), day, summary,
                    Math.max(0L, nowTick), "reconciled already-applied transfer"));
            return;
        }
        StockLedger cloned;
        try {
            cloned = StockLedger.fromTag(economy.ledger().toTag());
        } catch (EconomyDataException | RuntimeException e) {
            LOGGER.warn("Production site {} could not clone settlement ledger: {}", site.id(), e.getMessage());
            markPendingTransfer(site, day, "ledger clone failed", nowTick);
            return;
        }
        Map<ItemResource, Long> outputs = new LinkedHashMap<>(site.inventory());
        UUID transactionId = UUID.nameUUIDFromBytes(
                ("newfrontiers:production-transfer:" + site.id() + ":" + day + ":"
                        + site.ownershipRevision()).getBytes(StandardCharsets.UTF_8));
        StockLedger.TransactionResult result;
        try {
            result = cloned.applyTransaction(transactionId, Map.of(), outputs);
        } catch (EconomyDataException | RuntimeException e) {
            LOGGER.warn("Production site {} ledger transaction failed: {}", site.id(), e.getMessage());
            markPendingTransfer(site, day, "ledger transaction failed", nowTick);
            return;
        }
        if (result == StockLedger.TransactionResult.DUPLICATE) {
            data.updateProductionSite(site.withDelivered(Map.of(), day, summary,
                    Math.max(0L, nowTick), "reconciled duplicate ledger credit"));
            data.recordOperationApplied(transferKey, "production-transfer", Math.max(0L, nowTick));
            return;
        }
        if (result != StockLedger.TransactionResult.APPLIED) {
            markPendingTransfer(site, day, "ledger rejected delivery", nowTick);
            return;
        }
        SettlementEconomy updatedEconomy;
        try {
            updatedEconomy = new SettlementEconomy(ownerId, cloned, economy.rules(),
                    economy.currencyBalance(), economy.currencyTransactions());
        } catch (RuntimeException e) {
            LOGGER.warn("Production site {} could not build updated economy: {}", site.id(), e.getMessage());
            markPendingTransfer(site, day, "economy build failed", nowTick);
            return;
        }
        boolean economyUpdated = false;
        boolean siteUpdated = false;
        try {
            data.updateEconomy(updatedEconomy);
            economyUpdated = true;
            data.updateProductionSite(site.withDelivered(Map.of(), day, summary,
                    Math.max(0L, nowTick), "delivered to " + owner.name()));
            siteUpdated = true;
            data.recordOperationApplied(transferKey, "production-transfer", Math.max(0L, nowTick));
        } catch (SettlementDataException | RuntimeException e) {
            try {
                if (siteUpdated) {
                    data.updateProductionSite(site);
                }
                if (economyUpdated) {
                    data.updateEconomy(economy);
                }
            } catch (SettlementDataException | RuntimeException rollback) {
                e.addSuppressed(rollback);
            }
            LOGGER.warn("Production delivery failed for site {}: {}", site.id(), e.getMessage());
        }
    }

    private void markPendingTransfer(ProductionSiteRecord site, long day, String reason, long nowTick)
            throws SettlementDataException {
        String message = "pending transfer day=" + day + ": " + reason;
        if (site.pendingTransferDay() == day && site.message().equals(message)) {
            return;
        }
        data.updateProductionSite(site.withPendingTransfer(day, message, Math.max(0L, nowTick)));
    }

    // --- Placement / creation -----------------------------------------------------------------

    public ProductionSiteRecord createSite(UUID ownerSettlementId, ResourceLocation typeId,
            BlockPos position) throws SettlementDataException {
        if (ownerSettlementId == null) {
            throw new SettlementDataException("owner settlement id is required");
        }
        SettlementRecord owner = data.get(ownerSettlementId).orElse(null);
        if (owner == null || !data.isSettlementActive(ownerSettlementId)) {
            throw new SettlementDataException("owner settlement is missing or inactive: " + ownerSettlementId);
        }
        ProductionDefinition definition = typeId == null ? null : registry.get(typeId).orElse(null);
        if (definition == null) {
            throw new SettlementDataException("unknown production type: " + typeId);
        }
        if (position == null) {
            throw new SettlementDataException("site position is required");
        }
        if (data.productionSites().size() >= maxSites()) {
            throw new SettlementDataException("production site cap reached (" + maxSites() + ")");
        }
        String dimension = owner.dimension().location().toString();
        Map<Long, String> owners = TerritoryBoundary.ownershipMap(data.factionTerritories(), dimension);
        String territoryOwner = TerritoryBoundary.ownerAt(owners, position.getX() >> 4,
                position.getZ() >> 4);
        PlacementValidator.Result territory = PlacementValidator.validateTerritory(territoryOwner,
                owner.factionId());
        if (!territory.valid()) {
            throw new SettlementDataException(territory.reason());
        }
        ResourceLocation cultureId = ResourceLocation.tryParse(owner.cultureId());
        ResourceLocation buildingId = chooseBuilding(definition, cultureId);
        BuildingRegistry buildingRegistry = BuildingRegistry.current();
        PlacementValidator.Box candidate = PlacementValidator.footprint(definition, buildingId,
                position, 0, buildingRegistry);
        List<PlacementValidator.Box> blocked = new ArrayList<>();
        for (ProductionSiteRecord existing : data.productionSites()) {
            if (!existing.dimension().equals(dimension)) continue;
            ProductionDefinition existingDefinition = registry.get(existing.typeId()).orElse(null);
            blocked.add(PlacementValidator.footprint(existingDefinition, existing.buildingId(),
                    existing.position(), existing.rotation(), buildingRegistry));
        }
        for (BuildingInstance building : data.buildings()) {
            if (!building.dimension().location().toString().equals(dimension)) continue;
            blocked.add(PlacementValidator.footprintForBuilding(building.buildingId(),
                    building.origin(), building.rotation(), buildingRegistry));
        }
        for (ConstructionProject project : data.projects()) {
            if (!project.dimension().location().toString().equals(dimension)) continue;
            blocked.add(PlacementValidator.footprintForBuilding(project.buildingId(),
                    project.origin(), project.rotation(), buildingRegistry));
        }
        for (SettlementRecord settlement : data.settlements()) {
            if (!settlement.dimension().location().toString().equals(dimension)) continue;
            blocked.add(PlacementValidator.settlementFootprint(settlement.center(),
                    PlacementValidator.SETTLEMENT_CENTER_RADIUS));
        }
        PlacementValidator.Result overlap = PlacementValidator.validateOverlap(candidate, blocked);
        if (!overlap.valid()) {
            throw new SettlementDataException(overlap.reason());
        }
        if (server == null) {
            throw new SettlementDataException("server is unavailable for terrain validation");
        }
        ServerLevel level = server.getLevel(owner.dimension());
        if (level == null) {
            throw new SettlementDataException("dimension is not loaded: " + dimension);
        }
        PlacementValidator.Result geography = PlacementValidator.validateGeography(definition, position,
                new ServerTerrainProbe(level));
        if (!geography.valid()) {
            throw new SettlementDataException(geography.reason());
        }
        long rawNow = gameTime.getAsLong();
        long now = Math.max(0L, rawNow);
        long day = Math.floorDiv(Math.max(0L, rawNow), TICKS_PER_DAY);
        long depositCapacity = definition.specialRule() == SpecialRule.FUEL_DEPOSIT
                ? definition.fuelDepositCapacity() : 0L;
        ProductionSiteRecord site = new ProductionSiteRecord(UUID.randomUUID(), definition.id(),
                dimension, position, buildingId, 0, owner.factionId(), owner.id(), owner.cultureId(),
                Status.ACTIVE, 1, 1, "", List.of(), definition.dormitoryCapacity(),
                definition.workplaceJobs(), definition.storageCapacity(), Map.of(), 0L,
                depositCapacity, depositCapacity, day, day, -1L, now, now, "created");
        // Physical external facility: plan the real building project through the existing
        // construction pipeline before persisting an active site. Live runtime requires the
        // construction service and an owner warehouse to supply the structure.
        if (server != null) {
            com.newfrontiers.construction.ConstructionService construction =
                    com.newfrontiers.construction.ConstructionService.current().orElse(null);
            if (construction == null) {
                throw new SettlementDataException("construction service is unavailable for external site planning");
            }
            var warehouse = data.centralWarehouse(owner.id()).orElse(null);
            if (warehouse == null || warehouse.containers().isEmpty()) {
                throw new SettlementDataException("owner settlement has no central warehouse to supply "
                        + "external production structure construction");
            }
            ConstructionProject planned;
            try {
                planned = construction.planAtRotated(owner.id(), buildingId, position,
                        warehouse.containers().getFirst(), 0);
            } catch (SettlementDataException | RuntimeException e) {
                throw new SettlementDataException("external production site structure could not be planned: "
                        + e.getMessage(), e);
            }
            if (!planned.origin().equals(position)) {
                throw new SettlementDataException("external site structure origin shifted to "
                        + planned.origin().toShortString() + "; choose a level valid site origin");
            }
        }
        data.addProductionSite(site);
        return site;
    }

    /** True when the NPC is currently assigned to any production site workforce. */
    public static boolean isProductionWorker(NewFrontiersWorldData data, UUID npcId) {
        if (data == null || npcId == null) return false;
        for (ProductionSiteRecord site : data.productionSites()) {
            if (site.workerNpcIds().contains(npcId)) return true;
        }
        return false;
    }

    public boolean isWorker(UUID npcId) {
        return isProductionWorker(data, npcId);
    }

    private ResourceLocation chooseBuilding(ProductionDefinition definition, ResourceLocation cultureId) {
        BuildingRegistry buildings = BuildingRegistry.current();
        for (ResourceLocation buildingId : definition.allowedBuildingIds()) {
            var building = buildings.get(buildingId).orElse(null);
            if (building != null && (cultureId == null || building.compatibleCultures().isEmpty()
                    || building.compatibleCultures().contains(cultureId))) {
                return buildingId;
            }
        }
        return definition.allowedBuildingIds().getFirst();
    }
}

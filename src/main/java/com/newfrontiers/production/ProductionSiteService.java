// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.production;

import com.newfrontiers.construction.AdaptationOperation;
import com.newfrontiers.construction.BlueprintRotation;
import com.newfrontiers.construction.BuildingDefinition;
import com.newfrontiers.construction.BuildingInstance;
import com.newfrontiers.construction.BuildingRegistry;
import com.newfrontiers.construction.ConstructionProject;
import com.newfrontiers.construction.MaterialSupply;
import com.newfrontiers.construction.ProjectExecutor;
import com.newfrontiers.construction.ServerConstructionWorld;
import com.newfrontiers.construction.StructureBlueprint;
import com.newfrontiers.core.config.NewFrontiersConfig;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.persistence.ProductionOwnershipTransferRecord;
import com.newfrontiers.core.persistence.ProductionSiteRecord;
import com.newfrontiers.core.persistence.ProductionSiteRecord.Status;
import com.newfrontiers.dailylife.BedReservationRecord;
import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.cartography.TerritoryBoundary;
import com.newfrontiers.economy.EconomyDataException;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.economy.StockLedger;
import com.newfrontiers.economy.TreasuryOperations;
import com.newfrontiers.armory.NpcRole;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.railway.RailwaySecurityService;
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
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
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
    public static final String REPAIR_MESSAGE_PREFIX = "production-repair:";
    public static final long REPAIR_BLOCKS_PER_PASS = 64L;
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
    private int lastPassSites;
    private int organicCursor;
    private final Map<UUID, Long> organicCooldownUntil = new HashMap<>();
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
        this.cursor = Math.max(0, data.productionSchedulerCursor());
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
        return String.format(Locale.ROOT, "passes=%d passMs=%.3f work=%d cursor=%d sites=%d pending=%d",
                passes, lastPassNanos / 1_000_000.0D, sitesWorked, cursor, lastPassSites, pending);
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
        int startCursor = sites.isEmpty() ? 0 : Math.floorMod(cursor, sites.size());
        try {
            for (int i = 0; i < limit; i++) {
                int index = (startCursor + i) % sites.size();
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
                int start = Math.floorMod(cursor, sites.size());
                cursor = (start + processed) % sites.size();
            } else {
                cursor = 0;
            }
            lastPassSites = sites.size();
            try {
                data.setProductionSchedulerCursor(cursor);
            } catch (RuntimeException ignored) {
                // Read-only/corrupt stores keep their persisted cursor; scheduling remains bounded.
            }
            try {
                organicExpansionStep(now);
            } catch (SettlementDataException | RuntimeException e) {
                LOGGER.warn("Organic production proposal pass failed: {}", e.getMessage());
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
        site = captureIfNeeded(site, owners, currentDay, nowTick);
        if (site == null) return;
        if (site.status() == Status.QUARANTINED || site.status() == Status.LEGACY_DISABLED) return;
        if (site.status() == Status.DAMAGED) {
            tryResumeRepairedSite(site, nowTick);
            return;
        }
        if (site.ownerSettlementId() == null) return;
        SettlementRecord owner = data.get(site.ownerSettlementId()).orElse(null);
        if (owner == null || !data.isSettlementActive(owner.id())
                || !owner.factionId().equals(site.factionId())
                || !owner.dimension().location().toString().equals(site.dimension())) {
            return;
        }
        if (site.status() == Status.INACTIVE) {
            if (!physicalSiteReady(site, owner)) return;
            ProductionSiteRecord activated = resumeWithoutCatchUp(site.withStatus(Status.ACTIVE,
                    "construction complete; production active", nowTick), currentDay, nowTick,
                    "construction complete; production active");
            data.updateProductionSite(activated);
            site = activated;
        }
        if (site.status() != Status.ACTIVE) return;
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
        if (server != null && ProductionStructureValidator.completedBuilding(data, site).isPresent()) {
            ServerLevel validationLevel = server.getLevel(ProductionStructureValidator.dimensionKey(site.dimension()));
            ProductionStructureValidator.Inspection inspection = ProductionStructureValidator.inspect(
                    data, validationLevel, site);
            if (inspection.state() == ProductionStructureValidator.InspectionState.UNLOADED) {
                return; // never treat unloaded structure chunks as damaged
            }
            if (inspection.state() == ProductionStructureValidator.InspectionState.DAMAGED) {
                markDamaged(site, inspection, currentDay, nowTick);
                return;
            }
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
        compactReceiptsForSite(site.id());
    }

    private void markDamaged(ProductionSiteRecord site, ProductionStructureValidator.Inspection inspection,
            long currentDay, long nowTick) throws SettlementDataException {
        if (site.status() == Status.DAMAGED) return;
        String message = "structure damaged: " + inspection.mismatches().size()
                + " block(s) missing or changed at "
                + (inspection.mismatches().isEmpty() ? site.position().toShortString()
                : site.position().offset(inspection.mismatches().getFirst().x(),
                        inspection.mismatches().getFirst().y(),
                        inspection.mismatches().getFirst().z()).toShortString());
        if (message.length() > ProductionSiteRecord.MAX_TEXT_LENGTH) {
            message = message.substring(0, ProductionSiteRecord.MAX_TEXT_LENGTH);
        }
        ProductionSiteRecord damaged = resumeWithoutCatchUp(site.withStatus(Status.DAMAGED, message,
                Math.max(0L, nowTick)), currentDay, nowTick, message);
        data.updateProductionSite(damaged);
        LOGGER.warn("Production site {} marked DAMAGED: {}", site.id(), message);
    }

    /** Advances the production day watermark to the resume day so paused downtime never mints output. */
    private ProductionSiteRecord resumeWithoutCatchUp(ProductionSiteRecord site, long currentDay,
            long nowTick, String message) {
        long day = Math.max(site.lastProcessedDay(), currentDay);
        long transferDay = Math.min(site.lastTransferDay(), day);
        return new ProductionSiteRecord(site.id(), site.typeId(), site.dimension(), site.position(),
                site.buildingId(), site.rotation(), site.factionId(), site.ownerSettlementId(),
                site.cultureId(), site.status(), site.siteRevision(), site.ownershipRevision(),
                site.lastTransferRecord(), site.workerNpcIds(), site.dormitoryCapacity(),
                site.workplaceJobs(), site.storageCapacity(), site.inventory(), site.copperRemainder(),
                site.depositRemaining(), site.depositCapacity(), day, transferDay,
                site.pendingTransferDay(), site.productionRemainder(), site.receiptsCompactedThroughDay(),
                site.createdTick(), Math.max(0L, nowTick), message);
    }

    /** Resumes a repaired site only after the completed repair project passes full validation. */
    private void tryResumeRepairedSite(ProductionSiteRecord site, long nowTick)
            throws SettlementDataException {
        if (server == null) return;
        SettlementRecord owner = site.ownerSettlementId() == null ? null
                : data.get(site.ownerSettlementId()).orElse(null);
        if (owner == null || !data.isSettlementActive(owner.id())) return;
        ServerLevel level = server.getLevel(ProductionStructureValidator.dimensionKey(site.dimension()));
        ProductionStructureValidator.Inspection inspection = ProductionStructureValidator.inspect(data, level, site);
        if (inspection.state() == ProductionStructureValidator.InspectionState.UNLOADED) return;
        if (inspection.ready()) {
            long currentDay = Math.floorDiv(Math.max(0L, gameTime.getAsLong()), TICKS_PER_DAY);
            ProductionSiteRecord active = resumeWithoutCatchUp(site.withStatus(Status.ACTIVE,
                    "structure validated; production resumed", Math.max(0L, nowTick)),
                    currentDay, nowTick, "structure validated; production resumed");
            data.updateProductionSite(active);
            LOGGER.info("Production site {} structure validated; resumed", site.id());
        }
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
            long currentDay, long nowTick) throws SettlementDataException {
        if (site.status() == Status.QUARANTINED || site.status() == Status.LEGACY_DISABLED) {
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
        if (fromSettlement == null) {
            fromSettlement = physicalAssetOwner(site, found.id());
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
        Status capturedStatus = site.status() == Status.DAMAGED ? Status.DAMAGED
                : site.status() == Status.INACTIVE ? Status.INACTIVE : Status.ACTIVE;
        ProductionSiteRecord updatedSite = site.withOwnership(newFaction, found.id(), capturedStatus,
                newRevision, nowTick, "ownership captured to " + found.name());
        if (site.status() == Status.PENDING_REASSIGNMENT && capturedStatus == Status.ACTIVE) {
            updatedSite = resumeWithoutCatchUp(updatedSite, currentDay, nowTick,
                    "ownership captured to " + found.name());
        }
        try {
            for (NpcRecord npc : moved) {
                data.updateNpc(npc);
            }
            data.updateProductionSite(updatedSite);
            transferPhysicalAsset(fromSettlement, found, site);
            transferWorkerBeds(site, found, nowTick);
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

    private UUID physicalAssetOwner(ProductionSiteRecord site, UUID exclude) {
        for (ConstructionProject project : data.projects()) {
            if (project.buildingId().equals(site.buildingId())
                    && project.origin().equals(site.position())
                    && project.dimension().location().toString().equals(site.dimension())
                    && !project.settlementId().equals(exclude)) {
                return project.settlementId();
            }
        }
        for (BuildingInstance building : data.buildings()) {
            if (building.buildingId().equals(site.buildingId())
                    && building.origin().equals(site.position())
                    && building.dimension().location().toString().equals(site.dimension())
                    && !building.settlementId().equals(exclude)) {
                return building.settlementId();
            }
        }
        return null;
    }

    /** Transfers linked construction project/completed building records to the captured owner. */
    private void transferPhysicalAsset(UUID fromSettlement, SettlementRecord toOwner, ProductionSiteRecord site)
            throws SettlementDataException {
        if (fromSettlement == null || fromSettlement.equals(toOwner.id())) return;
        for (ConstructionProject project : List.copyOf(data.projectsForSettlement(fromSettlement))) {
            if (!project.buildingId().equals(site.buildingId())
                    || !project.origin().equals(site.position())
                    || !project.dimension().location().toString().equals(site.dimension())) continue;
            data.updateProject(new ConstructionProject(project.id(), toOwner.id(), project.buildingId(),
                    project.dimension(), project.origin(), project.storagePos(), project.status(),
                    project.blockIndex(), project.requiredMaterials(), project.consumedMaterials(),
                    project.createdTick(), project.updatedTick(), project.message(), project.priority(),
                    project.multiSourceSupply(), project.reservations(), project.rotation(),
                    project.adaptationOperations()));
        }
        for (BuildingInstance building : List.copyOf(data.buildingsForSettlement(fromSettlement))) {
            if (!building.buildingId().equals(site.buildingId())
                    || !building.origin().equals(site.position())
                    || !building.dimension().location().toString().equals(site.dimension())) continue;
            data.removeBuilding(building.id());
            data.addBuilding(new BuildingInstance(building.id(), toOwner.id(), building.buildingId(),
                    building.dimension(), building.origin(), building.completedTick(), building.rotation()));
        }
    }

    /** Keeps canonical production-worker bed reservations with same dimension/bed on capture. */
    private void transferWorkerBeds(ProductionSiteRecord site, SettlementRecord newOwner, long nowTick)
            throws SettlementDataException {
        Set<UUID> workers = new HashSet<>(site.workerNpcIds());
        for (BedReservationRecord reservation : new ArrayList<>(data.bedReservations())) {
            if (!reservation.active() || !workers.contains(reservation.npcId())) continue;
            if (!reservation.dimensionId().equals(site.dimension())) continue;
            if (reservation.settlementId().equals(newOwner.id())) continue;
            if (!data.isSettlementActive(newOwner.id())) continue;
            data.putBedReservation(new BedReservationRecord(reservation.id(), reservation.npcId(),
                    newOwner.id(), reservation.dimensionId(), reservation.bedPos(),
                    reservation.revision() + 1, true, Math.max(0L, nowTick)));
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
            if (record.status() == Status.LEGACY_DISABLED || record.status() == Status.QUARANTINED) continue;
            for (UUID worker : record.workerNpcIds()) {
                claimedBy.putIfAbsent(worker, record.id());
            }
        }
        String profession = definition.professionId().toString();
        boolean changed = false;
        List<UUID> kept = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        Set<BlockPos> usedBeds = new HashSet<>();
        List<UUID> removedWorkers = new ArrayList<>();
        for (UUID workerId : site.workerNpcIds()) {
            UUID claimant = claimedBy.get(workerId);
            if ((claimant != null && !claimant.equals(site.id())) || !seen.add(workerId)) {
                changed = true;
                removedWorkers.add(workerId);
                continue;
            }
            NpcRecord npc = data.npc(workerId).orElse(null);
            if (npc == null || !npc.isAlive() || !npc.isResident()
                    || !npc.settlementId().equals(owner.id())
                    || !npc.dimension().location().toString().equals(site.dimension())) {
                changed = true;
                removedWorkers.add(workerId);
                continue;
            }
            if (RailwaySecurityService.hasActiveDuty(data, workerId)) {
                changed = true;
                removedWorkers.add(workerId);
                continue;
            }
            if (!ensureWorkerBed(site, owner, workerId, usedBeds, nowTick)) {
                changed = true;
                removedWorkers.add(workerId);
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
                changed = true;
            }
        }
        if (kept.size() != site.workerNpcIds().size()) {
            changed = true;
        }
        if (kept.size() > desired) {
            for (UUID removed : kept.subList(desired, kept.size())) removedWorkers.add(removed);
            kept = new ArrayList<>(kept.subList(0, desired));
            changed = true;
        }
        Set<UUID> assignedElsewhere = new HashSet<>();
        for (ProductionSiteRecord record : data.productionSites()) {
            if (record.id().equals(site.id())) continue;
            if (record.status() == Status.LEGACY_DISABLED || record.status() == Status.QUARANTINED) continue;
            assignedElsewhere.addAll(record.workerNpcIds());
        }
        Set<UUID> assigned = new HashSet<>(assignedElsewhere);
        assigned.addAll(kept);
        int vacancies = desired - kept.size();
        if (vacancies > 0 && data.isSettlementActive(owner.id())) {
            Set<UUID> constructionWorkers = new HashSet<>();
            for (var assignment : data.workers()) {
                if (assignment.status() == com.newfrontiers.construction.WorkerAssignment.Status.RELEASED) {
                    continue;
                }
                constructionWorkers.add(assignment.npcId());
            }
            List<NpcRecord> candidates = new ArrayList<>();
            for (NpcRecord npc : data.npcsForSettlement(owner.id())) {
                if (!npc.isAlive() || !npc.isResident()) continue;
                if (!npc.dimension().location().toString().equals(site.dimension())) continue;
                if (assigned.contains(npc.id()) || constructionWorkers.contains(npc.id())) continue;
                if (RailwaySecurityService.hasActiveDuty(data, npc.id())) continue;
                if (protectedDutyProfession(npc.professionId())) continue;
                candidates.add(npc);
            }
            candidates.sort(Comparator
                    .comparing((NpcRecord npc) -> npc.professionId().isEmpty() ? 0 : 1)
                    .thenComparing(npc -> npc.id().toString()));
            for (NpcRecord npc : candidates) {
                if (vacancies <= 0) break;
                if (!ensureWorkerBed(site, owner, npc.id(), usedBeds, nowTick)) continue;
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
            SettlementRecord latestOwner = data.get(owner.id()).orElse(owner);
            if (latestOwner.population() >= settlementHousingCapacity(latestOwner)) {
                break;
            }
            if (!hasFreeBedCandidate(site, usedBeds)) {
                break;
            }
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
            if (!ensureWorkerBed(site, owner, created.id(), usedBeds, nowTick)) {
                try {
                    data.removeNpc(created.id());
                } catch (SettlementDataException | RuntimeException ignored) {
                }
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
        ProductionSiteRecord updated = site;
        if (!changed && kept.equals(site.workerNpcIds())) {
            return site;
        }
        updated = site.withWorkerNpcIds(kept);
        data.updateProductionSite(updated);
        releaseBedsForRemovedWorkers(removedWorkers, assigned, site);
        syncPopulation(owner.id());
        return updated;
    }

    // --- Canonical production-worker bed reservations ----------------------------------------

    private List<BlockPos> siteBedHeads(ProductionSiteRecord site) {
        BuildingDefinition definition = BuildingRegistry.current().get(site.buildingId()).orElse(null);
        if (definition == null) {
            if (server == null) {
                List<BlockPos> synthetic = new ArrayList<>();
                for (int i = 0; i < Math.min(site.dormitoryCapacity(), ProductionSiteRecord.MAX_CAPACITY); i++) {
                    synthetic.add(site.position().offset(i, 0, 0));
                }
                return synthetic;
            }
            return List.of();
        }
        int rotation = site.rotation();
        BuildingInstance building = ProductionStructureValidator.completedBuilding(data, site).orElse(null);
        if (building != null) rotation = building.rotation();
        int width = definition.structure().size().getX();
        int depth = definition.structure().size().getZ();
        List<BlockPos> heads = new ArrayList<>();
        for (BlockPos local : ProductionStructureValidator.bedHeadOffsets(definition, rotation)) {
            heads.add(site.position().offset(local.getX(), local.getY(), local.getZ()));
        }
        return List.copyOf(heads);
    }

    private boolean hasFreeBedCandidate(ProductionSiteRecord site, Set<BlockPos> usedBeds) {
        List<BlockPos> heads = siteBedHeads(site);
        if (heads.isEmpty()) return server == null && !usedBeds.contains(site.position());
        if (server != null) {
            ServerLevel level = server.getLevel(ProductionStructureValidator.dimensionKey(site.dimension()));
            if (level == null) return false;
            for (BlockPos head : heads) {
                if (usedBeds.contains(head)) continue;
                if (!level.isLoaded(head)) continue;
                if (!validBedBlock(level, head, null)) continue;
                String key = BedReservationRecord.key(site.dimension(), head);
                BedReservationRecord existing = data.bedReservation(key).orElse(null);
                if (existing != null && existing.active()) {
                    NpcRecord ownerNpc = data.npc(existing.npcId()).orElse(null);
                    if (ownerNpc != null && ownerNpc.isAlive()) continue;
                }
                return true;
            }
            return false;
        }
        for (BlockPos head : heads) {
            if (usedBeds.contains(head)) continue;
            String key = BedReservationRecord.key(site.dimension(), head);
            BedReservationRecord existing = data.bedReservation(key).orElse(null);
            if (existing != null && existing.active()) {
                NpcRecord ownerNpc = data.npc(existing.npcId()).orElse(null);
                if (ownerNpc != null && ownerNpc.isAlive()) continue;
            }
            return true;
        }
        return false;
    }

    private boolean ensureWorkerBed(ProductionSiteRecord site, SettlementRecord owner, UUID workerId,
            Set<BlockPos> usedBeds, long nowTick) throws SettlementDataException {
        List<BlockPos> heads = siteBedHeads(site);
        if (heads.isEmpty() && server == null) {
            // Headless unit-test fallback: one deterministic virtual bed per dormitory slot.
            int slot = Math.max(0, site.workerNpcIds().indexOf(workerId));
            heads = List.of(site.position().offset(slot, 0, 0));
        }
        if (heads.isEmpty()) return false;
        ServerLevel level = server == null ? null
                : server.getLevel(ProductionStructureValidator.dimensionKey(site.dimension()));
        if (server != null && level == null) return false;
        BedReservationRecord existingForWorker = null;
        for (BedReservationRecord reservation : data.bedReservations()) {
            if (!reservation.active() || !reservation.npcId().equals(workerId)) continue;
            if (!reservation.dimensionId().equals(site.dimension())) continue;
            if (heads.contains(reservation.bedPos())) {
                existingForWorker = reservation;
                break;
            }
        }
        if (existingForWorker != null) {
            BlockPos head = existingForWorker.bedPos();
            boolean loaded = level == null || level.isLoaded(head);
            boolean valid = !loaded || validBedBlock(level, head, workerId);
            if (loaded && !valid) {
                data.removeBedReservation(existingForWorker.key());
                existingForWorker = null;
            } else if (usedBeds.add(head)) {
                if (!existingForWorker.settlementId().equals(owner.id()) && data.isSettlementActive(owner.id())) {
                    data.putBedReservation(new BedReservationRecord(existingForWorker.id(), workerId,
                            owner.id(), existingForWorker.dimensionId(), head,
                            existingForWorker.revision() + 1, true, Math.max(0L, nowTick)));
                }
                return true;
            } else {
                data.removeBedReservation(existingForWorker.key());
            }
        }
        for (BlockPos head : heads) {
            if (usedBeds.contains(head)) continue;
            boolean loaded = level == null || level.isLoaded(head);
            if (server != null && !loaded) continue; // unloaded chunk: never force-load or release valid beds
            if (level != null && !validBedBlock(level, head, workerId)) continue;
            String key = BedReservationRecord.key(site.dimension(), head);
            BedReservationRecord existing = data.bedReservation(key).orElse(null);
            if (existing != null && existing.active() && !existing.npcId().equals(workerId)) {
                NpcRecord ownerNpc = data.npc(existing.npcId()).orElse(null);
                if (ownerNpc != null && ownerNpc.isAlive()) continue;
                data.removeBedReservation(key);
                existing = null;
            }
            UUID reservationId = existing != null && existing.npcId().equals(workerId)
                    ? existing.id() : UUID.nameUUIDFromBytes(("newfrontiers:production-bed:" + site.id()
                    + ":" + workerId).getBytes(StandardCharsets.UTF_8));
            int revision = existing == null ? 1 : existing.revision() + 1;
            data.putBedReservation(new BedReservationRecord(reservationId, workerId, owner.id(),
                    site.dimension(), head, revision, true, Math.max(0L, nowTick)));
            usedBeds.add(head);
            return true;
        }
        return false;
    }

    private boolean validBedBlock(ServerLevel level, BlockPos head, UUID selfNpcId) {
        if (level == null || head == null || !level.isLoaded(head)) return false;
        BlockState headState = level.getBlockState(head);
        if (!(headState.getBlock() instanceof BedBlock) || headState.getValue(BedBlock.PART) != BedPart.HEAD) {
            return false;
        }
        BlockPos foot = head.relative(headState.getValue(BedBlock.FACING).getOpposite());
        if (!level.isLoaded(foot)) return false;
        BlockState footState = level.getBlockState(foot);
        if (!(footState.getBlock() instanceof BedBlock) || footState.getValue(BedBlock.PART) != BedPart.FOOT
                || footState.getValue(BedBlock.FACING) != headState.getValue(BedBlock.FACING)) {
            return false;
        }
        if (headState.getValue(BedBlock.OCCUPIED) || footState.getValue(BedBlock.OCCUPIED)) {
            return false;
        }
        for (var player : level.players()) {
            if (player.getSleepingPos().map(pos -> pos.equals(head)).orElse(false)) return false;
        }
        for (var sleeper : level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class,
                new net.minecraft.world.phys.AABB(head).inflate(0.6D),
                entity -> entity.isSleeping() && entity.getSleepingPos().map(pos -> pos.equals(head)).orElse(false))) {
            if (!(sleeper instanceof com.newfrontiers.npc.NpcEntity npc)
                    || selfNpcId == null || !selfNpcId.equals(npc.getNpcId())) {
                return false;
            }
        }
        return true;
    }

    private void releaseBedsForRemovedWorkers(List<UUID> removedWorkers, Set<UUID> stillAssigned,
            ProductionSiteRecord site) {
        Set<BlockPos> siteHeads = new HashSet<>(siteBedHeads(site));
        for (UUID npcId : removedWorkers) {
            if (npcId == null || stillAssigned.contains(npcId)) continue;
            for (BedReservationRecord reservation : new ArrayList<>(data.bedReservations())) {
                if (!reservation.npcId().equals(npcId)) continue;
                if (!reservation.dimensionId().equals(site.dimension())) continue;
                if (siteHeads.isEmpty() || siteHeads.contains(reservation.bedPos())) {
                    data.removeBedReservation(reservation.key());
                }
            }
        }
    }

    private int settlementHousingCapacity(SettlementRecord owner) {
        int capacity = 0;
        BuildingRegistry registry = BuildingRegistry.current();
        for (BuildingInstance building : data.buildingsForSettlement(owner.id())) {
            BuildingDefinition definition = registry.get(building.buildingId()).orElse(null);
            if (definition != null && definition.category() == com.newfrontiers.construction.BuildingCategory.HOUSING) {
                capacity = (int) Math.min(Integer.MAX_VALUE, (long) capacity + definition.residentialCapacity());
            }
        }
        for (ProductionSiteRecord site : data.productionSites()) {
            if (site.ownerSettlementId() != null && site.ownerSettlementId().equals(owner.id())
                    && site.status() == Status.ACTIVE) {
                capacity = (int) Math.min(Integer.MAX_VALUE, (long) capacity + site.dormitoryCapacity());
            }
        }
        return capacity;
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
        if (site.ownerSettlementId() != null && data.isSettlementLiquidating(site.ownerSettlementId())) {
            return site;
        }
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
                            current.copperRemainder(), current.depositRemaining(),
                            current.productionRemainder(), Math.max(0L, nowTick), current.message());
                    data.updateProductionSite(advanced);
                    current = advanced;
                }
                continue;
            }
            Map<ItemResource, Long> produced = new LinkedHashMap<>();
            long productionRemainder = current.productionRemainder();
            if (definition.hasProductionMultiplier()) {
                // Exact rational accumulator; fractional remainder persists across days/replays.
                ProductionDefinition.Output output = definition.outputs().getFirst();
                long base = safeMultiply(output.perWorkerPerDay(), workers);
                long scaled = safeAdd(safeMultiply(base, definition.multiplierNumerator()),
                        productionRemainder);
                long amount = scaled / definition.multiplierDenominator();
                productionRemainder = scaled % definition.multiplierDenominator();
                if (amount > 0L) produced.merge(output.item(), amount, ProductionSiteService::safeAdd);
            } else {
                for (ProductionDefinition.Output output : definition.outputs()) {
                    long amount = safeMultiply(output.perWorkerPerDay(), workers);
                    if (amount > 0L) {
                        produced.merge(output.item(), amount, ProductionSiteService::safeAdd);
                    }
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
            long producedTotal = totalUnits(produced);
            Map<ItemResource, Long> newInventory = applyStorageCap(current.inventory(),
                    current.storageCapacity(), produced);
            long accepted = totalUnits(newInventory) - current.inventoryTotal();
            String message = "day " + day + " processed with " + workers + " worker(s)";
            if (producedTotal > accepted) {
                message = "day " + day + " processed; storage cap discarded " + (producedTotal - accepted);
            }
            ProductionSiteRecord processed = current.withProductionDay(day, newInventory,
                    copperRemainder, depositRemaining, productionRemainder, Math.max(0L, nowTick), message);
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

    private void compactReceiptsForSite(UUID siteId) throws SettlementDataException {
        ProductionSiteRecord latest = data.productionSite(siteId).orElse(null);
        if (latest == null || latest.lastProcessedDay() < 0L) return;
        int removed = data.compactProductionReceipts(siteId);
        long target = latest.lastProcessedDay();
        if (latest.receiptsCompactedThroughDay() < target) {
            data.updateProductionSite(latest.withCompactedThrough(target));
        }
        if (removed > 0) {
            LOGGER.debug("Compacted {} historical production receipt(s) for site {}", removed, siteId);
        }
    }

    private void deliverIfDue(ProductionSiteRecord site, Map<Long, String> owners, long nowTick)
            throws SettlementDataException {
        if (site.inventory().isEmpty()) return;
        // Daily transfer happens at most once per processed game day; captured/pending inventory
        // stays preserved until the next production day.
        if (site.lastProcessedDay() <= site.lastTransferDay()) return;
        long day = Math.max(site.lastProcessedDay(), 0L);
        UUID ownerId = site.ownerSettlementId();
        if (ownerId != null && data.isSettlementLiquidating(ownerId)) return;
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
        ProductionSiteRecord site = new ProductionSiteRecord(UUID.randomUUID(), definition.id(),
                dimension, position, buildingId, 0, owner.factionId(), owner.id(), owner.cultureId(),
                Status.INACTIVE, 1, 1, "", List.of(), definition.dormitoryCapacity(),
                definition.workplaceJobs(), definition.storageCapacity(), Map.of(), 0L,
                0L, 0L, day, day, -1L, now, now, "planned; awaiting construction completion");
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
                try {
                    construction.cancel(planned.id());
                } catch (SettlementDataException | RuntimeException cancelError) {
                    LOGGER.warn("Could not cancel snapped production site project {}: {}",
                            planned.id(), cancelError.getMessage());
                }
                throw new SettlementDataException("external site structure origin shifted to "
                        + planned.origin().toShortString() + "; choose a level valid site origin");
            }
        }
        data.addProductionSite(site);
        return site;
    }

    // --- Structure diagnostics and material-backed repair ------------------------------------

    public ProductionStructureValidator.Inspection diagnoseSite(UUID siteId) throws SettlementDataException {
        if (server == null) throw new SettlementDataException("server is unavailable for structure diagnostics");
        ProductionSiteRecord site = siteId == null ? null : data.productionSite(siteId).orElse(null);
        if (site == null) throw new SettlementDataException("unknown production site: " + siteId);
        ServerLevel level = server.getLevel(ProductionStructureValidator.dimensionKey(site.dimension()));
        return ProductionStructureValidator.inspect(data, level, site);
    }

    /**
     * Plans a material-backed repair project for only the missing/invalid blueprint blocks. Uses the
     * existing ConstructionProject reservation and ProjectExecutor path and respects warehouse
     * ownership/reservations. Returns an existing active repair project on duplicate requests.
     */
    public ConstructionProject planRepair(UUID siteId) throws SettlementDataException {
        if (server == null) throw new SettlementDataException("server is unavailable for production repair");
        ProductionSiteRecord site = siteId == null ? null : data.productionSite(siteId).orElse(null);
        if (site == null) throw new SettlementDataException("unknown production site: " + siteId);
        if (site.status() == Status.QUARANTINED || site.status() == Status.LEGACY_DISABLED) {
            throw new SettlementDataException("cannot repair " + site.status() + " production site");
        }
        String prefix = REPAIR_MESSAGE_PREFIX + site.id() + ":";
        for (ConstructionProject existing : data.projects()) {
            if (existing.status().isTerminal()) continue;
            if (existing.buildingId().equals(site.buildingId())
                    && existing.origin().equals(site.position())
                    && existing.dimension().location().toString().equals(site.dimension())
                    && ProductionStructureValidator.completedBuilding(data, site).isPresent()) {
                return existing;
            }
        }
        ServerLevel level = server.getLevel(ProductionStructureValidator.dimensionKey(site.dimension()));
        ProductionStructureValidator.Inspection inspection = ProductionStructureValidator.inspect(data, level, site);
        if (inspection.state() == ProductionStructureValidator.InspectionState.UNLOADED) {
            throw new SettlementDataException("structure chunks are not loaded; repair deferred without force-loading");
        }
        if (inspection.ready()) {
            if (site.status() == Status.DAMAGED) {
                long now = Math.max(0L, gameTime.getAsLong());
                long currentDay = Math.floorDiv(now, TICKS_PER_DAY);
                data.updateProductionSite(resumeWithoutCatchUp(site.withStatus(Status.ACTIVE,
                        "structure validated; production resumed", now), currentDay, now,
                        "structure validated; production resumed"));
            }
            return null;
        }
        SettlementRecord owner = site.ownerSettlementId() == null ? null
                : data.get(site.ownerSettlementId()).orElse(null);
        if (owner == null || !data.isSettlementActive(owner.id())) {
            throw new SettlementDataException("owner settlement is unavailable; repair refused");
        }
        BuildingDefinition definition = BuildingRegistry.current().get(site.buildingId()).orElse(null);
        if (definition == null) throw new SettlementDataException("building definition missing: " + site.buildingId());
        BuildingInstance building = ProductionStructureValidator.completedBuilding(data, site)
                .orElseThrow(() -> new SettlementDataException(
                        "completed building instance is not recorded; repair requires completed facility"));
        var warehouse = data.centralWarehouse(owner.id()).orElse(null);
        if (warehouse == null || warehouse.containers().isEmpty()) {
            throw new SettlementDataException("owner settlement has no central warehouse for repair materials");
        }
        List<AdaptationOperation> repairs = new ArrayList<>();
        List<StructureBlueprint.BlockPlacement> mismatches = new ArrayList<>(inspection.mismatches());
        mismatches.sort(Comparator.comparingInt(StructureBlueprint.BlockPlacement::y)
                .thenComparingInt(StructureBlueprint.BlockPlacement::x)
                .thenComparingInt(StructureBlueprint.BlockPlacement::z));
        for (StructureBlueprint.BlockPlacement mismatch : mismatches) {
            repairs.add(new AdaptationOperation(mismatch.x(), mismatch.y(), mismatch.z(), mismatch.blockState()));
        }
        Map<ItemResource, Integer> required = ProductionStructureValidator.materialRequirements(mismatches);
        long tick = Math.max(0L, gameTime.getAsLong());
        int attempt = (int) data.projects().stream().filter(project -> project.message().startsWith(prefix)).count();
        UUID projectId = UUID.nameUUIDFromBytes(("newfrontiers:production-repair:" + site.id() + ":"
                + site.siteRevision() + ":" + attempt + ":" + mismatches.size())
                .getBytes(StandardCharsets.UTF_8));
        while (data.project(projectId).isPresent()) {
            attempt++;
            projectId = UUID.nameUUIDFromBytes(("newfrontiers:production-repair:" + site.id() + ":"
                    + site.siteRevision() + ":" + attempt + ":" + mismatches.size())
                    .getBytes(StandardCharsets.UTF_8));
        }
        ConstructionProject project = new ConstructionProject(projectId, owner.id(), site.buildingId(),
                ProductionStructureValidator.dimensionKey(site.dimension()), site.position(),
                warehouse.containers().getFirst(), com.newfrontiers.construction.ProjectStatus.PLANNED,
                0, required, Map.of(), tick, tick,
                REPAIR_MESSAGE_PREFIX + site.id() + ":" + mismatches.size() + " block(s)",
                0, true, List.of(), building.rotation(), repairs);
        ServerConstructionWorld world = new ServerConstructionWorld(server);
        project = MaterialSupply.initialReservation(data, world, BuildingRegistry.current(), project, tick);
        data.addProject(project);
        LOGGER.info("Planned production repair project {} for site {} ({} missing block(s), {} material type(s), status {})",
                project.id(), site.id(), mismatches.size(), required.size(), project.status());
        return project;
    }

    /** Advances a planned repair immediately with bounded executor batches and validates recovery. */
    public ConstructionProject repairSite(UUID siteId, int maxBlocks) throws SettlementDataException {
        ConstructionProject project = planRepair(siteId);
        if (project == null) return null;
        ServerConstructionWorld world = new ServerConstructionWorld(server);
        ProjectExecutor executor = new ProjectExecutor();
        int budget = Math.max(1, Math.min(maxBlocks, 4096));
        long tick = Math.max(Math.max(0L, gameTime.getAsLong()),
                project.updatedTick() + com.newfrontiers.construction.MaterialSupply.RETRY_INTERVAL_TICKS);
        for (int batch = 0; batch < 64 && !project.status().isTerminal(); batch++) {
            ProjectExecutor.StepResult result = executor.step(data, world, BuildingRegistry.current(),
                    project, tick + batch, budget);
            project = result.project();
            if (result.completed() || result.blocked()) break;
        }
        if (project.status() == com.newfrontiers.construction.ProjectStatus.FAILED
                || project.status() == com.newfrontiers.construction.ProjectStatus.CANCELLED) {
            throw new SettlementDataException("production repair project ended " + project.status());
        }
        ProductionSiteRecord latest = data.productionSite(siteId).orElse(null);
        if (latest != null && latest.status() == Status.DAMAGED) {
            tryResumeRepairedSite(latest, tick);
        }
        return data.project(project.id()).orElse(project);
    }

    // --- Player-directed construction and organic expansion -----------------------------------

    public Optional<ResourceLocation> organicProductionNeed(SettlementRecord owner) {
        if (owner == null || !data.isSettlementActive(owner.id())) return Optional.empty();
        if (data.centralWarehouse(owner.id()).isEmpty()) return Optional.empty();
        int pop = Math.max(1, owner.population());
        Map<String, Long> balances = new HashMap<>();
        data.economy(owner.id()).ifPresent(economy -> economy.ledger().balances()
                .forEach((resource, amount) -> balances.put(resource.itemId().toString(), amount)));
        Set<String> presentTypes = new HashSet<>();
        for (ProductionSiteRecord site : data.productionSites()) {
            if (owner.id().equals(site.ownerSettlementId())
                    && site.status() != Status.QUARANTINED && site.status() != Status.LEGACY_DISABLED) {
                presentTypes.add(site.typeId().toString());
            }
        }
        long coal = balances.getOrDefault("minecraft:coal", 0L);
        if (coal < Math.max(4L, pop / 2L) && !presentTypes.contains("newfrontiers:coal_mine")) {
            return Optional.of(ResourceLocation.parse("newfrontiers:coal_mine"));
        }
        if (coal < Math.max(4L, pop / 2L) && pop >= 8
                && presentTypes.contains("newfrontiers:coal_mine")
                && !presentTypes.contains("newfrontiers:lava_lake")) {
            return Optional.of(ResourceLocation.parse("newfrontiers:lava_lake"));
        }
        long wheat = balances.getOrDefault("minecraft:wheat", 0L);
        if (wheat < Math.max(6L, pop * 2L) && !presentTypes.contains("newfrontiers:wheat_farm")) {
            return Optional.of(ResourceLocation.parse("newfrontiers:wheat_farm"));
        }
        long milk = balances.getOrDefault("minecraft:milk_bucket", 0L);
        if (milk < Math.max(3L, pop) && !presentTypes.contains("newfrontiers:dairy_farm")) {
            return Optional.of(ResourceLocation.parse("newfrontiers:dairy_farm"));
        }
        long meat = balances.getOrDefault("minecraft:beef", 0L)
                + balances.getOrDefault("minecraft:porkchop", 0L)
                + balances.getOrDefault("minecraft:chicken", 0L);
        if (meat < Math.max(4L, pop) && !presentTypes.contains("newfrontiers:meat_ranch")) {
            return Optional.of(ResourceLocation.parse("newfrontiers:meat_ranch"));
        }
        long logs = balances.getOrDefault("minecraft:oak_log", 0L)
                + balances.getOrDefault("minecraft:oak_planks", 0L);
        if (logs < Math.max(8L, pop * 2L) && !presentTypes.contains("newfrontiers:sawmill")) {
            return Optional.of(ResourceLocation.parse("newfrontiers:sawmill"));
        }
        long iron = balances.getOrDefault("minecraft:raw_iron", 0L);
        if (iron < Math.max(4L, pop / 2L) && !presentTypes.contains("newfrontiers:iron_mine")) {
            return Optional.of(ResourceLocation.parse("newfrontiers:iron_mine"));
        }
        return Optional.empty();
    }

    private void organicExpansionStep(long nowTick) throws SettlementDataException {
        if (server == null) return;
        List<SettlementRecord> settlements = new ArrayList<>(data.settlements());
        settlements.sort(Comparator.comparing(settlement -> settlement.id().toString()));
        if (settlements.isEmpty()) return;
        int index = Math.floorMod(organicCursor, settlements.size());
        organicCursor = (index + 1) % settlements.size();
        SettlementRecord owner = settlements.get(index);
        Long cooldown = organicCooldownUntil.get(owner.id());
        if (cooldown != null && nowTick < cooldown) return;
        Optional<ResourceLocation> need = organicProductionNeed(owner);
        if (need.isEmpty()) {
            organicCooldownUntil.put(owner.id(), nowTick + 6000L);
            return;
        }
        ProductionDefinition definition = registry.get(need.get()).orElse(null);
        if (definition == null) return;
        BuildingDefinition chosenBuilding = BuildingRegistry.current().get(chooseBuilding(definition,
                ResourceLocation.tryParse(owner.cultureId()))).orElse(null);
        if (chosenBuilding == null || !chosenBuilding.isAvailableAt(owner.stage())) {
            organicCooldownUntil.put(owner.id(), nowTick + 6000L);
            return;
        }
        int availableWorkers = 0;
        Set<UUID> construction = new HashSet<>();
        for (var assignment : data.workers()) {
            if (assignment.status() == com.newfrontiers.construction.WorkerAssignment.Status.RELEASED) {
                continue;
            }
            construction.add(assignment.npcId());
        }
        for (NpcRecord npc : data.npcsForSettlement(owner.id())) {
            if (!npc.isAlive() || !npc.isResident()) continue;
            if (construction.contains(npc.id()) || isProductionWorker(data, npc.id())) continue;
            if (RailwaySecurityService.hasActiveDuty(data, npc.id())) continue;
            availableWorkers++;
        }
        if (availableWorkers < 1) {
            organicCooldownUntil.put(owner.id(), nowTick + 6000L);
            return;
        }
        ServerLevel level = server.getLevel(owner.dimension());
        if (level == null) return;
        for (int radius : new int[]{24, 32, 40}) {
            for (int step = 0; step < 8; step++) {
                double angle = step * Math.PI / 4.0D;
                int x = owner.center().getX() + (int) Math.round(Math.cos(angle) * radius);
                int z = owner.center().getZ() + (int) Math.round(Math.sin(angle) * radius);
                int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
                BlockPos candidate = new BlockPos(x, y, z);
                if (Math.abs(x - owner.center().getX()) < PlacementValidator.SETTLEMENT_CENTER_RADIUS
                        || Math.abs(z - owner.center().getZ()) < PlacementValidator.SETTLEMENT_CENTER_RADIUS
                        && x == owner.center().getX() && z == owner.center().getZ()) {
                    continue;
                }
                if (!level.isLoaded(candidate)) continue;
                try {
                    ProductionSiteRecord created = createSite(owner.id(), definition.id(), candidate);
                    organicCooldownUntil.put(owner.id(), nowTick + 24000L);
                    LOGGER.info("Organic production proposal created {} for settlement {} at {}",
                            definition.id(), owner.id(), candidate.toShortString());
                    return;
                } catch (SettlementDataException | RuntimeException ignored) {
                    // Deterministic candidate rejected by territory/geography/overlap; try next bounded cell.
                }
            }
        }
        organicCooldownUntil.put(owner.id(), nowTick + 6000L);
    }

    /**
     * Player-directed construction request: validates the settlement owner permission (when a
     * player source is present) and routes through createSite -> real ConstructionProject planning.
     */
    public ProductionSiteRecord requestConstruction(CommandSourceStack source, UUID ownerSettlementId,
            ResourceLocation typeId, BlockPos position) throws SettlementDataException {
        if (source != null && source.getEntity() instanceof net.minecraft.world.entity.player.Player player) {
            var lifecycle = data.lifecycle(ownerSettlementId).orElse(null);
            UUID ownerPlayer = lifecycle == null ? null : lifecycle.ownerPlayerId();
            if (ownerPlayer != null && !ownerPlayer.equals(player.getUUID()) && !source.hasPermission(4)) {
                throw new SettlementDataException("player does not own settlement " + ownerSettlementId);
            }
        }
        return createSite(ownerSettlementId, typeId, position);
    }

    /** True when the NPC is currently assigned to any production site workforce. */
    /** Guards/military and railway duty professions are never overwritten by production conversion. */
    private static boolean protectedDutyProfession(String professionId) {
        return NpcRole.fromProfession(professionId) != NpcRole.CIVILIAN
                || NpcRole.isRailwayMaintainer(professionId);
    }

    public static boolean isProductionWorker(NewFrontiersWorldData data, UUID npcId) {
        if (data == null || npcId == null) return false;
        for (ProductionSiteRecord site : data.productionSites()) {
            if (site.status() == Status.LEGACY_DISABLED || site.status() == Status.QUARANTINED) continue;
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

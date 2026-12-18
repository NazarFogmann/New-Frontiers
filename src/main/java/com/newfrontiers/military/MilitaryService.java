// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.military;

import com.newfrontiers.background.SimulationConfig;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.diplomacy.ConflictStatus;
import com.newfrontiers.diplomacy.DiplomaticConflict;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Military organizations, garrisons, missions and observed combat outcomes.
 *
 * <p>New Frontiers owns strategy, supply reservations and accounting. Superb Warfare owns the real
 * turret entities, projectile flight, damage and death; this service only spawns/associates real
 * entities through {@link SuperbWarfareAdapter} and records events that the game actually posted.
 * Nothing here fabricates an enemy, a shot, a hit or a kill. Supply reservations use the existing
 * settlement {@code StockLedger}; no parallel inventory or currency exists.</p>
 */
public final class MilitaryService implements SuperbWarfareEventBridge.CombatSink {
    private static final Logger LOGGER = LoggerFactory.getLogger(MilitaryService.class);
    public static final String TASK_KEY = "military:tick";
    public static final String CATEGORY = "military";

    private final NewFrontiersWorldData data;
    private final MinecraftServer server;
    private final SuperbWarfareAdapter sw;
    private final SimulationScheduler scheduler;
    private boolean active = true;

    private long ticks;
    private long missionsObserved;
    private long missionsDeferred;
    private long engagements;
    private long failedTicks;
    private long lastTickNanos;
    private long worstTickNanos;

    public MilitaryService(NewFrontiersWorldData data, MinecraftServer server, SuperbWarfareAdapter sw,
            SimulationScheduler scheduler) {
        this.data = Objects.requireNonNull(data, "data");
        this.server = server;
        this.sw = Objects.requireNonNull(sw, "sw");
        this.scheduler = scheduler;
    }

    public void start() {
        schedule();
    }

    public void stop() {
        active = false;
    }

    private void schedule() {
        if (!active || scheduler == null) {
            return;
        }
        scheduler.scheduleUnique(SimulationConfig.militaryTickIntervalTicks(), 25, TASK_KEY, CATEGORY,
                this::scheduledTick);
    }

    private void scheduledTick() {
        if (!active) {
            return;
        }
        try {
            tick();
        } catch (RuntimeException e) {
            failedTicks++;
            LOGGER.error("Military observation pass failed", e);
        } finally {
            schedule();
        }
    }

    /** One bounded observation pass; public for deterministic tests and diagnostics. */
    public void tick() {
        long started = System.nanoTime();
        ticks++;
        long now = gameTime();
        try {
            reconcileAssets(now);
            observeMissions(now);
        } catch (SettlementDataException e) {
            failedTicks++;
            LOGGER.error("Military observation pass failed: {}", e.getMessage());
        } finally {
            lastTickNanos = Math.max(0L, System.nanoTime() - started);
            if (lastTickNanos > worstTickNanos) {
                worstTickNanos = lastTickNanos;
            }
        }
    }

    private long gameTime() {
        return server == null ? 0L : server.overworld().getGameTime();
    }

    public SuperbWarfareAdapter adapter() {
        return sw;
    }

    // --- organizations ------------------------------------------------------------------------

    public MilitaryOrganization createOrganization(UUID settlementId, String name, String type)
            throws SettlementDataException {
        SettlementRecord settlement = data.get(settlementId)
                .orElseThrow(() -> new SettlementDataException("unknown settlement: " + settlementId));
        for (MilitaryOrganization existing : data.militaryOrganizations()) {
            if (existing.settlementId().equals(settlementId)
                    && existing.name().equalsIgnoreCase(name == null ? "" : name.trim())) {
                throw new SettlementDataException("settlement already has an organization named " + name);
            }
        }
        long now = gameTime();
        MilitaryOrganization organization = new MilitaryOrganization(UUID.randomUUID(), settlementId,
                settlement.blocId(), name, type, "ACTIVE", now, now, "created");
        data.addMilitaryOrganization(organization);
        LOGGER.info("Military organization {} '{}' created for settlement {}", organization.id(),
                organization.name(), settlementId);
        return organization;
    }

    public MilitaryOrganization organization(UUID id) throws SettlementDataException {
        return data.militaryOrganization(id)
                .orElseThrow(() -> new SettlementDataException("unknown military organization: " + id));
    }

    // --- assets -------------------------------------------------------------------------------

    /** Spawns a real Superb Warfare auto-aim turret and associates it with the organization. */
    public MilitaryAsset deployTower(UUID organizationId, BlockPos pos, UUID ownerPlayerId)
            throws SettlementDataException {
        MilitaryOrganization organization = organization(organizationId);
        if (!"ACTIVE".equals(organization.status())) {
            throw new SettlementDataException("organization is not active: " + organization.status());
        }
        if (pos == null || ownerPlayerId == null) {
            throw new SettlementDataException("deployment position and owner player are required");
        }
        if (server == null) {
            throw new SettlementDataException("server is not available");
        }
        SettlementRecord settlement = data.get(organization.settlementId())
                .orElseThrow(() -> new SettlementDataException("organization settlement is missing"));
        ServerLevel level = server.getLevel(settlement.dimension());
        if (level == null) {
            throw new SettlementDataException("settlement dimension is not available");
        }
        if (!level.isLoaded(pos)) {
            throw new SettlementDataException(
                    "deployment chunk is not loaded; deployment defers instead of force-loading");
        }
        if (!sw.available()) {
            throw new SettlementDataException("Superb Warfare is not available in this runtime");
        }
        if (server.getPlayerList().getPlayer(ownerPlayerId) == null) {
            throw new SettlementDataException("owner player " + ownerPlayerId
                    + " is not online; Superb Warfare turret AI requires an online owner");
        }
        Optional<SuperbWarfareAdapter.AssetSnapshot> spawned =
                sw.spawnAutoAimTower(level, pos, ownerPlayerId, null);
        if (spawned.isEmpty()) {
            throw new SettlementDataException(
                    "Superb Warfare did not produce an observable auto-aim turret at " + pos.toShortString());
        }
        SuperbWarfareAdapter.AssetSnapshot snap = spawned.get();
        long now = gameTime();
        MilitaryAsset asset = new MilitaryAsset(UUID.randomUUID(), organizationId,
                organization.settlementId(), snap.entityId(), snap.entityTypeId(), level.dimension(),
                snap.position(), MilitaryAssetStatus.ACTIVE, snap.health(), snap.maxHealth(),
                snap.energy(), ownerPlayerId, now, now, now,
                "spawned real Superb Warfare " + snap.entityTypeId() + "; " + snap.weaponSummary(),
                snap.ammoCount());
        data.addMilitaryAsset(asset);
        LOGGER.info("Military asset {} ({}) deployed for organization {} at {} with owner {}",
                asset.id(), snap.entityTypeId(), organizationId, snap.position().toShortString(),
                ownerPlayerId);
        return asset;
    }

    /** Associates an already existing, currently loaded entity with an organization. */
    public MilitaryAsset associateEntity(UUID organizationId, UUID entityId)
            throws SettlementDataException {
        MilitaryOrganization organization = organization(organizationId);
        if (entityId == null) {
            throw new SettlementDataException("entity id is required");
        }
        if (server == null) {
            throw new SettlementDataException("server is not available");
        }
        for (ServerLevel level : server.getAllLevels()) {
            Entity entity = level.getEntity(entityId);
            if (entity == null || entity.isRemoved() || !entity.isAlive()) {
                continue;
            }
            Optional<SuperbWarfareAdapter.AssetSnapshot> observed = sw.inspectEntity(entity);
            if (observed.isEmpty()) {
                throw new SettlementDataException("entity could not be inspected");
            }
            SuperbWarfareAdapter.AssetSnapshot snap = observed.get();
            long now = gameTime();
            MilitaryAsset asset = new MilitaryAsset(UUID.randomUUID(), organizationId,
                    organization.settlementId(), snap.entityId(), snap.entityTypeId(),
                    level.dimension(), snap.position(), MilitaryAssetStatus.ACTIVE, snap.health(),
                    snap.maxHealth(), snap.energy(), snap.ownerPlayerId(), now, now, now,
                    "associated loaded real entity; " + snap.weaponSummary(), snap.ammoCount());
            data.addMilitaryAsset(asset);
            return asset;
        }
        throw new SettlementDataException(
                "entity is not loaded in any level; unloaded entities cannot be associated without a position");
    }

    /**
     * Reconciles every persisted asset against real world state. Unloaded chunks leave the asset
     * UNLOADED and unresolved; only a loaded chunk with no entity confirms DEAD. Never spawns a
     * replacement.
     */
    public int reconcileAssets(long now) throws SettlementDataException {
        int unloaded = 0;
        for (MilitaryAsset asset : data.militaryAssets()) {
            if (asset.status() == MilitaryAssetStatus.DEAD) {
                continue;
            }
            ServerLevel level = server == null ? null : server.getLevel(asset.dimension());
            if (level == null) {
                continue;
            }
            if (!level.isLoaded(asset.position())) {
                if (asset.status() != MilitaryAssetStatus.UNLOADED) {
                    data.updateMilitaryAsset(asset.observed(MilitaryAssetStatus.UNLOADED,
                            asset.position(), asset.health(), asset.maxHealth(), asset.energy(), now,
                            "chunk not loaded; status unresolved (never treated as dead)"));
                }
                unloaded++;
                continue;
            }
            if (!sw.available()) {
                continue;
            }
            Optional<SuperbWarfareAdapter.AssetSnapshot> observed = sw.inspect(level, asset.entityId());
            if (observed.isPresent()) {
                SuperbWarfareAdapter.AssetSnapshot snap = observed.get();
                boolean wrecked = snap.wreck() || snap.health() <= 0.0f;
                MilitaryAssetStatus next = wrecked ? MilitaryAssetStatus.DEAD : MilitaryAssetStatus.ACTIVE;
                String message = wrecked ? "observed wrecked/dead in loaded chunk"
                        : "observed alive; " + snap.weaponSummary();
                int consumed = Math.max(0, asset.ammoCount() - snap.ammoCount());
                if (consumed > 0 && asset.status() == MilitaryAssetStatus.ACTIVE) {
                    var faction = com.newfrontiers.warfare.FactionCombatService.current().orElse(null);
                    if (faction != null) {
                        faction.recordAmmoConsumption(consumed, "asset=" + asset.id() + " entity="
                                + asset.entityId() + " previous=" + asset.ammoCount()
                                + " remaining=" + snap.ammoCount());
                    }
                }
                data.updateMilitaryAsset(asset.observed(next, snap.position(), snap.health(),
                        snap.maxHealth(), snap.energy(), snap.ammoCount(), now, message));
            } else {
                data.updateMilitaryAsset(asset.observed(MilitaryAssetStatus.DEAD, asset.position(),
                        0.0f, asset.maxHealth(), 0, now,
                        "loaded chunk observed; entity is confirmed absent/removed"));
            }
        }
        return unloaded;
    }

    public List<MilitaryAsset> assetsForOrganization(UUID organizationId) {
        return data.militaryAssets().stream()
                .filter(asset -> asset.organizationId().equals(organizationId)).toList();
    }

    public Optional<MilitaryAsset> assetByEntity(UUID entityId) {
        if (entityId == null) {
            return Optional.empty();
        }
        return data.militaryAssets().stream()
                .filter(asset -> asset.entityId().equals(entityId)).findFirst();
    }

    // --- threats ------------------------------------------------------------------------------

    public ThreatAssessment assessThreat(UUID settlementId, int radius) throws SettlementDataException {
        SettlementRecord settlement = data.get(settlementId)
                .orElseThrow(() -> new SettlementDataException("unknown settlement: " + settlementId));
        int clamped = Math.max(4, Math.min(radius <= 0 ? SimulationConfig.militaryScanRadius() : radius,
                128));
        List<DiplomaticConflict> conflicts = activeConflicts(settlement.blocId());
        ServerLevel level = server == null ? null : server.getLevel(settlement.dimension());
        if (level == null || !level.isLoaded(settlement.center())) {
            return new ThreatAssessment(settlementId, ThreatStatus.UNKNOWN_UNLOADED, 0, List.of(),
                    conflicts.size(),
                    "settlement chunk is not loaded; area cannot be observed and is not assumed safe");
        }
        List<UUID> hostileIds = new ArrayList<>();
        AABB box = new AABB(settlement.center()).inflate(clamped, 32.0, clamped);
        for (Mob mob : level.getEntitiesOfClass(Mob.class, box,
                candidate -> candidate instanceof Enemy && candidate.isAlive())) {
            if (hostileIds.size() < 32) {
                hostileIds.add(mob.getUUID());
            }
        }
        if (!hostileIds.isEmpty()) {
            return new ThreatAssessment(settlementId, ThreatStatus.CONFIRMED_HOSTILE_ENTITY,
                    hostileIds.size(), List.copyOf(hostileIds), conflicts.size(),
                    "observed " + hostileIds.size() + " living hostile entity(ies) in loaded area");
        }
        if (!conflicts.isEmpty()) {
            return new ThreatAssessment(settlementId, ThreatStatus.DIPLOMATIC_CONFLICT, 0, List.of(),
                    conflicts.size(), "no hostile entity observed; active diplomatic conflict exists");
        }
        return new ThreatAssessment(settlementId, ThreatStatus.NO_CONFIRMED_THREAT, 0, List.of(), 0,
                "no hostile entity observed in the loaded area; chunks outside the loaded area remain unknown");
    }

    private List<DiplomaticConflict> activeConflicts(String blocId) {
        ResourceLocation bloc = ResourceLocation.tryParse(blocId == null ? "" : blocId);
        if (bloc == null) {
            return List.of();
        }
        return data.conflicts().stream()
                .filter(conflict -> conflict.status().isOngoing())
                .filter(conflict -> conflict.participants().contains(bloc))
                .toList();
    }

    // --- missions -----------------------------------------------------------------------------

    public MilitaryMission createDefenseMission(UUID organizationId, BlockPos area, int radius,
            ItemResource resource, long quantity) throws SettlementDataException {
        MilitaryOrganization organization = organization(organizationId);
        if (area == null) {
            throw new SettlementDataException("mission area is required");
        }
        SettlementRecord settlement = data.get(organization.settlementId())
                .orElseThrow(() -> new SettlementDataException("organization settlement is missing"));
        Map<ItemResource, Long> supplies = resource == null ? Map.of() : Map.of(resource, quantity);
        if (resource != null && quantity <= 0L) {
            throw new SettlementDataException("mission supply quantity must be positive");
        }
        ensureMissionCapacity();
        long now = gameTime();
        MilitaryMission mission = new MilitaryMission(UUID.randomUUID(), organizationId,
                organization.settlementId(), "DEFENSE", settlement.dimension(), area,
                Math.max(1, Math.min(128, radius)), null, supplies, false, false,
                MilitaryMissionStatus.PLANNED, List.of(), 0, 0, 0, 0, now, now, 0L, 0L,
                "defense mission planned");
        data.addMilitaryMission(mission);
        return tryReserveSupplies(mission.id());
    }

    /**
     * Creates a diplomatic strike plan against another settlement. Allowed only when the two blocs
     * already have an ongoing diplomatic conflict; offensive execution is not implemented by this
     * integration and the mission is never dispatched.
     */
    public MilitaryMission createStrikePlan(UUID organizationId, UUID targetSettlementId,
            ItemResource resource, long quantity) throws SettlementDataException {
        MilitaryOrganization organization = organization(organizationId);
        SettlementRecord target = data.get(targetSettlementId)
                .orElseThrow(() -> new SettlementDataException("unknown target settlement: " + targetSettlementId));
        if (target.id().equals(organization.settlementId())) {
            throw new SettlementDataException("a settlement cannot target itself");
        }
        if (target.blocId().equals(organization.blocId())) {
            throw new SettlementDataException(
                    "diplomatic restrictions prohibit a strike on a settlement of the same bloc");
        }
        ResourceLocation ownBloc = ResourceLocation.tryParse(organization.blocId());
        ResourceLocation targetBloc = ResourceLocation.tryParse(target.blocId());
        boolean conflict = ownBloc != null && targetBloc != null && data.conflicts().stream()
                .anyMatch(candidate -> candidate.status() == ConflictStatus.ACTIVE
                        && candidate.participants().contains(ownBloc)
                        && candidate.participants().contains(targetBloc));
        if (!conflict) {
            throw new SettlementDataException("diplomatic restrictions prohibit a strike: no active "
                    + "diplomatic conflict between " + organization.blocId() + " and " + target.blocId());
        }
        SettlementRecord settlement = data.get(organization.settlementId())
                .orElseThrow(() -> new SettlementDataException("organization settlement is missing"));
        Map<ItemResource, Long> supplies = resource == null ? Map.of() : Map.of(resource, quantity);
        if (resource != null && quantity <= 0L) {
            throw new SettlementDataException("mission supply quantity must be positive");
        }
        ensureMissionCapacity();
        long now = gameTime();
        MilitaryMission mission = new MilitaryMission(UUID.randomUUID(), organizationId,
                organization.settlementId(), "STRIKE", settlement.dimension(), target.center(), 64,
                targetSettlementId, supplies, false, false, MilitaryMissionStatus.PLANNED, List.of(),
                0, 0, 0, 0, now, now, 0L, 0L,
                "strike plan against " + target.name() + " (diplomacy validated; offensive execution not implemented)");
        data.addMilitaryMission(mission);
        return tryReserveSupplies(mission.id());
    }

    private void ensureMissionCapacity() throws SettlementDataException {
        long nonTerminal = data.militaryMissions().stream()
                .filter(mission -> !mission.status().isTerminal()).count();
        if (nonTerminal >= SimulationConfig.militaryMaxActiveMissions()) {
            throw new SettlementDataException("military mission limit reached ("
                    + SimulationConfig.militaryMaxActiveMissions() + " non-terminal)");
        }
    }

    /** Reserves the supply quantities from the settlement's existing stock ledger. */
    public MilitaryMission tryReserveSupplies(UUID missionId) throws SettlementDataException {
        MilitaryMission mission = missionOrThrow(missionId);
        if (mission.status() != MilitaryMissionStatus.PLANNED
                && mission.status() != MilitaryMissionStatus.WAITING_FOR_SUPPLIES) {
            return mission;
        }
        long now = gameTime();
        if (mission.supplies().isEmpty()) {
            MilitaryMission ready = mission.withReservation(false, MilitaryMissionStatus.READY, now,
                    "no supplies required");
            data.updateMilitaryMission(ready);
            return ready;
        }
        SettlementEconomy economy = data.ensureEconomy(mission.settlementId());
        for (Map.Entry<ItemResource, Long> entry : mission.supplies().entrySet()) {
            long available = economy.ledger().available(entry.getKey());
            if (available < entry.getValue()) {
                MilitaryMission waiting = mission.withReservation(false,
                        MilitaryMissionStatus.WAITING_FOR_SUPPLIES, now,
                        "insufficient available stock for " + entry.getKey() + ": need "
                                + entry.getValue() + ", available " + available);
                data.updateMilitaryMission(waiting);
                return waiting;
            }
        }
        try {
            for (Map.Entry<ItemResource, Long> entry : mission.supplies().entrySet()) {
                economy.ledger().reserve(entry.getKey(), entry.getValue());
            }
        } catch (Exception e) {
            for (Map.Entry<ItemResource, Long> entry : mission.supplies().entrySet()) {
                try {
                    economy.ledger().release(entry.getKey(), entry.getValue());
                } catch (Exception ignored) {
                    // nothing was reserved for this resource
                }
            }
            throw new SettlementDataException("reservation failed: " + e.getMessage(), e);
        }
        data.updateEconomy(economy);
        MilitaryMission ready = mission.withReservation(true, MilitaryMissionStatus.READY, now,
                "supplies reserved: " + mission.supplies());
        data.updateMilitaryMission(ready);
        return ready;
    }

    /** Consumes reserved supplies and activates the mission. */
    public MilitaryMission dispatchMission(UUID missionId) throws SettlementDataException {
        MilitaryMission mission = missionOrThrow(missionId);
        if (mission.status() != MilitaryMissionStatus.READY) {
            throw new SettlementDataException("mission is not ready for dispatch: " + mission.status()
                    + " (" + mission.message() + ")");
        }
        if ("STRIKE".equals(mission.type())) {
            throw new SettlementDataException("offensive strike plans are not executed by this integration; "
                    + "only settlement defense with verified Superb Warfare turret AI is dispatched");
        }
        long now = gameTime();
        reconcileAssets(now);
        List<MilitaryAsset> activeAssets = assetsForOrganization(mission.organizationId()).stream()
                .filter(asset -> asset.status() == MilitaryAssetStatus.ACTIVE).toList();
        if (activeAssets.isEmpty()) {
            throw new SettlementDataException("organization has no active (loaded, alive) military asset");
        }
        boolean ownerOnline = false;
        for (MilitaryAsset asset : activeAssets) {
            if (asset.ownerPlayerId() != null && server != null
                    && server.getPlayerList().getPlayer(asset.ownerPlayerId()) != null) {
                ownerOnline = true;
                break;
            }
        }
        boolean requiresOnlineOwner = false;
        for (MilitaryAsset asset : activeAssets) {
            boolean swAutoAim = asset.entityTypeId().startsWith("superbwarfare:")
                    && sw.autoAimTowerTypes().stream().anyMatch(type -> asset.entityTypeId()
                            .equals("superbwarfare:" + type));
            if (asset.ownerPlayerId() != null || swAutoAim) {
                requiresOnlineOwner = true;
                if (asset.ownerPlayerId() != null && server != null
                        && server.getPlayerList().getPlayer(asset.ownerPlayerId()) != null) {
                    ownerOnline = true;
                }
            }
        }
        if (requiresOnlineOwner && !ownerOnline) {
            throw new SettlementDataException("no online owner player for the Superb Warfare turret; "
                    + "its autonomous AI requires the owner to be online");
        }
        ServerLevel level = server == null ? null : server.getLevel(mission.dimension());
        if (level == null || !level.isLoaded(mission.area())) {
            throw new SettlementDataException("mission area chunk is not loaded; dispatch defers "
                    + "instead of force-loading");
        }
        if (mission.suppliesReserved() || !mission.supplies().isEmpty()) {
            SettlementEconomy economy = data.ensureEconomy(mission.settlementId());
            try {
                for (Map.Entry<ItemResource, Long> entry : mission.supplies().entrySet()) {
                    economy.ledger().consumeReserved(entry.getKey(), entry.getValue());
                }
            } catch (Exception e) {
                throw new SettlementDataException("could not consume reserved supplies: " + e.getMessage(), e);
            }
            data.updateEconomy(economy);
        }
        MilitaryMission dispatched = mission.transition(MilitaryMissionStatus.DISPATCHED, now,
                "dispatched; supplies consumed; active assets=" + activeAssets.size());
        MilitaryMission running = dispatched.withConsumption(true, MilitaryMissionStatus.ACTIVE, now,
                now, "active; observed assets=" + activeAssets.size());
        data.updateMilitaryMission(running);
        LOGGER.info("Military mission {} dispatched ({} supply consumed, {} asset(s))",
                mission.id(), mission.supplies(), activeAssets.size());
        return running;
    }

    public MilitaryMission cancelMission(UUID missionId) throws SettlementDataException {
        MilitaryMission mission = missionOrThrow(missionId);
        if (mission.status().isTerminal()) {
            throw new SettlementDataException("mission is already " + mission.status());
        }
        long now = gameTime();
        boolean release = false;
        if (mission.suppliesReserved() && !mission.suppliesConsumed() && !mission.supplies().isEmpty()) {
            SettlementEconomy economy = data.ensureEconomy(mission.settlementId());
            try {
                for (Map.Entry<ItemResource, Long> entry : mission.supplies().entrySet()) {
                    economy.ledger().release(entry.getKey(), entry.getValue());
                }
            } catch (Exception e) {
                throw new SettlementDataException("could not release reserved supplies: " + e.getMessage(), e);
            }
            data.updateEconomy(economy);
            release = true;
        }
        String message = "cancelled" + (release ? "; reserved supplies released"
                : mission.suppliesConsumed() ? "; consumed supplies are not refunded" : "");
        MilitaryMission cancelled = mission.withSupplyFlags(false, mission.suppliesConsumed(),
                MilitaryMissionStatus.CANCELLED, now, message);
        data.updateMilitaryMission(cancelled);
        return cancelled;
    }

    private void observeMissions(long now) throws SettlementDataException {
        long maxTicks = SimulationConfig.militaryMissionMaxTicks();
        for (MilitaryMission mission : data.militaryMissions()) {
            if (mission.status() != MilitaryMissionStatus.ACTIVE) {
                continue;
            }
            ServerLevel level = server == null ? null : server.getLevel(mission.dimension());
            if (level == null || !level.isLoaded(mission.area())) {
                missionsDeferred++;
                if (!mission.message().contains("deferred (area chunk not loaded)")) {
                    data.updateMilitaryMission(new MilitaryMission(mission.id(),
                            mission.organizationId(), mission.settlementId(), mission.type(),
                            mission.dimension(), mission.area(), mission.radius(),
                            mission.targetSettlementId(), mission.supplies(), mission.suppliesReserved(),
                            mission.suppliesConsumed(), mission.status(), mission.observedHostileIds(),
                            mission.hostilesSeen(), mission.shots(), mission.hits(), mission.kills(),
                            mission.createdGameTime(), now, mission.startedGameTime(),
                            mission.completedGameTime(),
                            "deferred (area chunk not loaded); status remains ACTIVE"));
                }
                continue;
            }
            missionsObserved++;
            List<UUID> hostiles = scanHostiles(level, mission.area(), mission.radius());
            MilitaryMission observed = mission.withObservation(hostiles, hostiles.size(), now,
                    "observed " + hostiles.size() + " hostile(s) in loaded area");
            long elapsed = now - mission.startedGameTime();
            if (hostiles.isEmpty()) {
                if (!observed.observedHostileIds().isEmpty()) {
                    MilitaryMission completed = observed.transition(MilitaryMissionStatus.COMPLETED,
                            now, "hostile presence cleared; observed hits=" + observed.hits()
                                    + " kills=" + observed.kills() + " shots=" + observed.shots());
                    data.updateMilitaryMission(completed);
                    LOGGER.info("Military mission {} completed: {}", completed.id(), completed.message());
                } else if (elapsed > maxTicks) {
                    MilitaryMission completed = observed.transition(MilitaryMissionStatus.COMPLETED,
                            now, "no hostile entities observed in loaded area before timeout; no combat");
                    data.updateMilitaryMission(completed);
                } else {
                    data.updateMilitaryMission(observed);
                }
            } else if (elapsed > maxTicks) {
                MilitaryMission failed = observed.transition(MilitaryMissionStatus.FAILED, now,
                        "hostiles remain after maximum mission duration; hits=" + observed.hits()
                                + " kills=" + observed.kills());
                data.updateMilitaryMission(failed);
                LOGGER.info("Military mission {} failed: {}", failed.id(), failed.message());
            } else {
                data.updateMilitaryMission(observed);
            }
        }
    }

    private List<UUID> scanHostiles(ServerLevel level, BlockPos area, int radius) {
        AABB box = new AABB(area).inflate(radius, 32.0, radius);
        List<UUID> ids = new ArrayList<>();
        for (Mob mob : level.getEntitiesOfClass(Mob.class, box,
                candidate -> candidate instanceof Enemy && candidate.isAlive())) {
            if (ids.size() < 32) {
                ids.add(mob.getUUID());
            }
        }
        return ids;
    }

    private MilitaryMission missionOrThrow(UUID missionId) throws SettlementDataException {
        return data.militaryMission(missionId)
                .orElseThrow(() -> new SettlementDataException("unknown military mission: " + missionId));
    }

    // --- combat observation -------------------------------------------------------------------

    @Override
    public void onProjectileHit(UUID shooterId, UUID targetId, String projectileType) {
        try {
            if (shooterId == null) {
                return;
            }
            String type = projectileType == null ? "none" : projectileType;
            for (MilitaryMission mission : data.militaryMissions()) {
                if (mission.status() != MilitaryMissionStatus.ACTIVE) {
                    continue;
                }
                MilitaryAsset asset = matchingAsset(mission, shooterId, type);
                if (asset == null) {
                    continue;
                }
                long now = gameTime();
                data.addMilitaryEngagement(new EngagementRecord(UUID.randomUUID(), mission.id(),
                        asset.organizationId(), asset.settlementId(), "PROJECTILE_HIT", shooterId,
                        targetId, now, "projectile=" + type + " asset=" + asset.id()));
                data.updateMilitaryMission(mission.withCounters(mission.shots(), mission.hits() + 1,
                        mission.kills(), now));
                engagements++;
                return;
            }
        } catch (Exception e) {
            LOGGER.warn("Could not record observed projectile hit: {}", e.getMessage());
        }
    }

    @Override
    public void onEntityDeath(UUID victimId, UUID killerId, UUID directEntityId,
            String directEntityType, String damageType) {
        try {
            if (victimId == null) {
                return;
            }
            String direct = directEntityType == null ? "none" : directEntityType;
            for (MilitaryMission mission : data.militaryMissions()) {
                if (mission.status() != MilitaryMissionStatus.ACTIVE) {
                    continue;
                }
                MilitaryAsset asset = matchingAsset(mission, killerId, direct);
                boolean byOwnAsset = asset != null;
                boolean observedHostile = mission.observedHostileIds().contains(victimId);
                if (!byOwnAsset && !observedHostile) {
                    continue;
                }
                long now = gameTime();
                String recordType = byOwnAsset ? "KILL" : "HOSTILE_DIED_OTHER_CAUSE";
                String detail = "damageType=" + (damageType == null ? "" : damageType)
                        + " direct=" + direct + (asset == null ? "" : " asset=" + asset.id());
                data.addMilitaryEngagement(new EngagementRecord(UUID.randomUUID(), mission.id(),
                        mission.organizationId(), mission.settlementId(), recordType,
                        killerId, victimId, now, detail));
                if (byOwnAsset) {
                    data.updateMilitaryMission(mission.withCounters(mission.shots(), mission.hits(),
                            mission.kills() + 1, now));
                }
                engagements++;
            }
        } catch (Exception e) {
            LOGGER.warn("Could not record observed death: {}", e.getMessage());
        }
    }

    /**
     * Matches an observed actor against an asset of the mission. Superb Warfare turrets fire
     * projectiles owned by the turret's owner player ({@code vehicleShoot(getOwner(), ...)}), so an
     * owner-player actor counts only when the observed damaging projectile is a Superb Warfare
     * projectile and equals the projectile configured on the asset's verified weapon.
     */
    private MilitaryAsset matchingAsset(MilitaryMission mission, UUID actorId, String projectileType) {
        if (actorId == null) {
            return null;
        }
        String type = projectileType == null ? "" : projectileType;
        for (MilitaryAsset asset : data.militaryAssets()) {
            if (!asset.organizationId().equals(mission.organizationId())) {
                continue;
            }
            if (asset.entityId().equals(actorId)) {
                return asset;
            }
            if (asset.ownerPlayerId() != null && asset.ownerPlayerId().equals(actorId)
                    && type.startsWith("superbwarfare:")) {
                String configured = assetWeaponProjectile(asset);
                if (!configured.isEmpty() && configured.equals(type)) {
                    return asset;
                }
            }
        }
        return null;
    }

    private static String assetWeaponProjectile(MilitaryAsset asset) {
        String message = asset.message() == null ? "" : asset.message();
        int index = message.indexOf("projectile=");
        if (index < 0) {
            return "";
        }
        int start = index + "projectile=".length();
        int end = start;
        while (end < message.length() && !Character.isWhitespace(message.charAt(end))) {
            end++;
        }
        return message.substring(start, end);
    }

    @Override
    public void onShot(UUID shooterId, String detail) {
        try {
            if (shooterId == null) {
                return;
            }
            MilitaryAsset asset = assetByEntity(shooterId).orElse(null);
            if (asset == null) {
                return;
            }
            MilitaryMission mission = activeMissionFor(asset.organizationId());
            if (mission == null) {
                return;
            }
            long now = gameTime();
            data.addMilitaryEngagement(new EngagementRecord(UUID.randomUUID(), mission.id(),
                    asset.organizationId(), asset.settlementId(), "SHOT", shooterId, null, now,
                    detail == null ? "" : detail));
            data.updateMilitaryMission(mission.withCounters(mission.shots() + 1, mission.hits(),
                    mission.kills(), now));
            engagements++;
        } catch (Exception e) {
            LOGGER.warn("Could not record observed shot: {}", e.getMessage());
        }
    }

    private MilitaryMission activeMissionFor(UUID organizationId) {
        return data.militaryMissions().stream()
                .filter(mission -> mission.status() == MilitaryMissionStatus.ACTIVE)
                .filter(mission -> mission.organizationId().equals(organizationId))
                .max(java.util.Comparator.comparingLong(MilitaryMission::updatedGameTime))
                .orElse(null);
    }

    public List<EngagementRecord> engagements(UUID missionId) {
        if (missionId == null) {
            return data.militaryEngagements();
        }
        return data.militaryEngagements().stream()
                .filter(record -> missionId.equals(record.missionId())).toList();
    }

    public Metrics metrics() {
        return new Metrics(ticks, missionsObserved, missionsDeferred, engagements, failedTicks,
                lastTickNanos / 1000.0, worstTickNanos / 1000.0,
                data.militaryOrganizations().size(), data.militaryAssets().size(),
                data.militaryMissions().stream().filter(mission -> !mission.status().isTerminal()).count(),
                sw.available());
    }

    public record Metrics(long ticks, long missionsObserved, long missionsDeferred, long engagements,
            long failedTicks, double lastTickMicros, double worstTickMicros, int organizations,
            int assets, long nonTerminalMissions, boolean superbWarfareAvailable) {
    }

    public enum ThreatStatus {
        CONFIRMED_HOSTILE_ENTITY,
        DIPLOMATIC_CONFLICT,
        NO_CONFIRMED_THREAT,
        UNKNOWN_UNLOADED
    }

    public record ThreatAssessment(UUID settlementId, ThreatStatus status, int hostileCount,
            List<UUID> hostileIds, int activeConflicts, String message) {
    }
}

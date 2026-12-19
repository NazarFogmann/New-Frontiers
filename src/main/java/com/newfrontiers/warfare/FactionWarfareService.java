// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.warfare;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.politics.DiplomacyService;
import com.newfrontiers.politics.PoliticalBloc;
import com.newfrontiers.politics.PoliticalRegistry;
import com.newfrontiers.warfare.FactionDiplomacy;
import com.newfrontiers.warfare.MilitaryFormationRecord;
import com.newfrontiers.military.MilitarySupportService;
import com.newfrontiers.military.MilitaryVehicleRecord;
import com.newfrontiers.military.SuperbWarfareAdapter;
import com.newfrontiers.npc.NpcEntity;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.npc.NpcService;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementPopulationService;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class FactionWarfareService {
    private static final Logger LOGGER = LoggerFactory.getLogger(FactionWarfareService.class);
    public static final String DIRECTOR_TASK = "warfare:director";
    public static final String BATTLE_TASK = "warfare:battle";
    public static final long DIRECTOR_INTERVAL = 200L;
    public static final long BATTLE_INTERVAL = 20L;
    public static final int OCCUPATION_REQUIRED_TICKS = 1200;
    public static final int MAX_ACTIVE_WARS = 4;
    public static final int MAX_MOBILIZED_PER_FORMATION = 4;
    public static final int BATTLE_RADIUS = 32;
    public static final int MAX_MARCH_ATTEMPTS = 3;
    public static final long MARCH_NO_PROGRESS_TIMEOUT_TICKS = 6000L;
    public static final long MARCH_RETRY_COOLDOWN_TICKS = 1200L;
    public static final double DETECTION_RADIUS = 50.0D;
    public static final long CONTACT_TTL_TICKS = 1200L;
    public static final int MAX_CONTACTS_PER_FORMATION = 16;

    private static FactionWarfareService current;

    private final NewFrontiersWorldData data;
    private final MinecraftServer server;
    private final com.newfrontiers.core.simulation.SimulationScheduler scheduler;
    private boolean active = true;
    private LongSupplier clock = () -> 0L;
    private long passes;
    private long warsDeclared;
    private long campaignsCreated;
    private long formationsMobilized;
    private long settlementsCaptured;
    private long failedTicks;
    private long lastTickNanos;
    private long worstTickNanos;
    private int awarenessFormationCursor;
    private int visibilityScanBudgetPerTick = 64;
    private int visibilityScansThisTick;
    private int visibilityDeferredThisTick;
    private int visibilityQueuedThisTick;
    private long visibilityScansTotal;
    private long visibilityCacheHitsTotal;
    private long visibilityDeferredTotal;
    private long visibilityBudgetExhaustedTicks;
    private long visibilityExhaustedCountedTick = Long.MIN_VALUE;
    private long visibilityCacheTick;
    private final Map<UUID, CachedVisibility> visibilityCache = new java.util.HashMap<>();
    private final Map<UUID, CachedVisibility> nonNpcVisibilityCache = new java.util.HashMap<>();
    private final Map<UUID, UUID> pendingDeadVehicleCleanups = new java.util.HashMap<>();
    private final Map<UUID, VehicleSteeringState> vehicleSteeringStates = new java.util.HashMap<>();
    private final Map<UUID, Map<UUID, FormationContact>> formationContacts = new java.util.HashMap<>();
    private final Map<UUID, UUID> vehicleGunnerTargets = new java.util.HashMap<>();
    private final Map<UUID, Long> vehicleGunnerLastFireRequest = new java.util.HashMap<>();
    private final Map<UUID, UUID> authorizedVehicleGunnerTargets = new java.util.HashMap<>();
    private final java.util.Set<UUID> managedVehicleGunners = new java.util.HashSet<>();
    private final Map<UUID, UUID> managedGunnerVehicles = new java.util.HashMap<>();
    private final Map<UUID, Integer> vehicleGunnerCursors = new java.util.HashMap<>();
    private long vgAimSet;
    private long vgFireRequests;
    private long vgRangeRejected;
    private long vgLosRejected;
    private long vgInvalidRejected;
    private long vgNotReady;
    private long vgUnsupportedStations;
    private long vgAimPending;
    private long vgNoTarget;
    private long vgNoGunner;
    private String vgLastDecision = "none";

    public FactionWarfareService(NewFrontiersWorldData data, MinecraftServer server,
            com.newfrontiers.core.simulation.SimulationScheduler scheduler) {
        this.data = data;
        this.server = server;
        this.scheduler = scheduler;
    }

    public static FactionWarfareService start(SettlementService settlements,
            com.newfrontiers.core.simulation.SimulationScheduler scheduler, MinecraftServer server) {
        FactionWarfareService service = new FactionWarfareService(settlements.worldData(), server, scheduler)
                .withClock(() -> server == null ? 0L : server.overworld().getGameTime());
        current = service;
        service.schedule();
        LOGGER.info("Faction warfare service ready: {} war(s), {} campaign(s), {} formation(s)",
                service.data.wars().size(), service.data.campaigns().size(),
                service.data.militaryFormations().size());
        return service;
    }

    public static Optional<FactionWarfareService> current() {
        return Optional.ofNullable(current);
    }

    public static void clear() {
        current = null;
    }

    public FactionWarfareService withClock(LongSupplier clock) {
        this.clock = clock == null ? () -> 0L : clock;
        return this;
    }

    public void stop() {
        active = false;
        current = null;
        formationContacts.clear();
        visibilityCache.clear();
        nonNpcVisibilityCache.clear();
        pendingDeadVehicleCleanups.clear();
        vehicleSteeringStates.clear();
        vehicleGunnerTargets.clear();
        vehicleGunnerLastFireRequest.clear();
        for (MilitaryFormationRecord formation : data.militaryFormations()) {
            releaseFormationVehicleControls(formation);
        }
    }

    private void schedule() {
        if (!active || scheduler == null) return;
        scheduleDirector();
        scheduleBattle();
    }

    private void scheduleDirector() {
        if (!active || scheduler == null) return;
        scheduler.scheduleUnique(DIRECTOR_INTERVAL, 20, DIRECTOR_TASK, "warfare", this::directorTick);
    }

    private void scheduleBattle() {
        if (!active || scheduler == null) return;
        scheduler.scheduleUnique(BATTLE_INTERVAL, 21, BATTLE_TASK, "warfare", this::battleTick);
    }

    private void directorTick() {
        if (!active) return;
        try {
            directorPass();
        } catch (Exception e) {
            failedTicks++;
            LOGGER.error("Faction warfare director pass failed", e);
        } finally {
            scheduleDirector();
        }
    }

    private void battleTick() {
        if (!active) return;
        try {
            battlePass();
        } catch (Exception e) {
            failedTicks++;
            LOGGER.error("Faction warfare battle pass failed", e);
        } finally {
            scheduleBattle();
        }
    }

    private long now() {
        return Math.max(0L, clock.getAsLong());
    }

    private void directorPass() throws SettlementDataException {
        long started = System.nanoTime();
        passes++;
        long now = now();
        try {
            evaluateWars(now);
            advanceCampaigns(now);
            reconcileFormationCasualties(now);
            concludeWars(now);
            cleanupTerminalRecords(now);
        } finally {
            lastTickNanos = Math.max(0L, System.nanoTime() - started);
            if (lastTickNanos > worstTickNanos) worstTickNanos = lastTickNanos;
        }
    }

    private void battlePass() throws SettlementDataException {
        long started = System.nanoTime();
        long now = now();
        try {
            cleanupPendingDeadVehicleControls();
            moveFormations(now);
            updateFormationAwareness(now);
            advanceCampaigns(now);
        } finally {
            long nanos = Math.max(0L, System.nanoTime() - started);
            if (nanos > worstTickNanos) worstTickNanos = nanos;
        }
    }

    private void evaluateWars(long now) throws SettlementDataException {
        List<ResourceLocation> blocs = new ArrayList<>();
        for (PoliticalBloc bloc : PoliticalRegistry.current().blocs()) {
            blocs.add(bloc.id());
        }
        blocs.sort(Comparator.comparing(ResourceLocation::toString));
        int activeWars = (int) data.wars().stream().filter(w -> w.status() == WarRecord.WarStatus.ACTIVE
                || w.status() == WarRecord.WarStatus.DECLARED).count();
        if (activeWars >= MAX_ACTIVE_WARS) return;
        for (int i = 0; i < blocs.size(); i++) {
            for (int j = i + 1; j < blocs.size(); j++) {
                if (activeWars >= MAX_ACTIVE_WARS) return;
                ResourceLocation a = blocs.get(i);
                ResourceLocation b = blocs.get(j);
                if (hasActiveWar(a, b)) continue;
                FactionRelationRecord relation = relation(a, b);
                long cooldown = relation == null ? 0L : relation.updatedTick() + 6000L;
                if (relation != null && cooldown > now) continue;
                SettlementRecord target = nearestEnemySettlement(a, b);
                SettlementRecord source = target == null ? null : nearestFriendlySettlement(a, target);
                if (target == null || source == null) continue;
                int score = strategicScore(a, b, source, target, now);
                if (score < 45) continue;
                if (relation == null || relation.relationScore() > 0) {
                    // neutral factions only act when territorial score is strong
                    if (score < 70) continue;
                }
                declareWar(a, b, WarRecord.WarCause.TERRITORIAL_CLAIM, now, source, target);
                activeWars++;
            }
        }
    }

    boolean hasOtherActiveWar(ResourceLocation a, ResourceLocation b, UUID excludedWarId) {
        return data.wars().stream().anyMatch(w -> !w.id().equals(excludedWarId)
                && (w.status() == WarRecord.WarStatus.ACTIVE || w.status() == WarRecord.WarStatus.DECLARED)
                && ((w.aggressorFaction().equals(a) && w.defenderFaction().equals(b))
                        || (w.aggressorFaction().equals(b) && w.defenderFaction().equals(a))));
    }

    private boolean hasActiveWar(ResourceLocation a, ResourceLocation b) {
        return data.wars().stream().anyMatch(w ->
                (w.status() == WarRecord.WarStatus.ACTIVE || w.status() == WarRecord.WarStatus.DECLARED)
                        && ((w.aggressorFaction().equals(a) && w.defenderFaction().equals(b))
                                || (w.aggressorFaction().equals(b) && w.defenderFaction().equals(a))));
    }

    private FactionRelationRecord relation(ResourceLocation a, ResourceLocation b) {
        return data.factionRelations().stream()
                .filter(r -> (r.blocA().equals(a) && r.blocB().equals(b))
                        || (r.blocA().equals(b) && r.blocB().equals(a)))
                .findFirst().orElse(null);
    }

    private SettlementRecord nearestEnemySettlement(ResourceLocation faction, ResourceLocation enemy) {
        return data.settlements().stream()
                .filter(s -> enemy.toString().equals(s.blocId()))
                .min(Comparator.comparingLong((SettlementRecord s) -> {
                    long best = Long.MAX_VALUE;
                    for (SettlementRecord f : data.settlements()) {
                        if (!faction.toString().equals(f.blocId())) continue;
                        long d = (long) f.center().distSqr(s.center());
                        if (d < best) best = d;
                    }
                    return best == Long.MAX_VALUE ? Long.MAX_VALUE : best;
                }))
                .orElse(null);
    }

    private BlockPos nearestFriendlyCenter(ResourceLocation faction) {
        return data.settlements().stream()
                .filter(s -> faction.toString().equals(s.blocId()))
                .map(SettlementRecord::center)
                .findFirst().orElse(BlockPos.ZERO);
    }

    private SettlementRecord nearestFriendlySettlement(ResourceLocation faction, SettlementRecord target) {
        return data.settlements().stream()
                .filter(s -> faction.toString().equals(s.blocId()))
                .min(Comparator.comparingDouble((SettlementRecord s) -> s.center().distSqr(target.center())))
                .orElse(null);
    }

    private int strategicScore(ResourceLocation attacker, ResourceLocation defender,
            SettlementRecord source, SettlementRecord target, long now) {
        double distance = Math.sqrt(source.center().distSqr(target.center()));
        int population = data.settlements().stream()
                .filter(s -> defender.toString().equals(s.blocId()))
                .mapToInt(SettlementRecord::population).sum();
        int assets = (int) data.militaryAssets().stream()
                .filter(a -> a.ownerPlayerId() == null).count(); // crude available-force estimate
        int doctrine = doctrine(attacker) == FactionDoctrineRecord.Doctrine.AGGRESSIVE ? 15
                : doctrine(attacker) == FactionDoctrineRecord.Doctrine.DEFENSIVE ? -10 : 0;
        int score = 100 - (int) Math.min(80, distance / 8.0)
                + Math.min(20, population / 5)
                + Math.min(20, assets)
                + doctrine
                - activeCampaignCount(attacker) * 15;
        return Math.max(0, Math.min(100, score));
    }

    private FactionDoctrineRecord.Doctrine doctrine(ResourceLocation faction) {
        return data.factionDoctrineByFaction(faction)
                .map(FactionDoctrineRecord::doctrine)
                .orElse(FactionDoctrineRecord.Doctrine.BALANCED);
    }

    private int activeCampaignCount(ResourceLocation faction) {
        return (int) data.campaigns().stream()
                .filter(c -> c.attackerFaction().equals(faction)
                        && (c.status() == CampaignRecord.CampaignStatus.MOBILIZING
                                || c.status() == CampaignRecord.CampaignStatus.MARCHING
                                || c.status() == CampaignRecord.CampaignStatus.ENGAGING
                                || c.status() == CampaignRecord.CampaignStatus.SECURING))
                .count();
    }

    private void declareWar(ResourceLocation attacker, ResourceLocation defender,
            WarRecord.WarCause cause, long now, SettlementRecord source, SettlementRecord target)
            throws SettlementDataException {
        UUID warId = UUID.randomUUID();
        WarRecord war = new WarRecord(warId, attacker, defender, cause, WarRecord.WarStatus.ACTIVE,
                now, now, List.of(), "DECLARED", 0L, "autonomous strategic evaluation");
        data.addWar(war);
        try {
            com.newfrontiers.politics.DiplomacyService.current().ifPresent(service -> {
                try {
                    service.set(attacker, defender, -100);
                } catch (SettlementDataException ignored) {
                }
            });
        } catch (RuntimeException ignored) {
        }
        ensureFactionRelation(attacker, defender, FactionRelationRecord.RelationState.WAR, -100, warId,
                now, "war declared");
        ensureActiveConflict(attacker, defender, now);
        CampaignRecord campaign = new CampaignRecord(UUID.randomUUID(), warId, attacker, defender,
                CampaignRecord.CampaignType.CAPTURE_SETTLEMENT, CampaignRecord.CampaignStatus.PLANNING,
                target.id(), null, null, target.dimension(), target.center(),
                List.of(), 0, 0L, 0L, OCCUPATION_REQUIRED_TICKS, now, now, 0L, "",
                "target settlement " + target.name());
        data.addCampaign(campaign);
        data.updateWar(new WarRecord(war.id(), war.aggressorFaction(), war.defenderFaction(), war.cause(),
                war.status(), war.startTick(), now, List.of(campaign.id()), war.outcome(), war.endedTick(),
                war.message()));
        MilitaryFormationRecord attackerFormation = mobilize(attacker, source.id(), now, campaign.id(),
                MilitaryFormationRecord.FormationType.INFANTRY, 4);
        MilitaryFormationRecord defenderFormation = mobilize(defender, target.id(), now, campaign.id(),
                MilitaryFormationRecord.FormationType.GARRISON, 3);
        if (attackerFormation == null && defenderFormation != null) {
            data.updateCampaign(new CampaignRecord(campaign.id(), campaign.warId(),
                    campaign.attackerFaction(), campaign.defenderFaction(), campaign.type(),
                    campaign.status(), campaign.targetSettlementId(), campaign.targetOutpostId(),
                    defenderFormation.id(), campaign.dimension(), campaign.objective(), campaign.formationIds(),
                    campaign.attempt(), campaign.retryAfterTick(), campaign.occupationProgressTicks(),
                    campaign.occupationRequiredTicks(), campaign.createdTick(), now,
                    campaign.completedTick(), campaign.outcome(), campaign.message()));
        }
        if (attackerFormation != null) {
            data.updateCampaign(new CampaignRecord(campaign.id(), campaign.warId(),
                    campaign.attackerFaction(), campaign.defenderFaction(), campaign.type(),
                    CampaignRecord.CampaignStatus.MOBILIZING, campaign.targetSettlementId(),
                    campaign.targetOutpostId(),
                    defenderFormation == null ? null : defenderFormation.id(), campaign.dimension(),
                    campaign.objective(), List.of(attackerFormation.id()), campaign.attempt(),
                    campaign.retryAfterTick(), campaign.occupationProgressTicks(),
                    campaign.occupationRequiredTicks(), campaign.createdTick(), now,
                    campaign.completedTick(), campaign.outcome(), campaign.message()));
        }
        warsDeclared++;
        campaignsCreated++;
        LOGGER.info("Faction warfare: {} declared war on {} over settlement {} (campaign {})",
                attacker, defender, target.id(), campaign.id());
    }

    /** Creates or activates the diplomatic conflict that FactionCombatRuntime treats as hostile. */
    private void ensureActiveConflict(ResourceLocation attacker, ResourceLocation defender, long now) {
        try {
            DiplomacyService diplomacy = DiplomacyService.current().orElse(null);
            if (diplomacy == null) return;
            var conflicts = diplomacy.conflicts();
            java.util.Set<ResourceLocation> participants = new java.util.LinkedHashSet<>();
            participants.add(attacker);
            participants.add(defender);
            com.newfrontiers.diplomacy.DiplomaticConflict existing =
                    conflicts.ongoingBetween(attacker, defender).orElse(null);
            if (existing == null) {
                for (com.newfrontiers.diplomacy.DiplomaticConflict c : diplomacy.data().conflicts()) {
                    if (!c.status().isTerminal() && c.participants().equals(participants)) {
                        existing = c;
                        break;
                    }
                }
            }
            if (existing != null) {
                if (existing.status() == com.newfrontiers.diplomacy.ConflictStatus.ACTIVE) return;
                if (existing.status() == com.newfrontiers.diplomacy.ConflictStatus.PROPOSED) {
                    conflicts.activate(existing.id());
                    return;
                }
                try {
                    conflicts.terminate(existing.id(), "replaced by war");
                } catch (RuntimeException ignored) {
                }
            }
            var created = conflicts.create(
                    com.newfrontiers.diplomacy.ConflictType.TERRITORIAL_DISPUTE, attacker, participants,
                    "faction war declaration");
            try {
                conflicts.activate(created.id());
            } catch (RuntimeException | SettlementDataException activationFailure) {
                try {
                    conflicts.terminate(created.id(), "activation failed: " + activationFailure.getMessage());
                } catch (RuntimeException ignored) {
                }
                throw activationFailure;
            }
        } catch (RuntimeException | SettlementDataException e) {
            LOGGER.warn("Could not activate diplomatic conflict for {} vs {}: {}",
                    attacker, defender, e.getMessage());
        }
    }

    private void closeConflict(ResourceLocation attacker, ResourceLocation defender,
            com.newfrontiers.diplomacy.ConflictStatus target, String reason) {
        try {
            DiplomacyService diplomacy = DiplomacyService.current().orElse(null);
            if (diplomacy == null) return;
            var conflicts = diplomacy.conflicts();
            com.newfrontiers.diplomacy.DiplomaticConflict existing =
                    conflicts.ongoingBetween(attacker, defender).orElse(null);
            if (existing == null) {
                java.util.Set<ResourceLocation> participants = new java.util.LinkedHashSet<>();
                participants.add(attacker);
                participants.add(defender);
                for (com.newfrontiers.diplomacy.DiplomaticConflict c : diplomacy.data().conflicts()) {
                    if (!c.status().isTerminal() && c.participants().equals(participants)) {
                        existing = c;
                        break;
                    }
                }
            }
            if (existing == null) return;
            if (target == com.newfrontiers.diplomacy.ConflictStatus.CEASEFIRE
                    && existing.status() == com.newfrontiers.diplomacy.ConflictStatus.CEASEFIRE) return;
            if (target == com.newfrontiers.diplomacy.ConflictStatus.CEASEFIRE
                    && existing.status() == com.newfrontiers.diplomacy.ConflictStatus.ACTIVE) {
                conflicts.ceasefire(existing.id(), reason);
            } else if (existing.status() == com.newfrontiers.diplomacy.ConflictStatus.ACTIVE
                    || existing.status() == com.newfrontiers.diplomacy.ConflictStatus.CEASEFIRE) {
                conflicts.resolve(existing.id(), reason);
            } else if (existing.status() == com.newfrontiers.diplomacy.ConflictStatus.PROPOSED) {
                conflicts.terminate(existing.id(), reason);
            }
        } catch (RuntimeException | SettlementDataException e) {
            LOGGER.warn("Could not close diplomatic conflict for {} vs {}: {}",
                    attacker, defender, e.getMessage());
        }
    }

    private MilitaryFormationRecord mobilize(ResourceLocation faction, UUID homeSettlementId,
            long now, UUID campaignId, MilitaryFormationRecord.FormationType type, int maxMembers)
            throws SettlementDataException {
        SettlementRecord home = data.get(homeSettlementId).orElse(null);
        if (home == null) return null;
        Set<UUID> mobilized = mobilizedNpcIds();
        List<NpcRecord> candidates = data.npcsForSettlement(homeSettlementId).stream()
                .filter(NpcRecord::isAlive)
                .filter(NpcRecord::isResident)
                .filter(npc -> !mobilized.contains(npc.id()))
                .limit(Math.max(1, Math.min(maxMembers, MAX_MOBILIZED_PER_FORMATION)))
                .toList();
        if (candidates.isEmpty()) return null;
        List<MilitaryFormationRecord.FormationMember> members = new ArrayList<>();
        for (NpcRecord npc : candidates) {
            String original = npc.professionId();
            try {
                NpcRecord updated = npc.withProfession("military_infantry");
                data.updateNpc(updated);
            } catch (SettlementDataException ignored) {
            }
            members.add(new MilitaryFormationRecord.FormationMember(npc.id(), "INFANTRY", original, now));
        }
        List<UUID> vehicles = new ArrayList<>();
        for (MilitaryVehicleRecord vehicle : data.militaryVehicles()) {
            if (!vehicle.factionId().equals(faction.toString()) || vehicle.status() != MilitaryVehicleRecord.Status.ACTIVE
                    || vehicles.size() >= Math.max(1, maxMembers / 2)) {
                continue;
            }
            if (!vehicle.settlementId().equals(homeSettlementId)) continue;
            if (vehicleAssigned(vehicle.id())) continue;
            vehicles.add(vehicle.id());
        }
        List<UUID> artillery = new ArrayList<>();
        for (MilitaryVehicleRecord vehicle : data.militaryVehicles()) {
            if (!vehicle.factionId().equals(faction.toString()) || vehicle.status() != MilitaryVehicleRecord.Status.ACTIVE
                    || !vehicle.kind().equals("MORTAR") || artillery.size() >= Math.max(1, maxMembers / 4)) {
                continue;
            }
            if (!vehicle.settlementId().equals(homeSettlementId)) continue;
            if (vehicleAssigned(vehicle.id())) continue;
            artillery.add(vehicle.id());
        }
        MilitaryFormationRecord formation = new MilitaryFormationRecord(UUID.randomUUID(), faction,
                homeSettlementId, type, MilitaryFormationRecord.FormationStatus.MOBILIZED, members,
                vehicles, artillery, MilitaryFormationRecord.FormationCommand.MOVE, campaignId,
                null, home.center(), 0, 0, now, now, "mobilized " + members.size() + " resident(s)");
        data.addMilitaryFormation(formation);
        formationsMobilized++;
        return formation;
    }

    private boolean vehicleAssigned(UUID vehicleId) {
        if (vehicleId == null) return false;
        for (MilitaryFormationRecord formation : data.militaryFormations()) {
            if (formation.status() == MilitaryFormationRecord.FormationStatus.DISBANDED
                    || formation.status() == MilitaryFormationRecord.FormationStatus.DESTROYED) {
                continue;
            }
            if (formation.vehicleIds().contains(vehicleId) || formation.artilleryIds().contains(vehicleId)) {
                return true;
            }
        }
        return false;
    }

    private void ensureFactionRelation(ResourceLocation a, ResourceLocation b,
            FactionRelationRecord.RelationState state, int score, UUID warId, long now, String reason) {
        if (a == null || b == null || a.equals(b)) return;
        FactionRelationRecord existing = data.factionRelations().stream()
                .filter(r -> (r.blocA().equals(a) && r.blocB().equals(b))
                        || (r.blocA().equals(b) && r.blocB().equals(a)))
                .findFirst().orElse(null);
        try {
            if (existing == null) {
                data.addFactionRelation(new FactionRelationRecord(UUID.randomUUID(), a, b, state, score, warId,
                        now, reason));
            } else {
                data.updateFactionRelation(new FactionRelationRecord(existing.id(), a, b, state, score, warId,
                        now, reason));
            }
        } catch (SettlementDataException ignored) {
        }
    }

    private Set<UUID> mobilizedNpcIds() {
        Set<UUID> result = new java.util.HashSet<>();
        for (MilitaryFormationRecord formation : data.militaryFormations()) {
            if (formation.status() == MilitaryFormationRecord.FormationStatus.DISBANDED
                    || formation.status() == MilitaryFormationRecord.FormationStatus.DESTROYED) {
                continue;
            }
            for (MilitaryFormationRecord.FormationMember member : formation.members()) {
                NpcRecord npc = data.npc(member.npcId()).orElse(null);
                if (npc != null && npc.isAlive()) {
                    result.add(member.npcId());
                }
            }
        }
        return result;
    }

    private void advanceCampaigns(long now) throws SettlementDataException {
        for (CampaignRecord campaign : new ArrayList<>(data.campaigns())) {
            if (campaign.status() == CampaignRecord.CampaignStatus.COMPLETED
                    || campaign.status() == CampaignRecord.CampaignStatus.FAILED
                    || campaign.status() == CampaignRecord.CampaignStatus.CANCELLED) {
                continue;
            }
            SettlementRecord target = data.get(campaign.targetSettlementId()).orElse(null);
            if (target == null) {
                failCampaign(campaign, now, "STRATEGIC_DEFEAT", "target settlement missing");
                continue;
            }
            if (data.isSettlementDestroyed(target.id()) || data.isSettlementLiquidating(target.id())) {
                failCampaign(campaign, now, "STRATEGIC_DEFEAT",
                        "target settlement destroyed or liquidating before capture");
                continue;
            }
            ServerLevel level = server == null ? null : server.getLevel(campaign.dimension());
            if (level == null || !level.isLoaded(campaign.objective())) {
                if (campaign.status() != CampaignRecord.CampaignStatus.WAITING_FOR_LOADED_AREA) {
                    updateCampaign(campaign, CampaignRecord.CampaignStatus.WAITING_FOR_LOADED_AREA, now,
                            "target area not loaded; campaign waits without force-loading");
                }
                continue;
            }
            if (campaign.status() == CampaignRecord.CampaignStatus.PAUSED
                    || campaign.status() == CampaignRecord.CampaignStatus.WAITING_FOR_LOADED_AREA) {
                if (campaign.status() == CampaignRecord.CampaignStatus.PAUSED
                        && campaign.retryAfterTick() > now) {
                    continue;
                }
                CampaignRecord.CampaignStatus resumed = campaign.occupationProgressTicks() > 0L
                        ? CampaignRecord.CampaignStatus.SECURING : CampaignRecord.CampaignStatus.MARCHING;
                if (resumed == CampaignRecord.CampaignStatus.SECURING
                        && formationMissingFromCampaign(campaign)) {
                    resumed = CampaignRecord.CampaignStatus.MARCHING;
                }
                updateCampaignState(campaign, resumed, now, campaign.attempt(),
                        campaign.retryAfterTick() > now ? campaign.retryAfterTick() : 0L,
                        campaign.status() == CampaignRecord.CampaignStatus.PAUSED
                                ? "resumed after bounded retry cooldown"
                                : "resumed after area availability");
                campaign = data.campaign(campaign.id()).orElse(campaign);
            }
            if (campaign.status() == CampaignRecord.CampaignStatus.PLANNING) {
                updateCampaign(campaign, CampaignRecord.CampaignStatus.MOBILIZING, now, "mobilizing formations");
                continue;
            }
            if (campaign.status() == CampaignRecord.CampaignStatus.MOBILIZING) {
                if (campaign.formationIds().isEmpty()) {
                    SettlementRecord source = nearestFriendlySettlement(campaign.attackerFaction(), target);
                    MilitaryFormationRecord formation = source == null ? null
                            : mobilize(campaign.attackerFaction(), source.id(), now, campaign.id(),
                                    MilitaryFormationRecord.FormationType.INFANTRY, 4);
                    List<UUID> formations = formation == null ? List.of() : List.of(formation.id());
                    data.updateCampaign(new CampaignRecord(campaign.id(), campaign.warId(),
                            campaign.attackerFaction(), campaign.defenderFaction(), campaign.type(),
                            CampaignRecord.CampaignStatus.MARCHING, campaign.targetSettlementId(),
                            campaign.targetOutpostId(), campaign.targetFormationId(), campaign.dimension(),
                            campaign.objective(), formations, campaign.attempt(), campaign.retryAfterTick(),
                            0L, campaign.occupationRequiredTicks(), campaign.createdTick(), now,
                            campaign.completedTick(), campaign.outcome(), "marching to " + target.name()));
                } else {
                    updateCampaign(campaign, CampaignRecord.CampaignStatus.MARCHING, now, "marching to objective");
                }
                continue;
            }
            if (campaign.status() == CampaignRecord.CampaignStatus.MARCHING
                    || campaign.status() == CampaignRecord.CampaignStatus.ENGAGING
                    || campaign.status() == CampaignRecord.CampaignStatus.SECURING) {
                boolean attackerPresent = formationMembersPresent(campaign.formationIds(), level, campaign.objective(), 64);
                boolean defenderPresent = campaign.targetFormationId() != null
                        ? formationMembersPresent(List.of(campaign.targetFormationId()), level,
                                campaign.objective(), 64)
                        : enemyFormationPresent(campaign.defenderFaction(), level, campaign.objective(), 64);
                if (campaign.status() == CampaignRecord.CampaignStatus.MARCHING) {
                    if (!attackerPresent) {
                        if (campaign.retryAfterTick() == 0L) {
                            updateCampaignState(campaign, CampaignRecord.CampaignStatus.MARCHING, now,
                                    campaign.attempt(), now + MARCH_NO_PROGRESS_TIMEOUT_TICKS,
                                    "marching toward " + target.name() + "; deadline "
                                            + (now + MARCH_NO_PROGRESS_TIMEOUT_TICKS));
                        } else if (now >= campaign.retryAfterTick()) {
                            int attempts = campaign.attempt() + 1;
                            if (attempts >= MAX_MARCH_ATTEMPTS) {
                                failCampaign(campaign, now, "STRATEGIC_DEFEAT",
                                        "navigation failed: no progress after " + attempts
                                                + " attempt(s); campaign terminated safely");
                            } else {
                                updateCampaignState(campaign, CampaignRecord.CampaignStatus.MARCHING, now,
                                        attempts, now + MARCH_NO_PROGRESS_TIMEOUT_TICKS,
                                        "navigation no progress; retry " + attempts + "/"
                                                + MAX_MARCH_ATTEMPTS + " toward " + target.name());
                            }
                        }
                        continue;
                    }
                    updateCampaignState(campaign, CampaignRecord.CampaignStatus.ENGAGING, now, 0, 0L,
                            defenderPresent ? "engaging at " + target.name()
                                    : "attacker at objective; no opposing formation detected");
                    campaign = data.campaign(campaign.id()).orElse(campaign);
                    ensureBattle(campaign, now);
                }
                BattleRecord battle = battleFor(campaign);
                if (battle == null) {
                    ensureBattle(campaign, now);
                    battle = battleFor(campaign);
                }
                int attackerLiving = livingFormationMembers(campaign.formationIds());
                int defenderLiving = campaign.targetFormationId() == null ? 0
                        : livingFormationMembers(List.of(campaign.targetFormationId()));
                long evidence = battleEvidence(campaign, battle);
                if (battle != null && battle.status() == BattleRecord.BattleStatus.ACTIVE) {
                    boolean attackerWon = campaign.targetFormationId() != null && defenderLiving == 0
                            && attackerLiving > 0 && evidence > 0;
                    boolean defenderWon = attackerLiving == 0 && defenderLiving > 0 && evidence > 0;
                    if (attackerWon) {
                        resolveBattle(battle, BattleRecord.BattleStatus.RESOLVED, "ATTACKER_VICTORY",
                                "defending formation eliminated with " + evidence + " combat event(s)", now);
                        updateCampaignProgress(campaign, 0L, now,
                                "battle won; beginning occupation of " + target.name());
                        campaign = data.campaign(campaign.id()).orElse(campaign);
                        battle = battleFor(campaign);
                    } else if (defenderWon) {
                        resolveBattle(battle, BattleRecord.BattleStatus.RESOLVED, "DEFENDER_VICTORY",
                                "attacking formation eliminated with " + evidence + " combat event(s)", now);
                        failCampaign(campaign, now, "STRATEGIC_DEFEAT",
                                "attacking formation eliminated in battle");
                        continue;
                    } else if (attackerLiving == 0 && defenderLiving == 0 && evidence > 0) {
                        resolveBattle(battle, BattleRecord.BattleStatus.RESOLVED, "INCONCLUSIVE",
                                "both formations eliminated", now);
                        failCampaign(campaign, now, "STRATEGIC_DEFEAT",
                                "inconclusive battle: both formations eliminated");
                        continue;
                    } else if (defenderLiving == 0 && evidence == 0) {
                        // Empty/no-combat encounter: keep battle active and never fabricate victory.
                        if (campaign.status() != CampaignRecord.CampaignStatus.ENGAGING) {
                            updateCampaign(campaign, CampaignRecord.CampaignStatus.ENGAGING, now,
                                    "no combat evidence; encounter inconclusive");
                        }
                        continue;
                    }
                }
                if (campaign.status() == CampaignRecord.CampaignStatus.SECURING) {
                    if (!attackerPresent) {
                        updateCampaign(campaign, CampaignRecord.CampaignStatus.PAUSED, now,
                                "no loaded attacking formation members during occupation; paused");
                        continue;
                    }
                    if (defenderLiving > 0) {
                        updateCampaignProgress(campaign, 0L, now,
                                "defenders returned; occupation reset");
                        continue;
                    }
                    boolean attackerWonBattle = battle != null && battle.status() == BattleRecord.BattleStatus.RESOLVED
                            && "ATTACKER_VICTORY".equals(battle.outcome());
                    if (!attackerWonBattle) {
                        updateCampaign(campaign, CampaignRecord.CampaignStatus.ENGAGING, now,
                                "occupation requires verified battle victory");
                        continue;
                    }
                    long progress = campaign.occupationProgressTicks() + 20L;
                    if (progress >= campaign.occupationRequiredTicks()) {
                        boolean[] captured = {false};
                        try {
                            SettlementService service = SettlementService.current().orElse(null);
                            if (service != null) {
                                service.capture(campaign.targetSettlementId(),
                                        campaign.attackerFaction().toString(), now);
                                captured[0] = true;
                            } else {
                                throw new SettlementDataException("settlement service unavailable");
                            }
                        } catch (SettlementDataException | RuntimeException e) {
                            updateCampaign(campaign, CampaignRecord.CampaignStatus.PAUSED, now,
                                    "capture failed: " + e.getMessage());
                            captured[0] = false;
                        }
                        if (captured[0]) {
                            settlementsCaptured++;
                            updateCampaign(campaign, CampaignRecord.CampaignStatus.COMPLETED, now,
                                    "settlement captured: " + target.name());
                            for (BattleRecord b : new ArrayList<>(data.battles())) {
                                if (campaign.id().equals(b.campaignId())
                                        && b.status() == BattleRecord.BattleStatus.ACTIVE) {
                                    resolveBattle(b, BattleRecord.BattleStatus.RESOLVED,
                                            "OBJECTIVES_COMPLETED", "settlement captured", now);
                                }
                            }
                            for (UUID formationId : campaign.formationIds()) {
                                data.militaryFormation(formationId).ifPresent(formation ->
                                        disband(formation, now, "campaign completed"));
                            }
                            if (campaign.targetFormationId() != null) {
                                data.militaryFormation(campaign.targetFormationId()).ifPresent(formation ->
                                        disband(formation, now, "campaign completed"));
                            }
                        }
                    } else {
                        updateCampaignProgress(campaign, progress, now,
                                "securing " + target.name() + " (" + progress + "/"
                                        + campaign.occupationRequiredTicks() + ")");
                    }
                }
            }
        }
    }

    private BattleRecord battleFor(CampaignRecord campaign) {
        if (campaign == null) return null;
        for (BattleRecord battle : data.battles()) {
            if (campaign.id().equals(battle.campaignId())) return battle;
        }
        return null;
    }

    private void resolveBattle(BattleRecord battle, BattleRecord.BattleStatus status, String outcome,
            String message, long now) {
        if (battle == null) return;
        try {
            data.updateBattle(new BattleRecord(battle.id(), battle.campaignId(), battle.attackerFaction(),
                    battle.defenderFaction(), status, battle.dimension(), battle.center(), battle.radius(),
                    battle.formationIds(), battle.forwardHeadquartersId(), battle.startTick(), now,
                    now, outcome, message));
        } catch (SettlementDataException ignored) {
        }
    }

    private int livingFormationMembers(List<UUID> formationIds) {
        if (formationIds == null || formationIds.isEmpty()) return 0;
        int living = 0;
        for (UUID formationId : formationIds) {
            MilitaryFormationRecord formation = data.militaryFormation(formationId).orElse(null);
            if (formation == null) continue;
            if (formation.status() == MilitaryFormationRecord.FormationStatus.DISBANDED
                    || formation.status() == MilitaryFormationRecord.FormationStatus.DESTROYED) continue;
            for (MilitaryFormationRecord.FormationMember member : formation.members()) {
                NpcRecord npc = data.npc(member.npcId()).orElse(null);
                if (npc != null && npc.isAlive()) living++;
            }
        }
        return living;
    }

    private long battleEvidence(CampaignRecord campaign, BattleRecord battle) {
        if (campaign == null || battle == null) return 0L;
        String attacker = campaign.attackerFaction().toString();
        String defender = campaign.defenderFaction().toString();
        java.util.Set<UUID> participants = new java.util.HashSet<>();
        for (UUID formationId : campaign.formationIds()) {
            data.militaryFormation(formationId).ifPresent(f -> {
                for (MilitaryFormationRecord.FormationMember member : f.members()) {
                    data.npc(member.npcId()).ifPresent(n -> {
                        if (n.entityUuid() != null) participants.add(n.entityUuid());
                    });
                }
            });
        }
        if (campaign.targetFormationId() != null) {
            data.militaryFormation(campaign.targetFormationId()).ifPresent(f -> {
                for (MilitaryFormationRecord.FormationMember member : f.members()) {
                    data.npc(member.npcId()).ifPresent(n -> {
                        if (n.entityUuid() != null) participants.add(n.entityUuid());
                    });
                }
            });
        }
        // Evidence must be attributable to a concrete participant entity of this campaign/battle.
        if (participants.isEmpty()) return 0L;
        long count = 0L;
        for (FactionEngagementRecord e : data.factionEngagements()) {
            if (e.tick() < campaign.createdTick()) continue;
            if ("AMMO_CONSUMED".equals(e.type())) continue;
            boolean involvesParticipant = (e.actorEntityId() != null && participants.contains(e.actorEntityId()))
                    || (e.targetEntityId() != null && participants.contains(e.targetEntityId()));
            if (!involvesParticipant) continue;
            if (isAttributedCrossFactionCombat(e, attacker, defender)) count++;
        }
        return count;
    }

    /** Only cross-faction attributed combat counts; unattributed deaths never prove a battle. */
    static boolean isAttributedCrossFactionCombat(FactionEngagementRecord e, String attacker, String defender) {
        if (e == null || attacker == null || defender == null) return false;
        if ("AMMO_CONSUMED".equals(e.type())) return false;
        return (attacker.equals(e.actorBloc()) && defender.equals(e.targetBloc()))
                || (defender.equals(e.actorBloc()) && attacker.equals(e.targetBloc()));
    }

    private void failCampaign(CampaignRecord campaign, long now, String outcome, String message) {
        if (campaign == null) return;
        try {
            data.updateCampaign(new CampaignRecord(campaign.id(), campaign.warId(),
                    campaign.attackerFaction(), campaign.defenderFaction(), campaign.type(),
                    CampaignRecord.CampaignStatus.FAILED, campaign.targetSettlementId(),
                    campaign.targetOutpostId(), campaign.targetFormationId(), campaign.dimension(),
                    campaign.objective(), campaign.formationIds(), campaign.attempt(),
                    campaign.retryAfterTick(), campaign.occupationProgressTicks(),
                    campaign.occupationRequiredTicks(), campaign.createdTick(), now, now, outcome, message));
        } catch (SettlementDataException ignored) {
        }
        for (UUID formationId : campaign.formationIds()) {
            data.militaryFormation(formationId).ifPresent(f -> disband(f, now, "campaign failed"));
        }
        if (campaign.targetFormationId() != null) {
            data.militaryFormation(campaign.targetFormationId()).ifPresent(f -> disband(f, now, "campaign failed"));
        }
    }

    private void ensureBattle(CampaignRecord campaign, long now) {
        if (campaign == null) return;
        boolean exists = data.battles().stream().anyMatch(b -> campaign.id().equals(b.campaignId()));
        if (exists) return;
        try {
            data.addBattle(new BattleRecord(UUID.randomUUID(), campaign.id(), campaign.attackerFaction(),
                    campaign.defenderFaction(), BattleRecord.BattleStatus.ACTIVE, campaign.dimension(),
                    campaign.objective(), BATTLE_RADIUS, campaign.formationIds(), null, now, now, 0L, "",
                    "engagement started"));
        } catch (SettlementDataException ignored) {
        }
    }

    private void cleanupTerminalRecords(long now) {
        int removed = 0;
        // Only prune terminal records that are no longer required for active campaign outcome evidence.
        for (MilitaryFormationRecord formation : new ArrayList<>(data.militaryFormations())) {
            if (removed >= 8) break;
            if (formation.status() != MilitaryFormationRecord.FormationStatus.DISBANDED
                    && formation.status() != MilitaryFormationRecord.FormationStatus.DESTROYED) continue;
            if (formationReferencedByActiveCampaign(formation.id())) continue;
            try {
                data.removeMilitaryFormation(formation.id());
                removed++;
            } catch (SettlementDataException ignored) {
            }
        }
        removed = 0;
        for (BattleRecord battle : new ArrayList<>(data.battles())) {
            if (removed >= 8) break;
            if (battle.status() != BattleRecord.BattleStatus.RESOLVED
                    && battle.status() != BattleRecord.BattleStatus.CANCELLED) continue;
            CampaignRecord campaign = battle.campaignId() == null ? null
                    : data.campaign(battle.campaignId()).orElse(null);
            if (campaign != null && !campaignTerminal(campaign.status())) continue;
            WarRecord war = campaign == null ? null : data.war(campaign.warId()).orElse(null);
            if (war != null && war.status() != WarRecord.WarStatus.ENDED) continue;
            try {
                data.removeBattle(battle.id());
                removed++;
            } catch (SettlementDataException ignored) {
            }
        }
        removed = 0;
        for (CampaignRecord campaign : new ArrayList<>(data.campaigns())) {
            if (removed >= 8) break;
            if (!campaignTerminal(campaign.status())) continue;
            WarRecord war = data.war(campaign.warId()).orElse(null);
            if (war != null && war.status() != WarRecord.WarStatus.ENDED) continue;
            try {
                data.removeCampaign(campaign.id());
                removed++;
            } catch (SettlementDataException ignored) {
            }
        }
        removed = 0;
        for (WarRecord war : new ArrayList<>(data.wars())) {
            if (removed >= 8) break;
            if (war.status() != WarRecord.WarStatus.ENDED) continue;
            boolean campaignsTerminal = war.campaignIds().stream()
                    .map(data::campaign).flatMap(Optional::stream)
                    .allMatch(c -> campaignTerminal(c.status()));
            if (!campaignsTerminal) continue;
            try {
                data.removeWar(war.id());
                removed++;
            } catch (SettlementDataException ignored) {
            }
        }
    }

    private static boolean campaignTerminal(CampaignRecord.CampaignStatus status) {
        return status == CampaignRecord.CampaignStatus.COMPLETED
                || status == CampaignRecord.CampaignStatus.FAILED
                || status == CampaignRecord.CampaignStatus.CANCELLED;
    }

    private boolean formationReferencedByActiveCampaign(UUID formationId) {
        for (CampaignRecord campaign : data.campaigns()) {
            if (campaignTerminal(campaign.status())) continue;
            if (campaign.formationIds().contains(formationId)
                    || formationId.equals(campaign.targetFormationId())) return true;
        }
        return false;
    }

    private boolean formationMissingFromCampaign(CampaignRecord campaign) {
        if (campaign.formationIds().isEmpty()) return true;
        for (UUID id : campaign.formationIds()) {
            if (data.militaryFormation(id).isEmpty()) return true;
        }
        return false;
    }

    private void updateCampaign(CampaignRecord campaign, CampaignRecord.CampaignStatus status, long now,
            String message) {
        updateCampaignState(campaign, status, now, campaign.attempt(), campaign.retryAfterTick(), message);
    }

    private void updateCampaignState(CampaignRecord campaign, CampaignRecord.CampaignStatus status, long now,
            int attempt, long retryAfterTick, String message) {
        try {
            data.updateCampaign(new CampaignRecord(campaign.id(), campaign.warId(),
                    campaign.attackerFaction(), campaign.defenderFaction(), campaign.type(), status,
                    campaign.targetSettlementId(), campaign.targetOutpostId(), campaign.targetFormationId(),
                    campaign.dimension(), campaign.objective(), campaign.formationIds(), Math.max(0, attempt),
                    Math.max(0L, retryAfterTick), campaign.occupationProgressTicks(),
                    campaign.occupationRequiredTicks(), campaign.createdTick(), now,
                    campaign.completedTick(), campaign.outcome(), message));
        } catch (SettlementDataException ignored) {
        }
    }

    private void updateCampaignProgress(CampaignRecord campaign, long progress, long now, String message) {
        try {
            data.updateCampaign(new CampaignRecord(campaign.id(), campaign.warId(),
                    campaign.attackerFaction(), campaign.defenderFaction(), campaign.type(),
                    CampaignRecord.CampaignStatus.SECURING, campaign.targetSettlementId(),
                    campaign.targetOutpostId(), campaign.targetFormationId(), campaign.dimension(),
                    campaign.objective(), campaign.formationIds(), campaign.attempt(),
                    campaign.retryAfterTick(), progress, campaign.occupationRequiredTicks(),
                    campaign.createdTick(), now, campaign.completedTick(), campaign.outcome(), message));
        } catch (SettlementDataException ignored) {
        }
    }

    private void reconcileFormationCasualties(long now) {
        for (MilitaryFormationRecord formation : new ArrayList<>(data.militaryFormations())) {
            if (formation.status() == MilitaryFormationRecord.FormationStatus.DISBANDED
                    || formation.status() == MilitaryFormationRecord.FormationStatus.DESTROYED) {
                continue;
            }
            boolean changed = false;
            List<MilitaryFormationRecord.FormationMember> remaining = new ArrayList<>();
            int casualties = formation.casualties();
            for (MilitaryFormationRecord.FormationMember member : formation.members()) {
                NpcRecord npc = data.npc(member.npcId()).orElse(null);
                if (npc == null || !npc.isAlive()) {
                    casualties++;
                    changed = true;
                    dismountNpcRecord(npc);
                } else {
                    remaining.add(member);
                }
            }
            int lostVehicles = formation.lostVehicles();
            List<UUID> remainingVehicles = new ArrayList<>();
            for (UUID vehicleId : formation.vehicleIds()) {
                MilitaryVehicleRecord vehicle = data.militaryVehicle(vehicleId).orElse(null);
                if (vehicle == null || vehicle.status() == MilitaryVehicleRecord.Status.DEAD
                        || vehicle.status() == MilitaryVehicleRecord.Status.DECOMMISSIONED) {
                    lostVehicles++;
                    changed = true;
                    releaseDeadVehicleControls(formation, vehicle);
                } else {
                    remainingVehicles.add(vehicleId);
                }
            }
            List<UUID> remainingArtillery = new ArrayList<>();
            for (UUID artilleryId : formation.artilleryIds()) {
                MilitaryVehicleRecord vehicle = data.militaryVehicle(artilleryId).orElse(null);
                if (vehicle == null || vehicle.status() == MilitaryVehicleRecord.Status.DEAD
                        || vehicle.status() == MilitaryVehicleRecord.Status.DECOMMISSIONED) {
                    lostVehicles++;
                    changed = true;
                    releaseDeadVehicleControls(formation, vehicle);
                } else {
                    remainingArtillery.add(artilleryId);
                }
            }
            if (!changed) continue;
            MilitaryFormationRecord.FormationStatus next = remaining.isEmpty() && remainingVehicles.isEmpty()
                    && remainingArtillery.isEmpty()
                    ? MilitaryFormationRecord.FormationStatus.DESTROYED
                    : formation.status();
            try {
                data.updateMilitaryFormation(new MilitaryFormationRecord(formation.id(), formation.factionId(),
                        formation.homeSettlementId(), formation.type(), next, remaining, remainingVehicles,
                        remainingArtillery, formation.currentCommand(), formation.currentCampaignId(),
                        formation.targetSettlementId(), formation.targetPosition(), casualties,
                        lostVehicles, formation.createdTick(), Math.max(now, formation.updatedTick()),
                        "casualties reconciled"));
            } catch (SettlementDataException ignored) {
            }
        }
    }

    private void dismountNpcRecord(NpcRecord npc) {
        if (npc == null || npc.entityUuid() == null || server == null) return;
        ServerLevel level = server.getLevel(npc.dimension());
        if (level == null || !level.isLoaded(npc.homePosition())) return;
        Entity entity = level.getEntity(npc.entityUuid());
        if (entity instanceof NpcEntity npcEntity && npcEntity.getVehicle() != null) {
            managedVehicleGunners.remove(npcEntity.getUUID());
            managedGunnerVehicles.remove(npcEntity.getUUID());
            authorizedVehicleGunnerTargets.remove(npcEntity.getUUID());
            npcEntity.setTarget(null);
            zeroVehicleInputs(npcEntity.getVehicle());
            npcEntity.stopRiding();
        }
    }

    private void releaseDeadVehicleControls(MilitaryFormationRecord formation, MilitaryVehicleRecord vehicle) {
        if (vehicle == null || server == null) return;
        ServerLevel level = server.getLevel(vehicle.dimension());
        Entity entity = level != null && level.isLoaded(vehicle.position())
                ? level.getEntity(vehicle.entityId()) : null;
        SuperbWarfareAdapter adapter = MilitarySupportService.current()
                .map(MilitarySupportService::adapter).orElse(null);
        clearGunnerTarget(vehicle.id(), adapter);
        if (entity != null && !entity.isRemoved()) {
            releaseVehicleControls(formation, level, entity);
            pendingDeadVehicleCleanups.remove(vehicle.id());
        } else {
            // Vehicle chunk unloaded or entity gone: retry cleanup when the area becomes available.
            pendingDeadVehicleCleanups.putIfAbsent(vehicle.id(),
                    formation == null ? new UUID(0L, 0L) : formation.id());
        }
    }

    /** Bounded retry of dead-vehicle driver cleanup; also scans persisted dead/decommissioned records so
     *  cleanup still happens after the formation reference was removed or the server restarted. */
    private void cleanupPendingDeadVehicleControls() {
        if (server == null) return;
        if (pendingDeadVehicleCleanups.isEmpty() && data.militaryVehicles().isEmpty()) return;
        for (MilitaryVehicleRecord vehicle : data.militaryVehicles()) {
            boolean dead = vehicle.status() == MilitaryVehicleRecord.Status.DEAD
                    || vehicle.status() == MilitaryVehicleRecord.Status.DECOMMISSIONED;
            if (!dead && !pendingDeadVehicleCleanups.containsKey(vehicle.id())) continue;
            ServerLevel level = server.getLevel(vehicle.dimension());
            if (level == null || !level.isLoaded(vehicle.position())) continue;
            Entity entity = level.getEntity(vehicle.entityId());
            if (entity != null && !entity.isRemoved()) {
                UUID formationId = pendingDeadVehicleCleanups.get(vehicle.id());
                MilitaryFormationRecord formation = formationId == null ? null
                        : data.militaryFormation(formationId).orElse(null);
                if (formation == null) formation = formationContainingVehicle(vehicle.id());
                releaseVehicleControls(formation, level, entity);
            }
            clearGunnerTarget(vehicle.id(),
                    MilitarySupportService.current().map(MilitarySupportService::adapter).orElse(null));
            pendingDeadVehicleCleanups.remove(vehicle.id());
        }
    }

    private MilitaryFormationRecord formationContainingVehicle(UUID vehicleId) {
        if (vehicleId == null) return null;
        for (MilitaryFormationRecord f : data.militaryFormations()) {
            if (f.vehicleIds().contains(vehicleId) || f.artilleryIds().contains(vehicleId)) return f;
        }
        return null;
    }

    /** Tri-state visual visibility: unavailable (unloaded world data) is never reported as blocked or clear. */
    public enum LineOfSight { VISIBLE, BLOCKED, UNAVAILABLE }

    public static LineOfSight visibilityOf(Entity observer, Entity target) {
        if (observer == null || target == null || observer.level() != target.level()) return LineOfSight.UNAVAILABLE;
        if (!observer.level().isLoaded(observer.blockPosition()) || !observer.level().isLoaded(target.blockPosition())) {
            return LineOfSight.UNAVAILABLE;
        }
        Vec3 start = observer.getEyePosition();
        if (start == null) start = observer.position().add(0.0D, observer.getEyeHeight(), 0.0D);
        Vec3 center = target.position().add(0.0D, Math.max(0.1D, target.getBbHeight() * 0.5D), 0.0D);
        Vec3 head = target.getEyePosition() == null ? center : target.getEyePosition();
        Vec3[] samples = new Vec3[] {head, center};
        boolean blocked = false;
        for (Vec3 sample : samples) {
            if (!chunksLoadedForLine(observer.level(), start, sample)) return LineOfSight.UNAVAILABLE;
            // Closed doors block sight explicitly: the upper half of a door has no collision box,
            // so collider-only clipping would otherwise see through closed doors at head height.
            if (closedDoorBlocksLine(observer.level(), start, sample)) {
                blocked = true;
                continue;
            }
            ClipContext clip = new ClipContext(start, sample, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, observer);
            if (observer.level().clip(clip).getType() == HitResult.Type.MISS) return LineOfSight.VISIBLE;
            blocked = true;
        }
        return blocked ? LineOfSight.BLOCKED : LineOfSight.UNAVAILABLE;
    }

    /** Exact voxel traversal (Amanatides-Woo) so closed doors can never be skipped by coarse stepping. */
    private static boolean closedDoorBlocksLine(net.minecraft.world.level.Level level, Vec3 start, Vec3 end) {
        double dx = end.x - start.x;
        double dy = end.y - start.y;
        double dz = end.z - start.z;
        int x = (int) Math.floor(start.x);
        int y = (int) Math.floor(start.y);
        int z = (int) Math.floor(start.z);
        int endX = (int) Math.floor(end.x);
        int endY = (int) Math.floor(end.y);
        int endZ = (int) Math.floor(end.z);
        int stepX = dx > 0.0D ? 1 : (dx < 0.0D ? -1 : 0);
        int stepY = dy > 0.0D ? 1 : (dy < 0.0D ? -1 : 0);
        int stepZ = dz > 0.0D ? 1 : (dz < 0.0D ? -1 : 0);
        double tDeltaX = dx == 0.0D ? Double.MAX_VALUE : Math.abs(1.0D / dx);
        double tDeltaY = dy == 0.0D ? Double.MAX_VALUE : Math.abs(1.0D / dy);
        double tDeltaZ = dz == 0.0D ? Double.MAX_VALUE : Math.abs(1.0D / dz);
        double tMaxX = dx == 0.0D ? Double.MAX_VALUE
                : (stepX > 0 ? (x + 1 - start.x) : (start.x - x)) * tDeltaX;
        double tMaxY = dy == 0.0D ? Double.MAX_VALUE
                : (stepY > 0 ? (y + 1 - start.y) : (start.y - y)) * tDeltaY;
        double tMaxZ = dz == 0.0D ? Double.MAX_VALUE
                : (stepZ > 0 ? (z + 1 - start.z) : (start.z - z)) * tDeltaZ;
        int guard = Math.abs(endX - x) + Math.abs(endY - y) + Math.abs(endZ - z) + 4;
        boolean first = true;
        while (guard-- > 0) {
            if (!first) {
                var state = level.getBlockState(new net.minecraft.core.BlockPos(x, y, z));
                if (state.getBlock() instanceof net.minecraft.world.level.block.DoorBlock
                        && !state.getValue(net.minecraft.world.level.block.DoorBlock.OPEN)) {
                    return true;
                }
            }
            first = false;
            if (x == endX && y == endY && z == endZ) break;
            if (tMaxX <= tMaxY && tMaxX <= tMaxZ) {
                x += stepX;
                tMaxX += tDeltaX;
            } else if (tMaxY <= tMaxZ) {
                y += stepY;
                tMaxY += tDeltaY;
            } else {
                z += stepZ;
                tMaxZ += tDeltaZ;
            }
        }
        return false;
    }

    /** Server-authoritative visual check: eye ray to head and torso/center, collider blocks only. */
    public static boolean hasVisualLineOfSight(Entity observer, Entity target) {
        return visibilityOf(observer, target) == LineOfSight.VISIBLE;
    }

    /** Exact 2D chunk-grid traversal: every chunk crossed by the ray must already be loaded. */
    private static boolean chunksLoadedForLine(net.minecraft.world.level.Level level, Vec3 start, Vec3 end) {
        if (level == null || start == null || end == null) return false;
        int y = (int) Math.floor(start.y);
        double sx = start.x / 16.0D;
        double sz = start.z / 16.0D;
        double ex = end.x / 16.0D;
        double ez = end.z / 16.0D;
        int cx = (int) Math.floor(sx);
        int cz = (int) Math.floor(sz);
        int tx = (int) Math.floor(ex);
        int tz = (int) Math.floor(ez);
        if (!chunkLoaded(level, cx, cz, y)) return false;
        double dx = ex - sx;
        double dz = ez - sz;
        int stepX = dx > 0.0D ? 1 : (dx < 0.0D ? -1 : 0);
        int stepZ = dz > 0.0D ? 1 : (dz < 0.0D ? -1 : 0);
        double tDeltaX = dx == 0.0D ? Double.MAX_VALUE : Math.abs(1.0D / dx);
        double tDeltaZ = dz == 0.0D ? Double.MAX_VALUE : Math.abs(1.0D / dz);
        double tMaxX = dx == 0.0D ? Double.MAX_VALUE
                : (stepX > 0 ? (cx + 1 - sx) : (sx - cx)) * tDeltaX;
        double tMaxZ = dz == 0.0D ? Double.MAX_VALUE
                : (stepZ > 0 ? (cz + 1 - sz) : (sz - cz)) * tDeltaZ;
        int guard = Math.abs(tx - cx) + Math.abs(tz - cz) + 4;
        while ((cx != tx || cz != tz) && guard-- > 0) {
            if (tMaxX <= tMaxZ) {
                cx += stepX;
                tMaxX += tDeltaX;
            } else {
                cz += stepZ;
                tMaxZ += tDeltaZ;
            }
            if (!chunkLoaded(level, cx, cz, y)) return false;
        }
        return chunkLoaded(level, cx, cz, y);
    }

    private static boolean chunkLoaded(net.minecraft.world.level.Level level, int chunkX, int chunkZ, int y) {
        return level.isLoaded(new net.minecraft.core.BlockPos(chunkX << 4, y, chunkZ << 4));
    }

    public long battleEvidenceCount(CampaignRecord campaign, BattleRecord battle) {
        return battleEvidence(campaign, battle);
    }

    /** True only when every chunk crossed by the visibility ray is loaded; no force-loading. */
    public static boolean lineOfSightDataAvailable(net.minecraft.world.level.Level level, Vec3 start, Vec3 end) {
        return chunksLoadedForLine(level, start, end);
    }

    public static boolean withinDetectionRadiusAndVisible(Entity observer, Entity target, double radius) {
        if (observer == null || target == null || observer == target || !observer.isAlive() || !target.isAlive()) return false;
        double r2 = radius * radius;
        if (observer.distanceToSqr(target) > r2) return false;
        return hasVisualLineOfSight(observer, target);
    }

    private boolean formationActive(MilitaryFormationRecord formation) {
        return formation.status() != MilitaryFormationRecord.FormationStatus.DISBANDED
                && formation.status() != MilitaryFormationRecord.FormationStatus.DESTROYED;
    }

    public Optional<MilitaryFormationRecord> formationForNpc(UUID npcId) {
        if (npcId == null) return Optional.empty();
        for (MilitaryFormationRecord formation : data.militaryFormations()) {
            if (!formationActive(formation)) continue;
            for (MilitaryFormationRecord.FormationMember member : formation.members()) {
                if (npcId.equals(member.npcId())) return Optional.of(formation);
            }
        }
        return Optional.empty();
    }

    public List<FormationContact> contactsForFormation(UUID formationId) {
        Map<UUID, FormationContact> map = formationId == null ? null : formationContacts.get(formationId);
        if (map == null || map.isEmpty()) return List.of();
        long now = now();
        List<FormationContact> live = new ArrayList<>();
        for (FormationContact c : map.values()) {
            if (now - c.updatedTick() <= CONTACT_TTL_TICKS) live.add(c);
        }
        return List.copyOf(live);
    }

    public Optional<FormationContact> contactForNpc(NpcEntity npc) {
        if (npc == null || npc.getNpcId() == null) return Optional.empty();
        MilitaryFormationRecord formation = formationForNpc(npc.getNpcId()).orElse(null);
        if (formation == null) return Optional.empty();
        return selectContact(formation.id(), npc);
    }

    private boolean contactTargetValid(FormationContact c, NpcEntity observer, MilitaryFormationRecord formation) {
        if (c == null || server == null) return false;
        for (ServerLevel level : server.getAllLevels()) {
            Entity entity = level.getEntity(c.targetEntityId());
            if (entity != null) {
                if (!(entity instanceof LivingEntity living) || !living.isAlive()) return false;
                if (observer != null) return FactionCombatRuntime.isValidNpcTarget(observer, living);
                if (formation != null && entity instanceof NpcEntity other) {
                    String otherBloc = FactionCombatRuntime.blocOf(other);
                    return otherBloc != null && !formation.factionId().toString().equals(otherBloc)
                            && FactionDiplomacy.isHostile(data, formation.factionId().toString(), otherBloc);
                }
                return true;
            }
        }
        return false;
    }

    private boolean contactTargetValid(FormationContact c, NpcEntity observer) {
        return contactTargetValid(c, observer, null);
    }

    /**
     * Deterministic contact priority: live/valid target first, then most recently refreshed, then
     * lowest target UUID. Expired contacts are never returned; ties never depend on map order.
     */
    private Optional<FormationContact> selectContact(UUID formationId, NpcEntity observer) {
        Map<UUID, FormationContact> map = formationId == null ? null : formationContacts.get(formationId);
        if (map == null || map.isEmpty()) return Optional.empty();
        long now = now();
        FormationContact best = null;
        boolean bestValid = false;
        for (FormationContact c : map.values()) {
            if (now - c.updatedTick() > CONTACT_TTL_TICKS) continue;
            boolean valid = contactTargetValid(c, observer);
            if (best == null || compareContacts(c, valid, best, bestValid) < 0) {
                best = c;
                bestValid = valid;
            }
        }
        return Optional.ofNullable(best);
    }

    private static int compareContacts(FormationContact a, boolean aValid, FormationContact b, boolean bValid) {
        if (aValid != bValid) return aValid ? -1 : 1;
        int updated = Long.compare(b.updatedTick(), a.updatedTick());
        if (updated != 0) return updated;
        return a.targetEntityId().compareTo(b.targetEntityId());
    }

    public List<FormationContact> prioritizedContactsForFormation(UUID formationId) {
        Map<UUID, FormationContact> map = formationId == null ? null : formationContacts.get(formationId);
        if (map == null || map.isEmpty()) return List.of();
        MilitaryFormationRecord formation = formationId == null ? null
                : data.militaryFormation(formationId).orElse(null);
        long now = now();
        List<FormationContact> list = new ArrayList<>();
        Map<UUID, Boolean> valid = new java.util.HashMap<>();
        for (FormationContact c : map.values()) {
            if (now - c.updatedTick() > CONTACT_TTL_TICKS) continue;
            list.add(c);
            valid.put(c.targetEntityId(), contactTargetValid(c, null, formation));
        }
        list.sort((a, b) -> compareContacts(a, Boolean.TRUE.equals(valid.get(a.targetEntityId())),
                b, Boolean.TRUE.equals(valid.get(b.targetEntityId()))));
        return List.copyOf(list);
    }

    public void recordVisualContact(NpcEntity observer, LivingEntity target) {
        if (observer == null || target == null || observer.getNpcId() == null || !target.isAlive()) return;
        if (!FactionCombatRuntime.isValidNpcTarget(observer, target)) return;
        MilitaryFormationRecord formation = formationForNpc(observer.getNpcId()).orElse(null);
        if (formation == null) return;
        long now = now();
        Map<UUID, FormationContact> map = formationContacts.computeIfAbsent(formation.id(), id -> new java.util.TreeMap<>());
        UUID targetId = target.getUUID();
        FormationContact existing = map.get(targetId);
        if (existing == null && map.size() >= MAX_CONTACTS_PER_FORMATION) {
            // Drop expired contacts first; if still full, evict exactly the oldest (tie-break UUID).
            map.entrySet().removeIf(e -> now - e.getValue().updatedTick() > CONTACT_TTL_TICKS);
            if (map.size() >= MAX_CONTACTS_PER_FORMATION) {
                Map.Entry<UUID, FormationContact> oldest = null;
                for (Map.Entry<UUID, FormationContact> e : map.entrySet()) {
                    if (oldest == null || e.getValue().updatedTick() < oldest.getValue().updatedTick()
                            || (e.getValue().updatedTick() == oldest.getValue().updatedTick()
                                    && e.getKey().compareTo(oldest.getKey()) < 0)) {
                        oldest = e;
                    }
                }
                if (oldest != null) {
                    // If the incoming contact ties the oldest tick and has a lower UUID, it is the
                    // lower-priority entry itself; reject it instead of evicting a higher UUID.
                    if (oldest.getValue().updatedTick() == now && targetId.compareTo(oldest.getKey()) < 0) {
                        return;
                    }
                    map.remove(oldest.getKey());
                }
            }
        }
        if (existing == null && map.size() >= MAX_CONTACTS_PER_FORMATION) return;
        BlockPos pos = BlockPos.containing(target.getX(), target.getY(), target.getZ());
        if (existing == null) {
            map.put(targetId, new FormationContact(targetId, pos, observer.getUUID(), now, now));
        } else {
            map.put(targetId, new FormationContact(targetId, pos, existing.detectorEntityId(),
                    existing.detectedTick(), now));
        }
    }

    public enum VisibilityState { VISIBLE, NO_CONTACT, DEFERRED, UNAVAILABLE }

    public record VisibilityResult(VisibilityState state, LivingEntity target) {
        public static final VisibilityResult NONE = new VisibilityResult(VisibilityState.NO_CONTACT, null);
        public static final VisibilityResult DEFERRED_RESULT = new VisibilityResult(VisibilityState.DEFERRED, null);
        public static final VisibilityResult UNAVAILABLE_RESULT = new VisibilityResult(VisibilityState.UNAVAILABLE, null);

        public boolean visible() {
            return state == VisibilityState.VISIBLE && target != null;
        }

        public boolean deferred() {
            return state == VisibilityState.DEFERRED;
        }
    }

    /**
     * Single authoritative hostile-visibility scheduler. All visibility callers go through this
     * method. Work is deduplicated per observer per server tick (cache), capped by a global
     * per-tick scan budget, and deferred requests return DEFERRED rather than a false negative.
     * Unavailable world data (unloaded chunks) is reported as UNAVAILABLE/DEFERRED, never hidden.
     */
    public VisibilityResult scanForHostile(NpcEntity observer) {
        if (observer == null || observer.getNpcId() == null || !observer.isAlive()) {
            return VisibilityResult.UNAVAILABLE_RESULT;
        }
        if (!observer.level().isLoaded(observer.blockPosition())) return VisibilityResult.UNAVAILABLE_RESULT;
        long nowTick = now();
        if (visibilityCacheTick != nowTick) {
            visibilityCache.clear();
            nonNpcVisibilityCache.clear();
            visibilityScansThisTick = 0;
            visibilityDeferredThisTick = 0;
            visibilityQueuedThisTick = 0;
            visibilityCacheTick = nowTick;
        }
        visibilityQueuedThisTick++;
        UUID observerId = observer.getUUID();
        CachedVisibility cached = visibilityCache.get(observerId);
        if (cached != null) {
            visibilityCacheHitsTotal++;
            Entity resolved = (cached.targetId != null && observer.level() instanceof ServerLevel sl)
                    ? sl.getEntity(cached.targetId) : null;
            if (resolved instanceof LivingEntity living && living.isAlive()) {
                return new VisibilityResult(VisibilityState.VISIBLE, living);
            }
            return VisibilityResult.NONE;
        }
        if (visibilityScansThisTick >= visibilityScanBudgetPerTick) {
            visibilityDeferredThisTick++;
            visibilityDeferredTotal++;
            if (visibilityExhaustedCountedTick != nowTick) {
                visibilityExhaustedCountedTick = nowTick;
                visibilityBudgetExhaustedTicks++;
            }
            return VisibilityResult.DEFERRED_RESULT;
        }
        visibilityScansThisTick++;
        visibilityScansTotal++;
        List<NpcEntity> candidates = new ArrayList<>();
        boolean unavailable = false;
        for (NpcEntity c : observer.level().getEntitiesOfClass(NpcEntity.class,
                observer.getBoundingBox().inflate(DETECTION_RADIUS, DETECTION_RADIUS, DETECTION_RADIUS),
                c -> c != observer && c.isAlive() && FactionCombatRuntime.isValidNpcTarget(observer, c)
                        && observer.distanceToSqr(c) <= DETECTION_RADIUS * DETECTION_RADIUS)) {
            LineOfSight visibility = visibilityOf(observer, c);
            if (visibility == LineOfSight.VISIBLE) candidates.add(c);
            else if (visibility == LineOfSight.UNAVAILABLE) unavailable = true;
        }
        if (candidates.isEmpty()) {
            if (unavailable) return VisibilityResult.DEFERRED_RESULT;
            visibilityCache.put(observerId, new CachedVisibility(null, nowTick));
            return VisibilityResult.NONE;
        }
        candidates.sort((a, b) -> {
            int distance = Double.compare(observer.distanceToSqr(a), observer.distanceToSqr(b));
            return distance != 0 ? distance : a.getUUID().toString().compareTo(b.getUUID().toString());
        });
        NpcEntity target = candidates.getFirst();
        visibilityCache.put(observerId, new CachedVisibility(target.getUUID(), nowTick));
        recordVisualContact(observer, target);
        return new VisibilityResult(VisibilityState.VISIBLE, target);
    }

    /** Direct visible hostile within 50 blocks (LOS respected); records formation contact. */
    public Optional<LivingEntity> detectVisibleHostile(NpcEntity observer) {
        return Optional.ofNullable(scanForHostile(observer).target());
    }

    /**
     * Budgeted, cached acquisition of non-NPC threats (players, hostile mobs, hostile caravans)
     * for ArmoryService. Shares the same global per-tick budget and tri-state semantics as
     * scanForHostile; never performs an unbudgeted world scan.
     */
    public VisibilityResult scanForNonNpcThreat(NpcEntity observer,
            java.util.function.Predicate<LivingEntity> filter, double radius) {
        if (observer == null || observer.getNpcId() == null || !observer.isAlive() || filter == null) {
            return VisibilityResult.UNAVAILABLE_RESULT;
        }
        if (!observer.level().isLoaded(observer.blockPosition())) return VisibilityResult.UNAVAILABLE_RESULT;
        long nowTick = now();
        if (visibilityCacheTick != nowTick) {
            visibilityCache.clear();
            nonNpcVisibilityCache.clear();
            visibilityScansThisTick = 0;
            visibilityDeferredThisTick = 0;
            visibilityQueuedThisTick = 0;
            visibilityCacheTick = nowTick;
        }
        visibilityQueuedThisTick++;
        UUID observerId = observer.getUUID();
        CachedVisibility cached = nonNpcVisibilityCache.get(observerId);
        if (cached != null) {
            visibilityCacheHitsTotal++;
            Entity resolved = (cached.targetId != null && observer.level() instanceof ServerLevel sl)
                    ? sl.getEntity(cached.targetId) : null;
            if (resolved instanceof LivingEntity living && living.isAlive()) {
                return new VisibilityResult(VisibilityState.VISIBLE, living);
            }
            return VisibilityResult.NONE;
        }
        if (visibilityScansThisTick >= visibilityScanBudgetPerTick) {
            visibilityDeferredThisTick++;
            visibilityDeferredTotal++;
            if (visibilityExhaustedCountedTick != nowTick) {
                visibilityExhaustedCountedTick = nowTick;
                visibilityBudgetExhaustedTicks++;
            }
            return VisibilityResult.DEFERRED_RESULT;
        }
        visibilityScansThisTick++;
        visibilityScansTotal++;
        List<LivingEntity> candidates = new ArrayList<>();
        boolean unavailable = false;
        for (LivingEntity c : observer.level().getEntitiesOfClass(LivingEntity.class,
                observer.getBoundingBox().inflate(radius, Math.min(radius, 16.0D), radius),
                c -> c != observer && !(c instanceof NpcEntity) && c.isAlive()
                        && observer.distanceToSqr(c) <= radius * radius && filter.test(c))) {
            LineOfSight visibility = visibilityOf(observer, c);
            if (visibility == LineOfSight.VISIBLE) candidates.add(c);
            else if (visibility == LineOfSight.UNAVAILABLE) unavailable = true;
        }
        if (candidates.isEmpty()) {
            if (unavailable) return VisibilityResult.DEFERRED_RESULT;
            nonNpcVisibilityCache.put(observerId, new CachedVisibility(null, nowTick));
            return VisibilityResult.NONE;
        }
        candidates.sort((a, b) -> {
            int distance = Double.compare(observer.distanceToSqr(a), observer.distanceToSqr(b));
            return distance != 0 ? distance : a.getUUID().toString().compareTo(b.getUUID().toString());
        });
        LivingEntity target = candidates.getFirst();
        nonNpcVisibilityCache.put(observerId, new CachedVisibility(target.getUUID(), nowTick));
        return new VisibilityResult(VisibilityState.VISIBLE, target);
    }

    public record VisibilityDiagnostics(int budgetPerTick, int queuedThisTick, int scansThisTick,
            int deferredThisTick, int cacheHitsThisTick, long scansTotal, long cacheHitsTotal,
            long deferredTotal, long budgetExhaustedTicks, int cachedObservers) {
    }

    public VisibilityDiagnostics visibilityDiagnostics() {
        return new VisibilityDiagnostics(visibilityScanBudgetPerTick, visibilityQueuedThisTick,
                visibilityScansThisTick, visibilityDeferredThisTick,
                Math.max(0, visibilityQueuedThisTick - visibilityScansThisTick - visibilityDeferredThisTick),
                visibilityScansTotal, visibilityCacheHitsTotal, visibilityDeferredTotal,
                visibilityBudgetExhaustedTicks, visibilityCache.size());
    }

    private void updateFormationAwareness(long now) {
        formationContacts.entrySet().removeIf(entry -> data.militaryFormation(entry.getKey())
                .map(f -> !formationActive(f)).orElse(true));
        for (Map.Entry<UUID, Map<UUID, FormationContact>> entry : formationContacts.entrySet()) {
            entry.getValue().entrySet().removeIf(e -> now - e.getValue().updatedTick() > CONTACT_TTL_TICKS);
        }
        List<MilitaryFormationRecord> activeFormations = new ArrayList<>();
        for (MilitaryFormationRecord formation : data.militaryFormations()) {
            if (formationActive(formation)) activeFormations.add(formation);
        }
        if (activeFormations.isEmpty()) return;
        int start = Math.floorMod(awarenessFormationCursor, activeFormations.size());
        int processed = 0;
        int formationBudget = 64;
        for (int index = 0; index < activeFormations.size() && processed < formationBudget; index++) {
            MilitaryFormationRecord formation = activeFormations.get((start + index) % activeFormations.size());
            int memberBudget = 4;
            boolean deferred = false;
            for (MilitaryFormationRecord.FormationMember member : formation.members()) {
                if (memberBudget-- <= 0) break;
                NpcRecord npc = data.npc(member.npcId()).orElse(null);
                if (npc == null || !npc.isAlive() || npc.entityUuid() == null || server == null) continue;
                ServerLevel level = server.getLevel(npc.dimension());
                if (level == null || !level.isLoaded(npc.homePosition())) continue;
                Entity entity = level.getEntity(npc.entityUuid());
                if (!(entity instanceof NpcEntity observer) || !observer.isAlive()) continue;
                if (scanForHostile(observer).deferred()) {
                    deferred = true;
                    break;
                }
            }
            // Budget exhaustion retries the deferred formation first next pass, but if no formation
            // could be processed at all the cursor still rotates so no formation is permanently starved.
            if (deferred) break;
            processed++;
        }
        int advance = processed == 0 ? 1 : processed;
        awarenessFormationCursor = (start + advance) % activeFormations.size();
    }

    private static final class VehicleSteeringState {
        double lastX;
        double lastZ;
        int noProgressTicks;
        long blockedUntilTick;
    }

    private static final class CachedVisibility {
        final UUID targetId;
        final long tick;
        CachedVisibility(UUID targetId, long tick) { this.targetId = targetId; this.tick = tick; }
    }

    private void moveFormations(long now) {
        for (MilitaryFormationRecord formation : data.militaryFormations()) {
            if (formation.status() == MilitaryFormationRecord.FormationStatus.DISBANDED
                    || formation.status() == MilitaryFormationRecord.FormationStatus.DESTROYED) {
                continue;
            }
            CampaignRecord campaign = formation.currentCampaignId() == null ? null
                    : data.campaign(formation.currentCampaignId()).orElse(null);
            BlockPos target = campaign == null ? formation.targetPosition() : campaign.objective();
            if (target == null || target.equals(BlockPos.ZERO)) continue;
            ResourceKey<Level> formationDimension = formation.homeSettlementId() == null ? null
                    : data.get(formation.homeSettlementId()).map(SettlementRecord::dimension).orElse(null);
            ServerLevel formationLevel = server == null || formationDimension == null ? null
                    : server.getLevel(formationDimension);
            if (formationLevel == null || !formationLevel.isLoaded(target)) continue;
            int spawned = 0;
            for (MilitaryFormationRecord.FormationMember member : formation.members()) {
                NpcRecord npc = data.npc(member.npcId()).orElse(null);
                if (npc == null || !npc.isAlive() || npc.isTemporaryEscort()) continue;
                ServerLevel level = server == null ? null : server.getLevel(npc.dimension());
                if (level == null || !level.isLoaded(npc.homePosition())) continue;
                Entity entity = npc.entityUuid() == null ? null : level.getEntity(npc.entityUuid());
                if (!(entity instanceof NpcEntity) && npc.entityUuid() == null && spawned < 4) {
                    // Spawn unlinked resident only in an already loaded chunk; never force-load.
                    NpcService.current().ifPresent(service -> {
                        try {
                            service.spawn(server, member.npcId());
                        } catch (RuntimeException ignored) {
                        }
                    });
                    spawned++;
                    NpcRecord refreshed = data.npc(member.npcId()).orElse(null);
                    entity = refreshed == null || refreshed.entityUuid() == null ? null
                            : level.getEntity(refreshed.entityUuid());
                }
                if (entity instanceof NpcEntity npcEntity) {
                    // Mounted vehicle drivers are controlled by native SW vehicle inputs.
                    if (npcEntity.getVehicle() != null) continue;
                    // Active hostile target/combat AI owns movement; do not overwrite it.
                    if (npcEntity.getTarget() != null && npcEntity.getTarget().isAlive()) continue;
                    try {
                        npcEntity.getNavigation().moveTo(target.getX(), target.getY(), target.getZ(), 1.0D);
                    } catch (RuntimeException ignored) {
                    }
                }
            }
            for (UUID vehicleId : formation.vehicleIds()) {
                MilitaryVehicleRecord vehicle = data.militaryVehicle(vehicleId).orElse(null);
                if (vehicle == null) continue;
                ServerLevel level = server == null ? null : server.getLevel(vehicle.dimension());
                Entity vehicleEntity = level != null && level.isLoaded(vehicle.position())
                        ? level.getEntity(vehicle.entityId()) : null;
                if (vehicle.status() != MilitaryVehicleRecord.Status.ACTIVE) {
                    // Destroyed/decommissioned vehicles never retain a seated driver or control state.
                    releaseVehicleControls(formation, level, vehicleEntity);
                    continue;
                }
                if (level == null || !level.isLoaded(vehicle.position()) || !level.isLoaded(target)) continue;
                if (vehicleEntity == null || vehicleEntity.isRemoved()) continue;
                NpcEntity driver = findOrMountDriver(formation, level, vehicleEntity);
                if (driver == null || vehicleEntity.getFirstPassenger() != driver) continue;
                driveVehicleWithNativeInputs(vehicleEntity, target, now);
            }
        }
    }

    private static void zeroVehicleInputs(Entity vehicle) {
        if (vehicle == null) return;
        try {
            vehicle.getClass().getMethod("setForwardInputDown", boolean.class).invoke(vehicle, false);
            vehicle.getClass().getMethod("setBackInputDown", boolean.class).invoke(vehicle, false);
            vehicle.getClass().getMethod("setLeftInputDown", boolean.class).invoke(vehicle, false);
            vehicle.getClass().getMethod("setRightInputDown", boolean.class).invoke(vehicle, false);
            vehicle.getClass().getMethod("setSprintInputDown", boolean.class).invoke(vehicle, false);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
        }
    }

    private void clearVehicleGunnerEntityState(ServerLevel level, Entity vehicleEntity) {
        if (vehicleEntity == null) return;
        clearManagedGunnersForVehicle(level, vehicleEntity.getUUID());
        SuperbWarfareAdapter adapter = MilitarySupportService.current()
                .map(MilitarySupportService::adapter).orElse(null);
        if (adapter != null && level != null) {
            int seat = adapter.aiGunnerSeatIndex(level, vehicleEntity.getUUID());
            if (seat >= 0) adapter.setAiGunnerTarget(level, vehicleEntity.getUUID(), seat, null);
        }
    }

    private void releaseVehicleControls(MilitaryFormationRecord formation, ServerLevel level, Entity vehicleEntity) {
        if (vehicleEntity == null) return;
        clearVehicleGunnerEntityState(level, vehicleEntity);
        zeroVehicleInputs(vehicleEntity);
        if (level != null && formation != null) {
            for (MilitaryFormationRecord.FormationMember member : formation.members()) {
                NpcRecord npc = data.npc(member.npcId()).orElse(null);
                if (npc == null || npc.entityUuid() == null) continue;
                Entity npcEntity = level.getEntity(npc.entityUuid());
                if (npcEntity instanceof NpcEntity n && n.getVehicle() == vehicleEntity) {
                    denyGunnerFire(n);
                    n.stopRiding();
                }
            }
        }
        Entity first = vehicleEntity.getFirstPassenger();
        if (first instanceof NpcEntity seated) {
            boolean member = formation != null && seated.getNpcId() != null && formation.members().stream()
                    .anyMatch(m -> m.npcId().equals(seated.getNpcId()));
            if (!seated.isAlive() || seated.getNpcId() == null || !member) {
                seated.stopRiding();
            }
        }
    }

    private NpcEntity findOrMountDriver(MilitaryFormationRecord formation, ServerLevel level, Entity vehicleEntity) {
        // Dead or orphaned drivers are always dismounted before seat selection.
        Entity first = vehicleEntity.getFirstPassenger();
        if (first instanceof NpcEntity seated) {
            NpcRecord seatedRecord = seated.getNpcId() == null ? null : data.npc(seated.getNpcId()).orElse(null);
            boolean member = seated.getNpcId() != null && formation.members().stream()
                    .anyMatch(m -> m.npcId().equals(seated.getNpcId()));
            if (!seated.isAlive() || seatedRecord == null || !seatedRecord.isAlive() || !member) {
                zeroVehicleInputs(vehicleEntity);
                seated.stopRiding();
            }
        }
        NpcEntity candidate = null;
        for (MilitaryFormationRecord.FormationMember member : formation.members()) {
            NpcRecord npc = data.npc(member.npcId()).orElse(null);
            if (npc == null || !npc.isAlive() || npc.entityUuid() == null) continue;
            if (!npc.dimension().equals(level.dimension())) continue;
            Entity entity = level.getEntity(npc.entityUuid());
            if (!(entity instanceof NpcEntity npcEntity) || !npcEntity.isAlive()) continue;
            if (npcEntity.getVehicle() == vehicleEntity) {
                if (vehicleEntity.getFirstPassenger() == npcEntity) return npcEntity;
                try {
                    vehicleEntity.getClass().getMethod("changeSeat", Entity.class, int.class)
                            .invoke(vehicleEntity, npcEntity, 0);
                } catch (ReflectiveOperationException | RuntimeException ignored) {
                }
                if (vehicleEntity.getFirstPassenger() == npcEntity) return npcEntity;
                continue;
            }
            if (candidate == null && (npcEntity.getVehicle() == null || !npcEntity.getVehicle().isAlive())) {
                candidate = npcEntity;
            }
        }
        if (candidate == null) return null;
        if (candidate.getVehicle() != null) candidate.stopRiding();
        if (!candidate.startRiding(vehicleEntity, true)) return null;
        try {
            vehicleEntity.getClass().getMethod("changeSeat", Entity.class, int.class)
                    .invoke(vehicleEntity, candidate, 0);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // Seat 0 is normally assigned by startRiding; report failure via first-passenger check.
        }
        return vehicleEntity.getFirstPassenger() == candidate ? candidate : null;
    }

    /**
     * Native SW control: the real seated NPC is the controlling passenger; inputs are applied to
     * SW's vehicle input state and its own engine/physics perform movement. No delta/teleport.
     */
    private void driveVehicleWithNativeInputs(Entity vehicle, BlockPos target, long now) {
        if (vehicle == null) return;
        // Real NPC driver starts the native SW engine before throttle/steering inputs are applied.
        try {
            vehicle.getClass().getMethod("setEngineStart", boolean.class).invoke(vehicle, true);
            vehicle.getClass().getMethod("setEngineStartOver", boolean.class).invoke(vehicle, true);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
        }
        VehicleSteeringState state = vehicleSteeringStates.computeIfAbsent(vehicle.getUUID(), id -> new VehicleSteeringState());
        if (state.blockedUntilTick > now) {
            try {
                vehicle.getClass().getMethod("setForwardInputDown", boolean.class).invoke(vehicle, false);
                vehicle.getClass().getMethod("setBackInputDown", boolean.class).invoke(vehicle, false);
                vehicle.getClass().getMethod("setLeftInputDown", boolean.class).invoke(vehicle, false);
                vehicle.getClass().getMethod("setRightInputDown", boolean.class).invoke(vehicle, false);
                vehicle.getClass().getMethod("setSprintInputDown", boolean.class).invoke(vehicle, false);
            } catch (ReflectiveOperationException | RuntimeException ignored) {
            }
            return;
        }
        try {
            double dx = target.getX() + 0.5 - vehicle.getX();
            double dz = target.getZ() + 0.5 - vehicle.getZ();
            double dist = Math.sqrt(dx * dx + dz * dz);
            boolean progress = false;
            if (state.lastX != 0.0D || state.lastZ != 0.0D) {
                double moved = Math.hypot(vehicle.getX() - state.lastX, vehicle.getZ() - state.lastZ);
                if (moved >= 0.5D) progress = true;
            } else {
                progress = true;
            }
            state.lastX = vehicle.getX();
            state.lastZ = vehicle.getZ();
            if (progress) state.noProgressTicks = 0;
            else state.noProgressTicks += 20;
            boolean move = dist > 3.0D;
            if (state.noProgressTicks >= 60) {
                move = false;
                state.blockedUntilTick = now + 100L;
                state.noProgressTicks = 0;
            }
            double desiredYaw = Math.toDegrees(Math.atan2(-dx, dz));
            double diff = net.minecraft.util.Mth.wrapDegrees(desiredYaw - vehicle.getYRot());
            boolean left = move && diff > 4.0D;
            boolean right = move && diff < -4.0D;
            vehicle.getClass().getMethod("setForwardInputDown", boolean.class).invoke(vehicle, move);
            vehicle.getClass().getMethod("setBackInputDown", boolean.class).invoke(vehicle, false);
            vehicle.getClass().getMethod("setLeftInputDown", boolean.class).invoke(vehicle, left);
            vehicle.getClass().getMethod("setRightInputDown", boolean.class).invoke(vehicle, right);
            try {
                vehicle.getClass().getMethod("setSprintInputDown", boolean.class).invoke(vehicle, move && Math.abs(diff) < 25.0D);
            } catch (ReflectiveOperationException ignored) {
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
        }
    }

    private boolean formationMembersPresent(List<UUID> formationIds, ServerLevel level, BlockPos center,
            int radius) {
        if (formationIds == null || formationIds.isEmpty() || level == null || center == null) return false;
        for (UUID formationId : formationIds) {
            MilitaryFormationRecord formation = data.militaryFormation(formationId).orElse(null);
            if (formation == null) continue;
            for (MilitaryFormationRecord.FormationMember member : formation.members()) {
                NpcRecord npc = data.npc(member.npcId()).orElse(null);
                if (npc == null || !npc.isAlive()) continue;
                if (!npc.dimension().equals(level.dimension())) continue;
                Entity entity = level.getEntity(npc.entityUuid());
                if (entity == null || entity.isRemoved()) continue;
                if (!level.isLoaded(entity.blockPosition())) continue;
                if (entity.position().distanceToSqr(center.getX() + 0.5, center.getY() + 0.5,
                        center.getZ() + 0.5) <= (double) radius * radius) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean enemyFormationPresent(ResourceLocation defender, ServerLevel level, BlockPos center,
            int radius) {
        return data.militaryFormations().stream()
                .filter(f -> defender.toString().equals(f.factionId().toString())
                        && f.status() != MilitaryFormationRecord.FormationStatus.DISBANDED
                        && f.status() != MilitaryFormationRecord.FormationStatus.DESTROYED)
                .anyMatch(f -> formationMembersPresent(List.of(f.id()), level, center, radius));
    }


    // ------------------------------------------------ autonomous AI vehicle gunners

    public record VehicleGunnerDiagnostics(long aimSet, long fireRequests, long rangeRejected,
            long losRejected, long invalidRejected, long notReady, long unsupportedStations,
            long aimPending, long noTarget, long noGunner, int trackedTargets, String lastDecision) {
    }

    /** Server ticker entry (bounded 5-tick cadence): updates NF AI vehicle gunners. */
    public void vehicleGunnerTick() {
        if (!active) return;
        long now = now();
        try {
            updateVehicleGunners(now);
        } catch (RuntimeException e) {
            failedTicks++;
            LOGGER.error("Vehicle gunner tick failed", e);
        }
    }

    private void denyGunnerFire(NpcEntity gunner) {
        if (gunner == null) return;
        authorizedVehicleGunnerTargets.remove(gunner.getUUID());
        gunner.setTarget(null);
    }

    /** True once this NPC has been seated in a managed native gunner station. */
    public static boolean isManagedVehicleGunner(NpcEntity gunner) {
        FactionWarfareService service = current;
        return service != null && gunner != null && service.managedVehicleGunners.contains(gunner.getUUID());
    }

    /**
     * Literal pre-fire validation invoked from NpcEntity.getTarget() on every Superb Warfare native
     * AI gunner tick: authorization must still be registered and the target must be alive, loaded,
     * hostile, within the inclusive 100-block gunner-eye range and visible from the gunner eye.
     */
    public static boolean isVehicleGunnerTargetValid(NpcEntity gunner, LivingEntity target) {
        FactionWarfareService service = current;
        if (service == null || gunner == null || target == null || gunner.level() == null
                || gunner.level().isClientSide) {
            return false;
        }
        UUID gunnerId = gunner.getUUID();
        if (!service.managedVehicleGunners.contains(gunnerId)) return true;
        UUID authorized = service.authorizedVehicleGunnerTargets.get(gunnerId);
        if (authorized == null || !authorized.equals(target.getUUID()) || !gunner.isAlive()
                || gunner.isRemoved() || !target.isAlive() || target.isRemoved()
                || target.level() != gunner.level()
                || !gunner.level().isLoaded(gunner.blockPosition())
                || !gunner.level().isLoaded(target.blockPosition())
                || !FactionCombatRuntime.isValidNpcTarget(gunner, target)) {
            service.authorizedVehicleGunnerTargets.remove(gunnerId);
            return false;
        }
        double distanceSq = WeaponRangeRegistry.engagementDistanceSqr(gunner, target);
        if (!WeaponRangeRegistry.withinEngagementDistanceSqr(distanceSq,
                WeaponRangeRegistry.vehicleMountedRange())) {
            service.authorizedVehicleGunnerTargets.remove(gunnerId);
            return false;
        }
        if (visibilityOf(gunner, target) != LineOfSight.VISIBLE) {
            service.authorizedVehicleGunnerTargets.remove(gunnerId);
            return false;
        }
        return true;
    }

    public VehicleGunnerDiagnostics vehicleGunnerDiagnostics() {
        return new VehicleGunnerDiagnostics(vgAimSet, vgFireRequests, vgRangeRejected, vgLosRejected,
                vgInvalidRejected, vgNotReady, vgUnsupportedStations, vgAimPending, vgNoTarget,
                vgNoGunner, vehicleGunnerTargets.size(), vgLastDecision);
    }

    private static void aimGunnerAt(LivingEntity gunner, Vec3 aimPoint) {
        double dx = aimPoint.x - gunner.getX();
        double dy = aimPoint.y - gunner.getEyeY();
        double dz = aimPoint.z - gunner.getZ();
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0D);
        float pitch = (float) (-Math.toDegrees(Math.atan2(dy, Math.max(1.0E-4D, horizontal))));
        gunner.setYRot(yaw);
        gunner.setXRot(pitch);
        gunner.setYHeadRot(yaw);
        gunner.setYBodyRot(yaw);
        gunner.yRotO = yaw;
        gunner.xRotO = pitch;
        gunner.yHeadRotO = yaw;
        gunner.yBodyRotO = yaw;
    }

    private static String vgFormat(double value) {
        return String.format(java.util.Locale.ROOT, "%.2f", value);
    }

    /**
     * Server-authoritative vehicle gunner AI pass (bounded: at most 4 formation vehicles per formation
     * per battle pass). Seats a real formation NPC in the SW native gunner station, selects targets
     * from the formation's shared contacts, lets native SW auto-aim rotate the station, then applies
     * the inclusive 100-block AI engagement limit / LOS / readiness gate before requesting native
     * Superb Warfare firing through VehicleEntity.vehicleShoot.
     */
    private void updateVehicleGunners(long now) {
        MilitarySupportService support = MilitarySupportService.current().orElse(null);
        if (support == null || server == null) return;
        SuperbWarfareAdapter adapter = support.adapter();
        for (MilitaryFormationRecord formation : data.militaryFormations()) {
            if (!formationActive(formation)) {
                clearGunnerTargetsForFormation(formation, adapter);
                continue;
            }
            int vehicleBudget = 4;
            List<UUID> formationVehicles = formation.vehicleIds();
            int vehicleCount = formationVehicles.size();
            int cursor = vehicleCount == 0 ? 0
                    : Math.floorMod(vehicleGunnerCursors.getOrDefault(formation.id(), 0), vehicleCount);
            int visited = 0;
            while (visited < vehicleCount && vehicleBudget > 0) {
                UUID vehicleId = formationVehicles.get((cursor + visited) % vehicleCount);
                visited++;
                vehicleBudget--;
                MilitaryVehicleRecord vehicle = data.militaryVehicle(vehicleId).orElse(null);
                if (vehicle == null || vehicle.status() != MilitaryVehicleRecord.Status.ACTIVE) {
                    clearGunnerTarget(vehicleId, adapter);
                    continue;
                }
                ServerLevel level = server.getLevel(vehicle.dimension());
                if (level == null || !level.isLoaded(vehicle.position())) continue;
                Entity vehicleEntity = level.getEntity(vehicle.entityId());
                if (vehicleEntity == null || vehicleEntity.isRemoved()) {
                    clearGunnerTarget(vehicleId, adapter);
                    continue;
                }
                if (adapter.inspectVehicle(level, vehicle.entityId()).map(
                        SuperbWarfareAdapter.VehicleSnapshot::wreck).orElse(false)) {
                    clearGunnerTarget(vehicleId, adapter);
                    releaseVehicleControls(formation, level, vehicleEntity);
                    continue;
                }
                int seat = adapter.aiGunnerSeatIndex(level, vehicle.entityId());
                if (seat < 0) {
                    vgUnsupportedStations++;
                    vgLastDecision = "unsupported_station";
                    clearGunnerTarget(vehicleId, adapter);
                    continue;
                }
                String weaponName = adapter.seatWeaponName(level, vehicle.entityId(), seat).orElse(null);
                if (weaponName == null) {
                    vgUnsupportedStations++;
                    vgLastDecision = "unsupported_weapon";
                    clearGunnerTarget(vehicleId, adapter);
                    continue;
                }
                NpcEntity gunner = findOrMountGunner(formation, level, vehicleEntity, seat);
                if (gunner == null) {
                    vgNoGunner++;
                    vgLastDecision = "no_gunner";
                    clearGunnerTarget(vehicleId, adapter);
                    continue;
                }
                LivingEntity target = resolveGunnerTarget(formation, gunner, level, vehicleId);
                if (target == null) {
                    vgNoTarget++;
                    vgLastDecision = "no_target";
                    denyGunnerFire(gunner);
                    adapter.setAiGunnerTarget(level, vehicle.entityId(), seat, null);
                    continue;
                }
                // Native SW auto-aim: synched target UUID drives native turret/station rotation.
                adapter.setAiGunnerTarget(level, vehicle.entityId(), seat, target.getUUID().toString());
                vgAimSet++;
                Vec3 aimPoint = target.position().add(0.0D,
                        Math.max(0.1D, target.getBbHeight() * 0.5D), 0.0D);
                // Server-authoritative gunner aiming: face the target so the passenger weapon station
                // direction follows the target (native SW rotate ticks complement this).
                aimGunnerAt(gunner, aimPoint);
                // Inclusive 100-block AI engagement gate: gunner eye -> target body center.
                double distanceSq = WeaponRangeRegistry.engagementDistanceSqr(gunner, target);
                if (!WeaponRangeRegistry.withinEngagementDistanceSqr(distanceSq,
                        WeaponRangeRegistry.vehicleMountedRange())) {
                    vgRangeRejected++;
                    vgLastDecision = "range_rejected:" + vgFormat(Math.sqrt(distanceSq));
                    denyGunnerFire(gunner);
                    continue;
                }
                // LOS uses the actual gunner eye origin, consistent with the range gate.
                if (visibilityOf(gunner, target) != LineOfSight.VISIBLE) {
                    vgLosRejected++;
                    vgLastDecision = "los_blocked";
                    denyGunnerFire(gunner);
                    continue;
                }
                SuperbWarfareAdapter.StationState state =
                        adapter.stationState(level, vehicle.entityId(), weaponName);
                // Native GunData.canShoot already accounts for magazine, backup ammunition and
                // reload state (vehicles such as MG stations fire directly from backup ammo).
                if (!state.available() || !state.canShoot() || state.reloading()) {
                    vgNotReady++;
                    vgLastDecision = !state.available() ? "station_unavailable"
                            : state.reloading() ? "reloading" : "not_ready";
                    denyGunnerFire(gunner);
                    continue;
                }
                double alignment = adapter.gunnerAimDot(level, vehicle.entityId(), gunner, aimPoint)
                        .orElse(-2.0D);
                if (alignment < 0.99D) {
                    vgAimPending++;
                    vgLastDecision = "aiming:" + vgFormat(alignment);
                    denyGunnerFire(gunner);
                    continue;
                }
                // All server-authoritative AI engagement gates passed (target hostility, loaded
                // chunks, inclusive 100-block range, LOS, native readiness, aim alignment). Assigning
                // the live Mob target enables Superb Warfare's own native AI gunner firing loop
                // (baseTick: canShoot + aimed <4deg -> VehicleEntity.vehicleShoot) with native ammo,
                // reload, projectile and damage; denying clears the target so SW cannot fire.
                managedVehicleGunners.add(gunner.getUUID());
                managedGunnerVehicles.put(gunner.getUUID(), vehicleEntity.getUUID());
                authorizedVehicleGunnerTargets.put(gunner.getUUID(), target.getUUID());
                gunner.setTarget(target);
                vgFireRequests++;
                vgLastDecision = "engage_allowed:" + weaponName;
            }
            if (vehicleCount > 0) {
                vehicleGunnerCursors.put(formation.id(), (cursor + visited) % vehicleCount);
            }
        }
    }

    private NpcEntity findOrMountGunner(MilitaryFormationRecord formation, ServerLevel level,
            Entity vehicleEntity, int gunnerSeat) {
        Entity driverEntity = vehicleEntity.getFirstPassenger();
        NpcEntity preferred = null;
        for (MilitaryFormationRecord.FormationMember member : formation.members()) {
            NpcRecord npc = data.npc(member.npcId()).orElse(null);
            if (npc == null || !npc.isAlive() || npc.entityUuid() == null) continue;
            Entity entity = level.getEntity(npc.entityUuid());
            if (!(entity instanceof NpcEntity candidate) || !candidate.isAlive()
                    || candidate == driverEntity) continue;
            if (candidate.getVehicle() == vehicleEntity) {
                if (seatIndex(vehicleEntity, candidate) == gunnerSeat) {
                    managedVehicleGunners.add(candidate.getUUID());
                    managedGunnerVehicles.put(candidate.getUUID(), vehicleEntity.getUUID());
                    return candidate;
                }
                if (seatIndex(vehicleEntity, candidate) >= 0) {
                    changeVehicleSeat(vehicleEntity, candidate, gunnerSeat);
                    if (seatIndex(vehicleEntity, candidate) == gunnerSeat) {
                        managedVehicleGunners.add(candidate.getUUID());
                        managedGunnerVehicles.put(candidate.getUUID(), vehicleEntity.getUUID());
                        return candidate;
                    }
                }
                continue;
            }
            if (preferred == null
                    && (candidate.getVehicle() == null || !candidate.getVehicle().isAlive())) {
                preferred = candidate;
            }
        }
        if (preferred == null) return null;
        if (preferred.getVehicle() != null) preferred.stopRiding();
        if (!preferred.startRiding(vehicleEntity, true)) return null;
        changeVehicleSeat(vehicleEntity, preferred, gunnerSeat);
        if (seatIndex(vehicleEntity, preferred) == gunnerSeat) {
            managedVehicleGunners.add(preferred.getUUID());
            managedGunnerVehicles.put(preferred.getUUID(), vehicleEntity.getUUID());
            return preferred;
        }
        preferred.stopRiding();
        return null;
    }

    private static int seatIndex(Entity vehicleEntity, Entity passenger) {
        try {
            Object result = vehicleEntity.getClass().getMethod("getSeatIndex", Entity.class)
                    .invoke(vehicleEntity, passenger);
            return result instanceof Number number ? number.intValue() : -1;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return -1;
        }
    }

    private static void changeVehicleSeat(Entity vehicleEntity, Entity passenger, int seat) {
        try {
            vehicleEntity.getClass().getMethod("changeSeat", Entity.class, int.class)
                    .invoke(vehicleEntity, passenger, seat);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
        }
    }

    private LivingEntity resolveGunnerTarget(MilitaryFormationRecord formation, NpcEntity gunner,
            ServerLevel level, UUID vehicleId) {
        UUID latched = vehicleGunnerTargets.get(vehicleId);
        if (latched != null) {
            Entity entity = level.getEntity(latched);
            if (entity instanceof LivingEntity living && isValidGunnerTarget(gunner, living, level)) {
                return living;
            }
            vehicleGunnerTargets.remove(vehicleId);
            vgInvalidRejected++;
        }
        for (FormationContact contact : prioritizedContactsForFormation(formation.id())) {
            Entity entity = level.getEntity(contact.targetEntityId());
            if (!(entity instanceof LivingEntity living)) continue;
            if (!isValidGunnerTarget(gunner, living, level)) {
                vgInvalidRejected++;
                continue;
            }
            vehicleGunnerTargets.put(vehicleId, living.getUUID());
            return living;
        }
        return null;
    }

    private boolean isValidGunnerTarget(NpcEntity gunner, LivingEntity target, ServerLevel level) {
        return target.isAlive() && !target.isRemoved() && level.isLoaded(target.blockPosition())
                && FactionCombatRuntime.isValidNpcTarget(gunner, target);
    }

    private void clearGunnerTarget(UUID vehicleId, SuperbWarfareAdapter adapter) {
        vehicleGunnerTargets.remove(vehicleId);
        vehicleGunnerLastFireRequest.remove(vehicleId);
        try {
            MilitaryVehicleRecord vehicle = data.militaryVehicle(vehicleId).orElse(null);
            if (vehicle == null || server == null) return;
            ServerLevel level = server.getLevel(vehicle.dimension());
            if (level != null && level.isLoaded(vehicle.position())) {
                Entity vehicleEntity = level.getEntity(vehicle.entityId());
                clearManagedGunnersForVehicle(level, vehicle.entityId());
                if (vehicleEntity != null && adapter != null) {
                    int seat = adapter.aiGunnerSeatIndex(level, vehicle.entityId());
                    if (seat >= 0) adapter.setAiGunnerTarget(level, vehicle.entityId(), seat, null);
                }
            } else {
                // Entity may be unloaded/removed (e.g. wreck/ejection): still purge every
                // managed/auth mapping associated with this vehicle entity UUID.
                clearManagedGunnersForVehicle(level, vehicle.entityId());
            }
        } catch (RuntimeException ignored) {
        }
    }

    /**
     * Clears managed-gunner and authorization state for every gunner mapped to this vehicle entity,
     * including crew already ejected by a Superb Warfare wreck or vehicle removal (not only current
     * passengers). Also clears current passengers defensively and the native AI target UUID.
     */
    private void clearManagedGunnersForVehicle(ServerLevel level, UUID vehicleEntityId) {
        if (vehicleEntityId == null) return;
        List<UUID> gunners = new ArrayList<>();
        for (Map.Entry<UUID, UUID> entry : managedGunnerVehicles.entrySet()) {
            if (vehicleEntityId.equals(entry.getValue())) gunners.add(entry.getKey());
        }
        for (UUID gunnerId : gunners) {
            managedGunnerVehicles.remove(gunnerId);
            managedVehicleGunners.remove(gunnerId);
            authorizedVehicleGunnerTargets.remove(gunnerId);
            if (level != null) {
                Entity entity = level.getEntity(gunnerId);
                if (entity instanceof NpcEntity npc) {
                    authorizedVehicleGunnerTargets.remove(npc.getUUID());
                    npc.setTarget(null);
                }
            }
        }
        if (level != null) {
            Entity vehicleEntity = level.getEntity(vehicleEntityId);
            if (vehicleEntity != null) {
                for (Entity passenger : vehicleEntity.getPassengers()) {
                    if (passenger instanceof NpcEntity npc) {
                        managedGunnerVehicles.remove(npc.getUUID());
                        managedVehicleGunners.remove(npc.getUUID());
                        authorizedVehicleGunnerTargets.remove(npc.getUUID());
                        npc.setTarget(null);
                    }
                }
            }
        }
    }

    private void clearGunnerTargetsForFormation(MilitaryFormationRecord formation, SuperbWarfareAdapter adapter) {
        if (formation == null) return;
        vehicleGunnerCursors.remove(formation.id());
        List<UUID> ids = new ArrayList<>(formation.vehicleIds());
        ids.addAll(formation.artilleryIds());
        for (UUID id : ids) clearGunnerTarget(id, adapter);
    }

    private void releaseFormationVehicleControls(MilitaryFormationRecord formation) {
        if (formation == null) return;
        MilitarySupportService.current().ifPresent(s -> clearGunnerTargetsForFormation(formation, s.adapter()));
        List<UUID> allVehicleIds = new ArrayList<>(formation.vehicleIds());
        allVehicleIds.addAll(formation.artilleryIds());
        for (UUID vehicleId : allVehicleIds) {
            MilitaryVehicleRecord vehicle = data.militaryVehicle(vehicleId).orElse(null);
            if (vehicle == null || server == null) continue;
            ServerLevel level = server.getLevel(vehicle.dimension());
            if (level == null || !level.isLoaded(vehicle.position())) continue;
            Entity entity = level.getEntity(vehicle.entityId());
            if (entity == null || entity.isRemoved()) continue;
            releaseVehicleControls(formation, level, entity);
        }
    }

    private void disband(MilitaryFormationRecord formation, long now, String message) {
        if (formation == null) return;
        formationContacts.remove(formation.id());
        releaseFormationVehicleControls(formation);
        for (MilitaryFormationRecord.FormationMember member : formation.members()) {
            try {
                data.npc(member.npcId()).ifPresent(npc -> {
                    String profession = member.originalProfession() == null || member.originalProfession().isBlank()
                            ? "" : member.originalProfession();
                    try {
                        data.updateNpc(npc.withProfession(profession));
                    } catch (SettlementDataException ignored) {
                    }
                });
            } catch (RuntimeException ignored) {
            }
        }
        try {
            data.updateMilitaryFormation(new MilitaryFormationRecord(formation.id(), formation.factionId(),
                    formation.homeSettlementId(), formation.type(),
                    MilitaryFormationRecord.FormationStatus.DISBANDED, List.of(), List.of(), List.of(),
                    MilitaryFormationRecord.FormationCommand.NONE, formation.currentCampaignId(),
                    formation.targetSettlementId(), formation.targetPosition(), formation.casualties(),
                    formation.lostVehicles(), formation.createdTick(), Math.max(now, formation.updatedTick()),
                    message));
        } catch (SettlementDataException ignored) {
        }
    }

    private void concludeWars(long now) {
        for (WarRecord war : data.wars()) {
            if (war.status() == WarRecord.WarStatus.ENDED || war.status() == WarRecord.WarStatus.CEASEFIRE) continue;
            List<CampaignRecord> campaigns = war.campaignIds().stream()
                    .map(data::campaign).flatMap(Optional::stream).toList();
            if (campaigns.isEmpty()) continue;
            boolean anyActive = campaigns.stream().anyMatch(c ->
                    c.status() == CampaignRecord.CampaignStatus.MOBILIZING
                            || c.status() == CampaignRecord.CampaignStatus.MARCHING
                            || c.status() == CampaignRecord.CampaignStatus.ENGAGING
                            || c.status() == CampaignRecord.CampaignStatus.SECURING
                            || c.status() == CampaignRecord.CampaignStatus.PLANNING
                            || c.status() == CampaignRecord.CampaignStatus.WAITING_FOR_LOADED_AREA
                            || c.status() == CampaignRecord.CampaignStatus.PAUSED);
            if (anyActive) continue;
            boolean completed = campaigns.stream().anyMatch(c -> c.status() == CampaignRecord.CampaignStatus.COMPLETED);
            String outcome = completed ? "OBJECTIVES_COMPLETED" : "STRATEGIC_DEFEAT";
            try {
                data.updateWar(new WarRecord(war.id(), war.aggressorFaction(), war.defenderFaction(), war.cause(),
                        WarRecord.WarStatus.ENDED, war.startTick(), now, war.campaignIds(), outcome, now,
                        "war concluded"));
                for (UUID campaignId : war.campaignIds()) {
                    data.campaign(campaignId).ifPresent(c -> {
                        if (c.status() != CampaignRecord.CampaignStatus.COMPLETED
                                && c.status() != CampaignRecord.CampaignStatus.CANCELLED) {
                            try {
                                data.updateCampaign(new CampaignRecord(c.id(), c.warId(), c.attackerFaction(),
                                        c.defenderFaction(), c.type(), CampaignRecord.CampaignStatus.FAILED,
                                        c.targetSettlementId(), c.targetOutpostId(), c.targetFormationId(),
                                        c.dimension(), c.objective(), c.formationIds(), c.attempt(),
                                        c.retryAfterTick(), c.occupationProgressTicks(),
                                        c.occupationRequiredTicks(), c.createdTick(), now, now,
                                        "STRATEGIC_DEFEAT", "war concluded without objectives"));
                            } catch (SettlementDataException ignored) {
                            }
                        }
                    });
                }
                for (MilitaryFormationRecord formation : new ArrayList<>(data.militaryFormations())) {
                    if (formation.currentCampaignId() != null && war.campaignIds().contains(formation.currentCampaignId())) {
                        disband(formation, now, "war concluded");
                    }
                }
                if (completed) {
                    com.newfrontiers.politics.DiplomacyService.current().ifPresent(service -> {
                        try {
                            service.set(war.aggressorFaction(), war.defenderFaction(), 0);
                        } catch (SettlementDataException ignored) {
                        }
                    });
                }
                ensureFactionRelation(war.aggressorFaction(), war.defenderFaction(),
                        FactionRelationRecord.RelationState.NEUTRAL, completed ? 0 : -20, war.id(), now,
                        completed ? "peace after objectives" : "war ended without objectives");
                if (!hasOtherActiveWar(war.aggressorFaction(), war.defenderFaction(), war.id())) {
                    closeConflict(war.aggressorFaction(), war.defenderFaction(),
                            com.newfrontiers.diplomacy.ConflictStatus.RESOLVED, "war concluded");
                }
            } catch (SettlementDataException ignored) {
            }
        }
    }

    public void declareWarAdmin(ResourceLocation attacker, ResourceLocation defender,
            WarRecord.WarCause cause, long now) throws SettlementDataException {
        if (attacker == null || defender == null || attacker.equals(defender)) {
            throw new SettlementDataException("invalid war factions");
        }
        if (hasActiveWar(attacker, defender)) {
            throw new SettlementDataException("an active war already exists between " + attacker + " and " + defender);
        }
        SettlementRecord source = nearestFriendlySettlement(attacker, data.settlements().stream()
                .filter(s -> defender.toString().equals(s.blocId())).findFirst().orElse(null));
        SettlementRecord target = data.settlements().stream()
                .filter(s -> defender.toString().equals(s.blocId())).findFirst().orElse(null);
        if (source == null || target == null) {
            throw new SettlementDataException("both factions need settlements");
        }
        declareWar(attacker, defender, cause == null ? WarRecord.WarCause.ADMINISTRATIVE : cause, now, source, target);
    }

    public void cancelCampaign(UUID campaignId, long now) throws SettlementDataException {
        CampaignRecord campaign = data.campaign(campaignId)
                .orElseThrow(() -> new SettlementDataException("unknown campaign: " + campaignId));
        if (campaign.status() == CampaignRecord.CampaignStatus.COMPLETED
                || campaign.status() == CampaignRecord.CampaignStatus.CANCELLED) {
            return;
        }
        updateCampaign(campaign, CampaignRecord.CampaignStatus.CANCELLED, now, "cancelled");
        for (BattleRecord battle : new ArrayList<>(data.battles())) {
            if (campaignId.equals(battle.campaignId()) && battle.status() != BattleRecord.BattleStatus.RESOLVED
                    && battle.status() != BattleRecord.BattleStatus.CANCELLED) {
                try {
                    data.updateBattle(new BattleRecord(battle.id(), battle.campaignId(),
                            battle.attackerFaction(), battle.defenderFaction(), BattleRecord.BattleStatus.CANCELLED,
                            battle.dimension(), battle.center(), battle.radius(), battle.formationIds(),
                            battle.forwardHeadquartersId(), battle.startTick(), now, now, "CANCELLED",
                            "campaign cancelled"));
                } catch (SettlementDataException ignored) {
                }
            }
        }
        for (UUID formationId : campaign.formationIds()) {
            data.militaryFormation(formationId).ifPresent(formation -> disband(formation, now, "campaign cancelled"));
        }
        if (campaign.targetFormationId() != null) {
            data.militaryFormation(campaign.targetFormationId())
                    .ifPresent(formation -> disband(formation, now, "campaign cancelled"));
        }
    }

    public void ceasefire(UUID warId, long now) throws SettlementDataException {
        WarRecord war = data.war(warId).orElseThrow(() -> new SettlementDataException("unknown war: " + warId));
        if (war.status() == WarRecord.WarStatus.ENDED || war.status() == WarRecord.WarStatus.CEASEFIRE) return;
        data.updateWar(new WarRecord(war.id(), war.aggressorFaction(), war.defenderFaction(), war.cause(),
                WarRecord.WarStatus.CEASEFIRE, war.startTick(), now, war.campaignIds(), "CEASEFIRE", 0L,
                "ceasefire declared"));
        for (UUID campaignId : war.campaignIds()) {
            cancelCampaign(campaignId, now);
        }
        com.newfrontiers.politics.DiplomacyService.current().ifPresent(service -> {
            try {
                service.set(war.aggressorFaction(), war.defenderFaction(), -25);
            } catch (SettlementDataException ignored) {
            }
        });
        ensureFactionRelation(war.aggressorFaction(), war.defenderFaction(),
                FactionRelationRecord.RelationState.CEASEFIRE, -25, war.id(), now, "ceasefire");
        if (!hasOtherActiveWar(war.aggressorFaction(), war.defenderFaction(), war.id())) {
            closeConflict(war.aggressorFaction(), war.defenderFaction(),
                    com.newfrontiers.diplomacy.ConflictStatus.CEASEFIRE, "ceasefire");
        }
    }

    public void peace(UUID warId, long now) throws SettlementDataException {
        WarRecord war = data.war(warId).orElseThrow(() -> new SettlementDataException("unknown war: " + warId));
        if (war.status() == WarRecord.WarStatus.ENDED) return;
        data.updateWar(new WarRecord(war.id(), war.aggressorFaction(), war.defenderFaction(), war.cause(),
                WarRecord.WarStatus.ENDED, war.startTick(), now, war.campaignIds(), "PEACE_TREATY", now,
                "peace concluded"));
        for (UUID campaignId : war.campaignIds()) {
            cancelCampaign(campaignId, now);
        }
        com.newfrontiers.politics.DiplomacyService.current().ifPresent(service -> {
            try {
                service.set(war.aggressorFaction(), war.defenderFaction(), 0);
            } catch (SettlementDataException ignored) {
            }
        });
        ensureFactionRelation(war.aggressorFaction(), war.defenderFaction(),
                FactionRelationRecord.RelationState.NEUTRAL, 0, war.id(), now, "peace");
        if (!hasOtherActiveWar(war.aggressorFaction(), war.defenderFaction(), war.id())) {
            closeConflict(war.aggressorFaction(), war.defenderFaction(),
                    com.newfrontiers.diplomacy.ConflictStatus.RESOLVED, "peace");
        }
    }

    public void prepareSettlementDeletion(UUID settlementId) throws SettlementDataException {
        if (settlementId == null) return;
        for (MilitaryFormationRecord formation : new ArrayList<>(data.militaryFormations())) {
            if (settlementId.equals(formation.homeSettlementId())) {
                disband(formation, now(), "home settlement deleted");
            }
        }
        java.util.Set<UUID> removedCampaigns = new java.util.HashSet<>();
        for (CampaignRecord campaign : new ArrayList<>(data.campaigns())) {
            if (settlementId.equals(campaign.targetSettlementId())) {
                cancelCampaign(campaign.id(), now());
                removedCampaigns.add(campaign.id());
            }
        }
        for (BattleRecord battle : new ArrayList<>(data.battles())) {
            if (removedCampaigns.contains(battle.campaignId())) {
                try {
                    data.updateBattle(new BattleRecord(battle.id(), battle.campaignId(),
                            battle.attackerFaction(), battle.defenderFaction(),
                            BattleRecord.BattleStatus.CANCELLED, battle.dimension(), battle.center(),
                            battle.radius(), battle.formationIds(), battle.forwardHeadquartersId(),
                            battle.startTick(), now(), battle.endedTick() == 0L ? now() : battle.endedTick(),
                            "CANCELLED", "target settlement deleted"));
                } catch (SettlementDataException ignored) {
                }
            }
        }
        for (WarRecord war : new ArrayList<>(data.wars())) {
            if (!war.campaignIds().isEmpty() && removedCampaigns.containsAll(war.campaignIds())
                    && data.war(war.id()).isPresent()) {
                try {
                    data.updateWar(new WarRecord(war.id(), war.aggressorFaction(), war.defenderFaction(),
                            war.cause(), WarRecord.WarStatus.ENDED, war.startTick(), now(),
                            war.campaignIds(), "STRATEGIC_DEFEAT", now(), "target settlement deleted"));
                    if (!hasOtherActiveWar(war.aggressorFaction(), war.defenderFaction(), war.id())) {
                        closeConflict(war.aggressorFaction(), war.defenderFaction(),
                                com.newfrontiers.diplomacy.ConflictStatus.RESOLVED, "target settlement deleted");
                    }
                } catch (SettlementDataException ignored) {
                }
            }
        }
    }

    public void setDoctrine(ResourceLocation faction, FactionDoctrineRecord.Doctrine doctrine, long now)
            throws SettlementDataException {
        if (faction == null || doctrine == null) {
            throw new SettlementDataException("faction and doctrine are required");
        }
        FactionDoctrineRecord existing = data.factionDoctrineByFaction(faction).orElse(null);
        if (existing == null) {
            data.addFactionDoctrine(new FactionDoctrineRecord(UUID.randomUUID(), faction, doctrine, now,
                    "doctrine set"));
        } else {
            data.updateFactionDoctrine(new FactionDoctrineRecord(existing.id(), faction, doctrine, now,
                    "doctrine updated"));
        }
    }

    public MilitaryFormationRecord mobilizePublic(ResourceLocation faction, UUID settlementId, long now, int max)
            throws SettlementDataException {
        return mobilize(faction, settlementId, now, null, MilitaryFormationRecord.FormationType.INFANTRY, max);
    }

    public void disbandPublic(MilitaryFormationRecord formation, long now, String message) {
        disband(formation, now, message);
    }

    public Set<UUID> mobilizedNpcIds(UUID settlementId) {
        Set<UUID> result = new java.util.HashSet<>();
        if (settlementId == null) return result;
        for (MilitaryFormationRecord formation : data.militaryFormations()) {
            if (formation.status() == MilitaryFormationRecord.FormationStatus.DISBANDED
                    || formation.status() == MilitaryFormationRecord.FormationStatus.DESTROYED) {
                continue;
            }
            for (MilitaryFormationRecord.FormationMember member : formation.members()) {
                NpcRecord npc = data.npc(member.npcId()).orElse(null);
                if (npc != null && settlementId.equals(npc.settlementId())) {
                    result.add(member.npcId());
                }
            }
        }
        return result;
    }

    public NewFrontiersWorldData data() {
        return data;
    }

    public Metrics metrics() {
        return new Metrics(passes, warsDeclared, campaignsCreated, formationsMobilized,
                settlementsCaptured, failedTicks, lastTickNanos / 1000.0, worstTickNanos / 1000.0,
                data.wars().size(), data.campaigns().size(), data.militaryFormations().size(),
                data.battles().size());
    }

    public record Metrics(long passes, long warsDeclared, long campaignsCreated,
            long formationsMobilized, long settlementsCaptured, long failedTicks,
            double lastTickMicros, double worstTickMicros, int wars, int campaigns,
            int formations, int battles) {
    }
}

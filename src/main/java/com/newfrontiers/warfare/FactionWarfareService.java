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
import net.minecraft.world.level.Level;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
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
    }

    private void schedule() {
        if (!active || scheduler == null) return;
        scheduler.scheduleUnique(DIRECTOR_INTERVAL, 20, DIRECTOR_TASK, "warfare", this::directorTick);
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
            schedule();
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
            schedule();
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
            moveFormations(now);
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
        if (attackerFormation != null) {
            data.updateCampaign(new CampaignRecord(campaign.id(), campaign.warId(),
                    campaign.attackerFaction(), campaign.defenderFaction(), campaign.type(),
                    CampaignRecord.CampaignStatus.MOBILIZING, campaign.targetSettlementId(),
                    campaign.targetOutpostId(), campaign.targetFormationId(), campaign.dimension(),
                    campaign.objective(), List.of(attackerFormation.id()), campaign.attempt(),
                    campaign.retryAfterTick(), campaign.occupationProgressTicks(),
                    campaign.occupationRequiredTicks(), campaign.createdTick(), now,
                    campaign.completedTick(), campaign.outcome(), campaign.message()));
        }
        if (defenderFormation != null) {
            // defender formation is not assigned to attacker campaign; keep it available for defense
        }
        warsDeclared++;
        campaignsCreated++;
        LOGGER.info("Faction warfare: {} declared war on {} over settlement {} (campaign {})",
                attacker, defender, target.id(), campaign.id());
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
                updateCampaign(campaign, CampaignRecord.CampaignStatus.FAILED, now, "target settlement missing");
                for (UUID formationId : campaign.formationIds()) {
                    data.militaryFormation(formationId).ifPresent(formation -> disband(formation, now,
                            "target settlement missing"));
                }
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
                boolean attackerPresent = formationMembersPresent(campaign.formationIds(), level, campaign.objective(), 48);
                boolean defenderPresent = enemyFormationPresent(campaign.defenderFaction(), level, campaign.objective(), 48);
                if (!attackerPresent) {
                    updateCampaign(campaign, CampaignRecord.CampaignStatus.PAUSED, now,
                            "no loaded attacking formation members; campaign paused");
                    continue;
                }
                if (campaign.status() == CampaignRecord.CampaignStatus.MARCHING) {
                    updateCampaign(campaign, CampaignRecord.CampaignStatus.ENGAGING, now,
                            "engaging at " + target.name());
                    ensureBattle(campaign, now);
                }
                if (defenderPresent) {
                    updateCampaignProgress(campaign, 0L, now, "defenders present; occupation reset");
                } else {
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
                            for (BattleRecord battle : new ArrayList<>(data.battles())) {
                                if (campaign.id().equals(battle.campaignId())
                                        && battle.status() == BattleRecord.BattleStatus.ACTIVE) {
                                    try {
                                        data.updateBattle(new BattleRecord(battle.id(), battle.campaignId(),
                                                battle.attackerFaction(), battle.defenderFaction(),
                                                BattleRecord.BattleStatus.RESOLVED, battle.dimension(),
                                                battle.center(), battle.radius(), battle.formationIds(),
                                                battle.forwardHeadquartersId(), battle.startTick(), now, now,
                                                "OBJECTIVES_COMPLETED", "settlement captured"));
                                    } catch (SettlementDataException ignored) {
                                    }
                                }
                            }
                            for (UUID formationId : campaign.formationIds()) {
                                data.militaryFormation(formationId).ifPresent(formation ->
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
        for (MilitaryFormationRecord formation : new ArrayList<>(data.militaryFormations())) {
            if (removed >= 8) break;
            if (formation.status() == MilitaryFormationRecord.FormationStatus.DISBANDED
                    || formation.status() == MilitaryFormationRecord.FormationStatus.DESTROYED) {
                try {
                    data.removeMilitaryFormation(formation.id());
                    removed++;
                } catch (SettlementDataException ignored) {
                }
            }
        }
        removed = 0;
        for (BattleRecord battle : new ArrayList<>(data.battles())) {
            if (removed >= 8) break;
            if (battle.status() == BattleRecord.BattleStatus.RESOLVED
                    || battle.status() == BattleRecord.BattleStatus.CANCELLED) {
                try {
                    data.removeBattle(battle.id());
                    removed++;
                } catch (SettlementDataException ignored) {
                }
            }
        }
        removed = 0;
        for (CampaignRecord campaign : new ArrayList<>(data.campaigns())) {
            if (removed >= 8) break;
            if (campaign.status() == CampaignRecord.CampaignStatus.COMPLETED
                    || campaign.status() == CampaignRecord.CampaignStatus.FAILED
                    || campaign.status() == CampaignRecord.CampaignStatus.CANCELLED) {
                try {
                    data.removeCampaign(campaign.id());
                    removed++;
                } catch (SettlementDataException ignored) {
                }
            }
        }
        removed = 0;
        for (WarRecord war : new ArrayList<>(data.wars())) {
            if (removed >= 8) break;
            if (war.status() == WarRecord.WarStatus.ENDED) {
                try {
                    data.removeWar(war.id());
                    removed++;
                } catch (SettlementDataException ignored) {
                }
            }
        }
    }

    private void updateCampaign(CampaignRecord campaign, CampaignRecord.CampaignStatus status, long now,
            String message) {
        try {
            data.updateCampaign(new CampaignRecord(campaign.id(), campaign.warId(),
                    campaign.attackerFaction(), campaign.defenderFaction(), campaign.type(), status,
                    campaign.targetSettlementId(), campaign.targetOutpostId(), campaign.targetFormationId(),
                    campaign.dimension(), campaign.objective(), campaign.formationIds(), campaign.attempt(),
                    campaign.retryAfterTick(), campaign.occupationProgressTicks(),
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
            for (MilitaryFormationRecord.FormationMember member : formation.members()) {
                NpcRecord npc = data.npc(member.npcId()).orElse(null);
                if (npc == null || !npc.isAlive() || npc.isTemporaryEscort()) continue;
                ServerLevel level = server == null ? null : server.getLevel(npc.dimension());
                if (level == null || !level.isLoaded(npc.homePosition())) continue;
                Entity entity = level.getEntity(npc.entityUuid());
                if (entity instanceof NpcEntity npcEntity) {
                    try {
                        npcEntity.getNavigation().moveTo(target.getX(), target.getY(), target.getZ(), 1.0D);
                    } catch (RuntimeException ignored) {
                    }
                }
            }
            for (UUID vehicleId : formation.vehicleIds()) {
                MilitaryVehicleRecord vehicle = data.militaryVehicle(vehicleId).orElse(null);
                if (vehicle == null || vehicle.status() != MilitaryVehicleRecord.Status.ACTIVE) continue;
                ServerLevel level = server == null ? null : server.getLevel(vehicle.dimension());
                if (level == null || !level.isLoaded(vehicle.position())) continue;
                Entity entity = level.getEntity(vehicle.entityId());
                if (entity == null || entity.isRemoved()) continue;
                try {
                    double dx = target.getX() + 0.5 - entity.getX();
                    double dz = target.getZ() + 0.5 - entity.getZ();
                    double dist = Math.sqrt(dx * dx + dz * dz);
                    if (dist < 1.0) continue;
                    double speed = Math.min(0.2, dist / 40.0);
                    entity.setDeltaMovement(new Vec3(dx / dist * speed, entity.getDeltaMovement().y, dz / dist * speed));
                    entity.setYRot((float) (Math.toDegrees(Math.atan2(-dx, dz))));
                } catch (RuntimeException ignored) {
                }
            }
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

    private void disband(MilitaryFormationRecord formation, long now, String message) {
        if (formation == null) return;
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
            } catch (SettlementDataException ignored) {
            }
        }
    }

    public void declareWarAdmin(ResourceLocation attacker, ResourceLocation defender,
            WarRecord.WarCause cause, long now) throws SettlementDataException {
        if (attacker == null || defender == null || attacker.equals(defender)) {
            throw new SettlementDataException("invalid war factions");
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
    }

    public void ceasefire(UUID warId, long now) throws SettlementDataException {
        WarRecord war = data.war(warId).orElseThrow(() -> new SettlementDataException("unknown war: " + warId));
        if (war.status() == WarRecord.WarStatus.ENDED) return;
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

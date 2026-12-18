// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.warfare;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.military.MilitaryAsset;
import com.newfrontiers.military.MilitaryOrganization;
import com.newfrontiers.npc.NpcEntity;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.LongSupplier;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Phase 11 faction warfare coordinator: scoreboard team bridge for Superb Warfare turret target
 * selection, bounded target validation and metrics. Damage/friendly-fire guarding lives in
 * {@link FactionCombatEvents}; actual melee combat is performed by vanilla {@code MeleeAttackGoal}
 * on {@link NpcEntity} with diplomacy-filtered targets.
 */
public final class FactionCombatService {
    private static final Logger LOGGER = LoggerFactory.getLogger(FactionCombatService.class);
    private static final String TEAM_PREFIX = "nf_";
    private static final int MAX_VALIDATED_TARGETS_PER_PASS = 128;

    private static FactionCombatService current;

    private final NewFrontiersWorldData data;
    private final MinecraftServer server;
    private final SimulationScheduler scheduler;
    private int validateCursor;
    private LongSupplier clock = () -> 0L;
    private boolean active = true;
    private long passes;
    private long observedDamageEvents;
    private double observedDamageTotal;
    private int teamAssignments;

    public FactionCombatService(NewFrontiersWorldData data, MinecraftServer server, SimulationScheduler scheduler) {
        this.data = data;
        this.server = server;
        this.scheduler = scheduler;
    }

    public static FactionCombatService start(SettlementService settlements, SimulationScheduler scheduler,
            MinecraftServer server) {
        FactionCombatService service = new FactionCombatService(settlements.worldData(), server, scheduler)
                .withClock(() -> com.newfrontiers.core.simulation.SimulationClock.ticksThisSession());
        current = service;
        FactionCombatRuntime.start(settlements.worldData());
        service.schedule();
        LOGGER.info("Faction combat service ready: {} faction engagement(s), SW present={}",
                service.data.factionEngagements().size(),
                com.newfrontiers.military.MilitaryRuntime.current().map(m -> m.adapter().available()).orElse(false));
        return service;
    }

    public static Optional<FactionCombatService> current() {
        return Optional.ofNullable(current);
    }

    public static void clear() {
        current = null;
        FactionCombatRuntime.clear();
    }

    public FactionCombatService withClock(LongSupplier supplier) {
        this.clock = supplier == null ? () -> 0L : supplier;
        return this;
    }

    public long now() {
        return Math.max(0L, clock.getAsLong());
    }

    public void stop() {
        active = false;
        current = null;
        FactionCombatRuntime.clear();
    }

    private void schedule() {
        if (!active || scheduler == null) {
            return;
        }
        scheduler.scheduleUnique(20, 22, "warfare:tick", "warfare", this::tick);
    }

    private void tick() {
        if (!active) {
            return;
        }
        try {
            processOnce();
        } catch (RuntimeException e) {
            LOGGER.error("Faction combat pass failed", e);
        } finally {
            schedule();
        }
    }

    public void processOnce() {
        passes++;
        refreshTeams();
        validateLoadedTargets();
    }

    /** Reconciles scoreboard team membership with current diplomancy state every pass. */
    public int refreshTeams() {
        if (server == null) {
            return 0;
        }
        Map<ResourceLocation, String> activeBlocs = new LinkedHashMap<>();
        for (ResourceLocation bloc : FactionCombatRuntime.activeConflictBlocs()) {
            activeBlocs.put(bloc, teamName(bloc));
        }
        Scoreboard scoreboard = server.getScoreboard();
        Map<UUID, String> ownerBlocs = new LinkedHashMap<>();
        for (MilitaryAsset asset : data.militaryAssets()) {
            if (asset.ownerPlayerId() == null || asset.status() != com.newfrontiers.military.MilitaryAssetStatus.ACTIVE) {
                continue;
            }
            MilitaryOrganization org = data.militaryOrganization(asset.organizationId()).orElse(null);
            if (org == null) {
                continue;
            }
            SettlementRecord settlement = data.get(org.settlementId()).orElse(null);
            if (settlement != null) {
                ownerBlocs.putIfAbsent(asset.ownerPlayerId(), settlement.blocId());
            }
        }
        int assignments = 0;
        for (Player player : server.getPlayerList().getPlayers()) {
            String bloc = ownerBlocs.get(player.getUUID());
            assignments += applyTeam(scoreboard, player, bloc, activeBlocs);
        }
        for (ServerLevel level : server.getAllLevels()) {
            for (Entity entity : level.getAllEntities()) {
                if (!(entity instanceof NpcEntity npc)) {
                    continue;
                }
                NpcRecord record = FactionCombatRuntime.record(npc);
                assignments += applyTeam(scoreboard, npc, record == null ? null : record.blocId(), activeBlocs);
            }
        }
        teamAssignments = assignments;
        return assignments;
    }

    private int applyTeam(Scoreboard scoreboard, Entity entity, String blocId,
            Map<ResourceLocation, String> activeBlocs) {
        ResourceLocation bloc = blocId == null ? null : ResourceLocation.tryParse(blocId);
        String teamName = bloc == null ? null : activeBlocs.get(bloc);
        if (teamName != null) {
            PlayerTeam team = scoreboard.getPlayerTeam(teamName);
            if (team == null) {
                team = scoreboard.addPlayerTeam(teamName);
            }
            team.setAllowFriendlyFire(false);
            PlayerTeam existing = scoreboard.getPlayersTeam(entity.getScoreboardName());
            if (existing != team) {
                if (existing != null) {
                    scoreboard.removePlayerFromTeam(entity.getScoreboardName(), existing);
                }
                scoreboard.addPlayerToTeam(entity.getScoreboardName(), team);
            }
            return 1;
        }
        PlayerTeam existing = scoreboard.getPlayersTeam(entity.getScoreboardName());
        if (existing != null && existing.getName().startsWith(TEAM_PREFIX)) {
            scoreboard.removePlayerFromTeam(entity.getScoreboardName(), existing);
        }
        return 0;
    }

    public static String teamName(ResourceLocation bloc) {
        String hash = UUID.nameUUIDFromBytes(bloc.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8))
                .toString().replace("-", "").substring(0, 10);
        return TEAM_PREFIX + hash;
    }

    /** Bounded fair round-robin window over a deterministically ordered loaded NPC list. */
    public record ValidationWindow(int start, int count, int nextCursor) {
    }

    public static ValidationWindow validationWindow(int total, int cursor, int limit) {
        if (total <= 0) {
            return new ValidationWindow(0, 0, 0);
        }
        int start = Math.floorMod(cursor, total);
        int count = Math.min(total, Math.max(1, limit));
        return new ValidationWindow(start, count, (start + count) % total);
    }

    private void validateLoadedTargets() {
        if (server == null) {
            return;
        }
        List<NpcEntity> loaded = new ArrayList<>();
        for (ServerLevel level : server.getAllLevels()) {
            for (Entity entity : level.getAllEntities()) {
                if (entity instanceof NpcEntity npc) {
                    loaded.add(npc);
                }
            }
        }
        loaded.sort(Comparator.comparing((NpcEntity npc) -> npc.level().dimension().location().toString())
                .thenComparing(npc -> npc.getUUID().toString()));
        ValidationWindow window = validationWindow(loaded.size(), validateCursor,
                MAX_VALIDATED_TARGETS_PER_PASS);
        for (int i = 0; i < window.count(); i++) {
            NpcEntity npc = loaded.get((window.start() + i) % loaded.size());
            LivingEntity target = npc.getTarget();
            if (target != null && !FactionCombatRuntime.isValidCombatTarget(npc, target)) {
                npc.setTarget(null);
                npc.getNavigation().stop();
            }
        }
        validateCursor = window.nextCursor();
    }

    public void recordObservedDamage(double amount) {
        observedDamageEvents++;
        observedDamageTotal += Math.max(0.0, amount);
    }

    public void recordAmmoConsumption(int consumed, String detail) {
        if (consumed <= 0) {
            return;
        }
        try {
            long tick = server == null ? now() : server.overworld().getGameTime();
            data.addFactionEngagement(new FactionEngagementRecord(UUID.randomUUID(), "AMMO_CONSUMED",
                    null, "", null, "", consumed, "superbwarfare:ammunition", detail, tick));
            data.addRegionalEvent(new com.newfrontiers.regional.RegionalEventRecord(UUID.randomUUID(),
                    null, "AMMUNITION_CONSUMED", "observed Superb Warfare turret inventory decrease",
                    consumed + " shell(s) consumed: " + detail,
                    "resupply real ammunition through physical procurement", tick));
        } catch (SettlementDataException e) {
            LOGGER.debug("Could not record ammo consumption: {}", e.getMessage());
        }
    }

    public Metrics metrics() {
        return new Metrics(passes, teamAssignments, observedDamageEvents, observedDamageTotal,
                data.factionEngagements().size());
    }

    public record Metrics(long passes, int teamAssignments, long observedDamageEvents,
            double observedDamageTotal, int engagements) {
    }
}

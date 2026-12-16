// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.warfare;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.npc.NpcEntity;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.politics.DiplomacyKey;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import java.util.UUID;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Event-bus observer and friendly-fire guard for Phase 11 faction combat. */
public final class FactionCombatEvents {
    private static final Logger LOGGER = LoggerFactory.getLogger(FactionCombatEvents.class);

    private FactionCombatEvents() {
    }

    public static void onIncomingDamage(LivingIncomingDamageEvent event) {
        try {
            LivingEntity victim = event.getEntity();
            if (victim instanceof NpcEntity && FactionCombatRuntime.shouldBlockDamage(victim, event.getSource())) {
                event.setCanceled(true);
            }
        } catch (Throwable ignored) {
            // event guard must never crash the server
        }
    }

    public static void onDamagePost(LivingDamageEvent.Post event) {
        try {
            LivingEntity victim = event.getEntity();
            if (!(victim instanceof NpcEntity victimNpc)) {
                return;
            }
            NewFrontiersWorldData data = FactionCombatRuntime.data();
            if (data == null) {
                return;
            }
            DamageSource source = event.getSource();
            String targetBloc = FactionCombatRuntime.blocOf(victimNpc);
            double amount = event.getNewDamage();
            long tick = victim.level().getGameTime();
            Actor actor = resolveActor(source, targetBloc);
            if (actor == null || targetBloc == null || targetBloc.isBlank()) {
                return;
            }
            String type = actor.type();
            String weapon = weapon(source);
            String detail = "damageType=" + source.getMsgId() + " direct=" + directType(source)
                    + (actor.playerId() != null ? " owner=" + actor.playerId() : "");
            data.addFactionEngagement(new FactionEngagementRecord(UUID.randomUUID(), type,
                    actor.entityId(), actor.bloc(), victimNpc.getUUID(), targetBloc, amount, weapon, detail, tick));
            if (FactionCombatService.current().isPresent()) {
                FactionCombatService.current().get().recordObservedDamage(amount);
            }
        } catch (Throwable ignored) {
        }
    }

    public static void onDeath(LivingDeathEvent event) {
        try {
            if (!(event.getEntity() instanceof NpcEntity victimNpc)) {
                return;
            }
            NewFrontiersWorldData data = FactionCombatRuntime.data();
            if (data == null) {
                return;
            }
            UUID recordId = UUID.nameUUIDFromBytes(("npc-death:" + victimNpc.getUUID()).getBytes(
                    java.nio.charset.StandardCharsets.UTF_8));
            if (data.factionEngagements().stream().anyMatch(e -> e.id().equals(recordId))) {
                return;
            }
            NpcRecord record = FactionCombatRuntime.record(victimNpc);
            String targetBloc = record == null ? "" : record.blocId();
            Actor actor = resolveActor(event.getSource(), targetBloc);
            long tick = victimNpc.level().getGameTime();
            String type = actor != null && FactionCombatRuntime.isHostileBlocs(actor.bloc(), targetBloc)
                    ? "KILL" : "DEATH";
            data.addFactionEngagement(new FactionEngagementRecord(recordId, type,
                    actor == null ? null : actor.entityId(), actor == null ? "" : actor.bloc(),
                    victimNpc.getUUID(), targetBloc, 0.0,
                    actor == null ? weapon(event.getSource()) : weapon(event.getSource()),
                    "damageType=" + event.getSource().getMsgId() + " direct=" + directType(event.getSource()),
                    tick));
            if (record != null) {
                applyCasualty(data, record, actor);
            }
        } catch (Throwable e) {
            LOGGER.debug("Faction death observation failed: {}", e.getMessage());
        }
    }

    private static void applyCasualty(NewFrontiersWorldData data, NpcRecord record, Actor actor)
            throws SettlementDataException {
        SettlementRecord settlement = data.get(record.settlementId()).orElse(null);
        if (settlement == null) {
            return;
        }
        if (settlement.population() > 0) {
            SettlementRecord updated = new SettlementRecord(settlement.id(), settlement.name(),
                    settlement.cultureId(), settlement.factionId(), settlement.dimension(), settlement.center(),
                    settlement.stage(), settlement.population() - 1, settlement.foundedTick());
            data.update(updated);
        }
        long tick = FactionCombatService.current().map(FactionCombatService::now).orElse(0L);
        data.addRegionalEvent(new com.newfrontiers.regional.RegionalEventRecord(UUID.randomUUID(),
                settlement.id(), "COMBAT_CASUALTY", "observed hostile combat death of " + record.name(),
                "settlement population reduced to " + Math.max(0, settlement.population() - 1)
                        + "; faction engagements recorded",
                "restore security and allow migration/recovery", tick));
        if (actor != null && actor.bloc() != null && !actor.bloc().isBlank() && !targetBlocBlank(record)
                && !actor.bloc().equals(record.blocId())) {
            ResourceLocation a = ResourceLocation.tryParse(actor.bloc());
            ResourceLocation b = ResourceLocation.tryParse(record.blocId());
            if (a != null && b != null) {
                int current = data.storedRelation(DiplomacyKey.of(a, b)).orElse(0);
                int next = Math.max(-100, Math.min(100, current - 2));
                data.setRelation(DiplomacyKey.of(a, b), next);
            }
        }
    }

    private static boolean targetBlocBlank(NpcRecord record) {
        return record.blocId() == null || record.blocId().isBlank();
    }

    private static Actor resolveActor(DamageSource source, String targetBloc) {
        if (source == null) {
            return null;
        }
        Entity attacker = source.getEntity();
        Entity direct = source.getDirectEntity();
        if (attacker instanceof NpcEntity actorNpc) {
            String bloc = FactionCombatRuntime.blocOf(actorNpc);
            if (bloc == null || bloc.isBlank()) {
                return null;
            }
            return new Actor(actorNpc.getUUID(), bloc, null, "NPC_ATTACK");
        }
        if (attacker instanceof Player player) {
            String bloc = FactionCombatRuntime.blocOfPlayerAssetOwner(player.getUUID());
            if (bloc.isBlank()) {
                return null;
            }
            boolean projectile = direct instanceof Projectile;
            return new Actor(player.getUUID(), bloc, player.getUUID(),
                    projectile ? "TURRET_HIT" : "OWNER_ATTACK");
        }
        return null;
    }

    private static String weapon(DamageSource source) {
        if (source == null) {
            return "";
        }
        Entity direct = source.getDirectEntity();
        if (direct != null) {
            try {
                return BuiltInRegistries.ENTITY_TYPE.getKey(direct.getType()).toString();
            } catch (RuntimeException ignored) {
                return direct.getClass().getSimpleName();
            }
        }
        return source.getMsgId();
    }

    private static String directType(DamageSource source) {
        if (source == null || source.getDirectEntity() == null) {
            return "none";
        }
        try {
            return BuiltInRegistries.ENTITY_TYPE.getKey(source.getDirectEntity().getType()).toString();
        } catch (RuntimeException e) {
            return source.getDirectEntity().getClass().getSimpleName();
        }
    }

    private record Actor(UUID entityId, String bloc, UUID playerId, String type) {
    }
}

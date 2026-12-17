// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.warfare;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.diplomacy.DiplomaticConflict;
import com.newfrontiers.diplomacy.ConflictStatus;
import com.newfrontiers.military.MilitaryAsset;
import com.newfrontiers.military.MilitaryOrganization;
import com.newfrontiers.npc.NpcEntity;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.tradecaravan.TradeCaravanEntity;
import com.newfrontiers.tradecaravan.TradeCaravanService;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiPredicate;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;

/**
 * Runtime faction identity, diplomacy and target-filter authority for Phase 11 combat.
 * Unknown/unlinked entities are never hostile; destruction uses actual damage event guards.
 */
public final class FactionCombatRuntime {
    private static volatile NewFrontiersWorldData data;

    private FactionCombatRuntime() {
    }

    public static void start(NewFrontiersWorldData worldData) {
        data = worldData;
    }

    public static void clear() {
        data = null;
    }

    public static NewFrontiersWorldData data() {
        return data;
    }

    public static NpcRecord record(NpcEntity entity) {
        NewFrontiersWorldData d = data;
        if (d == null || entity == null || entity.getNpcId() == null) {
            return null;
        }
        return d.npc(entity.getNpcId()).orElse(null);
    }

    public static String blocOf(NpcEntity entity) {
        NpcRecord record = record(entity);
        return record == null ? null : record.blocId();
    }

    public static boolean isHostileBlocs(String a, String b) {
        NewFrontiersWorldData d = data;
        return d != null && FactionDiplomacy.isHostile(d, a, b);
    }

    public static boolean isValidNpcTarget(NpcEntity attacker, LivingEntity target) {
        if (!(target instanceof NpcEntity other) || attacker == null || attacker == other) {
            return false;
        }
        return isValidNpcTarget(attacker.isAlive(), other.isAlive(), blocOf(attacker), blocOf(other),
                FactionCombatRuntime::isHostileBlocs);
    }

    /** Pure classification helper for NPC-vs-NPC hostility without Minecraft runtime state. */
    public static boolean isValidNpcTarget(boolean attackerAlive, boolean targetAlive, String attackerBloc,
            String targetBloc, BiPredicate<String, String> hostileBlocs) {
        if (!attackerAlive || !targetAlive || attackerBloc == null || targetBloc == null) {
            return false;
        }
        return !attackerBloc.equals(targetBloc) && hostileBlocs.test(attackerBloc, targetBloc);
    }

    /** Target categories preserved by central combat target validation. */
    public enum TargetKind {
        NPC,
        PLAYER,
        TRADE_CARAVAN,
        MOB,
        OTHER
    }

    /**
     * Pure centralized combat target classification. Dead/removed targets and non-hostile mobs or
     * unknown living entities are invalid; living players are preserved; hostile caravans and
     * hostile NPCs are valid; hostile mobs are valid when hostile/aggro.
     */
    public static boolean isValidCombatTarget(TargetKind kind, boolean attackerAlive, boolean targetAlive,
            boolean targetRemoved, boolean npcHostile, boolean caravanHostile, boolean hostileMob) {
        if (kind == null || !attackerAlive || !targetAlive || targetRemoved) {
            return false;
        }
        return switch (kind) {
            case NPC -> npcHostile;
            case PLAYER -> true;
            case TRADE_CARAVAN -> caravanHostile;
            case MOB -> hostileMob;
            case OTHER -> false;
        };
    }

    public static TargetKind classifyTarget(LivingEntity target) {
        if (target instanceof NpcEntity) {
            return TargetKind.NPC;
        }
        if (target instanceof Player) {
            return TargetKind.PLAYER;
        }
        if (target instanceof TradeCaravanEntity) {
            return TargetKind.TRADE_CARAVAN;
        }
        if (target instanceof Mob) {
            return TargetKind.MOB;
        }
        return TargetKind.OTHER;
    }

    public static boolean isHostileMobTarget(NpcEntity npc, LivingEntity target) {
        if (npc == null || target == null) {
            return false;
        }
        return target instanceof Enemy || npc.getLastHurtByMob() == target
                || (target instanceof Mob mob && mob.getTarget() == npc);
    }

    /** Single authority for whether an NPC may keep the given current target. */
    public static boolean isValidCombatTarget(NpcEntity npc, LivingEntity target) {
        if (npc == null || target == null || target == npc) {
            return false;
        }
        TargetKind kind = classifyTarget(target);
        boolean npcHostile = kind == TargetKind.NPC && isValidNpcTarget(npc, target);
        boolean caravanHostile = kind == TargetKind.TRADE_CARAVAN
                && TradeCaravanService.current()
                        .map(service -> service.isHostileToCaravan(npc, (TradeCaravanEntity) target))
                        .orElse(false);
        boolean hostileMob = kind == TargetKind.MOB && isHostileMobTarget(npc, target);
        return isValidCombatTarget(kind, npc.isAlive(), target.isAlive(), target.isRemoved(),
                npcHostile, caravanHostile, hostileMob);
    }

    public static boolean isValidTargetForPlayerAsset(UUID playerId, String weaponProjectile, NpcEntity target) {
        NewFrontiersWorldData d = data;
        if (d == null || playerId == null || target == null) {
            return false;
        }
        return isValidTargetForPlayerAsset(d, playerId, blocOf(target));
    }

    /** Pure player-asset target check; fails closed when owned assets have no resolvable relation. */
    static boolean isValidTargetForPlayerAsset(NewFrontiersWorldData d, UUID playerId, String targetBloc) {
        if (d == null || playerId == null || targetBloc == null) {
            return false;
        }
        boolean ownerHasAsset = false;
        for (MilitaryAsset asset : d.militaryAssets()) {
            if (!playerId.equals(asset.ownerPlayerId())) {
                continue;
            }
            ownerHasAsset = true;
            MilitaryOrganization org = d.militaryOrganization(asset.organizationId()).orElse(null);
            if (org == null) {
                continue;
            }
            SettlementRecord settlement = d.get(org.settlementId()).orElse(null);
            if (settlement == null) {
                continue;
            }
            if (FactionDiplomacy.isHostile(d, settlement.blocId(), targetBloc)) {
                return true;
            }
        }
        // Fail closed: an asset owner without any resolvable hostile relation cannot damage NPCs.
        return !ownerHasAsset;
    }

    public static boolean shouldBlockDamage(LivingEntity victim, DamageSource source) {
        if (!(victim instanceof NpcEntity npcVictim)) {
            return false;
        }
        if (source == null) {
            return false;
        }
        Entity attacker = source.getEntity();
        Entity direct = source.getDirectEntity();
        if (attacker instanceof NpcEntity npcAttacker) {
            return !isValidNpcTarget(npcAttacker, npcVictim);
        }
        if (attacker instanceof Player player) {
            // Only military-asset owners are constrained here; ordinary player combat remains vanilla.
            boolean ownsAsset = false;
            NewFrontiersWorldData d = data;
            if (d != null) {
                for (MilitaryAsset asset : d.militaryAssets()) {
                    if (player.getUUID().equals(asset.ownerPlayerId())) {
                        ownsAsset = true;
                        break;
                    }
                }
            }
            if (ownsAsset) {
                String projectile = direct == null ? "" :
                        net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(direct.getType()).toString();
                return !isValidTargetForPlayerAsset(player.getUUID(), projectile, npcVictim);
            }
        }
        return false;
    }

    public static String blocOfPlayerAssetOwner(UUID playerId) {
        NewFrontiersWorldData d = data;
        if (d == null || playerId == null) {
            return "";
        }
        for (MilitaryAsset asset : d.militaryAssets()) {
            if (!playerId.equals(asset.ownerPlayerId())) {
                continue;
            }
            MilitaryOrganization org = d.militaryOrganization(asset.organizationId()).orElse(null);
            if (org == null) {
                continue;
            }
            SettlementRecord settlement = d.get(org.settlementId()).orElse(null);
            if (settlement != null) {
                return settlement.blocId();
            }
        }
        return "";
    }

    public static Set<ResourceLocation> activeConflictBlocs() {
        NewFrontiersWorldData d = data;
        Set<ResourceLocation> blocs = new LinkedHashSet<>();
        if (d == null) {
            return blocs;
        }
        for (DiplomaticConflict conflict : d.conflicts()) {
            if (conflict.status() == ConflictStatus.ACTIVE) {
                blocs.addAll(conflict.participants());
            }
        }
        return blocs;
    }
}

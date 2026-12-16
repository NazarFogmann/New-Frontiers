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
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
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
        if (!attacker.isAlive() || !other.isAlive()) {
            return false;
        }
        String attackerBloc = blocOf(attacker);
        String targetBloc = blocOf(other);
        return attackerBloc != null && targetBloc != null && !attackerBloc.equals(targetBloc)
                && isHostileBlocs(attackerBloc, targetBloc);
    }

    public static boolean isValidTargetForPlayerAsset(UUID playerId, String weaponProjectile, NpcEntity target) {
        NewFrontiersWorldData d = data;
        if (d == null || playerId == null || target == null) {
            return false;
        }
        String targetBloc = blocOf(target);
        if (targetBloc == null) {
            return false;
        }
        boolean ownerHasAsset = false;
        for (MilitaryAsset asset : d.militaryAssets()) {
            if (!playerId.equals(asset.ownerPlayerId())) {
                continue;
            }
            MilitaryOrganization org = d.militaryOrganization(asset.organizationId()).orElse(null);
            if (org == null) {
                continue;
            }
            SettlementRecord settlement = d.get(org.settlementId()).orElse(null);
            if (settlement == null) {
                continue;
            }
            ownerHasAsset = true;
            if (isHostileBlocs(settlement.blocId(), targetBloc)) {
                return true;
            }
        }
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

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.armory;

import com.newfrontiers.core.config.NewFrontiersConfig;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.List;
import java.util.UUID;
import net.minecraft.resources.ResourceLocation;

/** Deterministic era/role equipment policy. Era comes from existing settlement stage. */
public final class ArmoryLoadoutPolicy {
    public static final ResourceLocation GLOCK = ResourceLocation.parse("superbwarfare:glock_17");
    public static final ResourceLocation MP443 = ResourceLocation.parse("superbwarfare:mp_443");
    public static final ResourceLocation AK47 = ResourceLocation.parse("superbwarfare:ak_47");
    public static final ResourceLocation M4 = ResourceLocation.parse("superbwarfare:m_4");
    public static final ResourceLocation SVD = ResourceLocation.parse("superbwarfare:svd");
    public static final ResourceLocation AWM = ResourceLocation.parse("superbwarfare:awm");
    public static final ResourceLocation RPG = ResourceLocation.parse("superbwarfare:rpg");
    public static final ResourceLocation HANDGUN_AMMO = ResourceLocation.parse("superbwarfare:handgun_ammo");
    public static final ResourceLocation RIFLE_AMMO = ResourceLocation.parse("superbwarfare:rifle_ammo");
    public static final ResourceLocation SNIPER_AMMO = ResourceLocation.parse("superbwarfare:sniper_ammo");
    public static final ResourceLocation RPG_AMMO = ResourceLocation.parse("superbwarfare:rpg_rocket_tbg");
    public static final ResourceLocation IRON_SWORD = ResourceLocation.parse("minecraft:iron_sword");
    public static final ResourceLocation CROSSBOW = ResourceLocation.parse("minecraft:crossbow");
    public static final ResourceLocation ARROW = ResourceLocation.parse("minecraft:arrow");

    public static final int HANDGUN_ROUNDS = 34;
    public static final int RIFLE_ROUNDS = 60;
    public static final int SNIPER_ROUNDS = 20;
    public static final int RPG_ROCKETS = 2;
    public static final int CROSSBOW_ARROWS = 16;

    private ArmoryLoadoutPolicy() {
    }

    public interface StockLookup {
        int count(ResourceLocation itemId);
    }

    public record Plan(NpcRole role, boolean modernEra, ResourceLocation weaponId,
                       ResourceLocation ammoId, int weaponCount, int ammoCount, String reason) {
        public boolean armed() {
            return weaponId != null && weaponCount > 0;
        }
    }

    public static boolean isModernEra(SettlementRecord settlement) {
        if (settlement == null) return false;
        return settlement.stage() == SettlementStage.TOWN
                || settlement.stage() == SettlementStage.INDUSTRIAL_CENTER;
    }

    public static boolean preindustrialPistolEligible(UUID npcId) {
        if (npcId == null) return false;
        int percent = 5;
        try {
            percent = NewFrontiersConfig.ARMORY_PREINDUSTRIAL_PISTOL_PERCENT.get();
        } catch (RuntimeException ignored) {
        }
        percent = Math.max(0, Math.min(10, percent));
        if (percent <= 0) return false;
        int bucket = Math.floorMod(npcId.hashCode(), 100);
        return bucket < percent;
    }

    public static Plan plan(UUID npcId, NpcRole role, boolean modernEra, String factionId, StockLookup stock) {
        NpcRole effective = role == null ? NpcRole.CIVILIAN : role;
        if (!modernEra) {
            // Preindustrial settlements never receive modern military weapon categories.
            if (preindustrialPistolEligible(npcId)) {
                Plan pistol = handgunPlan(effective, false, stock, 17, "preindustrial 5% pistol exception");
                if (pistol != null) return pistol;
            }
            return preindustrialMeleePlan(effective, stock);
        }
        Plan selected = switch (effective) {
            case CIVILIAN -> handgunPlan(effective, true, stock, HANDGUN_ROUNDS, "modern civilian handgun");
            case GUARD -> {
                Plan handgun = handgunPlan(effective, true, stock, HANDGUN_ROUNDS, "guard handgun");
                yield handgun != null ? handgun : standardRiflePlan(effective, factionId, stock, "guard rifle fallback");
            }
            case RIFLEMAN -> standardRiflePlan(effective, factionId, stock, "rifleman");
            case SNIPER -> sniperPlan(effective, stock);
            case ANTI_ARMOR -> rocketPlan(effective, stock);
        };
        return selected != null ? selected : new Plan(effective, true, null, null, 0, 0,
                "insufficient faction armory stock");
    }

    private static Plan handgunPlan(NpcRole role, boolean modernEra, StockLookup stock, int reserve, String reason) {
        boolean glockFirst = (role.ordinal() % 2) == 0;
        for (ResourceLocation weapon : glockFirst ? List.of(GLOCK, MP443) : List.of(MP443, GLOCK)) {
            int weaponStock = stock.count(weapon);
            int ammoStock = stock.count(HANDGUN_AMMO);
            if (weaponStock >= 1 && ammoStock >= 1) {
                return new Plan(role, modernEra, weapon, HANDGUN_AMMO, 1, Math.min(reserve, ammoStock), reason);
            }
        }
        return null;
    }

    private static Plan standardRiflePlan(NpcRole role, String factionId, StockLookup stock, String reason) {
        boolean eastern = factionId != null && (factionId.contains("eastern_pact") || factionId.contains("soviet")
                || factionId.contains("chinese"));
        for (ResourceLocation weapon : eastern ? List.of(AK47, M4) : List.of(M4, AK47)) {
            int weaponStock = stock.count(weapon);
            int ammoStock = stock.count(RIFLE_AMMO);
            if (weaponStock >= 1 && ammoStock >= 1) {
                return new Plan(role, true, weapon, RIFLE_AMMO, 1, Math.min(RIFLE_ROUNDS, ammoStock), reason);
            }
        }
        return null;
    }

    private static Plan sniperPlan(NpcRole role, StockLookup stock) {
        int ammoStock = stock.count(SNIPER_AMMO);
        for (ResourceLocation weapon : List.of(SVD, AWM)) {
            if (stock.count(weapon) >= 1 && ammoStock >= 1) {
                return new Plan(role, true, weapon, SNIPER_AMMO, 1, Math.min(SNIPER_ROUNDS, ammoStock), "sniper");
            }
        }
        return null;
    }

    private static Plan rocketPlan(NpcRole role, StockLookup stock) {
        if (stock.count(RPG) >= 1 && stock.count(RPG_AMMO) >= 1) {
            return new Plan(role, true, RPG, RPG_AMMO, 1, Math.min(RPG_ROCKETS, stock.count(RPG_AMMO)),
                    "anti-armor specialist");
        }
        return null;
    }

    private static Plan preindustrialMeleePlan(NpcRole role, StockLookup stock) {
        int arrows = stock.count(ARROW);
        if (stock.count(CROSSBOW) >= 1 && arrows >= 1) {
            return new Plan(role, false, CROSSBOW, ARROW, 1, Math.min(CROSSBOW_ARROWS, arrows), "preindustrial crossbow");
        }
        if (stock.count(IRON_SWORD) >= 1) {
            return new Plan(role, false, IRON_SWORD, null, 1, 0, "preindustrial melee");
        }
        return new Plan(role, false, null, null, 0, 0, "insufficient faction armory stock");
    }
}

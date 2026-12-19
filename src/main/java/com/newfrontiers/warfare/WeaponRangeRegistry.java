// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.warfare;

import java.util.Locale;
import java.util.Map;
import net.minecraft.resources.ResourceLocation;

/**
 * Single authoritative engagement-range catalogue for NPC weapons. Distances are blocks between
 * shooter eye position and target body center, measured on the server at the firing decision.
 */
public final class WeaponRangeRegistry {
    public enum Category {
        MELEE(3.0),
        PISTOL(10.0),
        SMG(15.0),
        SHOTGUN(15.0),
        ASSAULT_RIFLE(20.0),
        CROSSBOW(20.0),
        LMG(25.0),
        DMR(30.0),
        SNIPER(40.0),
        ROCKET(40.0),
        EXPLOSIVE(40.0),
        VEHICLE_MOUNTED(100.0),
        MORTAR(Double.POSITIVE_INFINITY),
        UNKNOWN(10.0);

        private final double rangeBlocks;

        Category(double rangeBlocks) {
            this.rangeBlocks = rangeBlocks;
        }

        public double maxRangeBlocks() {
            return rangeBlocks;
        }
    }

    private static final Map<String, Category> BY_ID = Map.ofEntries(
            // Pistols / sidearms
            Map.entry("superbwarfare:glock_17", Category.PISTOL),
            Map.entry("superbwarfare:glock_18", Category.PISTOL),
            Map.entry("superbwarfare:m_1911", Category.PISTOL),
            Map.entry("superbwarfare:mp_443", Category.PISTOL),
            Map.entry("superbwarfare:taser", Category.PISTOL),
            // SMGs
            Map.entry("superbwarfare:mp_5", Category.SMG),
            Map.entry("superbwarfare:vector", Category.SMG),
            Map.entry("superbwarfare:ql_1031", Category.SMG),
            Map.entry("superbwarfare:insidious", Category.SMG),
            // Shotguns
            Map.entry("superbwarfare:aa_12", Category.SHOTGUN),
            Map.entry("superbwarfare:m_870", Category.SHOTGUN),
            Map.entry("superbwarfare:homemade_shotgun", Category.SHOTGUN),
            // Assault rifles
            Map.entry("superbwarfare:ak_47", Category.ASSAULT_RIFLE),
            Map.entry("superbwarfare:ak_12", Category.ASSAULT_RIFLE),
            Map.entry("superbwarfare:hk_416", Category.ASSAULT_RIFLE),
            Map.entry("superbwarfare:m_4", Category.ASSAULT_RIFLE),
            Map.entry("superbwarfare:qbz_191", Category.ASSAULT_RIFLE),
            Map.entry("superbwarfare:qbz_95", Category.ASSAULT_RIFLE),
            Map.entry("superbwarfare:secondary_cataclysm", Category.ASSAULT_RIFLE),
            // LMG / heavy machine guns
            Map.entry("superbwarfare:rpk", Category.LMG),
            Map.entry("superbwarfare:m_60", Category.LMG),
            Map.entry("superbwarfare:m_2_hb", Category.LMG),
            Map.entry("superbwarfare:minigun", Category.LMG),
            Map.entry("superbwarfare:devotion", Category.LMG),
            // DMR / battle rifles
            Map.entry("superbwarfare:mk_14", Category.DMR),
            Map.entry("superbwarfare:sks", Category.DMR),
            Map.entry("superbwarfare:marlin", Category.DMR),
            Map.entry("superbwarfare:bocek", Category.CROSSBOW),
            // Sniper / anti-materiel
            Map.entry("superbwarfare:awm", Category.SNIPER),
            Map.entry("superbwarfare:svd", Category.SNIPER),
            Map.entry("superbwarfare:k_98", Category.SNIPER),
            Map.entry("superbwarfare:m_98b", Category.SNIPER),
            Map.entry("superbwarfare:mosin_nagant", Category.SNIPER),
            Map.entry("superbwarfare:ntw_20", Category.SNIPER),
            Map.entry("superbwarfare:hunting_rifle", Category.SNIPER),
            // Rockets / grenade launchers
            Map.entry("superbwarfare:rpg", Category.ROCKET),
            Map.entry("superbwarfare:javelin", Category.ROCKET),
            Map.entry("superbwarfare:igla_9k38", Category.ROCKET),
            Map.entry("superbwarfare:m_79", Category.EXPLOSIVE),
            Map.entry("minecraft:crossbow", Category.CROSSBOW),
            Map.entry("minecraft:bow", Category.CROSSBOW),
            Map.entry("minecraft:iron_sword", Category.MELEE),
            Map.entry("minecraft:wooden_sword", Category.MELEE),
            Map.entry("minecraft:stone_sword", Category.MELEE),
            Map.entry("minecraft:diamond_sword", Category.MELEE),
            Map.entry("minecraft:netherite_sword", Category.MELEE)
    );

    private WeaponRangeRegistry() {
    }

    public static Category classify(ResourceLocation weaponId) {
        if (weaponId == null) return Category.UNKNOWN;
        String id = weaponId.toString().toLowerCase(Locale.ROOT);
        Category known = BY_ID.get(id);
        if (known != null) return known;
        if (id.contains("mortar")) return Category.MORTAR;
        if (id.contains("rpg") || id.contains("rocket") || id.contains("launcher")) return Category.ROCKET;
        if (id.contains("sniper") || id.contains("awm") || id.contains("svd")) return Category.SNIPER;
        if (id.contains("pistol") || id.contains("handgun") || id.contains("glock")) return Category.PISTOL;
        if (id.contains("shotgun")) return Category.SHOTGUN;
        if (id.contains("smg") || id.contains("mp_")) return Category.SMG;
        if (id.contains("rifle")) return Category.ASSAULT_RIFLE;
        return Category.UNKNOWN;
    }

    public static double maxEngagementRange(ResourceLocation weaponId) {
        return classify(weaponId).maxRangeBlocks();
    }

    public static double maxEngagementRange(net.minecraft.world.item.ItemStack stack) {
        if (stack == null || stack.isEmpty()) return Category.MELEE.maxRangeBlocks();
        return maxEngagementRange(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()));
    }

    public static double vehicleMountedRange() {
        return Category.VEHICLE_MOUNTED.maxRangeBlocks();
    }

    /** Squared blocks between shooter eye position and target body center. */
    public static double engagementDistanceSqr(net.minecraft.world.entity.Entity shooter,
                                                net.minecraft.world.entity.Entity target) {
        if (shooter == null || target == null) return Double.POSITIVE_INFINITY;
        net.minecraft.world.phys.Vec3 eye = shooter.getEyePosition();
        if (eye == null) eye = shooter.position().add(0.0D, shooter.getEyeHeight(), 0.0D);
        net.minecraft.world.phys.Vec3 center = target.position()
                .add(0.0D, Math.max(0.1D, target.getBbHeight() * 0.5D), 0.0D);
        return eye.distanceToSqr(center);
    }

    /** Inclusive boundary check: distance exactly equal to max range is allowed. */
    public static boolean withinEngagementDistanceSqr(double distanceSqr, double maxRangeBlocks) {
        if (Double.isNaN(distanceSqr) || maxRangeBlocks < 0.0D) return false;
        if (Double.isInfinite(maxRangeBlocks)) return true;
        return distanceSqr <= maxRangeBlocks * maxRangeBlocks;
    }

    public static boolean withinEngagementRange(net.minecraft.world.entity.Entity shooter,
                                                net.minecraft.world.entity.Entity target,
                                                net.minecraft.world.item.ItemStack weapon) {
        return withinEngagementDistanceSqr(engagementDistanceSqr(shooter, target), maxEngagementRange(weapon));
    }

    public static Map<String, Category> catalogue() {
        return BY_ID;
    }
}

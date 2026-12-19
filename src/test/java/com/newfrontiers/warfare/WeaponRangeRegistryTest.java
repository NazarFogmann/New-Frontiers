// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.warfare;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

class WeaponRangeRegistryTest {
    private static ResourceLocation id(String path) {
        return ResourceLocation.parse("superbwarfare:" + path);
    }

    @Test
    void explicitCategoriesAndBoundaries() {
        assertEquals(10.0, WeaponRangeRegistry.maxEngagementRange(id("glock_17")));
        assertEquals(20.0, WeaponRangeRegistry.maxEngagementRange(id("m_4")));
        assertEquals(20.0, WeaponRangeRegistry.maxEngagementRange(id("ak_47")));
        assertEquals(20.0, WeaponRangeRegistry.maxEngagementRange(ResourceLocation.parse("minecraft:crossbow")));
        assertEquals(40.0, WeaponRangeRegistry.maxEngagementRange(id("awm")));
        assertEquals(40.0, WeaponRangeRegistry.maxEngagementRange(id("rpg")));
        assertEquals(100.0, WeaponRangeRegistry.vehicleMountedRange());
        assertEquals(Double.POSITIVE_INFINITY, WeaponRangeRegistry.maxEngagementRange(id("mortar")));
        assertEquals(10.0, WeaponRangeRegistry.maxEngagementRange(ResourceLocation.parse("mod:unknown_weapon")));
        // Practical boundary semantics used by the firing gate: <= max allowed, > max rejected.
        double pistol = WeaponRangeRegistry.maxEngagementRange(id("glock_17"));
        assertTrue(9.99 * 9.99 <= pistol * pistol);
        assertTrue(10.01 * 10.01 > pistol * pistol);
        double rifle = WeaponRangeRegistry.maxEngagementRange(id("m_4"));
        assertTrue(19.99 * 19.99 <= rifle * rifle);
        assertTrue(20.01 * 20.01 > rifle * rifle);
        double sniper = WeaponRangeRegistry.maxEngagementRange(id("awm"));
        assertTrue(40.01 * 40.01 > sniper * sniper);
    }

    @Test
    void catalogueClassifiesAllKnownIds() {
        assertTrue(WeaponRangeRegistry.catalogue().size() >= 40);
        assertEquals(WeaponRangeRegistry.Category.PISTOL, WeaponRangeRegistry.classify(id("m_1911")));
        assertEquals(WeaponRangeRegistry.Category.DMR, WeaponRangeRegistry.classify(id("mk_14")));
        assertEquals(WeaponRangeRegistry.Category.LMG, WeaponRangeRegistry.classify(id("m_60")));
        assertEquals(WeaponRangeRegistry.Category.SHOTGUN, WeaponRangeRegistry.classify(id("m_870")));
        assertEquals(WeaponRangeRegistry.Category.UNKNOWN, WeaponRangeRegistry.classify(ResourceLocation.parse("mod:thing")));
    }

    @Test
    void inclusiveRangeHelperUsesDocumentedBoundariesForEveryCategory() {
        for (WeaponRangeRegistry.Category category : WeaponRangeRegistry.Category.values()) {
            double r = category.maxRangeBlocks();
            if (Double.isInfinite(r)) {
                assertTrue(WeaponRangeRegistry.withinEngagementDistanceSqr(1.0e12D, r), "native unlimited " + category);
                continue;
            }
            assertTrue(WeaponRangeRegistry.withinEngagementDistanceSqr((r - 0.01D) * (r - 0.01D), r),
                    "just inside " + category);
            assertTrue(WeaponRangeRegistry.withinEngagementDistanceSqr(r * r, r), "exact boundary " + category);
            assertTrue(!WeaponRangeRegistry.withinEngagementDistanceSqr((r + 0.01D) * (r + 0.01D), r),
                    "just outside " + category);
        }
        assertTrue(!WeaponRangeRegistry.withinEngagementDistanceSqr(Double.NaN, 10.0D));
        assertEquals(3.0D, WeaponRangeRegistry.maxEngagementRange((net.minecraft.world.item.ItemStack) null));
        assertEquals(3.0D, WeaponRangeRegistry.Category.MELEE.maxRangeBlocks());
        assertEquals(100.0D, WeaponRangeRegistry.Category.VEHICLE_MOUNTED.maxRangeBlocks());
    }
}

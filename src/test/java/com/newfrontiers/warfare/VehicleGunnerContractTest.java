// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.warfare;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.military.SuperbWarfareAdapter;
import java.util.function.BiPredicate;
import org.junit.jupiter.api.Test;

/** Generation 3.1 autonomous vehicle gunner decision contracts. */
class VehicleGunnerContractTest {
    private static boolean hostile(String a, String b) {
        return "newfrontiers:new_world_union".equals(a) && "newfrontiers:eastern_pact".equals(b)
                || "newfrontiers:eastern_pact".equals(a) && "newfrontiers:new_world_union".equals(b);
    }

    @Test
    void inclusiveVehicleMountedRangeBoundary() {
        double range = WeaponRangeRegistry.vehicleMountedRange();
        assertTrue(range == 100.0D);
        for (double distance : new double[] {50.0D, 99.0D, 99.9999D, 100.0D}) {
            assertTrue(WeaponRangeRegistry.withinEngagementDistanceSqr(distance * distance, range),
                    "allowed inclusive at " + distance);
        }
        for (double distance : new double[] {100.0001D, 100.02D, 101.0D, 120.0D}) {
            assertFalse(WeaponRangeRegistry.withinEngagementDistanceSqr(distance * distance, range),
                    "rejected beyond 100 at " + distance);
        }
        assertTrue(WeaponRangeRegistry.withinEngagementDistanceSqr(0.0D, range));
        assertFalse(WeaponRangeRegistry.withinEngagementDistanceSqr(Double.NaN, range));
        assertFalse(WeaponRangeRegistry.withinEngagementDistanceSqr(Double.POSITIVE_INFINITY, range));
    }

    @Test
    void targetFilteringRejectsFriendlyNeutralDeadAndSameBloc() {
        BiPredicate<String, String> hostile = VehicleGunnerContractTest::hostile;
        String own = "newfrontiers:new_world_union";
        String enemy = "newfrontiers:eastern_pact";
        String neutral = "newfrontiers:european_colonial_league";
        assertTrue(FactionCombatRuntime.isValidNpcTarget(true, true, own, enemy, hostile));
        assertFalse(FactionCombatRuntime.isValidNpcTarget(true, true, own, own, hostile));
        assertFalse(FactionCombatRuntime.isValidNpcTarget(true, true, own, neutral, hostile));
        assertFalse(FactionCombatRuntime.isValidNpcTarget(false, true, own, enemy, hostile));
        assertFalse(FactionCombatRuntime.isValidNpcTarget(true, false, own, enemy, hostile));
        assertFalse(FactionCombatRuntime.isValidNpcTarget(true, true, null, enemy, hostile));
        assertFalse(FactionCombatRuntime.isValidNpcTarget(true, true, own, null, hostile));
    }

    @Test
    void manualNativePathAndUnavailableStationDegradeWithoutClaimingSuccess() {
        SuperbWarfareAdapter unavailable = new SuperbWarfareAdapter() {
            @Override
            public boolean available() {
                return false;
            }

            @Override
            public java.util.List<String> autoAimTowerTypes() {
                return java.util.List.of();
            }

            @Override
            public java.util.Optional<AssetSnapshot> spawnAutoAimTower(net.minecraft.server.level.ServerLevel level,
                    net.minecraft.core.BlockPos pos, java.util.UUID ownerPlayerId, String preferredType) {
                return java.util.Optional.empty();
            }

            @Override
            public java.util.Optional<AssetSnapshot> inspect(net.minecraft.server.level.ServerLevel level,
                    java.util.UUID entityId) {
                return java.util.Optional.empty();
            }

            @Override
            public java.util.Optional<AssetSnapshot> inspectEntity(net.minecraft.world.entity.Entity entity) {
                return java.util.Optional.empty();
            }

            @Override
            public boolean isSuperbWarfareEntity(net.minecraft.world.entity.Entity entity) {
                return false;
            }
        };
        assertTrue(unavailable.aiGunnerSeatIndex(null, null) < 0);
        assertTrue(unavailable.seatWeaponName(null, null, 1).isEmpty());
        assertTrue(unavailable.stationState(null, null, "MG1").loadedAmmo() == 0);
        assertFalse(unavailable.stationState(null, null, "MG1").available());
        SuperbWarfareAdapter.FireResult direct = unavailable.fireStation(null, null, null, "MG1", null);
        assertFalse(direct.supported() && direct.fired());
    }
}

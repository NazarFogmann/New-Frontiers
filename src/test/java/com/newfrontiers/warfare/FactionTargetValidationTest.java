// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.warfare;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.diplomacy.ConflictStatus;
import com.newfrontiers.diplomacy.ConflictType;
import com.newfrontiers.diplomacy.DiplomaticConflict;
import com.newfrontiers.military.MilitaryAsset;
import com.newfrontiers.military.MilitaryAssetStatus;
import com.newfrontiers.military.MilitaryOrganization;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class FactionTargetValidationTest {
    private static final String BLOC_A = "newfrontiers:new_world_union";
    private static final String BLOC_B = "newfrontiers:european_colonial_league";

    @Test
    void pureTargetClassificationPreservesValidTargetsAndRejectsInvalidOnes() {
        // Attacker dead/inactive or target dead/removed is always invalid.
        assertFalse(FactionCombatRuntime.isValidCombatTarget(FactionCombatRuntime.TargetKind.PLAYER,
                false, true, false, false, false, false));
        assertFalse(FactionCombatRuntime.isValidCombatTarget(FactionCombatRuntime.TargetKind.PLAYER,
                true, false, false, false, false, false));
        assertFalse(FactionCombatRuntime.isValidCombatTarget(FactionCombatRuntime.TargetKind.PLAYER,
                true, true, true, false, false, false));

        // NPC target requires hostile relation; player target only requires being alive.
        assertTrue(FactionCombatRuntime.isValidCombatTarget(FactionCombatRuntime.TargetKind.NPC,
                true, true, false, true, false, false));
        assertFalse(FactionCombatRuntime.isValidCombatTarget(FactionCombatRuntime.TargetKind.NPC,
                true, true, false, false, false, false));
        assertTrue(FactionCombatRuntime.isValidCombatTarget(FactionCombatRuntime.TargetKind.PLAYER,
                true, true, false, false, false, false));

        // Caravans require hostility; mobs require Enemy/aggro classification; others are invalid.
        assertTrue(FactionCombatRuntime.isValidCombatTarget(FactionCombatRuntime.TargetKind.TRADE_CARAVAN,
                true, true, false, false, true, false));
        assertFalse(FactionCombatRuntime.isValidCombatTarget(FactionCombatRuntime.TargetKind.TRADE_CARAVAN,
                true, true, false, false, false, false));
        assertTrue(FactionCombatRuntime.isValidCombatTarget(FactionCombatRuntime.TargetKind.MOB,
                true, true, false, false, false, true));
        assertFalse(FactionCombatRuntime.isValidCombatTarget(FactionCombatRuntime.TargetKind.MOB,
                true, true, false, false, false, false));
        assertFalse(FactionCombatRuntime.isValidCombatTarget(FactionCombatRuntime.TargetKind.OTHER,
                true, true, false, true, true, true));
    }

    @Test
    void pureNpcHostilityRequiresAliveDifferentBlocsAndActiveHostility() {
        java.util.function.BiPredicate<String, String> war = (a, b) -> BLOC_A.equals(a) && BLOC_B.equals(b);
        assertTrue(FactionCombatRuntime.isValidNpcTarget(true, true, BLOC_A, BLOC_B, war));
        assertFalse(FactionCombatRuntime.isValidNpcTarget(false, true, BLOC_A, BLOC_B, war));
        assertFalse(FactionCombatRuntime.isValidNpcTarget(true, false, BLOC_A, BLOC_B, war));
        assertFalse(FactionCombatRuntime.isValidNpcTarget(true, true, BLOC_A, BLOC_A, war));
        assertFalse(FactionCombatRuntime.isValidNpcTarget(true, true, BLOC_B, BLOC_A, war));
        assertFalse(FactionCombatRuntime.isValidNpcTarget(true, true, null, BLOC_B, war));
    }

    @Test
    void validationWindowIsBoundedAndEventuallyCoversEveryLoadedNpc() {
        assertEquals(new FactionCombatService.ValidationWindow(0, 0, 0),
                FactionCombatService.validationWindow(0, 7, 128));
        assertEquals(new FactionCombatService.ValidationWindow(0, 3, 0),
                FactionCombatService.validationWindow(3, 0, 128));
        assertEquals(new FactionCombatService.ValidationWindow(0, 0, 0),
                FactionCombatService.validationWindow(0, -3, 128));

        int total = 300;
        int cursor = 0;
        Set<Integer> seen = new HashSet<>();
        int passes = 0;
        while (seen.size() < total && passes < 10) {
            FactionCombatService.ValidationWindow window = FactionCombatService.validationWindow(total, cursor, 128);
            assertTrue(window.count() <= 128 && window.count() > 0);
            for (int i = 0; i < window.count(); i++) {
                seen.add((window.start() + i) % total);
            }
            cursor = window.nextCursor();
            passes++;
        }
        assertEquals(total, seen.size(), "round-robin cursor must cover every loaded NPC");
        assertTrue(passes <= 3, "bounded passes expected, got " + passes);
        FactionCombatService.ValidationWindow wrapped = FactionCombatService.validationWindow(total, -1, 128);
        assertEquals(299, wrapped.start());
    }

    @Test
    void playerAssetTargetingFailsClosedWhenRelationCannotBeResolved() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID playerId = UUID.randomUUID();
        // Players without military assets keep ordinary unconstrained combat.
        assertTrue(FactionCombatRuntime.isValidTargetForPlayerAsset(data, playerId, BLOC_B));

        // Asset owned by player, but organization/settlement chain unresolved: fail closed.
        data.addMilitaryAsset(asset(playerId, UUID.randomUUID(), UUID.randomUUID()));
        assertFalse(FactionCombatRuntime.isValidTargetForPlayerAsset(data, playerId, BLOC_B),
                "unresolved asset relation must fail closed");

        // Organization exists but settlement is missing: still unresolved, still fail closed.
        UUID settlementId = UUID.randomUUID();
        UUID orgId = UUID.randomUUID();
        data.addMilitaryOrganization(new MilitaryOrganization(orgId, settlementId, BLOC_A, "Garrison",
                "GARRISON", "ACTIVE", 0L, 0L, ""));
        data.addMilitaryAsset(asset(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()));
        assertFalse(FactionCombatRuntime.isValidTargetForPlayerAsset(data, playerId, BLOC_B));

        // Different player with resolvable non-hostile bloc: asset owner is constrained to false.
        NewFrontiersWorldData resolved = NewFrontiersWorldData.empty();
        UUID settlement = UUID.randomUUID();
        resolved.add(new SettlementRecord(settlement, "Town", "newfrontiers:north_american", BLOC_A,
                Level.OVERWORLD, BlockPos.ZERO, SettlementStage.CAMP, 1, 0L));
        UUID resolvedOrg = UUID.randomUUID();
        resolved.addMilitaryOrganization(new MilitaryOrganization(resolvedOrg, settlement, BLOC_A,
                "Garrison", "GARRISON", "ACTIVE", 0L, 0L, ""));
        resolved.addMilitaryAsset(asset(playerId, resolvedOrg, settlement));
        assertFalse(FactionCombatRuntime.isValidTargetForPlayerAsset(resolved, playerId, BLOC_B),
                "resolved non-hostile relation remains blocked");

        // Active diplomatic conflict makes the resolvable hostile relation allow targeting.
        ResourceLocation a = ResourceLocation.parse(BLOC_A);
        ResourceLocation b = ResourceLocation.parse(BLOC_B);
        resolved.addConflict(new DiplomaticConflict(UUID.randomUUID(), ConflictType.DIPLOMATIC_TENSION,
                ConflictStatus.ACTIVE, a, Set.of(a, b), 1L, 1L, 0L, "war"));
        assertTrue(FactionCombatRuntime.isValidTargetForPlayerAsset(resolved, playerId, BLOC_B));
    }

    private static MilitaryAsset asset(UUID owner, UUID organizationId, UUID settlementId) {
        return new MilitaryAsset(UUID.randomUUID(), organizationId, settlementId, UUID.randomUUID(),
                "test:asset", Level.OVERWORLD, BlockPos.ZERO, MilitaryAssetStatus.ACTIVE, 1.0F, 1.0F,
                0, owner, 0L, 0L, 0L, "test asset");
    }
}

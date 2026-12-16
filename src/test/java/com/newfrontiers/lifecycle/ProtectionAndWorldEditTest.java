// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.lifecycle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.protection.ProtectionService;
import com.newfrontiers.protection.WorldEditAdapter;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import com.newfrontiers.settlement.TerritoryPlan;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class ProtectionAndWorldEditTest {
    @AfterEach
    void cleanup() {
        ProtectionService.clear();
        WorldEditAdapter.clear();
    }

    private static TerritoryPlan plan(UUID id, int minX, int minZ, int maxX, int maxZ) {
        return new TerritoryPlan(id, Level.OVERWORLD.location().toString(), new BlockPos(minX, 64, minZ),
                minX, minZ, maxX, maxZ,
                List.of(new TerritoryPlan.Vertex(minX, minZ), new TerritoryPlan.Vertex(maxX, minZ),
                        new TerritoryPlan.Vertex(maxX, maxZ), new TerritoryPlan.Vertex(minX, maxZ)),
                60, 70, 64, 100, 10, 0, 0, 0, 30, 30, "", "", 0, 0, 0, true, "prepared", 10L);
    }

    private static void addSettlement(NewFrontiersWorldData data, UUID id, String name, String bloc) throws Exception {
        data.add(new SettlementRecord(id, name, "newfrontiers:north_american", bloc, Level.OVERWORLD,
                new BlockPos(100, 64, 100), SettlementStage.TOWN, 0, 1L));
    }

    @Test
    void territoryBoundariesAdjacentClaimsAndDestructionReleaseClaims() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        addSettlement(data, a, "West", "newfrontiers:new_world_union");
        addSettlement(data, b, "East", "newfrontiers:european_colonial_league");
        data.putTerritoryPlan(plan(a, 0, 0, 10, 10));
        data.putTerritoryPlan(plan(b, 11, 0, 21, 10));
        ProtectionService service = ProtectionService.start(data, null);
        assertEquals(a, service.claimAt(Level.OVERWORLD, new BlockPos(1, 64, 1)).orElseThrow().settlementId());
        assertEquals(a, service.claimAt(Level.OVERWORLD, new BlockPos(9, 64, 9)).orElseThrow().settlementId());
        assertEquals(b, service.claimAt(Level.OVERWORLD, new BlockPos(12, 64, 1)).orElseThrow().settlementId());
        assertTrue(service.claimAt(Level.OVERWORLD, new BlockPos(22, 64, 0)).isEmpty());
        assertTrue(service.isProtected(Level.OVERWORLD, new BlockPos(5, 64, 5)));
        assertFalse(service.environmentMayModify(Level.OVERWORLD, new BlockPos(5, 64, 5)));
        assertTrue(service.environmentMayModify(Level.OVERWORLD, new BlockPos(50, 64, 50)));
        // Partially damaged/depopulated settlement still protected until lifecycle terminal.
        SettlementLifecycleRecord life = data.lifecycle(a).orElseThrow();
        data.putLifecycle(life.withState(SettlementLifecycleState.UNDER_ATTACK, null, "under attack", 2L));
        assertTrue(service.isProtected(Level.OVERWORLD, new BlockPos(5, 64, 5)));
        // Explicit destruction state releases the claim even though the physical record/buildings remain.
        data.putLifecycle(life.withState(SettlementLifecycleState.DESTROYED, null, "destroyed", 3L));
        assertTrue(service.claimAt(Level.OVERWORLD, new BlockPos(5, 64, 5)).isEmpty());
        assertEquals(b, service.claimAt(Level.OVERWORLD, new BlockPos(15, 64, 5)).orElseThrow().settlementId());
    }

    @Test
    void ownerAndExplicitAdminBypassAuthorizationAreSeparateFromOrdinaryPlayers() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID id = UUID.randomUUID(), owner = UUID.randomUUID(), admin = UUID.randomUUID(), stranger = UUID.randomUUID();
        addSettlement(data, id, "Owned", "newfrontiers:new_world_union");
        ProtectionService service = ProtectionService.start(data, null);
        SettlementLifecycleRecord life = data.lifecycle(id).orElseThrow();
        data.putLifecycle(life.withOwner(owner, 2L));
        assertTrue(service.isAuthorizedId(owner, id, false));
        assertFalse(service.isAuthorizedId(stranger, id, false));
        assertFalse(service.isAuthorizedId(admin, id, false), "bypass must be explicit and permission-qualified");
        data.setProtectionBypass(admin, true);
        assertTrue(service.isAuthorizedAdminId(admin, true));
        assertFalse(service.isAuthorizedAdminId(admin, false), "operator permission is required for bypass");
        assertTrue(service.isAuthorizedId(admin, id, true));
        assertFalse(service.isAuthorizedId(stranger, id, true));
        // No owner player model default: protected even though no owner is assigned.
        UUID orphan = UUID.randomUUID();
        addSettlement(data, orphan, "Orphan", "newfrontiers:new_world_union");
        assertFalse(service.isAuthorizedId(stranger, orphan, false));
        assertFalse(service.isAuthorizedId(owner, orphan, false));
    }

    @Test
    void worldEditAdapterVersionGatesAndMissingApiFailSafely() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        ProtectionService protection = ProtectionService.start(data, null);
        assertEquals("7.3.8", WorldEditAdapter.SUPPORTED_VERSION);
        assertTrue(WorldEditAdapter.isSupportedVersion("7.3.8"));
        assertTrue(WorldEditAdapter.isSupportedVersion("v7.3.8"));
        assertTrue(WorldEditAdapter.isSupportedVersion("7.3.8+6939-7d32b45"));
        assertFalse(WorldEditAdapter.isSupportedVersion("7.3.80"));
        assertFalse(WorldEditAdapter.isSupportedVersion("7.2.0"));
        assertFalse(WorldEditAdapter.isSupportedVersion("7.4.1"));
        assertFalse(WorldEditAdapter.isSupportedVersion(""));
        WorldEditAdapter absent = WorldEditAdapter.start(protection, null, null);
        assertEquals(WorldEditAdapter.Status.ABSENT, absent.status());
        WorldEditAdapter unsupported = WorldEditAdapter.start(protection, null, "7.2.0");
        assertEquals(WorldEditAdapter.Status.UNSUPPORTED_VERSION, unsupported.status());
        assertTrue(unsupported.detail().contains("not registered"));
        WorldEditAdapter failed = WorldEditAdapter.start(protection, null, "7.3.8",
                ClassLoader.getPlatformClassLoader());
        assertEquals(WorldEditAdapter.Status.INIT_FAILED, failed.status());
        assertTrue(failed.detail().contains("core protection remains active"));
        assertNotNullDetail(failed);
        // Core protection still works independently after adapter failure/absence.
        UUID id = UUID.randomUUID();
        addSettlement(data, id, "Core", "newfrontiers:new_world_union");
        data.putTerritoryPlan(plan(id, 0, 0, 10, 10));
        ProtectionService current = ProtectionService.current().orElseThrow();
        assertTrue(current.isProtected(Level.OVERWORLD, new BlockPos(2, 64, 2)));
    }

    private static void assertNotNullDetail(WorldEditAdapter adapter) {
        assertTrue(adapter.detail() != null && !adapter.detail().isBlank());
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.lifecycle.DestructionRecipientKind;
import com.newfrontiers.lifecycle.DestructionState;
import com.newfrontiers.lifecycle.DestructionTransaction;
import com.newfrontiers.lifecycle.SettlementLifecycleRecord;
import com.newfrontiers.lifecycle.SettlementLifecycleService;
import com.newfrontiers.lifecycle.SettlementLifecycleState;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class LifecycleHardeningTest {
    private static final ResourceLocation FACTION = ResourceLocation.parse("newfrontiers:new_world_union");
    private static final String ESCORT = "newfrontiers:trade_caravan_escort";

    private static SettlementRecord settlement(UUID id, String name, int population) {
        return new SettlementRecord(id, name, "newfrontiers:north_american", FACTION.toString(),
                Level.OVERWORLD, new BlockPos(20, 70, 30), SettlementStage.CAMP, population, 1L);
    }

    private static NpcRecord npc(UUID settlementId, String name, String profession, NpcLifeState state) {
        return new NpcRecord(UUID.randomUUID(), settlementId, name, "newfrontiers:north_american",
                FACTION.toString(), profession, Level.OVERWORLD, new BlockPos(20, 70, 30), null,
                NpcNeeds.initial(), state, null, 1L);
    }

    private static void syncPopulation(NewFrontiersWorldData data, UUID settlementId, int population)
            throws Exception {
        SettlementRecord current = data.get(settlementId).orElseThrow();
        data.update(new SettlementRecord(current.id(), current.name(), current.cultureId(),
                current.factionId(), current.dimension(), current.center(), current.stage(), population,
                current.foundedTick()));
    }

    // --- Task 1: temporary escort residency -------------------------------------------------

    @Test
    void deadResidentWithAliveEscortReachesExtinctionEligibility() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID id = UUID.randomUUID();
        data.add(settlement(id, "EscortTown", 1));
        data.addNpc(npc(id, "DeadResident", "", NpcLifeState.DEAD));
        data.addNpc(npc(id, "TemporaryEscort", ESCORT, NpcLifeState.ALIVE));

        SettlementLifecycleRecord lifecycle = data.lifecycle(id).orElseThrow();
        assertEquals(0, lifecycle.authoritativeLiving(), "alive escort must not count as living");
        assertEquals(1, lifecycle.deadPopulation());

        SettlementLifecycleService service = new SettlementLifecycleService(data, null, null);
        var result = service.reconcile(id);
        assertEquals(0, result.living());
        assertEquals(1, result.dead());
        assertEquals(0, result.unresolved());
        assertNotNull(result.transactionId(), "extinction eligibility must create a destruction transaction");
        assertEquals(SettlementLifecycleState.UNDER_ATTACK, result.state());
        assertEquals(1, data.destructionTransactions().size());
        assertFalse(data.isSettlementDestroyed(id));
        assertTrue(data.isSettlementActive(id), "destroyed state only occurs after transaction completion");
    }

    @Test
    void aliveResidentKeepsSettlementActiveEvenWithEscort() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID id = UUID.randomUUID();
        data.add(settlement(id, "ResidentTown", 1));
        data.addNpc(npc(id, "AliveResident", "", NpcLifeState.ALIVE));
        data.addNpc(npc(id, "TemporaryEscort", ESCORT, NpcLifeState.ALIVE));

        SettlementLifecycleRecord lifecycle = data.lifecycle(id).orElseThrow();
        assertEquals(1, lifecycle.authoritativeLiving());
        assertEquals(0, lifecycle.deadPopulation());

        SettlementLifecycleService service = new SettlementLifecycleService(data, null, null);
        var result = service.reconcile(id);
        assertEquals(SettlementLifecycleState.ACTIVE, result.state());
        assertEquals(1, result.living());
        assertEquals(0, result.dead());
        assertNull(result.transactionId());
        assertTrue(data.destructionTransactions().isEmpty());
    }

    // --- Task 2: fair round-robin lifecycle reconciliation ---------------------------------

    @Test
    void reconcileAllRotatesAcrossMoreThanBudgetWithoutStarvation() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            UUID id = UUID.nameUUIDFromBytes(("fair-town:" + i).getBytes(StandardCharsets.UTF_8));
            data.add(settlement(id, "FairTown" + i, 0));
            ids.add(id);
        }
        SettlementLifecycleService service = new SettlementLifecycleService(data, null, null);

        assertEquals(24, service.reconcileAll(24, 12));
        assertEquals(24, countReconciled(data, ids));
        assertEquals(24, service.reconcileAll(24, 12));
        assertEquals(48, countReconciled(data, ids));
        assertEquals(24, service.reconcileAll(24, 12));
        assertEquals(60, countReconciled(data, ids),
                "every settlement must be reconciled within bounded passes");
        for (UUID id : ids) {
            assertTrue(data.lifecycle(id).orElseThrow().message().contains("unresolved"));
        }
    }

    private static long countReconciled(NewFrontiersWorldData data, List<UUID> ids) {
        return ids.stream()
                .filter(id -> data.lifecycle(id).orElseThrow().message().contains("unresolved"))
                .count();
    }

    @Test
    void unprocessedPendingReconcileRequestsArePreservedAcrossPasses() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        List<UUID> destroyedIds = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            UUID id = UUID.nameUUIDFromBytes(("pending-destroyed:" + i).getBytes(StandardCharsets.UTF_8));
            data.add(settlement(id, "Destroyed" + i, 0));
            UUID txId = UUID.randomUUID();
            data.putDestructionTransaction(new DestructionTransaction(txId, id, DestructionState.COMPLETED,
                    null, "", DestructionRecipientKind.NEUTRAL_ESTATE, "neutral:unattributed", 0L,
                    DestructionTransaction.CURRENCY_DOMAIN, 1L, 1L, "destruction:" + id, "reason", "done",
                    "", 0));
            data.putLifecycle(SettlementLifecycleRecord.initial(id, 1L)
                    .withState(SettlementLifecycleState.DESTROYED, txId, "destroyed", 1L));
            destroyedIds.add(id);
        }
        SettlementLifecycleService service = new SettlementLifecycleService(data, null, null);
        for (UUID id : destroyedIds) service.requestReconcile(id);

        for (int pass = 1; pass <= 3; pass++) {
            assertEquals(1, service.reconcileAll(1, 0), "pass " + pass);
            long histories = destroyedIds.stream().filter(id -> data.destructionHistory(id).isPresent()).count();
            assertEquals(pass, histories, "each pass must make progress on a pending request");
        }
        for (UUID id : destroyedIds) {
            assertTrue(data.destructionHistory(id).isPresent(), "pending request not lost for " + id);
        }
    }

    // --- Task 3a: NPC quarantine false positives -------------------------------------------

    @Test
    void nonNpcQuarantinedRecordDoesNotBlockExtinction() throws Exception {
        NewFrontiersWorldData base = NewFrontiersWorldData.empty();
        UUID townId = UUID.randomUUID();
        base.add(settlement(townId, "QuarantineMarkerTown", 1));
        base.addNpc(npc(townId, "Dead", "", NpcLifeState.DEAD));
        CompoundTag root = base.save(new CompoundTag(), null);

        ListTag procurements = new ListTag();
        CompoundTag fake = new CompoundTag();
        fake.putUUID("id", UUID.randomUUID());
        fake.putUUID("settlementId", townId);
        fake.putString("itemId", "not a valid item id !!!");
        fake.putInt("quantity", 1);
        procurements.add(fake);
        root.put("armoryProcurements", procurements);

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertTrue(loaded.isWritable());
        assertTrue(loaded.rejectedCount() >= 1);
        assertFalse(loaded.hasQuarantinedNpcForSettlement(townId),
                "non-NPC rejected record with id+settlementId must not count as quarantined NPC");

        SettlementLifecycleService service = new SettlementLifecycleService(loaded, null, null);
        var result = service.reconcile(townId);
        assertEquals(0, result.unresolved());
        assertNotNull(result.transactionId());
        assertEquals(1, loaded.destructionTransactions().size());

        // A rejected record that actually looks like an NPC still blocks extinction.
        CompoundTag npcRoot = base.save(new CompoundTag(), null);
        CompoundTag malformedNpc = npc(townId, "Malformed", "", NpcLifeState.ALIVE).toTag();
        malformedNpc.putString("lifeState", "not-a-state");
        ((ListTag) npcRoot.get("npcs")).add(malformedNpc);
        NewFrontiersWorldData withMalformedNpc = NewFrontiersWorldData.load(npcRoot, null);
        assertTrue(withMalformedNpc.hasQuarantinedNpcForSettlement(townId));
        var blocked = new SettlementLifecycleService(withMalformedNpc, null, null).reconcile(townId);
        assertEquals(1, blocked.unresolved());
        assertNull(blocked.transactionId());
    }

    // --- Task 3b: corrupt lifecycle record marker ------------------------------------------

    @Test
    void corruptLifecycleRecordPersistsMarkerAndBlocksReconcileAndRepair() throws Exception {
        for (int schema : new int[] {17, 18}) {
            NewFrontiersWorldData base = NewFrontiersWorldData.empty();
            UUID townId = UUID.randomUUID();
            SettlementRecord town = settlement(townId, "CorruptLifecycle", 1);
            base.add(town);
            base.addNpc(npc(townId, "DeadResident", "", NpcLifeState.DEAD));
            UUID otherId = UUID.randomUUID();
            SettlementRecord other = settlement(otherId, "ValidLifecycle", 0);
            base.add(other);
            CompoundTag root = base.save(new CompoundTag(), null);

            ListTag lifecycles = new ListTag();
            ListTag original = (ListTag) root.get("settlementLifecycles");
            for (int i = 0; i < original.size(); i++) {
                CompoundTag tag = original.getCompound(i);
                if (!townId.equals(tag.getUUID("settlementId"))) lifecycles.add(tag);
            }
            CompoundTag malformed = new CompoundTag();
            malformed.putUUID("settlementId", townId);
            malformed.putString("state", "FUTURE");
            lifecycles.add(malformed);
            root.put("settlementLifecycles", lifecycles);
            if (schema == 17) {
                root.putInt("schemaVersion", 17);
                root.remove("operationReceipts");
                root.remove("economyQuarantines");
                root.remove("settlementDeletionAudits");
            }

            NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
            String marker = NewFrontiersWorldData.LIFECYCLE_QUARANTINE_PREFIX + townId;
            assertTrue(loaded.isWritable(), "schema " + schema);
            assertEquals(schema == 17, loaded.wasMigrated());
            assertTrue(loaded.lifecycle(townId).isEmpty(), "repair must not create ACTIVE lifecycle");
            assertTrue(loaded.isOperationApplied(marker), "marker must be durable on load");
            var receipt = loaded.operationReceipts().stream()
                    .filter(r -> r.operationKey().equals(marker)).findFirst().orElseThrow();
            assertEquals(NewFrontiersWorldData.LIFECYCLE_QUARANTINE_KIND, receipt.kind());
            assertEquals(0L, receipt.tick());
            assertTrue(loaded.rejectedCount() >= 1);
            assertTrue(loaded.lifecycle(otherId).isPresent(), "valid lifecycle record unaffected");
            assertFalse(loaded.isOperationApplied(
                    NewFrontiersWorldData.LIFECYCLE_QUARANTINE_PREFIX + otherId));

            SettlementLifecycleService service = new SettlementLifecycleService(loaded, null, null);
            var result = service.reconcile(townId);
            assertEquals(SettlementLifecycleState.ACTIVE, result.state());
            assertEquals(1, result.unresolved());
            assertNull(result.transactionId());
            assertTrue(result.message().contains("quarantined"));
            assertTrue(result.message().contains("corrupt lifecycle record preserved"));
            assertTrue(loaded.lifecycle(townId).isEmpty());
            assertTrue(loaded.destructionTransactions().isEmpty());
            assertTrue(loaded.destructionHistory(townId).isEmpty());
            service.reconcileAll(8, 8);
            assertTrue(loaded.lifecycle(townId).isEmpty(), "reconcileAll must not overwrite marker");

            CompoundTag saved = loaded.save(new CompoundTag(), null);
            NewFrontiersWorldData reloaded = NewFrontiersWorldData.load(saved, null);
            assertTrue(reloaded.isOperationApplied(marker), "marker persists across save/load");
            assertTrue(reloaded.lifecycle(townId).isEmpty());
            assertTrue(reloaded.rejectedCount() >= 1);
            var reloadedResult = new SettlementLifecycleService(reloaded, null, null).reconcile(townId);
            assertTrue(reloadedResult.message().contains("quarantined"));
            assertNull(reloadedResult.transactionId());
            assertTrue(reloaded.lifecycle(townId).isEmpty());
        }
    }
}

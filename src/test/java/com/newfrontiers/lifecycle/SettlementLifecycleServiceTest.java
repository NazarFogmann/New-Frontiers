// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.lifecycle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import com.newfrontiers.settlement.TerritoryPlan;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class SettlementLifecycleServiceTest {
    private static final UUID PLAYER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID PLAYER_B = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final String FACTION = "newfrontiers:new_world_union";

    private static SettlementRecord settlement(NewFrontiersWorldData data, UUID id, int population)
            throws Exception {
        SettlementRecord record = new SettlementRecord(id, "LifecycleTown", "newfrontiers:north_american",
                FACTION, Level.OVERWORLD, new BlockPos(100, 64, 100), SettlementStage.TOWN, population, 10L);
        data.add(record);
        return record;
    }

    private static NpcRecord resident(NewFrontiersWorldData data, UUID settlementId, String name) throws Exception {
        NpcRecord npc = new NpcRecord(UUID.randomUUID(), settlementId, name, "newfrontiers:north_american",
                FACTION, "", Level.OVERWORLD, new BlockPos(100, 64, 100), null, NpcNeeds.initial(),
                NpcLifeState.ALIVE, null, 10L);
        data.addNpc(npc);
        return npc;
    }

    private static void kill(NewFrontiersWorldData data, NpcRecord npc) throws Exception {
        data.updateNpc(npc.withLifeState(NpcLifeState.DEAD).withEntityUuid(null));
    }

    private static void syncPopulation(NewFrontiersWorldData data, UUID settlementId, int population)
            throws Exception {
        SettlementRecord current = data.get(settlementId).orElseThrow();
        data.update(new SettlementRecord(current.id(), current.name(), current.cultureId(), current.factionId(),
                current.dimension(), current.center(), current.stage(), population, current.foundedTick()));
    }

    @Test
    void livingAndUnloadedAbsenceDoNotDestroyOrReleaseTerritory() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID id = UUID.randomUUID();
        settlement(data, id, 2);
        NpcRecord a = resident(data, id, "A");
        NpcRecord b = resident(data, id, "B");
        data.putTerritoryPlan(new TerritoryPlan(id, Level.OVERWORLD.location().toString(),
                new BlockPos(100, 64, 100), 80, 80, 120, 120,
                List.of(new TerritoryPlan.Vertex(80, 80), new TerritoryPlan.Vertex(120, 80),
                        new TerritoryPlan.Vertex(120, 120), new TerritoryPlan.Vertex(80, 120)),
                60, 70, 64, 100, 10, 0, 0, 0, 30, 30, "", "", 0, 0, 0, true, "prepared", 10L));
        SettlementLifecycleService service = new SettlementLifecycleService(data, null, null);
        var initial = service.reconcile(id);
        assertEquals(SettlementLifecycleState.ACTIVE, initial.state());
        assertEquals(2, initial.living());
        assertTrue(data.destructionTransactions().isEmpty());
        // One member dies; chunks/entities being unloaded is irrelevant because records are authoritative.
        kill(data, a);
        syncPopulation(data, id, 1);
        var afterOne = service.reconcile(id);
        assertEquals(SettlementLifecycleState.ACTIVE, afterOne.state());
        assertEquals(1, afterOne.living());
        assertEquals(1, afterOne.dead());
        assertTrue(data.destructionTransactions().isEmpty());
        assertTrue(data.isSettlementActive(id));
        assertTrue(data.territoryPlan(id).isPresent());
        assertEquals(a.id(), data.npc(a.id()).orElseThrow().id());
        assertEquals(NpcLifeState.DEAD, data.npc(a.id()).orElseThrow().lifeState());
        assertEquals(b.id(), data.npc(b.id()).orElseThrow().id());
        assertEquals(NpcLifeState.ALIVE, data.npc(b.id()).orElseThrow().lifeState());
    }

    @Test
    void lastDeathCreatesOneIdempotentCompletedTransactionAndConservesSupply() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID id = UUID.randomUUID();
        settlement(data, id, 1);
        NpcRecord only = resident(data, id, "Only");
        data.putTerritoryPlan(new TerritoryPlan(id, Level.OVERWORLD.location().toString(),
                new BlockPos(100, 64, 100), 80, 80, 120, 120,
                List.of(new TerritoryPlan.Vertex(80, 80), new TerritoryPlan.Vertex(120, 80),
                        new TerritoryPlan.Vertex(120, 120), new TerritoryPlan.Vertex(80, 120)),
                60, 70, 64, 100, 10, 0, 0, 0, 30, 30, "", "", 0, 0, 0, true, "prepared", 10L));
        SettlementLifecycleService service = new SettlementLifecycleService(data, null, null);
        long supplyBefore = service.totalCurrencySupply();
        assertEquals(SettlementEconomy.DEFAULT_CURRENCY_BALANCE, data.ensureEconomy(id).currencyBalance());
        data.addAttackContribution(new AttackContribution(id, only.id(), PLAYER, "", "player_attack", 11L));
        kill(data, only);
        syncPopulation(data, id, 0);
        var result = service.reconcile(id);
        assertNotNull(result.transactionId());
        var tx = data.destructionTransaction(result.transactionId()).orElseThrow();
        assertEquals(DestructionState.ELIGIBLE, tx.state());
        assertEquals(DestructionRecipientKind.PLAYER, tx.recipientKind());
        assertEquals(PLAYER, tx.attackerPlayerId());
        // Duplicate reconciliation while pending reuses the same transaction.
        var duplicate = service.reconcile(id);
        assertEquals(tx.id(), duplicate.transactionId());
        assertEquals(1, data.destructionTransactions().size());
        service.advanceTransaction(tx.id(), 16);
        var done = data.destructionTransaction(tx.id()).orElseThrow();
        assertEquals(DestructionState.COMPLETED, done.state());
        assertEquals(10_000L, done.amount());
        assertEquals(0L, data.ensureEconomy(id).currencyBalance());
        assertEquals(10_000L, data.playerWallet(PLAYER).orElseThrow().balance());
        assertEquals(supplyBefore, service.totalCurrencySupply());
        assertTrue(data.settlements().isEmpty(), "destroyed settlement is historical, not active");
        assertFalse(data.isSettlementActive(id));
        assertTrue(data.territoryPlan(id).isEmpty());
        assertTrue(data.get(id).isPresent());
        assertTrue(data.destructionHistory(id).isPresent());
        long after = service.totalCurrencySupply();
        service.advanceTransaction(tx.id(), 16);
        service.reconcile(id);
        service.reconcileAll(8, 8);
        assertEquals(after, service.totalCurrencySupply());
        assertEquals(10_000L, data.playerWallet(PLAYER).orElseThrow().balance());
        assertEquals(1, data.destructionTransactions().size());
        assertEquals(1, data.destructionHistories().size());
    }

    @Test
    void attributionRulesChooseEstateForMultiPlayerFactionAndNeutralForUnattributed() throws Exception {
        // Multiple same-faction players -> faction estate account.
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID id = UUID.randomUUID();
        settlement(data, id, 1);
        NpcRecord npc = resident(data, id, "One");
        SettlementLifecycleService service = new SettlementLifecycleService(data, null, null);
        data.addAttackContribution(new AttackContribution(id, npc.id(), PLAYER, FACTION, "player_attack", 1L));
        data.addAttackContribution(new AttackContribution(id, npc.id(), PLAYER_B, FACTION, "player_attack", 2L));
        kill(data, npc);
        syncPopulation(data, id, 0);
        var result = service.reconcile(id);
        service.advanceTransaction(result.transactionId(), 16);
        var tx = data.destructionTransaction(result.transactionId()).orElseThrow();
        assertEquals(DestructionRecipientKind.FACTION_ESTATE, tx.recipientKind());
        assertEquals("faction:" + FACTION, tx.recipientKey());
        assertEquals(10_000L, data.conquestEstate("faction:" + FACTION).orElseThrow().balance());
        assertTrue(data.playerWallet(PLAYER).isEmpty());

        // Environmental/unattributed extinction -> neutral estate, never an arbitrary player.
        NewFrontiersWorldData neutralData = NewFrontiersWorldData.empty();
        UUID id2 = UUID.randomUUID();
        settlement(neutralData, id2, 1);
        NpcRecord npc2 = resident(neutralData, id2, "Environmental");
        SettlementLifecycleService service2 = new SettlementLifecycleService(neutralData, null, null);
        kill(neutralData, npc2);
        syncPopulation(neutralData, id2, 0);
        var result2 = service2.reconcile(id2);
        service2.advanceTransaction(result2.transactionId(), 16);
        var tx2 = neutralData.destructionTransaction(result2.transactionId()).orElseThrow();
        assertEquals(DestructionRecipientKind.NEUTRAL_ESTATE, tx2.recipientKind());
        assertEquals("neutral:unattributed", tx2.recipientKey());
        assertEquals(10_000L, neutralData.conquestEstate("neutral:unattributed").orElseThrow().balance());
    }

    @Test
    void malformedNpcRecordQuarantineBlocksExtinctionUntilResolved() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID id = UUID.randomUUID();
        settlement(data, id, 1);
        NpcRecord valid = resident(data, id, "Valid");
        CompoundTag root = data.save(new CompoundTag(), null);
        NpcRecord malformedBase = new NpcRecord(UUID.randomUUID(), id, "Malformed", "newfrontiers:north_american",
                FACTION, "", Level.OVERWORLD, new BlockPos(100, 64, 100), null, NpcNeeds.initial(),
                NpcLifeState.ALIVE, null, 10L);
        CompoundTag malformed = malformedBase.toTag();
        malformed.putString("lifeState", "not-a-state");
        ((ListTag) root.get("npcs")).add(malformed);
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertTrue(loaded.isWritable());
        assertTrue(loaded.hasQuarantinedNpcForSettlement(id));
        NpcRecord loadedValid = loaded.npc(valid.id()).orElseThrow();
        kill(loaded, loadedValid);
        syncPopulation(loaded, id, 0);
        SettlementLifecycleService service = new SettlementLifecycleService(loaded, null, null);
        var result = service.reconcile(id);
        assertEquals(SettlementLifecycleState.ACTIVE, result.state());
        assertEquals(1, result.unresolved());
        assertFalse(loaded.isSettlementDestroyed(id));
        assertTrue(loaded.destructionTransactions().isEmpty());
    }

    @Test
    void pauseAtEveryBoundaryAndRestartRecoversExactlyOnce() throws Exception {
        for (DestructionState boundary : new DestructionState[] {
                DestructionState.ELIGIBLE, DestructionState.PREPARED, DestructionState.SETTLEMENT_FINALIZED,
                DestructionState.TERRITORY_RELEASED, DestructionState.BALANCE_TRANSFERRED}) {
            NewFrontiersWorldData data = NewFrontiersWorldData.empty();
            UUID id = UUID.randomUUID();
            settlement(data, id, 1);
            NpcRecord npc = resident(data, id, "Boundary");
            data.addAttackContribution(new AttackContribution(id, npc.id(), PLAYER, "", "player_attack", 1L));
            kill(data, npc);
            syncPopulation(data, id, 0);
            SettlementLifecycleService service = new SettlementLifecycleService(data, null, null);
            long supplyBefore = service.totalCurrencySupply();
            var result = service.reconcile(id);
            UUID txId = result.transactionId();
            service.setPauseAfter(txId, boundary.name());
            service.advanceTransaction(txId, 16);
            assertEquals(boundary, data.destructionTransaction(txId).orElseThrow().state(), "stop boundary " + boundary);
            // Persist and restart through serialization.
            CompoundTag saved = data.save(new CompoundTag(), null);
            NewFrontiersWorldData reloaded = NewFrontiersWorldData.load(saved, null);
            SettlementLifecycleService restarted = new SettlementLifecycleService(reloaded, null, null);
            assertEquals(boundary, reloaded.destructionTransaction(txId).orElseThrow().state());
            restarted.setPauseAfter(txId, "");
            restarted.advanceTransaction(txId, 16);
            assertEquals(DestructionState.COMPLETED, reloaded.destructionTransaction(txId).orElseThrow().state());
            assertEquals(10_000L, reloaded.playerWallet(PLAYER).orElseThrow().balance(), "boundary " + boundary);
            assertEquals(0L, reloaded.ensureEconomy(id).currencyBalance(), "boundary " + boundary);
            assertEquals(supplyBefore, restarted.totalCurrencySupply(), "supply boundary " + boundary);
            // Repeated recovery is a no-op.
            restarted.advanceTransaction(txId, 16);
            restarted.reconcileAll(8, 8);
            assertEquals(1, reloaded.destructionTransactions().size());
            assertEquals(10_000L, reloaded.playerWallet(PLAYER).orElseThrow().balance());
        }
    }

    @Test
    void schema12MigrationCreatesLegacyAuthoritativeIdentitiesAndLifecycle() throws Exception {
        UUID id = UUID.randomUUID();
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        settlement(data, id, 3);
        CompoundTag root = data.save(new CompoundTag(), null);
        root.putInt("schemaVersion", 12);
        root.remove("settlementLifecycles");
        root.remove("destructionTransactions");
        root.remove("settlementDestructionHistory");
        root.remove("conquestEstates");
        root.remove("protectionBypasses");
        root.remove("attackContributions");
        root.put("npcs", new ListTag());
        NewFrontiersWorldData migrated = NewFrontiersWorldData.load(root, null);
        assertTrue(migrated.wasMigrated());
        assertEquals(NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, migrated.schemaVersion());
        assertEquals(3, migrated.npcsForSettlement(id).size());
        assertTrue(migrated.npcsForSettlement(id).stream().allMatch(NpcRecord::isAlive));
        var lifecycle = migrated.lifecycle(id).orElseThrow();
        assertEquals(SettlementLifecycleState.ACTIVE, lifecycle.state());
        assertEquals(3, lifecycle.authoritativeLiving());
    }
}

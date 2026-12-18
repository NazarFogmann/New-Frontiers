// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.lifecycle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.EconomyDataException;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.economy.catalog.ItemCatalogueService;
import com.newfrontiers.economy.SettlementDevelopmentService;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import com.newfrontiers.settlement.SettlementStage;
import java.lang.reflect.Constructor;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SettlementDestructionOwnershipTest {
    private static final ResourceLocation IRON = ResourceLocation.withDefaultNamespace("iron_ingot");
    private static final String OWNER = "newfrontiers:new_world_union";
    private static final String ENEMY = "newfrontiers:eastern_pact";

    @BeforeAll
    static void bootstrap() {
        try {
            Class<?> loadingModList = Class.forName("net.neoforged.fml.loading.LoadingModList");
            java.lang.reflect.Field instance = loadingModList.getDeclaredField("INSTANCE");
            instance.setAccessible(true);
            if (instance.get(null) == null) {
                var of = loadingModList.getMethod("of", java.util.List.class, java.util.List.class,
                        java.util.List.class, java.util.List.class, java.util.Map.class);
                instance.set(null, of.invoke(null, java.util.List.of(), java.util.List.of(),
                        java.util.List.of(), java.util.List.of(), java.util.Map.of()));
            }
            SharedConstants.tryDetectVersion();
            net.minecraft.server.Bootstrap.bootStrap();
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new RuntimeException(e);
        }
    }

    @BeforeEach
    void cleanCatalogue() {
        ItemCatalogueService.clear();
    }

    @AfterEach
    void cleanup() {
        ItemCatalogueService.clear();
        SettlementLiquidationService.clear();
    }

    private static SettlementService services(NewFrontiersWorldData data) throws Exception {
        Constructor<SettlementService> ctor = SettlementService.class.getDeclaredConstructor(NewFrontiersWorldData.class);
        ctor.setAccessible(true);
        return ctor.newInstance(data);
    }

    private static SettlementRecord addSettlementWithResident(NewFrontiersWorldData data, String faction, long iron)
            throws Exception {
        SettlementRecord record = new SettlementRecord(UUID.randomUUID(), "OwnershipTown",
                "newfrontiers:north_american", faction, Level.OVERWORLD, new BlockPos(10, 64, 10),
                SettlementStage.TOWN, 1, 0L);
        data.add(record);
        data.ensureEconomy(record.id());
        if (iron > 0) data.ensureEconomy(record.id()).ledger().add(ItemResource.of(IRON), iron);
        NpcRecord resident = new NpcRecord(UUID.randomUUID(), record.id(), "Resident",
                record.cultureId(), record.factionId(), "", Level.OVERWORLD, new BlockPos(10, 64, 10),
                null, NpcNeeds.initial(), NpcLifeState.ALIVE, null, 0L);
        data.addNpc(resident);
        return record;
    }

    private static long estateBalance(NewFrontiersWorldData data, String faction) {
        return data.conquestEstate("faction:" + faction).map(ConquestEstateAccount::balance).orElse(0L);
    }

    private static SettlementLiquidationService liquidationService(NewFrontiersWorldData data) throws Exception {
        return new SettlementLiquidationService(services(data), null);
    }

    private static void forceRecoveryAndProcess(NewFrontiersWorldData data, UUID settlementId, long tick)
            throws Exception {
        SettlementLiquidationRecord record = data.liquidationRecord(settlementId).orElseThrow();
        data.updateLiquidationRecord(record.withState(SettlementLiquidationState.RECOVERY_REQUIRED, tick,
                "test forced recovery"));
        liquidationService(data).process(data, settlementId, tick);
    }

    @Test
    void hostileDestructionCreditsAttackingFactionNotPreviousOwner() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = addSettlementWithResident(data, OWNER, 10L);
        SettlementLifecycleService lifecycle = new SettlementLifecycleService(data, null, null);
        lifecycle.forceExtinguish(town.id(), null, ENEMY);
        SettlementLiquidationRecord record = data.liquidationRecord(town.id()).orElseThrow();
        assertEquals(DestructionCause.HOSTILE_FACTION, record.cause());
        assertEquals(OWNER, record.previousOwnerFactionId());
        assertEquals(ENEMY, record.attackerFactionId());
        assertEquals(ENEMY, record.beneficiaryFactionId());
        assertEquals(SettlementLiquidationRecord.PayoutStatus.PENDING, record.payoutStatus());
        DestructionTransaction tx = data.nonTerminalDestructionFor(town.id()).orElseThrow();
        assertEquals(DestructionRecipientKind.FACTION_ESTATE, tx.recipientKind(),
                "explicit hostile attacker must receive the destruction currency attribution");
        assertEquals("faction:" + ENEMY, tx.recipientKey(),
                "treasury must not fall back to neutral for explicit hostile attacker");
        forceRecoveryAndProcess(data, town.id(), 5L);
        SettlementLiquidationRecord paid = data.liquidationRecord(town.id()).orElseThrow();
        assertEquals(SettlementLiquidationState.FINALIZED_MONETARILY, paid.state());
        assertEquals(SettlementLiquidationRecord.PayoutStatus.PAID, paid.payoutStatus());
        assertEquals(140L, paid.payoutAmount(), "10 iron * 14 fallback unit price");
        assertEquals(140L, estateBalance(data, ENEMY));
        assertEquals(0L, estateBalance(data, OWNER), "previous owner receives nothing from remaining stock");
        assertTrue(data.isOperationApplied("liquidation-payout:" + record.operationId()));
        assertTrue(data.ensureEconomy(town.id()).ledger().balances().isEmpty());
    }

    @Test
    void hostileForceDestroyWithZeroLivingResidentsStillAttributesAttackerFaction() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = addSettlementWithResident(data, OWNER, 4L);
        NpcRecord resident = data.npcsForSettlement(town.id()).getFirst();
        data.updateNpc(resident.withLifeState(NpcLifeState.DEAD).withEntityUuid(null));
        SettlementLifecycleService lifecycle = new SettlementLifecycleService(data, null, null);
        // Bare identifier is normalized consistently for both liquidation beneficiary and treasury attribution.
        lifecycle.forceDestroy(town.id(), DestructionCause.HOSTILE_FACTION, "eastern_pact", "");
        DestructionTransaction tx = data.nonTerminalDestructionFor(town.id()).orElseThrow();
        assertEquals(DestructionRecipientKind.FACTION_ESTATE, tx.recipientKind());
        assertEquals("faction:" + ENEMY, tx.recipientKey());
        SettlementLiquidationRecord record = data.liquidationRecord(town.id()).orElseThrow();
        assertEquals(ENEMY, record.attackerFactionId());
        assertEquals(ENEMY, record.beneficiaryFactionId());
    }

    @Test
    void nonHostileDestructionCreditsPreviousOwnerFaction() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = addSettlementWithResident(data, OWNER, 7L);
        NpcRecord resident = data.npcsForSettlement(town.id()).getFirst();
        data.updateNpc(resident.withLifeState(NpcLifeState.DEAD).withEntityUuid(null));
        SettlementLifecycleService lifecycle = new SettlementLifecycleService(data, null, null);
        lifecycle.reconcile(town.id());
        SettlementLiquidationRecord record = data.liquidationRecord(town.id()).orElseThrow();
        assertEquals(DestructionCause.POPULATION_EXTINCTION, record.cause());
        assertEquals(OWNER, record.previousOwnerFactionId());
        assertEquals("", record.attackerFactionId());
        assertEquals(OWNER, record.beneficiaryFactionId());
        forceRecoveryAndProcess(data, town.id(), 5L);
        assertEquals(98L, estateBalance(data, OWNER), "7 iron * 14");
        assertEquals(0L, estateBalance(data, ENEMY));
    }

    @Test
    void nonHostileMissingPreviousOwnerUsesDefinedNeutralFallback() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = addSettlementWithResident(data, "newfrontiers:removed_faction", 4L);
        SettlementLiquidationRecord record = SettlementLiquidationService.ensureRequested(data, town.id(), 1L,
                "extinct", DestructionCause.POPULATION_EXTINCTION, "");
        assertNotNull(record);
        assertEquals(SettlementLiquidationRecord.FALLBACK_BENEFICIARY, record.beneficiaryFactionId());
        assertEquals("newfrontiers:removed_faction", record.previousOwnerFactionId());
        data.updateLiquidationRecord(record.withState(SettlementLiquidationState.RECOVERY_REQUIRED, 2L, "recovery"));
        liquidationService(data).process(data, town.id(), 3L);
        assertEquals(56L, data.conquestEstate(SettlementLiquidationRecord.FALLBACK_BENEFICIARY)
                .orElseThrow().balance(), "fallback neutral account receives full value");
        assertEquals(0L, data.conquestEstates().stream()
                .filter(e -> !e.key().equals(SettlementLiquidationRecord.FALLBACK_BENEFICIARY))
                .mapToLong(ConquestEstateAccount::balance).sum(), "no arbitrary faction credited");
    }

    @Test
    void captureChangesOwnerPreservesLedgerAndNeverLiquidatesOrPays() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = addSettlementWithResident(data, OWNER, 11L);
        SettlementService settlements = services(data);
        long before = data.ensureEconomy(town.id()).ledger().balance(ItemResource.of(IRON));
        SettlementRecord captured = settlements.capture(town.id(), ENEMY, 5L);
        assertEquals(ENEMY, captured.factionId());
        assertEquals(ENEMY, data.get(town.id()).orElseThrow().factionId());
        assertEquals(before, data.ensureEconomy(town.id()).ledger().balance(ItemResource.of(IRON)));
        assertFalse(data.isSettlementLiquidating(town.id()));
        assertTrue(data.liquidationRecord(town.id()).isEmpty());
        assertTrue(data.destructionTransactions().isEmpty());
        assertTrue(data.conquestEstates().isEmpty());
        assertFalse(data.ensureEconomy(town.id()).ledger().isLocked());
        assertFalse(data.isSettlementDestroyed(town.id()));
        assertThrows(SettlementDataException.class, () -> settlements.capture(town.id(), ENEMY, 6L),
                "capturing by current owner is not a capture event");
    }

    @Test
    void recoveryRequiredPaysFullOriginalSnapshotNotPartialMaterializedRemainder() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = addSettlementWithResident(data, OWNER, 10L);
        SettlementLiquidationRecord requested = SettlementLiquidationService.ensureRequested(data, town.id(), 1L,
                "hostile", DestructionCause.HOSTILE_FACTION, ENEMY);
        assertNotNull(requested);
        // Simulate one batch already materialized before physical liquidation failed.
        SettlementLiquidationRecord partial = new SettlementLiquidationRecord(requested.settlementId(),
                requested.operationId(), SettlementLiquidationState.RECOVERY_REQUIRED, requested.reason(),
                requested.createdTick(), 2L, requested.snapshot(), requested.snapshotChecksum(),
                requested.batches(), 1, 0L, "partial failure",
                requested.cause(), requested.previousOwnerFactionId(), requested.attackerFactionId(),
                requested.beneficiaryFactionId(), requested.payoutStatus(), requested.payoutReceipt(),
                requested.payoutAmount(), requested.paidTick(), requested.valuation());
        data.updateLiquidationRecord(partial);
        liquidationService(data).process(data, town.id(), 3L);
        SettlementLiquidationRecord finalized = data.liquidationRecord(town.id()).orElseThrow();
        assertEquals(SettlementLiquidationState.FINALIZED_MONETARILY, finalized.state());
        assertEquals(10L, finalized.snapshot().get(IRON), "original immutable snapshot preserved");
        assertEquals(140L, finalized.payoutAmount(), "payout uses full snapshot, not unmaterialized remainder");
        assertEquals(140L, estateBalance(data, ENEMY));
        assertEquals(1, finalized.materializedBatches(), "chest progress left untouched by monetary recovery");
    }

    @Test
    void repeatedRecoveryAndRestartCannotPayTwice() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = addSettlementWithResident(data, OWNER, 10L);
        SettlementLiquidationRecord requested = SettlementLiquidationService.ensureRequested(data, town.id(), 1L,
                "hostile", DestructionCause.HOSTILE_FACTION, ENEMY);
        data.updateLiquidationRecord(requested.withState(SettlementLiquidationState.RECOVERY_REQUIRED, 2L, "recovery"));
        liquidationService(data).process(data, town.id(), 3L);
        assertEquals(140L, estateBalance(data, ENEMY));
        liquidationService(data).process(data, town.id(), 4L);
        assertEquals(140L, estateBalance(data, ENEMY), "repeated recovery cannot pay twice");

        // Simulate crash after durable payout receipt but before terminal record persistence.
        SettlementLiquidationRecord paidButNotFinal = new SettlementLiquidationRecord(requested.settlementId(),
                requested.operationId(), SettlementLiquidationState.RECOVERY_REQUIRED, requested.reason(),
                requested.createdTick(), 4L, requested.snapshot(), requested.snapshotChecksum(),
                requested.batches(), 1, 0L, "simulated crash after payout",
                requested.cause(), requested.previousOwnerFactionId(), requested.attackerFactionId(),
                requested.beneficiaryFactionId(), SettlementLiquidationRecord.PayoutStatus.PENDING, "", 0L, 0L,
                List.of());
        data.updateLiquidationRecord(paidButNotFinal);
        CompoundTag saved = data.save(new CompoundTag(), null);
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(saved, null);
        liquidationService(loaded).process(loaded, town.id(), 5L);
        assertEquals(140L, estateBalance(loaded, ENEMY), "restart between payout and finalization does not duplicate");
        SettlementLiquidationRecord finalized = loaded.liquidationRecord(town.id()).orElseThrow();
        assertEquals(SettlementLiquidationState.FINALIZED_MONETARILY, finalized.state());
        assertEquals(SettlementLiquidationRecord.PayoutStatus.PAID, finalized.payoutStatus());
        assertEquals(140L, finalized.payoutAmount());
    }

    @Test
    void restartBeforePayoutCompletesSafely() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = addSettlementWithResident(data, OWNER, 10L);
        SettlementLiquidationRecord requested = SettlementLiquidationService.ensureRequested(data, town.id(), 1L,
                "hostile", DestructionCause.HOSTILE_FACTION, ENEMY);
        data.updateLiquidationRecord(requested.withState(SettlementLiquidationState.RECOVERY_REQUIRED, 2L, "recovery"));
        CompoundTag saved = data.save(new CompoundTag(), null);
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(saved, null);
        liquidationService(loaded).process(loaded, town.id(), 3L);
        assertEquals(140L, estateBalance(loaded, ENEMY));
        assertEquals(SettlementLiquidationState.FINALIZED_MONETARILY,
                loaded.liquidationRecord(town.id()).orElseThrow().state());
    }

    @Test
    void unknownResourcePriceKeepsRecoveryPendingWithoutZeroPayout() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = addSettlementWithResident(data, OWNER, 0L);
        data.ensureEconomy(town.id()).ledger().add(
                ItemResource.of(ResourceLocation.parse("newfrontiers:unpriceable_widget")), 5L);
        SettlementLiquidationRecord requested = SettlementLiquidationService.ensureRequested(data, town.id(), 1L,
                "hostile", DestructionCause.HOSTILE_FACTION, ENEMY);
        data.updateLiquidationRecord(requested.withState(SettlementLiquidationState.RECOVERY_REQUIRED, 2L, "recovery"));
        liquidationService(data).process(data, town.id(), 3L);
        SettlementLiquidationRecord pending = data.liquidationRecord(town.id()).orElseThrow();
        assertEquals(SettlementLiquidationState.RECOVERY_REQUIRED, pending.state());
        assertEquals(SettlementLiquidationRecord.PayoutStatus.PENDING, pending.payoutStatus());
        assertEquals(0L, estateBalance(data, ENEMY));
        assertEquals(5L, pending.snapshot().get(ResourceLocation.parse("newfrontiers:unpriceable_widget")));
        assertFalse(data.ensureEconomy(town.id()).ledger().isLocked() == false,
                "locked ledger and snapshot remain preserved");
    }

    @Test
    void legacyRecoveryNeverAutoPaysAndMissingBeneficiaryIsRejected() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = addSettlementWithResident(data, OWNER, 5L);
        SettlementLiquidationRecord legacy = new SettlementLiquidationRecord(town.id(), UUID.randomUUID(),
                SettlementLiquidationState.RECOVERY_REQUIRED, "legacy", 1L, 1L,
                Map.of(IRON, 5L), null,
                SettlementLiquidationService.manifestBatches(Map.of(IRON, 5L), UUID.randomUUID()),
                0, 0L, "legacy record");
        data.addLiquidationRecord(legacy);
        liquidationService(data).process(data, town.id(), 2L);
        assertEquals(SettlementLiquidationState.RECOVERY_REQUIRED,
                data.liquidationRecord(town.id()).orElseThrow().state());
        assertTrue(data.conquestEstates().isEmpty(), "legacy record must never auto-pay");
        assertThrows(IllegalArgumentException.class, () -> new SettlementLiquidationRecord(town.id(), UUID.randomUUID(),
                SettlementLiquidationState.SNAPSHOT_SAVED, "bad", 1L, 1L, Map.of(IRON, 1L), null,
                SettlementLiquidationService.manifestBatches(Map.of(IRON, 1L), UUID.randomUUID()), 0, 0L, "bad",
                DestructionCause.HOSTILE_FACTION, OWNER, "", "", SettlementLiquidationRecord.PayoutStatus.PENDING,
                "", 0L, 0L, List.of()));
    }

    @Test
    void invalidDestructionCauseAttackerOwnerCombinationsRejected() {
        UUID s = UUID.randomUUID();
        UUID op = UUID.randomUUID();
        List<SettlementLiquidationRecord.Batch> batches = List.of();
        // hostile same faction / blank attacker / beneficiary mismatch
        assertThrows(IllegalArgumentException.class, () -> new SettlementLiquidationRecord(s, op,
                SettlementLiquidationState.SNAPSHOT_SAVED, "x", 1, 1, Map.of(), null, batches, 0, 0, "x",
                DestructionCause.HOSTILE_FACTION, OWNER, OWNER, OWNER,
                SettlementLiquidationRecord.PayoutStatus.PENDING, "", 0, 0, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new SettlementLiquidationRecord(s, op,
                SettlementLiquidationState.SNAPSHOT_SAVED, "x", 1, 1, Map.of(), null, batches, 0, 0, "x",
                DestructionCause.HOSTILE_FACTION, OWNER, "", ENEMY,
                SettlementLiquidationRecord.PayoutStatus.PENDING, "", 0, 0, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new SettlementLiquidationRecord(s, op,
                SettlementLiquidationState.SNAPSHOT_SAVED, "x", 1, 1, Map.of(), null, batches, 0, 0, "x",
                DestructionCause.HOSTILE_FACTION, OWNER, ENEMY, OWNER,
                SettlementLiquidationRecord.PayoutStatus.PENDING, "", 0, 0, List.of()));
        // non-hostile with attacker / arbitrary beneficiary / missing owner
        assertThrows(IllegalArgumentException.class, () -> new SettlementLiquidationRecord(s, op,
                SettlementLiquidationState.SNAPSHOT_SAVED, "x", 1, 1, Map.of(), null, batches, 0, 0, "x",
                DestructionCause.ADMINISTRATIVE, OWNER, ENEMY, OWNER,
                SettlementLiquidationRecord.PayoutStatus.PENDING, "", 0, 0, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new SettlementLiquidationRecord(s, op,
                SettlementLiquidationState.SNAPSHOT_SAVED, "x", 1, 1, Map.of(), null, batches, 0, 0, "x",
                DestructionCause.ADMINISTRATIVE, OWNER, "", ENEMY,
                SettlementLiquidationRecord.PayoutStatus.PENDING, "", 0, 0, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new SettlementLiquidationRecord(s, op,
                SettlementLiquidationState.SNAPSHOT_SAVED, "x", 1, 1, Map.of(), null, batches, 0, 0, "x",
                DestructionCause.ADMINISTRATIVE, "", "", OWNER,
                SettlementLiquidationRecord.PayoutStatus.PENDING, "", 0, 0, List.of()));
        // paid positive amount requires receipt
        assertThrows(IllegalArgumentException.class, () -> new SettlementLiquidationRecord(s, op,
                SettlementLiquidationState.SNAPSHOT_SAVED, "x", 1, 1, Map.of(), null, batches, 0, 0, "x",
                DestructionCause.ADMINISTRATIVE, OWNER, "", OWNER,
                SettlementLiquidationRecord.PayoutStatus.PAID, "", 5, 2, List.of()));
    }

    @Test
    void duplicateDestructionRequestsShareOneOperationAndReceipt() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = addSettlementWithResident(data, OWNER, 10L);
        SettlementLiquidationRecord a = SettlementLiquidationService.ensureRequested(data, town.id(), 1L,
                "hostile", DestructionCause.HOSTILE_FACTION, ENEMY);
        SettlementLiquidationRecord b = SettlementLiquidationService.ensureRequested(data, town.id(), 2L,
                "duplicate", DestructionCause.HOSTILE_FACTION, ENEMY);
        assertNotNull(a);
        assertNotNull(b);
        assertEquals(a.operationId(), b.operationId());
        assertEquals(1, data.liquidationRecords().size());
        forceRecoveryAndProcess(data, town.id(), 3L);
        liquidationService(data).process(data, town.id(), 4L);
        assertEquals(140L, estateBalance(data, ENEMY));
        assertEquals(1L, data.conquestEstate("faction:" + ENEMY).orElseThrow().transactions().stream()
                .filter(tx -> tx.reference().equals("liquidation-payout:" + a.operationId())).count());
    }

    @Test
    void legacySchema23MigrationPreservesStateWithoutInventingPayout() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = addSettlementWithResident(data, OWNER, 9L);
        SettlementLiquidationRecord record = SettlementLiquidationService.ensureRequested(data, town.id(), 1L,
                "hostile", DestructionCause.HOSTILE_FACTION, ENEMY);
        CompoundTag saved = data.save(new CompoundTag(), null);
        saved.putInt("schemaVersion", 23);
        if (saved.get("settlementLiquidationRecords") instanceof ListTag list) {
            CompoundTag raw = list.getCompound(0);
            raw.remove("cause");
            raw.remove("previousOwnerFactionId");
            raw.remove("attackerFactionId");
            raw.remove("beneficiaryFactionId");
            raw.remove("payoutStatus");
            raw.remove("payoutReceipt");
            raw.remove("payoutAmount");
            raw.remove("paidTick");
            raw.remove("valuation");
        }
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(saved, null);
        assertEquals(com.newfrontiers.core.persistence.NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, loaded.schemaVersion());
        SettlementRecord migrated = loaded.get(town.id()).orElseThrow();
        assertEquals(OWNER, migrated.factionId());
        assertEquals(9L, loaded.ensureEconomy(town.id()).ledger().balance(ItemResource.of(IRON)));
        SettlementLiquidationRecord migratedRecord = loaded.liquidationRecord(town.id()).orElseThrow();
        assertEquals(record.operationId(), migratedRecord.operationId());
        assertEquals(DestructionCause.UNRECORDED_LEGACY, migratedRecord.cause());
        assertEquals("", migratedRecord.previousOwnerFactionId());
        assertEquals("", migratedRecord.attackerFactionId());
        assertEquals("", migratedRecord.beneficiaryFactionId());
        assertEquals(SettlementLiquidationRecord.PayoutStatus.NOT_DETERMINED, migratedRecord.payoutStatus());
        assertTrue(loaded.conquestEstates().isEmpty());
        assertTrue(loaded.ensureEconomy(town.id()).ledger().isLocked(),
                "migrated liquidating settlement remains locked");
    }

    @Test
    void destroyedSettlementRejectsFurtherEconomicOperationsAndCapture() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = addSettlementWithResident(data, OWNER, 10L);
        assertNotNull(SettlementLiquidationService.ensureRequested(data, town.id(), 1L, "hostile",
                DestructionCause.HOSTILE_FACTION, ENEMY));
        forceRecoveryAndProcess(data, town.id(), 3L);
        SettlementEconomy economy = data.ensureEconomy(town.id());
        assertThrows(EconomyDataException.class, () -> economy.ledger().add(ItemResource.of(IRON), 1L));
        SettlementDevelopmentService development = new SettlementDevelopmentService(data);
        assertThrows(SettlementDataException.class,
                () -> development.propose(town.id(), "newfrontiers:house", 1, 4L));
        assertThrows(SettlementDataException.class,
                () -> services(data).capture(town.id(), OWNER, 5L));
        assertTrue(data.remove(town.id()).isPresent(),
                "FINALIZED_MONETARILY settlements are terminal and deletable");
    }

    @Test
    void monetaryRecoveryEmptyManifestTerminalStateIsAllowedAndPaidRequiresValuation() {
        UUID s = UUID.randomUUID();
        UUID op = UUID.randomUUID();
        SettlementLiquidationRecord emptyManifest = new SettlementLiquidationRecord(s, op,
                SettlementLiquidationState.FINALIZED_MONETARILY, "recovered", 1L, 2L,
                Map.of(IRON, 3L), null, List.of(), 0, 2L, "monetary recovery",
                DestructionCause.ADMINISTRATIVE, OWNER, "", OWNER,
                SettlementLiquidationRecord.PayoutStatus.PENDING, "", 0L, 0L, List.of());
        assertEquals(SettlementLiquidationState.FINALIZED_MONETARILY, emptyManifest.state());
        assertThrows(IllegalArgumentException.class, () -> new SettlementLiquidationRecord(s, op,
                SettlementLiquidationState.FINALIZED, "bad", 1L, 2L, Map.of(IRON, 3L), null, List.of(),
                0, 2L, "bad", DestructionCause.ADMINISTRATIVE, OWNER, "", OWNER,
                SettlementLiquidationRecord.PayoutStatus.PAID, "receipt", 10L, 2L, List.of()),
                "positive paid payout requires itemized valuation");
        assertThrows(IllegalArgumentException.class, () -> new SettlementLiquidationRecord(s, op,
                SettlementLiquidationState.SNAPSHOT_SAVED, "bad", 1L, 2L, Map.of(), null, List.of(),
                0, 0L, "bad", DestructionCause.HOSTILE_FACTION, OWNER, "n".repeat(201), "n".repeat(201),
                SettlementLiquidationRecord.PayoutStatus.PENDING, "", 0L, 0L, List.of()),
                "overlong faction identifier rejected");
    }

    @Test
    void preExistingDestroyedSettlementWithoutRecordBecomesLegacyNoPay() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = addSettlementWithResident(data, OWNER, 5L);
        data.putLifecycle(com.newfrontiers.lifecycle.SettlementLifecycleRecord.initial(town.id(), 1L)
                .withState(com.newfrontiers.lifecycle.SettlementLifecycleState.DESTROYED,
                        UUID.randomUUID(), "legacy destroyed", 2L));
        SettlementLifecycleService lifecycle = new SettlementLifecycleService(data, null, null);
        lifecycle.reconcile(town.id());
        SettlementLiquidationRecord legacy = data.liquidationRecord(town.id()).orElseThrow();
        assertEquals(DestructionCause.UNRECORDED_LEGACY, legacy.cause());
        assertEquals(SettlementLiquidationRecord.PayoutStatus.NOT_DETERMINED, legacy.payoutStatus());
        assertTrue(legacy.beneficiaryFactionId().isBlank());
        liquidationService(data).process(data, town.id(), 3L);
        assertTrue(data.conquestEstates().isEmpty(), "legacy destroyed settlement must not auto-pay");
        assertTrue(data.ensureEconomy(town.id()).ledger().isLocked());
    }
}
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
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class SettlementLiquidationServiceTest {
    private static final ResourceLocation IRON = ResourceLocation.withDefaultNamespace("iron_ingot");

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

    private static SettlementRecord addSettlement(NewFrontiersWorldData data) throws Exception {
        SettlementRecord record = new SettlementRecord(UUID.randomUUID(), "LiqTown",
                "newfrontiers:north_american", "newfrontiers:new_world_union", Level.OVERWORLD,
                new BlockPos(10, 64, 10), SettlementStage.TOWN, 1, 0L);
        data.add(record);
        data.ensureEconomy(record.id());
        return record;
    }

    @Test
    void toStacksSplitsLargeQuantitiesByMaxStackSize() {
        ItemResource iron = ItemResource.of(IRON);
        List<ItemStack> stacks = SettlementLiquidationService.toStacks(Map.of(iron, 100L));
        int total = 0;
        for (ItemStack stack : stacks) {
            total += stack.getCount();
            assertTrue(stack.getCount() <= stack.getMaxStackSize());
        }
        assertEquals(100, total);
        assertTrue(stacks.size() > 1);
    }

    @Test
    void toStacksRejectsUnsupportedResource() {
        ItemResource unknown = ItemResource.of(ResourceLocation.parse("newfrontiers:totally_unknown"));
        assertThrows(IllegalArgumentException.class,
                () -> SettlementLiquidationService.toStacks(Map.of(unknown, 1L)));
    }

    @Test
    void manifestIsDeterministicBoundedAndChecksummed() {
        UUID operation = UUID.randomUUID();
        Map<ResourceLocation, Long> snapshot = new java.util.TreeMap<>();
        snapshot.put(ResourceLocation.withDefaultNamespace("bread"), 30L);
        snapshot.put(IRON, 2000L);
        List<SettlementLiquidationRecord.Batch> first = SettlementLiquidationService.manifestBatches(snapshot, operation);
        List<SettlementLiquidationRecord.Batch> second = SettlementLiquidationService.manifestBatches(snapshot, operation);
        assertEquals(first, second, "manifest batches and ids must be deterministic");
        assertEquals(2, first.size());
        assertEquals(27, first.get(0).stacks().size());
        assertEquals(6, first.get(1).stacks().size());
        long total = first.stream().flatMap(batch -> batch.stacks().stream()).mapToLong(s -> s.count()).sum();
        assertEquals(2030L, total);
        String checksumA = SettlementLiquidationRecord.checksum(snapshot);
        java.util.Map<ResourceLocation, Long> reversed = new java.util.LinkedHashMap<>();
        reversed.put(IRON, 2000L);
        reversed.put(ResourceLocation.withDefaultNamespace("bread"), 30L);
        assertEquals(checksumA, SettlementLiquidationRecord.checksum(reversed));
    }

    @Test
    void recordRoundTripAndChecksumRejection() throws Exception {
        UUID settlementId = UUID.randomUUID();
        UUID operationId = UUID.randomUUID();
        Map<ResourceLocation, Long> snapshot = Map.of(IRON, 65L);
        List<SettlementLiquidationRecord.Batch> batches = SettlementLiquidationService.manifestBatches(snapshot, operationId);
        SettlementLiquidationRecord record = new SettlementLiquidationRecord(settlementId, operationId,
                SettlementLiquidationState.SNAPSHOT_SAVED, "test", 1L, 2L, snapshot, null, batches, 0, 0L, "saved");
        SettlementLiquidationRecord restored = SettlementLiquidationRecord.fromTag(record.toTag());
        assertEquals(record, restored);
        CompoundTag tampered = record.toTag();
        tampered.putString("snapshotChecksum", "deadbeef");
        assertThrows(SettlementDataException.class, () -> SettlementLiquidationRecord.fromTag(tampered));
    }

    @Test
    void ledgerLockBlocksAllEconomicMutations() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = addSettlement(data);
        SettlementEconomy economy = data.ensureEconomy(town.id());
        ItemResource iron = ItemResource.of(IRON);
        economy.ledger().add(iron, 100L);
        economy.ledger().reserve(iron, 10L);
        assertNotNull(SettlementLiquidationService.ensureRequested(data, town.id(), 5L, "test"));
        assertTrue(economy.ledger().isLocked());
        assertThrows(EconomyDataException.class, () -> economy.ledger().add(iron, 1L));
        assertThrows(EconomyDataException.class, () -> economy.ledger().remove(iron, 1L));
        assertThrows(EconomyDataException.class, () -> economy.ledger().reserve(iron, 1L));
        assertThrows(EconomyDataException.class, () -> economy.ledger().release(iron, 1L));
        assertThrows(EconomyDataException.class, () -> economy.ledger().consumeReserved(iron, 1L));
        assertThrows(EconomyDataException.class, () -> economy.ledger().applyTransaction(UUID.randomUUID(),
                Map.of(iron, 1L), Map.of()));
    }

    @Test
    void beginSnapshotIsStableAcrossRepeatedRequestsAndPersists() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = addSettlement(data);
        data.ensureEconomy(town.id()).ledger().add(ItemResource.of(IRON), 2000L);
        SettlementLiquidationRecord first = SettlementLiquidationService.ensureRequested(data, town.id(), 5L, "destroyed");
        SettlementLiquidationRecord second = SettlementLiquidationService.ensureRequested(data, town.id(), 6L, "destroyed again");
        assertNotNull(first);
        assertEquals(first, second, "repeated destruction requests must not regenerate snapshot");
        assertEquals(2000L, first.snapshot().get(IRON));
        assertEquals(SettlementLiquidationState.SNAPSHOT_SAVED, first.state());
        assertEquals(2, first.batches().size());

        CompoundTag saved = data.save(new CompoundTag(), null);
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(saved, null);
        assertEquals(com.newfrontiers.core.persistence.NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, loaded.schemaVersion());
        SettlementLiquidationRecord restored = loaded.liquidationRecord(town.id()).orElseThrow();
        assertEquals(first, restored);
        assertTrue(loaded.economy(town.id()).orElseThrow().ledger().isLocked(),
                "loaded liquidating settlements must be locked");
        assertTrue(loaded.isSettlementLiquidating(town.id()));
    }

    @Test
    void recordRejectsChecksumMismatchMissingFieldsAndManifestTamper() throws Exception {
        UUID settlementId = UUID.randomUUID();
        UUID operationId = UUID.randomUUID();
        Map<ResourceLocation, Long> snapshot = Map.of(IRON, 70L);
        List<SettlementLiquidationRecord.Batch> batches = SettlementLiquidationService.manifestBatches(snapshot, operationId);
        assertThrows(IllegalArgumentException.class, () -> new SettlementLiquidationRecord(settlementId, operationId,
                SettlementLiquidationState.SNAPSHOT_SAVED, "test", 1L, 2L, snapshot, "deadbeef", batches, 0, 0L, "bad"));
        SettlementLiquidationRecord valid = new SettlementLiquidationRecord(settlementId, operationId,
                SettlementLiquidationState.SNAPSHOT_SAVED, "test", 1L, 2L, snapshot, null, batches, 0, 0L, "ok");
        CompoundTag missingSnapshot = valid.toTag();
        missingSnapshot.remove("snapshot");
        assertThrows(SettlementDataException.class, () -> SettlementLiquidationRecord.fromTag(missingSnapshot));
        CompoundTag missingChecksum = valid.toTag();
        missingChecksum.remove("snapshotChecksum");
        assertThrows(SettlementDataException.class, () -> SettlementLiquidationRecord.fromTag(missingChecksum));
        CompoundTag tamperedStacks = valid.toTag();
        CompoundTag batch = tamperedStacks.getList("batches", CompoundTag.TAG_COMPOUND).getCompound(0);
        CompoundTag stack = batch.getList("stacks", CompoundTag.TAG_COMPOUND).getCompound(0);
        stack.putInt("count", 1);
        assertThrows(SettlementDataException.class, () -> SettlementLiquidationRecord.fromTag(tamperedStacks));
    }

    @Test
    void malformedEmptyManifestCannotClaimMaterializedAndStockLockPersists() throws Exception {
        UUID settlementId = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class, () -> new SettlementLiquidationRecord(settlementId,
                UUID.randomUUID(), SettlementLiquidationState.MATERIALIZED, "bad", 1L, 1L,
                Map.of(IRON, 5L), null, List.of(), 0, 0L, "corrupt"));
        com.newfrontiers.economy.StockLedger ledger = new com.newfrontiers.economy.StockLedger();
        ledger.add(ItemResource.of(IRON), 3L);
        ledger.lock();
        var restored = com.newfrontiers.economy.StockLedger.fromTag(ledger.toTag());
        assertTrue(restored.isLocked(), "locked flag must persist in stock ledger NBT");
        assertThrows(EconomyDataException.class, () -> restored.remove(ItemResource.of(IRON), 1L));
    }

    @Test
    void failedSnapshotRequestUnlocksLedgerAndLeavesNoRecord() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = addSettlement(data);
        for (int i = 0; i < 4097; i++) {
            data.ensureEconomy(town.id()).ledger().add(
                    ItemResource.of(ResourceLocation.fromNamespaceAndPath("newfrontiers", "overflow_" + i)), 1L);
        }
        SettlementLiquidationRecord result = SettlementLiquidationService.ensureRequested(data, town.id(), 1L, "too big");
        org.junit.jupiter.api.Assertions.assertNull(result);
        assertFalse(data.ensureEconomy(town.id()).ledger().isLocked(), "failed snapshot must roll back lock");
        assertTrue(data.liquidationRecord(town.id()).isEmpty());
    }

    @Test
    void ensureEconomyLocksWhenLiquidationRecordAlreadyExists() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = new SettlementRecord(UUID.randomUUID(), "LockedLoadTown",
                "newfrontiers:north_american", "newfrontiers:new_world_union", Level.OVERWORLD,
                new BlockPos(0, 64, 0), SettlementStage.TOWN, 0, 0L);
        data.add(town);
        UUID op = UUID.randomUUID();
        SettlementLiquidationRecord record = new SettlementLiquidationRecord(town.id(), op,
                SettlementLiquidationState.SNAPSHOT_SAVED, "test", 1L, 1L, Map.of(), null, List.of(), 0, 0L, "empty");
        data.addLiquidationRecord(record);
        CompoundTag saved = data.save(new CompoundTag(), null);
        net.minecraft.nbt.ListTag economies = saved.getList("economies", CompoundTag.TAG_COMPOUND);
        for (int i = economies.size() - 1; i >= 0; i--) {
            CompoundTag entry = economies.getCompound(i);
            if (entry.contains("settlementId", net.minecraft.nbt.Tag.TAG_INT_ARRAY)
                    && town.id().equals(entry.getUUID("settlementId"))) {
                economies.remove(i);
            }
        }
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(saved, null);
        SettlementEconomy created = loaded.ensureEconomy(town.id());
        assertTrue(created.ledger().isLocked(), "repaired/new economy for liquidating settlement must be locked");
        assertThrows(EconomyDataException.class, () -> created.ledger().add(ItemResource.of(IRON), 1L));
    }

    @Test
    void pendingLiquidationPreventsSettlementDeletion() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = addSettlement(data);
        data.ensureEconomy(town.id()).ledger().add(ItemResource.of(IRON), 5L);
        assertNotNull(SettlementLiquidationService.ensureRequested(data, town.id(), 1L, "test"));
        assertThrows(SettlementDataException.class, () -> data.remove(town.id()));
        assertTrue(data.get(town.id()).isPresent());
        assertTrue(data.liquidationRecord(town.id()).isPresent());
    }

    @Test
    void unsupportedResourcePreservesSnapshotWithoutChests() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = addSettlement(data);
        data.ensureEconomy(town.id()).ledger().add(
                ItemResource.of(ResourceLocation.parse("newfrontiers:unknown_thing")), 3L);
        SettlementLiquidationRecord record = SettlementLiquidationService.ensureRequested(data, town.id(), 1L, "test");
        assertNotNull(record);
        assertTrue(record.batches().isEmpty());
        assertEquals(3L, record.snapshot().get(ResourceLocation.parse("newfrontiers:unknown_thing")));
        assertTrue(record.message().contains("unsupported"));
        assertEquals(SettlementLiquidationState.SNAPSHOT_SAVED, record.state());
    }

    @Test
    void emptySnapshotFinalizesThroughBoundedProcess() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = addSettlement(data);
        java.lang.reflect.Constructor<com.newfrontiers.settlement.SettlementService> ctor =
                com.newfrontiers.settlement.SettlementService.class.getDeclaredConstructor(NewFrontiersWorldData.class);
        ctor.setAccessible(true);
        SettlementLiquidationService service = new SettlementLiquidationService(ctor.newInstance(data), null);
        SettlementLiquidationRecord record = SettlementLiquidationService.ensureRequested(data, town.id(), 1L, "test");
        assertNotNull(record);
        assertTrue(record.snapshot().isEmpty());
        service.process(data, town.id(), 2L);
        service.process(data, town.id(), 3L);
        SettlementLiquidationRecord finalized = data.liquidationRecord(town.id()).orElseThrow();
        assertEquals(SettlementLiquidationState.FINALIZED, finalized.state());
        assertTrue(data.isOperationApplied("settlement-liquidation:" + town.id()));
    }
}
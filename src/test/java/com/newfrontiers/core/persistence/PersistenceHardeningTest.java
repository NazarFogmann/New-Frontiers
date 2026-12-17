// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.economy.CurrencyTransaction;
import com.newfrontiers.economy.EconomyDataException;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.economy.StockLedger;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.railway.RailwayTariffReservation;
import com.newfrontiers.railway.RailwayTariffStatus;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class PersistenceHardeningTest {
    private static SettlementRecord settlement(String name) {
        return new SettlementRecord(UUID.randomUUID(), name, "newfrontiers:north_american",
                "newfrontiers:new_world_union", Level.OVERWORLD, new BlockPos(10, 70, -20),
                SettlementStage.CAMP, 1, 500L);
    }

    private static NpcRecord npc(UUID settlementId, String name) {
        return new NpcRecord(UUID.randomUUID(), settlementId, name, "newfrontiers:north_american",
                "newfrontiers:new_world_union", "", Level.OVERWORLD, new BlockPos(10, 70, -20), null,
                NpcNeeds.initial(), NpcLifeState.ALIVE, null, 500L);
    }

    private static CompoundTag minimalRoot(int schema) {
        CompoundTag root = new CompoundTag();
        root.putInt("schemaVersion", schema);
        root.put("settlements", new ListTag());
        root.put("npcs", new ListTag());
        root.put("economies", new ListTag());
        root.put("diplomacy", new ListTag());
        root.put("rejected", new ListTag());
        return root;
    }

    // --- Schema 17 -> 18 fixture ---------------------------------------------------------

    @Test
    void schema17MigratesTo18PreservingDataAndAddingEmptyStores() throws Exception {
        NewFrontiersWorldData source = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement("SchemaSeventeen");
        source.add(town);
        NpcRecord resident = npc(town.id(), "Resident");
        source.addNpc(resident);
        SettlementEconomy economy = source.ensureEconomy(town.id());
        economy.ledger().add(com.newfrontiers.economy.ItemResource.parse("minecraft:wheat"), 12);
        economy = economy.withCurrency(new CurrencyTransaction(UUID.randomUUID(), town.id(), 250L,
                "grant", "grant:1", 10L, 10_250L));
        source.updateEconomy(economy);

        CompoundTag v17 = source.save(new CompoundTag(), null);
        v17.putInt("schemaVersion", 17);
        v17.remove("operationReceipts");
        v17.remove("economyQuarantines");
        v17.remove("settlementDeletionAudits");

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(v17, null);
        assertTrue(loaded.isWritable());
        assertTrue(loaded.wasMigrated());
        assertEquals(17, loaded.migratedFromVersion());
        assertEquals(NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, loaded.schemaVersion());
        assertTrue(loaded.isDirty());
        assertEquals(town, loaded.get(town.id()).orElseThrow());
        assertEquals(resident, loaded.npc(resident.id()).orElseThrow());
        SettlementEconomy loadedEconomy = loaded.economy(town.id()).orElseThrow();
        assertEquals(10_250L, loadedEconomy.currencyBalance());
        assertEquals(12L, loadedEconomy.ledger().balance(
                com.newfrontiers.economy.ItemResource.parse("minecraft:wheat")));
        assertEquals(1, loadedEconomy.currencyTransactions().size());
        assertTrue(loaded.operationReceipts().isEmpty());
        assertTrue(loaded.economyQuarantines().isEmpty());
        assertTrue(loaded.settlementDeletionAudits().isEmpty());
        assertEquals(0, loaded.rejectedCount());

        CompoundTag saved = loaded.save(new CompoundTag(), null);
        assertEquals(NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, saved.getInt("schemaVersion"));
        assertTrue(saved.contains("operationReceipts", Tag.TAG_LIST));
        assertTrue(saved.contains("economyQuarantines", Tag.TAG_LIST));
        assertTrue(saved.contains("settlementDeletionAudits", Tag.TAG_LIST));
        NewFrontiersWorldData reloaded = NewFrontiersWorldData.load(saved, null);
        assertFalse(reloaded.wasMigrated());
        assertEquals(NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, reloaded.schemaVersion());
        assertEquals(town, reloaded.get(town.id()).orElseThrow());
        assertEquals(resident, reloaded.npc(resident.id()).orElseThrow());
        assertEquals(10_250L, reloaded.economy(town.id()).orElseThrow().currencyBalance());
        assertEquals(0, reloaded.rejectedCount());

        // Future schema remains read-only.
        CompoundTag future = saved.copy();
        future.putInt("schemaVersion", NewFrontiersWorldData.CURRENT_SCHEMA_VERSION + 1);
        NewFrontiersWorldData readOnly = NewFrontiersWorldData.load(future, null);
        assertFalse(readOnly.isWritable());
        assertTrue(readOnly.loadError().contains("future schema"));
    }

    @Test
    void malformedNewRecordsAreQuarantinedOnLoad() throws Exception {
        NewFrontiersWorldData source = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement("QuarantineNew");
        source.add(town);
        CompoundTag root = source.save(new CompoundTag(), null);

        ListTag receipts = new ListTag();
        CompoundTag badReceipt = new CompoundTag();
        badReceipt.putString("operationKey", " ");
        badReceipt.putString("kind", "test");
        badReceipt.putLong("tick", 1L);
        receipts.add(badReceipt);
        root.put("operationReceipts", receipts);

        ListTag quarantines = new ListTag();
        quarantines.add(StringTag.valueOf("not a compound"));
        root.put("economyQuarantines", quarantines);

        ListTag audits = new ListTag();
        CompoundTag badAudit = new CompoundTag();
        badAudit.putUUID("auditId", UUID.randomUUID());
        badAudit.putUUID("deletedSettlementId", UUID.randomUUID());
        badAudit.putLong("currencyForfeited", -5L);
        audits.add(badAudit);
        root.put("settlementDeletionAudits", audits);

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertTrue(loaded.isWritable());
        assertEquals(1, loaded.settlementCount());
        assertEquals(0, loaded.operationReceiptCount());
        assertTrue(loaded.economyQuarantines().isEmpty());
        assertTrue(loaded.settlementDeletionAudits().isEmpty());
        assertTrue(loaded.rejectedCount() >= 3);
    }

    @Test
    void duplicateOperationReceiptsAreQuarantined() throws Exception {
        NewFrontiersWorldData source = NewFrontiersWorldData.empty();
        source.recordOperationApplied("op:dup", "test", 5L);
        CompoundTag root = source.save(new CompoundTag(), null);
        ListTag receipts = (ListTag) root.get("operationReceipts");
        CompoundTag copy = receipts.getCompound(0).copy();
        copy.putLong("tick", 99L);
        receipts.add(copy);

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertEquals(1, loaded.operationReceiptCount());
        assertEquals(1, loaded.rejectedCount());
        assertTrue(loaded.isOperationApplied("op:dup"));
    }

    @Test
    void deletionAuditListIsBoundedAndKeepsMostRecent() throws Exception {
        CompoundTag root = minimalRoot(18);
        ListTag audits = new ListTag();
        List<UUID> ids = new java.util.ArrayList<>();
        for (int i = 0; i < SettlementDeletionAudit.MAX_LIST_SIZE + 5; i++) {
            UUID deletedId = UUID.nameUUIDFromBytes(("deleted:" + i).getBytes(StandardCharsets.UTF_8));
            ids.add(deletedId);
            SettlementDeletionAudit audit = new SettlementDeletionAudit(
                    UUID.nameUUIDFromBytes(("audit:" + i).getBytes(StandardCharsets.UTF_8)),
                    deletedId, "Old " + i, i, 0, "", 0L, 0L, 0L, 0, 0L, 0, 0, "trim");
            audits.add(audit.toTag());
        }
        root.put("settlementDeletionAudits", audits);

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertEquals(SettlementDeletionAudit.MAX_LIST_SIZE, loaded.settlementDeletionAudits().size());
        assertTrue(loaded.settlementDeletionAudit(ids.getFirst()).isEmpty());
        assertEquals("Old " + (ids.size() - 1),
                loaded.settlementDeletionAudit(ids.getLast()).orElseThrow().settlementName());
        assertEquals(0, loaded.rejectedCount());
    }

    // --- Economy quarantine hardening ----------------------------------------------------

    @Test
    void genuinelyNewSettlementMissingEconomyGetsDeterministicDefault() {
        SettlementRecord town = settlement("MissingEconomy");
        CompoundTag root = minimalRoot(18);
        ((ListTag) root.get("settlements")).add(town.toTag());

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertTrue(loaded.isWritable());
        assertFalse(loaded.isEconomyQuarantined(town.id()));
        assertEquals(SettlementEconomy.DEFAULT_CURRENCY_BALANCE,
                loaded.economy(town.id()).orElseThrow().currencyBalance());
        assertTrue(loaded.isDirty());
        assertEquals(0, loaded.rejectedCount());
    }

    private static CompoundTag rootWithEconomy(SettlementRecord town, CompoundTag economyTag) {
        CompoundTag root = minimalRoot(18);
        ((ListTag) root.get("settlements")).add(town.toTag());
        ListTag economies = new ListTag();
        economies.add(economyTag);
        root.put("economies", economies);
        return root;
    }

    private static CompoundTag validEconomyTag(UUID settlementId) {
        return SettlementEconomy.createDefault(settlementId).toTag();
    }

    private static void assertQuarantinedNoMint(CompoundTag corruptRoot, SettlementRecord town)
            throws Exception {
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(corruptRoot, null);
        assertTrue(loaded.isWritable());
        assertTrue(loaded.get(town.id()).isPresent());
        assertTrue(loaded.economy(town.id()).isEmpty(), "corrupt economy must not load");
        assertTrue(loaded.isEconomyQuarantined(town.id()));
        assertTrue(loaded.economyQuarantineReason(town.id()).orElseThrow().length() <= 256);
        assertTrue(loaded.rejectedCount() >= 1);
        assertThrows(SettlementDataException.class, () -> loaded.ensureEconomy(town.id()));
        assertThrows(SettlementDataException.class, () -> loaded.availableCurrency(town.id()));
        assertEquals(1, loaded.economyQuarantines().size());

        // Save/load restart preserves quarantine, rejection and never mints a default.
        CompoundTag saved = loaded.save(new CompoundTag(), null);
        NewFrontiersWorldData reloaded = NewFrontiersWorldData.load(saved, null);
        assertTrue(reloaded.isEconomyQuarantined(town.id()));
        assertTrue(reloaded.economy(town.id()).isEmpty());
        assertThrows(SettlementDataException.class, () -> reloaded.ensureEconomy(town.id()));
        assertEquals(loaded.rejectedCount(), reloaded.rejectedCount());
        assertEquals(1, reloaded.economyQuarantines().size());

        // Repeated restart is deterministic: no duplicate quarantine, no default.
        NewFrontiersWorldData third = NewFrontiersWorldData.load(reloaded.save(new CompoundTag(), null), null);
        assertTrue(third.isEconomyQuarantined(town.id()));
        assertEquals(1, third.economyQuarantines().size());
        assertTrue(third.economy(town.id()).isEmpty());
        assertEquals(loaded.rejectedCount(), third.rejectedCount());
    }

    @Test
    void corruptSerializedEconomiesAreQuarantinedRatherThanDefaulted() throws Exception {
        SettlementRecord town = settlement("CorruptEconomy");

        CompoundTag wrongType = rootWithEconomy(town, validEconomyTag(town.id()));
        ((ListTag) wrongType.get("economies")).getCompound(0).putString("currencyBalance", "oops");
        assertQuarantinedNoMint(wrongType, town);

        CompoundTag negative = rootWithEconomy(town, validEconomyTag(town.id()));
        ((ListTag) negative.get("economies")).getCompound(0).putLong("currencyBalance", -1L);
        assertQuarantinedNoMint(negative, town);

        CompoundTag badStock = rootWithEconomy(town, validEconomyTag(town.id()));
        ((ListTag) badStock.get("economies")).getCompound(0).remove("stock");
        assertQuarantinedNoMint(badStock, town);

        SettlementEconomy journaled = SettlementEconomy.createDefault(town.id()).withCurrency(
                new CurrencyTransaction(UUID.randomUUID(), town.id(), -125L, "test", "ref", 5L, 9_875L));
        CompoundTag brokenJournal = rootWithEconomy(town, journaled.toTag());
        ((ListTag) brokenJournal.get("economies")).getCompound(0).putLong("currencyBalance", 9_900L);
        assertQuarantinedNoMint(brokenJournal, town);

        CompoundTag brokenStockEntries = rootWithEconomy(town, validEconomyTag(town.id()));
        CompoundTag stock = ((ListTag) brokenStockEntries.get("economies")).getCompound(0)
                .getCompound("stock");
        stock.remove("balances");
        assertQuarantinedNoMint(brokenStockEntries, town);
    }

    @Test
    void unattributedCorruptEconomyQuarantinesAllSettlementsWithoutValidEconomy() {
        SettlementRecord validTown = settlement("ValidEconomy");
        SettlementRecord victim = settlement("VictimEconomy");
        CompoundTag root = minimalRoot(18);
        ((ListTag) root.get("settlements")).add(validTown.toTag());
        ((ListTag) root.get("settlements")).add(victim.toTag());
        ListTag economies = new ListTag();
        economies.add(validEconomyTag(validTown.id()));
        CompoundTag unattributed = new CompoundTag();
        unattributed.putString("stock", "not a compound");
        economies.add(unattributed);
        root.put("economies", economies);

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertTrue(loaded.isWritable());
        assertEquals(10_000L, loaded.economy(validTown.id()).orElseThrow().currencyBalance());
        assertFalse(loaded.isEconomyQuarantined(validTown.id()));
        assertTrue(loaded.isEconomyQuarantined(victim.id()));
        assertTrue(loaded.economyQuarantineReason(victim.id()).orElseThrow().contains("unattributed"));
        assertTrue(loaded.economy(victim.id()).isEmpty());
        assertThrows(SettlementDataException.class, () -> loaded.ensureEconomy(victim.id()));
        assertEquals(1, loaded.economyQuarantines().size());

        NewFrontiersWorldData reloaded = NewFrontiersWorldData.load(loaded.save(new CompoundTag(), null), null);
        assertTrue(reloaded.isEconomyQuarantined(victim.id()));
        assertTrue(reloaded.economy(victim.id()).isEmpty());
        assertEquals(1, reloaded.economyQuarantines().size());
    }

    @Test
    void nonCompoundEconomyEntryConservativelyBlocksMissingDefaults() {
        SettlementRecord town = settlement("VictimNonCompound");
        CompoundTag root = minimalRoot(18);
        ((ListTag) root.get("settlements")).add(town.toTag());
        ListTag economies = new ListTag();
        economies.add(StringTag.valueOf("corrupt"));
        root.put("economies", economies);
        // A list with only a non-compound entry is legal NBT and must be rejected as unattributed.

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertTrue(loaded.isEconomyQuarantined(town.id()));
        assertTrue(loaded.economy(town.id()).isEmpty());
        assertThrows(SettlementDataException.class, () -> loaded.ensureEconomy(town.id()));
    }

    @Test
    void legacyEconomyWithoutCurrencyKeyStillDefaultsOnWorldLoad() {
        SettlementRecord town = settlement("LegacyEconomy");
        CompoundTag legacy = validEconomyTag(town.id());
        legacy.remove("currencyBalance");
        legacy.remove("currencyTransactions");
        CompoundTag root = rootWithEconomy(town, legacy);

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertFalse(loaded.isEconomyQuarantined(town.id()));
        assertEquals(10_000L, loaded.economy(town.id()).orElseThrow().currencyBalance());
    }

    // --- Durable operation receipts ------------------------------------------------------

    @Test
    void operationReceiptsAreValidatedIdempotentAndDurable() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        assertFalse(data.isOperationApplied("op:1"));
        assertFalse(data.isOperationApplied(null));
        assertFalse(data.isOperationApplied("   "));

        data.recordOperationApplied("  op:1  ", "trade", 42L);
        assertTrue(data.isOperationApplied("op:1"));
        assertTrue(data.isOperationApplied("  op:1 "));
        assertEquals(1, data.operationReceiptCount());
        assertTrue(data.isDirty());

        data.setDirty(false);
        data.recordOperationApplied("op:1", "other-kind", 99L);
        assertEquals(1, data.operationReceiptCount());
        assertFalse(data.isDirty(), "idempotent duplicate must be a no-op");
        assertEquals("trade", data.operationReceipts().getFirst().kind());
        assertEquals(42L, data.operationReceipts().getFirst().tick());

        assertThrows(SettlementDataException.class,
                () -> data.recordOperationApplied("", "trade", 1L));
        assertThrows(SettlementDataException.class,
                () -> data.recordOperationApplied("   ", "trade", 1L));
        assertThrows(SettlementDataException.class,
                () -> data.recordOperationApplied("x".repeat(OperationReceipt.MAX_OPERATION_KEY_LENGTH + 1),
                        "trade", 1L));
        assertThrows(SettlementDataException.class,
                () -> data.recordOperationApplied("op:bad-kind", "", 1L));
        assertThrows(SettlementDataException.class,
                () -> data.recordOperationApplied("op:bad-tick", "trade", -1L));
        assertEquals(1, data.operationReceiptCount());

        data.recordOperationApplied("op:2", "item", 50L);
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(data.save(new CompoundTag(), null), null);
        assertEquals(2, loaded.operationReceiptCount());
        assertTrue(loaded.isOperationApplied("op:1"));
        assertTrue(loaded.isOperationApplied("op:2"));
        assertEquals("item", loaded.operationReceipts().get(1).kind());
        assertEquals(50L, loaded.operationReceipts().get(1).tick());

        CompoundTag future = new CompoundTag();
        future.putInt("schemaVersion", NewFrontiersWorldData.CURRENT_SCHEMA_VERSION + 1);
        NewFrontiersWorldData readOnly = NewFrontiersWorldData.load(future, null);
        assertThrows(SettlementDataException.class,
                () -> readOnly.recordOperationApplied("op:ro", "trade", 1L));
    }

    // --- Reservation-aware treasury primitives -------------------------------------------

    private static RailwayTariffReservation tariff(UUID payer, UUID payee, long reserved,
            long settled, RailwayTariffStatus status) {
        return new RailwayTariffReservation(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                payer, payee, 10, 1, reserved, settled, status, 1L, 1L, "test");
    }

    @Test
    void reservedAndAvailableCurrencyCountOnlyOpenPayerReservations() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord payer = settlement("Payer");
        SettlementRecord payee = settlement("Payee");
        data.add(payer);
        data.add(payee);
        data.addRailwayTariffReservation(tariff(payer.id(), payee.id(), 100L, 0L,
                RailwayTariffStatus.RESERVED));
        data.addRailwayTariffReservation(tariff(payer.id(), payee.id(), 250L, 0L,
                RailwayTariffStatus.RESERVED));
        data.addRailwayTariffReservation(tariff(payer.id(), payee.id(), 400L, 400L,
                RailwayTariffStatus.SETTLED));
        data.addRailwayTariffReservation(tariff(payer.id(), payee.id(), 300L, 0L,
                RailwayTariffStatus.RELEASED));
        data.addRailwayTariffReservation(tariff(payee.id(), payer.id(), 75L, 0L,
                RailwayTariffStatus.RESERVED));

        assertEquals(350L, data.reservedCurrency(payer.id()));
        assertEquals(9_650L, data.availableCurrency(payer.id()));
        assertEquals(75L, data.reservedCurrency(payee.id()));
        assertEquals(9_925L, data.availableCurrency(payee.id()));
        assertThrows(SettlementDataException.class, () -> data.reservedCurrency(UUID.randomUUID()));
        assertThrows(SettlementDataException.class, () -> data.availableCurrency(UUID.randomUUID()));
        assertThrows(SettlementDataException.class, () -> data.reservedCurrency(null));
        assertThrows(SettlementDataException.class, () -> data.availableCurrency(null));
    }

    @Test
    void availableCurrencyRejectsNegativeResultAndReservedOverflow() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement("LowBalance");
        SettlementRecord payee = settlement("Payee");
        data.add(town);
        data.add(payee);
        data.updateEconomy(new SettlementEconomy(town.id(), new StockLedger(), List.of(), 100L, List.of()));
        data.addRailwayTariffReservation(tariff(town.id(), payee.id(), 250L, 0L,
                RailwayTariffStatus.RESERVED));
        assertEquals(250L, data.reservedCurrency(town.id()));
        assertThrows(SettlementDataException.class, () -> data.availableCurrency(town.id()));

        NewFrontiersWorldData overflow = NewFrontiersWorldData.empty();
        SettlementRecord rich = settlement("Overflow");
        overflow.add(rich);
        long big = Long.MAX_VALUE / 2L + 1L;
        overflow.addRailwayTariffReservation(tariff(rich.id(), payee.id(), big, 0L,
                RailwayTariffStatus.RESERVED));
        overflow.addRailwayTariffReservation(tariff(rich.id(), payee.id(), big, 0L,
                RailwayTariffStatus.RESERVED));
        assertThrows(SettlementDataException.class, () -> overflow.reservedCurrency(rich.id()));
        assertThrows(SettlementDataException.class, () -> overflow.availableCurrency(rich.id()));
    }
}

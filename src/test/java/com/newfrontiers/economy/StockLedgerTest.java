// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class StockLedgerTest {
    private static final ItemResource WHEAT = ItemResource.parse("minecraft:wheat");
    private static final ItemResource BREAD = ItemResource.parse("minecraft:bread");
    private static final ItemResource IRON = ItemResource.parse("minecraft:iron_ingot");

    @Test
    void abstractStockAddsRemovesAndRejectsInvalidQuantities() throws Exception {
        StockLedger ledger = new StockLedger();
        ledger.add(WHEAT, 10);
        assertEquals(10, ledger.balance(WHEAT));
        ledger.remove(WHEAT, 4);
        assertEquals(6, ledger.balance(WHEAT));
        assertThrows(EconomyDataException.class, () -> ledger.add(WHEAT, 0));
        assertThrows(EconomyDataException.class, () -> ledger.remove(WHEAT, -1));
        assertThrows(EconomyDataException.class, () -> ledger.remove(WHEAT, 7));
        assertEquals(6, ledger.balance(WHEAT));
    }

    @Test
    void reservationsCannotExceedAvailableStock() throws Exception {
        StockLedger ledger = new StockLedger();
        ledger.add(WHEAT, 10);
        ledger.reserve(WHEAT, 7);
        assertEquals(7, ledger.reserved(WHEAT));
        assertEquals(3, ledger.available(WHEAT));
        assertThrows(EconomyDataException.class, () -> ledger.reserve(WHEAT, 4));
        assertThrows(EconomyDataException.class, () -> ledger.remove(WHEAT, 4));
        ledger.release(WHEAT, 2);
        assertEquals(5, ledger.reserved(WHEAT));
        assertEquals(5, ledger.available(WHEAT));
        assertThrows(EconomyDataException.class, () -> ledger.release(WHEAT, 6));
    }

    @Test
    void successfulTransactionMovesInputsToOutputs() throws Exception {
        StockLedger ledger = new StockLedger();
        ledger.add(WHEAT, 10);

        StockLedger.TransactionResult result = ledger.applyTransaction(
                UUID.randomUUID(), Map.of(WHEAT, 3L), Map.of(BREAD, 1L));

        assertEquals(StockLedger.TransactionResult.APPLIED, result);
        assertEquals(7, ledger.balance(WHEAT));
        assertEquals(1, ledger.balance(BREAD));
    }

    @Test
    void failedTransactionChangesNothing() throws Exception {
        StockLedger ledger = new StockLedger();
        ledger.add(WHEAT, 2);
        StockLedger before = roundTrip(ledger);

        StockLedger.TransactionResult result = ledger.applyTransaction(
                UUID.randomUUID(), Map.of(WHEAT, 3L), Map.of(BREAD, 1L));

        assertEquals(StockLedger.TransactionResult.INSUFFICIENT_STOCK, result);
        assertEquals(before.balances(), ledger.balances());
        assertEquals(0, ledger.balance(BREAD));
    }

    @Test
    void reservedStockCannotBeConsumedByTransaction() throws Exception {
        StockLedger ledger = new StockLedger();
        ledger.add(WHEAT, 5);
        ledger.reserve(WHEAT, 4);

        assertEquals(StockLedger.TransactionResult.INSUFFICIENT_STOCK,
                ledger.applyTransaction(UUID.randomUUID(), Map.of(WHEAT, 2L), Map.of(BREAD, 1L)));
        assertEquals(5, ledger.balance(WHEAT));
        assertEquals(4, ledger.reserved(WHEAT));
    }

    @Test
    void repeatedTransactionIdIsIdempotent() throws Exception {
        StockLedger ledger = new StockLedger();
        ledger.add(WHEAT, 10);
        UUID id = UUID.randomUUID();

        assertEquals(StockLedger.TransactionResult.APPLIED,
                ledger.applyTransaction(id, Map.of(WHEAT, 3L), Map.of(BREAD, 1L)));
        assertEquals(StockLedger.TransactionResult.DUPLICATE,
                ledger.applyTransaction(id, Map.of(WHEAT, 3L), Map.of(BREAD, 1L)));
        assertEquals(7, ledger.balance(WHEAT));
        assertEquals(1, ledger.balance(BREAD));
    }

    @Test
    void transactionWithRepeatedIdempotencySurvivesSerialization() throws Exception {
        StockLedger ledger = new StockLedger();
        ledger.add(WHEAT, 10);
        UUID id = UUID.randomUUID();
        ledger.applyTransaction(id, Map.of(WHEAT, 3L), Map.of(BREAD, 1L));

        StockLedger loaded = StockLedger.fromTag(ledger.toTag());
        assertEquals(StockLedger.TransactionResult.DUPLICATE,
                loaded.applyTransaction(id, Map.of(WHEAT, 3L), Map.of(BREAD, 1L)));
        assertEquals(7, loaded.balance(WHEAT));
        assertEquals(1, loaded.balance(BREAD));
    }

    @Test
    void serializationPreservesBalancesReservationsAndTransactions() throws Exception {
        StockLedger ledger = new StockLedger();
        ledger.add(WHEAT, 12);
        ledger.reserve(WHEAT, 5);
        ledger.add(IRON, 3);
        UUID id = UUID.randomUUID();
        ledger.applyTransaction(id, Map.of(IRON, 1L), Map.of(BREAD, 2L));

        StockLedger loaded = StockLedger.fromTag(ledger.toTag());
        assertEquals(12, loaded.balance(WHEAT));
        assertEquals(5, loaded.reserved(WHEAT));
        assertEquals(2, loaded.balance(IRON));
        assertEquals(2, loaded.balance(BREAD));
        assertEquals(StockLedger.TransactionResult.DUPLICATE,
                loaded.applyTransaction(id, Map.of(IRON, 1L), Map.of(BREAD, 2L)));
    }

    @Test
    void transactionCanOverlapInputAndOutputAndNeverGoNegative() throws Exception {
        StockLedger ledger = new StockLedger();
        ledger.add(WHEAT, 4);
        ledger.add(BREAD, 1);
        assertEquals(StockLedger.TransactionResult.APPLIED,
                ledger.applyTransaction(UUID.randomUUID(), Map.of(WHEAT, 2L), Map.of(WHEAT, 1L, BREAD, 2L)));
        assertEquals(3, ledger.balance(WHEAT));
        assertEquals(3, ledger.balance(BREAD));
    }

    @Test
    void physicalEntriesRequireStorageAndSnapshotsAreImmutable() {
        assertThrows(IllegalArgumentException.class,
                () -> new StockEntry(WHEAT, 1, StockEntry.StockRepresentation.PHYSICAL, null));
        StorageRef storage = new StorageRef(Level.OVERWORLD, BlockPos.ZERO, "test crate");
        StockEntry.PhysicalSnapshot snapshot = new StockEntry.PhysicalSnapshot(storage, Map.of());
        assertEquals(storage, snapshot.storage());
        assertTrue(snapshot.quantities().isEmpty());
        assertEquals(0, snapshot.total());
    }

    private static StockLedger roundTrip(StockLedger ledger) throws Exception {
        return StockLedger.fromTag(ledger.toTag());
    }
}

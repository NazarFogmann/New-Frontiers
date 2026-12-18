// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/**
 * Integer-only abstract stock ledger for one settlement.
 *
 * <p>Invariants:</p>
 * <ul>
 *   <li>balances and reservations are non-negative;</li>
 *   <li>reserved quantity never exceeds the balance;</li>
 *   <li>a transaction applies all inputs and outputs atomically or changes nothing;</li>
 *   <li>a transaction id already in the bounded history is never applied twice;</li>
 *   <li>serialization preserves balances, reservations and recent transaction ids.</li>
 * </ul>
 *
 * <p>This ledger represents abstract accounting only. Physical inventories are measured separately
 * by {@link PhysicalInventoryAdapter}; no automatic conversion is performed in Phase 2.</p>
 */
public final class StockLedger {
    public static final int MAX_TRANSACTION_HISTORY = 256;

    private final Map<ItemResource, Long> balances = new LinkedHashMap<>();
    private final Map<ItemResource, Long> reservations = new LinkedHashMap<>();
    private final LinkedHashSet<UUID> appliedTransactions = new LinkedHashSet<>();
    private boolean locked;

    /** Locks this ledger once settlement destruction/liquidation begins. */
    public void lock() {
        this.locked = true;
    }

    public boolean isLocked() {
        return locked;
    }

    /** Reverses a lock only when persisting the destruction request itself failed. */
    public void unlockAfterFailedLiquidationRequest() {
        this.locked = false;
    }

    private void requireUnlocked() throws EconomyDataException {
        if (locked) {
            throw new EconomyDataException("settlement economy is locked for destruction/liquidation");
        }
    }

    public StockLedger() {
    }

    public long balance(ItemResource resource) {
        return balances.getOrDefault(resource, 0L);
    }

    public long reserved(ItemResource resource) {
        return reservations.getOrDefault(resource, 0L);
    }

    public long available(ItemResource resource) {
        return balance(resource) - reserved(resource);
    }

    public Map<ItemResource, Long> balances() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(balances));
    }

    public Map<ItemResource, Long> reservations() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(reservations));
    }

    public List<StockEntry> abstractEntries() {
        return balances.entrySet().stream()
                .map(entry -> new StockEntry(entry.getKey(), entry.getValue(), StockEntry.StockRepresentation.ABSTRACT, null))
                .toList();
    }

    public void add(ItemResource resource, long amount) throws EconomyDataException {
        requireUnlocked();
        requireResource(resource);
        requirePositive(amount);
        long current = balance(resource);
        long updated = safeAdd(current, amount);
        balances.put(resource, updated);
    }

    public void remove(ItemResource resource, long amount) throws EconomyDataException {
        requireUnlocked();
        requireResource(resource);
        requirePositive(amount);
        if (available(resource) < amount) {
            throw new EconomyDataException("insufficient available stock for " + resource + ": requested "
                    + amount + ", available " + available(resource));
        }
        long updated = balance(resource) - amount;
        setBalance(resource, updated);
    }

    public void reserve(ItemResource resource, long amount) throws EconomyDataException {
        requireUnlocked();
        requireResource(resource);
        requirePositive(amount);
        if (available(resource) < amount) {
            throw new EconomyDataException("cannot reserve more than available for " + resource);
        }
        reservations.put(resource, safeAdd(reserved(resource), amount));
    }

    public void release(ItemResource resource, long amount) throws EconomyDataException {
        requireUnlocked();
        requireResource(resource);
        requirePositive(amount);
        long current = reserved(resource);
        if (current < amount) {
            throw new EconomyDataException("cannot release more than reserved for " + resource);
        }
        long updated = current - amount;
        if (updated == 0L) {
            reservations.remove(resource);
        } else {
            reservations.put(resource, updated);
        }
    }

    /**
     * Atomically consumes a previously reserved quantity: the reservation and the balance are both
     * reduced by the same amount. Fails without changing either when the reservation or balance is
     * insufficient. This is the only supported path for turning a railway reservation into payment.
     */
    public void consumeReserved(ItemResource resource, long amount) throws EconomyDataException {
        requireUnlocked();
        requireResource(resource);
        requirePositive(amount);
        long reservedCurrent = reserved(resource);
        long balanceCurrent = balance(resource);
        if (reservedCurrent < amount) {
            throw new EconomyDataException("cannot consume more than reserved for " + resource);
        }
        if (balanceCurrent < amount) {
            throw new EconomyDataException("cannot consume more than the balance for " + resource);
        }
        long balanceUpdated = balanceCurrent - amount;
        if (balanceUpdated == 0L) {
            balances.remove(resource);
        } else {
            balances.put(resource, balanceUpdated);
        }
        long reservedUpdated = reservedCurrent - amount;
        if (reservedUpdated == 0L) {
            reservations.remove(resource);
        } else {
            reservations.put(resource, reservedUpdated);
        }
    }

    /**
     * Atomically applies a transaction. Inputs are checked against unreserved available balances;
     * outputs are credited only after every input check succeeds.
     */
    public TransactionResult applyTransaction(
            UUID transactionId,
            Map<ItemResource, Long> inputs,
            Map<ItemResource, Long> outputs) throws EconomyDataException {
        requireUnlocked();
        if (transactionId == null) {
            throw new EconomyDataException("transaction id must not be null");
        }
        if (appliedTransactions.contains(transactionId)) {
            return TransactionResult.DUPLICATE;
        }

        Map<ItemResource, Long> working = new LinkedHashMap<>(balances);
        Map<ItemResource, Long> checkedInputs = validateQuantities(inputs);
        Map<ItemResource, Long> checkedOutputs = validateQuantities(outputs);

        for (Map.Entry<ItemResource, Long> input : checkedInputs.entrySet()) {
            long reservedAmount = reserved(input.getKey());
            long availableInWorking = working.getOrDefault(input.getKey(), 0L) - reservedAmount;
            if (availableInWorking < input.getValue()) {
                return TransactionResult.INSUFFICIENT_STOCK;
            }
            long updated = working.getOrDefault(input.getKey(), 0L) - input.getValue();
            if (updated == 0L) {
                working.remove(input.getKey());
            } else {
                working.put(input.getKey(), updated);
            }
        }

        for (Map.Entry<ItemResource, Long> output : checkedOutputs.entrySet()) {
            long updated = safeAdd(working.getOrDefault(output.getKey(), 0L), output.getValue());
            working.put(output.getKey(), updated);
        }

        balances.clear();
        balances.putAll(working);
        appliedTransactions.add(transactionId);
        trimTransactionHistory();
        return TransactionResult.APPLIED;
    }

    private void trimTransactionHistory() {
        while (appliedTransactions.size() > MAX_TRANSACTION_HISTORY) {
            var iterator = appliedTransactions.iterator();
            iterator.next();
            iterator.remove();
        }
    }

    private static Map<ItemResource, Long> validateQuantities(Map<ItemResource, Long> values)
            throws EconomyDataException {
        if (values == null || values.isEmpty()) {
            return Map.of();
        }
        Map<ItemResource, Long> copy = new LinkedHashMap<>();
        for (Map.Entry<ItemResource, Long> entry : values.entrySet()) {
            requireResource(entry.getKey());
            requirePositive(entry.getValue());
            copy.put(entry.getKey(), entry.getValue());
        }
        return copy;
    }

    private void setBalance(ItemResource resource, long value) {
        if (value == 0L) {
            balances.remove(resource);
        } else {
            balances.put(resource, value);
        }
    }

    private static void requireResource(ItemResource resource) throws EconomyDataException {
        if (resource == null) {
            throw new EconomyDataException("resource must not be null");
        }
    }

    private static void requirePositive(long amount) throws EconomyDataException {
        if (amount <= 0L) {
            throw new EconomyDataException("quantity must be positive: " + amount);
        }
    }

    private static long safeAdd(long left, long right) throws EconomyDataException {
        try {
            return Math.addExact(left, right);
        } catch (ArithmeticException e) {
            throw new EconomyDataException("stock quantity overflow", e);
        }
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        ListTag balanceList = new ListTag();
        for (Map.Entry<ItemResource, Long> entry : balances.entrySet()) {
            balanceList.add(entry(entry.getKey(), entry.getValue()));
        }
        tag.put("balances", balanceList);

        ListTag reservationList = new ListTag();
        for (Map.Entry<ItemResource, Long> entry : reservations.entrySet()) {
            reservationList.add(entry(entry.getKey(), entry.getValue()));
        }
        tag.put("reservations", reservationList);

        ListTag transactions = new ListTag();
        for (UUID id : appliedTransactions) {
            CompoundTag transaction = new CompoundTag();
            transaction.putUUID("id", id);
            transactions.add(transaction);
        }
        tag.put("transactions", transactions);
        tag.putBoolean("locked", locked);
        return tag;
    }

    private static CompoundTag entry(ItemResource resource, long amount) {
        CompoundTag tag = new CompoundTag();
        tag.put("resource", resource.toTag());
        tag.putLong("amount", amount);
        return tag;
    }

    public static StockLedger fromTag(CompoundTag tag) throws EconomyDataException {
        StockLedger ledger = new StockLedger();
        if (tag == null) {
            return ledger;
        }
        if (tag.contains("locked")) {
            if (!tag.contains("locked", Tag.TAG_BYTE)) {
                throw new EconomyDataException("stock ledger locked flag has the wrong type");
            }
            ledger.locked = tag.getBoolean("locked");
        }

        for (CompoundTag entry : readList(tag, "balances")) {
            ItemResource resource = readResource(entry);
            long amount = entry.getLong("amount");
            if (amount <= 0L) {
                throw new EconomyDataException("non-positive balance for " + resource);
            }
            if (ledger.balances.containsKey(resource)) {
                throw new EconomyDataException("duplicate balance entry for " + resource);
            }
            ledger.balances.put(resource, amount);
        }

        for (CompoundTag entry : readList(tag, "reservations")) {
            ItemResource resource = readResource(entry);
            long amount = entry.getLong("amount");
            if (amount <= 0L) {
                throw new EconomyDataException("non-positive reservation for " + resource);
            }
            if (ledger.reservations.containsKey(resource)) {
                throw new EconomyDataException("duplicate reservation entry for " + resource);
            }
            if (amount > ledger.balance(resource)) {
                throw new EconomyDataException("reservation exceeds balance for " + resource);
            }
            ledger.reservations.put(resource, amount);
        }

        for (CompoundTag entry : readList(tag, "transactions")) {
            if (!entry.contains("id", Tag.TAG_INT_ARRAY)) {
                throw new EconomyDataException("invalid transaction id record");
            }
            UUID id = entry.getUUID("id");
            if (id == null) {
                throw new EconomyDataException("missing transaction id");
            }
            if (ledger.appliedTransactions.size() < MAX_TRANSACTION_HISTORY) {
                ledger.appliedTransactions.add(id);
            }
        }
        return ledger;
    }

    private static List<CompoundTag> readList(CompoundTag tag, String key) throws EconomyDataException {
        if (!tag.contains(key, Tag.TAG_LIST)) {
            throw new EconomyDataException("missing list: " + key);
        }
        ListTag list = tag.getList(key, Tag.TAG_COMPOUND);
        List<CompoundTag> result = new java.util.ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            result.add(list.getCompound(i));
        }
        return result;
    }

    private static ItemResource readResource(CompoundTag entry) throws EconomyDataException {
        if (!entry.contains("resource", Tag.TAG_COMPOUND)) {
            throw new EconomyDataException("stock entry is missing its resource");
        }
        return ItemResource.fromTag(entry.getCompound("resource"));
    }

    public enum TransactionResult {
        APPLIED,
        DUPLICATE,
        INSUFFICIENT_STOCK
    }
}

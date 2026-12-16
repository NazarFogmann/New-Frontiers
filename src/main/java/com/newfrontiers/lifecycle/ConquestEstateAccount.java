// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.lifecycle;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/** Bounded persistent estate account used when no single responsible player wallet exists. */
public final class ConquestEstateAccount {
    public static final int MAX_TRANSACTIONS = 64;

    private final String key;
    private final long balance;
    private final List<EstateTransaction> transactions;

    public ConquestEstateAccount(String key, long balance, List<EstateTransaction> transactions) {
        key = key == null ? "" : key.trim();
        if (key.isEmpty() || key.length() > 128) throw new IllegalArgumentException("invalid estate key");
        if (balance < 0L) throw new IllegalArgumentException("estate balance must not be negative");
        this.key = key;
        this.balance = balance;
        List<EstateTransaction> journal = new ArrayList<>();
        if (transactions != null) {
            for (EstateTransaction transaction : transactions) {
                if (transaction == null) continue;
                if (!key.equals(transaction.accountKey())) {
                    throw new IllegalArgumentException("estate transaction belongs to another account");
                }
                journal.add(transaction);
            }
        }
        int excess = journal.size() - MAX_TRANSACTIONS;
        if (excess > 0) journal.subList(0, excess).clear();
        this.transactions = List.copyOf(journal);
    }

    public static ConquestEstateAccount empty(String key) {
        return new ConquestEstateAccount(key, 0L, List.of());
    }

    public String key() { return key; }
    public long balance() { return balance; }
    public List<EstateTransaction> transactions() { return transactions; }

    public boolean hasReference(String reference) {
        for (EstateTransaction transaction : transactions) {
            if (transaction.reference().equals(reference)) return true;
        }
        return false;
    }

    public ConquestEstateAccount withTransaction(EstateTransaction transaction) {
        Objects.requireNonNull(transaction, "transaction");
        if (!key.equals(transaction.accountKey())) {
            throw new IllegalArgumentException("estate transaction belongs to another account");
        }
        long expected;
        try {
            expected = Math.addExact(balance, transaction.amount());
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("estate balance overflow", e);
        }
        if (expected != transaction.balanceAfter()) {
            throw new IllegalArgumentException("estate transaction does not continue balance");
        }
        if (expected < 0L) throw new IllegalArgumentException("estate balance must not be negative");
        List<EstateTransaction> next = new ArrayList<>(transactions);
        next.add(transaction);
        return new ConquestEstateAccount(key, expected, next);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putString("key", key);
        tag.putLong("balance", balance);
        ListTag list = new ListTag();
        for (EstateTransaction transaction : transactions) list.add(transaction.toTag());
        tag.put("transactions", list);
        return tag;
    }

    public static ConquestEstateAccount fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null || !tag.contains("key", Tag.TAG_STRING)) {
            throw new SettlementDataException("estate account key missing");
        }
        try {
            List<EstateTransaction> transactions = new ArrayList<>();
            if (tag.contains("transactions", Tag.TAG_LIST)) {
                ListTag list = tag.getList("transactions", Tag.TAG_COMPOUND);
                for (int i = 0; i < list.size(); i++) {
                    transactions.add(EstateTransaction.fromTag(list.getCompound(i)));
                }
            }
            long balance = tag.getLong("balance");
            if (!transactions.isEmpty()) {
                for (int i = 1; i < transactions.size(); i++) {
                    long expected;
                    try {
                        expected = Math.addExact(transactions.get(i - 1).balanceAfter(),
                                transactions.get(i).amount());
                    } catch (ArithmeticException e) {
                        throw new SettlementDataException("estate journal overflow");
                    }
                    if (expected != transactions.get(i).balanceAfter()) {
                        throw new SettlementDataException("estate journal does not chain");
                    }
                }
                if (transactions.get(transactions.size() - 1).balanceAfter() != balance) {
                    throw new SettlementDataException("estate journal does not end at balance");
                }
            }
            return new ConquestEstateAccount(tag.getString("key"), balance, transactions);
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed estate account: " + e.getMessage(), e);
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/**
 * Persistent non-physical wallet owned by a player UUID.
 *
 * <p>The wallet is independent of the player entity and inventory: it is keyed by UUID and stored in
 * world data, so it survives logout, death, dimension changes and restart. New wallets start at zero.
 * The bounded journal mirrors the settlement currency journal: entries chain exactly and the last
 * entry must equal the stored balance.</p>
 */
public final class PlayerWallet {
    public static final int MAX_TRANSACTIONS = 64;
    public static final long DEFAULT_BALANCE = 0L;

    private final UUID playerId;
    private final long balance;
    private final List<WalletTransaction> transactions;

    public PlayerWallet(UUID playerId, long balance, List<WalletTransaction> transactions) {
        this.playerId = Objects.requireNonNull(playerId, "playerId");
        if (balance < 0L) {
            throw new IllegalArgumentException("wallet balance must not be negative");
        }
        this.balance = balance;
        List<WalletTransaction> journal = new ArrayList<>();
        if (transactions != null) {
            for (WalletTransaction transaction : transactions) {
                if (transaction == null) {
                    continue;
                }
                if (!playerId.equals(transaction.playerId())) {
                    throw new IllegalArgumentException("wallet transaction belongs to another player");
                }
                journal.add(transaction);
            }
        }
        int excess = journal.size() - MAX_TRANSACTIONS;
        if (excess > 0) {
            journal.subList(0, excess).clear();
        }
        this.transactions = List.copyOf(journal);
    }

    public static PlayerWallet empty(UUID playerId) {
        return new PlayerWallet(playerId, DEFAULT_BALANCE, List.of());
    }

    public UUID playerId() {
        return playerId;
    }

    public long balance() {
        return balance;
    }

    public List<WalletTransaction> transactions() {
        return transactions;
    }

    public boolean hasReference(String reference) {
        for (WalletTransaction transaction : transactions) {
            if (transaction.reference().equals(reference)) {
                return true;
            }
        }
        return false;
    }

    /** Applies one transaction that must continue the current balance exactly. */
    public PlayerWallet withTransaction(WalletTransaction transaction) {
        Objects.requireNonNull(transaction, "transaction");
        if (!playerId.equals(transaction.playerId())) {
            throw new IllegalArgumentException("wallet transaction belongs to another player");
        }
        long expected;
        try {
            expected = Math.addExact(balance, transaction.amount());
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("wallet balance overflow", e);
        }
        if (expected != transaction.balanceAfter()) {
            throw new IllegalArgumentException("wallet transaction does not continue the balance");
        }
        if (expected < 0L) {
            throw new IllegalArgumentException("wallet balance must not be negative");
        }
        List<WalletTransaction> journal = new ArrayList<>(transactions);
        journal.add(transaction);
        return new PlayerWallet(playerId, expected, journal);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("playerId", playerId);
        tag.putLong("balance", balance);
        ListTag list = new ListTag();
        for (WalletTransaction transaction : transactions) {
            list.add(transaction.toTag());
        }
        tag.put("transactions", list);
        return tag;
    }

    public static PlayerWallet fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null || !tag.hasUUID("playerId")) {
            throw new SettlementDataException("wallet is missing its player id");
        }
        try {
            UUID playerId = tag.getUUID("playerId");
            long balance = tag.contains("balance", Tag.TAG_LONG) ? tag.getLong("balance")
                    : DEFAULT_BALANCE;
            if (balance < 0L) {
                throw new SettlementDataException("wallet balance is negative");
            }
            List<WalletTransaction> transactions = new ArrayList<>();
            if (tag.contains("transactions", Tag.TAG_LIST)) {
                ListTag list = tag.getList("transactions", Tag.TAG_COMPOUND);
                for (int index = 0; index < list.size(); index++) {
                    transactions.add(WalletTransaction.fromTag(list.getCompound(index)));
                }
            }
            if (!transactions.isEmpty()) {
                for (int index = 1; index < transactions.size(); index++) {
                    long expected;
                    try {
                        expected = Math.addExact(transactions.get(index - 1).balanceAfter(),
                                transactions.get(index).amount());
                    } catch (ArithmeticException e) {
                        throw new SettlementDataException("wallet journal overflow");
                    }
                    if (expected != transactions.get(index).balanceAfter()) {
                        throw new SettlementDataException("wallet journal does not chain");
                    }
                }
                if (transactions.get(transactions.size() - 1).balanceAfter() != balance) {
                    throw new SettlementDataException("wallet journal does not end at the balance");
                }
            }
            return new PlayerWallet(playerId, balance, transactions);
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed wallet: " + e.getMessage(), e);
        }
    }
}

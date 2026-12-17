// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/**
 * Persistent economic account for one settlement: abstract stock, production rules and a currency
 * balance with a bounded audit journal.
 *
 * <p>The currency is a settlement-level treasury measured in whole credits ({@code long}). Legacy
 * saves whose {@code currencyBalance} key is entirely absent receive
 * {@link #DEFAULT_CURRENCY_BALANCE} deterministically once on load; a present but mistyped or
 * invalid balance is rejected as corrupt rather than defaulted, and no money is generated per
 * dispatch or per tick. The journal keeps the most recent {@link #MAX_TRANSACTIONS} entries and
 * every entry records the resulting balance and a business reference, so settlement and refund can
 * be made idempotent.</p>
 */
public final class SettlementEconomy {
    /** Deterministic starting treasury for a settlement that has no stored balance. */
    public static final long DEFAULT_CURRENCY_BALANCE = 10_000L;
    /** Bounded audit journal size per settlement. */
    public static final int MAX_TRANSACTIONS = 64;

    private final UUID settlementId;
    private final StockLedger ledger;
    private final List<ProductionRule> rules;
    private final long currencyBalance;
    private final List<CurrencyTransaction> transactions;

    public SettlementEconomy(UUID settlementId, StockLedger ledger, List<ProductionRule> rules) {
        this(settlementId, ledger, rules, DEFAULT_CURRENCY_BALANCE, List.of());
    }

    public SettlementEconomy(UUID settlementId, StockLedger ledger, List<ProductionRule> rules,
            long currencyBalance, List<CurrencyTransaction> transactions) {
        this.settlementId = Objects.requireNonNull(settlementId, "settlementId");
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.rules = List.copyOf(rules == null ? List.of() : rules);
        if (currencyBalance < 0L) {
            throw new IllegalArgumentException("currency balance must not be negative");
        }
        this.currencyBalance = currencyBalance;
        this.transactions = bounded(transactions, settlementId);
        Set<String> ids = new HashSet<>();
        for (ProductionRule rule : this.rules) {
            if (!settlementId.equals(rule.settlementId())) {
                throw new IllegalArgumentException("rule " + rule.id() + " belongs to another settlement");
            }
            if (!ids.add(rule.id())) {
                throw new IllegalArgumentException("duplicate production rule id: " + rule.id());
            }
        }
    }

    private static List<CurrencyTransaction> bounded(List<CurrencyTransaction> source,
            UUID settlementId) {
        List<CurrencyTransaction> copy = new ArrayList<>();
        if (source != null) {
            for (CurrencyTransaction transaction : source) {
                if (transaction == null) {
                    continue;
                }
                if (!settlementId.equals(transaction.settlementId())) {
                    throw new IllegalArgumentException("currency transaction belongs to another settlement");
                }
                copy.add(transaction);
            }
        }
        int excess = copy.size() - MAX_TRANSACTIONS;
        if (excess > 0) {
            copy.subList(0, excess).clear();
        }
        return List.copyOf(copy);
    }

    public static SettlementEconomy createDefault(UUID settlementId) {
        return new SettlementEconomy(settlementId, new StockLedger(), ProductionRule.defaultsFor(settlementId),
                DEFAULT_CURRENCY_BALANCE, List.of());
    }

    public UUID settlementId() {
        return settlementId;
    }

    public StockLedger ledger() {
        return ledger;
    }

    public List<ProductionRule> rules() {
        return rules;
    }

    public long currencyBalance() {
        return currencyBalance;
    }

    public List<CurrencyTransaction> currencyTransactions() {
        return transactions;
    }

    public Optional<ProductionRule> rule(String ruleId) {
        return rules.stream().filter(rule -> rule.id().equals(ruleId)).findFirst();
    }

    /**
     * Applies one currency movement. The movement must continue the account's own balance exactly, so
     * a stale or duplicated transaction is rejected instead of corrupting the balance.
     */
    public SettlementEconomy withCurrency(CurrencyTransaction transaction) {
        Objects.requireNonNull(transaction, "transaction");
        if (!settlementId.equals(transaction.settlementId())) {
            throw new IllegalArgumentException("currency transaction belongs to another settlement");
        }
        long expected;
        try {
            expected = Math.addExact(currencyBalance, transaction.amount());
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("currency balance overflow", e);
        }
        if (expected != transaction.balanceAfter()) {
            throw new IllegalArgumentException("currency transaction does not continue the balance");
        }
        if (expected < 0L) {
            throw new IllegalArgumentException("currency balance must not be negative");
        }
        List<CurrencyTransaction> journal = new ArrayList<>(transactions);
        journal.add(transaction);
        return new SettlementEconomy(settlementId, ledger, rules, expected, journal);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("settlementId", settlementId);
        tag.put("stock", ledger.toTag());
        ListTag ruleList = new ListTag();
        for (ProductionRule rule : rules) {
            ruleList.add(rule.toTag());
        }
        tag.put("rules", ruleList);
        tag.putLong("currencyBalance", currencyBalance);
        ListTag transactionList = new ListTag();
        for (CurrencyTransaction transaction : transactions) {
            transactionList.add(transaction.toTag());
        }
        tag.put("currencyTransactions", transactionList);
        return tag;
    }

    public static SettlementEconomy fromTag(CompoundTag tag, UUID expectedSettlementId)
            throws EconomyDataException {
        if (tag == null) {
            throw new EconomyDataException("settlement economy is missing");
        }
        if (!tag.contains("settlementId", Tag.TAG_INT_ARRAY)) {
            throw new EconomyDataException("settlement economy settlement id is missing");
        }
        UUID settlementId;
        try {
            settlementId = tag.getUUID("settlementId");
        } catch (RuntimeException e) {
            throw new EconomyDataException("settlement economy settlement id is malformed", e);
        }
        if (expectedSettlementId != null && !expectedSettlementId.equals(settlementId)) {
            throw new EconomyDataException("settlement economy id mismatch");
        }
        if (!tag.contains("stock", Tag.TAG_COMPOUND)) {
            throw new EconomyDataException("settlement economy stock is missing");
        }
        StockLedger ledger = StockLedger.fromTag(tag.getCompound("stock"));
        List<ProductionRule> rules = new ArrayList<>();
        if (tag.contains("rules")) {
            if (!(tag.get("rules") instanceof ListTag list)) {
                throw new EconomyDataException("settlement economy rules have the wrong type");
            }
            for (int index = 0; index < list.size(); index++) {
                if (!(list.get(index) instanceof CompoundTag ruleTag)) {
                    throw new EconomyDataException("settlement economy rule is not a compound");
                }
                rules.add(ProductionRule.fromTag(ruleTag));
            }
        }
        long balance = DEFAULT_CURRENCY_BALANCE;
        if (tag.contains("currencyBalance")) {
            // Legacy saves without any currency tag receive the deterministic starting treasury
            // once; a present but mistyped balance is corrupt and must never be defaulted.
            if (!tag.contains("currencyBalance", Tag.TAG_LONG)) {
                throw new EconomyDataException("settlement economy currency balance has the wrong type");
            }
            balance = tag.getLong("currencyBalance");
        }
        List<CurrencyTransaction> transactions = new ArrayList<>();
        if (tag.contains("currencyTransactions")) {
            if (!(tag.get("currencyTransactions") instanceof ListTag list)) {
                throw new EconomyDataException("settlement economy currency transactions have the wrong type");
            }
            for (int index = 0; index < list.size(); index++) {
                if (!(list.get(index) instanceof CompoundTag transactionTag)) {
                    throw new EconomyDataException("settlement economy currency transaction is not a compound");
                }
                try {
                    transactions.add(CurrencyTransaction.fromTag(transactionTag));
                } catch (RuntimeException e) {
                    throw new EconomyDataException("malformed settlement economy currency transaction: "
                            + e.getMessage(), e);
                }
            }
        }
        if (balance < 0L) {
            throw new EconomyDataException("settlement economy currency balance is negative");
        }
        if (!transactions.isEmpty()) {
            for (int index = 1; index < transactions.size(); index++) {
                long expected;
                try {
                    expected = Math.addExact(transactions.get(index - 1).balanceAfter(),
                            transactions.get(index).amount());
                } catch (ArithmeticException e) {
                    throw new EconomyDataException("settlement economy currency journal overflow");
                }
                if (expected != transactions.get(index).balanceAfter()) {
                    throw new EconomyDataException(
                            "settlement economy currency journal does not chain");
                }
            }
            if (transactions.get(transactions.size() - 1).balanceAfter() != balance) {
                throw new EconomyDataException(
                        "settlement economy currency journal does not end at the balance");
            }
        }
        try {
            return new SettlementEconomy(settlementId, ledger, rules, balance, transactions);
        } catch (IllegalArgumentException e) {
            throw new EconomyDataException("settlement economy currency is invalid: " + e.getMessage());
        }
    }

    public SettlementEconomy withRules(List<ProductionRule> replacement) {
        return new SettlementEconomy(settlementId, ledger, replacement, currencyBalance, transactions);
    }
}

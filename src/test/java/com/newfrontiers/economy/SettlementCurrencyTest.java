// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SettlementCurrencyTest {
    private final UUID settlement = UUID.randomUUID();

    private SettlementEconomy economy() {
        return new SettlementEconomy(settlement, new StockLedger(), List.of());
    }

    private CurrencyTransaction transaction(long amount, long balanceAfter, String reference) {
        return new CurrencyTransaction(UUID.randomUUID(), settlement, amount, "test", reference,
                100L, balanceAfter);
    }

    @Test
    void defaultBalanceIsDeterministic() {
        assertEquals(10_000L, economy().currencyBalance());
        assertEquals(10_000L, SettlementEconomy.createDefault(settlement).currencyBalance());
    }

    @Test
    void debitAndCreditContinueTheBalanceAndAreJournaled() {
        SettlementEconomy debited = economy().withCurrency(transaction(-125L, 9_875L, "debit"));
        assertEquals(9_875L, debited.currencyBalance());
        assertEquals(1, debited.currencyTransactions().size());
        assertEquals(-125L, debited.currencyTransactions().get(0).amount());

        SettlementEconomy credited = debited.withCurrency(transaction(25L, 9_900L, "credit"));
        assertEquals(9_900L, credited.currencyBalance());
        assertEquals(2, credited.currencyTransactions().size());
    }

    @Test
    void staleOrInconsistentTransactionIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> economy().withCurrency(transaction(-1L, 9_000L, "wrong")));
        assertThrows(IllegalArgumentException.class,
                () -> economy().withCurrency(transaction(-20_000L, 0L, "too much")));
    }

    @Test
    void overflowIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> economy().withCurrency(new CurrencyTransaction(UUID.randomUUID(), settlement,
                        Long.MAX_VALUE, "overflow", "overflow", 0L, Long.MAX_VALUE)));
    }

    @Test
    void transactionSerialisationRoundTrips() throws EconomyDataException {
        SettlementEconomy debited = economy().withCurrency(transaction(-125L, 9_875L, "debit"));
        SettlementEconomy restored = SettlementEconomy.fromTag(debited.toTag(), settlement);
        assertEquals(9_875L, restored.currencyBalance());
        assertEquals(1, restored.currencyTransactions().size());
        assertEquals("debit", restored.currencyTransactions().get(0).reference());
        assertEquals(9_875L, restored.currencyTransactions().get(0).balanceAfter());
    }

    @Test
    void aSaveWithoutCurrencyGetsTheDocumentedDefault() throws EconomyDataException {
        SettlementEconomy base = economy();
        net.minecraft.nbt.CompoundTag tag = base.toTag();
        tag.remove("currencyBalance");
        tag.remove("currencyTransactions");
        assertEquals(10_000L, SettlementEconomy.fromTag(tag, settlement).currencyBalance());
    }

    @Test
    void aNegativeStoredBalanceIsRejected() throws EconomyDataException {
        net.minecraft.nbt.CompoundTag tag = economy().toTag();
        tag.putLong("currencyBalance", -1L);
        assertThrows(EconomyDataException.class, () -> SettlementEconomy.fromTag(tag, settlement));
    }

    @Test
    void aPresentMistypedCurrencyBalanceIsCorruptAndNeverDefaults() throws EconomyDataException {
        net.minecraft.nbt.CompoundTag tag = economy().toTag();
        tag.putString("currencyBalance", "10000");
        assertThrows(EconomyDataException.class, () -> SettlementEconomy.fromTag(tag, settlement));

        net.minecraft.nbt.CompoundTag intBalance = economy().toTag();
        intBalance.putInt("currencyBalance", 10000);
        assertThrows(EconomyDataException.class, () -> SettlementEconomy.fromTag(intBalance, settlement));
    }

    @Test
    void mistypedRulesOrJournalAreRejected() throws EconomyDataException {
        net.minecraft.nbt.CompoundTag rulesTag = economy().toTag();
        rulesTag.putString("rules", "broken");
        assertThrows(EconomyDataException.class, () -> SettlementEconomy.fromTag(rulesTag, settlement));

        net.minecraft.nbt.CompoundTag journalTag = economy().toTag();
        journalTag.putString("currencyTransactions", "broken");
        assertThrows(EconomyDataException.class, () -> SettlementEconomy.fromTag(journalTag, settlement));

        net.minecraft.nbt.CompoundTag elementTag = economy().toTag();
        net.minecraft.nbt.ListTag list = new net.minecraft.nbt.ListTag();
        list.add(net.minecraft.nbt.StringTag.valueOf("not a compound"));
        elementTag.put("currencyTransactions", list);
        assertThrows(EconomyDataException.class, () -> SettlementEconomy.fromTag(elementTag, settlement));
    }

    @Test
    void theJournalIsBounded() {
        SettlementEconomy current = economy();
        for (int i = 0; i < SettlementEconomy.MAX_TRANSACTIONS + 10; i++) {
            current = current.withCurrency(new CurrencyTransaction(UUID.randomUUID(), settlement, 1L,
                    "tick", "ref-" + i, i, current.currencyBalance() + 1L));
        }
        assertEquals(SettlementEconomy.MAX_TRANSACTIONS, current.currencyTransactions().size());
        assertTrue(current.currencyTransactions().get(current.currencyTransactions().size() - 1)
                .reference().startsWith("ref-"));
    }

    @Test
    void transactionOfAnotherSettlementIsRejected() {
        UUID other = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class, () -> economy().withCurrency(
                new CurrencyTransaction(UUID.randomUUID(), other, -1L, "x", "x", 0L, 9_999L)));
    }

    @Test
    void zeroAmountIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new CurrencyTransaction(UUID.randomUUID(), settlement, 0L, "x", "x", 0L, 10_000L));
    }

    @Test
    void aJournalThatDoesNotChainOrEndAtTheBalanceIsRejected() throws EconomyDataException {
        SettlementEconomy debited = economy().withCurrency(transaction(-125L, 9_875L, "debit"));
        net.minecraft.nbt.CompoundTag tag = debited.toTag();
        tag.putLong("currencyBalance", 9_900L);
        assertThrows(EconomyDataException.class, () -> SettlementEconomy.fromTag(tag, settlement));

        net.minecraft.nbt.CompoundTag broken = debited.toTag();
        net.minecraft.nbt.ListTag list = broken.getList("currencyTransactions", 10);
        list.getCompound(0).putLong("balanceAfter", 9_999L);
        assertThrows(EconomyDataException.class, () -> SettlementEconomy.fromTag(broken, settlement));
    }
}

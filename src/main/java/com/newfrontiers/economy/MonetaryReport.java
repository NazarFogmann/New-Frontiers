// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy;

import com.newfrontiers.armory.ArmoryRecords;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.lifecycle.ConquestEstateAccount;
import com.newfrontiers.market.FinishedPurchase;
import com.newfrontiers.railway.RailwayTariffReservation;
import com.newfrontiers.tradecaravan.TradeCaravanRecords;
import java.util.Objects;

/**
 * Canonical snapshot of all monetary buckets in the world data.
 *
 * <p>{@code totalSupply} conserves exactly the buckets that hold currency: settlement treasuries,
 * player wallets, conquest estates, NPC purses, trade-caravan escrow and pending money loot. Pending
 * in-flight debit records are reported separately and never counted in {@code totalSupply} because
 * the debited funds already left the treasury. Tariff reservations are reported as {@code reserved}
 * and reduce {@code availableTreasury} without changing any balance.</p>
 */
public class MonetaryReport {
    private final int settlements;
    private final long treasuryTotal;
    private final long reservedCurrency;
    private final long availableTreasury;
    private final long walletTotal;
    private final long estateTotal;
    private final long npcPurseTotal;
    private final long caravanEscrowTotal;
    private final long pendingMoneyLootTotal;
    private final long totalSupply;
    private final long pendingDebits;
    private final long armoryPendingDebits;
    private final long marketPendingDebits;
    private final long completedPurchaseSinks;
    private final int transactions;
    private final long openOffers;

    public MonetaryReport(int settlements, long treasuryTotal, long reservedCurrency, long availableTreasury,
            long walletTotal, long estateTotal, long npcPurseTotal, long caravanEscrowTotal,
            long pendingMoneyLootTotal, long totalSupply, long pendingDebits, long armoryPendingDebits,
            long marketPendingDebits, long completedPurchaseSinks, int transactions, long openOffers) {
        this.settlements = settlements;
        this.treasuryTotal = treasuryTotal;
        this.reservedCurrency = reservedCurrency;
        this.availableTreasury = availableTreasury;
        this.walletTotal = walletTotal;
        this.estateTotal = estateTotal;
        this.npcPurseTotal = npcPurseTotal;
        this.caravanEscrowTotal = caravanEscrowTotal;
        this.pendingMoneyLootTotal = pendingMoneyLootTotal;
        this.totalSupply = totalSupply;
        this.pendingDebits = pendingDebits;
        this.armoryPendingDebits = armoryPendingDebits;
        this.marketPendingDebits = marketPendingDebits;
        this.completedPurchaseSinks = completedPurchaseSinks;
        this.transactions = transactions;
        this.openOffers = openOffers;
    }

    protected MonetaryReport(MonetaryReport source) {
        this(source.settlements, source.treasuryTotal, source.reservedCurrency, source.availableTreasury,
                source.walletTotal, source.estateTotal, source.npcPurseTotal, source.caravanEscrowTotal,
                source.pendingMoneyLootTotal, source.totalSupply, source.pendingDebits,
                source.armoryPendingDebits, source.marketPendingDebits, source.completedPurchaseSinks,
                source.transactions, source.openOffers);
    }

    public static MonetaryReport from(NewFrontiersWorldData data) {
        Objects.requireNonNull(data, "data");
        long treasury = 0L;
        for (SettlementEconomy economy : data.economies()) {
            treasury = addExact(treasury, economy.currencyBalance());
        }
        long reserved = 0L;
        for (RailwayTariffReservation reservation : data.railwayTariffReservations()) {
            if (reservation.status().isOpen()) {
                reserved = addExact(reserved, reservation.reservedAmount());
            }
        }
        long available = treasury - reserved;
        if (available < 0L) {
            available = 0L;
        }
        long wallets = 0L;
        for (PlayerWallet wallet : data.playerWallets()) {
            wallets = addExact(wallets, wallet.balance());
        }
        long estates = 0L;
        for (ConquestEstateAccount account : data.conquestEstates()) {
            estates = addExact(estates, account.balance());
        }
        long purses = 0L;
        for (ArmoryRecords.PurseRecord purse : data.npcPurses()) {
            purses = addExact(purses, purse.balance());
        }
        long escrow = 0L;
        for (TradeCaravanRecords.TradeCaravanPurseRecord purse : data.tradeCaravanPurses()) {
            escrow = addExact(escrow, purse.remaining());
        }
        long pendingLoot = 0L;
        for (ArmoryRecords.MoneyLootRecord loot : data.moneyLoot()) {
            if (loot.status() == ArmoryRecords.MoneyLootRecord.Status.PENDING) {
                pendingLoot = addExact(pendingLoot, loot.amount());
            }
        }
        long totalSupply = addExact(addExact(addExact(addExact(addExact(treasury, wallets), estates), purses),
                escrow), pendingLoot);
        long armoryPending = 0L;
        for (ArmoryRecords.ProcurementRecord record : data.armoryProcurements()) {
            if (record.debited()
                    && record.status() == ArmoryRecords.ProcurementRecord.Status.PENDING) {
                armoryPending = addExact(armoryPending, record.totalCost());
            }
        }
        long marketPending = 0L;
        long completedSinks = 0L;
        for (FinishedPurchase purchase : data.finishedPurchases()) {
            if (purchase.status() == FinishedPurchase.PurchaseStatus.PENDING && purchase.debited()) {
                marketPending = addExact(marketPending, purchase.totalCost());
            } else if (purchase.status() == FinishedPurchase.PurchaseStatus.COMPLETED) {
                completedSinks = addExact(completedSinks, purchase.totalCost());
            }
        }
        long pendingDebits = addExact(armoryPending, marketPending);
        long openOffers = data.marketOffers().stream().filter(o -> o.status().isOpen()).count();
        return new MonetaryReport(data.settlements().size(), treasury, reserved, available, wallets, estates,
                purses, escrow, pendingLoot, totalSupply, pendingDebits, armoryPending, marketPending,
                completedSinks, data.marketTransactions().size(), openOffers);
    }

    private static long addExact(long a, long b) {
        return Math.addExact(a, b);
    }

    public int settlements() {
        return settlements;
    }

    public long treasuryTotal() {
        return treasuryTotal;
    }

    public long reservedCurrency() {
        return reservedCurrency;
    }

    public long availableTreasury() {
        return availableTreasury;
    }

    public long walletTotal() {
        return walletTotal;
    }

    public long estateTotal() {
        return estateTotal;
    }

    public long npcPurseTotal() {
        return npcPurseTotal;
    }

    public long caravanEscrowTotal() {
        return caravanEscrowTotal;
    }

    public long pendingMoneyLootTotal() {
        return pendingMoneyLootTotal;
    }

    public long totalSupply() {
        return totalSupply;
    }

    public long pendingDebits() {
        return pendingDebits;
    }

    public long armoryPendingDebits() {
        return armoryPendingDebits;
    }

    public long marketPendingDebits() {
        return marketPendingDebits;
    }

    public long completedPurchaseSinks() {
        return completedPurchaseSinks;
    }

    public int transactions() {
        return transactions;
    }

    public long openOffers() {
        return openOffers;
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.market;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.CurrencyTransaction;
import com.newfrontiers.economy.PlayerWallet;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.economy.TreasuryOperations;
import com.newfrontiers.economy.WalletService;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class MarketHardeningTest {
    private static final ResourceLocation BREAD = ResourceLocation.parse("minecraft:bread");
    private static final ResourceLocation SHELL = ResourceLocation.parse("superbwarfare:small_shell_ap");

    private record Fixture(NewFrontiersWorldData data, UUID settlementId, MarketService service,
            WalletService wallets) {
    }

    private Fixture fixture() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID id = UUID.randomUUID();
        data.add(new SettlementRecord(id, "MarketTown", "newfrontiers:north_american",
                "newfrontiers:new_world_union", Level.OVERWORLD, new BlockPos(0, 64, 0),
                SettlementStage.VILLAGE, 20, 0L));
        data.ensureEconomy(id);
        WalletService wallets = new WalletService(data);
        MarketService service = new MarketService(data, FinishedItemCatalog.defaultCatalog(), wallets, null, null)
                .withClock(() -> 100L);
        return new Fixture(data, id, service, wallets);
    }

    private MarketOffer buyOffer(Fixture f, ResourceLocation item, int maxUnits, long price) throws Exception {
        UUID offerId = UUID.randomUUID();
        MarketOffer offer = new MarketOffer(offerId, f.settlementId(), OfferType.SETTLEMENT_BUYS_RAW,
                item, 1, null, 0, price, price * maxUnits, maxUnits, maxUnits, 3,
                new BlockPos(0, 64, 0), OfferStatus.OPEN, 0L, 0L, 5000L, "test");
        f.data().putMarketOffer(offer);
        return offer;
    }

    @Test
    void legacyDebitedPendingWithoutDeliveryReceiptIsRefundedNotReinserted() throws Exception {
        Fixture f = fixture();
        UUID purchaseId = UUID.randomUUID();
        long cost = 48L;
        SettlementEconomy economy = f.data().ensureEconomy(f.settlementId());
        // Simulate a persisted record debited before the crash by applying the debit directly.
        f.data().updateEconomy(economy.withCurrency(new CurrencyTransaction(UUID.randomUUID(),
                f.settlementId(), -cost, "seed debit", "finished-purchase:" + purchaseId, 1L,
                economy.currencyBalance() - cost)));
        f.data().putFinishedPurchase(new FinishedPurchase(purchaseId, f.settlementId(), SHELL, 2, 24L,
                cost, new BlockPos(1, 64, 1), true, FinishedPurchase.PurchaseStatus.PENDING, 1L, 1L,
                "legacy debited pending"));
        InMemoryItemContainer destination = new InMemoryItemContainer(64);
        FinishedPurchase result = f.service().completePurchase(
                f.data().finishedPurchase(purchaseId).orElseThrow(), destination, 2L);
        assertEquals(FinishedPurchase.PurchaseStatus.REFUNDED, result.status());
        assertEquals(0, destination.count(SHELL));
        assertEquals(10_000L, f.data().ensureEconomy(f.settlementId()).currencyBalance());
        // Replay is a no-op; no second refund.
        FinishedPurchase replay = f.service().completePurchase(result, destination, 3L);
        assertEquals(FinishedPurchase.PurchaseStatus.REFUNDED, replay.status());
        assertEquals(10_000L, f.data().ensureEconomy(f.settlementId()).currencyBalance());
        assertTrue(f.data().isOperationApplied("currency:" + f.settlementId()
                + ":finished-purchase-refund:" + purchaseId));
    }

    @Test
    void debitedPendingWithDeliveredReceiptCompletesWithoutReinserting() throws Exception {
        Fixture f = fixture();
        UUID purchaseId = UUID.randomUUID();
        long cost = 48L;
        SettlementEconomy economy = f.data().ensureEconomy(f.settlementId());
        f.data().updateEconomy(economy.withCurrency(new CurrencyTransaction(UUID.randomUUID(),
                f.settlementId(), -cost, "seed debit", "finished-purchase:" + purchaseId, 1L,
                economy.currencyBalance() - cost)));
        f.data().putFinishedPurchase(new FinishedPurchase(purchaseId, f.settlementId(), SHELL, 2, 24L,
                cost, new BlockPos(1, 64, 1), true, FinishedPurchase.PurchaseStatus.PENDING, 1L, 1L,
                "debited with delivered receipt"));
        f.data().recordOperationApplied("market-purchase:" + purchaseId + ":delivered",
                "market-purchase", 2L);
        InMemoryItemContainer destination = new InMemoryItemContainer(64);
        FinishedPurchase result = f.service().completePurchase(
                f.data().finishedPurchase(purchaseId).orElseThrow(), destination, 3L);
        assertEquals(FinishedPurchase.PurchaseStatus.COMPLETED, result.status());
        assertEquals(0, destination.count(SHELL));
        assertEquals(10_000L - cost, f.data().ensureEconomy(f.settlementId()).currencyBalance());
    }

    @Test
    void marketTradeReplayAfterTransactionJournalEvictionCannotDuplicate() throws Exception {
        Fixture f = fixture();
        MarketOffer offer = buyOffer(f, BREAD, 3, 6L);
        InMemoryItemContainer playerInv = new InMemoryItemContainer(64);
        playerInv.insert(BREAD, 5);
        InMemoryItemContainer settlement = new InMemoryItemContainer(64);
        UUID txnId = UUID.randomUUID();
        UUID playerId = UUID.randomUUID();
        MarketTransaction txn = f.service().tradeWithContainers(txnId, offer.id(), playerId, 2,
                playerInv, settlement, 10L);
        assertEquals(12L, txn.credits());
        long treasury = f.data().ensureEconomy(f.settlementId()).currencyBalance();
        long wallet = f.data().playerWallet(playerId).orElseThrow().balance();
        assertEquals(3, playerInv.count(BREAD));
        assertEquals(2, settlement.count(BREAD));

        // Evict the bounded market transaction journal past its 512 capacity.
        for (int i = 0; i < 600; i++) {
            MarketTransaction padding = new MarketTransaction(UUID.randomUUID(), offer.id(),
                    f.settlementId(), UUID.randomUUID(), OfferType.SETTLEMENT_SELLS_RAW, BREAD, 1,
                    null, 0, 5L, i, "padding");
            f.data().addMarketTransaction(padding);
        }
        assertTrue(f.data().marketTransaction(txnId).isEmpty());

        // Replay after audit eviction must fail closed, never synthesize a transaction or move items.
        org.junit.jupiter.api.Assertions.assertThrows(
                com.newfrontiers.settlement.SettlementDataException.class,
                () -> f.service().tradeWithContainers(txnId, offer.id(), playerId, 2, playerInv, settlement, 11L));
        assertEquals(3, playerInv.count(BREAD));
        assertEquals(2, settlement.count(BREAD));
        assertEquals(treasury, f.data().ensureEconomy(f.settlementId()).currencyBalance());
        assertEquals(wallet, f.data().playerWallet(playerId).orElseThrow().balance());
        assertTrue(f.data().isOperationApplied("market-trade:" + txnId));
    }

    @Test
    void evictedTerminalPurchaseReplayFailsClosedWithDeliveryOrDebitReceipt() throws Exception {
        Fixture f = fixture();
        UUID deliveredId = UUID.randomUUID();
        UUID debitId = UUID.randomUUID();
        UUID refundId = UUID.randomUUID();
        BlockPos destinationPos = new BlockPos(1, 64, 1);
        f.data().putFinishedPurchase(new FinishedPurchase(deliveredId, f.settlementId(), SHELL, 1, 24L, 24L,
                destinationPos, true, FinishedPurchase.PurchaseStatus.COMPLETED, 1L, 1L, "old delivered"));
        f.data().putFinishedPurchase(new FinishedPurchase(debitId, f.settlementId(), SHELL, 1, 24L, 24L,
                destinationPos, true, FinishedPurchase.PurchaseStatus.FAILED, 1L, 1L, "old debit"));
        f.data().putFinishedPurchase(new FinishedPurchase(refundId, f.settlementId(), SHELL, 1, 24L, 24L,
                destinationPos, false, FinishedPurchase.PurchaseStatus.REFUNDED, 1L, 1L, "old refund"));
        f.data().recordOperationApplied("market-purchase:" + deliveredId + ":delivered",
                "market-purchase", 2L);
        f.data().recordOperationApplied(TreasuryOperations.currencyKey(f.settlementId(),
                "finished-purchase:" + debitId), "currency", 2L);
        f.data().recordOperationApplied(TreasuryOperations.currencyKey(f.settlementId(),
                "finished-purchase-refund:" + refundId), "currency", 2L);
        for (int i = 0; i < NewFrontiersWorldData.MAX_FINISHED_PURCHASES + 20; i++) {
            f.data().putFinishedPurchase(new FinishedPurchase(UUID.randomUUID(), f.settlementId(), SHELL, 1,
                    24L, 24L, destinationPos, true, FinishedPurchase.PurchaseStatus.COMPLETED,
                    10L + i, 10L + i, "eviction filler " + i));
        }
        assertTrue(f.data().finishedPurchase(deliveredId).isEmpty());
        assertTrue(f.data().finishedPurchase(debitId).isEmpty());
        assertTrue(f.data().finishedPurchase(refundId).isEmpty());
        long treasuryBefore = f.data().ensureEconomy(f.settlementId()).currencyBalance();
        int purchasesBefore = f.data().finishedPurchases().size();
        for (UUID oldId : List.of(deliveredId, debitId, refundId)) {
            com.newfrontiers.market.FinishedPurchase attempted = new FinishedPurchase(oldId, f.settlementId(),
                    SHELL, 1, 24L, 24L, destinationPos, false, FinishedPurchase.PurchaseStatus.PENDING,
                    99L, 99L, "replay");
            org.junit.jupiter.api.Assertions.assertThrows(
                    com.newfrontiers.settlement.SettlementDataException.class,
                    () -> f.service().completePurchase(attempted, new InMemoryItemContainer(64), 100L));
            assertTrue(f.data().finishedPurchase(oldId).isEmpty());
        }
        assertEquals(treasuryBefore, f.data().ensureEconomy(f.settlementId()).currencyBalance());
        assertEquals(purchasesBefore, f.data().finishedPurchases().size());
        // purchaseFinished entry path is also fail-closed before creating any pending record.
        org.junit.jupiter.api.Assertions.assertThrows(
                com.newfrontiers.settlement.SettlementDataException.class,
                () -> f.service().purchaseFinished(deliveredId, f.settlementId(), SHELL, 1, destinationPos, 101L));
        assertTrue(f.data().finishedPurchase(deliveredId).isEmpty());
    }

    @Test
    void purchaseRefundsWhenPartialDeliveryRollbackFailsWithoutThrowing() throws Exception {
        Fixture f = fixture();
        ItemContainer bad = new ItemContainer() {
            private int stored;
            @Override public boolean valid() { return true; }
            @Override public int count(ResourceLocation id) { return stored; }
            @Override public boolean canInsert(ResourceLocation id, int q) { return true; }
            @Override public boolean canExtract(ResourceLocation id, int q) { return false; }
            @Override public int insert(ResourceLocation id, int q) {
                int move = Math.max(0, q / 2);
                stored += move;
                return move;
            }
            @Override public int extract(ResourceLocation id, int q) {
                throw new IllegalStateException("rollback extract unavailable");
            }
        };
        FinishedPurchase purchase = new FinishedPurchase(UUID.randomUUID(), f.settlementId(), SHELL, 2, 24L,
                48L, new BlockPos(1, 64, 1), false, FinishedPurchase.PurchaseStatus.PENDING, 1L, 1L, "partial");
        FinishedPurchase result = f.service().completePurchase(purchase, bad, 2L);
        assertEquals(FinishedPurchase.PurchaseStatus.REFUNDED, result.status());
        assertEquals(10_000L, f.data().ensureEconomy(f.settlementId()).currencyBalance());
        assertEquals(1, bad.count(SHELL));
    }

    @Test
    void openTariffReservationBlocksMarketTreasuryPurchaseAndTrade() throws Exception {
        Fixture f = fixture();
        f.data().updateEconomy(f.data().ensureEconomy(f.settlementId()).withCurrency(
                new CurrencyTransaction(UUID.randomUUID(), f.settlementId(), -9_990L, "drain",
                        "drain-reservation-setup", 1L, 10L)));
        var reservation = new com.newfrontiers.railway.RailwayTariffReservation(UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), f.settlementId(), f.settlementId(), 10, 1, 10L, 0L,
                com.newfrontiers.railway.RailwayTariffStatus.RESERVED, 1L, 1L, "reservation");
        f.data().addRailwayTariffReservation(reservation);
        // available treasury is now 0
        InMemoryItemContainer destination = new InMemoryItemContainer(64);
        FinishedPurchase purchase = new FinishedPurchase(UUID.randomUUID(), f.settlementId(), SHELL, 1,
                24L, 24L, new BlockPos(1, 64, 1), false, FinishedPurchase.PurchaseStatus.PENDING, 1L, 1L,
                "reserved");
        try {
            f.service().completePurchase(purchase, destination, 2L);
            throw new AssertionError("purchase should have failed under tariff reservation");
        } catch (com.newfrontiers.settlement.SettlementDataException expected) {
            assertTrue(expected.getMessage().contains("insufficient"));
        }
        assertEquals(0, destination.count(SHELL));
        MarketOffer offer = buyOffer(f, BREAD, 1, 6L);
        InMemoryItemContainer playerInv = new InMemoryItemContainer(64);
        playerInv.insert(BREAD, 1);
        try {
            f.service().tradeWithContainers(UUID.randomUUID(), offer.id(), UUID.randomUUID(), 1,
                    playerInv, new InMemoryItemContainer(64), 3L);
            throw new AssertionError("trade should have failed under tariff reservation");
        } catch (com.newfrontiers.settlement.SettlementDataException expected) {
            assertTrue(expected.getMessage().contains("insufficient"));
        }
        assertEquals(1, playerInv.count(BREAD));
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.market;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.PlayerWallet;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.economy.WalletService;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class Phase11MarketTest {
    private static final ResourceLocation BREAD = ResourceLocation.parse("minecraft:bread");
    private static final ResourceLocation PLANKS = ResourceLocation.parse("minecraft:oak_planks");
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
    void catalogueHasExplicitBoundedPricesAndRejectsUnknownItems() {
        FinishedItemCatalog catalog = FinishedItemCatalog.defaultCatalog();
        assertTrue(catalog.version() > 0);
        var entry = catalog.require(SHELL);
        assertEquals(24L, entry.basePrice());
        assertTrue(entry.clampPrice(1L) >= entry.minPrice());
        assertTrue(entry.clampPrice(99999L) <= entry.maxPrice());
        assertFalse(catalog.find("superbwarfare:not_a_real_item").isPresent());
        assertThrows(IllegalArgumentException.class, () -> catalog.require(
                ResourceLocation.parse("superbwarfare:not_a_real_item")));
        assertTrue(catalog.find("superbwarfare:handgun_ammo").isPresent());
    }

    @Test
    void pricingIsDeterministicAndBounded() {
        int low = MarketPricing.demandLevel(50, 10, 0);
        int high = MarketPricing.demandLevel(0, 10, 0);
        assertEquals(1, low);
        assertEquals(5, high);
        long p1 = MarketPricing.rawUnitPrice(BREAD, 1, 50, 10);
        long p5 = MarketPricing.rawUnitPrice(BREAD, 5, 0, 10);
        assertTrue(p5 >= p1);
        for (int level = 1; level <= 5; level++) {
            long price = MarketPricing.rawUnitPrice(BREAD, level, 0, 10);
            assertTrue(price >= MarketPricing.MIN_RAW_PRICE && price <= MarketPricing.MAX_RAW_PRICE);
        }
        assertTrue(MarketPricing.boundedOfferBudget(10_000L, 100, 50L) <= 10_000L / 3L);
        int rawQty = MarketPricing.finishedExchangeRawQuantity(
                FinishedItemCatalog.defaultCatalog().require(SHELL), BREAD, 10, 0);
        assertTrue(rawQty >= 1 && rawQty <= 16);
    }

    @Test
    void finishedPurchaseDebitsTreasuryDeliversPhysicalItemAndIsReplaySafe() throws Exception {
        Fixture f = fixture();
        InMemoryItemContainer destination = new InMemoryItemContainer(64);
        UUID purchaseId = UUID.randomUUID();
        long beforeTreasury = f.data().ensureEconomy(f.settlementId()).currencyBalance();
        long beforeLedger = f.data().ensureEconomy(f.settlementId()).ledger().balance(
                com.newfrontiers.economy.ItemResource.of(SHELL));
        FinishedPurchase result = f.service().completePurchase(new FinishedPurchase(purchaseId,
                f.settlementId(), SHELL, 2, 24L, 48L, new BlockPos(1, 64, 1), false,
                FinishedPurchase.PurchaseStatus.PENDING, 1L, 1L, "test"), destination, 2L);
        assertEquals(FinishedPurchase.PurchaseStatus.COMPLETED, result.status());
        assertTrue(result.debited());
        assertEquals(2, destination.count(SHELL));
        assertEquals(beforeTreasury - 48L, f.data().ensureEconomy(f.settlementId()).currencyBalance());
        assertEquals(beforeLedger, f.data().ensureEconomy(f.settlementId()).ledger().balance(
                com.newfrontiers.economy.ItemResource.of(SHELL)));
        // raw crafting materials are never touched by a finished-item purchase
        assertTrue(f.data().ensureEconomy(f.settlementId()).ledger().balances().isEmpty());
        FinishedPurchase replay = f.service().completePurchase(result, destination, 3L);
        assertEquals(purchaseId, replay.id());
        assertEquals(2, destination.count(SHELL));
        assertEquals(beforeTreasury - 48L, f.data().ensureEconomy(f.settlementId()).currencyBalance());
        assertEquals(1, f.data().finishedPurchases().stream().filter(p -> p.id().equals(purchaseId)).count());
    }

    @Test
    void insufficientFundsCannotPurchaseFinishedItem() throws Exception {
        Fixture f = fixture();
        InMemoryItemContainer destination = new InMemoryItemContainer(4096);
        UUID id = UUID.randomUUID();
        FinishedPurchase pending = new FinishedPurchase(id, f.settlementId(), SHELL, 4096, 24L,
                24L * 4096L, new BlockPos(1, 64, 1), false, FinishedPurchase.PurchaseStatus.PENDING,
                1L, 1L, "too expensive");
        assertThrows(SettlementDataException.class, () -> f.service().completePurchase(pending, destination, 2L));
        assertEquals(0, destination.count(SHELL));
        assertEquals(10000L, f.data().ensureEconomy(f.settlementId()).currencyBalance());
        FinishedPurchase stored = f.data().finishedPurchase(id).orElseThrow();
        assertEquals(FinishedPurchase.PurchaseStatus.FAILED, stored.status());
        assertFalse(stored.debited());
    }

    @Test
    void failedPhysicalDeliveryAfterDebitRefundsExactlyOnce() throws Exception {
        Fixture f = fixture();
        ItemContainer failing = new ItemContainer() {
            private int calls;
            @Override public boolean valid() { return true; }
            @Override public int count(ResourceLocation id) { return 0; }
            @Override public boolean canInsert(ResourceLocation id, int q) { return true; }
            @Override public boolean canExtract(ResourceLocation id, int q) { return false; }
            @Override public int insert(ResourceLocation id, int q) { calls++; return 0; }
            @Override public int extract(ResourceLocation id, int q) { return 0; }
        };
        UUID id = UUID.randomUUID();
        FinishedPurchase result = f.service().completePurchase(new FinishedPurchase(id, f.settlementId(),
                SHELL, 1, 24L, 24L, new BlockPos(1, 64, 1), false,
                FinishedPurchase.PurchaseStatus.PENDING, 1L, 1L, "test"), failing, 2L);
        assertEquals(FinishedPurchase.PurchaseStatus.REFUNDED, result.status());
        assertEquals(10000L, f.data().ensureEconomy(f.settlementId()).currencyBalance());
        FinishedPurchase replay = f.service().completePurchase(result, failing, 3L);
        assertEquals(FinishedPurchase.PurchaseStatus.REFUNDED, replay.status());
        assertEquals(10000L, f.data().ensureEconomy(f.settlementId()).currencyBalance());
    }

    @Test
    void playerRawDeliveryPaysWalletFromTreasuryAndReplayCannotDuplicate() throws Exception {
        Fixture f = fixture();
        MarketOffer offer = buyOffer(f, BREAD, 3, 6L);
        InMemoryItemContainer playerInv = new InMemoryItemContainer(64);
        playerInv.insert(BREAD, 5);
        InMemoryItemContainer settlement = new InMemoryItemContainer(64);
        UUID txnId = UUID.randomUUID();
        long treasuryBefore = f.data().ensureEconomy(f.settlementId()).currencyBalance();
        MarketTransaction txn = f.service().tradeWithContainers(txnId, offer.id(), UUID.randomUUID(), 2,
                playerInv, settlement, 10L);
        assertEquals(OfferType.SETTLEMENT_BUYS_RAW, txn.type());
        assertEquals(2, txn.requestQuantity());
        assertEquals(12L, txn.credits());
        assertEquals(3, playerInv.count(BREAD));
        assertEquals(2, settlement.count(BREAD));
        assertEquals(treasuryBefore - 12L, f.data().ensureEconomy(f.settlementId()).currencyBalance());
        PlayerWallet wallet = f.data().playerWallet(txn.playerId()).orElseThrow();
        assertEquals(12L, wallet.balance());
        MarketOffer updated = f.data().marketOffer(offer.id()).orElseThrow();
        assertEquals(1, updated.remainingUnits());
        assertEquals(6L, updated.budgetRemaining());
        // replay with same transaction id is a no-op
        MarketTransaction replay = f.service().tradeWithContainers(txnId, offer.id(), txn.playerId(), 2,
                playerInv, settlement, 11L);
        assertEquals(txnId, replay.id());
        assertEquals(3, playerInv.count(BREAD));
        assertEquals(2, settlement.count(BREAD));
        assertEquals(12L, f.data().playerWallet(txn.playerId()).orElseThrow().balance());
        // exceeding remaining demand is rejected
        assertThrows(SettlementDataException.class, () -> f.service().tradeWithContainers(UUID.randomUUID(),
                offer.id(), UUID.randomUUID(), 2, playerInv, settlement, 12L));
        assertEquals(3, playerInv.count(BREAD));
        MarketService.MonetaryReport report = f.service().monetaryReport();
        assertEquals(report.treasuryTotal() + report.walletTotal(), report.totalSupply());
    }

    @Test
    void finishedItemBarterRequiresPhysicalMarketStockAndDeliversRealReward() throws Exception {
        Fixture f = fixture();
        InMemoryItemContainer settlement = new InMemoryItemContainer(64);
        settlement.insert(SHELL, 1);
        MarketOffer offer = new MarketOffer(UUID.randomUUID(), f.settlementId(), OfferType.RAW_FOR_FINISHED,
                BREAD, 4, SHELL, 1, 0L, 0L, 1, 1, 3, new BlockPos(0, 64, 0), OfferStatus.OPEN,
                0L, 0L, 5000L, "barter");
        f.data().putMarketOffer(offer);
        InMemoryItemContainer playerInv = new InMemoryItemContainer(64);
        playerInv.insert(BREAD, 4);
        UUID txnId = UUID.randomUUID();
        MarketTransaction txn = f.service().tradeWithContainers(txnId, offer.id(), UUID.randomUUID(), 1,
                playerInv, settlement, 10L);
        assertEquals(SHELL, txn.rewardItem());
        assertEquals(1, playerInv.count(SHELL));
        assertEquals(0, settlement.count(SHELL));
        assertEquals(0, playerInv.count(BREAD));
        assertEquals(4, settlement.count(BREAD));
        assertEquals(OfferStatus.EXHAUSTED, f.data().marketOffer(offer.id()).orElseThrow().status());
        // replaying the same transaction cannot mint another finished item
        f.service().tradeWithContainers(txnId, offer.id(), txn.playerId(), 1, playerInv, settlement, 11L);
        assertEquals(1, playerInv.count(SHELL));
        assertEquals(OfferStatus.EXHAUSTED, f.data().marketOffer(offer.id()).orElseThrow().status());
    }

    @Test
    void buyingRawFromSettlementTransfersWalletCreditsToTreasury() throws Exception {
        Fixture f = fixture();
        InMemoryItemContainer settlement = new InMemoryItemContainer(64);
        settlement.insert(BREAD, 4);
        MarketOffer offer = new MarketOffer(UUID.randomUUID(), f.settlementId(), OfferType.SETTLEMENT_SELLS_RAW,
                BREAD, 1, null, 0, 5L, 0L, 2, 2, 2, new BlockPos(0, 64, 0), OfferStatus.OPEN,
                0L, 0L, 5000L, "sell");
        f.data().putMarketOffer(offer);
        UUID playerId = UUID.randomUUID();
        long treasuryBefore = f.data().ensureEconomy(f.settlementId()).currencyBalance();
        f.wallets().transferSettlementToPlayer(f.settlementId(), playerId, 100L, "test-seed", 1L, true);
        InMemoryItemContainer playerInv = new InMemoryItemContainer(64);
        MarketTransaction txn = f.service().tradeWithContainers(UUID.randomUUID(), offer.id(), playerId, 1,
                playerInv, settlement, 2L);
        assertEquals(1, playerInv.count(BREAD));
        assertEquals(3, settlement.count(BREAD));
        assertEquals(95L, f.data().playerWallet(playerId).orElseThrow().balance());
        assertEquals(treasuryBefore - 100L + 5L, f.data().ensureEconomy(f.settlementId()).currencyBalance());
        // player without funds cannot buy
        assertThrows(SettlementDataException.class, () -> f.service().tradeWithContainers(UUID.randomUUID(),
                offer.id(), UUID.randomUUID(), 1, new InMemoryItemContainer(64), settlement, 3L));
    }
}

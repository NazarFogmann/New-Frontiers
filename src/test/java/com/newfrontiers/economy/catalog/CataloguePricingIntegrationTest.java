// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.WalletService;
import com.newfrontiers.market.FinishedItemCatalog;
import com.newfrontiers.market.FinishedPurchase;
import com.newfrontiers.market.InMemoryItemContainer;
import com.newfrontiers.market.MarketOffer;
import com.newfrontiers.market.MarketPricing;
import com.newfrontiers.market.MarketService;
import com.newfrontiers.market.OfferStatus;
import com.newfrontiers.market.OfferType;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import com.newfrontiers.armory.ArmoryService;
import java.util.List;
import java.util.OptionalLong;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class CataloguePricingIntegrationTest {
    private static final ResourceLocation BREAD = ResourceLocation.parse("minecraft:bread");
    private static final ResourceLocation SHELL = ResourceLocation.parse("superbwarfare:small_shell_ap");
    private static final ResourceLocation SPAWN_EGG = ResourceLocation.parse("minecraft:zombie_spawn_egg");
    private static final ResourceLocation GLOCK = ResourceLocation.parse("superbwarfare:glock_17");
    private static final ResourceLocation HANDGUN_AMMO = ResourceLocation.parse("superbwarfare:handgun_ammo");

    @AfterEach
    void clearCatalogue() {
        ItemCatalogueService.clear();
    }

    private static ItemCatalogueService service(CatalogueConfig config, ResourceLocation... ids) {
        return ItemCatalogueService.withConfig(List.of(ids), config, RecipeSnapshot.EMPTY);
    }

    private static SettlementRecord settlement(NewFrontiersWorldData data) throws Exception {
        UUID id = UUID.randomUUID();
        data.add(new SettlementRecord(id, "CatalogueMarketTown", "newfrontiers:north_american",
                "newfrontiers:new_world_union", Level.OVERWORLD, new BlockPos(0, 64, 0),
                SettlementStage.VILLAGE, 20, 0L));
        return data.get(id).orElseThrow();
    }

    @Test
    void legacyFallbackOnlyAppliesWhenNoCatalogueServiceIsInitialized() {
        ItemCatalogueService.clear();
        assertEquals(5L, MarketPricing.rawBasePrice(BREAD).orElse(-1L));
        assertTrue(MarketPricing.isSupportedRawItem(BREAD));
        assertFalse(MarketPricing.isSupportedRawItem(SPAWN_EGG));
        assertEquals(6L, ArmoryService.procurementUnitPrice(HANDGUN_AMMO).orElse(-1L));
        assertTrue(CataloguePricing.unitPrice(BREAD).isEmpty());
        assertEquals(280L, CataloguePricing.unitPrice(GLOCK,
                () -> OptionalLong.of(280L)).orElse(-1L));
    }

    @Test
    void activeCatalogueIsAuthoritativeForMarketAndArmoryPrices() {
        CatalogueConfig config = CatalogueConfig.builder()
                .override(BREAD, CatalogueCategory.FOOD, 7L, "test bread")
                .override(SHELL, CatalogueCategory.AMMUNITION, 60L, "test shell")
                .override(GLOCK, CatalogueCategory.WEAPON, 333L, "test glock")
                .override(HANDGUN_AMMO, CatalogueCategory.AMMUNITION, 8L, "test ammo")
                .nonTradeable(SPAWN_EGG, CatalogueCategory.SPAWN_EGG, "spawn egg")
                .build();
        ItemCatalogueService.activate(service(config, BREAD, SHELL, SPAWN_EGG, GLOCK, HANDGUN_AMMO));

        assertEquals(7L, MarketPricing.rawBasePrice(BREAD).orElse(-1L));
        assertTrue(MarketPricing.isSupportedRawItem(BREAD));
        assertEquals(7L, CataloguePricing.unitPrice(BREAD).orElse(-1L));
        assertEquals(60L, MarketPricing.rawBasePrice(SHELL).orElse(-1L));
        assertTrue(MarketPricing.rawBasePrice(SPAWN_EGG).isEmpty());
        assertFalse(MarketPricing.isSupportedRawItem(SPAWN_EGG));
        assertTrue(CataloguePricing.unitPrice(SPAWN_EGG).isEmpty());
        assertTrue(MarketPricing.rawBasePrice(
                ResourceLocation.parse("unknownmod:never_priced")).isEmpty());
        assertTrue(CataloguePricing.unitPrice(
                ResourceLocation.parse("unknownmod:never_priced")).isEmpty());
        // Legendary Raw item price (7) still obeys the market bounds.
        long unit = MarketPricing.rawUnitPrice(BREAD, 5, 0, 10);
        assertTrue(unit >= MarketPricing.MIN_RAW_PRICE && unit <= MarketPricing.MAX_RAW_PRICE);

        assertEquals(333L, ArmoryService.procurementUnitPrice(GLOCK).orElse(-1L));
        assertEquals(8L, ArmoryService.procurementUnitPrice(HANDGUN_AMMO).orElse(-1L));
        assertTrue(ArmoryService.procurementUnitPrice(ResourceLocation.parse(
                "superbwarfare:not_a_real_item")).isEmpty());
        int rawQty = MarketPricing.finishedExchangeRawQuantity(
                FinishedItemCatalog.defaultCatalog().require(SHELL), BREAD, 10, 0);
        assertTrue(rawQty >= 1 && rawQty <= 16);
    }

    @Test
    void marketPurchaseUsesCataloguePriceAndRejectsStalePendingPrice() throws Exception {
        CatalogueConfig config = CatalogueConfig.builder()
                .override(BREAD, CatalogueCategory.FOOD, 7L, "test bread")
                .override(SHELL, CatalogueCategory.AMMUNITION, 60L, "test shell")
                .build();
        ItemCatalogueService.activate(service(config, BREAD, SHELL));
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data);
        MarketService market = new MarketService(data, FinishedItemCatalog.defaultCatalog(),
                new WalletService(data), null, null).withClock(() -> 100L);

        UUID purchaseId = UUID.randomUUID();
        FinishedPurchase pending = market.purchaseFinished(purchaseId, town.id(), SHELL, 2,
                new BlockPos(1, 64, 1), 100L);
        assertEquals(FinishedPurchase.PurchaseStatus.PENDING, pending.status());
        assertEquals(60L, pending.unitPrice());
        assertEquals(120L, pending.totalCost());

        InMemoryItemContainer destination = new InMemoryItemContainer(64);
        FinishedPurchase completed = market.completePurchase(pending, destination, 101L);
        assertEquals(FinishedPurchase.PurchaseStatus.COMPLETED, completed.status());
        assertEquals(2, destination.count(SHELL));
        assertEquals(10_000L - 120L, data.ensureEconomy(town.id()).currencyBalance());

        // A pending record priced from the old legacy table must be rejected.
        long treasuryBefore = data.ensureEconomy(town.id()).currencyBalance();
        FinishedPurchase stale = new FinishedPurchase(UUID.randomUUID(), town.id(), SHELL, 1, 24L, 24L,
                new BlockPos(1, 64, 1), false, FinishedPurchase.PurchaseStatus.PENDING, 102L, 102L,
                "stale legacy price");
        SettlementDataException staleFailure = assertThrows(SettlementDataException.class,
                () -> market.completePurchase(stale, destination, 103L));
        assertTrue(staleFailure.getMessage().contains("price changed"));
        assertEquals(treasuryBefore, data.ensureEconomy(town.id()).currencyBalance());
    }

    @Test
    void nonTradeableCatalogueEntryIsRejectedByMarketPurchaseAndBarter() throws Exception {
        CatalogueConfig config = CatalogueConfig.builder()
                .override(BREAD, CatalogueCategory.FOOD, 7L, "test bread")
                .nonTradeable(SHELL, CatalogueCategory.AMMUNITION, "test non-tradeable shell")
                .build();
        ItemCatalogueService.activate(service(config, BREAD, SHELL));
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data);
        MarketService market = new MarketService(data, FinishedItemCatalog.defaultCatalog(),
                new WalletService(data), null, null).withClock(() -> 100L);

        assertThrows(SettlementDataException.class, () -> market.purchaseFinished(
                UUID.randomUUID(), town.id(), SHELL, 1, new BlockPos(1, 64, 1), 100L));
        FinishedPurchase pending = new FinishedPurchase(UUID.randomUUID(), town.id(), SHELL, 1, 24L, 24L,
                new BlockPos(1, 64, 1), false, FinishedPurchase.PurchaseStatus.PENDING, 100L, 100L, "test");
        assertThrows(SettlementDataException.class, () -> market.completePurchase(
                pending, new InMemoryItemContainer(64), 101L));

        MarketOffer barter = new MarketOffer(UUID.randomUUID(), town.id(), OfferType.RAW_FOR_FINISHED,
                BREAD, 4, SHELL, 1, 0L, 0L, 1, 1, 3, new BlockPos(0, 64, 0), OfferStatus.OPEN,
                0L, 0L, 5000L, "barter");
        data.putMarketOffer(barter);
        InMemoryItemContainer settlementContainer = new InMemoryItemContainer(64);
        settlementContainer.insert(SHELL, 1);
        InMemoryItemContainer player = new InMemoryItemContainer(64);
        player.insert(BREAD, 4);
        assertThrows(SettlementDataException.class, () -> market.tradeWithContainers(UUID.randomUUID(),
                barter.id(), UUID.randomUUID(), 1, player, settlementContainer, 102L));
        assertEquals(1, settlementContainer.count(SHELL));
        assertEquals(4, player.count(BREAD));
    }

    @Test
    void nonTradeableArmoryEntryHasNoAuthoritativePrice() {
        CatalogueConfig config = CatalogueConfig.builder()
                .nonTradeable(GLOCK, CatalogueCategory.WEAPON, "test non-tradeable glock")
                .build();
        ItemCatalogueService.activate(service(config, GLOCK));
        assertTrue(ArmoryService.procurementUnitPrice(GLOCK).isEmpty());
        assertTrue(CataloguePricing.unitPrice(GLOCK).isEmpty());
    }
}

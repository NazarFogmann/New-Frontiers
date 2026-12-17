// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.armory.ArmoryRecords;
import com.newfrontiers.construction.WarehouseReservations;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.lifecycle.ConquestEstateAccount;
import com.newfrontiers.market.FinishedItemCatalog;
import com.newfrontiers.market.FinishedPurchase;
import com.newfrontiers.market.InMemoryItemContainer;
import com.newfrontiers.market.MarketService;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.railway.RailwayTariffReservation;
import com.newfrontiers.railway.RailwayTariffService;
import com.newfrontiers.railway.RailwayTariffStatus;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import com.newfrontiers.tradecaravan.TradeCaravanRecords;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class TreasuryHardeningTest {
    @org.junit.jupiter.api.BeforeAll
    static void bootstrapRegistries() {
        try {
            Class<?> loadingModList = Class.forName("net.neoforged.fml.loading.LoadingModList");
            java.lang.reflect.Field instance = loadingModList.getDeclaredField("INSTANCE");
            instance.setAccessible(true);
            if (instance.get(null) == null) {
                var of = loadingModList.getMethod("of", List.class, List.class, List.class,
                        List.class, Map.class);
                instance.set(null, of.invoke(null, List.of(), List.of(), List.of(), List.of(), Map.of()));
            }
            net.minecraft.SharedConstants.tryDetectVersion();
            net.minecraft.server.Bootstrap.bootStrap();
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new RuntimeException(e);
        }
    }

    private static final ResourceLocation BREAD = ResourceLocation.parse("minecraft:bread");
    private static final ResourceLocation SHELL = ResourceLocation.parse("superbwarfare:small_shell_ap");
    private static final ResourceLocation FACTION = ResourceLocation.parse("newfrontiers:new_world_union");

    private final NewFrontiersWorldData data = NewFrontiersWorldData.empty();
    private final WalletService wallets = new WalletService(data);

    private UUID settlement(String name) throws Exception {
        UUID id = UUID.randomUUID();
        data.add(new SettlementRecord(id, name, "newfrontiers:north_american", FACTION.toString(),
                Level.OVERWORLD, BlockPos.ZERO, SettlementStage.TOWN, 10, 0L));
        data.ensureEconomy(id);
        return id;
    }

    private RailwayTariffReservation reserve(UUID payer, long amount) throws Exception {
        RailwayTariffReservation reservation = new RailwayTariffReservation(UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), payer, payer, 10, 1, amount, 0L,
                RailwayTariffStatus.RESERVED, 1L, 1L, "test reservation");
        data.addRailwayTariffReservation(reservation);
        return reservation;
    }

    private NpcRecord npc(UUID settlementId) throws Exception {
        NpcRecord record = new NpcRecord(UUID.randomUUID(), settlementId, "PurseNpc",
                "newfrontiers:north_american", FACTION.toString(), "guard", Level.OVERWORLD,
                new BlockPos(1, 64, 1), null, NpcNeeds.initial(), NpcLifeState.ALIVE, null, 1L);
        data.addNpc(record);
        return record;
    }

    @Test
    void reservationBlocksWithdrawalDebitAndMarketPurchaseUntilReleased() throws Exception {
        UUID town = settlement("ReservedTown");
        UUID player = UUID.randomUUID();
        RailwayTariffReservation reservation = reserve(town, 9_990L);
        assertEquals(10L, data.availableCurrency(town));

        assertThrows(SettlementDataException.class,
                () -> wallets.transferSettlementToPlayer(town, player, 20L, "over", 1L, true));
        assertThrows(SettlementDataException.class,
                () -> TreasuryOperations.debit(data, town, 20L, "test:debit-over", "test", 1L));
        assertEquals(0L, wallets.balance(player));
        assertEquals(10_000L, data.ensureEconomy(town).currencyBalance());

        MarketService market = new MarketService(data, FinishedItemCatalog.defaultCatalog(), wallets, null, null);
        FinishedPurchase purchase = new FinishedPurchase(UUID.randomUUID(), town, SHELL, 1, 24L, 24L,
                new BlockPos(1, 64, 1), false, FinishedPurchase.PurchaseStatus.PENDING, 1L, 1L, "reserved");
        InMemoryItemContainer destination = new InMemoryItemContainer(64);
        assertThrows(SettlementDataException.class,
                () -> market.completePurchase(purchase, destination, 2L));
        assertEquals(0, destination.count(SHELL));
        assertEquals(10_000L, data.ensureEconomy(town).currencyBalance());

        // Within available funds is allowed.
        wallets.transferSettlementToPlayer(town, player, 10L, "within", 2L, true);
        assertEquals(10L, wallets.balance(player));

        new RailwayTariffService(data).release(reservation.id(), 3L, "test release");
        assertEquals(9_990L, data.availableCurrency(town));
        wallets.transferSettlementToPlayer(town, player, 900L, "after-release", 4L, true);
        assertEquals(910L, wallets.balance(player));
        FinishedPurchase purchase2 = new FinishedPurchase(UUID.randomUUID(), town, SHELL, 1, 24L, 24L,
                new BlockPos(1, 64, 1), false, FinishedPurchase.PurchaseStatus.PENDING, 3L, 3L, "released");
        FinishedPurchase delivered = market.completePurchase(purchase2, destination, 5L);
        assertEquals(FinishedPurchase.PurchaseStatus.COMPLETED, delivered.status());
        assertEquals(1, destination.count(SHELL));
    }

    @Test
    void sequentialCompetingExpendituresCannotDoubleSpendReservedFunds() throws Exception {
        UUID town = settlement("CompetingTown");
        reserve(town, 9_000L);
        assertEquals(1_000L, data.availableCurrency(town));
        TreasuryOperations.debit(data, town, 600L, "compete:1", "first", 1L);
        assertEquals(9_400L, data.ensureEconomy(town).currencyBalance());
        assertEquals(400L, data.availableCurrency(town));
        assertThrows(SettlementDataException.class,
                () -> TreasuryOperations.debit(data, town, 600L, "compete:2", "second", 2L));
        assertEquals(9_400L, data.ensureEconomy(town).currencyBalance());
        TreasuryOperations.debit(data, town, 400L, "compete:3", "third", 3L);
        assertEquals(9_000L, data.ensureEconomy(town).currencyBalance());
    }

    @Test
    void walletTransferReplaySurvivesWalletAndTreasuryJournalEviction() throws Exception {
        UUID town = settlement("EvictTown");
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        wallets.transferSettlementToPlayer(town, alice, 1_000L, "seed", 1L, true);
        wallets.transferPlayerToPlayer(alice, bob, 200L, "rent", 2L);
        wallets.transferPlayerToSettlement(alice, town, 100L, "tax", 3L);
        long aliceBalance = wallets.balance(alice);
        long bobBalance = wallets.balance(bob);
        long treasury = data.ensureEconomy(town).currencyBalance();

        // Fill both bounded journals well past their capacity so the original references are evicted.
        for (int i = 0; i < 80; i++) {
            PlayerWallet wallet = data.playerWallet(alice).orElseThrow();
            data.updatePlayerWallet(wallet.withTransaction(new WalletTransaction(UUID.randomUUID(), alice, 1L,
                    "pad", "pad-wallet-" + i, 10L + i, wallet.balance() + 1L)));
            SettlementEconomy economy = data.ensureEconomy(town);
            long next = economy.currencyBalance() + 1L;
            data.updateEconomy(economy.withCurrency(new CurrencyTransaction(UUID.randomUUID(), town, 1L,
                    "pad", "pad-currency-" + i, 10L + i, next)));
        }
        assertFalse(data.playerWallet(alice).orElseThrow().hasReference("transfer:rent:wallet"));
        long aliceShifted = wallets.balance(alice);
        long bobBefore = wallets.balance(bob);
        long treasuryShifted = data.ensureEconomy(town).currencyBalance();

        // Replays after journal eviction must be exact no-ops thanks to durable receipts.
        wallets.transferPlayerToPlayer(alice, bob, 200L, "rent", 99L);
        wallets.transferPlayerToSettlement(alice, town, 100L, "tax", 100L);
        assertEquals(aliceShifted, wallets.balance(alice));
        assertEquals(bobBefore, wallets.balance(bob));
        assertEquals(treasuryShifted, data.ensureEconomy(town).currencyBalance());
        assertTrue(data.isOperationApplied(TreasuryOperations.walletKey(alice, "transfer:rent:wallet")));
        assertTrue(data.isOperationApplied(TreasuryOperations.currencyKey(town, "transfer:tax:treasury")));
        assertTrue(data.isOperationApplied(TreasuryOperations.walletKey(alice, "transfer:tax:wallet")));
        assertEquals(aliceBalance + 80L, wallets.balance(alice));
        assertEquals(bobBalance, wallets.balance(bob));
        assertEquals(treasury + 80L, data.ensureEconomy(town).currencyBalance());
    }

    @Test
    void monetaryReportConservesAllBucketsAndSeparatesPendingDebits() throws Exception {
        UUID town = settlement("ReportTown");
        UUID player = UUID.randomUUID();
        wallets.transferSettlementToPlayer(town, player, 300L, "report-seed", 1L, true);
        data.putConquestEstate(new ConquestEstateAccount("estate:report:1", 77L, List.of()));
        NpcRecord npc = npc(town);
        data.putNpcPurse(ArmoryRecords.PurseRecord.empty(npc.id()).withTxn(25L, "seed", 1L));
        UUID shipmentId = UUID.randomUUID();
        // addTradeShipment requires both settlements to exist; destination gets no economy bucket.
        UUID destination = UUID.randomUUID();
        data.add(new SettlementRecord(destination, "ReportDest", "newfrontiers:north_american",
                FACTION.toString(), Level.OVERWORLD, BlockPos.ZERO, SettlementStage.TOWN, 10, 0L));
        TradeCaravanRecords.TradeShipmentRecord shipment = new TradeCaravanRecords.TradeShipmentRecord(
                shipmentId, town, destination,
                FACTION.toString(), FACTION.toString(), "minecraft:overworld",
                List.of(new ItemStack(Items.WHEAT, 1)), List.of(), List.of(), List.of(), 50L, 0L, 0L,
                0L, List.of(), 0, null, List.of(), TradeCaravanRecords.ShipmentStage.IN_TRANSIT, "",
                0, 0L, 1L, 1L);
        data.addTradeShipment(shipment);
        data.putTradeCaravanPurse(TradeCaravanRecords.TradeCaravanPurseRecord.escrow(shipmentId, town,
                destination, 50L, null, 1L));
        data.putMoneyLoot(new ArmoryRecords.MoneyLootRecord(UUID.randomUUID(), npc.id(), Level.OVERWORLD,
                new BlockPos(1, 64, 1), 12L, 3L, ArmoryRecords.MoneyLootRecord.Status.PENDING, null, 1L, 1L));
        data.putFinishedPurchase(new FinishedPurchase(UUID.randomUUID(), town, SHELL, 1, 24L, 24L,
                new BlockPos(1, 64, 1), true, FinishedPurchase.PurchaseStatus.PENDING, 1L, 1L, "pending"));
        data.putArmoryProcurement(new ArmoryRecords.ProcurementRecord(UUID.randomUUID(), town,
                ResourceLocation.parse("superbwarfare:glock_17"), 1, 280L, 280L, new BlockPos(1, 64, 1),
                true, ArmoryRecords.ProcurementRecord.Status.PENDING, 1L, 1L, "pending"));
        reserve(town, 400L);

        MonetaryReport report = MonetaryReport.from(data);
        long treasury = 20_000L - 300L; // town 9,700 + destination 10,000 default economies
        assertEquals(treasury, report.treasuryTotal());
        assertEquals(400L, report.reservedCurrency());
        assertEquals(treasury - 400L, report.availableTreasury());
        assertEquals(300L, report.walletTotal());
        assertEquals(77L, report.estateTotal());
        assertEquals(25L, report.npcPurseTotal());
        assertEquals(50L, report.caravanEscrowTotal());
        assertEquals(12L, report.pendingMoneyLootTotal());
        assertEquals(treasury + 300L + 77L + 25L + 50L + 12L, report.totalSupply());
        assertEquals(304L, report.pendingDebits());
        assertEquals(280L, report.armoryPendingDebits());
        assertEquals(24L, report.marketPendingDebits());
        assertEquals(0L, report.completedPurchaseSinks());

        MarketService market = new MarketService(data, FinishedItemCatalog.defaultCatalog(), wallets, null, null);
        assertEquals(report.totalSupply(), market.monetaryReport().totalSupply());
        assertEquals(report.pendingDebits(), market.monetaryReport().pendingDebits());
        assertEquals(report.caravanEscrowTotal(), market.monetaryReport().caravanEscrowTotal());
    }

    @Test
    void longOperationKeysAreBoundedDeterministically() {
        String raw = "tradecaravan:dispatch:" + "k".repeat(400);
        String key = TreasuryOperations.boundedKey(raw);
        assertNotNull(key);
        assertTrue(key.length() <= 192);
        assertEquals(key, TreasuryOperations.boundedKey(raw));
        assertFalse(key.isBlank());
    }

    @Test
    void warehouseReservationMathHonoursReservedQuantities() {
        BlockPos pos = new BlockPos(4, 64, 4);
        BlockPos other = new BlockPos(9, 64, 9);
        ItemResource bread = ItemResource.of(BREAD);
        ItemResource sticks = ItemResource.of(ResourceLocation.parse("minecraft:stick"));
        Map<WarehouseReservations.Key, Long> snapshot = Map.of(
                new WarehouseReservations.Key(pos, bread), 30L,
                new WarehouseReservations.Key(pos, sticks), 5L);
        assertEquals(30L, WarehouseReservations.reserved(snapshot, pos, bread));
        assertEquals(0L, WarehouseReservations.reserved(snapshot, other, bread));
        assertEquals(30L, WarehouseReservations.reservedForItem(snapshot, pos, BREAD));
        assertEquals(0L, WarehouseReservations.reservedForItem(snapshot, other, BREAD));
        assertEquals(20L, WarehouseReservations.available(50L, 30L));
        assertEquals(0L, WarehouseReservations.available(20L, 30L));
        assertEquals(0L, WarehouseReservations.available(-5L, 0L));
        assertEquals(5_000L, WarehouseReservations.available(5_000L, 0L));

        Map<WarehouseReservations.Key, Long> dimensions = Map.of(
                new WarehouseReservations.Key("minecraft:overworld", pos, bread), 30L,
                new WarehouseReservations.Key("minecraft:the_nether", pos, bread), 7L,
                new WarehouseReservations.Key("minecraft:overworld", pos, sticks), 5L);
        assertEquals(30L, WarehouseReservations.reserved(dimensions, "minecraft:overworld", pos, bread));
        assertEquals(7L, WarehouseReservations.reserved(dimensions, "minecraft:the_nether", pos, bread));
        assertEquals(0L, WarehouseReservations.reserved(dimensions, "minecraft:the_end", pos, bread));
        assertEquals(30L, WarehouseReservations.reservedForItem(dimensions, "minecraft:overworld", pos, BREAD));
        assertEquals(7L, WarehouseReservations.reservedForItem(dimensions, "minecraft:the_nether", pos, BREAD));
        assertEquals(37L, WarehouseReservations.reservedForItem(dimensions, pos, BREAD));
        assertEquals(0L, WarehouseReservations.reservedForItem(dimensions, "minecraft:the_end", pos, BREAD));
        assertEquals(5L, WarehouseReservations.reservedForItem(dimensions, "minecraft:overworld", pos,
                ResourceLocation.parse("minecraft:stick")));
    }
}

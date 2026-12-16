// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.operations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.background.SimulationEventService;
import com.newfrontiers.caravan.CaravanService;
import com.newfrontiers.caravan.CaravanStatus;
import com.newfrontiers.caravan.VirtualCaravan;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.economy.ProductionEngine;
import com.newfrontiers.economy.ProductionRule;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.logistics.NetworkConnection;
import com.newfrontiers.logistics.TransportModes;
import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.logistics.WaypointCategory;
import com.newfrontiers.market.FinishedItemCatalog;
import com.newfrontiers.market.FinishedPurchase;
import com.newfrontiers.market.InMemoryItemContainer;
import com.newfrontiers.market.MarketService;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

/** Deterministic Phase 12 economic profiles: isolated, shortage/trade, insolvent, replay. */
class Phase12EconomicSimulationTest {
    private static final ItemResource BREAD = ItemResource.parse("minecraft:bread");
    private static final ItemResource WHEAT = ItemResource.parse("minecraft:wheat");
    private static final net.minecraft.resources.ResourceLocation SHELL =
            net.minecraft.resources.ResourceLocation.parse("superbwarfare:small_shell_ap");

    private static UUID settlement(NewFrontiersWorldData data, String name, int x, long currency,
            long bread, long wheat) throws Exception {
        UUID id = UUID.randomUUID();
        data.add(new SettlementRecord(id, name, "newfrontiers:north_american",
                "newfrontiers:new_world_union", Level.OVERWORLD, new BlockPos(x, 64, 0),
                SettlementStage.CAMP, 1, 0L));
        SettlementEconomy economy = data.ensureEconomy(id);
        if (currency != 10000L) {
            // deterministic debug/test setup only; stored via normal ledger/journal-invariant API path
            throw new IllegalArgumentException("test fixture only supports default currency");
        }
        if (bread > 0) {
            economy.ledger().add(BREAD, bread);
        }
        if (wheat > 0) {
            economy.ledger().add(WHEAT, wheat);
        }
        data.updateEconomy(economy);
        return id;
    }

    private static Waypoint wp(NewFrontiersWorldData data, UUID settlement, String name, int x)
            throws Exception {
        Waypoint w = new Waypoint(UUID.randomUUID(), name, Level.OVERWORLD, new BlockPos(x, 64, 0),
                settlement, WaypointCategory.GENERIC, true, 0L, 0L, "");
        data.addWaypoint(w);
        return w;
    }

    @Test
    void isolatedSettlementProductionConvertsWheatDeterministicallyAndReplaySafe() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID id = settlement(data, "Isolated", 0, 10000L, 0L, 30L);
        SettlementEconomy economy = data.ensureEconomy(id);
        ProductionRule breadRule = economy.rules().stream()
                .filter(r -> r.id().endsWith("grain_to_bread")).findFirst().orElseThrow();
        long initialCurrency = economy.currencyBalance();
        UUID tx = UUID.nameUUIDFromBytes("phase12-isolated-1".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(ProductionEngine.Result.APPLIED, ProductionEngine.apply(breadRule, economy.ledger(), tx));
        assertEquals(27L, economy.ledger().balance(WHEAT));
        assertEquals(1L, economy.ledger().balance(BREAD));
        assertEquals(ProductionEngine.Result.DUPLICATE, ProductionEngine.apply(breadRule, economy.ledger(), tx));
        assertEquals(27L, economy.ledger().balance(WHEAT));
        assertEquals(1L, economy.ledger().balance(BREAD));
        assertEquals(initialCurrency, economy.currencyBalance());
        // insufficient wheat leaves ledger unchanged and emits no free bread
        for (int i = 0; i < 9; i++) {
            ProductionEngine.apply(breadRule, economy.ledger(),
                    UUID.nameUUIDFromBytes(("isolated-cycle-" + i).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        }
        assertEquals(10L, economy.ledger().balance(BREAD));
        assertEquals(0L, economy.ledger().balance(WHEAT));
        long beforeFail = economy.ledger().balance(BREAD);
        assertEquals(ProductionEngine.Result.INSUFFICIENT_INPUT, ProductionEngine.apply(breadRule,
                economy.ledger(), UUID.nameUUIDFromBytes("isolated-fail".getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        assertEquals(beforeFail, economy.ledger().balance(BREAD));
        assertTrue(economy.ledger().balances().values().stream().allMatch(v -> v > 0L));
    }

    @Test
    void shortageAndTradeProfileRedistributesWithoutCreatingBreadOrMoney() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SimulationEventService events = new SimulationEventService(data);
        CaravanService caravans = new CaravanService(data, events);
        UUID origin = settlement(data, "Origin", 0, 10000L, 20L, 0L);
        UUID dest = settlement(data, "Dest", 64, 10000L, 0L, 0L);
        Waypoint wo = wp(data, origin, "OriginWP", 0);
        Waypoint wd = wp(data, dest, "DestWP", 64);
        data.addConnection(new NetworkConnection(UUID.randomUUID(), wo.id(), wd.id(), TransportModes.ROAD,
                true, true, 2.0, 16, 20L, "", 0L));
        SettlementEconomy originEco = data.ensureEconomy(origin);
        SettlementEconomy destEco = data.ensureEconomy(dest);
        ProductionRule consumption = originEco.rules().stream()
                .filter(r -> r.id().endsWith("bread_consumption")).findFirst().orElseThrow();
        // no wheat exists: consumption drains aggregate bread; trade moves it but must not create food
        long totalBefore = originEco.ledger().balance(BREAD) + destEco.ledger().balance(BREAD);
        long currencyBefore = originEco.currencyBalance() + destEco.currencyBalance();
        CivilizationOperationsService ops = new CivilizationOperationsService(data, null, null, caravans)
                .withClock(() -> 100L);
        assertEquals(1, ops.processOnce(2, 1).dispatched());
        VirtualCaravan caravan = data.caravans().getFirst();
        caravans.advance(100L, 0L);
        caravans.advance(200L, 200L);
        assertEquals(CaravanStatus.ARRIVED, data.caravan(caravan.id()).orElseThrow().status());
        long totalAfterTrade = data.ensureEconomy(origin).ledger().balance(BREAD)
                + data.ensureEconomy(dest).ledger().balance(BREAD);
        assertEquals(totalBefore, totalAfterTrade);
        // consume one bread from each settlement over simulated cycles via existing production rule
        for (int i = 0; i < 2; i++) {
            UUID settlementId = i == 0 ? origin : dest;
            SettlementEconomy eco = data.ensureEconomy(settlementId);
            UUID tx = UUID.nameUUIDFromBytes(("shortage-consume-" + i + "-100").getBytes(
                    java.nio.charset.StandardCharsets.UTF_8));
            ProductionEngine.Result result = ProductionEngine.apply(consumption, eco.ledger(), tx);
            assertTrue(result == ProductionEngine.Result.APPLIED
                    || result == ProductionEngine.Result.INSUFFICIENT_INPUT);
            data.updateEconomy(eco);
        }
        long totalAfterConsumption = data.ensureEconomy(origin).ledger().balance(BREAD)
                + data.ensureEconomy(dest).ledger().balance(BREAD);
        assertTrue(totalAfterConsumption < totalAfterTrade);
        assertTrue(totalAfterConsumption >= 0L);
        assertEquals(currencyBefore, data.ensureEconomy(origin).currencyBalance()
                + data.ensureEconomy(dest).currencyBalance());
        // explicit diagnostic reports shortage rather than inventing stock
        assertFalse(ops.diagnose(origin).blockers().isEmpty());
    }

    @Test
    void insolventSettlementCannotAcquireFinishedGoodsOrMintWalletFunds() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID id = settlement(data, "Insolvent", 0, 10000L, 0L, 0L);
        MarketService market = new MarketService(data, FinishedItemCatalog.defaultCatalog(), null, null, null);
        InMemoryItemContainer destination = new InMemoryItemContainer(4096);
        UUID pid = UUID.randomUUID();
        FinishedPurchase pending = new FinishedPurchase(pid, id, SHELL, 500, 24L, 24L * 500L,
                new BlockPos(1, 64, 1), false, FinishedPurchase.PurchaseStatus.PENDING, 0L, 0L, "too expensive");
        assertThrows(SettlementDataException.class, () -> market.completePurchase(pending, destination, 1L));
        assertEquals(0, destination.count(SHELL));
        assertEquals(10000L, data.ensureEconomy(id).currencyBalance());
        assertEquals(FinishedPurchase.PurchaseStatus.FAILED,
                data.finishedPurchase(pid).orElseThrow().status());
        assertTrue(data.playerWallets().isEmpty());
    }
}

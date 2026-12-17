// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.armory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.economy.CurrencyTransaction;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.economy.TreasuryOperations;
import com.newfrontiers.economy.WalletService;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.railway.RailwayTariffReservation;
import com.newfrontiers.railway.RailwayTariffService;
import com.newfrontiers.railway.RailwayTariffStatus;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import com.newfrontiers.settlement.SettlementStage;
import java.lang.reflect.Constructor;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class ArmoryHardeningTest {
    @org.junit.jupiter.api.BeforeAll
    static void bootstrapRegistries() {
        try {
            Class<?> loadingModList = Class.forName("net.neoforged.fml.loading.LoadingModList");
            java.lang.reflect.Field instance = loadingModList.getDeclaredField("INSTANCE");
            instance.setAccessible(true);
            if (instance.get(null) == null) {
                var of = loadingModList.getMethod("of", List.class, List.class, List.class,
                        List.class, java.util.Map.class);
                instance.set(null, of.invoke(null, List.of(), List.of(), List.of(), List.of(),
                        java.util.Map.of()));
            }
            net.minecraft.SharedConstants.tryDetectVersion();
            net.minecraft.server.Bootstrap.bootStrap();
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new RuntimeException(e);
        }
    }

    private static final ResourceLocation FACTION = ResourceLocation.parse("newfrontiers:new_world_union");

    private final NewFrontiersWorldData data = NewFrontiersWorldData.empty();
    private final WalletService wallets = new WalletService(data);

    private ArmoryService armory() throws Exception {
        Constructor<SettlementService> settlementsCtor =
                SettlementService.class.getDeclaredConstructor(NewFrontiersWorldData.class);
        settlementsCtor.setAccessible(true);
        SettlementService settlements = settlementsCtor.newInstance(data);
        Constructor<ArmoryService> armoryCtor = ArmoryService.class.getDeclaredConstructor(
                SettlementService.class, MinecraftServer.class, SimulationScheduler.class);
        armoryCtor.setAccessible(true);
        return armoryCtor.newInstance(settlements, null, null);
    }

    private UUID settlement(String name) throws Exception {
        UUID id = UUID.randomUUID();
        data.add(new SettlementRecord(id, name, "newfrontiers:north_american", FACTION.toString(),
                Level.OVERWORLD, new BlockPos(0, 64, 0), SettlementStage.TOWN, 10, 0L));
        data.ensureEconomy(id);
        return id;
    }

    private NpcRecord npc(UUID settlementId) throws Exception {
        NpcRecord record = new NpcRecord(UUID.randomUUID(), settlementId, "Guard",
                "newfrontiers:north_american", FACTION.toString(), "guard", Level.OVERWORLD,
                new BlockPos(1, 64, 1), null, NpcNeeds.initial(), NpcLifeState.ALIVE, null, 1L);
        data.addNpc(record);
        return record;
    }

    private RailwayTariffReservation reserve(UUID payer, long amount) throws Exception {
        RailwayTariffReservation reservation = new RailwayTariffReservation(UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), payer, payer, 10, 1, amount, 0L,
                RailwayTariffStatus.RESERVED, 1L, 1L, "test reservation");
        data.addRailwayTariffReservation(reservation);
        return reservation;
    }

    @Test
    void fundPurseRespectsReservationsAndReplaySurvivesJournalEviction() throws Exception {
        UUID town = settlement("PurseTown");
        NpcRecord npc = npc(town);
        ArmoryService service = armory();
        RailwayTariffReservation reservation = reserve(town, 9_990L);
        assertEquals(10L, data.availableCurrency(town));
        assertThrows(SettlementDataException.class,
                () -> service.fundPurse(town, npc.id(), 20L, "reserved-over", 1L));
        assertEquals(0L, data.npcPurse(npc.id()).map(ArmoryRecords.PurseRecord::balance).orElse(0L));
        service.fundPurse(town, npc.id(), 10L, "reserved-within", 2L);
        assertEquals(10L, data.npcPurse(npc.id()).orElseThrow().balance());
        new RailwayTariffService(data).release(reservation.id(), 3L, "release");
        service.fundPurse(town, npc.id(), 100L, "after-release", 4L);
        assertEquals(110L, data.npcPurse(npc.id()).orElseThrow().balance());

        service.fundPurse(town, npc.id(), 50L, "fund:replay", 5L);
        long purseBalance = data.npcPurse(npc.id()).orElseThrow().balance();
        long treasuryBalance = data.ensureEconomy(town).currencyBalance();
        for (int i = 0; i < 80; i++) {
            ArmoryRecords.PurseRecord purse = data.npcPurse(npc.id()).orElseThrow();
            data.putNpcPurse(purse.withTxn(1L, "pad-purse-" + i, 20L + i));
            SettlementEconomy economy = data.ensureEconomy(town);
            data.updateEconomy(economy.withCurrency(new CurrencyTransaction(UUID.randomUUID(), town, 1L,
                    "pad", "pad-currency-" + i, 20L + i, economy.currencyBalance() + 1L)));
        }
        long purseShifted = data.npcPurse(npc.id()).orElseThrow().balance();
        long treasuryShifted = data.ensureEconomy(town).currencyBalance();
        assertFalse(data.npcPurse(npc.id()).orElseThrow().hasReference("armory-purse:fund:replay:purse"));
        service.fundPurse(town, npc.id(), 50L, "fund:replay", 99L);
        assertEquals(purseShifted, data.npcPurse(npc.id()).orElseThrow().balance());
        assertEquals(treasuryShifted, data.ensureEconomy(town).currencyBalance());
        assertEquals(purseBalance + 80L, purseShifted);
        assertEquals(treasuryBalance + 80L, treasuryShifted);
        assertTrue(data.isOperationApplied(TreasuryOperations.currencyKey(town,
                "armory-purse:fund:replay:treasury")));
    }

    @Test
    void pickupLootIsIdempotentAfterWalletJournalEviction() throws Exception {
        UUID town = settlement("LootTown");
        NpcRecord npc = npc(town);
        ArmoryService service = armory();
        UUID lootId = UUID.randomUUID();
        data.putMoneyLoot(new ArmoryRecords.MoneyLootRecord(lootId, npc.id(), Level.OVERWORLD,
                new BlockPos(1, 64, 1), 33L, 7L, ArmoryRecords.MoneyLootRecord.Status.PENDING, null, 1L, 1L));
        UUID player = UUID.randomUUID();
        service.pickupLoot(lootId, player, 2L);
        assertEquals(33L, wallets.balance(player));
        assertEquals(ArmoryRecords.MoneyLootRecord.Status.PICKED_UP,
                data.moneyLoot(lootId).orElseThrow().status());
        for (int i = 0; i < 80; i++) {
            var wallet = data.playerWallet(player).orElseThrow();
            data.updatePlayerWallet(wallet.withTransaction(new com.newfrontiers.economy.WalletTransaction(
                    UUID.randomUUID(), player, 1L, "pad", "pad-wallet-" + i, 10L + i,
                    wallet.balance() + 1L)));
        }
        assertFalse(data.playerWallet(player).orElseThrow().hasReference("npc-loot:" + lootId));
        long shifted = wallets.balance(player);
        service.pickupLoot(lootId, player, 99L);
        assertEquals(shifted, wallets.balance(player));
        service.pickupLoot(lootId, UUID.randomUUID(), 100L);
        assertEquals(shifted, wallets.balance(player));
        assertTrue(data.isOperationApplied("armory-loot:" + lootId + ":pickup"));
        assertTrue(data.isOperationApplied(TreasuryOperations.walletKey(player, "npc-loot:" + lootId)));
    }

    @Test
    void reclaimIssuedLoadoutReturnsRemainderAndRemovesRecordWithoutWarehouses() throws Exception {
        UUID town = settlement("ReclaimTown");
        NpcRecord npc = npc(town);
        ArmoryService service = armory();
        ArmoryRecords.LoadoutRecord loadout = new ArmoryRecords.LoadoutRecord(npc.id(), town,
                FACTION.toString(), NpcRole.GUARD.name(), new ItemStack(Items.IRON_SWORD),
                List.of(new ItemStack(Items.ARROW, 5)), UUID.randomUUID(),
                ArmoryRecords.LoadoutRecord.STATUS_ISSUED, 1L, "issued");
        data.putLoadout(loadout);
        List<ItemStack> remainder = service.reclaimIssuedLoadout(npc.id());
        assertEquals(2, remainder.size());
        assertEquals(5, remainder.stream().filter(s -> s.is(Items.ARROW)).mapToInt(ItemStack::getCount).sum());
        assertTrue(data.loadout(npc.id()).isEmpty());
        assertTrue(service.reclaimIssuedLoadout(npc.id()).isEmpty());
    }

    @Test
    void deathRecoveryDefersAmmoWithoutServerAndDoesNotDoubleCreateMoneyOrDebit() throws Exception {
        UUID town = settlement("DeathTown");
        NpcRecord npc = npc(town);
        ArmoryService service = armory();
        data.putNpcPurse(ArmoryRecords.PurseRecord.empty(npc.id()).withTxn(100L, "seed", 1L));
        UUID txId = UUID.nameUUIDFromBytes(("newfrontiers:npc-death:" + npc.id())
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        ArmoryRecords.DeathRecoveryRecord record = new ArmoryRecords.DeathRecoveryRecord(txId, npc.id(),
                town, FACTION.toString(), FACTION.toString(), Level.OVERWORLD, new BlockPos(1, 64, 1),
                ArmoryRecords.DeathRecoveryRecord.Stage.LOOT_CAPTURED, ItemStack.EMPTY, null, null,
                List.of(new ItemStack(Items.ARROW, 5)), false, null, 1L, 1L, "captured");
        data.putDeathRecovery(record);
        service.reconcileAll();
        ArmoryRecords.DeathRecoveryRecord after = data.deathRecovery(txId).orElseThrow();
        assertFalse(after.ammoReleased());
        assertTrue(after.stage() != ArmoryRecords.DeathRecoveryRecord.Stage.COMPLETED);
        UUID lootId = after.moneyLootId();
        assertTrue(lootId != null);
        assertEquals(1, data.moneyLoot().size());
        long purseAfter = data.npcPurse(npc.id()).orElseThrow().balance();
        assertEquals(100L - data.moneyLoot(lootId).orElseThrow().amount(), purseAfter);
        assertTrue(data.isOperationApplied("armory-death:" + txId + ":money"));
        service.reconcileAll();
        assertEquals(1, data.moneyLoot().size());
        assertEquals(purseAfter, data.npcPurse(npc.id()).orElseThrow().balance());
        assertTrue(data.deathRecovery(txId).orElseThrow().moneyLootId().equals(lootId));
    }

    @Test
    void evictedTerminalProcurementReplayFailsClosedWithReceipt() throws Exception {
        UUID town = settlement("EvictProcureTown");
        ArmoryService service = armory();
        ResourceLocation glock = ResourceLocation.parse("superbwarfare:glock_17");
        UUID deliveredId = UUID.randomUUID();
        UUID debitId = UUID.randomUUID();
        BlockPos destination = new BlockPos(1, 64, 1);
        data.putArmoryProcurement(new ArmoryRecords.ProcurementRecord(deliveredId, town, glock, 1, 280L,
                280L, destination, true, ArmoryRecords.ProcurementRecord.Status.COMPLETED, 1L, 1L,
                "old delivered"));
        data.putArmoryProcurement(new ArmoryRecords.ProcurementRecord(debitId, town, glock, 1, 280L,
                280L, destination, true, ArmoryRecords.ProcurementRecord.Status.FAILED, 1L, 1L,
                "old debited"));
        data.recordOperationApplied("armory-procurement:" + deliveredId + ":delivered",
                "armory-procurement", 2L);
        data.recordOperationApplied(TreasuryOperations.currencyKey(town,
                "armory-procurement:" + debitId + ":debit"), "currency", 2L);
        for (int i = 0; i < NewFrontiersWorldData.MAX_ARMORY_PROCUREMENTS + 20; i++) {
            data.putArmoryProcurement(new ArmoryRecords.ProcurementRecord(UUID.randomUUID(), town, glock, 1,
                    280L, 280L, destination, true, ArmoryRecords.ProcurementRecord.Status.COMPLETED,
                    10L + i, 10L + i, "eviction filler " + i));
        }
        assertTrue(data.armoryProcurement(deliveredId).isEmpty());
        assertTrue(data.armoryProcurement(debitId).isEmpty());
        int before = data.armoryProcurements().size();
        for (UUID oldId : List.of(deliveredId, debitId)) {
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> service.procure(oldId, town, glock, 1, 100L));
            assertTrue(error.getMessage().contains("already applied")
                    || error.getMessage().contains("evicted"), error.getMessage());
            assertTrue(data.armoryProcurement(oldId).isEmpty());
        }
        assertEquals(before, data.armoryProcurements().size());
    }

    @Test
    void deathLootBackfillsFromExistingPurseDebitReferenceWithoutDoubleDebit() throws Exception {
        UUID town = settlement("BackfillLootTown");
        NpcRecord npc = npc(town);
        ArmoryService service = armory();
        UUID txId = UUID.nameUUIDFromBytes(("newfrontiers:npc-death:" + npc.id())
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        ArmoryRecords.PurseRecord purse = ArmoryRecords.PurseRecord.empty(npc.id())
                .withTxn(100L, "seed", 1L)
                .withTxn(-30L, "npc-death-loot:" + txId + ":purse", 2L);
        assertEquals(70L, purse.balance());
        data.putNpcPurse(purse);
        data.putDeathRecovery(new ArmoryRecords.DeathRecoveryRecord(txId, npc.id(), town,
                FACTION.toString(), FACTION.toString(), Level.OVERWORLD, new BlockPos(1, 64, 1),
                ArmoryRecords.DeathRecoveryRecord.Stage.LOOT_CAPTURED, ItemStack.EMPTY, null, null,
                List.of(), false, null, 1L, 1L, "legacy partial loot"));
        service.reconcileAll();
        ArmoryRecords.DeathRecoveryRecord after = data.deathRecovery(txId).orElseThrow();
        assertTrue(after.moneyLootId() != null);
        assertEquals(30L, data.moneyLoot(after.moneyLootId()).orElseThrow().amount());
        assertEquals(70L, data.npcPurse(npc.id()).orElseThrow().balance());
        assertEquals(ArmoryRecords.DeathRecoveryRecord.Stage.COMPLETED, after.stage());
        assertTrue(data.isOperationApplied("armory-death:" + txId + ":money"));
        service.reconcileAll();
        assertEquals(70L, data.npcPurse(npc.id()).orElseThrow().balance());
        assertEquals(1, data.moneyLoot().size());
    }

    @Test
    void fairnessRoundRobinWindowCoversEveryRecordBoundedly() {
        List<String> sorted = List.of("a", "b", "c", "d", "e");
        assertEquals(List.of("d", "e"), ArmoryService.roundRobinWindow(sorted, 3, 2));
        assertEquals(List.of("e", "a"), ArmoryService.roundRobinWindow(sorted, 4, 2));
        assertEquals(sorted, ArmoryService.roundRobinWindow(sorted, 0, 10));
        assertTrue(ArmoryService.roundRobinWindow(List.of(), 0, 4).isEmpty());
        assertEquals(0, ArmoryService.advanceCursor(3, 2, 5));
        assertEquals(1, ArmoryService.advanceCursor(4, 2, 5));
        assertEquals(3, ArmoryService.advanceCursor(3, 0, 5));
    }
}

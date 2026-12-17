// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.armory.ArmoryRecords;
import com.newfrontiers.market.FinishedPurchase;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import com.newfrontiers.tradecaravan.TradeCaravanRecords;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class PersistenceRetentionTest {
    private static final ResourceLocation FACTION = ResourceLocation.parse("newfrontiers:new_world_union");

    @BeforeAll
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
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }

    private static SettlementRecord settlement(String name) {
        return new SettlementRecord(UUID.randomUUID(), name, "newfrontiers:north_american",
                FACTION.toString(), Level.OVERWORLD, new BlockPos(10, 70, -20), SettlementStage.CAMP, 1, 1L);
    }

    private static UUID id(String seed) {
        return UUID.nameUUIDFromBytes(seed.getBytes(StandardCharsets.UTF_8));
    }

    private static TradeCaravanRecords.TradeShipmentRecord shipment(UUID sourceId, UUID destinationId,
            UUID shipmentId, TradeCaravanRecords.ShipmentStage stage, long payment, long updatedTick) {
        return new TradeCaravanRecords.TradeShipmentRecord(shipmentId, sourceId, destinationId,
                FACTION.toString(), FACTION.toString(), "minecraft:overworld",
                List.of(new ItemStack(Items.WHEAT, 1)), List.of(), List.of(), List.of(), payment,
                0L, 0L, 0L, List.of(), 0, null, List.of(), stage, "retention", 0, 0L, 0L, updatedTick);
    }

    private static TradeCaravanRecords.TradeIncidentRecord incident(UUID incidentId, UUID shipmentId, long tick) {
        return new TradeCaravanRecords.TradeIncidentRecord(incidentId, shipmentId,
                TradeCaravanRecords.IncidentType.ROUTE_BLOCKED, null, null, "", List.of(), 0L, "test", tick);
    }

    @Test
    void tradeIncidentCapEvictsOldestInsteadOfThrowing() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord source = settlement("IncidentSource");
        SettlementRecord destination = settlement("IncidentDestination");
        data.add(source);
        data.add(destination);
        UUID shipmentId = id("incident-shipment");
        data.addTradeShipment(shipment(source.id(), destination.id(), shipmentId,
                TradeCaravanRecords.ShipmentStage.IN_TRANSIT, 0L, 0L));
        for (int i = 0; i <= NewFrontiersWorldData.MAX_TRADE_INCIDENTS; i++) {
            data.addTradeIncident(incident(id("incident:" + i), shipmentId, i));
        }
        assertEquals(NewFrontiersWorldData.MAX_TRADE_INCIDENTS, data.tradeIncidents().size());
        assertTrue(data.tradeIncidents().stream().noneMatch(r -> r.id().equals(id("incident:0"))));
        assertTrue(data.tradeIncidents().stream().anyMatch(r -> r.id().equals(id("incident:1"))));
        assertTrue(data.tradeIncidents().stream()
                .anyMatch(r -> r.id().equals(id("incident:" + NewFrontiersWorldData.MAX_TRADE_INCIDENTS))));
    }

    @Test
    void terminalTradeShipmentsCappedAndActiveShipmentsNeverPruned() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord source = settlement("TerminalSource");
        SettlementRecord destination = settlement("TerminalDestination");
        data.add(source);
        data.add(destination);
        UUID activeId = id("active-shipment");
        data.addTradeShipment(shipment(source.id(), destination.id(), activeId,
                TradeCaravanRecords.ShipmentStage.IN_TRANSIT, 0L, 0L));
        UUID activeIncident = id("active-incident");
        data.addTradeIncident(incident(activeIncident, activeId, 0L));

        TradeCaravanRecords.ShipmentStage[] terminalStages = {
                TradeCaravanRecords.ShipmentStage.DELIVERED,
                TradeCaravanRecords.ShipmentStage.CANCELLED,
                TradeCaravanRecords.ShipmentStage.ROBBED,
                TradeCaravanRecords.ShipmentStage.LOST
        };
        int total = NewFrontiersWorldData.MAX_TERMINAL_TRADE_SHIPMENTS + 3;
        for (int i = 0; i < total; i++) {
            UUID shipmentId = id("terminal:" + i);
            long tick = i;
            data.addTradeShipment(shipment(source.id(), destination.id(), shipmentId,
                    terminalStages[i % terminalStages.length], 0L, tick));
            data.putTradeCaravanPurse(TradeCaravanRecords.TradeCaravanPurseRecord.escrow(
                    shipmentId, source.id(), destination.id(), 0L, null, tick));
            data.addTradeIncident(incident(id("terminal-incident:" + i), shipmentId, tick));
        }

        long terminalCount = data.tradeShipments().stream().filter(s -> s.stage().terminal()).count();
        assertEquals(NewFrontiersWorldData.MAX_TERMINAL_TRADE_SHIPMENTS, terminalCount);
        assertTrue(data.tradeShipment(activeId).isPresent(), "active shipment must never be pruned");
        assertTrue(data.tradeIncidents().stream().anyMatch(r -> r.id().equals(activeIncident)));
        assertTrue(data.tradeShipment(id("terminal:0")).isEmpty());
        assertTrue(data.tradeShipment(id("terminal:1")).isEmpty());
        assertTrue(data.tradeShipment(id("terminal:2")).isEmpty());
        assertTrue(data.tradeShipment(id("terminal:" + (total - 1))).isPresent());
        assertTrue(data.tradeCaravanPurse(id("terminal:0")).isEmpty());
        assertTrue(data.tradeCaravanPurse(id("terminal:" + (total - 1))).isPresent());
        assertTrue(data.tradeIncidents().stream().noneMatch(r -> r.id().equals(id("terminal-incident:0"))));
        assertTrue(data.tradeIncidents().stream()
                .anyMatch(r -> r.id().equals(id("terminal-incident:" + (total - 1)))));
    }

    @Test
    void terminalShipmentWithRemainingEscrowIsNeverPruned() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord source = settlement("EscrowSource");
        SettlementRecord destination = settlement("EscrowDestination");
        data.add(source);
        data.add(destination);
        UUID protectedId = id("protected-terminal");
        data.addTradeShipment(shipment(source.id(), destination.id(), protectedId,
                TradeCaravanRecords.ShipmentStage.DELIVERED, 100L, 0L));
        data.putTradeCaravanPurse(TradeCaravanRecords.TradeCaravanPurseRecord.escrow(
                protectedId, source.id(), destination.id(), 100L, null, 0L));

        for (int i = 1; i <= NewFrontiersWorldData.MAX_TERMINAL_TRADE_SHIPMENTS; i++) {
            UUID shipmentId = id("zero-terminal:" + i);
            data.addTradeShipment(shipment(source.id(), destination.id(), shipmentId,
                    TradeCaravanRecords.ShipmentStage.LOST, 0L, i));
            data.putTradeCaravanPurse(TradeCaravanRecords.TradeCaravanPurseRecord.escrow(
                    shipmentId, source.id(), destination.id(), 0L, null, i));
        }

        assertTrue(data.tradeShipment(protectedId).isPresent(),
                "terminal shipment with remaining escrow must never be evicted");
        assertEquals(100L, data.tradeCaravanPurse(protectedId).orElseThrow().remaining());
        assertTrue(data.tradeShipment(id("zero-terminal:1")).isEmpty());
        assertTrue(data.tradeShipment(id("zero-terminal:" + NewFrontiersWorldData.MAX_TERMINAL_TRADE_SHIPMENTS))
                .isPresent());
        long terminalCount = data.tradeShipments().stream().filter(s -> s.stage().terminal()).count();
        assertEquals(NewFrontiersWorldData.MAX_TERMINAL_TRADE_SHIPMENTS, terminalCount);
    }

    @Test
    void armoryDeathRecoveryMoneyLootAndFinishedPurchaseCapsPreservePending() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement("CapTown");
        data.add(town);
        UUID npcId = UUID.randomUUID();
        data.addNpc(new NpcRecord(npcId, town.id(), "CapNpc", "newfrontiers:north_american",
                FACTION.toString(), "", Level.OVERWORLD, new BlockPos(1, 2, 3), null, NpcNeeds.initial(),
                NpcLifeState.ALIVE, null, 1L));
        BlockPos pos = new BlockPos(1, 2, 3);
        ResourceLocation item = ResourceLocation.parse("superbwarfare:glock_17");

        UUID pendingProcurement = id("pending-procurement");
        data.putArmoryProcurement(new ArmoryRecords.ProcurementRecord(pendingProcurement, town.id(),
                item, 1, 10L, 10L, pos, false,
                ArmoryRecords.ProcurementRecord.Status.PENDING, 0L, 0L, "pending"));
        ArmoryRecords.ProcurementRecord.Status[] procurementStatuses = {
                ArmoryRecords.ProcurementRecord.Status.COMPLETED,
                ArmoryRecords.ProcurementRecord.Status.FAILED,
                ArmoryRecords.ProcurementRecord.Status.REFUNDED
        };
        for (int i = 0; i <= NewFrontiersWorldData.MAX_ARMORY_PROCUREMENTS; i++) {
            data.putArmoryProcurement(new ArmoryRecords.ProcurementRecord(id("procurement:" + i), town.id(),
                    item, 1, 10L, 10L, pos, true, procurementStatuses[i % procurementStatuses.length],
                    0L, i + 1L, "done"));
        }
        assertTrue(data.armoryProcurement(pendingProcurement).isPresent());
        assertTrue(data.armoryProcurement(id("procurement:0")).isEmpty());
        assertTrue(data.armoryProcurement(id("procurement:" + NewFrontiersWorldData.MAX_ARMORY_PROCUREMENTS))
                .isPresent());
        long completedProcurements = data.armoryProcurements().stream()
                .filter(r -> r.status() != ArmoryRecords.ProcurementRecord.Status.PENDING).count();
        assertEquals(NewFrontiersWorldData.MAX_ARMORY_PROCUREMENTS, completedProcurements);
        assertEquals(NewFrontiersWorldData.MAX_ARMORY_PROCUREMENTS + 1, data.armoryProcurements().size());

        UUID pendingLoot = id("pending-loot");
        data.putMoneyLoot(new ArmoryRecords.MoneyLootRecord(pendingLoot, npcId, Level.OVERWORLD, pos,
                10L, 1L, ArmoryRecords.MoneyLootRecord.Status.PENDING, null, 0L, 0L));
        for (int i = 0; i <= NewFrontiersWorldData.MAX_MONEY_LOOT; i++) {
            data.putMoneyLoot(new ArmoryRecords.MoneyLootRecord(id("loot:" + i), npcId, Level.OVERWORLD,
                    pos, 10L, 1L, ArmoryRecords.MoneyLootRecord.Status.PICKED_UP, UUID.randomUUID(),
                    0L, i + 1L));
        }
        assertTrue(data.moneyLoot(pendingLoot).isPresent());
        assertTrue(data.moneyLoot(id("loot:0")).isEmpty());
        assertTrue(data.moneyLoot(id("loot:" + NewFrontiersWorldData.MAX_MONEY_LOOT)).isPresent());
        long pickedUpLoot = data.moneyLoot().stream()
                .filter(r -> r.status() == ArmoryRecords.MoneyLootRecord.Status.PICKED_UP).count();
        assertEquals(NewFrontiersWorldData.MAX_MONEY_LOOT, pickedUpLoot);
        assertEquals(NewFrontiersWorldData.MAX_MONEY_LOOT + 1, data.moneyLoot().size());

        UUID pendingRecovery = id("pending-recovery");
        data.putDeathRecovery(new ArmoryRecords.DeathRecoveryRecord(pendingRecovery, npcId, town.id(),
                "", "", Level.OVERWORLD, pos, ArmoryRecords.DeathRecoveryRecord.Stage.DEATH_DETECTED,
                ItemStack.EMPTY, null, null, List.of(), false, null, 0L, 0L, "pending"));
        for (int i = 0; i <= NewFrontiersWorldData.MAX_DEATH_RECOVERIES; i++) {
            data.putDeathRecovery(new ArmoryRecords.DeathRecoveryRecord(id("recovery:" + i), npcId,
                    town.id(), "", "", Level.OVERWORLD, pos,
                    ArmoryRecords.DeathRecoveryRecord.Stage.COMPLETED, ItemStack.EMPTY, null, null,
                    List.of(), false, null, 0L, i + 1L, "done"));
        }
        assertTrue(data.deathRecovery(pendingRecovery).isPresent());
        assertTrue(data.deathRecovery(id("recovery:0")).isEmpty());
        assertTrue(data.deathRecovery(id("recovery:" + NewFrontiersWorldData.MAX_DEATH_RECOVERIES))
                .isPresent());
        long completedRecoveries = data.deathRecoveries().stream()
                .filter(r -> r.stage() == ArmoryRecords.DeathRecoveryRecord.Stage.COMPLETED).count();
        assertEquals(NewFrontiersWorldData.MAX_DEATH_RECOVERIES, completedRecoveries);
        assertEquals(NewFrontiersWorldData.MAX_DEATH_RECOVERIES + 1, data.deathRecoveries().size());

        UUID pendingPurchase = id("pending-purchase");
        data.putFinishedPurchase(new FinishedPurchase(pendingPurchase, town.id(), item, 1, 1L, 1L, pos,
                false, FinishedPurchase.PurchaseStatus.PENDING, 0L, 0L, "pending"));
        FinishedPurchase.PurchaseStatus[] purchaseStatuses = {
                FinishedPurchase.PurchaseStatus.COMPLETED,
                FinishedPurchase.PurchaseStatus.REFUNDED,
                FinishedPurchase.PurchaseStatus.FAILED
        };
        for (int i = 0; i <= NewFrontiersWorldData.MAX_FINISHED_PURCHASES; i++) {
            data.putFinishedPurchase(new FinishedPurchase(id("purchase:" + i), town.id(), item, 1, 1L, 1L,
                    pos, true, purchaseStatuses[i % purchaseStatuses.length], 0L, i + 1L, "done"));
        }
        assertTrue(data.finishedPurchase(pendingPurchase).isPresent());
        assertTrue(data.finishedPurchase(id("purchase:0")).isEmpty());
        assertTrue(data.finishedPurchase(id("purchase:" + NewFrontiersWorldData.MAX_FINISHED_PURCHASES))
                .isPresent());
        long terminalPurchases = data.finishedPurchases().stream()
                .filter(r -> r.status() != FinishedPurchase.PurchaseStatus.PENDING).count();
        assertEquals(NewFrontiersWorldData.MAX_FINISHED_PURCHASES, terminalPurchases);
        assertEquals(NewFrontiersWorldData.MAX_FINISHED_PURCHASES + 1, data.finishedPurchases().size());
    }

    @Test
    void loadTrimIsDeterministicAndKeepsActiveAndPendingRecords() throws Exception {
        NewFrontiersWorldData base = NewFrontiersWorldData.empty();
        SettlementRecord source = settlement("LoadTrimSource");
        SettlementRecord destination = settlement("LoadTrimDestination");
        base.add(source);
        base.add(destination);
        UUID activeId = id("load-active");
        CompoundTag root = base.save(new CompoundTag(), null);

        ListTag shipments = new ListTag();
        UUID activeTagId = activeId;
        CompoundTag activeTag = shipment(source.id(), destination.id(), activeTagId,
                TradeCaravanRecords.ShipmentStage.IN_TRANSIT, 0L, 99999L).toTag();
        shipments.add(activeTag);
        int terminalTotal = NewFrontiersWorldData.MAX_TERMINAL_TRADE_SHIPMENTS + 5;
        for (int i = 0; i < terminalTotal; i++) {
            shipments.add(shipment(source.id(), destination.id(), id("load-terminal:" + i),
                    TradeCaravanRecords.ShipmentStage.DELIVERED, 0L, i).toTag());
        }
        root.put("tradeShipments", shipments);

        ListTag incidents = new ListTag();
        int incidentTotal = NewFrontiersWorldData.MAX_TRADE_INCIDENTS + 3;
        for (int i = 0; i < incidentTotal; i++) {
            incidents.add(incident(id("load-incident:" + i), activeTagId, i).toTag());
        }
        root.put("tradeIncidents", incidents);

        ListTag purchases = new ListTag();
        UUID pendingPurchase = id("load-pending-purchase");
        purchases.add(new FinishedPurchase(pendingPurchase, source.id(),
                ResourceLocation.parse("superbwarfare:glock_17"), 1, 1L, 1L, BlockPos.ZERO, false,
                FinishedPurchase.PurchaseStatus.PENDING, 0L, 0L, "pending").toTag());
        int purchaseTotal = NewFrontiersWorldData.MAX_FINISHED_PURCHASES + 2;
        for (int i = 0; i < purchaseTotal; i++) {
            purchases.add(new FinishedPurchase(id("load-purchase:" + i), source.id(),
                    ResourceLocation.parse("superbwarfare:glock_17"), 1, 1L, 1L, BlockPos.ZERO, true,
                    FinishedPurchase.PurchaseStatus.COMPLETED, 0L, i + 1L, "done").toTag());
        }
        root.put("finishedPurchases", purchases);

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertEquals(0, loaded.rejectedCount());
        assertTrue(loaded.tradeShipment(activeId).isPresent());
        long terminalCount = loaded.tradeShipments().stream().filter(s -> s.stage().terminal()).count();
        assertEquals(NewFrontiersWorldData.MAX_TERMINAL_TRADE_SHIPMENTS, terminalCount);
        assertTrue(loaded.tradeShipment(id("load-terminal:0")).isEmpty());
        assertTrue(loaded.tradeShipment(id("load-terminal:4")).isEmpty());
        assertTrue(loaded.tradeShipment(id("load-terminal:5")).isPresent());
        assertTrue(loaded.tradeShipment(id("load-terminal:" + (terminalTotal - 1))).isPresent());

        assertEquals(NewFrontiersWorldData.MAX_TRADE_INCIDENTS, loaded.tradeIncidents().size());
        assertTrue(loaded.tradeIncidents().stream().noneMatch(r -> r.id().equals(id("load-incident:0"))));
        assertTrue(loaded.tradeIncidents().stream().noneMatch(r -> r.id().equals(id("load-incident:2"))));
        assertTrue(loaded.tradeIncidents().stream().anyMatch(r -> r.id().equals(id("load-incident:3"))));
        assertTrue(loaded.tradeIncidents().stream()
                .anyMatch(r -> r.id().equals(id("load-incident:" + (incidentTotal - 1)))));

        assertTrue(loaded.finishedPurchase(pendingPurchase).isPresent());
        long terminalPurchases = loaded.finishedPurchases().stream()
                .filter(r -> r.status() != FinishedPurchase.PurchaseStatus.PENDING).count();
        assertEquals(NewFrontiersWorldData.MAX_FINISHED_PURCHASES, terminalPurchases);
        assertTrue(loaded.finishedPurchase(id("load-purchase:0")).isEmpty());
        assertTrue(loaded.finishedPurchase(id("load-purchase:1")).isEmpty());
        assertTrue(loaded.finishedPurchase(id("load-purchase:" + (purchaseTotal - 1))).isPresent());

        // Second save/load is stable with no further trimming or rejects.
        NewFrontiersWorldData reloaded = NewFrontiersWorldData.load(loaded.save(new CompoundTag(), null), null);
        assertEquals(0, reloaded.rejectedCount());
        assertEquals(loaded.tradeShipments().size(), reloaded.tradeShipments().size());
        assertEquals(loaded.tradeIncidents().size(), reloaded.tradeIncidents().size());
        assertEquals(loaded.finishedPurchases().size(), reloaded.finishedPurchases().size());
        assertFalse(reloaded.isDirty());
    }
}

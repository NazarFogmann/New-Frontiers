// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.armory.ArmoryRecords;
import com.newfrontiers.background.SettlementSimState;
import com.newfrontiers.background.SimulationEvent;
import com.newfrontiers.caravan.CaravanStatus;
import com.newfrontiers.caravan.VirtualCaravan;
import com.newfrontiers.dailylife.BedReservationRecord;
import com.newfrontiers.dailylife.DailyActivity;
import com.newfrontiers.dailylife.DailyScheduleRecord;
import com.newfrontiers.dailylife.SchedulePhase;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.economy.StockLedger;
import com.newfrontiers.lifecycle.AttackContribution;
import com.newfrontiers.market.FinishedPurchase;
import com.newfrontiers.market.MarketOffer;
import com.newfrontiers.market.MarketTransaction;
import com.newfrontiers.market.OfferStatus;
import com.newfrontiers.market.OfferType;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.railway.RailwayTariffReservation;
import com.newfrontiers.railway.RailwayTariffStatus;
import com.newfrontiers.regional.FoundingStatus;
import com.newfrontiers.regional.MigrationRecord;
import com.newfrontiers.regional.MigrationStatus;
import com.newfrontiers.regional.RegionalEventRecord;
import com.newfrontiers.regional.SettlementFounding;
import com.newfrontiers.regional.SettlementProfile;
import com.newfrontiers.regional.Specialization;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import com.newfrontiers.tradecaravan.TradeCaravanRecords;
import com.newfrontiers.urban.UrbanPlan;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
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

class SettlementDeletionObligationTest {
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
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new RuntimeException(e);
        }
    }

    private static final ResourceLocation FACTION = ResourceLocation.parse("newfrontiers:new_world_union");
    private static final List<TradeCaravanRecords.ShipmentStage> ACTIVE_STAGES = List.of(
            TradeCaravanRecords.ShipmentStage.IN_TRANSIT,
            TradeCaravanRecords.ShipmentStage.ARRIVED,
            TradeCaravanRecords.ShipmentStage.RETURNING,
            TradeCaravanRecords.ShipmentStage.RECOVERY_REQUIRED);

    private static SettlementRecord settlement(String name) {
        return new SettlementRecord(UUID.randomUUID(), name, "newfrontiers:north_american",
                FACTION.toString(), Level.OVERWORLD, new BlockPos(10, 70, -20), SettlementStage.CAMP, 1, 1L);
    }

    private static TradeCaravanRecords.TradeShipmentRecord shipment(UUID sourceId, UUID destinationId,
            TradeCaravanRecords.ShipmentStage stage, long payment) {
        return new TradeCaravanRecords.TradeShipmentRecord(
                UUID.randomUUID(), sourceId, destinationId, FACTION.toString(), FACTION.toString(),
                "minecraft:overworld", List.of(new ItemStack(Items.WHEAT, 5)), List.of(), List.of(),
                List.of(), payment, 0L, 0L, 0L, List.of(), 0, null, List.of(), stage, "test", 0, 0L,
                10L, 20L);
    }

    private static void setZeroEconomy(NewFrontiersWorldData data, UUID settlementId) throws Exception {
        data.updateEconomy(new SettlementEconomy(settlementId, new StockLedger(), List.of(), 0L, List.of()));
    }

    private static long totalTrackedCurrency(NewFrontiersWorldData data) {
        long total = 0L;
        for (SettlementEconomy economy : data.economies()) total += economy.currencyBalance();
        for (TradeCaravanRecords.TradeCaravanPurseRecord purse : data.tradeCaravanPurses()) {
            total += purse.remaining();
        }
        return total;
    }

    private static UUID expectedAuditId(UUID settlementId) {
        return UUID.nameUUIDFromBytes(("newfrontiers:settlement-deletion:" + settlementId)
                .getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void deletingSourceTransfersEscrowAndForfeitsCargoAcrossAllActiveStages() throws Exception {
        for (TradeCaravanRecords.ShipmentStage stage : ACTIVE_STAGES) {
            NewFrontiersWorldData data = NewFrontiersWorldData.empty();
            SettlementRecord source = settlement("SourceDeleted");
            SettlementRecord destination = settlement("DestinationSurvives");
            data.add(source);
            data.add(destination);
            setZeroEconomy(data, source.id());
            var shipment = shipment(source.id(), destination.id(), stage, 500L);
            data.addTradeShipment(shipment);
            data.putTradeCaravanPurse(TradeCaravanRecords.TradeCaravanPurseRecord.escrow(
                    shipment.id(), source.id(), destination.id(), 500L, null, 20L));
            data.addTradeIncident(new TradeCaravanRecords.TradeIncidentRecord(UUID.randomUUID(),
                    shipment.id(), TradeCaravanRecords.IncidentType.RECOVERY, null, null, "",
                    List.of(), 0L, "recovered", 21L));
            long supplyBefore = totalTrackedCurrency(data);

            assertTrue(data.remove(source.id()).isPresent());

            SettlementDeletionAudit audit = data.settlementDeletionAudit(source.id()).orElseThrow();
            assertEquals(expectedAuditId(source.id()), audit.auditId());
            assertEquals(source.id(), audit.deletedSettlementId());
            assertEquals(source.name(), audit.settlementName());
            assertEquals(1, audit.resolvedShipments());
            assertEquals("LOST", audit.terminalStages());
            assertFalse(audit.terminalStages().contains("DELIVERED"));
            assertEquals(500L, audit.currencyTransferredToSurvivingSettlement(), "stage " + stage);
            assertEquals(0L, audit.currencyRefundedToSurvivingSettlement());
            assertEquals(0L, audit.currencyForfeited());
            assertEquals(1, audit.cargoStackCountForfeited());
            assertEquals(5L, audit.cargoItemCountForfeited());
            assertEquals(20L, audit.tick());

            assertEquals(10_500L, data.economy(destination.id()).orElseThrow().currencyBalance());
            assertEquals(1, data.economy(destination.id()).orElseThrow().currencyTransactions().size());
            var tx = data.economy(destination.id()).orElseThrow().currencyTransactions().getFirst();
            assertEquals(500L, tx.amount());
            assertEquals("tradecaravan:" + shipment.id() + ":settlement-deletion:" + source.id(),
                    tx.reference());
            assertTrue(data.economy(source.id()).isEmpty());
            assertTrue(data.tradeShipments().isEmpty());
            assertTrue(data.tradeCaravanPurses().isEmpty());
            assertTrue(data.tradeIncidents().isEmpty());
            assertEquals(supplyBefore, totalTrackedCurrency(data));
            assertTrue(data.isOperationApplied("settlement-delete:" + source.id() + ":" + shipment.id()));
            assertTrue(data.isOperationApplied("settlement-delete:" + source.id() + ":audit"));

            CompoundTag saved = data.save(new CompoundTag(), null);
            int receiptsBefore = data.operationReceiptCount();
            NewFrontiersWorldData reloaded = NewFrontiersWorldData.load(saved, null);
            assertEquals(0, reloaded.rejectedCount());
            assertEquals(audit, reloaded.settlementDeletionAudit(source.id()).orElseThrow());
            assertEquals(1, reloaded.settlementDeletionAudits().size());
            assertEquals(receiptsBefore, reloaded.operationReceiptCount());
            assertEquals(10_500L, reloaded.economy(destination.id()).orElseThrow().currencyBalance());

            // Repeated delete is a no-op: no duplicate audit, credit or receipt.
            assertTrue(reloaded.remove(source.id()).isEmpty());
            assertEquals(1, reloaded.settlementDeletionAudits().size());
            assertEquals(receiptsBefore, reloaded.operationReceiptCount());
            assertEquals(10_500L, reloaded.economy(destination.id()).orElseThrow().currencyBalance());
        }
    }

    @Test
    void deletingDestinationRefundsEscrowToSurvivingSourceAcrossAllActiveStages() throws Exception {
        for (TradeCaravanRecords.ShipmentStage stage : ACTIVE_STAGES) {
            NewFrontiersWorldData data = NewFrontiersWorldData.empty();
            SettlementRecord source = settlement("SourceSurvives");
            SettlementRecord destination = settlement("DestinationDeleted");
            data.add(source);
            data.add(destination);
            setZeroEconomy(data, destination.id());
            var shipment = shipment(source.id(), destination.id(), stage, 400L);
            data.addTradeShipment(shipment);
            data.putTradeCaravanPurse(TradeCaravanRecords.TradeCaravanPurseRecord.escrow(
                    shipment.id(), source.id(), destination.id(), 400L, null, 20L));
            long supplyBefore = totalTrackedCurrency(data);

            assertTrue(data.remove(destination.id()).isPresent());

            SettlementDeletionAudit audit = data.settlementDeletionAudit(destination.id()).orElseThrow();
            assertEquals(1, audit.resolvedShipments());
            assertEquals("CANCELLED", audit.terminalStages());
            assertEquals(0L, audit.currencyTransferredToSurvivingSettlement());
            assertEquals(400L, audit.currencyRefundedToSurvivingSettlement(), "stage " + stage);
            assertEquals(0L, audit.currencyForfeited());
            assertEquals(1, audit.cargoStackCountForfeited());
            assertEquals(5L, audit.cargoItemCountForfeited());
            assertEquals(10_400L, data.economy(source.id()).orElseThrow().currencyBalance());
            var tx = data.economy(source.id()).orElseThrow().currencyTransactions().getFirst();
            assertEquals("tradecaravan:" + shipment.id() + ":settlement-deletion-refund:"
                    + destination.id(), tx.reference());
            assertEquals(supplyBefore, totalTrackedCurrency(data));
            assertTrue(data.tradeShipments().isEmpty());
            assertTrue(data.tradeCaravanPurses().isEmpty());
        }
    }

    @Test
    void zeroEscrowDeletionCreatesNoBogusTransaction() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord source = settlement("ZeroSource");
        SettlementRecord destination = settlement("ZeroDestination");
        data.add(source);
        data.add(destination);
        var shipment = shipment(source.id(), destination.id(),
                TradeCaravanRecords.ShipmentStage.ARRIVED, 0L);
        data.addTradeShipment(shipment);
        data.putTradeCaravanPurse(TradeCaravanRecords.TradeCaravanPurseRecord.escrow(
                shipment.id(), source.id(), destination.id(), 0L, null, 20L));
        long sourceBalance = data.economy(source.id()).orElseThrow().currencyBalance();
        long destinationBefore = data.economy(destination.id()).orElseThrow().currencyBalance();

        data.remove(source.id());

        SettlementDeletionAudit audit = data.settlementDeletionAudit(source.id()).orElseThrow();
        assertEquals(1, audit.resolvedShipments());
        assertEquals(0L, audit.currencyTransferredToSurvivingSettlement());
        assertEquals(0L, audit.currencyRefundedToSurvivingSettlement());
        assertEquals(sourceBalance, audit.currencyForfeited(),
                "administrative deletion forfeits the deleted treasury explicitly");
        assertEquals(destinationBefore, data.economy(destination.id()).orElseThrow().currencyBalance());
        assertTrue(data.economy(destination.id()).orElseThrow().currencyTransactions().isEmpty());
        assertEquals(sourceBalance, 10_000L);
        assertTrue(data.tradeCaravanPurses().isEmpty());
        assertTrue(data.isOperationApplied("settlement-delete:" + source.id() + ":" + shipment.id()));
    }

    @Test
    void quarantinedCounterpartForfeitsEscrowWithoutAbortingDeletion() throws Exception {
        NewFrontiersWorldData base = NewFrontiersWorldData.empty();
        SettlementRecord source = settlement("QuarantineSource");
        SettlementRecord destination = settlement("QuarantineDestination");
        base.add(source);
        base.add(destination);
        setZeroEconomy(base, source.id());
        var shipment = shipment(source.id(), destination.id(),
                TradeCaravanRecords.ShipmentStage.IN_TRANSIT, 500L);
        base.addTradeShipment(shipment);
        base.putTradeCaravanPurse(TradeCaravanRecords.TradeCaravanPurseRecord.escrow(
                shipment.id(), source.id(), destination.id(), 500L, null, 20L));

        CompoundTag root = base.save(new CompoundTag(), null);
        ListTag economies = (ListTag) root.get("economies");
        boolean corrupted = false;
        for (int i = 0; i < economies.size(); i++) {
            CompoundTag economy = economies.getCompound(i);
            if (destination.id().equals(economy.getUUID("settlementId"))) {
                economy.putString("currencyBalance", "corrupt");
                corrupted = true;
            }
        }
        assertTrue(corrupted);
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertTrue(loaded.isEconomyQuarantined(destination.id()));
        assertEquals(1, loaded.tradeShipments().size());

        assertTrue(loaded.remove(source.id()).isPresent());
        SettlementDeletionAudit audit = loaded.settlementDeletionAudit(source.id()).orElseThrow();
        assertEquals(1, audit.resolvedShipments());
        assertEquals(0L, audit.currencyTransferredToSurvivingSettlement());
        assertEquals(500L, audit.currencyForfeited());
        assertEquals("LOST", audit.terminalStages());
        assertTrue(loaded.economy(destination.id()).isEmpty());
        assertThrows(SettlementDataException.class, () -> loaded.ensureEconomy(destination.id()));
        assertTrue(loaded.tradeShipments().isEmpty());
        assertTrue(loaded.tradeCaravanPurses().isEmpty());

        NewFrontiersWorldData reloaded = NewFrontiersWorldData.load(loaded.save(new CompoundTag(), null), null);
        assertEquals(1, reloaded.settlementDeletionAudits().size());
        assertEquals(500L, reloaded.settlementDeletionAudit(source.id()).orElseThrow().currencyForfeited());
        assertTrue(reloaded.isEconomyQuarantined(destination.id()));
        assertTrue(reloaded.economy(destination.id()).isEmpty());
        assertEquals(loaded.rejectedCount(), reloaded.rejectedCount());
        assertEquals(1, reloaded.economyQuarantines().size());
    }

    @Test
    void deletionCleansStaleDependentRecordsSoReloadQuarantinesNothing() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement("CleanupTown");
        SettlementRecord other = settlement("Survivor");
        data.add(town);
        data.add(other);
        NpcRecord resident = new NpcRecord(UUID.randomUUID(), town.id(), "Resident",
                "newfrontiers:north_american", FACTION.toString(), "guard", Level.OVERWORLD,
                new BlockPos(10, 70, -20), null, NpcNeeds.initial(), NpcLifeState.ALIVE, null, 1L);
        data.addNpc(resident);
        UUID lootId = UUID.randomUUID();
        UUID bedReservationId = UUID.randomUUID();
        UUID offerId = UUID.randomUUID();

        data.putLoadout(new ArmoryRecords.LoadoutRecord(resident.id(), town.id(), FACTION.toString(),
                "CIVILIAN", ItemStack.EMPTY, List.of(), UUID.randomUUID(), "ISSUED", 2L, ""));
        data.putNpcPurse(ArmoryRecords.PurseRecord.empty(resident.id()).withTxn(50L, "fund:1", 1L));
        data.putMoneyLoot(new ArmoryRecords.MoneyLootRecord(lootId, resident.id(), Level.OVERWORLD,
                new BlockPos(4, 5, 6), 10L, 7L, ArmoryRecords.MoneyLootRecord.Status.PENDING, null, 1L, 2L));
        data.putDeathRecovery(new ArmoryRecords.DeathRecoveryRecord(UUID.randomUUID(), resident.id(),
                town.id(), "", "", Level.OVERWORLD, new BlockPos(4, 5, 6),
                ArmoryRecords.DeathRecoveryRecord.Stage.DEATH_DETECTED, ItemStack.EMPTY, null, null,
                List.of(), false, lootId, 1L, 2L, ""));
        data.putDailySchedule(new DailyScheduleRecord(resident.id(), town.id(), FACTION.toString(),
                DailyScheduleRecord.PROFILE_STANDARD, SchedulePhase.WORK, DailyActivity.WORKING,
                null, null, bedReservationId, "minecraft:overworld", new BlockPos(1, 2, 3), 1, 5L,
                DailyScheduleRecord.STATUS_OK));
        data.putBedReservation(new BedReservationRecord(bedReservationId, resident.id(), town.id(),
                "minecraft:overworld", new BlockPos(1, 2, 3), 1, true, 5L));
        data.putArmoryProcurement(new ArmoryRecords.ProcurementRecord(UUID.randomUUID(), town.id(),
                ResourceLocation.parse("superbwarfare:glock_17"), 1, 280L, 280L, new BlockPos(1, 2, 3),
                false, ArmoryRecords.ProcurementRecord.Status.PENDING, 1L, 1L, ""));
        data.addAttackContribution(new AttackContribution(town.id(), resident.id(), UUID.randomUUID(),
                FACTION.toString(), "test", 5L));
        data.addRailwayTariffReservation(new RailwayTariffReservation(UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), town.id(), other.id(), 10, 1, 100L, 0L, RailwayTariffStatus.RESERVED,
                1L, 1L, "open"));
        data.addCaravan(new VirtualCaravan(UUID.randomUUID(), town.id(), other.id(), town.id(),
                Map.of(ItemResource.parse("minecraft:wheat"), 5L), UUID.randomUUID(), 10, 0L, 100L, 1,
                CaravanStatus.IN_TRANSIT, "", 0L, 0L, 0L, ""));
        data.putUrbanPlan(UrbanPlan.initial(town.id(), 16, 8, 4, 1L));
        data.putSettlementProfile(new SettlementProfile(town.id(), Specialization.AGRICULTURAL,
                "test", 1L));
        data.putMarketOffer(new MarketOffer(offerId, town.id(), OfferType.SETTLEMENT_BUYS_RAW,
                ResourceLocation.parse("minecraft:bread"), 1, null, 0, 5L, 100L, 10, 10, 3,
                new BlockPos(1, 2, 3), OfferStatus.OPEN, 1L, 2L, 500L, ""));
        data.addMarketTransaction(new MarketTransaction(UUID.randomUUID(), offerId, town.id(),
                UUID.randomUUID(), OfferType.SETTLEMENT_BUYS_RAW, ResourceLocation.parse("minecraft:bread"),
                1, null, 0, 5L, 3L, "tx"));
        data.putFinishedPurchase(new FinishedPurchase(UUID.randomUUID(), town.id(),
                ResourceLocation.parse("superbwarfare:glock_17"), 1, 10L, 10L, new BlockPos(1, 2, 3),
                false, FinishedPurchase.PurchaseStatus.PENDING, 1L, 2L, ""));
        data.putMigration(new MigrationRecord(UUID.randomUUID(), town.id(), other.id(), 1, 5, 5,
                MigrationStatus.IN_PROGRESS, 1L, 2L, ""));
        data.addRegionalEvent(new RegionalEventRecord(UUID.randomUUID(), town.id(), "FOOD_SHORTAGE",
                "cause", "effect", "recovery", 5L));
        data.putFounding(new SettlementFounding(UUID.randomUUID(), town.id(), "New Camp",
                "newfrontiers:north_american", FACTION.toString(), "minecraft:overworld",
                new BlockPos(100, 64, 100), new BlockPos(0, 64, 0), 0, 10, FoundingStatus.PLANNED,
                0L, 0L, ""));
        data.putBackgroundState(SettlementSimState.initial(town.id(), 0L));
        data.putSimulationEvent(new SimulationEvent(UUID.randomUUID(), "test", town.id(), "ref",
                0L, 0L, SimulationEvent.EventStatus.PENDING, 0, ""));

        NewFrontiersWorldData before = NewFrontiersWorldData.load(data.save(new CompoundTag(), null), null);
        assertEquals(0, before.rejectedCount());
        assertEquals(1, before.npcLoadouts().size());
        assertEquals(1, before.npcPurses().size());
        assertEquals(1, before.dailySchedules().size());
        assertEquals(1, before.bedReservations().size());
        assertEquals(1, before.railwayTariffReservations().size());
        assertEquals(1, before.caravans().size());

        assertTrue(before.remove(town.id()).isPresent());
        SettlementDeletionAudit audit = before.settlementDeletionAudit(town.id()).orElseThrow();
        assertEquals(1, audit.releasedTariffReservations());
        assertTrue(audit.removedStaleRecords() > 0);

        NewFrontiersWorldData reloaded = NewFrontiersWorldData.load(before.save(new CompoundTag(), null), null);
        assertEquals(0, reloaded.rejectedCount(), "reload after deletion must not quarantine stale records");
        assertTrue(reloaded.npcLoadouts().isEmpty());
        assertTrue(reloaded.npcPurses().isEmpty());
        assertTrue(reloaded.moneyLoot().isEmpty());
        assertTrue(reloaded.deathRecoveries().isEmpty());
        assertTrue(reloaded.dailySchedules().isEmpty());
        assertTrue(reloaded.bedReservations().isEmpty());
        assertTrue(reloaded.armoryProcurements().isEmpty());
        assertTrue(reloaded.attackContributions().isEmpty());
        assertTrue(reloaded.railwayTariffReservations().isEmpty());
        assertTrue(reloaded.caravans().isEmpty());
        assertTrue(reloaded.urbanPlans().isEmpty());
        assertTrue(reloaded.settlementProfiles().isEmpty());
        assertTrue(reloaded.marketOffers().isEmpty());
        assertTrue(reloaded.marketTransactions().isEmpty());
        assertTrue(reloaded.finishedPurchases().isEmpty());
        assertTrue(reloaded.migrations().isEmpty());
        assertTrue(reloaded.regionalEvents().isEmpty());
        assertTrue(reloaded.foundings().isEmpty());
        assertTrue(reloaded.backgroundStates().isEmpty());
        assertTrue(reloaded.simulationEvents().isEmpty());
        assertTrue(reloaded.get(other.id()).isPresent());
        assertEquals(1, reloaded.settlementDeletionAudits().size());
    }
}

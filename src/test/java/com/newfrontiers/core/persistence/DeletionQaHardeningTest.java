// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.armory.ArmoryRecords;
import com.newfrontiers.armory.NpcRole;
import com.newfrontiers.construction.WorkerAssignment;
import com.newfrontiers.dailylife.BedReservationRecord;
import com.newfrontiers.dailylife.DailyActivity;
import com.newfrontiers.dailylife.DailyScheduleRecord;
import com.newfrontiers.dailylife.SchedulePhase;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.economy.StockLedger;
import com.newfrontiers.lifecycle.AttackContribution;
import com.newfrontiers.lifecycle.DestructionState;
import com.newfrontiers.lifecycle.SettlementLifecycleService;
import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.logistics.WaypointCategory;
import com.newfrontiers.military.MilitaryMission;
import com.newfrontiers.military.MilitaryMissionStatus;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.railway.RailwayConstructionProject;
import com.newfrontiers.railway.RailwayConstructionStatus;
import com.newfrontiers.railway.RailwayFundingReservation;
import com.newfrontiers.railway.RailwayFundingStatus;
import com.newfrontiers.railway.RailwayRouteDecision;
import com.newfrontiers.railway.RailwayRouteGeometry;
import com.newfrontiers.railway.RailwayRouteStatus;
import com.newfrontiers.railway.RailwaySegment;
import com.newfrontiers.railway.RailwaySegmentKind;
import com.newfrontiers.railway.RailwaySegmentStatus;
import com.newfrontiers.railway.RailwayTariffReservation;
import com.newfrontiers.railway.RailwayTariffService;
import com.newfrontiers.railway.RailwayTariffStatus;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import com.newfrontiers.tradecaravan.TradeCaravanRecords;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class DeletionQaHardeningTest {
    private static final ResourceLocation FACTION = ResourceLocation.parse("newfrontiers:new_world_union");
    private static final UUID PLAYER = UUID.fromString("11111111-1111-1111-1111-111111111111");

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

    private static SettlementRecord settlement(String name) {
        return new SettlementRecord(UUID.randomUUID(), name, "newfrontiers:north_american",
                FACTION.toString(), Level.OVERWORLD, new BlockPos(10, 70, -20), SettlementStage.CAMP, 1, 1L);
    }

    private static void setEconomyBalance(NewFrontiersWorldData data, UUID settlementId, long balance)
            throws Exception {
        data.updateEconomy(new SettlementEconomy(settlementId, new StockLedger(), List.of(), balance,
                List.of()));
    }

    private static NpcRecord npc(UUID settlementId, String name, String profession, NpcLifeState state) {
        return new NpcRecord(UUID.randomUUID(), settlementId, name, "newfrontiers:north_american",
                FACTION.toString(), profession, Level.OVERWORLD, new BlockPos(10, 70, -20), null,
                NpcNeeds.initial(), state, null, 1L);
    }

    // P1-2 deletion accounting completeness ------------------------------------------------

    @Test
    void deletionAccountsTreasuryNpcPursePendingLootLoadoutAndRecoveryGear() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement("AccountingTown");
        data.add(town);
        setEconomyBalance(data, town.id(), 1_000L);
        NpcRecord quartermaster = npc(town.id(), "Quartermaster", "", NpcLifeState.ALIVE);
        data.addNpc(quartermaster);
        data.putNpcPurse(ArmoryRecords.PurseRecord.empty(quartermaster.id()).withTxn(50L, "seed", 1L));
        UUID lootId = UUID.randomUUID();
        BlockPos pos = new BlockPos(4, 5, 6);
        data.putMoneyLoot(new ArmoryRecords.MoneyLootRecord(lootId, quartermaster.id(), Level.OVERWORLD,
                pos, 10L, 7L, ArmoryRecords.MoneyLootRecord.Status.PENDING, null, 1L, 1L));
        data.putLoadout(new ArmoryRecords.LoadoutRecord(quartermaster.id(), town.id(),
                FACTION.toString(), NpcRole.GUARD.name(), new ItemStack(Items.IRON_SWORD),
                List.of(new ItemStack(Items.ARROW, 5)), UUID.randomUUID(),
                ArmoryRecords.LoadoutRecord.STATUS_ISSUED, 1L, "issued"));
        data.putDeathRecovery(new ArmoryRecords.DeathRecoveryRecord(UUID.randomUUID(), quartermaster.id(),
                town.id(), "", "", Level.OVERWORLD, pos,
                ArmoryRecords.DeathRecoveryRecord.Stage.LOOT_CAPTURED, new ItemStack(Items.GOLDEN_SWORD),
                null, null, List.of(new ItemStack(Items.ARROW, 3)), false, null, 1L, 2L, "escrow"));

        data.remove(town.id());

        SettlementDeletionAudit audit = data.settlementDeletionAudit(town.id()).orElseThrow();
        assertEquals(1_060L, audit.currencyForfeited());
        assertEquals(4, audit.cargoStackCountForfeited());
        assertEquals(10L, audit.cargoItemCountForfeited());
        assertTrue(audit.message().contains("forfeit"));
        assertTrue(audit.message().contains("treasury=1000"));
        assertTrue(audit.message().contains("npcPurses=50"));
        assertTrue(audit.message().contains("pendingLoot=10"));
        assertTrue(audit.message().contains("cargo/escrow stacks=4"));
        assertTrue(data.economies().isEmpty());
        assertTrue(data.npcPurses().isEmpty());
        assertTrue(data.moneyLoot().isEmpty());
        assertTrue(data.npcLoadouts().isEmpty());
        assertTrue(data.deathRecoveries().isEmpty());

        int audits = data.settlementDeletionAudits().size();
        int receipts = data.operationReceiptCount();
        assertTrue(data.remove(town.id()).isEmpty());
        assertEquals(audits, data.settlementDeletionAudits().size());
        assertEquals(receipts, data.operationReceiptCount());

        NewFrontiersWorldData reloaded = NewFrontiersWorldData.load(data.save(new CompoundTag(), null), null);
        SettlementDeletionAudit persisted = reloaded.settlementDeletionAudit(town.id()).orElseThrow();
        assertEquals(1_060L, persisted.currencyForfeited());
        assertEquals(4, persisted.cargoStackCountForfeited());
        assertEquals(10L, persisted.cargoItemCountForfeited());
    }

    // P1-3 surviving escort recovery -------------------------------------------------------

    @Test
    void destinationDeletionRecoversSurvivingEscortLoadoutPurseAndRecords() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord source = settlement("EscortSource");
        SettlementRecord destination = settlement("EscortDestination");
        data.add(source);
        data.add(destination);
        setEconomyBalance(data, destination.id(), 0L);
        BlockPos home = new BlockPos(5, 64, 5);
        NpcRecord escort = new NpcRecord(UUID.randomUUID(), source.id(), "CaravanEscort",
                "newfrontiers:north_american", FACTION.toString(),
                "newfrontiers:trade_caravan_escort", Level.OVERWORLD, home, null, NpcNeeds.initial(),
                NpcLifeState.ALIVE, UUID.randomUUID(), 1L);
        data.addNpc(escort);
        data.putLoadout(new ArmoryRecords.LoadoutRecord(escort.id(), source.id(), FACTION.toString(),
                NpcRole.GUARD.name(), new ItemStack(Items.IRON_SWORD),
                List.of(new ItemStack(Items.ARROW, 5)), UUID.randomUUID(),
                ArmoryRecords.LoadoutRecord.STATUS_ISSUED, 5L, "issued"));
        data.putDailySchedule(new DailyScheduleRecord(escort.id(), source.id(), FACTION.toString(),
                DailyScheduleRecord.PROFILE_STANDARD, SchedulePhase.WORK, DailyActivity.WORKING,
                null, null, null, "", null, 1, 5L, DailyScheduleRecord.STATUS_OK));
        data.putBedReservation(new BedReservationRecord(UUID.randomUUID(), escort.id(), source.id(),
                "minecraft:overworld", home, 1, true, 5L));
        data.addWorker(new WorkerAssignment(UUID.randomUUID(), escort.id(), UUID.randomUUID(), "guard",
                WorkerAssignment.Status.ASSIGNED, 5L));
        data.putNpcPurse(ArmoryRecords.PurseRecord.empty(escort.id()).withTxn(25L, "seed", 1L));
        UUID existingRecoveryId = UUID.randomUUID();
        data.putDeathRecovery(new ArmoryRecords.DeathRecoveryRecord(existingRecoveryId, escort.id(),
                destination.id(), FACTION.toString(), FACTION.toString(), Level.OVERWORLD, home,
                ArmoryRecords.DeathRecoveryRecord.Stage.DEATH_DETECTED, ItemStack.EMPTY, null, null,
                List.of(), false, null, 1L, 1L, "existing escort recovery"));
        UUID shipmentId = UUID.randomUUID();
        data.addTradeShipment(new TradeCaravanRecords.TradeShipmentRecord(shipmentId, source.id(),
                destination.id(), FACTION.toString(), FACTION.toString(), "minecraft:overworld",
                List.of(new ItemStack(Items.WHEAT, 4)), List.of(), List.of(), List.of(), 100L, 0L, 0L,
                0L, List.of(), 0, null, List.of(escort.id()),
                TradeCaravanRecords.ShipmentStage.IN_TRANSIT, "test", 0, 0L, 10L, 20L));
        data.putTradeCaravanPurse(TradeCaravanRecords.TradeCaravanPurseRecord.escrow(shipmentId,
                source.id(), destination.id(), 100L, null, 20L));
        long sourceBefore = data.economy(source.id()).orElseThrow().currencyBalance();

        data.remove(destination.id());

        NpcRecord after = data.npc(escort.id()).orElseThrow();
        assertEquals(NpcLifeState.DEAD, after.lifeState());
        assertNull(after.entityUuid());
        assertEquals(source.id(), after.settlementId());
        assertTrue(data.loadout(escort.id()).isEmpty());
        assertTrue(data.dailySchedule(escort.id()).isEmpty());
        assertTrue(data.bedReservations().isEmpty());
        assertTrue(data.workers().isEmpty());
        assertTrue(data.npcPurse(escort.id()).isEmpty());
        assertTrue(data.deathRecovery(existingRecoveryId).isPresent(),
                "existing death recovery for the escort must be preserved");

        ArmoryRecords.DeathRecoveryRecord recovery = data.deathRecoveries().stream()
                .filter(r -> !r.id().equals(existingRecoveryId) && r.npcId().equals(escort.id()))
                .findFirst().orElseThrow();
        assertEquals(ArmoryRecords.DeathRecoveryRecord.Stage.LOOT_CAPTURED, recovery.stage());
        assertEquals(source.id(), recovery.settlementId());
        assertEquals(FACTION.toString(), recovery.originalFaction());
        assertEquals(FACTION.toString(), recovery.controllingFaction());
        assertEquals(Level.OVERWORLD, recovery.dimension());
        assertEquals(home, recovery.deathPos());
        assertEquals("escort recovered from deleted settlement", recovery.message());
        assertFalse(recovery.ammoReleased());
        assertNull(recovery.moneyLootId());
        assertTrue(recovery.pendingWeapon().is(Items.IRON_SWORD));
        assertEquals(1, recovery.pendingWeapon().getCount());
        assertEquals(1, recovery.ammoStacks().size());
        assertTrue(recovery.ammoStacks().getFirst().is(Items.ARROW));
        assertEquals(5, recovery.ammoStacks().getFirst().getCount());

        assertEquals(sourceBefore + 125L, data.economy(source.id()).orElseThrow().currencyBalance());
        SettlementDeletionAudit audit = data.settlementDeletionAudit(destination.id()).orElseThrow();
        assertEquals(100L, audit.currencyRefundedToSurvivingSettlement());
        assertEquals(25L, audit.currencyTransferredToSurvivingSettlement());
        assertTrue(audit.cargoStackCountForfeited() >= 3);
        assertTrue(audit.cargoItemCountForfeited() >= 10);

        NewFrontiersWorldData reloaded = NewFrontiersWorldData.load(data.save(new CompoundTag(), null), null);
        assertEquals(0, reloaded.rejectedCount());
        assertEquals(NpcLifeState.DEAD, reloaded.npc(escort.id()).orElseThrow().lifeState());
        assertTrue(reloaded.deathRecovery(recovery.id()).isPresent());
        assertTrue(reloaded.deathRecovery(existingRecoveryId).isPresent());
        assertEquals(sourceBefore + 125L, reloaded.economy(source.id()).orElseThrow().currencyBalance());
        assertTrue(reloaded.loadout(escort.id()).isEmpty());
        assertTrue(reloaded.npcPurse(escort.id()).isEmpty());
    }

    // P1-4 surviving ledger reservations released ------------------------------------------

    @Test
    void deletionReleasesSurvivingLedgerReservationsForRemovedProjectAndMission() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord survivor = settlement("LedgerSurvivor");
        SettlementRecord deleted = settlement("LedgerDeleted");
        data.add(survivor);
        data.add(deleted);
        ItemResource iron = ItemResource.parse("minecraft:iron_ingot");
        SettlementEconomy economy = data.ensureEconomy(survivor.id());
        economy.ledger().add(iron, 100L);
        economy.ledger().reserve(iron, 10L);
        economy.ledger().reserve(iron, 5L);
        data.updateEconomy(economy);
        assertEquals(15L, data.economy(survivor.id()).orElseThrow().ledger().reserved(iron));

        Waypoint w1 = new Waypoint(UUID.randomUUID(), "B1", Level.OVERWORLD, new BlockPos(1, 64, 1),
                deleted.id(), WaypointCategory.STORAGE, true, 1L, 1L, "");
        Waypoint w2 = new Waypoint(UUID.randomUUID(), "B2", Level.OVERWORLD, new BlockPos(5, 64, 1),
                deleted.id(), WaypointCategory.PRODUCTION, true, 1L, 1L, "");
        data.addWaypoint(w1);
        data.addWaypoint(w2);
        RailwayRouteDecision decision = new RailwayRouteDecision(UUID.randomUUID(), w1.id(), w2.id(),
                Level.OVERWORLD, w1.position(), w2.position(), List.of(), "", Map.of(), 1, 1L,
                RailwayRouteStatus.APPROVED, "test");
        data.addRailwayRouteDecision(decision);
        RailwaySegment segment = new RailwaySegment(UUID.randomUUID(), decision.id(), w1.id(), w2.id(),
                Level.OVERWORLD, RailwaySegmentKind.TRACK, RailwaySegmentStatus.PLANNED,
                List.of(w1.position(), w2.position()), 4, 0, 0, 0, 1L, 1L, "test");
        data.addRailwaySegment(segment);
        UUID projectId = UUID.randomUUID();
        data.addRailwayConstructionProject(new RailwayConstructionProject(projectId, segment.id(),
                survivor.id(), decision.id(), RailwayConstructionStatus.WAITING_FOR_FUNDING, null, 0, 0,
                2, null, Map.of(iron, 10L), RailwayRouteGeometry.empty(segment.id()), -1, "", 1L, 1L,
                0L, "test"));
        UUID reservationId = UUID.randomUUID();
        data.addRailwayFundingReservation(new RailwayFundingReservation(reservationId, projectId,
                survivor.id(), Map.of(iron, 10L), Map.of(), RailwayFundingStatus.RESERVED, 1L, 1L,
                "reserved"));
        UUID missionId = UUID.randomUUID();
        data.addMilitaryMission(new MilitaryMission(missionId, UUID.randomUUID(), survivor.id(),
                "DEFENSE", Level.OVERWORLD, new BlockPos(0, 64, 0), 16, deleted.id(),
                Map.of(iron, 5L), true, false, MilitaryMissionStatus.READY, List.of(), 0, 0, 0, 0,
                1L, 1L, 0L, 0L, "ready"));

        data.remove(deleted.id());

        SettlementEconomy survivorEconomy = data.economy(survivor.id()).orElseThrow();
        assertEquals(100L, survivorEconomy.ledger().balance(iron));
        assertEquals(0L, survivorEconomy.ledger().reserved(iron));
        assertTrue(data.railwayFundingReservation(reservationId).isEmpty());
        assertTrue(data.railwayConstructionProject(projectId).isEmpty());
        assertTrue(data.militaryMission(missionId).isEmpty());
    }

    // P1-5 destruction releases payee tariff reservations ----------------------------------

    @Test
    void destructionReleasesOpenTariffReservationWhereDestroyedSettlementIsPayee() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord payer = settlement("TariffPayer");
        SettlementRecord payee = settlement("TariffPayee");
        data.add(payer);
        data.add(payee);
        NpcRecord dead = npc(payee.id(), "DeadResident", "", NpcLifeState.DEAD);
        data.addNpc(dead);
        data.addAttackContribution(new AttackContribution(payee.id(), dead.id(), PLAYER, "",
                "player_attack", 1L));
        UUID reservationId = UUID.randomUUID();
        data.addRailwayTariffReservation(new RailwayTariffReservation(reservationId, UUID.randomUUID(),
                UUID.randomUUID(), payer.id(), payee.id(), 10, 2, 100L, 0L,
                RailwayTariffStatus.RESERVED, 1L, 1L, "open payee reservation"));
        SettlementLifecycleService service = new SettlementLifecycleService(data, null, null);
        long supplyBefore = service.totalCurrencySupply();
        var result = service.reconcile(payee.id());
        assertNotNull(result.transactionId());
        service.advanceTransaction(result.transactionId(), 16);
        assertEquals(DestructionState.COMPLETED,
                data.destructionTransaction(result.transactionId()).orElseThrow().state());
        RailwayTariffReservation released = data.railwayTariffReservation(reservationId).orElseThrow();
        assertEquals(RailwayTariffStatus.RELEASED, released.status());
        assertTrue(released.message().contains("destroyed"));
        long payerBefore = data.economy(payer.id()).orElseThrow().currencyBalance();
        long payeeAfter = data.economy(payee.id()).orElseThrow().currencyBalance();
        assertEquals(0L, payeeAfter);

        RailwayTariffReservation settled = new RailwayTariffService(data).settle(reservationId, 2, 99L);
        assertEquals(RailwayTariffStatus.RELEASED, settled.status());
        assertEquals(payerBefore, data.economy(payer.id()).orElseThrow().currencyBalance());
        assertEquals(0L, data.economy(payee.id()).orElseThrow().currencyBalance());
        assertEquals(supplyBefore, service.totalCurrencySupply());
    }
}

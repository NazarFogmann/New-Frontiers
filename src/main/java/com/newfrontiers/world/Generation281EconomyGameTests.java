// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.world;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.armory.ArmoryRecords;
import com.newfrontiers.armory.ArmoryService;
import com.newfrontiers.armory.NpcRole;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.diplomacy.ConflictStatus;
import com.newfrontiers.diplomacy.ConflictType;
import com.newfrontiers.diplomacy.DiplomaticConflict;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.economy.WalletService;
import com.newfrontiers.market.FinishedItemCatalog;
import com.newfrontiers.market.FinishedPurchase;
import com.newfrontiers.market.InMemoryItemContainer;
import com.newfrontiers.market.MarketService;
import com.newfrontiers.npc.NpcEntity;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.npc.NpcRegistry;
import com.newfrontiers.npc.NpcService;
import com.newfrontiers.railway.RailwayTariffReservation;
import com.newfrontiers.railway.RailwayTariffService;
import com.newfrontiers.railway.RailwayTariffStatus;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import com.newfrontiers.settlement.SettlementStage;
import com.newfrontiers.tradecaravan.TradeCaravanEntity;
import com.newfrontiers.tradecaravan.TradeCaravanRecords;
import com.newfrontiers.tradecaravan.TradeCaravanRegistry;
import com.newfrontiers.tradecaravan.TradeCaravanService;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Generation 2.8.1 GameTests for reservation-aware spending and armory caravan targeting. */
@GameTestHolder(NewFrontiers.MODID)
@PrefixGameTestTemplate(false)
public final class Generation281EconomyGameTests {
    private static final ResourceLocation BLOC_UNION = ResourceLocation.parse("newfrontiers:new_world_union");
    private static final ResourceLocation BLOC_PACT = ResourceLocation.parse("newfrontiers:eastern_pact");
    private static final ResourceLocation SHELL = ResourceLocation.parse("superbwarfare:small_shell_ap");

    private Generation281EconomyGameTests() {
    }

    private static UUID town(NewFrontiersWorldData data, String name, String culture, String bloc,
            ServerLevel level, BlockPos center) throws Exception {
        UUID id = UUID.randomUUID();
        data.add(new SettlementRecord(id, name, culture, bloc, level.dimension(), center,
                SettlementStage.CAMP, 1, 0L));
        data.ensureEconomy(id);
        return id;
    }

    @GameTest(template = "gametest_large_empty", timeoutTicks = 100, required = true)
    public static void openTariffReservationBlocksArmoryPurseWalletAndMarketUntilReleased(
            GameTestHelper helper) throws Exception {
        NewFrontiersWorldData data = SettlementService.current().orElseThrow().worldData();
        NpcService npcService = NpcService.current().orElseThrow();
        ArmoryService armory = ArmoryService.current().orElseThrow();
        ServerLevel level = helper.getLevel();
        BlockPos center = helper.absolutePos(new BlockPos(4, 2, 4));
        List<UUID> settlements = new ArrayList<>();
        List<UUID> npcs = new ArrayList<>();
        try {
            UUID town = town(data, "GT_ReserveTown", "newfrontiers:north_american",
                    BLOC_UNION.toString(), level, center);
            settlements.add(town);
            NpcRecord npc = npcService.create(town, "GT_ReserveNpc", level, center, 1L);
            npcs.add(npc.id());
            SettlementEconomy economy = data.ensureEconomy(town);
            RailwayTariffReservation reservation = new RailwayTariffReservation(UUID.randomUUID(),
                    UUID.randomUUID(), UUID.randomUUID(), town, town, 10, 1,
                    economy.currencyBalance() - 10L, 0L, RailwayTariffStatus.RESERVED, 1L, 1L,
                    "gametest reservation");
            data.addRailwayTariffReservation(reservation);
            if (data.availableCurrency(town) != 10L) {
                helper.fail("reservation available currency mismatch: " + data.availableCurrency(town));
                return;
            }
            boolean blockedPurse = false;
            try {
                armory.fundPurse(town, npc.id(), 20L, "gt-reserved", 2L);
            } catch (SettlementDataException expected) {
                blockedPurse = true;
            }
            if (!blockedPurse || data.npcPurse(npc.id()).map(p -> p.balance()).orElse(0L) != 0L) {
                helper.fail("reservation did not block armory fundPurse");
                return;
            }
            WalletService wallets = new WalletService(data);
            boolean blockedWithdrawal = false;
            try {
                wallets.transferSettlementToPlayer(town, UUID.randomUUID(), 20L, "gt-withdraw", 3L, true);
            } catch (SettlementDataException expected) {
                blockedWithdrawal = true;
            }
            if (!blockedWithdrawal) {
                helper.fail("reservation did not block wallet withdrawal");
                return;
            }
            MarketService market = new MarketService(data, FinishedItemCatalog.defaultCatalog(), wallets,
                    level.getServer(), null).withClock(() -> 4L);
            InMemoryItemContainer destination = new InMemoryItemContainer(64);
            FinishedPurchase purchase = new FinishedPurchase(UUID.randomUUID(), town, SHELL, 1, 24L, 24L,
                    center, false, FinishedPurchase.PurchaseStatus.PENDING, 4L, 4L, "gt market");
            boolean blockedPurchase = false;
            try {
                market.completePurchase(purchase, destination, 4L);
            } catch (SettlementDataException expected) {
                blockedPurchase = true;
            }
            if (!blockedPurchase || destination.count(SHELL) != 0) {
                helper.fail("reservation did not block market purchase");
                return;
            }
            armory.fundPurse(town, npc.id(), 5L, "gt-within", 5L);
            if (data.npcPurse(npc.id()).orElseThrow().balance() != 5L) {
                helper.fail("fundPurse within available failed");
                return;
            }
            new RailwayTariffService(data).release(reservation.id(), 6L, "gametest release");
            armory.fundPurse(town, npc.id(), 100L, "gt-after-release", 7L);
            if (data.npcPurse(npc.id()).orElseThrow().balance() != 105L) {
                helper.fail("fundPurse after release failed");
                return;
            }
            helper.succeed();
        } finally {
            for (UUID npcId : npcs) {
                try {
                    npcService.delete(npcId, level.getServer());
                } catch (Exception ignored) {
                }
            }
            for (UUID settlementId : settlements) {
                try {
                    data.remove(settlementId);
                } catch (Exception ignored) {
                }
            }
        }
    }

    @GameTest(template = "gametest_large_empty", timeoutTicks = 200, required = true)
    public static void armedHostileNpcRetainsHostileCaravanTargetAndDropsOwnCaravan(GameTestHelper helper)
            throws Exception {
        NewFrontiersWorldData data = SettlementService.current().orElseThrow().worldData();
        NpcService npcService = NpcService.current().orElseThrow();
        ArmoryService armory = ArmoryService.current().orElseThrow();
        TradeCaravanService trade = TradeCaravanService.current().orElseThrow();
        ServerLevel level = helper.getLevel();
        BlockPos center = helper.absolutePos(new BlockPos(4, 2, 4));
        List<UUID> settlementIds = new ArrayList<>();
        List<UUID> npcIds = new ArrayList<>();
        UUID conflictId = null;
        UUID hostileShipmentId = null;
        UUID ownShipmentId = null;
        List<TradeCaravanEntity> caravans = new ArrayList<>();
        try {
            UUID ownTown = town(data, "GT_EconOwn", "newfrontiers:north_american", BLOC_UNION.toString(),
                    level, center);
            UUID hostileTown = town(data, "GT_EconHostile", "newfrontiers:chinese", BLOC_PACT.toString(),
                    level, center.offset(10, 0, 0));
            settlementIds.add(ownTown);
            settlementIds.add(hostileTown);
            DiplomaticConflict conflict = new DiplomaticConflict(UUID.randomUUID(),
                    ConflictType.DIPLOMATIC_TENSION, ConflictStatus.ACTIVE, BLOC_UNION,
                    Set.of(BLOC_UNION, BLOC_PACT), 1L, 1L, 0L, "gametest economy conflict");
            data.addConflict(conflict);
            conflictId = conflict.id();

            NpcRecord npc = npcService.create(ownTown, "GT_EconGuard", level, center, 1L);
            npcIds.add(npc.id());
            if (!npcService.spawn(level.getServer(), npc.id()).success()) {
                helper.fail("could not spawn econ guard");
                return;
            }
            NpcEntity npcEntity = (NpcEntity) level.getEntity(data.npc(npc.id()).orElseThrow().entityUuid());
            if (npcEntity == null) {
                helper.fail("econ guard entity missing");
                return;
            }
            ArmoryRecords.LoadoutRecord loadout = new ArmoryRecords.LoadoutRecord(npc.id(), ownTown,
                    BLOC_UNION.toString(), NpcRole.GUARD.name(), new ItemStack(Items.IRON_SWORD),
                    List.of(), UUID.randomUUID(), ArmoryRecords.LoadoutRecord.STATUS_ISSUED, 1L,
                    "gametest guard sword");
            data.putLoadout(loadout);
            armory.hydrateEntity(npcEntity, loadout);

            TradeCaravanEntity hostileCaravan = spawnCaravan(level, null, UUID.randomUUID(), hostileTown,
                    ownTown, BLOC_PACT.toString(), BLOC_UNION.toString(),
                    center.offset(20, 0, 0));
            TradeCaravanRecords.TradeShipmentRecord hostileShipment = new TradeCaravanRecords.TradeShipmentRecord(
                    hostileCaravan.shipmentId(), hostileTown, ownTown, BLOC_PACT.toString(),
                    BLOC_UNION.toString(), level.dimension().location().toString(),
                    List.of(new ItemStack(Items.WHEAT, 1)), List.of(), List.of(), List.of(), 0L, 0L, 0L, 0L,
                    List.of(), 0, hostileCaravan.getUUID(), List.of(),
                    TradeCaravanRecords.ShipmentStage.IN_TRANSIT, "hostile", 0, 0L, 1L, 1L);
            data.addTradeShipment(hostileShipment);
            hostileShipmentId = hostileShipment.id();
            caravans.add(hostileCaravan);
            if (!trade.isHostileToCaravan(npcEntity, hostileCaravan)) {
                helper.fail("hostile caravan was not classified hostile to guard");
                return;
            }
            com.newfrontiers.warfare.FactionCombatRuntime.start(data);
            com.newfrontiers.warfare.FactionCombatService combat =
                    new com.newfrontiers.warfare.FactionCombatService(data, level.getServer(), null)
                            .withClock(() -> 10L);
            npcEntity.setTarget(hostileCaravan);
            combat.processOnce();
            if (npcEntity.getTarget() != hostileCaravan) {
                helper.fail("faction combat tick dropped a valid hostile caravan target");
                return;
            }
            npcEntity.setArmoryScanCooldown(0);
            npcEntity.setArmoryFireCooldown(0);
            armory.onNpcTick(npcEntity);
            if (npcEntity.getTarget() != hostileCaravan) {
                helper.fail("armed hostile NPC dropped a valid hostile caravan target");
                return;
            }

            // Own-bloc caravan is never a valid target; armory tick clears it.
            data.updateTradeShipment(hostileShipment.withLifecycle(
                    TradeCaravanRecords.ShipmentStage.DELIVERED, "gametest done", 2L));
            TradeCaravanEntity ownCaravan = spawnCaravan(level, null, UUID.randomUUID(), ownTown, hostileTown,
                    BLOC_UNION.toString(), BLOC_PACT.toString(), center.offset(4, 0, 8));
            TradeCaravanRecords.TradeShipmentRecord ownShipment = new TradeCaravanRecords.TradeShipmentRecord(
                    ownCaravan.shipmentId(), ownTown, hostileTown, BLOC_UNION.toString(),
                    BLOC_PACT.toString(), level.dimension().location().toString(),
                    List.of(new ItemStack(Items.WHEAT, 1)), List.of(), List.of(), List.of(), 0L, 0L, 0L, 0L,
                    List.of(), 0, ownCaravan.getUUID(), List.of(),
                    TradeCaravanRecords.ShipmentStage.IN_TRANSIT, "own", 0, 0L, 1L, 1L);
            data.addTradeShipment(ownShipment);
            ownShipmentId = ownShipment.id();
            caravans.add(ownCaravan);
            if (trade.isHostileToCaravan(npcEntity, ownCaravan)) {
                helper.fail("own-bloc caravan was classified hostile");
                return;
            }
            npcEntity.setTarget(ownCaravan);
            npcEntity.setArmoryScanCooldown(0);
            armory.onNpcTick(npcEntity);
            if (npcEntity.getTarget() != null) {
                helper.fail("armory tick kept own-bloc caravan as target");
                return;
            }
            npcEntity.setTarget(ownCaravan);
            combat.processOnce();
            if (npcEntity.getTarget() != null) {
                helper.fail("faction combat tick kept own-bloc caravan as target");
                return;
            }
            helper.succeed();
        } finally {
            try {
                for (TradeCaravanEntity caravan : caravans) {
                    if (caravan != null && caravan.isAlive()) caravan.discard();
                }
                if (hostileShipmentId != null) data.removeTradeShipment(hostileShipmentId);
                if (ownShipmentId != null) data.removeTradeShipment(ownShipmentId);
                if (conflictId != null) {
                    data.conflict(conflictId).ifPresent(conflict -> {
                        try {
                            if (conflict.status() == ConflictStatus.ACTIVE) {
                                data.updateConflict(conflict.withStatus(ConflictStatus.RESOLVED, 3L,
                                        "gametest cleanup"));
                            }
                        } catch (Exception ignored) {
                        }
                    });
                }
                for (UUID npcId : npcIds) {
                    try {
                        npcService.delete(npcId, level.getServer());
                    } catch (Exception ignored) {
                    }
                }
                for (UUID settlementId : settlementIds) {
                    try {
                        data.remove(settlementId);
                    } catch (Exception ignored) {
                    }
                }
            } catch (Exception ignored) {
            }
        }
    }

    @GameTest(template = "gametest_large_empty", timeoutTicks = 100, required = true)
    public static void persistedDebitedProcurementRefundsWithoutReceiptAndCompletesWithReceipt(
            GameTestHelper helper) throws Exception {
        NewFrontiersWorldData data = SettlementService.current().orElseThrow().worldData();
        ArmoryService armory = ArmoryService.current().orElseThrow();
        ServerLevel level = helper.getLevel();
        BlockPos rel = new BlockPos(2, 2, 2);
        helper.setBlock(rel, net.minecraft.world.level.block.Blocks.CHEST);
        BlockPos chestAbs = helper.absolutePos(rel);
        UUID townId = null;
        List<UUID> procurementIds = new ArrayList<>();
        List<UUID> settlements = new ArrayList<>();
        try {
            townId = town(data, "GT_ProcureTown", "newfrontiers:north_american",
                    "newfrontiers:gt_economy_procure_faction", level, chestAbs);
            settlements.add(townId);
            data.putCentralWarehouse(new com.newfrontiers.construction.CentralWarehouse(townId,
                    ResourceLocation.parse("newfrontiers:gen_shared_port_warehouse"), null,
                    level.dimension(), chestAbs, List.of(chestAbs),
                    com.newfrontiers.construction.CentralWarehouse.Status.ACTIVE, "gametest", 1L));
            var glock = ResourceLocation.parse("superbwarfare:glock_17");
            long unit = com.newfrontiers.armory.ArmoryCatalog.defaultCatalog().require(glock).unitPrice();

            UUID legacyId = UUID.randomUUID();
            procurementIds.add(legacyId);
            long legacyCost = unit;
            SettlementEconomy legacyEconomy = data.ensureEconomy(townId);
            data.updateEconomy(legacyEconomy.withCurrency(new com.newfrontiers.economy.CurrencyTransaction(
                    UUID.randomUUID(), townId, -legacyCost, "legacy debit",
                    "armory-procurement:" + legacyId + ":debit", 1L,
                    legacyEconomy.currencyBalance() - legacyCost)));
            data.putArmoryProcurement(new ArmoryRecords.ProcurementRecord(legacyId, townId, glock, 1, unit,
                    legacyCost, chestAbs, true, ArmoryRecords.ProcurementRecord.Status.PENDING, 1L, 1L,
                    "legacy debited pending without receipt"));
            long balanceAfterLegacyDebit = data.ensureEconomy(townId).currencyBalance();
            armory.reconcileAll();
            ArmoryRecords.ProcurementRecord legacy = data.armoryProcurement(legacyId).orElseThrow();
            if (legacy.status() != ArmoryRecords.ProcurementRecord.Status.REFUNDED
                    || data.ensureEconomy(townId).currencyBalance() != balanceAfterLegacyDebit + legacyCost) {
                helper.fail("legacy debited pending without delivery receipt was not refunded: "
                        + legacy.status());
                return;
            }

            UUID receiptId = UUID.randomUUID();
            procurementIds.add(receiptId);
            SettlementEconomy economy = data.ensureEconomy(townId);
            data.updateEconomy(economy.withCurrency(new com.newfrontiers.economy.CurrencyTransaction(
                    UUID.randomUUID(), townId, -unit, "debit with receipt",
                    "armory-procurement:" + receiptId + ":debit", 2L,
                    economy.currencyBalance() - unit)));
            data.putArmoryProcurement(new ArmoryRecords.ProcurementRecord(receiptId, townId, glock, 1, unit,
                    unit, chestAbs, true, ArmoryRecords.ProcurementRecord.Status.PENDING, 2L, 2L,
                    "debited pending with delivered receipt"));
            data.recordOperationApplied("armory-procurement:" + receiptId + ":delivered",
                    "armory-procurement", 2L);
            long balanceAfterReceiptDebit = data.ensureEconomy(townId).currencyBalance();
            armory.reconcileAll();
            ArmoryRecords.ProcurementRecord completed = data.armoryProcurement(receiptId).orElseThrow();
            if (completed.status() != ArmoryRecords.ProcurementRecord.Status.COMPLETED
                    || data.ensureEconomy(townId).currencyBalance() != balanceAfterReceiptDebit
                    || data.ensureEconomy(townId).currencyBalance() != balanceAfterLegacyDebit) {
                helper.fail("debited pending with delivery receipt did not complete without reinsert/refund: "
                        + completed.status());
                return;
            }
            helper.succeed();
        } finally {
            for (UUID id : procurementIds) {
                try {
                    data.removeArmoryProcurement(id);
                } catch (Exception ignored) {
                }
            }
            for (UUID id : settlements) {
                try {
                    data.removeCentralWarehouse(id);
                    data.remove(id);
                } catch (Exception ignored) {
                }
            }
        }
    }

    private static TradeCaravanEntity spawnCaravan(ServerLevel level, UUID ignored, UUID shipmentId,
            UUID source, UUID destination, String sourceFaction, String destinationFaction, BlockPos pos)
            throws Exception {
        TradeCaravanEntity caravan = TradeCaravanRegistry.CARAVAN.get().create(level);
        if (caravan == null) throw new IllegalStateException("could not create caravan entity");
        caravan.setUUID(UUID.nameUUIDFromBytes(("gametest-caravan:" + shipmentId)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        caravan.configure(shipmentId, sourceFaction, "Source", "Destination", List.of(), 0);
        caravan.setCargoStacks(List.of(new ItemStack(Items.WHEAT, 1)));
        caravan.moveTo(pos.getX() + 0.5D, pos.getY(), pos.getZ() + 0.5D, 0.0F, 0.0F);
        if (!level.addFreshEntity(caravan)) throw new IllegalStateException("could not add caravan entity");
        return caravan;
    }
}

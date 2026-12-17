// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.world;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.armory.ArmoryRecords;
import com.newfrontiers.armory.NpcRole;
import com.newfrontiers.construction.WorkerAssignment;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.dailylife.BedReservationRecord;
import com.newfrontiers.dailylife.DailyActivity;
import com.newfrontiers.dailylife.DailyScheduleRecord;
import com.newfrontiers.dailylife.SchedulePhase;
import com.newfrontiers.diplomacy.ConflictStatus;
import com.newfrontiers.diplomacy.ConflictType;
import com.newfrontiers.diplomacy.DiplomaticConflict;
import com.newfrontiers.npc.NpcEntity;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.npc.NpcRegistry;
import com.newfrontiers.npc.NpcService;
import com.newfrontiers.settlement.SettlementService;
import com.newfrontiers.settlement.SettlementStage;
import com.newfrontiers.tradecaravan.TradeCaravanEntity;
import com.newfrontiers.tradecaravan.TradeCaravanHostileTargetGoal;
import com.newfrontiers.tradecaravan.TradeCaravanRecords;
import com.newfrontiers.tradecaravan.TradeCaravanRegistry;
import com.newfrontiers.tradecaravan.TradeCaravanService;
import com.newfrontiers.warfare.FactionCombatRuntime;
import com.newfrontiers.warfare.FactionCombatService;
import com.newfrontiers.warfare.NpcFactionTargetGoal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Generation 2.8.1 GameTests for combat target validation, escort residency and cleanup. */
@GameTestHolder(NewFrontiers.MODID)
@PrefixGameTestTemplate(false)
public final class Generation281NpcCombatGameTests {
    private static final ResourceLocation BLOC_UNION = ResourceLocation.parse("newfrontiers:new_world_union");
    private static final ResourceLocation BLOC_PACT = ResourceLocation.parse("newfrontiers:eastern_pact");

    private Generation281NpcCombatGameTests() {
    }

    private static UUID town(NewFrontiersWorldData data, String name, String culture, String bloc,
            ServerLevel level, BlockPos center) throws Exception {
        UUID id = UUID.randomUUID();
        data.add(new com.newfrontiers.settlement.SettlementRecord(id, name, culture, bloc,
                level.dimension(), center, SettlementStage.CAMP, 1, 0L));
        return id;
    }

    @GameTest(template = "gametest_large_empty", timeoutTicks = 200, required = true)
    public static void factionTargetValidationPreservesValidTargetsAndClearsInvalid(GameTestHelper helper)
            throws Exception {
        NewFrontiersWorldData data = SettlementService.current().orElseThrow().worldData();
        NpcService npcService = NpcService.current().orElseThrow();
        TradeCaravanService trade = TradeCaravanService.current().orElseThrow();
        ServerLevel level = helper.getLevel();
        BlockPos center = helper.absolutePos(new BlockPos(4, 2, 4));
        List<UUID> settlementIds = new ArrayList<>();
        List<UUID> npcIds = new ArrayList<>();
        UUID conflictId = null;
        UUID shipmentId = null;
        Zombie zombie = null;
        Cow cow = null;
        TradeCaravanEntity caravan = null;
        try {
            UUID ownTown = town(data, "GT_CombatOwn", "newfrontiers:north_american",
                    BLOC_UNION.toString(), level, center);
            UUID hostileTown = town(data, "GT_CombatHostile", "newfrontiers:chinese",
                    BLOC_PACT.toString(), level, center.offset(8, 0, 0));
            settlementIds.add(ownTown);
            settlementIds.add(hostileTown);
            DiplomaticConflict conflict = new DiplomaticConflict(UUID.randomUUID(),
                    ConflictType.DIPLOMATIC_TENSION, ConflictStatus.ACTIVE, BLOC_UNION,
                    Set.of(BLOC_UNION, BLOC_PACT), 1L, 1L, 0L, "gametest war");
            data.addConflict(conflict);
            conflictId = conflict.id();

            NpcRecord own = npcService.create(ownTown, "GT_OwnGuard", level, center, 1L);
            NpcRecord hostile = npcService.create(hostileTown, "GT_HostileGuard", level,
                    center.offset(8, 0, 0), 1L);
            NpcRecord friendly = npcService.create(ownTown, "GT_Friendly", level, center, 1L);
            npcIds.add(own.id());
            npcIds.add(hostile.id());
            npcIds.add(friendly.id());
            if (!npcService.spawn(level.getServer(), own.id()).success()
                    || !npcService.spawn(level.getServer(), hostile.id()).success()) {
                helper.fail("could not spawn combat GameTest NPCs");
                return;
            }
            NpcEntity ownEntity = (NpcEntity) level.getEntity(
                    data.npc(own.id()).orElseThrow().entityUuid());
            NpcEntity hostileEntity = (NpcEntity) level.getEntity(
                    data.npc(hostile.id()).orElseThrow().entityUuid());
            NpcEntity friendlyEntity = NpcRegistry.NPC.get().create(level);
            NpcEntity deferredEntity = NpcRegistry.NPC.get().create(level);
            if (ownEntity == null || hostileEntity == null || friendlyEntity == null
                    || deferredEntity == null) {
                helper.fail("could not create real NPC entities");
                return;
            }
            friendlyEntity.setNpcId(friendly.id());
            deferredEntity.setNpcId(hostile.id());

            FactionCombatRuntime.start(data);
            FactionCombatService combat = new FactionCombatService(data, level.getServer(), null)
                    .withClock(() -> 10L);

            // Valid hostile NPC target is preserved.
            ownEntity.setTarget(hostileEntity);
            combat.processOnce();
            if (ownEntity.getTarget() != hostileEntity) {
                helper.fail("valid hostile NPC target was cleared by loaded-target validation");
                return;
            }

            // Friendly NPC target is cleared by central validation.
            ownEntity.setTarget(friendlyEntity);
            combat.processOnce();
            if (ownEntity.getTarget() != null) {
                helper.fail("friendly NPC target was not cleared");
                return;
            }

            // Hostile mob target is preserved by validation and non-NPC goals.
            zombie = EntityType.ZOMBIE.create(level);
            if (zombie == null) {
                helper.fail("could not create test zombie");
                return;
            }
            zombie.moveTo(center.getX() + 0.5D, center.getY(), center.getZ() + 0.5D, 0.0F, 0.0F);
            level.addFreshEntity(zombie);
            ownEntity.setTarget(zombie);
            combat.processOnce();
            if (ownEntity.getTarget() != zombie) {
                helper.fail("hostile mob target was cleared by validation");
                return;
            }
            NpcFactionTargetGoal factionGoal = new NpcFactionTargetGoal(ownEntity);
            if (factionGoal.canUse() || ownEntity.getTarget() != zombie) {
                helper.fail("faction target goal cleared or overrode a hostile mob target");
                return;
            }
            if (factionGoal.canContinueToUse()) {
                helper.fail("faction target goal continued a non-NPC target");
                return;
            }
            factionGoal.stop();
            if (ownEntity.getTarget() != zombie) {
                helper.fail("faction target goal stop cleared a mob target");
                return;
            }
            TradeCaravanHostileTargetGoal caravanGoal = new TradeCaravanHostileTargetGoal(ownEntity);
            if (caravanGoal.canUse() || ownEntity.getTarget() != zombie) {
                helper.fail("caravan goal cleared or overrode a valid non-caravan target");
                return;
            }
            caravanGoal.stop();
            if (ownEntity.getTarget() != zombie) {
                helper.fail("caravan goal stop cleared a mob target");
                return;
            }

            // Non-hostile mob target is invalid and cleared.
            cow = EntityType.COW.create(level);
            if (cow == null) {
                helper.fail("could not create test cow");
                return;
            }
            cow.moveTo(center.getX() + 1.5D, center.getY(), center.getZ() + 0.5D, 0.0F, 0.0F);
            level.addFreshEntity(cow);
            ownEntity.setTarget(cow);
            combat.processOnce();
            if (ownEntity.getTarget() != null) {
                helper.fail("non-hostile mob target was not cleared");
                return;
            }

            // Living player target is preserved and not cleared by either goal.
            Player fakePlayer = FakePlayerFactory.getMinecraft(level);
            ownEntity.setTarget(fakePlayer);
            combat.processOnce();
            if (ownEntity.getTarget() != fakePlayer) {
                helper.fail("living player target was cleared by validation");
                return;
            }
            if (new NpcFactionTargetGoal(ownEntity).canUse()
                    || new TradeCaravanHostileTargetGoal(ownEntity).canUse()
                    || ownEntity.getTarget() != fakePlayer) {
                helper.fail("target goals cleared or overrode a player target");
                return;
            }

            // Dead/removed target is cleared.
            zombie.setHealth(0.0F);
            ownEntity.setTarget(zombie);
            combat.processOnce();
            if (ownEntity.getTarget() != null) {
                helper.fail("dead target was not cleared");
                return;
            }

            // Deferred/unloaded hostile NPC target reference remains valid without being cleared.
            ownEntity.setTarget(deferredEntity);
            if (!FactionCombatRuntime.isValidCombatTarget(ownEntity, deferredEntity)) {
                helper.fail("deferred hostile NPC target was classified invalid");
                return;
            }
            combat.processOnce();
            if (ownEntity.getTarget() != deferredEntity) {
                helper.fail("deferred hostile NPC target was cleared");
                return;
            }

            // Physical hostile caravan target via active hostile shipment is preserved.
            UUID caravanId = UUID.randomUUID();
            TradeCaravanEntity physicalCaravan = TradeCaravanRegistry.CARAVAN.get().create(level);
            if (physicalCaravan == null) {
                helper.fail("could not create physical caravan entity");
                return;
            }
            caravan = physicalCaravan;
            caravan.setUUID(caravanId);
            TradeCaravanRecords.TradeShipmentRecord shipment = new TradeCaravanRecords.TradeShipmentRecord(
                    UUID.randomUUID(), hostileTown, ownTown, BLOC_PACT.toString(), BLOC_UNION.toString(),
                    level.dimension().location().toString(), List.of(new ItemStack(Items.WHEAT, 1)),
                    List.of(), List.of(), List.of(), 0L, 0L, 0L, 0L, List.of(), 0, caravanId,
                    List.of(), TradeCaravanRecords.ShipmentStage.IN_TRANSIT, "gametest hostile caravan",
                    0, 0L, 1L, 1L);
            shipmentId = shipment.id();
            caravan.configure(shipment.id(), BLOC_PACT.toString(), "HostileCaravan", "OwnTown",
                    List.of(), 0);
            caravan.setHealth(20.0F);
            caravan.moveTo(center.getX() + 2.5D, center.getY(), center.getZ() + 0.5D, 0.0F, 0.0F);
            data.addTradeShipment(shipment);
            level.addFreshEntity(caravan);
            ownEntity.setTarget(caravan);
            if (!trade.isHostileToCaravan(ownEntity, caravan)
                    || !FactionCombatRuntime.isValidCombatTarget(ownEntity, caravan)) {
                helper.fail("active hostile physical caravan was not classified as valid target");
                return;
            }
            combat.processOnce();
            if (ownEntity.getTarget() != caravan) {
                helper.fail("valid hostile caravan target was cleared by validation");
                return;
            }
            TradeCaravanHostileTargetGoal hostileCaravanGoal = new TradeCaravanHostileTargetGoal(ownEntity);
            if (hostileCaravanGoal.canUse() || !hostileCaravanGoal.canContinueToUse()
                    || ownEntity.getTarget() != caravan) {
                helper.fail("hostile caravan goal did not keep valid hostile caravan target");
                return;
            }

            // Terminal shipment makes the caravan target invalid; validation clears it.
            data.updateTradeShipment(shipment.withLifecycle(TradeCaravanRecords.ShipmentStage.DELIVERED,
                    "gametest delivered", 2L));
            combat.processOnce();
            if (ownEntity.getTarget() != null) {
                helper.fail("non-hostile/terminal caravan target was not cleared");
                return;
            }
            helper.succeed();
        } finally {
            try {
                if (caravan != null && caravan.isAlive()) caravan.discard();
                if (shipmentId != null) data.removeTradeShipment(shipmentId);
                if (zombie != null && zombie.isAlive()) zombie.discard();
                if (cow != null && cow.isAlive()) cow.discard();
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
    public static void temporaryEscortCreationExcludesPopulationAndDeleteCleansLinkedRecords(
            GameTestHelper helper) throws Exception {
        NewFrontiersWorldData data = SettlementService.current().orElseThrow().worldData();
        NpcService npcService = NpcService.current().orElseThrow();
        ServerLevel level = helper.getLevel();
        BlockPos home = helper.absolutePos(new BlockPos(4, 2, 4));
        UUID townId = town(data, "GT_EscortTown", "newfrontiers:north_american",
                BLOC_UNION.toString(), level, home);
        List<UUID> npcIds = new ArrayList<>();
        try {
            NpcRecord resident = npcService.create(townId, "GT_Resident", level, home, 1L);
            npcIds.add(resident.id());
            NpcRecord escort = npcService.createEscort(townId, "GT_Escort", level, home, 2L);
            npcIds.add(escort.id());

            if (!escort.isTemporaryEscort() || escort.isResident()
                    || !NpcRecord.CARAVAN_ESCORT_PROFESSION.equals(escort.professionId())) {
                helper.fail("escort record was not classified as temporary non-resident");
                return;
            }
            if (data.get(townId).orElseThrow().population() != 1) {
                helper.fail("createEscort inflated settlement resident population");
                return;
            }
            if (!data.npc(escort.id()).orElseThrow().isTemporaryEscort()) {
                helper.fail("escort record missing or reclassified after persistence");
                return;
            }

            data.putLoadout(new ArmoryRecords.LoadoutRecord(escort.id(), townId,
                    BLOC_UNION.toString(), NpcRole.GUARD.name(), ItemStack.EMPTY, List.of(), null,
                    ArmoryRecords.LoadoutRecord.STATUS_ISSUED, 1L, "gametest escort"));
            data.putNpcPurse(ArmoryRecords.PurseRecord.empty(escort.id()));
            data.putDailySchedule(new DailyScheduleRecord(escort.id(), townId, BLOC_UNION.toString(),
                    DailyScheduleRecord.PROFILE_STANDARD, SchedulePhase.WORK, DailyActivity.WORKING,
                    null, null, null, "", null, 1, 1L, DailyScheduleRecord.STATUS_OK));
            String dim = level.dimension().location().toString();
            data.putBedReservation(new BedReservationRecord(UUID.randomUUID(), escort.id(), townId,
                    dim, home, 1, true, 1L));
            data.putDeathRecovery(new ArmoryRecords.DeathRecoveryRecord(UUID.randomUUID(), escort.id(),
                    townId, BLOC_UNION.toString(), BLOC_UNION.toString(), level.dimension(), home,
                    ArmoryRecords.DeathRecoveryRecord.Stage.DEATH_DETECTED, ItemStack.EMPTY, null, null,
                    List.of(), false, null, 1L, 1L, "gametest escort"));
            data.putMoneyLoot(new ArmoryRecords.MoneyLootRecord(UUID.randomUUID(), escort.id(),
                    level.dimension(), home, 5L, 0L, ArmoryRecords.MoneyLootRecord.Status.PENDING,
                    null, 1L, 1L));
            data.addWorker(new WorkerAssignment(UUID.randomUUID(), escort.id(), UUID.randomUUID(),
                    "builder", WorkerAssignment.Status.ASSIGNED, 1L));

            boolean deleted = npcService.delete(escort.id(), level.getServer()).isPresent();
            if (!deleted) {
                helper.fail("escort delete returned empty for existing record");
                return;
            }
            if (npcService.delete(escort.id(), level.getServer()).isPresent()) {
                helper.fail("escort delete was not idempotent");
                return;
            }
            if (data.loadout(escort.id()).isPresent() || data.npcPurse(escort.id()).isPresent()
                    || data.dailySchedule(escort.id()).isPresent()
                    || data.bedReservations().stream().anyMatch(r -> escort.id().equals(r.npcId()))
                    || data.deathRecoveries().stream().anyMatch(r -> escort.id().equals(r.npcId()))
                    || data.moneyLoot().stream().anyMatch(r -> escort.id().equals(r.npcId()))
                    || data.workers().stream().anyMatch(w -> escort.id().equals(w.npcId()))) {
                helper.fail("escort delete left linked records behind");
                return;
            }
            if (data.get(townId).orElseThrow().population() != 1) {
                helper.fail("escort delete changed resident population");
                return;
            }
            helper.succeed();
        } finally {
            for (UUID npcId : npcIds) {
                try {
                    npcService.delete(npcId, level.getServer());
                } catch (Exception ignored) {
                }
            }
            try {
                data.remove(townId);
            } catch (Exception ignored) {
            }
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.world;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.armory.ArmoryCatalog;
import com.newfrontiers.armory.ArmoryLoadoutPolicy;
import com.newfrontiers.armory.ArmoryRecords;
import com.newfrontiers.armory.ArmoryService;
import com.newfrontiers.armory.NpcRole;
import com.newfrontiers.cartography.FactionTerritory;
import com.newfrontiers.construction.CentralWarehouse;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.CurrencyTransaction;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.lifecycle.SettlementLifecycleService;
import com.newfrontiers.npc.NpcEntity;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.npc.NpcRegistry;
import com.newfrontiers.npc.NpcService;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import com.newfrontiers.warfare.HostileMobNpcTargetGoal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Server-runtime GameTests for Generation 2.6 armory economics, loadouts and death recovery. */
@GameTestHolder(NewFrontiers.MODID)
@PrefixGameTestTemplate(false)
public final class ArmoryGameTests {
    private static final ResourceLocation GLOCK = ResourceLocation.parse("superbwarfare:glock_17");
    private static final ResourceLocation HANDGUN_AMMO = ResourceLocation.parse("superbwarfare:handgun_ammo");
    private static final String FACTION_PROCURE = "newfrontiers:gt_armory_procure_faction";
    private static final String FACTION_DEATH_A = "newfrontiers:gt_armory_death_faction_a";
    private static final String FACTION_DEATH_B = "newfrontiers:gt_armory_death_faction_b";
    private static final String FACTION_ESCROW = "newfrontiers:gt_armory_escrow_faction";

    private ArmoryGameTests() {
    }

    private static SettlementRecord settlement(NewFrontiersWorldData data, String name, String faction,
                                               SettlementStage stage, ServerLevel level, BlockPos center)
            throws Exception {
        UUID id = UUID.randomUUID();
        SettlementRecord record = new SettlementRecord(id, name, "newfrontiers:north_american", faction,
                level.dimension(), center, stage, 1, 0L);
        data.add(record);
        data.ensureEconomy(id);
        return record;
    }

    private static Container chest(GameTestHelper helper, BlockPos rel) {
        helper.setBlock(rel, Blocks.CHEST);
        BlockPos abs = helper.absolutePos(rel);
        return (Container) helper.getLevel().getBlockEntity(abs);
    }

    private static void warehouse(NewFrontiersWorldData data, SettlementRecord settlement, BlockPos absolutePos,
                                  ServerLevel level) throws Exception {
        data.putCentralWarehouse(new CentralWarehouse(settlement.id(),
                ResourceLocation.parse("newfrontiers:gen_shared_port_warehouse"), null,
                level.dimension(), absolutePos, List.of(absolutePos), CentralWarehouse.Status.ACTIVE,
                "gametest physical armory warehouse", 1L));
    }

    private static NpcRecord npc(NewFrontiersWorldData data, SettlementRecord settlement, String name,
                                 String profession, BlockPos home) throws Exception {
        NpcRecord npc = new NpcRecord(UUID.randomUUID(), settlement.id(), name,
                "newfrontiers:north_american", settlement.factionId(), profession, settlement.dimension(),
                home, null, NpcNeeds.initial(), NpcLifeState.ALIVE, null, 0L);
        data.addNpc(npc);
        return npc;
    }

    private static ItemStack named(ItemStack stack, String name) {
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(name));
        return stack;
    }

    private static void cleanup(NewFrontiersWorldData data, List<UUID> settlementIds, List<UUID> npcIds) {
        try {
            for (ArmoryRecords.LoadoutRecord record : List.copyOf(data.npcLoadouts())) {
                if (npcIds.contains(record.npcId())) data.removeLoadout(record.npcId());
            }
            for (ArmoryRecords.PurseRecord record : List.copyOf(data.npcPurses())) {
                if (npcIds.contains(record.npcId())) data.removeNpcPurse(record.npcId());
            }
            for (ArmoryRecords.MoneyLootRecord record : List.copyOf(data.moneyLoot())) {
                if (npcIds.contains(record.npcId())) data.removeMoneyLoot(record.id());
            }
            for (ArmoryRecords.DeathRecoveryRecord record : List.copyOf(data.deathRecoveries())) {
                if (npcIds.contains(record.npcId())) data.removeDeathRecovery(record.id());
            }
            for (ArmoryRecords.ProcurementRecord record : List.copyOf(data.armoryProcurements())) {
                if (settlementIds.contains(record.settlementId())) data.removeArmoryProcurement(record.id());
            }
            for (UUID npcId : npcIds) data.removeNpc(npcId);
            for (UUID settlementId : settlementIds) data.remove(settlementId);
            for (com.newfrontiers.cartography.FactionTerritory territory
                    : List.copyOf(data.factionTerritories())) {
                if (territory.ownerFactionId().startsWith("newfrontiers:gt_")
                        || "gametest territory".equals(territory.source())) {
                    data.removeFactionTerritory(territory.id());
                }
            }
        } catch (Exception ignored) {
        }
    }

    @GameTest(template = "empty", timeoutTicks = 100, required = true)
    public static void armoryProcurementDeliversPhysicalItemsAndDebitsExactlyOnce(GameTestHelper helper)
            throws Exception {
        ServerLevel level = helper.getLevel();
        NewFrontiersWorldData data = ArmoryService.current().orElseThrow().data();
        List<UUID> settlements = new ArrayList<>();
        List<UUID> npcs = new ArrayList<>();
        try {
        BlockPos chestAbs = helper.absolutePos(new BlockPos(2, 2, 2));
        Container container = chest(helper, new BlockPos(2, 2, 2));
        SettlementRecord town = settlement(data, "GT_ArmoryProcure", FACTION_PROCURE, SettlementStage.TOWN,
                level, chestAbs);
        settlements.add(town.id());
        warehouse(data, town, chestAbs, level);
        ArmoryService service = ArmoryService.current().orElseThrow();
        SettlementEconomy before = data.ensureEconomy(town.id());
        long supplyBefore = SettlementLifecycleService.current().orElseThrow().totalCurrencySupply();
        UUID tx = UUID.randomUUID();
        ArmoryRecords.ProcurementRecord record = service.procure(tx, town.id(), GLOCK, 2, 20L);
        if (record.status() != ArmoryRecords.ProcurementRecord.Status.COMPLETED) {
            helper.fail("procurement did not complete: " + record.status() + " " + record.message());
            return;
        }
        long cost = ArmoryCatalogTestSupport.glockPrice() * 2L;
        SettlementEconomy after = data.ensureEconomy(town.id());
        if (after.currencyBalance() != before.currencyBalance() - cost) {
            helper.fail("treasury debit mismatch: " + before.currencyBalance() + " -> "
                    + after.currencyBalance() + " expected cost " + cost);
            return;
        }
        if (countId(container, "superbwarfare:glock_17") != 2) {
            helper.fail("physical glock items were not delivered");
            return;
        }
        // Purchase debit is an external-supplier monetary sink, consistent with existing finished-item policy.
        if (SettlementLifecycleService.current().orElseThrow().totalCurrencySupply() != supplyBefore - cost) {
            helper.fail("procurement total currency supply did not reflect monetary sink debit");
            return;
        }
        // Idempotent replay must not debit or deliver again.
        ArmoryRecords.ProcurementRecord replay = service.procure(tx, town.id(), GLOCK, 2, 21L);
        if (replay.status() != ArmoryRecords.ProcurementRecord.Status.COMPLETED
                || data.ensureEconomy(town.id()).currencyBalance() != after.currencyBalance()
                || countId(container, "superbwarfare:glock_17") != 2) {
            helper.fail("duplicate procurement replayed debit or delivery");
            return;
        }
        // Insufficient funds must not deliver items.
        SettlementRecord poor = settlement(data, "GT_ArmoryPoor", FACTION_PROCURE, SettlementStage.TOWN,
                level, chestAbs.offset(2, 0, 0));
        settlements.add(poor.id());
        SettlementEconomy poorEconomy = data.ensureEconomy(poor.id());
        data.updateEconomy(poorEconomy.withCurrency(new CurrencyTransaction(UUID.randomUUID(), poor.id(),
                -poorEconomy.currencyBalance(), "zero for test", "gt-zero-" + poor.id(), 1L, 0L)));
        ArmoryRecords.ProcurementRecord failed = service.procure(UUID.randomUUID(), poor.id(), HANDGUN_AMMO, 8, 22L);
        if (failed.status() != ArmoryRecords.ProcurementRecord.Status.FAILED || failed.debited()) {
            helper.fail("insufficient-funds procurement was not rejected without debit");
            return;
        }
        // Interrupted procurement: a persisted PENDING record reconciles exactly once on restart/pass.
        long ammoUnit = ArmoryCatalog.defaultCatalog().require(HANDGUN_AMMO).unitPrice();
        UUID pendingId = UUID.randomUUID();
        long beforePending = data.ensureEconomy(town.id()).currencyBalance();
        int ammoBefore = countId(container, "superbwarfare:handgun_ammo");
        data.putArmoryProcurement(new ArmoryRecords.ProcurementRecord(pendingId, town.id(), HANDGUN_AMMO,
                3, ammoUnit, ammoUnit * 3L, chestAbs, false,
                ArmoryRecords.ProcurementRecord.Status.PENDING, 30L, 30L, "interrupted before debit"));
        service.reconcileAll();
        ArmoryRecords.ProcurementRecord reconciled = data.armoryProcurement(pendingId).orElseThrow();
        if (reconciled.status() != ArmoryRecords.ProcurementRecord.Status.COMPLETED
                || data.ensureEconomy(town.id()).currencyBalance() != beforePending - ammoUnit * 3L
                || countId(container, "superbwarfare:handgun_ammo") != ammoBefore + 3) {
            helper.fail("pending procurement did not reconcile debit/delivery exactly once");
            return;
        }
        long afterPending = data.ensureEconomy(town.id()).currencyBalance();
        service.reconcileAll();
        if (countId(container, "superbwarfare:handgun_ammo") != ammoBefore + 3
                || data.ensureEconomy(town.id()).currencyBalance() != afterPending) {
            helper.fail("completed procurement replayed on reconciliation");
            return;
        }
        // Legacy debited pending without a durable delivery receipt is recovered by refunding once
        // instead of reinserting physical goods that may already have been delivered.
        long beforeDebitedPending = data.ensureEconomy(town.id()).currencyBalance();
        UUID debitedId = UUID.randomUUID();
        long debitedCost = ammoUnit * 2L;
        SettlementEconomy currentEconomy = data.ensureEconomy(town.id());
        data.updateEconomy(currentEconomy.withCurrency(new CurrencyTransaction(UUID.randomUUID(), town.id(),
                -debitedCost, "interrupted debited procurement", "armory-procurement:" + debitedId + ":debit",
                31L, beforeDebitedPending - debitedCost)));
        data.putArmoryProcurement(new ArmoryRecords.ProcurementRecord(debitedId, town.id(), HANDGUN_AMMO,
                2, ammoUnit, debitedCost, chestAbs, true,
                ArmoryRecords.ProcurementRecord.Status.PENDING, 31L, 31L, "interrupted after debit"));
        service.reconcileAll();
        if (data.armoryProcurement(debitedId).orElseThrow().status()
                != ArmoryRecords.ProcurementRecord.Status.REFUNDED
                || data.ensureEconomy(town.id()).currencyBalance() != beforeDebitedPending
                || countId(container, "superbwarfare:handgun_ammo") != ammoBefore + 3) {
            helper.fail("legacy debited pending procurement was not refunded exactly once without reinserting items");
            return;
        }
        helper.succeed();
        } finally {
            cleanup(data, settlements, npcs);
        }
    }

    @GameTest(template = "empty", timeoutTicks = 120, required = true)
    public static void armoryLoadoutDeathRecoveryAmmoDropAndMoneyConservation(GameTestHelper helper)
            throws Exception {
        ServerLevel level = helper.getLevel();
        NewFrontiersWorldData data = ArmoryService.current().orElseThrow().data();
        ArmoryService service = ArmoryService.current().orElseThrow();
        List<UUID> settlements = new ArrayList<>();
        List<UUID> npcs = new ArrayList<>();
        try {
        BlockPos chestA = helper.absolutePos(new BlockPos(2, 2, 2));
        BlockPos chestB = helper.absolutePos(new BlockPos(6, 2, 2));
        Container containerA = chest(helper, new BlockPos(2, 2, 2));
        Container containerB = chest(helper, new BlockPos(6, 2, 2));
        SettlementRecord a = settlement(data, "GT_ArmoryA", FACTION_DEATH_A, SettlementStage.TOWN, level, chestA);
        SettlementRecord b = settlement(data, "GT_ArmoryB", FACTION_DEATH_B, SettlementStage.TOWN, level, chestB);
        settlements.add(a.id());
        settlements.add(b.id());
        warehouse(data, a, chestA, level);
        warehouse(data, b, chestB, level);
        ItemStack issuedWeapon = named(new ItemStack(regItem("superbwarfare:glock_17")), "GT Preserved Pistol");
        containerA.setItem(0, issuedWeapon);
        containerA.setItem(1, new ItemStack(regItem("superbwarfare:handgun_ammo"), 34));
        containerA.setChanged();
        BlockPos structureOrigin = helper.absolutePos(BlockPos.ZERO);
        // Keep the death position inside the loaded GameTest chunk; a cell across a chunk border
        // can be unloaded (ammo drops are legitimately deferred until the death chunk loads).
        BlockPos deathPos = new BlockPos((structureOrigin.getX() & ~15) + 12, structureOrigin.getY() + 2,
                (structureOrigin.getZ() & ~15) + 12);
        data.putFactionTerritory(new FactionTerritory(UUID.randomUUID(), FACTION_DEATH_B,
                level.dimension().location().toString(),
                List.of(FactionTerritory.chunkKey(deathPos.getX() >> 4, deathPos.getZ() >> 4)),
                1L, 0L, 0L, true, "gametest territory"));
        NpcRecord npc = npc(data, a, "GT Armory Guard", "guard", deathPos);
        npcs.add(npc.id());
        ArmoryRecords.LoadoutRecord loadout = service.ensureLoadout(npc.id(), NpcRole.CIVILIAN);
        if (loadout.weapon().isEmpty() || !"GT Preserved Pistol".equals(loadout.weapon().getHoverName().getString())
                || countItems(containerA) != 0) {
            helper.fail("physical loadout issue failed to move actual weapon/ammo from warehouse");
            return;
        }
        if (containerB.countItem(regItem("superbwarfare:glock_17")) != 0) {
            helper.fail("weapon appeared in unrelated faction warehouse before death");
            return;
        }
        NpcEntity entity = NpcRegistry.NPC.get().create(level);
        if (entity == null) {
            helper.fail("could not create NpcEntity");
            return;
        }
        entity.setNpcId(npc.id());
        entity.moveTo(deathPos.getX() + 0.5, deathPos.getY(), deathPos.getZ() + 0.5, 0F, 0F);
        service.hydrateEntity(entity, loadout);
        long supplyBeforeFund = SettlementLifecycleService.current().orElseThrow().totalCurrencySupply();
        service.fundPurse(a.id(), npc.id(), 400L, "gt-fund", 30L);
        long supplyBeforeDeath = SettlementLifecycleService.current().orElseThrow().totalCurrencySupply();
        if (supplyBeforeDeath != supplyBeforeFund) {
            helper.fail("treasury to NPC purse funding changed total supply");
            return;
        }
        ArmoryService.onNpcDeath(entity);
        UUID txId = UUID.nameUUIDFromBytes(("newfrontiers:npc-death:" + npc.id()).getBytes(
                java.nio.charset.StandardCharsets.UTF_8));
        ArmoryRecords.DeathRecoveryRecord death = data.deathRecovery(txId).orElse(null);
        if (death == null || death.stage() != ArmoryRecords.DeathRecoveryRecord.Stage.COMPLETED) {
            helper.fail("death transaction was not completed");
            return;
        }
        if (!FACTION_DEATH_B.equals(death.controllingFaction()) || !death.pendingWeapon().isEmpty()) {
            helper.fail("death recovery did not resolve controlling faction/warehouse: " + death.message());
            return;
        }
        ItemStack recovered = containerB.getItem(0);
        if (!recovered.is(regItem("superbwarfare:glock_17"))
                || countId(containerB, "superbwarfare:glock_17") != 1
                || recovered.get(DataComponents.CUSTOM_NAME) == null
                || !"GT Preserved Pistol".equals(recovered.getHoverName().getString())) {
            helper.fail("recovered weapon did not preserve actual ItemStack/NBT");
            return;
        }
        if (!entity.getMainHandItem().isEmpty() || countItems(entity.armoryInventory()) != 0) {
            helper.fail("dead NPC entity retained duplicate weapon/ammo");
            return;
        }
        UUID dropId = UUID.nameUUIDFromBytes((txId + ":ammo:0").getBytes(
                java.nio.charset.StandardCharsets.UTF_8));
        if (level.getEntity(dropId) == null) {
            helper.fail("remaining carried ammunition was not dropped at death location");
            return;
        }
        ArmoryRecords.MoneyLootRecord loot = data.moneyLoot(death.moneyLootId()).orElse(null);
        if (loot == null || loot.amount() <= 0L || loot.amount() > 400L
                || data.npcPurse(npc.id()).map(p -> p.balance()).orElse(-1L) != 400L - loot.amount()) {
            helper.fail("deterministic personal purse loot was not bounded/debited correctly");
            return;
        }
        if (SettlementLifecycleService.current().orElseThrow().totalCurrencySupply() != supplyBeforeDeath) {
            helper.fail("personal purse loot death altered total currency supply");
            return;
        }
        // Duplicate death callback must not create duplicate items or money.
        ArmoryService.onNpcDeath(entity);
        if (countId(containerB, "superbwarfare:glock_17") != 1
                || data.moneyLoot().stream().filter(l -> l.npcId().equals(npc.id())).count() != 1) {
            helper.fail("duplicate death callback duplicated recovery outputs");
            return;
        }
        UUID playerId = UUID.randomUUID();
        service.pickupLoot(loot.id(), playerId, 40L);
        long walletAfter = data.playerWallet(playerId).map(w -> w.balance()).orElse(0L);
        service.pickupLoot(loot.id(), playerId, 41L);
        long walletAfterReplay = data.playerWallet(playerId).map(w -> w.balance()).orElse(0L);
        if (walletAfter != loot.amount() || walletAfterReplay != loot.amount()
                || SettlementLifecycleService.current().orElseThrow().totalCurrencySupply() != supplyBeforeDeath) {
            helper.fail("money loot pickup was not exactly-once or supply was not conserved");
            return;
        }
        helper.succeed();
        } finally {
            cleanup(data, settlements, npcs);
        }
    }

    @GameTest(template = "empty", timeoutTicks = 120, required = true)
    public static void armoryNoStorageEscrowPreservesWeaponUntilDelivery(GameTestHelper helper) throws Exception {
        ServerLevel level = helper.getLevel();
        NewFrontiersWorldData data = ArmoryService.current().orElseThrow().data();
        ArmoryService service = ArmoryService.current().orElseThrow();
        List<UUID> settlements = new ArrayList<>();
        List<UUID> npcs = new ArrayList<>();
        try {
        BlockPos chestAbs = helper.absolutePos(new BlockPos(2, 2, 2));
        Container source = chest(helper, new BlockPos(2, 2, 2));
        SettlementRecord settlement = settlement(data, "GT_ArmoryEscrow", FACTION_ESCROW, SettlementStage.TOWN,
                level, chestAbs);
        settlements.add(settlement.id());
        warehouse(data, settlement, chestAbs, level);
        source.setItem(0, named(new ItemStack(regItem("superbwarfare:glock_17")), "GT Escrow Pistol"));
        source.setItem(1, new ItemStack(regItem("superbwarfare:handgun_ammo"), 17));
        source.setChanged();
        NpcRecord npc = npc(data, settlement, "GT Escrow Guard", "guard", chestAbs);
        npcs.add(npc.id());
        data.putFactionTerritory(new FactionTerritory(UUID.randomUUID(), FACTION_ESCROW,
                level.dimension().location().toString(),
                List.of(FactionTerritory.chunkKey(chestAbs.getX() >> 4, chestAbs.getZ() >> 4)),
                1L, 0L, 0L, true, "gametest territory"));
        ArmoryRecords.LoadoutRecord loadout = service.ensureLoadout(npc.id(), NpcRole.CIVILIAN);
        // Remove the only warehouse physical container to simulate unavailable storage.
        helper.setBlock(new BlockPos(2, 2, 2), Blocks.AIR);
        NpcEntity entity = NpcRegistry.NPC.get().create(level);
        if (entity == null) {
            helper.fail("could not create NpcEntity");
            return;
        }
        entity.setNpcId(npc.id());
        entity.moveTo(chestAbs.getX() + 0.5, chestAbs.getY(), chestAbs.getZ() + 0.5, 0F, 0F);
        service.hydrateEntity(entity, loadout);
        ArmoryService.onNpcDeath(entity);
        UUID txId = UUID.nameUUIDFromBytes(("newfrontiers:npc-death:" + npc.id()).getBytes(
                java.nio.charset.StandardCharsets.UTF_8));
        ArmoryRecords.DeathRecoveryRecord escrow = data.deathRecovery(txId).orElseThrow();
        if (escrow.pendingWeapon().isEmpty()
                || !"GT Escrow Pistol".equals(escrow.pendingWeapon().getHoverName().getString())
                || escrow.stage() != ArmoryRecords.DeathRecoveryRecord.Stage.COMPLETED) {
            helper.fail("no-storage fallback deleted or lost the full weapon ItemStack/NBT");
            return;
        }
        // Restore a real warehouse chest filled to capacity; admin delivery must wait, not delete.
        Container restored = chest(helper, new BlockPos(4, 2, 4));
        BlockPos restoredAbs = helper.absolutePos(new BlockPos(4, 2, 4));
        for (int i = 0; i < restored.getContainerSize(); i++) {
            restored.setItem(i, new ItemStack(Items.STONE, 64));
        }
        restored.setChanged();
        data.putCentralWarehouse(new CentralWarehouse(settlement.id(),
                ResourceLocation.parse("newfrontiers:gen_shared_port_warehouse"), null,
                level.dimension(), restoredAbs, List.of(restoredAbs), CentralWarehouse.Status.ACTIVE,
                "gametest restored full warehouse", 2L));
        if (service.deliverPendingRecovery(txId, 49L)
                || data.deathRecovery(txId).orElseThrow().pendingWeapon().isEmpty()) {
            helper.fail("full warehouse delivery did not preserve the pending weapon in escrow");
            return;
        }
        restored.setItem(0, ItemStack.EMPTY);
        restored.setChanged();
        if (!service.deliverPendingRecovery(txId, 50L)
                || countId(restored, "superbwarfare:glock_17") != 1
                || !data.deathRecovery(txId).orElseThrow().pendingWeapon().isEmpty()) {
            helper.fail("pending recovery delivery did not preserve weapon exactly once");
            return;
        }
        helper.succeed();
        } finally {
            cleanup(data, settlements, npcs);
        }
    }

    @GameTest(template = "empty", timeoutTicks = 40, required = true)
    public static void hostileMobAcquiresAndDamagesNpc(GameTestHelper helper) throws Exception {
        ServerLevel level = helper.getLevel();
        NewFrontiersWorldData data = ArmoryService.current().orElseThrow().data();
        List<UUID> settlements = new ArrayList<>();
        List<UUID> npcs = new ArrayList<>();
        try {
            for (int x = 0; x <= 10; x++) {
                for (int z = 0; z <= 10; z++) {
                    helper.setBlock(new BlockPos(x, 1, z), Blocks.STONE);
                }
            }
            BlockPos npcPos = helper.absolutePos(new BlockPos(4, 2, 4));
            SettlementRecord settlement = settlement(data, "GT_HostileTarget", FACTION_DEATH_A,
                    SettlementStage.TOWN, level, npcPos);
            settlements.add(settlement.id());
            NpcRecord npc = npc(data, settlement, "GT MobTarget Guard", "guard", npcPos);
            npcs.add(npc.id());
            NpcService.ActionResult spawned = NpcService.current().orElseThrow()
                    .spawn(level.getServer(), npc.id());
            if (!spawned.success()) {
                helper.fail("NPC could not spawn for hostile-target test: " + spawned.message());
                return;
            }
            UUID entityId = data.npc(npc.id()).orElseThrow().entityUuid();
            Entity entity = entityId == null ? null : level.getEntity(entityId);
            if (!(entity instanceof NpcEntity npcEntity)) {
                helper.fail("spawned NPC entity was missing");
                return;
            }
            Zombie zombie = helper.spawn(EntityType.ZOMBIE, new BlockPos(9, 2, 4));
            if (zombie == null) {
                helper.fail("zombie could not spawn");
                return;
            }
            boolean goalAttached = zombie.targetSelector.getAvailableGoals().stream()
                    .anyMatch(wrapped -> wrapped.getGoal() instanceof HostileMobNpcTargetGoal);
            if (!goalAttached) {
                helper.fail("hostile mob did not receive the NPC target goal");
                return;
            }
            for (int i = 0; i < 100 && zombie.getTarget() != npcEntity; i++) {
                zombie.targetSelector.tick();
            }
            if (zombie.getTarget() != npcEntity) {
                helper.fail("hostile mob did not acquire the living New Frontiers NPC");
                return;
            }
            float before = npcEntity.getHealth();
            npcEntity.invulnerableTime = 0;
            boolean hurt = npcEntity.hurt(level.damageSources().mobAttack(zombie), 4.0F);
            if (!hurt || npcEntity.getHealth() >= before) {
                helper.fail("hostile mob attack did not damage the New Frontiers NPC");
                return;
            }
            zombie.discard();
            npcEntity.discard();
            helper.succeed();
        } finally {
            cleanup(data, settlements, npcs);
        }
    }

    private static net.minecraft.world.item.Item regItem(String id) {
        return net.minecraft.core.registries.BuiltInRegistries.ITEM.get(ResourceLocation.parse(id));
    }

    private static int countId(Container container, String id) {
        net.minecraft.world.item.Item item = regItem(id);
        int total = 0;
        for (int i = 0; i < container.getContainerSize(); i++) {
            ItemStack stack = container.getItem(i);
            if (!stack.isEmpty() && stack.is(item)) total += stack.getCount();
        }
        return total;
    }

    private static int countItems(Container container) {
        int n = 0;
        for (int i = 0; i < container.getContainerSize(); i++) {
            if (!container.getItem(i).isEmpty()) n++;
        }
        return n;
    }

    private static int countItems(net.minecraft.world.SimpleContainer container) {
        int n = 0;
        for (int i = 0; i < container.getContainerSize(); i++) {
            if (!container.getItem(i).isEmpty()) n++;
        }
        return n;
    }

    /** Test-local lookup of the maintained catalogue price without adding production API. */
    private static final class ArmoryCatalogTestSupport {
        static long glockPrice() {
            return com.newfrontiers.armory.ArmoryCatalog.defaultCatalog()
                    .require(ArmoryLoadoutPolicy.GLOCK).unitPrice();
        }
    }
}

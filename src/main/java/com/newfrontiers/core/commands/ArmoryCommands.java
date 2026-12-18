// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.commands;

import com.newfrontiers.armory.*;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.npc.NpcEntity;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/** Administrative diagnostics and paid procurement/loot commands for Generation 2.6 armory. */
public final class ArmoryCommands {
    private static final String PREFIX = "[New Frontiers] ";

    private ArmoryCommands() {
    }

    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        return Commands.literal("armory")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("status").executes(ArmoryCommands::status))
                .then(Commands.literal("reconcile").executes(ArmoryCommands::reconcile))
                .then(Commands.literal("prices")
                        .executes(context -> prices(context, null))
                        .then(Commands.argument("item", ResourceLocationArgument.id())
                                .executes(context -> prices(context, ResourceLocationArgument.getId(context, "item")))))
                .then(Commands.literal("stock")
                        .then(Commands.argument("faction", StringArgumentType.string())
                                .executes(ArmoryCommands::stock)))
                .then(Commands.literal("warehouse")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .then(Commands.argument("x", IntegerArgumentType.integer())
                                        .then(Commands.argument("y", IntegerArgumentType.integer())
                                                .then(Commands.argument("z", IntegerArgumentType.integer())
                                                        .executes(ArmoryCommands::warehouse))))))
                .then(Commands.literal("procure")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .then(Commands.argument("item", ResourceLocationArgument.id())
                                        .then(Commands.argument("quantity", IntegerArgumentType.integer(1, 4096))
                                                .executes(context -> procure(context, null))
                                                .then(Commands.argument("transaction", UuidArgument.uuid())
                                                        .executes(context -> procure(context,
                                                                UuidArgument.getUuid(context, "transaction"))))))))
                .then(Commands.literal("procurements").executes(ArmoryCommands::procurements))
                .then(Commands.literal("loadout")
                        .then(Commands.argument("npc", UuidArgument.uuid())
                                .executes(context -> loadout(context, null))
                                .then(Commands.argument("role", StringArgumentType.word())
                                        .executes(context -> loadout(context,
                                                StringArgumentType.getString(context, "role"))))))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("npc", UuidArgument.uuid())
                                .executes(ArmoryCommands::inspect)))
                .then(Commands.literal("purse")
                        .then(Commands.argument("npc", UuidArgument.uuid())
                                .executes(ArmoryCommands::purse)))
                .then(Commands.literal("fund")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .then(Commands.argument("npc", UuidArgument.uuid())
                                        .then(Commands.argument("amount", LongArgumentType.longArg(1L, 1_000_000_000L))
                                                .then(Commands.argument("reference", StringArgumentType.word())
                                                        .executes(ArmoryCommands::fund))))))
                .then(Commands.literal("loot")
                        .then(Commands.argument("loot", UuidArgument.uuid())
                                .executes(ArmoryCommands::pickupLoot)
                                .then(Commands.argument("player", EntityArgument.player())
                                        .executes(context -> pickupLootFor(context,
                                                EntityArgument.getPlayer(context, "player"))))))
                .then(Commands.literal("loot-list").executes(ArmoryCommands::lootList))
                .then(Commands.literal("recoveries").executes(ArmoryCommands::recoveries))
                .then(Commands.literal("deliver")
                        .then(Commands.argument("recovery", UuidArgument.uuid())
                                .executes(ArmoryCommands::deliver)));
    }

    private static ArmoryService serviceOrFail(CommandSourceStack source) {
        ArmoryService service = ArmoryService.current().orElse(null);
        if (service == null) source.sendFailure(Component.literal(PREFIX + "Armory service is not loaded"));
        return service;
    }

    private static int status(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ArmoryService service = serviceOrFail(source);
        if (service == null) return 0;
        NewFrontiersWorldData data = service.data();
        source.sendSuccess(() -> Component.literal(PREFIX + "Armory status: bridge="
                + SuperbWarfareGunBridge.status() + " (" + SuperbWarfareGunBridge.detail() + ")"
                + " catalogue=" + ArmoryCatalog.defaultCatalog().entries().size()
                + " pendingProcurements=" + data.armoryProcurements().stream().filter(r ->
                        r.status() == ArmoryRecords.ProcurementRecord.Status.PENDING).count()
                + " loadouts=" + data.npcLoadouts().size()
                + " purses=" + data.npcPurses().size()
                + " pendingMoneyLoot=" + data.moneyLoot().stream().filter(r ->
                        r.status() == ArmoryRecords.MoneyLootRecord.Status.PENDING).count()
                + " pendingRecoveries=" + data.deathRecoveries().stream().filter(r ->
                        !r.pendingWeapon().isEmpty()).count()), false);
        source.sendSuccess(() -> Component.literal(PREFIX + "Armory metrics: " + service.metricsSummary()), false);
        return 1;
    }

    private static int reconcile(CommandContext<CommandSourceStack> context) {
        ArmoryService service = serviceOrFail(context.getSource());
        if (service == null) return 0;
        service.reconcileAll();
        context.getSource().sendSuccess(() -> Component.literal(PREFIX + "Armory reconciled: "
                + service.metricsSummary()), false);
        return 1;
    }

    private static int prices(CommandContext<CommandSourceStack> context, ResourceLocation item) {
        ArmoryCatalog catalog = ArmoryCatalog.defaultCatalog();
        if (item != null) {
            ArmoryCatalog.Entry entry = catalog.find(item).orElse(null);
            if (entry == null) {
                context.getSource().sendFailure(Component.literal(PREFIX + "No procurement price for " + item));
                return 0;
            }
            long authoritativeUnit = ArmoryService.procurementUnitPrice(entry.itemId()).orElse(-1L);
            context.getSource().sendSuccess(() -> Component.literal(PREFIX + "Price " + entry.itemId()
                    + " [" + entry.category() + "] unit="
                    + (authoritativeUnit > 0L ? authoritativeUnit : "NON_TRADEABLE")
                    + " material=" + entry.materialCost() + " processing=" + entry.processingCost()
                    + " overhead=" + entry.procurementOverhead() + " recipe=" + entry.recipeSource()
                    + (entry.ammoId().isBlank() ? "" : " ammo=" + entry.ammoId())), false);
            return 1;
        }
        context.getSource().sendSuccess(() -> Component.literal(PREFIX + "Procurement prices (catalogue v"
                + catalog.version() + "):"), false);
        for (ArmoryCatalog.Entry entry : catalog.entries()) {
            long authoritativeUnit = ArmoryService.procurementUnitPrice(entry.itemId()).orElse(-1L);
            context.getSource().sendSuccess(() -> Component.literal("  " + entry.itemId() + " "
                    + entry.category() + " unit="
                    + (authoritativeUnit > 0L ? authoritativeUnit : "NON_TRADEABLE")
                    + " material=" + entry.materialCost()
                    + " processing=" + entry.processingCost() + " overhead=" + entry.procurementOverhead()), false);
        }
        return catalog.entries().size();
    }

    private static int stock(CommandContext<CommandSourceStack> context) {
        ArmoryService service = serviceOrFail(context.getSource());
        if (service == null) return 0;
        String faction = StringArgumentType.getString(context, "faction");
        List<String> lines = service.stockDiagnostics(faction);
        for (String line : lines) {
            context.getSource().sendSuccess(() -> Component.literal("  " + line), false);
        }
        return lines.size();
    }

    private static int warehouse(CommandContext<CommandSourceStack> context) {
        if (!context.getSource().hasPermission(3)) {
            context.getSource().sendFailure(Component.literal(PREFIX
                    + "Diagnostic armory warehouse registration requires permission level 3"));
            return 0;
        }
        ArmoryService service = serviceOrFail(context.getSource());
        if (service == null) return 0;
        UUID settlement = UuidArgument.getUuid(context, "settlement");
        net.minecraft.core.BlockPos pos = new net.minecraft.core.BlockPos(
                IntegerArgumentType.getInteger(context, "x"),
                IntegerArgumentType.getInteger(context, "y"),
                IntegerArgumentType.getInteger(context, "z"));
        try {
            var warehouse = service.registerDiagnosticWarehouse(settlement, pos);
            context.getSource().sendSuccess(() -> Component.literal(PREFIX + "Diagnostic physical warehouse registered: "
                    + warehouse.settlementId() + " at " + warehouse.origin().toShortString()
                    + " status=" + warehouse.status() + " containers=" + warehouse.containers().size()), false);
            return 1;
        } catch (SettlementDataException e) {
            context.getSource().sendFailure(Component.literal(PREFIX + "Warehouse registration failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int procure(CommandContext<CommandSourceStack> context, UUID explicitTx) {
        ArmoryService service = serviceOrFail(context.getSource());
        if (service == null) return 0;
        UUID tx = explicitTx != null ? explicitTx : UUID.randomUUID();
        UUID settlement = UuidArgument.getUuid(context, "settlement");
        ResourceLocation item = ResourceLocationArgument.getId(context, "item");
        int quantity = IntegerArgumentType.getInteger(context, "quantity");
        try {
            ArmoryRecords.ProcurementRecord record = service.procure(tx, settlement, item, quantity, service.now());
            context.getSource().sendSuccess(() -> Component.literal(PREFIX + "Procurement [" + record.id()
                    + "] status=" + record.status() + " item=" + record.itemId() + " x" + record.quantity()
                    + " total=" + record.totalCost() + " debited=" + record.debited()
                    + " dest=" + record.destinationPos().toShortString() + " " + record.message()), false);
            return record.status() == ArmoryRecords.ProcurementRecord.Status.COMPLETED ? 1 : 0;
        } catch (IllegalArgumentException e) {
            context.getSource().sendFailure(Component.literal(PREFIX + "Procurement rejected: " + e.getMessage()));
            return 0;
        }
    }

    private static int procurements(CommandContext<CommandSourceStack> context) {
        ArmoryService service = serviceOrFail(context.getSource());
        if (service == null) return 0;
        for (ArmoryRecords.ProcurementRecord record : service.data().armoryProcurements()) {
            context.getSource().sendSuccess(() -> Component.literal("  [" + record.id() + "] settlement="
                    + record.settlementId() + " " + record.status() + " " + record.itemId() + " x" + record.quantity()
                    + " total=" + record.totalCost() + " debited=" + record.debited() + " " + record.message()), false);
        }
        return service.data().armoryProcurements().size();
    }

    private static int loadout(CommandContext<CommandSourceStack> context, String roleRaw) {
        ArmoryService service = serviceOrFail(context.getSource());
        if (service == null) return 0;
        UUID npcId = UuidArgument.getUuid(context, "npc");
        NpcRole role = roleRaw == null ? null : NpcRole.parse(roleRaw);
        try {
            ArmoryRecords.LoadoutRecord existing = service.data().loadout(npcId).orElse(null);
            if (role != null && existing != null && !existing.weapon().isEmpty()
                    && ArmoryRecords.LoadoutRecord.STATUS_ISSUED.equals(existing.status())
                    && !existing.role().equals(role.name())) {
                context.getSource().sendFailure(Component.literal(PREFIX
                        + "NPC already holds issued equipment; return it before changing role (no silent discard)"));
                return 0;
            }
            ArmoryRecords.LoadoutRecord record = service.ensureLoadout(npcId, role);
            context.getSource().sendSuccess(() -> Component.literal(PREFIX + "Loadout [" + record.npcId()
                    + "] role=" + record.role() + " status=" + record.status() + " tx=" + record.issueTxId()
                    + " weapon=" + (record.weapon().isEmpty() ? "UNARMED" : record.weapon().getItem()
                    + " x" + record.weapon().getCount()) + " carried=" + record.carried().size()
                    + " " + record.message()), false);
            return record.weapon().isEmpty() ? 0 : 1;
        } catch (SettlementDataException e) {
            context.getSource().sendFailure(Component.literal(PREFIX + "Loadout failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int inspect(CommandContext<CommandSourceStack> context) {
        ArmoryService service = serviceOrFail(context.getSource());
        if (service == null) return 0;
        UUID npcId = UuidArgument.getUuid(context, "npc");
        ArmoryRecords.LoadoutRecord record = service.data().loadout(npcId).orElse(null);
        NpcRecord npc = service.data().npc(npcId).orElse(null);
        if (npc == null) {
            context.getSource().sendFailure(Component.literal(PREFIX + "Unknown NPC: " + npcId));
            return 0;
        }
        context.getSource().sendSuccess(() -> Component.literal(PREFIX + "NPC " + npcId + " name=" + npc.name()
                + " profession=" + npc.professionId() + " life=" + npc.lifeState().id()), false);
        if (record == null) {
            context.getSource().sendSuccess(() -> Component.literal("  loadout=<none>"), false);
        } else {
            ItemStack weapon = record.weapon();
            Object gunData = SuperbWarfareGunBridge.data(weapon);
            String gunInfo = gunData == null ? "not_firearm_or_uninitialized"
                    : "loaded=" + SuperbWarfareGunBridge.loadedAmmo(gunData) + " spare="
                    + SuperbWarfareGunBridge.backupAmmo(gunData, null) + " rpm="
                    + SuperbWarfareGunBridge.rpm(gunData) + " reloading="
                    + SuperbWarfareGunBridge.reloading(gunData);
            context.getSource().sendSuccess(() -> Component.literal("  loadout role=" + record.role()
                    + " status=" + record.status() + " issueTx=" + record.issueTxId()
                    + " weapon=" + (weapon.isEmpty() ? "UNARMED" : weapon.getItem() + " x" + weapon.getCount()
                    + " nbt=" + weapon.getComponentsPatch()) + " " + gunInfo
                    + " carried=" + record.carried().stream().map(s -> s.getItem() + "x" + s.getCount()).toList()
                    + " " + record.message()), false);
        }
        ArmoryRecords.PurseRecord purse = service.data().npcPurse(npcId).orElse(null);
        context.getSource().sendSuccess(() -> Component.literal("  purse="
                + (purse == null ? "0 (no wallet)" : purse.balance() + " txns=" + purse.transactions().size())), false);
        NpcEntity entity = null;
        if (npc.entityUuid() != null) {
            var level = context.getSource().getServer().getLevel(npc.dimension());
            if (level != null && level.getEntity(npc.entityUuid()) instanceof NpcEntity npcEntity) entity = npcEntity;
        }
        if (entity != null) {
            final NpcEntity loaded = entity;
            context.getSource().sendSuccess(() -> Component.literal("  entity target=" + loaded.armoryLastTargetId()
                    + " targetReason=" + loaded.armoryLastTargetReason() + " fire=" + loaded.armoryLastFireResult()
                    + " fireTick=" + loaded.armoryLastFireTick() + " cooldown=" + loaded.armoryFireCooldown()
                    + " hydrated=" + loaded.armoryHydrated()), false);
        } else {
            context.getSource().sendSuccess(() -> Component.literal("  entity=unloaded"), false);
        }
        return 1;
    }

    private static int purse(CommandContext<CommandSourceStack> context) {
        ArmoryService service = serviceOrFail(context.getSource());
        if (service == null) return 0;
        UUID npc = UuidArgument.getUuid(context, "npc");
        ArmoryRecords.PurseRecord purse = service.data().npcPurse(npc).orElse(null);
        if (purse == null) {
            context.getSource().sendSuccess(() -> Component.literal(PREFIX + "NPC " + npc + " has no personal purse"), false);
            return 0;
        }
        context.getSource().sendSuccess(() -> Component.literal(PREFIX + "NPC purse " + npc + " balance="
                + purse.balance() + " transactions=" + purse.transactions().size()), false);
        for (ArmoryRecords.PurseTxn txn : purse.transactions()) {
            context.getSource().sendSuccess(() -> Component.literal("  " + txn.amount() + " -> "
                    + txn.balanceAfter() + " ref=" + txn.reference() + " tick=" + txn.tick()), false);
        }
        return 1;
    }

    private static int fund(CommandContext<CommandSourceStack> context) {
        ArmoryService service = serviceOrFail(context.getSource());
        if (service == null) return 0;
        UUID settlement = UuidArgument.getUuid(context, "settlement");
        UUID npc = UuidArgument.getUuid(context, "npc");
        long amount = LongArgumentType.getLong(context, "amount");
        String reference = StringArgumentType.getString(context, "reference");
        try {
            ArmoryRecords.PurseRecord purse = service.fundPurse(settlement, npc, amount, reference, service.now());
            context.getSource().sendSuccess(() -> Component.literal(PREFIX + "Funded NPC purse " + npc
                    + " by " + amount + " from settlement " + settlement + " balance=" + purse.balance()
                    + " ref=" + reference), false);
            return 1;
        } catch (SettlementDataException e) {
            context.getSource().sendFailure(Component.literal(PREFIX + "Purse funding failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int pickupLoot(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = context.getSource().getPlayer();
        if (player == null) {
            context.getSource().sendFailure(Component.literal(PREFIX
                    + "Loot pickup requires a player executor (use execute as <player> run ...)"));
            return 0;
        }
        return pickupLootFor(context, player);
    }

    private static int pickupLootFor(CommandContext<CommandSourceStack> context, ServerPlayer player) {
        ArmoryService service = serviceOrFail(context.getSource());
        if (service == null) return 0;
        UUID lootId = UuidArgument.getUuid(context, "loot");
        try {
            ArmoryRecords.MoneyLootRecord loot = service.pickupLoot(lootId, player.getUUID(), service.now());
            context.getSource().sendSuccess(() -> Component.literal(PREFIX + "Loot " + loot.id() + " status="
                    + loot.status() + " amount=" + loot.amount() + " player=" + player.getName().getString()), false);
            return 1;
        } catch (SettlementDataException e) {
            context.getSource().sendFailure(Component.literal(PREFIX + "Loot pickup failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int lootList(CommandContext<CommandSourceStack> context) {
        ArmoryService service = serviceOrFail(context.getSource());
        if (service == null) return 0;
        for (ArmoryRecords.MoneyLootRecord loot : service.data().moneyLoot()) {
            context.getSource().sendSuccess(() -> Component.literal("  [" + loot.id() + "] npc=" + loot.npcId()
                    + " world=" + loot.dimension().location() + " pos=" + loot.pos().toShortString()
                    + " amount=" + loot.amount() + " status=" + loot.status()
                    + (loot.pickedBy() != null ? " pickedBy=" + loot.pickedBy() : "")), false);
        }
        return service.data().moneyLoot().size();
    }

    private static int recoveries(CommandContext<CommandSourceStack> context) {
        ArmoryService service = serviceOrFail(context.getSource());
        if (service == null) return 0;
        for (ArmoryRecords.DeathRecoveryRecord record : service.data().deathRecoveries()) {
            context.getSource().sendSuccess(() -> Component.literal("  [" + record.id() + "] npc=" + record.npcId()
                    + " stage=" + record.stage() + " controllingFaction=" + record.controllingFaction()
                    + " pendingWeapon=" + (record.pendingWeapon().isEmpty() ? "none"
                    : record.pendingWeapon().getItem() + " x" + record.pendingWeapon().getCount())
                    + " warehouse=" + record.warehouseSettlementId() + "@"
                    + (record.warehousePos() == null ? "none" : record.warehousePos().toShortString())
                    + " ammoStacks=" + record.ammoStacks().size() + " ammoReleased=" + record.ammoReleased()
                    + " moneyLoot=" + record.moneyLootId() + " " + record.message()), false);
        }
        return service.data().deathRecoveries().size();
    }

    private static int deliver(CommandContext<CommandSourceStack> context) {
        ArmoryService service = serviceOrFail(context.getSource());
        if (service == null) return 0;
        UUID id = UuidArgument.getUuid(context, "recovery");
        try {
            boolean delivered = service.deliverPendingRecovery(id, service.now());
            if (delivered) {
                context.getSource().sendSuccess(() -> Component.literal(PREFIX + "Recovery " + id
                        + " weapon delivered to faction warehouse"), false);
                return 1;
            }
            context.getSource().sendFailure(Component.literal(PREFIX + "Recovery " + id
                    + " has no pending weapon or no capacity available"));
            return 0;
        } catch (SettlementDataException e) {
            context.getSource().sendFailure(Component.literal(PREFIX + "Recovery delivery failed: " + e.getMessage()));
            return 0;
        }
    }
}

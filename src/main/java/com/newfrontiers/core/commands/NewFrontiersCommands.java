package com.newfrontiers.core.commands;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.newfrontiers.economy.EconomyDataException;
import com.newfrontiers.economy.EconomyService;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.economy.ProductionRule;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.npc.NpcDataException;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.npc.NpcService;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/**
 * Administrative debug commands for settlements, NPCs and the Phase 2 economy.
 *
 * <p>All commands require permission level 2. They are development tools, not player-facing UI.
 * No command force-loads a chunk; spawning an NPC requires its home chunk to be loaded already.</p>
 */
public final class NewFrontiersCommands {
    private static final String PREFIX = "[New Frontiers] ";
    private static final int PERMISSION_LEVEL = 2;

    private NewFrontiersCommands() {
    }

    public static void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("newfrontiers")
                .requires(NewFrontiersCommands::hasPermission)
                .then(settlementNode())
                .then(npcNode())
                .then(stockNode())
                .then(economyNode()));
    }

    private static boolean hasPermission(CommandSourceStack source) {
        return source.hasPermission(PERMISSION_LEVEL);
    }

    private static LiteralArgumentBuilder<CommandSourceStack> settlementNode() {
        return Commands.literal("settlement")
                .requires(NewFrontiersCommands::hasPermission)
                .then(Commands.literal("create")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .then(Commands.argument("culture", StringArgumentType.string())
                                        .then(Commands.argument("faction", StringArgumentType.string())
                                                .executes(NewFrontiersCommands::createSettlement)))))
                .then(Commands.literal("list").executes(NewFrontiersCommands::listSettlements))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::inspectSettlement)))
                .then(Commands.literal("delete")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::deleteSettlement)));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> npcNode() {
        return Commands.literal("npc")
                .requires(NewFrontiersCommands::hasPermission)
                .then(Commands.literal("create")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .then(Commands.argument("name", StringArgumentType.string())
                                        .executes(NewFrontiersCommands::createNpc))))
                .then(Commands.literal("list")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::listNpcs)))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::inspectNpc)))
                .then(Commands.literal("spawn")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::spawnNpc)))
                .then(Commands.literal("reconcile")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::reconcileNpc)))
                .then(Commands.literal("delete")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::deleteNpc)));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> stockNode() {
        return Commands.literal("stock")
                .requires(NewFrontiersCommands::hasPermission)
                .then(Commands.literal("list")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::listStock)))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .then(Commands.argument("resource", ResourceLocationArgument.id())
                                        .executes(NewFrontiersCommands::inspectStock))))
                .then(Commands.literal("add")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .then(Commands.argument("resource", ResourceLocationArgument.id())
                                        .then(Commands.argument("amount", IntegerArgumentType.integer(1))
                                                .executes(NewFrontiersCommands::addStock)))))
                .then(Commands.literal("remove")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .then(Commands.argument("resource", ResourceLocationArgument.id())
                                        .then(Commands.argument("amount", IntegerArgumentType.integer(1))
                                                .executes(NewFrontiersCommands::removeStock)))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> economyNode() {
        return Commands.literal("economy")
                .requires(NewFrontiersCommands::hasPermission)
                .then(Commands.literal("inspect")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::inspectEconomy)));
    }

    private static int createSettlement(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        SettlementService service = settlementServiceOrFail(source);
        if (service == null) {
            return 0;
        }

        String name = StringArgumentType.getString(context, "name");
        String culture = StringArgumentType.getString(context, "culture");
        String faction = StringArgumentType.getString(context, "faction");
        BlockPos center = BlockPos.containing(source.getPosition());

        try {
            SettlementRecord record = service.create(
                    name,
                    culture,
                    faction,
                    source.getLevel().dimension(),
                    center,
                    source.getServer().getTickCount());
            source.sendSuccess(
                    () -> Component.literal(PREFIX + "Created settlement '" + record.name() + "' [" + record.id() + "]"
                                    + " at " + record.dimension().location() + " " + record.center().toShortString()
                                    + " (stage=" + record.stage().id() + ", population=" + record.population() + ")")
                            .withStyle(ChatFormatting.GREEN),
                    false);
            return 1;
        } catch (SettlementDataException | IllegalArgumentException e) {
            source.sendFailure(Component.literal(PREFIX + "Create failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int listSettlements(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        SettlementService service = settlementServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        if (!service.isWritable()) {
            source.sendSuccess(
                    () -> Component.literal(PREFIX + "Registry is READ-ONLY: " + service.loadError())
                            .withStyle(ChatFormatting.RED),
                    false);
        }

        List<SettlementRecord> records = service.list();
        if (records.isEmpty()) {
            source.sendSuccess(
                    () -> Component.literal(PREFIX + "No settlements are registered (schema " + service.schemaVersion()
                            + ", quarantined=" + service.rejectedCount() + ")"),
                    false);
            return 1;
        }

        source.sendSuccess(
                () -> Component.literal(PREFIX + "Settlements (" + records.size() + ", schema "
                        + service.schemaVersion() + "):"),
                false);
        for (SettlementRecord record : records) {
            source.sendSuccess(
                    () -> Component.literal(" - " + record.name() + " [" + record.id() + "] "
                            + record.stage().id() + " pop=" + record.population()
                            + " " + record.dimension().location() + " " + record.center().toShortString()),
                    false);
        }
        return records.size();
    }

    private static int inspectSettlement(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        SettlementService service = settlementServiceOrFail(source);
        if (service == null) {
            return 0;
        }

        UUID id = UuidArgument.getUuid(context, "id");
        Optional<SettlementRecord> found = service.get(id);
        if (found.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "No settlement with id " + id));
            return 0;
        }

        SettlementRecord record = found.get();
        source.sendSuccess(() -> Component.literal(PREFIX + "Settlement '" + record.name() + "'"), false);
        sendDetail(source, "id", record.id().toString());
        sendDetail(source, "culture", record.cultureId());
        sendDetail(source, "faction", record.factionId());
        sendDetail(source, "dimension", record.dimension().location().toString());
        sendDetail(source, "center", record.center().getX() + ", " + record.center().getY() + ", "
                + record.center().getZ());
        sendDetail(source, "stage", record.stage().id() + " (" + record.stage().displayName() + ")");
        sendDetail(source, "population", Integer.toString(record.population()));
        sendDetail(source, "foundedTick", Long.toString(record.foundedTick()));
        return 1;
    }

    private static int deleteSettlement(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        SettlementService service = settlementServiceOrFail(source);
        if (service == null) {
            return 0;
        }

        UUID id = UuidArgument.getUuid(context, "id");
        try {
            NpcService.current().ifPresent(npcService -> {
                try {
                    npcService.deleteForSettlement(id, source.getServer());
                } catch (SettlementDataException e) {
                    source.sendFailure(Component.literal(PREFIX + "NPC cleanup failed: " + e.getMessage()));
                }
            });
            Optional<SettlementRecord> removed = service.delete(id);
            if (removed.isEmpty()) {
                source.sendFailure(Component.literal(PREFIX + "No settlement with id " + id));
                return 0;
            }
            SettlementRecord record = removed.get();
            source.sendSuccess(
                    () -> Component.literal(PREFIX + "Deleted settlement '" + record.name() + "' [" + record.id() + "]"
                                    + " and its NPC/economy records")
                            .withStyle(ChatFormatting.YELLOW),
                    false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "Delete failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int createNpc(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        NpcService npcService = npcServiceOrFail(source);
        SettlementService settlementService = settlementServiceOrFail(source);
        if (npcService == null || settlementService == null) {
            return 0;
        }
        UUID settlementId = UuidArgument.getUuid(context, "settlement");
        Optional<SettlementRecord> settlement = settlementService.get(settlementId);
        if (settlement.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "No settlement with id " + settlementId));
            return 0;
        }
        if (!settlement.get().dimension().equals(source.getLevel().dimension())) {
            source.sendFailure(Component.literal(PREFIX + "NPC home must be in the settlement's dimension"));
            return 0;
        }

        String name = StringArgumentType.getString(context, "name");
        BlockPos home = BlockPos.containing(source.getPosition());
        try {
            NpcRecord record = npcService.create(
                    settlementId, name, source.getLevel(), home, source.getServer().getTickCount());
            source.sendSuccess(
                    () -> Component.literal(PREFIX + "Created NPC '" + record.name() + "' [" + record.id() + "]"
                                    + " in settlement " + settlementId + " at " + home.toShortString())
                            .withStyle(ChatFormatting.GREEN),
                    false);
            return 1;
        } catch (NpcDataException | SettlementDataException | IllegalArgumentException e) {
            source.sendFailure(Component.literal(PREFIX + "NPC create failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int listNpcs(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        NpcService npcService = npcServiceOrFail(source);
        SettlementService settlementService = settlementServiceOrFail(source);
        if (npcService == null || settlementService == null) {
            return 0;
        }
        UUID settlementId = UuidArgument.getUuid(context, "settlement");
        if (settlementService.get(settlementId).isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "No settlement with id " + settlementId));
            return 0;
        }
        List<NpcRecord> records = npcService.list(settlementId);
        if (records.isEmpty()) {
            source.sendSuccess(() -> Component.literal(PREFIX + "No NPCs in settlement " + settlementId), false);
            return 1;
        }
        source.sendSuccess(() -> Component.literal(PREFIX + "NPCs in " + settlementId + " (" + records.size() + "):"), false);
        for (NpcRecord record : records) {
            source.sendSuccess(
                    () -> Component.literal(" - " + record.name() + " [" + record.id() + "] "
                            + record.lifeState().id() + " profession="
                            + (record.professionId().isEmpty() ? "<none>" : record.professionId())
                            + " entity=" + (record.entityUuid() == null ? "<none>" : record.entityUuid())),
                    false);
        }
        return records.size();
    }

    private static int inspectNpc(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        NpcService service = npcServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        Optional<NpcRecord> found = service.get(id);
        if (found.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "No NPC with id " + id));
            return 0;
        }
        NpcRecord record = found.get();
        source.sendSuccess(() -> Component.literal(PREFIX + "NPC '" + record.name() + "'"), false);
        sendDetail(source, "id", record.id().toString());
        sendDetail(source, "settlement", record.settlementId().toString());
        sendDetail(source, "culture", record.cultureId());
        sendDetail(source, "faction", record.factionId());
        sendDetail(source, "profession", record.professionId().isEmpty() ? "<none>" : record.professionId());
        sendDetail(source, "dimension", record.dimension().location().toString());
        sendDetail(source, "home", record.homePosition().getX() + ", " + record.homePosition().getY()
                + ", " + record.homePosition().getZ());
        sendDetail(source, "workplace", record.workplacePosition() == null ? "<none>"
                : record.workplacePosition().getX() + ", " + record.workplacePosition().getY()
                        + ", " + record.workplacePosition().getZ());
        sendDetail(source, "lifeState", record.lifeState().id());
        sendDetail(source, "food", Integer.toString(record.needs().get(com.newfrontiers.npc.NpcNeed.FOOD)));
        sendDetail(source, "rest", Integer.toString(record.needs().get(com.newfrontiers.npc.NpcNeed.REST)));
        sendDetail(source, "entityUuid", record.entityUuid() == null ? "<none>" : record.entityUuid().toString());
        sendDetail(source, "createdTick", Long.toString(record.createdTick()));
        return 1;
    }

    private static int spawnNpc(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        NpcService service = npcServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        NpcService.ActionResult result = service.spawn(source.getServer(), id);
        if (result.success()) {
            source.sendSuccess(() -> Component.literal(PREFIX + result.message()).withStyle(ChatFormatting.GREEN), false);
            return 1;
        }
        source.sendFailure(Component.literal(PREFIX + result.message()));
        return 0;
    }

    private static int reconcileNpc(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        NpcService service = npcServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        NpcService.ActionResult result = service.reconcile(source.getServer(), id);
        if (result.success()) {
            source.sendSuccess(() -> Component.literal(PREFIX + result.message()), false);
            return 1;
        }
        source.sendFailure(Component.literal(PREFIX + result.message()));
        return 0;
    }

    private static int deleteNpc(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        NpcService service = npcServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        try {
            Optional<NpcRecord> removed = service.delete(id, source.getServer());
            if (removed.isEmpty()) {
                source.sendFailure(Component.literal(PREFIX + "No NPC with id " + id));
                return 0;
            }
            source.sendSuccess(
                    () -> Component.literal(PREFIX + "Deleted NPC '" + removed.get().name() + "' [" + id + "]")
                            .withStyle(ChatFormatting.YELLOW),
                    false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "NPC delete failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int listStock(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        EconomyService economyService = economyServiceOrFail(source);
        if (economyService == null) {
            return 0;
        }
        UUID settlementId = UuidArgument.getUuid(context, "settlement");
        try {
            SettlementEconomy economy = economyService.economy(settlementId);
            Map<ItemResource, Long> balances = economy.ledger().balances();
            source.sendSuccess(() -> Component.literal(PREFIX + "Stock for settlement " + settlementId
                    + " (" + balances.size() + " resource type(s), abstract ledger):"), false);
            if (balances.isEmpty()) {
                source.sendSuccess(() -> Component.literal("  <empty>"), false);
                return 1;
            }
            for (Map.Entry<ItemResource, Long> entry : balances.entrySet()) {
                long reserved = economy.ledger().reserved(entry.getKey());
                long available = economy.ledger().available(entry.getKey());
                source.sendSuccess(() -> Component.literal("  " + entry.getKey() + " balance=" + entry.getValue()
                        + " reserved=" + reserved + " available=" + available), false);
            }
            return balances.size();
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int inspectStock(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        EconomyService economyService = economyServiceOrFail(source);
        if (economyService == null) {
            return 0;
        }
        UUID settlementId = UuidArgument.getUuid(context, "settlement");
        try {
            ItemResource resource = ItemResource.of(ResourceLocationArgument.getId(context, "resource"));
            SettlementEconomy economy = economyService.economy(settlementId);
            source.sendSuccess(() -> Component.literal(PREFIX + "Stock " + resource + " in " + settlementId), false);
            sendDetail(source, "balance", Long.toString(economy.ledger().balance(resource)));
            sendDetail(source, "reserved", Long.toString(economy.ledger().reserved(resource)));
            sendDetail(source, "available", Long.toString(economy.ledger().available(resource)));
            return 1;
        } catch (SettlementDataException | IllegalArgumentException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int addStock(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        EconomyService economyService = economyServiceOrFail(source);
        if (economyService == null) {
            return 0;
        }
        UUID settlementId = UuidArgument.getUuid(context, "settlement");
        try {
            ItemResource resource = ItemResource.of(ResourceLocationArgument.getId(context, "resource"));
            int amount = IntegerArgumentType.getInteger(context, "amount");
            economyService.addStock(settlementId, resource, amount);
            source.sendSuccess(() -> Component.literal(PREFIX + "DEBUG: added " + amount + " " + resource
                    + " to abstract stock of " + settlementId).withStyle(ChatFormatting.YELLOW), false);
            return 1;
        } catch (SettlementDataException | EconomyDataException | IllegalArgumentException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int removeStock(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        EconomyService economyService = economyServiceOrFail(source);
        if (economyService == null) {
            return 0;
        }
        UUID settlementId = UuidArgument.getUuid(context, "settlement");
        try {
            ItemResource resource = ItemResource.of(ResourceLocationArgument.getId(context, "resource"));
            int amount = IntegerArgumentType.getInteger(context, "amount");
            economyService.removeStock(settlementId, resource, amount);
            source.sendSuccess(() -> Component.literal(PREFIX + "DEBUG: removed " + amount + " " + resource
                    + " from abstract stock of " + settlementId).withStyle(ChatFormatting.YELLOW), false);
            return 1;
        } catch (SettlementDataException | EconomyDataException | IllegalArgumentException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int inspectEconomy(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        EconomyService economyService = economyServiceOrFail(source);
        if (economyService == null) {
            return 0;
        }
        UUID settlementId = UuidArgument.getUuid(context, "settlement");
        try {
            SettlementEconomy economy = economyService.economy(settlementId);
            source.sendSuccess(() -> Component.literal(PREFIX + "Economy for settlement " + settlementId), false);
            for (Map.Entry<ItemResource, Long> entry : economy.ledger().balances().entrySet()) {
                sendDetail(source, entry.getKey().toString(), "balance=" + entry.getValue()
                        + " reserved=" + economy.ledger().reserved(entry.getKey())
                        + " available=" + economy.ledger().available(entry.getKey()));
            }
            for (ProductionRule rule : economy.rules()) {
                sendDetail(source, rule.id(), rule.inputs() + " -> " + rule.outputs()
                        + " every " + rule.intervalTicks() + " ticks, enabled=" + rule.enabled());
            }
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static SettlementService settlementServiceOrFail(CommandSourceStack source) {
        Optional<SettlementService> service = SettlementService.current();
        if (service.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Settlement registry is not loaded"));
            return null;
        }
        return service.get();
    }

    private static NpcService npcServiceOrFail(CommandSourceStack source) {
        Optional<NpcService> service = NpcService.current();
        if (service.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "NPC service is not loaded"));
            return null;
        }
        return service.get();
    }

    private static EconomyService economyServiceOrFail(CommandSourceStack source) {
        Optional<EconomyService> service = EconomyService.current();
        if (service.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Economy service is not loaded"));
            return null;
        }
        return service.get();
    }

    private static void sendDetail(CommandSourceStack source, String key, String value) {
        source.sendSuccess(() -> Component.literal("  " + key + ": " + value), false);
    }
}

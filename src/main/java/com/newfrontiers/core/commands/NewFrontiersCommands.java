package com.newfrontiers.core.commands;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.newfrontiers.economy.EconomyDataException;
import com.newfrontiers.economy.EconomyService;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.economy.ProductionRule;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.npc.NpcDataException;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.npc.NpcService;
import com.newfrontiers.politics.CultureProfile;
import com.newfrontiers.politics.Diagnostic;
import com.newfrontiers.politics.DiagnosticSeverity;
import com.newfrontiers.politics.DiplomacyService;
import com.newfrontiers.politics.IdentityValidator;
import com.newfrontiers.politics.PoliticalBloc;
import com.newfrontiers.politics.PoliticalRegistry;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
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
                .then(economyNode())
                .then(blocNode())
                .then(cultureNode())
                .then(diplomacyNode())
                .then(diagnosticsNode()));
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
                                        .suggests(NewFrontiersCommands::suggestCultures)
                                        .executes(NewFrontiersCommands::createSettlement)
                                        .then(Commands.argument("faction", StringArgumentType.string())
                                                .suggests(NewFrontiersCommands::suggestBlocs)
                                                .executes(NewFrontiersCommands::createSettlementExplicit)))))
                .then(Commands.literal("list").executes(NewFrontiersCommands::listSettlements))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::inspectSettlement)))
                .then(Commands.literal("identity")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::settlementIdentity)))
                .then(Commands.literal("setculture")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .then(Commands.argument("culture", StringArgumentType.string())
                                        .suggests(NewFrontiersCommands::suggestCultures)
                                        .executes(NewFrontiersCommands::setSettlementCulture))))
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
                .then(Commands.literal("identity")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::npcIdentity)))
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

    private static LiteralArgumentBuilder<CommandSourceStack> blocNode() {
        return Commands.literal("bloc")
                .requires(NewFrontiersCommands::hasPermission)
                .then(Commands.literal("list").executes(NewFrontiersCommands::listBlocs))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("id", ResourceLocationArgument.id())
                                .executes(NewFrontiersCommands::inspectBloc)));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> cultureNode() {
        return Commands.literal("culture")
                .requires(NewFrontiersCommands::hasPermission)
                .then(Commands.literal("list").executes(NewFrontiersCommands::listCultures))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("id", ResourceLocationArgument.id())
                                .executes(NewFrontiersCommands::inspectCulture)));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> diplomacyNode() {
        return Commands.literal("diplomacy")
                .requires(NewFrontiersCommands::hasPermission)
                .then(Commands.literal("list").executes(NewFrontiersCommands::listDiplomacy))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("a", ResourceLocationArgument.id())
                                .then(Commands.argument("b", ResourceLocationArgument.id())
                                        .executes(NewFrontiersCommands::inspectDiplomacy))))
                .then(Commands.literal("set")
                        .then(Commands.argument("a", ResourceLocationArgument.id())
                                .then(Commands.argument("b", ResourceLocationArgument.id())
                                        .then(Commands.argument("value", IntegerArgumentType.integer(-100, 100))
                                                .executes(NewFrontiersCommands::setDiplomacy)))))
                .then(Commands.literal("adjust")
                        .then(Commands.argument("a", ResourceLocationArgument.id())
                                .then(Commands.argument("b", ResourceLocationArgument.id())
                                        .then(Commands.argument("delta", IntegerArgumentType.integer(-200, 200))
                                                .executes(NewFrontiersCommands::adjustDiplomacy)))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> diagnosticsNode() {
        return Commands.literal("diagnostics")
                .requires(NewFrontiersCommands::hasPermission)
                .then(Commands.literal("cultures").executes(NewFrontiersCommands::diagnosticsCultures))
                .then(Commands.literal("blocs").executes(NewFrontiersCommands::diagnosticsBlocs))
                .then(Commands.literal("diplomacy").executes(NewFrontiersCommands::diagnosticsDiplomacy))
                .then(Commands.literal("all").executes(NewFrontiersCommands::diagnosticsAll));
    }

    private static int createSettlement(CommandContext<CommandSourceStack> context) {
        return createSettlementInternal(context, false);
    }

    private static int createSettlementExplicit(CommandContext<CommandSourceStack> context) {
        return createSettlementInternal(context, true);
    }

    private static int createSettlementInternal(CommandContext<CommandSourceStack> context, boolean explicitBloc) {
        CommandSourceStack source = context.getSource();
        SettlementService service = settlementServiceOrFail(source);
        if (service == null) {
            return 0;
        }

        String name = StringArgumentType.getString(context, "name");
        String culture = StringArgumentType.getString(context, "culture");
        BlockPos center = BlockPos.containing(source.getPosition());

        try {
            SettlementRecord record = explicitBloc
                    ? service.create(name, culture, StringArgumentType.getString(context, "faction"),
                            source.getLevel().dimension(), center, source.getServer().getTickCount())
                    : service.create(name, culture, source.getLevel().dimension(), center,
                            source.getServer().getTickCount());
            source.sendSuccess(
                    () -> Component.literal(PREFIX + "Created settlement '" + record.name() + "' [" + record.id() + "]"
                                    + " at " + record.dimension().location() + " " + record.center().toShortString()
                                    + " (culture=" + record.cultureId() + ", bloc=" + record.blocId()
                                    + ", stage=" + record.stage().id() + ", population=" + record.population() + ")")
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

    private static int settlementIdentity(CommandContext<CommandSourceStack> context) {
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
        ResourceLocation culture = ResourceLocation.tryParse(record.cultureId());
        ResourceLocation bloc = ResourceLocation.tryParse(record.blocId());
        PoliticalRegistry.IdentityResult identity =
                PoliticalRegistry.current().validateIdentity(culture, bloc);
        source.sendSuccess(() -> Component.literal(PREFIX + "Settlement identity for " + record.name()), false);
        sendDetail(source, "culture", record.cultureId());
        sendDetail(source, "bloc", record.blocId());
        sendDetail(source, "status", identity.status().toString());
        sendDetail(source, "resolvedCulture", identity.resolvedCulture() == null
                ? "<none>" : identity.resolvedCulture().toString());
        sendDetail(source, "diagnostic", identity.message().isBlank() ? "<none>" : identity.message());
        return 1;
    }

    private static int setSettlementCulture(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        SettlementService service = settlementServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        String culture = StringArgumentType.getString(context, "culture");
        Optional<SettlementRecord> found = service.get(id);
        if (found.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "No settlement with id " + id));
            return 0;
        }
        ResourceLocation raw = ResourceLocation.tryParse(com.newfrontiers.settlement.ContentIds.normalize(culture));
        Optional<CultureProfile> profile = raw == null ? Optional.empty()
                : PoliticalRegistry.current().culture(raw);
        if (profile.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Unknown culture: " + culture));
            return 0;
        }
        NpcService npcService = NpcService.current().orElse(null);
        if (npcService != null) {
            for (NpcRecord npc : npcService.list(id)) {
                ResourceLocation npcCulture = ResourceLocation.tryParse(npc.cultureId());
                ResourceLocation resolvedNpcCulture = PoliticalRegistry.current().resolveCultureId(npcCulture);
                ResourceLocation resolvedTarget = profile.get().id();
                if (resolvedNpcCulture != null && (!resolvedNpcCulture.equals(resolvedTarget)
                        || !npc.blocId().equals(profile.get().blocId().toString()))) {
                    source.sendFailure(Component.literal(PREFIX
                            + "Cannot change culture: NPC " + npc.id() + " has culture " + npc.cultureId()
                            + "; culture conversion is out of Phase 3 scope"));
                    return 0;
                }
            }
        }
        try {
            SettlementRecord updated = service.setCulture(id, culture);
            source.sendSuccess(() -> Component.literal(PREFIX + "Settlement culture set to "
                    + updated.cultureId() + ", bloc " + updated.blocId()).withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "Set culture failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int npcIdentity(CommandContext<CommandSourceStack> context) {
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
        NpcRecord npc = found.get();
        ResourceLocation culture = ResourceLocation.tryParse(npc.cultureId());
        ResourceLocation bloc = ResourceLocation.tryParse(npc.blocId());
        PoliticalRegistry.IdentityResult identity =
                PoliticalRegistry.current().validateIdentity(culture, bloc);
        source.sendSuccess(() -> Component.literal(PREFIX + "NPC identity for " + npc.name()), false);
        sendDetail(source, "settlement", npc.settlementId().toString());
        sendDetail(source, "culture", npc.cultureId());
        sendDetail(source, "bloc", npc.blocId());
        sendDetail(source, "status", identity.status().toString());
        sendDetail(source, "diagnostic", identity.message().isBlank() ? "<none>" : identity.message());
        return 1;
    }

    private static int listBlocs(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        List<PoliticalBloc> blocs = PoliticalRegistry.current().blocs();
        source.sendSuccess(() -> Component.literal(PREFIX + "Political blocs (" + blocs.size() + "):"), false);
        for (PoliticalBloc bloc : blocs) {
            source.sendSuccess(() -> Component.literal(" - " + bloc.id() + " | " + bloc.displayName()
                    + " | cultures=" + bloc.cultures()), false);
        }
        return blocs.size();
    }

    private static int inspectBloc(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ResourceLocation id = ResourceLocationArgument.getId(context, "id");
        Optional<PoliticalBloc> found = PoliticalRegistry.current().bloc(id);
        if (found.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Unknown bloc: " + id));
            return 0;
        }
        PoliticalBloc bloc = found.get();
        source.sendSuccess(() -> Component.literal(PREFIX + "Bloc " + bloc.displayName()), false);
        sendDetail(source, "id", bloc.id().toString());
        sendDetail(source, "description", bloc.description());
        sendDetail(source, "cultures", bloc.cultures().toString());
        sendDetail(source, "version", Integer.toString(bloc.version()));
        sendDetail(source, "source", bloc.source());
        return 1;
    }

    private static int listCultures(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        List<CultureProfile> cultures = PoliticalRegistry.current().cultures();
        source.sendSuccess(() -> Component.literal(PREFIX + "Cultural profiles (" + cultures.size() + "):"), false);
        for (CultureProfile culture : cultures) {
            source.sendSuccess(() -> Component.literal(" - " + culture.id() + " | " + culture.displayName()
                    + " | bloc=" + culture.blocId() + " | preferences=" + culture.preferences()), false);
        }
        return cultures.size();
    }

    private static int inspectCulture(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ResourceLocation id = ResourceLocationArgument.getId(context, "id");
        Optional<CultureProfile> found = PoliticalRegistry.current().culture(id);
        if (found.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Unknown culture: " + id));
            return 0;
        }
        CultureProfile culture = found.get();
        source.sendSuccess(() -> Component.literal(PREFIX + "Culture " + culture.displayName()), false);
        sendDetail(source, "id", culture.id().toString());
        sendDetail(source, "bloc", culture.blocId().toString());
        sendDetail(source, "description", culture.description());
        sendDetail(source, "preferences", culture.preferences().toString());
        sendDetail(source, "version", Integer.toString(culture.version()));
        sendDetail(source, "source", culture.source());
        return 1;
    }

    private static int listDiplomacy(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        DiplomacyService service = diplomacyServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        List<DiplomacyService.RelationView> views = service.snapshot();
        source.sendSuccess(() -> Component.literal(PREFIX + "Diplomatic relations (" + views.size() + "):"), false);
        for (DiplomacyService.RelationView view : views) {
            source.sendSuccess(() -> Component.literal(" - " + view.a() + " <-> " + view.b() + " = "
                    + view.value() + (view.stored() ? " (persisted)" : " (default " + view.defaultValue() + ")")), false);
        }
        return views.size();
    }

    private static int inspectDiplomacy(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        DiplomacyService service = diplomacyServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        ResourceLocation a = ResourceLocationArgument.getId(context, "a");
        ResourceLocation b = ResourceLocationArgument.getId(context, "b");
        try {
            service.validatePair(a, b);
            source.sendSuccess(() -> Component.literal(PREFIX + "Diplomacy " + a + " <-> " + b), false);
            sendDetail(source, "value", Integer.toString(service.relation(a, b)));
            sendDetail(source, "source", service.isStored(a, b) ? "persistent world state"
                    : "default " + PoliticalRegistry.current().defaultRelation(a, b));
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int setDiplomacy(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        DiplomacyService service = diplomacyServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        ResourceLocation a = ResourceLocationArgument.getId(context, "a");
        ResourceLocation b = ResourceLocationArgument.getId(context, "b");
        int value = IntegerArgumentType.getInteger(context, "value");
        try {
            DiplomacyService.RelationChange change = service.set(a, b, value);
            source.sendSuccess(() -> Component.literal(PREFIX + "Diplomacy " + a + " <-> " + b
                    + " set from " + change.oldValue() + " to " + change.newValue())
                    .withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int adjustDiplomacy(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        DiplomacyService service = diplomacyServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        ResourceLocation a = ResourceLocationArgument.getId(context, "a");
        ResourceLocation b = ResourceLocationArgument.getId(context, "b");
        int delta = IntegerArgumentType.getInteger(context, "delta");
        try {
            DiplomacyService.RelationChange change = service.adjust(a, b, delta);
            source.sendSuccess(() -> Component.literal(PREFIX + "Diplomacy " + a + " <-> " + b
                    + " changed from " + change.oldValue() + " to " + change.newValue()
                    + " (applied " + change.appliedDelta() + ")").withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int diagnosticsCultures(CommandContext<CommandSourceStack> context) {
        return printDiagnostics(context, "cultures", "culture");
    }

    private static int diagnosticsBlocs(CommandContext<CommandSourceStack> context) {
        return printDiagnostics(context, "blocs", "bloc");
    }

    private static int diagnosticsDiplomacy(CommandContext<CommandSourceStack> context) {
        return printDiagnostics(context, "diplomacy", "diplomacy");
    }

    private static int diagnosticsAll(CommandContext<CommandSourceStack> context) {
        return printDiagnostics(context, "all", "");
    }

    private static int printDiagnostics(CommandContext<CommandSourceStack> context, String label, String filter) {
        CommandSourceStack source = context.getSource();
        SettlementService settlements = settlementServiceOrFail(source);
        if (settlements == null) {
            return 0;
        }
        List<Diagnostic> diagnostics = IdentityValidator.inspect(
                settlements.worldData(), PoliticalRegistry.current()).stream()
                .filter(diagnostic -> filter.isBlank()
                        || diagnostic.message().toLowerCase(java.util.Locale.ROOT).contains(filter)
                        || diagnostic.subject().toLowerCase(java.util.Locale.ROOT).contains(filter))
                .toList();
        source.sendSuccess(() -> Component.literal(PREFIX + "Diagnostics: " + label + " (" + diagnostics.size() + ")"), false);
        if (diagnostics.isEmpty()) {
            source.sendSuccess(() -> Component.literal("  <none>"), false);
        }
        for (Diagnostic diagnostic : diagnostics) {
            source.sendSuccess(() -> Component.literal("  " + diagnostic), false);
        }
        return diagnostics.size();
    }

    private static DiplomacyService diplomacyServiceOrFail(CommandSourceStack source) {
        Optional<DiplomacyService> service = DiplomacyService.current();
        if (service.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Diplomacy service is not loaded"));
            return null;
        }
        return service.get();
    }

    private static CompletableFuture<Suggestions> suggestCultures(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        for (CultureProfile culture : PoliticalRegistry.current().cultures()) {
            builder.suggest(culture.id().toString());
        }
        return builder.buildFuture();
    }

    private static CompletableFuture<Suggestions> suggestBlocs(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        for (PoliticalBloc bloc : PoliticalRegistry.current().blocs()) {
            builder.suggest(bloc.id().toString());
        }
        return builder.buildFuture();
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

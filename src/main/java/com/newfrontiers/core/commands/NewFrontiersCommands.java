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
import com.newfrontiers.construction.BuildingDefinition;
import com.newfrontiers.construction.BuildingRegistry;
import com.newfrontiers.construction.ConstructionProject;
import com.newfrontiers.construction.ConstructionService;
import com.newfrontiers.construction.FarmRecord;
import com.newfrontiers.construction.FarmService;
import com.newfrontiers.construction.ProjectStatus;
import com.newfrontiers.construction.StructureBlueprint;
import com.newfrontiers.construction.WorkerAssignment;
import com.newfrontiers.integration.IntegrationRegistry;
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
import com.newfrontiers.settlement.SettlementStage;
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
                .then(buildingNode())
                .then(constructionNode())
                .then(farmNode())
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
                .then(Commands.literal("setstage")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .then(Commands.argument("stage", StringArgumentType.string())
                                        .suggests(NewFrontiersCommands::suggestStages)
                                        .executes(NewFrontiersCommands::setSettlementStage))))
                .then(Commands.literal("delete")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::deleteSettlement)))
                .then(Commands.literal("plan")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::planSettlement)
                                .then(Commands.argument("building", ResourceLocationArgument.id())
                                        .suggests(NewFrontiersCommands::suggestBuildings)
                                        .executes(NewFrontiersCommands::planSettlementBuilding))))
                .then(Commands.literal("projects")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::listSettlementProjects)));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> buildingNode() {
        return Commands.literal("building")
                .requires(NewFrontiersCommands::hasPermission)
                .then(Commands.literal("list").executes(NewFrontiersCommands::listBuildings))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("id", ResourceLocationArgument.id())
                                .suggests(NewFrontiersCommands::suggestBuildings)
                                .executes(NewFrontiersCommands::inspectBuilding)))
                .then(Commands.literal("validate")
                        .then(Commands.argument("id", ResourceLocationArgument.id())
                                .suggests(NewFrontiersCommands::suggestBuildings)
                                .executes(NewFrontiersCommands::validateBuilding)))
                .then(Commands.literal("place")
                        .then(Commands.argument("id", ResourceLocationArgument.id())
                                .suggests(NewFrontiersCommands::suggestBuildings)
                                .then(Commands.argument("settlement", UuidArgument.uuid())
                                        .executes(NewFrontiersCommands::placeBuilding))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> constructionNode() {
        return Commands.literal("construction")
                .requires(NewFrontiersCommands::hasPermission)
                .then(Commands.literal("status").executes(NewFrontiersCommands::constructionStatus))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::inspectProject)))
                .then(Commands.literal("pause")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::pauseProject)))
                .then(Commands.literal("resume")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::resumeProject)))
                .then(Commands.literal("cancel")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::cancelProject)))
                .then(Commands.literal("advance")
                        .executes(NewFrontiersCommands::advanceConstruction))
                .then(Commands.literal("assign")
                        .then(Commands.argument("project", UuidArgument.uuid())
                                .then(Commands.argument("npc", UuidArgument.uuid())
                                        .executes(NewFrontiersCommands::assignWorker)
                                        .then(Commands.argument("role", StringArgumentType.word())
                                                .executes(NewFrontiersCommands::assignWorkerWithRole)))))
                .then(Commands.literal("workers")
                        .then(Commands.argument("project", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::listProjectWorkers)))
                .then(Commands.literal("release")
                        .then(Commands.argument("assignment", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::releaseWorker)));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> farmNode() {
        return Commands.literal("farm")
                .requires(NewFrontiersCommands::hasPermission)
                .then(Commands.literal("list").executes(NewFrontiersCommands::listFarms))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::inspectFarm)))
                .then(Commands.literal("status")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::inspectFarm)))
                .then(Commands.literal("collect")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::collectFarm)))
                .then(Commands.literal("monitor").executes(NewFrontiersCommands::monitorFarms));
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
                .then(Commands.literal("buildings").executes(NewFrontiersCommands::diagnosticsBuildings))
                .then(Commands.literal("construction").executes(NewFrontiersCommands::diagnosticsConstruction))
                .then(Commands.literal("farms").executes(NewFrontiersCommands::diagnosticsFarms))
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

    private static int setSettlementStage(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        SettlementService service = settlementServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        String stageId = StringArgumentType.getString(context, "stage");
        SettlementStage stage = SettlementStage.byId(stageId).orElse(null);
        if (stage == null) {
            source.sendFailure(Component.literal(PREFIX + "Unknown stage: " + stageId));
            return 0;
        }
        try {
            SettlementRecord updated = service.setStage(id, stage);
            source.sendSuccess(() -> Component.literal(PREFIX + "Settlement stage set to "
                    + updated.stage().id()).withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "Set stage failed: " + e.getMessage()));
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

    private static int planSettlement(CommandContext<CommandSourceStack> context) {
        return planSettlementInternal(context, null);
    }

    private static int planSettlementBuilding(CommandContext<CommandSourceStack> context) {
        return planSettlementInternal(context, ResourceLocationArgument.getId(context, "building"));
    }

    private static int planSettlementInternal(
            CommandContext<CommandSourceStack> context, ResourceLocation buildingId) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID settlementId = UuidArgument.getUuid(context, "id");
        try {
            ConstructionProject project = service.plan(settlementId, buildingId);
            source.sendSuccess(() -> Component.literal(PREFIX + "Planned " + project.buildingId()
                    + " [" + project.id() + "] at " + project.origin().toShortString()
                    + " status=" + project.status()).withStyle(ChatFormatting.GREEN), false);
            sendDetail(source, "storage", project.storagePos().toShortString());
            sendDetail(source, "message", project.message());
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "Plan failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int listSettlementProjects(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID settlementId = UuidArgument.getUuid(context, "id");
        List<ConstructionProject> projects = service.worldData().projectsForSettlement(settlementId);
        source.sendSuccess(() -> Component.literal(PREFIX + "Projects for " + settlementId
                + " (" + projects.size() + "):"), false);
        if (projects.isEmpty()) {
            source.sendSuccess(() -> Component.literal("  <none>"), false);
        }
        for (ConstructionProject project : projects) {
            source.sendSuccess(() -> Component.literal(" - [" + project.id() + "] "
                    + project.buildingId() + " " + project.status()
                    + " progress=" + project.blockIndex()
                    + " at " + project.origin().toShortString()
                    + (project.message().isBlank() ? "" : " | " + project.message())), false);
        }
        return projects.size();
    }

    private static int listBuildings(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        List<BuildingDefinition> definitions = BuildingRegistry.current().definitions();
        source.sendSuccess(() -> Component.literal(PREFIX + "Building definitions ("
                + definitions.size() + "):"), false);
        for (BuildingDefinition definition : definitions) {
            source.sendSuccess(() -> Component.literal(" - " + definition.id()
                    + " | " + definition.category()
                    + " | stage=" + definition.requiredStage().id()
                    + " | create=" + definition.requiresCreate()
                    + " | size=" + definition.structure().size().getX() + "x"
                    + definition.structure().size().getY() + "x"
                    + definition.structure().size().getZ()), false);
        }
        return definitions.size();
    }

    private static int inspectBuilding(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ResourceLocation id = ResourceLocationArgument.getId(context, "id");
        BuildingDefinition definition = BuildingRegistry.current().get(id).orElse(null);
        if (definition == null) {
            source.sendFailure(Component.literal(PREFIX + "Unknown building: " + id));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(PREFIX + "Building " + definition.id()), false);
        sendDetail(source, "name", definition.displayName());
        sendDetail(source, "category", definition.category().toString());
        sendDetail(source, "stage", definition.requiredStage().id());
        sendDetail(source, "cultures", definition.compatibleCultures().toString());
        sendDetail(source, "blocs", definition.compatibleBlocs().toString());
        sendDetail(source, "placement", definition.placementPolicy().toString());
        sendDetail(source, "unique", Boolean.toString(definition.unique()));
        sendDetail(source, "requiresCreate", Boolean.toString(definition.requiresCreate()));
        sendDetail(source, "createLoaded", Boolean.toString(
                IntegrationRegistry.isLoaded(IntegrationRegistry.CREATE)));
        sendDetail(source, "size", definition.structure().size().getX() + "x"
                + definition.structure().size().getY() + "x" + definition.structure().size().getZ());
        sendDetail(source, "blocks", Integer.toString(definition.structure().blocks().size()));
        sendDetail(source, "materials", definition.materials().toString());
        if (definition.isFarm()) {
            sendDetail(source, "farmOutput", definition.farmSpec().outputOffset().toShortString());
            sendDetail(source, "farmRequired", definition.farmSpec().requiredBlocks().toString());
        }
        return 1;
    }

    private static int validateBuilding(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ResourceLocation id = ResourceLocationArgument.getId(context, "id");
        BuildingDefinition definition = BuildingRegistry.current().get(id).orElse(null);
        if (definition == null) {
            source.sendFailure(Component.literal(PREFIX + "Unknown building: " + id));
            return 0;
        }
        List<String> problems = new java.util.ArrayList<>();
        for (StructureBlueprint.BlockPlacement block : definition.structure().blocks()) {
            ResourceLocation blockId = ResourceLocation.tryParse(
                    StructureBlueprint.itemIdFor(block.blockState()));
            if (blockId == null) {
                problems.add("invalid block id " + block.blockState());
            } else if (!net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(
                    net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(blockId)).equals(blockId)) {
                problems.add("unregistered block " + blockId);
            }
        }
        for (var resource : definition.materials().keySet()) {
            if (!net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(
                    net.minecraft.core.registries.BuiltInRegistries.ITEM.get(resource.itemId()))
                    .equals(resource.itemId())) {
                problems.add("unregistered item " + resource.itemId());
            }
        }
        if (definition.requiresCreate() && !IntegrationRegistry.isLoaded(IntegrationRegistry.CREATE)) {
            problems.add("requires Create, which is not loaded (dependency-blocked)");
        }
        source.sendSuccess(() -> Component.literal(PREFIX + "Validation for " + id + ": "
                + (problems.isEmpty() ? "PASS" : problems.size() + " problem(s)"))
                .withStyle(problems.isEmpty() ? ChatFormatting.GREEN : ChatFormatting.RED), false);
        for (String problem : problems) {
            source.sendSuccess(() -> Component.literal("  - " + problem), false);
        }
        return problems.isEmpty() ? 1 : 0;
    }

    private static int placeBuilding(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        ResourceLocation buildingId = ResourceLocationArgument.getId(context, "id");
        UUID settlementId = UuidArgument.getUuid(context, "settlement");
        try {
            ConstructionProject project = service.plan(settlementId, buildingId);
            source.sendSuccess(() -> Component.literal(PREFIX + "DEBUG: planned " + buildingId
                    + " [" + project.id() + "] status=" + project.status()), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "Placement failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int constructionStatus(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        List<ConstructionProject> projects = service.worldData().projects();
        source.sendSuccess(() -> Component.literal(PREFIX + "Construction projects: " + projects.size()
                + " (active " + service.activeCount() + ")"), false);
        for (ProjectStatus status : ProjectStatus.values()) {
            long count = projects.stream().filter(project -> project.status() == status).count();
            if (count > 0) {
                source.sendSuccess(() -> Component.literal("  " + status + ": " + count), false);
            }
        }
        sendDetail(source, "buildings", Integer.toString(service.worldData().buildings().size()));
        sendDetail(source, "definitions", Integer.toString(service.registry().definitions().size()));
        return projects.size();
    }

    private static int inspectProject(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        ConstructionProject project = service.project(id).orElse(null);
        if (project == null) {
            source.sendFailure(Component.literal(PREFIX + "Unknown project: " + id));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(PREFIX + "Project " + project.id()), false);
        sendDetail(source, "settlement", project.settlementId().toString());
        sendDetail(source, "building", project.buildingId().toString());
        sendDetail(source, "definition", service.registry().get(project.buildingId()).isPresent()
                ? "available" : "UNAVAILABLE (project preserved)");
        sendDetail(source, "status", project.status().toString());
        sendDetail(source, "origin", project.origin().toShortString());
        sendDetail(source, "storage", project.storagePos().toShortString());
        sendDetail(source, "progress", project.blockIndex() + " block operation(s)");
        sendDetail(source, "required", project.requiredMaterials().toString());
        sendDetail(source, "consumed", project.consumedMaterials().toString());
        sendDetail(source, "message", project.message().isBlank() ? "<none>" : project.message());
        return 1;
    }

    private static int pauseProject(CommandContext<CommandSourceStack> context) {
        return changeProject(context, "pause");
    }

    private static int resumeProject(CommandContext<CommandSourceStack> context) {
        return changeProject(context, "resume");
    }

    private static int cancelProject(CommandContext<CommandSourceStack> context) {
        return changeProject(context, "cancel");
    }

    private static int changeProject(CommandContext<CommandSourceStack> context, String action) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        try {
            ConstructionProject project = switch (action) {
                case "pause" -> service.pause(id);
                case "resume" -> service.resume(id);
                case "cancel" -> service.cancel(id);
                default -> throw new SettlementDataException("unknown action " + action);
            };
            source.sendSuccess(() -> Component.literal(PREFIX + "Project " + id + " -> "
                    + project.status()).withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int advanceConstruction(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        service.processOnce(1, 8);
        source.sendSuccess(() -> Component.literal(PREFIX + "DEBUG: advanced one bounded construction batch")
                .withStyle(ChatFormatting.YELLOW), false);
        return 1;
    }

    private static int assignWorker(CommandContext<CommandSourceStack> context) {
        return assignWorkerInternal(context, "builder");
    }

    private static int assignWorkerWithRole(CommandContext<CommandSourceStack> context) {
        return assignWorkerInternal(context, StringArgumentType.getString(context, "role"));
    }

    private static int assignWorkerInternal(CommandContext<CommandSourceStack> context, String role) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID projectId = UuidArgument.getUuid(context, "project");
        UUID npcId = UuidArgument.getUuid(context, "npc");
        try {
            WorkerAssignment assignment = service.assignWorker(projectId, npcId, role);
            source.sendSuccess(() -> Component.literal(PREFIX + "DEBUG: assigned NPC " + npcId
                    + " to project " + projectId + " as " + assignment.role()
                    + " [" + assignment.id() + "] (administrative record only)")
                    .withStyle(ChatFormatting.YELLOW), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "Assign failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int listProjectWorkers(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID projectId = UuidArgument.getUuid(context, "project");
        List<WorkerAssignment> workers = service.workersForProject(projectId);
        source.sendSuccess(() -> Component.literal(PREFIX + "Workers for project " + projectId
                + " (" + workers.size() + "):"), false);
        if (workers.isEmpty()) {
            source.sendSuccess(() -> Component.literal("  <none>"), false);
        }
        for (WorkerAssignment worker : workers) {
            source.sendSuccess(() -> Component.literal(" - [" + worker.id() + "] npc="
                    + worker.npcId() + " role=" + worker.role() + " status=" + worker.status()), false);
        }
        return workers.size();
    }

    private static int releaseWorker(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID assignmentId = UuidArgument.getUuid(context, "assignment");
        try {
            WorkerAssignment released = service.releaseWorker(assignmentId);
            source.sendSuccess(() -> Component.literal(PREFIX + "Released worker assignment "
                    + released.id()).withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "Release failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int listFarms(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        List<FarmRecord> farms = service.worldData().farms();
        source.sendSuccess(() -> Component.literal(PREFIX + "Farms (" + farms.size() + "):"), false);
        if (farms.isEmpty()) {
            source.sendSuccess(() -> Component.literal("  <none>"), false);
        }
        for (FarmRecord farm : farms) {
            source.sendSuccess(() -> Component.literal(" - [" + farm.id() + "] "
                    + farm.buildingId() + " " + farm.status()
                    + " output=" + farm.outputPos().toShortString()), false);
        }
        return farms.size();
    }

    private static int inspectFarm(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        FarmService service = farmServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        FarmRecord stored = service.data().farm(id).orElse(null);
        if (stored == null) {
            source.sendFailure(Component.literal(PREFIX + "Unknown farm: " + id));
            return 0;
        }
        FarmRecord farm = service.observe(stored,
                com.newfrontiers.core.simulation.SimulationClock.ticksThisSession());
        try {
            service.persist(farm);
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(PREFIX + "Farm " + farm.id()
                + " status=" + farm.status()), false);
        sendDetail(source, "settlement", farm.settlementId().toString());
        sendDetail(source, "building", farm.buildingId().toString());
        sendDetail(source, "origin", farm.origin().toShortString());
        sendDetail(source, "output", farm.outputPos().toShortString());
        sendDetail(source, "observedOutput", farm.lastObservedOutput().toString());
        sendDetail(source, "checkedTick", Long.toString(farm.lastCheckedTick()));
        return 1;
    }

    private static int collectFarm(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        FarmService service = farmServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        try {
            FarmService.TransferResult result = service.collect(id, 64);
            source.sendSuccess(() -> Component.literal(PREFIX + "Collected " + result.moved()
                    + " real item(s) from farm " + id + ": " + result.byResource())
                    .withStyle(ChatFormatting.GREEN), false);
            return result.moved();
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "Collect failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int monitorFarms(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        FarmService service = farmServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        try {
            service.monitorOnce(8);
            source.sendSuccess(() -> Component.literal(PREFIX + "DEBUG: monitored up to 8 farm(s)"), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int diagnosticsBuildings(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        BuildingRegistry registry = BuildingRegistry.current();
        source.sendSuccess(() -> Component.literal(PREFIX + "Building diagnostics: "
                + registry.definitions().size() + " definition(s), "
                + registry.diagnostics().size() + " diagnostic(s)"), false);
        for (BuildingRegistry.DiagnosticBuilding diagnostic : registry.diagnostics()) {
            source.sendSuccess(() -> Component.literal("  " + diagnostic), false);
        }
        return registry.diagnostics().size();
    }

    private static int diagnosticsConstruction(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        List<ConstructionProject> projects = service.worldData().projects();
        source.sendSuccess(() -> Component.literal(PREFIX + "Construction diagnostics: "
                + projects.size() + " project(s), active=" + service.activeCount()), false);
        for (ConstructionProject project : projects) {
            boolean definitionMissing = service.registry().get(project.buildingId()).isEmpty();
            source.sendSuccess(() -> Component.literal("  [" + project.id() + "] " + project.status()
                    + " " + project.buildingId() + (definitionMissing ? " DEFINITION-MISSING" : "")
                    + (project.message().isBlank() ? "" : " | " + project.message())), false);
        }
        return projects.size();
    }

    private static int diagnosticsFarms(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        List<FarmRecord> farms = service.worldData().farms();
        source.sendSuccess(() -> Component.literal(PREFIX + "Farm diagnostics: " + farms.size()
                + " farm(s), createLoaded=" + IntegrationRegistry.isLoaded(IntegrationRegistry.CREATE)), false);
        for (FarmRecord farm : farms) {
            source.sendSuccess(() -> Component.literal("  [" + farm.id() + "] " + farm.status()
                    + " output=" + farm.lastObservedOutput()), false);
        }
        return farms.size();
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

    private static CompletableFuture<Suggestions> suggestBuildings(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        for (BuildingDefinition definition : BuildingRegistry.current().definitions()) {
            builder.suggest(definition.id().toString());
        }
        return builder.buildFuture();
    }

    private static CompletableFuture<Suggestions> suggestStages(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        for (SettlementStage stage : SettlementStage.values()) {
            builder.suggest(stage.id());
        }
        return builder.buildFuture();
    }

    private static ConstructionService constructionServiceOrFail(CommandSourceStack source) {
        Optional<ConstructionService> service = ConstructionService.current();
        if (service.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Construction service is not loaded"));
            return null;
        }
        return service.get();
    }

    private static FarmService farmServiceOrFail(CommandSourceStack source) {
        Optional<FarmService> service = FarmService.current();
        if (service.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Farm service is not loaded"));
            return null;
        }
        return service.get();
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

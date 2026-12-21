// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.commands;

import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.newfrontiers.cartography.CartographyService;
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
import com.newfrontiers.diplomacy.AgreementStatus;
import com.newfrontiers.diplomacy.AgreementTerms;
import com.newfrontiers.diplomacy.AgreementType;
import com.newfrontiers.diplomacy.ConflictType;
import com.newfrontiers.diplomacy.DiplomacyScale;
import com.newfrontiers.diplomacy.DiplomaticAgreement;
import com.newfrontiers.diplomacy.DiplomaticConflict;
import com.newfrontiers.diplomacy.DiplomaticEvent;
import com.newfrontiers.diplomacy.ReputationScale;
import com.newfrontiers.diplomacy.ReputationService;
import com.newfrontiers.integration.IntegrationRegistry;
import com.newfrontiers.infrastructure.InfrastructureCategory;
import com.newfrontiers.infrastructure.InfrastructureDefinition;
import com.newfrontiers.infrastructure.InfrastructureNeed;
import com.newfrontiers.infrastructure.InfrastructureNeeds;
import com.newfrontiers.infrastructure.InfrastructureProject;
import com.newfrontiers.infrastructure.InfrastructureProjectStatus;
import com.newfrontiers.infrastructure.InfrastructureRecord;
import com.newfrontiers.infrastructure.InfrastructureService;
import com.newfrontiers.infrastructure.InfrastructureStatus;
import com.newfrontiers.infrastructure.NeedStatus;
import com.newfrontiers.logistics.LogisticsRequest;
import com.newfrontiers.logistics.LogisticsService;
import com.newfrontiers.logistics.NetworkConnection;
import com.newfrontiers.logistics.NetworkService;
import com.newfrontiers.logistics.RouteOptions;
import com.newfrontiers.logistics.RoutePlan;
import com.newfrontiers.logistics.RouteService;
import com.newfrontiers.logistics.TransportModes;
import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.logistics.WaypointCategory;
import com.newfrontiers.logistics.WaypointService;
import com.newfrontiers.railway.CargoManifest;
import com.newfrontiers.railway.CreateRailwayAdapter;
import com.newfrontiers.railway.RailwayAssignment;
import com.newfrontiers.railway.RailwayAssignmentStatus;
import com.newfrontiers.railway.RailwayCargoState;
import com.newfrontiers.railway.RailwayConstructionProject;
import com.newfrontiers.railway.RailwayConstructionService;
import com.newfrontiers.railway.RailwayConstructionStatus;
import com.newfrontiers.railway.RailwayCostModel;
import com.newfrontiers.railway.RailwayCrew;
import com.newfrontiers.railway.RailwayCrewStatus;
import com.newfrontiers.railway.RailwayDeliveryVerifier;
import com.newfrontiers.railway.RailwayDispatchService;
import com.newfrontiers.railway.RailwayCurveScenarioService;
import com.newfrontiers.railway.RailwayGeometrySegment;
import com.newfrontiers.railway.RailwayFundingReservation;
import com.newfrontiers.railway.RailwayFundingService;
import com.newfrontiers.railway.RailwayCarriagePreset;
import com.newfrontiers.railway.RailwayRollingStockCatalog;
import com.newfrontiers.railway.RailwayLoopScenarioService;
import com.newfrontiers.railway.RailwayRollingStockService;
import com.newfrontiers.railway.RailwayScenarioService;
import com.newfrontiers.railway.RailwayPTerminalScenarioService;
import com.newfrontiers.railway.RailwayNetworkScenarioService;
import com.newfrontiers.railway.RailwaySCurveScenarioService;
import com.newfrontiers.railway.RailwayTurnoutScenarioService;
import com.newfrontiers.railway.RailwayTrainPreset;
import com.newfrontiers.railway.RailwayRouteCandidate;
import com.newfrontiers.railway.RailwayRouteDecision;
import com.newfrontiers.railway.RailwayRouteService;
import com.newfrontiers.railway.RailwaySegment;
import com.newfrontiers.railway.RailwaySegmentKind;
import com.newfrontiers.railway.RailwayService;
import com.newfrontiers.railway.RailwayStation;
import com.newfrontiers.railway.RailwayStationCandidate;
import com.newfrontiers.railway.RailwayStationRole;
import com.newfrontiers.railway.RailwayStationStatus;
import com.newfrontiers.railway.RailwayStationSurvey;
import com.newfrontiers.railway.RailwayStationVisitRecorder;
import com.newfrontiers.railway.RailwayOperatingCost;
import com.newfrontiers.military.MilitaryService;
import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.background.SimulationRuntime;
import com.newfrontiers.railway.RailwayTariffReservation;
import com.newfrontiers.railway.RailwayStationSurveyService;
import com.newfrontiers.railway.RailwayTrain;
import com.newfrontiers.railway.RailwayTrainStatus;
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
import java.util.Set;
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
                .then(territoryNode())
                .then(com.newfrontiers.core.commands.CityPlanCommands.node())
                .then(npcNode())
                .then(stockNode())
                .then(economyNode())
                .then(blocNode())
                .then(cultureNode())
                .then(diplomacyNode())
                .then(buildingNode())
                .then(constructionNode())
                .then(footpathNode())
                .then(lifecycleNode())
                .then(liquidationNode())
                .then(developmentNode())
                .then(protectionNode())
                .then(debugNode())
                .then(com.newfrontiers.core.commands.MapCommands.node())
                .then(com.newfrontiers.core.commands.ArmoryCommands.node())
                .then(com.newfrontiers.core.commands.DailyLifeCommands.node())
                .then(farmNode())
                .then(waypointNode())
                .then(networkNode())
                .then(routeNode())
                .then(logisticsNode())
                .then(infrastructureNode())
                .then(railwayNode())
                .then(simulationNode())
                .then(caravanNode())
                .then(tradecaravanNode())
                .then(walletNode())
                .then(militaryNode())
                .then(com.newfrontiers.warfare.FactionWarfareCommands.attach(warfareNode()))
                .then(urbanNode())
                .then(marketNode())
                .then(regionalNode())
                .then(operationsNode())
                .then(com.newfrontiers.production.ProductionCommands.node())
                .then(com.newfrontiers.core.commands.TacticalHarnessCommands.node())
                .then(bootstrapNode())
                .then(diagnosticsNode()));
        LiteralArgumentBuilder<CommandSourceStack> nfRoot = Commands.literal("nf")
                .requires(NewFrontiersCommands::hasPermission);
        nfRoot.then(Commands.literal("start").executes(NewFrontiersCommands::bootstrapStart));
        nfRoot.then(Commands.literal("status")
                .requires(NewFrontiersCommands::hasPermission)
                .executes(NewFrontiersCommands::bootstrapStatus));
        event.getDispatcher().register(nfRoot);
    }

    private static LiteralArgumentBuilder<CommandSourceStack> bootstrapNode() {
        return Commands.literal("bootstrap")
                .then(Commands.literal("start").executes(NewFrontiersCommands::bootstrapStart))
                .then(Commands.literal("status").executes(NewFrontiersCommands::bootstrapStatus));
    }

    private static int bootstrapStart(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var service = com.newfrontiers.bootstrap.WorldBootstrapService.current();
        if (service.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "/nf start unavailable: bootstrap service not started"));
            return 0;
        }
        String message = service.get().requestStart();
        source.sendSuccess(() -> Component.literal(PREFIX + message), false);
        return 1;
    }

    private static int bootstrapStatus(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var service = com.newfrontiers.bootstrap.WorldBootstrapService.current();
        if (service.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "/nf status unavailable: bootstrap service not started"));
            return 0;
        }
        for (String line : service.get().statusLines()) {
            source.sendSuccess(() -> Component.literal(PREFIX + line), false);
        }
        return 1;
    }

    private static boolean hasPermission(CommandSourceStack source) {
        return source.hasPermission(PERMISSION_LEVEL);
    }

    private static LiteralArgumentBuilder<CommandSourceStack> territoryNode() {
        return Commands.literal("territory")
                .requires(NewFrontiersCommands::hasPermission)
                .then(Commands.literal("plan")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .suggests(NewFrontiersCommands::suggestSettlements)
                                .executes(NewFrontiersCommands::territoryPlan)))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .suggests(NewFrontiersCommands::suggestSettlements)
                                .executes(NewFrontiersCommands::territoryInspect)))
                .then(Commands.literal("prepare")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .suggests(NewFrontiersCommands::suggestSettlements)
                                .then(Commands.argument("columns", IntegerArgumentType.integer(1, 4096))
                                        .executes(NewFrontiersCommands::territoryPrepare))));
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
                .then(Commands.literal("createlegacy")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .then(Commands.argument("culture", StringArgumentType.string())
                                        .suggests(NewFrontiersCommands::suggestCultures)
                                        .executes(NewFrontiersCommands::createSettlementLegacy)
                                        .then(Commands.argument("faction", StringArgumentType.string())
                                                .suggests(NewFrontiersCommands::suggestBlocs)
                                                .executes(NewFrontiersCommands::createSettlementLegacyExplicit)))))
                .then(Commands.literal("list").executes(NewFrontiersCommands::listSettlements))
                .then(Commands.literal("feasibility")
                        .then(Commands.argument("x", IntegerArgumentType.integer(-30000000, 30000000))
                                .then(Commands.argument("z", IntegerArgumentType.integer(-30000000, 30000000))
                                        .executes(NewFrontiersCommands::settlementFeasibility))))
                .then(Commands.literal("feasibilityhere").executes(NewFrontiersCommands::settlementFeasibilityHere))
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
                .then(Commands.literal("rename")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .then(Commands.argument("name", StringArgumentType.string())
                                        .executes(NewFrontiersCommands::renameSettlement))))
                .then(Commands.literal("setfaction")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .then(Commands.argument("faction", StringArgumentType.string())
                                        .suggests(NewFrontiersCommands::suggestBlocs)
                                        .executes(NewFrontiersCommands::setSettlementFaction))))
                .then(Commands.literal("capture")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .then(Commands.argument("faction", ResourceLocationArgument.id())
                                        .executes(NewFrontiersCommands::captureSettlement))))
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
                                .executes(NewFrontiersCommands::listSettlementProjects)))
                .then(Commands.literal("candidates")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::settlementCandidates)))
                .then(Commands.literal("survey")
                        .executes(context -> surveySettlementSite(context, 48, 16))
                        .then(Commands.argument("radius", IntegerArgumentType.integer(16, 128))
                                .executes(context -> surveySettlementSite(context,
                                        IntegerArgumentType.getInteger(context, "radius"), 16))
                                .then(Commands.argument("step", IntegerArgumentType.integer(1, 32))
                                        .executes(context -> surveySettlementSite(context,
                                                IntegerArgumentType.getInteger(context, "radius"),
                                                IntegerArgumentType.getInteger(context, "step"))))))
                .then(Commands.literal("height")
                        .then(Commands.argument("x", IntegerArgumentType.integer(-30000000, 30000000))
                                .then(Commands.argument("z", IntegerArgumentType.integer(-30000000, 30000000))
                                        .executes(NewFrontiersCommands::probeTerrainHeight))));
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
                .then(Commands.literal("minesurvey")
                        .then(Commands.argument("x", IntegerArgumentType.integer())
                                .then(Commands.argument("z", IntegerArgumentType.integer())
                                        .then(Commands.argument("resource", StringArgumentType.word())
                                                .executes(context -> mineSurvey(context, 12))
                                                .then(Commands.argument("radius", IntegerArgumentType.integer(1, 32))
                                                        .executes(context -> mineSurvey(context,
                                                                IntegerArgumentType.getInteger(context, "radius"))))))))
                .then(Commands.literal("place")
                        .then(Commands.argument("id", ResourceLocationArgument.id())
                                .suggests(NewFrontiersCommands::suggestBuildings)
                                .then(Commands.argument("settlement", UuidArgument.uuid())
                                        .executes(NewFrontiersCommands::placeBuilding))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> lifecycleNode() {
        return Commands.literal("lifecycle")
                .requires(NewFrontiersCommands::hasPermission)
                .then(Commands.literal("status").executes(NewFrontiersCommands::lifecycleStatus))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::lifecycleInspect)))
                .then(Commands.literal("population")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::lifecyclePopulation)))
                .then(Commands.literal("reconcile")
                        .executes(context -> lifecycleReconcile(context, null))
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(context -> lifecycleReconcile(context,
                                        UuidArgument.getUuid(context, "settlement")))))
                .then(Commands.literal("transactions").executes(NewFrontiersCommands::lifecycleTransactions))
                .then(Commands.literal("transaction")
                        .then(Commands.argument("transaction", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::lifecycleTransaction)))
                .then(Commands.literal("history")
                        .executes(context -> lifecycleHistory(context, null))
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(context -> lifecycleHistory(context,
                                        UuidArgument.getUuid(context, "settlement")))))
                .then(Commands.literal("owner")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .then(Commands.argument("player", StringArgumentType.word())
                                        .executes(NewFrontiersCommands::lifecycleOwner))))
                .then(Commands.literal("bypass")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .then(Commands.argument("enabled", com.mojang.brigadier.arguments.BoolArgumentType.bool())
                                        .executes(NewFrontiersCommands::lifecycleBypass))))
                .then(Commands.literal("setstop")
                        .then(Commands.argument("transaction", UuidArgument.uuid())
                                .then(Commands.argument("state", StringArgumentType.word())
                                        .executes(NewFrontiersCommands::lifecycleSetStop))))
                .then(Commands.literal("advance")
                        .then(Commands.argument("transaction", UuidArgument.uuid())
                                .executes(context -> lifecycleAdvance(context, 8))
                                .then(Commands.argument("steps", IntegerArgumentType.integer(1, 16))
                                        .executes(context -> lifecycleAdvance(context,
                                                IntegerArgumentType.getInteger(context, "steps"))))))
                .then(Commands.literal("supply").executes(NewFrontiersCommands::lifecycleSupply))
                .then(Commands.literal("destroy")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .then(Commands.argument("cause", StringArgumentType.word())
                                        .executes(context -> lifecycleDestroy(context, null))
                                        .then(Commands.argument("attackerFaction", ResourceLocationArgument.id())
                                                .executes(context -> lifecycleDestroy(context,
                                                        ResourceLocationArgument.getId(context, "attackerFaction")
                                                                .toString()))))))
                .then(Commands.literal("force-extinct")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(context -> lifecycleForceExtinct(context, null, null))
                                .then(Commands.argument("attacker", StringArgumentType.word())
                                        .executes(context -> lifecycleForceExtinct(context,
                                                StringArgumentType.getString(context, "attacker"), null))
                                        .then(Commands.argument("boundary", StringArgumentType.word())
                                                .executes(context -> lifecycleForceExtinct(context,
                                                        StringArgumentType.getString(context, "attacker"),
                                                        StringArgumentType.getString(context, "boundary")))))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> developmentNode() {
        return Commands.literal("development")
                .requires(NewFrontiersCommands::hasPermission)
                .then(Commands.literal("propose")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .then(Commands.argument("building", ResourceLocationArgument.id())
                                        .executes(context -> developmentPropose(context, 0))
                                        .then(Commands.argument("priority", IntegerArgumentType.integer(0, 1000))
                                                .executes(context -> developmentPropose(context,
                                                        IntegerArgumentType.getInteger(context, "priority")))))))
                .then(Commands.literal("start")
                        .then(Commands.argument("request", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::developmentStart)))
                .then(Commands.literal("status")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::developmentStatus)))
                .then(Commands.literal("advance")
                        .then(Commands.argument("project", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::developmentAdvance)))
                .then(Commands.literal("cancel")
                        .then(Commands.argument("project", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::developmentCancel)))
                .then(Commands.literal("retry")
                        .then(Commands.argument("project", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::developmentRetry)));
    }

    private static int developmentPropose(CommandContext<CommandSourceStack> context, int priority) {
        CommandSourceStack source = context.getSource();
        try {
            com.newfrontiers.economy.SettlementDevelopmentService service =
                    new com.newfrontiers.economy.SettlementDevelopmentService(settlements());
            long tick = source.getServer().overworld().getGameTime();
            var request = service.propose(UuidArgument.getUuid(context, "settlement"),
                    ResourceLocationArgument.getId(context, "building").toString(), priority, tick);
            source.sendSuccess(() -> Component.literal(PREFIX + "Development request " + request.id()
                    + " proposed building=" + request.buildingId() + " status=" + request.status()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + "Development propose failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int developmentStart(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        try {
            UUID requestId = UuidArgument.getUuid(context, "request");
            var service = com.newfrontiers.economy.SettlementDevelopmentService.current()
                    .orElseGet(() -> new com.newfrontiers.economy.SettlementDevelopmentService(settlements()));
            long tick = source.getServer().overworld().getGameTime();
            var request = service.startConstruction(requestId, tick);
            var project = settlements().worldData().developmentProjectForRequest(requestId).orElse(null);
            source.sendSuccess(() -> Component.literal(PREFIX + "Development start request=" + request.id()
                    + " status=" + request.status() + " project=" + (project == null ? "none"
                    : project.id() + " projectStatus=" + project.status())), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + "Development start failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int developmentStatus(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        UUID settlementId = UuidArgument.getUuid(context, "settlement");
        var projects = settlements().worldData().developmentProjectsForSettlement(settlementId);
        source.sendSuccess(() -> Component.literal(PREFIX + "Development projects for " + settlementId
                + " (" + projects.size() + "):"), false);
        for (var project : projects) {
            source.sendSuccess(() -> Component.literal("  " + project.id() + " request=" + project.requestId()
                    + " building=" + project.buildingId() + " status=" + project.status()
                    + " origin=" + project.origin().toShortString() + " rotation=" + project.rotation()
                    + " progress=" + project.blockIndex() + "/" + project.totalBlocks()
                    + " reserved=" + project.reservedResources() + " consumed=" + project.consumedResources()
                    + " message=" + project.message()), false);
        }
        return projects.size();
    }

    private static int developmentAdvance(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        try {
            UUID projectId = UuidArgument.getUuid(context, "project");
            var service = com.newfrontiers.construction.SettlementDevelopmentConstructionService.current()
                    .orElseThrow(() -> new SettlementDataException("development executor not loaded"));
            var project = service.advanceProject(projectId, source.getServer().overworld().getGameTime());
            source.sendSuccess(() -> Component.literal(PREFIX + "Development project " + project.id()
                    + " status=" + project.status() + " origin=" + project.origin().toShortString()
                    + " rotation=" + project.rotation() + " progress=" + project.blockIndex() + "/"
                    + project.totalBlocks() + " reserved=" + project.reservedResources()
                    + " consumed=" + project.consumedResources() + " message=" + project.message()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + "Development advance failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int developmentCancel(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        try {
            UUID projectId = UuidArgument.getUuid(context, "project");
            var service = com.newfrontiers.construction.SettlementDevelopmentConstructionService.current()
                    .orElseThrow(() -> new SettlementDataException("development executor not loaded"));
            var project = service.cancelProject(projectId,
                    source.getServer().overworld().getGameTime(), "admin cancelled");
            source.sendSuccess(() -> Component.literal(PREFIX + "Development project " + project.id()
                    + " status=" + project.status() + " message=" + project.message()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + "Development cancel failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int developmentRetry(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        try {
            UUID projectId = UuidArgument.getUuid(context, "project");
            var service = com.newfrontiers.construction.SettlementDevelopmentConstructionService.current()
                    .orElseThrow(() -> new SettlementDataException("development executor not loaded"));
            var project = service.retryProject(projectId, source.getServer().overworld().getGameTime());
            source.sendSuccess(() -> Component.literal(PREFIX + "Development project " + project.id()
                    + " retried status=" + project.status()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + "Development retry failed: " + e.getMessage()));
            return 0;
        }
    }

    private static LiteralArgumentBuilder<CommandSourceStack> liquidationNode() {
        return Commands.literal("liquidation")
                .requires(NewFrontiersCommands::hasPermission)
                .then(Commands.literal("status")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::liquidationStatus)))
                .then(Commands.literal("verify")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::liquidationVerify)));
    }

    private static int liquidationStatus(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        UUID id = UuidArgument.getUuid(context, "settlement");
        var data = settlements().worldData();
        var record = data.liquidationRecord(id).orElse(null);
        if (record == null) {
            source.sendSuccess(() -> Component.literal(PREFIX + "Liquidation: none for settlement=" + id), false);
            return 0;
        }
        String summary = "Liquidation settlement=" + record.settlementId() + " operation=" + record.operationId()
                + " state=" + record.state() + " cause=" + record.cause()
                + " previousOwner=" + record.previousOwnerFactionId()
                + " attacker=" + record.attackerFactionId()
                + " beneficiary=" + record.beneficiaryFactionId()
                + " payoutStatus=" + record.payoutStatus() + " payoutAmount=" + record.payoutAmount()
                + " payoutReceipt=" + record.payoutReceipt()
                + " materialized=" + record.materializedBatches() + "/"
                + record.batches().size() + " snapshotEntries=" + record.snapshot().size()
                + " checksum=" + record.snapshotChecksum() + " message=" + record.message();
        source.sendSuccess(() -> Component.literal(PREFIX + summary), false);
        return 1;
    }

    private static int liquidationVerify(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        UUID id = UuidArgument.getUuid(context, "settlement");
        var data = settlements().worldData();
        var record = data.liquidationRecord(id).orElse(null);
        var settlement = data.get(id).orElse(null);
        if (record == null || settlement == null) {
            source.sendFailure(Component.literal(PREFIX + "Liquidation record or settlement missing: " + id));
            return 0;
        }
        var level = source.getServer().getLevel(settlement.dimension());
        if (level == null) {
            source.sendFailure(Component.literal(PREFIX + "Liquidation dimension unavailable"));
            return 0;
        }
        java.util.Map<net.minecraft.resources.ResourceLocation, Long> actual = new java.util.LinkedHashMap<>();
        int chests = 0;
        boolean anyUnloaded = false;
        boolean anyBatchMismatch = false;
        for (var batch : record.batches()) {
            BlockPos pos = batch.position();
            if (pos == null || !level.isLoaded(pos)) {
                anyUnloaded = true;
                anyBatchMismatch = true;
                continue;
            }
            var be = level.getBlockEntity(pos);
            if (!(be instanceof net.minecraft.world.level.block.entity.ChestBlockEntity chest)) {
                anyBatchMismatch = true;
                continue;
            }
            String expectedName = com.newfrontiers.lifecycle.SettlementLiquidationService.containerName(record, batch);
            if (chest.getCustomName() == null || !expectedName.equals(chest.getCustomName().getString())) {
                anyBatchMismatch = true;
                continue;
            }
            chests++;
            java.util.Map<net.minecraft.resources.ResourceLocation, Long> batchActual = new java.util.LinkedHashMap<>();
            for (int slot = 0; slot < chest.getContainerSize(); slot++) {
                var stack = chest.getItem(slot);
                if (stack == null || stack.isEmpty()) continue;
                batchActual.merge(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()),
                        (long) stack.getCount(), Long::sum);
                actual.merge(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()),
                        (long) stack.getCount(), Long::sum);
            }
            java.util.Map<net.minecraft.resources.ResourceLocation, Long> expected = new java.util.LinkedHashMap<>();
            for (var spec : batch.stacks()) {
                expected.merge(spec.itemId(), (long) spec.count(), Long::sum);
            }
            if (!batchActual.equals(expected)) anyBatchMismatch = true;
        }
        boolean monetaryRecovery = record.state()
                == com.newfrontiers.lifecycle.SettlementLiquidationState.FINALIZED_MONETARILY;
        boolean match = monetaryRecovery
                ? record.payoutStatus() == com.newfrontiers.lifecycle.SettlementLiquidationRecord.PayoutStatus.PAID
                : record.state() == com.newfrontiers.lifecycle.SettlementLiquidationState.FINALIZED
                        && !anyUnloaded && !anyBatchMismatch && actual.equals(record.snapshot());
        String summary = "Liquidation verify settlement=" + id + " state=" + record.state()
                + " payoutStatus=" + record.payoutStatus() + " payoutAmount=" + record.payoutAmount()
                + " chests=" + chests
                + " unloadedBatches=" + anyUnloaded + " batchMismatch=" + anyBatchMismatch
                + " actual=" + actual + " snapshot=" + record.snapshot() + " match=" + match;
        source.sendSuccess(() -> Component.literal(PREFIX + summary), false);
        return match ? 1 : 0;
    }

    private static LiteralArgumentBuilder<CommandSourceStack> protectionNode() {
        return Commands.literal("protection")
                .requires(NewFrontiersCommands::hasPermission)
                .then(Commands.literal("status").executes(NewFrontiersCommands::protectionStatus))
                .then(Commands.literal("claim")
                        .then(Commands.argument("x", IntegerArgumentType.integer())
                                .then(Commands.argument("z", IntegerArgumentType.integer())
                                        .executes(NewFrontiersCommands::protectionClaim))))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::protectionInspect)))
                .then(Commands.literal("bypass")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .then(Commands.argument("enabled", com.mojang.brigadier.arguments.BoolArgumentType.bool())
                                        .executes(NewFrontiersCommands::lifecycleBypass))));
    }

    private static com.newfrontiers.lifecycle.SettlementLifecycleService lifecycleServiceOrFail(CommandSourceStack source) {
        var service = com.newfrontiers.lifecycle.SettlementLifecycleService.current();
        if (service.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Settlement lifecycle service is not loaded"));
            return null;
        }
        return service.get();
    }

    private static java.util.UUID resolveOnlinePlayer(CommandSourceStack source, String name) {
        if (name == null || name.isBlank()) return null;
        var player = source.getServer().getPlayerList().getPlayerByName(name);
        if (player != null) return player.getUUID();
        try {
            return java.util.UUID.fromString(name);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static int lifecycleStatus(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var data = settlements().worldData();
        var service = com.newfrontiers.lifecycle.SettlementLifecycleService.current().orElse(null);
        long active = data.lifecycles().stream().filter(l -> l.state().isActive()).count();
        long destroyed = data.lifecycles().stream().filter(l -> l.state() == com.newfrontiers.lifecycle.SettlementLifecycleState.DESTROYED).count();
        source.sendSuccess(() -> Component.literal(PREFIX + "Lifecycle status: active=" + active
                + " destroyed=" + destroyed + " transactions=" + data.destructionTransactions().size()
                + " pendingTransactions=" + (service == null ? 0 : service.pendingTransactions().size())
                + " history=" + data.destructionHistories().size() + " estates=" + data.conquestEstates().size()
                + " supply=" + (service == null ? "?" : service.totalCurrencySupply())), false);
        return 1;
    }

    private static int lifecycleInspect(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        UUID id = UuidArgument.getUuid(context, "settlement");
        var data = settlements().worldData();
        var settlement = data.get(id).orElse(null);
        if (settlement == null) {
            source.sendFailure(Component.literal(PREFIX + "Unknown settlement: " + id));
            return 0;
        }
        var lifecycle = data.lifecycle(id).orElse(null);
        source.sendSuccess(() -> Component.literal(PREFIX + "Lifecycle settlement=" + settlement.name() + " [" + id
                + "] state=" + (lifecycle == null ? "MISSING" : lifecycle.state())
                + " living=" + (lifecycle == null ? "?" : lifecycle.authoritativeLiving())
                + " dead=" + (lifecycle == null ? "?" : lifecycle.deadPopulation())
                + " unresolved=" + (lifecycle == null ? "?" : lifecycle.unresolvedRecords())
                + " owner=" + (lifecycle == null ? null : lifecycle.ownerPlayerId())
                + " tx=" + (lifecycle == null ? null : lifecycle.destructionTransactionId())
                + " populationField=" + settlement.population()
                + " active=" + data.isSettlementActive(id)
                + " message=" + (lifecycle == null ? "" : lifecycle.message())), false);
        return 1;
    }

    private static int lifecyclePopulation(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        UUID id = UuidArgument.getUuid(context, "settlement");
        var data = settlements().worldData();
        if (data.get(id).isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Unknown settlement: " + id));
            return 0;
        }
        var records = data.npcsForSettlement(id);
        long alive = records.stream().filter(com.newfrontiers.npc.NpcRecord::isAlive).count();
        long dead = records.size() - alive;
        source.sendSuccess(() -> Component.literal(PREFIX + "Authoritative population settlement=" + id
                + " records=" + records.size() + " living=" + alive + " dead=" + dead
                + " quarantined=" + (data.hasQuarantinedNpcForSettlement(id) ? 1 : 0)
                + " aggregateField=" + data.get(id).orElseThrow().population()), false);
        for (var npc : records) {
            source.sendSuccess(() -> Component.literal("  [" + npc.id() + "] " + npc.name() + " state="
                    + npc.lifeState().id() + " entity=" + (npc.entityUuid() == null ? "<none>" : npc.entityUuid())), false);
        }
        return 1;
    }

    private static int lifecycleReconcile(CommandContext<CommandSourceStack> context, UUID settlementId) {
        CommandSourceStack source = context.getSource();
        var service = lifecycleServiceOrFail(source);
        if (service == null) return 0;
        try {
            if (settlementId == null) {
                int count = service.reconcileAll(64, 24);
                source.sendSuccess(() -> Component.literal(PREFIX + "Lifecycle reconciled settlements=" + count
                        + " pendingTransactions=" + service.pendingTransactions().size()), false);
            } else {
                var result = service.reconcile(settlementId);
                int processed = service.processPendingTransactions(8);
                source.sendSuccess(() -> Component.literal(PREFIX + "Reconcile settlement=" + result.settlementId()
                        + " state=" + result.state() + " living=" + result.living() + " dead=" + result.dead()
                        + " unresolved=" + result.unresolved() + " tx=" + result.transactionId()
                        + " processedTx=" + processed + " message=" + result.message()), false);
            }
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + "Lifecycle reconcile failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int lifecycleTransactions(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var transactions = settlements().worldData().destructionTransactions();
        source.sendSuccess(() -> Component.literal(PREFIX + "Destruction transactions (" + transactions.size() + "):"), false);
        for (var tx : transactions) {
            source.sendSuccess(() -> Component.literal("  [" + tx.id() + "] settlement=" + tx.settlementId()
                    + " state=" + tx.state() + " amount=" + tx.amount() + " recipient=" + tx.recipientKind()
                    + "/" + tx.recipientKey() + " attackerPlayer=" + tx.attackerPlayerId()
                    + " attackerFaction=" + tx.attackerFactionId() + " pauseAfter=" + tx.pauseAfterState()
                    + " message=" + tx.message()), false);
        }
        return transactions.size();
    }

    private static int lifecycleTransaction(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        UUID id = UuidArgument.getUuid(context, "transaction");
        var tx = settlements().worldData().destructionTransaction(id).orElse(null);
        if (tx == null) {
            source.sendFailure(Component.literal(PREFIX + "Unknown destruction transaction: " + id));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(PREFIX + "Transaction [" + tx.id() + "] settlement=" + tx.settlementId()
                + " state=" + tx.state() + " attackerPlayer=" + tx.attackerPlayerId()
                + " attackerFaction=" + tx.attackerFactionId() + " recipient=" + tx.recipientKind()
                + " key=" + tx.recipientKey() + " amount=" + tx.amount() + " domain=" + tx.currencyDomain()
                + " idempotency=" + tx.idempotencyKey() + " reservationsCancelled=" + tx.reservationsCancelled()
                + " pauseAfter=" + tx.pauseAfterState() + " created=" + tx.createdTick()
                + " updated=" + tx.updatedTick() + " message=" + tx.message()), false);
        return 1;
    }

    private static int lifecycleHistory(CommandContext<CommandSourceStack> context, UUID settlementId) {
        CommandSourceStack source = context.getSource();
        var data = settlements().worldData();
        var list = settlementId == null ? data.destructionHistories()
                : data.destructionHistory(settlementId).map(List::of).orElse(List.of());
        source.sendSuccess(() -> Component.literal(PREFIX + "Destruction history (" + list.size() + "):"), false);
        for (var h : list) {
            source.sendSuccess(() -> Component.literal("  settlement=" + h.settlementId() + " " + h.name()
                    + " faction=" + h.previousFactionId() + " population=" + h.previousPopulation()
                    + " finalLiving=" + h.finalAuthoritativeLiving()
                    + " attackerPlayer=" + h.attackerPlayerId() + " attackerFaction=" + h.attackerFactionId()
                    + " recipient=" + h.recipientKind() + "/" + h.recipientKey()
                    + " amount=" + h.transferredAmount() + " tx=" + h.transactionId()
                    + " destroyedTick=" + h.destroyedTick() + " message=" + h.message()), false);
        }
        return list.size();
    }

    private static int lifecycleOwner(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        if (!source.hasPermission(3)) {
            source.sendFailure(Component.literal(PREFIX + "Owner assignment requires administrative permission level 3"));
            return 0;
        }
        UUID settlementId = UuidArgument.getUuid(context, "settlement");
        String playerName = StringArgumentType.getString(context, "player");
        var data = settlements().worldData();
        if (data.get(settlementId).isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Unknown settlement: " + settlementId));
            return 0;
        }
        try {
            UUID owner = "clear".equalsIgnoreCase(playerName) ? null : resolveOnlinePlayer(source, playerName);
            if (!"clear".equalsIgnoreCase(playerName) && owner == null) {
                source.sendFailure(Component.literal(PREFIX + "Player not online/parseable: " + playerName));
                return 0;
            }
            var service = lifecycleServiceOrFail(source);
            if (service == null) return 0;
            var lifecycle = data.lifecycle(settlementId).orElseGet(
                    () -> com.newfrontiers.lifecycle.SettlementLifecycleRecord.initial(settlementId, service.now()));
            data.putLifecycle(lifecycle.withOwner(owner, service.now()));
            source.sendSuccess(() -> Component.literal(PREFIX + "Settlement owner set settlement=" + settlementId
                    + " owner=" + owner), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + "Owner update failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int lifecycleBypass(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        if (!source.hasPermission(3)) {
            source.sendFailure(Component.literal(PREFIX + "Protection bypass requires administrative permission level 3"));
            return 0;
        }
        String playerName = StringArgumentType.getString(context, "player");
        boolean enabled = com.mojang.brigadier.arguments.BoolArgumentType.getBool(context, "enabled");
        UUID playerId = resolveOnlinePlayer(source, playerName);
        if (playerId == null) {
            source.sendFailure(Component.literal(PREFIX + "Player not online/parseable: " + playerName));
            return 0;
        }
        try {
            settlements().worldData().setProtectionBypass(playerId, enabled);
            source.sendSuccess(() -> Component.literal(PREFIX + "Protection admin bypass player=" + playerName
                    + " [" + playerId + "] enabled=" + enabled + " (persisted/auditable)"), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + "Bypass update failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int lifecycleSetStop(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        if (!source.hasPermission(3)) {
            source.sendFailure(Component.literal(PREFIX + "Transaction checkpoint control requires permission level 3"));
            return 0;
        }
        UUID tx = UuidArgument.getUuid(context, "transaction");
        String state = StringArgumentType.getString(context, "state");
        var service = lifecycleServiceOrFail(source);
        if (service == null) return 0;
        try {
            service.setPauseAfter(tx, "none".equalsIgnoreCase(state) ? "" : state);
            source.sendSuccess(() -> Component.literal(PREFIX + "Transaction " + tx + " pauseAfter="
                    + ("none".equalsIgnoreCase(state) ? "" : state)), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + "Setstop failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int lifecycleAdvance(CommandContext<CommandSourceStack> context, int steps) {
        CommandSourceStack source = context.getSource();
        var service = lifecycleServiceOrFail(source);
        if (service == null) return 0;
        UUID tx = UuidArgument.getUuid(context, "transaction");
        try {
            int applied = service.advanceTransaction(tx, steps);
            var record = settlements().worldData().destructionTransaction(tx).orElseThrow();
            source.sendSuccess(() -> Component.literal(PREFIX + "Transaction " + tx + " steps=" + applied
                    + " state=" + record.state() + " amount=" + record.amount()
                    + " message=" + record.message()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + "Advance failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int lifecycleSupply(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var service = lifecycleServiceOrFail(source);
        if (service == null) return 0;
        var data = settlements().worldData();
        var report = com.newfrontiers.economy.MonetaryReport.from(data);
        source.sendSuccess(() -> Component.literal(PREFIX + "Currency supply total=" + report.totalSupply()
                + " treasuries=" + report.treasuryTotal() + " reservedTariffs=" + report.reservedCurrency()
                + " availableTreasury=" + report.availableTreasury() + " wallets=" + report.walletTotal()
                + " estates=" + report.estateTotal() + " npcPurses=" + report.npcPurseTotal()
                + " caravanEscrow=" + report.caravanEscrowTotal()
                + " pendingMoneyLoot=" + report.pendingMoneyLootTotal()
                + " pendingDebits=" + report.pendingDebits()
                + " armoryPendingDebits=" + report.armoryPendingDebits()
                + " marketPendingDebits=" + report.marketPendingDebits()
                + " completedPurchaseSinks=" + report.completedPurchaseSinks()
                + " estateAccounts=" + data.conquestEstates().size()), false);
        return 1;
    }

    private static int lifecycleDestroy(CommandContext<CommandSourceStack> context, String attackerFaction) {
        CommandSourceStack source = context.getSource();
        if (!source.hasPermission(3)) {
            source.sendFailure(Component.literal(PREFIX + "Destroy requires administrative permission level 3"));
            return 0;
        }
        var service = lifecycleServiceOrFail(source);
        if (service == null) return 0;
        UUID settlementId = UuidArgument.getUuid(context, "settlement");
        String causeName = StringArgumentType.getString(context, "cause");
        try {
            com.newfrontiers.lifecycle.DestructionCause cause =
                    com.newfrontiers.lifecycle.DestructionCause.require(causeName);
            int count = service.forceDestroy(settlementId, cause, attackerFaction == null ? "" : attackerFaction, "");
            var data = settlements().worldData();
            var pending = data.nonTerminalDestructionFor(settlementId);
            if (pending.isPresent()) {
                service.advanceTransaction(pending.get().id(), 16);
            }
            source.sendSuccess(() -> Component.literal(PREFIX + "Destruction applied settlement=" + settlementId
                    + " cause=" + cause + " markedDead=" + count
                    + " liquidation=" + data.liquidationRecord(settlementId).map(r -> r.state().name())
                            .orElse("none")), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + "Destroy failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int lifecycleForceExtinct(CommandContext<CommandSourceStack> context, String attackerName,
                                              String boundary) {
        CommandSourceStack source = context.getSource();
        if (!source.hasPermission(3)) {
            source.sendFailure(Component.literal(PREFIX + "Force extinction requires administrative permission level 3"));
            return 0;
        }
        var service = lifecycleServiceOrFail(source);
        if (service == null) return 0;
        UUID settlementId = UuidArgument.getUuid(context, "settlement");
        UUID attacker = attackerName == null || "none".equalsIgnoreCase(attackerName) ? null
                : resolveOnlinePlayer(source, attackerName);
        if (attackerName != null && !"none".equalsIgnoreCase(attackerName) && attacker == null) {
            source.sendFailure(Component.literal(PREFIX + "Attacker player not online/parseable: " + attackerName));
            return 0;
        }
        try {
            int count = service.forceExtinguish(settlementId, attacker, "",
                    boundary == null || "none".equalsIgnoreCase(boundary) ? "" : boundary);
            var data = settlements().worldData();
            var pending = data.nonTerminalDestructionFor(settlementId);
            String txMessage = "tx=none";
            if (pending.isPresent()) {
                var tx = pending.get();
                int applied = service.advanceTransaction(tx.id(), 16);
                var after = data.destructionTransaction(tx.id()).orElseThrow();
                txMessage = "tx=" + tx.id() + " state=" + after.state() + " steps=" + applied
                        + " pauseAfter=" + after.pauseAfterState();
            }
            String summary = "Force-extinct admin operation settlement=" + settlementId
                    + " markedDead=" + count + " attacker=" + attacker + " " + txMessage;
            source.sendSuccess(() -> Component.literal(PREFIX + summary), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + "Force-extinct failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int protectionStatus(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var service = com.newfrontiers.protection.ProtectionService.current().orElse(null);
        var adapter = com.newfrontiers.protection.WorldEditAdapter.current();
        source.sendSuccess(() -> Component.literal(PREFIX + "Protection status: "
                + (service == null ? "service=unavailable" : service.status())
                + " worldEdit=[" + (adapter == null ? "not-initialized" : adapter.statusLine()) + "]"
                + " superbwarfareExplosions=["
                + com.newfrontiers.protection.SuperbWarfareExplosionProtection.statusLine() + "]"), false);
        return 1;
    }

    private static int protectionClaim(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        int x = IntegerArgumentType.getInteger(context, "x");
        int z = IntegerArgumentType.getInteger(context, "z");
        var service = com.newfrontiers.protection.ProtectionService.current().orElse(null);
        var hit = service == null ? java.util.Optional.<com.newfrontiers.protection.ProtectionService.ClaimHit>empty()
                : service.claimAt(source.getLevel(), new net.minecraft.core.BlockPos(x, 64, z));
        source.sendSuccess(() -> Component.literal(PREFIX + "Protection claim at " + x + "," + z + " => "
                + hit.map(h -> h.settlementId() + "/" + h.kind()).orElse("unclaimed")), false);
        return 1;
    }

    private static int protectionInspect(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var data = settlements().worldData();
        UUID settlementId = UuidArgument.getUuid(context, "settlement");
        var settlement = data.get(settlementId).orElse(null);
        if (settlement == null) {
            source.sendFailure(Component.literal(PREFIX + "Unknown settlement: " + settlementId));
            return 0;
        }
        var lifecycle = data.lifecycle(settlementId).orElse(null);
        var territory = data.territoryPlan(settlementId).orElse(null);
        var service = com.newfrontiers.protection.ProtectionService.current().orElse(null);
        var centerHit = service == null ? java.util.Optional.<com.newfrontiers.protection.ProtectionService.ClaimHit>empty()
                : service.claimAt(source.getLevel(), settlement.center());
        boolean centerProtected = centerHit.isPresent();
        String centerClaimOwner = centerHit.map(h -> h.settlementId() + "/" + h.kind()).orElse("none");
        source.sendSuccess(() -> Component.literal(PREFIX + "Protection settlement=" + settlement.name() + " [" + settlementId
                + "] state=" + (lifecycle == null ? "MISSING" : lifecycle.state())
                + " owner=" + (lifecycle == null ? null : lifecycle.ownerPlayerId())
                + " territory=" + (territory == null ? "none" : "bounds=[" + territory.minX() + "," + territory.minZ()
                        + ".." + territory.maxX() + "," + territory.maxZ() + "] complete=" + territory.preparationComplete())
                + " centerClaimProtected=" + centerProtected
                + " centerClaimOwner=" + centerClaimOwner
                + " buildings=" + data.buildingsForSettlement(settlementId).size()
                + " projects=" + data.projectsForSettlement(settlementId).size()
                + " farms=" + data.farms().stream().filter(f -> f.settlementId().equals(settlementId)).count()
                + " warehouse=" + data.centralWarehouse(settlementId).isPresent()), false);
        return 1;
    }

    private static LiteralArgumentBuilder<CommandSourceStack> footpathNode() {
        return Commands.literal("footpath")
                .requires(NewFrontiersCommands::hasPermission)
                .then(Commands.literal("plan").executes(NewFrontiersCommands::planFootpathNetwork))
                .then(Commands.literal("list").executes(NewFrontiersCommands::listFootpaths))
                .then(Commands.literal("reconcile").executes(NewFrontiersCommands::reconcileFootpaths))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("route", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::inspectFootpath)))
                .then(Commands.literal("build")
                        .then(Commands.argument("route", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::buildFootpath)));
    }

    private static int mineSurvey(CommandContext<CommandSourceStack> context, int radius) {
        CommandSourceStack source = context.getSource();
        int x = IntegerArgumentType.getInteger(context, "x");
        int z = IntegerArgumentType.getInteger(context, "z");
        String resource = StringArgumentType.getString(context, "resource");
        var level = source.getLevel();
        int top = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                x, z) - 1;
        BlockPos origin = new BlockPos(x, top + 1, z);
        var result = com.newfrontiers.construction.MineSiteSurvey.survey(level, origin,
                new net.minecraft.core.Vec3i(1, 1, 1), resource, radius);
        source.sendSuccess(() -> Component.literal(PREFIX + "Minesurvey resource=" + result.resource()
                + " present=" + result.present() + " matches=" + result.matchingBlocks()
                + " loadedColumns=" + result.loadedColumns() + " unloadedColumns=" + result.unloadedColumns()
                + " scanned=" + result.blocksScanned() + " targets=" + result.targetBlocks()
                + " message=" + result.reason()), false);
        return result.present() ? 1 : 0;
    }

    private static com.newfrontiers.footpath.FootpathService footpathServiceOrFail(CommandSourceStack source) {
        var service = com.newfrontiers.footpath.FootpathService.current();
        if (service.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Footpath service is not loaded"));
            return null;
        }
        return service.get();
    }

    private static int planFootpathNetwork(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var service = footpathServiceOrFail(source);
        if (service == null) return 0;
        try {
            var result = service.planNetwork();
            source.sendSuccess(() -> Component.literal(PREFIX + "Footpath network routes=" + result.routes().size()
                    + " created=" + result.created() + " existing=" + result.existing() + " blocked="
                    + result.blocked()), false);
            for (var note : result.notes()) {
                source.sendSuccess(() -> Component.literal("  " + note), false);
            }
            for (var route : result.routes()) {
                source.sendSuccess(() -> Component.literal("  [" + route.id() + "] "
                        + route.settlementA() + " <-> " + route.settlementB() + " status=" + route.status()
                        + " points=" + route.points().size() + " project=" + route.projectId()), false);
            }
            return result.blocked() == 0 ? 1 : 0;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + "footpath plan failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int listFootpaths(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var service = footpathServiceOrFail(source);
        if (service == null) return 0;
        var routes = service.routes();
        source.sendSuccess(() -> Component.literal(PREFIX + "Footpaths (" + routes.size() + "):"), false);
        for (var route : routes) {
            source.sendSuccess(() -> Component.literal("  [" + route.id() + "] "
                    + route.settlementA() + " <-> " + route.settlementB() + " status=" + route.status()
                    + " points=" + route.points().size() + " project=" + route.projectId()
                    + " message=" + route.message()), false);
        }
        return routes.size();
    }

    private static int reconcileFootpaths(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var service = footpathServiceOrFail(source);
        if (service == null) return 0;
        service.reconcileAll();
        source.sendSuccess(() -> Component.literal(PREFIX + "Footpaths reconciled: " + service.routes().size()
                + " route(s)"), false);
        return 1;
    }

    private static int inspectFootpath(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var service = footpathServiceOrFail(source);
        if (service == null) return 0;
        UUID id = UuidArgument.getUuid(context, "route");
        var route = settlements().worldData().footpath(id);
        if (route.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "No footpath with id " + id));
            return 0;
        }
        var r = route.get();
        source.sendSuccess(() -> Component.literal(PREFIX + "Footpath [" + r.id() + "] "
                + r.settlementA() + " <-> " + r.settlementB() + " dimension=" + r.dimension()
                + " status=" + r.status() + " start=" + r.start() + " end=" + r.end()
                + " points=" + r.points().size() + " project=" + r.projectId()
                + " message=" + r.message()), false);
        return 1;
    }

    private static int buildFootpath(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var service = footpathServiceOrFail(source);
        if (service == null) return 0;
        UUID id = UuidArgument.getUuid(context, "route");
        try {
            var result = service.buildRoute(id);
            source.sendSuccess(() -> Component.literal(PREFIX + "Footpath build route=" + result.route().id()
                    + " status=" + result.route().status() + " project=" + result.projectId()
                    + " operations=" + result.operationCount() + " reused=" + result.reusedProject()
                    + " message=" + result.message()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + "footpath build failed: " + e.getMessage()));
            return 0;
        }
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
                        .executes(NewFrontiersCommands::advanceConstruction)
                        .then(Commands.argument("blocks", IntegerArgumentType.integer(1, 4096))
                                .executes(NewFrontiersCommands::advanceConstructionBlocks)))
                .then(Commands.literal("advanceall")
                        .then(Commands.argument("projects", IntegerArgumentType.integer(1, 64))
                                .then(Commands.argument("blocks", IntegerArgumentType.integer(1, 4096))
                                        .executes(NewFrontiersCommands::advanceConstructionAll))))
                .then(Commands.literal("planat")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .suggests(NewFrontiersCommands::suggestSettlements)
                                .then(Commands.argument("building", ResourceLocationArgument.id())
                                        .suggests(NewFrontiersCommands::suggestBuildings)
                                        .then(Commands.argument("x", IntegerArgumentType.integer())
                                                .then(Commands.argument("y", IntegerArgumentType.integer())
                                                        .then(Commands.argument("z", IntegerArgumentType.integer())
                                                                .executes(NewFrontiersCommands::planAtBuilding)
                                                                .then(Commands.argument("rotation",
                                                                                IntegerArgumentType.integer(0, 3))
                                                                        .executes(NewFrontiersCommands::planAtBuildingRotated))))))))
                .then(Commands.literal("warehouse")
                        .then(Commands.literal("status")
                                .then(Commands.argument("settlement", UuidArgument.uuid())
                                        .suggests(NewFrontiersCommands::suggestSettlements)
                                        .executes(NewFrontiersCommands::warehouseStatus)))
                        .then(Commands.literal("relocate")
                                .then(Commands.argument("settlement", UuidArgument.uuid())
                                        .suggests(NewFrontiersCommands::suggestSettlements)
                                        .then(Commands.argument("building", UuidArgument.uuid())
                                                .executes(NewFrontiersCommands::warehouseRelocate))))
                        .then(Commands.literal("relocateto")
                                .then(Commands.argument("settlement", UuidArgument.uuid())
                                        .suggests(NewFrontiersCommands::suggestSettlements)
                                        .then(Commands.argument("building", ResourceLocationArgument.id())
                                                .suggests(NewFrontiersCommands::suggestBuildings)
                                                .then(Commands.argument("x", IntegerArgumentType.integer())
                                                        .then(Commands.argument("y", IntegerArgumentType.integer())
                                                                .then(Commands.argument("z", IntegerArgumentType.integer())
                                                                        .executes(NewFrontiersCommands::warehouseRelocateTo)
                                                                        .then(Commands.argument("rotation",
                                                                                        IntegerArgumentType.integer(0, 3))
                                                                                .executes(NewFrontiersCommands::warehouseRelocateToRotated)))))))))
                .then(Commands.literal("cap")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .suggests(NewFrontiersCommands::suggestSettlements)
                                .executes(NewFrontiersCommands::constructionCap)))
                .then(Commands.literal("perimeter")
                        .then(Commands.literal("plan")
                                .then(Commands.argument("settlement", UuidArgument.uuid())
                                        .suggests(NewFrontiersCommands::suggestSettlements)
                                        .then(Commands.argument("family", StringArgumentType.word())
                                                .executes(NewFrontiersCommands::perimeterPlan))))
                        .then(Commands.literal("list")
                                .then(Commands.argument("settlement", UuidArgument.uuid())
                                        .suggests(NewFrontiersCommands::suggestSettlements)
                                        .executes(NewFrontiersCommands::perimeterList)))
                        .then(Commands.literal("resolve")
                                .then(Commands.argument("settlement", UuidArgument.uuid())
                                        .suggests(NewFrontiersCommands::suggestSettlements)
                                        .executes(NewFrontiersCommands::perimeterResolve)))
                        .then(Commands.literal("importopenings")
                                .then(Commands.argument("settlement", UuidArgument.uuid())
                                        .suggests(NewFrontiersCommands::suggestSettlements)
                                        .then(Commands.argument("blueprint_path", StringArgumentType.greedyString())
                                                .executes(NewFrontiersCommands::importPerimeterOpenings))))
                        .then(Commands.literal("planat")
                                .then(Commands.argument("settlement", UuidArgument.uuid())
                                        .suggests(NewFrontiersCommands::suggestSettlements)
                                        .then(Commands.argument("definition", ResourceLocationArgument.id())
                                                .suggests(NewFrontiersCommands::suggestBuildings)
                                                .then(Commands.argument("x", IntegerArgumentType.integer())
                                                        .then(Commands.argument("y", IntegerArgumentType.integer())
                                                                .then(Commands.argument("z", IntegerArgumentType.integer())
                                                                        .then(Commands.argument("rotation",
                                                                                        IntegerArgumentType.integer(0, 3))
                                                                                .executes(NewFrontiersCommands::planPerimeterAt)))))))))
                .then(Commands.literal("footprintprep")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .suggests(NewFrontiersCommands::suggestSettlements)
                                .then(Commands.argument("max_adjust", IntegerArgumentType.integer(0, 8))
                                        .then(Commands.argument("blueprint_path", StringArgumentType.greedyString())
                                                .executes(NewFrontiersCommands::planFullFootprintPreparation)))))
                .then(Commands.literal("smooth")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .suggests(NewFrontiersCommands::suggestSettlements)
                                .executes(context -> planSmooth(context, 2))
                                .then(Commands.argument("max_adjust", IntegerArgumentType.integer(0, 8))
                                        .executes(context -> planSmooth(context,
                                                IntegerArgumentType.getInteger(context, "max_adjust"))))))
                .then(Commands.literal("corridor")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .suggests(NewFrontiersCommands::suggestSettlements)
                                .then(Commands.argument("start_x", IntegerArgumentType.integer())
                                        .then(Commands.argument("start_z", IntegerArgumentType.integer())
                                                .then(Commands.argument("end_x", IntegerArgumentType.integer())
                                                        .then(Commands.argument("end_z", IntegerArgumentType.integer())
                                                                .executes(NewFrontiersCommands::planRoadCorridor)))))))
                .then(Commands.literal("roadjob")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .suggests(NewFrontiersCommands::suggestSettlements)
                                .then(Commands.argument("start_x", IntegerArgumentType.integer())
                                        .then(Commands.argument("start_z", IntegerArgumentType.integer())
                                                .then(Commands.argument("end_x", IntegerArgumentType.integer())
                                                        .then(Commands.argument("end_z", IntegerArgumentType.integer())
                                                                .then(Commands.argument("radius",
                                                                                IntegerArgumentType.integer(4, 96))
                                                                        .executes(NewFrontiersCommands::planRoadJob))))))))
                .then(Commands.literal("roadfill")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .suggests(NewFrontiersCommands::suggestSettlements)
                                .then(Commands.argument("x", IntegerArgumentType.integer())
                                        .then(Commands.argument("z", IntegerArgumentType.integer())
                                                .then(Commands.argument("radius", IntegerArgumentType.integer(4, 96))
                                                        .executes(NewFrontiersCommands::planRoadFillJob))))))
                .then(Commands.literal("bridge")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .suggests(NewFrontiersCommands::suggestSettlements)
                                .then(Commands.argument("x", IntegerArgumentType.integer())
                                        .then(Commands.argument("z", IntegerArgumentType.integer())
                                                .then(Commands.argument("radius", IntegerArgumentType.integer(4, 96))
                                                        .then(Commands.argument("max_span", IntegerArgumentType.integer(1, 8))
                                                                .executes(NewFrontiersCommands::planBridgeJob)))))))
                .then(Commands.literal("route")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .suggests(NewFrontiersCommands::suggestSettlements)
                                .then(Commands.argument("start_x", IntegerArgumentType.integer())
                                        .then(Commands.argument("start_z", IntegerArgumentType.integer())
                                                .then(Commands.argument("end_x", IntegerArgumentType.integer())
                                                        .then(Commands.argument("end_z", IntegerArgumentType.integer())
                                                                .then(Commands.argument("radius",
                                                                                IntegerArgumentType.integer(4, 96))
                                                                        .executes(NewFrontiersCommands::planRoadRoute))))))))
                .then(Commands.literal("road")
                        .then(Commands.literal("plan")
                                .then(Commands.argument("settlement", UuidArgument.uuid())
                                        .suggests(NewFrontiersCommands::suggestSettlements)
                                        .then(Commands.argument("road", ResourceLocationArgument.id())
                                                .suggests(NewFrontiersCommands::suggestBuildings)
                                                .then(Commands.argument("axis", StringArgumentType.word())
                                                        .then(Commands.argument("half_tiles", IntegerArgumentType.integer(0, 8))
                                                                .executes(NewFrontiersCommands::planRoad))))))
                        .then(Commands.literal("planline")
                                .then(Commands.argument("settlement", UuidArgument.uuid())
                                        .suggests(NewFrontiersCommands::suggestSettlements)
                                        .then(Commands.argument("road", ResourceLocationArgument.id())
                                                .suggests(NewFrontiersCommands::suggestBuildings)
                                                .then(Commands.argument("axis", StringArgumentType.word())
                                                        .then(Commands.argument("from_tile", IntegerArgumentType.integer(-16, 16))
                                                                .then(Commands.argument("to_tile", IntegerArgumentType.integer(-16, 16))
                                                                        .then(Commands.argument("offset_x", IntegerArgumentType.integer(-64, 64))
                                                                                .then(Commands.argument("offset_z", IntegerArgumentType.integer(-64, 64))
                                                                                        .executes(NewFrontiersCommands::planRoadLine))))))))))
                .then(Commands.literal("remove")
                        .then(Commands.argument("building", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::removeBuildingRecord)))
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

    private static LiteralArgumentBuilder<CommandSourceStack> debugNode() {
        return Commands.literal("debug")
                .requires(NewFrontiersCommands::hasPermission)
                .then(Commands.literal("gen3")
                        .then(Commands.literal("diagnose")
                                .then(Commands.argument("settlementName", StringArgumentType.string())
                                        .executes(NewFrontiersCommands::debugGen3Diagnose))));
    }

    private static int debugGen3Diagnose(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        String name = StringArgumentType.getString(context, "settlementName");
        var settlements = settlementServiceOrFail(source);
        if (settlements == null) return 0;
        var settlement = settlements.list().stream()
                .filter(s -> s.name().equalsIgnoreCase(name)).findFirst().orElse(null);
        if (settlement == null) {
            source.sendFailure(Component.literal(PREFIX + "No settlement named '" + name + "'"));
            return 0;
        }
        var service = com.newfrontiers.construction.SettlementDevelopmentConstructionService.current().orElse(null);
        if (service == null) {
            source.sendFailure(Component.literal(PREFIX + "Development construction service not loaded"));
            return 0;
        }
        var lines = service.diagnoseSettlement(settlement);
        for (String line : lines) {
            source.sendSuccess(() -> Component.literal(PREFIX + line), false);
        }
        return 1;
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
                                                .executes(NewFrontiersCommands::removeStock)))))
                .then(Commands.literal("provisionAll")
                        .then(Commands.argument("resource", ResourceLocationArgument.id())
                                .then(Commands.argument("amount", IntegerArgumentType.integer(1))
                                        .executes(NewFrontiersCommands::provisionAllStock))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> economyNode() {
        return Commands.literal("economy")
                .requires(NewFrontiersCommands::hasPermission)
                .then(Commands.literal("inspect")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::inspectEconomy)))
                .then(Commands.literal("balance")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::inspectCurrencyBalance)))
                .then(Commands.literal("transactions")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::listCurrencyTransactions)))
                .then(Commands.literal("catalogue")
                        .then(Commands.literal("validate")
                                .executes(NewFrontiersCommands::catalogueValidate))
                        .then(Commands.literal("dump")
                                .executes(NewFrontiersCommands::catalogueDump)));
    }

    private static int catalogueValidate(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        try {
            var service = com.newfrontiers.economy.catalog.ItemCatalogueService.ensure(source.getServer());
            var report = service.report();
            for (String line : report.summaryLines()) {
                source.sendSuccess(() -> Component.literal(PREFIX + line), false);
            }
            return report.valid() ? 1 : 0;
        } catch (RuntimeException e) {
            source.sendFailure(Component.literal(PREFIX + "Catalogue validation failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int catalogueDump(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        try {
            var service = com.newfrontiers.economy.catalog.ItemCatalogueService.ensure(source.getServer());
            var catalogue = service.catalogue();
            for (String line : catalogue.report().summaryLines()) {
                source.sendSuccess(() -> Component.literal(PREFIX + line), false);
            }
            for (String line : catalogue.dumpLines()) {
                source.sendSuccess(() -> Component.literal("  " + line), false);
            }
            return catalogue.size();
        } catch (RuntimeException e) {
            source.sendFailure(Component.literal(PREFIX + "Catalogue dump failed: " + e.getMessage()));
            return 0;
        }
    }

    private static LiteralArgumentBuilder<CommandSourceStack> militaryNode() {
        LiteralArgumentBuilder<CommandSourceStack> node = Commands.literal("military")
                .requires(NewFrontiersCommands::hasPermission)
                .then(Commands.literal("status").executes(NewFrontiersCommands::militaryStatus))
                .then(Commands.literal("org")
                        .then(Commands.literal("create")
                                .then(Commands.argument("settlement", UuidArgument.uuid())
                                        .then(Commands.argument("name", StringArgumentType.string())
                                                .executes(NewFrontiersCommands::createMilitaryOrg))))
                        .then(Commands.literal("list").executes(NewFrontiersCommands::listMilitaryOrgs))
                        .then(Commands.literal("inspect")
                                .then(Commands.argument("id", UuidArgument.uuid())
                                        .executes(NewFrontiersCommands::inspectMilitaryOrg))))
                .then(Commands.literal("deploy")
                        .then(Commands.argument("org", UuidArgument.uuid())
                                .then(Commands.argument("x", IntegerArgumentType.integer())
                                        .then(Commands.argument("y", IntegerArgumentType.integer())
                                                .then(Commands.argument("z", IntegerArgumentType.integer())
                                                        .then(Commands.argument("owner", UuidArgument.uuid())
                                                                .executes(NewFrontiersCommands::deployMilitaryTower)))))))
                .then(Commands.literal("associate")
                        .then(Commands.argument("org", UuidArgument.uuid())
                                .then(Commands.argument("entity", UuidArgument.uuid())
                                        .executes(NewFrontiersCommands::associateMilitaryEntity))))
                .then(Commands.literal("assets").executes(NewFrontiersCommands::listMilitaryAssets))
                .then(Commands.literal("asset")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::inspectMilitaryAsset)))
                .then(Commands.literal("reconcile").executes(NewFrontiersCommands::reconcileMilitaryAssets))
                .then(Commands.literal("mission")
                        .then(Commands.literal("create")
                                .then(Commands.argument("org", UuidArgument.uuid())
                                        .then(Commands.argument("x", IntegerArgumentType.integer())
                                                .then(Commands.argument("y", IntegerArgumentType.integer())
                                                        .then(Commands.argument("z", IntegerArgumentType.integer())
                                                                .then(Commands.argument("radius", IntegerArgumentType.integer(1, 128))
                                                                        .then(Commands.argument("resource", net.minecraft.commands.arguments.ResourceLocationArgument.id())
                                                                                .then(Commands.argument("quantity", LongArgumentType.longArg(1L))
                                                                                        .executes(NewFrontiersCommands::createDefenseMission)))))))))
                        .then(Commands.literal("strike")
                                .then(Commands.argument("org", UuidArgument.uuid())
                                        .then(Commands.argument("target", UuidArgument.uuid())
                                                .then(Commands.argument("resource", net.minecraft.commands.arguments.ResourceLocationArgument.id())
                                                        .then(Commands.argument("quantity", LongArgumentType.longArg(1L))
                                                                .executes(NewFrontiersCommands::createStrikePlan))))))
                        .then(Commands.literal("list").executes(NewFrontiersCommands::listMilitaryMissions))
                        .then(Commands.literal("inspect")
                                .then(Commands.argument("id", UuidArgument.uuid())
                                        .executes(NewFrontiersCommands::inspectMilitaryMission)))
                        .then(Commands.literal("dispatch")
                                .then(Commands.argument("id", UuidArgument.uuid())
                                        .executes(NewFrontiersCommands::dispatchMilitaryMission)))
                        .then(Commands.literal("cancel")
                                .then(Commands.argument("id", UuidArgument.uuid())
                                        .executes(NewFrontiersCommands::cancelMilitaryMission)))
                        .then(Commands.literal("reserve")
                                .then(Commands.argument("id", UuidArgument.uuid())
                                        .executes(NewFrontiersCommands::reserveMilitaryMission))))
                .then(Commands.literal("threat")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::militaryThreat)
                                .then(Commands.argument("radius", IntegerArgumentType.integer(1, 128))
                                        .executes(NewFrontiersCommands::militaryThreatRadius))))
                .then(Commands.literal("engagements")
                        .executes(NewFrontiersCommands::militaryEngagements)
                        .then(Commands.argument("mission", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::militaryEngagementsMission)));
        return com.newfrontiers.core.commands.MilitarySupportCommands.attach(node);
    }

    private static MilitaryService militaryServiceOrFail(CommandSourceStack source) {
        var service = com.newfrontiers.military.MilitaryRuntime.current();
        if (service.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Military service is not available"));
            return null;
        }
        return service.get();
    }

    private static int militaryStatus(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitaryService service = militaryServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        var m = service.metrics();
        source.sendSuccess(() -> Component.literal(PREFIX + "Military service: Superb Warfare="
                + (m.superbWarfareAvailable() ? "available" : "unavailable")
                + " organizations=" + m.organizations() + " assets=" + m.assets()
                + " nonTerminalMissions=" + m.nonTerminalMissions() + " ticks=" + m.ticks()
                + " missionsObserved=" + m.missionsObserved() + " deferred=" + m.missionsDeferred()
                + " engagements=" + m.engagements() + " failedTicks=" + m.failedTicks()
                + " lastTickUs=" + m.lastTickMicros() + " worstTickUs=" + m.worstTickMicros()), false);
        return 1;
    }

    private static int createMilitaryOrg(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitaryService service = militaryServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        try {
            UUID settlement = UuidArgument.getUuid(context, "settlement");
            String name = StringArgumentType.getString(context, "name");
            var org = service.createOrganization(settlement, name, "GARRISON");
            source.sendSuccess(() -> Component.literal(PREFIX + "Created military organization [" + org.id()
                    + "] '" + org.name() + "' settlement=" + org.settlementId() + " bloc=" + org.blocId()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int listMilitaryOrgs(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitaryService service = militaryServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        var orgs = settlements().worldData().militaryOrganizations();
        source.sendSuccess(() -> Component.literal(PREFIX + "Military organizations (" + orgs.size() + "):"), false);
        for (var org : orgs) {
            source.sendSuccess(() -> Component.literal("  [" + org.id() + "] " + org.name() + " type="
                    + org.type() + " status=" + org.status() + " settlement=" + org.settlementId()
                    + " bloc=" + org.blocId()), false);
        }
        return orgs.size();
    }

    private static int inspectMilitaryOrg(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitaryService service = militaryServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        try {
            UUID id = UuidArgument.getUuid(context, "id");
            var org = service.organization(id);
            source.sendSuccess(() -> Component.literal(PREFIX + "Military organization [" + org.id()
                    + "] '" + org.name() + "' type=" + org.type() + " status=" + org.status()
                    + " settlement=" + org.settlementId() + " bloc=" + org.blocId()), false);
            for (var asset : service.assetsForOrganization(id)) {
                source.sendSuccess(() -> Component.literal("  asset [" + asset.id() + "] entity="
                        + asset.entityId() + " type=" + asset.entityTypeId() + " status=" + asset.status()
                        + " health=" + asset.health() + "/" + asset.maxHealth() + " energy=" + asset.energy()
                        + " owner=" + asset.ownerPlayerId() + " " + asset.message()), false);
            }
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int deployMilitaryTower(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitaryService service = militaryServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        try {
            UUID org = UuidArgument.getUuid(context, "org");
            BlockPos pos = new BlockPos(IntegerArgumentType.getInteger(context, "x"),
                    IntegerArgumentType.getInteger(context, "y"),
                    IntegerArgumentType.getInteger(context, "z"));
            UUID owner = UuidArgument.getUuid(context, "owner");
            var asset = service.deployTower(org, pos, owner);
            source.sendSuccess(() -> Component.literal(PREFIX + "Deployed military asset [" + asset.id()
                    + "] entity=" + asset.entityId() + " type=" + asset.entityTypeId() + " status="
                    + asset.status() + " health=" + asset.health() + " energy=" + asset.energy()
                    + " owner=" + asset.ownerPlayerId()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int associateMilitaryEntity(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitaryService service = militaryServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        try {
            UUID org = UuidArgument.getUuid(context, "org");
            UUID entity = UuidArgument.getUuid(context, "entity");
            var asset = service.associateEntity(org, entity);
            source.sendSuccess(() -> Component.literal(PREFIX + "Associated military asset [" + asset.id()
                    + "] entity=" + asset.entityId() + " type=" + asset.entityTypeId() + " status="
                    + asset.status()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int listMilitaryAssets(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitaryService service = militaryServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        var assets = settlements().worldData().militaryAssets();
        source.sendSuccess(() -> Component.literal(PREFIX + "Military assets (" + assets.size() + "):"), false);
        for (var asset : assets) {
            source.sendSuccess(() -> Component.literal("  [" + asset.id() + "] entity=" + asset.entityId()
                    + " type=" + asset.entityTypeId() + " org=" + asset.organizationId() + " status="
                    + asset.status() + " health=" + asset.health() + "/" + asset.maxHealth()
                    + " energy=" + asset.energy() + " at=" + asset.position().toShortString()
                    + " " + asset.message()), false);
        }
        return assets.size();
    }

    private static int inspectMilitaryAsset(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitaryService service = militaryServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        var asset = settlements().worldData().militaryAsset(id);
        if (asset.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "No military asset with id " + id));
            return 0;
        }
        var a = asset.get();
        source.sendSuccess(() -> Component.literal(PREFIX + "Military asset [" + a.id() + "] entity="
                + a.entityId() + " type=" + a.entityTypeId() + " org=" + a.organizationId()
                + " settlement=" + a.settlementId() + " status=" + a.status() + " health=" + a.health()
                + "/" + a.maxHealth() + " energy=" + a.energy() + " owner=" + a.ownerPlayerId()
                + " pos=" + a.position().toShortString() + " lastObserved=" + a.lastObservedGameTime()
                + " message=" + a.message()), false);
        return 1;
    }

    private static int reconcileMilitaryAssets(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitaryService service = militaryServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        try {
            service.tick();
            source.sendSuccess(() -> Component.literal(PREFIX + "Reconciled military assets and missions"), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int createDefenseMission(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitaryService service = militaryServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        try {
            UUID org = UuidArgument.getUuid(context, "org");
            BlockPos area = new BlockPos(IntegerArgumentType.getInteger(context, "x"),
                    IntegerArgumentType.getInteger(context, "y"),
                    IntegerArgumentType.getInteger(context, "z"));
            int radius = IntegerArgumentType.getInteger(context, "radius");
            ItemResource resource = ItemResource.parse(net.minecraft.commands.arguments.ResourceLocationArgument
                    .getId(context, "resource").toString());
            long quantity = LongArgumentType.getLong(context, "quantity");
            var mission = service.createDefenseMission(org, area, radius, resource, quantity);
            source.sendSuccess(() -> Component.literal(PREFIX + "Defense mission [" + mission.id()
                    + "] status=" + mission.status() + " supplies=" + mission.supplies() + " message="
                    + mission.message()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int createStrikePlan(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitaryService service = militaryServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        try {
            UUID org = UuidArgument.getUuid(context, "org");
            UUID target = UuidArgument.getUuid(context, "target");
            ItemResource resource = ItemResource.parse(net.minecraft.commands.arguments.ResourceLocationArgument
                    .getId(context, "resource").toString());
            long quantity = LongArgumentType.getLong(context, "quantity");
            var mission = service.createStrikePlan(org, target, resource, quantity);
            source.sendSuccess(() -> Component.literal(PREFIX + "Strike plan [" + mission.id()
                    + "] status=" + mission.status() + " message=" + mission.message()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int listMilitaryMissions(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitaryService service = militaryServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        var missions = settlements().worldData().militaryMissions();
        source.sendSuccess(() -> Component.literal(PREFIX + "Military missions (" + missions.size() + "):"), false);
        for (var mission : missions) {
            source.sendSuccess(() -> Component.literal("  [" + mission.id() + "] " + mission.type()
                    + " status=" + mission.status() + " org=" + mission.organizationId()
                    + " area=" + mission.area().toShortString() + " r=" + mission.radius()
                    + " supplies=" + mission.supplies() + " reserved=" + mission.suppliesReserved()
                    + " consumed=" + mission.suppliesConsumed() + " hostilesSeen=" + mission.hostilesSeen()
                    + " shots=" + mission.shots() + " hits=" + mission.hits() + " kills=" + mission.kills()
                    + " " + mission.message()), false);
        }
        return missions.size();
    }

    private static int inspectMilitaryMission(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitaryService service = militaryServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        var mission = settlements().worldData().militaryMission(id);
        if (mission.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "No military mission with id " + id));
            return 0;
        }
        var m = mission.get();
        source.sendSuccess(() -> Component.literal(PREFIX + "Military mission [" + m.id() + "] " + m.type()
                + " status=" + m.status() + " org=" + m.organizationId() + " settlement=" + m.settlementId()
                + " area=" + m.area().toShortString() + " r=" + m.radius()
                + " target=" + m.targetSettlementId() + " supplies=" + m.supplies()
                + " reserved=" + m.suppliesReserved() + " consumed=" + m.suppliesConsumed()
                + " observedHostiles=" + m.observedHostileIds().size() + " hostilesSeen=" + m.hostilesSeen()
                + " shots=" + m.shots() + " hits=" + m.hits() + " kills=" + m.kills()
                + " created=" + m.createdGameTime() + " started=" + m.startedGameTime()
                + " completed=" + m.completedGameTime() + " message=" + m.message()), false);
        return 1;
    }

    private static int dispatchMilitaryMission(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitaryService service = militaryServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        try {
            var mission = service.dispatchMission(UuidArgument.getUuid(context, "id"));
            source.sendSuccess(() -> Component.literal(PREFIX + "Mission [" + mission.id() + "] -> "
                    + mission.status() + ": " + mission.message()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int cancelMilitaryMission(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitaryService service = militaryServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        try {
            var mission = service.cancelMission(UuidArgument.getUuid(context, "id"));
            source.sendSuccess(() -> Component.literal(PREFIX + "Mission [" + mission.id() + "] -> "
                    + mission.status() + ": " + mission.message()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int reserveMilitaryMission(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitaryService service = militaryServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        try {
            var mission = service.tryReserveSupplies(UuidArgument.getUuid(context, "id"));
            source.sendSuccess(() -> Component.literal(PREFIX + "Mission [" + mission.id() + "] -> "
                    + mission.status() + ": " + mission.message()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int militaryThreat(CommandContext<CommandSourceStack> context) {
        return militaryThreat(context, 0);
    }

    private static int militaryThreatRadius(CommandContext<CommandSourceStack> context) {
        return militaryThreat(context, IntegerArgumentType.getInteger(context, "radius"));
    }

    private static int militaryThreat(CommandContext<CommandSourceStack> context, int radius) {
        CommandSourceStack source = context.getSource();
        MilitaryService service = militaryServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        try {
            UUID settlement = UuidArgument.getUuid(context, "settlement");
            var assessment = service.assessThreat(settlement, radius);
            source.sendSuccess(() -> Component.literal(PREFIX + "Threat assessment settlement="
                    + settlement + " status=" + assessment.status() + " hostiles="
                    + assessment.hostileCount() + " activeConflicts=" + assessment.activeConflicts()
                    + " ids=" + assessment.hostileIds() + " message=" + assessment.message()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int militaryEngagements(CommandContext<CommandSourceStack> context) {
        return militaryEngagements(context, null);
    }

    private static int militaryEngagementsMission(CommandContext<CommandSourceStack> context) {
        return militaryEngagements(context, UuidArgument.getUuid(context, "mission"));
    }

    private static int militaryEngagements(CommandContext<CommandSourceStack> context, UUID missionId) {
        CommandSourceStack source = context.getSource();
        MilitaryService service = militaryServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        var records = service.engagements(missionId);
        source.sendSuccess(() -> Component.literal(PREFIX + "Engagement records (" + records.size() + "):"), false);
        for (var record : records) {
            source.sendSuccess(() -> Component.literal("  [" + record.id() + "] " + record.type()
                    + " mission=" + record.missionId() + " actor=" + record.actorEntityId()
                    + " target=" + record.targetEntityId() + " time=" + record.gameTime()
                    + " " + record.detail()), false);
        }
        return records.size();
    }

    private static LiteralArgumentBuilder<CommandSourceStack> simulationNode() {
        return Commands.literal("simulation")
                .requires(NewFrontiersCommands::hasPermission)
                .then(Commands.literal("inspect")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::inspectBackgroundState)))
                .then(Commands.literal("metrics").executes(NewFrontiersCommands::simulationMetrics))
                .then(Commands.literal("events").executes(NewFrontiersCommands::listSimulationEvents))
                .then(Commands.literal("pass").executes(NewFrontiersCommands::forceBackgroundPass))
                .then(Commands.literal("reset").executes(NewFrontiersCommands::resetSimulationMetrics))
                .then(Commands.literal("seed")
                        .then(Commands.argument("count", IntegerArgumentType.integer(1, 512))
                                .executes(NewFrontiersCommands::seedSettlements)));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> caravanNode() {
        return Commands.literal("caravan")
                .requires(NewFrontiersCommands::hasPermission)
                .then(Commands.literal("list").executes(NewFrontiersCommands::listCaravans))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::inspectCaravan)))
                .then(Commands.literal("dispatch")
                        .then(Commands.argument("origin", UuidArgument.uuid())
                                .then(Commands.argument("destination", UuidArgument.uuid())
                                        .then(Commands.argument("resource", net.minecraft.commands.arguments.ResourceLocationArgument.id())
                                                .then(Commands.argument("quantity", IntegerArgumentType.integer(1, 100000))
                                                        .executes(NewFrontiersCommands::dispatchCaravan))))))
                .then(Commands.literal("cancel")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::cancelCaravan)))
                .then(Commands.literal("fail")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .then(Commands.argument("reason", StringArgumentType.greedyString())
                                        .executes(NewFrontiersCommands::failCaravan))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> tradecaravanNode() {
        return Commands.literal("tradecaravan")
                .requires(NewFrontiersCommands::hasPermission)
                .then(Commands.literal("list").executes(NewFrontiersCommands::listTradeCaravans))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::inspectTradeCaravan)))
                .then(Commands.literal("dispatch")
                        .then(Commands.argument("origin", UuidArgument.uuid())
                                .then(Commands.argument("destination", UuidArgument.uuid())
                                        .then(Commands.argument("resource",
                                                        net.minecraft.commands.arguments.ResourceLocationArgument.id())
                                                .then(Commands.argument("quantity", IntegerArgumentType.integer(1, 16384))
                                                        .then(Commands.argument("payment", LongArgumentType.longArg(0L, 1_000_000_000_000L))
                                                                .then(Commands.argument("escorts", IntegerArgumentType.integer(0, 6))
                                                                        .executes(NewFrontiersCommands::dispatchTradeCaravan))))))))
                .then(Commands.literal("cancel")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::cancelTradeCaravan)))
                .then(Commands.literal("recover")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::recoverTradeCaravan)))
                .then(Commands.literal("incidents")
                        .then(Commands.argument("limit", IntegerArgumentType.integer(1, 100))
                                .executes(NewFrontiersCommands::listTradeIncidents)))
                .then(Commands.literal("metrics").executes(NewFrontiersCommands::tradeCaravanMetrics))
                .then(Commands.literal("pass").executes(NewFrontiersCommands::forceTradeCaravanPass));
    }

    private static int listTradeCaravans(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var service = com.newfrontiers.tradecaravan.TradeCaravanService.current().orElse(null);
        if (service == null) {
            source.sendFailure(Component.literal(PREFIX + "Physical trade caravan service is not available"));
            return 0;
        }
        var shipments = service.data().tradeShipments();
        source.sendSuccess(() -> Component.literal(PREFIX + "Physical trade shipments (" + shipments.size() + "):"), false);
        for (var s : shipments) {
            source.sendSuccess(() -> Component.literal("  [" + s.id() + "] " + s.stage() + " "
                    + s.sourceSettlementId() + " -> " + s.destinationSettlementId()
                    + " cargo=" + s.manifestCargo().size() + " stacks payment=" + s.paymentAmount()
                    + " remaining=" + s.remainingPayment() + " waypoint=" + s.waypointIndex() + "/" + s.route().size()
                    + " carrier=" + s.caravanEntityId() + " " + s.message()), false);
        }
        return shipments.size();
    }

    private static int inspectTradeCaravan(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var service = com.newfrontiers.tradecaravan.TradeCaravanService.current().orElse(null);
        if (service == null) {
            source.sendFailure(Component.literal(PREFIX + "Physical trade caravan service is not available"));
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        var found = service.data().tradeShipment(id);
        if (found.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "No physical trade shipment with id " + id));
            return 0;
        }
        var s = found.get();
        var purse = service.data().tradeCaravanPurse(id).orElse(null);
        source.sendSuccess(() -> Component.literal(PREFIX + "Trade shipment " + s.id() + ": stage=" + s.stage()
                + " " + s.sourceSettlementId() + " -> " + s.destinationSettlementId()
                + " dimension=" + s.dimension() + " cargoStacks=" + s.manifestCargo().size()
                + " stolenStacks=" + s.stolenCargo().size() + " droppedStacks=" + s.droppedCargo().size()
                + " deliveredStacks=" + s.deliveredCargo().size()
                + " payment=" + s.paymentAmount() + " delivered=" + s.paymentDelivered()
                + " refunded=" + s.paymentRefunded() + " stolen=" + s.paymentStolen()
                + " escrowRemaining=" + (purse == null ? 0L : purse.remaining())
                + " purseRevision=" + (purse == null ? 0 : purse.revision())
                + " routePoints=" + s.route().size() + " waypoint=" + s.waypointIndex()
                + " carrier=" + s.caravanEntityId() + " escorts=" + s.escortNpcIds()
                + " robberies=" + s.robberyCount() + " message=" + s.message()), false);
        return 1;
    }

    private static int dispatchTradeCaravan(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var service = com.newfrontiers.tradecaravan.TradeCaravanService.current().orElse(null);
        if (service == null) {
            source.sendFailure(Component.literal(PREFIX + "Physical trade caravan service is not available"));
            return 0;
        }
        UUID origin = UuidArgument.getUuid(context, "origin");
        UUID destination = UuidArgument.getUuid(context, "destination");
        var resource = net.minecraft.commands.arguments.ResourceLocationArgument.getId(context, "resource");
        int quantity = IntegerArgumentType.getInteger(context, "quantity");
        long payment = LongArgumentType.getLong(context, "payment");
        int escorts = IntegerArgumentType.getInteger(context, "escorts");
        try {
            var shipment = service.dispatch(origin, destination, resource, quantity, payment, escorts);
            source.sendSuccess(() -> Component.literal(PREFIX + "Dispatched physical trade shipment [" + shipment.id()
                    + "] " + quantity + "x " + resource + " " + origin + " -> " + destination
                    + " payment=" + payment + " carrier=" + shipment.caravanEntityId()
                    + " routePoints=" + shipment.route().size()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int cancelTradeCaravan(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var service = com.newfrontiers.tradecaravan.TradeCaravanService.current().orElse(null);
        if (service == null) {
            source.sendFailure(Component.literal(PREFIX + "Physical trade caravan service is not available"));
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        try {
            service.cancel(id);
            var shipment = service.data().tradeShipment(id).orElse(null);
            source.sendSuccess(() -> Component.literal(PREFIX + "Trade shipment " + id + " cancel reconciled: "
                    + (shipment == null ? "unknown" : shipment.stage() + " " + shipment.message())), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int recoverTradeCaravan(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var service = com.newfrontiers.tradecaravan.TradeCaravanService.current().orElse(null);
        if (service == null) {
            source.sendFailure(Component.literal(PREFIX + "Physical trade caravan service is not available"));
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        try {
            service.recover(id);
            var shipment = service.data().tradeShipment(id).orElse(null);
            source.sendSuccess(() -> Component.literal(PREFIX + "Trade shipment " + id + " recovery reconciled: "
                    + (shipment == null ? "unknown" : shipment.stage() + " " + shipment.message())), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int listTradeIncidents(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var service = com.newfrontiers.tradecaravan.TradeCaravanService.current().orElse(null);
        if (service == null) {
            source.sendFailure(Component.literal(PREFIX + "Physical trade caravan service is not available"));
            return 0;
        }
        int limit = IntegerArgumentType.getInteger(context, "limit");
        var incidents = service.data().tradeIncidents();
        int start = Math.max(0, incidents.size() - limit);
        for (int i = start; i < incidents.size(); i++) {
            var incident = incidents.get(i);
            source.sendSuccess(() -> Component.literal("  [" + incident.id() + "] " + incident.type()
                    + " shipment=" + incident.shipmentId() + " cargoStacks=" + incident.cargo().size()
                    + " money=" + incident.money() + " attacker=" + incident.attackerNpcId()
                    + " faction=" + incident.attackerFaction() + " tick=" + incident.tick()
                    + " " + incident.message()), false);
        }
        return Math.max(0, incidents.size() - start);
    }

    private static int tradeCaravanMetrics(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var service = com.newfrontiers.tradecaravan.TradeCaravanService.current().orElse(null);
        if (service == null) {
            source.sendFailure(Component.literal(PREFIX + "Physical trade caravan service is not available"));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(PREFIX + service.metricsSummary()), false);
        return 1;
    }

    private static int forceTradeCaravanPass(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var service = com.newfrontiers.tradecaravan.TradeCaravanService.current().orElse(null);
        if (service == null) {
            source.sendFailure(Component.literal(PREFIX + "Physical trade caravan service is not available"));
            return 0;
        }
        service.reconcileNow();
        source.sendSuccess(() -> Component.literal(PREFIX + "Physical trade caravan pass complete: "
                + service.metricsSummary()), false);
        return 1;
    }

    private static LiteralArgumentBuilder<CommandSourceStack> walletNode() {
        return Commands.literal("wallet")
                .requires(NewFrontiersCommands::hasPermission)
                .then(Commands.literal("balance")
                        .then(Commands.argument("player", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::walletBalance)))
                .then(Commands.literal("transactions")
                        .then(Commands.argument("player", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::walletTransactions)))
                .then(Commands.literal("toPlayer")
                        .then(Commands.argument("from", UuidArgument.uuid())
                                .then(Commands.argument("to", UuidArgument.uuid())
                                        .then(Commands.argument("amount", LongArgumentType.longArg(1L))
                                                .then(Commands.argument("reference", StringArgumentType.word())
                                                        .executes(NewFrontiersCommands::walletToPlayer))))))
                .then(Commands.literal("toSettlement")
                        .then(Commands.argument("player", UuidArgument.uuid())
                                .then(Commands.argument("settlement", UuidArgument.uuid())
                                        .then(Commands.argument("amount", LongArgumentType.longArg(1L))
                                                .then(Commands.argument("reference", StringArgumentType.word())
                                                        .executes(NewFrontiersCommands::walletToSettlement))))))
                .then(Commands.literal("fromSettlement")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .then(Commands.argument("player", UuidArgument.uuid())
                                        .then(Commands.argument("amount", LongArgumentType.longArg(1L))
                                                .then(Commands.argument("reference", StringArgumentType.word())
                                                        .executes(NewFrontiersCommands::walletFromSettlement))))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> blocNode() {        return Commands.literal("bloc")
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
                                                .executes(NewFrontiersCommands::adjustDiplomacy)))))
                .then(reputationNode())
                .then(agreementNode())
                .then(tradeNode())
                .then(conflictNode())
                .then(allianceNode())
                .then(historyNode());
    }

    private static LiteralArgumentBuilder<CommandSourceStack> reputationNode() {
        return Commands.literal("reputation")
                .then(Commands.literal("list").executes(NewFrontiersCommands::listReputation))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("from", ResourceLocationArgument.id())
                                .then(Commands.argument("to", ResourceLocationArgument.id())
                                        .executes(NewFrontiersCommands::inspectReputation))))
                .then(Commands.literal("set")
                        .then(Commands.argument("from", ResourceLocationArgument.id())
                                .then(Commands.argument("to", ResourceLocationArgument.id())
                                        .then(Commands.argument("value", IntegerArgumentType.integer(0, 100))
                                                .executes(NewFrontiersCommands::setReputation)))))
                .then(Commands.literal("adjust")
                        .then(Commands.argument("from", ResourceLocationArgument.id())
                                .then(Commands.argument("to", ResourceLocationArgument.id())
                                        .then(Commands.argument("delta", IntegerArgumentType.integer(-100, 100))
                                                .executes(NewFrontiersCommands::adjustReputation)))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> agreementNode() {
        return Commands.literal("agreement")
                .then(Commands.literal("list").executes(NewFrontiersCommands::listAgreements))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::inspectAgreement)))
                .then(Commands.literal("propose")
                        .then(Commands.literal("trade")
                                .then(Commands.argument("a", ResourceLocationArgument.id())
                                        .then(Commands.argument("b", ResourceLocationArgument.id())
                                                .executes(NewFrontiersCommands::proposeTrade)
                                                .then(Commands.argument("hours", IntegerArgumentType.integer(1, 8760))
                                                        .executes(NewFrontiersCommands::proposeTradeHours)))))
                        .then(Commands.literal("alliance")
                                .then(Commands.argument("a", ResourceLocationArgument.id())
                                        .then(Commands.argument("b", ResourceLocationArgument.id())
                                                .executes(NewFrontiersCommands::proposeAlliance)
                                                .then(Commands.argument("open", BoolArgumentType.bool())
                                                        .executes(NewFrontiersCommands::proposeAllianceOpen))))))
                .then(Commands.literal("accept")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::acceptAgreement)))
                .then(Commands.literal("reject")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::rejectAgreement)))
                .then(Commands.literal("terminate")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::terminateAgreement)));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> tradeNode() {
        return Commands.literal("trade")
                .then(Commands.literal("inspect")
                        .then(Commands.argument("a", ResourceLocationArgument.id())
                                .then(Commands.argument("b", ResourceLocationArgument.id())
                                        .executes(NewFrontiersCommands::inspectTrade))))
                .then(Commands.literal("check")
                        .then(Commands.argument("a", ResourceLocationArgument.id())
                                .then(Commands.argument("b", ResourceLocationArgument.id())
                                        .then(Commands.argument("item", ResourceLocationArgument.id())
                                                .executes(NewFrontiersCommands::checkTradeResource)))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> conflictNode() {
        return Commands.literal("conflict")
                .then(Commands.literal("list").executes(NewFrontiersCommands::listConflicts))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::inspectConflict)))
                .then(Commands.literal("create")
                        .then(Commands.argument("type", StringArgumentType.word())
                                .suggests(NewFrontiersCommands::suggestConflictTypes)
                                .then(Commands.argument("initiator", ResourceLocationArgument.id())
                                        .then(Commands.argument("other", ResourceLocationArgument.id())
                                                .executes(NewFrontiersCommands::createConflict)))))
                .then(Commands.literal("activate")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::activateConflict)))
                .then(Commands.literal("ceasefire")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::ceasefireConflict)))
                .then(Commands.literal("resolve")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::resolveConflict)))
                .then(Commands.literal("terminate")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::terminateConflict)));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> allianceNode() {
        return Commands.literal("alliance")
                .then(Commands.literal("list").executes(NewFrontiersCommands::listAlliances))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::inspectAlliance)))
                .then(Commands.literal("join")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .then(Commands.argument("bloc", ResourceLocationArgument.id())
                                        .executes(NewFrontiersCommands::joinAlliance))))
                .then(Commands.literal("leave")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .then(Commands.argument("bloc", ResourceLocationArgument.id())
                                        .executes(NewFrontiersCommands::leaveAlliance))))
                .then(Commands.literal("dissolve")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::dissolveAlliance)));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> historyNode() {
        return Commands.literal("history")
                .executes(NewFrontiersCommands::listHistory)
                .then(Commands.argument("limit", IntegerArgumentType.integer(1, 200))
                        .executes(NewFrontiersCommands::listHistoryLimit));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> waypointNode() {
        return Commands.literal("waypoint")
                .requires(NewFrontiersCommands::hasPermission)
                .then(Commands.literal("create")
                        .then(Commands.argument("name", StringArgumentType.string())
                                .then(Commands.argument("category", StringArgumentType.word())
                                        .suggests(NewFrontiersCommands::suggestWaypointCategories)
                                        .executes(NewFrontiersCommands::createWaypoint)
                                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                                .suggests(NewFrontiersCommands::suggestSettlements)
                                                .executes(NewFrontiersCommands::createWaypointForSettlement)))))
                .then(Commands.literal("list").executes(NewFrontiersCommands::listWaypoints))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::inspectWaypoint)))
                .then(Commands.literal("update")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .then(Commands.argument("name", StringArgumentType.string())
                                        .then(Commands.argument("category", StringArgumentType.word())
                                                .suggests(NewFrontiersCommands::suggestWaypointCategories)
                                                .executes(NewFrontiersCommands::updateWaypoint)))))
                .then(Commands.literal("enable")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::enableWaypoint)))
                .then(Commands.literal("disable")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::disableWaypoint)))
                .then(Commands.literal("remove")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::removeWaypoint)));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> networkNode() {
        return Commands.literal("network")
                .requires(NewFrontiersCommands::hasPermission)
                .then(Commands.literal("connect")
                        .then(Commands.argument("source", UuidArgument.uuid())
                                .suggests(NewFrontiersCommands::suggestWaypoints)
                                .then(Commands.argument("destination", UuidArgument.uuid())
                                        .suggests(NewFrontiersCommands::suggestWaypoints)
                                        .then(Commands.argument("mode", ResourceLocationArgument.id())
                                                .suggests(NewFrontiersCommands::suggestTransportModes)
                                                .then(Commands.argument("cost", DoubleArgumentType.doubleArg(0.0001, 1_000_000.0))
                                                        .executes(NewFrontiersCommands::connectNetworkDirected)
                                                        .then(Commands.argument("bidirectional", BoolArgumentType.bool())
                                                                .executes(NewFrontiersCommands::connectNetworkBidirectional)))))))
                .then(Commands.literal("disconnect")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::disconnectNetwork)))
                .then(Commands.literal("list").executes(NewFrontiersCommands::listNetwork))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::inspectNetwork)))
                .then(Commands.literal("enable")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::enableNetwork)))
                .then(Commands.literal("disable")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::disableNetwork)));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> routeNode() {
        return Commands.literal("route")
                .requires(NewFrontiersCommands::hasPermission)
                .then(Commands.literal("find")
                        .then(Commands.argument("source", UuidArgument.uuid())
                                .suggests(NewFrontiersCommands::suggestWaypoints)
                                .then(Commands.argument("destination", UuidArgument.uuid())
                                        .suggests(NewFrontiersCommands::suggestWaypoints)
                                        .executes(NewFrontiersCommands::routeFindAll)
                                        .then(Commands.argument("mode", ResourceLocationArgument.id())
                                                .suggests(NewFrontiersCommands::suggestTransportModes)
                                                .executes(NewFrontiersCommands::routeFindMode)))))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("source", UuidArgument.uuid())
                                .suggests(NewFrontiersCommands::suggestWaypoints)
                                .then(Commands.argument("destination", UuidArgument.uuid())
                                        .suggests(NewFrontiersCommands::suggestWaypoints)
                                        .executes(NewFrontiersCommands::routeInspectAll)
                                        .then(Commands.argument("mode", ResourceLocationArgument.id())
                                                .suggests(NewFrontiersCommands::suggestTransportModes)
                                                .executes(NewFrontiersCommands::routeInspectMode)))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> logisticsNode() {
        return Commands.literal("logistics")
                .requires(NewFrontiersCommands::hasPermission)
                .then(Commands.literal("create")
                        .then(Commands.argument("source", UuidArgument.uuid())
                                .suggests(NewFrontiersCommands::suggestWaypoints)
                                .then(Commands.argument("destination", UuidArgument.uuid())
                                        .suggests(NewFrontiersCommands::suggestWaypoints)
                                        .then(Commands.argument("item", ResourceLocationArgument.id())
                                                .then(Commands.argument("quantity", IntegerArgumentType.integer(1, 1_000_000))
                                                        .executes(NewFrontiersCommands::createLogistics)
                                                        .then(Commands.argument("priority", IntegerArgumentType.integer(-1000, 1000))
                                                                .executes(NewFrontiersCommands::createLogisticsPriority)))))))
                .then(Commands.literal("list").executes(NewFrontiersCommands::listLogistics))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::inspectLogistics)))
                .then(Commands.literal("plan")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::planLogistics)
                                .then(Commands.argument("mode", ResourceLocationArgument.id())
                                        .suggests(NewFrontiersCommands::suggestTransportModes)
                                        .executes(NewFrontiersCommands::planLogisticsMode))))
                .then(Commands.literal("cancel")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::cancelLogistics)));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> infrastructureNode() {
        return Commands.literal("infrastructure")
                .requires(NewFrontiersCommands::hasPermission)
                .then(Commands.literal("list").executes(NewFrontiersCommands::listInfrastructure))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::inspectInfrastructure)))
                .then(Commands.literal("validate")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::validateInfrastructure)))
                .then(Commands.literal("decommission")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::decommissionInfrastructure)))
                .then(Commands.literal("status").executes(NewFrontiersCommands::infrastructureStatus))
                .then(definitionNode())
                .then(needNode())
                .then(projectNode())
                .then(workerNode());
    }

    private static LiteralArgumentBuilder<CommandSourceStack> definitionNode() {
        return Commands.literal("definition")
                .then(Commands.literal("list").executes(NewFrontiersCommands::listInfrastructureDefinitions))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("id", ResourceLocationArgument.id())
                                .suggests(NewFrontiersCommands::suggestInfrastructureDefinitions)
                                .executes(NewFrontiersCommands::inspectInfrastructureDefinition)));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> needNode() {
        return Commands.literal("need")
                .then(Commands.literal("list").executes(NewFrontiersCommands::listInfrastructureNeeds))
                .then(Commands.literal("evaluate")
                        .executes(NewFrontiersCommands::evaluateInfrastructureNeeds)
                        .then(Commands.argument("limit", IntegerArgumentType.integer(0, 32))
                                .executes(NewFrontiersCommands::evaluateInfrastructureNeedsLimit)))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .suggests(NewFrontiersCommands::suggestSettlements)
                                .then(Commands.argument("category", StringArgumentType.word())
                                        .suggests(NewFrontiersCommands::suggestInfrastructureCategories)
                                        .executes(NewFrontiersCommands::inspectInfrastructureNeed))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> projectNode() {
        return Commands.literal("project")
                .then(Commands.literal("list").executes(NewFrontiersCommands::listInfrastructureProjects))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .suggests(NewFrontiersCommands::suggestInfrastructureProjects)
                                .executes(NewFrontiersCommands::inspectInfrastructureProject)))
                .then(Commands.literal("create")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .suggests(NewFrontiersCommands::suggestSettlements)
                                .then(Commands.argument("definition", ResourceLocationArgument.id())
                                        .suggests(NewFrontiersCommands::suggestInfrastructureDefinitions)
                                        .executes(NewFrontiersCommands::createInfrastructureProject))))
                .then(Commands.literal("approve")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::approveInfrastructureProject)))
                .then(Commands.literal("pause")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::pauseInfrastructureProject)))
                .then(Commands.literal("resume")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::resumeInfrastructureProject)))
                .then(Commands.literal("cancel")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::cancelInfrastructureProject)))
                .then(Commands.literal("retry")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::retryInfrastructureProject)))
                .then(Commands.literal("advance")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::advanceInfrastructureProject)
                                .then(Commands.argument("blocks", IntegerArgumentType.integer(1, 64))
                                        .executes(NewFrontiersCommands::advanceInfrastructureProjectBlocks))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> workerNode() {
        return Commands.literal("worker")
                .then(Commands.literal("list")
                        .then(Commands.argument("project", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::listInfrastructureWorkers)))
                .then(Commands.literal("assign")
                        .then(Commands.argument("project", UuidArgument.uuid())
                                .then(Commands.argument("npc", UuidArgument.uuid())
                                        .suggests(NewFrontiersCommands::suggestNpcs)
                                        .executes(NewFrontiersCommands::assignInfrastructureWorker))))
                .then(Commands.literal("release")
                        .then(Commands.argument("assignment", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::releaseInfrastructureWorker)));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> railwayNode() {
        return Commands.literal("railway")
                .requires(NewFrontiersCommands::hasPermission)
                .then(trainNode())
                .then(stationNode())
                .then(com.newfrontiers.railway.RailwayOperationsCommands.infrastructureNode())
                .then(com.newfrontiers.railway.RailwayOperationsCommands.incidentNode())
                .then(com.newfrontiers.railway.RailwayOperationsCommands.maintenanceNode())
                .then(com.newfrontiers.railway.RailwayOperationsCommands.patrolNode())
                .then(Commands.literal("route")
                        .then(Commands.literal("inspect")
                                .then(Commands.argument("request", UuidArgument.uuid())
                                        .suggests(NewFrontiersCommands::suggestLogisticsRequests)
                                        .executes(NewFrontiersCommands::inspectRailwayRoute)))
                        .then(Commands.literal("plan")
                                .then(Commands.argument("settlement", UuidArgument.uuid())
                                        .suggests(NewFrontiersCommands::suggestSettlements)
                                        .then(Commands.argument("source", UuidArgument.uuid())
                                                .suggests(NewFrontiersCommands::suggestWaypoints)
                                                .then(Commands.argument("destination", UuidArgument.uuid())
                                                        .suggests(NewFrontiersCommands::suggestWaypoints)
                                                        .executes(NewFrontiersCommands::planRailwayRoute)))))
                        .then(Commands.literal("decision")
                                .then(Commands.argument("decision", UuidArgument.uuid())
                                        .executes(NewFrontiersCommands::inspectRailwayDecision))))
                .then(Commands.literal("construction")
                        .then(Commands.literal("list").executes(NewFrontiersCommands::listRailwayConstruction))
                        .then(Commands.literal("inspect")
                                .then(Commands.argument("project", UuidArgument.uuid())
                                        .executes(NewFrontiersCommands::inspectRailwayConstruction)))
                        .then(Commands.literal("approve")
                                .then(Commands.argument("project", UuidArgument.uuid())
                                        .executes(NewFrontiersCommands::approveRailwayConstruction)))
                        .then(Commands.literal("fund")
                                .then(Commands.argument("project", UuidArgument.uuid())
                                        .executes(NewFrontiersCommands::fundRailwayConstruction)))
                        .then(Commands.literal("start")
                                .then(Commands.argument("project", UuidArgument.uuid())
                                        .executes(NewFrontiersCommands::startRailwayConstruction)))
                        .then(Commands.literal("advance")
                                .then(Commands.argument("project", UuidArgument.uuid())
                                        .then(Commands.argument("steps", IntegerArgumentType.integer(1, 64))
                                                .executes(NewFrontiersCommands::advanceRailwayConstruction))))
                        .then(Commands.literal("validate")
                                .then(Commands.argument("project", UuidArgument.uuid())
                                        .executes(NewFrontiersCommands::validateRailwayConstruction)))
                        .then(Commands.literal("pause")
                                .then(Commands.argument("project", UuidArgument.uuid())
                                        .executes(NewFrontiersCommands::pauseRailwayConstruction)))
                        .then(Commands.literal("resume")
                                .then(Commands.argument("project", UuidArgument.uuid())
                                        .executes(NewFrontiersCommands::resumeRailwayConstruction)))
                        .then(Commands.literal("cancel")
                                .then(Commands.argument("project", UuidArgument.uuid())
                                        .executes(NewFrontiersCommands::cancelRailwayConstruction)))
                        .then(Commands.literal("estimate")
                                .then(Commands.argument("project", UuidArgument.uuid())
                                        .executes(NewFrontiersCommands::estimateRailwayConstruction))))
                .then(Commands.literal("crew")
                        .then(Commands.literal("list").executes(NewFrontiersCommands::listRailwayCrews))
                        .then(Commands.literal("create")
                                .then(Commands.argument("settlement", UuidArgument.uuid())
                                        .suggests(NewFrontiersCommands::suggestSettlements)
                                        .then(Commands.argument("name", StringArgumentType.greedyString())
                                                .executes(NewFrontiersCommands::createRailwayCrew))))
                        .then(Commands.literal("assign")
                                .then(Commands.argument("project", UuidArgument.uuid())
                                        .then(Commands.argument("crew", UuidArgument.uuid())
                                                .executes(NewFrontiersCommands::assignRailwayCrew))))
                        .then(Commands.literal("release")
                                .then(Commands.argument("crew", UuidArgument.uuid())
                                        .executes(NewFrontiersCommands::releaseRailwayCrew))))
                .then(Commands.literal("rollingstock")
                        .then(Commands.literal("build")
                                .then(Commands.argument("segment", UuidArgument.uuid())
                                        .then(Commands.argument("fromStart", BoolArgumentType.bool())
                                                .then(Commands.argument("settlement", UuidArgument.uuid())
                                                        .suggests(NewFrontiersCommands::suggestSettlements)
                                                        .then(Commands.argument("name", StringArgumentType.greedyString())
                                                                .executes(NewFrontiersCommands::buildRailwayRollingStock))))))
                        .then(Commands.literal("build-preset")
                                .then(Commands.argument("segment", UuidArgument.uuid())
                                        .then(Commands.argument("fromStart", BoolArgumentType.bool())
                                                .then(Commands.argument("settlement", UuidArgument.uuid())
                                                        .suggests(NewFrontiersCommands::suggestSettlements)
                                                        .then(Commands.argument("preset", StringArgumentType.word())
                                                                .suggests(NewFrontiersCommands::suggestRollingStockPresets)
                                                                .then(Commands.argument("name", StringArgumentType.greedyString())
                                                                        .executes(NewFrontiersCommands::buildRailwayRollingStockPreset)))))))
                        .then(Commands.literal("presets")
                                .executes(NewFrontiersCommands::listRollingStockPresets)))
                .then(Commands.literal("scenario")
                        .then(Commands.literal("prepare")
                                .executes(NewFrontiersCommands::prepareRailwayScenario))
                        .then(Commands.literal("loop")
                                .executes(NewFrontiersCommands::prepareRailwayLoop))
                        .then(Commands.literal("curve")
                                .executes(NewFrontiersCommands::prepareRailwayCurve))
                        .then(Commands.literal("turnout")
                                .executes(NewFrontiersCommands::prepareRailwayTurnout))
                        .then(Commands.literal("pterminal")
                                .executes(NewFrontiersCommands::prepareRailwayPTerminal))
                        .then(Commands.literal("scurve")
                                .executes(NewFrontiersCommands::prepareRailwaySCurve))
                        .then(Commands.literal("network")
                                .executes(NewFrontiersCommands::prepareRailwayNetwork))
                        .then(Commands.literal("status")
                                .executes(NewFrontiersCommands::describeRailwayScenario))
                        .then(Commands.literal("trackcheck")
                                .then(Commands.argument("x", IntegerArgumentType.integer())
                                        .then(Commands.argument("y", IntegerArgumentType.integer())
                                                .then(Commands.argument("z", IntegerArgumentType.integer())
                                                        .executes(NewFrontiersCommands::trackCheckRailwayScenario)))))
                        .then(Commands.literal("nodes")
                                .then(Commands.argument("x", IntegerArgumentType.integer())
                                        .then(Commands.argument("y", IntegerArgumentType.integer())
                                                .then(Commands.argument("z", IntegerArgumentType.integer())
                                                        .executes(NewFrontiersCommands::nodeReportRailwayScenario)))))
                        .then(Commands.literal("graph")
                                .then(Commands.argument("x", IntegerArgumentType.integer())
                                        .then(Commands.argument("y", IntegerArgumentType.integer())
                                                .then(Commands.argument("z", IntegerArgumentType.integer())
                                                        .executes(NewFrontiersCommands::graphReportRailwayScenario)))))
                        .then(Commands.literal("approach")
                                .then(Commands.argument("x", IntegerArgumentType.integer())
                                        .then(Commands.argument("y", IntegerArgumentType.integer())
                                                .then(Commands.argument("z", IntegerArgumentType.integer())
                                                        .executes(NewFrontiersCommands::approachReportRailwayScenario))))))
                .then(dispatchNode())
                .then(cargoNode())
                .then(Commands.literal("visits")
                        .executes(NewFrontiersCommands::listRailwayStationVisits)
                        .then(Commands.argument("journey", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::listRailwayStationVisitsJourney)))
                .then(Commands.literal("gate")
                        .then(Commands.argument("train", UuidArgument.uuid())
                                .then(Commands.argument("station", UuidArgument.uuid())
                                        .executes(NewFrontiersCommands::gateRailwayDispatch))))
                .then(Commands.literal("tariff")
                        .then(Commands.literal("list").executes(NewFrontiersCommands::listRailwayTariffs))
                        .then(Commands.literal("inspect")
                                .then(Commands.argument("id", UuidArgument.uuid())
                                        .executes(NewFrontiersCommands::inspectRailwayTariff))))
                .then(Commands.literal("reconcile")
                        .then(Commands.argument("manifest", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::reconcileRailwayManifest)));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> trainNode() {
        return Commands.literal("train")
                .then(Commands.literal("list").executes(NewFrontiersCommands::listRailwayTrains))
                .then(Commands.literal("discover").executes(NewFrontiersCommands::discoverRailwayTrains))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::inspectRailwayTrain)))
                .then(Commands.literal("register")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::registerRailwayTrain)))
                .then(Commands.literal("release")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::releaseRailwayTrain)))
                .then(Commands.literal("validate")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::validateRailwayTrain)));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> stationNode() {
        return Commands.literal("station")
                .then(Commands.literal("list").executes(NewFrontiersCommands::listRailwayStations))
                .then(Commands.literal("discover").executes(NewFrontiersCommands::discoverRailwayStations))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::inspectRailwayStation)))
                .then(Commands.literal("register")
                        .then(Commands.argument("waypoint", UuidArgument.uuid())
                                .suggests(NewFrontiersCommands::suggestWaypoints)
                                .then(Commands.argument("station", UuidArgument.uuid())
                                        .executes(NewFrontiersCommands::registerRailwayStation)
                                        .then(Commands.argument("role", StringArgumentType.word())
                                                .executes(NewFrontiersCommands::registerRailwayStationRole)))))
                .then(Commands.literal("unregister")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::unregisterRailwayStation)))
                .then(Commands.literal("build")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .suggests(NewFrontiersCommands::suggestSettlements)
                                .then(Commands.argument("waypoint", UuidArgument.uuid())
                                        .suggests(NewFrontiersCommands::suggestWaypoints)
                                        .then(Commands.argument("x", IntegerArgumentType.integer())
                                                .then(Commands.argument("y", IntegerArgumentType.integer())
                                                        .then(Commands.argument("z", IntegerArgumentType.integer())
                                                                .then(Commands.argument("trackX", IntegerArgumentType.integer())
                                                                        .then(Commands.argument("trackY", IntegerArgumentType.integer())
                                                                                .then(Commands.argument("trackZ", IntegerArgumentType.integer())
                                                                                        .then(Commands.argument("portX", IntegerArgumentType.integer())
                                                                                                .then(Commands.argument("portY", IntegerArgumentType.integer())
                                                                                                        .then(Commands.argument("portZ", IntegerArgumentType.integer())
                                                                                                                .then(Commands.argument("name", StringArgumentType.word())
                                                                                                                        .executes(NewFrontiersCommands::buildRailwayStation))))))))))))))
                .then(Commands.literal("validate")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::validateRailwayStation)))
                .then(Commands.literal("direction")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .then(Commands.argument("positive", BoolArgumentType.bool())
                                        .executes(NewFrontiersCommands::setRailwayStationDirection))))
                .then(Commands.literal("survey")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .suggests(NewFrontiersCommands::suggestSettlements)
                                .then(Commands.argument("waypoint", UuidArgument.uuid())
                                        .suggests(NewFrontiersCommands::suggestWaypoints)
                                        .then(Commands.argument("segment", UuidArgument.uuid())
                                                .then(Commands.argument("fromStart", BoolArgumentType.bool())
                                                        .then(Commands.argument("radius",
                                                                        IntegerArgumentType.integer(1, 64))
                                                                .executes(NewFrontiersCommands::surveyRailwayStation)))))))
                .then(Commands.literal("survey-build")
                        .then(Commands.argument("survey", UuidArgument.uuid())
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .executes(NewFrontiersCommands::buildSurveyedRailwayStation))))
                .then(Commands.literal("survey-list")
                        .executes(NewFrontiersCommands::listRailwayStationSurveys))
                .then(Commands.literal("survey-inspect")
                        .then(Commands.argument("survey", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::inspectRailwayStationSurvey)));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> dispatchNode() {
        return Commands.literal("dispatch")
                .then(Commands.literal("list").executes(NewFrontiersCommands::listRailwayDispatches))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::inspectRailwayDispatch)))
                .then(Commands.literal("create")
                        .then(Commands.argument("request", UuidArgument.uuid())
                                .suggests(NewFrontiersCommands::suggestLogisticsRequests)
                                .executes(NewFrontiersCommands::createRailwayDispatch)))
                .then(Commands.literal("poll")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::pollRailwayDispatch)))
                .then(Commands.literal("cancel")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::cancelRailwayDispatch)));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> cargoNode() {
        return Commands.literal("cargo")
                .then(Commands.literal("list").executes(NewFrontiersCommands::listRailwayCargo))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("manifest", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::inspectRailwayCargo)))
                .then(Commands.literal("stage")
                        .then(Commands.argument("request", UuidArgument.uuid())
                                .suggests(NewFrontiersCommands::suggestLogisticsRequests)
                                .then(Commands.argument("x", IntegerArgumentType.integer())
                                        .then(Commands.argument("y", IntegerArgumentType.integer())
                                                .then(Commands.argument("z", IntegerArgumentType.integer())
                                                        .then(Commands.argument("quantity", IntegerArgumentType.integer(1, 4096))
                                                                .executes(NewFrontiersCommands::stageRailwayCargo)))))))
                .then(Commands.literal("poll")
                        .then(Commands.argument("manifest", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::pollRailwayCargo)));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> urbanNode() {
        return Commands.literal("urban")
                .requires(NewFrontiersCommands::hasPermission)
                .then(Commands.literal("status")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::urbanStatus)))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::urbanStatus)))
                .then(Commands.literal("survey")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::urbanSurvey)))
                .then(Commands.literal("occupancy")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::urbanOccupancy)))
                .then(Commands.literal("pass")
                        .executes(NewFrontiersCommands::urbanPass));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> marketNode() {
        return Commands.literal("market")
                .requires(NewFrontiersCommands::hasPermission)
                .then(Commands.literal("list")
                        .executes(NewFrontiersCommands::marketListAll)
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::marketListSettlement)))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("offer", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::marketInspect)))
                .then(Commands.literal("refresh")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::marketRefresh)))
                .then(Commands.literal("supply")
                        .then(Commands.argument("offer", UuidArgument.uuid())
                                .then(Commands.argument("units", IntegerArgumentType.integer(1, 64))
                                        .executes(NewFrontiersCommands::marketSupplyAuto)
                                        .then(Commands.argument("transaction", UuidArgument.uuid())
                                                .executes(NewFrontiersCommands::marketSupplyFixed)))))
                .then(Commands.literal("purchase")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .then(Commands.argument("item", ResourceLocationArgument.id())
                                        .then(Commands.argument("quantity", IntegerArgumentType.integer(1, 4096))
                                                .then(Commands.argument("transaction", UuidArgument.uuid())
                                                        .executes(NewFrontiersCommands::marketPurchase))))))
                .then(Commands.literal("monetary")
                        .executes(NewFrontiersCommands::marketMonetary));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> regionalNode() {
        return Commands.literal("regional")
                .requires(NewFrontiersCommands::hasPermission)
                .then(Commands.literal("status")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::regionalStatus)))
                .then(Commands.literal("events")
                        .executes(NewFrontiersCommands::regionalEvents))
                .then(Commands.literal("pass")
                        .executes(NewFrontiersCommands::regionalPass))
                .then(Commands.literal("migrate")
                        .then(Commands.argument("origin", UuidArgument.uuid())
                                .then(Commands.argument("destination", UuidArgument.uuid())
                                        .then(Commands.argument("population", IntegerArgumentType.integer(1, 16))
                                                .executes(NewFrontiersCommands::regionalMigrate)))))
                .then(Commands.literal("migration-advance")
                        .then(Commands.argument("migration", UuidArgument.uuid())
                                .then(Commands.argument("ticks", IntegerArgumentType.integer(1, 12000))
                                        .executes(NewFrontiersCommands::regionalMigrationAdvance))))
                .then(Commands.literal("found")
                        .then(Commands.argument("source", UuidArgument.uuid())
                                .then(Commands.argument("name", StringArgumentType.string())
                                        .then(Commands.argument("x", IntegerArgumentType.integer())
                                                .then(Commands.argument("y", IntegerArgumentType.integer())
                                                        .then(Commands.argument("z", IntegerArgumentType.integer())
                                                                .executes(NewFrontiersCommands::regionalFound)))))))
                .then(Commands.literal("founding-advance")
                        .then(Commands.argument("founding", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::regionalFoundingAdvance)
                                .then(Commands.argument("blocks", IntegerArgumentType.integer(1, 64))
                                        .executes(NewFrontiersCommands::regionalFoundingAdvanceBlocks))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> warfareNode() {
        return Commands.literal("warfare")
                .requires(NewFrontiersCommands::hasPermission)
                .then(Commands.literal("status").executes(NewFrontiersCommands::warfareStatus))
                .then(Commands.literal("relations")
                        .then(Commands.argument("a", ResourceLocationArgument.id())
                                .then(Commands.argument("b", ResourceLocationArgument.id())
                                        .executes(NewFrontiersCommands::warfareRelations))))
                .then(Commands.literal("engagements")
                        .executes(NewFrontiersCommands::warfareEngagementsAll)
                        .then(Commands.argument("bloc", ResourceLocationArgument.id())
                                .executes(NewFrontiersCommands::warfareEngagementsBloc)))
                .then(Commands.literal("refresh").executes(NewFrontiersCommands::warfareRefresh));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> operationsNode() {
        return Commands.literal("operations")
                .requires(NewFrontiersCommands::hasPermission)
                .then(Commands.literal("status").executes(NewFrontiersCommands::operationsStatus))
                .then(Commands.literal("settlement")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::operationsSettlement)))
                .then(Commands.literal("pass").executes(NewFrontiersCommands::operationsPass))
                .then(Commands.literal("decisions").executes(NewFrontiersCommands::operationsDecisions));
    }

    private static int operationsStatus(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var data = phase11Data(source);
        if (data == null) {
            return 0;
        }
        var service = com.newfrontiers.operations.CivilizationOperationsService.current().orElse(null);
        var m = service == null ? null : service.metrics();
        source.sendSuccess(() -> Component.literal(PREFIX + "Operations coordination: coordinator="
                + (service != null) + " settlements=" + data.settlements().size()
                + " passes=" + (m == null ? "-" : m.passes())
                + " evaluated=" + (m == null ? "-" : m.evaluated())
                + " dispatched=" + (m == null ? "-" : m.dispatched())
                + " blocked=" + (m == null ? "-" : m.blocked())
                + " failed=" + (m == null ? "-" : m.failed())), false);
        source.sendSuccess(() -> Component.literal("  activeCaravans=" + data.caravans().stream()
                .filter(c -> c.active()).count()
                + " recoveryRequired=" + data.caravans().stream()
                .filter(c -> c.status() == com.newfrontiers.caravan.CaravanStatus.RECOVERY_REQUIRED).count()
                + " activeMarketOffers=" + data.marketOffers().stream()
                .filter(o -> o.status() == com.newfrontiers.market.OfferStatus.OPEN
                        && !o.isExpired(service == null ? 0L : service.now())).count()
                + " activeProjects=" + data.projects().stream().filter(p -> !p.status().isTerminal()).count()
                + " blockedProjects=" + data.projects().stream().filter(p -> !p.status().isTerminal()
                        && (p.status() == com.newfrontiers.construction.ProjectStatus.WAITING_FOR_MATERIALS
                        || p.status() == com.newfrontiers.construction.ProjectStatus.WAITING_FOR_SITE
                        || p.status() == com.newfrontiers.construction.ProjectStatus.PAUSED)).count()
                + " activeRailCargo=" + data.cargoManifests().stream()
                .filter(mf -> !mf.state().isTerminal()).count()
                + " activeMilitaryMissions=" + data.militaryMissions().stream()
                .filter(ms -> !ms.status().isTerminal()).count()), false);
        if (service != null) {
            for (var diagnostic : service.diagnoseAll(8)) {
                sendOperationsDiagnostic(source, diagnostic);
            }
        }
        var scheduler = com.newfrontiers.core.server.ServerLifecycle.scheduler();
        if (scheduler != null) {
            source.sendSuccess(() -> Component.literal("  scheduler: queue=" + scheduler.pendingCount()
                    + " lastDeferred=" + scheduler.metrics().lastDeferred()
                    + " longestWaitTicks=" + scheduler.metrics().longestWaitTicks()
                    + " failed=" + scheduler.metrics().totalFailed()), false);
        }
        source.sendSuccess(() -> Component.literal("  runtime: "
                + com.newfrontiers.core.simulation.SimulationMetrics.describe()), false);
        return 1;
    }

    private static int operationsSettlement(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var service = com.newfrontiers.operations.CivilizationOperationsService.current().orElse(null);
        if (service == null) {
            source.sendFailure(Component.literal(PREFIX + "Operations service is not loaded"));
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "settlement");
        var diagnostic = service.diagnose(id);
        if (diagnostic == null) {
            source.sendFailure(Component.literal(PREFIX + "Unknown settlement: " + id));
            return 0;
        }
        sendOperationsDiagnostic(source, diagnostic);
        return 1;
    }

    private static int operationsPass(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var service = com.newfrontiers.operations.CivilizationOperationsService.current().orElse(null);
        if (service == null) {
            source.sendFailure(Component.literal(PREFIX + "Operations service is not loaded"));
            return 0;
        }
        var result = service.processOnce(2, 1);
        source.sendSuccess(() -> Component.literal(PREFIX + "Operations pass: evaluated=" + result.evaluated()
                + " dispatched=" + result.dispatched() + " blocked=" + result.blocked()
                + " failed=" + result.failed()), false);
        return 1;
    }

    private static int operationsDecisions(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var data = phase11Data(source);
        if (data == null) {
            return 0;
        }
        var events = data.regionalEvents().stream()
                .filter(e -> e.type().startsWith("OPERATIONS_"))
                .toList();
        source.sendSuccess(() -> Component.literal(PREFIX + "Operations decisions (" + events.size() + "):"), false);
        int shown = 0;
        for (int i = events.size() - 1; i >= 0 && shown < 12; i--, shown++) {
            var e = events.get(i);
            source.sendSuccess(() -> Component.literal("  [" + e.tick() + "] " + e.type()
                    + " settlement=" + e.settlementId() + " cause=" + e.cause()
                    + " effect=" + e.effect()), false);
        }
        return 1;
    }

    private static void sendOperationsDiagnostic(CommandSourceStack source,
            com.newfrontiers.operations.CivilizationOperationsService.SettlementDiagnostic diagnostic) {
        source.sendSuccess(() -> Component.literal("  " + diagnostic.name() + " [" + diagnostic.settlementId()
                + "] stage=" + diagnostic.stage().id() + " pop=" + diagnostic.population()
                + " treasury=" + diagnostic.treasury() + " bread=" + diagnostic.bread() + "/"
                + diagnostic.desiredBread() + " housing=" + diagnostic.housingCapacity()
                + " jobs=" + diagnostic.jobs() + " specialization=" + diagnostic.specialization()), false);
        source.sendSuccess(() -> Component.literal("    projects=" + diagnostic.activeProjects()
                + " blocked=" + diagnostic.blockedProjects() + " offers=" + diagnostic.openMarketOffers()
                + " waypoints=" + diagnostic.waypointCount() + " caravans(in/out/recovery)="
                + diagnostic.activeCaravansInbound() + "/" + diagnostic.activeCaravansOutbound() + "/"
                + diagnostic.recoveryCaravans() + " railStations=" + diagnostic.railwayStations()
                + " pendingRailCargo=" + diagnostic.pendingRailCargo() + " missions="
                + diagnostic.activeMilitaryMissions() + " atWar=" + diagnostic.atWar()
                + " treaties=" + diagnostic.activeTradeTreaties()), false);
        int shown = 0;
        for (String blocker : diagnostic.blockers()) {
            if (shown++ >= 6) {
                source.sendSuccess(() -> Component.literal("    ... blockers truncated"), false);
                break;
            }
            source.sendSuccess(() -> Component.literal("    blocker: " + blocker), false);
        }
    }

    private static com.newfrontiers.core.persistence.NewFrontiersWorldData phase11Data(
            CommandSourceStack source) {
        Optional<SettlementService> service = SettlementService.current();
        if (service.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Settlement registry is not loaded"));
            return null;
        }
        return service.get().worldData();
    }

    private static int urbanStatus(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var data = phase11Data(source);
        if (data == null) {
            return 0;
        }
        UUID settlementId = UuidArgument.getUuid(context, "settlement");
        var settlement = data.get(settlementId);
        if (settlement.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Unknown settlement: " + settlementId));
            return 0;
        }
        var service = com.newfrontiers.urban.UrbanService.current().orElse(null);
        var plan = data.urbanPlan(settlementId).orElse(service == null ? null : service.planFor(settlement.get()));
        source.sendSuccess(() -> Component.literal(PREFIX + "Urban " + settlement.get().name()
                + " boundary=" + (plan == null ? "-" : plan.boundaryRadius())
                + " survey=" + (plan == null ? "-" : plan.surveyCursor() + "/" + plan.totalSurveyCells()
                + (plan.surveyComplete() ? " complete" : " pending"))
                + " cells=" + (plan == null ? 0 : plan.cells().size())
                + " buildable=" + (plan == null ? 0 : plan.cells().stream().filter(c -> c.buildable()).count())
                + " streets=" + (plan == null ? 0 : plan.streets().size())
                + " parcels=" + (plan == null ? 0 : plan.parcels().size())
                + " residentialCapacity=" + (service == null ? "?" : service.residentialCapacity(settlementId))
                + " jobs=" + (service == null ? "?" : service.workplaceCapacity(settlementId))), false);
        if (plan != null) {
            for (var street : plan.streets()) {
                source.sendSuccess(() -> Component.literal("  street [" + street.id() + "] "
                        + street.status() + " " + street.placed() + "/" + street.total()
                        + " at " + street.startX() + "," + street.y() + "," + street.z()), false);
            }
            for (var parcel : plan.parcels()) {
                source.sendSuccess(() -> Component.literal("  parcel [" + parcel.id() + "] " + parcel.status()
                        + " " + parcel.buildingId() + " zone=" + parcel.zone()
                        + " origin=" + parcel.origin().toShortString()
                        + " entrance=" + parcel.entrance().toShortString()
                        + " project=" + parcel.projectId()), false);
            }
        }
        for (var building : data.buildingsForSettlement(settlementId)) {
            source.sendSuccess(() -> Component.literal("  building [" + building.id() + "] " + building.buildingId()
                    + " origin=" + building.origin().toShortString()), false);
        }
        return 1;
    }

    private static int urbanSurvey(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var service = com.newfrontiers.urban.UrbanService.current().orElse(null);
        if (service == null) {
            source.sendFailure(Component.literal(PREFIX + "Urban service is not loaded"));
            return 0;
        }
        try {
            var plan = service.forceSurvey(UuidArgument.getUuid(context, "settlement"));
            source.sendSuccess(() -> Component.literal(PREFIX + "Survey complete: samples=" + plan.cells().size()
                    + " buildable=" + plan.cells().stream().filter(c -> c.buildable()).count()
                    + " unloadedUnknown=" + plan.cells().stream().filter(c -> !c.loaded()).count()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int urbanOccupancy(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var data = phase11Data(source);
        if (data == null) {
            return 0;
        }
        UUID settlementId = UuidArgument.getUuid(context, "settlement");
        var service = com.newfrontiers.urban.UrbanService.current().orElse(null);
        if (service != null && data.get(settlementId).isPresent()) {
            service.assignOccupancy(data.get(settlementId).get(), service.now());
        }
        source.sendSuccess(() -> Component.literal(PREFIX + "Occupancy for " + settlementId
                + " residentialCapacity=" + (service == null ? "?" : service.residentialCapacity(settlementId))
                + " workplaceJobs=" + (service == null ? "?" : service.workplaceCapacity(settlementId))), false);
        for (com.newfrontiers.npc.NpcRecord npc : data.npcsForSettlement(settlementId)) {
            source.sendSuccess(() -> Component.literal("  npc [" + npc.id() + "] " + npc.name()
                    + " state=" + npc.lifeState().id() + " profession=" + npc.professionId()
                    + " home=" + npc.homePosition().toShortString()
                    + " workplace=" + (npc.workplacePosition() == null ? "-" : npc.workplacePosition().toShortString())), false);
        }
        return 1;
    }

    private static int urbanPass(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var service = com.newfrontiers.urban.UrbanService.current().orElse(null);
        if (service == null) {
            source.sendFailure(Component.literal(PREFIX + "Urban service is not loaded"));
            return 0;
        }
        var result = service.processOnce(16, 8);
        source.sendSuccess(() -> Component.literal(PREFIX + "Urban pass: surveyed=" + result.surveyedSamples()
                + " streetBlocks=" + result.streetBlocksPlaced() + " parcelsCompleted=" + result.parcelsCompleted()), false);
        return 1;
    }

    private static int marketListAll(CommandContext<CommandSourceStack> context) {
        return listMarketOffers(context.getSource(), null);
    }

    private static int marketListSettlement(CommandContext<CommandSourceStack> context) {
        return listMarketOffers(context.getSource(), UuidArgument.getUuid(context, "settlement"));
    }

    private static int listMarketOffers(CommandSourceStack source, UUID settlementId) {
        var data = phase11Data(source);
        if (data == null) {
            return 0;
        }
        List<com.newfrontiers.market.MarketOffer> offers = settlementId == null ? data.marketOffers()
                : data.marketOffersForSettlement(settlementId);
        source.sendSuccess(() -> Component.literal(PREFIX + "Market offers (" + offers.size() + "):"), false);
        for (var offer : offers) {
            source.sendSuccess(() -> Component.literal("  [" + offer.id() + "] " + offer.type()
                    + " status=" + offer.status() + " settlement=" + offer.settlementId()
                    + " request=" + offer.requestItem() + " x" + offer.rawQuantity()
                    + " reward=" + (offer.rewardItem() == null ? offer.creditPrice() + " credits"
                    : offer.rewardItem() + " x" + offer.rewardItemCount())
                    + " units=" + offer.remainingUnits() + "/" + offer.maxUnits()
                    + " budget=" + offer.budgetRemaining() + " demand=" + offer.demandLevel()
                    + " storage=" + offer.storagePos().toShortString()), false);
        }
        return 1;
    }

    private static int marketInspect(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var data = phase11Data(source);
        if (data == null) {
            return 0;
        }
        UUID offerId = UuidArgument.getUuid(context, "offer");
        var offer = data.marketOffer(offerId);
        if (offer.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Unknown market offer: " + offerId));
            return 0;
        }
        var o = offer.get();
        source.sendSuccess(() -> Component.literal(PREFIX + "Offer [" + o.id() + "] " + o.type() + " " + o.status()
                + " settlement=" + o.settlementId() + " request=" + o.requestItem() + " x" + o.rawQuantity()
                + " rewardItem=" + o.rewardItem() + " rewardCount=" + o.rewardItemCount()
                + " creditPrice=" + o.creditPrice() + " budget=" + o.budgetRemaining()
                + " remaining=" + o.remainingUnits() + "/" + o.maxUnits() + " demand=" + o.demandLevel()
                + " storage=" + o.storagePos().toShortString() + " expires=" + o.expiresTick()
                + " message=" + o.message()), false);
        return 1;
    }

    private static int marketRefresh(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var service = com.newfrontiers.market.MarketService.current().orElse(null);
        if (service == null) {
            source.sendFailure(Component.literal(PREFIX + "Market service is not loaded"));
            return 0;
        }
        try {
            int count = service.refreshOffers(service.now(), 64);
            source.sendSuccess(() -> Component.literal(PREFIX + "Market refresh touched " + count
                    + " settlement(s); offers=" + service.data().marketOffers().size()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int marketSupplyAuto(CommandContext<CommandSourceStack> context) {
        return executeMarketSupply(context, UUID.randomUUID());
    }

    private static int marketSupplyFixed(CommandContext<CommandSourceStack> context) {
        return executeMarketSupply(context, UuidArgument.getUuid(context, "transaction"));
    }

    private static int executeMarketSupply(CommandContext<CommandSourceStack> context, UUID transactionId) {
        CommandSourceStack source = context.getSource();
        var service = com.newfrontiers.market.MarketService.current().orElse(null);
        if (service == null) {
            source.sendFailure(Component.literal(PREFIX + "Market service is not loaded"));
            return 0;
        }
        if (!(source.getEntity() instanceof net.minecraft.server.level.ServerPlayer player)) {
            source.sendFailure(Component.literal(PREFIX + "Market supply must be executed as a real player"));
            return 0;
        }
        UUID offerId = UuidArgument.getUuid(context, "offer");
        int units = IntegerArgumentType.getInteger(context, "units");
        try {
            var txn = service.trade(transactionId, offerId, player.getUUID(), units,
                    new com.newfrontiers.market.PlayerInventoryAccess(player.getInventory()), service.now());
            source.sendSuccess(() -> Component.literal(PREFIX + "Market trade " + txn.id() + " " + txn.type()
                    + " request=" + txn.requestItem() + " x" + txn.requestQuantity()
                    + " rewardItem=" + txn.rewardItem() + " x" + txn.rewardQuantity()
                    + " credits=" + txn.credits() + " player=" + txn.playerId()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int marketPurchase(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var service = com.newfrontiers.market.MarketService.current().orElse(null);
        if (service == null) {
            source.sendFailure(Component.literal(PREFIX + "Market service is not loaded"));
            return 0;
        }
        var data = service.data();
        UUID settlementId = UuidArgument.getUuid(context, "settlement");
        var settlement = data.get(settlementId);
        if (settlement.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Unknown settlement: " + settlementId));
            return 0;
        }
        var server = source.getServer();
        var level = server.getLevel(settlement.get().dimension());
        if (level == null) {
            source.sendFailure(Component.literal(PREFIX + "Settlement dimension unavailable"));
            return 0;
        }
        BlockPos destination = service.marketContainerPos(settlement.get())
                .orElseGet(() -> com.newfrontiers.market.MarketService.findNearbyContainer(
                        level, settlement.get().center(), 8));
        if (destination == null) {
            source.sendFailure(Component.literal(PREFIX + "No loaded physical destination container near settlement"));
            return 0;
        }
        ResourceLocation item = ResourceLocationArgument.getId(context, "item");
        int quantity = IntegerArgumentType.getInteger(context, "quantity");
        UUID transaction = UuidArgument.getUuid(context, "transaction");
        try {
            var purchase = service.purchaseFinished(transaction, settlementId, item, quantity, destination,
                    service.now());
            source.sendSuccess(() -> Component.literal(PREFIX + "Purchase " + purchase.id() + " status="
                    + purchase.status() + " item=" + purchase.itemId() + " x" + purchase.quantity()
                    + " unitPrice=" + purchase.unitPrice() + " total=" + purchase.totalCost()
                    + " debited=" + purchase.debited() + " destination=" + purchase.destinationPos().toShortString()
                    + " message=" + purchase.message()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int marketMonetary(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var service = com.newfrontiers.market.MarketService.current().orElse(null);
        if (service == null) {
            source.sendFailure(Component.literal(PREFIX + "Market service is not loaded"));
            return 0;
        }
        var report = service.monetaryReport();
        source.sendSuccess(() -> Component.literal(PREFIX + "Monetary report: settlements=" + report.settlements()
                + " treasuryTotal=" + report.treasuryTotal() + " reserved=" + report.reservedCurrency()
                + " availableTreasury=" + report.availableTreasury()
                + " walletTotal=" + report.walletTotal() + " estateTotal=" + report.estateTotal()
                + " npcPurses=" + report.npcPurseTotal()
                + " caravanEscrow=" + report.caravanEscrowTotal()
                + " pendingMoneyLoot=" + report.pendingMoneyLootTotal()
                + " totalSupply=" + report.totalSupply() + " pendingDebits=" + report.pendingDebits()
                + " armoryPendingDebits=" + report.armoryPendingDebits()
                + " marketPendingDebits=" + report.marketPendingDebits()
                + " completedPurchaseSinks=" + report.completedPurchaseSinks()
                + " transactions=" + report.transactions() + " openOffers=" + report.openOffers()), false);
        return 1;
    }

    private static int regionalStatus(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var data = phase11Data(source);
        if (data == null) {
            return 0;
        }
        var service = com.newfrontiers.regional.RegionalService.current().orElse(null);
        UUID settlementId = UuidArgument.getUuid(context, "settlement");
        var settlement = data.get(settlementId);
        if (settlement.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Unknown settlement: " + settlementId));
            return 0;
        }
        var profile = data.settlementProfile(settlementId).orElse(null);
        int food = service == null ? 0 : service.foodStock(settlementId);
        int housing = service == null ? 0 : service.residentialCapacity(settlementId,
                com.newfrontiers.construction.BuildingRegistry.current());
        int jobs = service == null ? 0 : service.workplaceJobs(settlementId,
                com.newfrontiers.construction.BuildingRegistry.current());
        source.sendSuccess(() -> Component.literal(PREFIX + "Regional " + settlement.get().name()
                + " stage=" + settlement.get().stage().id() + " population=" + settlement.get().population()
                + " food=" + food + " housingCapacity=" + housing + " jobs=" + jobs
                + " specialization=" + (profile == null ? "UNASSESSED" : profile.specialization())
                + " reason=" + (profile == null ? "-" : profile.reason())
                + " migrations=" + data.migrations().stream().filter(m -> m.originSettlementId().equals(settlementId)
                || m.destinationSettlementId().equals(settlementId)).count()
                + " foundings=" + data.foundings().stream().filter(f -> f.sourceSettlementId().equals(settlementId)
                || f.targetCenter().equals(settlement.get().center())).count()), false);
        return 1;
    }

    private static int regionalEvents(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var data = phase11Data(source);
        if (data == null) {
            return 0;
        }
        var events = data.regionalEvents();
        source.sendSuccess(() -> Component.literal(PREFIX + "Regional events (" + events.size() + "):"), false);
        for (var event : events) {
            source.sendSuccess(() -> Component.literal("  [" + event.id() + "] t=" + event.tick()
                    + " settlement=" + event.settlementId() + " " + event.type()
                    + " cause=" + event.cause() + " effect=" + event.effect()
                    + " recovery=" + event.recovery()), false);
        }
        return 1;
    }

    private static int regionalPass(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var service = com.newfrontiers.regional.RegionalService.current().orElse(null);
        if (service == null) {
            source.sendFailure(Component.literal(PREFIX + "Regional service is not loaded"));
            return 0;
        }
        var result = service.processOnce(16, 60);
        source.sendSuccess(() -> Component.literal(PREFIX + "Regional pass: profiled=" + result.profilesUpdated()
                + " grown=" + result.settlementsGrown() + " migrations=" + result.migrationsCompleted()
                + " foundings=" + result.foundingsCompleted() + " events=" + result.events()), false);
        return 1;
    }

    private static int regionalMigrate(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var service = com.newfrontiers.regional.RegionalService.current().orElse(null);
        if (service == null) {
            source.sendFailure(Component.literal(PREFIX + "Regional service is not loaded"));
            return 0;
        }
        try {
            var migration = service.planMigration(UuidArgument.getUuid(context, "origin"),
                    UuidArgument.getUuid(context, "destination"),
                    IntegerArgumentType.getInteger(context, "population"), service.now());
            source.sendSuccess(() -> Component.literal(PREFIX + "Migration [" + migration.id() + "] status="
                    + migration.status() + " population=" + migration.population()
                    + " remainingTicks=" + migration.remainingTicks()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int regionalMigrationAdvance(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var service = com.newfrontiers.regional.RegionalService.current().orElse(null);
        if (service == null) {
            source.sendFailure(Component.literal(PREFIX + "Regional service is not loaded"));
            return 0;
        }
        try {
            var migration = service.advanceMigration(UuidArgument.getUuid(context, "migration"),
                    IntegerArgumentType.getInteger(context, "ticks"), service.now());
            source.sendSuccess(() -> Component.literal(PREFIX + "Migration [" + migration.id() + "] status="
                    + migration.status() + " remainingTicks=" + migration.remainingTicks()
                    + " message=" + migration.message()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int regionalFound(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var service = com.newfrontiers.regional.RegionalService.current().orElse(null);
        if (service == null) {
            source.sendFailure(Component.literal(PREFIX + "Regional service is not loaded"));
            return 0;
        }
        try {
            BlockPos target = new BlockPos(IntegerArgumentType.getInteger(context, "x"),
                    IntegerArgumentType.getInteger(context, "y"), IntegerArgumentType.getInteger(context, "z"));
            var founding = service.planFounding(UuidArgument.getUuid(context, "source"),
                    StringArgumentType.getString(context, "name"), target, service.now());
            source.sendSuccess(() -> Component.literal(PREFIX + "Founding [" + founding.id() + "] status="
                    + founding.status() + " target=" + founding.targetCenter().toShortString()
                    + " materialContainer=" + founding.storagePos().toShortString()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int regionalFoundingAdvance(CommandContext<CommandSourceStack> context) {
        return regionalFoundingAdvanceInternal(context, 32);
    }

    private static int regionalFoundingAdvanceBlocks(CommandContext<CommandSourceStack> context) {
        return regionalFoundingAdvanceInternal(context, IntegerArgumentType.getInteger(context, "blocks"));
    }

    private static int regionalFoundingAdvanceInternal(CommandContext<CommandSourceStack> context, int blocks) {
        CommandSourceStack source = context.getSource();
        var service = com.newfrontiers.regional.RegionalService.current().orElse(null);
        if (service == null) {
            source.sendFailure(Component.literal(PREFIX + "Regional service is not loaded"));
            return 0;
        }
        try {
            var founding = service.advanceFounding(UuidArgument.getUuid(context, "founding"), blocks, service.now());
            source.sendSuccess(() -> Component.literal(PREFIX + "Founding [" + founding.id() + "] status="
                    + founding.status() + " progress=" + founding.blockIndex() + "/" + founding.totalBlocks()
                    + " message=" + founding.message()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int warfareStatus(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var data = phase11Data(source);
        if (data == null) {
            return 0;
        }
        var service = com.newfrontiers.warfare.FactionCombatService.current().orElse(null);
        var m = service == null ? null : service.metrics();
        source.sendSuccess(() -> Component.literal(PREFIX + "Faction warfare: engagements="
                + data.factionEngagements().size() + " activeConflicts=" + data.conflicts().stream()
                .filter(c -> c.status() == com.newfrontiers.diplomacy.ConflictStatus.ACTIVE).count()
                + " teams=" + (m == null ? "?" : m.teamAssignments())
                + " passes=" + (m == null ? "?" : m.passes())
                + " observedDamageEvents=" + (m == null ? "?" : m.observedDamageEvents())
                + " observedDamageTotal=" + (m == null ? "?" : m.observedDamageTotal())), false);
        return 1;
    }

    private static int warfareRelations(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var data = phase11Data(source);
        if (data == null) {
            return 0;
        }
        ResourceLocation a = ResourceLocationArgument.getId(context, "a");
        ResourceLocation b = ResourceLocationArgument.getId(context, "b");
        var relation = com.newfrontiers.warfare.FactionDiplomacy.classify(data, a.toString(), b.toString());
        source.sendSuccess(() -> Component.literal(PREFIX + "Faction relation " + a + " vs " + b
                + ": " + relation + " hostile=" + (relation == com.newfrontiers.warfare.FactionDiplomacy.Relation.AT_WAR)), false);
        return 1;
    }

    private static int warfareEngagementsAll(CommandContext<CommandSourceStack> context) {
        return listWarfareEngagements(context.getSource(), null);
    }

    private static int warfareEngagementsBloc(CommandContext<CommandSourceStack> context) {
        return listWarfareEngagements(context.getSource(),
                ResourceLocationArgument.getId(context, "bloc").toString());
    }

    private static int listWarfareEngagements(CommandSourceStack source, String bloc) {
        var data = phase11Data(source);
        if (data == null) {
            return 0;
        }
        var records = data.factionEngagements().stream()
                .filter(e -> bloc == null || bloc.equals(e.actorBloc()) || bloc.equals(e.targetBloc()))
                .toList();
        source.sendSuccess(() -> Component.literal(PREFIX + "Faction engagements (" + records.size() + "):"), false);
        for (var e : records) {
            source.sendSuccess(() -> Component.literal("  [" + e.id() + "] t=" + e.tick() + " " + e.type()
                    + " actor=" + e.actorEntityId() + "(" + e.actorBloc() + ") target=" + e.targetEntityId()
                    + "(" + e.targetBloc() + ") amount=" + e.amount() + " weapon=" + e.weapon()
                    + " detail=" + e.detail()), false);
        }
        return 1;
    }

    private static int warfareRefresh(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var service = com.newfrontiers.warfare.FactionCombatService.current().orElse(null);
        if (service == null) {
            source.sendFailure(Component.literal(PREFIX + "Faction combat service is not loaded"));
            return 0;
        }
        int assignments = service.refreshTeams();
        source.sendSuccess(() -> Component.literal(PREFIX + "Refreshed faction scoreboard teams: assignments="
                + assignments), false);
        return 1;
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
                .then(Commands.literal("operations")
                        .executes(NewFrontiersCommands::operationsStatus)
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(NewFrontiersCommands::operationsSettlement)))
                .then(Commands.literal("all").executes(NewFrontiersCommands::diagnosticsAll));
    }

    private static com.newfrontiers.territory.SiteFeasibilityService.Result evaluateSiteFeasibility(
            CommandSourceStack source, BlockPos center) {
        var registry = BuildingRegistry.current();
        var warehouse = registry.definitions().stream()
                .filter(BuildingDefinition::isCentralWarehouse)
                .min(java.util.Comparator.comparing(d -> d.id().toString()))
                .orElseThrow(() -> new IllegalStateException("no central warehouse definition is loaded for feasibility"));
        var sample = registry.definitions().stream()
                .filter(d -> !d.isPerimeter() && !d.isCentralWarehouse() && d.category() == com.newfrontiers.construction.BuildingCategory.HOUSING)
                .min(java.util.Comparator.comparingInt((BuildingDefinition d) -> d.structure().size().getX() * d.structure().size().getZ())
                        .thenComparing(d -> d.id().toString()))
                .orElseGet(() -> registry.definitions().stream()
                        .filter(d -> !d.isPerimeter() && !d.isCentralWarehouse())
                        .findFirst().orElseThrow(() -> new IllegalStateException("no sample building definition is loaded for feasibility")));
        var siteWorld = new com.newfrontiers.territory.ServerFeasibilityWorld(source.getLevel());
        var terrain = new com.newfrontiers.territory.ServerRoadTerrainProbe(source.getLevel(), center.getY());
        return com.newfrontiers.territory.SiteFeasibilityService.evaluate(center, warehouse, sample, siteWorld, terrain,
                com.newfrontiers.territory.SiteFeasibilityService.WAREHOUSE_SEARCH_RADIUS);
    }

    private static int settlementFeasibility(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        BlockPos center = new BlockPos(IntegerArgumentType.getInteger(context, "x"),
                BlockPos.containing(source.getPosition()).getY(), IntegerArgumentType.getInteger(context, "z"));
        return sendFeasibility(source, center);
    }

    private static int settlementFeasibilityHere(CommandContext<CommandSourceStack> context) {
        return sendFeasibility(context.getSource(), BlockPos.containing(context.getSource().getPosition()));
    }

    private static int sendFeasibility(CommandSourceStack source, BlockPos center) {
        try {
            var result = evaluateSiteFeasibility(source, center);
            // Full-plan evaluation using the same CityPlanner + SettlementPlanEvaluator as Create.
            final boolean[] fullPlanFeasible = {false};
            final String[] fullPlanReason = {"not evaluated"};
            var cityPlan = com.newfrontiers.planning.CityPlanService.current().orElse(null);
            if (cityPlan != null && source.getLevel().isLoaded(center)) {
                try {
                    com.newfrontiers.planning.PlannerConfig cfg = new com.newfrontiers.planning.PlannerConfig();
                    var preview = cityPlan.previewAt(source.getLevel(), center,
                            "newfrontiers:north_american", "newfrontiers:new_world_union", cfg);
                    com.newfrontiers.planning.SettlementPlanEvaluator eval =
                            new com.newfrontiers.planning.SettlementPlanEvaluator(cfg);
                    com.newfrontiers.planning.SettlementPlanEvaluator.Result evalResult =
                            eval.evaluate(new com.newfrontiers.planning.CityPlanner.Outcome(
                                    preview.blueprint(), preview.feasible(), null, null, java.util.List.of()));
                    fullPlanFeasible[0] = evalResult.accepted();
                    fullPlanReason[0] = evalResult.status() + ": " + evalResult.reason() + " - " + evalResult.message();
                } catch (Exception e) {
                    fullPlanReason[0] = "full-plan evaluation failed: " + e.getMessage();
                }
            } else {
                fullPlanReason[0] = "CityPlanService unavailable or chunk not loaded";
            }
            source.sendSuccess(() -> Component.literal(PREFIX + "feasibility center=" + center.toShortString()
                    + " approved=" + fullPlanFeasible[0] + " barnFeasible=" + result.approved()
                    + " warehouse=" + (result.warehouseOrigin() == null ? "<none>"
                    : result.warehouseOrigin().toShortString()) + " rotation=" + result.warehouseRotation()
                    + " buildingZones=" + result.buildingZones() + " roadFeasible=" + result.roadFeasible()
                    + " perimeterFeasible=" + result.perimeterFeasible() + " foundationOps=" + result.foundationOps()
                    + " estimatedMaterialBlocks=" + result.estimatedMaterialBlocks()
                    + " reason=" + (fullPlanFeasible[0] ? "full plan accepted" : fullPlanReason[0])
                    + " barnReason=" + result.rejectionReason()
                    + " diagnostics=" + String.join(" | ", result.diagnostics())), false);
            return fullPlanFeasible[0] ? 1 : 0;
        } catch (RuntimeException e) {
            source.sendFailure(Component.literal(PREFIX + "feasibility failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int createSettlement(CommandContext<CommandSourceStack> context) {
        return createSettlementInternal(context, false);
    }

    private static int createSettlementExplicit(CommandContext<CommandSourceStack> context) {
        return createSettlementInternal(context, true);
    }

    private static int createSettlementLegacy(CommandContext<CommandSourceStack> context) {
        return createSettlementLegacyInternal(context, false);
    }

    private static int createSettlementLegacyExplicit(CommandContext<CommandSourceStack> context) {
        return createSettlementLegacyInternal(context, true);
    }

    /** Default Generation 2.1 settlement creation path. Explicit legacy fallback is createlegacy. */
    private static int createSettlementInternal(CommandContext<CommandSourceStack> context, boolean explicitBloc) {
        CommandSourceStack source = context.getSource();
        SettlementService settlements = settlementServiceOrFail(source);
        if (settlements == null) return 0;
        var cityPlan = com.newfrontiers.planning.CityPlanService.current().orElse(null);
        if (cityPlan == null) {
            source.sendFailure(Component.literal(PREFIX
                    + "Create failed: Settlement Generation 2.1 service is not loaded; no legacy fallback performed"));
            return 0;
        }
        String name = StringArgumentType.getString(context, "name");
        String culture = StringArgumentType.getString(context, "culture");
        String bloc = explicitBloc ? StringArgumentType.getString(context, "faction") : null;
        BlockPos center = BlockPos.containing(source.getPosition());
        try {
            var result = cityPlan.createDefaultSettlement(name, culture, bloc, source.getLevel(), center,
                    source.getServer().getTickCount(), null);
            SettlementRecord record = result.settlement();
            var bp = result.blueprint();
            source.sendSuccess(() -> Component.literal(PREFIX + "Created settlement '" + record.name() + "' ["
                    + record.id() + "] at " + record.dimension().location() + " "
                    + record.center().toShortString() + " (culture=" + record.cultureId() + ", bloc="
                    + record.blocId() + ", stage=" + record.stage().id() + ", population="
                    + record.population() + ")").withStyle(ChatFormatting.GREEN), false);
            source.sendSuccess(() -> Component.literal(PREFIX + "generationPath=GEN2_DEFAULT revision="
                    + result.archive().currentRevision() + " planningVersion=" + bp.planningVersion()
                    + " anchor=" + result.anchor().x() + "," + result.anchor().y() + "," + result.anchor().z()
                    + " fixed=true capacity=" + bp.capacity().achievedMain() + "+"
                    + bp.capacity().achievedProduction() + "/" + bp.capacity().mainBuildingPlots() + "+"
                    + bp.capacity().productionPlots() + " validationValid=" + bp.validation().valid()
                    + " legacyTerritoryPlanCreated=false legacyFallback=false "
                    + result.message()), false);
            source.sendSuccess(() -> Component.literal(PREFIX + "Next steps: place staging containers then "
                    + "newfrontiers cityplan planbarn " + record.id() + "; newfrontiers cityplan prepare "
                    + record.id() + "; newfrontiers cityplan buildplot " + record.id() + " <plot>"), false);
            source.sendSuccess(() -> Component.literal(PREFIX + "Blueprint diagnostics: siteOps="
                    + (bp.sitework() == null ? 0 : bp.sitework().operations().size())
                    + " roads=" + (bp.roads() == null ? 0 : bp.roads().cellCount())
                    + " wall=" + (bp.perimeter() == null ? 0 : bp.perimeter().wallLength())
                    + " production=" + bp.productionPlots().stream().map(p -> p.buildingId()).toList()
                    + " noWorldBlocksMutated=true noAutoBuild=true"), false);
            return 1;
        } catch (SettlementDataException | IllegalArgumentException e) {
            source.sendFailure(Component.literal(PREFIX + "Create failed (Generation 2.1 default, no legacy fallback): "
                    + e.getMessage()));
            return 0;
        }
    }

    private static int createSettlementLegacyInternal(CommandContext<CommandSourceStack> context, boolean explicitBloc) {
        CommandSourceStack source = context.getSource();
        SettlementService service = settlementServiceOrFail(source);
        if (service == null) {
            return 0;
        }

        String name = StringArgumentType.getString(context, "name");
        String culture = StringArgumentType.getString(context, "culture");
        BlockPos center = BlockPos.containing(source.getPosition());

        try {
            com.newfrontiers.territory.SiteFeasibilityService.Result feasibility = evaluateSiteFeasibility(source, center);
            if (!feasibility.approved()) {
                source.sendFailure(Component.literal(PREFIX + "Create failed: site feasibility rejected: "
                        + feasibility.rejectionReason() + " (no settlement record or terrain modification made)"));
                return 0;
            }
            SettlementRecord record = explicitBloc
                    ? service.create(name, culture, StringArgumentType.getString(context, "faction"),
                            source.getLevel().dimension(), center, source.getServer().getTickCount())
                    : service.create(name, culture, source.getLevel().dimension(), center,
                            source.getServer().getTickCount());
            try {
                com.newfrontiers.territory.TerritoryService.plan(service.worldData(), source.getLevel(), record,
                        feasibility.warehouseOrigin(), feasibility.warehouseRotation(), source.getServer().getTickCount());
            } catch (SettlementDataException planError) {
                service.delete(record.id());
                source.sendFailure(Component.literal(PREFIX + "Create failed: territory plan could not be persisted: "
                        + planError.getMessage()));
                return 0;
            }
            source.sendSuccess(() -> Component.literal(PREFIX
                    + "generationPath=LEGACY_EXPLICIT_CREATELEGACY legacyTerritoryPlanCreated=true"), false);
            source.sendSuccess(
                    () -> Component.literal(PREFIX + "Created settlement '" + record.name() + "' [" + record.id() + "]"
                                    + " at " + record.dimension().location() + " " + record.center().toShortString()
                                    + " (culture=" + record.cultureId() + ", bloc=" + record.blocId()
                                    + ", stage=" + record.stage().id() + ", population=" + record.population() + ")")
                            .withStyle(ChatFormatting.GREEN),
                    false);
            source.sendSuccess(() -> Component.literal(PREFIX + "Feasibility approved: warehouse="
                    + feasibility.warehouseOrigin().toShortString() + " rotation=" + feasibility.warehouseRotation()
                    + " buildingZones=" + feasibility.buildingZones() + " roadFeasible=" + feasibility.roadFeasible()
                    + " perimeterFeasible=" + feasibility.perimeterFeasible()
                    + " foundationOps=" + feasibility.foundationOps()
                    + " estimatedMaterialBlocks=" + feasibility.estimatedMaterialBlocks()
                    + " diagnostics=" + String.join(" | ", feasibility.diagnostics())), false);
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
            // Discard live NPC projections only; persisted NPC/linked records stay intact so the
            // authoritative deletion transaction can account for and clean every obligation.
            NpcService.current().ifPresent(npcService ->
                    npcService.discardLoadedEntitiesForSettlement(id, source.getServer()));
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

    private static int provisionAllStock(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        EconomyService economyService = economyServiceOrFail(source);
        if (economyService == null) {
            return 0;
        }
        try {
            ItemResource resource = ItemResource.of(ResourceLocationArgument.getId(context, "resource"));
            int amount = IntegerArgumentType.getInteger(context, "amount");
            var settlementService = settlementServiceOrFail(source);
            if (settlementService == null) return 0;
            final java.util.List<java.util.UUID> settlements = settlementService.list().stream().map(s -> s.id()).toList();
            int count = 0;
            for (UUID sid : settlements) {
                try {
                    economyService.addStock(sid, resource, amount);
                    count++;
                } catch (Exception ignored) {
                }
            }
            final int finalCount = count;
            source.sendSuccess(() -> Component.literal(PREFIX + "DEBUG: provisioned " + amount + " " + resource
                    + " to " + finalCount + " settlement(s)").withStyle(ChatFormatting.YELLOW), false);
            return finalCount > 0 ? 1 : 0;
        } catch (Exception e) {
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
            var worldData = settlements().worldData();
            long reserved = worldData.reservedCurrency(settlementId);
            long available = worldData.availableCurrency(settlementId);
            sendDetail(source, "currency", "balance=" + economy.currencyBalance()
                    + " reserved=" + reserved + " available=" + available + " credits");
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int inspectCurrencyBalance(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        EconomyService economyService = economyServiceOrFail(source);
        if (economyService == null) {
            return 0;
        }
        UUID settlementId = UuidArgument.getUuid(context, "settlement");
        var worldData = settlements().worldData();
        if (worldData.isEconomyQuarantined(settlementId)) {
            source.sendFailure(Component.literal(PREFIX + "Currency settlement " + settlementId
                    + " is quarantined: " + worldData.economyQuarantineReason(settlementId).orElse("unknown")));
            return 0;
        }
        try {
            SettlementEconomy economy = economyService.economy(settlementId);
            long reserved = worldData.reservedCurrency(settlementId);
            long available = worldData.availableCurrency(settlementId);
            source.sendSuccess(() -> Component.literal(PREFIX + "Currency settlement " + settlementId
                    + ": balance=" + economy.currencyBalance() + " reserved=" + reserved
                    + " available=" + available + " credits"), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int listCurrencyTransactions(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        EconomyService economyService = economyServiceOrFail(source);
        if (economyService == null) {
            return 0;
        }
        UUID settlementId = UuidArgument.getUuid(context, "settlement");
        try {
            SettlementEconomy economy = economyService.economy(settlementId);
            List<com.newfrontiers.economy.CurrencyTransaction> transactions =
                    economy.currencyTransactions();
            source.sendSuccess(() -> Component.literal(PREFIX + "Currency transactions ("
                    + transactions.size() + "):"), false);
            for (com.newfrontiers.economy.CurrencyTransaction transaction : transactions) {
                source.sendSuccess(() -> Component.literal(" - [" + transaction.id() + "] "
                        + transaction.amount() + " " + transaction.reason()
                        + " ref=" + transaction.reference() + " tick=" + transaction.tick()
                        + " balanceAfter=" + transaction.balanceAfter()), false);
            }
            return transactions.size();
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int inspectBackgroundState(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        SettlementService settlements = settlementServiceOrFail(source);
        if (settlements == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "settlement");
        SettlementRecord record = settlements.get(id).orElse(null);
        if (record == null) {
            source.sendFailure(Component.literal(PREFIX + "No settlement with id " + id));
            return 0;
        }
        var data = settlements.worldData();
        var state = data.backgroundState(id);
        source.sendSuccess(() -> Component.literal(PREFIX + "Background state for " + record.name()
                + " [" + id + "] stage=" + record.stage().id() + " population=" + record.population()), false);
        if (state.isEmpty()) {
            source.sendSuccess(() -> Component.literal("  not observed yet (first background pass initializes it)"), false);
        } else {
            var value = state.get();
            source.sendSuccess(() -> Component.literal("  mode=" + value.mode()
                    + " lastProcessedGameTime=" + value.lastProcessedGameTime()
                    + " lastModeChangeGameTime=" + value.lastModeChangeGameTime()
                    + " passes=" + value.passes()
                    + " productionApplied=" + value.productionApplied()
                    + " consumptionApplied=" + value.consumptionApplied()
                    + " insufficientInput=" + value.insufficientInput()
                    + " foodLowLatched=" + value.foodLowLatched()), false);
        }
        data.economy(id).ifPresent(economy -> {
            for (var entry : economy.ledger().balances().entrySet()) {
                source.sendSuccess(() -> Component.literal("  stock " + entry.getKey() + "="
                        + entry.getValue() + " reserved="
                        + economy.ledger().reserved(entry.getKey())), false);
            }
            source.sendSuccess(() -> Component.literal("  currency balance="
                    + economy.currencyBalance() + " credits"), false);
        });
        return 1;
    }

    private static int simulationMetrics(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        SimulationScheduler scheduler = com.newfrontiers.core.server.ServerLifecycle.scheduler();
        source.sendSuccess(() -> Component.literal(PREFIX + "New Frontiers simulation metrics"), false);
        if (scheduler != null) {
            var m = scheduler.metrics();
            source.sendSuccess(() -> Component.literal("  scheduler: passes=" + m.passes()
                    + " executed=" + m.totalExecuted() + " failed=" + m.totalFailed()
                    + " cancelled=" + m.totalCancelled() + " lastExecuted=" + m.lastExecuted()
                    + " lastFailed=" + m.lastFailed() + " deferred=" + m.lastDeferred()
                    + " maxExecutedPerTick=" + m.maxExecutedPerTick() + "/" + m.maxTasksPerTick()
                    + " queue=" + m.queueDepth() + " maxQueue=" + m.maxQueueDepth()
                    + " longestWaitTicks=" + m.longestWaitTicks()
                    + " lastPassUs=" + (m.lastPassNanos() / 1000.0)
                    + " avgTaskUs=" + m.avgTaskMicros() + " worstTaskUs=" + m.worstTaskMicros()), false);
            for (var entry : m.categories().entrySet()) {
                source.sendSuccess(() -> Component.literal("  category " + entry.getKey()
                        + ": executed=" + entry.getValue()[0] + " failed=" + entry.getValue()[1]), false);
            }
        }
        SimulationRuntime.background().ifPresent(background -> {
            var b = background.metrics();
            source.sendSuccess(() -> Component.literal("  background: passes=" + b.passes()
                    + " settlementsProcessed=" + b.settlementsProcessed()
                    + " deferred=" + b.deferredSettlements() + " maxBatch=" + b.maxBatchProcessed()
                    + " productionApplied=" + b.productionApplied()
                    + " consumptionApplied=" + b.consumptionApplied()
                    + " insufficientInput=" + b.insufficientInput()
                    + " eventsProcessed=" + b.eventsProcessed()
                    + " eventsPending=" + b.eventsPending() + " eventsFailed=" + b.eventsFailed()
                    + " caravanPasses=" + b.caravanPasses() + " caravanErrors=" + b.caravanErrors()
                    + " caravansInRecovery=" + b.caravansInRecovery()
                    + " worstPassUs=" + b.worstPassMicros()), false);
        });
        source.sendSuccess(() -> Component.literal("  runtime: "
                + com.newfrontiers.core.simulation.SimulationMetrics.describe()), false);
        try {
            java.nio.file.Path dataFile = source.getServer().getWorldPath(
                    net.minecraft.world.level.storage.LevelResource.ROOT).resolve("data")
                    .resolve("newfrontiers_world.dat");
            long size = java.nio.file.Files.exists(dataFile) ? java.nio.file.Files.size(dataFile) : -1L;
            int settlementCount = source.getServer().getWorldData() == null ? -1
                    : (com.newfrontiers.settlement.SettlementService.current().isPresent()
                            ? com.newfrontiers.settlement.SettlementService.current().get().count() : -1);
            source.sendSuccess(() -> Component.literal("  worldDataFileBytes=" + size
                    + " settlements=" + settlementCount), false);
        } catch (Exception e) {
            source.sendSuccess(() -> Component.literal("  worldDataFileBytes=unavailable"), false);
        }
        return 1;
    }

    private static com.newfrontiers.settlement.SettlementService settlements() {
        return com.newfrontiers.settlement.SettlementService.current().orElse(null);
    }

    private static int listSimulationEvents(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var events = com.newfrontiers.background.SimulationRuntime.events();
        if (events.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Simulation runtime is not available"));
            return 0;
        }
        var service = events.get();
        List<com.newfrontiers.background.SimulationEvent> pending = service.pending();
        source.sendSuccess(() -> Component.literal(PREFIX + "Simulation events: pending=" + pending.size()
                + " processed=" + service.processedCount() + " failed=" + service.failedCount()), false);
        int shown = 0;
        for (var event : pending) {
            if (shown++ >= 20) {
                break;
            }
            source.sendSuccess(() -> Component.literal("  PENDING [" + event.id() + "] " + event.kind()
                    + " settlement=" + event.settlementId() + " ref=" + event.reference()
                    + " attempts=" + event.attempts() + " created=" + event.createdGameTime()), false);
        }
        return pending.size();
    }

    private static int resetSimulationMetrics(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        SimulationScheduler scheduler = com.newfrontiers.core.server.ServerLifecycle.scheduler();
        if (scheduler != null) {
            scheduler.resetMetrics();
        }
        SimulationRuntime.background().ifPresent(com.newfrontiers.background.BackgroundSimulationService::resetMetrics);
        com.newfrontiers.core.simulation.SimulationMetrics.reset();
        source.sendSuccess(() -> Component.literal(PREFIX + "Simulation measurement counters reset"), false);
        return 1;
    }

    private static int forceBackgroundPass(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var background = com.newfrontiers.background.SimulationRuntime.background();
        if (background.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Background simulation is not available"));
            return 0;
        }
        background.get().pass(com.newfrontiers.core.simulation.SimulationClock.ticksThisSession());
        source.sendSuccess(() -> Component.literal(PREFIX + "Ran one bounded background pass"), false);
        return 1;
    }

    private static int seedSettlements(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        SettlementService settlements = settlementServiceOrFail(source);
        if (settlements == null) {
            return 0;
        }
        int count = IntegerArgumentType.getInteger(context, "count");
        var data = settlements.worldData();
        int start = data.settlementCount();
        ItemResource wheat = ItemResource.parse("minecraft:wheat");
        ItemResource bread = ItemResource.parse("minecraft:bread");
        int created = 0;
        try {
            for (int i = 0; i < count; i++) {
                int index = start + i;
                UUID id = UUID.randomUUID();
                SettlementRecord record = new SettlementRecord(id, "Sim-" + index,
                        "newfrontiers:north_american", "newfrontiers:new_world_union",
                        net.minecraft.world.level.Level.OVERWORLD,
                        new BlockPos(200 + index * 48, 64, 0), SettlementStage.VILLAGE, 20, 0L);
                data.add(record);
                var economy = data.ensureEconomy(id);
                economy.ledger().add(wheat, 128L);
                economy.ledger().add(bread, 64L);
                data.updateEconomy(economy);
                created++;
            }
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + "Seed failed after " + created + ": " + e.getMessage()));
            return created;
        }
        int total = created;
        source.sendSuccess(() -> Component.literal(PREFIX + "Seeded " + total
                + " background test settlement(s) with wheat/bread stock"), false);
        return created;
    }

    private static int listCaravans(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var caravans = com.newfrontiers.background.SimulationRuntime.caravans();
        if (caravans.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Caravan runtime is not available"));
            return 0;
        }
        List<com.newfrontiers.caravan.VirtualCaravan> list = caravans.get().list();
        source.sendSuccess(() -> Component.literal(PREFIX + "Virtual caravans (" + list.size() + "):"), false);
        for (var caravan : list) {
            source.sendSuccess(() -> Component.literal("  [" + caravan.id() + "] " + caravan.status()
                    + " " + caravan.originSettlementId() + " -> " + caravan.destinationSettlementId()
                    + " " + caravan.cargo() + " progress=" + caravan.progressMilliblocks() + "/"
                    + caravan.totalMilliblocks() + " " + caravan.message()), false);
        }
        return list.size();
    }

    private static int inspectCaravan(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var caravans = com.newfrontiers.background.SimulationRuntime.caravans();
        if (caravans.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Caravan runtime is not available"));
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        var caravan = caravans.get().get(id);
        if (caravan.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "No caravan with id " + id));
            return 0;
        }
        var c = caravan.get();
        source.sendSuccess(() -> Component.literal(PREFIX + "Caravan " + c.id() + ": status=" + c.status()
                + " origin=" + c.originSettlementId() + " destination=" + c.destinationSettlementId()
                + " owner=" + c.ownerSettlementId() + " cargo=" + c.cargo()
                + " provenanceTx=" + c.provenanceTransactionId() + " distance=" + c.distanceBlocks()
                + " progress=" + c.progressMilliblocks() + "/" + c.totalMilliblocks()
                + " speed=" + c.speedMilliblocksPerTick() + " created=" + c.createdGameTime()
                + " updated=" + c.updatedGameTime() + " completed=" + c.completedGameTime()
                + " recoveryTarget=" + c.recoveryTarget() + " message=" + c.message()), false);
        return 1;
    }

    private static int dispatchCaravan(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var caravans = com.newfrontiers.background.SimulationRuntime.caravans();
        if (caravans.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Caravan runtime is not available"));
            return 0;
        }
        UUID origin = UuidArgument.getUuid(context, "origin");
        UUID destination = UuidArgument.getUuid(context, "destination");
        ItemResource resource;
        try {
            resource = ItemResource.parse(net.minecraft.commands.arguments.ResourceLocationArgument
                    .getId(context, "resource").toString());
        } catch (RuntimeException e) {
            source.sendFailure(Component.literal(PREFIX + "Invalid resource: " + e.getMessage()));
            return 0;
        }
        int quantity = IntegerArgumentType.getInteger(context, "quantity");
        try {
            var caravan = caravans.get().dispatch(origin, destination, origin,
                    Map.of(resource, (long) quantity), tick(source));
            source.sendSuccess(() -> Component.literal(PREFIX + "Dispatched caravan [" + caravan.id()
                    + "] " + quantity + "x " + resource + " " + origin + " -> " + destination
                    + " distance=" + caravan.distanceBlocks() + " blocks"), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int cancelCaravan(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var caravans = com.newfrontiers.background.SimulationRuntime.caravans();
        if (caravans.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Caravan runtime is not available"));
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        try {
            var caravan = caravans.get().cancel(id, tick(source));
            source.sendSuccess(() -> Component.literal(PREFIX + "Caravan " + id + " -> " + caravan.status()
                    + ": " + caravan.message()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int failCaravan(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var caravans = com.newfrontiers.background.SimulationRuntime.caravans();
        if (caravans.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Caravan runtime is not available"));
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        String reason = StringArgumentType.getString(context, "reason");
        try {
            var caravan = caravans.get().fail(id, tick(source), reason);
            source.sendSuccess(() -> Component.literal(PREFIX + "Caravan " + id + " -> " + caravan.status()
                    + ": " + caravan.message()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int walletBalance(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var wallets = com.newfrontiers.background.SimulationRuntime.wallets();
        if (wallets.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Wallet runtime is not available"));
            return 0;
        }
        UUID player = UuidArgument.getUuid(context, "player");
        long balance = wallets.get().balance(player);
        source.sendSuccess(() -> Component.literal(PREFIX + "Wallet " + player + ": balance=" + balance
                + " credits"), false);
        return 1;
    }

    private static int walletTransactions(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var wallets = com.newfrontiers.background.SimulationRuntime.wallets();
        if (wallets.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Wallet runtime is not available"));
            return 0;
        }
        UUID player = UuidArgument.getUuid(context, "player");
        var transactions = wallets.get().history(player);
        source.sendSuccess(() -> Component.literal(PREFIX + "Wallet transactions for " + player + " ("
                + transactions.size() + "):"), false);
        for (var tx : transactions) {
            source.sendSuccess(() -> Component.literal("  [" + tx.id() + "] " + tx.amount() + " "
                    + tx.reason() + " ref=" + tx.reference() + " tick=" + tx.tick()
                    + " balanceAfter=" + tx.balanceAfter()), false);
        }
        return transactions.size();
    }

    private static int walletToPlayer(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var wallets = com.newfrontiers.background.SimulationRuntime.wallets();
        if (wallets.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Wallet runtime is not available"));
            return 0;
        }
        try {
            UUID from = UuidArgument.getUuid(context, "from");
            UUID to = UuidArgument.getUuid(context, "to");
            long amount = LongArgumentType.getLong(context, "amount");
            String reference = StringArgumentType.getString(context, "reference");
            wallets.get().transferPlayerToPlayer(from, to, amount, reference, tick(source));
            source.sendSuccess(() -> Component.literal(PREFIX + "Transferred " + amount + " credits from "
                    + from + " to " + to + " ref=" + reference + " balances: from="
                    + wallets.get().balance(from) + " to=" + wallets.get().balance(to)), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int walletToSettlement(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var wallets = com.newfrontiers.background.SimulationRuntime.wallets();
        SettlementService settlements = settlementServiceOrFail(source);
        if (wallets.isEmpty() || settlements == null) {
            source.sendFailure(Component.literal(PREFIX + "Wallet runtime is not available"));
            return 0;
        }
        try {
            UUID player = UuidArgument.getUuid(context, "player");
            UUID settlement = UuidArgument.getUuid(context, "settlement");
            long amount = LongArgumentType.getLong(context, "amount");
            String reference = StringArgumentType.getString(context, "reference");
            wallets.get().transferPlayerToSettlement(player, settlement, amount, reference, tick(source));
            long treasury = settlements.worldData().ensureEconomy(settlement).currencyBalance();
            source.sendSuccess(() -> Component.literal(PREFIX + "Deposited " + amount + " credits from wallet "
                    + player + " to treasury " + settlement + " ref=" + reference + " wallet="
                    + wallets.get().balance(player) + " treasury=" + treasury), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int walletFromSettlement(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var wallets = com.newfrontiers.background.SimulationRuntime.wallets();
        SettlementService settlements = settlementServiceOrFail(source);
        if (wallets.isEmpty() || settlements == null) {
            source.sendFailure(Component.literal(PREFIX + "Wallet runtime is not available"));
            return 0;
        }
        try {
            UUID settlement = UuidArgument.getUuid(context, "settlement");
            UUID player = UuidArgument.getUuid(context, "player");
            long amount = LongArgumentType.getLong(context, "amount");
            String reference = StringArgumentType.getString(context, "reference");
            boolean authorized = hasPermission(source);
            wallets.get().transferSettlementToPlayer(settlement, player, amount, reference, tick(source),
                    authorized);
            long treasury = settlements.worldData().ensureEconomy(settlement).currencyBalance();
            source.sendSuccess(() -> Component.literal(PREFIX + "Withdrew " + amount + " credits from treasury "
                    + settlement + " to wallet " + player + " ref=" + reference + " treasury=" + treasury
                    + " wallet=" + wallets.get().balance(player)), false);
            return 1;
        } catch (Exception e) {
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

    private static int renameSettlement(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        SettlementService service = settlementServiceOrFail(source);
        if (service == null) return 0;
        UUID id = UuidArgument.getUuid(context, "id");
        String name = StringArgumentType.getString(context, "name");
        try {
            SettlementRecord updated = service.rename(id, name);
            CartographyService.current().ifPresent(CartographyService::reconcileNow);
            source.sendSuccess(() -> Component.literal(PREFIX + "Settlement renamed to '" + updated.name()
                    + "' [" + updated.id() + "] mapRevision="
                    + settlements().worldData().mapRevision()), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "Rename failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int setSettlementFaction(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        SettlementService service = settlementServiceOrFail(source);
        if (service == null) return 0;
        UUID id = UuidArgument.getUuid(context, "id");
        String faction = StringArgumentType.getString(context, "faction");
        try {
            SettlementRecord updated = service.setFaction(id, faction);
            CartographyService.current().ifPresent(CartographyService::reconcileNow);
            source.sendSuccess(() -> Component.literal(PREFIX + "Settlement faction set to "
                    + updated.factionId() + " [" + updated.id() + "] mapRevision="
                    + settlements().worldData().mapRevision()), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "Set faction failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int captureSettlement(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        SettlementService service = settlementServiceOrFail(source);
        if (service == null) return 0;
        UUID id = UuidArgument.getUuid(context, "id");
        String faction = ResourceLocationArgument.getId(context, "faction").toString();
        try {
            long tick = source.getServer().overworld() == null ? 0L
                    : source.getServer().overworld().getGameTime();
            SettlementRecord updated = service.capture(id, faction, tick);
            CartographyService.current().ifPresent(CartographyService::reconcileNow);
            source.sendSuccess(() -> Component.literal(PREFIX + "Settlement captured to "
                    + updated.factionId() + " [" + updated.id() + "] ledgerPreserved=true liquidation=false"), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "Capture failed: " + e.getMessage()));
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
        if (legacyGenerationBlocked(source, settlementId)) return 0;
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

    private static int settlementCandidates(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        var data = service.worldData();
        var settlement = data.get(id).orElse(null);
        if (settlement == null) {
            source.sendFailure(Component.literal(PREFIX + "Unknown settlement: " + id));
            return 0;
        }
        var registry = service.registry();
        var plannerContext = com.newfrontiers.construction.SettlementPlanner.Context.of(settlement, registry,
                data.buildings(), data.projects(),
                com.newfrontiers.integration.IntegrationRegistry.isLoaded(
                        com.newfrontiers.integration.IntegrationRegistry.CREATE));
        var candidates = new java.util.ArrayList<>(com.newfrontiers.construction.SettlementPlanner
                .candidates(registry, plannerContext));
        var categoryOrder = com.newfrontiers.construction.SettlementPlanner.CATEGORY_ORDER;
        candidates.sort(java.util.Comparator
                .comparingInt((com.newfrontiers.construction.BuildingDefinition d) ->
                        categoryOrder.indexOf(d.category()))
                .thenComparingInt(com.newfrontiers.construction.BuildingDefinition::priority)
                .thenComparing(d -> d.id().toString()));
        var chosen = com.newfrontiers.construction.SettlementPlanner.choose(registry, plannerContext);
        source.sendSuccess(() -> Component.literal(PREFIX + "Planner candidates for " + settlement.name()
                + " [" + id + "] culture=" + settlement.cultureId() + " stage=" + settlement.stage().id()
                + " eligible=" + candidates.size() + "/" + registry.definitions().size()), false);
        sendDetail(source, "wouldSelect", chosen.map(d -> d.id().toString()).orElse("<none>"));
        if (chosen.isEmpty()) {
            sendDetail(source, "reason", com.newfrontiers.construction.SettlementPlanner.describe(registry, plannerContext));
        }
        int shown = 0;
        for (com.newfrontiers.construction.BuildingDefinition definition : candidates) {
            if (shown++ >= 32) {
                source.sendSuccess(() -> Component.literal("  ... additional candidates omitted"), false);
                break;
            }
            source.sendSuccess(() -> Component.literal("  eligible " + definition.id()
                    + " | category=" + definition.category()
                    + " | stage=" + definition.requiredStage().id()
                    + (definition.maxStage() == null ? ".." : ".." + definition.maxStage().id())
                    + " | priority=" + definition.priority()), false);
        }
        java.util.Map<String, Integer> rejected = new java.util.TreeMap<>();
        for (com.newfrontiers.construction.BuildingDefinition definition : registry.definitions()) {
            String reason = com.newfrontiers.construction.SettlementPlanner
                    .rejectionReason(definition, plannerContext);
            if (!reason.equals("eligible")) {
                rejected.merge(reason, 1, Integer::sum);
            }
        }
        sendDetail(source, "rejectedReasons", rejected.toString());
        return 1;
    }

    private static int territoryPlan(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) return 0;
        UUID settlementId = UuidArgument.getUuid(context, "settlement");
        if (legacyGenerationBlocked(source, settlementId)) return 0;
        var settlement = service.worldData().get(settlementId).orElse(null);
        if (settlement == null) {
            source.sendFailure(Component.literal(PREFIX + "Unknown settlement: " + settlementId));
            return 0;
        }
        try {
            var plan = com.newfrontiers.territory.TerritoryService.plan(service.worldData(), source.getLevel(),
                    settlement, source.getServer().getTickCount());
            source.sendSuccess(() -> Component.literal(PREFIX + plan.describe()), false);
            StringBuilder vertices = new StringBuilder();
            for (var v : plan.polygon()) {
                if (vertices.length() > 0) vertices.append(';');
                vertices.append(v.x()).append(',').append(v.z());
            }
            source.sendSuccess(() -> Component.literal("  territory polygon=" + vertices
                    + " boundsArea=" + plan.boundingArea() + " corridors=" + plan.corridorSummary()
                    + " perimeter=" + plan.perimeterSummary()), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "territory plan failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int territoryInspect(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) return 0;
        UUID settlementId = UuidArgument.getUuid(context, "settlement");
        var plan = service.worldData().territoryPlan(settlementId).orElse(null);
        if (plan == null) {
            source.sendFailure(Component.literal(PREFIX + "No territory plan for " + settlementId));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(PREFIX + plan.describe()), false);
        return 1;
    }

    private static int territoryPrepare(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) return 0;
        UUID settlementId = UuidArgument.getUuid(context, "settlement");
        if (legacyGenerationBlocked(source, settlementId)) return 0;
        var settlement = service.worldData().get(settlementId).orElse(null);
        if (settlement == null) {
            source.sendFailure(Component.literal(PREFIX + "Unknown settlement: " + settlementId));
            return 0;
        }
        int columns = IntegerArgumentType.getInteger(context, "columns");
        try {
            var result = com.newfrontiers.territory.TerritoryService.prepare(service.worldData(),
                    source.getLevel(), settlement, columns, source.getServer().getTickCount());
            source.sendSuccess(() -> Component.literal(PREFIX + "territory prepare settlement=" + settlementId
                    + " complete=" + result.complete() + " pausedUnloaded=" + result.pausedUnloaded()
                    + " status=" + result.status() + " cursor=" + result.cursor()
                    + " processedColumns=" + result.processedColumns()
                    + " removedBlocks=" + result.removedBlocks()
                    + " totalBoundingColumns=" + result.totalBoundingColumns()), false);
            return result.complete() ? 1 : 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "territory prepare failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int planFullFootprintPreparation(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) return 0;
        UUID settlement = UuidArgument.getUuid(context, "settlement");
        if (legacyGenerationBlocked(source, settlement)) return 0;
        int maxAdjust = IntegerArgumentType.getInteger(context, "max_adjust");
        String path = StringArgumentType.getString(context, "blueprint_path");
        try {
            var result = service.planFullFootprintPreparation(settlement, path, maxAdjust);
            source.sendSuccess(() -> Component.literal(PREFIX + "footprint prep planned id=" + result.projectId()
                    + " kind=" + result.kind() + " ops=" + result.operationCount()
                    + " required=" + result.requiredMaterials() + " message=" + result.message()), false);
            if (result.smoothing() != null) {
                source.sendSuccess(() -> Component.literal("  footprintSmoothing adjustedCells="
                        + result.smoothing().adjustedCells() + " cut=" + result.smoothing().cutBlocks()
                        + " fill=" + result.smoothing().fillBlocks()
                        + " preservedWater=" + result.smoothing().preservedWaterCells()
                        + " preservedSteep=" + result.smoothing().preservedSteepCells()
                        + " preservedProtected=" + result.smoothing().preservedProtectedCells()), false);
            }
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "footprint prep failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int importPerimeterOpenings(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) return 0;
        UUID settlement = UuidArgument.getUuid(context, "settlement");
        String path = StringArgumentType.getString(context, "blueprint_path");
        try {
            var result = service.importPerimeterOpenings(settlement, path);
            source.sendSuccess(() -> Component.literal(PREFIX + "perimeter blueprint imported naturalOpenings="
                    + result.importedNaturalOpenings() + " physicalModules=" + result.physicalModulesInBlueprint()
                    + " naturalInBlueprint=" + result.naturalOpeningsInBlueprint()
                    + " totalInBlueprint=" + result.totalInBlueprint()), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "perimeter blueprint import failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int planPerimeterAt(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) return 0;
        UUID settlement = UuidArgument.getUuid(context, "settlement");
        var definition = ResourceLocationArgument.getId(context, "definition");
        BlockPos origin = new BlockPos(IntegerArgumentType.getInteger(context, "x"),
                IntegerArgumentType.getInteger(context, "y"),
                IntegerArgumentType.getInteger(context, "z"));
        int rotation = IntegerArgumentType.getInteger(context, "rotation");
        try {
            var project = service.planPerimeterModule(settlement, definition, origin, rotation);
            source.sendSuccess(() -> Component.literal(PREFIX + "perimeter module planned id=" + project.id()
                    + " definition=" + definition + " origin=" + project.origin().toShortString()
                    + " rotation=" + project.rotation() + " status=" + project.status()
                    + " message=" + project.message()), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "perimeter planat failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int perimeterResolve(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) return 0;
        UUID settlement = UuidArgument.getUuid(context, "settlement");
        try {
            var result = service.resolveDeferredPerimeter(settlement);
            source.sendSuccess(() -> Component.literal(PREFIX + "perimeter resolve complete=" + result.complete()
                    + " total=" + result.total() + " completed=" + result.completed()
                    + " naturalOpenings=" + result.naturalOpenings() + " deferred=" + result.deferred()
                    + " gatesCompleted=" + result.gatesCompleted()
                    + " railwayPassageRequired=" + result.railwayPassageRequired()
                    + " railwayPassageSatisfied=" + result.railwayPassageSatisfied()
                    + " reason=" + result.reason()), false);
            for (var r : result.resolutions()) {
                source.sendSuccess(() -> Component.literal("  perimeterResolution id=" + r.segmentId()
                        + " definition=" + r.definitionId() + " origin=" + r.origin().toShortString()
                        + " original=" + r.originalStatus() + " final=" + r.finalStatus()
                        + " terrain=" + r.terrainMinY() + ".." + r.terrainMaxY()
                        + " maxWaterDepth=" + r.maxWaterDepth()
                        + " actualTrack=" + r.actualRailTrackPresent()
                        + " mandatoryGate=" + r.mandatoryGate()
                        + " mandatoryRailPassage=" + r.mandatoryRailwayPassage()
                        + " diagnosis=" + r.diagnosis()), false);
            }
            return result.complete() ? 1 : 0;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "perimeter resolve failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int planRoadCorridor(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) return 0;
        UUID corridorSettlementId = UuidArgument.getUuid(context, "settlement");
        if (legacyGenerationBlocked(source, corridorSettlementId)) return 0;
        try {
            var result = service.planExplicitRoadCorridorJob(corridorSettlementId,
                    IntegerArgumentType.getInteger(context, "start_x"),
                    IntegerArgumentType.getInteger(context, "start_z"),
                    IntegerArgumentType.getInteger(context, "end_x"),
                    IntegerArgumentType.getInteger(context, "end_z"));
            source.sendSuccess(() -> Component.literal(PREFIX + "road corridor planned id=" + result.projectId()
                    + " kind=" + result.kind() + " ops=" + result.operationCount()
                    + " required=" + result.requiredMaterials() + " message=" + result.message()), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "road corridor failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int planRoadFillJob(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) return 0;
        UUID fillSettlementId = UuidArgument.getUuid(context, "settlement");
        if (legacyGenerationBlocked(source, fillSettlementId)) return 0;
        try {
            var result = service.planShallowRoadFillJob(fillSettlementId,
                    IntegerArgumentType.getInteger(context, "x"), IntegerArgumentType.getInteger(context, "z"),
                    IntegerArgumentType.getInteger(context, "radius"));
            source.sendSuccess(() -> Component.literal(PREFIX + "road fill sitework planned id=" + result.projectId()
                    + " kind=" + result.kind() + " ops=" + result.operationCount()
                    + " required=" + result.requiredMaterials() + " message=" + result.message()), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "road fill plan failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int planBridgeJob(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) return 0;
        try {
            var result = service.planDeepRoadBridgeJob(UuidArgument.getUuid(context, "settlement"),
                    IntegerArgumentType.getInteger(context, "x"), IntegerArgumentType.getInteger(context, "z"),
                    IntegerArgumentType.getInteger(context, "radius"),
                    IntegerArgumentType.getInteger(context, "max_span"));
            source.sendSuccess(() -> Component.literal(PREFIX + "bridge sitework planned id=" + result.projectId()
                    + " kind=" + result.kind() + " ops=" + result.operationCount()
                    + " required=" + result.requiredMaterials() + " message=" + result.message()), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "bridge plan failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int planSmooth(CommandContext<CommandSourceStack> context, int maxAdjust) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) return 0;
        UUID settlement = UuidArgument.getUuid(context, "settlement");
        if (legacyGenerationBlocked(source, settlement)) return 0;
        try {
            var result = service.planTerrainSmoothing(settlement, maxAdjust);
            source.sendSuccess(() -> Component.literal(PREFIX + "sitework planned id=" + result.projectId()
                    + " kind=" + result.kind() + " ops=" + result.operationCount()
                    + " required=" + result.requiredMaterials() + " message=" + result.message()), false);
            if (result.smoothing() != null) {
                var sm = result.smoothing();
                source.sendSuccess(() -> Component.literal("  smoothing adjustedCells=" + sm.adjustedCells()
                        + " cutBlocks=" + sm.cutBlocks() + " fillBlocks=" + sm.fillBlocks()
                        + " deferredUnloaded=" + sm.deferredUnloadedCells()
                        + " preservedWater=" + sm.preservedWaterCells()
                        + " preservedSteep=" + sm.preservedSteepCells()
                        + " preservedProtected=" + sm.preservedProtectedCells()
                        + " estimatedCost=" + sm.estimatedCost()), false);
            }
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "smooth plan failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int planRoadJob(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) return 0;
        UUID settlement = UuidArgument.getUuid(context, "settlement");
        if (legacyGenerationBlocked(source, settlement)) return 0;
        int sx = IntegerArgumentType.getInteger(context, "start_x");
        int sz = IntegerArgumentType.getInteger(context, "start_z");
        int ex = IntegerArgumentType.getInteger(context, "end_x");
        int ez = IntegerArgumentType.getInteger(context, "end_z");
        int radius = IntegerArgumentType.getInteger(context, "radius");
        try {
            var result = service.planRoadRouteJob(settlement, sx, sz, ex, ez, radius);
            source.sendSuccess(() -> Component.literal(PREFIX + "roadjob planned id=" + result.projectId()
                    + " ops=" + result.operationCount() + " required=" + result.requiredMaterials()
                    + " message=" + result.message()), false);
            if (result.road() != null) {
                var r = result.road();
                source.sendSuccess(() -> Component.literal("  road feasible=" + r.feasible()
                        + " length=" + r.lengthSteps() + " maxGradientPercent=" + r.maxGradientPercent()
                        + " maxSlopeDegrees=" + r.maxSlopeDegrees() + " expandedNodes=" + r.expandedNodes()
                        + " rejectedSlopeMoves=" + r.rejectedSlopeMoves() + " fills=" + r.fillCells()
                        + " bridges=" + r.bridgeCells() + " ramps=" + r.rampCells()
                        + " directFeasible=" + r.directRouteFeasible() + " reason=" + r.reason()
                        + " traversal=" + r.traversalReason()), false);
            }
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "roadjob plan failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int planRoadRoute(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) return 0;
        UUID settlementId = UuidArgument.getUuid(context, "settlement");
        if (legacyGenerationBlocked(source, settlementId)) return 0;
        var settlement = service.worldData().get(settlementId).orElse(null);
        if (settlement == null) {
            source.sendFailure(Component.literal(PREFIX + "Unknown settlement: " + settlementId));
            return 0;
        }
        int startX = IntegerArgumentType.getInteger(context, "start_x");
        int startZ = IntegerArgumentType.getInteger(context, "start_z");
        int endX = IntegerArgumentType.getInteger(context, "end_x");
        int endZ = IntegerArgumentType.getInteger(context, "end_z");
        int radius = IntegerArgumentType.getInteger(context, "radius");
        var probe = new com.newfrontiers.territory.ServerRoadTerrainProbe(source.getLevel(), settlement.center().getY());
        var plan = com.newfrontiers.territory.RoadRoutePlanner.plan(probe, startX, startZ, endX, endZ, radius);
        source.sendSuccess(() -> Component.literal(PREFIX + "road route feasible=" + plan.feasible()
                + " start=" + startX + "," + startZ + " end=" + endX + "," + endZ
                + " length=" + plan.lengthSteps() + " maxGradientPercent=" + plan.maxGradientPercent()
                + " maxSlopeDegrees=" + plan.maxSlopeDegrees()
                + " expandedNodes=" + plan.expandedNodes() + " rejectedSlopeMoves=" + plan.rejectedSlopeMoves()
                + " blockedMoves=" + plan.blockedUnloadedOrProtectedMoves()
                + " bridges=" + plan.bridgeCells() + " fills=" + plan.fillCells()
                + " ramps=" + plan.rampCells() + " directFeasible=" + plan.directRouteFeasible()
                + " reason=" + plan.reason()), false);
        for (var rejection : plan.directRejections()) {
            source.sendSuccess(() -> Component.literal("  routeDirectRejection x=" + rejection.x()
                    + " z=" + rejection.z() + " reason=" + rejection.reason()), false);
        }
        int shown = 0;
        for (var step : plan.path()) {
            if (shown++ >= 160) {
                source.sendSuccess(() -> Component.literal("  ...route steps omitted beyond 160"), false);
                break;
            }
            source.sendSuccess(() -> Component.literal("  routeStep x=" + step.x() + " z=" + step.z()
                    + " y=" + step.surfaceY() + " action=" + step.action()
                    + " slopePercent=" + step.slopePercent() + " waterDepth=" + step.waterDepth()
                    + " cost=" + String.format(java.util.Locale.ROOT, "%.2f", step.cumulativeCost())), false);
        }
        return plan.feasible() ? 1 : 0;
    }

    private static int surveySettlementSite(CommandContext<CommandSourceStack> context, int radius, int step) {
        CommandSourceStack source = context.getSource();
        BlockPos anchor = BlockPos.containing(source.getPosition());
        com.newfrontiers.construction.SettlementSiteSurvey.Result result =
                com.newfrontiers.construction.SettlementSiteSurvey.survey(source.getLevel(), anchor, radius, step);
        var selected = result.selected();
        source.sendSuccess(() -> Component.literal(PREFIX + "settlement survey anchor="
                + coord(anchor) + " radius=" + result.radius() + " step=" + result.step()
                + " areaRadius=" + result.areaRadius() + " candidates=" + result.candidatesEvaluated()
                + " accepted=" + result.acceptedCandidates()
                + " selected=" + (selected == null ? "<none>" : coord(new BlockPos(selected.x(), selected.y(), selected.z())))
                + (selected == null ? "" : " selectedBiome=" + selected.biome()
                        + " elevation=" + selected.minGroundY() + ".." + selected.maxGroundY()
                        + " relief=" + selected.relief() + " buildableArea=" + selected.buildableArea()
                        + " waterColumns=" + selected.waterColumns()
                        + " obstacleColumns=" + selected.obstacleColumns()
                        + " roadAccess=" + (selected.roadAccessible() ? "accessible" : "blocked")
                        + " roadMaxRise=" + selected.roadMaxRise()
                        + " roadWaterCrossings=" + selected.roadWaterCrossings())), false);
        for (var candidate : result.candidates()) {
            source.sendSuccess(() -> Component.literal("  candidate index=" + candidate.index()
                    + " pos=" + coord(new BlockPos(candidate.x(), candidate.y(), candidate.z()))
                    + " status=" + (candidate.selected() ? "selected" : candidate.accepted() ? "eligible" : "rejected")
                    + " score=" + (candidate.accepted() ? candidate.score() : -1)
                    + " biome=" + candidate.biome()
                    + " elevation=" + candidate.minGroundY() + ".." + candidate.maxGroundY()
                    + " relief=" + candidate.relief()
                    + " buildableArea=" + candidate.buildableArea()
                    + " waterColumns=" + candidate.waterColumns()
                    + " obstacleColumns=" + candidate.obstacleColumns()
                    + " roadAccess=" + (candidate.roadAccessible() ? "accessible" : "blocked")
                    + " roadMaxRise=" + candidate.roadMaxRise()
                    + " roadWaterCrossings=" + candidate.roadWaterCrossings()
                    + " reasons=" + (candidate.reasons().isEmpty() ? "none"
                            : String.join(";", candidate.reasons()))), false);
        }
        return selected == null ? 0 : 1;
    }

    private static int probeTerrainHeight(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        int x = IntegerArgumentType.getInteger(context, "x");
        int z = IntegerArgumentType.getInteger(context, "z");
        var level = source.getLevel();
        BlockPos probe = new BlockPos(x, BlockPos.containing(source.getPosition()).getY(), z);
        if (!level.isLoaded(probe)) {
            source.sendFailure(Component.literal(PREFIX + "height probe x=" + x + " z=" + z
                    + " loaded=false (chunk not loaded)"));
            return 0;
        }
        int top = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
        int groundY = top;
        boolean found = false;
        for (int y = Math.min(top, level.getMaxBuildHeight() - 1); y >= level.getMinBuildHeight() + 1; y--) {
            var state = level.getBlockState(new BlockPos(x, y, z));
            if (state.isAir() || state.canBeReplaced()
                    || com.newfrontiers.construction.ServerConstructionWorld.isClearableVegetation(state)) {
                continue;
            }
            groundY = y;
            found = true;
            break;
        }
        int finalGroundY = groundY;
        boolean finalFound = found;
        var groundState = level.getBlockState(new BlockPos(x, groundY, z));
        boolean fluid = groundState.liquid() || !groundState.getFluidState().isEmpty();
        String biome = level.getBiome(new BlockPos(x, groundY, z)).unwrapKey()
                .map(key -> key.location().toString()).orElse("unknown");
        source.sendSuccess(() -> Component.literal(PREFIX + "height probe x=" + x + " z=" + z
                + " loaded=true found=" + finalFound + " groundY=" + finalGroundY
                + " originY=" + (finalGroundY + 1) + " fluid=" + fluid + " biome=" + biome), false);
        return found ? 1 : 0;
    }

    private static String coord(BlockPos pos) {
        return pos.getX() + "," + pos.getY() + "," + pos.getZ();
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
        sendDetail(source, "maxStage", definition.maxStage() == null ? "<none>" : definition.maxStage().id());
        sendDetail(source, "priority", Integer.toString(definition.priority()));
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
        sendDetail(source, "supplyMode", project.multiSourceSupply()
                ? "bounded multi-source reservation" : "legacy single-container");
        sendDetail(source, "progress", project.blockIndex() + " block operation(s)");
        int adaptationCleared = (int) project.adaptationOperations().stream()
                .filter(com.newfrontiers.construction.AdaptationOperation::isClear).count();
        sendDetail(source, "adaptationOps", Integer.toString(project.adaptationOperations().size()));
        sendDetail(source, "foundationOps",
                Integer.toString(project.adaptationOperations().size() - adaptationCleared));
        sendDetail(source, "clearOps", Integer.toString(adaptationCleared));
        sendDetail(source, "required", project.requiredMaterials().toString());
        sendDetail(source, "consumed", project.consumedMaterials().toString());
        sendDetail(source, "reserved", com.newfrontiers.construction.MaterialSupply
                .collectReserved(project).toString());
        sendDetail(source, "reservationEntries", Integer.toString(project.reservations().size()));
        if (project.multiSourceSupply()) {
            com.newfrontiers.construction.MaterialSupply.SupplyStatus supply = service.supplyDiagnostics(project);
            sendDetail(source, "reservationStatus", supply.reservationState());
            sendDetail(source, "supplySources", supply.sources().stream()
                    .map(BlockPos::toShortString).toList().toString());
            sendDetail(source, "available", supply.available().toString());
            sendDetail(source, "missing", supply.missing().isEmpty() ? "{}" : supply.missing().toString());
        }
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

    private static int advanceConstructionBlocks(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        int blocks = IntegerArgumentType.getInteger(context, "blocks");
        service.processOnce(1, blocks);
        source.sendSuccess(() -> Component.literal(PREFIX + "advanced one project by up to "
                + blocks + " block operation(s)"), false);
        return 1;
    }

    private static int advanceConstructionAll(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        int projects = IntegerArgumentType.getInteger(context, "projects");
        int blocks = IntegerArgumentType.getInteger(context, "blocks");
        service.processOnce(projects, blocks);
        source.sendSuccess(() -> Component.literal(PREFIX + "advanced up to " + projects
                + " project(s) by up to " + blocks + " block operation(s) each"), false);
        return 1;
    }

    private static int planAtBuilding(CommandContext<CommandSourceStack> context) {
        return planAtBuildingInternal(context, 0);
    }

    private static int planAtBuildingRotated(CommandContext<CommandSourceStack> context) {
        return planAtBuildingInternal(context, IntegerArgumentType.getInteger(context, "rotation"));
    }

    private static int planAtBuildingInternal(CommandContext<CommandSourceStack> context, int rotation) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID settlement = UuidArgument.getUuid(context, "settlement");
        ResourceLocation building = ResourceLocationArgument.getId(context, "building");
        BlockPos origin = new BlockPos(IntegerArgumentType.getInteger(context, "x"),
                IntegerArgumentType.getInteger(context, "y"),
                IntegerArgumentType.getInteger(context, "z"));
        try {
            ConstructionProject project = service.planAtRotated(settlement, building, origin, null, rotation);
            source.sendSuccess(() -> Component.literal(PREFIX + "planned " + building + " [" + project.id()
                    + "] origin=" + origin.toShortString() + " rotation=" + project.rotation()
                    + " status=" + project.status() + " message=" + project.message()), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "planat failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int warehouseStatus(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID settlement = UuidArgument.getUuid(context, "settlement");
        var d = service.warehouseDiagnostics(settlement);
        source.sendSuccess(() -> Component.literal(PREFIX + "warehouse settlement=" + settlement
                + " present=" + d.present() + " recordCount=" + d.recordCount()
                + " invariant=" + d.invariant() + " invariantOk=" + d.invariantOk()
                + " status=" + d.status() + " building=" + d.buildingId()
                + " instance=" + d.buildingInstanceId() + " origin=" + d.origin()
                + " containers=" + d.containerCount() + " loaded=" + d.loadedContainers()
                + " accessible=" + d.accessibleContainers() + " slots=" + d.totalSlots()
                + " unavailable=" + d.unavailableContainers()
                + " message=" + d.message()), false);
        return d.present() ? 1 : 0;
    }

    private static int warehouseRelocate(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID settlement = UuidArgument.getUuid(context, "settlement");
        UUID building = UuidArgument.getUuid(context, "building");
        try {
            var warehouse = service.relocateWarehouse(settlement, building);
            source.sendSuccess(() -> Component.literal(PREFIX + "warehouse relocated settlement=" + settlement
                    + " status=" + warehouse.status() + " origin=" + warehouse.origin()
                    + " containers=" + warehouse.containers().size()
                    + " instance=" + warehouse.buildingInstanceId()), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "warehouse relocate failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int warehouseRelocateTo(CommandContext<CommandSourceStack> context) {
        return warehouseRelocateToInternal(context, 0);
    }

    private static int warehouseRelocateToRotated(CommandContext<CommandSourceStack> context) {
        return warehouseRelocateToInternal(context, IntegerArgumentType.getInteger(context, "rotation"));
    }

    private static int warehouseRelocateToInternal(CommandContext<CommandSourceStack> context, int rotation) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID settlement = UuidArgument.getUuid(context, "settlement");
        ResourceLocation building = ResourceLocationArgument.getId(context, "building");
        BlockPos origin = new BlockPos(IntegerArgumentType.getInteger(context, "x"),
                IntegerArgumentType.getInteger(context, "y"),
                IntegerArgumentType.getInteger(context, "z"));
        try {
            var warehouse = service.relocateWarehouseTo(settlement, building, origin, rotation);
            source.sendSuccess(() -> Component.literal(PREFIX + "warehouse relocated settlement=" + settlement
                    + " status=" + warehouse.status() + " building=" + warehouse.buildingId()
                    + " origin=" + warehouse.origin() + " rotation=" + rotation
                    + " containers=" + warehouse.containers().size()), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "warehouse relocateto failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int constructionCap(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID settlement = UuidArgument.getUuid(context, "settlement");
        source.sendSuccess(() -> Component.literal(PREFIX + "cap "
                + service.buildingCapDiagnostics(settlement)), false);
        return 1;
    }

    private static int planRoad(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID settlement = UuidArgument.getUuid(context, "settlement");
        if (legacyGenerationBlocked(source, settlement)) return 0;
        ResourceLocation road = ResourceLocationArgument.getId(context, "road");
        String axis = StringArgumentType.getString(context, "axis");
        int halfTiles = IntegerArgumentType.getInteger(context, "half_tiles");
        try {
            var result = service.planRoad(settlement, road, axis, halfTiles);
            source.sendSuccess(() -> Component.literal(PREFIX + "road plan settlement=" + settlement
                    + " axis=" + result.axis() + " straight=" + result.straightId()
                    + " cross=" + result.crossId() + " planned=" + result.planned().size()
                    + " skipped=" + result.skipped().size()), false);
            for (var tile : result.planned()) {
                source.sendSuccess(() -> Component.literal("  roadtile definition=" + tile.definitionId()
                        + " origin=" + coord(tile.actualOrigin())
                        + " requested=" + coord(tile.requestedOrigin())
                        + " rotation=" + tile.rotation()
                        + " project=" + tile.projectId()
                        + " status=" + tile.status()
                        + " adaptationOps=" + tile.adaptationOps()
                        + " foundation=" + tile.foundationBlocks()
                        + " cleared=" + tile.clearedBlocks()
                        + " message=" + tile.message()), false);
            }
            for (var tile : result.skipped()) {
                source.sendSuccess(() -> Component.literal("  roadskip definition=" + tile.definitionId()
                        + " requested=" + coord(tile.requestedOrigin())
                        + " rotation=" + tile.rotation()
                        + " reason=" + tile.message()), false);
            }
            return result.planned().size();
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "road plan failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int planRoadLine(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID settlement = UuidArgument.getUuid(context, "settlement");
        if (legacyGenerationBlocked(source, settlement)) return 0;
        ResourceLocation road = ResourceLocationArgument.getId(context, "road");
        String axis = StringArgumentType.getString(context, "axis");
        int from = IntegerArgumentType.getInteger(context, "from_tile");
        int to = IntegerArgumentType.getInteger(context, "to_tile");
        int offsetX = IntegerArgumentType.getInteger(context, "offset_x");
        int offsetZ = IntegerArgumentType.getInteger(context, "offset_z");
        try {
            var result = service.planRoadRange(settlement, road, axis, from, to, offsetX, offsetZ);
            source.sendSuccess(() -> Component.literal(PREFIX + "road plan settlement=" + settlement
                    + " axis=" + result.axis() + " straight=" + result.straightId()
                    + " cross=" + result.crossId() + " planned=" + result.planned().size()
                    + " skipped=" + result.skipped().size()), false);
            for (var tile : result.planned()) {
                source.sendSuccess(() -> Component.literal("  roadtile definition=" + tile.definitionId()
                        + " origin=" + coord(tile.actualOrigin())
                        + " requested=" + coord(tile.requestedOrigin())
                        + " rotation=" + tile.rotation()
                        + " project=" + tile.projectId()
                        + " status=" + tile.status()
                        + " adaptationOps=" + tile.adaptationOps()
                        + " foundation=" + tile.foundationBlocks()
                        + " cleared=" + tile.clearedBlocks()
                        + " message=" + tile.message()), false);
            }
            for (var tile : result.skipped()) {
                source.sendSuccess(() -> Component.literal("  roadskip definition=" + tile.definitionId()
                        + " requested=" + coord(tile.requestedOrigin())
                        + " rotation=" + tile.rotation()
                        + " reason=" + tile.message()), false);
            }
            return result.planned().size();
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "road plan failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int perimeterPlan(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID settlement = UuidArgument.getUuid(context, "settlement");
        if (legacyGenerationBlocked(source, settlement)) return 0;
        String family = StringArgumentType.getString(context, "family");
        try {
            var plan = service.planPerimeter(settlement, family);
            source.sendSuccess(() -> Component.literal(PREFIX + "perimeter plan settlement=" + settlement
                    + " family=" + family + " margin=" + plan.margin() + " footprints=" + plan.footprints().size()
                    + " segments=" + plan.segments().size() + " planned=" + plan.plannedCount()
                    + " deferred=" + plan.deferredCount()
                    + " layouts=" + plan.layoutCounts()), false);
            for (var segment : plan.segments()) {
                source.sendSuccess(() -> Component.literal("  perimeter segment definition="
                        + segment.definitionPath() + " origin=" + segment.origin().toShortString()
                        + " rotation=" + segment.rotation() + " status=" + segment.status()
                        + " distance=" + segment.distanceToFootprint() + " reason=" + segment.reason()), false);
            }
            return (int) plan.plannedCount();
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "perimeter plan failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int perimeterList(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID settlement = UuidArgument.getUuid(context, "settlement");
        var segments = service.perimeterSegments(settlement);
        source.sendSuccess(() -> Component.literal(PREFIX + "perimeter segments settlement=" + settlement
                + " count=" + segments.size()), false);
        for (var segment : segments) {
            source.sendSuccess(() -> Component.literal("  segment id=" + segment.id() + " definition="
                    + segment.definitionId() + " origin=" + segment.origin().toShortString()
                    + " rotation=" + segment.rotation() + " status=" + segment.status()
                    + " message=" + segment.message()), false);
        }
        return segments.size();
    }

    private static int removeBuildingRecord(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ConstructionService service = constructionServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "building");
        try {
            var removed = service.removeBuilding(id);
            source.sendSuccess(() -> Component.literal(PREFIX + "removed building record id=" + id
                    + " building=" + removed.buildingId() + " settlement=" + removed.settlementId()), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "remove failed: " + e.getMessage()));
            return 0;
        }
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
        sendDetail(source, "rotation", (farm.rotation() * 90) + "deg");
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

    private static int listReputation(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        DiplomacyService service = diplomacyServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        List<ReputationService.ReputationView> views = service.reputation().snapshot();
        source.sendSuccess(() -> Component.literal(PREFIX + "Directional reputation ("
                + views.size() + " pairs):"), false);
        for (ReputationService.ReputationView view : views) {
            source.sendSuccess(() -> Component.literal(" - " + view.from() + " -> " + view.to()
                    + " = " + view.value() + " (" + ReputationScale.category(view.value())
                    + (view.stored() ? ", stored" : ", default") + ")"), false);
        }
        return views.size();
    }

    private static int inspectReputation(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        DiplomacyService service = diplomacyServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        ResourceLocation from = ResourceLocationArgument.getId(context, "from");
        ResourceLocation to = ResourceLocationArgument.getId(context, "to");
        int value = service.reputation().reputation(from, to);
        source.sendSuccess(() -> Component.literal(PREFIX + "Reputation " + from + " -> " + to), false);
        sendDetail(source, "value", Integer.toString(value));
        sendDetail(source, "category", ReputationScale.category(value).toString());
        sendDetail(source, "stored", Boolean.toString(service.reputation().isStored(from, to)));
        return 1;
    }

    private static int setReputation(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        DiplomacyService service = diplomacyServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        ResourceLocation from = ResourceLocationArgument.getId(context, "from");
        ResourceLocation to = ResourceLocationArgument.getId(context, "to");
        int value = IntegerArgumentType.getInteger(context, "value");
        try {
            ReputationService.Change change = service.reputation().set(from, to, value);
            source.sendSuccess(() -> Component.literal(PREFIX + "Reputation " + from + " -> " + to
                    + " set from " + change.oldValue() + " to " + change.newValue())
                    .withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int adjustReputation(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        DiplomacyService service = diplomacyServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        ResourceLocation from = ResourceLocationArgument.getId(context, "from");
        ResourceLocation to = ResourceLocationArgument.getId(context, "to");
        int delta = IntegerArgumentType.getInteger(context, "delta");
        try {
            ReputationService.Change change = service.reputation().adjust(from, to, delta);
            source.sendSuccess(() -> Component.literal(PREFIX + "Reputation " + from + " -> " + to
                    + " changed from " + change.oldValue() + " to " + change.newValue()
                    + " (applied " + change.appliedDelta() + ")").withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int listAgreements(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        DiplomacyService service = diplomacyServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        List<DiplomaticAgreement> agreements = service.agreements().agreements();
        source.sendSuccess(() -> Component.literal(PREFIX + "Agreements (" + agreements.size() + "):"), false);
        for (DiplomaticAgreement agreement : agreements) {
            source.sendSuccess(() -> Component.literal(" - [" + agreement.id() + "] "
                    + agreement.type() + " " + agreement.status() + " " + agreement.participants()
                    + (agreement.expiresTick() > 0 ? " expires=" + agreement.expiresTick() : "")), false);
        }
        return agreements.size();
    }

    private static int inspectAgreement(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        DiplomacyService service = diplomacyServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        DiplomaticAgreement agreement = service.agreements().agreement(id).orElse(null);
        if (agreement == null) {
            source.sendFailure(Component.literal(PREFIX + "Unknown agreement: " + id));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(PREFIX + "Agreement " + agreement.id()), false);
        sendDetail(source, "type", agreement.type().toString());
        sendDetail(source, "status", agreement.status().toString());
        sendDetail(source, "participants", agreement.participants().toString());
        sendDetail(source, "proposedTick", Long.toString(agreement.proposedTick()));
        sendDetail(source, "activatedTick", Long.toString(agreement.activatedTick()));
        sendDetail(source, "expiresTick", Long.toString(agreement.expiresTick()));
        sendDetail(source, "terminatedTick", Long.toString(agreement.terminatedTick()));
        sendDetail(source, "allowed", agreement.terms().allowedList().toString());
        sendDetail(source, "denied", agreement.terms().deniedList().toString());
        sendDetail(source, "openToNewMembers", Boolean.toString(agreement.terms().openToNewMembers()));
        sendDetail(source, "note", agreement.note());
        return 1;
    }

    private static int proposeTrade(CommandContext<CommandSourceStack> context) {
        return proposeTradeInternal(context, 0L);
    }

    private static int proposeTradeHours(CommandContext<CommandSourceStack> context) {
        long hours = IntegerArgumentType.getInteger(context, "hours");
        return proposeTradeInternal(context, hours * 72_000L);
    }

    private static int proposeTradeInternal(CommandContext<CommandSourceStack> context, long durationTicks) {
        CommandSourceStack source = context.getSource();
        DiplomacyService service = diplomacyServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        ResourceLocation a = ResourceLocationArgument.getId(context, "a");
        ResourceLocation b = ResourceLocationArgument.getId(context, "b");
        long expires = durationTicks <= 0 ? 0L : service.now() + durationTicks;
        try {
            DiplomaticAgreement agreement = service.agreements().proposeTrade(a, b,
                    AgreementTerms.tradeAll(), expires);
            source.sendSuccess(() -> Component.literal(PREFIX + "Proposed trade treaty ["
                    + agreement.id() + "] " + agreement.status()).withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "Proposal failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int proposeAlliance(CommandContext<CommandSourceStack> context) {
        return proposeAllianceInternal(context, false);
    }

    private static int proposeAllianceOpen(CommandContext<CommandSourceStack> context) {
        return proposeAllianceInternal(context, BoolArgumentType.getBool(context, "open"));
    }

    private static int proposeAllianceInternal(CommandContext<CommandSourceStack> context, boolean open) {
        CommandSourceStack source = context.getSource();
        DiplomacyService service = diplomacyServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        ResourceLocation a = ResourceLocationArgument.getId(context, "a");
        ResourceLocation b = ResourceLocationArgument.getId(context, "b");
        try {
            DiplomaticAgreement agreement = service.alliances().propose(Set.of(a, b), open, 0L);
            source.sendSuccess(() -> Component.literal(PREFIX + "Proposed alliance ["
                    + agreement.id() + "] " + agreement.status()).withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "Proposal failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int acceptAgreement(CommandContext<CommandSourceStack> context) {
        return changeAgreement(context, "accept");
    }

    private static int rejectAgreement(CommandContext<CommandSourceStack> context) {
        return changeAgreement(context, "reject");
    }

    private static int terminateAgreement(CommandContext<CommandSourceStack> context) {
        return changeAgreement(context, "terminate");
    }

    private static int changeAgreement(CommandContext<CommandSourceStack> context, String action) {
        CommandSourceStack source = context.getSource();
        DiplomacyService service = diplomacyServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        try {
            DiplomaticAgreement agreement = switch (action) {
                case "accept" -> service.agreements().accept(id);
                case "reject" -> service.agreements().reject(id, "rejected by command");
                case "terminate" -> service.agreements().terminate(id, "terminated by command");
                default -> throw new SettlementDataException("unknown action " + action);
            };
            source.sendSuccess(() -> Component.literal(PREFIX + "Agreement " + id + " -> "
                    + agreement.status()).withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int inspectTrade(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        DiplomacyService service = diplomacyServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        ResourceLocation a = ResourceLocationArgument.getId(context, "a");
        ResourceLocation b = ResourceLocationArgument.getId(context, "b");
        Optional<DiplomaticAgreement> treaty = service.agreements().activeTradeBetween(a, b);
        source.sendSuccess(() -> Component.literal(PREFIX + "Trade treaty " + a + " <-> " + b
                + ": " + (treaty.isPresent() ? "ACTIVE" : "NONE")), false);
        treaty.ifPresent(agreement -> {
            sendDetail(source, "id", agreement.id().toString());
            sendDetail(source, "allowed", agreement.terms().allowedList().toString());
            sendDetail(source, "denied", agreement.terms().deniedList().toString());
            sendDetail(source, "expiresTick", Long.toString(agreement.expiresTick()));
        });
        return treaty.isPresent() ? 1 : 0;
    }

    private static int checkTradeResource(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        DiplomacyService service = diplomacyServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        ResourceLocation a = ResourceLocationArgument.getId(context, "a");
        ResourceLocation b = ResourceLocationArgument.getId(context, "b");
        ResourceLocation item = ResourceLocationArgument.getId(context, "item");
        ItemResource resource = ItemResource.of(item);
        boolean allowed = service.agreements().tradeAllows(a, b, resource);
        source.sendSuccess(() -> Component.literal(PREFIX + "Trade " + resource + " " + a + " <-> " + b
                + ": " + (allowed ? "PERMITTED" : "NOT PERMITTED"))
                .withStyle(allowed ? ChatFormatting.GREEN : ChatFormatting.RED), false);
        return allowed ? 1 : 0;
    }

    private static int listConflicts(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        DiplomacyService service = diplomacyServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        List<DiplomaticConflict> conflicts = service.conflicts().conflicts();
        source.sendSuccess(() -> Component.literal(PREFIX + "Diplomatic conflicts (" + conflicts.size() + "):"), false);
        for (DiplomaticConflict conflict : conflicts) {
            source.sendSuccess(() -> Component.literal(" - [" + conflict.id() + "] "
                    + conflict.type() + " " + conflict.status() + " initiator=" + conflict.initiator()
                    + " participants=" + conflict.participants()), false);
        }
        return conflicts.size();
    }

    private static int inspectConflict(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        DiplomacyService service = diplomacyServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        DiplomaticConflict conflict = service.conflicts().conflict(id).orElse(null);
        if (conflict == null) {
            source.sendFailure(Component.literal(PREFIX + "Unknown conflict: " + id));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(PREFIX + "Conflict " + conflict.id()), false);
        sendDetail(source, "type", conflict.type().toString());
        sendDetail(source, "status", conflict.status().toString());
        sendDetail(source, "initiator", conflict.initiator().toString());
        sendDetail(source, "participants", conflict.participants().toString());
        sendDetail(source, "createdTick", Long.toString(conflict.createdTick()));
        sendDetail(source, "startedTick", Long.toString(conflict.startedTick()));
        sendDetail(source, "endedTick", Long.toString(conflict.endedTick()));
        sendDetail(source, "note", conflict.note());
        return 1;
    }

    private static int createConflict(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        DiplomacyService service = diplomacyServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        String typeName = StringArgumentType.getString(context, "type");
        ConflictType type;
        try {
            type = ConflictType.valueOf(typeName.toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal(PREFIX + "Unknown conflict type: " + typeName));
            return 0;
        }
        ResourceLocation initiator = ResourceLocationArgument.getId(context, "initiator");
        ResourceLocation other = ResourceLocationArgument.getId(context, "other");
        try {
            DiplomaticConflict conflict = service.conflicts().create(type, initiator,
                    Set.of(initiator, other), "created by command");
            source.sendSuccess(() -> Component.literal(PREFIX + "Created conflict ["
                    + conflict.id() + "] " + conflict.status()).withStyle(ChatFormatting.YELLOW), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "Conflict create failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int activateConflict(CommandContext<CommandSourceStack> context) {
        return changeConflict(context, "activate");
    }

    private static int ceasefireConflict(CommandContext<CommandSourceStack> context) {
        return changeConflict(context, "ceasefire");
    }

    private static int resolveConflict(CommandContext<CommandSourceStack> context) {
        return changeConflict(context, "resolve");
    }

    private static int terminateConflict(CommandContext<CommandSourceStack> context) {
        return changeConflict(context, "terminate");
    }

    private static int changeConflict(CommandContext<CommandSourceStack> context, String action) {
        CommandSourceStack source = context.getSource();
        DiplomacyService service = diplomacyServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        try {
            DiplomaticConflict conflict = switch (action) {
                case "activate" -> service.conflicts().activate(id);
                case "ceasefire" -> service.conflicts().ceasefire(id, "ceasefire by command");
                case "resolve" -> service.conflicts().resolve(id, "resolved by command");
                case "terminate" -> service.conflicts().terminate(id, "terminated by command");
                default -> throw new SettlementDataException("unknown action " + action);
            };
            source.sendSuccess(() -> Component.literal(PREFIX + "Conflict " + id + " -> "
                    + conflict.status()).withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int listAlliances(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        DiplomacyService service = diplomacyServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        List<DiplomaticAgreement> alliances = service.alliances().alliances();
        source.sendSuccess(() -> Component.literal(PREFIX + "Alliances (" + alliances.size() + "):"), false);
        for (DiplomaticAgreement alliance : alliances) {
            source.sendSuccess(() -> Component.literal(" - [" + alliance.id() + "] "
                    + alliance.participants() + " open=" + alliance.terms().openToNewMembers()), false);
        }
        return alliances.size();
    }

    private static int inspectAlliance(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        DiplomacyService service = diplomacyServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        DiplomaticAgreement alliance = service.alliances().alliance(id).orElse(null);
        if (alliance == null) {
            source.sendFailure(Component.literal(PREFIX + "Unknown alliance: " + id));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(PREFIX + "Alliance " + alliance.id()
                + " status=" + alliance.status()), false);
        sendDetail(source, "participants", alliance.participants().toString());
        sendDetail(source, "openToNewMembers", Boolean.toString(alliance.terms().openToNewMembers()));
        sendDetail(source, "activatedTick", Long.toString(alliance.activatedTick()));
        return 1;
    }

    private static int joinAlliance(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        DiplomacyService service = diplomacyServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        ResourceLocation bloc = ResourceLocationArgument.getId(context, "bloc");
        try {
            DiplomaticAgreement updated = service.alliances().join(id, bloc, "joined by command");
            source.sendSuccess(() -> Component.literal(PREFIX + "Alliance " + id + " members "
                    + updated.participants()).withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int leaveAlliance(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        DiplomacyService service = diplomacyServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        ResourceLocation bloc = ResourceLocationArgument.getId(context, "bloc");
        try {
            DiplomaticAgreement updated = service.alliances().leave(id, bloc, "left by command");
            source.sendSuccess(() -> Component.literal(PREFIX + "Alliance " + id + " -> "
                    + updated.status() + " " + updated.participants()).withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int dissolveAlliance(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        DiplomacyService service = diplomacyServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        try {
            DiplomaticAgreement dissolved = service.alliances().dissolve(id, "dissolved by command");
            source.sendSuccess(() -> Component.literal(PREFIX + "Alliance " + id + " -> "
                    + dissolved.status()).withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int listHistory(CommandContext<CommandSourceStack> context) {
        return listHistoryInternal(context, 20);
    }

    private static int listHistoryLimit(CommandContext<CommandSourceStack> context) {
        return listHistoryInternal(context, IntegerArgumentType.getInteger(context, "limit"));
    }

    private static int listHistoryInternal(CommandContext<CommandSourceStack> context, int limit) {
        CommandSourceStack source = context.getSource();
        DiplomacyService service = diplomacyServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        List<DiplomaticEvent> events = service.history().recent(limit);
        source.sendSuccess(() -> Component.literal(PREFIX + "Diplomatic history (" + events.size()
                + " of max 512):"), false);
        for (DiplomaticEvent event : events) {
            source.sendSuccess(() -> Component.literal(" - tick " + event.tick() + " " + event.type()
                    + " " + event.subjectId() + " " + event.before() + " -> " + event.after()
                    + (event.detail().isBlank() ? "" : " | " + event.detail())), false);
        }
        return events.size();
    }

    private static int createWaypoint(CommandContext<CommandSourceStack> context) {
        return createWaypointInternal(context, false);
    }

    private static int createWaypointForSettlement(CommandContext<CommandSourceStack> context) {
        return createWaypointInternal(context, true);
    }

    private static int createWaypointInternal(CommandContext<CommandSourceStack> context,
            boolean withSettlement) {
        CommandSourceStack source = context.getSource();
        WaypointService service = waypointServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        String name = StringArgumentType.getString(context, "name");
        WaypointCategory category;
        try {
            category = WaypointCategory.parse(StringArgumentType.getString(context, "category"));
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
        UUID settlementId = withSettlement ? UuidArgument.getUuid(context, "settlement") : null;
        try {
            Waypoint waypoint = service.create(name, source.getLevel().dimension(),
                    BlockPos.containing(source.getPosition()), settlementId, category,
                    source.getServer().getTickCount());
            source.sendSuccess(() -> Component.literal(PREFIX + "Created waypoint '" + waypoint.name()
                            + "' [" + waypoint.id() + "] category=" + waypoint.category().id()
                            + " at " + waypoint.dimension().location() + " "
                            + waypoint.position().toShortString()
                            + (waypoint.settlementId() == null ? ""
                                    : " settlement=" + waypoint.settlementId()))
                    .withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException | IllegalArgumentException e) {
            source.sendFailure(Component.literal(PREFIX + "Waypoint create failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int listWaypoints(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        WaypointService service = waypointServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        List<Waypoint> waypoints = service.list();
        source.sendSuccess(() -> Component.literal(PREFIX + "Waypoints (" + waypoints.size() + "):"), false);
        if (waypoints.isEmpty()) {
            source.sendSuccess(() -> Component.literal("  <none>"), false);
        }
        for (Waypoint waypoint : waypoints) {
            source.sendSuccess(() -> Component.literal(" - [" + waypoint.id() + "] " + waypoint.name()
                    + " " + waypoint.category().id() + (waypoint.enabled() ? "" : " DISABLED")
                    + " " + waypoint.dimension().location() + " "
                    + waypoint.position().toShortString()
                    + (waypoint.settlementId() == null ? "" : " settlement=" + waypoint.settlementId())), false);
        }
        return waypoints.size();
    }

    private static int inspectWaypoint(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        WaypointService service = waypointServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        Waypoint waypoint = service.get(id).orElse(null);
        if (waypoint == null) {
            source.sendFailure(Component.literal(PREFIX + "No waypoint with id " + id));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(PREFIX + "Waypoint '" + waypoint.name() + "'"), false);
        sendDetail(source, "id", waypoint.id().toString());
        sendDetail(source, "category", waypoint.category().id());
        sendDetail(source, "dimension", waypoint.dimension().location().toString());
        sendDetail(source, "position", waypoint.position().getX() + ", " + waypoint.position().getY()
                + ", " + waypoint.position().getZ());
        sendDetail(source, "settlement", waypoint.settlementId() == null ? "<none>"
                : waypoint.settlementId().toString());
        sendDetail(source, "enabled", Boolean.toString(waypoint.enabled()));
        sendDetail(source, "createdTick", Long.toString(waypoint.createdTick()));
        sendDetail(source, "modifiedTick", Long.toString(waypoint.modifiedTick()));
        sendDetail(source, "connections", Integer.toString(service.connectionCount(id)));
        sendDetail(source, "logisticsRequests", Integer.toString(service.requestCount(id)));
        return 1;
    }

    private static int updateWaypoint(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        WaypointService service = waypointServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        Waypoint existing = service.get(id).orElse(null);
        if (existing == null) {
            source.sendFailure(Component.literal(PREFIX + "No waypoint with id " + id));
            return 0;
        }
        WaypointCategory category;
        try {
            category = WaypointCategory.parse(StringArgumentType.getString(context, "category"));
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
        String name = StringArgumentType.getString(context, "name");
        try {
            Waypoint updated = service.update(id, name, category, existing.settlementId(),
                    existing.note(), source.getServer().getTickCount());
            source.sendSuccess(() -> Component.literal(PREFIX + "Updated waypoint " + id + " -> '"
                    + updated.name() + "' category=" + updated.category().id())
                    .withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException | IllegalArgumentException e) {
            source.sendFailure(Component.literal(PREFIX + "Waypoint update failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int enableWaypoint(CommandContext<CommandSourceStack> context) {
        return setWaypointEnabled(context, true);
    }

    private static int disableWaypoint(CommandContext<CommandSourceStack> context) {
        return setWaypointEnabled(context, false);
    }

    private static int setWaypointEnabled(CommandContext<CommandSourceStack> context, boolean enabled) {
        CommandSourceStack source = context.getSource();
        WaypointService service = waypointServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        try {
            Waypoint updated = service.setEnabled(id, enabled, source.getServer().getTickCount());
            source.sendSuccess(() -> Component.literal(PREFIX + "Waypoint " + id + " -> "
                    + (updated.enabled() ? "ENABLED" : "DISABLED")).withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int removeWaypoint(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        WaypointService service = waypointServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        try {
            Waypoint removed = service.remove(id);
            source.sendSuccess(() -> Component.literal(PREFIX + "Removed waypoint '" + removed.name()
                    + "' [" + removed.id() + "]").withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int connectNetworkDirected(CommandContext<CommandSourceStack> context) {
        return connectNetworkInternal(context, false);
    }

    private static int connectNetworkBidirectional(CommandContext<CommandSourceStack> context) {
        return connectNetworkInternal(context, true);
    }

    private static int connectNetworkInternal(CommandContext<CommandSourceStack> context,
            boolean bidirectional) {
        CommandSourceStack source = context.getSource();
        NetworkService service = networkServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID sourceId = UuidArgument.getUuid(context, "source");
        UUID destinationId = UuidArgument.getUuid(context, "destination");
        ResourceLocation mode = ResourceLocationArgument.getId(context, "mode");
        double cost = DoubleArgumentType.getDouble(context, "cost");
        try {
            NetworkConnection connection = service.connect(sourceId, destinationId, mode, cost, 0, 0L,
                    bidirectional, "", source.getServer().getTickCount());
            source.sendSuccess(() -> Component.literal(PREFIX + "Connected " + sourceId + " -> "
                            + destinationId + " mode=" + mode + " cost=" + cost
                            + (bidirectional ? " bidirectional" : " directed")
                            + " [" + connection.id() + "]").withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException | IllegalArgumentException e) {
            source.sendFailure(Component.literal(PREFIX + "Connection failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int disconnectNetwork(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        NetworkService service = networkServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        try {
            NetworkConnection removed = service.disconnect(id);
            source.sendSuccess(() -> Component.literal(PREFIX + "Disconnected " + removed.source()
                    + " -> " + removed.destination() + " [" + removed.id() + "]")
                    .withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int listNetwork(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        NetworkService service = networkServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        List<NetworkConnection> connections = service.list();
        source.sendSuccess(() -> Component.literal(PREFIX + "Network connections (" + connections.size() + "):"),
                false);
        if (connections.isEmpty()) {
            source.sendSuccess(() -> Component.literal("  <none>"), false);
        }
        for (NetworkConnection connection : connections) {
            source.sendSuccess(() -> Component.literal(" - [" + connection.id() + "] "
                    + connection.source() + (connection.bidirectional() ? " <-> " : " -> ")
                    + connection.destination() + " mode=" + connection.mode() + " cost=" + connection.cost()
                    + (connection.enabled() ? "" : " DISABLED")), false);
        }
        return connections.size();
    }

    private static int inspectNetwork(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        NetworkService service = networkServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        NetworkConnection connection = service.get(id).orElse(null);
        if (connection == null) {
            source.sendFailure(Component.literal(PREFIX + "No network connection with id " + id));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(PREFIX + "Network connection " + connection.id()), false);
        sendDetail(source, "source", connection.source().toString());
        sendDetail(source, "destination", connection.destination().toString());
        sendDetail(source, "direction", connection.bidirectional() ? "bidirectional" : "directed");
        sendDetail(source, "mode", connection.mode().toString());
        sendDetail(source, "enabled", Boolean.toString(connection.enabled()));
        sendDetail(source, "cost", Double.toString(connection.cost()));
        sendDetail(source, "capacity", connection.capacity() == 0 ? "unspecified"
                : Integer.toString(connection.capacity()));
        sendDetail(source, "travelTimeTicks", connection.travelTimeTicks() == 0 ? "unknown"
                : Long.toString(connection.travelTimeTicks()));
        sendDetail(source, "restrictions", connection.restrictions().isBlank() ? "<none>"
                : connection.restrictions());
        return 1;
    }

    private static int enableNetwork(CommandContext<CommandSourceStack> context) {
        return setNetworkEnabled(context, true);
    }

    private static int disableNetwork(CommandContext<CommandSourceStack> context) {
        return setNetworkEnabled(context, false);
    }

    private static int setNetworkEnabled(CommandContext<CommandSourceStack> context, boolean enabled) {
        CommandSourceStack source = context.getSource();
        NetworkService service = networkServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        try {
            NetworkConnection updated = service.setEnabled(id, enabled);
            source.sendSuccess(() -> Component.literal(PREFIX + "Network connection " + id + " -> "
                    + (updated.enabled() ? "ENABLED" : "DISABLED")).withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int routeFindAll(CommandContext<CommandSourceStack> context) {
        return routeInternal(context, false, false);
    }

    private static int routeFindMode(CommandContext<CommandSourceStack> context) {
        return routeInternal(context, false, true);
    }

    private static int routeInspectAll(CommandContext<CommandSourceStack> context) {
        return routeInternal(context, true, false);
    }

    private static int routeInspectMode(CommandContext<CommandSourceStack> context) {
        return routeInternal(context, true, true);
    }

    private static int routeInternal(CommandContext<CommandSourceStack> context, boolean detailed,
            boolean filteredByMode) {
        CommandSourceStack source = context.getSource();
        RouteService service = routeServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID sourceId = UuidArgument.getUuid(context, "source");
        UUID destinationId = UuidArgument.getUuid(context, "destination");
        RouteOptions options = filteredByMode
                ? RouteOptions.singleMode(ResourceLocationArgument.getId(context, "mode"))
                : RouteOptions.all();
        RoutePlan plan = service.plan(sourceId, destinationId, options);
        source.sendSuccess(() -> Component.literal(PREFIX + "Route " + sourceId + " -> " + destinationId
                + ": " + plan.status() + (plan.isFound() ? " cost=" + plan.totalCost()
                        + " hops=" + plan.hops() : "")), false);
        if (!plan.isFound()) {
            sendDetail(source, "detail", plan.detail());
            return 0;
        }
        if (plan.estimatedTravelTime().isPresent()) {
            sendDetail(source, "travelTimeTicks", Long.toString(plan.estimatedTravelTime().getAsLong()));
        } else {
            sendDetail(source, "travelTimeTicks", "unknown (not all edges provide an estimate)");
        }
        sendDetail(source, "modes", plan.modes().isEmpty() ? "<none>" : plan.modes().toString());
        sendDetail(source, "restrictions", plan.restrictions().isEmpty() ? "<none>"
                : plan.restrictions().toString());
        sendDetail(source, "waypoints", plan.waypoints().toString());
        if (detailed) {
            SettlementService settlements = settlementServiceOrFail(source);
            if (settlements == null) {
                return 1;
            }
            for (UUID connectionId : plan.connections()) {
                NetworkConnection connection = settlements.worldData().connection(connectionId).orElse(null);
                sendDetail(source, "connection", connection == null ? connectionId + " (missing)"
                        : connectionId + " mode=" + connection.mode() + " "
                                + connection.source() + " -> " + connection.destination()
                                + " cost=" + connection.cost()
                                + " travel=" + (connection.travelTimeTicks() == 0 ? "unknown"
                                        : connection.travelTimeTicks()));
            }
        }
        return 1;
    }

    private static int createLogistics(CommandContext<CommandSourceStack> context) {
        return createLogisticsInternal(context, 0);
    }

    private static int createLogisticsPriority(CommandContext<CommandSourceStack> context) {
        return createLogisticsInternal(context, IntegerArgumentType.getInteger(context, "priority"));
    }

    private static int createLogisticsInternal(CommandContext<CommandSourceStack> context, int priority) {
        CommandSourceStack source = context.getSource();
        LogisticsService service = logisticsServiceOrFail(source);
        WaypointService waypoints = waypointServiceOrFail(source);
        if (service == null || waypoints == null) {
            return 0;
        }
        UUID sourceId = UuidArgument.getUuid(context, "source");
        UUID destinationId = UuidArgument.getUuid(context, "destination");
        Waypoint sourceWaypoint = waypoints.get(sourceId).orElse(null);
        if (sourceWaypoint == null) {
            source.sendFailure(Component.literal(PREFIX + "No source waypoint with id " + sourceId));
            return 0;
        }
        ResourceLocation item = ResourceLocationArgument.getId(context, "item");
        int quantity = IntegerArgumentType.getInteger(context, "quantity");
        String requester = sourceWaypoint.settlementId() == null ? "console"
                : "settlement:" + sourceWaypoint.settlementId();
        try {
            LogisticsRequest request = service.create(sourceId, destinationId, ItemResource.of(item),
                    quantity, requester, priority, 0L);
            source.sendSuccess(() -> Component.literal(PREFIX + "Created logistics request ["
                            + request.id() + "] " + quantity + "x " + item + " " + sourceId + " -> "
                            + destinationId + " status=" + request.status()
                            + " requester=" + request.requesterId())
                    .withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException | IllegalArgumentException e) {
            source.sendFailure(Component.literal(PREFIX + "Logistics create failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int listLogistics(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        LogisticsService service = logisticsServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        List<LogisticsRequest> requests = service.list();
        source.sendSuccess(() -> Component.literal(PREFIX + "Logistics requests (" + requests.size() + "):"),
                false);
        if (requests.isEmpty()) {
            source.sendSuccess(() -> Component.literal("  <none>"), false);
        }
        for (LogisticsRequest request : requests) {
            source.sendSuccess(() -> Component.literal(" - [" + request.id() + "] " + request.status()
                    + " " + request.deliveredQuantity() + "/" + request.requestedQuantity() + "x "
                    + request.resource() + " " + request.sourceWaypoint() + " -> "
                    + request.destinationWaypoint() + " priority=" + request.priority()), false);
        }
        return requests.size();
    }

    private static int inspectLogistics(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        LogisticsService service = logisticsServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        LogisticsRequest request = service.get(id).orElse(null);
        if (request == null) {
            source.sendFailure(Component.literal(PREFIX + "No logistics request with id " + id));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(PREFIX + "Logistics request " + request.id()), false);
        sendDetail(source, "status", request.status().name());
        sendDetail(source, "sourceWaypoint", request.sourceWaypoint().toString());
        sendDetail(source, "destinationWaypoint", request.destinationWaypoint().toString());
        sendDetail(source, "resource", request.resource().toString());
        sendDetail(source, "requested", Integer.toString(request.requestedQuantity()));
        sendDetail(source, "reserved", Integer.toString(request.reservedQuantity()));
        sendDetail(source, "dispatched", Integer.toString(request.dispatchedQuantity()));
        sendDetail(source, "delivered", Integer.toString(request.deliveredQuantity()));
        sendDetail(source, "remaining", Integer.toString(request.remainingQuantity()));
        sendDetail(source, "requester", request.requesterId());
        sendDetail(source, "priority", Integer.toString(request.priority()));
        sendDetail(source, "createdTick", Long.toString(request.createdTick()));
        sendDetail(source, "updatedTick", Long.toString(request.updatedTick()));
        sendDetail(source, "expiresTick", request.expiresTick() == 0 ? "never"
                : Long.toString(request.expiresTick()));
        if (request.route() == null) {
            sendDetail(source, "route", "<none>");
        } else {
            sendDetail(source, "routeCost", Double.toString(request.route().totalCost()));
            sendDetail(source, "routeWaypoints", request.route().waypoints().toString());
            sendDetail(source, "routeConnections", request.route().connections().toString());
        }
        return 1;
    }

    private static int planLogistics(CommandContext<CommandSourceStack> context) {
        return planLogisticsInternal(context, false);
    }

    private static int planLogisticsMode(CommandContext<CommandSourceStack> context) {
        return planLogisticsInternal(context, true);
    }

    private static int planLogisticsInternal(CommandContext<CommandSourceStack> context,
            boolean filteredByMode) {
        CommandSourceStack source = context.getSource();
        LogisticsService service = logisticsServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        RouteOptions options = filteredByMode
                ? RouteOptions.singleMode(ResourceLocationArgument.getId(context, "mode"))
                : RouteOptions.all();
        try {
            LogisticsService.PlanResult result = service.plan(id, options);
            if (!result.planned()) {
                source.sendFailure(Component.literal(PREFIX + "Planning failed for " + id + ": "
                        + result.message()));
                return 0;
            }
            source.sendSuccess(() -> Component.literal(PREFIX + "Logistics request " + id + " -> "
                            + result.status() + " (" + result.message() + ", cost="
                            + result.route().totalCost() + ", hops=" + result.route().hops() + ")")
                    .withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException | RuntimeException e) {
            source.sendFailure(Component.literal(PREFIX + "Planning failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int cancelLogistics(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        LogisticsService service = logisticsServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        try {
            LogisticsRequest cancelled = service.cancel(id, "cancelled by command");
            source.sendSuccess(() -> Component.literal(PREFIX + "Logistics request " + id + " -> "
                    + cancelled.status()).withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int listInfrastructure(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        InfrastructureService service = infrastructureServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        List<InfrastructureRecord> records = service.records();
        source.sendSuccess(() -> Component.literal(PREFIX + "Infrastructure records (" + records.size() + "):"),
                false);
        if (records.isEmpty()) {
            source.sendSuccess(() -> Component.literal("  <none>"), false);
        }
        for (InfrastructureRecord record : records) {
            source.sendSuccess(() -> Component.literal(" - [" + record.id() + "] "
                    + record.definitionId() + " " + record.status() + " validation="
                    + record.validationStatus() + " at " + record.dimension().location() + " "
                    + record.origin().toShortString() + " settlement=" + record.settlementId()), false);
        }
        return records.size();
    }

    private static int inspectInfrastructure(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        InfrastructureService service = infrastructureServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        InfrastructureRecord record = service.record(id).orElse(null);
        if (record == null) {
            source.sendFailure(Component.literal(PREFIX + "No infrastructure record with id " + id));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(PREFIX + "Infrastructure " + record.id()), false);
        sendDetail(source, "definition", record.definitionId().toString());
        sendDetail(source, "version", Integer.toString(record.definitionVersion()));
        sendDetail(source, "category", record.category().id());
        sendDetail(source, "project", record.projectId().toString());
        sendDetail(source, "settlement", record.settlementId().toString());
        sendDetail(source, "dimension", record.dimension().location().toString());
        sendDetail(source, "origin", record.origin().toShortString());
        sendDetail(source, "size", record.size().getX() + "x" + record.size().getY() + "x"
                + record.size().getZ());
        sendDetail(source, "status", record.status().name());
        sendDetail(source, "validation", record.validationStatus().name());
        sendDetail(source, "waypoints", record.waypointIds().toString());
        sendDetail(source, "connection", record.connectionId() == null ? "<none>"
                : record.connectionId().toString());
        sendDetail(source, "completedTick", Long.toString(record.completedTick()));
        sendDetail(source, "validatedTick", Long.toString(record.validatedTick()));
        sendDetail(source, "message", record.message());
        return 1;
    }

    private static int validateInfrastructure(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        InfrastructureService service = infrastructureServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        try {
            InfrastructureRecord record = service.validateRecord(id);
            source.sendSuccess(() -> Component.literal(PREFIX + "Infrastructure " + id + " -> "
                    + record.status() + " (" + record.validationStatus() + "): " + record.message()), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int decommissionInfrastructure(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        InfrastructureService service = infrastructureServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        try {
            InfrastructureRecord record = service.decommissionRecord(id);
            source.sendSuccess(() -> Component.literal(PREFIX + "Infrastructure " + id + " -> "
                    + record.status() + "; physical blocks remain"), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int infrastructureStatus(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        InfrastructureService service = infrastructureServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        List<InfrastructureProject> projects = service.projects();
        List<InfrastructureRecord> records = service.records();
        List<InfrastructureNeed> needs = service.needs();
        source.sendSuccess(() -> Component.literal(PREFIX + "Infrastructure status"), false);
        sendDetail(source, "definitions", Integer.toString(service.registry().definitions().size()));
        sendDetail(source, "needs", Integer.toString(needs.size()));
        sendDetail(source, "actionableNeeds", Long.toString(needs.stream()
                .filter(InfrastructureNeed::actionable).count()));
        sendDetail(source, "projects", Integer.toString(projects.size()));
        sendDetail(source, "activeProjects", Long.toString(projects.stream()
                .filter(project -> !project.status().isTerminal()).count()));
        sendDetail(source, "records", Integer.toString(records.size()));
        sendDetail(source, "operationalRecords", Long.toString(records.stream()
                .filter(record -> record.status() == InfrastructureStatus.OPERATIONAL).count()));
        sendDetail(source, "damagedRecords", Long.toString(records.stream()
                .filter(record -> record.status() == InfrastructureStatus.DAMAGED).count()));
        return 1;
    }

    private static int listInfrastructureDefinitions(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        InfrastructureService service = infrastructureServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        List<InfrastructureDefinition> definitions = service.registry().definitions();
        source.sendSuccess(() -> Component.literal(PREFIX + "Infrastructure definitions ("
                + definitions.size() + "):"), false);
        for (InfrastructureDefinition definition : definitions) {
            source.sendSuccess(() -> Component.literal(" - " + definition.id() + " "
                    + definition.category().id() + " stage=" + definition.requiredStage().id()
                    + " minWorkers=" + definition.minWorkers()
                    + " maxPerSettlement=" + definition.maxPerSettlement()), false);
        }
        return definitions.size();
    }

    private static int inspectInfrastructureDefinition(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        InfrastructureService service = infrastructureServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        ResourceLocation id = ResourceLocationArgument.getId(context, "id");
        InfrastructureDefinition definition = service.registry().get(id).orElse(null);
        if (definition == null) {
            source.sendFailure(Component.literal(PREFIX + "No infrastructure definition " + id));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(PREFIX + definition.displayName()), false);
        sendDetail(source, "id", definition.id().toString());
        sendDetail(source, "category", definition.category().id());
        sendDetail(source, "stage", definition.requiredStage().id());
        sendDetail(source, "rotation", definition.rotation());
        sendDetail(source, "size", definition.size().getX() + "x" + definition.size().getY() + "x"
                + definition.size().getZ());
        sendDetail(source, "materials", definition.materials().toString());
        sendDetail(source, "waypointCategory", definition.waypointCategory().id());
        sendDetail(source, "waypointOffsets", definition.waypointOffsets().toString());
        sendDetail(source, "networkMode", definition.networkMode() == null ? "<none>"
                : definition.networkMode().toString());
        sendDetail(source, "networkCost", Double.toString(definition.networkCost()));
        sendDetail(source, "containerOffset", definition.containerOffset() == null ? "<none>"
                : definition.containerOffset().toShortString());
        sendDetail(source, "functionalOffsets", definition.functionalOffsets().toString());
        sendDetail(source, "minWorkers", Integer.toString(definition.minWorkers()));
        sendDetail(source, "version", Integer.toString(definition.version()));
        sendDetail(source, "purpose", definition.purpose());
        return 1;
    }

    private static int listInfrastructureNeeds(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        InfrastructureService service = infrastructureServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        List<InfrastructureNeed> needs = service.needs();
        source.sendSuccess(() -> Component.literal(PREFIX + "Infrastructure needs (" + needs.size() + "):"),
                false);
        if (needs.isEmpty()) {
            source.sendSuccess(() -> Component.literal("  <none>"), false);
        }
        for (InfrastructureNeed need : needs) {
            source.sendSuccess(() -> Component.literal(" - " + need.settlementId() + " "
                    + need.category().id() + " " + need.status() + " priority=" + need.priority()
                    + " " + need.reason() + (need.projectId() == null ? ""
                            : " project=" + need.projectId())), false);
        }
        return needs.size();
    }

    private static int evaluateInfrastructureNeeds(CommandContext<CommandSourceStack> context) {
        return evaluateInfrastructureNeedsInternal(context, 1);
    }

    private static int evaluateInfrastructureNeedsLimit(CommandContext<CommandSourceStack> context) {
        return evaluateInfrastructureNeedsInternal(context,
                IntegerArgumentType.getInteger(context, "limit"));
    }

    private static int evaluateInfrastructureNeedsInternal(CommandContext<CommandSourceStack> context,
            int limit) {
        CommandSourceStack source = context.getSource();
        InfrastructureService service = infrastructureServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        int generated = service.generateNeedsOnce(limit);
        source.sendSuccess(() -> Component.literal(PREFIX + "Evaluated infrastructure needs; generated "
                + generated + " project(s)"), false);
        return generated;
    }

    private static int inspectInfrastructureNeed(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        InfrastructureService service = infrastructureServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID settlement = UuidArgument.getUuid(context, "settlement");
        InfrastructureCategory category;
        try {
            category = InfrastructureCategory.parse(StringArgumentType.getString(context, "category"));
        } catch (IllegalArgumentException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
        InfrastructureNeed need = InfrastructureNeeds.find(service.needs(), settlement, category)
                .orElse(null);
        if (need == null) {
            source.sendFailure(Component.literal(PREFIX + "No infrastructure need for " + settlement
                    + " " + category.id()));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(PREFIX + "Infrastructure need " + need.key()), false);
        sendDetail(source, "status", need.status().name());
        sendDetail(source, "priority", Integer.toString(need.priority()));
        sendDetail(source, "reason", need.reason());
        sendDetail(source, "definition", need.definitionId() == null ? "<none>"
                : need.definitionId().toString());
        sendDetail(source, "project", need.projectId() == null ? "<none>" : need.projectId().toString());
        sendDetail(source, "detail", need.detail());
        return 1;
    }

    private static int listInfrastructureProjects(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        InfrastructureService service = infrastructureServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        List<InfrastructureProject> projects = service.projects();
        source.sendSuccess(() -> Component.literal(PREFIX + "Infrastructure projects (" + projects.size()
                + "):"), false);
        if (projects.isEmpty()) {
            source.sendSuccess(() -> Component.literal("  <none>"), false);
        }
        for (InfrastructureProject project : projects) {
            source.sendSuccess(() -> Component.literal(" - [" + project.id() + "] "
                    + project.definitionId() + " " + project.status() + " "
                    + project.blockIndex() + "/" + project.requiredMaterials().size()
                    + " settlement=" + project.settlementId()
                    + (project.origin() == null ? " site=<none>"
                            : " site=" + project.origin().toShortString())), false);
        }
        return projects.size();
    }

    private static int inspectInfrastructureProject(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        InfrastructureService service = infrastructureServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        InfrastructureProject project = service.project(id).orElse(null);
        if (project == null) {
            source.sendFailure(Component.literal(PREFIX + "No infrastructure project with id " + id));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(PREFIX + "Infrastructure project " + project.id()), false);
        sendDetail(source, "definition", project.definitionId().toString());
        sendDetail(source, "version", Integer.toString(project.definitionVersion()));
        sendDetail(source, "category", project.category().id());
        sendDetail(source, "settlement", project.settlementId().toString());
        sendDetail(source, "status", project.status().name());
        sendDetail(source, "site", project.origin() == null ? "<none>"
                : project.origin().toShortString());
        sendDetail(source, "storage", project.storagePos() == null ? "<none>"
                : project.storagePos().toShortString());
        sendDetail(source, "blockIndex", Integer.toString(project.blockIndex()));
        sendDetail(source, "placedBlocks", Integer.toString(project.placedBlocks()));
        sendDetail(source, "requiredMaterials", project.requiredMaterials().toString());
        sendDetail(source, "consumedMaterials", project.consumedMaterials().toString());
        sendDetail(source, "requiredWorkers", Integer.toString(project.requiredWorkers()));
        sendDetail(source, "workers", Integer.toString(service.workersForProject(id).size()));
        sendDetail(source, "pendingIndex", Integer.toString(project.pendingIndex()));
        sendDetail(source, "lastProcessedTick", Long.toString(project.lastProcessedTick()));
        sendDetail(source, "message", project.message());
        return 1;
    }

    private static int createInfrastructureProject(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        InfrastructureService service = infrastructureServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID settlement = UuidArgument.getUuid(context, "settlement");
        ResourceLocation definition = ResourceLocationArgument.getId(context, "definition");
        try {
            InfrastructureProject project = service.createProject(settlement, definition);
            source.sendSuccess(() -> Component.literal(PREFIX + "Created infrastructure project ["
                            + project.id() + "] " + definition + " status=" + project.status()
                            + (project.origin() == null ? " site=<none>"
                                    : " site=" + project.origin().toShortString()))
                    .withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException | RuntimeException e) {
            source.sendFailure(Component.literal(PREFIX + "Infrastructure project create failed: "
                    + e.getMessage()));
            return 0;
        }
    }

    private static int approveInfrastructureProject(CommandContext<CommandSourceStack> context) {
        return infrastructureProjectAction(context, InfrastructureProjectAction.APPROVE);
    }

    private static int pauseInfrastructureProject(CommandContext<CommandSourceStack> context) {
        return infrastructureProjectAction(context, InfrastructureProjectAction.PAUSE);
    }

    private static int resumeInfrastructureProject(CommandContext<CommandSourceStack> context) {
        return infrastructureProjectAction(context, InfrastructureProjectAction.RESUME);
    }

    private static int cancelInfrastructureProject(CommandContext<CommandSourceStack> context) {
        return infrastructureProjectAction(context, InfrastructureProjectAction.CANCEL);
    }

    private static int retryInfrastructureProject(CommandContext<CommandSourceStack> context) {
        return infrastructureProjectAction(context, InfrastructureProjectAction.RETRY);
    }

    private static int advanceInfrastructureProject(CommandContext<CommandSourceStack> context) {
        return infrastructureProjectAction(context, InfrastructureProjectAction.ADVANCE);
    }

    private static int advanceInfrastructureProjectBlocks(CommandContext<CommandSourceStack> context) {
        return infrastructureProjectAction(context, InfrastructureProjectAction.ADVANCE);
    }

    private static int infrastructureProjectAction(CommandContext<CommandSourceStack> context,
            InfrastructureProjectAction action) {
        CommandSourceStack source = context.getSource();
        InfrastructureService service = infrastructureServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        try {
            int blocks = 4;
            try {
                blocks = IntegerArgumentType.getInteger(context, "blocks");
            } catch (IllegalArgumentException ignored) {
                // optional argument
            }
            final int advanceBlocks = blocks;
            InfrastructureProject project = switch (action) {
                case APPROVE -> service.approve(id);
                case PAUSE -> service.pause(id);
                case RESUME -> service.resume(id);
                case CANCEL -> service.cancel(id);
                case RETRY -> service.retry(id);
                case ADVANCE -> service.advanceProject(id, advanceBlocks);
            };
            source.sendSuccess(() -> Component.literal(PREFIX + "Infrastructure project " + project.id()
                    + " -> " + project.status() + " (" + project.message() + ")")
                    .withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException | RuntimeException e) {
            source.sendFailure(Component.literal(PREFIX + "Infrastructure project action failed: "
                    + e.getMessage()));
            return 0;
        }
    }

    private static int listInfrastructureWorkers(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        InfrastructureService service = infrastructureServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID project = UuidArgument.getUuid(context, "project");
        List<WorkerAssignment> workers = service.workersForProject(project);
        source.sendSuccess(() -> Component.literal(PREFIX + "Infrastructure workers for " + project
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

    private static int assignInfrastructureWorker(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        InfrastructureService service = infrastructureServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID project = UuidArgument.getUuid(context, "project");
        UUID npc = UuidArgument.getUuid(context, "npc");
        try {
            WorkerAssignment assignment = service.assignWorker(project, npc);
            source.sendSuccess(() -> Component.literal(PREFIX + "Assigned NPC " + npc + " to project "
                    + project + " as " + assignment.id()).withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int releaseInfrastructureWorker(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        InfrastructureService service = infrastructureServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID assignmentId = UuidArgument.getUuid(context, "assignment");
        try {
            WorkerAssignment assignment = service.releaseWorker(assignmentId);
            source.sendSuccess(() -> Component.literal(PREFIX + "Released infrastructure worker "
                    + assignment.id()), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int listRailwayTrains(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        List<RailwayTrain> trains = service.trains().list();
        source.sendSuccess(() -> Component.literal(PREFIX + "Registered railway trains (" + trains.size() + "):"),
                false);
        if (trains.isEmpty()) {
            source.sendSuccess(() -> Component.literal("  <none>"), false);
        }
        for (RailwayTrain train : trains) {
            source.sendSuccess(() -> Component.literal(" - [" + train.trainId() + "] " + train.name()
                    + " " + train.status() + " scheduleOwned=" + train.scheduleOwned()), false);
        }
        return trains.size();
    }

    private static int listRailwayTariffs(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        List<RailwayTariffReservation> tariffs = service.tariffs().list();
        source.sendSuccess(() -> Component.literal(PREFIX + "Railway tariffs (" + tariffs.size()
                + "): " + RailwayOperatingCost.formula()), false);
        for (RailwayTariffReservation tariff : tariffs) {
            source.sendSuccess(() -> Component.literal(" - [" + tariff.id() + "] request="
                    + tariff.requestId() + " assignment=" + tariff.assignmentId()
                    + " payer=" + tariff.payerSettlementId() + " payee=" + tariff.payeeSettlementId()
                    + " distance=" + tariff.distanceBlocks() + " qty=" + tariff.quantity()
                    + " reserved=" + tariff.reservedAmount() + " settled=" + tariff.settledAmount()
                    + " refunded=" + tariff.refundedAmount() + " " + tariff.status()
                    + ": " + tariff.message()), false);
        }
        return tariffs.size();
    }

    private static int inspectRailwayTariff(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        Optional<RailwayTariffReservation> tariff = service.tariffs().list().stream()
                .filter(candidate -> candidate.id().equals(id)).findFirst();
        if (tariff.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "No tariff reservation with id " + id));
            return 0;
        }
        RailwayTariffReservation value = tariff.get();
        source.sendSuccess(() -> Component.literal(PREFIX + "Tariff " + value.id() + ": "
                + RailwayOperatingCost.formula() + " distance=" + value.distanceBlocks()
                + " qty=" + value.quantity() + " reserved=" + value.reservedAmount()
                + " settled=" + value.settledAmount() + " refunded=" + value.refundedAmount()
                + " status=" + value.status() + " payer=" + value.payerSettlementId()
                + " payee=" + value.payeeSettlementId() + " assignment=" + value.assignmentId()
                + " message=" + value.message()), false);
        return 1;
    }

    private static int listRailwayStationVisits(CommandContext<CommandSourceStack> context) {
        return listRailwayStationVisits(context.getSource(), null);
    }

    private static int listRailwayStationVisitsJourney(CommandContext<CommandSourceStack> context) {
        return listRailwayStationVisits(context.getSource(), UuidArgument.getUuid(context, "journey"));
    }

    private static int listRailwayStationVisits(CommandSourceStack source, UUID journey) {
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        List<RailwayStationVisitRecorder.Visit> visits = journey == null
                ? service.visits().all()
                : service.visits().visits(journey);
        String scope = journey == null ? "all journeys" : "journey " + journey;
        source.sendSuccess(() -> Component.literal(PREFIX + "Station visits (" + visits.size()
                + ", " + scope + "):"), false);
        if (visits.isEmpty()) {
            source.sendSuccess(() -> Component.literal("  <none>"), false);
        }
        for (RailwayStationVisitRecorder.Visit visit : visits) {
            String label = service.adapter().station(visit.stationId())
                    .map(CreateRailwayAdapter.StationSnapshot::name)
                    .orElseGet(() -> service.stations().list().stream()
                            .filter(station -> station.createStationId().equals(visit.stationId()))
                            .map(station -> station.id().toString())
                            .findFirst().orElse(""));
            String text = " - train=" + visit.trainId() + " station=" + visit.stationId()
                    + (label.isEmpty() ? "" : " (" + label + ")")
                    + " journey=" + visit.journeyId()
                    + " " + visit.state()
                    + " arrival=" + visit.arrivalTick()
                    + " departure=" + visit.departureTick()
                    + " dwell=" + visit.dwellTicks()
                    + " departurePos=" + (visit.departurePosition() == null ? "-"
                            : visit.departurePosition().toShortString())
                    + " nextEdge=" + (visit.nextEdgeFrom() == null || visit.nextEdgeTo() == null
                            ? "-" : visit.nextEdgeFrom().toShortString() + "->"
                                    + visit.nextEdgeTo().toShortString());
            source.sendSuccess(() -> Component.literal(text), false);
        }
        return visits.size();
    }

    private static int discoverRailwayTrains(CommandContext<CommandSourceStack> context) {        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        List<CreateRailwayAdapter.TrainSnapshot> trains = service.adapter().trains();
        var discovery = service.trains().discoverAndRegister(tick(source));
        source.sendSuccess(() -> Component.literal(PREFIX + "Discovered Create trains (" + trains.size()
                + "): registered=" + discovery.registered() + " already=" + discovery.alreadyRegistered()
                + " failed=" + discovery.failed()), false);
        for (CreateRailwayAdapter.TrainSnapshot train : trains) {
            source.sendSuccess(() -> Component.literal(" - [" + train.id() + "] " + train.name()
                    + " carriages=" + train.carriageCount() + " conductor=" + train.hasConductor()
                    + " station=" + train.currentStationId() + " graph=" + train.graphId()), false);
        }
        return trains.size();
    }

    private static int inspectRailwayTrain(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        RailwayTrain train = service.trains().get(id).orElse(null);
        if (train == null) {
            source.sendFailure(Component.literal(PREFIX + "Train is not registered: " + id));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(PREFIX + "Railway train " + train.trainId()), false);
        sendDetail(source, "name", train.name());
        sendDetail(source, "status", train.status().name());
        sendDetail(source, "scheduleOwned", Boolean.toString(train.scheduleOwned()));
        sendDetail(source, "originalSchedule", train.originalSchedule().toString());
        sendDetail(source, "installedSchedule", train.installedSchedule().toString());
        sendDetail(source, "createdTick", Long.toString(train.createdTick()));
        sendDetail(source, "message", train.message());
        service.adapter().train(id).ifPresent(snapshot -> {
            sendDetail(source, "currentStation", String.valueOf(snapshot.currentStationId()));
            sendDetail(source, "destination", String.valueOf(snapshot.navigationDestinationId()));
            sendDetail(source, "navigationActive", Boolean.toString(snapshot.navigationActive()));
            sendDetail(source, "hasConductor", Boolean.toString(snapshot.hasConductor()));
            sendDetail(source, "scheduleState", snapshot.scheduleState());
            sendDetail(source, "graph", String.valueOf(snapshot.graphId()));
        });
        return 1;
    }

    private static int registerRailwayTrain(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        try {
            RailwayTrain train = service.trains().register(id, tick(source));
            source.sendSuccess(() -> Component.literal(PREFIX + "Registered train " + id + " status="
                    + train.status() + " scheduleOwned=false").withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int releaseRailwayTrain(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        try {
            service.trains().release(id, tick(source));
            source.sendSuccess(() -> Component.literal(PREFIX + "Released train " + id
                    + "; original schedule restored when owned").withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int validateRailwayTrain(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        try {
            RailwayTrain train = service.trains().validate(id, tick(source));
            source.sendSuccess(() -> Component.literal(PREFIX + "Train " + id + " -> " + train.status()
                    + ": " + train.message()), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int listRailwayStations(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        List<RailwayStation> stations = service.stations().list();
        source.sendSuccess(() -> Component.literal(PREFIX + "Railway station associations ("
                + stations.size() + "):"), false);
        if (stations.isEmpty()) {
            source.sendSuccess(() -> Component.literal("  <none>"), false);
        }
        for (RailwayStation station : stations) {
            source.sendSuccess(() -> Component.literal(" - [" + station.id() + "] createStation="
                    + station.createStationId() + " " + station.role() + " " + station.status()
                    + " waypoint=" + station.waypointId()), false);
        }
        return stations.size();
    }

    private static int discoverRailwayStations(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        List<CreateRailwayAdapter.StationSnapshot> stations = service.adapter().stations();
        source.sendSuccess(() -> Component.literal(PREFIX + "Discovered Create stations ("
                + stations.size() + "):"), false);
        for (CreateRailwayAdapter.StationSnapshot station : stations) {
            source.sendSuccess(() -> Component.literal(" - [" + station.id() + "] " + station.name()
                    + " " + station.dimension().location() + " " + station.position().toShortString()
                    + " ports=" + station.connectedPorts() + " graph=" + station.graphId()), false);
        }
        return stations.size();
    }

    private static int inspectRailwayStation(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        RailwayStation station = service.stations().get(id).orElse(null);
        if (station == null) {
            source.sendFailure(Component.literal(PREFIX + "Railway station association not found: " + id));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(PREFIX + "Railway station " + station.id()), false);
        sendDetail(source, "createStationId", station.createStationId().toString());
        sendDetail(source, "settlement", station.settlementId().toString());
        sendDetail(source, "waypoint", station.waypointId().toString());
        sendDetail(source, "dimension", station.dimension().location().toString());
        sendDetail(source, "position", station.position().toShortString());
        sendDetail(source, "role", station.role().name());
        sendDetail(source, "status", station.status().name());
        sendDetail(source, "message", station.message());
        service.adapter().station(station.createStationId()).ifPresent(snapshot -> {
            sendDetail(source, "name", snapshot.name());
            sendDetail(source, "ports", Integer.toString(snapshot.connectedPorts()));
            sendDetail(source, "presentTrain", String.valueOf(snapshot.presentTrainId()));
            sendDetail(source, "graph", String.valueOf(snapshot.graphId()));
        });
        return 1;
    }

    private static int registerRailwayStation(CommandContext<CommandSourceStack> context) {
        return registerRailwayStationInternal(context, RailwayStationRole.BOTH);
    }

    private static int registerRailwayStationRole(CommandContext<CommandSourceStack> context) {
        try {
            return registerRailwayStationInternal(context,
                    RailwayStationRole.parse(StringArgumentType.getString(context, "role")));
        } catch (IllegalArgumentException e) {
            context.getSource().sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int registerRailwayStationInternal(CommandContext<CommandSourceStack> context,
            RailwayStationRole role) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID waypoint = UuidArgument.getUuid(context, "waypoint");
        UUID station = UuidArgument.getUuid(context, "station");
        try {
            Waypoint waypointRecord = service.stations().waypoints().get(waypoint)
                    .orElseThrow(() -> new SettlementDataException("waypoint not found: " + waypoint));
            if (waypointRecord.settlementId() == null) {
                throw new SettlementDataException("waypoint must reference a settlement");
            }
            RailwayStation record = service.stations().register(waypointRecord.settlementId(), waypoint,
                    station, role, tick(source));
            source.sendSuccess(() -> Component.literal(PREFIX + "Associated Create station " + station
                    + " with waypoint " + waypoint + " as " + record.id()
                    + " role=" + record.role()).withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int unregisterRailwayStation(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        try {
            service.stations().unregister(id);
            source.sendSuccess(() -> Component.literal(PREFIX + "Unregistered railway station " + id), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int validateRailwayStation(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        try {
            RailwayStation station = service.stations().validate(id, tick(source));
            source.sendSuccess(() -> Component.literal(PREFIX + "Railway station " + id + " -> "
                    + station.status() + ": " + station.message()), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int setRailwayStationDirection(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        boolean positive = BoolArgumentType.getBool(context, "positive");
        RailwayStation station = service.stations().get(id).orElse(null);
        if (station == null) {
            source.sendFailure(Component.literal(PREFIX + "Railway station not found: " + id));
            return 0;
        }
        boolean ok = service.adapter().configureStationAt(station.dimension(), station.position(),
                station.position().offset(0, 0, -1), positive);
        source.sendSuccess(() -> Component.literal(PREFIX + "Station direction "
                + (ok ? "updated" : "failed") + " positive=" + positive), false);
        return ok ? 1 : 0;
    }

    private static int inspectRailwayRoute(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID request = UuidArgument.getUuid(context, "request");
        try {
            RailwayRouteService.Assessment assessment = service.routes().assess(request);
            source.sendSuccess(() -> Component.literal(PREFIX + "Railway route for " + request + ": "
                    + (assessment.feasible() ? "FEASIBLE" : "INVALID")
                    + (assessment.trainReady() ? " (train ready)" : " (waiting/unavailable)")
                    + " - " + assessment.reason()), false);
            sendDetail(source, "sourceStation", String.valueOf(assessment.sourceStationId()));
            sendDetail(source, "destinationStation", String.valueOf(assessment.destinationStationId()));
            sendDetail(source, "train", String.valueOf(assessment.trainId()));
            return assessment.feasible() ? 1 : 0;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int listRailwayDispatches(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        List<RailwayAssignment> assignments = service.dispatches().list();
        source.sendSuccess(() -> Component.literal(PREFIX + "Railway assignments (" + assignments.size()
                + "):"), false);
        if (assignments.isEmpty()) {
            source.sendSuccess(() -> Component.literal("  <none>"), false);
        }
        for (RailwayAssignment assignment : assignments) {
            source.sendSuccess(() -> Component.literal(" - [" + assignment.id() + "] request="
                    + assignment.requestId() + " " + assignment.status() + " train="
                    + assignment.trainId() + " manifest=" + assignment.manifestId()), false);
        }
        return assignments.size();
    }

    private static int inspectRailwayDispatch(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        RailwayAssignment assignment = service.dispatches().get(id).orElse(null);
        if (assignment == null) {
            source.sendFailure(Component.literal(PREFIX + "Railway assignment not found: " + id));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(PREFIX + "Railway assignment " + id), false);
        sendDetail(source, "request", assignment.requestId().toString());
        sendDetail(source, "train", String.valueOf(assignment.trainId()));
        sendDetail(source, "sourceStation", assignment.sourceStationId().toString());
        sendDetail(source, "destinationStation", assignment.destinationStationId().toString());
        sendDetail(source, "manifest", assignment.manifestId().toString());
        sendDetail(source, "status", assignment.status().name());
        sendDetail(source, "message", assignment.message());
        return 1;
    }

    private static int createRailwayDispatch(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID request = UuidArgument.getUuid(context, "request");
        try {
            RailwayAssignment assignment = service.dispatches().create(request, tick(source));
            source.sendSuccess(() -> Component.literal(PREFIX + "Created railway assignment "
                    + assignment.id() + " status=" + assignment.status()).withStyle(ChatFormatting.GREEN),
                    false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int pollRailwayDispatch(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        try {
            RailwayAssignment assignment = service.dispatches().poll(id, tick(source));
            source.sendSuccess(() -> Component.literal(PREFIX + "Railway assignment " + id + " -> "
                    + assignment.status() + ": " + assignment.message()), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int cancelRailwayDispatch(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "id");
        try {
            RailwayAssignment assignment = service.dispatches().cancel(id, tick(source));
            source.sendSuccess(() -> Component.literal(PREFIX + "Railway assignment " + id + " -> "
                    + assignment.status()), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int listRailwayCargo(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        List<CargoManifest> manifests = service.cargo().manifests();
        source.sendSuccess(() -> Component.literal(PREFIX + "Cargo manifests (" + manifests.size() + "):"), false);
        if (manifests.isEmpty()) {
            source.sendSuccess(() -> Component.literal("  <none>"), false);
        }
        for (CargoManifest manifest : manifests) {
            source.sendSuccess(() -> Component.literal(" - [" + manifest.id() + "] request="
                    + manifest.requestId() + " " + manifest.state() + " loaded="
                    + manifest.loadedQuantity() + "/" + manifest.requestedQuantity() + " delivered="
                    + manifest.deliveredQuantity()), false);
        }
        return manifests.size();
    }

    private static int inspectRailwayCargo(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "manifest");
        CargoManifest manifest = service.cargo().manifest(id);
        if (manifest == null) {
            source.sendFailure(Component.literal(PREFIX + "Cargo manifest not found: " + id));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(PREFIX + "Cargo manifest " + id), false);
        sendDetail(source, "request", manifest.requestId().toString());
        sendDetail(source, "sourceStation", manifest.sourceStationId().toString());
        sendDetail(source, "destinationStation", manifest.destinationStationId().toString());
        sendDetail(source, "resource", manifest.resource().toString());
        sendDetail(source, "requested", Integer.toString(manifest.requestedQuantity()));
        sendDetail(source, "reserved", Integer.toString(manifest.reservedQuantity()));
        sendDetail(source, "loaded", Integer.toString(manifest.loadedQuantity()));
        sendDetail(source, "delivered", Integer.toString(manifest.deliveredQuantity()));
        sendDetail(source, "remaining", Integer.toString(manifest.remaining()));
        sendDetail(source, "state", manifest.state().name());
        sendDetail(source, "packageAddress", manifest.packageAddress());
        sendDetail(source, "packageOrderId", Integer.toString(manifest.packageOrderId()));
        sendDetail(source, "train", String.valueOf(manifest.trainId()));
        sendDetail(source, "message", manifest.message());
        return 1;
    }

    private static int stageRailwayCargo(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID request = UuidArgument.getUuid(context, "request");
        BlockPos position = new BlockPos(IntegerArgumentType.getInteger(context, "x"),
                IntegerArgumentType.getInteger(context, "y"),
                IntegerArgumentType.getInteger(context, "z"));
        int quantity = IntegerArgumentType.getInteger(context, "quantity");
        try {
            CargoManifest manifest = service.cargo().stage(request, position, quantity, tick(source));
            source.sendSuccess(() -> Component.literal(PREFIX + "Staged physical cargo [" + manifest.id()
                    + "] in source package port: " + quantity + "x " + manifest.resource()
                    + " -> " + manifest.packageAddress()).withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int pollRailwayCargo(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "manifest");
        try {
            CargoManifest manifest = service.cargo().poll(id, tick(source));
            source.sendSuccess(() -> Component.literal(PREFIX + "Cargo manifest " + id + " -> "
                    + manifest.state() + " loaded=" + manifest.loadedQuantity() + " delivered="
                    + manifest.deliveredQuantity() + ": " + manifest.message()), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int reconcileRailwayManifest(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "manifest");
        try {
            CargoManifest manifest = service.cargo().poll(id, tick(source));
            source.sendSuccess(() -> Component.literal(PREFIX + "Reconciled cargo manifest " + id + " -> "
                    + manifest.state() + ": " + manifest.message()), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int planRailwayRoute(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID settlement = UuidArgument.getUuid(context, "settlement");
        UUID from = UuidArgument.getUuid(context, "source");
        UUID to = UuidArgument.getUuid(context, "destination");
        try {
            RailwayConstructionService.PlanResult result = service.construction().plan(settlement,
                    from, to, tick(source));
            source.sendSuccess(() -> Component.literal(PREFIX + "Railway route decision ["
                    + result.decision().id() + "]: " + result.decision().message()), false);
            result.decision().selected().ifPresent(candidate -> {
                sendDetail(source, "selected", candidate.id());
                sendDetail(source, "kind", candidate.kind().name());
                sendDetail(source, "length", Integer.toString(candidate.length()));
                sendDetail(source, "bridgeLength", Integer.toString(candidate.bridgeLength()));
                sendDetail(source, "tunnelLength", Integer.toString(candidate.tunnelLength()));
                sendDetail(source, "cost", candidate.cost().toString());
                sendDetail(source, "shortBridgeZeroCost",
                        Boolean.toString(candidate.bridgeLength() > 0
                                && candidate.bridgeLength() < RailwayCostModel.SHORT_BRIDGE_LIMIT));
            });
            if (result.project() != null) {
                sendDetail(source, "segment", result.segment().id().toString());
                sendDetail(source, "project", result.project().id().toString());
                sendDetail(source, "projectStatus", result.project().status().name());
            } else {
                source.sendFailure(Component.literal(PREFIX
                        + "No feasible route; no construction project was created"));
                return 0;
            }
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int inspectRailwayDecision(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "decision");
        RailwayRouteDecision decision = service.construction().decision(id).orElse(null);
        if (decision == null) {
            source.sendFailure(Component.literal(PREFIX + "Railway route decision not found: " + id));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(PREFIX + "Railway route decision " + id
                + " status=" + decision.status()), false);
        sendDetail(source, "origin", decision.originWaypointId().toString());
        sendDetail(source, "destination", decision.destinationWaypointId().toString());
        sendDetail(source, "selected", decision.selectedCandidateId());
        sendDetail(source, "plannerVersion", Integer.toString(decision.plannerVersion()));
        sendDetail(source, "message", decision.message());
        for (RailwayRouteCandidate candidate : decision.candidates()) {
            source.sendSuccess(() -> Component.literal(" - " + candidate.id() + " "
                    + candidate.kind() + " len=" + candidate.length() + " bridge="
                    + candidate.bridgeLength() + " tunnel=" + candidate.tunnelLength()
                    + " cost=" + candidate.cost() + " feasible=" + candidate.feasible()
                    + (candidate.feasible() ? "" : " reason=" + candidate.reason())), false);
        }
        return 1;
    }

    private static int listRailwayConstruction(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        List<RailwayConstructionProject> projects = service.construction().projects();
        source.sendSuccess(() -> Component.literal(PREFIX + "Railway construction projects ("
                + projects.size() + "):"), false);
        if (projects.isEmpty()) {
            source.sendSuccess(() -> Component.literal("  <none>"), false);
        }
        for (RailwayConstructionProject project : projects) {
            source.sendSuccess(() -> Component.literal(" - [" + project.id() + "] "
                    + project.status() + " " + project.cursor() + "/" + project.total()
                    + " cost=" + project.estimatedCost() + " crew=" + project.crewId()), false);
        }
        return projects.size();
    }

    private static int inspectRailwayConstruction(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "project");
        RailwayConstructionProject project = service.construction().project(id).orElse(null);
        if (project == null) {
            source.sendFailure(Component.literal(PREFIX + "Railway construction project not found: " + id));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(PREFIX + "Railway construction " + id), false);
        sendDetail(source, "status", project.status().name());
        sendDetail(source, "segment", project.segmentId().toString());
        sendDetail(source, "routeDecision", project.routeDecisionId().toString());
        sendDetail(source, "settlement", project.settlementId().toString());
        sendDetail(source, "cursor", project.cursor() + "/" + project.total());
        sendDetail(source, "placed", Integer.toString(project.placed()));
        sendDetail(source, "crew", String.valueOf(project.crewId()));
        sendDetail(source, "reservation", String.valueOf(project.reservationId()));
        sendDetail(source, "cost", project.estimatedCost().toString());
        sendDetail(source, "pending", project.pendingIndex() + " " + project.pendingOperation());
        sendDetail(source, "geometrySegments", Integer.toString(project.geometry().segments().size()));
        sendDetail(source, "geometryCurves", Long.toString(project.geometry().curveCount()));
        for (RailwayGeometrySegment geometry : project.geometry().segments()) {
            source.sendSuccess(() -> Component.literal(" - " + geometry.kind() + " ["
                    + geometry.startIndex() + ".." + geometry.endIndex() + "] "
                    + geometry.start().toShortString() + " -> " + geometry.end().toShortString()
                    + (geometry.isCurve() ? " look=" + geometry.startLook() + "/" + geometry.endLook()
                            : "") + " " + geometry.message()), false);
        }
        sendDetail(source, "message", project.message());
        service.construction().segment(project.segmentId()).ifPresent(segment -> {
            sendDetail(source, "segmentKind", segment.kind().name());
            sendDetail(source, "segmentStatus", segment.status().name());
            sendDetail(source, "segmentLength", Integer.toString(segment.length()));
            sendDetail(source, "segmentProgress", Integer.toString(segment.progress()));
            sendDetail(source, "segmentPathStart", segment.path().isEmpty() ? ""
                    : segment.path().getFirst().toShortString());
            sendDetail(source, "segmentPathEnd", segment.path().isEmpty() ? ""
                    : segment.path().getLast().toShortString());
        });
        return 1;
    }

    private static int approveRailwayConstruction(CommandContext<CommandSourceStack> context) {
        return updateRailwayConstruction(context, "approved", (service, id, tick) ->
                service.construction().approve(id, tick));
    }

    private static int fundRailwayConstruction(CommandContext<CommandSourceStack> context) {
        return updateRailwayConstruction(context, "funded", (service, id, tick) ->
                service.construction().fund(id, tick));
    }

    private static int startRailwayConstruction(CommandContext<CommandSourceStack> context) {
        return updateRailwayConstruction(context, "started", (service, id, tick) ->
                service.construction().start(id, tick));
    }

    private static int validateRailwayConstruction(CommandContext<CommandSourceStack> context) {
        return updateRailwayConstruction(context, "validated", (service, id, tick) ->
                service.construction().validate(id, tick));
    }

    private static int pauseRailwayConstruction(CommandContext<CommandSourceStack> context) {
        return updateRailwayConstruction(context, "paused", (service, id, tick) ->
                service.construction().pause(id, tick));
    }

    private static int resumeRailwayConstruction(CommandContext<CommandSourceStack> context) {
        return updateRailwayConstruction(context, "resumed", (service, id, tick) ->
                service.construction().resume(id, tick));
    }

    private static int cancelRailwayConstruction(CommandContext<CommandSourceStack> context) {
        return updateRailwayConstruction(context, "cancelled", (service, id, tick) ->
                service.construction().cancel(id, tick));
    }

    @FunctionalInterface
    private interface RailwayProjectAction {
        RailwayConstructionProject apply(RailwayService service, UUID id, long tick) throws Exception;
    }

    private static int updateRailwayConstruction(CommandContext<CommandSourceStack> context,
            String action, RailwayProjectAction operation) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "project");
        try {
            RailwayConstructionProject project = operation.apply(service, id, tick(source));
            source.sendSuccess(() -> Component.literal(PREFIX + "Railway construction " + id + " "
                    + action + " -> " + project.status() + ": " + project.message()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int advanceRailwayConstruction(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "project");
        int steps = IntegerArgumentType.getInteger(context, "steps");
        try {
            RailwayConstructionService.AdvanceResult result = service.construction().advance(id,
                    steps, tick(source));
            source.sendSuccess(() -> Component.literal(PREFIX + "Advanced railway construction " + id
                    + " by " + result.placedThisCall() + " -> " + result.project().status()
                    + " " + result.project().cursor() + "/" + result.project().total()
                    + ": " + result.message()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int estimateRailwayConstruction(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID id = UuidArgument.getUuid(context, "project");
        try {
            RailwayFundingService.Estimate estimate = service.construction().estimate(id);
            source.sendSuccess(() -> Component.literal(PREFIX + "Railway construction estimate for "
                    + id + " (fundable=" + estimate.fundable() + "): " + estimate.message()), false);
            sendDetail(source, "cost", estimate.cost().toString());
            sendDetail(source, "available", estimate.available().toString());
            sendDetail(source, "missing", estimate.missing().toString());
            sendDetail(source, "provenance", estimate.provenance().sources().toString());
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int listRailwayCrews(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        List<RailwayCrew> crews = service.construction().crews();
        source.sendSuccess(() -> Component.literal(PREFIX + "Railway crews (" + crews.size() + "):"), false);
        if (crews.isEmpty()) {
            source.sendSuccess(() -> Component.literal("  <none>"), false);
        }
        for (RailwayCrew crew : crews) {
            source.sendSuccess(() -> Component.literal(" - [" + crew.id() + "] " + crew.name() + " "
                    + crew.status() + " project=" + crew.projectId() + " progress="
                    + crew.progress() + " at=" + crew.position()), false);
        }
        return crews.size();
    }

    private static int createRailwayCrew(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID settlementId = UuidArgument.getUuid(context, "settlement");
        String name = StringArgumentType.getString(context, "name");
        try {
            var settlement = service.construction().data().get(settlementId)
                    .orElseThrow(() -> new SettlementDataException("unknown settlement: " + settlementId));
            RailwayCrew crew = service.construction().createCrew(settlementId, name,
                    settlement.dimension(), settlement.center(), tick(source));
            source.sendSuccess(() -> Component.literal(PREFIX + "Created railway crew [" + crew.id()
                    + "] " + crew.name()).withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int assignRailwayCrew(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID project = UuidArgument.getUuid(context, "project");
        UUID crew = UuidArgument.getUuid(context, "crew");
        try {
            RailwayCrew assigned = service.construction().assignCrew(project, crew, tick(source));
            source.sendSuccess(() -> Component.literal(PREFIX + "Assigned crew " + crew + " to "
                    + project + " status=" + assigned.status()), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int releaseRailwayCrew(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID crew = UuidArgument.getUuid(context, "crew");
        try {
            service.construction().releaseCrew(crew, tick(source));
            source.sendSuccess(() -> Component.literal(PREFIX + "Released railway crew " + crew), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int surveyRailwayStation(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID settlementId = UuidArgument.getUuid(context, "settlement");
        UUID waypointId = UuidArgument.getUuid(context, "waypoint");
        UUID segmentId = UuidArgument.getUuid(context, "segment");
        boolean fromStart = BoolArgumentType.getBool(context, "fromStart");
        int radius = IntegerArgumentType.getInteger(context, "radius");
        try {
            RailwayStationSurvey survey = service.stationSurveys().survey(settlementId, waypointId,
                    segmentId, fromStart, radius, tick(source));
            source.sendSuccess(() -> Component.literal(PREFIX + "Station survey [" + survey.id()
                    + "] status=" + survey.status() + " candidates=" + survey.candidates().size()
                    + ": " + survey.message()), false);
            if (survey.selected() != null) {
                sendDetail(source, "selectedStation", survey.selected().stationPosition().toShortString());
                sendDetail(source, "selectedTrack", survey.selected().trackPosition().toShortString());
                sendDetail(source, "selectedPort", survey.selected().portPosition().toShortString());
                sendDetail(source, "score", Integer.toString(survey.selected().score()));
            }
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int buildSurveyedRailwayStation(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID surveyId = UuidArgument.getUuid(context, "survey");
        String name = StringArgumentType.getString(context, "name");
        try {
            RailwayRollingStockService.StationBuildResult result = service.stationSurveys()
                    .build(surveyId, name, tick(source));
            source.sendSuccess(() -> Component.literal(PREFIX + "Built surveyed station [" + name
                    + "] id=" + result.snapshot().id() + " association="
                    + result.association().id()).withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int listRailwayStationSurveys(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        List<RailwayStationSurvey> surveys = service.stationSurveys().list();
        source.sendSuccess(() -> Component.literal(PREFIX + "Station surveys (" + surveys.size()
                + "):"), false);
        for (RailwayStationSurvey survey : surveys) {
            source.sendSuccess(() -> Component.literal(" - [" + survey.id() + "] " + survey.status()
                    + " selected=" + (survey.selected() == null ? "none"
                            : survey.selected().stationPosition().toShortString())
                    + " candidates=" + survey.candidates().size()), false);
        }
        return surveys.size();
    }

    private static int inspectRailwayStationSurvey(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID surveyId = UuidArgument.getUuid(context, "survey");
        RailwayStationSurvey survey = service.stationSurveys().get(surveyId).orElse(null);
        if (survey == null) {
            source.sendFailure(Component.literal(PREFIX + "Station survey not found: " + surveyId));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(PREFIX + "Station survey " + surveyId
                + " status=" + survey.status()), false);
        sendDetail(source, "settlement", survey.settlementId().toString());
        sendDetail(source, "waypoint", survey.waypointId().toString());
        sendDetail(source, "segment", survey.segmentId().toString());
        sendDetail(source, "radius", Integer.toString(survey.radius()));
        sendDetail(source, "message", survey.message());
        for (RailwayStationCandidate candidate : survey.candidates()) {
            source.sendSuccess(() -> Component.literal(" - " + candidate.stationPosition().toShortString()
                    + " score=" + candidate.score() + " feasible=" + candidate.feasible()
                    + " track=" + candidate.trackPosition().toShortString()
                    + " port=" + candidate.portPosition().toShortString()
                    + (candidate.feasible() ? "" : " reason=" + candidate.reason())), false);
        }
        return 1;
    }

    private static int buildRailwayStation(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID settlementId = UuidArgument.getUuid(context, "settlement");
        UUID waypointId = UuidArgument.getUuid(context, "waypoint");
        BlockPos station = readPosition(context, "x", "y", "z");
        BlockPos track = readPosition(context, "trackX", "trackY", "trackZ");
        BlockPos port = readPosition(context, "portX", "portY", "portZ");
        String name = StringArgumentType.getString(context, "name");
        try {
            RailwayRollingStockService.StationBuildResult result = service.rollingStock().buildStation(
                    settlementId, waypointId, station, track, port, name, RailwayStationRole.BOTH,
                    tick(source));
            source.sendSuccess(() -> Component.literal(PREFIX + "Built Create station [" + name + "] id="
                    + result.snapshot().id() + " association=" + result.association().id()
                    + " port=" + result.portPosition()).withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int buildRailwayRollingStock(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID segmentId = UuidArgument.getUuid(context, "segment");
        boolean fromStart = BoolArgumentType.getBool(context, "fromStart");
        UUID settlementId = UuidArgument.getUuid(context, "settlement");
        String name = StringArgumentType.getString(context, "name");
        try {
            RailwayRollingStockService.TrainBuildResult result = service.rollingStock().buildTrain(
                    segmentId, fromStart, settlementId, name, tick(source));
            source.sendSuccess(() -> Component.literal(PREFIX + "Assembled real Create train ["
                    + result.train().trainId() + "] at " + result.station().id() + " with "
                    + result.placed().size() + " preset block(s)").withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int buildRailwayRollingStockPreset(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        UUID segmentId = UuidArgument.getUuid(context, "segment");
        boolean fromStart = BoolArgumentType.getBool(context, "fromStart");
        UUID settlementId = UuidArgument.getUuid(context, "settlement");
        String preset = StringArgumentType.getString(context, "preset");
        String name = StringArgumentType.getString(context, "name");
        try {
            RailwayRollingStockService.TrainBuildResult result = service.rollingStock().buildTrain(
                    segmentId, fromStart, settlementId, preset, name, tick(source));
            source.sendSuccess(() -> Component.literal(PREFIX + "Assembled real Create train ["
                    + result.train().trainId() + "] from preset [" + preset + "] at "
                    + result.station().id() + " with " + result.placed().size() + " block(s)")
                    .withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException | IllegalArgumentException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int listRollingStockPresets(CommandContext<CommandSourceStack> context) {        CommandSourceStack source = context.getSource();
        RailwayService service = railwayServiceOrFail(source);
        if (service == null) {
            return 0;
        }
        RailwayRollingStockCatalog catalog = service.rollingStock().catalog();
        source.sendSuccess(() -> Component.literal(PREFIX + "Rolling-stock catalog v" + catalog.version()
                + " (default=" + catalog.defaultTrainPreset() + ")"), false);
        for (RailwayTrainPreset preset : catalog.trains()) {
            source.sendSuccess(() -> Component.literal(" - train [" + preset.id() + "] carriages="
                    + preset.carriages().size() + " path=" + catalog.totalPathLength(preset)), false);
        }
        for (RailwayCarriagePreset carriage : catalog.carriages()) {
            source.sendSuccess(() -> Component.literal(" - carriage [" + carriage.id() + "] "
                    + carriage.kind() + " length=" + carriage.length()), false);
        }
        return catalog.trains().size() + catalog.carriages().size();
    }

    private static int prepareRailwayScenario(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var settlements = settlementServiceOrFail(source);
        RailwayService railway = railwayServiceOrFail(source);
        if (settlements == null || railway == null) {
            return 0;
        }
        try {
            String message = RailwayScenarioService.prepare(settlements.worldData(), railway,
                    source.getServer(), tick(source));
            source.sendSuccess(() -> Component.literal(PREFIX + "Railway scenario: " + message)
                    .withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int prepareRailwayPTerminal(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var settlements = settlementServiceOrFail(source);
        RailwayService railway = railwayServiceOrFail(source);
        if (settlements == null || railway == null) {
            return 0;
        }
        try {
            String message = RailwayPTerminalScenarioService.prepare(settlements.worldData(), railway,
                    source.getServer(), tick(source));
            source.sendSuccess(() -> Component.literal(PREFIX + "P-terminal scenario: " + message)
                    .withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int prepareRailwayTurnout(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService railway = railwayServiceOrFail(source);
        if (railway == null) {
            return 0;
        }
        try {
            String report = RailwayTurnoutScenarioService.prepare(source.getServer(), railway);
            source.sendSuccess(() -> Component.literal(PREFIX + "Turnout scenario: " + report)
                    .withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int prepareRailwayLoop(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var settlements = settlementServiceOrFail(source);
        RailwayService railway = railwayServiceOrFail(source);
        if (settlements == null || railway == null) {
            return 0;
        }
        try {
            String message = RailwayLoopScenarioService.prepare(settlements.worldData(), railway,
                    source.getServer(), tick(source));
            source.sendSuccess(() -> Component.literal(PREFIX + "Loop scenario: " + message)
                    .withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int prepareRailwayCurve(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var settlements = settlementServiceOrFail(source);
        RailwayService railway = railwayServiceOrFail(source);
        if (settlements == null || railway == null) {
            return 0;
        }
        try {
            String message = RailwayCurveScenarioService.prepare(settlements.worldData(), railway,
                    source.getServer(), tick(source));
            source.sendSuccess(() -> Component.literal(PREFIX + "Curve scenario: " + message)
                    .withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int prepareRailwaySCurve(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var settlements = settlementServiceOrFail(source);
        RailwayService railway = railwayServiceOrFail(source);
        if (settlements == null || railway == null) {
            return 0;
        }
        try {
            String message = RailwaySCurveScenarioService.prepare(settlements.worldData(), railway,
                    source.getServer(), tick(source));
            source.sendSuccess(() -> Component.literal(PREFIX + "S-curve scenario: " + message)
                    .withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int prepareRailwayNetwork(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        var settlements = settlementServiceOrFail(source);
        RailwayService railway = railwayServiceOrFail(source);
        if (settlements == null || railway == null) {
            return 0;
        }
        try {
            String message = RailwayNetworkScenarioService.prepare(settlements.worldData(), railway,
                    source.getServer(), tick(source));
            source.sendSuccess(() -> Component.literal(PREFIX + "Network scenario: " + message)
                    .withStyle(ChatFormatting.GREEN), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int gateRailwayDispatch(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService railway = railwayServiceOrFail(source);
        if (railway == null) {
            return 0;
        }
        UUID train = UuidArgument.getUuid(context, "train");
        UUID station = UuidArgument.getUuid(context, "station");
        boolean reachable = railway.adapter().canApproachStation(train, station);
        String stationName = railway.adapter().station(station)
                .map(CreateRailwayAdapter.StationSnapshot::name).orElse("<unknown station>");
        source.sendSuccess(() -> Component.literal(PREFIX + "Live gate train " + train + " -> "
                + stationName + " (" + station + "): " + (reachable ? "ACCEPT" : "REJECT")
                + " trainPosition=" + railway.adapter().trainPosition(train)), false);
        return reachable ? 1 : 0;
    }

    private static int describeRailwayScenario(CommandContext<CommandSourceStack> context) {        CommandSourceStack source = context.getSource();
        RailwayService railway = railwayServiceOrFail(source);
        if (railway == null) {
            return 0;
        }
        String report = RailwayLoopScenarioService.describe(railway);
        if (report.equals("no loop scenario")) {
            report = RailwayCurveScenarioService.describe(railway);
        }
        if (report.equals("no curve scenario")) {
            report = RailwaySCurveScenarioService.describe(railway);
        }
        if (report.equals("no S-curve scenario")) {
            report = RailwayNetworkScenarioService.describe(railway);
        }
        if (report.equals("no network scenario")) {
            report = RailwayScenarioService.describe(railway);
        }
        final String finalReport = report;
        source.sendSuccess(() -> Component.literal(PREFIX + finalReport), false);
        return 1;
    }

    private static int trackCheckRailwayScenario(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService railway = railwayServiceOrFail(source);
        if (railway == null) {
            return 0;
        }
        String report = RailwayScenarioService.trackReport(railway, source.getLevel(),
                new BlockPos(IntegerArgumentType.getInteger(context, "x"),
                        IntegerArgumentType.getInteger(context, "y"),
                        IntegerArgumentType.getInteger(context, "z")));
        source.sendSuccess(() -> Component.literal(PREFIX + report), false);
        return 1;
    }

    private static int nodeReportRailwayScenario(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService railway = railwayServiceOrFail(source);
        if (railway == null) {
            return 0;
        }
        String report = RailwayScenarioService.nodeReport(railway, source.getLevel(),
                new BlockPos(IntegerArgumentType.getInteger(context, "x"),
                        IntegerArgumentType.getInteger(context, "y"),
                        IntegerArgumentType.getInteger(context, "z")));
        source.sendSuccess(() -> Component.literal(PREFIX + report), false);
        return 1;
    }

    private static int graphReportRailwayScenario(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService railway = railwayServiceOrFail(source);
        if (railway == null) {
            return 0;
        }
        BlockPos pos = new BlockPos(IntegerArgumentType.getInteger(context, "x"),
                IntegerArgumentType.getInteger(context, "y"),
                IntegerArgumentType.getInteger(context, "z"));
        String report = railway.adapter().trackGraphReport(source.getLevel().dimension(), pos, 200);
        source.sendSuccess(() -> Component.literal(PREFIX + report), false);
        return 1;
    }

    private static int approachReportRailwayScenario(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService railway = railwayServiceOrFail(source);
        if (railway == null) {
            return 0;
        }
        BlockPos pos = new BlockPos(IntegerArgumentType.getInteger(context, "x"),
                IntegerArgumentType.getInteger(context, "y"),
                IntegerArgumentType.getInteger(context, "z"));
        String report = railway.adapter().stationApproachReport(source.getLevel().dimension(), pos, 200);
        source.sendSuccess(() -> Component.literal(PREFIX + report), false);
        return 1;
    }

    private static java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions>
            suggestRollingStockPresets(CommandContext<CommandSourceStack> context,
                    com.mojang.brigadier.suggestion.SuggestionsBuilder builder) {
        RailwayService service = RailwayService.current().orElse(null);
        if (service != null) {
            for (RailwayTrainPreset preset : service.rollingStock().catalog().trains()) {
                builder.suggest(preset.id());
            }
        }
        return builder.buildFuture();
    }

    private static BlockPos readPosition(CommandContext<CommandSourceStack> context, String x,
            String y, String z) {
        return new BlockPos(IntegerArgumentType.getInteger(context, x),
                IntegerArgumentType.getInteger(context, y),
                IntegerArgumentType.getInteger(context, z));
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

    private static CompletableFuture<Suggestions> suggestInfrastructureDefinitions(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        InfrastructureService.current().ifPresent(service -> {
            for (InfrastructureDefinition definition : service.registry().definitions()) {
                builder.suggest(definition.id().toString());
            }
        });
        return builder.buildFuture();
    }

    private static CompletableFuture<Suggestions> suggestInfrastructureCategories(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        for (InfrastructureCategory category : InfrastructureCategory.values()) {
            builder.suggest(category.id());
        }
        return builder.buildFuture();
    }

    private static CompletableFuture<Suggestions> suggestInfrastructureProjects(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        InfrastructureService.current().ifPresent(service -> {
            for (InfrastructureProject project : service.projects()) {
                builder.suggest(project.id().toString());
            }
        });
        return builder.buildFuture();
    }

    private static CompletableFuture<Suggestions> suggestNpcs(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        SettlementService.current().ifPresent(service -> {
            for (NpcRecord npc : service.worldData().npcs()) {
                builder.suggest(npc.id().toString());
            }
        });
        return builder.buildFuture();
    }

    private static InfrastructureService infrastructureServiceOrFail(CommandSourceStack source) {
        Optional<InfrastructureService> service = InfrastructureService.current();
        if (service.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Infrastructure service is not loaded"));
            return null;
        }
        return service.get();
    }

    private static CompletableFuture<Suggestions> suggestLogisticsRequests(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        LogisticsService.current().ifPresent(service -> {
            for (LogisticsRequest request : service.list()) {
                builder.suggest(request.id().toString());
            }
        });
        return builder.buildFuture();
    }

    private static RailwayService railwayServiceOrFail(CommandSourceStack source) {
        Optional<RailwayService> service = RailwayService.current();
        if (service.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Railway service is not loaded"));
            return null;
        }
        return service.get();
    }

    private static long tick(CommandSourceStack source) {
        return source.getServer().overworld().getGameTime();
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

    private static CompletableFuture<Suggestions> suggestConflictTypes(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        for (ConflictType type : ConflictType.values()) {
            builder.suggest(type.name().toLowerCase(java.util.Locale.ROOT));
        }
        return builder.buildFuture();
    }

    private static CompletableFuture<Suggestions> suggestWaypointCategories(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        for (WaypointCategory category : WaypointCategory.values()) {
            builder.suggest(category.id());
        }
        return builder.buildFuture();
    }

    private static CompletableFuture<Suggestions> suggestTransportModes(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        for (ResourceLocation mode : TransportModes.known()) {
            builder.suggest(mode.toString());
        }
        return builder.buildFuture();
    }

    private static CompletableFuture<Suggestions> suggestWaypoints(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        WaypointService.current().ifPresent(service -> {
            for (Waypoint waypoint : service.list()) {
                builder.suggest(waypoint.id().toString());
            }
        });
        return builder.buildFuture();
    }

    private static CompletableFuture<Suggestions> suggestSettlements(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder) {
        SettlementService.current().ifPresent(service -> {
            for (SettlementRecord record : service.list()) {
                builder.suggest(record.id().toString());
            }
        });
        return builder.buildFuture();
    }

    private static WaypointService waypointServiceOrFail(CommandSourceStack source) {
        Optional<WaypointService> service = WaypointService.current();
        if (service.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Waypoint service is not loaded"));
            return null;
        }
        return service.get();
    }

    private static NetworkService networkServiceOrFail(CommandSourceStack source) {
        Optional<NetworkService> service = NetworkService.current();
        if (service.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Network service is not loaded"));
            return null;
        }
        return service.get();
    }

    private static RouteService routeServiceOrFail(CommandSourceStack source) {
        Optional<RouteService> service = RouteService.current();
        if (service.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Route service is not loaded"));
            return null;
        }
        return service.get();
    }

    private static LogisticsService logisticsServiceOrFail(CommandSourceStack source) {
        Optional<LogisticsService> service = LogisticsService.current();
        if (service.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Logistics service is not loaded"));
            return null;
        }
        return service.get();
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

    private static boolean legacyGenerationBlocked(CommandSourceStack source, UUID settlementId) {
        SettlementService service = SettlementService.current().orElse(null);
        if (service == null || settlementId == null) return false;
        if (service.worldData().settlementBlueprintArchive(settlementId).isPresent()) {
            source.sendFailure(Component.literal(PREFIX + "Legacy layout generation blocked: settlement "
                    + settlementId + " uses Settlement Generation 2 (persisted blueprint archive active). "
                    + "Use newfrontiers cityplan inspect/status/planbarn/prepare/buildplot; do not run a second "
                    + "legacy planner against a Gen2 settlement. Existing legacy settlements without a blueprint remain supported."));
            return true;
        }
        return false;
    }

    private static void sendDetail(CommandSourceStack source, String key, String value) {
        source.sendSuccess(() -> Component.literal("  " + key + ": " + value), false);
    }

    private enum InfrastructureProjectAction {
        APPROVE,
        PAUSE,
        RESUME,
        CANCEL,
        RETRY,
        ADVANCE
    }
}

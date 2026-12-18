// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.warfare;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.core.commands.NewFrontiersCommands;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

public final class FactionWarfareCommands {
    private static final String PREFIX = "[New Frontiers] ";
    private static final int PERMISSION_LEVEL = 2;

    private FactionWarfareCommands() {
    }

    private static boolean hasPermission(CommandSourceStack source) {
        return source.hasPermission(PERMISSION_LEVEL);
    }

    private static FactionWarfareService serviceOrFail(CommandSourceStack source) {
        FactionWarfareService service = FactionWarfareService.current().orElse(null);
        if (service == null) source.sendFailure(Component.literal(PREFIX + "Faction warfare service is not loaded"));
        return service;
    }

    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        return Commands.literal("warfare")
                .requires(FactionWarfareCommands::hasPermission)
                .then(Commands.literal("status").executes(FactionWarfareCommands::status))
                .then(Commands.literal("relation")
                        .then(Commands.literal("list").executes(FactionWarfareCommands::relationList))
                        .then(Commands.literal("inspect")
                                .then(Commands.argument("a", ResourceLocationArgument.id())
                                        .then(Commands.argument("b", ResourceLocationArgument.id())
                                                .executes(FactionWarfareCommands::relationInspect)))))
                .then(Commands.literal("war")
                        .then(Commands.literal("list").executes(FactionWarfareCommands::warList))
                        .then(Commands.literal("inspect")
                                .then(Commands.argument("id", UuidArgument.uuid())
                                        .executes(FactionWarfareCommands::warInspect)))
                        .then(Commands.literal("declare")
                                .then(Commands.argument("attacker", ResourceLocationArgument.id())
                                        .then(Commands.argument("defender", ResourceLocationArgument.id())
                                                .then(Commands.argument("cause", StringArgumentType.string())
                                                        .executes(FactionWarfareCommands::warDeclare)))))
                        .then(Commands.literal("ceasefire")
                                .then(Commands.argument("id", UuidArgument.uuid())
                                        .executes(FactionWarfareCommands::warCeasefire)))
                        .then(Commands.literal("peace")
                                .then(Commands.argument("id", UuidArgument.uuid())
                                        .executes(FactionWarfareCommands::warPeace))))
                .then(Commands.literal("campaign")
                        .then(Commands.literal("list").executes(FactionWarfareCommands::campaignList))
                        .then(Commands.literal("inspect")
                                .then(Commands.argument("id", UuidArgument.uuid())
                                        .executes(FactionWarfareCommands::campaignInspect)))
                        .then(Commands.literal("create")
                                .then(Commands.argument("attacker", ResourceLocationArgument.id())
                                        .then(Commands.argument("defender", ResourceLocationArgument.id())
                                                .then(Commands.argument("settlement", UuidArgument.uuid())
                                                        .executes(FactionWarfareCommands::campaignCreate)))))
                        .then(Commands.literal("cancel")
                                .then(Commands.argument("id", UuidArgument.uuid())
                                        .executes(FactionWarfareCommands::campaignCancel))))
                .then(Commands.literal("formation")
                        .then(Commands.literal("list").executes(FactionWarfareCommands::formationList))
                        .then(Commands.literal("inspect")
                                .then(Commands.argument("id", UuidArgument.uuid())
                                        .executes(FactionWarfareCommands::formationInspect)))
                        .then(Commands.literal("mobilize")
                                .then(Commands.argument("faction", ResourceLocationArgument.id())
                                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                                .then(Commands.argument("max", IntegerArgumentType.integer(1, 16))
                                                        .executes(FactionWarfareCommands::formationMobilize)))))
                        .then(Commands.literal("disband")
                                .then(Commands.argument("id", UuidArgument.uuid())
                                        .executes(FactionWarfareCommands::formationDisband))))
                .then(Commands.literal("battle")
                        .then(Commands.literal("list").executes(FactionWarfareCommands::battleList))
                        .then(Commands.literal("inspect")
                                .then(Commands.argument("id", UuidArgument.uuid())
                                        .executes(FactionWarfareCommands::battleInspect))))
                .then(Commands.literal("doctrine")
                        .then(Commands.argument("faction", ResourceLocationArgument.id())
                                .then(Commands.argument("doctrine", StringArgumentType.string())
                                        .executes(FactionWarfareCommands::doctrineSet))))
                .then(Commands.literal("occupation")
                        .then(Commands.literal("list").executes(FactionWarfareCommands::occupationList)));
    }

    private static int status(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        FactionWarfareService service = serviceOrFail(source);
        if (service == null) return 0;
        var m = service.metrics();
        source.sendSuccess(() -> Component.literal(PREFIX + "Faction warfare: wars=" + m.wars()
                + " campaigns=" + m.campaigns() + " formations=" + m.formations()
                + " battles=" + m.battles() + " declared=" + m.warsDeclared()
                + " created=" + m.campaignsCreated() + " mobilized=" + m.formationsMobilized()
                + " captured=" + m.settlementsCaptured() + " failed=" + m.failedTicks()
                + " lastTickUs=" + m.lastTickMicros() + " worstTickUs=" + m.worstTickMicros()), false);
        return 1;
    }

    private static int relationList(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        NewFrontiersWorldData data = com.newfrontiers.settlement.SettlementService.current().orElseThrow().worldData();
        var relations = data.factionRelations();
        source.sendSuccess(() -> Component.literal(PREFIX + "Faction relations (" + relations.size() + "):"), false);
        for (var relation : relations) {
            source.sendSuccess(() -> Component.literal("  " + relation.blocA() + " <-> " + relation.blocB()
                    + " state=" + relation.state() + " score=" + relation.relationScore()
                    + " war=" + relation.warId()), false);
        }
        return relations.size();
    }

    private static int relationInspect(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        NewFrontiersWorldData data = com.newfrontiers.settlement.SettlementService.current().orElseThrow().worldData();
        ResourceLocation a = ResourceLocationArgument.getId(context, "a");
        ResourceLocation b = ResourceLocationArgument.getId(context, "b");
        var relation = data.factionRelations().stream()
                .filter(r -> (r.blocA().equals(a) && r.blocB().equals(b))
                        || (r.blocA().equals(b) && r.blocB().equals(a)))
                .findFirst();
        if (relation.isEmpty()) {
            source.sendSuccess(() -> Component.literal(PREFIX + "No stored relation for " + a + " <-> " + b), false);
            return 0;
        }
        source.sendSuccess(() -> Component.literal(PREFIX + relation.get().blocA() + " <-> "
                + relation.get().blocB() + " state=" + relation.get().state()
                + " score=" + relation.get().relationScore() + " war=" + relation.get().warId()
                + " reason=" + relation.get().reason()), false);
        return 1;
    }

    private static int warList(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        NewFrontiersWorldData data = com.newfrontiers.settlement.SettlementService.current().orElseThrow().worldData();
        var wars = data.wars();
        source.sendSuccess(() -> Component.literal(PREFIX + "Wars (" + wars.size() + "):"), false);
        for (var war : wars) {
            source.sendSuccess(() -> Component.literal("  [" + war.id() + "] " + war.aggressorFaction()
                    + " vs " + war.defenderFaction() + " status=" + war.status() + " cause=" + war.cause()
                    + " outcome=" + war.outcome() + " campaigns=" + war.campaignIds()), false);
        }
        return wars.size();
    }

    private static int warInspect(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        FactionWarfareService service = serviceOrFail(source);
        if (service == null) return 0;
        try {
            WarRecord war = service.data().war(UuidArgument.getUuid(context, "id"))
                    .orElseThrow(() -> new SettlementDataException("unknown war"));
            source.sendSuccess(() -> Component.literal(PREFIX + "War [" + war.id() + "] "
                    + war.aggressorFaction() + " vs " + war.defenderFaction() + " status=" + war.status()
                    + " cause=" + war.cause() + " outcome=" + war.outcome() + " campaigns="
                    + war.campaignIds() + " " + war.message()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int warDeclare(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        FactionWarfareService service = serviceOrFail(source);
        if (service == null) return 0;
        try {
            ResourceLocation attacker = ResourceLocationArgument.getId(context, "attacker");
            ResourceLocation defender = ResourceLocationArgument.getId(context, "defender");
            WarRecord.WarCause cause = WarRecord.WarCause.valueOf(
                    StringArgumentType.getString(context, "cause").trim().toUpperCase(java.util.Locale.ROOT));
            service.declareWarAdmin(attacker, defender, cause, source.getServer().overworld().getGameTime());
            source.sendSuccess(() -> Component.literal(PREFIX + "Declared war: " + attacker + " vs " + defender), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int warCeasefire(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        FactionWarfareService service = serviceOrFail(source);
        if (service == null) return 0;
        try {
            service.ceasefire(UuidArgument.getUuid(context, "id"), source.getServer().overworld().getGameTime());
            source.sendSuccess(() -> Component.literal(PREFIX + "Ceasefire applied"), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int warPeace(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        FactionWarfareService service = serviceOrFail(source);
        if (service == null) return 0;
        try {
            service.peace(UuidArgument.getUuid(context, "id"), source.getServer().overworld().getGameTime());
            source.sendSuccess(() -> Component.literal(PREFIX + "Peace concluded"), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int campaignList(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        NewFrontiersWorldData data = com.newfrontiers.settlement.SettlementService.current().orElseThrow().worldData();
        var campaigns = data.campaigns();
        source.sendSuccess(() -> Component.literal(PREFIX + "Campaigns (" + campaigns.size() + "):"), false);
        for (var campaign : campaigns) {
            source.sendSuccess(() -> Component.literal("  [" + campaign.id() + "] " + campaign.attackerFaction()
                    + " -> " + campaign.defenderFaction() + " status=" + campaign.status()
                    + " target=" + campaign.targetSettlementId() + " progress="
                    + campaign.occupationProgressTicks() + "/" + campaign.occupationRequiredTicks()
                    + " " + campaign.message()), false);
        }
        return campaigns.size();
    }

    private static int campaignInspect(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        FactionWarfareService service = serviceOrFail(source);
        if (service == null) return 0;
        try {
            CampaignRecord campaign = service.data().campaign(UuidArgument.getUuid(context, "id"))
                    .orElseThrow(() -> new SettlementDataException("unknown campaign"));
            source.sendSuccess(() -> Component.literal(PREFIX + "Campaign [" + campaign.id() + "] "
                    + campaign.attackerFaction() + " -> " + campaign.defenderFaction()
                    + " status=" + campaign.status() + " target=" + campaign.targetSettlementId()
                    + " progress=" + campaign.occupationProgressTicks() + "/"
                    + campaign.occupationRequiredTicks() + " formations=" + campaign.formationIds()
                    + " " + campaign.message()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int campaignCreate(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        FactionWarfareService service = serviceOrFail(source);
        if (service == null) return 0;
        try {
            service.declareWarAdmin(ResourceLocationArgument.getId(context, "attacker"),
                    ResourceLocationArgument.getId(context, "defender"),
                    WarRecord.WarCause.ADMINISTRATIVE, source.getServer().overworld().getGameTime());
            source.sendSuccess(() -> Component.literal(PREFIX + "Created administrative war/campaign"), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int campaignCancel(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        FactionWarfareService service = serviceOrFail(source);
        if (service == null) return 0;
        try {
            service.cancelCampaign(UuidArgument.getUuid(context, "id"),
                    source.getServer().overworld().getGameTime());
            source.sendSuccess(() -> Component.literal(PREFIX + "Campaign cancelled"), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int formationList(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        NewFrontiersWorldData data = com.newfrontiers.settlement.SettlementService.current().orElseThrow().worldData();
        var formations = data.militaryFormations();
        source.sendSuccess(() -> Component.literal(PREFIX + "Military formations (" + formations.size() + "):"), false);
        for (var formation : formations) {
            source.sendSuccess(() -> Component.literal("  [" + formation.id() + "] faction="
                    + formation.factionId() + " type=" + formation.type() + " status=" + formation.status()
                    + " members=" + formation.members().size() + " vehicles=" + formation.vehicleIds().size()
                    + " artillery=" + formation.artilleryIds().size() + " command=" + formation.currentCommand()
                    + " campaign=" + formation.currentCampaignId()), false);
        }
        return formations.size();
    }

    private static int formationInspect(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        FactionWarfareService service = serviceOrFail(source);
        if (service == null) return 0;
        try {
            MilitaryFormationRecord formation = service.data().militaryFormation(UuidArgument.getUuid(context, "id"))
                    .orElseThrow(() -> new SettlementDataException("unknown military formation"));
            source.sendSuccess(() -> Component.literal(PREFIX + "Formation [" + formation.id() + "] faction="
                    + formation.factionId() + " type=" + formation.type() + " status=" + formation.status()
                    + " home=" + formation.homeSettlementId() + " members=" + formation.members().size()
                    + " vehicles=" + formation.vehicleIds() + " artillery=" + formation.artilleryIds()
                    + " command=" + formation.currentCommand() + " target=" + formation.targetPosition()
                    + " campaign=" + formation.currentCampaignId() + " casualties=" + formation.casualties()
                    + " lostVehicles=" + formation.lostVehicles() + " " + formation.message()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int formationMobilize(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        FactionWarfareService service = serviceOrFail(source);
        if (service == null) return 0;
        try {
            ResourceLocation faction = ResourceLocationArgument.getId(context, "faction");
            UUID settlementId = UuidArgument.getUuid(context, "settlement");
            int max = IntegerArgumentType.getInteger(context, "max");
            MilitaryFormationRecord formation = service.mobilizePublic(faction, settlementId,
                    source.getServer().overworld().getGameTime(), max);
            if (formation == null) {
                source.sendFailure(Component.literal(PREFIX + "No available resident manpower to mobilize"));
                return 0;
            }
            source.sendSuccess(() -> Component.literal(PREFIX + "Mobilized formation [" + formation.id()
                    + "] members=" + formation.members().size() + " vehicles=" + formation.vehicleIds().size()
                    + " artillery=" + formation.artilleryIds().size()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int formationDisband(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        FactionWarfareService service = serviceOrFail(source);
        if (service == null) return 0;
        try {
            UUID id = UuidArgument.getUuid(context, "id");
            MilitaryFormationRecord formation = service.data().militaryFormation(id)
                    .orElseThrow(() -> new SettlementDataException("unknown military formation"));
            service.disbandPublic(formation, source.getServer().overworld().getGameTime(), "administrative disband");
            source.sendSuccess(() -> Component.literal(PREFIX + "Formation disbanded: " + id), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int battleList(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        NewFrontiersWorldData data = com.newfrontiers.settlement.SettlementService.current().orElseThrow().worldData();
        var battles = data.battles();
        source.sendSuccess(() -> Component.literal(PREFIX + "Battles (" + battles.size() + "):"), false);
        for (var battle : battles) {
            source.sendSuccess(() -> Component.literal("  [" + battle.id() + "] " + battle.attackerFaction()
                    + " vs " + battle.defenderFaction() + " status=" + battle.status()
                    + " center=" + battle.center().toShortString() + " progress? " + battle.message()), false);
        }
        return battles.size();
    }

    private static int battleInspect(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        FactionWarfareService service = serviceOrFail(source);
        if (service == null) return 0;
        try {
            BattleRecord battle = service.data().battle(UuidArgument.getUuid(context, "id"))
                    .orElseThrow(() -> new SettlementDataException("unknown battle"));
            source.sendSuccess(() -> Component.literal(PREFIX + "Battle [" + battle.id() + "] "
                    + battle.attackerFaction() + " vs " + battle.defenderFaction() + " status="
                    + battle.status() + " center=" + battle.center().toShortString() + " r="
                    + battle.radius() + " formations=" + battle.formationIds() + " HQ="
                    + battle.forwardHeadquartersId() + " " + battle.message()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int occupationList(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        NewFrontiersWorldData data = com.newfrontiers.settlement.SettlementService.current().orElseThrow().worldData();
        var campaigns = data.campaigns().stream()
                .filter(c -> c.status() == CampaignRecord.CampaignStatus.SECURING
                        || c.status() == CampaignRecord.CampaignStatus.ENGAGING)
                .toList();
        source.sendSuccess(() -> Component.literal(PREFIX + "Active campaigns/occupations (" + campaigns.size() + "):"), false);
        for (var campaign : campaigns) {
            source.sendSuccess(() -> Component.literal("  [" + campaign.id() + "] " + campaign.attackerFaction()
                    + " -> " + campaign.defenderFaction() + " target=" + campaign.targetSettlementId()
                    + " progress=" + campaign.occupationProgressTicks() + "/"
                    + campaign.occupationRequiredTicks() + " " + campaign.message()), false);
        }
        return campaigns.size();
    }

    private static int doctrineSet(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        FactionWarfareService service = serviceOrFail(source);
        if (service == null) return 0;
        try {
            ResourceLocation faction = ResourceLocationArgument.getId(context, "faction");
            FactionDoctrineRecord.Doctrine doctrine = FactionDoctrineRecord.Doctrine.valueOf(
                    StringArgumentType.getString(context, "doctrine").trim().toUpperCase(java.util.Locale.ROOT));
            service.setDoctrine(faction, doctrine, source.getServer().overworld().getGameTime());
            source.sendSuccess(() -> Component.literal(PREFIX + "Doctrine set: " + faction + " = " + doctrine), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }
}

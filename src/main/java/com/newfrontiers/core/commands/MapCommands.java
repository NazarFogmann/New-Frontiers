// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.commands;

import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.newfrontiers.cartography.CartographyService;
import com.newfrontiers.cartography.FactionTerritory;
import com.newfrontiers.cartography.MapMarker;
import com.newfrontiers.cartography.MapSnapshot;
import com.newfrontiers.cartography.TerritoryBoundary;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementService;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/** Administrative and diagnostic commands for authoritative cartography and territory. */
public final class MapCommands {
    private static final String PREFIX = "[New Frontiers] ";

    private MapCommands() {
    }

    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        return Commands.literal("map")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("status").executes(MapCommands::status))
                .then(Commands.literal("markers").executes(MapCommands::markers))
                .then(Commands.literal("reconcile").executes(MapCommands::reconcile))
                .then(Commands.literal("clients").executes(MapCommands::clients))
                .then(Commands.literal("resync")
                        .then(Commands.argument("player", StringArgumentType.word())
                                .executes(MapCommands::resync)))
                .then(Commands.literal("territory")
                        .then(Commands.literal("list").executes(MapCommands::territoryList))
                        .then(Commands.literal("validate").executes(MapCommands::territoryValidate))
                        .then(Commands.literal("inspect")
                                .then(Commands.argument("id", UuidArgument.uuid())
                                        .executes(MapCommands::territoryInspect)))
                        .then(Commands.literal("create")
                                .then(Commands.argument("faction", StringArgumentType.string())
                                        .then(Commands.argument("x1", IntegerArgumentType.integer(-1875000, 1875000))
                                                .then(Commands.argument("z1", IntegerArgumentType.integer(-1875000, 1875000))
                                                        .then(Commands.argument("x2", IntegerArgumentType.integer(-1875000, 1875000))
                                                                .then(Commands.argument("z2", IntegerArgumentType.integer(-1875000, 1875000))
                                                                        .executes(context -> territoryCreate(context, "minecraft:overworld"))
                                                                        .then(Commands.argument("dimension", ResourceLocationArgument.id())
                                                                                .executes(context -> territoryCreate(context,
                                                                                        ResourceLocationArgument.getId(context, "dimension").toString())))))))))
                        .then(Commands.literal("transfer")
                                .then(Commands.argument("id", UuidArgument.uuid())
                                        .then(Commands.argument("faction", StringArgumentType.string())
                                                .executes(MapCommands::territoryTransfer))))
                        .then(Commands.literal("setactive")
                                .then(Commands.argument("id", UuidArgument.uuid())
                                        .then(Commands.argument("active", BoolArgumentType.bool())
                                                .executes(MapCommands::territorySetActive))))
                        .then(Commands.literal("delete")
                                .then(Commands.argument("id", UuidArgument.uuid())
                                        .executes(MapCommands::territoryDelete))));
    }

    private static CartographyService serviceOrFail(CommandSourceStack source) {
        var service = CartographyService.current().orElse(null);
        if (service == null) {
            source.sendFailure(Component.literal(PREFIX + "Cartography service is not loaded"));
        }
        return service;
    }

    private static int status(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        CartographyService service = serviceOrFail(source);
        if (service == null) return 0;
        NewFrontiersWorldData data = service.data();
        MapSnapshot snapshot = service.snapshot();
        long activeTerritories = data.factionTerritories().stream().filter(FactionTerritory::active).count();
        source.sendSuccess(() -> Component.literal(PREFIX + "Map status: revision=" + data.mapRevision()
                + " publishedRevision=" + service.publishedRevision()
                + " markers=" + snapshot.markers().size()
                + " territories=" + activeTerritories
                + " totalTerritoryRecords=" + data.factionTerritories().size()
                + " onlineClients=" + service.clientStatuses().size()
                + " " + service.metricsSummary()), false);
        return 1;
    }

    private static int markers(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        CartographyService service = serviceOrFail(source);
        if (service == null) return 0;
        MapSnapshot snapshot = service.snapshot();
        source.sendSuccess(() -> Component.literal(PREFIX + "Map markers (" + snapshot.markers().size()
                + ", revision " + snapshot.revision() + "):"), false);
        for (MapMarker marker : snapshot.markers()) {
            source.sendSuccess(() -> Component.literal("  [" + marker.settlementId() + "] dim=" + marker.dimensionId()
                    + " pos=" + marker.x() + "," + marker.y() + "," + marker.z()
                    + " name=" + marker.name() + " faction=" + marker.factionId()
                    + " factionName=" + marker.factionName() + " category=" + marker.category()
                    + " stage=" + marker.stage() + " state=" + marker.lifecycleState()
                    + " color=#" + String.format("%06X", marker.colorArgb() & 0x00FFFFFF)
                    + " symbol=" + marker.symbol() + " label=" + marker.label()), false);
        }
        return snapshot.markers().size();
    }

    private static int reconcile(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        CartographyService service = serviceOrFail(source);
        if (service == null) return 0;
        int packets = service.reconcileNow();
        source.sendSuccess(() -> Component.literal(PREFIX + "Map reconcile complete: revision="
                + service.publishedRevision() + " packetsQueued=" + packets), false);
        return 1;
    }

    private static int clients(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        CartographyService service = serviceOrFail(source);
        if (service == null) return 0;
        Map<UUID, String> statuses = service.clientStatuses();
        source.sendSuccess(() -> Component.literal(PREFIX + "Map clients (" + statuses.size() + "):"), false);
        for (Map.Entry<UUID, String> entry : statuses.entrySet()) {
            source.sendSuccess(() -> Component.literal("  " + entry.getKey() + " " + entry.getValue()), false);
        }
        return statuses.size();
    }

    private static int resync(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        CartographyService service = serviceOrFail(source);
        if (service == null) return 0;
        String name = StringArgumentType.getString(context, "player");
        ServerPlayer target = source.getServer().getPlayerList().getPlayerByName(name);
        if (target == null) {
            source.sendFailure(Component.literal(PREFIX + "Player is not online: " + name));
            return 0;
        }
        service.forceResync(target);
        source.sendSuccess(() -> Component.literal(PREFIX + "Map snapshot resync queued for " + name
                + " revision=" + service.publishedRevision()), false);
        return 1;
    }

    private static int territoryList(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        CartographyService service = serviceOrFail(source);
        if (service == null) return 0;
        List<FactionTerritory> territories = service.data().factionTerritories();
        source.sendSuccess(() -> Component.literal(PREFIX + "Faction territories (" + territories.size() + "):"), false);
        for (FactionTerritory territory : territories) {
            source.sendSuccess(() -> Component.literal("  [" + territory.id() + "] owner="
                    + territory.ownerFactionId() + " dim=" + territory.dimensionId()
                    + " chunks=" + territory.chunkCells().size() + " active=" + territory.active()
                    + " revision=" + territory.revision() + " source=" + territory.source()), false);
        }
        return territories.size();
    }

    private static int territoryInspect(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        CartographyService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID id = UuidArgument.getUuid(context, "id");
        FactionTerritory territory = service.data().factionTerritory(id).orElse(null);
        if (territory == null) {
            source.sendFailure(Component.literal(PREFIX + "Unknown territory: " + id));
            return 0;
        }
        Map<Long, String> owners = TerritoryBoundary.ownershipMap(service.data().factionTerritories(),
                territory.dimensionId());
        TerritoryBoundary.Summary summary = TerritoryBoundary.summarize(owners);
        source.sendSuccess(() -> Component.literal(PREFIX + "Territory [" + territory.id() + "] owner="
                + territory.ownerFactionId() + " dim=" + territory.dimensionId()
                + " active=" + territory.active() + " revision=" + territory.revision()
                + " createdTick=" + territory.createdTick() + " updatedTick=" + territory.updatedTick()
                + " cells=" + territory.chunkCells().size() + " source=" + territory.source()), false);
        source.sendSuccess(() -> Component.literal("  dimensionSummary cells=" + summary.cells()
                + " boundarySegments=" + summary.boundarySegments()
                + " unclaimedBorders=" + summary.holesOrUnclaimedBorders()
                + " interFactionBorders=" + summary.interFactionBorders()), false);
        return 1;
    }

    private static int territoryValidate(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        CartographyService service = serviceOrFail(source);
        if (service == null) return 0;
        List<String> lines = service.validateTerritories();
        for (String line : lines) {
            source.sendSuccess(() -> Component.literal(PREFIX + line), false);
        }
        return lines.size();
    }

    private static int territoryCreate(CommandContext<CommandSourceStack> context, String dimension) {
        CommandSourceStack source = context.getSource();
        CartographyService service = serviceOrFail(source);
        if (service == null) return 0;
        String faction = StringArgumentType.getString(context, "faction");
        int x1 = IntegerArgumentType.getInteger(context, "x1");
        int z1 = IntegerArgumentType.getInteger(context, "z1");
        int x2 = IntegerArgumentType.getInteger(context, "x2");
        int z2 = IntegerArgumentType.getInteger(context, "z2");
        try {
            FactionTerritory created = service.createTerritory(faction, dimension, x1, z1, x2, z2, "admin:create");
            int packets = service.reconcileNow();
            source.sendSuccess(() -> Component.literal(PREFIX + "Created territory [" + created.id()
                    + "] owner=" + created.ownerFactionId() + " dim=" + created.dimensionId()
                    + " chunks=" + created.chunkCells().size() + " revision=" + created.revision()
                    + " mapRevision=" + service.data().mapRevision() + " packets=" + packets), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "Territory create failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int territoryTransfer(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        CartographyService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID id = UuidArgument.getUuid(context, "id");
        String faction = StringArgumentType.getString(context, "faction");
        try {
            FactionTerritory updated = service.transferTerritory(id, faction, "admin:transfer");
            int packets = service.reconcileNow();
            source.sendSuccess(() -> Component.literal(PREFIX + "Territory [" + updated.id() + "] owner="
                    + updated.ownerFactionId() + " revision=" + updated.revision()
                    + " mapRevision=" + service.data().mapRevision() + " packets=" + packets), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "Territory transfer failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int territorySetActive(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        CartographyService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID id = UuidArgument.getUuid(context, "id");
        boolean active = BoolArgumentType.getBool(context, "active");
        try {
            FactionTerritory updated = service.setTerritoryActive(id, active, "admin:setactive");
            int packets = service.reconcileNow();
            source.sendSuccess(() -> Component.literal(PREFIX + "Territory [" + updated.id() + "] active="
                    + updated.active() + " revision=" + updated.revision()
                    + " mapRevision=" + service.data().mapRevision() + " packets=" + packets), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "Territory setactive failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int territoryDelete(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        CartographyService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID id = UuidArgument.getUuid(context, "id");
        try {
            FactionTerritory removed = service.deleteTerritory(id);
            int packets = service.reconcileNow();
            source.sendSuccess(() -> Component.literal(PREFIX + "Deleted territory [" + removed.id()
                    + "] mapRevision=" + service.data().mapRevision() + " packets=" + packets), false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "Territory delete failed: " + e.getMessage()));
            return 0;
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.production;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.persistence.ProductionOwnershipTransferRecord;
import com.newfrontiers.core.persistence.ProductionSiteRecord;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

/** Administrative diagnostics and bounded actions for Generation 2.9 production sites. */
public final class ProductionCommands {
    private static final String PREFIX = "[New Frontiers] ";
    private static final int PERMISSION_LEVEL = 2;

    private ProductionCommands() {
    }

    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        return Commands.literal("production")
                .requires(source -> source.hasPermission(PERMISSION_LEVEL))
                .then(Commands.literal("list").executes(ProductionCommands::list))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(ProductionCommands::inspect)))
                .then(Commands.literal("create")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .then(Commands.argument("type", ResourceLocationArgument.id())
                                        .then(Commands.argument("x", IntegerArgumentType.integer(-30000000, 30000000))
                                                .then(Commands.argument("y", IntegerArgumentType.integer(-30000000, 30000000))
                                                        .then(Commands.argument("z", IntegerArgumentType.integer(-30000000, 30000000))
                                                                .executes(ProductionCommands::create)))))))
                .then(Commands.literal("construct")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .then(Commands.argument("type", ResourceLocationArgument.id())
                                        .then(Commands.argument("x", IntegerArgumentType.integer(-30000000, 30000000))
                                                .then(Commands.argument("y", IntegerArgumentType.integer(-30000000, 30000000))
                                                        .then(Commands.argument("z", IntegerArgumentType.integer(-30000000, 30000000))
                                                                .executes(ProductionCommands::construct)))))))
                .then(Commands.literal("propose")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .executes(ProductionCommands::propose)))
                .then(Commands.literal("diagnose")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(ProductionCommands::diagnose)))
                .then(Commands.literal("repair")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(ctx -> repair(ctx, 64))
                                .then(Commands.argument("blocks", IntegerArgumentType.integer(1, 4096))
                                        .executes(ctx -> repair(ctx, IntegerArgumentType.getInteger(ctx, "blocks"))))))
                .then(Commands.literal("reconcile").executes(ProductionCommands::reconcile))
                .then(Commands.literal("transfers").executes(ProductionCommands::transfers))
                .then(Commands.literal("metrics").executes(ProductionCommands::metrics));
    }

    private static ProductionSiteService serviceOrFail(CommandSourceStack source) {
        ProductionSiteService service = ProductionSiteService.current().orElse(null);
        if (service == null) {
            source.sendFailure(Component.literal(PREFIX + "Production service is not loaded"));
        }
        return service;
    }

    private static int list(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ProductionSiteService service = serviceOrFail(source);
        if (service == null) return 0;
        NewFrontiersWorldData data = service.data();
        List<ProductionSiteRecord> sites = data.productionSites();
        source.sendSuccess(() -> Component.literal(PREFIX + "Production sites (" + sites.size() + "):"), false);
        for (ProductionSiteRecord site : sites) {
            source.sendSuccess(() -> Component.literal("  " + site.id() + " type=" + site.typeId()
                    + " status=" + site.status() + " owner=" + site.ownerSettlementId()
                    + " faction=" + site.factionId() + " " + site.dimension() + "@"
                    + site.position().toShortString() + " workers=" + site.workerCount()
                    + " inventory=" + site.inventoryTotal() + " rev=" + site.ownershipRevision()), false);
        }
        return 1;
    }

    private static int inspect(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ProductionSiteService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID id = UuidArgument.getUuid(context, "id");
        ProductionSiteRecord site = service.data().productionSite(id).orElse(null);
        if (site == null) {
            source.sendFailure(Component.literal(PREFIX + "Unknown production site: " + id));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(PREFIX + "Production site " + site.id()
                + " type=" + site.typeId() + " building=" + site.buildingId() + " rotation=" + site.rotation()
                + " status=" + site.status() + " faction=" + site.factionId() + " owner="
                + site.ownerSettlementId() + " culture=" + site.cultureId() + " dimension=" + site.dimension()
                + " pos=" + site.position().toShortString()), false);
        source.sendSuccess(() -> Component.literal("  revisions site=" + site.siteRevision()
                + " ownership=" + site.ownershipRevision() + " workers=" + site.workerNpcIds()
                + " jobs=" + site.workplaceJobs() + " dorm=" + site.dormitoryCapacity()
                + " storage=" + site.storageCapacity()), false);
        source.sendSuccess(() -> Component.literal("  inventory=" + site.inventory()
                + " copperRemainder=" + site.copperRemainder()
                + " productionRemainder=" + site.productionRemainder()
                + " days processed=" + site.lastProcessedDay()
                + " transfer=" + site.lastTransferDay() + " pending=" + site.pendingTransferDay()
                + " compactedThrough=" + site.receiptsCompactedThroughDay()), false);
        long beds = service.data().bedReservations().stream()
                .filter(reservation -> reservation.active()
                        && site.workerNpcIds().contains(reservation.npcId())).count();
        source.sendSuccess(() -> Component.literal("  workerBeds=" + beds + " message=" + site.message()), false);
        source.sendSuccess(() -> Component.literal("  lastTransferRecord=" + site.lastTransferRecord()
                + " message=" + site.message() + " ticks created/updated=" + site.createdTick()
                + "/" + site.updatedTick()), false);
        return 1;
    }

    private static int create(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ProductionSiteService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID settlement = UuidArgument.getUuid(context, "settlement");
        ResourceLocation type = ResourceLocationArgument.getId(context, "type");
        BlockPos position = new BlockPos(
                IntegerArgumentType.getInteger(context, "x"),
                IntegerArgumentType.getInteger(context, "y"),
                IntegerArgumentType.getInteger(context, "z"));
        try {
            ProductionSiteRecord site = service.createSite(settlement, type, position);
            source.sendSuccess(() -> Component.literal(PREFIX + "Created production site " + site.id()
                    + " type=" + site.typeId() + " at " + site.dimension() + "@"
                    + site.position().toShortString()), false);
            return 1;
        } catch (SettlementDataException | RuntimeException e) {
            source.sendFailure(Component.literal(PREFIX + "Production site creation failed: "
                    + e.getMessage()));
            return 0;
        }
    }

    private static int construct(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ProductionSiteService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID settlement = UuidArgument.getUuid(context, "settlement");
        ResourceLocation type = ResourceLocationArgument.getId(context, "type");
        BlockPos position = new BlockPos(
                IntegerArgumentType.getInteger(context, "x"),
                IntegerArgumentType.getInteger(context, "y"),
                IntegerArgumentType.getInteger(context, "z"));
        try {
            ProductionSiteRecord site = service.requestConstruction(source, settlement, type, position);
            source.sendSuccess(() -> Component.literal(PREFIX + "Construction requested for production site "
                    + site.id() + " type=" + site.typeId() + " status=" + site.status()
                    + " at " + site.position().toShortString()), false);
            return 1;
        } catch (SettlementDataException | RuntimeException e) {
            source.sendFailure(Component.literal(PREFIX + "Production construction request failed: "
                    + e.getMessage()));
            return 0;
        }
    }

    private static int propose(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ProductionSiteService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID settlement = UuidArgument.getUuid(context, "settlement");
        var owner = service.data().get(settlement).orElse(null);
        if (owner == null) {
            source.sendFailure(Component.literal(PREFIX + "Unknown settlement " + settlement));
            return 0;
        }
        var need = service.organicProductionNeed(owner);
        if (need.isEmpty()) {
            source.sendSuccess(() -> Component.literal(PREFIX + "No justified production capacity deficit for "
                    + owner.name()), false);
            return 1;
        }
        source.sendSuccess(() -> Component.literal(PREFIX + "Justified production capacity need for "
                + owner.name() + ": " + need.get()), false);
        return 1;
    }

    private static int diagnose(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ProductionSiteService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID id = UuidArgument.getUuid(context, "id");
        try {
            ProductionStructureValidator.Inspection inspection = service.diagnoseSite(id);
            source.sendSuccess(() -> Component.literal(PREFIX + "Production site diagnosis " + id
                    + ": state=" + inspection.state() + " required=" + inspection.requiredBlocks()
                    + " mismatches=" + inspection.mismatches().size() + " message=" + inspection.message()),
                    false);
            int shown = 0;
            for (var mismatch : inspection.mismatches()) {
                if (shown++ >= 8) break;
                source.sendSuccess(() -> Component.literal("  missing/changed block at "
                        + mismatch.x() + "," + mismatch.y() + "," + mismatch.z() + " expected "
                        + mismatch.blockState()), false);
            }
            return 1;
        } catch (SettlementDataException | RuntimeException e) {
            source.sendFailure(Component.literal(PREFIX + "Production diagnosis failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int repair(CommandContext<CommandSourceStack> context, int blocks) {
        CommandSourceStack source = context.getSource();
        ProductionSiteService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID id = UuidArgument.getUuid(context, "id");
        try {
            var project = service.repairSite(id, blocks);
            if (project == null) {
                source.sendSuccess(() -> Component.literal(PREFIX + "Production site " + id
                        + " requires no repair; structure validates cleanly"), false);
                return 1;
            }
            var site = service.data().productionSite(id).orElse(null);
            source.sendSuccess(() -> Component.literal(PREFIX + "Production repair project "
                    + project.id() + " status=" + project.status() + " message=" + project.message()
                    + " siteStatus=" + (site == null ? "missing" : site.status())), false);
            return project.status().isTerminal() && project.status().name().equals("COMPLETED") ? 1 : 1;
        } catch (SettlementDataException | RuntimeException e) {
            source.sendFailure(Component.literal(PREFIX + "Production repair failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int reconcile(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ProductionSiteService service = serviceOrFail(source);
        if (service == null) return 0;
        service.runPass();
        source.sendSuccess(() -> Component.literal(PREFIX + "Production pass complete: "
                + service.metricsSummary()), false);
        return 1;
    }

    private static int transfers(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ProductionSiteService service = serviceOrFail(source);
        if (service == null) return 0;
        List<ProductionOwnershipTransferRecord> records = service.data().productionOwnershipTransfers();
        source.sendSuccess(() -> Component.literal(PREFIX + "Production ownership transfers ("
                + records.size() + "):"), false);
        for (ProductionOwnershipTransferRecord record : records) {
            source.sendSuccess(() -> Component.literal("  " + record.id() + " site=" + record.siteId()
                    + " " + record.fromFaction() + "->" + record.toFaction()
                    + " settlements=" + record.fromSettlement() + "->" + record.toSettlement()
                    + " revisions=" + record.fromOwnershipRevision() + "->" + record.toOwnershipRevision()
                    + " units=" + record.inventoryUnitCount() + " source=" + record.source()
                    + " tick=" + record.tick()), false);
        }
        return 1;
    }

    private static int metrics(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ProductionSiteService service = serviceOrFail(source);
        if (service == null) return 0;
        source.sendSuccess(() -> Component.literal(PREFIX + "Production metrics: "
                + service.metricsSummary()), false);
        return 1;
    }
}

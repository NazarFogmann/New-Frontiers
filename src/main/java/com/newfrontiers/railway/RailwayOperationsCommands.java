// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.network.chat.Component;

/** Bounded server-side commands/diagnostics for Generation 2.10 railway operations. */
public final class RailwayOperationsCommands {
    private static final String PREFIX = "[New Frontiers] ";
    private static final int LIST_LIMIT = 24;

    private RailwayOperationsCommands() {
    }

    public static LiteralArgumentBuilder<CommandSourceStack> infrastructureNode() {
        return Commands.literal("infrastructure")
                .then(Commands.literal("list").executes(RailwayOperationsCommands::infrastructureList))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(RailwayOperationsCommands::infrastructureInspect)))
                .then(Commands.literal("scan")
                        .executes(ctx -> infrastructureScan(ctx, 64))
                        .then(Commands.argument("assets", IntegerArgumentType.integer(1, 512))
                                .executes(ctx -> infrastructureScan(ctx,
                                        IntegerArgumentType.getInteger(ctx, "assets")))));
    }

    public static LiteralArgumentBuilder<CommandSourceStack> incidentNode() {
        return Commands.literal("incident")
                .then(Commands.literal("list").executes(RailwayOperationsCommands::incidentList))
                .then(Commands.literal("open").executes(ctx -> incidentListFiltered(ctx, true)))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(RailwayOperationsCommands::incidentInspect)))
                .then(Commands.literal("resolve")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(ctx -> incidentResolve(ctx, "resolved by operator"))
                                .then(Commands.argument("note", com.mojang.brigadier.arguments.StringArgumentType.greedyString())
                                        .executes(ctx -> incidentResolve(ctx,
                                                com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "note"))))));
    }

    public static LiteralArgumentBuilder<CommandSourceStack> patrolNode() {
        return Commands.literal("patrol")
                .then(Commands.literal("list").executes(RailwayOperationsCommands::patrolList))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(RailwayOperationsCommands::patrolInspect)))
                .then(Commands.literal("assign")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .then(Commands.argument("npc", UuidArgument.uuid())
                                        .executes(RailwayOperationsCommands::patrolAssign))))
                .then(Commands.literal("assign-post")
                        .then(Commands.argument("settlement", UuidArgument.uuid())
                                .then(Commands.argument("npc", UuidArgument.uuid())
                                        .then(Commands.argument("x", IntegerArgumentType.integer(-30000000, 30000000))
                                                .then(Commands.argument("y", IntegerArgumentType.integer(-2048, 2048))
                                                        .then(Commands.argument("z",
                                                                        IntegerArgumentType.integer(-30000000, 30000000))
                                                                .executes(RailwayOperationsCommands::patrolAssignPost)))))))
                .then(Commands.literal("release")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(RailwayOperationsCommands::patrolRelease)));
    }

    private static int patrolList(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = serviceOrFail(source);
        if (service == null) return 0;
        List<RailwayPatrolRecord> records = service.security().list();
        source.sendSuccess(() -> Component.literal(PREFIX + "Railway patrols (" + records.size()
                + "): " + service.security().metricsSummary()), false);
        int shown = 0;
        for (RailwayPatrolRecord record : records) {
            if (shown++ >= LIST_LIMIT) {
                source.sendSuccess(() -> Component.literal("  ... " + (records.size() - LIST_LIMIT)
                        + " more"), false);
                break;
            }
            source.sendSuccess(() -> Component.literal("  " + record.id() + " status=" + record.status()
                    + " npc=" + record.npcId() + " settlement=" + record.settlementId()
                    + " dimension=" + record.dimension().location() + " route=" + record.route().size()
                    + " index=" + record.routeIndex() + " anchor="
                    + record.route().getFirst().toShortString()), false);
        }
        return 1;
    }

    private static int patrolInspect(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID id = UuidArgument.getUuid(context, "id");
        RailwayPatrolRecord record = service.data().railwayPatrol(id).orElse(null);
        if (record == null) {
            source.sendFailure(Component.literal(PREFIX + "Unknown railway patrol: " + id));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(PREFIX + "Railway patrol " + record.id()
                + " status=" + record.status() + " npc=" + record.npcId() + " settlement="
                + record.settlementId() + " faction=" + record.factionId() + " dimension="
                + record.dimension().location()), false);
        source.sendSuccess(() -> Component.literal("  route=" + record.route() + " index="
                + record.routeIndex() + " progress=" + record.lastProgressTick() + " created/updated="
                + record.createdTick() + "/" + record.updatedTick() + " message=" + record.message()),
                false);
        return 1;
    }

    private static int patrolAssign(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID settlementId = UuidArgument.getUuid(context, "settlement");
        UUID npcId = UuidArgument.getUuid(context, "npc");
        List<RailwayInfrastructureRecord> owned = service.data().railwayInfrastructures().stream()
                .filter(record -> settlementId.equals(record.settlementId()))
                .sorted(java.util.Comparator.comparingInt((RailwayInfrastructureRecord record) ->
                        patrolPriority(record.kind()))
                        .thenComparing(record -> record.id().toString()))
                .toList();
        List<net.minecraft.core.BlockPos> route = new java.util.ArrayList<>();
        for (RailwayInfrastructureRecord record : owned) {
            if (route.size() >= 32) break;
            if (!route.contains(record.anchor())) route.add(record.anchor());
        }
        if (route.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Settlement has no monitored railway "
                    + "infrastructure to patrol; use railway patrol assign-post <settlement> <npc> <x> <y> <z>"));
            return 0;
        }
        try {
            RailwayPatrolRecord record = service.security().assignPatrol(settlementId, npcId, route,
                    now(service));
            source.sendSuccess(() -> Component.literal(PREFIX + "Railway patrol " + record.id()
                    + " assigned to " + record.npcId() + " with " + record.route().size()
                    + " anchor(s)"), false);
            return 1;
        } catch (SettlementDataException | RuntimeException e) {
            source.sendFailure(Component.literal(PREFIX + "Railway patrol assignment failed: "
                    + e.getMessage()));
            return 0;
        }
    }

    private static int patrolPriority(RailwayInfrastructureKind kind) {
        return switch (kind) {
            case SECURITY_POST -> 0;
            case DEPOT -> 1;
            case STATION -> 2;
            case JUNCTION -> 3;
            case BRIDGE -> 4;
            case TRACK_SECTION -> 5;
        };
    }

    private static int patrolAssignPost(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID settlementId = UuidArgument.getUuid(context, "settlement");
        UUID npcId = UuidArgument.getUuid(context, "npc");
        net.minecraft.core.BlockPos post = new net.minecraft.core.BlockPos(
                IntegerArgumentType.getInteger(context, "x"),
                IntegerArgumentType.getInteger(context, "y"),
                IntegerArgumentType.getInteger(context, "z"));
        try {
            RailwayPatrolRecord record = service.security().assignPatrol(settlementId, npcId,
                    List.of(post), now(service));
            source.sendSuccess(() -> Component.literal(PREFIX + "Railway patrol " + record.id()
                    + " assigned to " + record.npcId() + " at " + post.toShortString()), false);
            return 1;
        } catch (SettlementDataException | RuntimeException e) {
            source.sendFailure(Component.literal(PREFIX + "Railway patrol assignment failed: "
                    + e.getMessage()));
            return 0;
        }
    }

    private static int patrolRelease(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID id = UuidArgument.getUuid(context, "id");
        long tick = now(service);
        try {
            RailwayPatrolRecord record = service.security().releasePatrol(id, tick,
                    "released by command; duty cleared");
            source.sendSuccess(() -> Component.literal(PREFIX + "Railway patrol " + record.id()
                    + " status=" + record.status() + " message=" + record.message()), false);
            return 1;
        } catch (SettlementDataException | RuntimeException e) {
            source.sendFailure(Component.literal(PREFIX + "Railway patrol release failed: "
                    + e.getMessage()));
            return 0;
        }
    }

    public static LiteralArgumentBuilder<CommandSourceStack> maintenanceNode() {
        return Commands.literal("maintenance")
                .then(Commands.literal("list").executes(RailwayOperationsCommands::maintenanceList))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("id", UuidArgument.uuid())
                                .executes(RailwayOperationsCommands::maintenanceInspect)))
                .then(Commands.literal("request")
                        .then(Commands.argument("infrastructure", UuidArgument.uuid())
                                .executes(ctx -> maintenanceRequest(ctx, 0))
                                .then(Commands.argument("priority", IntegerArgumentType.integer(-100, 100))
                                        .executes(ctx -> maintenanceRequest(ctx,
                                                IntegerArgumentType.getInteger(ctx, "priority"))))))
                .then(Commands.literal("assign")
                        .then(Commands.argument("maintenance", UuidArgument.uuid())
                                .then(Commands.argument("npc", UuidArgument.uuid())
                                        .executes(RailwayOperationsCommands::maintenanceAssign))))
                .then(Commands.literal("step")
                        .then(Commands.argument("maintenance", UuidArgument.uuid())
                                .executes(ctx -> maintenanceStep(ctx, 16))
                                .then(Commands.argument("blocks", IntegerArgumentType.integer(1, 256))
                                        .executes(ctx -> maintenanceStep(ctx,
                                                IntegerArgumentType.getInteger(ctx, "blocks"))))))
                .then(Commands.literal("repair")
                        .then(Commands.argument("infrastructure", UuidArgument.uuid())
                                .executes(ctx -> maintenanceRepair(ctx, 64))
                                .then(Commands.argument("blocks", IntegerArgumentType.integer(1, 512))
                                        .executes(ctx -> maintenanceRepair(ctx,
                                                IntegerArgumentType.getInteger(ctx, "blocks"))))))
                .then(Commands.literal("cancel")
                        .then(Commands.argument("maintenance", UuidArgument.uuid())
                                .executes(RailwayOperationsCommands::maintenanceCancel)));
    }

    private static RailwayService serviceOrFail(CommandSourceStack source) {
        RailwayService service = RailwayService.current().orElse(null);
        if (service == null) {
            source.sendFailure(Component.literal(PREFIX + "Railway service is not loaded"));
        }
        return service;
    }

    private static long now(RailwayService service) {
        return service.nowTick();
    }

    private static int infrastructureList(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = serviceOrFail(source);
        if (service == null) return 0;
        List<RailwayInfrastructureRecord> records = service.infrastructure().list();
        source.sendSuccess(() -> Component.literal(PREFIX + "Railway infrastructure (" + records.size()
                + "): " + service.infrastructure().metricsSummary()), false);
        int shown = 0;
        for (RailwayInfrastructureRecord record : records) {
            if (shown++ >= LIST_LIMIT) {
                source.sendSuccess(() -> Component.literal("  ... " + (records.size() - LIST_LIMIT)
                        + " more; use infrastructure inspect <id>"), false);
                break;
            }
            source.sendSuccess(() -> Component.literal("  " + record.id() + " kind=" + record.kind()
                    + " status=" + record.status() + " owner=" + record.settlementId()
                    + " " + record.dimension().location() + "@" + record.anchor().toShortString()
                    + " source=" + record.sourceId() + " checked=" + record.lastCheckedTick()), false);
        }
        return 1;
    }

    private static int infrastructureInspect(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID id = UuidArgument.getUuid(context, "id");
        RailwayInfrastructureRecord record = service.infrastructure().get(id).orElse(null);
        if (record == null) {
            source.sendFailure(Component.literal(PREFIX + "Unknown railway infrastructure: " + id));
            return 0;
        }
        RailwayInfrastructureService.AssetInspection inspection = service.infrastructure().inspect(record,
                now(service));
        source.sendSuccess(() -> Component.literal(PREFIX + "Railway infrastructure " + record.id()
                + " kind=" + record.kind() + " status=" + record.status() + " owner=" + record.settlementId()
                + " faction=" + record.factionId() + " " + record.dimension().location() + "@"
                + record.anchor().toShortString() + " source=" + record.sourceId()), false);
        source.sendSuccess(() -> Component.literal("  checked=" + record.lastCheckedTick()
                + " changed=" + record.lastChangedTick() + " message=" + record.message()), false);
        source.sendSuccess(() -> Component.literal("  live=" + inspection.status() + " required="
                + inspection.requiredBlocks() + " unloaded=" + inspection.unloadedBlocks()
                + " mismatches=" + inspection.mismatches().size() + " " + inspection.message()), false);
        int shown = 0;
        for (RailwayInfrastructureService.ScanMismatch mismatch : inspection.mismatches()) {
            if (shown++ >= 8) break;
            source.sendSuccess(() -> Component.literal("    " + mismatch.type() + " at "
                    + mismatch.position().toShortString() + " expected " + mismatch.expectedState()
                    + " actual " + mismatch.actualDescription()), false);
        }
        return 1;
    }

    private static int infrastructureScan(CommandContext<CommandSourceStack> context, int assets) {
        CommandSourceStack source = context.getSource();
        RailwayService service = serviceOrFail(source);
        if (service == null) return 0;
        try {
            int scanned = service.scanInfrastructureNow(assets);
            source.sendSuccess(() -> Component.literal(PREFIX + "Railway infrastructure scan complete: scanned="
                    + scanned + " " + service.infrastructure().metricsSummary()), false);
            return 1;
        } catch (RuntimeException e) {
            source.sendFailure(Component.literal(PREFIX + "Railway infrastructure scan failed: "
                    + e.getMessage()));
            return 0;
        }
    }

    private static int incidentList(CommandContext<CommandSourceStack> context) {
        return incidentListFiltered(context, false);
    }

    private static int incidentListFiltered(CommandContext<CommandSourceStack> context, boolean openOnly) {
        CommandSourceStack source = context.getSource();
        RailwayService service = serviceOrFail(source);
        if (service == null) return 0;
        List<RailwayIncidentRecord> incidents = service.data().railwayIncidents().stream()
                .filter(incident -> !openOnly || incident.status() == RailwayIncidentStatus.OPEN)
                .sorted((a, b) -> Long.compare(b.detectedTick(), a.detectedTick()))
                .toList();
        source.sendSuccess(() -> Component.literal(PREFIX + "Railway incidents (" + incidents.size()
                + (openOnly ? ", open" : "") + "):"), false);
        int shown = 0;
        for (RailwayIncidentRecord incident : incidents) {
            if (shown++ >= LIST_LIMIT) {
                source.sendSuccess(() -> Component.literal("  ... " + (incidents.size() - LIST_LIMIT)
                        + " more"), false);
                break;
            }
            source.sendSuccess(() -> Component.literal("  " + incident.id() + " " + incident.status()
                    + " " + incident.severity() + " " + incident.type() + " infra="
                    + incident.infrastructureId() + " at " + incident.dimension().location() + "@"
                    + incident.position().toShortString() + " tick=" + incident.detectedTick()), false);
        }
        return 1;
    }

    private static int incidentInspect(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID id = UuidArgument.getUuid(context, "id");
        RailwayIncidentRecord incident = service.data().railwayIncident(id).orElse(null);
        if (incident == null) {
            source.sendFailure(Component.literal(PREFIX + "Unknown railway incident: " + id));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(PREFIX + "Railway incident " + incident.id()
                + " type=" + incident.type() + " severity=" + incident.severity() + " status="
                + incident.status() + " source=" + incident.source() + " infra="
                + incident.infrastructureId() + " ref=" + incident.referenceId() + " owner="
                + incident.settlementId() + " faction=" + incident.factionId()), false);
        source.sendSuccess(() -> Component.literal("  " + incident.dimension().location() + "@"
                + incident.position().toShortString() + " detected=" + incident.detectedTick()
                + " resolved=" + incident.resolvedTick() + " message=" + incident.message()
                + " resolution=" + incident.resolution()), false);
        return 1;
    }

    private static int incidentResolve(CommandContext<CommandSourceStack> context, String note) {
        CommandSourceStack source = context.getSource();
        RailwayService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID id = UuidArgument.getUuid(context, "id");
        RailwayIncidentRecord incident = service.data().railwayIncident(id).orElse(null);
        if (incident == null) {
            source.sendFailure(Component.literal(PREFIX + "Unknown railway incident: " + id));
            return 0;
        }
        if (incident.status() == RailwayIncidentStatus.RESOLVED) {
            source.sendSuccess(() -> Component.literal(PREFIX + "Railway incident " + id
                    + " is already RESOLVED: " + incident.resolution()), false);
            return 1;
        }
        if (incident.infrastructureId() != null) {
            RailwayInfrastructureRecord record = service.infrastructure()
                    .get(incident.infrastructureId()).orElse(null);
            if (record != null && service.infrastructure().get(record.id()).isPresent()) {
                RailwayInfrastructureService.AssetInspection inspection =
                        service.infrastructure().inspect(record, now(service));
                if (inspection.damaged()) {
                    source.sendFailure(Component.literal(PREFIX + "Cannot resolve incident " + id
                            + ": infrastructure is still " + inspection.status() + " ("
                            + inspection.mismatches().size() + " mismatch(es))"));
                    return 0;
                }
            }
        }
        try {
            long tick = Math.max(now(service), incident.updatedTick());
            RailwayIncidentRecord resolved = incident.resolved(tick,
                    RailwayInfrastructureService.bound(note, 240));
            service.data().updateRailwayIncident(resolved);
            source.sendSuccess(() -> Component.literal(PREFIX + "Railway incident " + id
                    + " resolved: " + resolved.resolution()), false);
            return 1;
        } catch (SettlementDataException | RuntimeException e) {
            source.sendFailure(Component.literal(PREFIX + "Incident resolution failed: " + e.getMessage()));
            return 0;
        }
    }

    private static int maintenanceList(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = serviceOrFail(source);
        if (service == null) return 0;
        List<RailwayMaintenanceRecord> records = service.maintenance().list();
        source.sendSuccess(() -> Component.literal(PREFIX + "Railway maintenance (" + records.size()
                + "): " + service.maintenance().metricsSummary()), false);
        int shown = 0;
        for (RailwayMaintenanceRecord record : records) {
            if (shown++ >= LIST_LIMIT) {
                source.sendSuccess(() -> Component.literal("  ... " + (records.size() - LIST_LIMIT)
                        + " more"), false);
                break;
            }
            source.sendSuccess(() -> Component.literal("  " + record.id() + " status=" + record.status()
                    + " infra=" + record.infrastructureId() + " owner=" + record.settlementId()
                    + " project=" + record.projectId() + " worker=" + record.workerNpcId()
                    + " priority=" + record.priority() + " message=" + record.message()), false);
        }
        return 1;
    }

    private static int maintenanceInspect(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID id = UuidArgument.getUuid(context, "id");
        RailwayMaintenanceRecord record = service.maintenance().get(id).orElse(null);
        if (record == null) {
            source.sendFailure(Component.literal(PREFIX + "Unknown railway maintenance: " + id));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(PREFIX + "Railway maintenance " + record.id()
                + " status=" + record.status() + " infrastructure=" + record.infrastructureId()
                + " incident=" + record.incidentId() + " owner=" + record.settlementId()
                + " project=" + record.projectId() + " worker=" + record.workerNpcId()
                + " priority=" + record.priority()), false);
        source.sendSuccess(() -> Component.literal("  " + record.dimension().location() + "@"
                + record.anchor().toShortString() + " created=" + record.createdTick()
                + " updated=" + record.updatedTick() + " completed=" + record.completedTick()
                + " message=" + record.message()), false);
        if (record.projectId() != null) {
            var project = service.data().project(record.projectId()).orElse(null);
            if (project != null) {
                source.sendSuccess(() -> Component.literal("  project status=" + project.status()
                        + " index=" + project.blockIndex() + "/" + project.adaptationOperations().size()
                        + " reserved=" + project.reservations().size() + " consumed="
                        + project.consumedMaterials() + " message=" + project.message()), false);
            }
        }
        return 1;
    }

    private static int maintenanceRequest(CommandContext<CommandSourceStack> context, int priority) {
        CommandSourceStack source = context.getSource();
        RailwayService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID infrastructureId = UuidArgument.getUuid(context, "infrastructure");
        try {
            RailwayMaintenanceRecord record = service.maintenance().requestRepair(infrastructureId,
                    now(service), priority);
            if (record == null) {
                source.sendSuccess(() -> Component.literal(PREFIX + "Railway infrastructure "
                        + infrastructureId + " validates cleanly; no maintenance required"), false);
                return 1;
            }
            source.sendSuccess(() -> Component.literal(PREFIX + "Railway maintenance " + record.id()
                    + " status=" + record.status() + " project=" + record.projectId()
                    + " message=" + record.message()), false);
            return 1;
        } catch (SettlementDataException | RuntimeException e) {
            source.sendFailure(Component.literal(PREFIX + "Railway maintenance request failed: "
                    + e.getMessage()));
            return 0;
        }
    }

    private static int maintenanceAssign(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID maintenanceId = UuidArgument.getUuid(context, "maintenance");
        UUID npcId = UuidArgument.getUuid(context, "npc");
        try {
            RailwayMaintenanceRecord record = service.maintenance().assignWorker(maintenanceId, npcId,
                    now(service));
            source.sendSuccess(() -> Component.literal(PREFIX + "Railway maintenance " + record.id()
                    + " assigned worker " + record.workerNpcId() + " status=" + record.status()), false);
            return 1;
        } catch (SettlementDataException | RuntimeException e) {
            source.sendFailure(Component.literal(PREFIX + "Railway maintenance assignment failed: "
                    + e.getMessage()));
            return 0;
        }
    }

    private static int maintenanceStep(CommandContext<CommandSourceStack> context, int blocks) {
        CommandSourceStack source = context.getSource();
        RailwayService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID maintenanceId = UuidArgument.getUuid(context, "maintenance");
        try {
            RailwayMaintenanceRecord record = service.maintenance().advance(maintenanceId, blocks,
                    now(service), false);
            source.sendSuccess(() -> Component.literal(PREFIX + "Railway maintenance " + record.id()
                    + " step complete: status=" + record.status() + " message=" + record.message()), false);
            return 1;
        } catch (SettlementDataException | RuntimeException e) {
            source.sendFailure(Component.literal(PREFIX + "Railway maintenance step failed: "
                    + e.getMessage()));
            return 0;
        }
    }

    private static int maintenanceRepair(CommandContext<CommandSourceStack> context, int blocks) {
        CommandSourceStack source = context.getSource();
        RailwayService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID infrastructureId = UuidArgument.getUuid(context, "infrastructure");
        try {
            long tick = now(service);
            RailwayMaintenanceRecord record = service.maintenance().requestRepair(infrastructureId, tick, 0);
            if (record == null) {
                source.sendSuccess(() -> Component.literal(PREFIX + "Railway infrastructure "
                        + infrastructureId + " validates cleanly; repair not required"), false);
                return 1;
            }
            if (record.status().isTerminal()) {
                RailwayMaintenanceRecord terminal = record;
                source.sendSuccess(() -> Component.literal(PREFIX + "Railway maintenance "
                        + terminal.id() + " status=" + terminal.status() + " message="
                        + terminal.message()), false);
                return 1;
            }
            int budget = Math.max(1, Math.min(blocks, 512));
            int batches = 0;
            while (!record.status().isTerminal() && batches++ < 64) {
                RailwayMaintenanceRecord next = service.maintenance().advance(record.id(), budget,
                        Math.max(tick, record.updatedTick() + 1), false);
                if (next.status() == record.status() && next.message().equals(record.message())) {
                    record = next;
                    break;
                }
                record = next;
                if (record.status() == RailwayMaintenanceStatus.AWAITING_MATERIALS
                        || record.status() == RailwayMaintenanceStatus.BLOCKED
                        || record.status() == RailwayMaintenanceStatus.MANUAL_REQUIRED) {
                    break;
                }
            }
            RailwayMaintenanceRecord finalRecord = record;
            source.sendSuccess(() -> Component.literal(PREFIX + "Railway maintenance " + finalRecord.id()
                    + " repair result: status=" + finalRecord.status() + " message="
                    + finalRecord.message()), false);
            return 1;
        } catch (SettlementDataException | RuntimeException e) {
            source.sendFailure(Component.literal(PREFIX + "Railway maintenance repair failed: "
                    + e.getMessage()));
            return 0;
        }
    }

    private static int maintenanceCancel(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        RailwayService service = serviceOrFail(source);
        if (service == null) return 0;
        UUID maintenanceId = UuidArgument.getUuid(context, "maintenance");
        try {
            RailwayMaintenanceRecord record = service.maintenance().cancel(maintenanceId, now(service),
                    "cancelled by command; unconsumed reservations released");
            source.sendSuccess(() -> Component.literal(PREFIX + "Railway maintenance " + record.id()
                    + " status=" + record.status() + " message=" + record.message()), false);
            return 1;
        } catch (SettlementDataException | RuntimeException e) {
            source.sendFailure(Component.literal(PREFIX + "Railway maintenance cancellation failed: "
                    + e.getMessage()));
            return 0;
        }
    }

    public static NewFrontiersWorldData dataOrNull(RailwayService service) {
        return service == null ? null : service.data();
    }
}

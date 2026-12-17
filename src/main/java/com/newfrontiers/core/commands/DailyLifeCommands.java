// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.commands;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.arguments.UuidArgument;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.dailylife.BedReservationRecord;
import com.newfrontiers.dailylife.DailyLifeService;
import com.newfrontiers.dailylife.SchedulePhase;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;

/** Diagnostics and bounded reconciliation commands for the Generation 2.7 daily-life system. */
public final class DailyLifeCommands {
    private static final String PREFIX = "[New Frontiers] ";

    private DailyLifeCommands() {
    }

    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        return Commands.literal("dailylife")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("status").executes(DailyLifeCommands::status))
                .then(Commands.literal("reconcile").executes(DailyLifeCommands::reconcile))
                .then(Commands.literal("inspect")
                        .then(Commands.argument("npc", UuidArgument.uuid())
                                .executes(DailyLifeCommands::inspect)))
                .then(Commands.literal("reservations").executes(DailyLifeCommands::reservations));
    }

    private static DailyLifeService serviceOrFail(CommandSourceStack source) {
        DailyLifeService service = DailyLifeService.current().orElse(null);
        if (service == null) source.sendFailure(Component.literal(PREFIX + "Daily life service is not loaded"));
        return service;
    }

    private static int status(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        DailyLifeService service = serviceOrFail(source);
        if (service == null) return 0;
        ServerLevel level = source.getServer().overworld();
        SchedulePhase phase = SchedulePhase.fromDayTime(level.getDayTime());
        source.sendSuccess(() -> Component.literal(PREFIX + "Daily life status: phase=" + phase
                + " dayTime=" + level.getDayTime() + " " + service.metricsSummary()), false);
        return 1;
    }

    private static int reconcile(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        DailyLifeService service = serviceOrFail(source);
        if (service == null) return 0;
        service.reconcilePass();
        source.sendSuccess(() -> Component.literal(PREFIX + "Daily life reconciled: " + service.metricsSummary()),
                false);
        return 1;
    }

    private static int inspect(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        DailyLifeService service = serviceOrFail(source);
        if (service == null) return 0;
        java.util.UUID npcId = UuidArgument.getUuid(context, "npc");
        if (service.data().npc(npcId).isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Unknown NPC: " + npcId));
            return 0;
        }
        String text = service.inspect(npcId);
        String[] lines = text.split("\n");
        source.sendSuccess(() -> Component.literal(PREFIX + "Daily life " + lines[0]), false);
        for (int i = 1; i < lines.length; i++) {
            final String line = lines[i];
            source.sendSuccess(() -> Component.literal(line), false);
        }
        return 1;
    }

    private static int reservations(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        DailyLifeService service = serviceOrFail(source);
        if (service == null) return 0;
        NewFrontiersWorldData data = service.data();
        source.sendSuccess(() -> Component.literal(PREFIX + "Bed reservations (" + data.bedReservations().size()
                + ", active=" + service.activeReservations() + "):"), false);
        for (BedReservationRecord record : data.bedReservations()) {
            source.sendSuccess(() -> Component.literal("  " + record.id() + " npc=" + record.npcId()
                    + " settlement=" + record.settlementId() + " " + record.dimensionId()
                    + "@" + record.bedPos().toShortString() + " active=" + record.active()
                    + " revision=" + record.revision()), false);
        }
        return 1;
    }
}

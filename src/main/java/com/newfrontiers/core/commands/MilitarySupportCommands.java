// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.commands;

import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.newfrontiers.military.ForwardHeadquartersRecord;
import com.newfrontiers.military.MilitaryOutpostRecord;
import com.newfrontiers.military.MilitarySupportService;
import com.newfrontiers.military.MilitarySupplyReceipt;
import com.newfrontiers.military.MilitaryVehicleRecord;
import com.newfrontiers.military.VirtualCrewMember;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

/** Narrow administrative diagnostics/commands for Artillery &amp; Military Transport support. */
public final class MilitarySupportCommands {
    private static final String PREFIX = "[New Frontiers] ";
    private static final int PERMISSION_LEVEL = 2;

    private MilitarySupportCommands() {
    }

    private static boolean hasPermission(CommandSourceStack source) {
        return source.hasPermission(PERMISSION_LEVEL);
    }

    public static LiteralArgumentBuilder<CommandSourceStack> attach(
            LiteralArgumentBuilder<CommandSourceStack> node) {
        return node
                .then(Commands.literal("support")
                        .requires(MilitarySupportCommands::hasPermission)
                        .executes(MilitarySupportCommands::supportStatus))
                .then(Commands.literal("vehicle")
                        .requires(MilitarySupportCommands::hasPermission)
                        .then(Commands.literal("list").executes(MilitarySupportCommands::vehicleList))
                        .then(Commands.literal("inspect")
                                .then(Commands.argument("id", UuidArgument.uuid())
                                        .executes(MilitarySupportCommands::vehicleInspect)))
                        .then(Commands.literal("associate")
                                .then(Commands.argument("org", UuidArgument.uuid())
                                        .then(Commands.argument("entity", UuidArgument.uuid())
                                                .executes(MilitarySupportCommands::vehicleAssociate))))
                        .then(Commands.literal("spawn")
                                .then(Commands.argument("org", UuidArgument.uuid())
                                        .then(Commands.argument("type", ResourceLocationArgument.id())
                                                .then(Commands.argument("x", IntegerArgumentType.integer())
                                                        .then(Commands.argument("y", IntegerArgumentType.integer())
                                                                .then(Commands.argument("z", IntegerArgumentType.integer())
                                                                        .executes(MilitarySupportCommands::vehicleSpawn)))))))
                        .then(Commands.literal("crew")
                                .then(Commands.argument("vehicle", UuidArgument.uuid())
                                        .then(Commands.argument("roles", StringArgumentType.greedyString())
                                                .executes(MilitarySupportCommands::vehicleCrew))))
                        .then(Commands.literal("crew-clear")
                                .then(Commands.argument("vehicle", UuidArgument.uuid())
                                        .executes(MilitarySupportCommands::vehicleCrewClear)))
                        .then(Commands.literal("reassign")
                                .then(Commands.argument("vehicle", UuidArgument.uuid())
                                        .then(Commands.argument("org", UuidArgument.uuid())
                                                .executes(MilitarySupportCommands::vehicleReassign))))
                        .then(Commands.literal("condition")
                                .then(Commands.argument("vehicle", UuidArgument.uuid())
                                        .then(Commands.argument("health", FloatArgumentType.floatArg(0.1f))
                                                .then(Commands.argument("energy", IntegerArgumentType.integer(0))
                                                        .executes(MilitarySupportCommands::vehicleCondition)))))
                        .then(Commands.literal("fire")
                                .then(Commands.argument("vehicle", UuidArgument.uuid())
                                        .then(Commands.argument("x", IntegerArgumentType.integer())
                                                .then(Commands.argument("y", IntegerArgumentType.integer())
                                                        .then(Commands.argument("z", IntegerArgumentType.integer())
                                                                .executes(MilitarySupportCommands::vehicleFire)))))))
                .then(Commands.literal("hq")
                        .requires(MilitarySupportCommands::hasPermission)
                        .then(Commands.literal("list").executes(MilitarySupportCommands::hqList))
                        .then(Commands.literal("inspect")
                                .then(Commands.argument("id", UuidArgument.uuid())
                                        .executes(MilitarySupportCommands::hqInspect)))
                        .then(Commands.literal("deploy")
                                .then(Commands.argument("mission", UuidArgument.uuid())
                                        .executes(MilitarySupportCommands::hqDeploy)))
                        .then(Commands.literal("stock")
                                .then(Commands.argument("hq", UuidArgument.uuid())
                                        .then(Commands.argument("ammo", ResourceLocationArgument.id())
                                                .then(Commands.argument("quantity", IntegerArgumentType.integer(1, 100000))
                                                        .executes(MilitarySupportCommands::hqStock)))))
                        .then(Commands.literal("replenish")
                                .then(Commands.argument("hq", UuidArgument.uuid())
                                        .then(Commands.argument("vehicle", UuidArgument.uuid())
                                                .executes(MilitarySupportCommands::hqReplenish)))))
                .then(Commands.literal("outpost")
                        .requires(MilitarySupportCommands::hasPermission)
                        .then(Commands.literal("list").executes(MilitarySupportCommands::outpostList))
                        .then(Commands.literal("inspect")
                                .then(Commands.argument("id", UuidArgument.uuid())
                                        .executes(MilitarySupportCommands::outpostInspect)))
                        .then(Commands.literal("add")
                                .then(Commands.argument("org", UuidArgument.uuid())
                                        .then(Commands.argument("x", IntegerArgumentType.integer())
                                                .then(Commands.argument("y", IntegerArgumentType.integer())
                                                        .then(Commands.argument("z", IntegerArgumentType.integer())
                                                                .then(Commands.argument("radius", IntegerArgumentType.integer(1, 64))
                                                                        .executes(MilitarySupportCommands::outpostAdd)))))))
                        .then(Commands.literal("reassign")
                                .then(Commands.argument("id", UuidArgument.uuid())
                                        .then(Commands.argument("org", UuidArgument.uuid())
                                                .executes(MilitarySupportCommands::outpostReassign))))
                        .then(Commands.literal("remove")
                                .then(Commands.argument("id", UuidArgument.uuid())
                                        .executes(MilitarySupportCommands::outpostRemove))));
    }

    private static MilitarySupportService serviceOrFail(CommandSourceStack source) {
        MilitarySupportService service = MilitarySupportService.current().orElse(null);
        if (service == null) {
            source.sendFailure(Component.literal(PREFIX + "Military support service is not loaded"));
        }
        return service;
    }

    private static BlockPos position(CommandContext<CommandSourceStack> context) {
        return new BlockPos(IntegerArgumentType.getInteger(context, "x"),
                IntegerArgumentType.getInteger(context, "y"),
                IntegerArgumentType.getInteger(context, "z"));
    }

    private static String vehicleSummary(MilitaryVehicleRecord v) {
        String crew = v.crew().isEmpty() ? "[]" : v.crew().stream()
                .map(m -> "#" + m.seatIndex() + ":" + m.role() + "(" + m.id() + ")")
                .reduce((a, b) -> a + "," + b).orElse("[]");
        return "vehicle[" + v.id() + "] entity=" + v.entityId() + " type=" + v.vehicleTypeId()
                + " kind=" + v.kind() + " org=" + v.organizationId() + " settlement=" + v.settlementId()
                + " faction=" + v.factionId() + " status=" + v.status() + " at="
                + v.position().toShortString() + " health=" + v.health() + "/" + v.maxHealth()
                + " energy=" + v.energy() + "/" + v.maxEnergy() + " hasEnergyStorage="
                + v.hasEnergyStorage() + " ammo=" + v.ammoCount() + " crewCapacity=" + v.seatCapacity()
                + " supportedRoles=" + v.supportedRoles() + " crew=" + crew
                + " maintenanceOutpost=" + v.maintenanceOutpostId() + " maintenanceProgress="
                + v.maintenanceProgressTicks() + "/" + MilitaryVehicleRecord.MAINTENANCE_DURATION_TICKS
                + " maintenanceCompletedAt=" + v.maintenanceCompletedGameTime()
                + " tacticalTarget=" + v.tacticalTarget().toShortString() + " message=" + v.message();
    }

    private static int supportStatus(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitarySupportService service = serviceOrFail(source);
        if (service == null) return 0;
        var m = service.metrics();
        source.sendSuccess(() -> Component.literal(PREFIX + "Military support: SW="
                + (m.superbWarfareAvailable() ? "available" : "unavailable") + " vehicles=" + m.vehicles()
                + " headquarters=" + m.headquarters() + " activeOutposts=" + m.activeOutposts()
                + " receipts=" + m.supplyReceipts() + " passes=" + m.passes() + " observedVehicles="
                + m.vehiclesObserved() + " hqEnsured=" + m.headquartersEnsured() + " hqCleaned="
                + m.headquartersCleaned() + " replenishOps=" + m.replenishmentOperations()
                + " replenishedItems=" + m.replenishedItems() + " maintenanceCompletions="
                + m.maintenanceCompletions() + " failedTicks=" + m.failedTicks() + " lastTickUs="
                + m.lastTickMicros() + " worstTickUs=" + m.worstTickMicros()), false);
        return 1;
    }

    private static int vehicleList(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitarySupportService service = serviceOrFail(source);
        if (service == null) return 0;
        var vehicles = service.data().militaryVehicles();
        source.sendSuccess(() -> Component.literal(PREFIX + "Military vehicles (" + vehicles.size() + "):"), false);
        for (MilitaryVehicleRecord v : vehicles) {
            source.sendSuccess(() -> Component.literal("  " + vehicleSummary(v)), false);
        }
        return vehicles.size();
    }

    private static int vehicleInspect(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitarySupportService service = serviceOrFail(source);
        if (service == null) return 0;
        try {
            MilitaryVehicleRecord v = service.vehicleOrThrow(UuidArgument.getUuid(context, "id"));
            source.sendSuccess(() -> Component.literal(PREFIX + vehicleSummary(v)), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int vehicleAssociate(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitarySupportService service = serviceOrFail(source);
        if (service == null) return 0;
        try {
            MilitaryVehicleRecord v = service.associateVehicle(UuidArgument.getUuid(context, "org"),
                    UuidArgument.getUuid(context, "entity"));
            source.sendSuccess(() -> Component.literal(PREFIX + "Associated " + vehicleSummary(v)), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int vehicleSpawn(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitarySupportService service = serviceOrFail(source);
        if (service == null) return 0;
        try {
            MilitaryVehicleRecord v = service.spawnVehicle(UuidArgument.getUuid(context, "org"),
                    ResourceLocationArgument.getId(context, "type").toString(), position(context));
            source.sendSuccess(() -> Component.literal(PREFIX + "Spawned " + vehicleSummary(v)), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int vehicleCrew(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitarySupportService service = serviceOrFail(source);
        if (service == null) return 0;
        try {
            UUID id = UuidArgument.getUuid(context, "vehicle");
            String raw = StringArgumentType.getString(context, "roles").trim();
            List<String> roles = new ArrayList<>();
            if (!raw.isEmpty() && !raw.equalsIgnoreCase("none")) {
                for (String part : raw.split(",")) {
                    if (!part.isBlank()) roles.add(VirtualCrewMember.normalizeRole(part));
                }
            }
            MilitaryVehicleRecord v = roles.isEmpty() ? service.clearVirtualCrew(id)
                    : service.assignVirtualCrew(id, roles);
            source.sendSuccess(() -> Component.literal(PREFIX + "Virtual crew updated: "
                    + vehicleSummary(v)), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int vehicleCrewClear(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitarySupportService service = serviceOrFail(source);
        if (service == null) return 0;
        try {
            MilitaryVehicleRecord v = service.clearVirtualCrew(UuidArgument.getUuid(context, "vehicle"));
            source.sendSuccess(() -> Component.literal(PREFIX + "Virtual crew cleared: "
                    + v.id() + " crew=" + v.crew()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int vehicleReassign(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitarySupportService service = serviceOrFail(source);
        if (service == null) return 0;
        try {
            MilitaryVehicleRecord v = service.reassignVehicle(UuidArgument.getUuid(context, "vehicle"),
                    UuidArgument.getUuid(context, "org"));
            source.sendSuccess(() -> Component.literal(PREFIX + "Reassigned " + vehicleSummary(v)), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int vehicleCondition(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitarySupportService service = serviceOrFail(source);
        if (service == null) return 0;
        try {
            MilitaryVehicleRecord v = service.setVehicleConditionForDiagnostics(
                    UuidArgument.getUuid(context, "vehicle"),
                    FloatArgumentType.getFloat(context, "health"),
                    IntegerArgumentType.getInteger(context, "energy"));
            source.sendSuccess(() -> Component.literal(PREFIX + "Diagnostic condition set: "
                    + vehicleSummary(v)), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int vehicleFire(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitarySupportService service = serviceOrFail(source);
        if (service == null) return 0;
        try {
            var result = service.fireMortar(UuidArgument.getUuid(context, "vehicle"), position(context));
            if (!result.fired()) {
                source.sendFailure(Component.literal(PREFIX + "Mortar firing not accepted: "
                        + result.detail() + " (supported=" + result.supported() + ")"));
                return 0;
            }
            source.sendSuccess(() -> Component.literal(PREFIX + "Mortar firing accepted: "
                    + result.detail()), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int hqList(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitarySupportService service = serviceOrFail(source);
        if (service == null) return 0;
        var list = service.data().forwardHeadquarters();
        source.sendSuccess(() -> Component.literal(PREFIX + "Forward headquarters (" + list.size() + "):"), false);
        for (ForwardHeadquartersRecord hq : list) {
            source.sendSuccess(() -> Component.literal("  " + hqSummary(hq)), false);
        }
        return list.size();
    }

    private static String hqSummary(ForwardHeadquartersRecord hq) {
        return "hq[" + hq.id() + "] mission=" + hq.missionId() + " org=" + hq.organizationId()
                + " faction=" + hq.factionId() + " status=" + hq.status() + " at="
                + hq.position().toShortString() + " ammo=" + hq.ammunition()
                + " exhausted=" + hq.exhausted() + " markers=" + hq.markers().size() + " markerBlock="
                + hq.markerBlockId() + " message=" + hq.message();
    }

    private static int hqInspect(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitarySupportService service = serviceOrFail(source);
        if (service == null) return 0;
        try {
            ForwardHeadquartersRecord hq = service.headquartersOrThrow(UuidArgument.getUuid(context, "id"));
            source.sendSuccess(() -> Component.literal(PREFIX + hqSummary(hq)), false);
            long receipts = service.data().militarySupplyReceipts().stream()
                    .filter(r -> r.headquartersId().equals(hq.id())).count();
            source.sendSuccess(() -> Component.literal("  receipts=" + receipts
                    + " supplyRadius=" + (int) MilitarySupportService.HEADQUARTERS_SUPPLY_RADIUS
                    + " ammoOnly=true repair=false refuel=false"), false);
            for (MilitarySupplyReceipt receipt : service.data().militarySupplyReceipts()) {
                if (receipt.headquartersId().equals(hq.id())) {
                    source.sendSuccess(() -> Component.literal("  receipt[" + receipt.id() + "] vehicle="
                            + receipt.vehicleId() + " ammo=" + receipt.ammoId() + " qty="
                            + receipt.quantity() + " tick=" + receipt.gameTime()), false);
                }
            }
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int hqDeploy(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitarySupportService service = serviceOrFail(source);
        if (service == null) return 0;
        try {
            ForwardHeadquartersRecord hq = service.ensureForwardHeadquarters(
                    UuidArgument.getUuid(context, "mission"));
            source.sendSuccess(() -> Component.literal(PREFIX + "Forward headquarters ready: "
                    + hqSummary(hq)), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int hqStock(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitarySupportService service = serviceOrFail(source);
        if (service == null) return 0;
        try {
            ForwardHeadquartersRecord hq = service.stockForwardHeadquarters(
                    UuidArgument.getUuid(context, "hq"), ResourceLocationArgument.getId(context, "ammo").toString(),
                    IntegerArgumentType.getInteger(context, "quantity"));
            source.sendSuccess(() -> Component.literal(PREFIX + "Stocked virtual headquarters ammo: "
                    + hqSummary(hq)), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int hqReplenish(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitarySupportService service = serviceOrFail(source);
        if (service == null) return 0;
        try {
            int accepted = service.requestReplenishment(UuidArgument.getUuid(context, "hq"),
                    UuidArgument.getUuid(context, "vehicle"));
            source.sendSuccess(() -> Component.literal(PREFIX + "Replenishment accepted items=" + accepted),
                    false);
            return accepted > 0 ? 1 : 0;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int outpostList(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitarySupportService service = serviceOrFail(source);
        if (service == null) return 0;
        var list = service.data().militaryOutposts();
        source.sendSuccess(() -> Component.literal(PREFIX + "Military outposts (" + list.size() + "):"), false);
        for (MilitaryOutpostRecord outpost : list) {
            source.sendSuccess(() -> Component.literal("  " + outpostSummary(outpost)), false);
        }
        return list.size();
    }

    private static String outpostSummary(MilitaryOutpostRecord outpost) {
        return "outpost[" + outpost.id() + "] org=" + outpost.organizationId() + " settlement="
                + outpost.settlementId() + " faction=" + outpost.factionId() + " at="
                + outpost.position().toShortString() + " radius=" + outpost.serviceRadius()
                + " active=" + outpost.active() + " services=repair,fuel/charge only message="
                + outpost.message();
    }

    private static int outpostInspect(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitarySupportService service = serviceOrFail(source);
        if (service == null) return 0;
        try {
            MilitaryOutpostRecord outpost = service.outpostOrThrow(UuidArgument.getUuid(context, "id"));
            source.sendSuccess(() -> Component.literal(PREFIX + outpostSummary(outpost)), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int outpostAdd(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitarySupportService service = serviceOrFail(source);
        if (service == null) return 0;
        try {
            MilitaryOutpostRecord outpost = service.registerOutpost(UuidArgument.getUuid(context, "org"),
                    position(context), IntegerArgumentType.getInteger(context, "radius"));
            source.sendSuccess(() -> Component.literal(PREFIX + "Registered " + outpostSummary(outpost)), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int outpostReassign(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitarySupportService service = serviceOrFail(source);
        if (service == null) return 0;
        try {
            MilitaryOutpostRecord outpost = service.reassignOutpost(UuidArgument.getUuid(context, "id"),
                    UuidArgument.getUuid(context, "org"));
            source.sendSuccess(() -> Component.literal(PREFIX + "Reassigned " + outpostSummary(outpost)), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }

    private static int outpostRemove(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MilitarySupportService service = serviceOrFail(source);
        if (service == null) return 0;
        try {
            MilitaryOutpostRecord outpost = service.removeOutpost(UuidArgument.getUuid(context, "id"));
            source.sendSuccess(() -> Component.literal(PREFIX + "Removed " + outpostSummary(outpost)), false);
            return 1;
        } catch (Exception e) {
            source.sendFailure(Component.literal(PREFIX + e.getMessage()));
            return 0;
        }
    }
}

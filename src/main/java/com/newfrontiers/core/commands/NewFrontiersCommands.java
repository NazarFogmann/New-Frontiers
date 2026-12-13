package com.newfrontiers.core.commands;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/**
 * Phase 1 administrative debug commands.
 *
 * <p>Commands require permission level 2 and operate on the server-authoritative registry. They are
 * development tools, not player-facing UI. No command loads a chunk.</p>
 */
public final class NewFrontiersCommands {
    private static final String PREFIX = "[New Frontiers] ";

    private NewFrontiersCommands() {
    }

    public static void onRegisterCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("newfrontiers")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("settlement")
                        .requires(source -> source.hasPermission(2))
                        .then(Commands.literal("create")
                                .then(Commands.argument("name", StringArgumentType.string())
                                        .then(Commands.argument("culture", StringArgumentType.string())
                                                .then(Commands.argument("faction", StringArgumentType.string())
                                                        .executes(NewFrontiersCommands::create)))))
                        .then(Commands.literal("list")
                                .executes(NewFrontiersCommands::list))
                        .then(Commands.literal("inspect")
                                .then(Commands.argument("id", UuidArgument.uuid())
                                        .executes(NewFrontiersCommands::inspect)))
                        .then(Commands.literal("delete")
                                .then(Commands.argument("id", UuidArgument.uuid())
                                        .executes(NewFrontiersCommands::delete)))));
    }

    private static int create(com.mojang.brigadier.context.CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        SettlementService service = serviceOrFail(source);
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

    private static int list(com.mojang.brigadier.context.CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        SettlementService service = serviceOrFail(source);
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

    private static int inspect(com.mojang.brigadier.context.CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        SettlementService service = serviceOrFail(source);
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

    private static int delete(com.mojang.brigadier.context.CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        SettlementService service = serviceOrFail(source);
        if (service == null) {
            return 0;
        }

        UUID id = UuidArgument.getUuid(context, "id");
        try {
            Optional<SettlementRecord> removed = service.delete(id);
            if (removed.isEmpty()) {
                source.sendFailure(Component.literal(PREFIX + "No settlement with id " + id));
                return 0;
            }
            SettlementRecord record = removed.get();
            source.sendSuccess(
                    () -> Component.literal(PREFIX + "Deleted settlement '" + record.name() + "' [" + record.id() + "]")
                            .withStyle(ChatFormatting.YELLOW),
                    false);
            return 1;
        } catch (SettlementDataException e) {
            source.sendFailure(Component.literal(PREFIX + "Delete failed: " + e.getMessage()));
            return 0;
        }
    }

    private static SettlementService serviceOrFail(CommandSourceStack source) {
        Optional<SettlementService> service = SettlementService.current();
        if (service.isEmpty()) {
            source.sendFailure(Component.literal(PREFIX + "Settlement registry is not loaded"));
            return null;
        }
        return service.get();
    }

    private static void sendDetail(CommandSourceStack source, String key, String value) {
        source.sendSuccess(() -> Component.literal("  " + key + ": " + value), false);
    }
}

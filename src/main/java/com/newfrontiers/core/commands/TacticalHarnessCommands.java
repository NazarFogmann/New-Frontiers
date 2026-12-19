// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.commands;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.newfrontiers.NewFrontiers;
import com.newfrontiers.armory.ArmoryService;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.diplomacy.ConflictStatus;
import com.newfrontiers.diplomacy.ConflictType;
import com.newfrontiers.diplomacy.DiplomaticConflict;
import com.newfrontiers.warfare.MilitaryFormationRecord;
import com.newfrontiers.npc.NpcEntity;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.npc.NpcService;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import com.newfrontiers.warfare.BattleRecord;
import com.newfrontiers.warfare.CampaignRecord;
import com.newfrontiers.warfare.FactionEngagementRecord;
import com.newfrontiers.warfare.FactionWarfareService;
import com.newfrontiers.warfare.FormationContact;
import com.newfrontiers.warfare.WeaponRangeRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Test-only, environment-gated tactical harness commands. Registered only when the disposable
 * server sets NF_TACTICAL_HARNESS=1 (or -Dnewfrontiers.tacticalHarness=1) and only executable by
 * permission level 4. Production servers never enable this mode. Fixtures are created inside the
 * disposable dedicated-server world and cleaned up after each scenario.
 */
public final class TacticalHarnessCommands {
    private static final int PERMISSION_LEVEL = 4;
    private static final int BASE_Y = 120;

    private TacticalHarnessCommands() {
    }

    public static boolean enabled(CommandSourceStack source) {
        boolean testMode = "1".equals(System.getenv("NF_TACTICAL_HARNESS"))
                || "1".equals(System.getProperty("newfrontiers.tacticalHarness"));
        return testMode && source.hasPermission(PERMISSION_LEVEL);
    }

    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        return Commands.literal("tactical")
                .requires(TacticalHarnessCommands::enabled)
                .then(Commands.literal("los").executes(TacticalHarnessCommands::runLos))
                .then(Commands.literal("range").executes(TacticalHarnessCommands::runRange))
                .then(Commands.literal("contacts").executes(TacticalHarnessCommands::runContacts))
                .then(Commands.literal("evidence").executes(TacticalHarnessCommands::runEvidence))
                .then(Commands.literal("swtypes").executes(TacticalHarnessCommands::runSwTypes))
                .then(Commands.literal("fire").executes(TacticalHarnessCommands::runFireAsync))
                .then(Commands.literal("scheduler").executes(TacticalHarnessCommands::runSchedulerAsync))
                .then(Commands.literal("vehicle").executes(TacticalHarnessCommands::runVehicleAsync))
                .then(Commands.literal("nav").executes(TacticalHarnessCommands::runNavAsync))
                .then(Commands.literal("ammo-prepare").executes(TacticalHarnessCommands::runAmmoPrepare))
                .then(Commands.literal("ammo-verify").executes(TacticalHarnessCommands::runAmmoVerify))
                .then(Commands.literal("gunner").executes(TacticalHarnessCommands::runGunnerAsync))
                .then(Commands.literal("gunner-restart-prepare").executes(TacticalHarnessCommands::runGunnerRestartPrepare))
                .then(Commands.literal("gunner-restart-verify").executes(TacticalHarnessCommands::runGunnerRestartVerify))
                .then(Commands.literal("status").executes(TacticalHarnessCommands::runStatus))
                .then(Commands.literal("reset").executes(TacticalHarnessCommands::runReset));
    }

    private static int runVehicleAsync(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        if (TacticalHarnessRuntime.busy() || TacticalHarnessExtra.busy()) {
            source.sendFailure(Component.literal("[NFH] TA-VEH not started: another async scenario is running"));
            return 0;
        }
        TacticalHarnessExtra.startVehicle(source, false);
        source.sendSuccess(() -> Component.literal("[NFH] TA-VEH started; poll 'newfrontiers tactical status'"), false);
        return 1;
    }

    private static int runNavAsync(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        if (TacticalHarnessRuntime.busy() || TacticalHarnessExtra.busy()) {
            source.sendFailure(Component.literal("[NFH] TA-NAV not started: another async scenario is running"));
            return 0;
        }
        TacticalHarnessExtra.startNavigation(source);
        source.sendSuccess(() -> Component.literal("[NFH] TA-NAV started; poll 'newfrontiers tactical status'"), false);
        return 1;
    }

    private static int runAmmoPrepare(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        if (TacticalHarnessRuntime.busy() || TacticalHarnessExtra.busy()) {
            source.sendFailure(Component.literal("[NFH] TA-AMMO not started: another async scenario is running"));
            return 0;
        }
        TacticalHarnessExtra.startAmmoPrepare(source);
        source.sendSuccess(() -> Component.literal("[NFH] TA-AMMO prepare started; poll status, then save/stop/restart"), false);
        return 1;
    }

    private static int runAmmoVerify(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        TacticalHarnessExtra.verifyAmmoRestart(source);
        for (String line : TacticalHarnessExtra.statusText().split("\n")) {
            if (line.contains("TA-AMMO-VERIFY")) {
                final String out = line;
                source.sendSuccess(() -> Component.literal("[NFH] " + out), false);
            }
        }
        return 1;
    }

    private static int runGunnerAsync(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        if (TacticalHarnessRuntime.busy() || TacticalHarnessExtra.busy()) {
            source.sendFailure(Component.literal("[NFH] TA-GUNNER not started: another async scenario is running"));
            return 0;
        }
        TacticalHarnessExtra.startGunner(source);
        source.sendSuccess(() -> Component.literal("[NFH] TA-GUNNER started; poll 'newfrontiers tactical status'"), false);
        return 1;
    }

    private static int runFireAsync(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        if (TacticalHarnessRuntime.busy() || TacticalHarnessExtra.busy()) {
            source.sendFailure(Component.literal("[NFH] TA-FIRE not started: another async scenario is running"));
            return 0;
        }
        TacticalHarnessRuntime.startFire(source);
        source.sendSuccess(() -> Component.literal("[NFH] TA-FIRE started; poll 'newfrontiers tactical status'"), false);
        return 1;
    }

    private static int runSchedulerAsync(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        if (TacticalHarnessRuntime.busy() || TacticalHarnessExtra.busy()) {
            source.sendFailure(Component.literal("[NFH] TA-SCHED not started: another async scenario is running"));
            return 0;
        }
        TacticalHarnessRuntime.startScheduler(source);
        source.sendSuccess(() -> Component.literal("[NFH] TA-SCHED started; poll 'newfrontiers tactical status'"), false);
        return 1;
    }

    private static int runGunnerRestartPrepare(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        if (TacticalHarnessRuntime.busy() || TacticalHarnessExtra.busy()) {
            source.sendFailure(Component.literal("[NFH] TA-GUNNER-RESTART not started: another async scenario is running"));
            return 0;
        }
        TacticalHarnessExtra.startGunnerRestartPrepare(source);
        source.sendSuccess(() -> Component.literal("[NFH] TA-GUNNER-RESTART prepare started; poll status, then save/stop/restart"), false);
        return 1;
    }

    private static int runGunnerRestartVerify(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        if (TacticalHarnessRuntime.busy() || TacticalHarnessExtra.busy()) {
            source.sendFailure(Component.literal("[NFH] TA-GUNNER-RESTART-VERIFY not started: another async scenario is running"));
            return 0;
        }
        TacticalHarnessExtra.verifyGunnerRestart(source);
        source.sendSuccess(() -> Component.literal("[NFH] TA-GUNNER-RESTART-VERIFY started; poll status for results"), false);
        return 1;
    }

    private static int runStatus(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        for (String line : (TacticalHarnessRuntime.statusText() + "\n" + TacticalHarnessExtra.statusText()).split("\n")) {
            final String out = line;
            source.sendSuccess(() -> Component.literal("[NFH] " + out), false);
        }
        return 1;
    }

    private static int runReset(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        if (TacticalHarnessRuntime.busy() || TacticalHarnessExtra.busy()
                || !TacticalHarnessRuntime.reset() || !TacticalHarnessExtra.reset()) {
            source.sendFailure(Component.literal("[NFH] reset refused: async scenario still running"));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("[NFH] async harness state reset"), false);
        return 1;
    }

    private static final class Report {
        private final CommandSourceStack source;
        private final String scenario;
        private int passed;
        private int failed;

        private Report(CommandSourceStack source, String scenario) {
            this.source = source;
            this.scenario = scenario;
        }

        void check(String id, boolean ok, String expected, String actual) {
            if (ok) passed++;
            else failed++;
            String status = ok ? "PASS" : "FAIL";
            String line = "HARNESS " + scenario + " " + id + " " + status
                    + " expected=[" + expected + "] actual=[" + actual + "]";
            NewFrontiers.LOGGER.info(line);
            source.sendSuccess(() -> Component.literal("[NFH] " + line), false);
        }

        CommandSourceStack source() {
            return source;
        }

        String scenario() {
            return scenario;
        }

        int passed() {
            return passed;
        }

        int failed() {
            return failed;
        }
    }

    private static ServerLevel overworld(CommandSourceStack source) {
        return source.getServer().overworld();
    }

    private static void clearCorridor(ServerLevel level, BlockPos min, BlockPos max) {
        for (int x = min.getX(); x <= max.getX(); x++) {
            for (int y = min.getY(); y <= max.getY(); y++) {
                for (int z = min.getZ(); z <= max.getZ(); z++) {
                    level.setBlock(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState(), 2);
                }
            }
        }
    }

    private static ArmorStand stand(ServerLevel level, double x, double y, double z) {
        ArmorStand stand = EntityType.ARMOR_STAND.create(level);
        if (stand == null) return null;
        stand.moveTo(x, y, z, 0.0F, 0.0F);
        level.addFreshEntity(stand);
        return stand;
    }

    private static int runLos(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ServerLevel level = overworld(source);
        Report report = new Report(source, "TA-LOS");
        BlockPos origin = new BlockPos(0, BASE_Y, 0);
        level.getChunkAt(origin);
        level.getChunkAt(origin.offset(3, 0, 0));
        clearCorridor(level, origin.offset(-2, 0, 0), origin.offset(60, 3, 0));
        ArmorStand observer = stand(level, 0.5D, BASE_Y, 0.5D);
        ArmorStand target = stand(level, 10.5D, BASE_Y, 0.5D);
        if (observer == null || target == null) {
            report.check("setup", false, "entities created", "null");
            return finish(report);
        }
        try {
            report.check("open", FactionWarfareService.visibilityOf(observer, target)
                    == FactionWarfareService.LineOfSight.VISIBLE, "VISIBLE",
                    String.valueOf(FactionWarfareService.visibilityOf(observer, target)));
            // Solid stone wall blocks both head and torso samples.
            for (int dy = 0; dy <= 2; dy++) {
                level.setBlock(origin.offset(5, dy, 0), Blocks.STONE.defaultBlockState(), 2);
            }
            report.check("stone_wall", FactionWarfareService.visibilityOf(observer, target)
                    == FactionWarfareService.LineOfSight.BLOCKED, "BLOCKED",
                    String.valueOf(FactionWarfareService.visibilityOf(observer, target)));
            clearCorridor(level, origin.offset(5, 0, 0), origin.offset(5, 2, 0));
            // Glass uses full-cube collision under ClipContext.Block.COLLIDER.
            for (int dy = 0; dy <= 1; dy++) {
                level.setBlock(origin.offset(5, dy, 0), Blocks.GLASS.defaultBlockState(), 2);
            }
            report.check("glass_collider", FactionWarfareService.visibilityOf(observer, target)
                    == FactionWarfareService.LineOfSight.BLOCKED, "BLOCKED (COLLIDER semantics)",
                    String.valueOf(FactionWarfareService.visibilityOf(observer, target)));
            clearCorridor(level, origin.offset(5, 0, 0), origin.offset(5, 2, 0));
            for (int dy = 0; dy <= 1; dy++) {
                level.setBlock(origin.offset(5, dy, 0), Blocks.OAK_LEAVES.defaultBlockState(), 2);
            }
            report.check("leaves_collider", FactionWarfareService.visibilityOf(observer, target)
                    == FactionWarfareService.LineOfSight.BLOCKED, "BLOCKED (COLLIDER semantics)",
                    String.valueOf(FactionWarfareService.visibilityOf(observer, target)));
            clearCorridor(level, origin.offset(5, 0, 0), origin.offset(5, 2, 0));
            level.setBlock(origin.offset(5, -1, 0), Blocks.STONE.defaultBlockState(), 2);
            BlockState closedLower = Blocks.OAK_DOOR.defaultBlockState()
                    .setValue(DoorBlock.FACING, net.minecraft.core.Direction.EAST)
                    .setValue(DoorBlock.OPEN, false)
                    .setValue(DoorBlock.HALF, net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER);
            BlockState closedUpper = closedLower.setValue(DoorBlock.HALF,
                    net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER);
            BlockState openLower = closedLower.setValue(DoorBlock.OPEN, true);
            BlockState openUpper = closedUpper.setValue(DoorBlock.OPEN, true);
            level.setBlock(origin.offset(5, 0, 0), closedLower, 2);
            level.setBlock(origin.offset(5, 1, 0), closedUpper, 2);
            var doorRead = level.getBlockState(origin.offset(5, 0, 0));
            var doorUpper = level.getBlockState(origin.offset(5, 1, 0));
            var doorShape = doorRead.getCollisionShape(level, origin.offset(5, 0, 0));
            report.check("closed_door", FactionWarfareService.visibilityOf(observer, target)
                    == FactionWarfareService.LineOfSight.BLOCKED,
                    "BLOCKED [state=" + doorRead + " upper=" + doorUpper + " shapeEmpty="
                            + doorShape.isEmpty() + "]",
                    String.valueOf(FactionWarfareService.visibilityOf(observer, target)));
            level.setBlock(origin.offset(5, 0, 0), openLower, 2);
            level.setBlock(origin.offset(5, 1, 0), openUpper, 2);
            report.check("open_door", FactionWarfareService.visibilityOf(observer, target)
                    == FactionWarfareService.LineOfSight.VISIBLE, "VISIBLE",
                    String.valueOf(FactionWarfareService.visibilityOf(observer, target)));
            clearCorridor(level, origin.offset(5, 0, 0), origin.offset(5, 2, 0));
            level.setBlock(origin.offset(5, -1, 0), Blocks.AIR.defaultBlockState(), 2);
            // Fence is 1.5 blocks tall: head sample passes above it (partial visibility).
            level.setBlock(origin.offset(5, 0, 0), Blocks.OAK_FENCE.defaultBlockState(), 2);
            report.check("fence_partial", FactionWarfareService.visibilityOf(observer, target)
                    == FactionWarfareService.LineOfSight.VISIBLE, "VISIBLE (head above fence)",
                    String.valueOf(FactionWarfareService.visibilityOf(observer, target)));
            clearCorridor(level, origin.offset(5, 0, 0), origin.offset(5, 2, 0));
            // Bottom slab is 0.5 blocks tall: partial visibility remains.
            level.setBlock(origin.offset(5, 0, 0), Blocks.STONE_SLAB.defaultBlockState(), 2);
            report.check("slab_partial", FactionWarfareService.visibilityOf(observer, target)
                    == FactionWarfareService.LineOfSight.VISIBLE, "VISIBLE (head above slab)",
                    String.valueOf(FactionWarfareService.visibilityOf(observer, target)));
            clearCorridor(level, origin.offset(5, 0, 0), origin.offset(5, 2, 0));
            // Radius boundary: 50.0 allowed, 50.1 rejected (distance is entity position based for detection).
            target.moveTo(50.5D, BASE_Y, 0.5D, 0.0F, 0.0F);
            report.check("radius_50_allowed", FactionWarfareService.withinDetectionRadiusAndVisible(
                    observer, target, FactionWarfareService.DETECTION_RADIUS), "true",
                    String.valueOf(FactionWarfareService.withinDetectionRadiusAndVisible(
                            observer, target, FactionWarfareService.DETECTION_RADIUS)));
            target.moveTo(50.6D, BASE_Y, 0.5D, 0.0F, 0.0F);
            report.check("radius_50.1_rejected", !FactionWarfareService.withinDetectionRadiusAndVisible(
                    observer, target, FactionWarfareService.DETECTION_RADIUS), "false",
                    String.valueOf(FactionWarfareService.withinDetectionRadiusAndVisible(
                            observer, target, FactionWarfareService.DETECTION_RADIUS)));
            target.moveTo(10.5D, BASE_Y, 0.5D, 0.0F, 0.0F);
            // Unloaded target chunk reports UNAVAILABLE, never clear or blocked.
            target.moveTo(200000.5D, BASE_Y, 0.5D, 0.0F, 0.0F);
            report.check("unloaded_target_unavailable", FactionWarfareService.visibilityOf(observer, target)
                    == FactionWarfareService.LineOfSight.UNAVAILABLE, "UNAVAILABLE",
                    String.valueOf(FactionWarfareService.visibilityOf(observer, target)));
            target.moveTo(10.5D, BASE_Y, 0.5D, 0.0F, 0.0F);
            report.check("ray_data_loaded", FactionWarfareService.lineOfSightDataAvailable(level,
                    new Vec3(0.5D, BASE_Y + 1.0D, 0.5D), new Vec3(10.5D, BASE_Y + 1.0D, 0.5D)), "true",
                    String.valueOf(FactionWarfareService.lineOfSightDataAvailable(level,
                            new Vec3(0.5D, BASE_Y + 1.0D, 0.5D), new Vec3(10.5D, BASE_Y + 1.0D, 0.5D))));
            report.check("ray_data_unloaded_rejected", !FactionWarfareService.lineOfSightDataAvailable(level,
                    new Vec3(0.5D, BASE_Y + 1.0D, 0.5D), new Vec3(20000.5D, BASE_Y + 1.0D, 0.5D)), "false",
                    String.valueOf(FactionWarfareService.lineOfSightDataAvailable(level,
                            new Vec3(0.5D, BASE_Y + 1.0D, 0.5D), new Vec3(20000.5D, BASE_Y + 1.0D, 0.5D))));
        } finally {
            observer.discard();
            target.discard();
            clearCorridor(level, origin.offset(-2, 0, 0), origin.offset(60, 3, 0));
        }
        return finish(report);
    }

    private static int runRange(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ServerLevel level = overworld(source);
        Report report = new Report(source, "TA-RANGE");
        for (var entry : WeaponRangeRegistry.catalogue().entrySet()) {
            source.sendSuccess(() -> Component.literal("[NFH] RANGE_CATALOGUE " + entry.getKey()
                    + "=" + entry.getValue().name() + ":" + entry.getValue().maxRangeBlocks()), false);
        }
        // Pure inclusive-boundary policy per category.
        for (WeaponRangeRegistry.Category category : WeaponRangeRegistry.Category.values()) {
            double r = category.maxRangeBlocks();
            if (Double.isInfinite(r)) {
                report.check("boundary_" + category.name(),
                        WeaponRangeRegistry.withinEngagementDistanceSqr(1.0e12D, r),
                        "unlimited", "true");
                continue;
            }
            boolean inside = WeaponRangeRegistry.withinEngagementDistanceSqr((r - 0.01D) * (r - 0.01D), r);
            boolean at = WeaponRangeRegistry.withinEngagementDistanceSqr(r * r, r);
            boolean outside = WeaponRangeRegistry.withinEngagementDistanceSqr((r + 0.01D) * (r + 0.01D), r);
            report.check("boundary_" + category.name(), inside && at && !outside,
                    "inside=true,at=true,outside=false", inside + "," + at + "," + outside);
        }
        report.check("unknown_fallback", WeaponRangeRegistry.maxEngagementRange(
                ResourceLocation.parse("mod:unknown_weapon")) == 10.0D, "10.0",
                String.valueOf(WeaponRangeRegistry.maxEngagementRange(ResourceLocation.parse("mod:unknown_weapon"))));
        report.check("mortar_native", Double.isInfinite(WeaponRangeRegistry.maxEngagementRange(
                ResourceLocation.parse("superbwarfare:mortar"))), "Infinity",
                String.valueOf(WeaponRangeRegistry.maxEngagementRange(ResourceLocation.parse("superbwarfare:mortar"))));
        BlockPos origin = new BlockPos(0, BASE_Y, 0);
        level.getChunkAt(origin);
        clearCorridor(level, origin.offset(-2, 0, 0), origin.offset(45, 3, 0));
        ArmorStand shooter = stand(level, 0.5D, BASE_Y, 0.5D);
        ArmorStand target = stand(level, 10.5D, BASE_Y, 0.5D);
        if (shooter == null || target == null) {
            report.check("setup", false, "entities created", "null");
            return finish(report);
        }
        try {
            // Verify the documented reference points: shooter eye -> target body center.
            double dy = shooter.getEyeY() - (target.getY() + target.getBbHeight() * 0.5D);
            double expected = 10.0D * 10.0D + dy * dy;
            double actual = WeaponRangeRegistry.engagementDistanceSqr(shooter, target);
            report.check("eye_to_center_reference", Math.abs(expected - actual) < 1e-6,
                    String.format("%.6f", expected), String.format("%.6f", actual));
            for (String id : new String[] {"superbwarfare:glock_17", "superbwarfare:m_4",
                    "superbwarfare:awm", "superbwarfare:rpg", "minecraft:crossbow", "minecraft:stone_sword"}) {
                Item item = BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(id)).orElse(null);
                if (item == null || item == Items.AIR) {
                    report.check("item_" + id, false, "registered item", "missing");
                    continue;
                }
                ItemStack stack = new ItemStack(item);
                double range = WeaponRangeRegistry.maxEngagementRange(stack);
                double horizontalForBoundary = Math.sqrt(Math.max(0.0D, range * range - dy * dy));
                target.moveTo(0.5D + horizontalForBoundary - 0.05D, BASE_Y, 0.5D, 0.0F, 0.0F);
                boolean justInside = WeaponRangeRegistry.withinEngagementRange(shooter, target, stack);
                // Floating-point tolerance for the exact boundary: 1e-5 block inside the max.
                target.moveTo(0.5D + horizontalForBoundary - 1.0E-5D, BASE_Y, 0.5D, 0.0F, 0.0F);
                boolean exact = WeaponRangeRegistry.withinEngagementRange(shooter, target, stack);
                target.moveTo(0.5D + horizontalForBoundary + 0.05D, BASE_Y, 0.5D, 0.0F, 0.0F);
                boolean justOutside = WeaponRangeRegistry.withinEngagementRange(shooter, target, stack);
                report.check("entity_boundary_" + id, justInside && exact && !justOutside,
                        "inside=" + true + ",exact=" + true + ",outside=" + false + " range=" + range,
                        "inside=" + justInside + ",exact=" + exact + ",outside=" + justOutside);
            }
        } finally {
            shooter.discard();
            target.discard();
            clearCorridor(level, origin.offset(-2, 0, 0), origin.offset(45, 3, 0));
        }
        return finish(report);
    }

    private static int runSwTypes(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        List<String> ids = new ArrayList<>();
        for (var entry : BuiltInRegistries.ENTITY_TYPE.entrySet()) {
            ResourceLocation id = BuiltInRegistries.ENTITY_TYPE.getKey(entry.getValue());
            if (id != null && "superbwarfare".equals(id.getNamespace())) ids.add(id.toString());
        }
        ids.sort(String::compareTo);
        source.sendSuccess(() -> Component.literal("[NFH] SW_ENTITY_TYPES (" + ids.size() + "): "
                + String.join(",", ids)), false);
        return ids.size();
    }

    private static int runContacts(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ServerLevel level = overworld(source);
        Report report = new Report(source, "TA-CONTACTS");
        FactionWarfareService warfare = FactionWarfareService.current().orElse(null);
        NpcService npcService = NpcService.current().orElse(null);
        if (warfare == null || npcService == null) {
            report.check("services", false, "warfare+npc services", "missing");
            return finish(report);
        }
        NewFrontiersWorldData data = warfare.data();
        String blocOwn = "newfrontiers:new_world_union";
        String blocEnemy = "newfrontiers:eastern_pact";
        BlockPos base = new BlockPos(0, BASE_Y, 24);
        // 150 blocks away in the same already-loaded, entity-ticking chunk (vertical offset).
        BlockPos far = new BlockPos(0, BASE_Y + 150, 24);
        level.getChunkAt(base);
        level.getChunkAt(base.offset(40, 0, 0));
        // Fixture preparation only: keep the fixture chunk entity-ticking for the scenario
        // (equivalent to a player keeping it loaded); production LOS never force-loads.
        level.setChunkForced(base.getX() >> 4, base.getZ() >> 4, true);
        level.setChunkForced((base.getX() + 40) >> 4, base.getZ() >> 4, true);
        clearCorridor(level, base.offset(-2, 0, 0), base.offset(48, 3, 0));
        long tick = level.getGameTime();
        List<UUID> settlements = new ArrayList<>();
        List<UUID> npcIds = new ArrayList<>();
        List<UUID> formationIds = new ArrayList<>();
        UUID conflictId = null;
        try {
            SettlementRecord own = new SettlementRecord(UUID.randomUUID(), "Harness Own",
                    "newfrontiers:north_american", blocOwn, level.dimension(), base,
                    SettlementStage.CAMP, 1, 0L);
            SettlementRecord enemy = new SettlementRecord(UUID.randomUUID(), "Harness Enemy",
                    "newfrontiers:soviet", blocEnemy, level.dimension(), base,
                    SettlementStage.CAMP, 1, 0L);
            data.add(own);
            settlements.add(own.id());
            data.ensureEconomy(own.id());
            data.add(enemy);
            settlements.add(enemy.id());
            data.ensureEconomy(enemy.id());
            conflictId = UUID.randomUUID();
            data.addConflict(new DiplomaticConflict(conflictId, ConflictType.TERRITORIAL_DISPUTE,
                    ConflictStatus.ACTIVE, ResourceLocation.parse(blocOwn),
                    Set.of(ResourceLocation.parse(blocOwn), ResourceLocation.parse(blocEnemy)),
                    tick, tick, 0L, "harness conflict"));
            NpcRecord observerRec = npcService.create(own.id(), "Harness Observer", level, base, tick);
            npcIds.add(observerRec.id());
            NpcRecord farRec = npcService.create(own.id(), "Harness Far Member", level, far, tick);
            npcIds.add(farRec.id());
            NpcRecord enemyRec1 = npcService.create(enemy.id(), "Harness Enemy One", level, base, tick);
            npcIds.add(enemyRec1.id());
            NpcRecord enemyRec2 = npcService.create(enemy.id(), "Harness Enemy Two", level, base, tick);
            npcIds.add(enemyRec2.id());
            var sObserver = npcService.spawn(source.getServer(), observerRec.id());
            var sFar = npcService.spawn(source.getServer(), farRec.id());
            var sEnemy1 = npcService.spawn(source.getServer(), enemyRec1.id());
            var sEnemy2 = npcService.spawn(source.getServer(), enemyRec2.id());
            report.check("spawn_npcs", sObserver.success() && sFar.success() && sEnemy1.success()
                    && sEnemy2.success(), "all spawned", sObserver.message() + " | " + sFar.message()
                    + " | " + sEnemy1.message() + " | " + sEnemy2.message());
            NpcEntity observer = entityFrom(data, level, observerRec.id());
            NpcEntity farMember = entityFrom(data, level, farRec.id());
            NpcEntity enemy1 = entityFrom(data, level, enemyRec1.id());
            NpcEntity enemy2 = entityFrom(data, level, enemyRec2.id());
            if (observer == null || farMember == null || enemy1 == null || enemy2 == null) {
                StringBuilder detail = new StringBuilder();
                for (UUID id : npcIds) {
                    NpcRecord rec = data.npc(id).orElse(null);
                    detail.append(id).append(":uuid=").append(rec == null ? "norec" : rec.entityUuid())
                            .append(":entity=").append(rec == null || rec.entityUuid() == null ? "?"
                                    : level.getEntity(rec.entityUuid())).append("; ");
                }
                int loadedNpcs = 0;
                for (Entity e : level.getEntities().getAll()) {
                    if (e instanceof NpcEntity npc) {
                        loadedNpcs++;
                        detail.append("liveNpc=").append(npc.getUUID()).append("/").append(npc.getNpcId())
                                .append("; ");
                    }
                }
                detail.append("loadedNpcCount=").append(loadedNpcs)
                        .append(" farLoaded=").append(level.isLoaded(far))
                        .append(" farEntityTicking=").append(level.isPositionEntityTicking(far))
                        .append(" baseEntityTicking=").append(level.isPositionEntityTicking(base));
                report.check("entities", false, "all entities present", "missing " + detail);
                return finish(report);
            }
            observer.moveTo(base.getX() + 0.5D, base.getY(), base.getZ() + 0.5D, 0.0F, 0.0F);
            farMember.moveTo(far.getX() + 0.5D, far.getY(), far.getZ() + 0.5D, 0.0F, 0.0F);
            enemy1.moveTo(base.getX() + 8.5D, base.getY(), base.getZ() + 0.5D, 0.0F, 0.0F);
            enemy2.moveTo(base.getX() + 12.5D, base.getY(), base.getZ() + 0.5D, 0.0F, 0.0F);
            UUID formationId = UUID.randomUUID();
            data.addMilitaryFormation(new MilitaryFormationRecord(formationId, ResourceLocation.parse(blocOwn),
                    own.id(), MilitaryFormationRecord.FormationType.INFANTRY,
                    MilitaryFormationRecord.FormationStatus.MOBILIZED,
                    List.of(new MilitaryFormationRecord.FormationMember(observerRec.id(), "INFANTRY", "miner", tick),
                            new MilitaryFormationRecord.FormationMember(farRec.id(), "INFANTRY", "miner", tick)),
                    List.of(), List.of(), MilitaryFormationRecord.FormationCommand.MOVE, null, null,
                    BlockPos.ZERO, 0, 0, tick, tick, "harness formation"));
            formationIds.add(formationId);

            var scan = warfare.scanForHostile(observer);
            report.check("direct_detection", scan.visible() && scan.target() == enemy1, "enemy1 nearest",
                    scan.state() + " target=" + (scan.target() == null ? "null" : scan.target().getName().getString()));
            List<FormationContact> contacts = warfare.contactsForFormation(formationId);
            report.check("contact_created_deduped", contacts.size() == 1
                    && contacts.getFirst().targetEntityId().equals(enemy1.getUUID()),
                    "1 contact enemy1", "count=" + contacts.size());
            report.check("detector_uuid", contacts.size() == 1
                    && observer.getUUID().equals(contacts.getFirst().detectorEntityId()),
                    observer.getUUID().toString(),
                    contacts.isEmpty() ? "none" : String.valueOf(contacts.getFirst().detectorEntityId()));
            var cached = warfare.scanForHostile(observer);
            report.check("dedupe_cache_hit", cached.visible() && cached.target() == enemy1
                    && warfare.contactsForFormation(formationId).size() == 1,
                    "cached visible, 1 contact", cached.state() + " count="
                            + warfare.contactsForFormation(formationId).size());
            var shared = warfare.contactForNpc(farMember);
            report.check("shared_contact_150_blocks", shared.isPresent()
                    && shared.get().targetEntityId().equals(enemy1.getUUID()),
                    "enemy1 contact shared", shared.map(c -> c.targetEntityId().toString()).orElse("none"));
            report.check("shared_not_omniscient", warfare.scanForHostile(farMember).state()
                    == FactionWarfareService.VisibilityState.NO_CONTACT, "NO_CONTACT",
                    String.valueOf(warfare.scanForHostile(farMember).state()));
            // Refresh: an additional visual contact is recorded; selection must follow the documented
            // deterministic priority (live valid target > most recently refreshed > lowest target UUID).
            warfare.recordVisualContact(observer, enemy2);
            FormationContact expectedBest = null;
            for (FormationContact c : warfare.contactsForFormation(formationId)) {
                if (expectedBest == null || c.updatedTick() > expectedBest.updatedTick()
                        || (c.updatedTick() == expectedBest.updatedTick()
                                && c.targetEntityId().compareTo(expectedBest.targetEntityId()) < 0)) {
                    expectedBest = c;
                }
            }
            var refreshed = warfare.contactForNpc(farMember);
            report.check("contact_priority_deterministic", refreshed.isPresent()
                    && expectedBest != null
                    && refreshed.get().targetEntityId().equals(expectedBest.targetEntityId()),
                    expectedBest == null ? "none" : expectedBest.targetEntityId().toString(),
                    refreshed.map(c -> c.targetEntityId().toString()).orElse("none"));
            var ordered = warfare.prioritizedContactsForFormation(formationId);
            report.check("contact_priority_list_ordered", !ordered.isEmpty()
                    && expectedBest != null && ordered.getFirst().targetEntityId().equals(expectedBest.targetEntityId()),
                    "first matches policy", ordered.getFirst().targetEntityId().toString());
            report.check("contact_cap_not_exceeded", warfare.contactsForFormation(formationId).size() <= 16,
                    "<=16", String.valueOf(warfare.contactsForFormation(formationId).size()));
            report.check("prioritized_list", warfare.prioritizedContactsForFormation(formationId).size() >= 1,
                    ">=1", String.valueOf(warfare.prioritizedContactsForFormation(formationId).size()));
            // Unrelated formation (enemy) must not see the own formation's contacts.
            UUID enemyFormationId = UUID.randomUUID();
            data.addMilitaryFormation(new MilitaryFormationRecord(enemyFormationId, ResourceLocation.parse(blocEnemy),
                    enemy.id(), MilitaryFormationRecord.FormationType.INFANTRY,
                    MilitaryFormationRecord.FormationStatus.MOBILIZED,
                    List.of(new MilitaryFormationRecord.FormationMember(enemyRec1.id(), "INFANTRY", "miner", tick)),
                    List.of(), List.of(), MilitaryFormationRecord.FormationCommand.MOVE, null, null,
                    BlockPos.ZERO, 0, 0, tick, tick, "harness enemy formation"));
            formationIds.add(enemyFormationId);
            report.check("formation_isolation", warfare.contactsForFormation(enemyFormationId).isEmpty(),
                    "0 enemy contacts", String.valueOf(warfare.contactsForFormation(enemyFormationId).size()));
            var diagnostics = warfare.visibilityDiagnostics();
            source.sendSuccess(() -> Component.literal("[NFH] VISIBILITY_DIAGNOSTICS budget="
                    + diagnostics.budgetPerTick() + " queued=" + diagnostics.queuedThisTick()
                    + " scans=" + diagnostics.scansThisTick() + " deferred=" + diagnostics.deferredThisTick()
                    + " cacheHits=" + diagnostics.cacheHitsThisTick() + " scansTotal="
                    + diagnostics.scansTotal() + " deferredTotal=" + diagnostics.deferredTotal()), false);
            report.check("diagnostics_budget_respected",
                    diagnostics.scansThisTick() <= diagnostics.budgetPerTick(), "scans<=budget",
                    diagnostics.scansThisTick() + "/" + diagnostics.budgetPerTick());
        } catch (Exception e) {
            report.check("exception", false, "no exception", e.getClass().getSimpleName() + ": " + e.getMessage());
        } finally {
            for (UUID formationId : formationIds) {
                try {
                    data.removeMilitaryFormation(formationId);
                } catch (Exception ignored) {
                }
            }
            for (UUID npcId : npcIds) {
                try {
                    npcService.delete(npcId, source.getServer());
                } catch (Exception ignored) {
                }
            }
            for (UUID settlementId : settlements) {
                try {
                    data.remove(settlementId);
                } catch (Exception ignored) {
                }
            }
            if (conflictId != null) {
                try {
                    data.removeConflict(conflictId);
                } catch (Exception ignored) {
                }
            }
            clearCorridor(level, base.offset(-2, 0, 0), base.offset(48, 3, 0));
            level.setChunkForced(base.getX() >> 4, base.getZ() >> 4, false);
            level.setChunkForced((base.getX() + 40) >> 4, base.getZ() >> 4, false);
        }
        return finish(report);
    }

    private static NpcEntity entityFrom(NewFrontiersWorldData data, ServerLevel level, UUID npcId) {
        NpcRecord record = data.npc(npcId).orElse(null);
        if (record == null || record.entityUuid() == null) return null;
        Entity entity = level.getEntity(record.entityUuid());
        return entity instanceof NpcEntity npc ? npc : null;
    }

    private static int runEvidence(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        ServerLevel level = overworld(source);
        Report report = new Report(source, "TA-EVIDENCE");
        FactionWarfareService warfare = FactionWarfareService.current().orElse(null);
        NpcService npcService = NpcService.current().orElse(null);
        if (warfare == null) {
            report.check("services", false, "warfare service", "missing");
            return finish(report);
        }
        NewFrontiersWorldData data = warfare.data();
        long tick = level.getGameTime();
        String attackerBloc = "newfrontiers:new_world_union";
        String defenderBloc = "newfrontiers:eastern_pact";
        UUID campaignId = UUID.randomUUID();
        UUID warId = UUID.randomUUID();
        CampaignRecord emptyCampaign = new CampaignRecord(campaignId, warId, ResourceLocation.parse(attackerBloc),
                ResourceLocation.parse(defenderBloc), CampaignRecord.CampaignType.CAPTURE_SETTLEMENT,
                CampaignRecord.CampaignStatus.MARCHING, UUID.randomUUID(), null, null, level.dimension(),
                new BlockPos(0, BASE_Y, 0), List.of(), 0, 0L, 10L, 1200L, tick - 5L, tick - 5L, 0L, "",
                "harness empty campaign");
        BattleRecord battle = new BattleRecord(UUID.randomUUID(), campaignId, ResourceLocation.parse(attackerBloc),
                ResourceLocation.parse(defenderBloc), BattleRecord.BattleStatus.ACTIVE, level.dimension(),
                new BlockPos(0, BASE_Y, 0), 32, List.of(), null, tick - 5L, tick - 5L, 0L, "", "harness battle");
        List<UUID> engagementIds = new ArrayList<>();
        try {
            FactionEngagementRecord unrelated = new FactionEngagementRecord(UUID.randomUUID(), "NPC_DAMAGE",
                    UUID.randomUUID(), attackerBloc, UUID.randomUUID(), defenderBloc, 1.0D, "harness",
                    "unrelated cross-faction engagement", tick);
            data.addFactionEngagement(unrelated);
            engagementIds.add(unrelated.id());
            report.check("empty_participants_zero", warfare.battleEvidenceCount(emptyCampaign, battle) == 0L, "0",
                    String.valueOf(warfare.battleEvidenceCount(emptyCampaign, battle)));

            SettlementRecord own = new SettlementRecord(UUID.randomUUID(), "Harness Evidence",
                    "newfrontiers:north_american", attackerBloc, level.dimension(),
                    new BlockPos(0, BASE_Y, 40), SettlementStage.CAMP, 1, 0L);
            data.add(own);
            UUID ownId = own.id();
            data.ensureEconomy(ownId);
            BlockPos home = new BlockPos(0, BASE_Y, 40);
            level.getChunkAt(home);
            NpcRecord participant = npcService.create(ownId, "Harness Participant", level, home, tick);
            UUID participantEntity = UUID.randomUUID();
            data.updateNpc(participant.withEntityUuid(participantEntity));
            UUID formationId = UUID.randomUUID();
            data.addMilitaryFormation(new MilitaryFormationRecord(formationId, ResourceLocation.parse(attackerBloc),
                    ownId, MilitaryFormationRecord.FormationType.INFANTRY,
                    MilitaryFormationRecord.FormationStatus.MOBILIZED,
                    List.of(new MilitaryFormationRecord.FormationMember(participant.id(), "INFANTRY", "miner", tick)),
                    List.of(), List.of(), MilitaryFormationRecord.FormationCommand.MOVE, null, null,
                    BlockPos.ZERO, 0, 0, tick, tick, "harness evidence formation"));
            CampaignRecord participantCampaign = new CampaignRecord(UUID.randomUUID(), warId,
                    ResourceLocation.parse(attackerBloc), ResourceLocation.parse(defenderBloc),
                    CampaignRecord.CampaignType.CAPTURE_SETTLEMENT, CampaignRecord.CampaignStatus.MARCHING,
                    UUID.randomUUID(), null, null, level.dimension(), new BlockPos(0, BASE_Y, 40),
                    List.of(formationId), 0, 0L, 10L, 1200L, tick - 5L, tick - 5L, 0L, "",
                    "harness participant campaign");
            // Unrelated evidence must still not count when the only participant has no matching record.
            FactionEngagementRecord attributed = new FactionEngagementRecord(UUID.randomUUID(), "NPC_DAMAGE",
                    participantEntity, attackerBloc, UUID.randomUUID(), defenderBloc, 2.0D, "harness",
                    "participant attributed", tick + 1L);
            data.addFactionEngagement(attributed);
            engagementIds.add(attributed.id());
            report.check("participant_attributed_counted",
                    warfare.battleEvidenceCount(participantCampaign, battle) == 1L, "1",
                    String.valueOf(warfare.battleEvidenceCount(participantCampaign, battle)));
            try {
                data.removeMilitaryFormation(formationId);
            } catch (Exception ignored) {
            }
            try {
                npcService.delete(participant.id(), source.getServer());
            } catch (Exception ignored) {
            }
            try {
                data.remove(ownId);
            } catch (Exception ignored) {
            }
        } catch (Exception e) {
            report.check("exception", false, "no exception", e.getClass().getSimpleName() + ": " + e.getMessage());
        } finally {
            for (UUID engagementId : engagementIds) {
                try {
                    data.removeFactionEngagement(engagementId);
                } catch (Exception ignored) {
                }
            }
        }
        return finish(report);
    }

    private static int finish(Report report) {
        String summary = "[NFH] HARNESS " + report.scenario() + " SUMMARY passed=" + report.passed()
                + " failed=" + report.failed();
        NewFrontiers.LOGGER.info(summary);
        report.source().sendSuccess(() -> Component.literal(summary), false);
        return report.failed() == 0 ? report.passed() : 0;
    }
}

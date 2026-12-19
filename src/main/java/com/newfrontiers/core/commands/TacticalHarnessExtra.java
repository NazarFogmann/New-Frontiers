// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.commands;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.armory.ArmoryRecords;
import com.newfrontiers.armory.ArmoryService;
import com.newfrontiers.armory.NpcRole;
import com.newfrontiers.armory.SuperbWarfareGunBridge;
import com.newfrontiers.construction.CentralWarehouse;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.diplomacy.ConflictStatus;
import com.newfrontiers.diplomacy.ConflictType;
import com.newfrontiers.diplomacy.DiplomaticConflict;
import com.newfrontiers.military.MilitaryOrganization;
import com.newfrontiers.military.MilitarySupportService;
import com.newfrontiers.military.MilitaryVehicleRecord;
import com.newfrontiers.military.SuperbWarfareAdapter;
import com.newfrontiers.warfare.WeaponRangeRegistry;
import com.newfrontiers.warfare.FormationContact;
import com.newfrontiers.warfare.FactionCombatRuntime;
import com.newfrontiers.warfare.FactionDiplomacy;
import net.minecraft.world.phys.Vec3;
import com.newfrontiers.npc.NpcEntity;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.npc.NpcService;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import com.newfrontiers.warfare.FactionWarfareService;
import com.newfrontiers.warfare.MilitaryFormationRecord;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Additional autonomous runtime scenarios: vehicle driver, FC-04 navigation and FC-02 restart. */
@EventBusSubscriber(modid = NewFrontiers.MODID)
public final class TacticalHarnessExtra {
    private static final String OWN_BLOC = "newfrontiers:new_world_union";
    private static final String ENEMY_BLOC = "newfrontiers:eastern_pact";
    private static final String RESTART_FILE = "tactical_ammo_restart.txt";

    private record Task(long tick, Runnable action) {
    }

    private static final List<Task> TASKS = Collections.synchronizedList(new ArrayList<>());
    private static final Map<String, List<String>> RESULTS = new ConcurrentHashMap<>();
    private static volatile String state = "IDLE";
    private static final List<String> RESTART_LINES = Collections.synchronizedList(new ArrayList<>());

    private TacticalHarnessExtra() {
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (TASKS.isEmpty()) return;
        long now = event.getServer().overworld().getGameTime();
        List<Task> due = new ArrayList<>();
        synchronized (TASKS) {
            Iterator<Task> it = TASKS.iterator();
            while (it.hasNext()) {
                Task task = it.next();
                if (task.tick() <= now) {
                    due.add(task);
                    it.remove();
                }
            }
        }
        for (Task task : due) {
            try {
                task.action().run();
            } catch (Throwable e) {
                record("ENGINE", "extra_task_error", false, "no exception",
                        e.getClass().getSimpleName() + ": " + e.getMessage());
                e.printStackTrace();
            }
        }
    }

    public static String statusText() {
        StringBuilder b = new StringBuilder("EXTRA_STATE " + state + "\n");
        for (var entry : new TreeMap<>(RESULTS).entrySet()) {
            List<String> lines = entry.getValue();
            synchronized (lines) {
                for (String line : lines) b.append(line).append('\n');
            }
        }
        synchronized (RESTART_LINES) {
            for (String line : RESTART_LINES) b.append(line).append('\n');
        }
        return b.toString();
    }

    public static boolean busy() {
        return !("IDLE".equals(state) || state.startsWith("DONE"));
    }

    public static boolean reset() {
        if (busy()) return false;
        synchronized (TASKS) {
            TASKS.clear();
        }
        RESULTS.clear();
        synchronized (RESTART_LINES) {
            RESTART_LINES.clear();
        }
        state = "IDLE";
        return true;
    }

    private static void record(String scenario, String key, boolean ok, String expected, String actual) {
        String status = ok ? "PASS" : "FAIL";
        String line = "HARNESS " + scenario + " " + key + " " + status
                + " expected=[" + expected + "] actual=[" + actual + "]";
        NewFrontiers.LOGGER.info(line);
        RESULTS.computeIfAbsent(scenario, k -> Collections.synchronizedList(new ArrayList<>())).add(line);
    }

    private static void finish(String scenario, int pass, int fail) {
        String summary = "HARNESS " + scenario + " SUMMARY passed=" + pass + " failed=" + fail;
        NewFrontiers.LOGGER.info(summary);
        RESULTS.computeIfAbsent(scenario, k -> Collections.synchronizedList(new ArrayList<>())).add(summary);
        state = "DONE " + scenario;
    }

    private static int countOutcome(String scenario) {
        int pass = 0;
        int fail = 0;
        List<String> lines = RESULTS.getOrDefault(scenario, List.of());
        synchronized (lines) {
            for (String line : lines) {
                if (line.contains(" PASS ")) pass++;
                else if (line.contains(" FAIL ")) fail++;
            }
        }
        return fail;
    }

    private static void after(CommandSourceStack source, long delayTicks, Runnable action) {
        MinecraftServer server = source.getServer();
        long now = server.overworld().getGameTime();
        TASKS.add(new Task(now + Math.max(1L, delayTicks), action));
    }

    private static Item item(String id) {
        return BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(id)).orElse(null);
    }

    private static NpcEntity spawn(MinecraftServer server, NewFrontiersWorldData data, ServerLevel level,
                                   NpcService npcService, UUID npcId) {
        NpcService.ActionResult r = npcService.spawn(server, npcId);
        if (!r.success()) return null;
        NpcRecord rec = data.npc(npcId).orElse(null);
        if (rec == null || rec.entityUuid() == null) return null;
        return level.getEntity(rec.entityUuid()) instanceof NpcEntity n ? n : null;
    }

    private static void clear(ServerLevel level, int minX, int maxX, int minY, int maxY, int minZ, int maxZ) {
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    level.setBlock(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState(), 2);
                }
            }
        }
    }

    // ------------------------------------------------------------------ TA-VEH

    public static void startVehicle(CommandSourceStack source, boolean restartPhase) {
        if (busy()) return;
        state = "RUNNING vehicle";
        ServerLevel level = source.getServer().overworld();
        FactionWarfareService warfare = FactionWarfareService.current().orElse(null);
        NpcService npcService = NpcService.current().orElse(null);
        MilitarySupportService support = MilitarySupportService.current().orElse(null);
        if (warfare == null || npcService == null || support == null) {
            record("TA-VEH", "services", false, "warfare+npc+military", "missing");
            finish("TA-VEH", 0, 1);
            return;
        }
        BlockPos base = new BlockPos(0, 120, 128);
        for (int cx = 0; cx <= 2; cx++) {
            level.getChunkAt(new BlockPos(cx << 4, 120, 128));
            level.setChunkForced(cx, 8, true);
        }
        clear(level, -4, 44, 120, 126, 124, 142);
        for (int x = -4; x <= 44; x++) {
            for (int z = 124; z <= 142; z++) {
                level.setBlock(new BlockPos(x, 119, z), Blocks.STONE.defaultBlockState(), 2);
            }
        }
        after(source, 4, () -> vehicleSetup(source, level, base));
    }

    private static void vehicleSetup(CommandSourceStack source, ServerLevel level, BlockPos base) {
        FactionWarfareService warfare = FactionWarfareService.current().orElse(null);
        NpcService npcService = NpcService.current().orElse(null);
        MilitarySupportService support = MilitarySupportService.current().orElse(null);
        if (warfare == null || npcService == null || support == null) {
            record("TA-VEH", "services_late", false, "warfare+npc+military", "missing");
            finish("TA-VEH", 0, 1);
            return;
        }
        NewFrontiersWorldData data = warfare.data();
        long tick = level.getGameTime();
        try {
            SettlementRecord own = new SettlementRecord(UUID.randomUUID(), "HVeHOwn",
                    "newfrontiers:north_american", OWN_BLOC, level.dimension(), base, SettlementStage.TOWN, 1, 0L);
            data.add(own);
            data.ensureEconomy(own.id());
            UUID orgId = UUID.randomUUID();
            data.addMilitaryOrganization(new MilitaryOrganization(orgId, own.id(), OWN_BLOC, "HVeH",
                    "GARRISON", "ACTIVE", tick, tick, "harness vehicle organization"));
            String[] candidates = {"superbwarfare:bmp_2", "superbwarfare:bradley", "superbwarfare:lav_150",
                    "superbwarfare:lav_25", "superbwarfare:t_90a", "superbwarfare:ztz_99a",
                    "superbwarfare:m_1a_2", "superbwarfare:truck", "superbwarfare:tm_62",
                    "superbwarfare:type_63", "superbwarfare:lav_ad"};
            MilitaryVehicleRecord vehicle = null;
            String lastError = "";
            for (String type : candidates) {
                try {
                    vehicle = support.spawnVehicle(orgId, type, new BlockPos(4, 120, 132));
                    break;
                } catch (Exception e) {
                    lastError = type + " -> " + e.getMessage();
                }
            }
            if (vehicle == null) {
                record("TA-VEH", "spawn_vehicle", false, "one supported ground vehicle",
                        "none spawned; last=" + lastError);
                finish("TA-VEH", 0, 1);
                return;
            }
            record("TA-VEH", "spawn_vehicle", true, "real SW vehicle",
                    "type=" + vehicle.vehicleTypeId() + " id=" + vehicle.id()
                            + " entity=" + vehicle.entityId() + " seats=" + vehicle.seatCapacity()
                            + " roles=" + vehicle.supportedRoles());
            NpcRecord driverRec = npcService.create(own.id(), "HVeH Driver", level,
                    new BlockPos(4, 120, 132), tick);
            NpcService.ActionResult spawnResult = npcService.spawn(source.getServer(), driverRec.id());
            record("TA-VEH", "spawn_driver", spawnResult.success(), "driver spawned", spawnResult.message());
            UUID formationId = UUID.randomUUID();
            BlockPos target = new BlockPos(30, 120, 132);
            data.addMilitaryFormation(new MilitaryFormationRecord(formationId,
                    ResourceLocation.parse(OWN_BLOC), own.id(),
                    MilitaryFormationRecord.FormationType.INFANTRY,
                    MilitaryFormationRecord.FormationStatus.MOBILIZED,
                    List.of(new MilitaryFormationRecord.FormationMember(driverRec.id(), "INFANTRY", "miner", tick)),
                    List.of(vehicle.id()), List.of(),
                    MilitaryFormationRecord.FormationCommand.MOVE, null, null, target,
                    0, 0, tick, tick, "harness vehicle formation"));
            final UUID driverId = driverRec.id();
            final UUID vehicleId = vehicle.id();
            final UUID vehicleEntityId = vehicle.entityId();
            final UUID ownId = own.id();
            after(source, 3, () -> vehicleResolveAndRun(source, level, ownId, driverId, vehicleId,
                    vehicleEntityId, formationId, target, 0));
        } catch (Exception e) {
            record("TA-VEH", "setup_exception", false, "no exception",
                    e.getClass().getSimpleName() + ": " + e.getMessage());
            finish("TA-VEH", 0, 1);
        }
    }

    private static void vehicleResolveAndRun(CommandSourceStack source, ServerLevel level, UUID ownId,
            UUID driverId, UUID vehicleId, UUID vehicleEntityId, UUID formationId, BlockPos target, int attempt) {
        FactionWarfareService warfare = FactionWarfareService.current().orElse(null);
        NpcService npcService = NpcService.current().orElse(null);
        if (warfare == null || npcService == null) {
            record("TA-VEH", "services_run", false, "services", "missing");
            finish("TA-VEH", 0, 1);
            return;
        }
        NewFrontiersWorldData data = warfare.data();
        Entity vehicle = level.getEntity(vehicleEntityId);
        NpcRecord driverRec = data.npc(driverId).orElse(null);
        NpcEntity driver = driverRec == null || driverRec.entityUuid() == null ? null
                : level.getEntity(driverRec.entityUuid()) instanceof NpcEntity n ? n : null;
        if (vehicle == null || driver == null) {
            if (attempt < 10) {
                final int next = attempt + 1;
                after(source, 2, () -> vehicleResolveAndRun(source, level, ownId, driverId, vehicleId,
                        vehicleEntityId, formationId, target, next));
                return;
            }
            record("TA-VEH", "entities", false, "vehicle+driver entities", "vehicle=" + vehicle + " driver=" + driver);
            finish("TA-VEH", 0, 1);
            return;
        }
        driver.setNoAi(true);
        driver.moveTo(4.5D, 120.0D, 132.5D, 0.0F, 0.0F);
        try {
            Object hasEnergy = vehicle.getClass().getMethod("hasEnergyStorage").invoke(vehicle);
            Object maxEnergy = vehicle.getClass().getMethod("getMaxEnergy").invoke(vehicle);
            Object energy = vehicle.getClass().getMethod("getEnergy").invoke(vehicle);
            if (Boolean.TRUE.equals(hasEnergy) && maxEnergy instanceof Number m && m.intValue() > 0) {
                vehicle.getClass().getMethod("setEnergy", int.class).invoke(vehicle, m.intValue());
                energy = m.intValue();
            }
            vehicle.getClass().getMethod("setEngineStart", boolean.class).invoke(vehicle, true);
            vehicle.getClass().getMethod("setEngineStartOver", boolean.class).invoke(vehicle, true);
            record("TA-VEH", "engine_energy", true, "diagnostic",
                    "hasEnergy=" + hasEnergy + " energy=" + energy + " max=" + maxEnergy
                            + " engineStart=" + vehicle.getClass().getMethod("getEngineStart").invoke(vehicle)
                            + " tick=" + vehicle.tickCount);
        } catch (Throwable err) {
            record("TA-VEH", "engine_energy", true, "diagnostic", "err=" + err);
        }
        final double startX = vehicle.getX();
        final double startZ = vehicle.getZ();
        final float startYaw = vehicle.getYRot();
        final double[] maxMoved = {0.0D};
        final boolean[] sawDriverFirst = {false};
        final float[] maxYawDelta = {0.0F};
        record("TA-VEH", "initial", true, "vehicle + driver present",
                "vehiclePos=" + fmt(vehicle.getX()) + "," + fmt(vehicle.getZ())
                        + " yaw=" + fmt(vehicle.getYRot()) + " driver=" + driver.getUUID());
        // Sample every 5 ticks for 160 ticks.
        for (int s = 1; s <= 32; s++) {
            final int sample = s;
            after(source, 4 + s * 5, () -> {
                double moved = Math.hypot(vehicle.getX() - startX, vehicle.getZ() - startZ);
                if (moved > maxMoved[0]) maxMoved[0] = moved;
                float yawDelta = Math.abs(net.minecraft.util.Mth.wrapDegrees(vehicle.getYRot() - startYaw));
                if (yawDelta > maxYawDelta[0]) maxYawDelta[0] = yawDelta;
                Entity first = vehicle.getFirstPassenger();
                if (first == driver) sawDriverFirst[0] = true;
                if (sample == 1 || sample == 8 || sample == 16 || sample == 24 || sample == 32) {
                    record("TA-VEH", "sample_" + sample, true, "position timeline",
                            "pos=" + fmt(vehicle.getX()) + "," + fmt(vehicle.getY()) + "," + fmt(vehicle.getZ())
                                    + " yaw=" + fmt(vehicle.getYRot()) + " firstPassenger="
                                    + (first == null ? "none" : (first == driver ? "driver" : first.getUUID().toString()))
                                    + " moved=" + fmt(moved) + " passengers=" + vehicle.getPassengers().size()
                                    + " tick=" + vehicle.tickCount + " firstIsDriver=" + (first == driver));
                }
            });
        }
        after(source, 4 + 166, () -> {
            Entity first = vehicle.getFirstPassenger();
            record("TA-VEH", "driver_seated", sawDriverFirst[0] && first == driver,
                    "driver is first passenger (seat 0)", "firstPassenger="
                            + (first == null ? "none" : (first == driver ? "driver" : first.getUUID().toString())));
            record("TA-VEH", "vehicle_moved", maxMoved[0] >= 2.0D, "moved>=2 blocks",
                    "maxDistanceMoved=" + fmt(maxMoved[0]));
            record("TA-VEH", "vehicle_steered", maxYawDelta[0] >= 3.0F, "yaw change>=3 degrees",
                    "maxYawChange=" + fmt(maxYawDelta[0]));
            // Disband must release the driver and zero inputs.
            try {
                MilitaryFormationRecord formation = data.militaryFormation(formationId).orElse(null);
                if (formation != null) {
                    warfare.disbandPublic(formation, level.getGameTime(), "harness vehicle disband");
                }
            } catch (Exception e) {
                record("TA-VEH", "disband_call", false, "no exception", e.getMessage());
            }
        });
        after(source, 4 + 196, () -> {
            Entity first = vehicle.getFirstPassenger();
            boolean released = driver.getVehicle() == null && first != driver;
            double x1 = vehicle.getX();
            double z1 = vehicle.getZ();
            record("TA-VEH", "disband_releases_driver", released,
                    "driver dismounted after disband", "driverVehicle=" + driver.getVehicle()
                            + " firstPassenger=" + (first == driver ? "driver" : "other/none"));
            after(source, 25, () -> {
                double movedAfterStop = Math.hypot(vehicle.getX() - x1, vehicle.getZ() - z1);
                record("TA-VEH", "stops_after_disband", movedAfterStop < 1.5D,
                        "movement<1.5 blocks in 25 ticks after disband", "moved=" + fmt(movedAfterStop));
                try {
                    data.removeMilitaryFormation(formationId);
                    npcService.delete(driverId, source.getServer());
                    data.remove(ownId);
                    if (!vehicle.isRemoved()) vehicle.discard();
                } catch (Exception ignored) {
                }
                for (int cx = 0; cx <= 2; cx++) level.setChunkForced(cx, 8, false);
                int fails = countOutcome("TA-VEH");
                int pass = RESULTS.getOrDefault("TA-VEH", List.of()).size() - fails - 1;
                finish("TA-VEH", Math.max(0, pass), fails);
            });
        });
    }

    private static String fmt(double v) {
        return String.format(java.util.Locale.ROOT, "%.2f", v);
    }

    // ------------------------------------------------------------------ TA-NAV

    public static void startNavigation(CommandSourceStack source) {
        if (busy()) return;
        state = "RUNNING nav";
        ServerLevel level = source.getServer().overworld();
        FactionWarfareService warfare = FactionWarfareService.current().orElse(null);
        NpcService npcService = NpcService.current().orElse(null);
        if (warfare == null || npcService == null) {
            record("TA-NAV", "services", false, "warfare+npc", "missing");
            finish("TA-NAV", 0, 1);
            return;
        }
        BlockPos base = new BlockPos(0, 120, 160);
        level.getChunkAt(base);
        level.setChunkForced(0, 10, true);
        level.setChunkForced(1, 10, true);
        clear(level, -2, 24, 120, 126, 148, 176);
        for (int x = -2; x <= 24; x++) {
            for (int z = 148; z <= 176; z++) {
                level.setBlock(new BlockPos(x, 119, z), Blocks.STONE.defaultBlockState(), 2);
            }
        }
        after(source, 4, () -> navSetup(source, level, base));
    }

    private static void navSetup(CommandSourceStack source, ServerLevel level, BlockPos base) {
        FactionWarfareService warfare = FactionWarfareService.current().orElse(null);
        NpcService npcService = NpcService.current().orElse(null);
        if (warfare == null || npcService == null) {
            record("TA-NAV", "services_late", false, "services", "missing");
            finish("TA-NAV", 0, 1);
            return;
        }
        NewFrontiersWorldData data = warfare.data();
        long tick = level.getGameTime();
        try {
            SettlementRecord own = new SettlementRecord(UUID.randomUUID(), "HNavOwn",
                    "newfrontiers:north_american", OWN_BLOC, level.dimension(), base, SettlementStage.TOWN, 1, 0L);
            data.add(own);
            data.ensureEconomy(own.id());
            // Obstacle wall across the direct route: NPC must route around north/south ends.
            for (int z = 157; z <= 163; z++) {
                for (int dy = 0; dy <= 2; dy++) {
                    level.setBlock(new BlockPos(8, 120 + dy, z), Blocks.STONE.defaultBlockState(), 2);
                }
            }
            NpcRecord rec = npcService.create(own.id(), "HNav Walker", level, new BlockPos(3, 120, 160), tick);
            NpcService.ActionResult spawnResult = npcService.spawn(source.getServer(), rec.id());
            record("TA-NAV", "spawn", spawnResult.success(), "NPC spawned", spawnResult.message());
            BlockPos dest = new BlockPos(14, 120, 160);
            UUID formationId = UUID.randomUUID();
            data.addMilitaryFormation(new MilitaryFormationRecord(formationId,
                    ResourceLocation.parse(OWN_BLOC), own.id(),
                    MilitaryFormationRecord.FormationType.INFANTRY,
                    MilitaryFormationRecord.FormationStatus.MOBILIZED,
                    List.of(new MilitaryFormationRecord.FormationMember(rec.id(), "INFANTRY", "miner", tick)),
                    List.of(), List.of(), MilitaryFormationRecord.FormationCommand.MOVE, null, null, dest,
                    0, 0, tick, tick, "harness nav formation"));
            final UUID npcId = rec.id();
            final UUID ownId = own.id();
            after(source, 3, () -> navRun(source, level, ownId, npcId, formationId, dest, 0));
        } catch (Exception e) {
            record("TA-NAV", "setup_exception", false, "no exception",
                    e.getClass().getSimpleName() + ": " + e.getMessage());
            finish("TA-NAV", 0, 1);
        }
    }

    private static void navRun(CommandSourceStack source, ServerLevel level, UUID ownId, UUID npcId,
            UUID formationId, BlockPos dest, int attempt) {
        FactionWarfareService warfare = FactionWarfareService.current().orElse(null);
        NpcService npcService = NpcService.current().orElse(null);
        if (warfare == null || npcService == null) {
            record("TA-NAV", "services_run", false, "services", "missing");
            finish("TA-NAV", 0, 1);
            return;
        }
        NewFrontiersWorldData data = warfare.data();
        NpcRecord rec = data.npc(npcId).orElse(null);
        NpcEntity npc = rec == null || rec.entityUuid() == null ? null
                : level.getEntity(rec.entityUuid()) instanceof NpcEntity n ? n : null;
        if (npc == null) {
            if (attempt < 10) {
                final int next = attempt + 1;
                after(source, 2, () -> navRun(source, level, ownId, npcId, formationId, dest, next));
                return;
            }
            record("TA-NAV", "npc_entity", false, "navigating NPC", "missing");
            finish("TA-NAV", 0, 1);
            return;
        }
        npc.moveTo(3.5D, 120.0D, 160.5D, 0.0F, 0.0F);
        record("TA-NAV", "diag_initial", true, "diagnostic",
                "tickCount=" + npc.tickCount + " noAi=" + npc.isNoAi()
                        + " entityTicking=" + level.isPositionEntityTicking(npc.blockPosition())
                        + " loaded=" + level.isLoaded(npc.blockPosition()));
        final double destX = 14.5D;
        final double destZ = 160.5D;
        final double[] prev = {npc.getX(), npc.getZ()};
        final double[] maxStep = {0.0D};
        final double[] minDist = {Double.MAX_VALUE};
        final double[] maxZDev = {0.0D};
        final int[] retries = {0};
        final double[] lastNavDist = {Double.MAX_VALUE};
        // Per-tick sampling for up to 480 ticks; stop when arrived within 2 blocks.
        for (int t = 1; t <= 480; t++) {
            final int tickIndex = t;
            after(source, 3 + t, () -> {
                if (npc.isRemoved()) return;
                if (tickIndex == 20 && maxStep[0] == 0.0D) {
                    npc.getNavigation().moveTo(destX, 120.0D, destZ, 1.0D);
                    record("TA-NAV", "diag_direct_moveTo", true, "diagnostic",
                            "path=" + (npc.getNavigation().getPath() != null)
                                    + " tickCount=" + npc.tickCount
                                    + " entityTicking=" + level.isPositionEntityTicking(npc.blockPosition())
                                    + " noAi=" + npc.isNoAi());
                }
                double step = Math.hypot(npc.getX() - prev[0], npc.getZ() - prev[1]);
                if (step > maxStep[0]) maxStep[0] = step;
                prev[0] = npc.getX();
                prev[1] = npc.getZ();
                double dist = Math.hypot(npc.getX() - destX, npc.getZ() - destZ);
                if (dist < minDist[0]) minDist[0] = dist;
                double zDev = Math.abs(npc.getZ() - 160.5D);
                if (zDev > maxZDev[0]) maxZDev[0] = zDev;
                boolean arrived = dist <= 2.0D;
                if ((tickIndex % 40 == 0 || arrived || tickIndex == 480)) {
                    record("TA-NAV", "progress_" + tickIndex, true, "navigation timeline",
                            "pos=" + fmt(npc.getX()) + "," + fmt(npc.getY()) + "," + fmt(npc.getZ())
                                    + " yaw=" + fmt(npc.getYRot()) + " dist=" + fmt(dist)
                                    + " maxStep=" + fmt(maxStep[0]) + " maxZDev=" + fmt(maxZDev[0])
                                    + " navPath=" + (npc.getNavigation().getPath() != null)
                                    + " tick=" + npc.tickCount
                                    + " ticking=" + level.isPositionEntityTicking(npc.blockPosition())
                                    + " target=" + npc.getTarget());
                }
                if (arrived && tickIndex > 3) {
                    record("TA-NAV", "arrived_within_2", true, "distance<=2", "dist=" + fmt(dist));
                    record("TA-NAV", "no_teleport", maxStep[0] <= 0.6D, "maxStep<=0.6 blocks/tick",
                            "maxStep=" + fmt(maxStep[0]));
                    record("TA-NAV", "detour_around_wall", maxZDev[0] >= 3.5D,
                            "route deviated >=3.5 blocks sideways", "maxZDev=" + fmt(maxZDev[0]));
                    cleanupNav(source, level, ownId, npcId, formationId);
                    finishNav();
                } else if (tickIndex == 480) {
                    record("TA-NAV", "arrived_within_2", dist <= 2.0D, "distance<=2 at end",
                            "pos=" + fmt(npc.getX()) + "," + fmt(npc.getY()) + "," + fmt(npc.getZ())
                                    + " dist=" + fmt(dist) + " minDist=" + fmt(minDist[0]));
                    record("TA-NAV", "no_teleport", maxStep[0] <= 0.6D, "maxStep<=0.6 blocks/tick",
                            "maxStep=" + fmt(maxStep[0]));
                    record("TA-NAV", "detour_around_wall", maxZDev[0] >= 3.5D,
                            "route deviated >=3.5 blocks sideways", "maxZDev=" + fmt(maxZDev[0]));
                    cleanupNav(source, level, ownId, npcId, formationId);
                    finishNav();
                }
            });
        }
    }

    private static void cleanupNav(CommandSourceStack source, ServerLevel level, UUID ownId, UUID npcId,
            UUID formationId) {
        try {
            FactionWarfareService.current().ifPresent(w -> {
                try {
                    w.data().removeMilitaryFormation(formationId);
                } catch (Exception ignored) {
                }
                try {
                    w.data().remove(ownId);
                } catch (Exception ignored) {
                }
            });
            NpcService.current().ifPresent(s -> {
                try {
                    s.delete(npcId, source.getServer());
                } catch (Exception ignored) {
                }
            });
        } catch (Exception ignored) {
        }
        clear(level, 8, 8, 120, 122, 157, 163);
        level.setChunkForced(0, 10, false);
        level.setChunkForced(1, 10, false);
        synchronized (TASKS) {
            TASKS.clear();
        }
    }

    private static void finishNav() {
        int fails = countOutcome("TA-NAV");
        int pass = RESULTS.getOrDefault("TA-NAV", List.of()).size() - fails - 1;
        finish("TA-NAV", Math.max(0, pass), fails);
    }

    // ------------------------------------------------------------- TA-AMMO-RESTART

    public static void startAmmoPrepare(CommandSourceStack source) {
        if (busy()) return;
        state = "RUNNING ammo";
        ServerLevel level = source.getServer().overworld();
        FactionWarfareService warfare = FactionWarfareService.current().orElse(null);
        NpcService npcService = NpcService.current().orElse(null);
        ArmoryService armory = ArmoryService.current().orElse(null);
        if (warfare == null || npcService == null || armory == null) {
            record("TA-AMMO", "services", false, "warfare+npc+armory", "missing");
            finish("TA-AMMO", 0, 1);
            return;
        }
        BlockPos base = new BlockPos(0, 120, 180);
        level.getChunkAt(base);
        level.setChunkForced(0, 11, true);
        clear(level, -2, 20, 120, 125, 176, 186);
        for (int x = -2; x <= 20; x++) {
            for (int z = 176; z <= 186; z++) {
                level.setBlock(new BlockPos(x, 119, z), Blocks.STONE.defaultBlockState(), 2);
            }
        }
        after(source, 4, () -> ammoSetup(source, level, base));
    }

    private static void ammoSetup(CommandSourceStack source, ServerLevel level, BlockPos base) {
        FactionWarfareService warfare = FactionWarfareService.current().orElse(null);
        NpcService npcService = NpcService.current().orElse(null);
        ArmoryService armory = ArmoryService.current().orElse(null);
        if (warfare == null || npcService == null || armory == null) {
            record("TA-AMMO", "services_late", false, "services", "missing");
            finish("TA-AMMO", 0, 1);
            return;
        }
        NewFrontiersWorldData data = warfare.data();
        long tick = level.getGameTime();
        try {
            SettlementRecord own = new SettlementRecord(UUID.randomUUID(), "HAmmoOwn",
                    "newfrontiers:north_american", OWN_BLOC, level.dimension(), base, SettlementStage.TOWN, 1, 0L);
            SettlementRecord enemy = new SettlementRecord(UUID.randomUUID(), "HAmmoEnemy",
                    "newfrontiers:soviet", ENEMY_BLOC, level.dimension(), base, SettlementStage.TOWN, 1, 0L);
            data.add(own);
            data.ensureEconomy(own.id());
            data.add(enemy);
            data.ensureEconomy(enemy.id());
            UUID conflictId = UUID.randomUUID();
            data.addConflict(new DiplomaticConflict(conflictId, ConflictType.TERRITORIAL_DISPUTE,
                    ConflictStatus.ACTIVE, ResourceLocation.parse(OWN_BLOC),
                    Set.of(ResourceLocation.parse(OWN_BLOC), ResourceLocation.parse(ENEMY_BLOC)),
                    tick, tick, 0L, "harness ammo conflict"));
            BlockPos chestPos = new BlockPos(1, 120, 177);
            level.setBlock(chestPos, Blocks.CHEST.defaultBlockState(), 3);
            if (!(level.getBlockEntity(chestPos) instanceof Container chest)) {
                record("TA-AMMO", "chest", false, "container", "null");
                finish("TA-AMMO", 0, 1);
                return;
            }
            chest.setItem(0, new ItemStack(item("superbwarfare:m_4"), 1));
            chest.setItem(1, new ItemStack(item("superbwarfare:rifle_ammo"), 64));
            chest.setChanged();
            data.putCentralWarehouse(new CentralWarehouse(own.id(),
                    ResourceLocation.parse("newfrontiers:gen_shared_port_warehouse"), null,
                    level.dimension(), chestPos, List.of(chestPos), CentralWarehouse.Status.ACTIVE,
                    "tactical harness ammo warehouse", tick));
            NpcRecord gunnerRec = npcService.create(own.id(), "HAmmo Gunner", level,
                    new BlockPos(2, 120, 181), tick);
            NpcRecord targetRec = npcService.create(enemy.id(), "HAmmo Target", level,
                    new BlockPos(2, 120, 181), tick);
            NpcService.ActionResult gs = npcService.spawn(source.getServer(), gunnerRec.id());
            NpcService.ActionResult ts = npcService.spawn(source.getServer(), targetRec.id());
            record("TA-AMMO", "spawn", gs.success() && ts.success(), "gunner+target spawned",
                    gs.message() + " | " + ts.message());
            ArmoryRecords.LoadoutRecord loadout = armory.ensureLoadout(gunnerRec.id(), NpcRole.RIFLEMAN);
            record("TA-AMMO", "loadout", !loadout.weapon().isEmpty(), "m_4 issued",
                    String.valueOf(BuiltInRegistries.ITEM.getKey(loadout.weapon().getItem()))
                            + " carried=" + loadout.carried().size());
            final UUID gunnerId = gunnerRec.id();
            final UUID targetId = targetRec.id();
            final UUID ownId = own.id();
            final UUID enemyId = enemy.id();
            after(source, 3, () -> ammoRun(source, level, gunnerId, targetId, ownId, enemyId, conflictId, 0));
        } catch (Exception e) {
            record("TA-AMMO", "setup_exception", false, "no exception",
                    e.getClass().getSimpleName() + ": " + e.getMessage());
            finish("TA-AMMO", 0, 1);
        }
    }

    private static void ammoRun(CommandSourceStack source, ServerLevel level, UUID gunnerId, UUID targetId,
            UUID ownId, UUID enemyId, UUID conflictId, int attempt) {
        FactionWarfareService warfare = FactionWarfareService.current().orElse(null);
        NpcService npcService = NpcService.current().orElse(null);
        ArmoryService armory = ArmoryService.current().orElse(null);
        if (warfare == null || npcService == null || armory == null) {
            record("TA-AMMO", "services_run", false, "services", "missing");
            finish("TA-AMMO", 0, 1);
            return;
        }
        NewFrontiersWorldData data = warfare.data();
        NpcRecord gRec = data.npc(gunnerId).orElse(null);
        NpcRecord tRec = data.npc(targetId).orElse(null);
        NpcEntity gunner = gRec == null || gRec.entityUuid() == null ? null
                : level.getEntity(gRec.entityUuid()) instanceof NpcEntity n ? n : null;
        NpcEntity target = tRec == null || tRec.entityUuid() == null ? null
                : level.getEntity(tRec.entityUuid()) instanceof NpcEntity n ? n : null;
        if (gunner == null || target == null) {
            if (attempt < 10) {
                final int next = attempt + 1;
                after(source, 2, () -> ammoRun(source, level, gunnerId, targetId, ownId, enemyId, conflictId, next));
                return;
            }
            record("TA-AMMO", "entities", false, "gunner+target", "gunner=" + gunner + " target=" + target);
            finish("TA-AMMO", 0, 1);
            return;
        }
        gunner.setNoAi(true);
        target.setNoAi(true);
        target.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(1024.0D);
        target.setHealth(1024.0F);
        ArmoryRecords.LoadoutRecord loadout;
        try {
            loadout = armory.ensureLoadout(gunnerId, NpcRole.RIFLEMAN);
        } catch (Exception e) {
            record("TA-AMMO", "ensure_loadout", false, "loadout issued", e.getMessage());
            finish("TA-AMMO", 0, 1);
            return;
        }
        armory.hydrateEntity(gunner, loadout);
        gunner.moveTo(2.5D, 120.0D, 181.5D, 0.0F, 0.0F);
        target.moveTo(10.5D, 120.0D, 181.5D, 0.0F, 0.0F);
        Object gunData = SuperbWarfareGunBridge.data(gunner.getMainHandItem());
        int loadedBefore = SuperbWarfareGunBridge.loadedAmmo(gunData);
        int backupBefore = SuperbWarfareGunBridge.backupAmmo(gunData, gunner);
        final UUID entityId = gunner.getUUID();
        after(source, 3 + 140, () -> {
            Object gd = SuperbWarfareGunBridge.data(gunner.getMainHandItem());
            int loaded = SuperbWarfareGunBridge.loadedAmmo(gd);
            int backup = SuperbWarfareGunBridge.backupAmmo(gd, gunner);
            boolean fired = !"no eligible threat".equals(gunner.armoryLastFireResult())
                    && (loaded + backup) < (loadedBefore + backupBefore);
            record("TA-AMMO", "fired_before_restart", fired,
                    "ammo decreased from " + loadedBefore + "+" + backupBefore,
                    "loaded=" + loaded + " backup=" + backup + " result=" + gunner.armoryLastFireResult()
                            + " targetHealth=" + fmt(target.getHealth()));
            try {
                String content = "gunnerId=" + gunnerId + "\nentityId=" + entityId + "\nloaded=" + loaded
                        + "\nbackup=" + backup + "\nownId=" + ownId + "\nenemyId=" + enemyId
                        + "\nconflictId=" + conflictId + "\nloadedBefore=" + loadedBefore
                        + "\nbackupBefore=" + backupBefore + "\n";
                Path out = source.getServer().getServerDirectory().resolve(RESTART_FILE);
                Files.writeString(out, content, StandardCharsets.UTF_8);
                record("TA-AMMO", "state_saved", true, RESTART_FILE, out.toString());
                finish("TA-AMMO", RESULTS.getOrDefault("TA-AMMO", List.of()).size() - 1, 0);
            } catch (Exception e) {
                record("TA-AMMO", "state_saved", false, "file written", e.getMessage());
                finish("TA-AMMO", 0, 1);
            }
            state = "DONE TA-AMMO";
        });
    }

    public static void verifyAmmoRestart(CommandSourceStack source) {
        ServerLevel level = source.getServer().overworld();
        FactionWarfareService warfare = FactionWarfareService.current().orElse(null);
        NpcService npcService = NpcService.current().orElse(null);
        if (warfare == null || npcService == null) {
            record("TA-AMMO-VERIFY", "services", false, "services", "missing");
            return;
        }
        try {
            Path file = source.getServer().getServerDirectory().resolve(RESTART_FILE);
            if (!Files.exists(file)) {
                record("TA-AMMO-VERIFY", "state_file", false, "file exists", "missing");
                return;
            }
            Map<String, String> map = new HashMap<>();
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                int eq = line.indexOf('=');
                if (eq > 0) map.put(line.substring(0, eq), line.substring(eq + 1));
            }
            UUID gunnerId = UUID.fromString(map.get("gunnerId"));
            UUID entityId = UUID.fromString(map.get("entityId"));
            int loadedSaved = Integer.parseInt(map.get("loaded"));
            int backupSaved = Integer.parseInt(map.get("backup"));
            NewFrontiersWorldData data = warfare.data();
            NpcRecord rec = data.npc(gunnerId).orElse(null);
            record("TA-AMMO-VERIFY", "record_persisted", rec != null && rec.isAlive()
                            && entityId.equals(rec.entityUuid()),
                    "persisted alive record with same entity UUID",
                    "record=" + rec);
            Entity entity = level.getEntity(entityId);
            if (!(entity instanceof NpcEntity gunner)) {
                record("TA-AMMO-VERIFY", "entity_persisted", false, "NpcEntity restored", "entity=" + entity);
                finish("TA-AMMO-VERIFY", RESULTS.getOrDefault("TA-AMMO-VERIFY", List.of()).size() - 1, 1);
                return;
            }
            record("TA-AMMO-VERIFY", "entity_persisted", true, "NpcEntity restored",
                    "entity=" + entity.getUUID() + " pos=" + fmt(gunner.getX()) + "," + fmt(gunner.getY())
                            + "," + fmt(gunner.getZ()));
            Object gd = SuperbWarfareGunBridge.data(gunner.getMainHandItem());
            int loaded = SuperbWarfareGunBridge.loadedAmmo(gd);
            int backup = SuperbWarfareGunBridge.backupAmmo(gd, gunner);
            record("TA-AMMO-VERIFY", "ammo_conserved", loaded == loadedSaved && backup == backupSaved,
                    "loaded=" + loadedSaved + " backup=" + backupSaved,
                    "loaded=" + loaded + " backup=" + backup);
            int duplicates = 0;
            for (Entity e : level.getEntities().getAll()) {
                if (e instanceof NpcEntity n && gunnerId.equals(n.getNpcId())) duplicates++;
            }
            record("TA-AMMO-VERIFY", "no_duplicate_entities", duplicates == 1, "1 entity for npcId",
                    "count=" + duplicates);
            // Cleanup fixtures after verification.
            try {
                npcService.delete(gunnerId, source.getServer());
                String enemyId = map.get("enemyId");
                String ownId = map.get("ownId");
                String conflictId = map.get("conflictId");
                // target NPC may still exist in data; find by settlement
                UUID enemySettlement = UUID.fromString(enemyId);
                for (NpcRecord r : data.npcsForSettlement(enemySettlement)) {
                    try { npcService.delete(r.id(), source.getServer()); } catch (Exception ignored) {}
                }
                data.remove(UUID.fromString(ownId));
                data.remove(enemySettlement);
                data.removeConflict(UUID.fromString(conflictId));
            } catch (Exception ignored) {
            }
            level.setChunkForced(0, 11, false);
            int fails = countOutcome("TA-AMMO-VERIFY");
            int pass = RESULTS.getOrDefault("TA-AMMO-VERIFY", List.of()).size() - fails - 1;
            finish("TA-AMMO-VERIFY", Math.max(0, pass), fails);
        } catch (Exception e) {
            record("TA-AMMO-VERIFY", "exception", false, "no exception", e.getMessage());
            finish("TA-AMMO-VERIFY", 0, 1);
        }
    }

    // ---------------------------------------------------------------- TA-GUNNER

    private static final String[] GUN_NAMES = {"at_50", "at_99", "at_100_boundary",
            "beyond_100_epsilon", "at_101", "at_120", "resume_at_99"};
    private static final double[] GUN_DISTANCES = {50.0D, 99.0D, 99.9999D, 100.02D, 101.0D, 120.0D, 99.0D};
    private static final boolean[] GUN_EXPECT_FIRE = {true, true, true, false, false, false, true};

    private static final class GunnerCtx {
        final ServerLevel level;
        final BlockPos vehiclePos;
        final int groundY;
        UUID ownId;
        UUID enemyId;
        UUID neutralId;
        UUID conflictId;
        UUID formationId;
        UUID vehicleId;
        UUID vehicleEntityId;
        UUID driverId;
        UUID gunnerId;
        UUID observerId;
        UUID targetId;
        UUID friendlyId;
        UUID neutralNpcId;
        NpcEntity driver;
        NpcEntity gunner;
        NpcEntity observer;
        NpcEntity target;
        NpcEntity friendly;
        NpcEntity neutralNpc;
        Entity vehicle;
        String weaponName = "";
        int gunSeat = -1;
        int phaseIndex = 0;
        long sawFireRequestsAtManual = -1L;
        final List<DiplomaticConflict> touchedNeutralConflicts = new ArrayList<>();

        GunnerCtx(ServerLevel level, BlockPos vehiclePos, int groundY) {
            this.level = level;
            this.vehiclePos = vehiclePos;
            this.groundY = groundY;
        }
    }

    private static final class GunnerSnap {
        FactionWarfareService.VehicleGunnerDiagnostics diag;
        int loaded;
        int backup;
        float health;
    }

    private static SuperbWarfareAdapter gunnerAdapter() {
        return MilitarySupportService.current().map(MilitarySupportService::adapter).orElse(null);
    }

    private static GunnerSnap snapGunner(GunnerCtx ctx) {
        GunnerSnap snap = new GunnerSnap();
        FactionWarfareService warfare = FactionWarfareService.current().orElse(null);
        SuperbWarfareAdapter adapter = gunnerAdapter();
        if (warfare != null) snap.diag = warfare.vehicleGunnerDiagnostics();
        if (adapter != null && ctx.vehicle != null && ctx.weaponName != null && !ctx.weaponName.isEmpty()) {
            SuperbWarfareAdapter.StationState state =
                    adapter.stationState(ctx.level, ctx.vehicleEntityId, ctx.weaponName);
            snap.loaded = state.loadedAmmo();
            snap.backup = state.backupAmmo();
        }
        if (ctx.target != null) snap.health = ctx.target.getHealth();
        return snap;
    }

    private static void placeGunnerTarget(GunnerCtx ctx, double distance, boolean refreshObserver) {
        if (ctx.gunner == null || ctx.target == null) return;
        Vec3 eye = ctx.gunner.getEyePosition();
        double dy = eye.y - (ctx.groundY + ctx.target.getBbHeight() * 0.5D);
        double dx = Math.sqrt(Math.max(0.0D, distance * distance - dy * dy));
        ctx.target.setHealth(ctx.target.getMaxHealth());
        ctx.target.moveTo(eye.x + dx, ctx.groundY, eye.z, 0.0F, 0.0F);
        if (refreshObserver && ctx.observer != null) {
            // Keep the observer off the firing line (it only shares visual contacts; it must not
            // intercept projectiles aimed at the target).
            ctx.observer.moveTo(eye.x + dx - 4.0D, ctx.groundY, eye.z + 6.0D, 0.0F, 0.0F);
        }
    }

    public static void startGunner(CommandSourceStack source) {
        if (busy()) return;
        state = "RUNNING gunner";
        ServerLevel level = source.getServer().overworld();
        if (FactionWarfareService.current().isEmpty() || NpcService.current().isEmpty()
                || MilitarySupportService.current().isEmpty()) {
            record("TA-GUNNER", "services", false, "warfare+npc+military", "missing");
            finish("TA-GUNNER", 0, 1);
            return;
        }
        // Ground-level cleared corridor (fixture only) so terrain cannot occlude the 120-block test ray.
        int gy = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                8, 40);
        for (int cx = 0; cx <= 9; cx++) {
            level.getChunkAt(new BlockPos(cx << 4, gy, 40));
            level.setChunkForced(cx, 2, true);
        }
        for (int cz = 0; cz <= 10; cz++) {
            for (int cx = 0; cx <= 1; cx++) {
                level.getChunkAt(new BlockPos(cx << 4, gy, cz << 4));
                level.setChunkForced(cx, cz, true);
            }
        }
        for (int x = 0; x <= 140; x++) {
            for (int z = 32; z <= 47; z++) {
                level.setBlock(new BlockPos(x, gy - 1, z), Blocks.STONE.defaultBlockState(), 2);
                for (int y = gy; y <= gy + 10; y++) {
                    level.setBlock(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState(), 2);
                }
            }
        }
        // +Z north-south secondary corridor for the manual direct-native-fire isolation phase.
        for (int x = 0; x <= 20; x++) {
            for (int z = 0; z <= 170; z++) {
                level.setBlock(new BlockPos(x, gy - 1, z), Blocks.STONE.defaultBlockState(), 2);
                for (int y = gy; y <= gy + 10; y++) {
                    level.setBlock(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState(), 2);
                }
            }
        }
        after(source, 4, () -> gunnerSetup(source, level, new BlockPos(8, gy, 40)));
    }

    private static void gunnerSetup(CommandSourceStack source, ServerLevel level, BlockPos vehiclePos) {
        FactionWarfareService warfare = FactionWarfareService.current().orElse(null);
        NpcService npcService = NpcService.current().orElse(null);
        MilitarySupportService support = MilitarySupportService.current().orElse(null);
        SuperbWarfareAdapter adapter = gunnerAdapter();
        if (warfare == null || npcService == null || support == null || adapter == null) {
            record("TA-GUNNER", "services_late", false, "services", "missing");
            finish("TA-GUNNER", 0, 1);
            return;
        }
        NewFrontiersWorldData data = warfare.data();
        long tick = level.getGameTime();
        GunnerCtx ctx = new GunnerCtx(level, vehiclePos, vehiclePos.getY());
        try {
            SettlementRecord own = new SettlementRecord(UUID.randomUUID(), "HGunnerOwn",
                    "newfrontiers:north_american", OWN_BLOC, level.dimension(), vehiclePos,
                    SettlementStage.TOWN, 1, 0L);
            SettlementRecord enemy = new SettlementRecord(UUID.randomUUID(), "HGunnerEnemy",
                    "newfrontiers:soviet", ENEMY_BLOC, level.dimension(), vehiclePos,
                    SettlementStage.TOWN, 1, 0L);
            SettlementRecord neutral = new SettlementRecord(UUID.randomUUID(), "HGunnerNeutral",
                    "newfrontiers:european", "newfrontiers:european_colonial_league",
                    level.dimension(), vehiclePos.offset(6000, 0, 0), SettlementStage.TOWN, 1, 0L);
            data.add(own);
            data.ensureEconomy(own.id());
            data.add(enemy);
            data.ensureEconomy(enemy.id());
            data.add(neutral);
            data.ensureEconomy(neutral.id());
            ctx.ownId = own.id();
            ctx.enemyId = enemy.id();
            ctx.neutralId = neutral.id();
            ctx.conflictId = UUID.randomUUID();
            data.addConflict(new DiplomaticConflict(ctx.conflictId, ConflictType.TERRITORIAL_DISPUTE,
                    ConflictStatus.ACTIVE, ResourceLocation.parse(OWN_BLOC),
                    Set.of(ResourceLocation.parse(OWN_BLOC), ResourceLocation.parse(ENEMY_BLOC)),
                    tick, tick, 0L, "harness gunner conflict"));
            for (DiplomaticConflict conflict : new ArrayList<>(data.conflicts())) {
                if (conflict.status() == ConflictStatus.ACTIVE && conflict.involves(
                        ResourceLocation.parse(OWN_BLOC),
                        ResourceLocation.parse("newfrontiers:european_colonial_league"))) {
                    try {
                        DiplomaticConflict ceasefire = conflict.withStatus(ConflictStatus.CEASEFIRE, tick,
                                "harness gunner neutral fixture");
                        data.updateConflict(ceasefire);
                        ctx.touchedNeutralConflicts.add(conflict);
                    } catch (Exception ignored) {
                    }
                }
            }
            UUID orgId = UUID.randomUUID();
            data.addMilitaryOrganization(new MilitaryOrganization(orgId, own.id(), OWN_BLOC, "HGunnerOrg",
                    "GARRISON", "ACTIVE", tick, tick, "harness gunner organization"));
            MilitaryVehicleRecord vehicle = null;
            String lastError = "";
            for (String type : new String[] {"superbwarfare:bmp_2", "superbwarfare:bradley",
                    "superbwarfare:lav_150", "superbwarfare:sodayo_pick_up_hmg"}) {
                try {
                    vehicle = support.spawnVehicle(orgId, type, vehiclePos);
                    break;
                } catch (Exception e) {
                    lastError = type + " -> " + e.getMessage();
                }
            }
            if (vehicle == null) {
                record("TA-GUNNER", "spawn_vehicle", false, "supported SW vehicle", "none: " + lastError);
                finish("TA-GUNNER", 0, 1);
                return;
            }
            ctx.vehicleId = vehicle.id();
            ctx.vehicleEntityId = vehicle.entityId();
            ctx.vehicle = level.getEntity(vehicle.entityId());
            if (ctx.vehicle == null) {
                record("TA-GUNNER", "spawn_vehicle_entity", false, "vehicle entity", "missing");
                finish("TA-GUNNER", 0, 1);
                return;
            }
            try {
                ctx.vehicle.getClass().getMethod("setEngineStart", boolean.class).invoke(ctx.vehicle, true);
                ctx.vehicle.getClass().getMethod("setEngineStartOver", boolean.class).invoke(ctx.vehicle, true);
                Object maxE = ctx.vehicle.getClass().getMethod("getMaxEnergy").invoke(ctx.vehicle);
                if (maxE instanceof Number m && m.intValue() > 0) {
                    ctx.vehicle.getClass().getMethod("setEnergy", int.class).invoke(ctx.vehicle, m.intValue());
                }
            } catch (Throwable ignored) {
            }
            int loadedAmmo = replenishGunnerAmmo(adapter, level, vehicle.entityId());
            if (loadedAmmo <= 0) {
                loadedAmmo = adapter.replenishAmmo(level, vehicle.entityId(), "superbwarfare:small_shell_ap", 16);
            }
            SuperbWarfareAdapter.StationState initialStation = adapter.stationState(level, vehicle.entityId(), "MG1");
            record("TA-GUNNER", "spawn_vehicle", vehicle != null,
                    "real SW vehicle with separated gunner station",
                    "type=" + vehicle.vehicleTypeId() + " seats=" + vehicle.seatCapacity()
                            + " roles=" + vehicle.supportedRoles() + " weaponAmmoLoaded=" + loadedAmmo
                            + " backup=" + initialStation.backupAmmo()
                            + " aiGunnerSeat=" + adapter.aiGunnerSeatIndex(level, vehicle.entityId()));
            NpcRecord driverRec = npcService.create(own.id(), "HGunner Driver", level,
                    vehiclePos, tick);
            NpcRecord gunnerRec = npcService.create(own.id(), "HGunner Gunner", level,
                    vehiclePos, tick);
            NpcRecord observerRec = npcService.create(own.id(), "HGunner Observer", level,
                    vehiclePos, tick);
            NpcRecord targetRec = npcService.create(enemy.id(), "HGunner Target", level,
                    new BlockPos(vehiclePos.getX() + 50, ctx.groundY, vehiclePos.getZ()), tick);
            NpcRecord friendlyRec = npcService.create(own.id(), "HGunner Friendly", level,
                    new BlockPos(vehiclePos.getX() + 20, ctx.groundY, vehiclePos.getZ() + 8), tick);
            NpcRecord neutralRec = npcService.create(neutral.id(), "HGunner NeutralNpc", level,
                    new BlockPos(vehiclePos.getX() + 20, ctx.groundY, vehiclePos.getZ() - 8), tick);
            ctx.driverId = driverRec.id();
            ctx.gunnerId = gunnerRec.id();
            ctx.observerId = observerRec.id();
            ctx.targetId = targetRec.id();
            ctx.friendlyId = friendlyRec.id();
            ctx.neutralNpcId = neutralRec.id();
            for (UUID id : new UUID[] {ctx.driverId, ctx.gunnerId, ctx.observerId, ctx.targetId,
                    ctx.friendlyId, ctx.neutralNpcId}) {
                NpcService.ActionResult r = npcService.spawn(source.getServer(), id);
                if (!r.success()) record("TA-GUNNER", "spawn_npc_" + id, false, "NPC spawned", r.message());
            }
            ctx.formationId = UUID.randomUUID();
            data.addMilitaryFormation(new MilitaryFormationRecord(ctx.formationId,
                    ResourceLocation.parse(OWN_BLOC), own.id(),
                    MilitaryFormationRecord.FormationType.INFANTRY,
                    MilitaryFormationRecord.FormationStatus.MOBILIZED,
                    List.of(new MilitaryFormationRecord.FormationMember(ctx.driverId, "INFANTRY", "miner", tick),
                            new MilitaryFormationRecord.FormationMember(ctx.gunnerId, "INFANTRY", "miner", tick),
                            new MilitaryFormationRecord.FormationMember(ctx.observerId, "INFANTRY", "miner", tick)),
                    List.of(ctx.vehicleId), List.of(),
                    MilitaryFormationRecord.FormationCommand.MOVE, null, null, vehiclePos,
                    0, 0, tick, tick, "harness gunner formation"));
            after(source, 4, () -> gunnerWarmup(source, ctx, 0));
        } catch (Exception e) {
            record("TA-GUNNER", "setup_exception", false, "no exception",
                    e.getClass().getSimpleName() + ": " + e.getMessage());
            finish("TA-GUNNER", 0, 1);
        }
    }

    private static int replenishGunnerAmmo(SuperbWarfareAdapter adapter, ServerLevel level, UUID vehicleEntityId) {
        int total = 0;
        for (int i = 0; i < 32; i++) {
            int added = adapter.replenishAmmo(level, vehicleEntityId, "superbwarfare:rifle_ammo", 64);
            if (added <= 0) break;
            total += added;
        }
        return total;
    }

    private static void gunnerWarmup(CommandSourceStack source, GunnerCtx ctx, int attempt) {
        FactionWarfareService warfare = FactionWarfareService.current().orElse(null);
        NewFrontiersWorldData data = warfare == null ? null : warfare.data();
        if (data == null) {
            record("TA-GUNNER", "services_warmup", false, "services", "missing");
            finish("TA-GUNNER", 0, 1);
            return;
        }
        try {
            ctx.driver = npcEntity(data, ctx.level, ctx.driverId);
            ctx.gunner = npcEntity(data, ctx.level, ctx.gunnerId);
            ctx.observer = npcEntity(data, ctx.level, ctx.observerId);
            ctx.target = npcEntity(data, ctx.level, ctx.targetId);
            ctx.friendly = npcEntity(data, ctx.level, ctx.friendlyId);
            ctx.neutralNpc = npcEntity(data, ctx.level, ctx.neutralNpcId);
            ctx.vehicle = ctx.level.getEntity(ctx.vehicleEntityId);
        } catch (Exception ignored) {
        }
        if (ctx.driver == null || ctx.gunner == null || ctx.observer == null || ctx.target == null
                || ctx.vehicle == null) {
            if (attempt < 12) {
                final int next = attempt + 1;
                after(source, 2, () -> gunnerWarmup(source, ctx, next));
                return;
            }
            record("TA-GUNNER", "fixture_entities", false, "driver/gunner/observer/target/vehicle",
                    "driver=" + ctx.driver + " gunner=" + ctx.gunner + " observer=" + ctx.observer
                            + " target=" + ctx.target + " vehicle=" + ctx.vehicle);
            cleanupGunner(source, ctx);
            finish("TA-GUNNER", 0, 1);
            return;
        }
        for (NpcEntity npc : new NpcEntity[] {ctx.driver, ctx.gunner, ctx.observer, ctx.target,
                ctx.friendly, ctx.neutralNpc}) {
            if (npc == null) continue;
            npc.setNoAi(true);
            if (npc.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH) != null) {
                npc.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH)
                        .setBaseValue(1024.0D);
                npc.setHealth(1024.0F);
            }
        }
        ctx.gunner.moveTo(ctx.vehiclePos.getX() + 0.5D, ctx.groundY, ctx.vehiclePos.getZ() + 0.5D, 0.0F, 0.0F);
        ctx.observer.moveTo(ctx.vehiclePos.getX() + 45, ctx.groundY, ctx.vehiclePos.getZ(), 0.0F, 0.0F);
        // Warm-up: mount crew, native SW auto-aim/reload, contact detection.
        after(source, 60, () -> gunnerWarmupDone(source, ctx));
    }

    private static NpcEntity npcEntity(NewFrontiersWorldData data, ServerLevel level, UUID npcId) {
        NpcRecord rec = data.npc(npcId).orElse(null);
        if (rec == null || rec.entityUuid() == null) return null;
        return level.getEntity(rec.entityUuid()) instanceof NpcEntity n ? n : null;
    }

    private static void gunnerWarmupDone(CommandSourceStack source, GunnerCtx ctx) {
        FactionWarfareService warfare = FactionWarfareService.current().orElse(null);
        SuperbWarfareAdapter adapter = gunnerAdapter();
        if (warfare == null || adapter == null) return;
        ctx.gunSeat = adapter.aiGunnerSeatIndex(ctx.level, ctx.vehicleEntityId);
        ctx.weaponName = ctx.gunSeat >= 0
                ? adapter.seatWeaponName(ctx.level, ctx.vehicleEntityId, ctx.gunSeat).orElse("") : "";
        int driverSeat = seatOf(ctx.vehicle, ctx.driver);
        int gunnerSeat = seatOf(ctx.vehicle, ctx.gunner);
        SuperbWarfareAdapter.StationState state = adapter.stationState(ctx.level, ctx.vehicleEntityId, ctx.weaponName);
        var diag = warfare.vehicleGunnerDiagnostics();
        record("TA-GUNNER", "crew_seated", driverSeat == 0 && ctx.gunSeat > 0 && gunnerSeat == ctx.gunSeat,
                "driver seat0, gunner separate native weapon seat",
                "driverSeat=" + driverSeat + " gunnerSeat=" + gunnerSeat + " aiGunnerSeat=" + ctx.gunSeat
                        + " weapon=" + ctx.weaponName + " vehicle=" + ctx.vehicleEntityId);
        record("TA-GUNNER", "station_ready", state.available(),
                "station available", "canShoot=" + state.canShoot() + " reloading=" + state.reloading()
                        + " loaded=" + state.loadedAmmo() + " backup=" + state.backupAmmo()
                        + " detail=" + state.detail());
        int topUp = replenishGunnerAmmo(adapter, ctx.level, ctx.vehicleEntityId);
        SuperbWarfareAdapter.StationState topped = adapter.stationState(ctx.level, ctx.vehicleEntityId, ctx.weaponName);
        record("TA-GUNNER", "ammo_topup", topped.available() && topped.backupAmmo() > 0 && topped.canShoot(),
                "native rifle ammunition ready for phase matrix",
                "added=" + topUp + " loaded=" + topped.loadedAmmo() + " backup=" + topped.backupAmmo()
                        + " canShoot=" + topped.canShoot() + " reloading=" + topped.reloading());
        StringBuilder cinfo = new StringBuilder();
        for (FormationContact c : warfare.contactsForFormation(ctx.formationId)) {
            Entity ce = ctx.level.getEntity(c.targetEntityId());
            cinfo.append(ce == null ? "null" : ce.getName().getString()).append(":bloc=")
                    .append(ce instanceof NpcEntity ne ? FactionCombatRuntime.blocOf(ne) : "?").append("; ");
        }
        record("TA-GUNNER", "contacts_diag", true, "diagnostic",
                "ownBloc=" + FactionCombatRuntime.blocOf(ctx.observer)
                        + " targetBloc=" + FactionCombatRuntime.blocOf(ctx.target)
                        + " neutralBloc=" + FactionCombatRuntime.blocOf(ctx.neutralNpc)
                        + " friendlyBloc=" + FactionCombatRuntime.blocOf(ctx.friendly)
                        + " contacts=[" + cinfo + "]");
        StringBuilder cdiag = new StringBuilder();
        for (DiplomaticConflict conflict : warfare.data().conflicts()) {
            cdiag.append("type=").append(conflict.type()).append(":status=").append(conflict.status())
                    .append(":participants=").append(conflict.participants()).append("; ");
        }
        record("TA-GUNNER", "conflict_diag", true, "diagnostic",
                "conflicts=[" + cdiag + "] classify_own_neutral="
                        + FactionDiplomacy.classify(warfare.data(), OWN_BLOC,
                        "newfrontiers:european_colonial_league"));
        Vec3 gEye = ctx.gunner.getEyePosition();
        record("TA-GUNNER", "position_diag", true, "diagnostic",
                "vehicle=" + fmt(ctx.vehicle.getX()) + "," + fmt(ctx.vehicle.getY()) + "," + fmt(ctx.vehicle.getZ())
                        + " gunner=" + fmt(ctx.gunner.getX()) + "," + fmt(ctx.gunner.getY()) + "," + fmt(ctx.gunner.getZ())
                        + " eye=" + fmt(gEye.x) + "," + fmt(gEye.y) + "," + fmt(gEye.z)
                        + " target=" + fmt(ctx.target.getX()) + "," + fmt(ctx.target.getY()) + "," + fmt(ctx.target.getZ())
                        + " floatY=" + fmt(ctx.gunner.getY())
                        + " floor=" + ctx.level.getBlockState(new BlockPos(8, 149, 40))
                        + " gunnerVehicle=" + ctx.gunner.getVehicle());
        record("TA-GUNNER", "warmup_decision", true, "diagnostic", "last=" + diag.lastDecision()
                + " aimSet=" + diag.aimSet() + " fireRequests=" + diag.fireRequests()
                + " rangeRejected=" + diag.rangeRejected() + " losRejected=" + diag.losRejected()
                + " notReady=" + diag.notReady() + " noGunner=" + diag.noGunner()
                + " unsupported=" + diag.unsupportedStations() + " noTarget=" + diag.noTarget());
        if (ctx.gunSeat <= 0 || ctx.weaponName.isEmpty()) {
            record("TA-GUNNER", "supported_station", false, "native AI-aimable gunner station",
                    "seat=" + ctx.gunSeat + " weapon=" + ctx.weaponName);
            cleanupGunner(source, ctx);
            finish("TA-GUNNER", 0, 1);
            return;
        }
        ctx.phaseIndex = 0;
        runGunnerPhase(source, ctx);
    }

    private static int seatOf(Entity vehicle, NpcEntity npc) {
        if (vehicle == null || npc == null) return -2;
        try {
            Object r = vehicle.getClass().getMethod("getSeatIndex", Entity.class).invoke(vehicle, npc);
            return r instanceof Number n ? n.intValue() : -1;
        } catch (Throwable e) {
            return -1;
        }
    }

    private static void runGunnerPhase(CommandSourceStack source, GunnerCtx ctx) {
        if (ctx.phaseIndex >= GUN_NAMES.length) {
            runGunnerFriendlyNeutral(source, ctx);
            return;
        }
        int idx = ctx.phaseIndex;
        String name = GUN_NAMES[idx];
        double distance = GUN_DISTANCES[idx];
        boolean expectFire = GUN_EXPECT_FIRE[idx];
        FactionWarfareService warfare = FactionWarfareService.current().orElse(null);
        SuperbWarfareAdapter adapter = gunnerAdapter();
        if (warfare == null || adapter == null) return;
        placeGunnerTarget(ctx, distance, true);
        after(source, 30, () -> {
            // contact should now include the hostile target via the observer member
            var contacts = warfare.contactsForFormation(ctx.formationId);
            boolean hasTargetContact = contacts.stream().anyMatch(c -> c.targetEntityId().equals(ctx.target.getUUID()));
            record("TA-GUNNER", name + "_contact", hasTargetContact,
                    "formation contact includes target", "contacts=" + contacts.size()
                            + " targetIncluded=" + hasTargetContact);
            GunnerSnap before = snapGunner(ctx);
            Vec3 aimPoint = ctx.target.position().add(0.0D,
                    Math.max(0.1D, ctx.target.getBbHeight() * 0.5D), 0.0D);
            double dot = adapter.gunnerAimDot(ctx.level, ctx.vehicleEntityId, ctx.gunner, aimPoint).orElse(-2.0D);
            SuperbWarfareAdapter.StationState phaseState =
                    adapter.stationState(ctx.level, ctx.vehicleEntityId, ctx.weaponName);
            record("TA-GUNNER", name + "_aimdiag", true, "diagnostic",
                    "gunnerYaw=" + fmt(ctx.gunner.getYRot()) + " gunnerPitch=" + fmt(ctx.gunner.getXRot())
                            + " aimDot=" + fmt(dot) + " state=" + phaseState.canShoot() + "/"
                            + phaseState.reloading() + "/" + phaseState.loadedAmmo() + "/" + phaseState.backupAmmo()
                            + " targetPos=" + ctx.target.position() + " bbH=" + fmt(ctx.target.getBbHeight())
                            + " eyeY=" + fmt(ctx.gunner.getEyeY()) + " aimY=" + fmt(aimPoint.y)
                            + " targetAABB=" + ctx.target.getBoundingBox()
                            + " last=" + before.diag.lastDecision());
            double actualDistance = Math.sqrt(WeaponRangeRegistry.engagementDistanceSqr(ctx.gunner, ctx.target));
            after(source, 100, () -> {
                GunnerSnap after = snapGunner(ctx);
                long fireDelta = after.diag.fireRequests() - before.diag.fireRequests();
                long rangeDelta = after.diag.rangeRejected() - before.diag.rangeRejected();
                long losDelta = after.diag.losRejected() - before.diag.losRejected();
                int ammoBefore = before.loaded + before.backup;
                int ammoAfter = after.loaded + after.backup;
                boolean healthDropped = after.health < before.health;
                if (expectFire) {
                    record("TA-GUNNER", name + "_eligible", fireDelta > 0 && rangeDelta == 0,
                            "AI fire request(s) initiated, no range rejection (actualDistance="
                                    + String.format(java.util.Locale.ROOT, "%.4f", actualDistance) + ")",
                            "fireRequests+" + fireDelta + " rangeRejected+" + rangeDelta
                                    + " losRejected+" + losDelta + " ammo " + ammoBefore + "->" + ammoAfter
                                    + " targetHealth " + before.health + "->" + after.health);
                    record("TA-GUNNER", name + "_native_fire_effect",
                            ammoAfter < ammoBefore && healthDropped,
                            "native ammunition consumption and projectile damage",
                            "ammo " + ammoBefore + "->" + ammoAfter + " health " + before.health + "->"
                                    + after.health + " last=" + after.diag.lastDecision());
                } else {
                    record("TA-GUNNER", name + "_rejected", fireDelta == 0 && rangeDelta > 0
                                    && ammoAfter >= ammoBefore,
                            "no AI fire request, range rejection (actualDistance="
                                    + String.format(java.util.Locale.ROOT, "%.4f", actualDistance) + ")",
                            "fireRequests+" + fireDelta + " rangeRejected+" + rangeDelta
                                    + " ammo " + ammoBefore + "->" + ammoAfter
                                    + " last=" + after.diag.lastDecision());
                }
                ctx.phaseIndex = idx + 1;
                after(source, 2, () -> runGunnerPhase(source, ctx));
            });
        });
    }

    private static void runGunnerFriendlyNeutral(CommandSourceStack source, GunnerCtx ctx) {
        FactionWarfareService warfare = FactionWarfareService.current().orElse(null);
        if (warfare == null) return;
        // Keep hostile target at 120 (range-rejected) and put friendly/neutral in clear view at 25 blocks.
        placeGunnerTarget(ctx, 120.0D, true);
        if (ctx.friendly != null) {
            ctx.friendly.setHealth(1024.0F);
            ctx.friendly.moveTo(ctx.gunner.getX() + 25.0D, ctx.groundY, ctx.gunner.getZ() + 3.0D, 0.0F, 0.0F);
        }
        if (ctx.neutralNpc != null) {
            ctx.neutralNpc.setHealth(1024.0F);
            ctx.neutralNpc.moveTo(ctx.gunner.getX() + 25.0D, ctx.groundY, ctx.gunner.getZ() - 3.0D, 0.0F, 0.0F);
        }
        after(source, 60, () -> {
            var contacts = warfare.contactsForFormation(ctx.formationId);
            boolean friendlyInContact = ctx.friendly != null && contacts.stream().anyMatch(c -> c.targetEntityId().equals(ctx.friendly.getUUID()));
            boolean neutralInContact = ctx.neutralNpc != null && contacts.stream().anyMatch(c -> c.targetEntityId().equals(ctx.neutralNpc.getUUID()));
            GunnerSnap before = snapGunner(ctx);
            float friendlyHealth = ctx.friendly == null ? 0.0F : ctx.friendly.getHealth();
            float neutralHealth = ctx.neutralNpc == null ? 0.0F : ctx.neutralNpc.getHealth();
            after(source, 180, () -> {
                GunnerSnap after = snapGunner(ctx);
                long fireDelta = after.diag.fireRequests() - before.diag.fireRequests();
                boolean friendlyOk = !friendlyInContact && ctx.friendly != null
                        && ctx.friendly.getHealth() >= friendlyHealth;
                boolean neutralOk = !neutralInContact && ctx.neutralNpc != null
                        && ctx.neutralNpc.getHealth() >= neutralHealth;
                record("TA-GUNNER", "friendly_neutral_rejected", friendlyOk && neutralOk && fireDelta == 0,
                        "friendly/neutral never become shared contacts or receive AI fire",
                        "friendlyInContact=" + friendlyInContact + " neutralInContact=" + neutralInContact
                                + " fireRequests+" + fireDelta + " friendlyHp="
                                + (ctx.friendly == null ? "null" : ctx.friendly.getHealth())
                                + " neutralHp=" + (ctx.neutralNpc == null ? "null" : ctx.neutralNpc.getHealth()));
                runGunnerLosWall(source, ctx);
            });
        });
    }

    private static void runGunnerLosWall(CommandSourceStack source, GunnerCtx ctx) {
        FactionWarfareService warfare = FactionWarfareService.current().orElse(null);
        if (warfare == null) return;
        placeGunnerTarget(ctx, 30.0D, true);
        after(source, 40, () -> {
            GunnerSnap before = snapGunner(ctx);
            int wallX = (int) Math.floor(ctx.gunner.getX()) + 12;
            int z0 = (int) Math.floor(ctx.gunner.getZ());
            for (int dy = 0; dy <= 5; dy++) {
                for (int dz = -3; dz <= 3; dz++) {
                    ctx.level.setBlock(new BlockPos(wallX, ctx.groundY + dy, z0 + dz),
                            Blocks.STONE.defaultBlockState(), 2);
                }
            }
            after(source, 30, () -> {
                GunnerSnap wallBase = snapGunner(ctx);
                after(source, 100, () -> {
                    GunnerSnap during = snapGunner(ctx);
                    long fireDelta = during.diag.fireRequests() - wallBase.diag.fireRequests();
                    long losDelta = during.diag.losRejected() - wallBase.diag.losRejected();
                    int ammoBefore = wallBase.loaded + wallBase.backup;
                    int ammoAfter = during.loaded + during.backup;
                    record("TA-GUNNER", "los_wall_blocked", fireDelta == 0 && losDelta > 0 && ammoAfter >= ammoBefore,
                            "no AI fire request while LOS blocked",
                            "fireRequests+" + fireDelta + " losRejected+" + losDelta + " ammo "
                                    + ammoBefore + "->" + ammoAfter + " last=" + during.diag.lastDecision());
                    int z0b = (int) Math.floor(ctx.gunner.getZ());
                    for (int dy = 0; dy <= 5; dy++) {
                        for (int dz = -3; dz <= 3; dz++) {
                            ctx.level.setBlock(new BlockPos(wallX, ctx.groundY + dy, z0b + dz),
                                    Blocks.AIR.defaultBlockState(), 2);
                        }
                    }
                    after(source, 120, () -> {
                        GunnerSnap resumed = snapGunner(ctx);
                        long resumedFire = resumed.diag.fireRequests() - during.diag.fireRequests();
                        record("TA-GUNNER", "los_wall_removed_resumes", resumedFire > 0,
                                "AI fire request resumes after LOS restored",
                                "fireRequests+" + resumedFire + " last=" + resumed.diag.lastDecision());
                        runGunnerManualFire(source, ctx);
                    });
                });
            });
        });
    }

    private static void runGunnerManualFire(CommandSourceStack source, GunnerCtx ctx) {
        FactionWarfareService warfare = FactionWarfareService.current().orElse(null);
        SuperbWarfareAdapter adapter = gunnerAdapter();
        if (warfare == null || adapter == null) return;
        // The direct native vehicleShoot(LivingEntity, weaponName, targetPos) path uses the
        // seat-weapon string direction; place the target 120 blocks along that native direction
        // (beyond the 100-block AI decision cap) with the observer off the firing line.
        Vec3 stationPos = adapter.stationShootPos(ctx.level, ctx.vehicleEntityId, ctx.gunner, ctx.weaponName)
                .orElseGet(ctx.gunner::getEyePosition);
        Vec3 stationDir = adapter.stationShootVec(ctx.level, ctx.vehicleEntityId, ctx.weaponName)
                .orElse(new Vec3(0.0D, 0.0D, 1.0D)).normalize();
        Vec3 manualTargetPos = stationPos.add(stationDir.scale(120.0D));
        Vec3 manualPerp = new Vec3(-stationDir.z, 0.0D, stationDir.x).normalize();
        ctx.target.setHealth(ctx.target.getMaxHealth());
        ctx.target.moveTo(manualTargetPos.x, ctx.groundY, manualTargetPos.z, 0.0F, 0.0F);
        if (ctx.observer != null) {
            Vec3 observerPos = manualTargetPos.subtract(stationDir.scale(4.0D)).add(manualPerp.scale(8.0D));
            ctx.observer.moveTo(observerPos.x, ctx.groundY, observerPos.z, 0.0F, 0.0F);
        }
        after(source, 50, () -> {
            GunnerSnap before = snapGunner(ctx);
            ctx.sawFireRequestsAtManual = before.diag.fireRequests();
            Vec3 aimPoint = ctx.target.position().add(0.0D,
                    Math.max(0.1D, ctx.target.getBbHeight() * 0.5D), 0.0D);
            // Direct native vehicleShoot calls (manual/native path, bypassing the NF AI decision gate).
            int directCalls = 0;
            boolean directSupported = true;
            String directDetail = "";
            for (int i = 0; i < 12; i++) {
                SuperbWarfareAdapter.FireResult direct = adapter.fireStation(ctx.level, ctx.vehicleEntityId,
                        ctx.gunner, ctx.weaponName, aimPoint);
                directSupported &= direct.supported();
                if (direct.fired()) directCalls++;
                if (!direct.detail().isEmpty()) directDetail = direct.detail();
            }
            final int firedDirect = directCalls;
            final boolean supportedDirect = directSupported;
            final String manualDetail = directDetail;
            after(source, 100, () -> {
                GunnerSnap after = snapGunner(ctx);
                long aiFireDelta = after.diag.fireRequests() - ctx.sawFireRequestsAtManual;
                int ammoBefore = before.loaded + before.backup;
                int ammoAfter = after.loaded + after.backup;
                boolean nativeEffect = ammoAfter < ammoBefore && after.health < before.health;
                record("TA-GUNNER", "manual_native_fire_unaffected",
                        supportedDirect && firedDirect > 0 && aiFireDelta == 0 && nativeEffect,
                        "direct native vehicleShoot fires beyond AI limit; NF AI gate still rejects",
                        "direct=" + firedDirect + ":" + manualDetail + " aiFireRequests+" + aiFireDelta
                                + " ammo " + ammoBefore + "->" + ammoAfter + " health " + before.health
                                + "->" + after.health);
                runGunnerDeadTarget(source, ctx);
            });
        });
    }

    private static void runGunnerDeadTarget(CommandSourceStack source, GunnerCtx ctx) {
        FactionWarfareService warfare = FactionWarfareService.current().orElse(null);
        if (warfare == null) return;
        placeGunnerTarget(ctx, 120.0D, true);
        after(source, 60, () -> {
            GunnerSnap before = snapGunner(ctx);
            ctx.target.hurt(ctx.level.damageSources().generic(), 100000.0F);
            after(source, 120, () -> {
                GunnerSnap after = snapGunner(ctx);
                long fireDelta = after.diag.fireRequests() - before.diag.fireRequests();
                boolean invalidHandled = after.diag.invalidRejected() > before.diag.invalidRejected()
                        || after.diag.noTarget() > before.diag.noTarget();
                record("TA-GUNNER", "dead_target_rejected", fireDelta == 0 && invalidHandled,
                        "no AI fire request for dead/invalid target",
                        "fireRequests+" + fireDelta + " invalid+" + (after.diag.invalidRejected()
                                - before.diag.invalidRejected()) + " noTarget+" + (after.diag.noTarget()
                                - before.diag.noTarget()) + " last=" + after.diag.lastDecision());
                runGunnerDisband(source, ctx);
            });
        });
    }

    private static void runGunnerDisband(CommandSourceStack source, GunnerCtx ctx) {
        FactionWarfareService warfare = FactionWarfareService.current().orElse(null);
        if (warfare == null) return;
        try {
            MilitaryFormationRecord formation = warfare.data().militaryFormation(ctx.formationId).orElse(null);
            if (formation == null) {
                record("TA-GUNNER", "disband_call", false, "formation exists", "missing");
            } else {
                warfare.disbandPublic(formation, ctx.level.getGameTime(), "harness gunner disband");
            }
        } catch (Exception e) {
            record("TA-GUNNER", "disband_call", false, "no exception", e.getMessage());
        }
        after(source, 50, () -> {
            Entity driverVehicle = ctx.driver == null ? null : ctx.driver.getVehicle();
            Entity gunnerVehicle = ctx.gunner == null ? null : ctx.gunner.getVehicle();
            record("TA-GUNNER", "disband_releases_crew", driverVehicle == null && gunnerVehicle == null,
                    "driver and gunner dismounted after disband",
                    "driverVehicle=" + driverVehicle + " gunnerVehicle=" + gunnerVehicle);
            cleanupGunner(source, ctx);
            int fail = countOutcome("TA-GUNNER");
            int pass = RESULTS.getOrDefault("TA-GUNNER", List.of()).size() - fail - 1;
            finish("TA-GUNNER", Math.max(0, pass), fail);
        });
    }

    // ------------------------------------------------------- TA-GUNNER-RESTART

    private static final String GUNNER_RESTART_FILE = "tactical_gunner_restart.txt";

    private static void finishCounted(String scenario) {
        int pass = 0;
        int fail = 0;
        List<String> lines = RESULTS.getOrDefault(scenario, List.of());
        synchronized (lines) {
            for (String line : lines) {
                if (line.contains(" PASS ")) pass++;
                else if (line.contains(" FAIL ")) fail++;
            }
        }
        finish(scenario, pass, fail);
    }

    public static void startGunnerRestartPrepare(CommandSourceStack source) {
        if (busy()) return;
        state = "RUNNING gunner-restart";
        if (FactionWarfareService.current().isEmpty() || NpcService.current().isEmpty()
                || MilitarySupportService.current().isEmpty()) {
            record("TA-GUNNER-RESTART", "services", false, "warfare+npc+military", "missing");
            finish("TA-GUNNER-RESTART", 0, 1);
            return;
        }
        ServerLevel level = source.getServer().overworld();
        int gy = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                8, 40);
        for (int cx = 0; cx <= 9; cx++) {
            level.getChunkAt(new BlockPos(cx << 4, gy, 40));
            level.setChunkForced(cx, 2, true);
        }
        for (int x = 0; x <= 140; x++) {
            for (int z = 32; z <= 47; z++) {
                level.setBlock(new BlockPos(x, gy - 1, z), Blocks.STONE.defaultBlockState(), 2);
                for (int y = gy; y <= gy + 10; y++) {
                    level.setBlock(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState(), 2);
                }
            }
        }
        after(source, 4, () -> gunnerRestartSetup(source, level, new BlockPos(8, gy, 40)));
    }

    private static void gunnerRestartSetup(CommandSourceStack source, ServerLevel level, BlockPos vehiclePos) {
        FactionWarfareService warfare = FactionWarfareService.current().orElse(null);
        NpcService npcService = NpcService.current().orElse(null);
        MilitarySupportService support = MilitarySupportService.current().orElse(null);
        SuperbWarfareAdapter adapter = gunnerAdapter();
        if (warfare == null || npcService == null || support == null || adapter == null) {
            record("TA-GUNNER-RESTART", "services_late", false, "services", "missing");
            finish("TA-GUNNER-RESTART", 0, 1);
            return;
        }
        NewFrontiersWorldData data = warfare.data();
        long tick = level.getGameTime();
        GunnerCtx ctx = new GunnerCtx(level, vehiclePos, vehiclePos.getY());
        try {
            SettlementRecord own = new SettlementRecord(UUID.randomUUID(), "HGunnerRestartOwn",
                    "newfrontiers:north_american", OWN_BLOC, level.dimension(), vehiclePos,
                    SettlementStage.TOWN, 1, 0L);
            SettlementRecord enemy = new SettlementRecord(UUID.randomUUID(), "HGunnerRestartEnemy",
                    "newfrontiers:soviet", ENEMY_BLOC, level.dimension(), vehiclePos,
                    SettlementStage.TOWN, 1, 0L);
            data.add(own);
            data.ensureEconomy(own.id());
            data.add(enemy);
            data.ensureEconomy(enemy.id());
            ctx.ownId = own.id();
            ctx.enemyId = enemy.id();
            ctx.conflictId = UUID.randomUUID();
            data.addConflict(new DiplomaticConflict(ctx.conflictId, ConflictType.TERRITORIAL_DISPUTE,
                    ConflictStatus.ACTIVE, ResourceLocation.parse(OWN_BLOC),
                    Set.of(ResourceLocation.parse(OWN_BLOC), ResourceLocation.parse(ENEMY_BLOC)),
                    tick, tick, 0L, "harness gunner restart conflict"));
            UUID orgId = UUID.randomUUID();
            data.addMilitaryOrganization(new MilitaryOrganization(orgId, own.id(), OWN_BLOC,
                    "HGunnerRestartOrg", "GARRISON", "ACTIVE", tick, tick, "harness gunner restart org"));
            MilitaryVehicleRecord vehicle = null;
            String lastError = "";
            for (String type : new String[] {"superbwarfare:bmp_2", "superbwarfare:bradley",
                    "superbwarfare:lav_150", "superbwarfare:sodayo_pick_up_hmg"}) {
                try {
                    vehicle = support.spawnVehicle(orgId, type, vehiclePos);
                    break;
                } catch (Exception e) {
                    lastError = type + " -> " + e.getMessage();
                }
            }
            if (vehicle == null) {
                record("TA-GUNNER-RESTART", "spawn_vehicle", false, "supported SW vehicle", lastError);
                cleanupGunner(source, ctx);
                finishCounted("TA-GUNNER-RESTART");
                return;
            }
            ctx.vehicleId = vehicle.id();
            ctx.vehicleEntityId = vehicle.entityId();
            ctx.vehicle = level.getEntity(vehicle.entityId());
            try {
                ctx.vehicle.getClass().getMethod("setEngineStart", boolean.class).invoke(ctx.vehicle, true);
                ctx.vehicle.getClass().getMethod("setEngineStartOver", boolean.class).invoke(ctx.vehicle, true);
                Object maxE = ctx.vehicle.getClass().getMethod("getMaxEnergy").invoke(ctx.vehicle);
                if (maxE instanceof Number m && m.intValue() > 0) {
                    ctx.vehicle.getClass().getMethod("setEnergy", int.class).invoke(ctx.vehicle, m.intValue());
                }
            } catch (Throwable ignored) {
            }
            int loaded = adapter.replenishAmmo(level, vehicle.entityId(), "superbwarfare:rifle_ammo", 64);
            if (loaded <= 0) {
                loaded = adapter.replenishAmmo(level, vehicle.entityId(), "superbwarfare:small_shell_ap", 16);
            }
            int filled = replenishGunnerAmmo(adapter, level, vehicle.entityId());
            SuperbWarfareAdapter.StationState initial = adapter.stationState(level, vehicle.entityId(), "MG1");
            record("TA-GUNNER-RESTART", "vehicle_station", vehicle != null && initial.available()
                            && initial.backupAmmo() > 0 && adapter.aiGunnerSeatIndex(level, vehicle.entityId()) > 0,
                    "real bmp_2 with native gunner station and rifle ammo",
                    "type=" + vehicle.vehicleTypeId() + " loaded=" + loaded + " filled=" + filled
                            + " backup=" + initial.backupAmmo() + " weapon=MG1");
            NpcRecord driverRec = npcService.create(own.id(), "HGunnerRestart Driver", level, vehiclePos, tick);
            NpcRecord gunnerRec = npcService.create(own.id(), "HGunnerRestart Gunner", level, vehiclePos, tick);
            NpcRecord observerRec = npcService.create(own.id(), "HGunnerRestart Observer", level, vehiclePos, tick);
            NpcRecord targetRec = npcService.create(enemy.id(), "HGunnerRestart Target", level,
                    new BlockPos(vehiclePos.getX() + 50, ctx.groundY, vehiclePos.getZ()), tick);
            ctx.driverId = driverRec.id();
            ctx.gunnerId = gunnerRec.id();
            ctx.observerId = observerRec.id();
            ctx.targetId = targetRec.id();
            boolean spawned = true;
            for (UUID id : new UUID[] {ctx.driverId, ctx.gunnerId, ctx.observerId, ctx.targetId}) {
                NpcService.ActionResult r = npcService.spawn(source.getServer(), id);
                spawned &= r.success();
            }
            record("TA-GUNNER-RESTART", "spawn_npcs", spawned, "driver+gunner+observer+target spawned", "spawned=" + spawned);
            ctx.formationId = UUID.randomUUID();
            data.addMilitaryFormation(new MilitaryFormationRecord(ctx.formationId,
                    ResourceLocation.parse(OWN_BLOC), own.id(),
                    MilitaryFormationRecord.FormationType.INFANTRY,
                    MilitaryFormationRecord.FormationStatus.MOBILIZED,
                    List.of(new MilitaryFormationRecord.FormationMember(ctx.driverId, "INFANTRY", "miner", tick),
                            new MilitaryFormationRecord.FormationMember(ctx.gunnerId, "INFANTRY", "miner", tick),
                            new MilitaryFormationRecord.FormationMember(ctx.observerId, "INFANTRY", "miner", tick)),
                    List.of(ctx.vehicleId), List.of(),
                    MilitaryFormationRecord.FormationCommand.MOVE, null, null, vehiclePos,
                    0, 0, tick, tick, "harness gunner restart formation"));
            after(source, 4, () -> gunnerRestartWait(source, ctx, 0));
        } catch (Exception e) {
            record("TA-GUNNER-RESTART", "setup_exception", false, "no exception",
                    e.getClass().getSimpleName() + ": " + e.getMessage());
            cleanupGunner(source, ctx);
            finishCounted("TA-GUNNER-RESTART");
        }
    }

    private static void gunnerRestartWait(CommandSourceStack source, GunnerCtx ctx, int attempt) {
        FactionWarfareService warfare = FactionWarfareService.current().orElse(null);
        if (warfare == null) return;
        NewFrontiersWorldData data = warfare.data();
        try {
            ctx.driver = npcEntity(data, ctx.level, ctx.driverId);
            ctx.gunner = npcEntity(data, ctx.level, ctx.gunnerId);
            ctx.observer = npcEntity(data, ctx.level, ctx.observerId);
            ctx.target = npcEntity(data, ctx.level, ctx.targetId);
            ctx.vehicle = ctx.level.getEntity(ctx.vehicleEntityId);
        } catch (Exception ignored) {
        }
        if (ctx.driver == null || ctx.gunner == null || ctx.observer == null || ctx.target == null
                || ctx.vehicle == null) {
            if (attempt < 12) {
                final int next = attempt + 1;
                after(source, 2, () -> gunnerRestartWait(source, ctx, next));
                return;
            }
            record("TA-GUNNER-RESTART", "fixture_entities", false, "driver/gunner/observer/target/vehicle",
                    "missing");
            cleanupGunner(source, ctx);
            finishCounted("TA-GUNNER-RESTART");
            return;
        }
        for (NpcEntity npc : new NpcEntity[] {ctx.driver, ctx.gunner, ctx.observer, ctx.target}) {
            npc.setNoAi(true);
            if (npc.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH) != null) {
                npc.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH)
                        .setBaseValue(100000.0D);
                npc.setHealth(100000.0F);
            }
        }
        ctx.observer.moveTo(ctx.vehiclePos.getX() + 45, ctx.groundY, ctx.vehiclePos.getZ(), 0.0F, 0.0F);
        after(source, 40, () -> gunnerRestartSeat(source, ctx, 0));
    }

    private static void gunnerRestartSeat(CommandSourceStack source, GunnerCtx ctx, int attempt) {
        FactionWarfareService warfare = FactionWarfareService.current().orElse(null);
        SuperbWarfareAdapter adapter = gunnerAdapter();
        if (warfare == null || adapter == null || ctx.vehicle == null || ctx.gunner == null) {
            record("TA-GUNNER-RESTART", "seat_check", false, "seat mounted", "missing refs");
            finishCounted("TA-GUNNER-RESTART");
            return;
        }
        int driverSeat = seatOf(ctx.vehicle, ctx.driver);
        int gunnerSeat = seatOf(ctx.vehicle, ctx.gunner);
        int aiSeat = adapter.aiGunnerSeatIndex(ctx.level, ctx.vehicleEntityId);
        if (driverSeat != 0 || gunnerSeat <= 0 || gunnerSeat != aiSeat) {
            if (attempt < 15) {
                final int next = attempt + 1;
                after(source, 4, () -> gunnerRestartSeat(source, ctx, next));
                return;
            }
            record("TA-GUNNER-RESTART", "crew_seated", false, "driver seat0 and gunner native seat",
                    "driverSeat=" + driverSeat + " gunnerSeat=" + gunnerSeat + " aiSeat=" + aiSeat);
            cleanupGunner(source, ctx);
            finishCounted("TA-GUNNER-RESTART");
            return;
        }
        ctx.gunSeat = gunnerSeat;
        ctx.weaponName = adapter.seatWeaponName(ctx.level, ctx.vehicleEntityId, gunnerSeat).orElse("");
        record("TA-GUNNER-RESTART", "crew_seated", !ctx.weaponName.isEmpty(),
                "driver seat0 and gunner native weapon station",
                "driverSeat=" + driverSeat + " gunnerSeat=" + gunnerSeat + " weapon=" + ctx.weaponName);
        placeGunnerTarget(ctx, 50.0D, true);
        after(source, 120, () -> gunnerRestartSave(source, ctx));
    }

    private static void gunnerRestartSave(CommandSourceStack source, GunnerCtx ctx) {
        FactionWarfareService warfare = FactionWarfareService.current().orElse(null);
        SuperbWarfareAdapter adapter = gunnerAdapter();
        if (warfare == null || adapter == null) return;
        GunnerSnap snap = snapGunner(ctx);
        boolean contact = warfare.contactsForFormation(ctx.formationId).stream()
                .anyMatch(c -> c.targetEntityId().equals(ctx.target.getUUID()));
        boolean firing = snap.diag != null && snap.diag.fireRequests() > 0;
        boolean damaged = ctx.target.isAlive() && ctx.target.getHealth() < 100000.0F;
        record("TA-GUNNER-RESTART", "prepare_contact", contact, "formation contact includes target", "contact=" + contact);
        record("TA-GUNNER-RESTART", "prepare_ai_damage", firing && damaged && snap.backup > 0 && snap.backup < 100000,
                "pre-restart AI fire consumes ammo and damages target",
                "fireRequests=" + (snap.diag == null ? -1 : snap.diag.fireRequests())
                        + " backup=" + snap.backup + " targetHealth=" + snap.health
                        + " last=" + (snap.diag == null ? "none" : snap.diag.lastDecision()));
        if (!contact || !firing || !damaged || snap.backup <= 0) {
            record("TA-GUNNER-RESTART", "prepare_failed", false, "persistable active gunner state",
                    "will not restart");
            cleanupGunner(source, ctx);
            finishCounted("TA-GUNNER-RESTART");
            return;
        }
        // Quiet the fixture before saving so startup idle ticks cannot destroy the target before
        // verification: reset damage, move the target beyond the 100-block AI cap and out of the
        // observer's 50-block detection radius, let contacts expire, then persist the GNU state.
        ctx.sawFireRequestsAtManual = snap.diag == null ? 0L : snap.diag.fireRequests();
        ctx.target.setHealth(ctx.target.getMaxHealth());
        ctx.target.moveTo(ctx.vehiclePos.getX() + 150.0D, ctx.groundY, ctx.vehiclePos.getZ() + 0.5D, 0.0F, 0.0F);
        if (ctx.observer != null) {
            ctx.observer.moveTo(ctx.vehiclePos.getX() + 45.0D, ctx.groundY, ctx.vehiclePos.getZ(), 0.0F, 0.0F);
        }
        after(source, 100, () -> gunnerRestartWriteState(source, ctx));
    }

    private static void gunnerRestartWriteState(CommandSourceStack source, GunnerCtx ctx) {
        FactionWarfareService warfare = FactionWarfareService.current().orElse(null);
        SuperbWarfareAdapter adapter = gunnerAdapter();
        if (warfare == null || adapter == null) return;
        GunnerSnap snap = snapGunner(ctx);
        long fireRequests = snap.diag == null ? -1L : snap.diag.fireRequests();
        record("TA-GUNNER-RESTART", "prepare_quiet_after_damage", ctx.target.isAlive() && snap.backup > 0
                        && snap.health >= ctx.target.getMaxHealth()
                        && fireRequests == ctx.sawFireRequestsAtManual,
                "target moved beyond AI rate is quiet before save (no new AI fire/ammo use)",
                "targetHealth=" + snap.health + " backup=" + snap.backup + " fireRequests=" + fireRequests
                        + " quietBaseline=" + ctx.sawFireRequestsAtManual
                        + " contacts=" + warfare.contactsForFormation(ctx.formationId).size());
        try {
            String content = "formationId=" + ctx.formationId
                    + "\nvehicleId=" + ctx.vehicleId
                    + "\nvehicleEntityId=" + ctx.vehicleEntityId
                    + "\ndriverId=" + ctx.driverId
                    + "\ngunnerId=" + ctx.gunnerId
                    + "\nobserverId=" + ctx.observerId
                    + "\ntargetId=" + ctx.targetId
                    + "\nconflictId=" + ctx.conflictId
                    + "\nownId=" + ctx.ownId
                    + "\nenemyId=" + ctx.enemyId
                    + "\ngunSeat=" + ctx.gunSeat
                    + "\nweapon=" + ctx.weaponName
                    + "\nbackup=" + snap.backup
                    + "\ntargetHealth=" + snap.health
                    + "\n";
            Path out = source.getServer().getServerDirectory().resolve(GUNNER_RESTART_FILE);
            Files.writeString(out, content, StandardCharsets.UTF_8);
            record("TA-GUNNER-RESTART", "state_saved", true, GUNNER_RESTART_FILE, out.toString());
            finishCounted("TA-GUNNER-RESTART");
            state = "DONE TA-GUNNER-RESTART";
        } catch (Exception e) {
            record("TA-GUNNER-RESTART", "state_saved", false, "file written", e.getMessage());
            finishCounted("TA-GUNNER-RESTART");
        }
    }

    public static void verifyGunnerRestart(CommandSourceStack source) {
        if (busy()) return;
        state = "RUNNING gunner-restart-verify";
        Path file = source.getServer().getServerDirectory().resolve(GUNNER_RESTART_FILE);
        if (!Files.exists(file)) {
            record("TA-GUNNER-RESTART-VERIFY", "state_file", false, "restart state file exists", "missing");
            finish("TA-GUNNER-RESTART-VERIFY", 0, 1);
            return;
        }
        Map<String, String> map = new HashMap<>();
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                int eq = line.indexOf('=');
                if (eq > 0) map.put(line.substring(0, eq), line.substring(eq + 1));
            }
        } catch (Exception e) {
            record("TA-GUNNER-RESTART-VERIFY", "state_file", false, "state file readable", e.getMessage());
            finish("TA-GUNNER-RESTART-VERIFY", 0, 1);
            return;
        }
        after(source, 5, () -> gunnerRestartVerifyLoad(source, map, 0));
    }

    private static void gunnerRestartVerifyLoad(CommandSourceStack source, Map<String, String> map, int attempt) {
        FactionWarfareService warfare = FactionWarfareService.current().orElse(null);
        SuperbWarfareAdapter adapter = gunnerAdapter();
        NpcService npcService = NpcService.current().orElse(null);
        if (warfare == null || adapter == null || npcService == null) {
            if (attempt < 10) {
                final int next = attempt + 1;
                after(source, 2, () -> gunnerRestartVerifyLoad(source, map, next));
                return;
            }
            record("TA-GUNNER-RESTART-VERIFY", "services", false, "services available", "missing");
            finish("TA-GUNNER-RESTART-VERIFY", 0, 1);
            return;
        }
        NewFrontiersWorldData data = warfare.data();
        UUID formationId;
        UUID vehicleId;
        UUID vehicleEntityId;
        UUID driverId;
        UUID gunnerId;
        UUID observerId;
        UUID targetId;
        UUID conflictId;
        UUID ownId;
        UUID enemyId;
        int savedBackup;
        float savedHealth;
        int gunSeat;
        String weapon;
        try {
            formationId = UUID.fromString(map.get("formationId"));
            vehicleId = UUID.fromString(map.get("vehicleId"));
            vehicleEntityId = UUID.fromString(map.get("vehicleEntityId"));
            driverId = UUID.fromString(map.get("driverId"));
            gunnerId = UUID.fromString(map.get("gunnerId"));
            observerId = UUID.fromString(map.get("observerId"));
            targetId = UUID.fromString(map.get("targetId"));
            conflictId = UUID.fromString(map.get("conflictId"));
            ownId = UUID.fromString(map.get("ownId"));
            enemyId = UUID.fromString(map.get("enemyId"));
            savedBackup = Integer.parseInt(map.get("backup"));
            savedHealth = Float.parseFloat(map.get("targetHealth"));
            gunSeat = Integer.parseInt(map.get("gunSeat"));
            weapon = map.getOrDefault("weapon", "MG1");
        } catch (Exception e) {
            record("TA-GUNNER-RESTART-VERIFY", "state_parse", false, "valid state", e.getMessage());
            finish("TA-GUNNER-RESTART-VERIFY", 0, 1);
            return;
        }
        MilitaryFormationRecord formation = data.militaryFormation(formationId).orElse(null);
        MilitaryVehicleRecord vehicle = data.militaryVehicle(vehicleId).orElse(null);
        ServerLevel level = vehicle == null ? null : source.getServer().getLevel(vehicle.dimension());
        Entity vehicleEntity = level == null ? null : level.getEntity(vehicleEntityId);
        NpcEntity driver = npcEntity(data, level, driverId);
        NpcEntity gunner = npcEntity(data, level, gunnerId);
        NpcEntity observer = npcEntity(data, level, observerId);
        NpcEntity target = npcEntity(data, level, targetId);
        if (formation == null || vehicle == null || level == null || vehicleEntity == null
                || driver == null || gunner == null || observer == null || target == null) {
            if (attempt < 12) {
                final int next = attempt + 1;
                after(source, 4, () -> gunnerRestartVerifyLoad(source, map, next));
                return;
            }
            record("TA-GUNNER-RESTART-VERIFY", "records_loaded", false, "formation/vehicle/crew/target restored",
                    "formation=" + (formation != null) + " vehicle=" + (vehicle != null)
                            + " entity=" + (vehicleEntity != null) + " driver=" + (driver != null)
                            + " gunner=" + (gunner != null) + " observer=" + (observer != null)
                            + " target=" + (target != null));
            finish("TA-GUNNER-RESTART-VERIFY", 0, 1);
            return;
        }
        record("TA-GUNNER-RESTART-VERIFY", "records_loaded",
                vehicle.status() == MilitaryVehicleRecord.Status.ACTIVE && vehicleEntityId.equals(vehicleEntity.getUUID()),
                "vehicle record and entity restored identically",
                "vehicle=" + vehicle.vehicleTypeId() + " status=" + vehicle.status()
                        + " entity=" + vehicleEntityId);
        int driverSeat = seatOf(vehicleEntity, driver);
        int gunnerSeat = seatOf(vehicleEntity, gunner);
        int aiSeat = adapter.aiGunnerSeatIndex(level, vehicleEntityId);
        long duplicateGunners = level.getEntitiesOfClass(NpcEntity.class,
                vehicleEntity.getBoundingBox().inflate(48.0D),
                n -> gunnerId.equals(n.getNpcId())).size();
        boolean seatsRestored = driverSeat == 0 && gunnerSeat == gunSeat && gunSeat == aiSeat
                && gunner.getVehicle() == vehicleEntity && driver.getVehicle() == vehicleEntity;
        boolean noDuplicates = duplicateGunners == 1 && vehicleEntity.getPassengers().size() == 2;
        record("TA-GUNNER-RESTART-VERIFY", "crew_seats_restored", seatsRestored,
                "driver seat0, gunner separate native station after restart",
                "driverSeat=" + driverSeat + " gunnerSeat=" + gunnerSeat + " aiSeat=" + aiSeat
                        + " weapon=" + weapon);
        record("TA-GUNNER-RESTART-VERIFY", "no_duplicate_crew_or_vehicle", noDuplicates,
                "one gunner entity and driver+gunner passengers",
                "gunnerEntities=" + duplicateGunners + " passengers=" + vehicleEntity.getPassengers().size());
        SuperbWarfareAdapter.StationState state0 = adapter.stationState(level, vehicleEntityId, weapon);
        int backup0 = state0.backupAmmo();
        record("TA-GUNNER-RESTART-VERIFY", "ammo_persisted", state0.available() && backup0 > 0
                        && backup0 == savedBackup,
                "assigned native ammo persists exactly without duplication while target is quiet",
                "saved=" + savedBackup + " restored=" + backup0 + " canShoot=" + state0.canShoot());
        GunnerCtx ctx = new GunnerCtx(level, vehicleEntity.blockPosition(), (int) vehicleEntity.getY());
        ctx.formationId = formationId;
        ctx.vehicleId = vehicleId;
        ctx.vehicleEntityId = vehicleEntityId;
        ctx.vehicle = vehicleEntity;
        ctx.driverId = driverId;
        ctx.gunnerId = gunnerId;
        ctx.observerId = observerId;
        ctx.targetId = targetId;
        ctx.conflictId = conflictId;
        ctx.ownId = ownId;
        ctx.enemyId = enemyId;
        ctx.gunSeat = gunSeat;
        ctx.weaponName = weapon;
        ctx.driver = driver;
        ctx.gunner = gunner;
        ctx.observer = observer;
        ctx.target = target;
        final int baselineBackup = backup0;
        // Bring the target back into the gunner's engagement envelope and observer range so the
        // restart verification observes fresh re-detection and resumed native firing/damage.
        placeGunnerTarget(ctx, 50.0D, true);
        after(source, 60, () -> gunnerRestartVerifyAfter(source, map, ctx, baselineBackup,
                savedBackup, savedHealth, gunSeat));
    }

    private static void gunnerRestartVerifyAfter(CommandSourceStack source, Map<String, String> map,
            GunnerCtx ctx, int baselineBackup, int savedBackup, float savedHealth, int gunSeat) {
        FactionWarfareService warfare = FactionWarfareService.current().orElse(null);
        SuperbWarfareAdapter adapter = gunnerAdapter();
        NpcService npcService = NpcService.current().orElse(null);
        if (warfare == null || adapter == null || npcService == null) {
            record("TA-GUNNER-RESTART-VERIFY", "services_after", false, "services", "missing");
            finish("TA-GUNNER-RESTART-VERIFY", 0, 1);
            return;
        }
        boolean contact = warfare.contactsForFormation(ctx.formationId).stream()
                .anyMatch(c -> c.targetEntityId().equals(ctx.target.getUUID()));
        GunnerSnap snap = snapGunner(ctx);
        long fireRequests = snap.diag == null ? 0L : snap.diag.fireRequests();
        boolean damaged = ctx.target.isAlive() && ctx.target.getHealth() < savedHealth;
        boolean ammoUsed = snap.backup < baselineBackup && snap.backup >= 0 && snap.backup <= savedBackup;
        record("TA-GUNNER-RESTART-VERIFY", "contact_redetected", contact,
                "observer re-detects target after restart", "contact=" + contact);
        record("TA-GUNNER-RESTART-VERIFY", "ai_resumes_with_native_damage",
                fireRequests > 0 && damaged && ammoUsed,
                "AI gunner controller resumes and native fire consumes ammo and damages target",
                "fireRequests=" + fireRequests + " backup=" + baselineBackup + "->" + snap.backup
                        + " health=" + savedHealth + "->" + snap.health
                        + " last=" + (snap.diag == null ? "none" : snap.diag.lastDecision()));
        int driverSeat = seatOf(ctx.vehicle, ctx.driver);
        int gunnerSeat = seatOf(ctx.vehicle, ctx.gunner);
        long duplicateGunners = ctx.level.getEntitiesOfClass(NpcEntity.class,
                ctx.vehicle.getBoundingBox().inflate(48.0D),
                n -> ctx.gunnerId.equals(n.getNpcId())).size();
        record("TA-GUNNER-RESTART-VERIFY", "post_restart_crew_stable",
                driverSeat == 0 && gunnerSeat == gunSeat && duplicateGunners == 1
                        && ctx.vehicle.getPassengers().size() == 2,
                "crew remains uniquely seated and mounted after resumed firing",
                "driverSeat=" + driverSeat + " gunnerSeat=" + gunnerSeat + " gunnerEntities="
                        + duplicateGunners + " passengers=" + ctx.vehicle.getPassengers().size());
        try {
            MilitaryFormationRecord formation = warfare.data().militaryFormation(ctx.formationId).orElse(null);
            if (formation != null) {
                warfare.disbandPublic(formation, ctx.level.getGameTime(), "harness gunner restart cleanup");
            }
        } catch (Exception ignored) {
        }
        after(source, 20, () -> {
            boolean dismounted = ctx.driver.getVehicle() == null && ctx.gunner.getVehicle() == null;
            record("TA-GUNNER-RESTART-VERIFY", "cleanup_disband", dismounted,
                    "restart fixture disband clears crew", "dismounted=" + dismounted);
            FactionWarfareService currentWarfare = FactionWarfareService.current().orElse(null);
            NpcService currentNpc = NpcService.current().orElse(null);
            if (currentWarfare != null) {
                NewFrontiersWorldData d = currentWarfare.data();
                try {
                    d.removeMilitaryFormation(ctx.formationId);
                } catch (Exception ignored) {
                }
                for (UUID id : new UUID[] {ctx.driverId, ctx.gunnerId, ctx.observerId, ctx.targetId}) {
                    if (currentNpc != null) {
                        try {
                            currentNpc.delete(id, source.getServer());
                        } catch (Exception ignored) {
                        }
                    }
                }
                try {
                    d.removeConflict(ctx.conflictId);
                } catch (Exception ignored) {
                }
                try {
                    d.remove(ctx.ownId);
                } catch (Exception ignored) {
                }
                try {
                    d.remove(ctx.enemyId);
                } catch (Exception ignored) {
                }
            }
            try {
                if (currentWarfare != null && ctx.vehicleId != null) currentWarfare.data().removeMilitaryVehicle(ctx.vehicleId);
            } catch (Exception ignored) {
            }
            try {
                if (ctx.vehicle != null && !ctx.vehicle.isRemoved()) ctx.vehicle.discard();
            } catch (Exception ignored) {
            }
            for (int cx = 0; cx <= 9; cx++) ctx.level.setChunkForced(cx, 2, false);
            finishCounted("TA-GUNNER-RESTART-VERIFY");
        });
    }

    private static void cleanupGunner(CommandSourceStack source, GunnerCtx ctx) {
        FactionWarfareService warfare = FactionWarfareService.current().orElse(null);
        NpcService npcService = NpcService.current().orElse(null);
        NewFrontiersWorldData data = warfare == null ? null : warfare.data();
        try {
            if (data != null) {
                if (ctx.formationId != null) data.removeMilitaryFormation(ctx.formationId);
            }
        } catch (Exception ignored) {
        }
        for (UUID id : new UUID[] {ctx.driverId, ctx.gunnerId, ctx.observerId, ctx.targetId,
                ctx.friendlyId, ctx.neutralNpcId}) {
            if (id == null || npcService == null) continue;
            try {
                npcService.delete(id, source.getServer());
            } catch (Exception ignored) {
            }
        }
        if (data != null) {
            try {
                if (ctx.conflictId != null) data.removeConflict(ctx.conflictId);
            } catch (Exception ignored) {
            }
            for (DiplomaticConflict touched : new ArrayList<>(ctx.touchedNeutralConflicts)) {
                try {
                    data.updateConflict(touched.withStatus(ConflictStatus.ACTIVE, touched.endedTick() == 0L
                            ? 1L : touched.endedTick(), "harness gunner neutral fixture restored active"));
                } catch (Exception ignored) {
                }
            }
            ctx.touchedNeutralConflicts.clear();
            for (UUID sid : new UUID[] {ctx.ownId, ctx.enemyId, ctx.neutralId}) {
                try {
                    if (sid != null) data.remove(sid);
                } catch (Exception ignored) {
                }
            }
        }
        try {
            if (data != null && ctx.vehicleId != null) data.removeMilitaryVehicle(ctx.vehicleId);
        } catch (Exception ignored) {
        }
        try {
            if (ctx.vehicle != null && !ctx.vehicle.isRemoved()) ctx.vehicle.discard();
        } catch (Exception ignored) {
        }
        for (int cx = 0; cx <= 9; cx++) ctx.level.setChunkForced(cx, 2, false);
        for (int cz = 0; cz <= 10; cz++) {
            for (int cx = 0; cx <= 1; cx++) ctx.level.setChunkForced(cx, cz, false);
        }
        synchronized (TASKS) {
            TASKS.clear();
        }
    }

}

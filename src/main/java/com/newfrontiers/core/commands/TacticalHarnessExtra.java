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
}

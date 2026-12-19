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
import com.newfrontiers.npc.NpcEntity;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.npc.NpcService;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import com.newfrontiers.warfare.FactionWarfareService;
import com.newfrontiers.warfare.FormationContact;
import com.newfrontiers.warfare.MilitaryFormationRecord;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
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
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Test-only asynchronous tick-driven scenarios for the environment-gated tactical harness.
 * Every task runs on the server thread in ServerTickEvent.Post; results are reported through
 * `/newfrontiers tactical status` and the server log.
 */
@EventBusSubscriber(modid = NewFrontiers.MODID)
public final class TacticalHarnessRuntime {
    private static final String OWN_BLOC = "newfrontiers:new_world_union";
    private static final String ENEMY_BLOC = "newfrontiers:eastern_pact";

    private record Task(long tick, Runnable action) {
    }

    private static final List<Task> TASKS = Collections.synchronizedList(new ArrayList<>());
    private static final Map<String, List<String>> RESULTS = new ConcurrentHashMap<>();
    private static volatile String state = "IDLE";

    private TacticalHarnessRuntime() {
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
                record("ENGINE", "task_error", false, "no exception",
                        e.getClass().getSimpleName() + ": " + e.getMessage());
                e.printStackTrace();
            }
        }
    }

    public static String statusText() {
        StringBuilder b = new StringBuilder("ASYNC_STATE " + state + "\n");
        for (var entry : new TreeMap<>(RESULTS).entrySet()) {
            List<String> lines = entry.getValue();
            synchronized (lines) {
                for (String line : lines) b.append(line).append('\n');
            }
        }
        return b.toString();
    }

    public static boolean reset() {
        if (busy()) return false;
        synchronized (TASKS) {
            TASKS.clear();
        }
        RESULTS.clear();
        state = "IDLE";
        return true;
    }

    public static boolean busy() {
        return !("IDLE".equals(state) || state.startsWith("DONE"));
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

    private static void after(CommandSourceStack source, long delayTicks, Runnable action) {
        MinecraftServer server = source.getServer();
        long now = server.overworld().getGameTime();
        TASKS.add(new Task(now + Math.max(1L, delayTicks), action));
    }

    private static Item item(String id) {
        return BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(id)).orElse(null);
    }

    private static NpcEntity spawnEntity(MinecraftServer server, NewFrontiersWorldData data, ServerLevel level,
                                         NpcService npcService, UUID npcId) {
        NpcService.ActionResult spawned = npcService.spawn(server, npcId);
        if (!spawned.success()) return null;
        NpcRecord rec = data.npc(npcId).orElse(null);
        if (rec == null || rec.entityUuid() == null) return null;
        Entity e = level.getEntity(rec.entityUuid());
        return e instanceof NpcEntity npc ? npc : null;
    }

    private static int[] ammo(NpcEntity npc) {
        Object gun = SuperbWarfareGunBridge.data(npc.getMainHandItem());
        if (gun == null) return new int[] {-1, -1};
        return new int[] {SuperbWarfareGunBridge.loadedAmmo(gun), SuperbWarfareGunBridge.backupAmmo(gun, npc)};
    }

    // ------------------------------------------------------------------ TA-FIRE

    private static final class FireLane {
        final String name;
        final NpcRole role;
        final String weaponId;
        final int outRange;
        final int inRange;
        final int z;
        UUID gunnerId;
        UUID targetId;
        NpcEntity gunner;
        NpcEntity target;
        int[] ammoBeforeOut;
        float healthBeforeOut;
        int[] ammoBeforeIn;
        float healthBeforeIn;
        String resultAfterOut = "";
        float healthAfterIn;
        int[] ammoAfterIn;
        String inRangeResult = "";
        int[] ammoAfterWall;
        String wallResult = "";

        FireLane(String name, NpcRole role, String weaponId, int outRange, int inRange, int z) {
            this.name = name;
            this.role = role;
            this.weaponId = weaponId;
            this.outRange = outRange;
            this.inRange = inRange;
            this.z = z;
        }
    }

    private static void resolveFireEntities(CommandSourceStack source, ServerLevel level,
            NewFrontiersWorldData data, ArmoryService armory, List<FireLane> lanes, int attempt) {
        boolean unresolved = false;
        for (FireLane lane : lanes) {
            if (lane.gunnerId == null || lane.gunner != null) continue;
            NpcRecord gRec = data.npc(lane.gunnerId).orElse(null);
            NpcRecord tRec = data.npc(lane.targetId).orElse(null);
            NpcEntity gunner = gRec == null || gRec.entityUuid() == null ? null
                    : level.getEntity(gRec.entityUuid()) instanceof NpcEntity n ? n : null;
            NpcEntity target = tRec == null || tRec.entityUuid() == null ? null
                    : level.getEntity(tRec.entityUuid()) instanceof NpcEntity n ? n : null;
            if (gunner == null || target == null) {
                unresolved = true;
                continue;
            }
            gunner.setNoAi(true);
            target.setNoAi(true);
            if (target.getAttribute(Attributes.MAX_HEALTH) != null) {
                target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(5000.0D);
                target.setHealth(5000.0F);
            }
            ArmoryRecords.LoadoutRecord loadout;
            try {
                loadout = armory.ensureLoadout(lane.gunnerId, lane.role);
            } catch (Exception e) {
                record("TA-FIRE", "loadout_retry_" + lane.name, false, "loadout issued",
                        e.getClass().getSimpleName() + ": " + e.getMessage());
                unresolved = true;
                continue;
            }
            armory.hydrateEntity(gunner, loadout);
            gunner.moveTo(2.5D, 120.0D, lane.z + 0.5D, 0.0F, 0.0F);
            target.moveTo(2.5D + lane.outRange, 120.0D, lane.z + 0.5D, 0.0F, 0.0F);
            lane.gunner = gunner;
            lane.target = target;
            record("TA-FIRE", "entities_" + lane.name, true, "loaded gunner+target",
                    "gunner=" + gunner.getUUID() + " target=" + target.getUUID()
                            + " outRange=" + lane.outRange);
        }
        if (unresolved && attempt < 6) {
            final int next = attempt + 1;
            after(source, 2, () -> resolveFireEntities(source, level, data, armory, lanes, next));
        } else if (unresolved) {
            for (FireLane lane : lanes) {
                if (lane.gunnerId != null && lane.gunner == null) {
                    record("TA-FIRE", "entities_" + lane.name, false, "loaded gunner+target",
                            "unresolved after " + attempt + " attempts");
                }
            }
        }
    }
    public static void startFire(CommandSourceStack source) {
        if (!"IDLE".equals(state) && !state.startsWith("DONE")) {
            state = "RUNNING fire (busy)";
            return;
        }
        state = "RUNNING fire";
        ServerLevel level = source.getServer().overworld();
        FactionWarfareService warfare = FactionWarfareService.current().orElse(null);
        NpcService npcService = NpcService.current().orElse(null);
        ArmoryService armory = ArmoryService.current().orElse(null);
        if (warfare == null || npcService == null || armory == null) {
            record("TA-FIRE", "services", false, "warfare+npc+armory", "missing");
            finish("TA-FIRE", 0, 1);
            return;
        }
        NewFrontiersWorldData data = warfare.data();
        long tick = level.getGameTime();
        BlockPos base = new BlockPos(0, 120, 64);
        for (int cx = 0; cx <= 3; cx++) {
            level.getChunkAt(new BlockPos(cx << 4, 120, 64));
            level.setChunkForced(cx, 4, true);
        }
        level.getChunkAt(new BlockPos(0, 120, 62));
        for (int x = -2; x <= 56; x++) {
            for (int y = 119; y <= 123; y++) {
                for (int z = 62; z <= 80; z++) {
                    level.setBlock(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState(), 2);
                }
            }
            for (int z = 62; z <= 80; z++) {
                level.setBlock(new BlockPos(x, 119, z), Blocks.STONE.defaultBlockState(), 2);
            }
        }
        List<UUID> settlements = new ArrayList<>();
        List<UUID> npcIds = new ArrayList<>();
        UUID conflictId = UUID.randomUUID();
        List<FireLane> lanes = List.of(
                new FireLane("pistol", NpcRole.CIVILIAN, "superbwarfare:glock_17", 25, 6, 66),
                new FireLane("rifle", NpcRole.RIFLEMAN, "superbwarfare:m_4", 30, 10, 70),
                new FireLane("sniper", NpcRole.SNIPER, "superbwarfare:awm", 47, 20, 74),
                new FireLane("rpg", NpcRole.ANTI_ARMOR, "superbwarfare:rpg", 47, 20, 78));
        try {
            SettlementRecord own = new SettlementRecord(UUID.randomUUID(), "HFireOwn",
                    "newfrontiers:north_american", OWN_BLOC, level.dimension(), base, SettlementStage.TOWN, 1, 0L);
            SettlementRecord enemy = new SettlementRecord(UUID.randomUUID(), "HFireEnemy",
                    "newfrontiers:soviet", ENEMY_BLOC, level.dimension(), base, SettlementStage.TOWN, 1, 0L);
            data.add(own);
            settlements.add(own.id());
            data.ensureEconomy(own.id());
            data.add(enemy);
            settlements.add(enemy.id());
            data.ensureEconomy(enemy.id());
            data.addConflict(new DiplomaticConflict(conflictId, ConflictType.TERRITORIAL_DISPUTE,
                    ConflictStatus.ACTIVE, ResourceLocation.parse(OWN_BLOC),
                    Set.of(ResourceLocation.parse(OWN_BLOC), ResourceLocation.parse(ENEMY_BLOC)),
                    tick, tick, 0L, "harness fire conflict"));
            BlockPos chestPos = new BlockPos(2, 120, 62);
            level.setBlock(chestPos, Blocks.CHEST.defaultBlockState(), 3);
            Container container = level.getBlockEntity(chestPos) instanceof Container c ? c : null;
            if (container == null) {
                record("TA-FIRE", "warehouse_chest", false, "chest container", "null");
                finish("TA-FIRE", 0, 1);
                return;
            }
            int slot = 0;
            container.setItem(slot++, new ItemStack(item("superbwarfare:glock_17"), 1));
            container.setItem(slot++, new ItemStack(item("superbwarfare:handgun_ammo"), 64));
            container.setItem(slot++, new ItemStack(item("superbwarfare:m_4"), 1));
            container.setItem(slot++, new ItemStack(item("superbwarfare:rifle_ammo"), 64));
            container.setItem(slot++, new ItemStack(item("superbwarfare:awm"), 1));
            container.setItem(slot++, new ItemStack(item("superbwarfare:sniper_ammo"), 64));
            container.setItem(slot++, new ItemStack(item("superbwarfare:rpg"), 1));
            container.setItem(slot++, new ItemStack(item("superbwarfare:rpg_rocket_tbg"), 8));
            container.setChanged();
            data.putCentralWarehouse(new CentralWarehouse(own.id(),
                    ResourceLocation.parse("newfrontiers:gen_shared_port_warehouse"), null,
                    level.dimension(), chestPos, List.of(chestPos), CentralWarehouse.Status.ACTIVE,
                    "tactical harness fire warehouse", tick));
            for (FireLane lane : lanes) {
                NpcRecord gRec = npcService.create(own.id(), "HFire " + lane.name, level,
                        new BlockPos(2, 120, lane.z), tick);
                npcIds.add(gRec.id());
                NpcRecord tRec = npcService.create(enemy.id(), "HFireTarget " + lane.name, level,
                        new BlockPos(2, 120, lane.z), tick);
                npcIds.add(tRec.id());
                lane.gunnerId = gRec.id();
                lane.targetId = tRec.id();
                NpcService.ActionResult gSpawn = npcService.spawn(source.getServer(), gRec.id());
                NpcService.ActionResult tSpawn = npcService.spawn(source.getServer(), tRec.id());
                if (!gSpawn.success() || !tSpawn.success()) {
                    record("TA-FIRE", "spawn_" + lane.name, false, "gunner+target spawned",
                            "gunner=" + gSpawn.message() + " target=" + tSpawn.message());
                    continue;
                }
                ArmoryRecords.LoadoutRecord loadout = armory.ensureLoadout(gRec.id(), lane.role);
                Item expectedItem = item(lane.weaponId);
                boolean weaponOk = !loadout.weapon().isEmpty() && expectedItem != null
                        && loadout.weapon().is(expectedItem);
                record("TA-FIRE", "loadout_" + lane.name, weaponOk, lane.weaponId,
                        String.valueOf(BuiltInRegistries.ITEM.getKey(loadout.weapon().getItem()))
                                + " carried=" + loadout.carried().size());
            }
        } catch (Exception e) {
            record("TA-FIRE", "setup_exception", false, "no exception",
                    e.getClass().getSimpleName() + ": " + e.getMessage());
            finish("TA-FIRE", 0, 1);
            return;
        }
        final List<FireLane> fireLanes = lanes;
        // Resolve spawned entities on following ticks (entity-ticking chunk visibility) and place them.
        after(source, 2, () -> resolveFireEntities(source, level, data, armory, fireLanes, 0));
        // Baseline ammo/health right before the out-of-range observation window.
        after(source, 5, () -> {
            for (FireLane lane : lanes) {
                if (lane.gunner == null) continue;
                lane.ammoBeforeOut = ammo(lane.gunner);
                lane.healthBeforeOut = lane.target.getHealth();
            }
        });
        // Check 1: out-of-range targets (but within 50-block detection) must not fire or consume ammo.
        after(source, 90, () -> {
            for (FireLane lane : lanes) {
                if (lane.gunner == null) continue;
                if (lane.ammoBeforeOut == null) {
                    lane.ammoBeforeOut = ammo(lane.gunner);
                    lane.healthBeforeOut = lane.target.getMaxHealth();
                }
                int[] now = ammo(lane.gunner);
                boolean unchangedAmmo = now[0] == lane.ammoBeforeOut[0] && now[1] == lane.ammoBeforeOut[1];
                boolean unchangedHealth = lane.target.getHealth() == lane.healthBeforeOut;
                lane.resultAfterOut = lane.gunner.armoryLastFireResult();
                boolean ok = unchangedAmmo && unchangedHealth && !lane.resultAfterOut.startsWith("fired");
                record("TA-FIRE", "out_of_range_" + lane.name, ok,
                        "ammo unchanged " + lane.ammoBeforeOut[0] + "+" + lane.ammoBeforeOut[1]
                                + " health=" + lane.healthBeforeOut,
                        "ammo=" + now[0] + "+" + now[1] + " health=" + lane.target.getHealth()
                                + " result=" + lane.resultAfterOut + " dist=" + lane.outRange
                                + " range=" + com.newfrontiers.warfare.WeaponRangeRegistry
                                        .maxEngagementRange(lane.gunner.getMainHandItem()));
            }
        });
        // Move targets into range.
        after(source, 92, () -> {
            for (FireLane lane : lanes) {
                if (lane.gunner == null) continue;
                lane.target.setHealth(5000.0F);
                lane.healthBeforeIn = lane.target.getHealth();
                lane.target.moveTo(2.5D + lane.inRange, 120.0D, lane.z + 0.5D, 0.0F, 0.0F);
                lane.ammoBeforeIn = ammo(lane.gunner);
            }
        });
        // Check 2: in-range visible targets must fire through real Superb Warfare with ammo/damage.
        after(source, 252, () -> {
            for (FireLane lane : lanes) {
                if (lane.gunner == null) continue;
                lane.ammoAfterIn = ammo(lane.gunner);
                lane.inRangeResult = lane.gunner.armoryLastFireResult();
                lane.healthAfterIn = lane.target.getHealth();
                boolean damaged = lane.healthAfterIn < lane.healthBeforeIn;
                boolean fired = lane.inRangeResult.startsWith("fired") || damaged;
                boolean consumed = (lane.ammoAfterIn[0] + lane.ammoAfterIn[1])
                        < (lane.ammoBeforeIn[0] + lane.ammoBeforeIn[1]);
                record("TA-FIRE", "in_range_" + lane.name, fired && consumed && damaged,
                        "fired with ammo consumption and target damage at " + lane.inRange + " blocks",
                        "result=" + lane.inRangeResult + " ammo=" + lane.ammoBeforeIn[0] + "+"
                                + lane.ammoBeforeIn[1] + "->" + lane.ammoAfterIn[0] + "+" + lane.ammoAfterIn[1]
                                + " targetHealth=" + lane.healthBeforeIn + "->" + lane.healthAfterIn);
            }
        });
        // Place a solid wall in front of each gunner while the target stays in range.
        after(source, 254, () -> {
            for (FireLane lane : lanes) {
                if (lane.gunner == null) continue;
                int wallX = 4;
                for (int dy = 0; dy <= 2; dy++) {
                    level.setBlock(new BlockPos(wallX, 120 + dy, lane.z), Blocks.STONE.defaultBlockState(), 2);
                }
                lane.target.setHealth(5000.0F);
                lane.ammoAfterWall = ammo(lane.gunner);
            }
        });
        // Check 3: blocked LOS must stop firing without further ammo consumption.
        after(source, 349, () -> {
            int pass = 0;
            int fail = 0;
            for (FireLane lane : lanes) {
                if (lane.gunner == null) {
                    fail++;
                    continue;
                }
                int[] now = ammo(lane.gunner);
                lane.wallResult = lane.gunner.armoryLastFireResult();
                boolean ok = now[0] == lane.ammoAfterWall[0] && now[1] == lane.ammoAfterWall[1]
                        && lane.wallResult.contains("no line of sight");
                if (ok) pass++;
                else fail++;
                record("TA-FIRE", "wall_blocks_" + lane.name, ok,
                        "ammo unchanged " + lane.ammoAfterWall[0] + "+" + lane.ammoAfterWall[1]
                                + " and no line of sight",
                        "ammo=" + now[0] + "+" + now[1] + " result=" + lane.wallResult);
            }
            // Count earlier checks recorded in RESULTS for the summary.
            int totalPass = 0;
            int totalFail = 0;
            List<String> lines = RESULTS.getOrDefault("TA-FIRE", List.of());
            synchronized (lines) {
                for (String line : lines) {
                    if (line.contains(" PASS ")) totalPass++;
                    else if (line.contains(" FAIL ")) totalFail++;
                }
            }
            try {
                for (UUID npcId : npcIds) npcService.delete(npcId, source.getServer());
                for (UUID sid : settlements) data.remove(sid);
                data.removeConflict(conflictId);
            } catch (Exception ignored) {
            }
            for (int cx = 0; cx <= 3; cx++) {
                level.setChunkForced(cx, 4, false);
            }
            synchronized (TASKS) {
                TASKS.clear();
            }
            finish("TA-FIRE", totalPass, totalFail);
        });
    }

    // -------------------------------------------------------------- TA-SCHEDULER

    public static void startScheduler(CommandSourceStack source) {
        if (!"IDLE".equals(state) && !state.startsWith("DONE")) {
            state = "RUNNING scheduler (busy)";
            return;
        }
        state = "RUNNING scheduler";
        ServerLevel level = source.getServer().overworld();
        if (FactionWarfareService.current().isEmpty() || NpcService.current().isEmpty()) {
            record("TA-SCHED", "services", false, "warfare+npc", "missing");
            finish("TA-SCHED", 0, 1);
            return;
        }
        BlockPos base = new BlockPos(0, 120, 96);
        BlockPos capBase = new BlockPos(40, 120, 110);
        level.getChunkAt(base);
        level.getChunkAt(capBase);
        level.setChunkForced(base.getX() >> 4, base.getZ() >> 4, true);
        level.setChunkForced(capBase.getX() >> 4, capBase.getZ() >> 4, true);
        for (int x = -2; x <= 12; x++) {
            for (int y = 120; y <= 123; y++) {
                for (int z = 94; z <= 98; z++) {
                    level.setBlock(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState(), 2);
                }
            }
        }
        for (int x = 36; x <= 48; x++) {
            for (int y = 120; y <= 123; y++) {
                for (int z = 108; z <= 112; z++) {
                    level.setBlock(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState(), 2);
                }
            }
        }
        // Let the fixture chunks become entity-ticking before spawning entities into them.
        after(source, 4, () -> schedulerSetup(source, level, base, capBase));
    }

    private static void schedulerSetup(CommandSourceStack source, ServerLevel level, BlockPos base, BlockPos capBase) {
        FactionWarfareService warfare = FactionWarfareService.current().orElse(null);
        NpcService npcService = NpcService.current().orElse(null);
        if (warfare == null || npcService == null) {
            record("TA-SCHED", "services_late", false, "warfare+npc", "missing");
            finish("TA-SCHED", 0, 1);
            return;
        }
        NewFrontiersWorldData data = warfare.data();
        long tick = level.getGameTime();
        List<UUID> settlements = new ArrayList<>();
        List<UUID> npcIds = new ArrayList<>();
        List<UUID> formationIds = new ArrayList<>();
        UUID conflictId = UUID.randomUUID();
        List<NpcEntity> observers = new ArrayList<>();
        List<NpcEntity> enemies = new ArrayList<>();
        List<UUID> formationIdList = new ArrayList<>();
        try {
            SettlementRecord own = new SettlementRecord(UUID.randomUUID(), "HSchedOwn",
                    "newfrontiers:north_american", OWN_BLOC, level.dimension(), base, SettlementStage.TOWN, 1, 0L);
            SettlementRecord enemy = new SettlementRecord(UUID.randomUUID(), "HSchedEnemy",
                    "newfrontiers:soviet", ENEMY_BLOC, level.dimension(), base, SettlementStage.TOWN, 1, 0L);
            data.add(own);
            settlements.add(own.id());
            data.ensureEconomy(own.id());
            data.add(enemy);
            settlements.add(enemy.id());
            data.ensureEconomy(enemy.id());
            data.addConflict(new DiplomaticConflict(conflictId, ConflictType.TERRITORIAL_DISPUTE,
                    ConflictStatus.ACTIVE, ResourceLocation.parse(OWN_BLOC),
                    Set.of(ResourceLocation.parse(OWN_BLOC), ResourceLocation.parse(ENEMY_BLOC)),
                    tick, tick, 0L, "harness scheduler conflict"));
            // One visible hostile candidate near the main observer cluster.
            NpcRecord mainEnemyRec = npcService.create(enemy.id(), "HSched Enemy", level, base, tick);
            npcIds.add(mainEnemyRec.id());
            NpcEntity mainEnemy = spawnEntity(source.getServer(), data, level, npcService, mainEnemyRec.id());
            if (mainEnemy != null) {
                mainEnemy.setNoAi(true);
                mainEnemy.moveTo(6.5D, 120.0D, 96.5D, 0.0F, 0.0F);
                enemies.add(mainEnemy);
            }
            // 80 active formations x 2 members, each member a real spawned NpcEntity.
            for (int f = 0; f < 80; f++) {
                List<MilitaryFormationRecord.FormationMember> members = new ArrayList<>();
                for (int m = 0; m < 2; m++) {
                    NpcRecord rec = npcService.create(own.id(), "HSched " + f + "-" + m, level, base, tick);
                    npcIds.add(rec.id());
                    NpcEntity entity = spawnEntity(source.getServer(), data, level, npcService, rec.id());
                    if (entity != null) {
                        entity.setNoAi(true);
                        entity.moveTo(0.5D, 120.0D, 96.5D, 0.0F, 0.0F);
                        observers.add(entity);
                    }
                    members.add(new MilitaryFormationRecord.FormationMember(rec.id(), "INFANTRY", "miner", tick));
                }
                UUID fid = UUID.randomUUID();
                data.addMilitaryFormation(new MilitaryFormationRecord(fid, ResourceLocation.parse(OWN_BLOC),
                        own.id(), MilitaryFormationRecord.FormationType.INFANTRY,
                        MilitaryFormationRecord.FormationStatus.MOBILIZED, members, List.of(), List.of(),
                        MilitaryFormationRecord.FormationCommand.MOVE, null, null, BlockPos.ZERO, 0, 0,
                        tick, tick, "harness overload formation"));
                formationIds.add(fid);
                formationIdList.add(fid);
            }
            record("TA-SCHED", "fixtures", observers.size() >= 160 && mainEnemy != null,
                    "80 formations x 2 spawned members + hostile",
                    "formations=" + formationIds.size() + " observers=" + observers.size());
            // Dedicated cap/expiry formation with its own observer and 18 hostile candidates.
            NpcRecord capObsRec = npcService.create(own.id(), "HSched CapObserver", level, capBase, tick);
            npcIds.add(capObsRec.id());
            NpcEntity capObserver = spawnEntity(source.getServer(), data, level, npcService, capObsRec.id());
            if (capObserver != null) {
                capObserver.setNoAi(true);
                capObserver.moveTo(40.5D, 120.0D, 110.5D, 0.0F, 0.0F);
            }
            List<NpcEntity> capEnemies = new ArrayList<>();
            for (int i = 0; i < 18; i++) {
                NpcRecord rec = npcService.create(enemy.id(), "HSched CapEnemy " + i, level, capBase, tick);
                npcIds.add(rec.id());
                NpcEntity e = spawnEntity(source.getServer(), data, level, npcService, rec.id());
                if (e != null) {
                    e.setNoAi(true);
                    e.moveTo(42.5D + (i % 4), 120.0D, 110.5D, 0.0F, 0.0F);
                    capEnemies.add(e);
                }
            }
            UUID capFormationId = UUID.randomUUID();
            data.addMilitaryFormation(new MilitaryFormationRecord(capFormationId, ResourceLocation.parse(OWN_BLOC),
                    own.id(), MilitaryFormationRecord.FormationType.INFANTRY,
                    MilitaryFormationRecord.FormationStatus.MOBILIZED,
                    List.of(new MilitaryFormationRecord.FormationMember(capObsRec.id(), "INFANTRY", "miner", tick)),
                    List.of(), List.of(), MilitaryFormationRecord.FormationCommand.MOVE, null, null,
                    BlockPos.ZERO, 0, 0, tick, tick, "harness cap formation"));
            formationIds.add(capFormationId);

            // Contact cap + deterministic eviction, synchronously before any further ticks.
            if (capObserver != null && capEnemies.size() == 18) {
                for (NpcEntity e : capEnemies) warfare.recordVisualContact(capObserver, e);
                List<FormationContact> cap = warfare.contactsForFormation(capFormationId);
                List<UUID> allIds = capEnemies.stream().map(Entity::getUUID).sorted().toList();
                List<UUID> expectedRetained = allIds.subList(2, 18);
                List<UUID> actualIds = cap.stream().map(FormationContact::targetEntityId).sorted().toList();
                record("TA-SCHED", "contact_cap_16", cap.size() == 16,
                        "16 contacts", "count=" + cap.size());
                record("TA-SCHED", "contact_eviction_deterministic", actualIds.equals(expectedRetained),
                        "16 highest UUIDs retained", "retainedMatch=" + actualIds.equals(expectedRetained));
            } else {
                record("TA-SCHED", "contact_cap_16", false, "cap observer + 18 enemies",
                        "observer=" + capObserver + " enemies=" + capEnemies.size());
            }
            // Record a genuine contact on the main formation so expiry is exercised there too.
            if (!observers.isEmpty() && mainEnemy != null && !formationIdList.isEmpty()) {
                warfare.recordVisualContact(observers.getFirst(), mainEnemy);
                int mainSize = warfare.contactsForFormation(formationIdList.getFirst()).size();
                record("TA-SCHED", "main_contact_created", mainSize >= 1, ">=1 main contact",
                        "size=" + mainSize);
            } else {
                record("TA-SCHED", "main_contact_created", false, "main observer+enemy+formation",
                        "observers=" + observers.size() + " enemy=" + mainEnemy);
            }
            // Teleport all hostile candidates far outside detection/loaded range so contacts can expire.
            for (NpcEntity e : enemies) e.moveTo(2000.5D, 120.0D, 2000.5D, 0.0F, 0.0F);
            for (NpcEntity e : capEnemies) e.moveTo(2010.5D, 120.0D, 2000.5D, 0.0F, 0.0F);

            final int obsCount = observers.size();
            final List<int[]> tickStats = new ArrayList<>();
            final Map<UUID, Integer> scannedCounts = new HashMap<>();
            final List<NpcEntity> observerList = new ArrayList<>(observers);
            final int totalTicks = 16;
            final int[] startCursor = {0};
            final int[] unavailableCount = {0};
            final int[] cacheTickOk = {0};
            for (int t = 0; t < totalTicks; t++) {
                final int step = t;
                after(source, 2 + step, () -> {
                    var before = warfare.visibilityDiagnostics();
                    int visible = 0;
                    int none = 0;
                    int deferred = 0;
                    int start = startCursor[0];
                    int n = observerList.size();
                    for (int k = 0; k < n; k++) {
                        NpcEntity observer = observerList.get((start + k) % n);
                        var result = warfare.scanForHostile(observer);
                        if (result.visible()) {
                            visible++;
                            scannedCounts.merge(observer.getUUID(), 1, Integer::sum);
                        } else if (result.deferred()) {
                            deferred++;
                        } else if (result.state() == FactionWarfareService.VisibilityState.NO_CONTACT) {
                            none++;
                            scannedCounts.merge(observer.getUUID(), 1, Integer::sum);
                        } else {
                            unavailableCount[0]++;
                        }
                    }
                    // Ten repeated calls must be served from the per-tick cache, not new scans.
                    for (int k = 0; k < Math.min(10, n); k++) {
                        warfare.scanForHostile(observerList.get((start + k) % n));
                    }
                    startCursor[0] = (start + 32) % Math.max(1, n);
                    var diag = warfare.visibilityDiagnostics();
                    int scansDelta = diag.scansThisTick();
                    if (diag.cacheHitsThisTick() >= 10) cacheTickOk[0]++;
                    tickStats.add(new int[] {scansDelta, deferred, visible, none, diag.budgetPerTick()});
                    record("TA-SCHED", "tick_" + step + "_budget", scansDelta <= diag.budgetPerTick(),
                            "scans<=" + diag.budgetPerTick(),
                            "scans=" + scansDelta + " deferred=" + deferred + " visible=" + visible
                                    + " none=" + none + " queued=" + diag.queuedThisTick()
                                    + " cacheHits=" + diag.cacheHitsThisTick());
                });
            }
            // After the scan window: verify budget, dedupe, fairness, and later expiry.
            after(source, 2 + totalTicks + 2, () -> {
                int maxScans = 0;
                int totalDeferred = 0;
                for (int[] stat : tickStats) {
                    maxScans = Math.max(maxScans, stat[0]);
                    totalDeferred += stat[1];
                }
                int budgetPerTick = warfare.visibilityDiagnostics().budgetPerTick();
                record("TA-SCHED", "budget_never_exceeded", maxScans <= budgetPerTick && !tickStats.isEmpty(),
                        "maxScans<=" + budgetPerTick + " per tick",
                        "maxScans=" + maxScans + " ticks=" + tickStats.size());
                record("TA-SCHED", "no_unavailable_observers", unavailableCount[0] == 0,
                        "unavailable=0", "unavailable=" + unavailableCount[0]);
                record("TA-SCHED", "overload_deferred", totalDeferred > 0,
                        "deferred>0 with " + obsCount + " observers", "deferredTotal=" + totalDeferred);
                int scannedObservers = scannedCounts.size();
                record("TA-SCHED", "fair_rotation_all_scanned", obsCount > 0 && scannedObservers == obsCount,
                        "all " + obsCount + " observers scanned within " + totalTicks + " ticks",
                        "scannedObservers=" + scannedObservers);
                var diag = warfare.visibilityDiagnostics();
                record("TA-SCHED", "cache_dedupe", cacheTickOk[0] == tickStats.size(),
                        "cacheHitsThisTick>=10 every tick (" + tickStats.size() + ")",
                        "ticksOk=" + cacheTickOk[0] + " cacheHitsTotal=" + diag.cacheHitsTotal()
                                + " scansTotal=" + diag.scansTotal()
                                + " budgetExhaustedTicks=" + diag.budgetExhaustedTicks());
            });
            // Contact TTL expiry: TTL is 1200 ticks; check after 1260 ticks with targets far away.
            after(source, 2 + totalTicks + 1265, () -> {
                var mainContacts = warfare.contactsForFormation(formationIdList.isEmpty()
                        ? null : formationIdList.getFirst());
                var capContacts = warfare.contactsForFormation(capFormationId);
                var capPrioritized = warfare.prioritizedContactsForFormation(capFormationId);
                boolean capEmpty = capContacts.isEmpty() && capPrioritized.isEmpty()
                        && (capObserver == null || warfare.contactForNpc(capObserver).isEmpty());
                record("TA-SCHED", "contact_expiry_1200", capEmpty,
                        "expired contacts not listed/returned", "capList=" + capContacts.size()
                                + " capPrioritized=" + capPrioritized.size());
                record("TA-SCHED", "contacts_not_persisted_as_current", mainContacts.isEmpty(),
                        "main formation contacts expired", "mainList=" + mainContacts.size());
                // Cleanup.
                try {
                    for (UUID fid : formationIds) data.removeMilitaryFormation(fid);
                } catch (Exception ignored) {
                }
                try {
                    for (UUID npcId : npcIds) npcService.delete(npcId, source.getServer());
                } catch (Exception ignored) {
                }
                try {
                    for (UUID sid : settlements) data.remove(sid);
                    data.removeConflict(conflictId);
                } catch (Exception ignored) {
                }
                for (int x = -2; x <= 12; x++) {
                    for (int y = 120; y <= 123; y++) {
                        for (int z = 94; z <= 98; z++) {
                            level.setBlock(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState(), 2);
                        }
                    }
                }
                for (int x = 36; x <= 48; x++) {
                    for (int y = 120; y <= 123; y++) {
                        for (int z = 108; z <= 112; z++) {
                            level.setBlock(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState(), 2);
                        }
                    }
                }
                level.setChunkForced(base.getX() >> 4, base.getZ() >> 4, false);
                level.setChunkForced(capBase.getX() >> 4, capBase.getZ() >> 4, false);
                int pass = 0;
                int fail = 0;
                List<String> lines = RESULTS.getOrDefault("TA-SCHED", List.of());
                synchronized (lines) {
                    for (String line : lines) {
                        if (line.contains(" PASS ")) pass++;
                        else if (line.contains(" FAIL ")) fail++;
                    }
                }
                synchronized (TASKS) {
                    TASKS.clear();
                }
                finish("TA-SCHED", pass, fail);
            });
        } catch (Exception e) {
            record("TA-SCHED", "setup_exception", false, "no exception",
                    e.getClass().getSimpleName() + ": " + e.getMessage());
            finish("TA-SCHED", 0, 1);
        }
    }
}

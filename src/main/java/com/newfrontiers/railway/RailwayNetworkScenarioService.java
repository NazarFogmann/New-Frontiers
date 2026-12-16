// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.newfrontiers.NewFrontiers;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.logistics.WaypointCategory;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Physical multi-settlement network: a real oval loop with a real through-branch chord and a
 * dead-end spur.
 *
 * <pre>
 *   A ---- J3(spur to D) ---- J1 ---- SE corner ---- east side ---- NE corner ----+
 *   |                         |                                                  |
 *   |                         +---- chord (C station) ---- J2 --------------------+
 *   |                                                                            |
 *   +---- SW corner ---- west side ---- NW corner ---- north straight (B) --------+
 * </pre>
 *
 * <p>Three settlements sit on the network (A, B and the external C site), and the loop allows a
 * forward-only train to serve A to B and return, or to leave A, call at the external site and return
 * to A without ever reversing. The D spur is a genuine dead end used to prove that the live graph
 * gate refuses a destination that is only reachable by reversing.</p>
 */
public final class RailwayNetworkScenarioService {
    public static final int LENGTH = 64;
    public static final int WIDTH = 48;
    public static final int TANGENT = 8;

    private static volatile Prepared last;

    private RailwayNetworkScenarioService() {
    }

    public record Prepared(UUID settlementA, UUID settlementB, UUID settlementC,
            UUID waypointA, UUID waypointB, UUID waypointC, UUID waypointD,
            UUID stationA, UUID stationB, UUID stationC, UUID stationD,
            UUID trainId, UUID segmentId, BlockPos base, BlockPos mineChest,
            BlockPos chickenHopper) {
    }

    public static String prepare(NewFrontiersWorldData data, RailwayService railway,
            MinecraftServer server, long tick) throws SettlementDataException {
        ServerLevel level = server.overworld();
        BlockPos base = findBase(level);
        if (!buildNetwork(level, base, railway.adapter())) {
            throw new SettlementDataException("Create rejected a network curve");
        }
        last = null;
        String name = "Network-" + UUID.randomUUID().toString().substring(0, 8);
        NewFrontiers.LOGGER.info("NETWORK SCENARIO: base={}", base.toShortString());
        railway.scheduler().schedule(10, 100, "railway:network-stage",
                () -> stage(data, railway, level, base, name, tick));
        return "building network at " + base.toShortString();
    }

    private static void stage(NewFrontiersWorldData data, RailwayService railway, ServerLevel level,
            BlockPos base, String name, long tick) {
        try {
            BlockPos aPos = base.offset(24, 0, 1);
            BlockPos bPos = base.offset(32, 0, WIDTH - 1);
            BlockPos cPos = base.offset(49, 0, 24);
            BlockPos dPos = base.offset(32, 0, WIDTH + TANGENT + 9);
            SettlementRecord settlementA = new SettlementRecord(UUID.randomUUID(), name + "-A",
                    "newfrontiers:north_american", "newfrontiers:new_world_union", level.dimension(),
                    aPos, SettlementStage.TOWN, 20, tick);
            SettlementRecord settlementB = new SettlementRecord(UUID.randomUUID(), name + "-B",
                    "newfrontiers:new_world_union", "newfrontiers:new_world_union", level.dimension(),
                    bPos, SettlementStage.TOWN, 20, tick);
            SettlementRecord settlementC = new SettlementRecord(UUID.randomUUID(), name + "-Mine",
                    "newfrontiers:north_american", "newfrontiers:new_world_union", level.dimension(),
                    cPos, SettlementStage.VILLAGE, 8, tick);
            data.add(settlementA);
            data.add(settlementB);
            data.add(settlementC);
            Waypoint waypointA = new Waypoint(UUID.randomUUID(), "Network A Depot",
                    level.dimension(), aPos, settlementA.id(), WaypointCategory.STORAGE, true, tick,
                    tick, "network");
            Waypoint waypointB = new Waypoint(UUID.randomUUID(), "Network B Depot",
                    level.dimension(), bPos, settlementB.id(), WaypointCategory.STORAGE, true, tick,
                    tick, "network");
            Waypoint waypointC = new Waypoint(UUID.randomUUID(), "Network C Mine",
                    level.dimension(), cPos, settlementC.id(), WaypointCategory.PRODUCTION, true, tick,
                    tick, "network");
            Waypoint waypointD = new Waypoint(UUID.randomUUID(), "Network D Spur",
                    level.dimension(), dPos, settlementA.id(), WaypointCategory.GENERIC, true, tick,
                    tick, "network");
            data.addWaypoint(waypointA);
            data.addWaypoint(waypointB);
            data.addWaypoint(waypointC);
            data.addWaypoint(waypointD);
            List<BlockPos> assembly = new ArrayList<>();
            for (int x = 16; x <= LENGTH - TANGENT; x++) {
                assembly.add(base.offset(x, 0, 0));
            }
            UUID decisionId = UUID.randomUUID();
            data.addRailwayRouteDecision(new RailwayRouteDecision(decisionId, waypointA.id(),
                    waypointB.id(), level.dimension(), waypointA.position(), waypointB.position(),
                    List.of(), "", Map.of(), 1, tick, RailwayRouteStatus.APPROVED, "network"));
            RailwaySegment segment = new RailwaySegment(UUID.randomUUID(), decisionId,
                    waypointA.id(), waypointB.id(), level.dimension(), RailwaySegmentKind.TRACK,
                    RailwaySegmentStatus.OPERATIONAL, assembly, assembly.size() - 1, 0, 0, 0, tick,
                    tick, "network south straight");
            data.addRailwaySegment(segment);
            RailwayRollingStockService.StationBuildResult builtA = railway.rollingStock()
                    .buildStation(settlementA.id(), waypointA.id(), aPos, base.offset(24, 0, 0),
                            base.offset(24, 0, 2), "Network A", RailwayStationRole.SOURCE, true, tick);
            RailwayRollingStockService.StationBuildResult builtB = railway.rollingStock()
                    .buildStation(settlementB.id(), waypointB.id(), bPos,
                            base.offset(32, 0, WIDTH), base.offset(32, 0, WIDTH - 2), "Network B",
                            RailwayStationRole.DESTINATION, false, tick);
            RailwayRollingStockService.StationBuildResult builtC = railway.rollingStock()
                    .buildStation(settlementC.id(), waypointC.id(), cPos,
                            base.offset(48, 0, 24), base.offset(50, 0, 24), "Network C Mine",
                            RailwayStationRole.DESTINATION, true, tick);
            RailwayRollingStockService.StationBuildResult builtD = railway.rollingStock()
                    .buildStation(settlementA.id(), waypointD.id(), dPos,
                            base.offset(32, 0, WIDTH + TANGENT + 8),
                            base.offset(32, 0, WIDTH + TANGENT + 10), "Network D Spur",
                            RailwayStationRole.DESTINATION, false, tick);
            RailwayRollingStockService.TrainBuildResult train = railway.rollingStock().buildTrain(
                    segment.id(), true, settlementA.id(), "newfrontiers:one_way_freight",
                    "Network Train", tick);
            BlockPos chestA = base.offset(25, 0, 3);
            BlockPos chestB = base.offset(33, 0, WIDTH - 3);
            BlockPos mineChest = base.offset(57, 0, 24);
            BlockPos hopper = base.offset(56, 0, 24);
            placeChest(level, chestA, new ItemStack(Items.STONE, 12));
            placeChest(level, chestB, new ItemStack(Items.STONE, 6));
            buildChickenFarm(level, hopper, mineChest);
            last = new Prepared(settlementA.id(), settlementB.id(), settlementC.id(),
                    waypointA.id(), waypointB.id(), waypointC.id(), waypointD.id(),
                    builtA.association().id(), builtB.association().id(), builtC.association().id(),
                    builtD.association().id(), train.train().trainId(), segment.id(), base, mineChest,
                    hopper);
            UUID trainId = train.train().trainId();
            railway.scheduler().schedule(20, 100, "railway:network-validate", () -> {
                try {
                    railway.trains().validate(trainId, tick + 20);
                } catch (Exception e) {
                    NewFrontiers.LOGGER.warn("NETWORK SCENARIO: validation failed: {}", e.getMessage());
                }
            });
            NewFrontiers.LOGGER.info(
                    "NETWORK SCENARIO READY: settlementA={} settlementB={} settlementC={} "
                            + "waypointA={} waypointB={} waypointC={} waypointD={} stationA={} "
                            + "stationB={} stationC={} stationD={} train={} segment={} base={} "
                            + "mineChest={} chickenHopper={}",
                    settlementA.id(), settlementB.id(), settlementC.id(), waypointA.id(),
                    waypointB.id(), waypointC.id(), waypointD.id(), builtA.association().id(),
                    builtB.association().id(), builtC.association().id(), builtD.association().id(),
                    trainId, segment.id(), base.toShortString(), mineChest.toShortString(),
                    hopper.toShortString());
        } catch (Exception e) {
            NewFrontiers.LOGGER.error("NETWORK SCENARIO: failed: {}", e.getMessage());
        }
    }

    private static boolean buildNetwork(ServerLevel level, BlockPos base,
            CreateRailwayAdapter adapter) {
        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockState air = Blocks.AIR.defaultBlockState();
        BlockState x = state(level, "create:track[shape=xo,waterlogged=false]");
        BlockState z = state(level, "create:track[shape=zo,waterlogged=false]");
        flatten(level, base.offset(6, 0, -2), base.offset(LENGTH + 3, 0, WIDTH + TANGENT + 12),
                stone, air);
        for (int dx = TANGENT * 2; dx <= LENGTH - TANGENT; dx++) {
            place(level, base.offset(dx, 0, 0), x, stone, air);
            place(level, base.offset(dx, 0, WIDTH), x, stone, air);
        }
        for (int dz = TANGENT; dz <= WIDTH - TANGENT; dz++) {
            place(level, base.offset(LENGTH, 0, dz), z, stone, air);
            place(level, base.offset(TANGENT, 0, dz), z, stone, air);
        }
        // Chord straight and spur straight.
        for (int dz = 8; dz <= WIDTH - TANGENT; dz++) {
            place(level, base.offset(48, 0, dz), z, stone, air);
        }
        for (int dz = WIDTH + TANGENT; dz <= WIDTH + TANGENT + 8; dz++) {
            place(level, base.offset(32, 0, dz), z, stone, air);
        }
        boolean se = adapter.placeCurve(level.dimension(), base.offset(LENGTH - TANGENT, 0, 0),
                base.offset(LENGTH, 0, TANGENT),
                new net.minecraft.world.phys.Vec3(1, 0, 0), new net.minecraft.world.phys.Vec3(0, 0, 1));
        boolean ne = adapter.placeCurve(level.dimension(),
                base.offset(LENGTH, 0, WIDTH - TANGENT), base.offset(LENGTH - TANGENT, 0, WIDTH),
                new net.minecraft.world.phys.Vec3(0, 0, 1), new net.minecraft.world.phys.Vec3(-1, 0, 0));
        boolean nw = adapter.placeCurve(level.dimension(), base.offset(TANGENT * 2, 0, WIDTH),
                base.offset(TANGENT, 0, WIDTH - TANGENT),
                new net.minecraft.world.phys.Vec3(-1, 0, 0), new net.minecraft.world.phys.Vec3(0, 0, -1));
        boolean sw = adapter.placeCurve(level.dimension(), base.offset(TANGENT, 0, TANGENT),
                base.offset(TANGENT * 2, 0, 0),
                new net.minecraft.world.phys.Vec3(0, 0, -1), new net.minecraft.world.phys.Vec3(1, 0, 0));
        boolean j1 = adapter.placeCurve(level.dimension(), base.offset(48, 0, 8),
                base.offset(40, 0, 0),
                new net.minecraft.world.phys.Vec3(0, 0, -1), new net.minecraft.world.phys.Vec3(-1, 0, 0));
        boolean j2 = adapter.placeCurve(level.dimension(), base.offset(40, 0, WIDTH),
                base.offset(48, 0, WIDTH - TANGENT),
                new net.minecraft.world.phys.Vec3(1, 0, 0), new net.minecraft.world.phys.Vec3(0, 0, -1));
        boolean j3 = adapter.placeCurve(level.dimension(), base.offset(24, 0, WIDTH),
                base.offset(32, 0, WIDTH + TANGENT),
                new net.minecraft.world.phys.Vec3(1, 0, 0), new net.minecraft.world.phys.Vec3(0, 0, 1));
        NewFrontiers.LOGGER.info(
                "NETWORK BUILD: se={} ne={} nw={} sw={} j1={} j2={} j3={} j1Curves={} j3Curves={}",
                se, ne, nw, sw, j1, j2, j3,
                adapter.curveConnectionCount(level.dimension(), base.offset(40, 0, 0)),
                adapter.curveConnectionCount(level.dimension(), base.offset(24, 0, WIDTH)));
        return se && ne && nw && sw && j1 && j2 && j3;
    }

    /** A real chicken farm: chickens lay eggs, a hopper collects them into the site chest. */
    private static void buildChickenFarm(ServerLevel level, BlockPos hopper, BlockPos chest) {
        level.setBlockAndUpdate(hopper, Blocks.HOPPER.defaultBlockState()
                .setValue(net.minecraft.world.level.block.HopperBlock.FACING, Direction.EAST));
        level.setBlockAndUpdate(chest, Blocks.CHEST.defaultBlockState());
        for (BlockPos wall : List.of(hopper.west(), hopper.north(), hopper.south())) {
            level.setBlockAndUpdate(wall, Blocks.STONE_BRICKS.defaultBlockState());
            level.setBlockAndUpdate(wall.above(), Blocks.STONE_BRICKS.defaultBlockState());
        }
        level.setBlockAndUpdate(hopper.above(2), Blocks.STONE_BRICKS.defaultBlockState());
        for (int i = 0; i < 16; i++) {
            net.minecraft.world.entity.animal.Chicken chicken =
                    net.minecraft.world.entity.EntityType.CHICKEN.create(level);
            if (chicken == null) {
                return;
            }
            chicken.moveTo(hopper.getX() + 0.5, hopper.getY() + 0.1, hopper.getZ() + 0.5,
                    level.random.nextFloat() * 360.0f, 0.0f);
            chicken.setPersistenceRequired();
            chicken.setAge(0);
            level.addFreshEntity(chicken);
        }
    }

    private static void placeChest(ServerLevel level, BlockPos pos, ItemStack stack) {
        level.setBlockAndUpdate(pos, Blocks.CHEST.defaultBlockState());
        if (level.getBlockEntity(pos) instanceof ChestBlockEntity chest) {
            chest.setItem(0, stack);
            chest.setChanged();
        }
    }

    private static void flatten(ServerLevel level, BlockPos min, BlockPos max, BlockState stone,
            BlockState air) {
        for (int x = min.getX(); x <= max.getX(); x++) {
            for (int z = min.getZ(); z <= max.getZ(); z++) {
                BlockPos ground = new BlockPos(x, min.getY() - 1, z);
                for (int depth = 0; depth <= 7; depth++) {
                    level.setBlockAndUpdate(ground.below(depth), stone);
                }
                for (int dy = 0; dy <= 4; dy++) {
                    level.setBlockAndUpdate(ground.above(dy + 1), air);
                }
            }
        }
    }

    private static BlockPos findBase(ServerLevel level) throws SettlementDataException {
        BlockPos spawn = level.getSharedSpawnPos();
        int x = spawn.getX() + 96;
        int z = spawn.getZ() + 192;
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        BlockPos base = new BlockPos(x, y, z);
        if (!level.isLoaded(base) || !level.isLoaded(base.offset(LENGTH, 0, WIDTH + TANGENT + 8))
                || !level.isLoaded(base.offset(32, 0, WIDTH + TANGENT + 8))) {
            throw new SettlementDataException("network chunks are not loaded");
        }
        return base;
    }

    private static void place(ServerLevel level, BlockPos rail, BlockState track, BlockState stone,
            BlockState air) {
        for (int dy = 1; dy <= 4; dy++) {
            level.setBlockAndUpdate(rail.above(dy), air);
        }
        for (int depth = 0; depth <= 7; depth++) {
            level.setBlockAndUpdate(rail.below(depth), stone);
        }
        level.setBlockAndUpdate(rail, track);
    }

    private static BlockState state(ServerLevel level, String value) {
        try {
            return BlockStateParser.parseForBlock(level.holderLookup(Registries.BLOCK), value, false)
                    .blockState();
        } catch (CommandSyntaxException | RuntimeException e) {
            throw new IllegalStateException("cannot parse " + value, e);
        }
    }

    public static String describe(RailwayService railway) {
        Prepared prepared = last;
        if (prepared == null) {
            return "no network scenario";
        }
        StringBuilder text = new StringBuilder("settlementA=").append(prepared.settlementA())
                .append(" settlementB=").append(prepared.settlementB())
                .append(" settlementC=").append(prepared.settlementC())
                .append(" waypointD=").append(prepared.waypointD())
                .append(" stationA=").append(prepared.stationA())
                .append(" stationB=").append(prepared.stationB())
                .append(" stationC=").append(prepared.stationC())
                .append(" stationD=").append(prepared.stationD())
                .append(" train=").append(prepared.trainId())
                .append(" base=").append(prepared.base().toShortString())
                .append(" mineChest=").append(prepared.mineChest().toShortString());
        if (prepared.trainId() != null && railway != null) {
            railway.adapter().train(prepared.trainId()).ifPresentOrElse(
                    train -> text.append(" live=").append(train),
                    () -> text.append(" live=absent"));
        }
        return text.toString();
    }
}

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
 * Physical P-shaped terminal scenario, Z-mirrored so the assembled train faces into the terminal.
 *
 * <p>Create assembles a train opposite the station marker's target direction. With the stem running
 * north of J1 and the balloon south of it, the successfully assembled train points south ??? straight
 * into the terminal. Every layout coordinate below is the original layout mirrored through the plane
 * {@code z = 0} (J1): {@code z -> -z}, x unchanged, and every direction's z component negated.</p>
 *
 * <pre>
 *   station (0,+16) ?????? stem ?????? J1(0,0) ?????? arms ?????? balloon (south, z&lt;0) ?????? back to J1
 * </pre>
 */
public final class RailwayPTerminalScenarioService {
    private static final int BALLOON_Z = 32;

    private static volatile Prepared last;

    private RailwayPTerminalScenarioService() {
    }

    public record Prepared(UUID settlementId, UUID sourceWaypointId, UUID destinationWaypointId,
            UUID exitWaypointId, UUID approachStationId, UUID loopStationId, UUID exitStationId,
            UUID trainId, UUID segmentId, BlockPos base) {
    }

    public static String prepare(NewFrontiersWorldData data, RailwayService railway,
            MinecraftServer server, long tick) throws SettlementDataException {
        ServerLevel level = server.overworld();
        BlockPos base = findBase(level);
        if (!buildTerminal(level, base, railway.adapter())) {
            throw new SettlementDataException("Create rejected a P-terminal curve");
        }
        last = null;
        String name = "P-Terminal-" + UUID.randomUUID().toString().substring(0, 8);
        NewFrontiers.LOGGER.info("P-TERMINAL SCENARIO: mirrored base={}", base.toShortString());
        railway.scheduler().schedule(10, 100, "railway:p-terminal-stage",
                () -> stage(data, railway, server, level, base, name, tick));
        return "building mirrored P-terminal at " + base.toShortString();
    }

    private static void stage(NewFrontiersWorldData data, RailwayService railway,
            MinecraftServer server, ServerLevel level, BlockPos base, String name, long tick) {
        try {
            BlockPos approachStation = base.offset(1, 0, 16);
            BlockPos loopStation = base.offset(0, 0, -BALLOON_Z - 1);
            SettlementRecord settlement = new SettlementRecord(UUID.randomUUID(), name,
                    "newfrontiers:north_american", "newfrontiers:new_world_union", level.dimension(),
                    approachStation, SettlementStage.TOWN, 20, tick);
            data.add(settlement);
            Waypoint source = new Waypoint(UUID.randomUUID(), "P Terminal Approach",
                    level.dimension(), approachStation, settlement.id(), WaypointCategory.STORAGE,
                    true, tick, tick, "p-terminal");
            Waypoint destination = new Waypoint(UUID.randomUUID(), "P Terminal Loop",
                    level.dimension(), loopStation, settlement.id(), WaypointCategory.PRODUCTION,
                    true, tick, tick, "p-terminal");
            data.addWaypoint(source);
            data.addWaypoint(destination);
            Waypoint exit = new Waypoint(UUID.randomUUID(), "P Terminal Exit",
                    level.dimension(), base.offset(1, 0, 28), settlement.id(),
                    WaypointCategory.PRODUCTION, true, tick, tick, "p-terminal");
            data.addWaypoint(exit);

            List<BlockPos> stem = new ArrayList<>();
            for (int z = 0; z <= 48; z++) {
                stem.add(base.offset(0, 0, z));
            }
            UUID decisionId = UUID.randomUUID();
            data.addRailwayRouteDecision(new RailwayRouteDecision(decisionId, source.id(),
                    destination.id(), level.dimension(), source.position(), destination.position(),
                    List.of(), "", Map.of(), 1, tick, RailwayRouteStatus.APPROVED, "p-terminal"));
            RailwaySegment segment = new RailwaySegment(UUID.randomUUID(), decisionId, source.id(),
                    destination.id(), level.dimension(), RailwaySegmentKind.TRACK,
                    RailwaySegmentStatus.OPERATIONAL, stem, stem.size() - 1, 0, 0, 0, tick, tick,
                    "p-terminal stem");
            data.addRailwaySegment(segment);

            // The approach station keeps the marker that Create accepts for assembly; the mirror makes
            // that train face into the terminal. The loop station uses the marker whose primary side
            // is the eastbound arrival node on the balloon's north straight.
            RailwayRollingStockService.StationBuildResult approachBuilt = railway.rollingStock()
                    .buildStation(settlement.id(), source.id(), approachStation,
                            base.offset(0, 0, 16), base.offset(2, 0, 16),
                            "P Terminal Approach", RailwayStationRole.SOURCE, true, tick);
            RailwayRollingStockService.StationBuildResult loopBuilt = railway.rollingStock()
                    .buildStation(settlement.id(), destination.id(), loopStation,
                            base.offset(0, 0, -BALLOON_Z), base.offset(0, 0, -BALLOON_Z - 2),
                            "P Terminal Loop", RailwayStationRole.DESTINATION, false, tick);
            // The outgoing-leg station sits north of the approach station on the same stem segment.
            // A negative marker makes its primary side the north end, which is where a train coming
            // back up the stem exits the segment.
            RailwayRollingStockService.StationBuildResult exitBuilt = railway.rollingStock()
                    .buildStation(settlement.id(), exit.id(), base.offset(1, 0, 28),
                            base.offset(0, 0, 28), base.offset(2, 0, 28),
                            "P Terminal Exit", RailwayStationRole.DESTINATION, false, tick);

            RailwayRollingStockService.TrainBuildResult train = railway.rollingStock().buildTrain(
                    segment.id(), true, settlement.id(), "newfrontiers:one_way_freight",
                    "P Terminal Train", tick);
            placeChest(level, base.offset(3, 0, 17), 8);
            placeChest(level, base.offset(1, 0, -35), 8);
            last = new Prepared(settlement.id(), source.id(), destination.id(), exit.id(),
                    approachBuilt.association().id(), loopBuilt.association().id(),
                    exitBuilt.association().id(), train.train().trainId(), segment.id(), base);
            UUID trainId = train.train().trainId();
            railway.scheduler().schedule(20, 100, "railway:p-terminal-validate", () -> {
                try {
                    railway.trains().validate(trainId, tick + 20);
                } catch (Exception e) {
                    NewFrontiers.LOGGER.warn("P-TERMINAL SCENARIO: validation failed: {}",
                            e.getMessage());
                }
            });
            NewFrontiers.LOGGER.info(
                    "P-TERMINAL READY: settlement={} sourceWaypoint={} destinationWaypoint={} "
                            + "exitWaypoint={} approachStation={} loopStation={} exitStation={} "
                            + "train={} segment={} base={}",
                    settlement.id(), source.id(), destination.id(), exit.id(),
                    approachBuilt.association().id(), loopBuilt.association().id(),
                    exitBuilt.association().id(), trainId, segment.id(), base.toShortString());
        } catch (Exception e) {
            NewFrontiers.LOGGER.error("P-TERMINAL SCENARIO: failed: {}", e.getMessage());
        }
    }

    /**
     * Builds the mirrored terminal. Every corner is a true quarter circle of radius 8 whose start
     * block is the last block of the preceding straight, matching the validated oval construction
     * pattern. Directions are the original ones with their z component negated.
     */
    private static boolean buildTerminal(ServerLevel level, BlockPos base,
            CreateRailwayAdapter adapter) {
        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockState air = Blocks.AIR.defaultBlockState();
        BlockState x = state(level, "create:track[shape=xo,waterlogged=false]");
        BlockState z = state(level, "create:track[shape=zo,waterlogged=false]");

        // Stem from the approach station south into J1.
        for (int dz = 0; dz <= 48; dz++) {
            place(level, base.offset(0, 0, dz), z, stone, air);
        }
        // Balloon straights, mirrored into negative z.
        for (int dx = 8; dx <= 16; dx++) {
            place(level, base.offset(dx, 0, -8), x, stone, air);
        }
        for (int dz = -24; dz <= -16; dz++) {
            place(level, base.offset(24, 0, dz), z, stone, air);
        }
        for (int dx = -16; dx <= 16; dx++) {
            place(level, base.offset(dx, 0, -BALLOON_Z), x, stone, air);
        }
        for (int dz = -24; dz <= -16; dz++) {
            place(level, base.offset(-24, 0, dz), z, stone, air);
        }
        for (int dx = -16; dx <= -8; dx++) {
            place(level, base.offset(dx, 0, -8), x, stone, air);
        }

        // Turnout arms leave J1 southbound (mirrored from +z).
        boolean east = adapter.placeCurve(level.dimension(), base, base.offset(8, 0, -8),
                new net.minecraft.world.phys.Vec3(0, 0, -1), new net.minecraft.world.phys.Vec3(1, 0, 0));
        boolean west = adapter.placeCurve(level.dimension(), base, base.offset(-8, 0, -8),
                new net.minecraft.world.phys.Vec3(0, 0, -1), new net.minecraft.world.phys.Vec3(-1, 0, 0));
        boolean c2 = adapter.placeCurve(level.dimension(), base.offset(16, 0, -8),
                base.offset(24, 0, -16),
                new net.minecraft.world.phys.Vec3(1, 0, 0), new net.minecraft.world.phys.Vec3(0, 0, -1));
        boolean c4 = adapter.placeCurve(level.dimension(), base.offset(24, 0, -24),
                base.offset(16, 0, -BALLOON_Z),
                new net.minecraft.world.phys.Vec3(0, 0, -1), new net.minecraft.world.phys.Vec3(-1, 0, 0));
        boolean c6 = adapter.placeCurve(level.dimension(), base.offset(-16, 0, -BALLOON_Z),
                base.offset(-24, 0, -24),
                new net.minecraft.world.phys.Vec3(-1, 0, 0), new net.minecraft.world.phys.Vec3(0, 0, 1));
        boolean c8 = adapter.placeCurve(level.dimension(), base.offset(-24, 0, -16),
                base.offset(-16, 0, -8),
                new net.minecraft.world.phys.Vec3(0, 0, 1), new net.minecraft.world.phys.Vec3(1, 0, 0));
        NewFrontiers.LOGGER.info(
                "P-TERMINAL BUILD: mirrored=true east={} west={} c2={} c4={} c6={} c8={} "
                        + "j1Connections={}",
                east, west, c2, c4, c6, c8, adapter.curveConnectionCount(level.dimension(), base));
        return east && west && c2 && c4 && c6 && c8;
    }

    private static void placeChest(ServerLevel level, BlockPos pos, int count) {
        level.setBlockAndUpdate(pos, Blocks.CHEST.defaultBlockState());
        if (level.getBlockEntity(pos) instanceof ChestBlockEntity chest) {
            chest.setItem(0, new ItemStack(Items.STONE, count));
            chest.setChanged();
        }
    }

    private static BlockPos findBase(ServerLevel level) throws SettlementDataException {
        BlockPos spawn = level.getSharedSpawnPos();
        int x = spawn.getX() + 16;
        int z = spawn.getZ() + 96;
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        BlockPos base = new BlockPos(x, y, z);
        if (!level.isLoaded(base) || !level.isLoaded(base.offset(24, 0, -BALLOON_Z - 2))
                || !level.isLoaded(base.offset(0, 0, 48))) {
            throw new SettlementDataException("P-terminal chunks are not loaded");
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
            return "no P-terminal scenario";
        }
        StringBuilder text = new StringBuilder();
        text.append("settlement=").append(prepared.settlementId())
                .append(" sourceWaypoint=").append(prepared.sourceWaypointId())
                .append(" destinationWaypoint=").append(prepared.destinationWaypointId())
                .append(" exitWaypoint=").append(prepared.exitWaypointId())
                .append(" approachStation=").append(prepared.approachStationId())
                .append(" loopStation=").append(prepared.loopStationId())
                .append(" train=").append(prepared.trainId())
                .append(" segment=").append(prepared.segmentId())
                .append(" base=").append(prepared.base().toShortString());
        if (prepared.trainId() != null && railway != null) {
            railway.adapter().train(prepared.trainId()).ifPresentOrElse(
                    train -> text.append(" live=").append(train),
                    () -> text.append(" live=absent"));
        }
        return text.toString();
    }
}




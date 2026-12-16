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
 * Physical S-curve scenario.
 *
 * <p>Two opposite quarter-circle Bezier curves with a real straight between them: the heading is
 * preserved, the line shifts laterally, and both joints stay tangent-continuous. The assembly station
 * uses the marker Create accepts for assembly (the negative track end), so the train leaves westwards
 * into the S curve and arrives at the destination station from the west, matching that station's
 * primary side.</p>
 *
 * <pre>
 *   A (x=24) ====== (0,0) --left--> (-8,-8) ==north 24 blocks==> (-8,-32) --right--> (-16,-40) ====== B (x=-32)
 * </pre>
 */
public final class RailwaySCurveScenarioService {
    /** Entry straight length east of the first arc. */
    public static final int ENTRY = 40;
    /** Length of the real straight between the two arcs: long enough to separate them clearly. */
    public static final int MIDDLE = 24;
    /** Exit straight length west of the second arc. */
    public static final int EXIT = 24;
    /** Source station x offset on the entry straight. */
    private static final int SOURCE_X = 24;
    /** Destination station x offset on the exit straight. */
    private static final int DESTINATION_X = -32;

    private static volatile Prepared last;

    private RailwaySCurveScenarioService() {
    }

    public record Prepared(UUID settlementId, UUID sourceWaypointId, UUID destinationWaypointId,
            UUID sourceStationId, UUID destinationStationId, UUID trainId, UUID segmentId,
            BlockPos base) {
    }

    public static String prepare(NewFrontiersWorldData data, RailwayService railway,
            MinecraftServer server, long tick) throws SettlementDataException {
        ServerLevel level = server.overworld();
        BlockPos base = findBase(level);
        List<BlockPos> curve = build(level, base, railway.adapter());
        if (curve.isEmpty()) {
            throw new SettlementDataException("Create rejected an S-curve arc");
        }
        last = null;
        String name = "SCurve-" + UUID.randomUUID().toString().substring(0, 8);
        NewFrontiers.LOGGER.info("S-CURVE SCENARIO: line at {}", base.toShortString());
        railway.scheduler().schedule(10, 100, "railway:scurve-stage",
                () -> stage(data, railway, level, base, name, tick));
        return "building S-curve line at " + base.toShortString();
    }

    private static void stage(NewFrontiersWorldData data, RailwayService railway, ServerLevel level,
            BlockPos base, String name, long tick) {
        try {
            BlockPos sourceStation = base.offset(SOURCE_X, 0, 1);
            BlockPos destinationStation = base.offset(DESTINATION_X, 0, -16 - MIDDLE + 1);
            SettlementRecord settlement = new SettlementRecord(UUID.randomUUID(), name,
                    "newfrontiers:north_american", "newfrontiers:new_world_union", level.dimension(),
                    sourceStation, SettlementStage.TOWN, 20, tick);
            data.add(settlement);
            Waypoint source = new Waypoint(UUID.randomUUID(), "S Source", level.dimension(),
                    sourceStation, settlement.id(), WaypointCategory.STORAGE, true, tick, tick, "s-curve");
            Waypoint destination = new Waypoint(UUID.randomUUID(), "S Destination",
                    level.dimension(), destinationStation, settlement.id(),
                    WaypointCategory.PRODUCTION, true, tick, tick, "s-curve");
            data.addWaypoint(source);
            data.addWaypoint(destination);
            List<BlockPos> assembly = new ArrayList<>();
            for (int x = 0; x <= ENTRY; x++) {
                assembly.add(base.offset(x, 0, 0));
            }
            UUID decisionId = UUID.randomUUID();
            data.addRailwayRouteDecision(new RailwayRouteDecision(decisionId, source.id(),
                    destination.id(), level.dimension(), source.position(), destination.position(),
                    List.of(), "", Map.of(), 1, tick, RailwayRouteStatus.APPROVED, "s-curve"));
            RailwaySegment segment = new RailwaySegment(UUID.randomUUID(), decisionId, source.id(),
                    destination.id(), level.dimension(), RailwaySegmentKind.TRACK,
                    RailwaySegmentStatus.OPERATIONAL, assembly, assembly.size() - 1, 0, 0, 0, tick,
                    tick, "s-curve assembly straight");
            data.addRailwaySegment(segment);
            RailwayRollingStockService.StationBuildResult sourceBuilt = railway.rollingStock()
                    .buildStation(settlement.id(), source.id(), sourceStation,
                            base.offset(SOURCE_X, 0, 0), base.offset(SOURCE_X, 0, 2), "S Source",
                            RailwayStationRole.SOURCE, true, tick);
            RailwayRollingStockService.StationBuildResult destinationBuilt = railway.rollingStock()
                    .buildStation(settlement.id(), destination.id(), destinationStation,
                            base.offset(DESTINATION_X, 0, -16 - MIDDLE),
                            base.offset(DESTINATION_X, 0, -16 - MIDDLE + 2),
                            "S Destination", RailwayStationRole.DESTINATION, true, tick);
            RailwayRollingStockService.TrainBuildResult train = railway.rollingStock().buildTrain(
                    segment.id(), true, settlement.id(), "newfrontiers:light_freight", "S Train", tick);
            placeChest(level, base.offset(SOURCE_X, 0, 3), 6);
            last = new Prepared(settlement.id(), source.id(), destination.id(),
                    sourceBuilt.association().id(), destinationBuilt.association().id(),
                    train.train().trainId(), segment.id(), base);
            UUID trainId = train.train().trainId();
            railway.scheduler().schedule(20, 100, "railway:scurve-validate", () -> {
                try {
                    railway.trains().validate(trainId, tick + 20);
                } catch (Exception e) {
                    NewFrontiers.LOGGER.warn("S-CURVE SCENARIO: validation failed: {}", e.getMessage());
                }
            });
            NewFrontiers.LOGGER.info(
                    "S-CURVE SCENARIO READY: settlement={} sourceWaypoint={} destinationWaypoint={} "
                            + "sourceStation={} destinationStation={} train={} segment={} base={}",
                    settlement.id(), source.id(), destination.id(), sourceBuilt.association().id(),
                    destinationBuilt.association().id(), trainId, segment.id(),
                    base.toShortString());
        } catch (Exception e) {
            NewFrontiers.LOGGER.error("S-CURVE SCENARIO: failed: {}", e.getMessage());
        }
    }

    /**
     * Builds entry straight, left arc, middle straight, right arc and exit straight, travelling west.
     * Returns the curve joint positions when both arcs were accepted.
     */
    private static List<BlockPos> build(ServerLevel level, BlockPos base,
            CreateRailwayAdapter adapter) {
        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockState air = Blocks.AIR.defaultBlockState();
        BlockState x = state(level, "create:track[shape=xo,waterlogged=false]");
        BlockState z = state(level, "create:track[shape=zo,waterlogged=false]");
        flatten(level, base.offset(-EXIT - 2 * MIDDLE - 2, 0, -16 - MIDDLE - 2),
                base.offset(ENTRY + 2, 0, 2), stone, air);
        for (int xPos = 0; xPos <= ENTRY; xPos++) {
            place(level, base.offset(xPos, 0, 0), x, stone, air);
        }
        for (int zPos = -8; zPos >= -8 - MIDDLE; zPos--) {
            place(level, base.offset(-8, 0, zPos), z, stone, air);
        }
        for (int xPos = -16; xPos >= -16 - EXIT; xPos--) {
            place(level, base.offset(xPos, 0, -16 - MIDDLE), x, stone, air);
        }
        boolean first = adapter.placeCurve(level.dimension(), base,
                base.offset(-8, 0, -8),
                new net.minecraft.world.phys.Vec3(-1, 0, 0), new net.minecraft.world.phys.Vec3(0, 0, -1));
        boolean second = adapter.placeCurve(level.dimension(),
                base.offset(-8, 0, -8 - MIDDLE), base.offset(-16, 0, -16 - MIDDLE),
                new net.minecraft.world.phys.Vec3(0, 0, -1), new net.minecraft.world.phys.Vec3(-1, 0, 0));
        NewFrontiers.LOGGER.info(
                "S-CURVE BUILD: firstArc={} secondArc={} joints=[{} -> {} -> {} -> {}]",
                first, second, base.offset(0, 0, 0).toShortString(),
                base.offset(-8, 0, -8).toShortString(),
                base.offset(-8, 0, -8 - MIDDLE).toShortString(),
                base.offset(-16, 0, -16 - MIDDLE).toShortString());
        if (!first || !second) {
            return List.of();
        }
        return List.of(base.offset(0, 0, 0), base.offset(-8, 0, -8),
                base.offset(-8, 0, -8 - MIDDLE), base.offset(-16, 0, -16 - MIDDLE));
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
        int z = spawn.getZ() + 160;
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        BlockPos base = new BlockPos(x, y, z);
        if (!level.isLoaded(base) || !level.isLoaded(base.offset(ENTRY, 0, 2))
                || !level.isLoaded(base.offset(-EXIT - 2 * MIDDLE, 0, -16 - MIDDLE))) {
            throw new SettlementDataException("S-curve chunks are not loaded");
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
            return "no S-curve scenario";
        }
        StringBuilder text = new StringBuilder("sourceWaypoint=")
                .append(prepared.sourceWaypointId()).append(" destinationWaypoint=")
                .append(prepared.destinationWaypointId()).append(" sourceStation=")
                .append(prepared.sourceStationId()).append(" destinationStation=")
                .append(prepared.destinationStationId()).append(" train=")
                .append(prepared.trainId()).append(" base=").append(prepared.base().toShortString());
        if (prepared.trainId() != null && railway != null) {
            railway.adapter().train(prepared.trainId()).ifPresentOrElse(
                    train -> text.append(" live=").append(train),
                    () -> text.append(" live=absent"));
        }
        return text.toString();
    }
}

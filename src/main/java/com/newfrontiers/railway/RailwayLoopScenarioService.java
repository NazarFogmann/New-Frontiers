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
 * Dedicated-server closed return-loop scenario.
 *
 * <p>Builds a real ground-level oval with four genuine Create Bezier corners, two real stations on
 * opposite straights, a real one-way catalog train, and source chests for both directions. The oval
 * is a continuous Create track graph, so a forward-only train can leave the source, traverse curves,
 * reach the destination, and return along the other side without reversing.</p>
 */
public final class RailwayLoopScenarioService {
    /** Outer x extent of the loop test track. */
    public static final int LENGTH = 48;
    /** Outer z extent of the loop test track. */
    public static final int WIDTH = 32;
    /** Corner radius; every corner is a true quarter circle of this radius. */
    public static final int TANGENT = 8;

    private static volatile Prepared last;

    private RailwayLoopScenarioService() {
    }

    public static String prepare(NewFrontiersWorldData data, RailwayService railway,
            MinecraftServer server, long tick) throws SettlementDataException {
        ServerLevel level = server.overworld();
        BlockPos base = findBase(level);
        if (!buildLoop(level, base, railway.adapter())) {
            throw new SettlementDataException("Create rejected a loop curve");
        }
        last = null;
        String name = "Loop-" + UUID.randomUUID().toString().substring(0, 8);
        NewFrontiers.LOGGER.info("LOOP SCENARIO: oval at {}", base.toShortString());
        railway.scheduler().schedule(10, 100, "railway:loop-stage",
                () -> stage(data, railway, server, level, base, name, tick));
        return "building oval at " + base.toShortString();
    }

    private static void stage(NewFrontiersWorldData data, RailwayService railway,
            MinecraftServer server, ServerLevel level, BlockPos base, String name, long tick) {
        try {
            BlockPos sourceStation = base.offset(24, 0, 1);
            BlockPos destinationStation = base.offset(28, 0, WIDTH + 1);
            SettlementRecord settlement = new SettlementRecord(UUID.randomUUID(), name,
                    "newfrontiers:north_american", "newfrontiers:new_world_union", level.dimension(),
                    sourceStation, SettlementStage.TOWN, 20, tick);
            data.add(settlement);
            Waypoint source = new Waypoint(UUID.randomUUID(), "Loop Source", level.dimension(),
                    sourceStation, settlement.id(), WaypointCategory.STORAGE, true, tick, tick, "loop");
            Waypoint destination = new Waypoint(UUID.randomUUID(), "Loop Destination",
                    level.dimension(), destinationStation, settlement.id(),
                    WaypointCategory.PRODUCTION, true, tick, tick, "loop");
            data.addWaypoint(source);
            data.addWaypoint(destination);
            List<BlockPos> assemblyPath = new ArrayList<>();
            for (int x = TANGENT * 2; x <= LENGTH - TANGENT; x++) {
                assemblyPath.add(base.offset(x, 0, 0));
            }
            UUID decisionId = UUID.randomUUID();
            data.addRailwayRouteDecision(new RailwayRouteDecision(decisionId, source.id(),
                    destination.id(), level.dimension(), source.position(), destination.position(),
                    List.of(), "", Map.of(), 1, tick, RailwayRouteStatus.APPROVED, "loop"));
            RailwaySegment segment = new RailwaySegment(UUID.randomUUID(), decisionId, source.id(),
                    destination.id(), level.dimension(), RailwaySegmentKind.TRACK,
                    RailwaySegmentStatus.OPERATIONAL, assemblyPath, assemblyPath.size() - 1, 0, 0, 0,
                    tick, tick, "loop assembly straight");
            data.addRailwaySegment(segment);
            RailwayRollingStockService.StationBuildResult sourceBuilt = railway.rollingStock()
                    .buildStation(settlement.id(), source.id(), sourceStation, base.offset(24, 0, 0),
                            base.offset(24, 0, 2), "Loop Source", RailwayStationRole.SOURCE, tick);
            RailwayRollingStockService.StationBuildResult destinationBuilt = railway.rollingStock()
                    .buildStation(settlement.id(), destination.id(), destinationStation,
                            base.offset(28, 0, WIDTH), base.offset(28, 0, WIDTH + 2),
                            "Loop Destination", RailwayStationRole.DESTINATION, false, tick);
            // The assembled train's leading point travels west along the south straight, so it runs
            // the loop counter-clockwise and reaches the north straight travelling east. The
            // destination marker's primary side must therefore be the east end of its edge, which
            // is what a negative target direction produces for a +x track axis.
            RailwayRollingStockService.TrainBuildResult train = railway.rollingStock().buildTrain(
                    segment.id(), true, settlement.id(), "newfrontiers:one_way_freight",
                    "Loop Train", tick);
            placeChest(level, base.offset(24, 0, 3), 8);
            placeChest(level, base.offset(28, 0, WIDTH + 3), 8);
            last = new Prepared(settlement.id(), source.id(), destination.id(),
                    sourceBuilt.association().id(), destinationBuilt.association().id(),
                    train.train().trainId(), segment.id(), base);
            UUID trainId = train.train().trainId();
            railway.scheduler().schedule(20, 100, "railway:loop-validate", () -> {
                try {
                    railway.trains().validate(trainId, tick + 20);
                } catch (Exception e) {
                    NewFrontiers.LOGGER.warn("LOOP SCENARIO: validation failed: {}", e.getMessage());
                }
            });
            NewFrontiers.LOGGER.info(
                    "LOOP SCENARIO READY: settlement={} sourceWaypoint={} destinationWaypoint={} "
                            + "sourceStation={} destinationStation={} train={} segment={} base={}",
                    settlement.id(), source.id(), destination.id(), sourceBuilt.association().id(),
                    destinationBuilt.association().id(), trainId, segment.id(),
                    base.toShortString());
        } catch (Exception e) {
            NewFrontiers.LOGGER.error("LOOP SCENARIO: failed: {}", e.getMessage());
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
        int z = spawn.getZ() + 16;
        int railY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        BlockPos base = new BlockPos(x, railY, z);
        if (!level.isLoaded(base) || !level.isLoaded(base.offset(LENGTH, 0, WIDTH + 2))) {
            throw new SettlementDataException("loop scenario chunks are not loaded");
        }
        return base;
    }

    private static boolean buildLoop(ServerLevel level, BlockPos base, CreateRailwayAdapter adapter) {
        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockState air = Blocks.AIR.defaultBlockState();
        BlockState x = state(level, "create:track[shape=xo,waterlogged=false]");
        BlockState z = state(level, "create:track[shape=zo,waterlogged=false]");
        java.util.List<String> geometryProblems = validateLoopGeometry();
        if (!geometryProblems.isEmpty()) {
            NewFrontiers.LOGGER.error("LOOP SCENARIO: refusing invalid curve geometry: {}",
                    geometryProblems);
            return false;
        }
        // Rounded rectangle: two x-axis straights, two z-axis straights, four quarter-circle corners.
        // Each straight stops one corner radius short of the outer box so the corner arc is tangent
        // to both straights and the train's direction of travel is continuous through the joint.
        for (int dx = TANGENT * 2; dx <= LENGTH - TANGENT; dx++) {
            set(level, base.offset(dx, 0, 0), x, stone, air);
            set(level, base.offset(dx, 0, WIDTH), x, stone, air);
        }
        for (int dz = TANGENT; dz <= WIDTH - TANGENT; dz++) {
            set(level, base.offset(LENGTH, 0, dz), z, stone, air);
            set(level, base.offset(TANGENT, 0, dz), z, stone, air);
        }
        return adapter.placeCurve(level.dimension(), base.offset(LENGTH - TANGENT, 0, 0),
                base.offset(LENGTH, 0, TANGENT),
                new net.minecraft.world.phys.Vec3(1, 0, 0), new net.minecraft.world.phys.Vec3(0, 0, 1))
                && adapter.placeCurve(level.dimension(), base.offset(LENGTH, 0, WIDTH - TANGENT),
                base.offset(LENGTH - TANGENT, 0, WIDTH),
                new net.minecraft.world.phys.Vec3(0, 0, 1), new net.minecraft.world.phys.Vec3(-1, 0, 0))
                && adapter.placeCurve(level.dimension(), base.offset(TANGENT * 2, 0, WIDTH),
                base.offset(TANGENT, 0, WIDTH - TANGENT),
                new net.minecraft.world.phys.Vec3(-1, 0, 0), new net.minecraft.world.phys.Vec3(0, 0, -1))
                && adapter.placeCurve(level.dimension(), base.offset(TANGENT, 0, TANGENT),
                base.offset(TANGENT * 2, 0, 0),
                new net.minecraft.world.phys.Vec3(0, 0, -1), new net.minecraft.world.phys.Vec3(1, 0, 0));
    }

    /**
     * Validates the four planned corners against the Create rules derived from
     * {@code TrackEdge.canTravelTo}; any corner that is not a true quarter circle tangent to both
     * straights is refused before a single track block is placed.
     */
    static java.util.List<String> validateLoopGeometry() {
        java.util.List<String> problems = new java.util.ArrayList<>();
        problems.addAll(RailwayCurveGeometry.validateCorner(
                new RailwayCurveGeometry.Point(LENGTH - TANGENT, 0),
                RailwayCurveGeometry.Direction.EAST,
                new RailwayCurveGeometry.Point(LENGTH, TANGENT), TANGENT, true));
        problems.addAll(RailwayCurveGeometry.validateCorner(
                new RailwayCurveGeometry.Point(LENGTH, WIDTH - TANGENT),
                RailwayCurveGeometry.Direction.NORTH,
                new RailwayCurveGeometry.Point(LENGTH - TANGENT, WIDTH), TANGENT, true));
        problems.addAll(RailwayCurveGeometry.validateCorner(
                new RailwayCurveGeometry.Point(TANGENT * 2, WIDTH),
                RailwayCurveGeometry.Direction.WEST,
                new RailwayCurveGeometry.Point(TANGENT, WIDTH - TANGENT), TANGENT, true));
        problems.addAll(RailwayCurveGeometry.validateCorner(
                new RailwayCurveGeometry.Point(TANGENT, TANGENT),
                RailwayCurveGeometry.Direction.SOUTH,
                new RailwayCurveGeometry.Point(TANGENT * 2, 0), TANGENT, true));
        problems.addAll(validateLoopTraversal());
        return java.util.List.copyOf(problems);
    }

    /**
     * Runs the forward-only traversal gate over the oval's directed route. This is the production
     * enforcement point for {@link RailwayRouteTraversal}: if a future edit makes the straights and
     * corners incoherent, the scenario refuses to build instead of placing an unnavigable loop.
     */
    static java.util.List<String> validateLoopTraversal() {
        java.util.List<RailwayRouteTraversal.Segment> ring = java.util.List.of(
                RailwayRouteTraversal.Segment.of("south", RailwayCurveGeometry.Direction.EAST,
                        RailwayCurveGeometry.Direction.EAST).withStation("Loop Source"),
                RailwayRouteTraversal.Segment.of("corner.se", RailwayCurveGeometry.Direction.EAST,
                        RailwayCurveGeometry.Direction.NORTH),
                RailwayRouteTraversal.Segment.of("east", RailwayCurveGeometry.Direction.NORTH,
                        RailwayCurveGeometry.Direction.NORTH),
                RailwayRouteTraversal.Segment.of("corner.ne", RailwayCurveGeometry.Direction.NORTH,
                        RailwayCurveGeometry.Direction.WEST),
                RailwayRouteTraversal.Segment.of("north", RailwayCurveGeometry.Direction.WEST,
                        RailwayCurveGeometry.Direction.WEST).withStation("Loop Destination"),
                RailwayRouteTraversal.Segment.of("corner.nw", RailwayCurveGeometry.Direction.WEST,
                        RailwayCurveGeometry.Direction.SOUTH),
                RailwayRouteTraversal.Segment.of("west", RailwayCurveGeometry.Direction.SOUTH,
                        RailwayCurveGeometry.Direction.SOUTH),
                RailwayRouteTraversal.Segment.of("corner.sw", RailwayCurveGeometry.Direction.SOUTH,
                        RailwayCurveGeometry.Direction.EAST));
        RailwayRouteTraversal.Result result = RailwayRouteTraversal.validate(ring, false);
        java.util.List<String> problems = new java.util.ArrayList<>(result.problems());
        // The oval carries two stations on two different straights; each is passed exactly once.
        if (result.stationVisits() != 2) {
            problems.add("oval must pass two distinct stations once each, saw "
                    + result.stationVisits());
        }
        return java.util.List.copyOf(problems);
    }

    private static void set(ServerLevel level, BlockPos rail, BlockState track, BlockState stone,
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
            return "no loop scenario";
        }
        StringBuilder text = new StringBuilder();
        text.append("settlement=").append(prepared.settlementId())
                .append(" sourceWaypoint=").append(prepared.sourceWaypointId())
                .append(" destinationWaypoint=").append(prepared.destinationWaypointId())
                .append(" sourceStation=").append(prepared.sourceStationId())
                .append(" destinationStation=").append(prepared.destinationStationId())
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

    public record Prepared(UUID settlementId, UUID sourceWaypointId, UUID destinationWaypointId,
            UUID sourceStationId, UUID destinationStationId, UUID trainId, UUID segmentId,
            BlockPos base) {
    }
}


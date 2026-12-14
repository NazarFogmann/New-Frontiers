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
    public static final int LENGTH = 48;
    public static final int WIDTH = 16;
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
            BlockPos sourceStation = base.offset(8, 0, 1);
            BlockPos destinationStation = base.offset(24, 0, WIDTH + TANGENT + 1);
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
            for (int x = 8; x <= LENGTH; x++) {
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
                    .buildStation(settlement.id(), source.id(), sourceStation, base.offset(8, 0, 0),
                            base.offset(8, 0, 2), "Loop Source", RailwayStationRole.SOURCE, tick);
            RailwayRollingStockService.StationBuildResult destinationBuilt = railway.rollingStock()
                    .buildStation(settlement.id(), destination.id(), destinationStation,
                            base.offset(24, 0, WIDTH + TANGENT), base.offset(24, 0, WIDTH + TANGENT + 2),
                            "Loop Destination", RailwayStationRole.DESTINATION, true, tick);
            // North-side station: trains approach from the east, so the station faces east.
            RailwayRollingStockService.TrainBuildResult train = railway.rollingStock().buildTrain(
                    segment.id(), true, settlement.id(), "newfrontiers:one_way_freight",
                    "Loop Train", tick);
            placeChest(level, base.offset(8, 0, -1), 8);
            placeChest(level, base.offset(26, 0, WIDTH + TANGENT + 2), 8);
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
        if (!level.isLoaded(base) || !level.isLoaded(base.offset(LENGTH, 0, WIDTH + TANGENT + 2))) {
            throw new SettlementDataException("loop scenario chunks are not loaded");
        }
        return base;
    }

    private static boolean buildLoop(ServerLevel level, BlockPos base, CreateRailwayAdapter adapter) {
        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockState air = Blocks.AIR.defaultBlockState();
        BlockState x = state(level, "create:track[shape=xo,waterlogged=false]");
        BlockState z = state(level, "create:track[shape=zo,waterlogged=false]");
        for (int dx = 0; dx <= LENGTH; dx++) {
            set(level, base.offset(dx, 0, 0), x, stone, air);
        }
        for (int dx = TANGENT * 2; dx <= LENGTH - TANGENT * 2; dx++) {
            set(level, base.offset(dx, 0, WIDTH + TANGENT), x, stone, air);
        }
        for (int dz = TANGENT; dz <= WIDTH; dz++) {
            set(level, base.offset(LENGTH - TANGENT, 0, dz), z, stone, air);
            set(level, base.offset(TANGENT, 0, dz), z, stone, air);
        }
        return adapter.placeCurve(level.dimension(), base.offset(LENGTH, 0, 0),
                base.offset(LENGTH - TANGENT, 0, TANGENT),
                new net.minecraft.world.phys.Vec3(-1, 0, 0), new net.minecraft.world.phys.Vec3(0, 0, -1))
                && adapter.placeCurve(level.dimension(), base.offset(LENGTH - TANGENT, 0, WIDTH),
                base.offset(LENGTH - TANGENT * 2, 0, WIDTH + TANGENT),
                new net.minecraft.world.phys.Vec3(0, 0, -1), new net.minecraft.world.phys.Vec3(1, 0, 0))
                && adapter.placeCurve(level.dimension(), base.offset(TANGENT * 2, 0, WIDTH + TANGENT),
                base.offset(TANGENT, 0, WIDTH),
                new net.minecraft.world.phys.Vec3(1, 0, 0), new net.minecraft.world.phys.Vec3(0, 0, 1))
                && adapter.placeCurve(level.dimension(), base.offset(TANGENT, 0, TANGENT),
                base.offset(0, 0, 0),
                new net.minecraft.world.phys.Vec3(0, 0, 1), new net.minecraft.world.phys.Vec3(-1, 0, 0));
    }

    private static void set(ServerLevel level, BlockPos rail, BlockState track, BlockState stone,
            BlockState air) {
        for (int dy = 1; dy <= 4; dy++) {
            level.setBlockAndUpdate(rail.above(dy), air);
        }
        level.setBlockAndUpdate(rail.below(), stone);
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

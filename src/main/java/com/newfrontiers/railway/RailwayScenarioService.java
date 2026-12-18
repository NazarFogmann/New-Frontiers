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
 * Dedicated-server railway scenario preparation.
 *
 * <p>Builds a real ground-level line in the current world, two real Create stations with package
 * ports, a real assembled catalog train, and a source chest. It deliberately uses the production
 * station/rolling-stock services, not synthetic trains. The operator then drives the normal Phase 6/8
 * logistics, cargo, dispatch and delivery commands.</p>
 */
public final class RailwayScenarioService {
    public static final int LENGTH = 80;

    private static volatile Prepared last;

    private RailwayScenarioService() {
    }

    public static String prepare(NewFrontiersWorldData data, RailwayService railway,
            MinecraftServer server, long tick) throws SettlementDataException {
        if (data == null || railway == null || server == null) {
            throw new SettlementDataException("scenario dependencies are required");
        }
        ServerLevel level = server.overworld();
        BlockPos base = findBase(level);
        buildLine(level, base);
        last = null;
        String name = "Scenario-" + UUID.randomUUID().toString().substring(0, 8);
        NewFrontiers.LOGGER.info("RAILWAY SCENARIO: building ground-level line at {}",
                base.toShortString());
        railway.scheduler().schedule(10, 100, "railway:scenario-source",
                () -> stageSource(data, railway, server, level, base, name, tick));
        return "building ground-level line at " + base.toShortString();
    }

    private static void stageSource(NewFrontiersWorldData data, RailwayService railway,
            MinecraftServer server, ServerLevel level, BlockPos base, String name, long tick) {
        try {
            SettlementRecord settlement = new SettlementRecord(UUID.randomUUID(), name,
                    "newfrontiers:north_american", "newfrontiers:new_world_union", level.dimension(),
                    base.offset(0, 0, 1), SettlementStage.TOWN, 20, tick);
            data.add(settlement);
            Waypoint source = new Waypoint(UUID.randomUUID(), "Scenario Source", level.dimension(),
                    base.offset(0, 0, 1), settlement.id(),
                    WaypointCategory.STORAGE, true, tick, tick, "scenario");
            Waypoint destination = new Waypoint(UUID.randomUUID(), "Scenario Destination",
                    level.dimension(), base.offset(LENGTH - 1, 0, 1), settlement.id(),
                    WaypointCategory.PRODUCTION, true, tick, tick, "scenario");
            data.addWaypoint(source);
            data.addWaypoint(destination);
            List<BlockPos> path = new ArrayList<>(LENGTH);
            for (int offset = 0; offset < LENGTH; offset++) {
                path.add(base.offset(offset, 0, 0));
            }
            UUID decisionId = UUID.randomUUID();
            data.addRailwayRouteDecision(new RailwayRouteDecision(decisionId, source.id(),
                    destination.id(), level.dimension(), source.position(), destination.position(),
                    List.of(), "", Map.of(), 1, tick, RailwayRouteStatus.APPROVED, "scenario"));
            RailwaySegment segment = new RailwaySegment(UUID.randomUUID(), decisionId, source.id(),
                    destination.id(), level.dimension(), RailwaySegmentKind.TRACK,
                    RailwaySegmentStatus.OPERATIONAL, path, path.size() - 1, 0, 0, 0, tick, tick,
                    "scenario");
            data.addRailwaySegment(segment);
            RailwayRollingStockService.StationBuildResult sourceStation = railway.rollingStock()
                    .buildStation(settlement.id(), source.id(), base.offset(0, 0, 1), base,
                            base.offset(0, 0, 2), "Scenario Source", RailwayStationRole.SOURCE, tick);
            last = new Prepared(settlement.id(), source.id(), destination.id(),
                    sourceStation.association().id(), null, null, segment.id(),
                    base.offset(0, 0, -1), base);
            NewFrontiers.LOGGER.info("RAILWAY SCENARIO: source station {} waypoint={} segment={}",
                    sourceStation.association().id(), source.id(), segment.id());
            railway.scheduler().schedule(10, 100, "railway:scenario-destination",
                    () -> stageDestination(data, railway, level, segment, sourceStation, name, tick));
        } catch (Exception e) {
            fail("source stage failed: " + e.getMessage());
        }
    }

    private static void stageDestination(NewFrontiersWorldData data, RailwayService railway,
            ServerLevel level, RailwaySegment segment, RailwayRollingStockService.StationBuildResult source,
            String name, long tick) {
        try {
            Prepared current = last;
            if (current == null) {
                fail("source stage was not persisted");
                return;
            }
            BlockPos base = current.base();
            RailwayRollingStockService.StationBuildResult destination = railway.rollingStock()
                    .buildStation(current.settlementId(), current.destinationWaypointId(),
                            base.offset(LENGTH - 1, 0, 1), base.offset(LENGTH - 1, 0, 0),
                            base.offset(LENGTH - 1, 0, 2), "Scenario Destination",
                            RailwayStationRole.DESTINATION, tick);
            last = current.withDestination(destination.association().id());
            NewFrontiers.LOGGER.info("RAILWAY SCENARIO: destination station {}",
                    destination.association().id());
            railway.scheduler().schedule(10, 100, "railway:scenario-train",
                    () -> stageTrain(data, railway, level, segment, current.withDestination(
                            destination.association().id()), tick));
        } catch (Exception e) {
            fail("destination stage failed: " + e.getMessage());
        }
    }

    private static void stageTrain(NewFrontiersWorldData data, RailwayService railway,
            ServerLevel level, RailwaySegment segment, Prepared current, long tick) {
        try {
            RailwayRollingStockService.TrainBuildResult train = railway.rollingStock().buildTrain(
                    segment.id(), true, current.settlementId(), "newfrontiers:light_freight",
                    "Scenario Train", tick);
            BlockPos chestPos = current.chest();
            level.setBlockAndUpdate(chestPos, Blocks.CHEST.defaultBlockState());
            if (level.getBlockEntity(chestPos) instanceof ChestBlockEntity chest) {
                chest.setItem(0, new ItemStack(Items.STONE, 8));
                chest.setChanged();
            }
            last = current.withTrain(train.train().trainId());
            UUID trainId = train.train().trainId();
            railway.scheduler().schedule(20, 100, "railway:scenario-validate-train", () -> {
                try {
                    railway.trains().validate(trainId, tick + 20);
                    NewFrontiers.LOGGER.info("RAILWAY SCENARIO: train {} validated",
                            trainId);
                } catch (Exception e) {
                    NewFrontiers.LOGGER.warn("RAILWAY SCENARIO: train validation failed: {}",
                            e.getMessage());
                }
            });
            NewFrontiers.LOGGER.info(
                    "RAILWAY SCENARIO READY: settlement={} sourceWaypoint={} destinationWaypoint={} "
                            + "sourceStation={} destinationStation={} train={} segment={} chest={} base={}",
                    current.settlementId(), current.sourceWaypointId(), current.destinationWaypointId(),
                    current.sourceStationId(), current.destinationStationId(),
                    train.train().trainId(), segment.id(), chestPos.toShortString(),
                    current.base().toShortString());
        } catch (Exception e) {
            fail("train stage failed: " + e.getMessage());
        }
    }

    private static void fail(String message) {
        NewFrontiers.LOGGER.error("RAILWAY SCENARIO: {}", message);
    }

    public static String trackReport(RailwayService railway, ServerLevel level, BlockPos base) {
        if (base == null || railway == null) {
            return "no prepared scenario";
        }
        StringBuilder report = new StringBuilder();
        int missing = 0;
        int unconnected = 0;
        for (int offset = 0; offset < LENGTH; offset++) {
            BlockPos pos = base.offset(offset, 0, 0);
            String block = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(
                    level.getBlockState(pos).getBlock()).toString();
            boolean graph = railway.adapter().trackGraphAt(level.dimension(), pos);
            if (!block.equals("create:track")) {
                missing++;
                if (missing <= 5) {
                    report.append(" missing@").append(offset).append('=').append(block);
                }
            } else if (!graph) {
                unconnected++;
                if (unconnected <= 5) {
                    report.append(" nogaph@").append(offset);
                }
            }
        }
        return "trackCheck length=" + LENGTH + " missing=" + missing + " unconnected="
                + unconnected + report;
    }

    public static String nodeReport(RailwayService railway, ServerLevel level, BlockPos center) {
        if (center == null || railway == null) {
            return "no prepared scenario";
        }
        List<BlockPos> nodes = railway.adapter().trackGraphNodes(level.dimension(),
                center, 200);
        nodes.sort(java.util.Comparator.comparingInt((BlockPos pos) -> pos.getX())
                .thenComparingInt(BlockPos::getZ));
        return "graphNodes=" + nodes.size() + " " + nodes;
    }

    public static String describe(RailwayService railway) {        Prepared prepared = last;
        if (prepared == null) {
            return "no prepared scenario";
        }
        StringBuilder builder = new StringBuilder();
        builder.append("settlement=").append(prepared.settlementId())
                .append(" sourceWaypoint=").append(prepared.sourceWaypointId())
                .append(" destinationWaypoint=").append(prepared.destinationWaypointId())
                .append(" sourceStation=").append(prepared.sourceStationId())
                .append(" destinationStation=").append(prepared.destinationStationId())
                .append(" train=").append(prepared.trainId())
                .append(" segment=").append(prepared.segmentId())
                .append(" chest=").append(prepared.chest().toShortString());
        if (prepared.trainId() != null && railway != null) {
            railway.adapter().train(prepared.trainId()).ifPresentOrElse(
                    train -> builder.append(" live=").append(train),
                    () -> builder.append(" live=absent"));
        }
        return builder.toString();
    }

    private static BlockPos findBase(ServerLevel level) throws SettlementDataException {
        BlockPos spawn = level.getSharedSpawnPos();
        int x = spawn.getX() + 16;
        int z = spawn.getZ() + 16;
        int railY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        BlockPos base = new BlockPos(x, railY, z);
        if (!level.isLoaded(base) || !level.isLoaded(base.offset(LENGTH - 1, 0, 2))) {
            throw new SettlementDataException("scenario chunks near spawn are not loaded");
        }
        return base;
    }

    private static void buildLine(ServerLevel level, BlockPos base) {
        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockState track = state(level, "create:track[shape=xo,waterlogged=false]");
        BlockState air = Blocks.AIR.defaultBlockState();
        for (int offset = 0; offset < LENGTH; offset++) {
            BlockPos rail = base.offset(offset, 0, 0);
            for (int dz = -1; dz <= 2; dz++) {
                for (int dy = 0; dy <= 4; dy++) {
                    // Clear the full station/port/rail strip at ground level so the explicitly
                    // authored debug scenario never collides with terrain or tree blocks.
                    level.setBlockAndUpdate(rail.offset(0, dy, dz), air);
                }
                level.setBlockAndUpdate(rail.offset(0, -1, dz), stone);
            }
            level.setBlockAndUpdate(rail, track);
        }
    }

    private static BlockState state(ServerLevel level, String value) {
        try {
            return BlockStateParser.parseForBlock(level.holderLookup(Registries.BLOCK), value, false)
                    .blockState();
        } catch (CommandSyntaxException | RuntimeException e) {
            throw new IllegalStateException("cannot parse " + value, e);
        }
    }

    public record Prepared(UUID settlementId, UUID sourceWaypointId, UUID destinationWaypointId,
            UUID sourceStationId, UUID destinationStationId, UUID trainId, UUID segmentId,
            BlockPos chest, BlockPos base) {
        Prepared withDestination(UUID stationId) {
            return new Prepared(settlementId, sourceWaypointId, destinationWaypointId,
                    sourceStationId, stationId, trainId, segmentId, chest, base);
        }

        Prepared withTrain(UUID trainId) {
            return new Prepared(settlementId, sourceWaypointId, destinationWaypointId,
                    sourceStationId, destinationStationId, trainId, segmentId, chest, base);
        }
    }
}

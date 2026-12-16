// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.newfrontiers.NewFrontiers;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.logistics.WaypointCategory;
import com.newfrontiers.logistics.WaypointService;
import com.newfrontiers.railway.create.CreateRailwayAdapterImpl;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Physical verification of the versioned, data-driven rolling-stock catalog. */
@GameTestHolder(NewFrontiers.MODID)
@PrefixGameTestTemplate(false)
public final class RailwayRollingStockGameTests {

    private RailwayRollingStockGameTests() {
    }

    private static BlockState state(ServerLevel level, String value) {
        try {
            return BlockStateParser.parseForBlock(level.holderLookup(Registries.BLOCK), value, false)
                    .blockState();
        } catch (CommandSyntaxException | RuntimeException e) {
            throw new IllegalStateException("cannot parse " + value, e);
        }
    }

    @GameTest(template = "railway_platform", timeoutTicks = 500, required = true,
            batch = "catalog")
    public static void catalogCompositionAssemblesThreeRealCarriages(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockState track = state(level, "create:track[shape=xo,waterlogged=false]");
        for (int x = 0; x <= 23; x++) {
            for (int y = 1; y <= 4; y++) {
                helper.setBlock(new BlockPos(x, y, 0), Blocks.AIR);
            }
            helper.setBlock(new BlockPos(x, 1, 0), Blocks.STONE);
            helper.setBlock(new BlockPos(x, 2, 0), track);
        }
        helper.setBlock(new BlockPos(0, 2, 1), state(level, "create:track_station"));
        helper.runAfterDelay(5, () -> buildCatalogTrain(helper, level));
    }

    private static void buildCatalogTrain(GameTestHelper helper, ServerLevel level) {
        try {
            CreateRailwayAdapterImpl adapter = new CreateRailwayAdapterImpl(level.getServer());
            if (!adapter.configureStationAt(level.dimension(),
                    helper.absolutePos(new BlockPos(0, 2, 1)),
                    helper.absolutePos(new BlockPos(0, 2, 0)), true)
                    || !adapter.nameStationAt(level.dimension(),
                            helper.absolutePos(new BlockPos(0, 2, 1)), "Catalog Source")) {
                helper.fail("catalog source station could not target the track");
                return;
            }
            var station = adapter.stationAt(level.dimension(),
                    helper.absolutePos(new BlockPos(0, 2, 1))).orElse(null);
            if (station == null) {
                helper.fail("catalog source station was not registered");
                return;
            }
            NewFrontiersWorldData data = NewFrontiersWorldData.empty();
            SettlementRecord settlement = new SettlementRecord(UUID.randomUUID(), "Catalog Town",
                    "newfrontiers:north_american", "newfrontiers:new_world_union", level.dimension(),
                    helper.absolutePos(new BlockPos(0, 2, 0)), SettlementStage.TOWN, 20, 0L);
            data.add(settlement);
            Waypoint source = new Waypoint(UUID.randomUUID(), "Catalog Source", level.dimension(),
                    helper.absolutePos(new BlockPos(0, 2, 1)), settlement.id(),
                    WaypointCategory.TRANSPORT_INTERCHANGE, true, 0L, 0L, "");
            Waypoint destination = new Waypoint(UUID.randomUUID(), "Catalog Destination",
                    level.dimension(), helper.absolutePos(new BlockPos(23, 2, 0)), settlement.id(),
                    WaypointCategory.TRANSPORT_INTERCHANGE, true, 0L, 0L, "");
            data.addWaypoint(source);
            data.addWaypoint(destination);
            List<BlockPos> path = new ArrayList<>();
            for (int x = 0; x <= 23; x++) {
                path.add(helper.absolutePos(new BlockPos(x, 2, 0)));
            }
            UUID decisionId = UUID.randomUUID();
            data.addRailwayRouteDecision(new RailwayRouteDecision(decisionId, source.id(),
                    destination.id(), level.dimension(), source.position(), destination.position(),
                    List.of(), "", java.util.Map.of(), 1, 1L, RailwayRouteStatus.APPROVED, "test"));
            RailwaySegment segment = new RailwaySegment(UUID.randomUUID(), decisionId, source.id(),
                    destination.id(), level.dimension(), RailwaySegmentKind.TRACK,
                    RailwaySegmentStatus.PLANNED, path, path.size() - 1, 0, 0, 0, 1L, 1L, "test");
            data.addRailwaySegment(segment);
            RailwayStationService stations = new RailwayStationService(data, adapter,
                    WaypointService.forData(data));
            stations.register(settlement.id(), source.id(), station.id(), RailwayStationRole.BOTH,
                    10L);
            RailwayTrainService trains = new RailwayTrainService(data, adapter);
            RailwayRollingStockService rolling = new RailwayRollingStockService(data,
                    new ServerRailwayWorld(level.getServer()), adapter, stations, trains,
                    RailwayRollingStockCatalog.loadBundled());
            RailwayRollingStockService.TrainBuildResult result = rolling.buildTrain(segment.id(),
                    true, settlement.id(), "newfrontiers:standard_freight", "Catalog Freight", 11L);
            helper.runAfterDelay(10, () -> verifyCatalogTrain(helper, adapter, result, trains));
        } catch (Exception e) {
            helper.fail("catalog train construction failed: " + e.getMessage());
        }
    }

    private static void verifyCatalogTrain(GameTestHelper helper, CreateRailwayAdapterImpl adapter,
            RailwayRollingStockService.TrainBuildResult result, RailwayTrainService trains) {
        CreateRailwayAdapter.TrainSnapshot train = adapter.train(result.train().trainId())
                .orElse(null);
        if (train == null) {
            helper.fail("catalog train disappeared after assembly");
            return;
        }
        NewFrontiers.LOGGER.info("CATALOG TRAIN: train={} placed={}", train, result.placed().size());
        if (train.carriageCount() != 3) {
            helper.fail("catalog composition assembled " + train.carriageCount()
                    + " carriage(s) instead of 3: " + train);
            return;
        }
        if (!train.hasConductor()) {
            helper.fail("catalog composition has no conductor: " + train);
            return;
        }
        if (result.placed().size() != 18) {
            helper.fail("catalog composition placed " + result.placed().size()
                    + " block(s) instead of 18");
            return;
        }
        helper.setBlock(new BlockPos(23, 2, 1),
                state(helper.getLevel(), "create:track_station"));
        helper.runAfterDelay(5, () -> verifyPlayerScheduleChange(helper, adapter, trains,
                result.train().trainId()));
    }

    /**
     * Installs a New Frontiers destination, then mutates the live Create schedule exactly as a player
     * using Create's schedule UI would. Validation must detect the external change and must not
     * restore or overwrite the player's schedule.
     */
    private static void verifyPlayerScheduleChange(GameTestHelper helper,
            CreateRailwayAdapterImpl adapter, RailwayTrainService trains, UUID trainId) {
        ServerLevel level = helper.getLevel();
        try {
            if (!adapter.configureStationAt(level.dimension(),
                    helper.absolutePos(new BlockPos(23, 2, 1)),
                    helper.absolutePos(new BlockPos(23, 2, 0)), false)
                    || !adapter.nameStationAt(level.dimension(),
                            helper.absolutePos(new BlockPos(23, 2, 1)), "Catalog Destination")
                    || adapter.stationAt(level.dimension(),
                            helper.absolutePos(new BlockPos(23, 2, 1))).isEmpty()) {
                helper.fail("catalog destination station could not be created");
                return;
            }
            RailwayTrain installed = trains.applyDestination(trainId, "Catalog Destination", 20L);
            CompoundTag installedTag = adapter.scheduleTag(trainId);
            var external = adapter.applyDestination(trainId, "Catalog Source");
            if (!external.applied()) {
                helper.fail("external Create schedule change was rejected: " + external.message());
                return;
            }
            CompoundTag playerTag = adapter.scheduleTag(trainId);
            if (playerTag.toString().equals(installedTag.toString())) {
                helper.fail("external schedule change did not alter the live Create schedule");
                return;
            }
            RailwayTrain validated = trains.validate(trainId, 21L);
            if (validated.status() != RailwayTrainStatus.UNAVAILABLE
                    || !validated.message().contains("schedule changed outside New Frontiers")) {
                helper.fail("external schedule change was not detected: " + validated);
                return;
            }
            if (!adapter.scheduleTag(trainId).toString().equals(playerTag.toString())) {
                helper.fail("New Frontiers overwrote the player's Create schedule");
                return;
            }
            NewFrontiers.LOGGER.info(
                    "PLAYER SCHEDULE: installed={} player={} status={} message={} preserved=true",
                    installed.installedSchedule(), playerTag, validated.status(),
                    validated.message());
            helper.succeed();
        } catch (Exception e) {
            helper.fail("player schedule modification scenario failed: " + e.getMessage());
        }
    }
}

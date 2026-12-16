// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.logistics.WaypointCategory;
import com.newfrontiers.railway.create.CreateRailwayAdapterImpl;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Required GameTests for physical bridge deck and tunnel clearance construction. */
@GameTestHolder(NewFrontiers.MODID)
@PrefixGameTestTemplate(false)
public final class RailwayEngineeringGameTests {
    private RailwayEngineeringGameTests() {
    }

    @GameTest(template = "railway_platform", timeoutTicks = 400, required = true)
    public static void physicalShortBridgeIsBuiltAndZeroCost(GameTestHelper helper) throws Exception {
        ServerLevel level = helper.getLevel();
        for (int x = 0; x <= 14; x++) {
            for (int z = 0; z <= 8; z++) {
                for (int y = 1; y <= 3; y++) {
                    helper.setBlock(new BlockPos(x, y, z), Blocks.AIR);
                }
            }
        }
        for (int x = 0; x <= 14; x++) {
            for (int z = 0; z <= 8; z++) {
                if (x <= 4 || x >= 9) {
                    helper.setBlock(new BlockPos(x, 1, z), Blocks.STONE);
                } else {
                    helper.setBlock(new BlockPos(x, 0, z), Blocks.STONE);
                }
            }
        }
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord settlement = new SettlementRecord(UUID.randomUUID(), "Bridge Builders",
                "newfrontiers:north_american", "newfrontiers:new_world_union", level.dimension(),
                helper.absolutePos(new BlockPos(2, 2, 4)), SettlementStage.TOWN, 20, 0L);
        data.add(settlement);
        Waypoint source = new Waypoint(UUID.randomUUID(), "Bridge West", level.dimension(),
                helper.absolutePos(new BlockPos(2, 2, 4)), settlement.id(), WaypointCategory.STORAGE,
                true, 0L, 0L, "");
        Waypoint destination = new Waypoint(UUID.randomUUID(), "Bridge East", level.dimension(),
                helper.absolutePos(new BlockPos(12, 2, 4)), settlement.id(),
                WaypointCategory.PRODUCTION, true, 0L, 0L, "");
        data.addWaypoint(source);
        data.addWaypoint(destination);
        ServerRailwayWorld debug = new ServerRailwayWorld(level.getServer());
        for (int x : new int[] {2, 5, 6, 8, 12}) {
            NewFrontiers.LOGGER.info("BRIDGE DEBUG x={} sample={} y0={} y1={} y2={}", x,
                    debug.sample(level.dimension(), helper.absolutePos(new BlockPos(x, 2, 4)).getX(),
                            helper.absolutePos(new BlockPos(x, 2, 4)).getZ()),
                    level.getBlockState(helper.absolutePos(new BlockPos(x, 0, 4))),
                    level.getBlockState(helper.absolutePos(new BlockPos(x, 1, 4))),
                    level.getBlockState(helper.absolutePos(new BlockPos(x, 2, 4))));
        }
        RailwayCostModel costModel = RailwayCostModel.defaults();
        RailwayFundingService funding = new RailwayFundingService(data, costModel);
        seed(funding, settlement.id());
        RailwayConstructionService service = new RailwayConstructionService(data,
                new ServerRailwayWorld(level.getServer()), funding, costModel,
                new RailwayRoutePlanner.Options(1, 64, 8, 64, 64, 64, new int[] {2}, 0, 0, true),
                new CreateRailwayAdapterImpl(level.getServer()));
        RailwayConstructionService.PlanResult plan = service.plan(settlement.id(), source.id(),
                destination.id(), 10L);
        if (!plan.feasible()) {
            helper.fail("bridge planner found no feasible route: " + plan.decision().message());
            return;
        }
        RailwayRouteCandidate selected = plan.decision().selected().orElseThrow();
        if (selected.kind() != RailwaySegmentKind.BRIDGE || selected.bridgeLength() <= 0
                || selected.bridgeLength() >= RailwayCostModel.SHORT_BRIDGE_LIMIT) {
            helper.fail("planner did not select a short bridge: " + selected);
            return;
        }
        if (!costModel.bridgeCost(selected.bridgeLength()).isEmpty()) {
            helper.fail("short bridge was charged: " + costModel.bridgeCost(selected.bridgeLength()));
            return;
        }
        service.approve(plan.project().id(), 11L);
        service.fund(plan.project().id(), 12L);
        service.createAndAssignCrew(plan.project().id(), "Bridge Crew", 13L);
        service.start(plan.project().id(), 14L);
        RailwayConstructionService.AdvanceResult advance = service.advance(plan.project().id(), 100, 15L);
        if (advance.project().status() != RailwayConstructionStatus.VALIDATING) {
            helper.fail("bridge construction did not finish: " + advance.project());
            return;
        }
        helper.runAfterDelay(5, () -> finish(helper, service, plan.project().id(), 0));
    }

    @GameTest(template = "railway_platform", timeoutTicks = 300, required = true)
    public static void physicalTunnelCarvesRidgeAndPlacesTrack(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        for (int x = 2; x <= 12; x++) {
            for (int y = 1; y <= 3; y++) {
                helper.setBlock(new BlockPos(x, y, 4), Blocks.AIR);
            }
        }
        for (int x = 5; x <= 8; x++) {
            for (int y = 1; y <= 3; y++) {
                helper.setBlock(new BlockPos(x, y, 4), Blocks.STONE);
            }
        }
        RailwayTrackBuilder builder = new RailwayTrackBuilder(new ServerRailwayWorld(level.getServer()));
        List<BlockPos> path = new java.util.ArrayList<>();
        for (int x = 2; x <= 12; x++) {
            path.add(helper.absolutePos(new BlockPos(x, 1, 4)));
        }
        NewFrontiers.LOGGER.info("TUNNEL DEBUG path4={} test6={} origin={}", path.get(4),
                helper.absolutePos(new BlockPos(6, 1, 4)),
                helper.absolutePos(new BlockPos(0, 0, 0)));
        for (int index = 0; index < path.size(); index++) {
            RailwayTrackBuilder.Result result = builder.place(level.dimension(),
                    RailwaySegmentKind.TUNNEL, path, index);
            if (index == 4) {
                NewFrontiers.LOGGER.info("TUNNEL DEBUG place index={} result={} state={} above1={} above2={}",
                        index, result.outcome() + " " + result.message(),
                        level.getBlockState(path.get(index)),
                        level.getBlockState(path.get(index).above()),
                        level.getBlockState(path.get(index).above(2)));
            }
            if (!result.success()) {
                helper.fail("tunnel placement failed at " + index + ": " + result.message());
                return;
            }
        }
        if (!level.getBlockState(helper.absolutePos(new BlockPos(6, 1, 4)))
                .is(net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(
                        ResourceLocation.parse("create:track")))) {
            NewFrontiers.LOGGER.info("TUNNEL DEBUG block@6,1={} @6,2={} @6,3={} @6,0={}",
                    level.getBlockState(helper.absolutePos(new BlockPos(6, 1, 4))),
                    level.getBlockState(helper.absolutePos(new BlockPos(6, 2, 4))),
                    level.getBlockState(helper.absolutePos(new BlockPos(6, 3, 4))),
                    level.getBlockState(helper.absolutePos(new BlockPos(6, 0, 4))));
            helper.fail("tunnel did not leave real Create track");
            return;
        }
        if (!level.getBlockState(helper.absolutePos(new BlockPos(6, 2, 4))).isAir()
                || !level.getBlockState(helper.absolutePos(new BlockPos(6, 3, 4))).isAir()) {
            helper.fail("tunnel clearance was not carved");
            return;
        }
        helper.runAfterDelay(5, () -> {
            CreateRailwayAdapterImpl adapter = new CreateRailwayAdapterImpl(level.getServer());
            boolean connected = true;
            for (BlockPos point : path) {
                connected &= adapter.trackGraphAt(level.dimension(), point);
            }
            if (!connected) {
                helper.fail("Create did not recognize the tunnel track graph");
                return;
            }
            helper.succeed();
        });
    }

    @GameTest(template = "railway_platform", timeoutTicks = 400, required = true)
    public static void automaticStationSurveyBuildsRegisteredStation(GameTestHelper helper)
            throws Exception {
        ServerLevel level = helper.getLevel();
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord settlement = new SettlementRecord(UUID.randomUUID(), "Survey Town",
                "newfrontiers:north_american", "newfrontiers:new_world_union", level.dimension(),
                helper.absolutePos(new BlockPos(2, 2, 9)), SettlementStage.TOWN, 20, 0L);
        data.add(settlement);
        Waypoint waypoint = new Waypoint(UUID.randomUUID(), "Survey Waypoint", level.dimension(),
                helper.absolutePos(new BlockPos(2, 2, 9)), settlement.id(),
                WaypointCategory.TRANSPORT_INTERCHANGE, true, 0L, 0L, "");
        data.addWaypoint(waypoint);
        for (int x = 2; x <= 14; x++) {
            for (int y = 1; y <= 3; y++) {
                helper.setBlock(new BlockPos(x, y, 9), Blocks.AIR);
            }
        }
        var track = net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(
                ResourceLocation.parse("create:track"));
        Class<?> trackShape = Class.forName("com.simibubi.create.content.trains.track.TrackShape");
        Class<?> trackBlock = Class.forName("com.simibubi.create.content.trains.track.TrackBlock");
        Object xo = Enum.valueOf((Class) trackShape, "XO");
        var shapeProperty = (net.minecraft.world.level.block.state.properties.EnumProperty<?>)
                trackBlock.getField("SHAPE").get(null);
        BlockState trackState = track.defaultBlockState().setValue(
                (net.minecraft.world.level.block.state.properties.EnumProperty) shapeProperty,
                (Comparable) xo);
        for (int x = 2; x <= 14; x++) {
            helper.setBlock(new BlockPos(x, 1, 9), Blocks.STONE);
            helper.setBlock(new BlockPos(x, 2, 9), trackState);
        }
        List<BlockPos> path = new java.util.ArrayList<>();
        for (int x = 2; x <= 14; x++) {
            path.add(helper.absolutePos(new BlockPos(x, 2, 9)));
        }
        UUID decisionId = UUID.randomUUID();
        data.addRailwayRouteDecision(new RailwayRouteDecision(decisionId, waypoint.id(), waypoint.id(),
                level.dimension(), waypoint.position(), waypoint.position(), List.of(), "", java.util.Map.of(),
                1, 1L, RailwayRouteStatus.APPROVED, "test"));
        data.addRailwaySegment(new RailwaySegment(UUID.randomUUID(), decisionId, waypoint.id(),
                waypoint.id(), level.dimension(), RailwaySegmentKind.TRACK,
                RailwaySegmentStatus.PLANNED, path, path.size() - 1, 0, 0, 0, 1L, 1L, "test"));
        UUID segmentId = data.railwaySegments().getFirst().id();
        CreateRailwayAdapterImpl adapter = new CreateRailwayAdapterImpl(level.getServer());
        ServerRailwayWorld world = new ServerRailwayWorld(level.getServer());
        RailwayStationService stations = new RailwayStationService(data, adapter,
                com.newfrontiers.logistics.WaypointService.forData(data));
        RailwayTrainService trains = new RailwayTrainService(data, adapter);
        RailwayRollingStockService rolling = new RailwayRollingStockService(data, world, adapter,
                stations, trains);
        RailwayStationSurveyService surveys = new RailwayStationSurveyService(data, world, adapter,
                rolling);
        helper.runAfterDelay(5, () -> {
            try {
                RailwayStationSurvey survey = surveys.survey(settlement.id(), waypoint.id(), segmentId,
                        true, 4, 10L);
                NewFrontiers.LOGGER.info("SURVEY TEST: status={} candidates={} selected={}",
                        survey.status(), survey.candidates().size(),
                        survey.selected() == null ? "none" : survey.selected().stationPosition());
                if (survey.status() != RailwayStationSurveyStatus.SELECTED
                        || survey.selected() == null) {
                    helper.fail("automatic survey found no station site: " + survey.message());
                    return;
                }
                RailwayRollingStockService.StationBuildResult result = surveys.build(survey.id(),
                        "Automatic Station", 11L);
                if (adapter.stationAt(level.dimension(), result.snapshot().position()).isEmpty()) {
                    helper.fail("surveyed station was not recognized by Create");
                    return;
                }
                if (data.railwayStationSurveys().getFirst().status()
                        != RailwayStationSurveyStatus.BUILT
                        || data.railwayStations().isEmpty()) {
                    helper.fail("surveyed station was not persisted/registered");
                    return;
                }
                helper.succeed();
            } catch (Exception e) {
                helper.fail("automatic station survey failed: " + e.getMessage());
            }
        });
    }

    private static void seed(RailwayFundingService funding, UUID settlementId) throws Exception {
        funding.addProductionRule(settlementId, "newfrontiers:iron_mine",
                ItemResource.of(ResourceLocation.parse("minecraft:iron_ingot")), 64, 200);
        funding.addProductionRule(settlementId, "newfrontiers:andesite_quarry",
                ItemResource.of(ResourceLocation.parse("minecraft:andesite")), 64, 200);
        funding.produceOnce(settlementId, "newfrontiers:iron_mine");
        funding.produceOnce(settlementId, "newfrontiers:andesite_quarry");
    }

    private static void finish(GameTestHelper helper, RailwayConstructionService service,
            UUID projectId, int attempt) {
        try {
            RailwayConstructionProject project = service.validate(projectId, 100L + attempt);
            if (project.status() == RailwayConstructionStatus.COMPLETED) {
                helper.succeed();
                return;
            }
            if (attempt >= 8) {
                helper.fail("bridge track was not verified by Create: " + project.message());
                return;
            }
            helper.runAfterDelay(10, () -> finish(helper, service, projectId, attempt + 1));
        } catch (Exception e) {
            helper.fail("bridge validation failed: " + e.getMessage());
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.logistics.WaypointCategory;
import com.newfrontiers.railway.create.CreateRailwayAdapterImpl;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Physical verification of automatic straight/Bezier construction through the construction cursor. */
@GameTestHolder(NewFrontiers.MODID)
@PrefixGameTestTemplate(false)
public final class RailwayCurveConstructionGameTests {
    private static final int RAIL_Y = 2;
    private static final int LEG = 20;

    private RailwayCurveConstructionGameTests() {
    }

    @GameTest(template = "railway_curve_large", timeoutTicks = 800, required = true)
    public static void curvedGeometryConstructsAndVerifiesRealBezier(GameTestHelper helper)
            throws Exception {
        ServerLevel level = helper.getLevel();
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord settlement = new SettlementRecord(UUID.randomUUID(), "Curve Builders",
                "newfrontiers:north_american", "newfrontiers:new_world_union", level.dimension(),
                helper.absolutePos(new BlockPos(2, RAIL_Y, 2)), SettlementStage.TOWN, 20, 0L);
        data.add(settlement);
        Waypoint source = new Waypoint(UUID.randomUUID(), "Curve Source", level.dimension(),
                helper.absolutePos(new BlockPos(2, RAIL_Y, 2)), settlement.id(),
                WaypointCategory.TRANSPORT_INTERCHANGE, true, 0L, 0L, "");
        Waypoint destination = new Waypoint(UUID.randomUUID(), "Curve Destination",
                level.dimension(), helper.absolutePos(new BlockPos(2 + LEG, RAIL_Y, 2 + LEG)),
                settlement.id(), WaypointCategory.TRANSPORT_INTERCHANGE, true, 0L, 0L, "");
        data.addWaypoint(source);
        data.addWaypoint(destination);

        List<BlockPos> path = new ArrayList<>();
        for (int x = 0; x <= LEG; x++) {
            path.add(helper.absolutePos(new BlockPos(2 + x, RAIL_Y, 2)));
        }
        for (int z = 1; z <= LEG; z++) {
            path.add(helper.absolutePos(new BlockPos(2 + LEG, RAIL_Y, 2 + z)));
        }
        UUID decisionId = UUID.randomUUID();
        data.addRailwayRouteDecision(new RailwayRouteDecision(decisionId, source.id(),
                destination.id(), level.dimension(), source.position(), destination.position(),
                List.of(), "", Map.of(), 1, 1L, RailwayRouteStatus.APPROVED, "test"));
        RailwaySegment segment = new RailwaySegment(UUID.randomUUID(), decisionId, source.id(),
                destination.id(), level.dimension(), RailwaySegmentKind.TRACK,
                RailwaySegmentStatus.PLANNED, path, path.size() - 1, 0, 0, 0, 2L, 2L, "test");
        data.addRailwaySegment(segment);
        CreateRailwayAdapterImpl adapter = new CreateRailwayAdapterImpl(level.getServer());
        RailwayRouteGeometry geometry = RailwayGeometryPlanner.plan(segment.id(), path,
                RailwayGeometryPlanner.DEFAULT_TANGENT, new ServerRailwayWorld(level.getServer()),
                level.dimension(), RailwaySegmentKind.TRACK);
        if (geometry.curveCount() != 1) {
            helper.fail("expected exactly one curve, got " + geometry.curveCount());
            return;
        }
        RailwayRouteGeometry singleCurve = geometry;
        RailwayConstructionProject project = new RailwayConstructionProject(UUID.randomUUID(),
                segment.id(), settlement.id(), decisionId, RailwayConstructionStatus.IN_PROGRESS,
                null, 0, 0, path.size(), null, Map.of(), singleCurve, -1, "", 3L, 3L, 0L, "test");
        data.addRailwayConstructionProject(project);
        RailwayCostModel costModel = RailwayCostModel.defaults();
        RailwayConstructionService service = new RailwayConstructionService(data,
                new ServerRailwayWorld(level.getServer()),
                new RailwayFundingService(data, costModel), costModel,
                RailwayRoutePlanner.Options.defaults(), adapter);
        helper.runAfterDelay(3, () -> advanceCurve(helper, service, project.id(), adapter, 0));
    }

    private static void advanceCurve(GameTestHelper helper, RailwayConstructionService service,
            UUID projectId, CreateRailwayAdapterImpl adapter, int attempt) {
        try {
            RailwayConstructionService.AdvanceResult result = service.advance(projectId, 200,
                    100L + attempt);
            if (result.project().status() == RailwayConstructionStatus.VALIDATING) {
                helper.runAfterDelay(10, () -> validateCurve(helper, service, projectId, adapter,
                        attempt));
                return;
            }
            if (result.project().status() == RailwayConstructionStatus.BLOCKED_BY_UNLOADED_CHUNK
                    && attempt < 5) {
                helper.runAfterDelay(10, () -> advanceCurve(helper, service, projectId, adapter,
                        attempt + 1));
                return;
            }
            if (result.project().status() != RailwayConstructionStatus.VALIDATING) {
                helper.fail("curved construction did not reach validation: "
                        + result.project().status() + " " + result.message());
            }
        } catch (Exception e) {
            helper.fail("curved construction threw: " + e.getMessage());
        }
    }

    private static void validateCurve(GameTestHelper helper, RailwayConstructionService service,
            UUID projectId, CreateRailwayAdapterImpl adapter, int attempt) {
        try {
            RailwayConstructionProject project = service.validate(projectId, 200L + attempt);
            if (project.status() == RailwayConstructionStatus.COMPLETED) {
                RailwaySegment segment = service.segment(project.segmentId()).orElseThrow();
                RailwayGeometrySegment curve = project.geometry().segments().stream()
                        .filter(RailwayGeometrySegment::isCurve).findFirst().orElseThrow();
                boolean connected = adapter.curveConnected(segment.dimension(), curve.start(),
                        curve.end());
                NewFrontiers.LOGGER.info(
                        "CURVE BUILD TEST: status={} curves={} connected={} cursor={} total={}",
                        project.status(), project.geometry().curveCount(), connected,
                        project.cursor(), project.total());
                if (!connected) {
                    helper.fail("constructed curve endpoints are not connected");
                    return;
                }
                helper.succeed();
                return;
            }
            if (attempt < 8) {
                helper.runAfterDelay(10, () -> validateCurve(helper, service, projectId, adapter,
                        attempt + 1));
                return;
            }
            helper.fail("Create did not verify the curved construction: " + project.status()
                    + " " + project.message());
        } catch (Exception e) {
            helper.fail("curved validation threw: " + e.getMessage());
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.construction.CentralWarehouse;
import com.newfrontiers.construction.ServerConstructionWorld;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.logistics.WaypointCategory;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import com.newfrontiers.settlement.SettlementStage;
import com.newfrontiers.railway.create.CreateRailwayAdapterImpl;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Generation 2.10 GameTests for railway infrastructure monitoring and material-backed repair. */
@GameTestHolder(NewFrontiers.MODID)
@PrefixGameTestTemplate(false)
public final class RailwayMaintenanceGameTests {
    private static final ResourceLocation TRACK_STATE = ResourceLocation.parse("create:track");
    private static final String TRACK_BLOCK_STATE = "create:track[shape=xo,waterlogged=false]";

    private RailwayMaintenanceGameTests() {
    }

    @GameTest(template = "gametest_large_empty", timeoutTicks = 300, required = true)
    public static void railwayTrackMonitoringAndMaterialRepair(GameTestHelper helper) throws Exception {
        NewFrontiersWorldData data = SettlementService.current().orElseThrow().worldData();
        ServerLevel level = helper.getLevel();
        ServerConstructionWorld world = new ServerConstructionWorld(level.getServer());
        BlockPos origin = helper.absolutePos(new BlockPos(8, 3, 8));
        BlockPos chestPos = helper.absolutePos(new BlockPos(8, 3, 15));
        UUID settlementId = UUID.randomUUID();
        UUID sourceWaypoint = UUID.randomUUID();
        UUID destinationWaypoint = UUID.randomUUID();
        UUID decisionId = UUID.randomUUID();
        UUID segmentId = UUID.randomUUID();
        List<BlockPos> path = new ArrayList<>();
        for (int index = 0; index < 5; index++) {
            path.add(origin.offset(index, 0, 0));
        }
        try {
            data.add(new SettlementRecord(settlementId, "GT Railway Maintenance",
                    "newfrontiers:north_american", "newfrontiers:new_world_union", level.dimension(),
                    origin.offset(2, 0, 2), SettlementStage.TOWN, 0, 0L));
            data.ensureEconomy(settlementId);
            data.addWaypoint(new Waypoint(sourceWaypoint, "GT Rail Source", level.dimension(),
                    origin, settlementId, WaypointCategory.STORAGE, true, 0L, 0L, ""));
            data.addWaypoint(new Waypoint(destinationWaypoint, "GT Rail Destination", level.dimension(),
                    origin.offset(4, 0, 0), settlementId, WaypointCategory.PRODUCTION, true, 0L, 0L, ""));
            data.addRailwayRouteDecision(new RailwayRouteDecision(decisionId, sourceWaypoint,
                    destinationWaypoint, level.dimension(), origin, origin.offset(4, 0, 0), List.of(),
                    "", Map.of(), 1, 0L, RailwayRouteStatus.APPROVED, "gametest route"));
            data.addRailwaySegment(new RailwaySegment(segmentId, decisionId, sourceWaypoint,
                    destinationWaypoint, level.dimension(), RailwaySegmentKind.TRACK,
                    RailwaySegmentStatus.OPERATIONAL, path, 4, 0, 0, path.size(), 0L, 0L,
                    "gametest segment"));
            for (BlockPos point : path) {
                world.place(level.dimension(), point.below(), "minecraft:stone");
                if (!world.place(level.dimension(), point, TRACK_BLOCK_STATE)) {
                    helper.fail("could not place real create:track at " + point.toShortString());
                    return;
                }
            }
            if (!world.matchesAuthoredState(level.dimension(), path.getFirst(), TRACK_BLOCK_STATE)) {
                helper.fail("direct authored state check failed: actual="
                        + level.getBlockState(path.getFirst()) + " expected=" + TRACK_BLOCK_STATE
                        + " idMatch=" + world.matches(level.dimension(), path.getFirst(), TRACK_BLOCK_STATE)
                        + " stateMatch=" + world.matchesState(level.dimension(), path.getFirst(),
                                TRACK_BLOCK_STATE));
                return;
            }
            level.setBlockAndUpdate(chestPos.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(chestPos, Blocks.CHEST.defaultBlockState());
            var chest = (net.minecraft.world.Container) level.getBlockEntity(chestPos);
            data.putCentralWarehouse(new CentralWarehouse(settlementId,
                    ResourceLocation.parse("newfrontiers:settlement_warehouse"), UUID.randomUUID(),
                    level.dimension(), origin, List.of(chestPos), CentralWarehouse.Status.ACTIVE,
                    "gametest railway warehouse", 0L));

            CreateRailwayAdapterImpl adapter = new CreateRailwayAdapterImpl(level.getServer());
            RailwayInfrastructureService infrastructure = new RailwayInfrastructureService(data,
                    level.getServer(), adapter);
            RailwayMaintenanceService maintenance = new RailwayMaintenanceService(data,
                    level.getServer(), infrastructure);
            infrastructure.bindMaintenance(maintenance);
            infrastructure.syncAssets(1L);
            RailwayInfrastructureRecord record = infrastructure.forSource(segmentId).orElse(null);
            if (record == null) {
                helper.fail("syncAssets did not register the operational railway segment");
                return;
            }
            final UUID infrastructureId = record.id();
            infrastructure.scanBatch(2L, 512);
            record = infrastructure.get(record.id()).orElseThrow();
            if (record.status() != RailwayInfrastructureStatus.OPERATIONAL) {
                helper.fail("intact real track did not validate OPERATIONAL: " + record.status()
                        + " " + record.message());
                return;
            }
            if (!infrastructure.dispatchRestriction(null, null, sourceWaypoint, destinationWaypoint)
                    .isEmpty()) {
                helper.fail("operational route was incorrectly restricted");
                return;
            }

            BlockPos damagedPos = path.get(2);
            level.setBlockAndUpdate(damagedPos, Blocks.AIR.defaultBlockState());
            infrastructure.scanBatch(3L, 512);
            record = infrastructure.get(record.id()).orElseThrow();
            if (record.status() != RailwayInfrastructureStatus.DAMAGED) {
                helper.fail("missing track did not mark infrastructure DAMAGED: " + record.status()
                        + " " + record.message());
                return;
            }
            String restriction = infrastructure.dispatchRestriction(null, null, sourceWaypoint,
                    destinationWaypoint).orElse("");
            if (restriction.isEmpty()) {
                helper.fail("damaged route did not produce a dispatch restriction");
                return;
            }
            if (data.railwayIncidents().stream().noneMatch(incident ->
                    incident.status() == RailwayIncidentStatus.OPEN
                            && infrastructureId.equals(incident.infrastructureId())
                            && incident.type() == RailwayIncidentType.MISSING_TRACK)) {
                helper.fail("missing track did not create an open MISSING_TRACK incident");
                return;
            }
            List<RailwayMaintenanceRecord> requests =
                    data.railwayMaintenancesForInfrastructure(infrastructureId);
            RailwayMaintenanceRecord request = requests.stream()
                    .filter(candidate -> candidate.status().isActive())
                    .findFirst().orElse(null);
            if (request == null || request.status() != RailwayMaintenanceStatus.AWAITING_MATERIALS) {
                helper.fail("damaged track did not create an awaiting-material maintenance request: "
                        + requests);
                return;
            }
            RailwayMaintenanceRecord blocked = maintenance.advance(request.id(), 8, 4L, false);
            if (blocked.status() != RailwayMaintenanceStatus.AWAITING_MATERIALS
                    || !level.getBlockState(damagedPos).isAir()) {
                helper.fail("repair fabricated a track block without real material: " + blocked);
                return;
            }
            Item trackItem = BuiltInRegistries.ITEM.get(TRACK_STATE);
            chest.setItem(0, new ItemStack(trackItem, 1));
            chest.setChanged();
            RailwayMaintenanceRecord repaired = maintenance.advance(request.id(), 8, 5L, false);
            if (repaired.status() != RailwayMaintenanceStatus.COMPLETED) {
                var projectState = data.project(request.projectId()).orElse(null);
                helper.fail("material-backed repair did not complete: status=" + repaired.status()
                        + " message=" + repaired.message() + " project="
                        + (projectState == null ? "missing" : projectState.status() + " "
                                + projectState.message()));
                return;
            }
            if (!world.matchesAuthoredState(level.dimension(), damagedPos, TRACK_BLOCK_STATE)) {
                helper.fail("repaired track block does not match expected Create state: "
                        + level.getBlockState(damagedPos));
                return;
            }
            if (!chest.isEmpty()) {
                helper.fail("repair did not consume exactly one real Create track item: "
                        + chest.getItem(0));
                return;
            }
            record = infrastructure.get(infrastructureId).orElseThrow();
            if (record.status() != RailwayInfrastructureStatus.OPERATIONAL) {
                helper.fail("repaired infrastructure did not return OPERATIONAL: " + record.status());
                return;
            }
            if (!infrastructure.dispatchRestriction(null, null, sourceWaypoint, destinationWaypoint)
                    .isEmpty()) {
                helper.fail("infrastructure restriction persisted after validated repair");
                return;
            }
            if (data.railwayIncidents().stream().anyMatch(incident ->
                    incident.status() == RailwayIncidentStatus.OPEN
                            && infrastructureId.equals(incident.infrastructureId()))) {
                helper.fail("scan incident remained open after validated repair");
                return;
            }

            // A foreign player block at a required track position must not be overwritten.
            BlockPos obstructedPos = path.get(3);
            level.setBlockAndUpdate(obstructedPos, Blocks.STONE.defaultBlockState());
            infrastructure.scanBatch(6L, 512);
            railwayMaintenanceAfterObstruction(helper, data, infrastructure, maintenance, infrastructureId,
                    obstructedPos, chest);
        } finally {
            try {
                chestSafeClear(level, chestPos);
            } catch (RuntimeException ignored) {
            }
            try {
                data.remove(settlementId);
            } catch (Exception ignored) {
            }
        }
    }

    private static void railwayMaintenanceAfterObstruction(GameTestHelper helper,
            NewFrontiersWorldData data, RailwayInfrastructureService infrastructure,
            RailwayMaintenanceService maintenance, UUID infrastructureId, BlockPos obstructedPos,
            net.minecraft.world.Container chest) throws Exception {
        RailwayMaintenanceRecord request = maintenance.requestRepair(infrastructureId, 7L, 0);
        if (request == null || request.status() != RailwayMaintenanceStatus.MANUAL_REQUIRED) {
            helper.fail("foreign block did not produce MANUAL_REQUIRED obstruction record: " + request);
            return;
        }
        if (!helper.getLevel().getBlockState(obstructedPos).is(Blocks.STONE)) {
            helper.fail("railway repair overwrote a foreign player block at "
                    + obstructedPos.toShortString());
            return;
        }
        helper.succeed();
    }

    private static void chestSafeClear(ServerLevel level, BlockPos pos) {
        var blockEntity = level.getBlockEntity(pos);
        if (blockEntity instanceof net.minecraft.world.Container container) {
            container.clearContent();
        }
    }

    @GameTest(template = "gametest_large_empty", timeoutTicks = 240, required = true)
    public static void maintenanceStaysBlockedWhenNewDamageRemainsAfterProjectCompletion(
            GameTestHelper helper) throws Exception {
        NewFrontiersWorldData data = SettlementService.current().orElseThrow().worldData();
        ServerLevel level = helper.getLevel();
        ServerConstructionWorld world = new ServerConstructionWorld(level.getServer());
        BlockPos origin = helper.absolutePos(new BlockPos(5, 3, 5));
        BlockPos chestPos = helper.absolutePos(new BlockPos(10, 3, 10));
        UUID settlementId = UUID.randomUUID();
        UUID sourceWaypoint = UUID.randomUUID();
        UUID destinationWaypoint = UUID.randomUUID();
        UUID decisionId = UUID.randomUUID();
        UUID segmentId = UUID.randomUUID();
        List<BlockPos> path = new ArrayList<>();
        for (int index = 0; index < 4; index++) path.add(origin.offset(index, 0, 0));
        try {
            data.add(new SettlementRecord(settlementId, "GT Rail ReDamage",
                    "newfrontiers:north_american", "newfrontiers:new_world_union", level.dimension(),
                    origin.offset(2, 0, 2), SettlementStage.TOWN, 0, 0L));
            data.addWaypoint(new Waypoint(sourceWaypoint, "GT ReDamage Source", level.dimension(),
                    origin, settlementId, WaypointCategory.STORAGE, true, 0L, 0L, ""));
            data.addWaypoint(new Waypoint(destinationWaypoint, "GT ReDamage Dest", level.dimension(),
                    origin.offset(3, 0, 0), settlementId, WaypointCategory.PRODUCTION, true, 0L, 0L, ""));
            data.addRailwayRouteDecision(new RailwayRouteDecision(decisionId, sourceWaypoint,
                    destinationWaypoint, level.dimension(), origin, origin.offset(3, 0, 0), List.of(),
                    "", Map.of(), 1, 0L, RailwayRouteStatus.APPROVED, "gametest redamage"));
            data.addRailwaySegment(new RailwaySegment(segmentId, decisionId, sourceWaypoint,
                    destinationWaypoint, level.dimension(), RailwaySegmentKind.TRACK,
                    RailwaySegmentStatus.OPERATIONAL, path, 3, 0, 0, path.size(), 0L, 0L,
                    "gametest redamage segment"));
            for (BlockPos point : path) {
                world.place(level.dimension(), point.below(), "minecraft:stone");
                world.place(level.dimension(), point, TRACK_BLOCK_STATE);
            }
            level.setBlockAndUpdate(chestPos, Blocks.CHEST.defaultBlockState());
            var chest = (net.minecraft.world.Container) level.getBlockEntity(chestPos);
            data.putCentralWarehouse(new CentralWarehouse(settlementId,
                    ResourceLocation.parse("newfrontiers:settlement_warehouse"), UUID.randomUUID(),
                    level.dimension(), origin, List.of(chestPos), CentralWarehouse.Status.ACTIVE,
                    "gametest redamage warehouse", 0L));
            RailwayInfrastructureService infrastructure = new RailwayInfrastructureService(data,
                    level.getServer(), new CreateRailwayAdapterImpl(level.getServer()));
            RailwayMaintenanceService maintenance = new RailwayMaintenanceService(data,
                    level.getServer(), infrastructure);
            infrastructure.bindMaintenance(maintenance);
            infrastructure.syncAssets(1L);
            RailwayInfrastructureRecord record = infrastructure.forSource(segmentId).orElseThrow();
            infrastructure.scanBatch(2L, 512);
            // Damage A; request repair while only A is damaged.
            level.setBlockAndUpdate(path.get(1), Blocks.AIR.defaultBlockState());
            maintenance.requestRepair(record.id(), 3L, 0);
            RailwayMaintenanceRecord request = data.railwayMaintenancesForInfrastructure(record.id())
                    .stream().filter(candidate -> candidate.status().isActive())
                    .findFirst().orElseThrow();
            Item trackItem = BuiltInRegistries.ITEM.get(TRACK_STATE);
            chest.setItem(0, new ItemStack(trackItem, 1));
            chest.setChanged();
            // Damage B after the project was planned -> original project can only repair A.
            level.setBlockAndUpdate(path.get(2), Blocks.AIR.defaultBlockState());
            RailwayMaintenanceRecord after = maintenance.advance(request.id(), 16, 4L, false);
            if (after.status() != RailwayMaintenanceStatus.BLOCKED) {
                helper.fail("maintenance marked " + after.status()
                        + " although infrastructure remained DAMAGED: " + after.message());
                return;
            }
            RailwayInfrastructureRecord latest = infrastructure.get(record.id()).orElseThrow();
            if (latest.status() != RailwayInfrastructureStatus.DAMAGED) {
                helper.fail("infrastructure should remain DAMAGED after only A was repaired: "
                        + latest.status());
                return;
            }
            helper.succeed();
        } finally {
            try {
                data.remove(settlementId);
            } catch (Exception ignored) {
            }
        }
    }

    @GameTest(template = "gametest_large_empty", timeoutTicks = 120, required = true)
    public static void stationDamageCreatesIncidentAndManualRepairWithoutFabrication(GameTestHelper helper)
            throws Exception {
        NewFrontiersWorldData data = SettlementService.current().orElseThrow().worldData();
        ServerLevel level = helper.getLevel();
        BlockPos stationPos = helper.absolutePos(new BlockPos(6, 3, 6));
        UUID settlementId = UUID.randomUUID();
        UUID waypointId = UUID.randomUUID();
        UUID stationId = UUID.randomUUID();
        try {
            data.add(new SettlementRecord(settlementId, "GT Railway Station",
                    "newfrontiers:north_american", "newfrontiers:new_world_union", level.dimension(),
                    stationPos, SettlementStage.TOWN, 0, 0L));
            data.addWaypoint(new Waypoint(waypointId, "GT Station WP", level.dimension(), stationPos,
                    settlementId, WaypointCategory.TRANSPORT_INTERCHANGE, true, 0L, 0L, ""));
            data.addRailwayStation(new RailwayStation(stationId, settlementId, waypointId,
                    UUID.randomUUID(), level.dimension(), stationPos, RailwayStationRole.BOTH,
                    RailwayStationStatus.VALID, 0L, 0L, "gametest station"));
            // The physical station block is missing while the chunk is loaded: confirmed damage.
            RailwayInfrastructureService infrastructure = new RailwayInfrastructureService(data,
                    level.getServer(), new CreateRailwayAdapterImpl(level.getServer()));
            RailwayMaintenanceService maintenance = new RailwayMaintenanceService(data,
                    level.getServer(), infrastructure);
            infrastructure.bindMaintenance(maintenance);
            infrastructure.syncAssets(20L);
            RailwayInfrastructureRecord record = infrastructure.forSource(stationId).orElse(null);
            if (record == null) {
                helper.fail("station association did not register infrastructure");
                return;
            }
            infrastructure.scanBatch(21L, 512);
            record = infrastructure.get(record.id()).orElseThrow();
            final UUID stationInfraId = record.id();
            if (record.status() != RailwayInfrastructureStatus.DAMAGED) {
                helper.fail("missing station block was not DAMAGED: " + record.status() + " "
                        + record.message());
                return;
            }
            if (!level.getBlockState(stationPos).isAir()) {
                helper.fail("station test position was not air");
                return;
            }
            if (data.railwayIncidents().stream().noneMatch(incident ->
                    incident.status() == RailwayIncidentStatus.OPEN
                            && stationInfraId.equals(incident.infrastructureId())
                            && incident.type() == RailwayIncidentType.STATION_UNAVAILABLE)) {
                helper.fail("missing station did not open a STATION_UNAVAILABLE incident");
                return;
            }
            RailwayMaintenanceRecord request = data.railwayMaintenancesForInfrastructure(stationInfraId)
                    .stream().filter(candidate -> candidate.status() == RailwayMaintenanceStatus.MANUAL_REQUIRED)
                    .findFirst().orElse(null);
            if (request == null) {
                helper.fail("station damage did not produce MANUAL_REQUIRED disposition: " + request);
                return;
            }
            if (!level.getBlockState(stationPos).isAir()) {
                helper.fail("manual station repair fabricated a station block");
                return;
            }
            helper.succeed();
        } finally {
            try {
                data.remove(settlementId);
            } catch (Exception ignored) {
            }
        }
    }

    @GameTest(template = "gametest_large_empty", timeoutTicks = 120, required = true)
    public static void unloadedRailwayInfrastructureIsUnknownNotDamaged(GameTestHelper helper)
            throws Exception {
        NewFrontiersWorldData data = SettlementService.current().orElseThrow().worldData();
        ServerLevel level = helper.getLevel();
        BlockPos origin = helper.absolutePos(new BlockPos(4, 3, 4));
        BlockPos far = new BlockPos(origin.getX() + 200000, origin.getY() + 10, origin.getZ() + 200000);
        UUID settlementId = UUID.randomUUID();
        UUID sourceWaypoint = UUID.randomUUID();
        UUID destinationWaypoint = UUID.randomUUID();
        UUID decisionId = UUID.randomUUID();
        UUID segmentId = UUID.randomUUID();
        try {
            data.add(new SettlementRecord(settlementId, "GT Railway Unloaded",
                    "newfrontiers:north_american", "newfrontiers:new_world_union", level.dimension(),
                    origin, SettlementStage.TOWN, 0, 0L));
            data.addWaypoint(new Waypoint(sourceWaypoint, "GT Far Source", level.dimension(), far,
                    settlementId, WaypointCategory.STORAGE, true, 0L, 0L, ""));
            data.addWaypoint(new Waypoint(destinationWaypoint, "GT Far Dest", level.dimension(),
                    far.offset(2, 0, 0), settlementId, WaypointCategory.PRODUCTION, true, 0L, 0L, ""));
            data.addRailwayRouteDecision(new RailwayRouteDecision(decisionId, sourceWaypoint,
                    destinationWaypoint, level.dimension(), far, far.offset(2, 0, 0), List.of(),
                    "", Map.of(), 1, 0L, RailwayRouteStatus.APPROVED, "gametest far route"));
            List<BlockPos> path = List.of(far, far.offset(1, 0, 0), far.offset(2, 0, 0));
            data.addRailwaySegment(new RailwaySegment(segmentId, decisionId, sourceWaypoint,
                    destinationWaypoint, level.dimension(), RailwaySegmentKind.TRACK,
                    RailwaySegmentStatus.OPERATIONAL, path, 2, 0, 0, path.size(), 0L, 0L,
                    "gametest far segment"));
            RailwayInfrastructureService infrastructure = new RailwayInfrastructureService(data,
                    level.getServer(), new CreateRailwayAdapterImpl(level.getServer()));
            infrastructure.syncAssets(10L);
            RailwayInfrastructureRecord record = infrastructure.forSource(segmentId).orElse(null);
            if (record == null) {
                helper.fail("far unloaded segment was not registered");
                return;
            }
            RailwayInfrastructureService.AssetInspection inspection = infrastructure.inspect(record, 11L);
            if (inspection.status() != RailwayInfrastructureStatus.UNKNOWN) {
                helper.fail("unloaded infrastructure was not UNKNOWN: " + inspection.status()
                        + " " + inspection.message());
                return;
            }
            if (data.railwayIncidents().stream().anyMatch(incident ->
                    record.id().equals(incident.infrastructureId()))) {
                helper.fail("unloaded infrastructure created a false incident");
                return;
            }
            helper.succeed();
        } finally {
            try {
                data.remove(settlementId);
            } catch (Exception ignored) {
            }
        }
    }
}

package com.newfrontiers.railway;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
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
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** End-to-end experiment: genuine Create station, train assembly, cargo transfer and arrival. */
@GameTestHolder(NewFrontiers.MODID)
@PrefixGameTestTemplate(false)
public final class RailwayPhysicalDeliveryGameTests {
    private static final BlockPos SOURCE_STATION = new BlockPos(0, 2, 1);
    private static final BlockPos SOURCE_TRACK = new BlockPos(0, 2, 0);
    private static final BlockPos DEST_STATION = new BlockPos(20, 2, 1);
    private static final BlockPos DEST_TRACK = new BlockPos(20, 2, 0);
    private static final BlockPos SOURCE_PORT = new BlockPos(0, 2, 2);
    private static final BlockPos DEST_PORT = new BlockPos(20, 2, 2);
    private static final int PACKAGE_ORDER = 42;
    private static final int PACKAGE_COUNT = 4;

    private RailwayPhysicalDeliveryGameTests() {
    }

    private static BlockState state(ServerLevel level, String value) {
        try {
            return BlockStateParser.parseForBlock(level.holderLookup(Registries.BLOCK), value, false)
                    .blockState();
        } catch (CommandSyntaxException | RuntimeException e) {
            throw new IllegalStateException("cannot parse " + value, e);
        }
    }

    private static void clearTrains() {
        try {
            Class<?> create = Class.forName("com.simibubi.create.Create");
            Object manager = create.getField("RAILWAYS").get(null);
            java.lang.reflect.Field trains = manager.getClass().getField("trains");
            ((java.util.Map<?, ?>) trains.get(manager)).clear();
        } catch (ReflectiveOperationException ignored) {
            // The experiment can still proceed if the manager is unavailable.
        }
    }

    @GameTest(template = "railway_platform", timeoutTicks = 400, required = true)
    public static void autonomousConstructionBuildsAndVerifiesRealTrack(GameTestHelper helper)
            throws Exception {
        ServerLevel level = helper.getLevel();
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        for (int x = 2; x <= 12; x++) {
            for (int y = 1; y <= 3; y++) {
                helper.setBlock(new BlockPos(x, y, 4), Blocks.AIR);
            }
        }
        SettlementRecord settlement = new SettlementRecord(UUID.randomUUID(), "Autonomous Builders",
                "newfrontiers:north_american", "newfrontiers:new_world_union", level.dimension(),
                helper.absolutePos(new BlockPos(2, 1, 4)), SettlementStage.TOWN, 20, 0L);
        data.add(settlement);
        Waypoint source = new Waypoint(UUID.randomUUID(), "Auto Source", level.dimension(),
                helper.absolutePos(new BlockPos(2, 1, 4)), settlement.id(), WaypointCategory.STORAGE,
                true, 0L, 0L, "");
        Waypoint destination = new Waypoint(UUID.randomUUID(), "Auto Destination", level.dimension(),
                helper.absolutePos(new BlockPos(12, 1, 4)), settlement.id(),
                WaypointCategory.PRODUCTION, true, 0L, 0L, "");
        data.addWaypoint(source);
        data.addWaypoint(destination);
        ServerRailwayWorld debugWorld = new ServerRailwayWorld(level.getServer());
        BlockPos debugPos = helper.absolutePos(new BlockPos(4, 1, 4));
        NewFrontiers.LOGGER.info("AUTO DEBUG: sample={} y0={} y1={} y2={}",
                debugWorld.sample(level.dimension(), debugPos.getX(), debugPos.getZ()),
                level.getBlockState(debugPos.below()),
                level.getBlockState(debugPos),
                level.getBlockState(debugPos.above()));
        RailwayCostModel costModel = RailwayCostModel.defaults();
        RailwayFundingService funding = new RailwayFundingService(data, costModel);
        funding.addProductionRule(settlement.id(), "newfrontiers:iron_mine",
                ItemResource.of(ResourceLocation.parse("minecraft:iron_ingot")), 64, 200);
        funding.addProductionRule(settlement.id(), "newfrontiers:andesite_quarry",
                ItemResource.of(ResourceLocation.parse("minecraft:andesite")), 64, 200);
        funding.produceOnce(settlement.id(), "newfrontiers:iron_mine");
        funding.produceOnce(settlement.id(), "newfrontiers:andesite_quarry");
        RailwayConstructionService service = new RailwayConstructionService(data,
                new ServerRailwayWorld(level.getServer()), funding, costModel,
                new RailwayRoutePlanner.Options(1, 64, 8, 64, 64, 64, new int[] {4}, 0, 0, true),
                new CreateRailwayAdapterImpl(level.getServer()));
        RailwayConstructionService.PlanResult plan = service.plan(settlement.id(), source.id(),
                destination.id(), 10L);
        if (!plan.feasible()) {
            helper.fail("autonomous planner found no feasible route: " + plan.decision().message());
            return;
        }
        service.approve(plan.project().id(), 11L);
        service.fund(plan.project().id(), 12L);
        service.createAndAssignCrew(plan.project().id(), "Autonomous Crew", 13L);
        service.start(plan.project().id(), 14L);
        RailwaySegment debugSegment = service.segment(plan.project().segmentId()).orElseThrow();
        BlockPos first = debugSegment.path().getFirst();
        ServerRailwayWorld debugWorld2 = new ServerRailwayWorld(level.getServer());
        NewFrontiers.LOGGER.info("AUTO DEBUG: first={} below={} at={} above1={} above2={} sample={}",
                first, debugWorld2.blockIdAt(level.dimension(), first.below()),
                debugWorld2.blockIdAt(level.dimension(), first),
                debugWorld2.blockIdAt(level.dimension(), first.above()),
                debugWorld2.blockIdAt(level.dimension(), first.above(2)),
                debugWorld2.sample(level.dimension(), first.getX(), first.getZ()));
        RailwayConstructionService.AdvanceResult advance = service.advance(plan.project().id(), 100,
                15L);
        if (advance.project().status() != RailwayConstructionStatus.VALIDATING) {
            helper.fail("autonomous construction did not finish placement: " + advance.project());
            return;
        }
        helper.runAfterDelay(5, () -> finishAutonomousConstruction(helper, service,
                plan.project().id(), level, 0));
    }

    private static void finishAutonomousConstruction(GameTestHelper helper,
            RailwayConstructionService service, UUID projectId, ServerLevel level, int attempt) {
        try {
            RailwayConstructionProject project = service.validate(projectId, 100L + attempt);
            if (project.status() == RailwayConstructionStatus.COMPLETED) {
                RailwaySegment segment = service.segment(project.segmentId()).orElseThrow();
                if (segment.status() != RailwaySegmentStatus.OPERATIONAL) {
                    helper.fail("completed segment is not operational: " + segment.status());
                    return;
                }
                for (BlockPos pos : segment.path()) {
                    if (!level.getBlockState(pos).is(
                            net.minecraft.core.registries.BuiltInRegistries.BLOCK.get(
                                    ResourceLocation.parse("create:track")))) {
                        helper.fail("autonomous construction left a missing track at " + pos);
                        return;
                    }
                }
                helper.succeed();
                return;
            }
            if (attempt >= 8) {
                helper.fail("Create did not verify the autonomous track: " + project.message());
                return;
            }
            helper.runAfterDelay(10, () -> finishAutonomousConstruction(helper, service, projectId,
                    level, attempt + 1));
        } catch (Exception e) {
            helper.fail("autonomous construction validation threw: " + e.getMessage());
        }
    }


    private static void configureStation(GameTestHelper helper, BlockPos station, BlockPos track,
            String name, boolean primaryEast) {
        ServerLevel level = helper.getLevel();
        BlockPos stationAbs = helper.absolutePos(station);
        BlockPos trackAbs = helper.absolutePos(track);
        CreateRailwayAdapterImpl adapter = new CreateRailwayAdapterImpl(level.getServer());
        if (!adapter.configureStationAt(level.dimension(), stationAbs, trackAbs, primaryEast)) {
            NewFrontiers.LOGGER.warn("ASSEMBLY EXP: station target failed at {}", station);
            return;
        }
        if (!adapter.nameStationAt(level.dimension(), stationAbs, name)) {
            NewFrontiers.LOGGER.warn("ASSEMBLY EXP: could not name station at {}", station);
        }
    }

    private static void placeGlue(GameTestHelper helper, BlockPos first, BlockPos second) {
        CreateRailwayAdapterImpl adapter = new CreateRailwayAdapterImpl(helper.getLevel().getServer());
        if (!adapter.glueArea(helper.getLevel().dimension(), helper.absolutePos(first),
                helper.absolutePos(second))) {
            NewFrontiers.LOGGER.error("ASSEMBLY EXP: could not place super glue");
        }
    }

    private static boolean attachPostbox(GameTestHelper helper, BlockPos port, String address) {
        ServerLevel level = helper.getLevel();
        BlockPos portAbs = helper.absolutePos(port);
        helper.setBlock(port, state(level, "create:white_postbox[facing=south]"));
        CreateRailwayAdapterImpl adapter = new CreateRailwayAdapterImpl(level.getServer());
        if (!adapter.setPackagePortAddressAt(level.dimension(), portAbs, address)) {
            NewFrontiers.LOGGER.warn("ASSEMBLY EXP: could not set postbox address at {}", port);
            return false;
        }
        BlockPos stationAbs = helper.absolutePos(port.equals(SOURCE_PORT) ? SOURCE_STATION : DEST_STATION);
        return adapter.attachPackagePortAt(level.dimension(), stationAbs, portAbs);
    }

    @GameTest(template = "railway_platform", timeoutTicks = 1200, required = true)
    public static void assembleRealCreateTrain(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        clearTrains();
        BlockState track = state(level, "create:track[shape=xo,waterlogged=false]");
        BlockState stone = state(level, "minecraft:stone");
        BlockState station = state(level, "create:track_station");
        for (int x = 0; x <= 23; x++) {
            helper.setBlock(new BlockPos(x, 1, 0), stone);
            helper.setBlock(new BlockPos(x, 2, 0), track);
        }
        // A real bridge span: remove the floor under the deck and leave a supported deck.
        for (int x = 7; x <= 8; x++) {
            helper.setBlock(new BlockPos(x, 0, 0), Blocks.AIR);
            helper.setBlock(new BlockPos(x, 1, 0), Blocks.STONE_BRICKS);
        }
        // A real tunnel: stone roof and side wall, with clearance for the train.
        for (int x = 17; x <= 19; x++) {
            for (int y = 2; y <= 5; y++) {
                helper.setBlock(new BlockPos(x, y, 1), Blocks.STONE);
            }
            helper.setBlock(new BlockPos(x, 5, 0), Blocks.STONE);
            helper.setBlock(new BlockPos(x, 3, 0), Blocks.AIR);
            helper.setBlock(new BlockPos(x, 4, 0), Blocks.AIR);
        }
        helper.setBlock(SOURCE_STATION, station);
        helper.runAfterDelay(5, () -> {
            CreateRailwayAdapterImpl adapter = new CreateRailwayAdapterImpl(level.getServer());
            configureStation(helper, SOURCE_STATION, SOURCE_TRACK, "Source", true);
            if (adapter.stationAt(level.dimension(), helper.absolutePos(SOURCE_STATION)).isEmpty()) {
                helper.fail("source station was not registered");
                return;
            }
            // A carriage is a real glued Create contraption: bogeys, train casing, controls and
            // a lit blaze burner acting as the real Create conductor.
            helper.setBlock(new BlockPos(1, 3, 0),
                    state(level, "create:small_bogey[axis=x,waterlogged=false]"));
            helper.setBlock(new BlockPos(6, 3, 0),
                    state(level, "create:small_bogey[axis=x,waterlogged=false]"));
            helper.setBlock(new BlockPos(2, 3, 0), state(level, "minecraft:barrel[facing=up]"));
            helper.setBlock(new BlockPos(3, 3, 0),
                    state(level, "create:controls[facing=east,open=false,virtual=false,waterlogged=false]"));
            helper.setBlock(new BlockPos(4, 3, 0),
                    state(level, "create:blaze_burner[facing=west,blaze=kindled]"));
            helper.setBlock(new BlockPos(5, 3, 0),
                    state(level, "create:controls[facing=west,open=false,virtual=false,waterlogged=false]"));
            helper.setBlock(new BlockPos(9, 3, 0),
                    state(level, "create:small_bogey[axis=x,waterlogged=false]"));
            helper.setBlock(new BlockPos(14, 3, 0),
                    state(level, "create:small_bogey[axis=x,waterlogged=false]"));
            helper.setBlock(new BlockPos(10, 3, 0), state(level, "create:railway_casing"));
            helper.setBlock(new BlockPos(11, 3, 0), state(level, "minecraft:barrel[facing=up]"));
            helper.setBlock(new BlockPos(12, 3, 0), state(level, "minecraft:barrel[facing=up]"));
            helper.setBlock(new BlockPos(13, 3, 0), state(level, "create:railway_casing"));
            placeGlue(helper, new BlockPos(1, 3, 0), new BlockPos(6, 3, 0));
            placeGlue(helper, new BlockPos(9, 3, 0), new BlockPos(14, 3, 0));
            UUID owner = UUID.randomUUID();
            var assembled = adapter.assembleTrainAt(level.dimension(),
                    helper.absolutePos(SOURCE_STATION), owner);
            if (assembled.isEmpty()) {
                helper.fail("Create did not assemble a train");
                return;
            }
            UUID trainId = assembled.get();
            NewFrontiers.LOGGER.info("ASSEMBLY EXP: assembled train {} at source", trainId);
            helper.runAfterDelay(5, () -> afterAssembly(helper, adapter, trainId));
        });
    }

    private static void afterAssembly(GameTestHelper helper, CreateRailwayAdapterImpl adapter,
            UUID trainId) {
        ServerLevel level = helper.getLevel();
        CreateRailwayAdapter.TrainSnapshot train = adapter.train(trainId).orElse(null);
        if (train == null || train.carriageCount() < 2 || !train.hasConductor()) {
            helper.fail("assembled train is incomplete: " + train);
            return;
        }
        helper.setBlock(DEST_STATION, state(level, "create:track_station"));
        helper.runAfterDelay(5, () -> {
            configureStation(helper, DEST_STATION, DEST_TRACK, "Destination", false);
            CreateRailwayAdapter.StationSnapshot sourceStation = adapter.stationAt(level.dimension(),
                    helper.absolutePos(SOURCE_STATION)).orElse(null);
            CreateRailwayAdapter.StationSnapshot destinationStation = adapter.stationAt(level.dimension(),
                    helper.absolutePos(DEST_STATION)).orElse(null);
            if (sourceStation == null || destinationStation == null) {
                helper.fail("source/destination station discovery failed: " + adapter.stations());
                return;
            }
            NewFrontiers.LOGGER.info(
                    "ASSEMBLY EXP: stations source={} dest={} train={}",
                    sourceStation, destinationStation, adapter.train(trainId));
            if (!adapter.trainAtStation(trainId, sourceStation.id())) {
                helper.fail("assembled train is not present at the source station");
                return;
            }
            if (!attachPostbox(helper, SOURCE_PORT, "Source")
                    || !attachPostbox(helper, DEST_PORT, "Destination")) {
                helper.fail("package ports were not attached to the stations");
                return;
            }
            var packageStack = adapter.createPackage(
                    List.of(new ItemStack(Items.STONE, PACKAGE_COUNT)), "Destination", PACKAGE_ORDER);
            if (packageStack.isEmpty() || !adapter.insertPackage(sourceStation.id(),
                    helper.absolutePos(SOURCE_PORT), packageStack.get())) {
                helper.fail("physical package could not be inserted into the source port");
                return;
            }
            NewFrontiers.LOGGER.info("ASSEMBLY EXP: pre-transfer ports={} portPackages={} trainPackages={}",
                    adapter.ports(sourceStation.id()),
                    adapter.packageSnapshotsAt(sourceStation.id(), helper.absolutePos(SOURCE_PORT)),
                    adapter.trainPackageSnapshots(trainId));
            if (!adapter.runMailTransfer(sourceStation.id())
                    || adapter.trainPackageSnapshots(trainId).isEmpty()) {
                NewFrontiers.LOGGER.warn("ASSEMBLY EXP: post-transfer ports={} portPackages={} trainPackages={} train={}",
                        adapter.ports(sourceStation.id()),
                        adapter.packageSnapshotsAt(sourceStation.id(), helper.absolutePos(SOURCE_PORT)),
                        adapter.trainPackageSnapshots(trainId), adapter.train(trainId));
                helper.fail("Create mail transfer did not load the package onto the train");
                return;
            }
            CreateRailwayAdapter.ScheduleApplyResult scheduled = adapter.applyDestination(trainId,
                    "Destination");
            if (!scheduled.applied()) {
                helper.fail("Create schedule was rejected: " + scheduled.message());
                return;
            }
            NewFrontiers.LOGGER.info("ASSEMBLY EXP: package loaded and schedule installed for {}: {} schedule={}",
                    trainId, adapter.train(trainId), adapter.scheduleTag(trainId));
            startSchedule(level, trainId);
            pollArrival(helper, adapter, trainId, sourceStation.id(), destinationStation.id(), 0);
        });
    }

    private static void startSchedule(ServerLevel level, UUID trainId) {
        CreateRailwayAdapterImpl adapter = new CreateRailwayAdapterImpl(level.getServer());
        if (!adapter.startSchedule(trainId)) {
            NewFrontiers.LOGGER.warn("ASSEMBLY EXP: Create could not start the installed schedule");
        }
    }

    private static void pollArrival(GameTestHelper helper, CreateRailwayAdapterImpl adapter,
            UUID trainId, UUID sourceStationId, UUID destinationStationId, int attempt) {
        CreateRailwayAdapter.TrainSnapshot train = adapter.train(trainId).orElse(null);
        if (train == null) {
            helper.fail("train disappeared during transit");
            return;
        }
        boolean arrived = destinationStationId.equals(train.currentStationId());
        if (attempt % 5 == 0) {
            NewFrontiers.LOGGER.info("ASSEMBLY EXP: poll {} train={} trainPackages={}", attempt, train,
                    adapter.trainPackageSnapshots(trainId));
        }
        if (arrived) {
            List<CreateRailwayAdapter.PackageSnapshot> packages = adapter.packageSnapshotsAt(
                    destinationStationId, helper.absolutePos(DEST_PORT));
            boolean delivered = packages.stream().anyMatch(snapshot ->
                    snapshot.orderId() == PACKAGE_ORDER
                            && snapshot.contents().stream().anyMatch(stack ->
                                    stack.is(Items.STONE) && stack.getCount() == PACKAGE_COUNT));
            NewFrontiers.LOGGER.info(
                    "ASSEMBLY EXP: arrived train={} currentStation={} destPackages={} delivered={}",
                    trainId, train.currentStationId(), packages, delivered);
            if (!delivered) {
                helper.fail("train arrived but destination package contents were not verified: "
                        + packages);
                return;
            }
            helper.succeed();
            return;
        }
        if (attempt >= 60) {
            helper.fail("train did not arrive at the destination within the bounded window; train="
                    + train + " source=" + sourceStationId + " destination=" + destinationStationId);
            return;
        }
        helper.runAfterDelay(20, () -> pollArrival(helper, adapter, trainId, sourceStationId,
                destinationStationId, attempt + 1));
    }
}

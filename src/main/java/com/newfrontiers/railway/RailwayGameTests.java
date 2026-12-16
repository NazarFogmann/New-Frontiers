// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.logistics.LogisticsRequest;
import com.newfrontiers.logistics.LogisticsService;
import com.newfrontiers.logistics.LogisticsStatus;
import com.newfrontiers.logistics.RouteSnapshot;
import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.logistics.WaypointCategory;
import com.newfrontiers.logistics.WaypointService;
import com.newfrontiers.railway.create.CreateRailwayAdapterImpl;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** GameTests for railway bridge availability and physical-container cargo staging. */
@GameTestHolder(NewFrontiers.MODID)
@PrefixGameTestTemplate(false)
public final class RailwayGameTests {
    private static final ItemResource STONE = ItemResource.of(ResourceLocation.parse("minecraft:stone"));

    private RailwayGameTests() {
    }

    @GameTest(template = "empty", timeoutTicks = 300, required = true)
    public static void createRailwayBridgeIsAvailableAndDiscoverable(GameTestHelper helper) {
        CreateRailwayAdapterImpl adapter = new CreateRailwayAdapterImpl(helper.getLevel().getServer());
        if (!adapter.available()) {
            helper.fail("Create railway adapter reported unavailable");
            return;
        }
        try {
            adapter.trains();
            adapter.stations();
        } catch (RuntimeException e) {
            helper.fail("railway discovery threw: " + e.getMessage());
            return;
        }
        if (adapter.createPackage(List.of(new ItemStack(Items.STONE, 2)), "Address", 7).isEmpty()) {
            helper.fail("Create package creation through the adapter failed");
            return;
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 300, required = true)
    public static void unknownCreateStationIsRejected(GameTestHelper helper) throws Exception {
        NewFrontiersWorldData data = new NewFrontiersWorldDataFixture().data();
        SettlementRecord settlement = data.settlements().getFirst();
        Waypoint waypoint = data.waypoints().getFirst();
        CreateRailwayAdapterImpl adapter = new CreateRailwayAdapterImpl(helper.getLevel().getServer());
        RailwayStationService stations = new RailwayStationService(data, adapter,
                WaypointService.forData(data));
        try {
            stations.register(settlement.id(), waypoint.id(), UUID.randomUUID(),
                    RailwayStationRole.BOTH, 1L);
            helper.fail("unknown Create station was accepted");
        } catch (SettlementDataException expected) {
            helper.succeed();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 400, required = true)
    public static void physicalContainerStagingAndVerifiedDelivery(GameTestHelper helper) throws Exception {
        helper.setBlock(0, 0, 0, Blocks.CHEST);
        Container chest = (Container) helper.getLevel().getBlockEntity(helper.absolutePos(new BlockPos(0, 0, 0)));
        if (chest == null) {
            helper.fail("source chest block entity was not created");
            return;
        }
        chest.setItem(0, new ItemStack(Items.STONE, 4));
        chest.setChanged();

        NewFrontiersWorldDataFixture fixture = new NewFrontiersWorldDataFixture();
        NewFrontiersWorldData data = fixture.data();
        SettlementRecord settlement = data.settlements().getFirst();
        Waypoint source = data.waypoints().get(0);
        Waypoint destination = data.waypoints().get(1);
        UUID sourceCreate = UUID.randomUUID();
        UUID destinationCreate = UUID.randomUUID();
        UUID graph = UUID.randomUUID();
        FakeRailwayAdapter adapter = new FakeRailwayAdapter();
        BlockPos sourcePort = new BlockPos(1, 64, 0);
        BlockPos destinationPort = new BlockPos(21, 64, 0);
        adapter.stations.put(sourceCreate, new CreateRailwayAdapter.StationSnapshot(sourceCreate, "Source",
                Level.OVERWORLD, source.position(), graph, 1, null));
        adapter.stations.put(destinationCreate, new CreateRailwayAdapter.StationSnapshot(destinationCreate,
                "Destination", Level.OVERWORLD, destination.position(), graph, 1, null));
        adapter.ports.put(sourceCreate, new java.util.LinkedHashMap<>(Map.of(sourcePort, new ArrayList<>())));
        adapter.ports.put(destinationCreate, new java.util.LinkedHashMap<>(Map.of(destinationPort, new ArrayList<>())));
        RailwayStationService stations = new RailwayStationService(data, adapter,
                WaypointService.forData(data));
        stations.register(settlement.id(), source.id(), sourceCreate, RailwayStationRole.SOURCE, 1L);
        stations.register(settlement.id(), destination.id(), destinationCreate,
                RailwayStationRole.DESTINATION, 1L);
        RouteSnapshot route = new RouteSnapshot(List.of(source.id(), destination.id()),
                List.of(UUID.randomUUID()), 1.0, 0L, false, java.util.Set.of(), java.util.Set.of());
        LogisticsRequest request = new LogisticsRequest(UUID.randomUUID(), source.id(), destination.id(),
                STONE, 4, 0, 0, 0, "console", 1L, 1L, LogisticsStatus.ROUTE_AVAILABLE, 0, 0L, route, "");
        data.addLogisticsRequest(request);
        RailwayCargoService cargo = new RailwayCargoService(data, adapter, stations,
                helper.getLevel().getServer());
        CargoManifest manifest = cargo.stage(request.id(), helper.absolutePos(new BlockPos(0, 0, 0)), 4, 2L);
        if (!chest.isEmpty()) {
            helper.fail("physical source chest was not emptied");
            return;
        }
        if (manifest.state() != RailwayCargoState.RESERVED || cargo.verifyDestination(manifest.id())) {
            helper.fail("staged cargo was incorrectly treated as delivered");
            return;
        }
        CargoManifest loaded = cargo.poll(manifest.id(), 3L);
        if (loaded.state() != RailwayCargoState.RESERVED) {
            helper.fail("cargo was reported loaded before physical train transfer");
            return;
        }
        UUID trainId = UUID.randomUUID();
        data.updateCargoManifest(loaded.withTrain(trainId, 4L, "test train"));
        adapter.movePackageToTrain(sourceCreate, sourcePort, trainId);
        CargoManifest onTrain = cargo.poll(manifest.id(), 5L);
        if (onTrain.state() != RailwayCargoState.LOADED || onTrain.loadedQuantity() != 4) {
            helper.fail("physical package on train was not loaded");
            return;
        }
        adapter.movePackageToStation(trainId, destinationCreate, destinationPort);
        CargoManifest delivered = cargo.poll(manifest.id(), 6L);
        if (delivered.state() != RailwayCargoState.DELIVERED || delivered.deliveredQuantity() != 4) {
            helper.fail("physical destination package was not delivered");
            return;
        }
        RailwayAssignment assignment = new RailwayAssignment(UUID.randomUUID(), request.id(), trainId,
                manifest.sourceStationId(), manifest.destinationStationId(), manifest.id(),
                RailwayAssignmentStatus.IN_TRANSIT, 1L, 1L, "");
        data.addRailwayAssignment(assignment);
        LogisticsService logistics = LogisticsService.forData(data).withClock(() -> 10L);
        RailwayDeliveryVerifier verifier = new RailwayDeliveryVerifier(data, cargo, logistics);
        if (!verifier.verify(assignment.id(), 7L).delivered()) {
            helper.fail("physical destination package did not verify");
            return;
        }
        if (data.logisticsRequest(request.id()).orElseThrow().status() != LogisticsStatus.DELIVERED) {
            helper.fail("logistics request was not marked delivered after verification");
            return;
        }
        helper.succeed();
    }

    private static final class NewFrontiersWorldDataFixture {
        private final NewFrontiersWorldData data = NewFrontiersWorldData.empty();

        NewFrontiersWorldDataFixture() throws Exception {
            SettlementRecord settlement = new SettlementRecord(UUID.randomUUID(), "Railway GameTest",
                    "newfrontiers:north_american", "newfrontiers:new_world_union", Level.OVERWORLD,
                    new BlockPos(0, 64, 0), SettlementStage.VILLAGE, 4, 0L);
            data.add(settlement);
            data.addWaypoint(new Waypoint(UUID.randomUUID(), "Source", Level.OVERWORLD,
                    new BlockPos(0, 64, 0), settlement.id(), WaypointCategory.STORAGE, true, 0L, 0L, ""));
            data.addWaypoint(new Waypoint(UUID.randomUUID(), "Destination", Level.OVERWORLD,
                    new BlockPos(20, 64, 0), settlement.id(), WaypointCategory.PRODUCTION, true, 0L, 0L, ""));
        }

        NewFrontiersWorldData data() {
            return data;
        }
    }
}

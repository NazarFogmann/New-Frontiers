// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.logistics;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.settlement.SettlementService;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Real-world GameTests for Phase 6 waypoints, routing, logistics and command validation. */
@GameTestHolder(NewFrontiers.MODID)
@PrefixGameTestTemplate(false)
public final class LogisticsGameTests {
    private static final ItemResource WHEAT = ItemResource.of(ResourceLocation.parse("minecraft:wheat"));

    private LogisticsGameTests() {
    }

    private static Waypoint waypoint(GameTestHelper helper, String name, BlockPos position)
            throws Exception {
        Waypoint waypoint = new Waypoint(UUID.randomUUID(), name, helper.getLevel().dimension(),
                position, null, WaypointCategory.GENERIC, true, 0L, 0L, "");
        return waypoint;
    }

    @GameTest(template = "empty", timeoutTicks = 200, required = true)
    public static void waypointAndNetworkPersistAcrossSaveLoad(GameTestHelper helper) throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        Waypoint a = waypoint(helper, "A", new BlockPos(0, 64, 0));
        Waypoint b = waypoint(helper, "B", new BlockPos(16, 64, 0));
        data.addWaypoint(a);
        data.addWaypoint(b);
        NetworkConnection connection = new NetworkConnection(UUID.randomUUID(), a.id(), b.id(),
                TransportModes.ROAD, true, true, 1.5, 8, 20L, "", 1L);
        data.addConnection(connection);

        CompoundTag saved = data.save(new CompoundTag(), null);
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(saved, null);
        if (!a.equals(loaded.waypoint(a.id()).orElse(null))
                || !b.equals(loaded.waypoint(b.id()).orElse(null))
                || !connection.equals(loaded.connection(connection.id()).orElse(null))) {
            helper.fail("waypoint or network connection did not survive save/load");
            return;
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200, required = true)
    public static void routePlanningUsesWorldAssociatedRecords(GameTestHelper helper) throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        Waypoint a = waypoint(helper, "A", new BlockPos(0, 64, 0));
        Waypoint b = waypoint(helper, "B", new BlockPos(16, 64, 0));
        Waypoint c = waypoint(helper, "C", new BlockPos(32, 64, 0));
        data.addWaypoint(a);
        data.addWaypoint(b);
        data.addWaypoint(c);
        data.addConnection(new NetworkConnection(UUID.randomUUID(), a.id(), b.id(), TransportModes.ROAD,
                false, true, 1.0, 0, 10L, "", 0L));
        data.addConnection(new NetworkConnection(UUID.randomUUID(), b.id(), c.id(), TransportModes.ROAD,
                false, true, 2.0, 0, 20L, "", 0L));

        RoutePlan plan = new RoutePlanner(data).plan(a.id(), c.id(), RouteOptions.all());
        if (!plan.isFound() || plan.waypoints().size() != 3 || plan.totalCost() != 3.0
                || plan.estimatedTravelTime().orElseThrow() != 30L) {
            helper.fail("world-associated route plan was incorrect: " + plan);
            return;
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200, required = true)
    public static void logisticsRequestLifecyclePersistsWithoutDelivery(GameTestHelper helper)
            throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        WaypointService waypoints = WaypointService.forData(data);
        NetworkService network = NetworkService.forData(data);
        LogisticsService logistics = LogisticsService.forData(data).withClock(() -> 50L);
        Waypoint a = waypoints.create("A", helper.getLevel().dimension(), new BlockPos(0, 64, 0), null,
                WaypointCategory.STORAGE, 0L);
        Waypoint b = waypoints.create("B", helper.getLevel().dimension(), new BlockPos(16, 64, 0), null,
                WaypointCategory.PRODUCTION, 0L);
        network.connect(a.id(), b.id(), TransportModes.ROAD, 1.0, 0, 20L, true, "", 0L);

        LogisticsRequest request = logistics.create(a.id(), b.id(), WHEAT, 12, "console");
        if (!logistics.plan(request.id()).planned()) {
            helper.fail("logistics request was not planned");
            return;
        }
        CompoundTag saved = data.save(new CompoundTag(), null);
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(saved, null);
        LogisticsRequest restored = loaded.logisticsRequest(request.id()).orElse(null);
        if (restored == null
                || restored.status() != LogisticsStatus.ROUTE_AVAILABLE
                || restored.deliveredQuantity() != 0
                || restored.route() == null
                || restored.isTerminal()) {
            helper.fail("logistics request did not persist as an undelivered planned request");
            return;
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200, required = true)
    public static void waypointCommandsValidateAndCreate(GameTestHelper helper) throws Exception {
        var server = helper.getLevel().getServer();
        SettlementService settlements = SettlementService.load(server);
        WaypointService waypoints = WaypointService.load(settlements);
        NetworkService.load(settlements);
        RouteService.load(settlements);
        LogisticsService.load(settlements);

        String name = "GT_" + Long.toHexString(System.nanoTime());
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),
                "newfrontiers waypoint create " + name + " storage");
        Waypoint waypoint = waypoints.list().stream().filter(w -> w.name().equals(name)).findFirst()
                .orElse(null);
        if (waypoint == null || waypoint.category() != WaypointCategory.STORAGE) {
            helper.fail("waypoint create command did not create a storage waypoint");
            return;
        }

        String invalidName = name + "_bad";
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),
                "newfrontiers waypoint create " + invalidName + " not_a_category");
        boolean invalidCreated = waypoints.list().stream().anyMatch(w -> w.name().equals(invalidName));
        waypoints.remove(waypoint.id());
        if (invalidCreated) {
            helper.fail("invalid waypoint category was not rejected by the command");
            return;
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200, required = true)
    public static void waypointCreationDoesNotLoadChunks(GameTestHelper helper) throws Exception {
        SettlementService settlements = SettlementService.load(helper.getLevel().getServer());
        WaypointService waypoints = WaypointService.load(settlements);
        BlockPos far = new BlockPos(3_000_000, 64, 3_000_000);
        int chunkX = far.getX() >> 4;
        int chunkZ = far.getZ() >> 4;
        if (helper.getLevel().getChunkSource().getChunkNow(chunkX, chunkZ) != null) {
            helper.fail("test chunk was unexpectedly already loaded");
            return;
        }
        Waypoint waypoint = waypoints.create("Far_" + Long.toHexString(System.nanoTime()),
                helper.getLevel().dimension(), far, null, WaypointCategory.GENERIC, 0L);
        boolean loadedAfterCreate = helper.getLevel().getChunkSource().getChunkNow(chunkX, chunkZ) != null;
        waypoints.remove(waypoint.id());
        if (loadedAfterCreate) {
            helper.fail("creating a logical waypoint loaded a chunk");
            return;
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200, required = true)
    public static void planningDoesNotMutatePhysicalInventoryOrStock(GameTestHelper helper)
            throws Exception {
        helper.setBlock(1, 1, 1, Blocks.CHEST);
        BlockPos chestPosition = helper.absolutePos(new BlockPos(1, 1, 1));
        BlockEntity blockEntity = helper.getLevel().getBlockEntity(chestPosition);
        if (!(blockEntity instanceof ChestBlockEntity chest)) {
            helper.fail("test chest block entity was not created");
            return;
        }
        chest.setItem(0, new ItemStack(Items.WHEAT, 5));

        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        WaypointService waypoints = WaypointService.forData(data);
        NetworkService network = NetworkService.forData(data);
        LogisticsService logistics = LogisticsService.forData(data).withClock(() -> 10L);
        Waypoint storage = waypoints.create("Chest", helper.getLevel().dimension(), chestPosition, null,
                WaypointCategory.STORAGE, 0L);
        Waypoint destination = waypoints.create("Destination", helper.getLevel().dimension(),
                chestPosition.offset(16, 0, 0), null, WaypointCategory.PRODUCTION, 0L);
        network.connect(storage.id(), destination.id(), TransportModes.ROAD, 1.0, 0, 10L, true, "", 0L);
        LogisticsRequest request = logistics.create(storage.id(), destination.id(), WHEAT, 5, "console");
        logistics.plan(request.id());

        ItemStack remaining = chest.getItem(0);
        if (remaining.getCount() != 5 || !remaining.is(Items.WHEAT)) {
            helper.fail("logical planning mutated a physical chest inventory");
            return;
        }
        helper.succeed();
    }
}

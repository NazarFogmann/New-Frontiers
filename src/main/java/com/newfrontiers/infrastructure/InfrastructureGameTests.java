// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.infrastructure;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.construction.BlockKind;
import com.newfrontiers.construction.PlacementPolicy;
import com.newfrontiers.construction.ServerConstructionWorld;
import com.newfrontiers.construction.SiteSelector;
import com.newfrontiers.construction.SiteWorld;
import com.newfrontiers.construction.StructureBlueprint;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.logistics.NetworkService;
import com.newfrontiers.logistics.TransportModes;
import com.newfrontiers.logistics.WaypointCategory;
import com.newfrontiers.logistics.WaypointService;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import com.newfrontiers.settlement.SettlementStage;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Real-world GameTests for Phase 7 infrastructure construction and registration. */
@GameTestHolder(NewFrontiers.MODID)
@PrefixGameTestTemplate(false)
public final class InfrastructureGameTests {
    private static final ResourceLocation ROAD_ID = ResourceLocation.parse("newfrontiers:test_road");
    private static final ResourceLocation STORAGE_ID = ResourceLocation.parse("newfrontiers:test_storage");
    private static final ItemResource STONE = ItemResource.of(ResourceLocation.parse("minecraft:stone"));
    private static final ItemResource BARREL = ItemResource.of(ResourceLocation.parse("minecraft:barrel"));

    private InfrastructureGameTests() {
    }

    private static InfrastructureDefinition roadDefinition() {
        StructureBlueprint structure = new StructureBlueprint(new Vec3i(1, 1, 2),
                List.of(new StructureBlueprint.Operation(0, 0, 0, 0, 0, 1, "minecraft:stone", false)));
        return new InfrastructureDefinition(ROAD_ID, "GameTest Road", "", InfrastructureCategory.ROAD,
                SettlementStage.CAMP, Set.of(), Set.of(), PlacementPolicy.AIR_ONLY, "NONE", structure,
                Map.of(STONE, 2), 1, 0, 1, 50, "test", WaypointCategory.TRANSPORT_INTERCHANGE,
                List.of(new BlockPos(0, 0, 0), new BlockPos(0, 0, 1)), TransportModes.ROAD, 1.0,
                null, List.of(), "test");
    }

    private static InfrastructureDefinition storageDefinition() {
        StructureBlueprint structure = new StructureBlueprint(new Vec3i(1, 1, 1),
                List.of(new StructureBlueprint.Operation(0, 0, 0, 0, 0, 0, "minecraft:barrel", false)));
        return new InfrastructureDefinition(STORAGE_ID, "GameTest Storage", "",
                InfrastructureCategory.STORAGE, SettlementStage.CAMP, Set.of(), Set.of(),
                PlacementPolicy.AIR_ONLY, "NONE", structure, Map.of(BARREL, 1), 1, 0, 1, 60,
                "test", WaypointCategory.STORAGE, List.of(new BlockPos(0, 0, 0)), null, 0.0,
                new BlockPos(0, 0, 0), List.of(), "test");
    }

    private static InfrastructureRegistry registry() {
        return InfrastructureRegistry.of(Map.of(ROAD_ID, roadDefinition(), STORAGE_ID, storageDefinition()));
    }

    private static Fixture fixture(GameTestHelper helper, InfrastructureDefinition definition)
            throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID settlementId = UUID.randomUUID();
        data.add(new SettlementRecord(settlementId, "InfraGameTest", "newfrontiers:north_american",
                "newfrontiers:new_world_union", helper.getLevel().dimension(),
                helper.absolutePos(new BlockPos(0, 0, 0)), SettlementStage.CAMP, 1, 0L));
        WaypointService waypoints = WaypointService.forData(data);
        NetworkService network = NetworkService.forData(data);
        InfrastructureService service = InfrastructureService.forData(data,
                new ServerConstructionWorld(helper.getLevel().getServer()), registry(), waypoints, network)
                .withClock(() -> 100L)
                .withLimits(8, 8, 1, 256);
        return new Fixture(data, settlementId, service, waypoints, network);
    }

    private static InfrastructureProject project(GameTestHelper helper, Fixture fixture,
            InfrastructureDefinition definition, BlockPos originRel, BlockPos chestRel,
            InfrastructureProjectStatus status, Map<ItemResource, Integer> consumed, int blockIndex,
            int placed) {
        return new InfrastructureProject(UUID.randomUUID(), fixture.settlementId(), definition.id(),
                definition.version(), definition.category(), helper.getLevel().dimension(),
                helper.absolutePos(originRel), helper.absolutePos(chestRel), status, blockIndex, placed,
                definition.materials(), consumed, 0, -1, null, 1L, 1L, 0L, "", 50);
    }

    @GameTest(template = "empty", timeoutTicks = 200, required = true)
    public static void shippedInfrastructureDefinitionsAreLoaded(GameTestHelper helper) {
        InfrastructureRegistry registry = InfrastructureRegistry.current();
        if (registry.definitions().size() < 3
                || registry.get(ResourceLocation.parse("newfrontiers:packed_road")).isEmpty()
                || registry.get(ResourceLocation.parse("newfrontiers:storage_depot")).isEmpty()
                || registry.get(ResourceLocation.parse("newfrontiers:workshop")).isEmpty()) {
            helper.fail("shipped infrastructure definitions were not loaded");
            return;
        }
        InfrastructureDefinition storage = registry.get(
                ResourceLocation.parse("newfrontiers:storage_depot")).orElseThrow();
        if (storage.containerOffset() == null || storage.minWorkers() != 1) {
            helper.fail("storage depot definition metadata is incorrect");
            return;
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 400, required = true)
    public static void realRoadBuildsFromChestAndRegistersVerifiedLinks(GameTestHelper helper)
            throws Exception {
        helper.setBlock(0, 0, 0, Blocks.CHEST);
        Container chest = (Container) helper.getLevel().getBlockEntity(helper.absolutePos(new BlockPos(0, 0, 0)));
        if (chest == null) {
            helper.fail("chest block entity was not created");
            return;
        }
        chest.setItem(0, new ItemStack(Items.STONE, 2));
        chest.setChanged();

        Fixture fixture = fixture(helper, roadDefinition());
        InfrastructureProject project = project(helper, fixture, roadDefinition(), new BlockPos(1, 0, 1),
                new BlockPos(0, 0, 0), InfrastructureProjectStatus.READY, Map.of(), 0, 0);
        fixture.data().addInfrastructureProject(project);
        fixture.service().advanceProject(project.id(), 8);

        InfrastructureProject completed = fixture.service().project(project.id()).orElseThrow();
        if (completed.status() != InfrastructureProjectStatus.COMPLETED) {
            helper.fail("road project did not complete: " + completed.status() + " " + completed.message());
            return;
        }
        helper.assertBlockPresent(Blocks.STONE, new BlockPos(1, 0, 1));
        helper.assertBlockPresent(Blocks.STONE, new BlockPos(1, 0, 2));
        if (!chest.isEmpty()) {
            helper.fail("chest was not emptied; remaining=" + chest.getItem(0));
            return;
        }
        if (fixture.service().records().size() != 1
                || fixture.waypoints().count() != 2
                || fixture.network().count() != 1) {
            helper.fail("road registration did not create one record, two waypoints and one connection");
            return;
        }
        InfrastructureRecord record = fixture.service().records().getFirst();
        if (record.status() != InfrastructureStatus.OPERATIONAL
                || record.validationStatus() != InfrastructureValidationStatus.VALID) {
            helper.fail("road infrastructure was not registered as validated/operational");
            return;
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 300, required = true)
    public static void insufficientMaterialsPlaceNothing(GameTestHelper helper) throws Exception {
        helper.setBlock(0, 0, 0, Blocks.CHEST);
        Fixture fixture = fixture(helper, roadDefinition());
        InfrastructureProject project = project(helper, fixture, roadDefinition(), new BlockPos(1, 0, 1),
                new BlockPos(0, 0, 0), InfrastructureProjectStatus.READY, Map.of(), 0, 0);
        fixture.data().addInfrastructureProject(project);
        fixture.service().advanceProject(project.id(), 8);

        InfrastructureProject waiting = fixture.service().project(project.id()).orElseThrow();
        if (waiting.status() != InfrastructureProjectStatus.WAITING_FOR_MATERIALS) {
            helper.fail("expected WAITING_FOR_MATERIALS, got " + waiting.status());
            return;
        }
        helper.assertBlockNotPresent(Blocks.STONE, new BlockPos(1, 0, 1));
        helper.assertBlockNotPresent(Blocks.STONE, new BlockPos(1, 0, 2));
        if (!fixture.service().records().isEmpty()) {
            helper.fail("infrastructure record was created without physical construction");
            return;
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 400, required = true)
    public static void partialConstructionResumesAfterSaveLoad(GameTestHelper helper) throws Exception {
        helper.setBlock(0, 0, 0, Blocks.CHEST);
        Container chest = (Container) helper.getLevel().getBlockEntity(helper.absolutePos(new BlockPos(0, 0, 0)));
        chest.setItem(0, new ItemStack(Items.STONE, 2));
        chest.setChanged();

        Fixture fixture = fixture(helper, roadDefinition());
        InfrastructureProject project = project(helper, fixture, roadDefinition(), new BlockPos(1, 0, 1),
                new BlockPos(0, 0, 0), InfrastructureProjectStatus.READY, Map.of(), 0, 0);
        fixture.data().addInfrastructureProject(project);
        fixture.service().advanceProject(project.id(), 1);
        if (fixture.service().project(project.id()).orElseThrow().status()
                != InfrastructureProjectStatus.IN_PROGRESS) {
            helper.fail("first bounded step did not leave the project in progress");
            return;
        }
        CompoundTag saved = fixture.data().save(new CompoundTag(), null);
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(saved, null);
        WaypointService loadedWaypoints = WaypointService.forData(loaded);
        NetworkService loadedNetwork = NetworkService.forData(loaded);
        InfrastructureService loadedService = InfrastructureService.forData(loaded,
                new ServerConstructionWorld(helper.getLevel().getServer()), registry(), loadedWaypoints,
                loadedNetwork).withClock(() -> 200L).withLimits(8, 8, 1, 256);

        loadedService.advanceProject(project.id(), 8);
        InfrastructureProject completed = loadedService.project(project.id()).orElseThrow();
        if (completed.status() != InfrastructureProjectStatus.COMPLETED
                || loadedService.records().size() != 1) {
            helper.fail("reloaded project did not complete exactly once");
            return;
        }
        helper.assertBlockPresent(Blocks.STONE, new BlockPos(1, 0, 1));
        helper.assertBlockPresent(Blocks.STONE, new BlockPos(1, 0, 2));
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 300, required = true)
    public static void playerBlockPreventsOverwrite(GameTestHelper helper) throws Exception {
        helper.setBlock(0, 0, 0, Blocks.CHEST);
        helper.setBlock(1, 0, 1, Blocks.STONE_BRICKS);
        Container chest = (Container) helper.getLevel().getBlockEntity(helper.absolutePos(new BlockPos(0, 0, 0)));
        chest.setItem(0, new ItemStack(Items.STONE, 2));
        chest.setChanged();

        Fixture fixture = fixture(helper, roadDefinition());
        InfrastructureProject project = project(helper, fixture, roadDefinition(), new BlockPos(1, 0, 1),
                new BlockPos(0, 0, 0), InfrastructureProjectStatus.READY, Map.of(), 0, 0);
        fixture.data().addInfrastructureProject(project);
        fixture.service().advanceProject(project.id(), 8);

        helper.assertBlockPresent(Blocks.STONE_BRICKS, new BlockPos(1, 0, 1));
        if (fixture.service().project(project.id()).orElseThrow().status()
                != InfrastructureProjectStatus.PAUSED) {
            helper.fail("project should pause on a player block");
            return;
        }
        if (chest.getItem(0).getCount() != 2) {
            helper.fail("materials were consumed despite the blocked site");
            return;
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 300, required = true)
    public static void unloadedChunkWaitsWithoutForceLoading(GameTestHelper helper) throws Exception {
        Fixture fixture = fixture(helper, roadDefinition());
        BlockPos far = new BlockPos(10_000_000, 64, 10_000_000);
        InfrastructureProject project = new InfrastructureProject(UUID.randomUUID(), fixture.settlementId(),
                roadDefinition().id(), 1, InfrastructureCategory.ROAD, helper.getLevel().dimension(), far,
                far, InfrastructureProjectStatus.READY, 0, 0, roadDefinition().materials(), Map.of(), 0,
                -1, null, 1L, 1L, 0L, "", 50);
        fixture.data().addInfrastructureProject(project);
        fixture.service().advanceProject(project.id(), 8);

        if (fixture.service().project(project.id()).orElseThrow().status()
                != InfrastructureProjectStatus.WAITING_FOR_CHUNK) {
            helper.fail("far project did not wait for a loaded chunk");
            return;
        }
        ServerConstructionWorld world = new ServerConstructionWorld(helper.getLevel().getServer());
        if (world.isChunkLoaded(helper.getLevel().dimension(), far)) {
            helper.fail("infrastructure processing force-loaded a far chunk");
            return;
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 300, required = true)
    public static void storageDepotRequiresARealContainer(GameTestHelper helper) throws Exception {
        helper.setBlock(0, 0, 0, Blocks.CHEST);
        Container chest = (Container) helper.getLevel().getBlockEntity(helper.absolutePos(new BlockPos(0, 0, 0)));
        chest.setItem(0, new ItemStack(Items.BARREL, 1));
        chest.setChanged();

        Fixture fixture = fixture(helper, storageDefinition());
        InfrastructureProject project = project(helper, fixture, storageDefinition(), new BlockPos(1, 0, 1),
                new BlockPos(0, 0, 0), InfrastructureProjectStatus.READY, Map.of(), 0, 0);
        fixture.data().addInfrastructureProject(project);
        fixture.service().advanceProject(project.id(), 8);

        InfrastructureRecord record = fixture.service().records().stream().findFirst().orElse(null);
        if (record == null || record.status() != InfrastructureStatus.OPERATIONAL) {
            helper.fail("storage depot did not register as operational");
            return;
        }
        helper.assertBlockPresent(Blocks.BARREL, new BlockPos(1, 0, 1));
        helper.setBlock(1, 0, 1, Blocks.AIR);
        InfrastructureRecord damaged = fixture.service().validateRecord(record.id());
        if (damaged.status() != InfrastructureStatus.DAMAGED) {
            helper.fail("removing the functional container was not detected");
            return;
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 300, required = true)
    public static void siteSelectionUsesRealTerrain(GameTestHelper helper) {
        for (int x = 0; x <= 8; x++) {
            for (int z = 0; z <= 8; z++) {
                helper.setBlock(x, 0, z, Blocks.STONE);
            }
        }
        BlockPos center = helper.absolutePos(new BlockPos(4, 1, 4));
        ServerConstructionWorld world = new ServerConstructionWorld(helper.getLevel().getServer());
        SiteWorld siteWorld = new SiteWorld() {
            @Override
            public BlockKind kindAt(BlockPos pos) {
                return world.kindAt(helper.getLevel().dimension(), pos);
            }

            @Override
            public int minBuildHeight() {
                return world.minBuildHeight(helper.getLevel().dimension());
            }

            @Override
            public int maxBuildHeight() {
                return world.maxBuildHeight(helper.getLevel().dimension());
            }

            @Override
            public List<BlockPos> occupiedPositions() {
                return List.of(center);
            }
        };
        SiteSelector.Candidate candidate = SiteSelector.select(center, new Vec3i(1, 1, 1),
                        PlacementPolicy.AIR_ONLY,
                        new SiteSelector.Constraints(8, 1, 256, 6, 8, 16), siteWorld)
                .orElse(null);
        if (candidate == null) {
            helper.fail("no site was found on the real flat platform");
            return;
        }
        if (world.kindAt(helper.getLevel().dimension(), candidate.origin()) != BlockKind.AIR) {
            helper.fail("selected site is not air");
            return;
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 300, required = true)
    public static void infrastructureCommandsCreateAndCancelAProject(GameTestHelper helper) throws Exception {
        var server = helper.getLevel().getServer();
        SettlementService settlements = SettlementService.load(server);
        WaypointService waypoints = WaypointService.load(settlements);
        NetworkService network = NetworkService.load(settlements);
        InfrastructureService service = InfrastructureService.forData(settlements.worldData(),
                new ServerConstructionWorld(server), InfrastructureRegistry.current(), waypoints, network)
                .withLimits(8, 8, 1, 256);
        SettlementRecord settlement = service.data().settlements().stream().findFirst().orElse(null);
        if (settlement == null) {
            settlement = settlements.create("InfraCommandTest", "north_american",
                    helper.getLevel().dimension(), helper.absolutePos(new BlockPos(0, 0, 0)), 0L);
        }
        if (settlement == null) {
            helper.fail("command test needs at least one settlement");
            return;
        }
        for (InfrastructureProject existing : service.projects()) {
            if (existing.settlementId().equals(settlement.id()) && !existing.status().isTerminal()) {
                service.cancel(existing.id());
            }
        }
        int before = service.projects().size();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),
                "newfrontiers infrastructure project create " + settlement.id()
                        + " newfrontiers:packed_road");
        if (service.projects().size() != before + 1) {
            helper.fail("infrastructure project create command did not create a project");
            return;
        }
        int unknownBefore = service.projects().size();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),
                "newfrontiers infrastructure project create " + settlement.id()
                        + " newfrontiers:absent_definition");
        if (service.projects().size() != unknownBefore) {
            helper.fail("unknown definition command created a project");
            return;
        }
        for (InfrastructureProject project : service.projects()) {
            if (project.settlementId().equals(settlement.id()) && !project.status().isTerminal()) {
                service.cancel(project.id());
            }
        }
        helper.succeed();
    }

    private record Fixture(NewFrontiersWorldData data, UUID settlementId, InfrastructureService service,
            WaypointService waypoints, NetworkService network) {
    }
}

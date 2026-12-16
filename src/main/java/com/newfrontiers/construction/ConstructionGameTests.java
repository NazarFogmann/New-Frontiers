// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Real-world GameTests for the bounded construction executor.
 *
 * <p>These tests run in a Minecraft server world. They place a real chest, insert real items, run
 * the same {@link ProjectExecutor} used by the server and assert on real blocks and the real
 * container. This complements the fake-world unit tests.</p>
 */
@GameTestHolder(NewFrontiers.MODID)
@PrefixGameTestTemplate(false)
public final class ConstructionGameTests {
    private static final ResourceLocation TEST_BUILDING =
            ResourceLocation.parse("newfrontiers:gametest_house");

    private ConstructionGameTests() {
    }

    @GameTest(template = "empty", timeoutTicks = 400, required = true)
    public static void constructionConsumesRealChestMaterials(GameTestHelper helper) throws Exception {
        BlockPos chestRel = new BlockPos(0, 0, 0);
        BlockPos originRel = new BlockPos(1, 0, 1);
        helper.setBlock(chestRel, Blocks.CHEST);

        BlockPos chestAbs = helper.absolutePos(chestRel);
        Container container = (Container) helper.getLevel().getBlockEntity(chestAbs);
        if (container == null) {
            helper.fail("chest block entity was not created");
            return;
        }
        container.setItem(0, new ItemStack(Items.OAK_PLANKS, 2));
        container.setChanged();

        Fixture fixture = fixture(helper);
        ConstructionProject project = project(helper, fixture, originRel, chestRel);
        fixture.data().addProject(project);
        BuildingRegistry registry = BuildingRegistry.of(Map.of(TEST_BUILDING, definition()));

        ProjectExecutor.StepResult result = new ProjectExecutor().step(
                fixture.data(), new ServerConstructionWorld(helper.getLevel().getServer()), registry,
                project, 1L, 8);

        if (!result.completed()) {
            helper.fail("project did not complete: " + result.message());
            return;
        }
        helper.assertBlockPresent(Blocks.OAK_PLANKS, originRel);
        helper.assertBlockPresent(Blocks.OAK_PLANKS, originRel.offset(1, 0, 0));
        if (!container.isEmpty()) {
            helper.fail("chest was not emptied; remaining=" + container.getItem(0));
            return;
        }
        if (result.project().consumedMaterials().get(ItemResource.of(
                ResourceLocation.parse("minecraft:oak_planks"))) != 2) {
            helper.fail("consumed material map is not exactly 2 oak planks");
            return;
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 400, required = true)
    public static void insufficientMaterialsPlaceNothing(GameTestHelper helper) throws Exception {
        BlockPos chestRel = new BlockPos(0, 0, 0);
        BlockPos originRel = new BlockPos(1, 0, 1);
        helper.setBlock(chestRel, Blocks.CHEST);

        Fixture fixture = fixture(helper);
        ConstructionProject project = project(helper, fixture, originRel, chestRel);
        fixture.data().addProject(project);
        BuildingRegistry registry = BuildingRegistry.of(Map.of(TEST_BUILDING, definition()));

        ProjectExecutor.StepResult result = new ProjectExecutor().step(
                fixture.data(), new ServerConstructionWorld(helper.getLevel().getServer()), registry,
                project, 1L, 8);

        if (result.completed() || !result.waitingForMaterials()) {
            helper.fail("expected WAITING_FOR_MATERIALS, got " + result.project().status());
            return;
        }
        helper.assertBlockNotPresent(Blocks.OAK_PLANKS, originRel);
        helper.assertBlockNotPresent(Blocks.OAK_PLANKS, originRel.offset(1, 0, 0));
        if (!result.project().consumedMaterials().isEmpty()) {
            helper.fail("materials were consumed without placement");
            return;
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 400, required = true)
    public static void stagedConstructionPlacesOneBlockPerStep(GameTestHelper helper) throws Exception {
        BlockPos chestRel = new BlockPos(0, 0, 0);
        BlockPos originRel = new BlockPos(1, 0, 1);
        helper.setBlock(chestRel, Blocks.CHEST);
        Container container = (Container) helper.getLevel().getBlockEntity(helper.absolutePos(chestRel));
        if (container == null) {
            helper.fail("chest block entity was not created");
            return;
        }
        container.setItem(0, new ItemStack(Items.OAK_PLANKS, 2));
        container.setChanged();

        Fixture fixture = fixture(helper);
        ConstructionProject project = project(helper, fixture, originRel, chestRel);
        fixture.data().addProject(project);
        BuildingRegistry registry = BuildingRegistry.of(Map.of(TEST_BUILDING, definition()));
        ServerConstructionWorld world = new ServerConstructionWorld(helper.getLevel().getServer());

        ProjectExecutor.StepResult first = new ProjectExecutor().step(
                fixture.data(), world, registry, project, 1L, 1);
        if (first.completed() || first.placed() != 1 || first.project().blockIndex() != 1) {
            helper.fail("first bounded step did not place exactly one block");
            return;
        }
        helper.assertBlockPresent(Blocks.OAK_PLANKS, originRel);
        helper.assertBlockNotPresent(Blocks.OAK_PLANKS, originRel.offset(1, 0, 0));
        if (container.getItem(0).getCount() != 1) {
            helper.fail("first step did not consume exactly one plank");
            return;
        }

        ProjectExecutor.StepResult second = new ProjectExecutor().step(
                fixture.data(), world, registry, first.project(), 2L, 1);
        if (!second.completed()) {
            helper.fail("second bounded step did not complete the project");
            return;
        }
        helper.assertBlockPresent(Blocks.OAK_PLANKS, originRel.offset(1, 0, 0));
        if (!container.isEmpty()) {
            helper.fail("chest should be empty after two bounded steps");
            return;
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 400, required = true)
    public static void playerBlockPreventsOverwrite(GameTestHelper helper) throws Exception {
        BlockPos chestRel = new BlockPos(0, 0, 0);
        BlockPos originRel = new BlockPos(1, 0, 1);
        helper.setBlock(chestRel, Blocks.CHEST);
        helper.setBlock(originRel, Blocks.STONE);
        Container container = (Container) helper.getLevel().getBlockEntity(helper.absolutePos(chestRel));
        if (container == null) {
            helper.fail("chest block entity was not created");
            return;
        }
        container.setItem(0, new ItemStack(Items.OAK_PLANKS, 2));
        container.setChanged();

        Fixture fixture = fixture(helper);
        ConstructionProject project = project(helper, fixture, originRel, chestRel);
        fixture.data().addProject(project);
        BuildingRegistry registry = BuildingRegistry.of(Map.of(TEST_BUILDING, definition()));

        ProjectExecutor.StepResult result = new ProjectExecutor().step(
                fixture.data(), new ServerConstructionWorld(helper.getLevel().getServer()), registry,
                project, 1L, 8);

        if (result.completed() || !result.blocked()) {
            helper.fail("executor should pause, not overwrite a player block");
            return;
        }
        helper.assertBlockPresent(Blocks.STONE, originRel);
        if (container.getItem(0).getCount() != 2) {
            helper.fail("materials were consumed despite the obstructed site");
            return;
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200, required = true)
    public static void invalidSiteIsRejectedBySiteSelector(GameTestHelper helper) {
        BlockPos groundRel = new BlockPos(1, 0, 1);
        BlockPos obstructionRel = new BlockPos(1, 1, 1);
        helper.setBlock(groundRel, Blocks.STONE);
        helper.setBlock(obstructionRel, Blocks.STONE);
        BlockPos center = helper.absolutePos(obstructionRel);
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
        };
        var result = SiteSelector.select(center, new net.minecraft.core.Vec3i(1, 1, 1),
                PlacementPolicy.AIR_ONLY,
                new SiteSelector.Constraints(1, 1, 1, 0, 0, 0), siteWorld);
        if (result.isPresent()) {
            helper.fail("obstructed live site was accepted");
            return;
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200, required = true)
    public static void farProjectDoesNotLoadChunk(GameTestHelper helper) throws Exception {
        BlockPos far = new BlockPos(10_000_000, 64, 10_000_000);
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID settlementId = UUID.randomUUID();
        data.add(new SettlementRecord(settlementId, "Far", "newfrontiers:north_american",
                "newfrontiers:new_world_union", helper.getLevel().dimension(), far,
                SettlementStage.CAMP, 1, 0));
        ConstructionProject project = new ConstructionProject(UUID.randomUUID(), settlementId,
                TEST_BUILDING, helper.getLevel().dimension(), far, far, ProjectStatus.READY, 0,
                definition().materials(), Map.of(), 1L, 1L, "", 100);
        data.addProject(project);
        BuildingRegistry registry = BuildingRegistry.of(Map.of(TEST_BUILDING, definition()));
        ServerConstructionWorld world = new ServerConstructionWorld(helper.getLevel().getServer());

        if (world.isChunkLoaded(helper.getLevel().dimension(), far)) {
            helper.fail("far chunk was unexpectedly loaded before the test");
            return;
        }
        ProjectExecutor.StepResult result = new ProjectExecutor().step(
                data, world, registry, project, 2L, 8);
        if (result.completed() || !result.blocked()) {
            helper.fail("project at an unloaded chunk should be blocked, not completed");
            return;
        }
        if (world.isChunkLoaded(helper.getLevel().dimension(), far)) {
            helper.fail("construction loaded a far chunk");
            return;
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200, required = true)
    public static void constructionAdapterNeverForcesChunks(GameTestHelper helper) {
        ServerConstructionWorld world = new ServerConstructionWorld(helper.getLevel().getServer());
        BlockPos far = new BlockPos(10_000_000, 64, 10_000_000);
        if (world.isChunkLoaded(helper.getLevel().dimension(), far)) {
            helper.fail("far test position was unexpectedly loaded; test cannot distinguish force-loading");
            return;
        }
        if (world.kindAt(helper.getLevel().dimension(), far) != BlockKind.UNLOADED) {
            helper.fail("unloaded chunk must classify as UNLOADED");
            return;
        }
        helper.succeed();
    }

    @GameTest(template = "gametest_large_empty", timeoutTicks = 400, required = true)
    public static void multiSourceRealChestsBuildSlotHeavyBedStructure(GameTestHelper helper) throws Exception {
        BlockPos chestARel = new BlockPos(0, 0, 0);
        BlockPos chestBRel = new BlockPos(0, 0, 4);
        BlockPos originRel = new BlockPos(2, 0, 2);
        helper.setBlock(chestARel, Blocks.CHEST);
        helper.setBlock(chestBRel, Blocks.CHEST);
        Container chestA = (Container) helper.getLevel().getBlockEntity(helper.absolutePos(chestARel));
        Container chestB = (Container) helper.getLevel().getBlockEntity(helper.absolutePos(chestBRel));
        if (chestA == null || chestB == null) {
            helper.fail("chest block entities were not created");
            return;
        }
        for (int i = 0; i < 14; i++) {
            chestA.setItem(i, new ItemStack(Items.RED_BED, 1));
            chestB.setItem(i, new ItemStack(Items.RED_BED, 1));
        }
        chestA.setChanged();
        chestB.setChanged();

        ResourceLocation id = ResourceLocation.parse("newfrontiers:gametest_bed_block");
        BuildingDefinition def = bedDefinition(id);
        Fixture fixture = fixture(helper);
        installWarehouse(fixture, helper, chestARel, chestBRel);
        ConstructionProject project = new ConstructionProject(UUID.randomUUID(), fixture.settlementId(), id,
                helper.getLevel().dimension(), helper.absolutePos(originRel), helper.absolutePos(chestARel),
                ProjectStatus.PLANNED, 0, def.materials(), Map.of(), 1L, 1L, "", 100, true, List.of());
        BuildingRegistry registry = BuildingRegistry.of(Map.of(id, def));
        ServerConstructionWorld world = new ServerConstructionWorld(helper.getLevel().getServer());
        project = MaterialSupply.initialReservation(fixture.data(), world, registry, project, 1L);
        if (project.status() != ProjectStatus.READY || project.reservations().isEmpty()) {
            helper.fail("multi-source reservation did not claim both chests: " + project.status() + " " + project.message());
            return;
        }
        if (MaterialSupply.sourceCount(project.reservations()) != 2) {
            helper.fail("expected reservations from two real chests, got "
                    + MaterialSupply.sourceCount(project.reservations()));
            return;
        }
        fixture.data().addProject(project);
        ProjectExecutor.StepResult result = new ProjectExecutor().step(
                fixture.data(), world, registry, project, 2L, 64);
        if (!result.completed()) {
            helper.fail("slot-heavy project did not complete: " + result.message());
            return;
        }
        if (!chestA.isEmpty() || !chestB.isEmpty()) {
            helper.fail("multi-source chests were not both emptied");
            return;
        }
        ItemResource bed = ItemResource.of(ResourceLocation.parse("minecraft:red_bed"));
        if (result.project().consumedMaterials().getOrDefault(bed, 0) != 28) {
            helper.fail("expected consumption of exactly 28 red bed items");
            return;
        }
        helper.assertBlockPresent(Blocks.RED_BED, originRel);
        helper.assertBlockPresent(Blocks.RED_BED, originRel.offset(0, 0, 1));
        helper.assertBlockPresent(Blocks.RED_BED, originRel.offset(6, 1, 1));
        helper.succeed();
    }

    @GameTest(template = "gametest_large_empty", timeoutTicks = 400, required = true)
    public static void multiSourceCompetingProjectsDoNotDoubleClaim(GameTestHelper helper) throws Exception {
        BlockPos chestARel = new BlockPos(0, 0, 0);
        BlockPos chestBRel = new BlockPos(1, 0, 0);
        BlockPos originARel = new BlockPos(2, 0, 2);
        BlockPos originBRel = new BlockPos(6, 0, 2);
        helper.setBlock(chestARel, Blocks.CHEST);
        helper.setBlock(chestBRel, Blocks.CHEST);
        Container chestA = (Container) helper.getLevel().getBlockEntity(helper.absolutePos(chestARel));
        Container chestB = (Container) helper.getLevel().getBlockEntity(helper.absolutePos(chestBRel));
        if (chestA == null || chestB == null) {
            helper.fail("chest block entities were not created");
            return;
        }
        chestA.setItem(0, new ItemStack(Items.OAK_PLANKS, 1));
        chestB.setItem(0, new ItemStack(Items.OAK_PLANKS, 1));
        chestA.setChanged();
        chestB.setChanged();

        Fixture fixture = fixture(helper);
        installWarehouse(fixture, helper, chestARel, chestBRel);
        BuildingRegistry registry = BuildingRegistry.of(Map.of(TEST_BUILDING, definition()));
        ServerConstructionWorld world = new ServerConstructionWorld(helper.getLevel().getServer());
        ConstructionProject first = new ConstructionProject(UUID.randomUUID(), fixture.settlementId(),
                TEST_BUILDING, helper.getLevel().dimension(), helper.absolutePos(originARel),
                helper.absolutePos(chestARel), ProjectStatus.PLANNED, 0, definition().materials(),
                Map.of(), 1L, 1L, "", 100, true, List.of());
        first = MaterialSupply.initialReservation(fixture.data(), world, registry, first, 1L);
        if (first.status() != ProjectStatus.READY) {
            helper.fail("first project did not reserve both chests: " + first.message());
            return;
        }
        fixture.data().addProject(first);
        ConstructionProject second = new ConstructionProject(UUID.randomUUID(), fixture.settlementId(),
                TEST_BUILDING, helper.getLevel().dimension(), helper.absolutePos(originBRel),
                helper.absolutePos(chestBRel), ProjectStatus.PLANNED, 0, definition().materials(),
                Map.of(), 2L, 2L, "", 100, true, List.of());
        second = MaterialSupply.initialReservation(fixture.data(), world, registry, second, 2L);
        if (second.status() != ProjectStatus.WAITING_FOR_MATERIALS || !second.reservations().isEmpty()) {
            helper.fail("second project double-reserved the same physical items");
            return;
        }
        fixture.data().addProject(second);
        ProjectExecutor.StepResult done = new ProjectExecutor().step(
                fixture.data(), world, registry, first, 3L, 8);
        if (!done.completed() || !chestA.isEmpty() || !chestB.isEmpty()) {
            helper.fail("first project did not consume exactly the reserved chest items: " + done.message());
            return;
        }
        helper.assertBlockPresent(Blocks.OAK_PLANKS, originARel);
        if (resultReservations(second)) {
            helper.fail("waiting second project unexpectedly has reservations");
            return;
        }
        helper.succeed();
    }

    private static boolean resultReservations(ConstructionProject project) {
        return !project.reservations().isEmpty();
    }

    private static BuildingDefinition bedDefinition(ResourceLocation id) {
        List<StructureBlueprint.Operation> ops = new java.util.ArrayList<>();
        for (int x = 0; x < 7; x++) {
            for (int y = 0; y < 2; y++) {
                ops.add(new StructureBlueprint.Operation(x, y, 0, x, y, 0,
                        "minecraft:red_bed[facing=south,part=foot]", false));
                ops.add(new StructureBlueprint.Operation(x, y, 1, x, y, 1,
                        "minecraft:red_bed[facing=south,part=head]", false));
            }
        }
        StructureBlueprint structure = new StructureBlueprint(new Vec3i(7, 2, 2), ops);
        return new BuildingDefinition(id, "GameTest Bed Block", "", SettlementStage.CAMP,
                Set.of(), Set.of(), structure, Map.of(ItemResource.of(ResourceLocation.parse("minecraft:red_bed")), 28),
                BuildingCategory.HOUSING, PlacementPolicy.AIR_ONLY, "test", true, false,
                null, "GameTest", 1, 100);
    }

    private record Fixture(NewFrontiersWorldData data, UUID settlementId) {
    }

    private static void installWarehouse(Fixture fixture, GameTestHelper helper, BlockPos... chests)
            throws Exception {
        java.util.List<BlockPos> containers = new java.util.ArrayList<>();
        for (BlockPos chest : chests) {
            containers.add(helper.absolutePos(chest));
        }
        fixture.data().putCentralWarehouse(new CentralWarehouse(fixture.settlementId(), TEST_BUILDING, null,
                helper.getLevel().dimension(), helper.absolutePos(new BlockPos(0, 0, 0)), containers,
                CentralWarehouse.Status.ACTIVE, "gametest staged physical warehouse", 0L));
    }

    private static BuildingDefinition definition() {
        ResourceLocation planks = ResourceLocation.parse("minecraft:oak_planks");
        StructureBlueprint structure = new StructureBlueprint(new Vec3i(3, 1, 3), List.of(
                new StructureBlueprint.Operation(0, 0, 0, 0, 0, 0, "minecraft:oak_planks", false),
                new StructureBlueprint.Operation(1, 0, 0, 1, 0, 0, "minecraft:oak_planks", false)));
        return new BuildingDefinition(TEST_BUILDING, "GameTest House", "", SettlementStage.CAMP,
                Set.of(), Set.of(), structure, Map.of(ItemResource.of(planks), 2),
                BuildingCategory.HOUSING, PlacementPolicy.AIR_ONLY, "test", true, false,
                null, "GameTest", 1, 100);
    }

    private static Fixture fixture(GameTestHelper helper) throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID settlementId = UUID.randomUUID();
        data.add(new SettlementRecord(settlementId, "GameTest", "newfrontiers:north_american",
                "newfrontiers:new_world_union", helper.getLevel().dimension(),
                helper.absolutePos(new BlockPos(0, 0, 0)), SettlementStage.CAMP, 1, 0));
        return new Fixture(data, settlementId);
    }

    private static ConstructionProject project(
            GameTestHelper helper, Fixture fixture, BlockPos originRel, BlockPos chestRel) {
        return new ConstructionProject(UUID.randomUUID(), fixture.settlementId(), TEST_BUILDING,
                helper.getLevel().dimension(), helper.absolutePos(originRel), helper.absolutePos(chestRel),
                ProjectStatus.READY, 0, definition().materials(), Map.of(), 1L, 1L, "", 100);
    }
}

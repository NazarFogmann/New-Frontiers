// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.world;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.cartography.FactionTerritory;
import com.newfrontiers.construction.BuildingDefinition;
import com.newfrontiers.construction.BuildingInstance;
import com.newfrontiers.construction.BuildingRegistry;
import com.newfrontiers.construction.CentralWarehouse;
import com.newfrontiers.construction.ProjectStatus;
import com.newfrontiers.construction.ServerConstructionWorld;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.persistence.ProductionSiteRecord;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.npc.NpcService;
import com.newfrontiers.production.ProductionDefinition;
import com.newfrontiers.production.ProductionRegistry;
import com.newfrontiers.production.ProductionSiteService;
import com.newfrontiers.production.ProductionStructureValidator;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import com.newfrontiers.settlement.SettlementStage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Generation 2.9 GameTests for production-site workforce, production, delivery and receipts. */
@GameTestHolder(NewFrontiers.MODID)
@PrefixGameTestTemplate(false)
public final class Generation29ProductionGameTests {
    private Generation29ProductionGameTests() {
    }

    @GameTest(template = "gametest_large_empty", timeoutTicks = 120, required = true)
    public static void productionSiteCreatesWorkersProducesDeliversAndReplaysIdempotently(
            GameTestHelper helper) throws Exception {
        NewFrontiersWorldData data = SettlementService.current().orElseThrow().worldData();
        NpcService npcService = NpcService.current().orElseThrow();
        ServerLevel level = helper.getLevel();
        BlockPos sitePos = helper.absolutePos(new BlockPos(4, 2, 4));
        BlockPos center = helper.absolutePos(new BlockPos(1, 2, 1));
        UUID settlementId = UUID.randomUUID();
        UUID territoryId = UUID.randomUUID();
        UUID siteId = UUID.randomUUID();
        try {
            data.add(new SettlementRecord(settlementId, "GT Production", "newfrontiers:north_american",
                    "newfrontiers:new_world_union", level.dimension(), center, SettlementStage.CAMP,
                    0, 0L));
            data.ensureEconomy(settlementId);
            data.putFactionTerritory(new FactionTerritory(territoryId, "newfrontiers:new_world_union",
                    level.dimension().location().toString(),
                    List.of(FactionTerritory.chunkKey(sitePos.getX() >> 4, sitePos.getZ() >> 4)),
                    1L, 0L, 0L, true, "gametest"));
            ProductionRegistry registry = ProductionRegistry.current();
            if (registry.definitions().isEmpty()) {
                registry = ProductionRegistry.load(level.getServer().getResourceManager());
                ProductionRegistry.install(registry);
            }
            ProductionDefinition wheat = registry.get(ResourceLocation.parse("newfrontiers:wheat_farm"))
                    .orElseThrow();
            data.addProductionSite(new ProductionSiteRecord(siteId, wheat.id(),
                    level.dimension().location().toString(), sitePos, wheat.allowedBuildingIds().getFirst(),
                    0, "newfrontiers:new_world_union", settlementId, "newfrontiers:north_american",
                    ProductionSiteRecord.Status.ACTIVE, 1, 1, "", List.of(),
                    wheat.dormitoryCapacity(), wheat.workplaceJobs(), wheat.storageCapacity(), Map.of(),
                    0L, 0L, 0L, 0L, 0L, -1L, 0L, 0L, "gametest"));
            // Real loaded-bed validation: place the two required beds for the first two workers
            // at the blueprinted offsets (foot z=2, head z=3, facing south).
            level.setBlockAndUpdate(sitePos.offset(2, 1, 2), net.minecraft.world.level.block.Blocks.RED_BED
                    .defaultBlockState().setValue(net.minecraft.world.level.block.BedBlock.PART,
                            net.minecraft.world.level.block.state.properties.BedPart.FOOT)
                    .setValue(net.minecraft.world.level.block.BedBlock.FACING,
                            net.minecraft.core.Direction.SOUTH));
            level.setBlockAndUpdate(sitePos.offset(2, 1, 3), net.minecraft.world.level.block.Blocks.RED_BED
                    .defaultBlockState().setValue(net.minecraft.world.level.block.BedBlock.PART,
                            net.minecraft.world.level.block.state.properties.BedPart.HEAD)
                    .setValue(net.minecraft.world.level.block.BedBlock.FACING,
                            net.minecraft.core.Direction.SOUTH));
            level.setBlockAndUpdate(sitePos.offset(4, 1, 2), net.minecraft.world.level.block.Blocks.RED_BED
                    .defaultBlockState().setValue(net.minecraft.world.level.block.BedBlock.PART,
                            net.minecraft.world.level.block.state.properties.BedPart.FOOT)
                    .setValue(net.minecraft.world.level.block.BedBlock.FACING,
                            net.minecraft.core.Direction.SOUTH));
            level.setBlockAndUpdate(sitePos.offset(4, 1, 3), net.minecraft.world.level.block.Blocks.RED_BED
                    .defaultBlockState().setValue(net.minecraft.world.level.block.BedBlock.PART,
                            net.minecraft.world.level.block.state.properties.BedPart.HEAD)
                    .setValue(net.minecraft.world.level.block.BedBlock.FACING,
                            net.minecraft.core.Direction.SOUTH));
            AtomicLong time = new AtomicLong(24_000L);
            ProductionSiteService service = new ProductionSiteService(data, registry, time::get,
                    level.getServer(), null).configureLimits(8, 3);
            service.runPass();

            ProductionSiteRecord after = data.productionSite(siteId).orElseThrow();
            ItemResource wheatItem = ItemResource.parse("minecraft:wheat");
            if (after.workerNpcIds().size() != 2) {
                helper.fail("expected bounded 2-worker creation on first pass, got "
                        + after.workerNpcIds().size());
                return;
            }
            if (after.lastProcessedDay() != 1L || after.lastTransferDay() != 1L
                    || after.inventoryTotal() != 0L) {
                helper.fail("production/delivery did not complete for day 1: " + after);
                return;
            }
            long credited = data.economy(settlementId).orElseThrow().ledger().balance(wheatItem);
            if (credited != 12L) {
                helper.fail("expected 12 wheat credited by 2 workers, got " + credited);
                return;
            }

            service.runPass();
            long replay = data.economy(settlementId).orElseThrow().ledger().balance(wheatItem);
            ProductionSiteRecord replayed = data.productionSite(siteId).orElseThrow();
            if (replay != credited
                    || replayed.workerNpcIds().size() > wheat.workplaceJobs()
                    || !replayed.workerNpcIds().stream().allMatch(id -> data.npc(id).isPresent())
                    || replayed.workerNpcIds().stream().distinct().count()
                            != replayed.workerNpcIds().size()) {
                helper.fail("replayed pass duplicated production or workers: balance=" + replay
                        + " workers=" + replayed.workerNpcIds().size());
                return;
            }
            helper.succeed();
        } finally {
            try {
                npcService.deleteForSettlement(settlementId, level.getServer());
            } catch (Exception ignored) {
            }
            try {
                data.remove(settlementId);
            } catch (Exception ignored) {
            }
            try {
                data.removeFactionTerritory(territoryId);
            } catch (Exception ignored) {
            }
        }
    }

    @GameTest(template = "gametest_large_empty", timeoutTicks = 120, required = true)
    public static void lavaLakeProducesExactlyOnePointFiveCoalMine(GameTestHelper helper)
            throws Exception {
        NewFrontiersWorldData data = SettlementService.current().orElseThrow().worldData();
        NpcService npcService = NpcService.current().orElseThrow();
        ServerLevel level = helper.getLevel();
        BlockPos coalPos = helper.absolutePos(new BlockPos(1, 2, 1));
        BlockPos lavaPos = helper.absolutePos(new BlockPos(1, 2, 6));
        UUID settlementId = UUID.randomUUID();
        UUID territoryId = UUID.randomUUID();
        UUID coalSiteId = UUID.randomUUID();
        UUID lavaSiteId = UUID.randomUUID();
        try {
            data.add(new SettlementRecord(settlementId, "GT Multiplier", "newfrontiers:north_american",
                    "newfrontiers:new_world_union", level.dimension(), coalPos, SettlementStage.CAMP,
                    0, 0L));
            data.ensureEconomy(settlementId);
            data.putFactionTerritory(new FactionTerritory(territoryId, "newfrontiers:new_world_union",
                    level.dimension().location().toString(),
                    List.of(FactionTerritory.chunkKey(coalPos.getX() >> 4, coalPos.getZ() >> 4),
                            FactionTerritory.chunkKey(lavaPos.getX() >> 4, lavaPos.getZ() >> 4)),
                    1L, 0L, 0L, true, "gametest"));
            ProductionRegistry registry = ProductionRegistry.current();
            if (registry.definitions().isEmpty()) {
                registry = ProductionRegistry.load(level.getServer().getResourceManager());
                ProductionRegistry.install(registry);
            }
            ProductionDefinition coal = registry.get(ResourceLocation.parse("newfrontiers:coal_mine"))
                    .orElseThrow();
            ProductionDefinition lava = registry.get(ResourceLocation.parse("newfrontiers:lava_lake"))
                    .orElseThrow();
            UUID coalWorker = UUID.randomUUID();
            UUID lavaWorker = UUID.randomUUID();
            data.addNpc(new com.newfrontiers.npc.NpcRecord(coalWorker, settlementId, "Coal Worker",
                    "newfrontiers:north_american", "newfrontiers:new_world_union", "newfrontiers:miner",
                    level.dimension(), coalPos, coalPos, com.newfrontiers.npc.NpcNeeds.initial(),
                    com.newfrontiers.npc.NpcLifeState.ALIVE, null, 0L));
            data.addNpc(new com.newfrontiers.npc.NpcRecord(lavaWorker, settlementId, "Lava Worker",
                    "newfrontiers:north_american", "newfrontiers:new_world_union", "newfrontiers:miner",
                    level.dimension(), lavaPos, lavaPos, com.newfrontiers.npc.NpcNeeds.initial(),
                    com.newfrontiers.npc.NpcLifeState.ALIVE, null, 0L));
            // Real bed blocks for each site's first dormitory slot.
            level.setBlockAndUpdate(coalPos.offset(2, 1, 3), Blocks.RED_BED.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.BedBlock.PART,
                            net.minecraft.world.level.block.state.properties.BedPart.FOOT)
                    .setValue(net.minecraft.world.level.block.BedBlock.FACING,
                            net.minecraft.core.Direction.SOUTH));
            level.setBlockAndUpdate(coalPos.offset(2, 1, 4), Blocks.RED_BED.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.BedBlock.PART,
                            net.minecraft.world.level.block.state.properties.BedPart.HEAD)
                    .setValue(net.minecraft.world.level.block.BedBlock.FACING,
                            net.minecraft.core.Direction.SOUTH));
            level.setBlockAndUpdate(lavaPos.offset(2, 1, 3), Blocks.RED_BED.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.BedBlock.PART,
                            net.minecraft.world.level.block.state.properties.BedPart.FOOT)
                    .setValue(net.minecraft.world.level.block.BedBlock.FACING,
                            net.minecraft.core.Direction.SOUTH));
            level.setBlockAndUpdate(lavaPos.offset(2, 1, 4), Blocks.RED_BED.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.BedBlock.PART,
                            net.minecraft.world.level.block.state.properties.BedPart.HEAD)
                    .setValue(net.minecraft.world.level.block.BedBlock.FACING,
                            net.minecraft.core.Direction.SOUTH));
            data.addProductionSite(new ProductionSiteRecord(coalSiteId, coal.id(),
                    level.dimension().location().toString(), coalPos, coal.allowedBuildingIds().getFirst(),
                    0, "newfrontiers:new_world_union", settlementId, "newfrontiers:north_american",
                    ProductionSiteRecord.Status.ACTIVE, 1, 1, "", List.of(coalWorker),
                    coal.dormitoryCapacity(), coal.workplaceJobs(), coal.storageCapacity(), Map.of(),
                    0L, 0L, 0L, 0L, 0L, -1L, 0L, 0L, "gametest"));
            data.addProductionSite(new ProductionSiteRecord(lavaSiteId, lava.id(),
                    level.dimension().location().toString(), lavaPos, lava.allowedBuildingIds().getFirst(),
                    0, "newfrontiers:new_world_union", settlementId, "newfrontiers:north_american",
                    ProductionSiteRecord.Status.ACTIVE, 1, 1, "", List.of(lavaWorker),
                    lava.dormitoryCapacity(), lava.workplaceJobs(), lava.storageCapacity(), Map.of(),
                    0L, 0L, 0L, 0L, 0L, -1L, 0L, 0L, "gametest"));
            AtomicLong time = new AtomicLong(24_000L);
            new ProductionSiteService(data, registry, time::get, level.getServer(), null)
                    .configureLimits(8, 3).runPass();
            ItemResource coalItem = ItemResource.parse("minecraft:coal");
            long coalBalance = data.economy(settlementId).orElseThrow().ledger().balance(coalItem);
            if (coalBalance != 10L) {
                helper.fail("expected coal mine 4 + lava lake 6 = 10 coal, got " + coalBalance);
                return;
            }
            ProductionSiteRecord lavaAfter = data.productionSite(lavaSiteId).orElseThrow();
            if (lavaAfter.productionRemainder() != 0L || lavaAfter.lastTransferDay() != 1L) {
                helper.fail("lava lake multiplier/delivery state invalid: " + lavaAfter);
                return;
            }
            helper.succeed();
        } finally {
            try {
                data.removeProductionSite(coalSiteId);
            } catch (Exception ignored) {
            }
            try {
                data.removeProductionSite(lavaSiteId);
            } catch (Exception ignored) {
            }
            try {
                npcService.deleteForSettlement(settlementId, level.getServer());
            } catch (Exception ignored) {
            }
            try {
                data.remove(settlementId);
            } catch (Exception ignored) {
            }
            try {
                data.removeFactionTerritory(territoryId);
            } catch (Exception ignored) {
            }
        }
    }

    @GameTest(template = "gametest_large_empty", timeoutTicks = 240, required = true)
    public static void productionStructureDamageRepairUsesRealMaterials(GameTestHelper helper)
            throws Exception {
        NewFrontiersWorldData data = SettlementService.current().orElseThrow().worldData();
        NpcService npcService = NpcService.current().orElseThrow();
        ServerLevel level = helper.getLevel();
        BlockPos origin = helper.absolutePos(new BlockPos(1, 1, 1));
        BlockPos chestPos = helper.absolutePos(new BlockPos(14, 1, 1));
        BuildingDefinition definition = BuildingRegistry.current()
                .get(ResourceLocation.parse("newfrontiers:lava_lake_nwu")).orElseThrow();
        ServerConstructionWorld constructionWorld = new ServerConstructionWorld(level.getServer());
        List<com.newfrontiers.construction.StructureBlueprint.BlockPlacement> placements =
                ProductionStructureValidator.rotatedPlacements(definition, 0);
        for (var placement : placements) {
            constructionWorld.place(level.dimension(), origin.offset(placement.x(), placement.y(),
                    placement.z()), placement.blockState());
        }
        UUID settlementId = UUID.randomUUID();
        UUID territoryId = UUID.randomUUID();
        UUID siteId = UUID.randomUUID();
        UUID buildingId = UUID.randomUUID();
        try {
            data.add(new SettlementRecord(settlementId, "GT Repair", "newfrontiers:north_american",
                    "newfrontiers:new_world_union", level.dimension(), origin.offset(5, 0, 5),
                    SettlementStage.OUTPOST, 0, 0L));
            data.ensureEconomy(settlementId);
            List<Long> cells = new ArrayList<>();
            cells.add(FactionTerritory.chunkKey(origin.getX() >> 4, origin.getZ() >> 4));
            data.putFactionTerritory(new FactionTerritory(territoryId, "newfrontiers:new_world_union",
                    level.dimension().location().toString(), cells, 1L, 0L, 0L, true, "gametest"));
            level.setBlockAndUpdate(chestPos, Blocks.CHEST.defaultBlockState());
            var chest = (net.minecraft.world.Container) level.getBlockEntity(chestPos);
            data.putCentralWarehouse(new CentralWarehouse(settlementId, definition.id(), buildingId,
                    level.dimension(), origin, List.of(chestPos), CentralWarehouse.Status.ACTIVE,
                    "gametest warehouse", 0L));
            data.addBuilding(new BuildingInstance(buildingId, settlementId, definition.id(),
                    level.dimension(), origin, 0L, 0));
            ItemResource coalItem = ItemResource.parse("minecraft:coal");
            data.addProductionSite(new ProductionSiteRecord(siteId,
                    ResourceLocation.parse("newfrontiers:lava_lake"),
                    level.dimension().location().toString(), origin, definition.id(), 0,
                    "newfrontiers:new_world_union", settlementId, "newfrontiers:north_american",
                    ProductionSiteRecord.Status.ACTIVE, 1, 1, "", List.of(), 0, 0, 512L,
                    Map.of(coalItem, 5L), 0L, 0L, 0L, 0L, 0L, -1L, 0L, 0L, "gametest"));
            ProductionRegistry registry = ProductionRegistry.current();
            if (registry.definitions().isEmpty()) {
                registry = ProductionRegistry.load(level.getServer().getResourceManager());
                ProductionRegistry.install(registry);
            }
            ProductionStructureValidator.Inspection initial = ProductionStructureValidator.inspect(
                    data, level, data.productionSite(siteId).orElseThrow());
            if (!initial.ready()) {
                helper.fail("initial structure did not validate: " + initial.message());
                return;
            }
            // Choose a non-bed, non-air required block and damage it first by removing it.
            var target = placements.stream()
                    .filter(p -> !com.newfrontiers.construction.StructureBlueprint.isAirState(p.blockState()))
                    .filter(p -> !com.newfrontiers.construction.StructureBlueprint.itemIdFor(p.blockState())
                            .endsWith("_bed"))
                    .findFirst().orElseThrow();
            BlockPos targetPos = origin.offset(target.x(), target.y(), target.z());
            level.setBlockAndUpdate(targetPos, Blocks.AIR.defaultBlockState());
            AtomicLong time = new AtomicLong(0L);
            ProductionSiteService service = new ProductionSiteService(data, registry, time::get,
                    level.getServer(), null).configureLimits(8, 3);
            service.runPass();
            ProductionSiteRecord damaged = data.productionSite(siteId).orElseThrow();
            if (damaged.status() != ProductionSiteRecord.Status.DAMAGED) {
                helper.fail("missing required block did not mark site DAMAGED: " + damaged);
                return;
            }
            if (damaged.inventoryTotal() != 5L) {
                helper.fail("damage lost stored goods: " + damaged.inventory());
                return;
            }
            // Insufficient materials: repair refuses to fabricate and keeps site disabled.
            var blocked = service.repairSite(siteId, 64);
            if (blocked != null && blocked.status() == ProjectStatus.COMPLETED) {
                helper.fail("repair completed without real materials");
                return;
            }
            if (data.productionSite(siteId).orElseThrow().status()
                    != ProductionSiteRecord.Status.DAMAGED) {
                helper.fail("site resumed without successful material-backed repair");
                return;
            }
            String itemId = com.newfrontiers.construction.StructureBlueprint.itemIdFor(target.blockState());
            var item = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(
                    ResourceLocation.parse(itemId));
            chest.setItem(0, new ItemStack(item, 1));
            chest.setChanged();
            var repaired = service.repairSite(siteId, 64);
            if (repaired == null || repaired.status() != ProjectStatus.COMPLETED) {
                helper.fail("repair did not complete with real material: "
                        + (repaired == null ? "null" : repaired.status() + " " + repaired.message()));
                return;
            }
            if (!ProductionStructureValidator.matches(level, targetPos, target.blockState())) {
                helper.fail("repaired block does not match blueprint at " + targetPos.toShortString());
                return;
            }
            if (!chest.isEmpty()) {
                helper.fail("repair did not consume exactly the real material: " + chest.getItem(0));
                return;
            }
            if (data.productionSite(siteId).orElseThrow().status()
                    != ProductionSiteRecord.Status.ACTIVE) {
                helper.fail("site did not resume after validated repair");
                return;
            }
            // Wrong block state is replaced only at the required position using real material.
            level.setBlockAndUpdate(targetPos, Blocks.STONE.defaultBlockState());
            chest.setItem(0, new ItemStack(item, 1));
            chest.setChanged();
            service.runPass();
            if (data.productionSite(siteId).orElseThrow().status()
                    != ProductionSiteRecord.Status.DAMAGED) {
                helper.fail("wrong required block state was not detected as damage");
                return;
            }
            var repairedWrong = service.repairSite(siteId, 64);
            if (repairedWrong == null || repairedWrong.status() != ProjectStatus.COMPLETED
                    || !ProductionStructureValidator.matches(level, targetPos, target.blockState())) {
                helper.fail("wrong-state repair failed: project="
                        + (repairedWrong == null ? "null" : repairedWrong.status() + " "
                        + repairedWrong.message() + " consumed=" + repairedWrong.consumedMaterials())
                        + " actual=" + level.getBlockState(targetPos) + " expected=" + target.blockState()
                        + " siteStatus=" + data.productionSite(siteId).map(ProductionSiteRecord::status)
                        + " siteMessage=" + data.productionSite(siteId).map(ProductionSiteRecord::message)
                        + " chest=" + chest.getItem(0));
                return;
            }
            // Same block id with wrong authored property (bed head facing) must also repair.
            var bedHead = placements.stream()
                    .filter(p -> p.blockState().contains("part=head") && p.blockState().contains("_bed"))
                    .findFirst().orElseThrow();
            BlockPos bedPos = origin.offset(bedHead.x(), bedHead.y(), bedHead.z());
            level.setBlockAndUpdate(bedPos, Blocks.RED_BED.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.BedBlock.PART,
                            net.minecraft.world.level.block.state.properties.BedPart.HEAD)
                    .setValue(net.minecraft.world.level.block.BedBlock.FACING,
                            net.minecraft.core.Direction.NORTH));
            chest.setItem(0, new ItemStack(net.minecraft.world.item.Items.RED_BED, 1));
            chest.setChanged();
            service.runPass();
            if (data.productionSite(siteId).orElseThrow().status()
                    != ProductionSiteRecord.Status.DAMAGED) {
                helper.fail("same-block wrong property state was not detected as damage");
                return;
            }
            var repairedProperty = service.repairSite(siteId, 64);
            if (repairedProperty == null || repairedProperty.status() != ProjectStatus.COMPLETED
                    || !ProductionStructureValidator.matches(level, bedPos, bedHead.blockState())
                    || data.productionSite(siteId).orElseThrow().status()
                            != ProductionSiteRecord.Status.ACTIVE) {
                helper.fail("same-block property repair failed: "
                        + (repairedProperty == null ? "null" : repairedProperty.status() + " "
                        + repairedProperty.message()) + " actual=" + level.getBlockState(bedPos));
                return;
            }
            helper.succeed();
        } finally {
            try {
                data.removeProductionSite(siteId);
            } catch (Exception ignored) {
            }
            try {
                npcService.deleteForSettlement(settlementId, level.getServer());
            } catch (Exception ignored) {
            }
            try {
                data.remove(settlementId);
            } catch (Exception ignored) {
            }
            try {
                data.removeFactionTerritory(territoryId);
            } catch (Exception ignored) {
            }
        }
    }
}

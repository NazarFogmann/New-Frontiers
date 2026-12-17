// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.world;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.cartography.FactionTerritory;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.persistence.ProductionSiteRecord;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.npc.NpcService;
import com.newfrontiers.production.ProductionDefinition;
import com.newfrontiers.production.ProductionRegistry;
import com.newfrontiers.production.ProductionSiteService;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import com.newfrontiers.settlement.SettlementStage;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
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
}

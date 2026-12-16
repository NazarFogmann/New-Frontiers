// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.world;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.construction.BuildingDefinition;
import com.newfrontiers.construction.BuildingRegistry;
import com.newfrontiers.construction.ConstructionProject;
import com.newfrontiers.construction.ProjectExecutor;
import com.newfrontiers.construction.ProjectStatus;
import com.newfrontiers.construction.ServerConstructionWorld;
import com.newfrontiers.construction.StructureBlueprint;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.diplomacy.ConflictStatus;
import com.newfrontiers.diplomacy.ConflictType;
import com.newfrontiers.diplomacy.DiplomaticConflict;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.market.FinishedItemCatalog;
import com.newfrontiers.market.FinishedPurchase;
import com.newfrontiers.market.InMemoryItemContainer;
import com.newfrontiers.market.MarketOffer;
import com.newfrontiers.market.MarketService;
import com.newfrontiers.market.MarketTransaction;
import com.newfrontiers.market.OfferStatus;
import com.newfrontiers.market.OfferType;
import com.newfrontiers.npc.NpcEntity;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.npc.NpcRegistry;
import com.newfrontiers.regional.SettlementGrowth;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import com.newfrontiers.urban.ParcelRecord;
import com.newfrontiers.urban.ParcelStatus;
import com.newfrontiers.urban.StreetSegment;
import com.newfrontiers.urban.StreetStatus;
import com.newfrontiers.urban.UrbanCell;
import com.newfrontiers.urban.UrbanPlan;
import com.newfrontiers.urban.UrbanService;
import com.newfrontiers.urban.ZoneType;
import com.newfrontiers.warfare.FactionCombatRuntime;
import com.newfrontiers.warfare.FactionCombatService;
import com.newfrontiers.warfare.FactionDiplomacy;
import com.newfrontiers.warfare.FactionEngagementRecord;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Phase 11 GameTests against real server levels, containers, entities and block states. */
@GameTestHolder(NewFrontiers.MODID)
@PrefixGameTestTemplate(false)
public final class Phase11GameTests {
    private static final ResourceLocation COTTAGE = ResourceLocation.parse("newfrontiers:frontier_cottage");
    private static final ResourceLocation SHELL = ResourceLocation.parse("superbwarfare:small_shell_ap");
    private static final ResourceLocation BREAD = ResourceLocation.parse("minecraft:bread");

    private Phase11GameTests() {
    }

    private static UUID settlement(NewFrontiersWorldData data, String name, String bloc, BlockPos center,
            ServerLevel level) throws Exception {
        UUID id = UUID.randomUUID();
        data.add(new SettlementRecord(id, name, "newfrontiers:north_american", bloc, level.dimension(),
                center, SettlementStage.CAMP, 1, 0L));
        data.ensureEconomy(id);
        return id;
    }

    private static void fillChest(Container container, Map<ItemResource, Integer> materials) {
        int slot = 0;
        for (Map.Entry<ItemResource, Integer> entry : materials.entrySet()) {
            Item item = BuiltInRegistries.ITEM.get(entry.getKey().itemId());
            int remaining = entry.getValue();
            while (remaining > 0 && slot < container.getContainerSize()) {
                int count = Math.min(remaining, Math.min(64, new ItemStack(item).getMaxStackSize()));
                container.setItem(slot++, new ItemStack(item, count));
                remaining -= count;
            }
        }
        container.setChanged();
    }

    @GameTest(template = "empty", timeoutTicks = 400, required = true)
    public static void urbanPlanPhysicalBuildingAccessAndMaterialConsumption(GameTestHelper helper)
            throws Exception {
        ServerLevel level = helper.getLevel();
        BlockPos center = helper.absolutePos(new BlockPos(8, 2, 2));
        BuildingDefinition definition = BuildingRegistry.current().get(COTTAGE).orElse(null);
        if (definition == null) {
            helper.fail("shipped frontier_cottage definition was not loaded");
            return;
        }
        // Flat ground, a physical gravel street and an air parcel south-facing a road.
        BlockPos originRel = new BlockPos(2, 1, 2);
        BlockPos origin = helper.absolutePos(originRel);
        int sx = definition.structure().size().getX();
        int sy = definition.structure().size().getY();
        int sz = definition.structure().size().getZ();
        for (int x = -1; x <= sx + 1; x++) {
            for (int z = -1; z <= sz + 2; z++) {
                helper.setBlock(new BlockPos(originRel.getX() + x, originRel.getY() - 2, originRel.getZ() + z),
                        Blocks.STONE);
                for (int y = -1; y <= sy + 1; y++) {
                    helper.setBlock(new BlockPos(originRel.getX() + x, originRel.getY() + y, originRel.getZ() + z),
                            Blocks.AIR);
                }
            }
        }
        for (int x = 0; x < 8; x++) {
            helper.setBlock(new BlockPos(originRel.getX() + x, originRel.getY(), originRel.getZ() - 1),
                    Blocks.GRAVEL);
        }
        BlockPos chestRel = new BlockPos(0, originRel.getY(), originRel.getZ());
        helper.setBlock(chestRel, Blocks.CHEST);
        Container chest = (Container) level.getBlockEntity(helper.absolutePos(chestRel));
        if (chest == null) {
            helper.fail("real chest was not created");
            return;
        }
        fillChest(chest, definition.materials());
        long expected = definition.materials().values().stream().mapToLong(Integer::longValue).sum();

        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID settlementId = settlement(data, "UrbanTown", "newfrontiers:new_world_union", center, level);
        ConstructionProject project = new ConstructionProject(UUID.randomUUID(), settlementId, COTTAGE,
                level.dimension(), origin, helper.absolutePos(chestRel), ProjectStatus.READY, 0,
                definition.materials(), Map.of(), 0L, 0L, "urban parcel", 100);
        data.addProject(project);
        ProjectExecutor executor = new ProjectExecutor();
        ProjectExecutor.StepResult result = null;
        for (int i = 0; i < 20; i++) {
            result = executor.step(data, new ServerConstructionWorld(level.getServer()),
                    BuildingRegistry.of(Map.of(COTTAGE, definition)), data.project(project.id()).orElseThrow(),
                    1L, 128);
            if (result.completed()) {
                break;
            }
        }
        if (result == null || !result.completed()) {
            helper.fail("physical cottage did not complete: " + (result == null ? "null" : result.message()));
            return;
        }
        helper.assertBlockPresent(Blocks.OAK_PLANKS, originRel);
        BlockPos entranceRel = originRel.offset(definition.entranceOffset());
        helper.assertBlockPresent(Blocks.AIR, entranceRel);
        helper.assertBlockPresent(Blocks.AIR, entranceRel.north());
        helper.assertBlockPresent(Blocks.GRAVEL, entranceRel.north().below());
        long consumed = result.project().consumedMaterials().values().stream().mapToLong(Integer::longValue).sum();
        if (consumed != expected) {
            helper.fail("material consumption mismatch: consumed=" + consumed + " expected=" + expected);
            return;
        }
        if (chest.getItem(0).getCount() != 0) {
            helper.fail("chest still contains construction materials");
            return;
        }
        UrbanPlan plan = new UrbanPlan(settlementId, 32, 24, 4, 1, true,
                List.of(new UrbanCell(origin.getX(), origin.getZ(), origin.getY(), true, true, false, 0)),
                List.of(new StreetSegment(UUID.randomUUID(), origin.getX(), origin.getZ() - 1,
                        origin.getX() + 7, origin.getZ() - 1, origin.getY(), 8, 8,
                        StreetStatus.CONSTRUCTED, 0L, 1L, "physical")),
                List.of(new ParcelRecord(UUID.randomUUID(), origin, sx, sy, sz,
                        origin.offset(definition.entranceOffset()), null, ZoneType.RESIDENTIAL, COTTAGE,
                        project.id(), ParcelStatus.COMPLETED, 0L, 1L, "built")),
                0L, 1L, "verified");
        data.putUrbanPlan(plan);
        if (!UrbanPlan.fromTag(plan.toTag()).equals(plan)) {
            helper.fail("urban plan did not survive NBT roundtrip");
            return;
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 400, required = true)
    public static void interruptedConstructionRecoversWithoutDuplicateConsumption(GameTestHelper helper)
            throws Exception {
        ServerLevel level = helper.getLevel();
        BlockPos originRel = new BlockPos(2, 1, 2);
        BlockPos origin = helper.absolutePos(originRel);
        BlockPos chestRel = new BlockPos(0, 1, 2);
        helper.setBlock(chestRel, Blocks.CHEST);
        for (int x = 0; x < 2; x++) {
            for (int z = 0; z < 2; z++) {
                helper.setBlock(new BlockPos(originRel.getX() + x, originRel.getY() - 1, originRel.getZ() + z),
                        Blocks.STONE);
                helper.setBlock(new BlockPos(originRel.getX() + x, originRel.getY(), originRel.getZ() + z),
                        Blocks.AIR);
            }
        }
        Container chest = (Container) level.getBlockEntity(helper.absolutePos(chestRel));
        if (chest == null) {
            helper.fail("chest missing");
            return;
        }
        ItemResource planks = ItemResource.parse("minecraft:oak_planks");
        chest.setItem(0, new ItemStack(Blocks.OAK_PLANKS.asItem(), 4));
        chest.setChanged();
        var blueprint = new StructureBlueprint(new net.minecraft.core.Vec3i(2, 1, 2), List.of(
                new StructureBlueprint.Operation(0, 0, 0, 1, 0, 1, "minecraft:oak_planks", false)));
        BuildingDefinition def = new BuildingDefinition(ResourceLocation.parse("newfrontiers:gametest_recovery"),
                "Recovery Shed", "", SettlementStage.CAMP, Set.of(), Set.of(), blueprint,
                Map.of(planks, 4), com.newfrontiers.construction.BuildingCategory.STORAGE,
                com.newfrontiers.construction.PlacementPolicy.AIR_ONLY, "test", true, false, null,
                "game test", 1, 100);
        BuildingRegistry registry = BuildingRegistry.of(Map.of(def.id(), def));
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID settlementId = settlement(data, "Recovery", "newfrontiers:new_world_union", origin, level);
        ConstructionProject project = new ConstructionProject(UUID.randomUUID(), settlementId, def.id(),
                level.dimension(), origin, helper.absolutePos(chestRel), ProjectStatus.READY, 0,
                def.materials(), Map.of(), 0L, 0L, "test", 100);
        data.addProject(project);
        ProjectExecutor executor = new ProjectExecutor();
        ProjectExecutor.StepResult first = executor.step(data,
                new ServerConstructionWorld(level.getServer()), registry, project, 1L, 2);
        if (first.completed() || first.project().blockIndex() != 2) {
            helper.fail("bounded first step did not stop before completion: " + first.project().blockIndex());
            return;
        }
        int remainingAfterFirst = chest.getItem(0).getCount();
        if (remainingAfterFirst != 2) {
            helper.fail("expected 2 planks remaining after 2 blocks, have " + remainingAfterFirst);
            return;
        }
        // Persist/reload project tag between steps to simulate restart recovery.
        ConstructionProject restored = ConstructionProject.fromTag(first.project().toTag());
        ProjectExecutor.StepResult second = executor.step(data,
                new ServerConstructionWorld(level.getServer()), registry, restored, 2L, 8);
        if (!second.completed()) {
            helper.fail("recovered construction did not complete: " + second.message());
            return;
        }
        if (chest.getItem(0).getCount() != 0
                || second.project().consumedMaterials().get(planks) != 4) {
            helper.fail("recovered construction consumed wrong material count");
            return;
        }
        helper.assertBlockPresent(Blocks.OAK_PLANKS, originRel);
        helper.assertBlockPresent(Blocks.OAK_PLANKS, originRel.offset(1, 0, 1));
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 300, required = true)
    public static void functionalMarketAndFinishedItemDeliveryUseRealContainer(GameTestHelper helper)
            throws Exception {
        ServerLevel level = helper.getLevel();
        BlockPos chestRel = new BlockPos(1, 1, 1);
        helper.setBlock(chestRel, Blocks.CHEST);
        BlockPos chestAbs = helper.absolutePos(chestRel);
        Container chest = (Container) level.getBlockEntity(chestAbs);
        if (chest == null) {
            helper.fail("market chest missing");
            return;
        }
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID settlementId = settlement(data, "MarketTown", "newfrontiers:new_world_union",
                helper.absolutePos(new BlockPos(2, 1, 2)), level);
        MarketService service = new MarketService(data, FinishedItemCatalog.defaultCatalog(), null,
                level.getServer(), null).withClock(() -> 50L);
        UUID purchaseId = UUID.randomUUID();
        FinishedPurchase purchase = service.purchaseFinished(purchaseId, settlementId, SHELL, 2, chestAbs, 50L);
        if (purchase.status() != FinishedPurchase.PurchaseStatus.COMPLETED || !purchase.debited()) {
            helper.fail("finished purchase did not complete: " + purchase.status() + " " + purchase.message());
            return;
        }
        Item shell = BuiltInRegistries.ITEM.get(SHELL);
        int physical = 0;
        for (int i = 0; i < chest.getContainerSize(); i++) {
            ItemStack stack = chest.getItem(i);
            if (!stack.isEmpty() && stack.is(shell)) {
                physical += stack.getCount();
            }
        }
        if (physical != 2) {
            helper.fail("physical finished items not delivered: " + physical);
            return;
        }
        long treasury = data.ensureEconomy(settlementId).currencyBalance();
        if (treasury != 10000L - 48L) {
            helper.fail("treasury debit mismatch: " + treasury);
            return;
        }
        FinishedPurchase replay = service.purchaseFinished(purchaseId, settlementId, SHELL, 2, chestAbs, 51L);
        if (replay.status() != FinishedPurchase.PurchaseStatus.COMPLETED
                || data.ensureEconomy(settlementId).currencyBalance() != 10000L - 48L) {
            helper.fail("replayed finished purchase duplicated debit");
            return;
        }
        // Market offer backed by real chest stock and real container delivery.
        MarketOffer offer = new MarketOffer(UUID.randomUUID(), settlementId, OfferType.SETTLEMENT_BUYS_RAW,
                BREAD, 1, null, 0, 5L, 50L, 4, 4, 3, chestAbs, OfferStatus.OPEN, 0L, 0L, 5000L, "test");
        data.putMarketOffer(offer);
        InMemoryItemContainer player = new InMemoryItemContainer(64);
        player.insert(BREAD, 3);
        var trade = service.tradeWithContainers(UUID.randomUUID(), offer.id(), UUID.randomUUID(), 3,
                player, new com.newfrontiers.market.MinecraftContainerAccess(chest), 60L);
        if (trade.requestQuantity() != 3 || player.count(BREAD) != 0) {
            helper.fail("real market container trade did not consume player raw goods");
            return;
        }
        int breadInChest = new com.newfrontiers.market.MinecraftContainerAccess(chest).count(BREAD);
        if (breadInChest != 3) {
            helper.fail("raw goods were not physically stored in market chest: " + breadInChest);
            return;
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200, required = true)
    public static void occupancyGrowthAndFactionTargetFiltering(GameTestHelper helper) throws Exception {
        ServerLevel level = helper.getLevel();
        BlockPos center = helper.absolutePos(new BlockPos(4, 1, 4));
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID settlementId = settlement(data, "Growth", "newfrontiers:new_world_union", center, level);
        NpcRecord npc = new NpcRecord(UUID.randomUUID(), settlementId, "Worker", "newfrontiers:north_american",
                "newfrontiers:new_world_union", "", level.dimension(), center, null, NpcNeeds.initial(),
                NpcLifeState.ALIVE, null, 0L);
        data.addNpc(npc);
        var growth = SettlementGrowth.evaluate(data.get(settlementId).orElseThrow(),
                new SettlementGrowth.Conditions(10, 4, 2, 1, false, false, 1000L, false, 0));
        if (!growth.canGrowPopulation()) {
            helper.fail("grounded growth conditions did not allow population growth: " + growth.reason());
            return;
        }
        UrbanService urban = new UrbanService(data, level.getServer(), null, null).withClock(() -> 10L);
        if (urban.residentialCapacity(settlementId) != 0) {
            helper.fail("residential capacity fabricated without physical buildings");
            return;
        }
        // Faction identity / target filtering with real NPC entities.
        ResourceLocation blocB = ResourceLocation.parse("newfrontiers:european_colonial_league");
        UUID second = settlement(data, "Rival", blocB.toString(), center.offset(4, 0, 0), level);
        NpcRecord hostile = new NpcRecord(UUID.randomUUID(), second, "RivalResident",
                "newfrontiers:european", blocB.toString(), "", level.dimension(), center.offset(4, 0, 0),
                null, NpcNeeds.initial(), NpcLifeState.ALIVE, null, 0L);
        data.addNpc(hostile);
        NpcEntity ownEntity = NpcRegistry.NPC.get().create(level);
        NpcEntity hostileEntity = NpcRegistry.NPC.get().create(level);
        if (ownEntity == null || hostileEntity == null) {
            helper.fail("could not create real NPC entities");
            return;
        }
        NpcRecord neutral = new NpcRecord(UUID.randomUUID(), second, "NeutralResident",
                "newfrontiers:chinese", "newfrontiers:eastern_pact", "", level.dimension(),
                center.offset(6, 0, 0), null, NpcNeeds.initial(), NpcLifeState.ALIVE, null, 0L);
        data.addNpc(neutral);
        ownEntity.setNpcId(npc.id());
        hostileEntity.setNpcId(hostile.id());
        ownEntity.setNoAi(true);
        hostileEntity.setNoAi(true);
        // Real NpcEntity objects are used for target/filter checks without adding them to the global
        // NpcService world registry (which would reject records not present in the GameTest world).
        FactionCombatRuntime.start(data);
        try {
            data.addConflict(new DiplomaticConflict(UUID.randomUUID(), ConflictType.DIPLOMATIC_TENSION,
                    ConflictStatus.ACTIVE, ResourceLocation.parse("newfrontiers:new_world_union"),
                    Set.of(ResourceLocation.parse("newfrontiers:new_world_union"),
                            ResourceLocation.parse("newfrontiers:european_colonial_league")),
                    1L, 1L, 0L, "gametest war"));
            if (!FactionCombatRuntime.isValidNpcTarget(ownEntity, hostileEntity)) {
                helper.fail("active diplomatic conflict did not make hostile residents valid targets");
                return;
            }
            if (FactionCombatRuntime.shouldBlockDamage(hostileEntity,
                    level.damageSources().mobAttack(ownEntity))) {
                helper.fail("hostile real NPC attack was incorrectly blocked");
                return;
            }
            NpcEntity neutralEntity = NpcRegistry.NPC.get().create(level);
            neutralEntity.setNpcId(neutral.id());
            NpcEntity unknownEntity = NpcRegistry.NPC.get().create(level);
            // Deliberately unlinked real entity: unknown ownership must never be hostile.
            if (FactionCombatRuntime.isValidNpcTarget(ownEntity, neutralEntity)
                    || FactionCombatRuntime.isValidNpcTarget(ownEntity, unknownEntity)) {
                helper.fail("neutral or unknown faction resident was treated as a valid target");
                return;
            }
            if (!FactionCombatRuntime.shouldBlockDamage(neutralEntity,
                    level.damageSources().mobAttack(ownEntity))) {
                helper.fail("neutral resident friendly-fire was not blocked");
                return;
            }
            if (!FactionCombatRuntime.shouldBlockDamage(unknownEntity,
                    level.damageSources().mobAttack(ownEntity))) {
                helper.fail("unknown ownership damage was not blocked");
                return;
            }
            FactionCombatService combat = new FactionCombatService(data, level.getServer(), null)
                    .withClock(() -> 20L);
            if (FactionCombatService.teamName(ResourceLocation.parse("newfrontiers:new_world_union"))
                    .equals(FactionCombatService.teamName(blocB))) {
                helper.fail("distinct factions mapped to the same scoreboard team name");
                return;
            }
            if (combat.refreshTeams() < 0) {
                helper.fail("team refresh failed");
                return;
            }
            data.updateConflict(data.conflicts().getFirst().withStatus(ConflictStatus.CEASEFIRE, 2L, "truce"));
            if (FactionCombatRuntime.isValidNpcTarget(ownEntity, hostileEntity)) {
                helper.fail("ceasefire did not clear hostile target eligibility");
                return;
            }
            data.addFactionEngagement(new FactionEngagementRecord(UUID.randomUUID(), "TARGET_FILTER_CHECK",
                    ownEntity.getUUID(), "newfrontiers:new_world_union", hostileEntity.getUUID(),
                    blocB.toString(), 0.0, "test", "filtering", 2L));
        } finally {
            FactionCombatRuntime.clear();
        }
        if (data.factionEngagements().isEmpty()) {
            helper.fail("faction engagement record missing");
            return;
        }
        helper.succeed();
    }
}

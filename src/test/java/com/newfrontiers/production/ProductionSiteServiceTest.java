// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.production;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.cartography.FactionTerritory;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.persistence.ProductionOwnershipTransferRecord;
import com.newfrontiers.core.persistence.ProductionSiteRecord;
import com.newfrontiers.core.persistence.ProductionSiteRecord.Status;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class ProductionSiteServiceTest {
    private static final ItemResource WHEAT = ItemResource.parse("minecraft:wheat");
    private static final ItemResource COAL = ItemResource.parse("minecraft:coal");
    private static final ItemResource RAW_IRON = ItemResource.parse("minecraft:raw_iron");
    private static final ItemResource COPPER = ItemResource.parse("minecraft:copper_ingot");
    private static final ItemResource LAPIS = ItemResource.parse("minecraft:lapis_lazuli");
    private static final ItemResource GOLD = ItemResource.parse("minecraft:gold_ingot");
    private static final ItemResource DIAMOND = ItemResource.parse("minecraft:diamond");
    private static final ItemResource LIQUID_FUEL = ItemResource.parse("newfrontiers:liquid_fuel");
    private static final ResourceLocation SAWMILL = ResourceLocation.parse("newfrontiers:sawmill");
    private static final ResourceLocation COAL_MINE = ResourceLocation.parse("newfrontiers:coal_mine");
    private static final ResourceLocation IRON_MINE = ResourceLocation.parse("newfrontiers:iron_mine");
    private static final ResourceLocation FUEL_SITE = ResourceLocation.parse("newfrontiers:fuel_site");
    private static final ResourceLocation WHEAT_FARM = ResourceLocation.parse("newfrontiers:wheat_farm");
    private static final ResourceLocation NORTH_AMERICAN = ResourceLocation.parse("newfrontiers:north_american");
    private static final String UNION = "newfrontiers:new_world_union";
    private static final String PACT = "newfrontiers:eastern_pact";
    private static final BlockPos SITE_POS = new BlockPos(1000, 64, 1000);
    private static final ProductionSiteService.WorkerFactory NO_CREATION =
            (owner, name, dimension, pos, tick) -> null;

    private final NewFrontiersWorldData data = NewFrontiersWorldData.empty();
    private final AtomicLong gameTime = new AtomicLong(0L);
    private ProductionRegistry registry = ProductionRegistry.loadClasspath();

    private UUID addSettlement(String name, String faction, String culture, BlockPos center)
            throws Exception {
        UUID id = UUID.randomUUID();
        data.add(new SettlementRecord(id, name, culture, faction, Level.OVERWORLD, center,
                SettlementStage.VILLAGE, 0, 0L));
        data.ensureEconomy(id);
        return id;
    }

    private UUID addSettlement(String name) throws Exception {
        return addSettlement(name, UNION, NORTH_AMERICAN.toString(), new BlockPos(0, 64, 0));
    }

    private UUID addTerritory(String faction, String dimension, int chunkX, int chunkZ)
            throws Exception {
        UUID id = UUID.randomUUID();
        data.putFactionTerritory(new FactionTerritory(id, faction, dimension,
                List.of(FactionTerritory.chunkKey(chunkX, chunkZ)), 1L, 0L, 0L, true, "test"));
        return id;
    }

    private void setTerritoryOwner(UUID territoryId, String faction) throws Exception {
        FactionTerritory territory = data.factionTerritory(territoryId).orElseThrow();
        data.putFactionTerritory(territory.withOwner(faction, 1L, "test"));
    }

    private UUID addNpc(UUID settlementId, String name, String profession, BlockPos pos,
            NpcLifeState lifeState) throws Exception {
        SettlementRecord settlement = data.get(settlementId).orElseThrow();
        UUID id = UUID.randomUUID();
        data.addNpc(new NpcRecord(id, settlementId, name, settlement.cultureId(),
                settlement.factionId(), profession, Level.OVERWORLD, pos, pos, NpcNeeds.initial(),
                lifeState, null, 0L));
        return id;
    }

    private UUID addNpc(UUID settlementId, String profession, BlockPos pos) throws Exception {
        return addNpc(settlementId, "Worker", profession, pos, NpcLifeState.ALIVE);
    }

    private ProductionSiteRecord siteRecord(UUID id, UUID ownerId, ResourceLocation typeId,
            BlockPos pos, List<UUID> workers, Map<ItemResource, Long> inventory, long copperRemainder,
            long depositRemaining, long processedDay, long transferDay, int ownershipRevision) {
        SettlementRecord owner = ownerId == null ? null : data.get(ownerId).orElseThrow();
        ProductionDefinition definition = registry.get(typeId).orElseThrow();
        long depositCapacity = definition.specialRule() == SpecialRule.FUEL_DEPOSIT
                ? definition.fuelDepositCapacity() : 0L;
        return new ProductionSiteRecord(id, typeId, Level.OVERWORLD.location().toString(), pos,
                definition.allowedBuildingIds().getFirst(), 0,
                owner == null ? UNION : owner.factionId(), ownerId,
                owner == null ? NORTH_AMERICAN.toString() : owner.cultureId(), Status.ACTIVE, 1,
                ownershipRevision, "", workers, definition.dormitoryCapacity(),
                definition.workplaceJobs(), definition.storageCapacity(), inventory, copperRemainder,
                depositRemaining, depositCapacity, processedDay, transferDay, -1L, 0L, 0L, "test");
    }

    private ProductionSiteRecord addSite(UUID ownerId, ResourceLocation typeId, BlockPos pos,
            List<UUID> workers, Map<ItemResource, Long> inventory, long copperRemainder,
            long depositRemaining, long processedDay, long transferDay) throws Exception {
        ProductionSiteRecord record = siteRecord(UUID.randomUUID(), ownerId, typeId, pos, workers,
                inventory, copperRemainder, depositRemaining, processedDay, transferDay, 1);
        data.addProductionSite(record);
        return record;
    }

    private ProductionSiteService service(ProductionSiteService.WorkerFactory factory) {
        return new ProductionSiteService(data, registry, gameTime::get, null, null, factory)
                .configureLimits(256, 30);
    }

    private long balance(UUID settlementId, ItemResource resource) {
        return data.economy(settlementId).orElseThrow().ledger().balance(resource);
    }

    private static ProductionSiteService reloadService(NewFrontiersWorldData loaded,
            ProductionRegistry registry, AtomicLong time, int maxDays,
            ProductionSiteService.WorkerFactory factory) {
        return new ProductionSiteService(loaded, registry, time::get, null, null, factory)
                .configureLimits(256, maxDays);
    }

    private static NewFrontiersWorldData reload(NewFrontiersWorldData source) {
        return NewFrontiersWorldData.load(source.save(new CompoundTag(), null), null);
    }

    // --- Workforce / production scaling -------------------------------------------------------

    @Test
    void zeroWorkforceAdvancesDayWithoutOutput() throws Exception {
        UUID owner = addSettlement("Zero");
        addTerritory(UNION, Level.OVERWORLD.location().toString(), 62, 62);
        gameTime.set(24000L);
        ProductionSiteRecord site = addSite(owner, WHEAT_FARM, SITE_POS, List.of(), Map.of(),
                0L, 0L, 0L, 0L);
        service(NO_CREATION).runPass();
        ProductionSiteRecord loaded = data.productionSite(site.id()).orElseThrow();
        assertEquals(1L, loaded.lastProcessedDay());
        assertTrue(loaded.inventory().isEmpty());
        assertEquals(0L, loaded.lastTransferDay());
        assertEquals(0L, balance(owner, WHEAT));
        assertTrue(data.isOperationApplied("production:" + site.id() + ":day:1:process"));
    }

    @Test
    void partialWorkforceScalesOutputAndPersistsRoster() throws Exception {
        UUID owner = addSettlement("Partial");
        addTerritory(UNION, Level.OVERWORLD.location().toString(), 62, 62);
        addNpc(owner, NpcRecord.NO_PROFESSION, new BlockPos(0, 64, 0));
        addNpc(owner, NpcRecord.NO_PROFESSION, new BlockPos(1, 64, 0));
        gameTime.set(24000L);
        ProductionSiteRecord site = addSite(owner, WHEAT_FARM, SITE_POS, List.of(), Map.of(),
                0L, 0L, 0L, 0L);
        service(NO_CREATION).runPass();

        ProductionSiteRecord loaded = data.productionSite(site.id()).orElseThrow();
        assertEquals(2, loaded.workerNpcIds().size());
        assertEquals(0L, loaded.inventoryTotal());
        assertEquals(12L, balance(owner, WHEAT));
        assertEquals(1L, loaded.lastTransferDay());
        for (UUID workerId : loaded.workerNpcIds()) {
            NpcRecord worker = data.npc(workerId).orElseThrow();
            assertEquals("newfrontiers:farmer", worker.professionId());
            assertEquals(SITE_POS, worker.homePosition());
            assertEquals(SITE_POS, worker.workplacePosition());
        }
        NewFrontiersWorldData reloaded = reload(data);
        ProductionSiteRecord persisted = reloaded.productionSite(site.id()).orElseThrow();
        assertEquals(loaded.workerNpcIds(), persisted.workerNpcIds());
        assertEquals(12L, reloaded.economy(owner).orElseThrow().ledger().balance(WHEAT));
    }

    @Test
    void fullWorkforceReconciliationNeverExceedsJobsOrDormitoryCapacity() throws Exception {
        UUID owner = addSettlement("Full");
        addTerritory(UNION, Level.OVERWORLD.location().toString(), 62, 62);
        List<UUID> npcs = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            npcs.add(addNpc(owner, "Resident " + i, NpcRecord.NO_PROFESSION,
                    new BlockPos(i, 64, 0), NpcLifeState.ALIVE));
        }
        gameTime.set(24000L);
        ProductionSiteRecord site = addSite(owner, WHEAT_FARM, SITE_POS, List.of(), Map.of(),
                0L, 0L, 0L, 0L);
        service(NO_CREATION).runPass();

        ProductionSiteRecord loaded = data.productionSite(site.id()).orElseThrow();
        assertEquals(4, loaded.workerNpcIds().size());
        assertEquals(24L, balance(owner, WHEAT));
        long unassigned = npcs.stream().filter(id -> !loaded.workerNpcIds().contains(id)).count();
        assertEquals(2L, unassigned);
    }

    @Test
    void workerReconciliationPrefersNoProfessionResidents() throws Exception {
        UUID owner = addSettlement("Prefer");
        addTerritory(UNION, Level.OVERWORLD.location().toString(), 62, 62);
        List<UUID> existing = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            existing.add(addNpc(owner, "Farmer " + i, "newfrontiers:farmer", SITE_POS,
                    NpcLifeState.ALIVE));
        }
        UUID miner = addNpc(owner, "Miner", "newfrontiers:miner", new BlockPos(2, 64, 0),
                NpcLifeState.ALIVE);
        UUID unassigned = addNpc(owner, "Unassigned", NpcRecord.NO_PROFESSION,
                new BlockPos(3, 64, 0), NpcLifeState.ALIVE);
        gameTime.set(24000L);
        ProductionSiteRecord site = addSite(owner, WHEAT_FARM, SITE_POS, existing, Map.of(),
                0L, 0L, 0L, 0L);
        service(NO_CREATION).runPass();
        ProductionSiteRecord loaded = data.productionSite(site.id()).orElseThrow();
        assertTrue(loaded.workerNpcIds().contains(unassigned));
        assertFalse(loaded.workerNpcIds().contains(miner));
    }

    @Test
    void deadWorkerIsReplacedAndRosterStaysUnique() throws Exception {
        UUID owner = addSettlement("Dead");
        addTerritory(UNION, Level.OVERWORLD.location().toString(), 62, 62);
        UUID dead = addNpc(owner, "Dead", "newfrontiers:farmer", SITE_POS, NpcLifeState.DEAD);
        UUID living = addNpc(owner, "Living", NpcRecord.NO_PROFESSION, new BlockPos(1, 64, 0),
                NpcLifeState.ALIVE);
        gameTime.set(24000L);
        ProductionSiteRecord site = addSite(owner, WHEAT_FARM, SITE_POS, List.of(dead), Map.of(),
                0L, 0L, 0L, 0L);
        service(NO_CREATION).runPass();
        ProductionSiteRecord loaded = data.productionSite(site.id()).orElseThrow();
        assertEquals(List.of(living), loaded.workerNpcIds());
        assertEquals(6L, balance(owner, WHEAT));
        assertTrue(data.npc(dead).isPresent());
    }

    @Test
    void boundedWorkerCreationFillsRosterAcrossPassesAndPersists() throws Exception {
        UUID owner = addSettlement("Create");
        addTerritory(UNION, Level.OVERWORLD.location().toString(), 62, 62);
        int[] created = {0};
        ProductionSiteService.WorkerFactory factory = (ownerId, name, dimension, pos, tick) -> {
            created[0]++;
            SettlementRecord settlement = data.get(ownerId).orElseThrow();
            UUID id = UUID.randomUUID();
            NpcRecord record = new NpcRecord(id, ownerId, name, settlement.cultureId(),
                    settlement.factionId(), NpcRecord.NO_PROFESSION, dimension, pos, null,
                    NpcNeeds.initial(), NpcLifeState.ALIVE, null, tick);
            data.addNpc(record);
            return record;
        };
        gameTime.set(0L);
        ProductionSiteRecord site = addSite(owner, WHEAT_FARM, SITE_POS, List.of(), Map.of(),
                0L, 0L, 0L, 0L);
        ProductionSiteService service = service(factory);
        service.runPass();
        assertEquals(2, created[0]);
        assertEquals(2, data.productionSite(site.id()).orElseThrow().workerNpcIds().size());
        service.runPass();
        assertEquals(4, created[0]);
        assertEquals(4, data.productionSite(site.id()).orElseThrow().workerNpcIds().size());
        service.runPass();
        assertEquals(4, created[0]);
        NewFrontiersWorldData reloaded = reload(data);
        assertEquals(4, reloaded.productionSite(site.id()).orElseThrow().workerNpcIds().size());
        for (UUID worker : reloaded.productionSite(site.id()).orElseThrow().workerNpcIds()) {
            assertEquals("newfrontiers:farmer", reloaded.npc(worker).orElseThrow().professionId());
        }
    }

    @Test
    void noNpcIsAssignedToTwoProductionSites() throws Exception {
        UUID owner = addSettlement("Unique");
        addTerritory(UNION, Level.OVERWORLD.location().toString(), 62, 62);
        addNpc(owner, NpcRecord.NO_PROFESSION, new BlockPos(0, 64, 0));
        addNpc(owner, NpcRecord.NO_PROFESSION, new BlockPos(1, 64, 0));
        gameTime.set(24000L);
        ProductionSiteRecord first = addSite(owner, WHEAT_FARM, new BlockPos(1000, 64, 1000),
                List.of(), Map.of(), 0L, 0L, 0L, 0L);
        ProductionSiteRecord second = addSite(owner, WHEAT_FARM, new BlockPos(1002, 64, 1000),
                List.of(), Map.of(), 0L, 0L, 0L, 0L);
        service(NO_CREATION).runPass();
        List<UUID> firstRoster = data.productionSite(first.id()).orElseThrow().workerNpcIds();
        List<UUID> secondRoster = data.productionSite(second.id()).orElseThrow().workerNpcIds();
        assertTrue(firstRoster.stream().noneMatch(secondRoster::contains));
        assertEquals(2, firstRoster.size() + secondRoster.size());
        assertEquals(12L, balance(owner, WHEAT));
    }

    // --- Production accumulators / caps -------------------------------------------------------

    @Test
    void copperByproductIsExactCumulativeAcrossSaveLoad() throws Exception {
        UUID owner = addSettlement("Copper");
        addTerritory(UNION, Level.OVERWORLD.location().toString(), 62, 62);
        List<UUID> workers = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            workers.add(addNpc(owner, "Miner " + i, "newfrontiers:miner", SITE_POS,
                    NpcLifeState.ALIVE));
        }
        gameTime.set(7L * 24000L);
        ProductionSiteRecord site = addSite(owner, IRON_MINE, SITE_POS, workers, Map.of(),
                0L, 0L, 0L, 0L);
        service(NO_CREATION).runPass();
        ProductionSiteRecord processed = data.productionSite(site.id()).orElseThrow();
        assertEquals(7L, processed.lastProcessedDay());
        assertEquals(2L, processed.copperRemainder());
        assertEquals(112L, balance(owner, RAW_IRON));
        assertEquals(22L, balance(owner, COPPER));

        NewFrontiersWorldData loaded = reload(data);
        AtomicLong nextTime = new AtomicLong(8L * 24000L);
        reloadService(loaded, registry, nextTime, 30, NO_CREATION).runPass();
        ProductionSiteRecord afterReload = loaded.productionSite(site.id()).orElseThrow();
        assertEquals(8L, afterReload.lastProcessedDay());
        assertEquals(3L, afterReload.copperRemainder());
        assertEquals(128L, loaded.economy(owner).orElseThrow().ledger().balance(RAW_IRON));
        assertEquals(25L, loaded.economy(owner).orElseThrow().ledger().balance(COPPER));
    }

    @Test
    void gemByproductsAreDeterministicAndNeverRerolledAfterProcessing() throws Exception {
        UUID siteId = UUID.fromString("11111111-2222-3333-4444-555555555555");
        UUID ownerId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
        int days = 100;

        NewFrontiersWorldData firstWorld = buildCoalWorld(siteId, ownerId, days);
        NewFrontiersWorldData secondWorld = buildCoalWorld(siteId, ownerId, days);
        SettlementEconomy firstEconomy = firstWorld.economy(ownerId).orElseThrow();
        SettlementEconomy secondEconomy = secondWorld.economy(ownerId).orElseThrow();
        assertEquals(firstEconomy.ledger().balances(), secondEconomy.ledger().balances());
        assertEquals(days * 4L, firstEconomy.ledger().balance(COAL));
        int[] expected = expectedGems(siteId, days);
        assertEquals(expected[0], firstEconomy.ledger().balance(LAPIS));
        assertEquals(expected[1], firstEconomy.ledger().balance(GOLD));
        assertEquals(expected[2], firstEconomy.ledger().balance(DIAMOND));

        CompoundTag saved = firstWorld.save(new CompoundTag(), null);
        NewFrontiersWorldData reloaded = NewFrontiersWorldData.load(saved, null);
        Map<ItemResource, Long> before = reloaded.economy(ownerId).orElseThrow().ledger().balances();
        AtomicLong sameDay = new AtomicLong(days * 24000L);
        reloadService(reloaded, registry, sameDay, 200, NO_CREATION).runPass();
        Map<ItemResource, Long> after = reloaded.economy(ownerId).orElseThrow().ledger().balances();
        assertEquals(before, after, "reprocessed day must not reroll or duplicate gems");
        assertEquals(days, reloaded.productionSite(siteId).orElseThrow().lastProcessedDay());
    }

    private NewFrontiersWorldData buildCoalWorld(UUID siteId, UUID ownerId, int days)
            throws Exception {
        NewFrontiersWorldData world = NewFrontiersWorldData.empty();
        world.add(new SettlementRecord(ownerId, "Coal", NORTH_AMERICAN.toString(), UNION,
                Level.OVERWORLD, new BlockPos(0, 64, 0), SettlementStage.VILLAGE, 1, 0L));
        world.ensureEconomy(ownerId);
        UUID worker = UUID.randomUUID();
        world.addNpc(new NpcRecord(worker, ownerId, "Coal Worker", NORTH_AMERICAN.toString(), UNION,
                "newfrontiers:miner", Level.OVERWORLD, SITE_POS, SITE_POS, NpcNeeds.initial(),
                NpcLifeState.ALIVE, null, 0L));
        world.putFactionTerritory(new FactionTerritory(UUID.randomUUID(), UNION,
                Level.OVERWORLD.location().toString(),
                List.of(FactionTerritory.chunkKey(62, 62)), 1L, 0L, 0L, true, "test"));
        ProductionRegistry reg = ProductionRegistry.loadClasspath();
        ProductionDefinition coal = reg.get(COAL_MINE).orElseThrow();
        world.addProductionSite(new ProductionSiteRecord(siteId, COAL_MINE,
                Level.OVERWORLD.location().toString(), SITE_POS, coal.allowedBuildingIds().getFirst(),
                0, UNION, ownerId, NORTH_AMERICAN.toString(), Status.ACTIVE, 1, 1, "",
                List.of(worker), 4, 4, 512L, Map.of(), 0L, 0L, 0L, 0L, 0L, -1L, 0L, 0L, "test"));
        AtomicLong time = new AtomicLong(days * 24000L);
        new ProductionSiteService(world, reg, time::get, null, null, NO_CREATION)
                .configureLimits(256, days + 5).runPass();
        return world;
    }

    private static int[] expectedGems(UUID siteId, int days) {
        ProductionDefinition coal = ProductionRegistry.loadClasspath().get(COAL_MINE).orElseThrow();
        int lapis = 0;
        int gold = 0;
        int diamond = 0;
        for (long day = 1L; day <= days; day++) {
            if (roll(siteId, day, "lapis", coal.gemLapisBasisPoints())) lapis++;
            if (roll(siteId, day, "gold", coal.gemGoldBasisPoints())) gold++;
            if (roll(siteId, day, "diamond", coal.gemDiamondBasisPoints())) diamond++;
        }
        return new int[] {lapis, gold, diamond};
    }

    private static boolean roll(UUID siteId, long day, String key, int basisPoints) {
        long seed = siteId.getMostSignificantBits() * 31L + siteId.getLeastSignificantBits();
        seed = seed * 31L + day;
        seed = seed * 31L + key.hashCode();
        return new java.util.Random(seed).nextInt(10_000) < basisPoints;
    }

    @Test
    void fuelDepositRegeneratesBoundedAndDepletes() throws Exception {
        ProductionDefinition fuel = new ProductionDefinition(FUEL_SITE, "Fuel", "fuel",
                Geography.FUEL_DEPOSIT, ResourceLocation.parse("newfrontiers:fuel_extractor"),
                List.of(new ProductionDefinition.Output(LIQUID_FUEL, 9L)), 1, 1, 512L,
                List.of(ResourceLocation.parse("newfrontiers:fuel_site_nwu")), SpecialRule.FUEL_DEPOSIT,
                0, 0, 0, 10L, 4L);
        registry = ProductionRegistry.of(Map.of(FUEL_SITE, fuel));
        UUID owner = addSettlement("Fuel");
        addTerritory(UNION, Level.OVERWORLD.location().toString(), 62, 62);
        UUID worker = addNpc(owner, "newfrontiers:fuel_extractor", SITE_POS);
        ProductionSiteRecord site = addSite(owner, FUEL_SITE, SITE_POS, List.of(worker), Map.of(),
                0L, 10L, 0L, 0L);
        ProductionSiteService service = new ProductionSiteService(data, registry, gameTime::get,
                null, null, NO_CREATION).configureLimits(256, 30);

        gameTime.set(24000L);
        service.runPass();
        assertEquals(9L, balance(owner, LIQUID_FUEL));
        assertEquals(1L, data.productionSite(site.id()).orElseThrow().depositRemaining());
        gameTime.set(2L * 24000L);
        service.runPass();
        assertEquals(14L, balance(owner, LIQUID_FUEL));
        assertEquals(0L, data.productionSite(site.id()).orElseThrow().depositRemaining());
        gameTime.set(3L * 24000L);
        service.runPass();
        assertEquals(18L, balance(owner, LIQUID_FUEL));
        assertEquals(0L, data.productionSite(site.id()).orElseThrow().depositRemaining());
        assertEquals(0L, data.productionSite(site.id()).orElseThrow().inventoryTotal());
    }

    @Test
    void storageCapacityDiscardsExcessWithoutCreditingIt() throws Exception {
        ProductionDefinition capped = new ProductionDefinition(WHEAT_FARM, "Capped Wheat", "agriculture",
                Geography.FARMLAND, ResourceLocation.parse("newfrontiers:farmer"),
                List.of(new ProductionDefinition.Output(WHEAT, 6L)), 4, 4, 10L,
                List.of(ResourceLocation.parse("newfrontiers:wheat_farm_nwu")), SpecialRule.NONE,
                0, 0, 0, 0L, 0L);
        registry = ProductionRegistry.of(Map.of(WHEAT_FARM, capped));
        UUID owner = addSettlement("Capped");
        addTerritory(UNION, Level.OVERWORLD.location().toString(), 62, 62);
        UUID first = addNpc(owner, "newfrontiers:farmer", SITE_POS);
        UUID second = addNpc(owner, "newfrontiers:farmer", SITE_POS);
        gameTime.set(24000L);
        ProductionSiteRecord site = addSite(owner, WHEAT_FARM, SITE_POS, List.of(first, second),
                Map.of(WHEAT, 8L), 0L, 0L, 0L, 0L);
        new ProductionSiteService(data, registry, gameTime::get, null, null, NO_CREATION)
                .configureLimits(256, 30).runPass();
        assertEquals(10L, balance(owner, WHEAT), "only capacity 10 may be credited");
        assertEquals(0L, data.productionSite(site.id()).orElseThrow().inventoryTotal());
    }

    // --- Delivery / conservation --------------------------------------------------------------

    @Test
    void deliveryConservesUnitsAndMultipleSitesCreditSeparately() throws Exception {
        UUID owner = addSettlement("Delivery");
        addTerritory(UNION, Level.OVERWORLD.location().toString(), 62, 62);
        UUID workerOne = addNpc(owner, "newfrontiers:farmer", SITE_POS);
        UUID workerTwo = addNpc(owner, "newfrontiers:farmer", new BlockPos(1002, 64, 1000));
        gameTime.set(24000L);
        ProductionSiteRecord first = addSite(owner, WHEAT_FARM, SITE_POS, List.of(workerOne),
                Map.of(WHEAT, 7L), 0L, 0L, 0L, 0L);
        ProductionSiteRecord second = addSite(owner, WHEAT_FARM, new BlockPos(1002, 64, 1000),
                List.of(workerTwo), Map.of(), 0L, 0L, 0L, 0L);
        long before = first.inventoryTotal() + second.inventoryTotal();
        new ProductionSiteService(data, registry, gameTime::get, null, null, NO_CREATION)
                .configureLimits(256, 30).runPass();
        long credited = balance(owner, WHEAT);
        ProductionSiteRecord firstAfter = data.productionSite(first.id()).orElseThrow();
        ProductionSiteRecord secondAfter = data.productionSite(second.id()).orElseThrow();
        assertEquals(0L, firstAfter.inventoryTotal());
        assertEquals(0L, secondAfter.inventoryTotal());
        assertEquals(13L + 6L, credited);
        assertEquals(before + 12L, credited, "site decrease == ledger increase");
        assertEquals(1L, firstAfter.lastTransferDay());
        assertEquals(1L, secondAfter.lastTransferDay());
        assertFalse(firstAfter.lastTransferRecord().isBlank());
        assertTrue(data.isOperationApplied(
                "production:" + first.id() + ":day:1:transfer:1"));
    }

    @Test
    void replayAfterSaveLoadDoesNotDoubleCredit() throws Exception {
        UUID owner = addSettlement("Replay");
        addTerritory(UNION, Level.OVERWORLD.location().toString(), 62, 62);
        UUID worker = addNpc(owner, "newfrontiers:farmer", SITE_POS);
        gameTime.set(24000L);
        ProductionSiteRecord site = addSite(owner, WHEAT_FARM, SITE_POS, List.of(worker),
                Map.of(), 0L, 0L, 0L, 0L);
        service(NO_CREATION).runPass();
        assertEquals(6L, balance(owner, WHEAT));

        NewFrontiersWorldData loaded = reload(data);
        AtomicLong sameTime = new AtomicLong(24000L);
        reloadService(loaded, registry, sameTime, 30, NO_CREATION).runPass();
        assertEquals(6L, loaded.economy(owner).orElseThrow().ledger().balance(WHEAT));
        assertEquals(1L, loaded.productionSite(site.id()).orElseThrow().lastProcessedDay());
        assertEquals(1L, loaded.productionSite(site.id()).orElseThrow().lastTransferDay());
    }

    @Test
    void unavailableOwnerLeavesInventoryPendingWithoutDeletion() throws Exception {
        UUID owner = addSettlement("PendingOwner");
        addTerritory(UNION, Level.OVERWORLD.location().toString(), 62, 62);
        UUID worker = addNpc(owner, "newfrontiers:farmer", SITE_POS);
        ProductionSiteRecord site = addSite(owner, WHEAT_FARM, SITE_POS, List.of(worker),
                Map.of(WHEAT, 7L), 0L, 0L, 1L, 0L);
        CompoundTag root = data.save(new CompoundTag(), null);
        ListTag economies = root.getList("economies", Tag.TAG_COMPOUND);
        for (int i = 0; i < economies.size(); i++) {
            CompoundTag economy = economies.getCompound(i);
            if (economy.getUUID("settlementId").equals(owner)) {
                economy.remove("stock");
            }
        }
        root.put("economies", economies);
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertTrue(loaded.isEconomyQuarantined(owner));
        AtomicLong time = new AtomicLong(24000L);
        reloadService(loaded, registry, time, 30, NO_CREATION).runPass();
        ProductionSiteRecord pending = loaded.productionSite(site.id()).orElseThrow();
        assertEquals(7L, pending.inventoryTotal());
        assertEquals(0L, pending.lastTransferDay());
        assertEquals(1L, pending.pendingTransferDay());
        assertTrue(pending.message().contains("pending transfer"));
        assertTrue(loaded.get(owner).isPresent());
        assertTrue(loaded.productionSite(site.id()).isPresent());
    }

    // --- Ownership capture / reassignment -----------------------------------------------------

    @Test
    void territoryCaptureTransfersGoodsWorkersAndAuditWithoutOldOwnerCredit() throws Exception {
        UUID oldOwner = addSettlement("Old Town", UNION, NORTH_AMERICAN.toString(), new BlockPos(0, 64, 0));
        UUID newOwner = addSettlement("New Town", PACT, NORTH_AMERICAN.toString(), new BlockPos(500, 64, 0));
        data.update(new SettlementRecord(oldOwner, "Old Town", NORTH_AMERICAN.toString(), UNION,
                Level.OVERWORLD, new BlockPos(0, 64, 0), SettlementStage.VILLAGE, 1, 0L));
        UUID territoryId = addTerritory(UNION, Level.OVERWORLD.location().toString(), 62, 62);
        UUID worker = addNpc(oldOwner, "Lumberjack", "newfrontiers:lumberjack", SITE_POS,
                NpcLifeState.ALIVE);
        gameTime.set(5L * 24000L);
        ProductionSiteRecord site = addSite(oldOwner, SAWMILL, SITE_POS, List.of(worker),
                Map.of(WHEAT, 7L), 2L, 0L, 5L, 5L);

        setTerritoryOwner(territoryId, PACT);
        ProductionSiteService service = service(NO_CREATION);
        service.runPass();

        ProductionSiteRecord captured = data.productionSite(site.id()).orElseThrow();
        assertEquals(newOwner, captured.ownerSettlementId());
        assertEquals(PACT, captured.factionId());
        assertEquals(Status.ACTIVE, captured.status());
        assertEquals(2, captured.ownershipRevision());
        assertEquals(Map.of(WHEAT, 7L), captured.inventory());
        assertEquals(2L, captured.copperRemainder());
        assertEquals(5L, captured.lastProcessedDay());
        assertEquals(5L, captured.lastTransferDay());
        assertEquals(List.of(worker), captured.workerNpcIds());
        assertEquals(0L, balance(oldOwner, WHEAT));
        assertEquals(0L, balance(oldOwner, ItemResource.parse("minecraft:oak_log")));
        assertEquals(0L, balance(newOwner, WHEAT));

        NpcRecord moved = data.npc(worker).orElseThrow();
        assertEquals(newOwner, moved.settlementId());
        assertEquals(NORTH_AMERICAN.toString(), moved.cultureId());
        assertEquals(PACT, moved.factionId());
        assertEquals("newfrontiers:lumberjack", moved.professionId());
        assertEquals(SITE_POS, moved.homePosition());
        assertEquals(1, data.npcs().size());
        assertEquals(0, data.get(oldOwner).orElseThrow().population());
        assertEquals(1, data.get(newOwner).orElseThrow().population());

        assertEquals(1, data.productionOwnershipTransfers().size());
        ProductionOwnershipTransferRecord transfer = data.productionOwnershipTransfers().getFirst();
        assertEquals(ProductionOwnershipTransferRecord.deterministicId(site.id(), 2), transfer.id());
        assertEquals(UNION, transfer.fromFaction());
        assertEquals(PACT, transfer.toFaction());
        assertEquals(oldOwner, transfer.fromSettlement());
        assertEquals(newOwner, transfer.toSettlement());
        assertEquals(1, transfer.fromOwnershipRevision());
        assertEquals(2, transfer.toOwnershipRevision());
        assertEquals(7L, transfer.inventoryUnitCount());
        assertEquals("territory-capture", transfer.source());
        assertTrue(data.isOperationApplied("production:" + site.id() + ":capture:2"));

        service.runPass();
        assertEquals(2, data.productionSite(site.id()).orElseThrow().ownershipRevision());
        assertEquals(1, data.productionOwnershipTransfers().size());

        NewFrontiersWorldData loaded = reload(data);
        AtomicLong daySix = new AtomicLong(6L * 24000L);
        reloadService(loaded, registry, daySix, 30, NO_CREATION).runPass();
        ProductionSiteRecord delivered = loaded.productionSite(site.id()).orElseThrow();
        assertEquals(0L, delivered.inventoryTotal());
        assertEquals(6L, delivered.lastTransferDay());
        assertEquals(2, delivered.ownershipRevision());
        assertEquals(0L, loaded.economy(oldOwner).orElseThrow().ledger().balance(WHEAT));
        assertEquals(0L, loaded.economy(oldOwner).orElseThrow()
                .ledger().balance(ItemResource.parse("minecraft:oak_log")));
        assertEquals(7L, loaded.economy(newOwner).orElseThrow().ledger().balance(WHEAT));
        assertEquals(4L, loaded.economy(newOwner).orElseThrow()
                .ledger().balance(ItemResource.parse("minecraft:oak_log")));
        assertEquals(2L, loaded.economy(newOwner).orElseThrow()
                .ledger().balance(ItemResource.parse("minecraft:spruce_log")));
        assertEquals(2L, loaded.economy(newOwner).orElseThrow()
                .ledger().balance(ItemResource.parse("minecraft:oak_planks")));
        assertEquals(1, loaded.productionOwnershipTransfers().size());
    }

    @Test
    void pendingReassignmentWithoutCityPreservesGoodsAndCompletesWhenCityFounds()
            throws Exception {
        UUID oldOwner = addSettlement("Old Pending", UNION, NORTH_AMERICAN.toString(),
                new BlockPos(0, 64, 0));
        UUID territoryId = addTerritory(UNION, Level.OVERWORLD.location().toString(), 62, 62);
        UUID worker = addNpc(oldOwner, "Lumberjack", "newfrontiers:lumberjack", SITE_POS,
                NpcLifeState.ALIVE);
        gameTime.set(6L * 24000L);
        ProductionSiteRecord site = addSite(oldOwner, SAWMILL, SITE_POS, List.of(worker),
                Map.of(WHEAT, 7L), 2L, 0L, 5L, 5L);

        setTerritoryOwner(territoryId, PACT);
        ProductionSiteService service = service(NO_CREATION);
        service.runPass();

        ProductionSiteRecord pending = data.productionSite(site.id()).orElseThrow();
        assertEquals(Status.PENDING_REASSIGNMENT, pending.status());
        assertEquals(PACT, pending.factionId());
        assertTrue(pending.ownerSettlementId() == null);
        assertEquals(2, pending.ownershipRevision());
        assertEquals(7L, pending.inventoryTotal());
        assertEquals(5L, pending.lastProcessedDay());
        assertEquals(5L, pending.lastTransferDay());
        assertEquals(List.of(worker), pending.workerNpcIds());
        assertEquals(0L, balance(oldOwner, WHEAT));
        assertTrue(service.metricsSummary().contains("pending=1"));

        service.runPass();
        assertEquals(2, data.productionSite(site.id()).orElseThrow().ownershipRevision());
        assertEquals(7L, data.productionSite(site.id()).orElseThrow().inventoryTotal());

        NewFrontiersWorldData loaded = reload(data);
        UUID newOwner = UUID.randomUUID();
        loaded.add(new SettlementRecord(newOwner, "New Town", NORTH_AMERICAN.toString(), PACT,
                Level.OVERWORLD, new BlockPos(500, 64, 0), SettlementStage.VILLAGE, 0, 0L));
        loaded.ensureEconomy(newOwner);
        AtomicLong sameDay = new AtomicLong(6L * 24000L);
        ProductionSiteService resumed = reloadService(loaded, registry, sameDay, 30, NO_CREATION);
        resumed.runPass();

        ProductionSiteRecord active = loaded.productionSite(site.id()).orElseThrow();
        assertEquals(Status.ACTIVE, active.status());
        assertEquals(newOwner, active.ownerSettlementId());
        assertEquals(3, active.ownershipRevision());
        assertEquals(0L, active.inventoryTotal());
        assertEquals(6L, active.lastTransferDay());
        assertEquals(newOwner, loaded.npc(worker).orElseThrow().settlementId());
        assertEquals(PACT, loaded.npc(worker).orElseThrow().factionId());
        assertEquals(0L, loaded.economy(oldOwner).orElseThrow().ledger().balance(WHEAT));
        assertEquals(7L, loaded.economy(newOwner).orElseThrow().ledger().balance(WHEAT));
        assertEquals(4L, loaded.economy(newOwner).orElseThrow()
                .ledger().balance(ItemResource.parse("minecraft:oak_log")));
        assertEquals(1, loaded.productionOwnershipTransfers().size());
        ProductionOwnershipTransferRecord transfer = loaded.productionOwnershipTransfers().getFirst();
        assertEquals(oldOwner, transfer.fromSettlement());
        assertEquals(newOwner, transfer.toSettlement());
        assertEquals(2, transfer.fromOwnershipRevision());
        assertEquals(3, transfer.toOwnershipRevision());

        resumed.runPass();
        assertEquals(3, loaded.productionSite(site.id()).orElseThrow().ownershipRevision());
        assertEquals(1, loaded.productionOwnershipTransfers().size());
        assertEquals(7L, loaded.economy(newOwner).orElseThrow().ledger().balance(WHEAT));
    }

    // --- Scheduler cursor / metrics -----------------------------------------------------------

    @Test
    void fairRoundRobinCursorProcessesSitesDeterministicallyAcrossPasses() throws Exception {
        UUID owner = addSettlement("Cursor");
        addTerritory(UNION, Level.OVERWORLD.location().toString(), 62, 62);
        gameTime.set(24000L);
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            ids.add(addSite(owner, WHEAT_FARM, new BlockPos(1000 + i, 64, 1000), List.of(),
                    Map.of(), 0L, 0L, 0L, 0L).id());
        }
        ids.sort(java.util.Comparator.comparing(UUID::toString));
        ProductionSiteService service = service(NO_CREATION).configureLimits(2, 30);
        service.runPass();
        assertEquals(2, service.cursor());
        assertTrue(service.metricsSummary().contains("cursor=2"));
        assertTrue(service.metricsSummary().contains("work=2"));
        assertTrue(service.metricsSummary().contains("passMs="));
        assertTrue(service.metricsSummary().contains("pending=0"));
        assertEquals(1L, data.productionSite(ids.get(0)).orElseThrow().lastProcessedDay());
        assertEquals(1L, data.productionSite(ids.get(1)).orElseThrow().lastProcessedDay());
        assertEquals(0L, data.productionSite(ids.get(2)).orElseThrow().lastProcessedDay());

        service.runPass();
        assertEquals(4, service.cursor());
        assertEquals(1L, data.productionSite(ids.get(2)).orElseThrow().lastProcessedDay());
        assertEquals(1L, data.productionSite(ids.get(3)).orElseThrow().lastProcessedDay());
        assertEquals(0L, data.productionSite(ids.get(4)).orElseThrow().lastProcessedDay());

        service.runPass();
        assertEquals(1, service.cursor());
        assertEquals(1L, data.productionSite(ids.get(4)).orElseThrow().lastProcessedDay());
        assertTrue(service.metricsSummary().contains("work=6"));
    }
}

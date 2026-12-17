// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.production;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.cartography.FactionTerritory;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class ProductionPlacementTest {
    private static final ResourceLocation SAWMILL = ResourceLocation.parse("newfrontiers:sawmill");
    private static final ResourceLocation COAL = ResourceLocation.parse("newfrontiers:coal_mine");
    private static final ResourceLocation LAVA_LAKE = ResourceLocation.parse("newfrontiers:lava_lake");
    private static final ResourceLocation WHEAT = ResourceLocation.parse("newfrontiers:wheat_farm");
    private static final ResourceLocation DAIRY = ResourceLocation.parse("newfrontiers:dairy_farm");
    private static final ResourceLocation RIVER = ResourceLocation.parse("newfrontiers:river_fishery");
    private static final ResourceLocation OCEAN = ResourceLocation.parse("newfrontiers:ocean_fishery");

    private static final class FakeTerrainProbe implements TerrainProbe {
        boolean loaded = true;
        int forest = 0;
        boolean solid = false;
        boolean soil = false;
        boolean water = false;
        String biome = "";

        @Override
        public boolean isLoaded(BlockPos pos) {
            return loaded;
        }

        @Override
        public int forestBlockCount(BlockPos center, int horizontalRadius) {
            return forest;
        }

        @Override
        public boolean isSolidGround(BlockPos pos) {
            return solid;
        }

        @Override
        public boolean isSoilGround(BlockPos pos) {
            return soil;
        }

        @Override
        public boolean hasWaterNearby(BlockPos center, int horizontalRadius) {
            return water;
        }

        @Override
        public boolean biomePathContains(BlockPos pos, String token) {
            return biome.contains(token);
        }
    }

    @Test
    void geographyValidationCoversForestMiningLavaLakeAgricultureAndFisheries() {
        ProductionRegistry registry = ProductionRegistry.loadClasspath();
        BlockPos pos = new BlockPos(100, 64, 100);
        FakeTerrainProbe probe = new FakeTerrainProbe();

        probe.forest = 8;
        assertTrue(PlacementValidator.validateGeography(registry.get(SAWMILL).orElseThrow(), pos, probe).valid());
        probe.forest = 7;
        assertFalse(PlacementValidator.validateGeography(registry.get(SAWMILL).orElseThrow(), pos, probe).valid());

        probe.solid = true;
        assertTrue(PlacementValidator.validateGeography(registry.get(COAL).orElseThrow(), pos, probe).valid());
        assertTrue(PlacementValidator.validateGeography(registry.get(LAVA_LAKE).orElseThrow(), pos, probe).valid());
        probe.solid = false;
        assertFalse(PlacementValidator.validateGeography(registry.get(COAL).orElseThrow(), pos, probe).valid());
        assertFalse(PlacementValidator.validateGeography(registry.get(LAVA_LAKE).orElseThrow(), pos, probe).valid());

        probe.soil = true;
        assertTrue(PlacementValidator.validateGeography(registry.get(WHEAT).orElseThrow(), pos, probe).valid());
        assertTrue(PlacementValidator.validateGeography(registry.get(DAIRY).orElseThrow(), pos, probe).valid());
        probe.soil = false;
        assertFalse(PlacementValidator.validateGeography(registry.get(WHEAT).orElseThrow(), pos, probe).valid());
        assertFalse(PlacementValidator.validateGeography(registry.get(DAIRY).orElseThrow(), pos, probe).valid());

        probe.water = true;
        probe.biome = "minecraft:river";
        assertTrue(PlacementValidator.validateGeography(registry.get(RIVER).orElseThrow(), pos, probe).valid());
        assertFalse(PlacementValidator.validateGeography(registry.get(OCEAN).orElseThrow(), pos, probe).valid());
        probe.biome = "minecraft:ocean";
        assertTrue(PlacementValidator.validateGeography(registry.get(OCEAN).orElseThrow(), pos, probe).valid());
        assertFalse(PlacementValidator.validateGeography(registry.get(RIVER).orElseThrow(), pos, probe).valid());
        probe.water = false;
        assertFalse(PlacementValidator.validateGeography(registry.get(OCEAN).orElseThrow(), pos, probe).valid());
        assertFalse(PlacementValidator.validateGeography(registry.get(RIVER).orElseThrow(), pos, probe).valid());

        probe.loaded = false;
        assertFalse(PlacementValidator.validateGeography(registry.get(SAWMILL).orElseThrow(), pos, probe).valid());
    }

    @Test
    void territoryAndOverlapValidation() {
        assertTrue(PlacementValidator.validateTerritory("newfrontiers:new_world_union",
                "newfrontiers:new_world_union").valid());
        assertFalse(PlacementValidator.validateTerritory(null, "newfrontiers:new_world_union").valid());
        assertFalse(PlacementValidator.validateTerritory("newfrontiers:eastern_pact",
                "newfrontiers:new_world_union").valid());

        PlacementValidator.Box candidate = PlacementValidator.defaultFootprint(new BlockPos(10, 64, 10));
        assertEquals(6, candidate.minX());
        assertEquals(14, candidate.maxX());
        assertTrue(PlacementValidator.validateOverlap(candidate,
                List.of(PlacementValidator.defaultFootprint(new BlockPos(100, 64, 100)))).valid());
        assertFalse(PlacementValidator.validateOverlap(candidate,
                List.of(PlacementValidator.defaultFootprint(new BlockPos(12, 64, 12)))).valid());
        PlacementValidator.Box touching = new PlacementValidator.Box(14, 6, 20, 14);
        assertFalse(PlacementValidator.validateOverlap(candidate, List.of(touching)).valid());
        PlacementValidator.Box adjacent = new PlacementValidator.Box(15, 6, 20, 14);
        assertTrue(PlacementValidator.validateOverlap(candidate, List.of(adjacent)).valid());
    }

    @Test
    void createSiteValidatesOwnerTypeTerritoryAndOverlapBeforeTerrain() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID ownerId = UUID.randomUUID();
        SettlementRecord owner = new SettlementRecord(ownerId, "Town", "newfrontiers:north_american",
                "newfrontiers:new_world_union", Level.OVERWORLD, new BlockPos(0, 64, 0),
                SettlementStage.VILLAGE, 4, 0L);
        data.add(owner);
        ProductionSiteService service = new ProductionSiteService(data,
                ProductionRegistry.loadClasspath(), () -> 0L, null, null);

        SettlementDataException unknownOwner = assertThrows(SettlementDataException.class,
                () -> service.createSite(UUID.randomUUID(), SAWMILL, new BlockPos(500, 64, 500)));
        assertTrue(unknownOwner.getMessage().contains("owner settlement"));

        SettlementDataException unknownType = assertThrows(SettlementDataException.class,
                () -> service.createSite(ownerId, ResourceLocation.parse("newfrontiers:missing"),
                        new BlockPos(500, 64, 500)));
        assertTrue(unknownType.getMessage().contains("unknown production type"));

        SettlementDataException noTerritory = assertThrows(SettlementDataException.class,
                () -> service.createSite(ownerId, SAWMILL, new BlockPos(500, 64, 500)));
        assertTrue(noTerritory.getMessage().contains("territory"));

        FactionTerritory territory = new FactionTerritory(UUID.randomUUID(),
                "newfrontiers:new_world_union", Level.OVERWORLD.location().toString(),
                List.of(FactionTerritory.chunkKey(0, 0), FactionTerritory.chunkKey(31, 31)),
                1L, 0L, 0L, true, "test");
        data.putFactionTerritory(territory);

        SettlementDataException overlap = assertThrows(SettlementDataException.class,
                () -> service.createSite(ownerId, SAWMILL, new BlockPos(10, 64, 10)));
        assertTrue(overlap.getMessage().contains("overlaps"));

        SettlementDataException noServer = assertThrows(SettlementDataException.class,
                () -> service.createSite(ownerId, SAWMILL, new BlockPos(500, 64, 500)));
        assertTrue(noServer.getMessage().contains("server is unavailable"));
    }
}

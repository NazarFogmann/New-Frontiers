// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.territory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.construction.BlockKind;
import com.newfrontiers.construction.BuildingCategory;
import com.newfrontiers.construction.BuildingDefinition;
import com.newfrontiers.construction.PlacementPolicy;
import com.newfrontiers.construction.SiteWorld;
import com.newfrontiers.construction.StructureBlueprint;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.settlement.SettlementStage;
import com.newfrontiers.settlement.TerritoryPlan;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

class SiteFeasibilityLifecycleTest {
    private static final ResourceLocation ID = ResourceLocation.parse("newfrontiers:test_building");

    private static BuildingDefinition definition(int w, int h, int d, BuildingCategory category, boolean warehouse) {
        StructureBlueprint structure = new StructureBlueprint(new Vec3i(w, h, d), List.of(
                new StructureBlueprint.Operation(0, 0, 0, w - 1, 0, d - 1, "minecraft:oak_planks", false)));
        return new BuildingDefinition(ID, "Test", "", SettlementStage.CAMP, Set.of(), Set.of(), structure,
                Map.of(ItemResource.of(ResourceLocation.parse("minecraft:oak_planks")), 1), category,
                PlacementPolicy.AIR_ONLY, "", true, false, null, "test", 1, 10,
                new BlockPos(w / 2, 1, 0), List.of(), 1, 0, "residential", null,
                warehouse ? "central_warehouse" : "", warehouse ? List.of(new BlockPos(0, 1, 0)) : List.of(), List.of(), "");
    }

    private static final class FlatWorld implements SiteWorld {
        boolean loaded = true;
        boolean blockedVolume = false;
        final Map<Long, BlockKind> overrides = new HashMap<>();

        @Override
        public BlockKind kindAt(BlockPos pos) {
            if (!loaded) return BlockKind.UNLOADED;
            if (pos.getY() > 63 && pos.getY() <= 120) {
                return blockedVolume ? BlockKind.BLOCK_ENTITY : BlockKind.AIR;
            }
            return BlockKind.SOLID;
        }

        @Override
        public int groundY(int x, int z, int minY, int maxY) {
            return loaded ? 63 : Integer.MIN_VALUE;
        }

        @Override
        public int minBuildHeight() { return -64; }
        @Override
        public int maxBuildHeight() { return 320; }
    }

    private static final class FlatRoad implements RoadRoutePlanner.Terrain {
        boolean loaded = true;
        @Override
        public RoadRoutePlanner.Cell sample(int x, int z) {
            if (!loaded) return RoadRoutePlanner.Cell.unloaded(x, z);
            return new RoadRoutePlanner.Cell(x, z, 64, true, false, 6, false, false);
        }
    }

    @Test
    void approvesFlatSiteAndPersistsApprovedWarehouseLocation() throws Exception {
        FlatWorld world = new FlatWorld();
        FlatRoad road = new FlatRoad();
        SiteFeasibilityService.Result result = SiteFeasibilityService.evaluate(new BlockPos(0, 64, 0),
                definition(5, 3, 5, BuildingCategory.STORAGE, true),
                definition(3, 2, 3, BuildingCategory.HOUSING, false), world, road, 8);
        assertTrue(result.approved(), result.rejectionReason() + " " + result.diagnostics());
        assertNotNull(result.warehouseOrigin());
        assertTrue(result.roadFeasible());
        assertTrue(result.perimeterFeasible());
        assertTrue(result.buildingZones() >= SiteFeasibilityService.DEFAULT_MIN_BUILDING_ZONES);
        TerritoryPlan plan = new TerritoryPlan(UUID.randomUUID(), "minecraft:overworld", new BlockPos(0, 64, 0),
                -10, -10, 10, 10, List.of(new TerritoryPlan.Vertex(-10, -10), new TerritoryPlan.Vertex(10, -10),
                new TerritoryPlan.Vertex(10, 10), new TerritoryPlan.Vertex(-10, 10)),
                60, 70, 64, 100, 20, 0, 0, 0, 30, 30, "corridors", "perimeter", 0, 0, 0, false,
                "APPROVED_MAX_ENVELOPE", 1, result.warehouseOrigin(), result.warehouseRotation());
        TerritoryPlan loaded = TerritoryPlan.fromTag(plan.toTag());
        assertEquals(result.warehouseOrigin(), loaded.approvedWarehouseOrigin());
        assertEquals(result.warehouseRotation(), loaded.approvedWarehouseRotation());
        assertNull(TerritoryService.preparationRejectionReason(loaded));
        TerritoryPlan old = new TerritoryPlan(UUID.randomUUID(), "minecraft:overworld", new BlockPos(0, 64, 0),
                -10, -10, 10, 10, List.of(), 60, 70, 64, 0, 0, 0, 0, 0, 30, 30, "", "", 0, 0, 0, false, "old", 1);
        assertNotNull(TerritoryService.preparationRejectionReason(old));
    }

    @Test
    void rejectsUnloadedCenterWithoutApprovalAndNeverTreatsAsEmpty() {
        FlatWorld world = new FlatWorld();
        world.loaded = false;
        SiteFeasibilityService.Result result = SiteFeasibilityService.evaluate(new BlockPos(0, 64, 0),
                definition(5, 3, 5, BuildingCategory.STORAGE, true),
                definition(3, 2, 3, BuildingCategory.HOUSING, false), world, new FlatRoad(), 8);
        assertFalse(result.approved());
        assertNull(result.warehouseOrigin());
        assertTrue(result.rejectionReason().toLowerCase().contains("unloaded"));
    }

    @Test
    void rejectsInfeasibleWarehouseSearchWithNoApprovedOrigin() {
        FlatWorld world = new FlatWorld();
        world.blockedVolume = true;
        SiteFeasibilityService.Result result = SiteFeasibilityService.evaluate(new BlockPos(0, 64, 0),
                definition(5, 3, 5, BuildingCategory.STORAGE, true),
                definition(3, 2, 3, BuildingCategory.HOUSING, false), world, new FlatRoad(), 8);
        assertFalse(result.approved());
        assertNull(result.warehouseOrigin());
        assertTrue(result.rejectionReason().contains("no valid terrain-adaptive"), result.toString());
    }

    @Test
    void rejectsRoadInfeasibleSiteBeforeCreation() {
        FlatWorld world = new FlatWorld();
        FlatRoad road = new FlatRoad();
        road.loaded = false;
        SiteFeasibilityService.Result result = SiteFeasibilityService.evaluate(new BlockPos(0, 64, 0),
                definition(1, 3, 1, BuildingCategory.STORAGE, true),
                definition(1, 2, 1, BuildingCategory.HOUSING, false), world, road, 4);
        assertFalse(result.approved());
        assertTrue(result.rejectionReason().contains("road corridor"));
    }
}

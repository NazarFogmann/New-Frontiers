// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.production;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.construction.BuildingCategory;
import com.newfrontiers.construction.BuildingDefinition;
import com.newfrontiers.construction.PlacementPolicy;
import com.newfrontiers.construction.StructureBlueprint;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.persistence.ProductionSiteRecord;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.settlement.SettlementStage;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class ProductionStructureValidatorTest {
    private static final ResourceLocation ID = ResourceLocation.parse("newfrontiers:validator_test");

    private static BuildingDefinition definition() {
        StructureBlueprint structure = new StructureBlueprint(new Vec3i(3, 2, 3), List.of(
                new StructureBlueprint.Operation(0, 0, 0, 2, 0, 2, "minecraft:oak_fence", false),
                new StructureBlueprint.Operation(1, 1, 1, 1, 1, 2,
                        "minecraft:red_bed[part=foot,facing=south]", false),
                new StructureBlueprint.Operation(1, 1, 2, 1, 1, 2,
                        "minecraft:red_bed[part=head,facing=south]", false)));
        return new BuildingDefinition(ID, "Validator Test", "", SettlementStage.OUTPOST, Set.of(),
                Set.of(ResourceLocation.parse("newfrontiers:new_world_union")), structure, Map.of(),
                BuildingCategory.WORKSHOP, PlacementPolicy.AIR_ONLY, "", false, false, null,
                "test", 1, 1);
    }

    @Test
    void rotationBedDiscoveryAndMaterialAccountingAreDeterministic() {
        BuildingDefinition def = definition();
        var placements = ProductionStructureValidator.rotatedPlacements(def, 1);
        assertEquals(11, placements.size());
        var heads = ProductionStructureValidator.bedHeadOffsets(def, 1);
        assertEquals(1, heads.size());
        // Clockwise rotation of (1,1,2) in a 3x3 footprint -> (0,1,1).
        assertEquals(new BlockPos(0, 1, 1), heads.getFirst());
        Map<ItemResource, Integer> materials = ProductionStructureValidator.materialRequirements(placements);
        assertEquals(9, materials.get(ItemResource.parse("minecraft:oak_fence")));
        assertEquals(2, materials.get(ItemResource.parse("minecraft:red_bed")));
    }

    @Test
    void missingWorldOrUnloadedChunkIsDeferredNotMarkedDamaged() {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        ProductionSiteRecord site = new ProductionSiteRecord(UUID.randomUUID(),
                ResourceLocation.parse("newfrontiers:lava_lake"),
                Level.OVERWORLD.location().toString(), new BlockPos(0, 64, 0), ID, 0,
                "newfrontiers:new_world_union", null, "newfrontiers:north_american",
                ProductionSiteRecord.Status.QUARANTINED, 1, 1, "", List.of(), 0, 0, 10L,
                Map.of(), 0L, 0L, 0L, 0L, 0L, -1L, 0L, 0L, "test");
        ProductionStructureValidator.Inspection inspection =
                ProductionStructureValidator.inspect(data, null, site);
        assertEquals(ProductionStructureValidator.InspectionState.UNLOADED, inspection.state());
        assertFalse(inspection.ready());
        assertTrue(inspection.mismatches().isEmpty());
    }
}

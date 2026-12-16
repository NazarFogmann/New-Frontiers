// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class SettlementBuildingCapTest {
    private static final ResourceKey<Level> DIMENSION = Level.OVERWORLD;
    private static final UUID SETTLEMENT_ID = UUID.fromString("00000000-0000-0000-0000-000000000301");

    private static BuildingDefinition def(String path, BuildingCategory category) {
        StructureBlueprint structure = new StructureBlueprint(new Vec3i(1, 1, 1),
                List.of(new StructureBlueprint.Operation(0, 0, 0, 0, 0, 0, "minecraft:stone", false)));
        return new BuildingDefinition(ResourceLocation.parse("newfrontiers:" + path), path, "", SettlementStage.CAMP,
                Set.of(), Set.of(), structure, Map.of(), category, PlacementPolicy.AIR_ONLY, "", false, false,
                null, "test", 1, 10);
    }

    private static BuildingDefinition perimeter() {
        StructureBlueprint structure = new StructureBlueprint(new Vec3i(9, 8, 9),
                List.of(new StructureBlueprint.Operation(0, 0, 0, 0, 0, 0, "minecraft:stone_bricks", false)));
        return new BuildingDefinition(ResourceLocation.parse("newfrontiers:infra_perimeter_stone_straight"),
                "wall", "", SettlementStage.CAMP, Set.of(), Set.of(), structure, Map.of(),
                BuildingCategory.INFRASTRUCTURE, PlacementPolicy.NATURAL_REPLACEABLE, "", false, false,
                null, "test", 1, 50, new BlockPos(4, 1, 0), List.of(), 0, 0, "infrastructure", null,
                "perimeter_stone_straight", List.of(), List.of(), "straight");
    }

    private static NewFrontiersWorldData data() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        data.add(new SettlementRecord(SETTLEMENT_ID, "Cap Town", "newfrontiers:north_american",
                "newfrontiers:new_world_union", DIMENSION, new BlockPos(0, 64, 0), SettlementStage.CAMP, 1, 0));
        return data;
    }

    private static BuildingInstance instance(BuildingDefinition def, int index) throws Exception {
        NewFrontiersWorldData ignored = null;
        return new BuildingInstance(UUID.randomUUID(), SETTLEMENT_ID, def.id(), DIMENSION,
                new BlockPos(index * 4, 64, 0), index);
    }

    private static ConstructionProject project(BuildingDefinition def, int index) {
        return new ConstructionProject(UUID.randomUUID(), SETTLEMENT_ID, def.id(), DIMENSION,
                new BlockPos(index * 4, 64, 20), new BlockPos(0, 64, 0), ProjectStatus.PLANNED, 0,
                def.materials(), Map.of(), 1L, 1L, "", def.priority());
    }

    @Test
    void enforcesHardCapAt29Allowed30Full31Rejected() throws Exception {
        NewFrontiersWorldData data = data();
        BuildingDefinition house = def("cap_house", BuildingCategory.HOUSING);
        BuildingRegistry registry = BuildingRegistry.of(Map.of(house.id(), house));
        for (int i = 0; i < 29; i++) {
            data.addBuilding(instance(house, i));
        }
        assertEquals(29, SettlementBuildingCap.usage(data, registry, SETTLEMENT_ID).used());
        SettlementBuildingCap.requireCapacity(data, registry, SETTLEMENT_ID, house);
        data.addBuilding(instance(house, 29));
        assertEquals(30, SettlementBuildingCap.usage(data, registry, SETTLEMENT_ID).used());
        assertThrows(SettlementDataException.class,
                () -> SettlementBuildingCap.requireCapacity(data, registry, SETTLEMENT_ID, house));
        assertEquals("settlement=" + SETTLEMENT_ID + " used=30/30", SettlementBuildingCap.describe(
                data, registry, SETTLEMENT_ID).substring(0, ("settlement=" + SETTLEMENT_ID + " used=30/30").length()));
    }

    @Test
    void activeProjectsReserveCapSlotsAndCancellationFreesThem() throws Exception {
        NewFrontiersWorldData data = data();
        BuildingDefinition house = def("cap_house2", BuildingCategory.HOUSING);
        BuildingRegistry registry = BuildingRegistry.of(Map.of(house.id(), house));
        for (int i = 0; i < 29; i++) {
            data.addProject(project(house, i));
        }
        assertEquals(29, SettlementBuildingCap.usage(data, registry, SETTLEMENT_ID).activeProjects());
        data.addProject(project(house, 29));
        assertEquals(30, SettlementBuildingCap.usage(data, registry, SETTLEMENT_ID).used());
        assertThrows(SettlementDataException.class,
                () -> SettlementBuildingCap.requireCapacity(data, registry, SETTLEMENT_ID, house));
        ConstructionProject cancelled = data.projectsForSettlement(SETTLEMENT_ID).get(0)
                .withStatus(ProjectStatus.CANCELLED, "cancelled", 2L);
        data.updateProject(cancelled);
        assertEquals(29, SettlementBuildingCap.usage(data, registry, SETTLEMENT_ID).used());
        SettlementBuildingCap.requireCapacity(data, registry, SETTLEMENT_ID, house);
    }

    @Test
    void perimeterWallsAndInfrastructureDoNotCountButCompletedBuildingsSurviveRestart() throws Exception {
        NewFrontiersWorldData data = data();
        BuildingDefinition house = def("cap_house3", BuildingCategory.HOUSING);
        BuildingDefinition wall = perimeter();
        BuildingRegistry registry = BuildingRegistry.of(Map.of(house.id(), house, wall.id(), wall));
        for (int i = 0; i < 30; i++) {
            data.addBuilding(instance(house, i));
        }
        data.addBuilding(new BuildingInstance(UUID.randomUUID(), SETTLEMENT_ID, wall.id(), DIMENSION,
                new BlockPos(0, 64, 70), 1L));
        data.addProject(new ConstructionProject(UUID.randomUUID(), SETTLEMENT_ID, wall.id(), DIMENSION,
                new BlockPos(0, 64, 90), new BlockPos(0, 64, 0), ProjectStatus.PLANNED, 0,
                Map.of(), Map.of(), 1L, 1L, "", 50));
        assertEquals(30, SettlementBuildingCap.usage(data, registry, SETTLEMENT_ID).used());
        SettlementBuildingCap.requireCapacity(data, registry, SETTLEMENT_ID, wall);
        assertThrows(SettlementDataException.class,
                () -> SettlementBuildingCap.requireCapacity(data, registry, SETTLEMENT_ID, house));

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(data.save(new CompoundTag(), null), null);
        assertEquals(30, SettlementBuildingCap.usage(loaded, registry, SETTLEMENT_ID).used());
        assertThrows(SettlementDataException.class,
                () -> SettlementBuildingCap.requireCapacity(loaded, registry, SETTLEMENT_ID, house));

        BuildingInstance removed = loaded.buildingsForSettlement(SETTLEMENT_ID).stream()
                .filter(b -> b.buildingId().equals(house.id())).findFirst().orElseThrow();
        loaded.removeBuilding(removed.id());
        assertEquals(29, SettlementBuildingCap.usage(loaded, registry, SETTLEMENT_ID).used());
        SettlementBuildingCap.requireCapacity(loaded, registry, SETTLEMENT_ID, house);
    }
}

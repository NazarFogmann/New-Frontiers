// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CentralWarehouseTest {
    private static final ResourceKey<Level> DIMENSION = Level.OVERWORLD;
    private static final ItemResource PLANKS = ItemResource.of(ResourceLocation.parse("minecraft:oak_planks"));
    private static final UUID SETTLEMENT_ID = UUID.fromString("00000000-0000-0000-0000-000000000201");

    private NewFrontiersWorldData data;
    private FakeWorld world;

    private static ResourceLocation id(String value) {
        return ResourceLocation.parse(value);
    }

    @BeforeEach
    void setUp() throws Exception {
        data = NewFrontiersWorldData.empty();
        data.add(new SettlementRecord(SETTLEMENT_ID, "Warehouse Town", "newfrontiers:north_american",
                "newfrontiers:new_world_union", DIMENSION, new BlockPos(0, 64, 0), SettlementStage.CAMP, 1, 0));
        world = new FakeWorld();
    }

    private static BuildingDefinition building(String name, int planks, int offsetX, int offsetZ) {
        List<StructureBlueprint.Operation> ops = new ArrayList<>();
        for (int i = 0; i < planks; i++) {
            ops.add(new StructureBlueprint.Operation(offsetX, 0, offsetZ, offsetX, 0, offsetZ,
                    "minecraft:oak_planks", false));
        }
        int width = Math.max(1, offsetX + 1);
        int depth = Math.max(1, offsetZ + 1);
        StructureBlueprint structure = new StructureBlueprint(new Vec3i(width, 1, depth), ops);
        return new BuildingDefinition(id("newfrontiers:" + name), name, "", SettlementStage.CAMP,
                Set.of(), Set.of(), structure, Map.of(PLANKS, planks), BuildingCategory.HOUSING,
                PlacementPolicy.AIR_ONLY, "housing", true, false, null, "test", 1, 100);
    }

    private static BuildingDefinition warehouseDefinition(int width, int depth, List<BlockPos> containers) {
        List<StructureBlueprint.Operation> ops = new ArrayList<>();
        for (BlockPos c : containers) {
            ops.add(new StructureBlueprint.Operation(c.getX(), c.getY(), c.getZ(),
                    c.getX(), c.getY(), c.getZ(), "minecraft:chest", false));
        }
        if (ops.isEmpty()) {
            ops.add(new StructureBlueprint.Operation(0, 0, 0, 0, 0, 0, "minecraft:chest", false));
        }
        StructureBlueprint structure = new StructureBlueprint(new Vec3i(width, 4, depth), ops);
        return new BuildingDefinition(id("newfrontiers:shared_warehouse"), "Warehouse", "", SettlementStage.CAMP,
                Set.of(), Set.of(), structure, Map.of(ItemResource.of(id("minecraft:chest")), ops.size()),
                BuildingCategory.STORAGE, PlacementPolicy.AIR_ONLY, "storage", false, false, null, "test", 1, 10,
                new BlockPos(0, 1, 0), List.of(), 0, 0, "storage", null,
                "central_warehouse", containers, List.of(), "");
    }

    private ConstructionProject project(BuildingDefinition definition, int tick) {
        return new ConstructionProject(UUID.randomUUID(), SETTLEMENT_ID, definition.id(), DIMENSION,
                new BlockPos(40, 64, 40), new BlockPos(0, 64, 0), ProjectStatus.PLANNED, 0,
                definition.materials(), Map.of(), tick, tick, "", definition.priority(), true, List.of());
    }

    private static BlockPos chest(int x, int z) {
        return new BlockPos(x, 64, z);
    }

    @Test
    void supplyComesStrictlyFromTheSingleWarehouseRecord() throws Exception {
        BuildingDefinition def = building("house_a", 6, 0, 0);
        BuildingRegistry registry = BuildingRegistry.of(Map.of(def.id(), def));
        world.put(chest(0, 0), new InMemoryMaterialStore().add(PLANKS, 4));
        world.put(chest(2, 0), new InMemoryMaterialStore().add(PLANKS, 10));
        data.putCentralWarehouse(new CentralWarehouse(SETTLEMENT_ID, id("newfrontiers:shared_warehouse"),
                null, DIMENSION, new BlockPos(0, 64, 0), List.of(chest(0, 0)),
                CentralWarehouse.Status.ACTIVE, "active", 1L));
        ConstructionProject waited = MaterialSupply.initialReservation(
                data, world, registry, project(def, 1), 2L);
        assertEquals(ProjectStatus.WAITING_FOR_MATERIALS, waited.status(),
                "a nearby non-warehouse chest must not be used");
        assertTrue(waited.reservations().isEmpty());
        assertEquals(14, world.stores.get(chest(0, 0).asLong()).total()
                + world.stores.get(chest(2, 0).asLong()).total());

        data.putCentralWarehouse(new CentralWarehouse(SETTLEMENT_ID, id("newfrontiers:shared_warehouse"),
                null, DIMENSION, new BlockPos(0, 64, 0), List.of(chest(0, 0), chest(2, 0)),
                CentralWarehouse.Status.ACTIVE, "expanded", 3L));
        ConstructionProject ready = MaterialSupply.initialReservation(
                data, world, registry, project(def, 4), 5L);
        assertEquals(ProjectStatus.READY, ready.status());
        assertEquals(6, ready.totalReserved(PLANKS));
        assertTrue(MaterialSupply.sourceCount(ready.reservations()) >= 1);
    }

    @Test
    void missingDestroyedAndUnloadedWarehouseStatesAreDiagnosedWithoutForceLoading() throws Exception {
        BuildingDefinition warehouse = warehouseDefinition(3, 3, List.of(new BlockPos(1, 1, 1)));
        BuildingRegistry registry = BuildingRegistry.of(Map.of(warehouse.id(), warehouse));
        world.put(chest(0, 0), new InMemoryMaterialStore().add(PLANKS, 2));
        data.putCentralWarehouse(new CentralWarehouse(SETTLEMENT_ID, warehouse.id(), null, DIMENSION,
                new BlockPos(0, 64, 0), List.of(chest(0, 0)), CentralWarehouse.Status.ACTIVE, "", 0L));

        WarehouseSupport.Diagnostics active = WarehouseSupport.diagnostics(data, world, registry, SETTLEMENT_ID);
        assertEquals("ACTIVE", active.status());
        assertTrue(active.invariantOk());
        assertEquals(1, active.recordCount());
        assertEquals(1, active.accessibleContainers());

        world.unloaded.add(chest(0, 0).asLong());
        WarehouseSupport.Diagnostics unloaded = WarehouseSupport.diagnostics(data, world, registry, SETTLEMENT_ID);
        assertEquals("UNLOADED", unloaded.status());
        assertFalse(unloaded.invariantOk() && unloaded.loadedContainers() > 0);
        assertTrue(world.unloaded.contains(chest(0, 0).asLong()), "diagnostics must never force-load");
        BuildingDefinition def = building("house_b", 1, 0, 0);
        BuildingRegistry houseRegistry = BuildingRegistry.of(Map.of(def.id(), def));
        ConstructionProject waited = MaterialSupply.initialReservation(
                data, world, houseRegistry, project(def, 1), 2L);
        assertEquals(ProjectStatus.WAITING_FOR_MATERIALS, waited.status());
        assertTrue(world.unloaded.contains(chest(0, 0).asLong()));

        world.unloaded.clear();
        world.stores.remove(chest(0, 0).asLong());
        WarehouseSupport.Diagnostics destroyed = WarehouseSupport.diagnostics(data, world, registry, SETTLEMENT_ID);
        assertEquals("DESTROYED", destroyed.status());
        assertEquals(0, destroyed.accessibleContainers());

        data.removeCentralWarehouse(SETTLEMENT_ID);
        WarehouseSupport.Diagnostics missing = WarehouseSupport.diagnostics(data, world, registry, SETTLEMENT_ID);
        assertFalse(missing.present());
        assertEquals("MISSING", missing.status());
        assertFalse(missing.invariantOk());
        assertTrue(missing.message().contains("no central warehouse"));
    }

    @Test
    void stagedWarehouseActivatesToItsOwnPhysicalContainers() throws Exception {
        List<BlockPos> localContainers = List.of(new BlockPos(1, 1, 1), new BlockPos(3, 1, 2));
        BuildingDefinition warehouse = warehouseDefinition(5, 4, localContainers);
        BuildingRegistry registry = BuildingRegistry.of(Map.of(warehouse.id(), warehouse));
        world.put(chest(-4, -4), new InMemoryMaterialStore().add(PLANKS, 10));
        CentralWarehouse staged = WarehouseSupport.ensureStaging(data, world, registry,
                data.get(SETTLEMENT_ID).orElseThrow(), warehouse, new BlockPos(20, 64, 20), 0, null, 5L);
        assertEquals(CentralWarehouse.Status.STAGED, staged.status());
        assertNotNull(staged.containers());
        assertEquals(1, staged.containers().size());
        assertTrue(staged.containers().contains(chest(-4, -4)));

        world.put(new BlockPos(21, 65, 21), new InMemoryMaterialStore());
        world.put(new BlockPos(23, 65, 22), new InMemoryMaterialStore());
        ConstructionProject project = new ConstructionProject(UUID.randomUUID(), SETTLEMENT_ID, warehouse.id(),
                DIMENSION, new BlockPos(20, 64, 20), chest(-4, -4), ProjectStatus.COMPLETED, 0,
                warehouse.materials(), Map.of(), 5L, 5L, "", 10, true, List.of(), 0);
        WarehouseSupport.activate(data, project, warehouse, world, 6L);
        CentralWarehouse active = data.centralWarehouse(SETTLEMENT_ID).orElseThrow();
        assertEquals(CentralWarehouse.Status.ACTIVE, active.status());
        assertEquals(List.of(new BlockPos(21, 65, 21), new BlockPos(23, 65, 22)), active.containers());
        assertEquals(project.id(), active.buildingInstanceId());
        assertEquals(1, data.centralWarehouses().size());
        assertThrows(SettlementDataException.class, () -> WarehouseSupport.ensureStaging(data, world, registry,
                data.get(SETTLEMENT_ID).orElseThrow(), warehouse, new BlockPos(30, 64, 30), 0, null, 7L));
    }

    @Test
    void largeOrderAcrossDoubleChestsReservesAndConsumesAllPhysicalStacks() throws Exception {
        BuildingDefinition def = new BuildingDefinition(id("newfrontiers:large_order"), "Large Order", "",
                SettlementStage.CAMP, Set.of(), Set.of(),
                new StructureBlueprint(new Vec3i(64, 2, 37), List.of(
                        new StructureBlueprint.Operation(0, 0, 0, 63, 1, 35, "minecraft:oak_planks", false),
                        new StructureBlueprint.Operation(0, 1, 36, 63, 1, 36, "minecraft:oak_planks", false))),
                Map.of(PLANKS, 4672), BuildingCategory.STORAGE, PlacementPolicy.AIR_ONLY, "storage", true,
                false, null, "test", 1, 10);
        BuildingRegistry registry = BuildingRegistry.of(Map.of(def.id(), def));
        InMemoryMaterialStore first = new InMemoryMaterialStore().add(PLANKS, 2336);
        InMemoryMaterialStore second = new InMemoryMaterialStore().add(PLANKS, 2336);
        BlockPos a = chest(0, 0);
        BlockPos b = chest(1, 0);
        world.put(a, first);
        world.put(b, second);
        data.putCentralWarehouse(new CentralWarehouse(SETTLEMENT_ID, id("newfrontiers:shared_warehouse"),
                null, DIMENSION, new BlockPos(0, 64, 0), List.of(a, b), CentralWarehouse.Status.ACTIVE,
                "73 stacks of planks", 0L));
        ConstructionProject project = project(def, 1);
        project = MaterialSupply.initialReservation(data, world, registry, project, 2L);
        assertEquals(ProjectStatus.READY, project.status());
        assertEquals(4672, project.totalReserved(PLANKS));
        data.addProject(project);
        ProjectExecutor.StepResult result = new ProjectExecutor().step(
                data, world, registry, project, 3L, 6000);
        assertTrue(result.completed(), result.message());
        assertEquals(0, first.total());
        assertEquals(0, second.total());
        assertEquals(73, 4672 / 64);
        assertEquals(1, data.buildings().size());
    }

    @Test
    void warehouseAndPerimeterRecordsRoundTripThroughSchema11() throws Exception {
        BuildingDefinition warehouse = warehouseDefinition(3, 3, List.of(new BlockPos(1, 1, 1)));
        data.putCentralWarehouse(new CentralWarehouse(SETTLEMENT_ID, warehouse.id(), UUID.randomUUID(),
                DIMENSION, new BlockPos(10, 64, 10), List.of(chest(12, 11)),
                CentralWarehouse.Status.RELOCATED, "moved", 42L));
        UUID segmentId = UUID.randomUUID();
        data.putPerimeterSegment(new PerimeterSegment(segmentId, SETTLEMENT_ID,
                id("newfrontiers:infra_perimeter_stone_straight"), DIMENSION, new BlockPos(50, 64, 50), 1,
                "stone", "straight", PerimeterSegment.Status.DEFERRED, "chunk_unloaded", 77L));
        CompoundTag saved = data.save(new CompoundTag(), null);
        assertEquals(NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, saved.getInt("schemaVersion"));
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(saved, null);
        assertTrue(loaded.isWritable());
        assertEquals(1, loaded.centralWarehouses().size());
        assertEquals(CentralWarehouse.Status.RELOCATED,
                loaded.centralWarehouse(SETTLEMENT_ID).orElseThrow().status());
        assertEquals(42L, loaded.centralWarehouse(SETTLEMENT_ID).orElseThrow().updatedTick());
        assertEquals(1, loaded.perimeterSegments().size());
        assertEquals(PerimeterSegment.Status.DEFERRED,
                loaded.perimeterSegment(segmentId).orElseThrow().status());
    }

    private static final class FakeWorld implements ConstructionWorld {
        private final Map<Long, InMemoryMaterialStore> stores = new java.util.LinkedHashMap<>();
        private final Map<Long, String> blocks = new java.util.HashMap<>();
        private final Set<Long> unloaded = new java.util.HashSet<>();

        private void put(BlockPos pos, InMemoryMaterialStore store) {
            stores.put(pos.asLong(), store);
        }

        @Override
        public boolean isChunkLoaded(ResourceKey<Level> dimension, BlockPos pos) {
            return !unloaded.contains(pos.asLong());
        }

        @Override
        public BlockKind kindAt(ResourceKey<Level> dimension, BlockPos pos) {
            if (!isChunkLoaded(dimension, pos)) {
                return BlockKind.UNLOADED;
            }
            return blocks.containsKey(pos.asLong()) ? BlockKind.SOLID : BlockKind.AIR;
        }

        @Override
        public boolean matches(ResourceKey<Level> dimension, BlockPos pos, String expectedState) {
            String state = blocks.get(pos.asLong());
            return state != null && StructureBlueprint.itemIdFor(state)
                    .equals(StructureBlueprint.itemIdFor(expectedState));
        }

        @Override
        public boolean place(ResourceKey<Level> dimension, BlockPos pos, String blockState) {
            blocks.put(pos.asLong(), blockState);
            return true;
        }

        @Override
        public MaterialStore materialStore(ResourceKey<Level> dimension, BlockPos pos) {
            if (!isChunkLoaded(dimension, pos)) {
                return null;
            }
            return stores.get(pos.asLong());
        }

        @Override
        public int minBuildHeight(ResourceKey<Level> dimension) {
            return -64;
        }

        @Override
        public int maxBuildHeight(ResourceKey<Level> dimension) {
            return 320;
        }

        @Override
        public List<BlockPos> supplyContainers(ResourceKey<Level> dimension, BlockPos center,
                int radius, int maxCandidates) {
            List<BlockPos> result = new ArrayList<>();
            for (long key : stores.keySet()) {
                BlockPos pos = BlockPos.of(key);
                if (pos.distSqr(center) <= (double) radius * radius) {
                    result.add(pos);
                }
            }
            return result;
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.construction.BlockKind;
import com.newfrontiers.construction.ConstructionWorld;
import com.newfrontiers.construction.InMemoryMaterialStore;
import com.newfrontiers.construction.MaterialStore;
import com.newfrontiers.construction.PlacementPolicy;
import com.newfrontiers.construction.SiteSelector;
import com.newfrontiers.construction.SiteWorld;
import com.newfrontiers.construction.StructureBlueprint;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.logistics.WaypointCategory;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

/** Bounded synthetic observations for need evaluation, site search and block construction. */
class InfrastructurePerformanceTest {
    private static final ItemResource STONE = ItemResource.of(ResourceLocation.parse("minecraft:stone"));

    @Test
    void needsSiteSelectionAndConstructionStayBounded() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        int settlements = 100;
        for (int i = 0; i < settlements; i++) {
            data.add(new SettlementRecord(UUID.randomUUID(), "S" + i, "newfrontiers:north_american",
                    "newfrontiers:new_world_union", Level.OVERWORLD, new BlockPos(i * 100, 64, 0),
                    SettlementStage.CAMP, 1, 0L));
        }
        InfrastructureRegistry registry = InfrastructureRegistry.of(Map.of(
                ResourceLocation.parse("newfrontiers:test_road"),
                definition("newfrontiers:test_road", InfrastructureCategory.ROAD, 2, 1, 2),
                ResourceLocation.parse("newfrontiers:test_storage"),
                definition("newfrontiers:test_storage", InfrastructureCategory.STORAGE, 1, 1, 1),
                ResourceLocation.parse("newfrontiers:test_production"),
                definition("newfrontiers:test_production", InfrastructureCategory.PRODUCTION, 2, 1, 2)));

        long needStart = System.nanoTime();
        List<InfrastructureNeed> needs = InfrastructureNeeds.evaluate(data, registry, 200);
        long needMs = (System.nanoTime() - needStart) / 1_000_000L;
        assertEquals(settlements, needs.size());

        FakeSiteWorld siteWorld = new FakeSiteWorld();
        long siteStart = System.nanoTime();
        int sites = 0;
        for (int i = 0; i < 50; i++) {
            if (SiteSelector.select(new BlockPos(i * 100, 64, 0), new Vec3i(3, 1, 3),
                    PlacementPolicy.AIR_ONLY, new SiteSelector.Constraints(24, 4, 256, 6, 8, 16),
                    siteWorld).isPresent()) {
                sites++;
            }
        }
        long siteMs = (System.nanoTime() - siteStart) / 1_000_000L;
        assertEquals(50, sites);

        InfrastructureDefinition definition = definition("newfrontiers:test_build",
                InfrastructureCategory.PRODUCTION, 1, 10, 10);
        InMemoryMaterialStore store = new InMemoryMaterialStore();
        store.add(STONE, 100);
        FakeWorld world = new FakeWorld();
        world.store = store;
        InfrastructureProject project = new InfrastructureProject(UUID.randomUUID(),
                data.settlements().getFirst().id(), definition.id(), 1, definition.category(),
                Level.OVERWORLD, new BlockPos(0, 64, 0), new BlockPos(0, 64, 0),
                InfrastructureProjectStatus.READY, 0, 0, definition.materials(), Map.of(), 0, -1, null,
                0L, 0L, 0L, "", 100);
        data.addInfrastructureProject(project);
        long buildStart = System.nanoTime();
        InfrastructureExecutor.StepResult result = new InfrastructureExecutor().step(data, world,
                InfrastructureRegistry.of(Map.of(definition.id(), definition)), project, 100L, 1000);
        long buildMs = (System.nanoTime() - buildStart) / 1_000_000L;
        assertTrue(result.readyForValidation());
        assertEquals(100, result.project().consumedMaterials().get(STONE));

        System.out.println("infrastructure synthetic: " + settlements + " settlements needs="
                + needMs + " ms, 50 site searches=" + siteMs + " ms, 100 blocks=" + buildMs + " ms");
    }

    private static InfrastructureDefinition definition(String id, InfrastructureCategory category,
            int minWorkers, int sizeX, int sizeZ) {
        StructureBlueprint structure = new StructureBlueprint(new Vec3i(sizeX, 1, sizeZ),
                List.of(new StructureBlueprint.Operation(0, 0, 0, sizeX - 1, 0, sizeZ - 1,
                        "minecraft:stone", false)));
        boolean road = category == InfrastructureCategory.ROAD;
        List<BlockPos> offsets = road
                ? List.of(new BlockPos(0, 0, 0), new BlockPos(0, 0, sizeZ - 1))
                : List.of(new BlockPos(0, 0, 0));
        return new InfrastructureDefinition(ResourceLocation.parse(id), id, "", category,
                SettlementStage.CAMP, Set.of(), Set.of(), PlacementPolicy.AIR_ONLY, "NONE", structure,
                Map.of(STONE, sizeX * sizeZ), 1, minWorkers, 1, 100, "perf",
                road ? WaypointCategory.TRANSPORT_INTERCHANGE : WaypointCategory.GENERIC, offsets,
                road ? ResourceLocation.parse("newfrontiers:road") : null, road ? 1.0 : 0.0,
                category == InfrastructureCategory.STORAGE ? new BlockPos(0, 0, 0) : null,
                List.of(), "perf");
    }

    private static final class FakeSiteWorld implements SiteWorld {
        @Override
        public BlockKind kindAt(BlockPos pos) {
            if (pos.getY() <= 63) {
                return BlockKind.SOLID;
            }
            if (pos.getY() <= 75) {
                return BlockKind.AIR;
            }
            return BlockKind.UNLOADED;
        }

        @Override
        public int minBuildHeight() {
            return -64;
        }

        @Override
        public int maxBuildHeight() {
            return 320;
        }
    }

    private static final class FakeWorld implements ConstructionWorld {
        private final Map<Long, String> blocks = new HashMap<>();
        private MaterialStore store;

        @Override
        public boolean isChunkLoaded(ResourceKey<Level> dimension, BlockPos pos) {
            return true;
        }

        @Override
        public BlockKind kindAt(ResourceKey<Level> dimension, BlockPos pos) {
            return BlockKind.AIR;
        }

        @Override
        public boolean matches(ResourceKey<Level> dimension, BlockPos pos, String expectedState) {
            String state = blocks.get(pos.asLong());
            return state != null && StructureBlueprint.itemIdFor(state)
                    .equals(StructureBlueprint.itemIdFor(expectedState));
        }

        @Override
        public boolean matchesState(ResourceKey<Level> dimension, BlockPos pos, String expectedState) {
            return matches(dimension, pos, expectedState);
        }

        @Override
        public boolean place(ResourceKey<Level> dimension, BlockPos pos, String blockState) {
            blocks.put(pos.asLong(), blockState);
            return true;
        }

        @Override
        public MaterialStore materialStore(ResourceKey<Level> dimension, BlockPos pos) {
            return store;
        }

        @Override
        public int minBuildHeight(ResourceKey<Level> dimension) {
            return -64;
        }

        @Override
        public int maxBuildHeight(ResourceKey<Level> dimension) {
            return 320;
        }
    }
}

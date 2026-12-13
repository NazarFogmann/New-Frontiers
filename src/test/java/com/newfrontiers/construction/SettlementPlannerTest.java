package com.newfrontiers.construction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class SettlementPlannerTest {
    private static final ResourceLocation CULTURE = id("newfrontiers:north_american");
    private static final ResourceLocation BLOC = id("newfrontiers:new_world_union");

    private static ResourceLocation id(String value) {
        return ResourceLocation.parse(value);
    }

    private static SettlementRecord settlement(SettlementStage stage) {
        return new SettlementRecord(UUID.randomUUID(), "Test", CULTURE.toString(), BLOC.toString(),
                Level.OVERWORLD, BlockPos.ZERO, stage, 1, 0);
    }

    private static BuildingDefinition building(
            String path, BuildingCategory category, SettlementStage stage, boolean requiresCreate,
            boolean unique, int priority) {
        StructureBlueprint structure = new StructureBlueprint(new Vec3i(1, 1, 1),
                List.of(new StructureBlueprint.Operation(0, 0, 0, 0, 0, 0, "minecraft:oak_planks", false)));
        return new BuildingDefinition(id("newfrontiers:" + path), path, "", stage,
                Set.of(), Set.of(BLOC), structure,
                Map.of(ItemResource.of(id("minecraft:oak_planks")), 1), category,
                PlacementPolicy.AIR_ONLY, "", unique, requiresCreate, null, "test", 1, priority);
    }

    private static SettlementPlanner.Context context(
            SettlementStage stage, Set<ResourceLocation> completed, Set<ResourceLocation> active,
            boolean createPresent, int activeCount, int maxActive) {
        return new SettlementPlanner.Context(settlement(stage), completed, active, createPresent,
                activeCount, maxActive, 3);
    }

    @Test
    void choosesHousingBeforeOtherCategories() {
        BuildingDefinition house = building("house", BuildingCategory.HOUSING, SettlementStage.CAMP,
                false, true, 100);
        BuildingDefinition storage = building("storage", BuildingCategory.STORAGE, SettlementStage.CAMP,
                false, false, 10);
        BuildingRegistry registry = BuildingRegistry.of(Map.of(house.id(), house, storage.id(), storage));
        Optional<BuildingDefinition> chosen = SettlementPlanner.choose(registry,
                context(SettlementStage.CAMP, Set.of(), Set.of(), false, 0, 3));
        assertTrue(chosen.isPresent());
        assertEquals(house.id(), chosen.get().id());
    }

    @Test
    void respectsStageAndCultureBlocCompatibility() {
        BuildingDefinition farm = building("farm", BuildingCategory.AGRICULTURE, SettlementStage.VILLAGE,
                false, true, 10);
        BuildingRegistry registry = BuildingRegistry.of(Map.of(farm.id(), farm));
        assertTrue(SettlementPlanner.choose(registry,
                context(SettlementStage.CAMP, Set.of(), Set.of(), false, 0, 3)).isEmpty());
        assertTrue(SettlementPlanner.choose(registry,
                context(SettlementStage.VILLAGE, Set.of(), Set.of(), false, 0, 3)).isPresent());
    }

    @Test
    void skipsCreateBuildingsWhenCreateIsAbsent() {
        BuildingDefinition farm = building("farm", BuildingCategory.AGRICULTURE, SettlementStage.CAMP,
                true, true, 10);
        BuildingRegistry registry = BuildingRegistry.of(Map.of(farm.id(), farm));
        assertTrue(SettlementPlanner.choose(registry,
                context(SettlementStage.CAMP, Set.of(), Set.of(), false, 0, 3)).isEmpty());
        assertTrue(SettlementPlanner.choose(registry,
                context(SettlementStage.CAMP, Set.of(), Set.of(), true, 0, 3)).isPresent());
    }

    @Test
    void preventsDuplicateActiveAndUniqueCompletedBuildings() {
        BuildingDefinition house = building("house", BuildingCategory.HOUSING, SettlementStage.CAMP,
                false, true, 10);
        BuildingRegistry registry = BuildingRegistry.of(Map.of(house.id(), house));
        assertTrue(SettlementPlanner.choose(registry,
                context(SettlementStage.CAMP, Set.of(), Set.of(house.id()), false, 1, 3)).isEmpty());
        assertTrue(SettlementPlanner.choose(registry,
                context(SettlementStage.CAMP, Set.of(house.id()), Set.of(), false, 0, 3)).isEmpty());
    }

    @Test
    void respectsActiveProjectCap() {
        BuildingDefinition house = building("house", BuildingCategory.HOUSING, SettlementStage.CAMP,
                false, true, 10);
        BuildingRegistry registry = BuildingRegistry.of(Map.of(house.id(), house));
        assertTrue(SettlementPlanner.choose(registry,
                context(SettlementStage.CAMP, Set.of(), Set.of(), false, 3, 3)).isEmpty());
    }

    @Test
    void allowsUnlimitedCategoriesUpToCapacity() {
        BuildingDefinition storage = building("storage", BuildingCategory.STORAGE, SettlementStage.CAMP,
                false, false, 10);
        BuildingRegistry registry = BuildingRegistry.of(Map.of(storage.id(), storage));
        assertTrue(SettlementPlanner.choose(registry,
                context(SettlementStage.CAMP, Set.of(), Set.of(), false, 0, 3)).isPresent());
    }
}

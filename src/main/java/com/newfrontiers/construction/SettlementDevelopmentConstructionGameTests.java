// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.persistence.SettlementDevelopmentRequest;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.planning.CityBlueprint;
import com.newfrontiers.planning.CityBlueprintArchive;
import com.newfrontiers.planning.PlannerConfig;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import com.newfrontiers.settlement.SettlementStage;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Dedicated Gen 3.0 runtime tests for virtual-resource development construction execution. */
@GameTestHolder(NewFrontiers.MODID)
@PrefixGameTestTemplate(false)
public final class SettlementDevelopmentConstructionGameTests {
    private static final ResourceLocation BUILDING = ResourceLocation.parse("newfrontiers:frontier_cottage");

    private SettlementDevelopmentConstructionGameTests() {
    }

    private static BlockPos prepareSite(ServerLevel level, BlockPos center) {
        for (int dx = -10; dx <= 10; dx++) {
            for (int dz = -10; dz <= 10; dz++) {
                level.setBlockAndUpdate(center.offset(dx, -1, dz), Blocks.STONE.defaultBlockState());
                for (int dy = 0; dy <= 6; dy++) {
                    level.setBlockAndUpdate(center.offset(dx, dy, dz), Blocks.AIR.defaultBlockState());
                }
            }
        }
        return center;
    }

    private static void clearSite(ServerLevel level, BlockPos center) {
        for (int dx = -10; dx <= 10; dx++) {
            for (int dz = -10; dz <= 10; dz++) {
                for (int dy = -1; dy <= 6; dy++) {
                    level.setBlockAndUpdate(center.offset(dx, dy, dz), Blocks.AIR.defaultBlockState());
                }
            }
        }
    }

    @GameTest(template = "gametest_large_empty", timeoutTicks = 300, required = true)
    public static void developmentRequestReservesVirtualMaterialsAndPlacesRealBlocks(GameTestHelper helper)
            throws Exception {
        NewFrontiersWorldData data = SettlementService.current().orElseThrow().worldData();
        ServerLevel level = helper.getLevel();
        BlockPos center = prepareSite(level, helper.absolutePos(new BlockPos(8, 4, 8)));
        BuildingRegistry registry = BuildingRegistry.current();
        BuildingDefinition definition = registry.get(BUILDING).orElse(null);
        if (definition == null) {
            helper.fail("building registry missing " + BUILDING);
            return;
        }
        SettlementRecord town = new SettlementRecord(UUID.randomUUID(), "GT_DevConstruction",
                "newfrontiers:north_american", "newfrontiers:new_world_union", level.dimension(), center,
                SettlementStage.TOWN, 1, 0L);
        data.add(town);
        int plotWidth = definition.structure().size().getX();
        int plotHeight = definition.structure().size().getY();
        int plotDepth = definition.structure().size().getZ();
        CityBlueprint.Plot plot = new CityBlueprint.Plot("plot-01", "MAIN", BUILDING.toString(),
                definition.category().name(), new CityBlueprint.Point3(center.getX(), center.getY(), center.getZ()),
                0, new CityBlueprint.Box(center.getX(), center.getY(), center.getZ(),
                        center.getX() + plotWidth - 1, center.getY() + plotHeight - 1, center.getZ() + plotDepth - 1),
                plotWidth, plotHeight, plotDepth,
                new CityBlueprint.Entrance(new CityBlueprint.Point3(center.getX(), center.getY(), center.getZ()),
                        new CityBlueprint.Point3(center.getX(), center.getY(), center.getZ() - 1), "north", null, null,
                        false),
                "north", center.getY() - 1, Map.of(), List.of(), Map.of(), false, 0.0, "reserved test plot");
        PlannerConfig plannerConfig = new PlannerConfig();
        CityBlueprint blueprint = new CityBlueprint(UUID.randomUUID(), town.id(), level.dimension().location().toString(),
                PlannerConfig.PLANNING_VERSION, PlannerConfig.SCHEMA_VERSION, 1, 1L, plannerConfig.seed,
                plannerConfig.fingerprint(), plannerConfig, "PLANNED", "", "gametest",
                new CityBlueprint.Point3(center.getX(), center.getY(), center.getZ()),
                new CityBlueprint.Capacity(1, 0, 0, 1, 1, 0, true, true), null, null, null, List.of(plot), List.of(),
                null, null, null, null, null, null, null, List.of(), List.of(), List.of());
        data.putSettlementBlueprintArchive(town.id(),
                CityBlueprintArchive.empty(town.id()).addRevision(blueprint, "gametest").toJsonString());
        data.ensureEconomy(town.id());
        Map<ItemResource, Integer> required = SettlementDevelopmentConstructionService.requiredMaterials(definition);
        for (Map.Entry<ItemResource, Integer> entry : required.entrySet()) {
            data.ensureEconomy(town.id()).ledger().add(entry.getKey(), entry.getValue() + 5L);
        }
        SettlementDevelopmentRequest request = new SettlementDevelopmentRequest(UUID.randomUUID(), town.id(),
                BUILDING.toString(), definition.priority(), 1L, SettlementDevelopmentRequest.Status.PENDING, "gt");
        data.addDevelopmentRequest(request);
        SettlementDevelopmentConstructionService service = new SettlementDevelopmentConstructionService(
                data, level.getServer(), new ServerConstructionWorld(level.getServer()), registry, null);
        try {
            SettlementDevelopmentProject project = service.createProject(request.id(), 2L);
            for (int i = 0; i < 20 && project.status().isActive(); i++) {
                project = service.advanceProject(project.id(), 10L + i);
            }
            if (project.status() != SettlementDevelopmentProject.Status.COMPLETED) {
                helper.fail("development project did not complete: " + project.status() + " " + project.message());
                return;
            }
            if (project.blockIndex() != project.totalBlocks() || project.consumedResources().size() != required.size()) {
                helper.fail("project progress/consumption mismatch: " + project);
                return;
            }
            for (Map.Entry<ItemResource, Integer> entry : required.entrySet()) {
                long expectedRemaining = 5L;
                if (data.ensureEconomy(town.id()).ledger().balance(entry.getKey()) != expectedRemaining
                        || data.ensureEconomy(town.id()).ledger().reserved(entry.getKey()) != 0L) {
                    helper.fail("virtual resource accounting mismatch for " + entry.getKey());
                    return;
                }
            }
            final UUID projectId = project.id();
            if (data.buildingsForSettlement(town.id()).stream().noneMatch(b -> b.id().equals(projectId))) {
                helper.fail("completed building was not registered");
                return;
            }
            int width = definition.structure().size().getX();
            int depth = definition.structure().size().getZ();
            for (StructureBlueprint.BlockPlacement placement : definition.structure().blocks()) {
                int[] rotated = BlueprintRotation.rotateOffset(placement.x(), placement.y(), placement.z(),
                        width, depth, project.rotation());
                BlockPos pos = project.origin().offset(rotated[0], rotated[1], rotated[2]);
                String state = BlueprintRotation.rotateState(placement.blockState(), project.rotation());
                if (StructureBlueprint.isAirState(state)) continue;
                if (!new ServerConstructionWorld(level.getServer()).matchesAuthoredState(level.dimension(), pos, state)) {
                    helper.fail("placed block mismatch at " + pos.toShortString() + " expected " + state);
                    return;
                }
            }
            // Completed project/building survives persistence roundtrip.
            var saved = data.save(new net.minecraft.nbt.CompoundTag(), null);
            NewFrontiersWorldData loaded = NewFrontiersWorldData.load(saved, null);
            if (loaded.developmentProject(projectId).isEmpty()
                    || loaded.buildingsForSettlement(town.id()).stream().noneMatch(b -> b.id().equals(projectId))) {
                helper.fail("completed development project/building did not persist");
                return;
            }
            helper.succeed();
        } finally {
            try {
                data.remove(town.id());
            } catch (Exception ignored) {
            }
            clearSite(level, center);
        }
    }

    @GameTest(template = "gametest_large_empty", timeoutTicks = 200, required = true)
    public static void insufficientVirtualResourcesBlocksWithoutPlacement(GameTestHelper helper) throws Exception {
        NewFrontiersWorldData data = SettlementService.current().orElseThrow().worldData();
        ServerLevel level = helper.getLevel();
        BlockPos center = prepareSite(level, helper.absolutePos(new BlockPos(8, 4, 8)));
        BuildingRegistry registry = BuildingRegistry.current();
        BuildingDefinition definition = registry.get(BUILDING).orElseThrow();
        SettlementRecord town = new SettlementRecord(UUID.randomUUID(), "GT_DevInsufficient",
                "newfrontiers:north_american", "newfrontiers:new_world_union", level.dimension(), center,
                SettlementStage.TOWN, 1, 0L);
        data.add(town);
        data.ensureEconomy(town.id());
        data.ensureEconomy(town.id()).ledger().add(
                ItemResource.of(ResourceLocation.parse("minecraft:oak_planks")), 1L);
        SettlementDevelopmentRequest request = new SettlementDevelopmentRequest(UUID.randomUUID(), town.id(),
                BUILDING.toString(), 100, 1L, SettlementDevelopmentRequest.Status.PENDING, "gt");
        data.addDevelopmentRequest(request);
        SettlementDevelopmentConstructionService service = new SettlementDevelopmentConstructionService(
                data, level.getServer(), new ServerConstructionWorld(level.getServer()), registry, null);
        try {
            SettlementDevelopmentProject project = service.createProject(request.id(), 2L);
            for (int i = 0; i < 6 && project.status().isActive(); i++) {
                project = service.advanceProject(project.id(), 10L + i);
            }
            if (project.status() != SettlementDevelopmentProject.Status.BLOCKED
                    || !project.message().contains("insufficient resources")) {
                helper.fail("insufficient resources did not block safely: " + project.status() + " " + project.message());
                return;
            }
            if (!data.buildingsForSettlement(town.id()).isEmpty()) {
                helper.fail("blocked project registered a building");
                return;
            }
            helper.succeed();
        } finally {
            try {
                data.remove(town.id());
            } catch (Exception ignored) {
            }
            clearSite(level, center);
        }
    }
}
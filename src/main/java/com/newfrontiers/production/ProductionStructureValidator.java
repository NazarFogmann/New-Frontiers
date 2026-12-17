// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.production;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.newfrontiers.construction.BlueprintRotation;
import com.newfrontiers.construction.BuildingDefinition;
import com.newfrontiers.construction.BuildingInstance;
import com.newfrontiers.construction.BuildingRegistry;
import com.newfrontiers.construction.StructureBlueprint;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.persistence.ProductionSiteRecord;
import com.newfrontiers.economy.ItemResource;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Loaded-chunk-only production structure validation, bed discovery and repair planning.
 * Never force-loads chunks and never reads a position in an unloaded chunk.
 */
public final class ProductionStructureValidator {
    public enum InspectionState { READY, DAMAGED, UNLOADED }

    public record Inspection(InspectionState state, int requiredBlocks,
                             List<StructureBlueprint.BlockPlacement> mismatches, String message) {
        public Inspection {
            mismatches = mismatches == null ? List.of() : List.copyOf(mismatches);
        }

        public boolean ready() {
            return state == InspectionState.READY;
        }
    }

    private ProductionStructureValidator() {
    }

    public static List<StructureBlueprint.BlockPlacement> rotatedPlacements(BuildingDefinition definition,
            int rotation) {
        if (definition == null) return List.of();
        int steps = BlueprintRotation.normalize(rotation);
        var size = definition.structure().size();
        List<StructureBlueprint.BlockPlacement> result = new ArrayList<>(definition.structure().blocks().size());
        for (StructureBlueprint.BlockPlacement raw : definition.structure().blocks()) {
            int[] rotated = BlueprintRotation.rotateOffset(raw.x(), raw.y(), raw.z(),
                    size.getX(), size.getZ(), steps);
            result.add(new StructureBlueprint.BlockPlacement(rotated[0], rotated[1], rotated[2],
                    BlueprintRotation.rotateState(raw.blockState(), steps)));
        }
        result.sort(Comparator.comparingInt(StructureBlueprint.BlockPlacement::y)
                .thenComparingInt(StructureBlueprint.BlockPlacement::x)
                .thenComparingInt(StructureBlueprint.BlockPlacement::z));
        return List.copyOf(result);
    }

    public static List<BlockPos> bedHeadOffsets(BuildingDefinition definition, int rotation) {
        List<BlockPos> heads = new ArrayList<>();
        for (StructureBlueprint.BlockPlacement placement : rotatedPlacements(definition, rotation)) {
            String item = StructureBlueprint.itemIdFor(placement.blockState());
            if (item.endsWith("_bed") && placement.blockState().contains("part=head")) {
                heads.add(new BlockPos(placement.x(), placement.y(), placement.z()));
            }
        }
        heads.sort((BlockPos a, BlockPos b) -> {
            int compare = Integer.compare(a.getY(), b.getY());
            if (compare != 0) return compare;
            compare = Integer.compare(a.getX(), b.getX());
            return compare != 0 ? compare : Integer.compare(a.getZ(), b.getZ());
        });
        return List.copyOf(heads);
    }

    public static Optional<BuildingInstance> completedBuilding(NewFrontiersWorldData data,
            ProductionSiteRecord site) {
        if (data == null || site == null) return Optional.empty();
        for (BuildingInstance building : data.buildings()) {
            if (building.buildingId().equals(site.buildingId())
                    && building.origin().equals(site.position())
                    && building.dimension().location().toString().equals(site.dimension())) {
                return Optional.of(building);
            }
        }
        return Optional.empty();
    }

    public static Inspection inspect(NewFrontiersWorldData data, ServerLevel level,
            ProductionSiteRecord site) {
        if (data == null || level == null || site == null) {
            return new Inspection(InspectionState.UNLOADED, 0, List.of(), "world unavailable");
        }
        BuildingDefinition definition = BuildingRegistry.current().get(site.buildingId()).orElse(null);
        if (definition == null) {
            return new Inspection(InspectionState.DAMAGED, 0, List.of(),
                    "building definition missing: " + site.buildingId());
        }
        Optional<BuildingInstance> building = completedBuilding(data, site);
        if (building.isEmpty()) {
            return new Inspection(InspectionState.UNLOADED, definition.structure().blocks().size(),
                    List.of(), "completed building instance not yet recorded");
        }
        List<StructureBlueprint.BlockPlacement> placements = rotatedPlacements(definition,
                building.get().rotation());
        for (StructureBlueprint.BlockPlacement placement : placements) {
            BlockPos pos = site.position().offset(placement.x(), placement.y(), placement.z());
            if (!level.isLoaded(pos)) {
                return new Inspection(InspectionState.UNLOADED, placements.size(), List.of(),
                        "structure chunk unloaded; validation deferred");
            }
        }
        List<StructureBlueprint.BlockPlacement> mismatches = new ArrayList<>();
        for (StructureBlueprint.BlockPlacement placement : placements) {
            BlockPos pos = site.position().offset(placement.x(), placement.y(), placement.z());
            if (!matches(level, pos, placement.blockState())) {
                mismatches.add(placement);
            }
        }
        if (mismatches.isEmpty()) {
            return new Inspection(InspectionState.READY, placements.size(), List.of(),
                    "structure validation passed (" + placements.size() + " blocks)");
        }
        return new Inspection(InspectionState.DAMAGED, placements.size(), mismatches,
                mismatches.size() + " required block(s) missing or changed");
    }

    public static boolean matches(ServerLevel level, BlockPos pos, String expectedState) {
        if (level == null || pos == null || expectedState == null || !level.isLoaded(pos)) return false;
        try {
            var parsed = net.minecraft.commands.arguments.blocks.BlockStateParser.parseForBlock(
                    level.holderLookup(Registries.BLOCK), expectedState, false);
            if (parsed == null || parsed.blockState() == null) return false;
            BlockState actual = level.getBlockState(pos);
            BlockState expected = parsed.blockState();
            if (actual.getBlock() != expected.getBlock()) return false;
            // Compare only properties explicitly authored in the blueprint: automatic neighbor
            // states (fence/wall/bar connections, stair shapes, pane sides) are engine-managed and
            // must not be reported as damage.
            int bracket = expectedState.indexOf('[');
            if (bracket < 0 || !expectedState.endsWith("]")) return true;
            String properties = expectedState.substring(bracket + 1, expectedState.length() - 1);
            if (properties.isBlank()) return true;
            for (String pair : properties.split(",")) {
                int equals = pair.indexOf('=');
                if (equals <= 0) continue;
                String name = pair.substring(0, equals).trim();
                String value = pair.substring(equals + 1).trim();
                net.minecraft.world.level.block.state.properties.Property<?> property = null;
                for (var candidate : actual.getProperties()) {
                    if (candidate.getName().equals(name)) {
                        property = candidate;
                        break;
                    }
                }
                if (property == null) return false;
                if (!serializedPropertyValue(property, actual).equals(value)) return false;
            }
            return true;
        } catch (CommandSyntaxException | RuntimeException e) {
            return false;
        }
    }

    public static Map<ItemResource, Integer> materialRequirements(
            List<StructureBlueprint.BlockPlacement> placements) {
        Map<ItemResource, Integer> required = new LinkedHashMap<>();
        for (StructureBlueprint.BlockPlacement placement : placements) {
            if (StructureBlueprint.isAirState(placement.blockState())) continue;
            ResourceLocation itemId = ResourceLocation.tryParse(
                    StructureBlueprint.itemIdFor(placement.blockState()));
            if (itemId == null) continue;
            required.merge(ItemResource.of(itemId), 1, Integer::sum);
        }
        return required;
    }

    public static ResourceKey<Level> dimensionKey(String dimensionId) {
        ResourceLocation id = ResourceLocation.tryParse(dimensionId);
        return id == null ? Level.OVERWORLD : ResourceKey.create(Registries.DIMENSION, id);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static String serializedPropertyValue(
            net.minecraft.world.level.block.state.properties.Property property, BlockState state) {
        return property.getName(state.getValue(property));
    }
}

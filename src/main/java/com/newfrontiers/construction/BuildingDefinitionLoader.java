// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.newfrontiers.NewFrontiers;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.politics.PoliticalRegistry;
import com.newfrontiers.settlement.SettlementStage;
import java.io.Reader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;

/** Loads and validates building JSON definitions. */
public final class BuildingDefinitionLoader {
    public static final int MAX_DEFINITIONS = 256;

    private BuildingDefinitionLoader() {
    }

    public static BuildingRegistry load(ResourceManager resources) {
        Map<ResourceLocation, BuildingDefinition> definitions = new LinkedHashMap<>();
        List<BuildingRegistry.DiagnosticBuilding> diagnostics = new ArrayList<>();
        boolean found = false;
        for (Map.Entry<ResourceLocation, Resource> entry : resources.listResources(
                "buildings", id -> id.getNamespace().equals(NewFrontiers.MODID) && id.getPath().endsWith(".json"))
                .entrySet()) {
            found = true;
            try (Reader reader = entry.getValue().openAsReader()) {
                BuildingDefinition definition = parse(JsonParser.parseReader(reader).getAsJsonObject(), diagnostics);
                if (definition != null) {
                    if (definitions.size() >= MAX_DEFINITIONS) {
                        diagnostics.add(new BuildingRegistry.DiagnosticBuilding(
                                BuildingRegistry.BuildingDiagnosticSeverity.ERROR,
                                definition.id().toString(), "building definition limit reached"));
                        break;
                    }
                    if (definitions.putIfAbsent(definition.id(), definition) != null) {
                        diagnostics.add(new BuildingRegistry.DiagnosticBuilding(
                                BuildingRegistry.BuildingDiagnosticSeverity.ERROR,
                                definition.id().toString(), "duplicate building definition"));
                    }
                }
            } catch (Exception e) {
                diagnostics.add(new BuildingRegistry.DiagnosticBuilding(
                        BuildingRegistry.BuildingDiagnosticSeverity.ERROR,
                        entry.getKey().toString(), "could not parse building: " + e.getMessage()));
            }
        }
        if (!found) {
            return BuildingRegistry.current();
        }
        rejectDuplicateProductionAssets(definitions, diagnostics);
        return BuildingRegistry.validate(definitions, diagnostics);
    }

    /** Same physical production asset under two ids is a duplicate facility, not a second facility. */
    private static void rejectDuplicateProductionAssets(Map<ResourceLocation, BuildingDefinition> definitions,
            List<BuildingRegistry.DiagnosticBuilding> diagnostics) {
        Map<String, ResourceLocation> seen = new LinkedHashMap<>();
        List<ResourceLocation> rejected = new ArrayList<>();
        for (BuildingDefinition definition : definitions.values().stream()
                .sorted((a, b) -> a.id().toString().compareTo(b.id().toString())).toList()) {
            if (!definition.requiresCreate() || definition.farmSpec() == null) {
                continue;
            }
            StringBuilder signature = new StringBuilder();
            signature.append(definition.structure().size().getX()).append('x')
                    .append(definition.structure().size().getY()).append('x')
                    .append(definition.structure().size().getZ());
            for (StructureBlueprint.BlockPlacement block : definition.structure().blocks()) {
                signature.append('|').append(block.x()).append(',').append(block.y()).append(',')
                        .append(block.z()).append('=').append(block.blockState());
            }
            ResourceLocation previous = seen.putIfAbsent(signature.toString(), definition.id());
            if (previous != null) {
                diagnostics.add(error(definition.id(), "duplicate production structure asset: identical physical "
                        + "structure already defined by " + previous + "; same asset under another id is not a unique facility"));
                rejected.add(definition.id());
            }
        }
        for (ResourceLocation id : rejected) {
            definitions.remove(id);
        }
    }

    private static BuildingDefinition parse(
            JsonObject json, List<BuildingRegistry.DiagnosticBuilding> diagnostics) {
        ResourceLocation id = id(json, "id", "building", diagnostics);
        if (id == null) {
            return null;
        }
        String name = string(json, "display_name", null);
        if (name == null) {
            diagnostics.add(error(id, "display_name is required"));
            return null;
        }
        BuildingCategory category;
        try {
            category = BuildingCategory.valueOf(string(json, "category", "INFRASTRUCTURE").toUpperCase());
        } catch (IllegalArgumentException e) {
            diagnostics.add(error(id, "unknown category"));
            return null;
        }
        SettlementStage stage;
        try {
            stage = SettlementStage.require(string(json, "stage", "camp"));
        } catch (Exception e) {
            diagnostics.add(error(id, "unknown settlement stage"));
            return null;
        }
        SettlementStage maxStage = null;
        if (json.has("max_stage") && !json.get("max_stage").isJsonNull()) {
            try {
                maxStage = SettlementStage.require(string(json, "max_stage", ""));
            } catch (Exception e) {
                diagnostics.add(error(id, "unknown maximum settlement stage"));
                return null;
            }
            if (maxStage.ordinal() < stage.ordinal()) {
                diagnostics.add(error(id, "max_stage must not precede stage"));
                return null;
            }
        }
        PlacementPolicy policy;
        try {
            policy = PlacementPolicy.valueOf(string(json, "placement_policy", "AIR_ONLY").toUpperCase());
        } catch (IllegalArgumentException e) {
            diagnostics.add(error(id, "unknown placement policy"));
            return null;
        }

        Set<ResourceLocation> cultures = ids(json, "cultures", diagnostics, id);
        Set<ResourceLocation> blocs = ids(json, "blocs", diagnostics, id);
        for (ResourceLocation culture : cultures) {
            if (PoliticalRegistry.current().culture(culture).isEmpty()) {
                diagnostics.add(error(id, "unknown culture reference " + culture));
            }
        }
        for (ResourceLocation bloc : blocs) {
            if (PoliticalRegistry.current().bloc(bloc).isEmpty()) {
                diagnostics.add(error(id, "unknown bloc reference " + bloc));
            }
        }

        if (!json.has("structure") || !json.get("structure").isJsonObject()) {
            diagnostics.add(error(id, "structure object is required"));
            return null;
        }
        StructureBlueprint structure = parseStructure(json.getAsJsonObject("structure"), id, diagnostics);
        if (structure == null) {
            return null;
        }

        Map<ItemResource, Integer> materials = parseMaterials(json, structure, id, diagnostics);
        if (materials.isEmpty()) {
            diagnostics.add(new BuildingRegistry.DiagnosticBuilding(
                    BuildingRegistry.BuildingDiagnosticSeverity.WARNING, id.toString(),
                    "structure contains no material-bearing blocks"));
        }

        BuildingDefinition.FarmSpec farm = null;
        if (json.has("farm") && json.get("farm").isJsonObject()) {
            farm = parseFarm(json.getAsJsonObject("farm"), id, diagnostics);
        }
        boolean requiresCreate = json.has("requires_create") && json.get("requires_create").getAsBoolean();
        if (requiresCreate && farm == null) {
            diagnostics.add(error(id, "requires_create building must define farm metadata"));
        }
        if (farm != null) {
            validateFarmMetadata(farm, structure, id, diagnostics);
        }
        BlockPos entranceOffset = optionalOffset(json, "entrance_offset", id, diagnostics);
        List<BlockPos> functionalOffsets = optionalOffsets(json, "functional_offsets", id, diagnostics);
        int residentialCapacity = json.has("residential_capacity") ? json.get("residential_capacity").getAsInt() : 0;
        int workplaceJobs = json.has("workplace_jobs") ? json.get("workplace_jobs").getAsInt() : 0;
        String role = string(json, "role", "");
        List<BlockPos> warehouseContainers = parseOffsets(json, "warehouse_containers", id, diagnostics);
        List<BuildingDefinition.TankSpec> tanks = parseTanks(json, id, diagnostics);
        String perimeterLayout = string(json, "perimeter_layout", "");

        try {
            return new BuildingDefinition(
                    id,
                    name,
                    string(json, "description", ""),
                    stage,
                    cultures,
                    blocs,
                    structure,
                    materials,
                    category,
                    policy,
                    string(json, "purpose", ""),
                    json.has("unique") && json.get("unique").getAsBoolean(),
                    requiresCreate,
                    farm,
                    string(json, "source", ""),
                    json.has("version") ? json.get("version").getAsInt() : 1,
                    json.has("priority") ? json.get("priority").getAsInt() : 100,
                    entranceOffset,
                    functionalOffsets,
                    residentialCapacity,
                    workplaceJobs,
                    string(json, "zone", ""),
                    maxStage,
                    role,
                    warehouseContainers,
                    tanks,
                    perimeterLayout);
        } catch (RuntimeException e) {
            diagnostics.add(error(id, e.getMessage()));
            return null;
        }
    }

    private static StructureBlueprint parseStructure(
            JsonObject json, ResourceLocation id, List<BuildingRegistry.DiagnosticBuilding> diagnostics) {
        if (!json.has("size") || !json.get("size").isJsonArray() || json.getAsJsonArray("size").size() != 3) {
            diagnostics.add(error(id, "structure size must be [x,y,z]"));
            return null;
        }
        JsonArray sizeArray = json.getAsJsonArray("size");
        Vec3i size = new Vec3i(sizeArray.get(0).getAsInt(), sizeArray.get(1).getAsInt(),
                sizeArray.get(2).getAsInt());
        List<StructureBlueprint.Operation> operations = new ArrayList<>();
        boolean hasOperations = json.has("operations") && json.get("operations").isJsonArray();
        boolean hasBlocks = json.has("blocks") && json.get("blocks").isJsonArray();
        if (!hasOperations && !hasBlocks) {
            diagnostics.add(error(id, "structure operations or blocks must be an array"));
            return null;
        }
        if (hasOperations) {
            for (JsonElement element : json.getAsJsonArray("operations")) {
                JsonObject operation = element.getAsJsonObject();
                JsonArray from = operation.getAsJsonArray("from");
                JsonArray to = operation.getAsJsonArray("to");
                if (from == null || to == null || from.size() != 3 || to.size() != 3) {
                    diagnostics.add(error(id, "structure operation from/to must be [x,y,z]"));
                    return null;
                }
                operations.add(new StructureBlueprint.Operation(
                        from.get(0).getAsInt(), from.get(1).getAsInt(), from.get(2).getAsInt(),
                        to.get(0).getAsInt(), to.get(1).getAsInt(), to.get(2).getAsInt(),
                        operation.get("block").getAsString(),
                        operation.has("hollow") && operation.get("hollow").getAsBoolean()));
            }
        }
        if (hasBlocks) {
            if (json.getAsJsonArray("blocks").size() > 20000) {
                diagnostics.add(error(id, "structure block list exceeds 20000 entries"));
                return null;
            }
            for (JsonElement element : json.getAsJsonArray("blocks")) {
                JsonObject block = element.getAsJsonObject();
                JsonArray pos = block.getAsJsonArray("pos");
                if (pos == null || pos.size() != 3 || !block.has("block")) {
                    diagnostics.add(error(id, "structure block entry needs pos[x,y,z] and block"));
                    return null;
                }
                int x = pos.get(0).getAsInt();
                int y = pos.get(1).getAsInt();
                int z = pos.get(2).getAsInt();
                operations.add(new StructureBlueprint.Operation(x, y, z, x, y, z,
                        block.get("block").getAsString(), false));
            }
        }
        try {
            return new StructureBlueprint(size, operations);
        } catch (RuntimeException e) {
            diagnostics.add(error(id, e.getMessage()));
            return null;
        }
    }

    private static Map<ItemResource, Integer> parseMaterials(
            JsonObject json, StructureBlueprint structure, ResourceLocation id,
            List<BuildingRegistry.DiagnosticBuilding> diagnostics) {
        Map<ItemResource, Integer> derived = deriveMaterials(structure, id, diagnostics);
        if (json.has("materials") && json.get("materials").isJsonObject()) {
            Map<ItemResource, Integer> declared = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> entry : json.getAsJsonObject("materials").entrySet()) {
                ResourceLocation item = ResourceLocation.tryParse(entry.getKey());
                if (item == null) {
                    diagnostics.add(error(id, "invalid material id " + entry.getKey()));
                    continue;
                }
                int count;
                try {
                    count = entry.getValue().getAsInt();
                } catch (RuntimeException e) {
                    diagnostics.add(error(id, "material count is not an integer: " + entry.getKey()));
                    continue;
                }
                if (count <= 0) {
                    diagnostics.add(error(id, "material count must be positive: " + entry.getKey()));
                    continue;
                }
                declared.merge(ItemResource.of(item), count, Integer::sum);
            }
            if (!declared.equals(derived)) {
                diagnostics.add(error(id,
                        "declared materials do not match structure-derived requirements (free blocks are not allowed)"));
            }
        }
        return derived;
    }

    /** Physical requirements are always derived from the blueprint, block by block. */
    private static Map<ItemResource, Integer> deriveMaterials(
            StructureBlueprint structure, ResourceLocation id,
            List<BuildingRegistry.DiagnosticBuilding> diagnostics) {
        Map<ItemResource, Integer> materials = new LinkedHashMap<>();
        for (StructureBlueprint.BlockPlacement block : structure.blocks()) {
            String itemId = StructureBlueprint.itemIdFor(block.blockState());
            if (StructureBlueprint.isAirState(itemId) || StructureBlueprint.isFluidState(itemId)) {
                continue;
            }
            ResourceLocation item = ResourceLocation.tryParse(itemId);
            if (item == null) {
                diagnostics.add(error(id, "invalid structure block id " + itemId));
                continue;
            }
            materials.merge(ItemResource.of(item), 1, Integer::sum);
        }
        return materials;
    }

    private static void validateFarmMetadata(BuildingDefinition.FarmSpec farm, StructureBlueprint structure,
            ResourceLocation id, List<BuildingRegistry.DiagnosticBuilding> diagnostics) {
        Vec3i size = structure.size();
        if (!insideOffset(farm.outputOffset(), size)) {
            diagnostics.add(error(id, "farm output_offset is outside structure bounds"));
        }
        if (farm.requiredBlocks().isEmpty()) {
            diagnostics.add(error(id, "farm required_blocks must not be empty; decorative-only farm metadata is invalid"));
        }
        if (farm.expectedOutputs().isEmpty()) {
            diagnostics.add(error(id, "farm expected_outputs must not be empty; decorative-only farm metadata is invalid"));
        }
        if (farm.expectedInputs().isEmpty()) {
            diagnostics.add(error(id, "farm expected_inputs must not be empty; production requires explicit input accounting"));
        }
        for (BlockPos offset : farm.kineticOffsets()) {
            if (!insideOffset(offset, size)) {
                diagnostics.add(error(id, "farm kinetic_offset " + offset.toShortString() + " is outside structure bounds"));
            }
        }
        if (farm.hasWaterSource() && !insideOffset(farm.waterSourceOffset(), size)) {
            diagnostics.add(error(id, "farm water_source_offset is outside structure bounds"));
        }
        Set<ResourceLocation> present = new LinkedHashSet<>();
        String outputState = null;
        for (StructureBlueprint.BlockPlacement block : structure.blocks()) {
            if (block.x() == farm.outputOffset().getX() && block.y() == farm.outputOffset().getY()
                    && block.z() == farm.outputOffset().getZ()) {
                outputState = block.blockState();
            }
            String itemId = StructureBlueprint.itemIdFor(block.blockState());
            if (StructureBlueprint.isAirState(itemId) || StructureBlueprint.isFluidState(itemId)) {
                continue;
            }
            ResourceLocation parsed = ResourceLocation.tryParse(itemId);
            if (parsed != null) {
                present.add(parsed);
            }
        }
        if (outputState == null || StructureBlueprint.isAirState(StructureBlueprint.itemIdFor(outputState))) {
            diagnostics.add(error(id, "farm output_offset must point to a present non-air structure block"));
        }
        for (ResourceLocation required : farm.requiredBlocks()) {
            if (!present.contains(required)) {
                diagnostics.add(error(id, "farm required block " + required + " is not present in structure"));
            }
        }
        if (outputState != null) {
            ResourceLocation outputBlock = ResourceLocation.tryParse(
                    StructureBlueprint.itemIdFor(outputState));
            if (outputBlock != null && !farm.requiredBlocks().isEmpty()
                    && !farm.requiredBlocks().contains(outputBlock)) {
                diagnostics.add(error(id, "farm output_offset block " + outputBlock
                        + " must be listed in required_blocks"));
            }
        }
    }

    private static boolean insideOffset(BlockPos offset, Vec3i size) {
        return offset != null && offset.getX() >= 0 && offset.getY() >= 0 && offset.getZ() >= 0
                && offset.getX() < size.getX() && offset.getY() < size.getY() && offset.getZ() < size.getZ();
    }

    private static BuildingDefinition.FarmSpec parseFarm(
            JsonObject json, ResourceLocation id, List<BuildingRegistry.DiagnosticBuilding> diagnostics) {
        BlockPos output = offset(json, "output_offset", id, diagnostics);
        List<BlockPos> kinetic = new ArrayList<>();
        if (json.has("kinetic_offsets") && json.get("kinetic_offsets").isJsonArray()) {
            for (JsonElement element : json.getAsJsonArray("kinetic_offsets")) {
                JsonArray array = element.getAsJsonArray();
                if (array.size() == 3) {
                    kinetic.add(new BlockPos(array.get(0).getAsInt(), array.get(1).getAsInt(), array.get(2).getAsInt()));
                }
            }
        }
        Set<ResourceLocation> required = new LinkedHashSet<>();
        if (json.has("required_blocks")) {
            for (JsonElement element : json.getAsJsonArray("required_blocks")) {
                ResourceLocation block = ResourceLocation.tryParse(element.getAsString());
                if (block != null) {
                    required.add(block);
                }
            }
        }
        List<ItemResource> outputs = new ArrayList<>();
        if (json.has("expected_outputs")) {
            for (JsonElement element : json.getAsJsonArray("expected_outputs")) {
                ResourceLocation item = ResourceLocation.tryParse(element.getAsString());
                if (item != null) {
                    outputs.add(ItemResource.of(item));
                }
            }
        }
        List<ItemResource> inputs = new ArrayList<>();
        if (json.has("expected_inputs") && json.get("expected_inputs").isJsonArray()) {
            for (JsonElement element : json.getAsJsonArray("expected_inputs")) {
                ResourceLocation item = ResourceLocation.tryParse(element.getAsString());
                if (item != null) {
                    inputs.add(ItemResource.of(item));
                }
            }
        }
        if (output == null) {
            return null;
        }
        BlockPos waterSource = null;
        if (json.has("water_source_offset")) {
            waterSource = offset(json, "water_source_offset", id, diagnostics);
            if (waterSource == null) {
                diagnostics.add(error(id, "farm water_source_offset must be [x,y,z]"));
            }
        }
        return new BuildingDefinition.FarmSpec(output, kinetic, required, outputs, waterSource, inputs);
    }

    private static BlockPos optionalOffset(JsonObject json, String key, ResourceLocation id,
            List<BuildingRegistry.DiagnosticBuilding> diagnostics) {
        if (!json.has(key)) {
            return null;
        }
        if (!json.get(key).isJsonArray() || json.getAsJsonArray(key).size() != 3) {
            diagnostics.add(error(id, key + " must be [x,y,z]"));
            return null;
        }
        JsonArray array = json.getAsJsonArray(key);
        return new BlockPos(array.get(0).getAsInt(), array.get(1).getAsInt(), array.get(2).getAsInt());
    }

    private static List<BlockPos> optionalOffsets(JsonObject json, String key, ResourceLocation id,
            List<BuildingRegistry.DiagnosticBuilding> diagnostics) {
        List<BlockPos> result = new ArrayList<>();
        if (!json.has(key)) {
            return result;
        }
        if (!json.get(key).isJsonArray()) {
            diagnostics.add(error(id, key + " must be an array of [x,y,z]"));
            return result;
        }
        for (JsonElement element : json.getAsJsonArray(key)) {
            if (!element.isJsonArray() || element.getAsJsonArray().size() != 3) {
                diagnostics.add(error(id, key + " entries must be [x,y,z]"));
                continue;
            }
            JsonArray array = element.getAsJsonArray();
            result.add(new BlockPos(array.get(0).getAsInt(), array.get(1).getAsInt(), array.get(2).getAsInt()));
        }
        return result;
    }


    private static List<BlockPos> parseOffsets(JsonObject json, String key, ResourceLocation id,
            List<BuildingRegistry.DiagnosticBuilding> diagnostics) {
        List<BlockPos> result = new ArrayList<>();
        if (!json.has(key) || json.get(key).isJsonNull()) {
            return result;
        }
        if (!json.get(key).isJsonArray()) {
            diagnostics.add(error(id, key + " must be an array of [x,y,z]"));
            return result;
        }
        for (JsonElement element : json.getAsJsonArray(key)) {
            if (!element.isJsonArray() || element.getAsJsonArray().size() != 3) {
                diagnostics.add(error(id, key + " entries must be [x,y,z]"));
                continue;
            }
            JsonArray array = element.getAsJsonArray();
            result.add(new BlockPos(array.get(0).getAsInt(), array.get(1).getAsInt(), array.get(2).getAsInt()));
        }
        return result;
    }

    private static List<BuildingDefinition.TankSpec> parseTanks(JsonObject json, ResourceLocation id,
            List<BuildingRegistry.DiagnosticBuilding> diagnostics) {
        List<BuildingDefinition.TankSpec> result = new ArrayList<>();
        String key = json.has("tanks") ? "tanks" : "tank_metadata";
        if (!json.has(key) || json.get(key).isJsonNull()) {
            return result;
        }
        if (!json.get(key).isJsonArray()) {
            diagnostics.add(error(id, key + " must be an array"));
            return result;
        }
        for (JsonElement element : json.getAsJsonArray(key)) {
            try {
                JsonObject tank = element.getAsJsonObject();
                JsonArray centerArray = tank.getAsJsonArray("center");
                if (centerArray == null || centerArray.size() != 3) {
                    throw new IllegalArgumentException("tank center must be [x,y,z]");
                }
                BlockPos center = new BlockPos(centerArray.get(0).getAsInt(), centerArray.get(1).getAsInt(),
                        centerArray.get(2).getAsInt());
                int radius = tank.get("radius_blocks").getAsInt();
                int height = tank.get("height").getAsInt();
                String body = string(tank, "body_block", "");
                String band = string(tank, "band_block", "");
                String inventoryRole = string(tank, "inventory_role", "");
                BlockPos pipeStart = null;
                BlockPos pipeEnd = null;
                if (tank.has("pipe_connection") && tank.get("pipe_connection").isJsonObject()) {
                    JsonObject pipe = tank.getAsJsonObject("pipe_connection");
                    int x0 = pipe.get("x0").getAsInt();
                    int x1 = pipe.get("x1").getAsInt();
                    int y = pipe.get("y").getAsInt();
                    int z = pipe.get("z").getAsInt();
                    pipeStart = new BlockPos(x0, y, z);
                    pipeEnd = new BlockPos(x1, y, z);
                }
                result.add(new BuildingDefinition.TankSpec(center, radius, height, body, band,
                        pipeStart, pipeEnd, inventoryRole));
            } catch (RuntimeException e) {
                diagnostics.add(error(id, "invalid tank metadata: " + e.getMessage()));
            }
        }
        return result;
    }

    private static BlockPos offset(
            JsonObject json, String key, ResourceLocation id,
            List<BuildingRegistry.DiagnosticBuilding> diagnostics) {
        if (!json.has(key) || !json.get(key).isJsonArray() || json.getAsJsonArray(key).size() != 3) {
            diagnostics.add(error(id, "farm " + key + " must be [x,y,z]"));
            return null;
        }
        JsonArray array = json.getAsJsonArray(key);
        return new BlockPos(array.get(0).getAsInt(), array.get(1).getAsInt(), array.get(2).getAsInt());
    }

    private static Set<ResourceLocation> ids(
            JsonObject json, String key, List<BuildingRegistry.DiagnosticBuilding> diagnostics, ResourceLocation id) {
        Set<ResourceLocation> result = new LinkedHashSet<>();
        if (!json.has(key)) {
            return result;
        }
        for (JsonElement element : json.getAsJsonArray(key)) {
            ResourceLocation parsed = ResourceLocation.tryParse(element.getAsString());
            if (parsed == null) {
                diagnostics.add(error(id, "invalid " + key + " reference"));
            } else if (!result.add(parsed)) {
                diagnostics.add(error(id, "duplicate " + key + " reference " + parsed));
            }
        }
        return result;
    }

    private static ResourceLocation id(
            JsonObject json, String key, String subject, List<BuildingRegistry.DiagnosticBuilding> diagnostics) {
        if (!json.has(key)) {
            diagnostics.add(new BuildingRegistry.DiagnosticBuilding(
                    BuildingRegistry.BuildingDiagnosticSeverity.ERROR, subject, "missing " + key));
            return null;
        }
        return ResourceLocation.tryParse(json.get(key).getAsString());
    }

    private static String string(JsonObject json, String key, String fallback) {
        return json.has(key) && json.get(key).isJsonPrimitive() ? json.get(key).getAsString() : fallback;
    }

    private static BuildingRegistry.DiagnosticBuilding error(ResourceLocation id, String message) {
        return new BuildingRegistry.DiagnosticBuilding(
                BuildingRegistry.BuildingDiagnosticSeverity.ERROR, id.toString(), message);
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.infrastructure;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.newfrontiers.NewFrontiers;
import com.newfrontiers.construction.PlacementPolicy;
import com.newfrontiers.construction.StructureBlueprint;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.logistics.WaypointCategory;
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

/** Loads and validates data-driven infrastructure definitions. */
public final class InfrastructureDefinitionLoader {
    public static final int MAX_DEFINITIONS = 64;

    private InfrastructureDefinitionLoader() {
    }

    public static InfrastructureRegistry load(ResourceManager resources) {
        Map<ResourceLocation, InfrastructureDefinition> definitions = new LinkedHashMap<>();
        List<InfrastructureRegistry.DiagnosticInfrastructure> diagnostics = new ArrayList<>();
        boolean found = false;
        for (Map.Entry<ResourceLocation, Resource> entry : resources.listResources(
                "infrastructure", id -> id.getNamespace().equals(NewFrontiers.MODID)
                        && id.getPath().endsWith(".json")).entrySet()) {
            found = true;
            try (Reader reader = entry.getValue().openAsReader()) {
                InfrastructureDefinition definition = parse(
                        JsonParser.parseReader(reader).getAsJsonObject(), diagnostics);
                if (definition != null) {
                    if (definitions.size() >= MAX_DEFINITIONS) {
                        diagnostics.add(new InfrastructureRegistry.DiagnosticInfrastructure(
                                InfrastructureRegistry.DiagnosticSeverity.ERROR,
                                definition.id().toString(), "infrastructure definition limit reached"));
                        break;
                    }
                    if (definitions.putIfAbsent(definition.id(), definition) != null) {
                        diagnostics.add(new InfrastructureRegistry.DiagnosticInfrastructure(
                                InfrastructureRegistry.DiagnosticSeverity.ERROR,
                                definition.id().toString(), "duplicate infrastructure definition"));
                    }
                }
            } catch (Exception e) {
                diagnostics.add(new InfrastructureRegistry.DiagnosticInfrastructure(
                        InfrastructureRegistry.DiagnosticSeverity.ERROR,
                        entry.getKey().toString(), "could not parse infrastructure: " + e.getMessage()));
            }
        }
        if (!found) {
            return InfrastructureRegistry.current();
        }
        return InfrastructureRegistry.validate(definitions, diagnostics);
    }

    private static InfrastructureDefinition parse(JsonObject json,
            List<InfrastructureRegistry.DiagnosticInfrastructure> diagnostics) {
        ResourceLocation id = id(json, "id", "infrastructure", diagnostics);
        if (id == null) {
            return null;
        }
        String name = string(json, "display_name", null);
        if (name == null || name.isBlank()) {
            diagnostics.add(error(id, "display_name is required"));
            return null;
        }
        InfrastructureCategory category;
        try {
            category = InfrastructureCategory.parse(string(json, "category", null));
        } catch (RuntimeException e) {
            diagnostics.add(error(id, e.getMessage()));
            return null;
        }
        SettlementStage stage;
        try {
            stage = SettlementStage.require(string(json, "stage", "camp"));
        } catch (Exception e) {
            diagnostics.add(error(id, "unknown settlement stage"));
            return null;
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
            diagnostics.add(new InfrastructureRegistry.DiagnosticInfrastructure(
                    InfrastructureRegistry.DiagnosticSeverity.WARNING, id.toString(),
                    "structure contains no material-bearing blocks"));
        }
        WaypointCategory waypointCategory;
        try {
            waypointCategory = WaypointCategory.parse(string(json, "waypoint_category", null));
        } catch (RuntimeException e) {
            diagnostics.add(error(id, e.getMessage()));
            return null;
        }
        List<BlockPos> waypointOffsets = positions(json, "waypoint_offsets", id, diagnostics, true);
        if (waypointOffsets == null) {
            return null;
        }
        List<BlockPos> functionalOffsets = positions(json, "functional_offsets", id, diagnostics, false);
        if (functionalOffsets == null) {
            return null;
        }
        BlockPos containerOffset = offset(json, "container_offset", id, diagnostics);
        if (json.has("container_offset") && containerOffset == null) {
            diagnostics.add(error(id, "container_offset must be [x,y,z]"));
        }
        ResourceLocation networkMode = null;
        double networkCost = 0.0;
        if (json.has("network_mode")) {
            networkMode = ResourceLocation.tryParse(string(json, "network_mode", ""));
            if (networkMode == null) {
                diagnostics.add(error(id, "invalid network_mode"));
            }
        }
        if (json.has("network_cost")) {
            try {
                networkCost = json.get("network_cost").getAsDouble();
            } catch (RuntimeException e) {
                diagnostics.add(error(id, "network_cost is not a number"));
            }
        }
        if (json.has("upgrades") && json.get("upgrades").isJsonArray()
                && !json.getAsJsonArray("upgrades").isEmpty()) {
            diagnostics.add(error(id, "infrastructure upgrades are not implemented in Phase 7"));
        }
        int maxPerSettlement = json.has("max_per_settlement")
                ? json.get("max_per_settlement").getAsInt()
                : (json.has("unique_per_settlement")
                        && !json.get("unique_per_settlement").getAsBoolean() ? 3 : 1);
        try {
            return new InfrastructureDefinition(
                    id,
                    name,
                    string(json, "description", ""),
                    category,
                    stage,
                    cultures,
                    blocs,
                    policy,
                    string(json, "rotation", InfrastructureDefinition.FIXED_ROTATION),
                    structure,
                    materials,
                    maxPerSettlement,
                    json.has("min_workers") ? json.get("min_workers").getAsInt() : 0,
                    json.has("version") ? json.get("version").getAsInt() : 1,
                    json.has("priority") ? json.get("priority").getAsInt() : 100,
                    string(json, "purpose", ""),
                    waypointCategory,
                    waypointOffsets,
                    networkMode,
                    networkCost,
                    containerOffset,
                    functionalOffsets,
                    string(json, "source", ""));
        } catch (RuntimeException e) {
            diagnostics.add(error(id, e.getMessage()));
            return null;
        }
    }

    private static StructureBlueprint parseStructure(JsonObject json, ResourceLocation id,
            List<InfrastructureRegistry.DiagnosticInfrastructure> diagnostics) {
        if (!json.has("size") || !json.get("size").isJsonArray() || json.getAsJsonArray("size").size() != 3) {
            diagnostics.add(error(id, "structure size must be [x,y,z]"));
            return null;
        }
        JsonArray sizeArray = json.getAsJsonArray("size");
        Vec3i size = new Vec3i(sizeArray.get(0).getAsInt(), sizeArray.get(1).getAsInt(),
                sizeArray.get(2).getAsInt());
        if (!json.has("operations") || !json.get("operations").isJsonArray()) {
            diagnostics.add(error(id, "structure operations must be an array"));
            return null;
        }
        List<StructureBlueprint.Operation> operations = new ArrayList<>();
        for (JsonElement element : json.getAsJsonArray("operations")) {
            JsonObject operation = element.getAsJsonObject();
            JsonArray from = operation.getAsJsonArray("from");
            JsonArray to = operation.getAsJsonArray("to");
            if (from == null || to == null || from.size() != 3 || to.size() != 3) {
                diagnostics.add(error(id, "structure operation from/to must be [x,y,z]"));
                return null;
            }
            if (!operation.has("block")) {
                diagnostics.add(error(id, "structure operation block is required"));
                return null;
            }
            operations.add(new StructureBlueprint.Operation(
                    from.get(0).getAsInt(), from.get(1).getAsInt(), from.get(2).getAsInt(),
                    to.get(0).getAsInt(), to.get(1).getAsInt(), to.get(2).getAsInt(),
                    operation.get("block").getAsString(),
                    operation.has("hollow") && operation.get("hollow").getAsBoolean()));
        }
        try {
            return new StructureBlueprint(size, operations);
        } catch (RuntimeException e) {
            diagnostics.add(error(id, e.getMessage()));
            return null;
        }
    }

    private static Map<ItemResource, Integer> parseMaterials(JsonObject json, StructureBlueprint structure,
            ResourceLocation id, List<InfrastructureRegistry.DiagnosticInfrastructure> diagnostics) {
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

    private static Map<ItemResource, Integer> deriveMaterials(StructureBlueprint structure, ResourceLocation id,
            List<InfrastructureRegistry.DiagnosticInfrastructure> diagnostics) {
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

    private static List<BlockPos> positions(JsonObject json, String key, ResourceLocation id,
            List<InfrastructureRegistry.DiagnosticInfrastructure> diagnostics, boolean required) {
        if (!json.has(key)) {
            if (required) {
                diagnostics.add(error(id, key + " is required"));
            }
            return required ? null : List.of();
        }
        if (!json.get(key).isJsonArray()) {
            diagnostics.add(error(id, key + " must be an array"));
            return null;
        }
        List<BlockPos> result = new ArrayList<>();
        for (JsonElement element : json.getAsJsonArray(key)) {
            if (!element.isJsonArray() || element.getAsJsonArray().size() != 3) {
                diagnostics.add(error(id, key + " entries must be [x,y,z]"));
                return null;
            }
            JsonArray array = element.getAsJsonArray();
            result.add(new BlockPos(array.get(0).getAsInt(), array.get(1).getAsInt(), array.get(2).getAsInt()));
        }
        return result;
    }

    private static BlockPos offset(JsonObject json, String key, ResourceLocation id,
            List<InfrastructureRegistry.DiagnosticInfrastructure> diagnostics) {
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

    private static Set<ResourceLocation> ids(JsonObject json, String key,
            List<InfrastructureRegistry.DiagnosticInfrastructure> diagnostics, ResourceLocation id) {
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

    private static ResourceLocation id(JsonObject json, String key, String subject,
            List<InfrastructureRegistry.DiagnosticInfrastructure> diagnostics) {
        if (!json.has(key)) {
            diagnostics.add(new InfrastructureRegistry.DiagnosticInfrastructure(
                    InfrastructureRegistry.DiagnosticSeverity.ERROR, subject, "missing " + key));
            return null;
        }
        ResourceLocation parsed = ResourceLocation.tryParse(json.get(key).getAsString());
        if (parsed == null) {
            diagnostics.add(new InfrastructureRegistry.DiagnosticInfrastructure(
                    InfrastructureRegistry.DiagnosticSeverity.ERROR, subject, "invalid " + key));
        }
        return parsed;
    }

    private static String string(JsonObject json, String key, String fallback) {
        return json.has(key) && json.get(key).isJsonPrimitive() ? json.get(key).getAsString() : fallback;
    }

    private static InfrastructureRegistry.DiagnosticInfrastructure error(ResourceLocation id, String message) {
        return new InfrastructureRegistry.DiagnosticInfrastructure(
                InfrastructureRegistry.DiagnosticSeverity.ERROR, id.toString(), message);
    }
}

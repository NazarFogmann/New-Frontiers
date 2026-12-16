// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.settlement.SettlementStage;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;

/** Immutable validated Phase 4 building definition. */
public record BuildingDefinition(
        ResourceLocation id,
        String displayName,
        String description,
        SettlementStage requiredStage,
        Set<ResourceLocation> compatibleCultures,
        Set<ResourceLocation> compatibleBlocs,
        StructureBlueprint structure,
        Map<ItemResource, Integer> materials,
        BuildingCategory category,
        PlacementPolicy placementPolicy,
        String purpose,
        boolean unique,
        boolean requiresCreate,
        FarmSpec farmSpec,
        String source,
        int version,
        int priority,
        BlockPos entranceOffset,
        List<BlockPos> functionalOffsets,
        int residentialCapacity,
        int workplaceJobs,
        String zone,
        SettlementStage maxStage,
        String role,
        List<BlockPos> warehouseContainers,
        List<TankSpec> tanks,
        String perimeterLayout) {

    /** Backwards-compatible constructor for Phase 4-10 building definitions without Phase 11 metadata. */
    public BuildingDefinition(ResourceLocation id, String displayName, String description,
            SettlementStage requiredStage, Set<ResourceLocation> compatibleCultures,
            Set<ResourceLocation> compatibleBlocs, StructureBlueprint structure,
            Map<ItemResource, Integer> materials, BuildingCategory category, PlacementPolicy placementPolicy,
            String purpose, boolean unique, boolean requiresCreate, FarmSpec farmSpec, String source,
            int version, int priority) {
        this(id, displayName, description, requiredStage, compatibleCultures, compatibleBlocs, structure,
                materials, category, placementPolicy, purpose, unique, requiresCreate, farmSpec, source,
                version, priority, null, List.of(), 0, 0, "", null, "", List.of(), List.of(), "");
    }

    /** Backwards-compatible constructor for Phase 11 definitions without Phase 13 settlement metadata. */
    public BuildingDefinition(ResourceLocation id, String displayName, String description,
            SettlementStage requiredStage, Set<ResourceLocation> compatibleCultures,
            Set<ResourceLocation> compatibleBlocs, StructureBlueprint structure,
            Map<ItemResource, Integer> materials, BuildingCategory category, PlacementPolicy placementPolicy,
            String purpose, boolean unique, boolean requiresCreate, FarmSpec farmSpec, String source,
            int version, int priority, BlockPos entranceOffset, List<BlockPos> functionalOffsets,
            int residentialCapacity, int workplaceJobs, String zone, SettlementStage maxStage) {
        this(id, displayName, description, requiredStage, compatibleCultures, compatibleBlocs, structure,
                materials, category, placementPolicy, purpose, unique, requiresCreate, farmSpec, source,
                version, priority, entranceOffset, functionalOffsets, residentialCapacity, workplaceJobs,
                zone, maxStage, "", List.of(), List.of(), "");
    }


    public BuildingDefinition {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(requiredStage, "requiredStage");
        Objects.requireNonNull(structure, "structure");
        Objects.requireNonNull(category, "category");
        Objects.requireNonNull(placementPolicy, "placementPolicy");
        if (displayName == null || displayName.isBlank()) {
            throw new IllegalArgumentException("building display name must not be empty");
        }
        description = description == null ? "" : description.trim();
        compatibleCultures = immutableSet(compatibleCultures);
        compatibleBlocs = immutableSet(compatibleBlocs);
        Map<ItemResource, Integer> materialCopy = new LinkedHashMap<>();
        if (materials != null) {
            for (Map.Entry<ItemResource, Integer> entry : materials.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null || entry.getValue() <= 0) {
                    throw new IllegalArgumentException("building materials must be positive");
                }
                materialCopy.put(entry.getKey(), entry.getValue());
            }
        }
        materials = Collections.unmodifiableMap(materialCopy);
        purpose = purpose == null ? "" : purpose.trim();
        source = source == null ? "" : source.trim();
        if (version <= 0) {
            throw new IllegalArgumentException("building version must be positive");
        }
        if (structure.blocks().isEmpty()) {
            throw new IllegalArgumentException("building structure has no block operations");
        }
        if (priority < 0) {
            throw new IllegalArgumentException("priority must not be negative");
        }
        if (entranceOffset == null) {
            int z = 0;
            int y = structure.size().getY() > 1 ? 1 : 0;
            entranceOffset = new BlockPos(structure.size().getX() / 2, y, z);
        }
        if (entranceOffset.getX() < 0 || entranceOffset.getY() < 0 || entranceOffset.getZ() < 0
                || entranceOffset.getX() >= structure.size().getX()
                || entranceOffset.getY() >= structure.size().getY()
                || entranceOffset.getZ() >= structure.size().getZ()) {
            throw new IllegalArgumentException("entrance offset outside structure");
        }
        if (functionalOffsets == null || functionalOffsets.isEmpty()) {
            functionalOffsets = List.of();
        } else {
            var copy = new java.util.ArrayList<BlockPos>();
            for (BlockPos offset : functionalOffsets) {
                if (offset == null || offset.getX() < 0 || offset.getY() < 0 || offset.getZ() < 0
                        || offset.getX() >= structure.size().getX()
                        || offset.getY() >= structure.size().getY()
                        || offset.getZ() >= structure.size().getZ()) {
                    throw new IllegalArgumentException("functional offset outside structure");
                }
                copy.add(offset);
            }
            functionalOffsets = List.copyOf(copy);
        }
        if (residentialCapacity < 0 || workplaceJobs < 0) {
            throw new IllegalArgumentException("building capacity/jobs must not be negative");
        }
        zone = zone == null ? "" : zone.trim().toLowerCase(java.util.Locale.ROOT);
        if (maxStage != null && maxStage.ordinal() < requiredStage.ordinal()) {
            throw new IllegalArgumentException("max stage must not precede required stage");
        }
        role = role == null ? "" : role.trim().toLowerCase(java.util.Locale.ROOT);
        if (role.startsWith("mine_") && !role.matches("mine_(iron|coal)_(preindustrial|industrial)")) {
            throw new IllegalArgumentException("unknown mine preset role: " + role);
        }
        if (role.startsWith("observation_tower_")
                && !role.matches("observation_tower_(preindustrial|industrial)")) {
            throw new IllegalArgumentException("unknown observation tower preset role: " + role);
        }
        if (role.startsWith("outpost_") && !role.matches("outpost_(preindustrial|industrial)")) {
            throw new IllegalArgumentException("unknown outpost preset role: " + role);
        }
        perimeterLayout = perimeterLayout == null ? "" : perimeterLayout.trim().toLowerCase(java.util.Locale.ROOT);
        if (perimeterLayout.isEmpty() && role.startsWith("perimeter_")) {
            int split = role.lastIndexOf('_');
            if (split > 0 && split < role.length() - 1) {
                perimeterLayout = role.substring(split + 1);
            }
        }
        var containerCopy = new java.util.ArrayList<BlockPos>();
        if (warehouseContainers != null) {
            for (BlockPos offset : warehouseContainers) {
                if (offset == null || offset.getX() < 0 || offset.getY() < 0 || offset.getZ() < 0
                        || offset.getX() >= structure.size().getX()
                        || offset.getY() >= structure.size().getY()
                        || offset.getZ() >= structure.size().getZ()) {
                    throw new IllegalArgumentException("warehouse container offset outside structure");
                }
                if (!containerCopy.contains(offset)) {
                    containerCopy.add(offset);
                }
            }
        }
        if (containerCopy.size() > 32) {
            throw new IllegalArgumentException("warehouse container list exceeds 32 entries");
        }
        warehouseContainers = List.copyOf(containerCopy);
        if (role.equals("central_warehouse") && warehouseContainers.isEmpty()) {
            throw new IllegalArgumentException("central warehouse requires warehouse_containers metadata");
        }
        tanks = tanks == null ? List.of() : List.copyOf(tanks);
        if (!role.startsWith("perimeter_") && !perimeterLayout.isEmpty()) {
            throw new IllegalArgumentException("perimeter layout metadata is only valid for perimeter assets");
        }
    }

    public boolean isCentralWarehouse() {
        return "central_warehouse".equals(role);
    }

    public boolean isPerimeter() {
        return role.startsWith("perimeter_");
    }

    /** Settlement buildings count toward the hard per-settlement cap; infrastructure/walls do not. */
    public boolean countsTowardSettlementBuildingCap() {
        return !isPerimeter() && category != BuildingCategory.INFRASTRUCTURE;
    }

    public boolean isMarket() {
        return "market".equals(role);
    }

    public boolean isShop() {
        return "shop".equals(role);
    }

    /** Descriptive tank shell metadata for port warehouses; tanks are decorative shells, not item inventories. */
    public record TankSpec(
            BlockPos center,
            int radiusBlocks,
            int height,
            String bodyBlock,
            String bandBlock,
            BlockPos pipeStart,
            BlockPos pipeEnd,
            String inventoryRole) {
        public TankSpec {
            Objects.requireNonNull(center, "tank center");
            if (radiusBlocks < 1 || radiusBlocks > 16 || height < 1 || height > 64) {
                throw new IllegalArgumentException("invalid tank dimensions");
            }
            bodyBlock = bodyBlock == null ? "" : bodyBlock.trim();
            bandBlock = bandBlock == null ? "" : bandBlock.trim();
            inventoryRole = inventoryRole == null ? "" : inventoryRole.trim();
        }
    }

    /** Stage eligibility for planning: minimum stage reached and optional maximum stage not passed. */
    public boolean isAvailableAt(SettlementStage stage) {
        if (stage == null || requiredStage.ordinal() > stage.ordinal()) {
            return false;
        }
        return maxStage == null || stage.ordinal() <= maxStage.ordinal();
    }

    private static Set<ResourceLocation> immutableSet(Set<ResourceLocation> values) {
        if (values == null || values.isEmpty()) {
            return Set.of();
        }
        LinkedHashSet<ResourceLocation> copy = new LinkedHashSet<>();
        for (ResourceLocation value : values) {
            if (value == null) {
                throw new IllegalArgumentException("compatibility id must not be null");
            }
            copy.add(value);
        }
        return Collections.unmodifiableSet(copy);
    }

    public boolean isCompatible(ResourceLocation cultureId, ResourceLocation blocId) {
        boolean cultureOk = compatibleCultures.isEmpty()
                || (cultureId != null && compatibleCultures.contains(cultureId));
        boolean blocOk = compatibleBlocs.isEmpty()
                || (blocId != null && compatibleBlocs.contains(blocId));
        return cultureOk && blocOk;
    }

    public boolean isFarm() {
        return farmSpec != null;
    }

    public boolean isMine() {
        return role.startsWith("mine_");
    }

    public String mineResource() {
        if (!isMine()) return "";
        String rest = role.substring("mine_".length());
        int split = rest.indexOf('_');
        return split > 0 ? rest.substring(0, split) : rest;
    }

    public boolean isObservationTower() {
        return role.startsWith("observation_tower_");
    }

    public boolean isOutpost() {
        return role.startsWith("outpost_");
    }

    /** Returns "preindustrial", "industrial" or empty when the role has no era suffix. */
    public String presetEra() {
        if (!(isMine() || isObservationTower() || isOutpost())) return "";
        if (role.endsWith("_preindustrial")) return "preindustrial";
        if (role.endsWith("_industrial")) return "industrial";
        return "";
    }

    /** Relative positions for farm functional components. */
    public record FarmSpec(
            BlockPos outputOffset,
            List<BlockPos> kineticOffsets,
            Set<ResourceLocation> requiredBlocks,
            List<ItemResource> expectedOutputs,
            BlockPos waterSourceOffset,
            List<ItemResource> expectedInputs) {
        public FarmSpec {
            Objects.requireNonNull(outputOffset, "outputOffset");
            kineticOffsets = kineticOffsets == null ? List.of() : List.copyOf(kineticOffsets);
            requiredBlocks = requiredBlocks == null ? Set.of() : Set.copyOf(requiredBlocks);
            expectedOutputs = expectedOutputs == null ? List.of() : List.copyOf(expectedOutputs);
            expectedInputs = expectedInputs == null ? List.of() : List.copyOf(expectedInputs);
        }

        public FarmSpec(BlockPos outputOffset, List<BlockPos> kineticOffsets,
                Set<ResourceLocation> requiredBlocks, List<ItemResource> expectedOutputs,
                BlockPos waterSourceOffset) {
            this(outputOffset, kineticOffsets, requiredBlocks, expectedOutputs, waterSourceOffset, List.of());
        }

        public FarmSpec(BlockPos outputOffset, List<BlockPos> kineticOffsets,
                Set<ResourceLocation> requiredBlocks, List<ItemResource> expectedOutputs) {
            this(outputOffset, kineticOffsets, requiredBlocks, expectedOutputs, null, List.of());
        }

        public boolean hasWaterSource() {
            return waterSourceOffset != null;
        }
    }
}

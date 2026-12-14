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
        String zone) {

    /** Backwards-compatible constructor for Phase 4-10 building definitions without Phase 11 metadata. */
    public BuildingDefinition(ResourceLocation id, String displayName, String description,
            SettlementStage requiredStage, Set<ResourceLocation> compatibleCultures,
            Set<ResourceLocation> compatibleBlocs, StructureBlueprint structure,
            Map<ItemResource, Integer> materials, BuildingCategory category, PlacementPolicy placementPolicy,
            String purpose, boolean unique, boolean requiresCreate, FarmSpec farmSpec, String source,
            int version, int priority) {
        this(id, displayName, description, requiredStage, compatibleCultures, compatibleBlocs, structure,
                materials, category, placementPolicy, purpose, unique, requiresCreate, farmSpec, source,
                version, priority, null, List.of(), 0, 0, "");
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

    /** Relative positions for farm functional components. */
    public record FarmSpec(
            BlockPos outputOffset,
            List<BlockPos> kineticOffsets,
            Set<ResourceLocation> requiredBlocks,
            List<ItemResource> expectedOutputs,
            BlockPos waterSourceOffset) {
        public FarmSpec {
            Objects.requireNonNull(outputOffset, "outputOffset");
            kineticOffsets = kineticOffsets == null ? List.of() : List.copyOf(kineticOffsets);
            requiredBlocks = requiredBlocks == null ? Set.of() : Set.copyOf(requiredBlocks);
            expectedOutputs = expectedOutputs == null ? List.of() : List.copyOf(expectedOutputs);
        }

        public FarmSpec(BlockPos outputOffset, List<BlockPos> kineticOffsets,
                Set<ResourceLocation> requiredBlocks, List<ItemResource> expectedOutputs) {
            this(outputOffset, kineticOffsets, requiredBlocks, expectedOutputs, null);
        }

        public boolean hasWaterSource() {
            return waterSourceOffset != null;
        }
    }
}

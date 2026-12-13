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
        int priority) {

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

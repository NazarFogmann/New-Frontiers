// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.infrastructure;

import com.newfrontiers.construction.PlacementPolicy;
import com.newfrontiers.construction.StructureBlueprint;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.logistics.WaypointCategory;
import com.newfrontiers.settlement.SettlementStage;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.resources.ResourceLocation;

/** Immutable, validated data-driven infrastructure definition. */
public record InfrastructureDefinition(
        ResourceLocation id,
        String displayName,
        String description,
        InfrastructureCategory category,
        SettlementStage requiredStage,
        Set<ResourceLocation> compatibleCultures,
        Set<ResourceLocation> compatibleBlocs,
        PlacementPolicy placementPolicy,
        String rotation,
        StructureBlueprint structure,
        Map<ItemResource, Integer> materials,
        int maxPerSettlement,
        int minWorkers,
        int version,
        int priority,
        String purpose,
        WaypointCategory waypointCategory,
        List<BlockPos> waypointOffsets,
        ResourceLocation networkMode,
        double networkCost,
        BlockPos containerOffset,
        List<BlockPos> functionalOffsets,
        String source) {

    public static final String FIXED_ROTATION = "NONE";
    public static final int MAX_PER_SETTLEMENT_LIMIT = 16;
    public static final int MAX_WORKERS = 8;

    public InfrastructureDefinition {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(category, "category");
        Objects.requireNonNull(requiredStage, "requiredStage");
        Objects.requireNonNull(placementPolicy, "placementPolicy");
        Objects.requireNonNull(structure, "structure");
        Objects.requireNonNull(waypointCategory, "waypointCategory");
        if (displayName == null || displayName.isBlank()) {
            throw new IllegalArgumentException("infrastructure display name must not be empty");
        }
        displayName = displayName.trim();
        description = description == null ? "" : description.trim();
        compatibleCultures = immutableIds(compatibleCultures);
        compatibleBlocs = immutableIds(compatibleBlocs);
        rotation = rotation == null ? FIXED_ROTATION : rotation.trim().toUpperCase(java.util.Locale.ROOT);
        if (!FIXED_ROTATION.equals(rotation)) {
            throw new IllegalArgumentException("only fixed NONE rotation is supported in Phase 7");
        }
        Map<ItemResource, Integer> materialCopy = new LinkedHashMap<>();
        if (materials != null) {
            for (Map.Entry<ItemResource, Integer> entry : materials.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null || entry.getValue() <= 0) {
                    throw new IllegalArgumentException("infrastructure materials must be positive");
                }
                materialCopy.put(entry.getKey(), entry.getValue());
            }
        }
        materials = Collections.unmodifiableMap(materialCopy);
        if (maxPerSettlement < 1 || maxPerSettlement > MAX_PER_SETTLEMENT_LIMIT) {
            throw new IllegalArgumentException("maxPerSettlement must be in [1, " + MAX_PER_SETTLEMENT_LIMIT + "]");
        }
        if (minWorkers < 0 || minWorkers > MAX_WORKERS) {
            throw new IllegalArgumentException("minWorkers must be in [0, " + MAX_WORKERS + "]");
        }
        if (version <= 0) {
            throw new IllegalArgumentException("infrastructure version must be positive");
        }
        if (priority < 0) {
            throw new IllegalArgumentException("infrastructure priority must not be negative");
        }
        if (structure.blocks().isEmpty()) {
            throw new IllegalArgumentException("infrastructure structure has no blocks");
        }
        waypointOffsets = immutablePositions(waypointOffsets);
        if (waypointOffsets.isEmpty()) {
            throw new IllegalArgumentException("infrastructure needs at least one waypoint offset");
        }
        if (category == InfrastructureCategory.ROAD && waypointOffsets.size() != 2) {
            throw new IllegalArgumentException("road infrastructure needs exactly two waypoint offsets");
        }
        if (category != InfrastructureCategory.ROAD && waypointOffsets.size() != 1) {
            throw new IllegalArgumentException("non-road infrastructure needs exactly one waypoint offset");
        }
        for (BlockPos offset : waypointOffsets) {
            requireInside(offset, structure.size(), "waypoint");
        }
        if (new LinkedHashSet<>(waypointOffsets).size() != waypointOffsets.size()) {
            throw new IllegalArgumentException("waypoint offsets must be distinct");
        }
        functionalOffsets = immutablePositions(functionalOffsets);
        for (BlockPos offset : functionalOffsets) {
            requireInside(offset, structure.size(), "functional block");
        }
        if (containerOffset != null) {
            requireInside(containerOffset, structure.size(), "container");
            if (!hasBlockAt(structure, containerOffset)) {
                throw new IllegalArgumentException("container offset does not contain a structure block");
            }
        }
        if (category == InfrastructureCategory.STORAGE && containerOffset == null) {
            throw new IllegalArgumentException("storage infrastructure requires a container offset");
        }
        if (category == InfrastructureCategory.ROAD) {
            if (networkMode == null) {
                throw new IllegalArgumentException("road infrastructure requires a network mode");
            }
            if (!Double.isFinite(networkCost) || networkCost <= 0.0) {
                throw new IllegalArgumentException("road network cost must be finite and positive");
            }
        } else {
            if (networkMode != null) {
                throw new IllegalArgumentException("network mode is only valid for road infrastructure");
            }
            networkCost = 0.0;
        }
        purpose = purpose == null ? "" : purpose.trim();
        source = source == null ? "" : source.trim();
    }

    private static Set<ResourceLocation> immutableIds(Set<ResourceLocation> values) {
        if (values == null || values.isEmpty()) {
            return Set.of();
        }
        LinkedHashSet<ResourceLocation> copy = new LinkedHashSet<>();
        for (ResourceLocation value : values) {
            if (value == null) {
                throw new IllegalArgumentException("infrastructure compatibility id must not be null");
            }
            copy.add(value);
        }
        return Collections.unmodifiableSet(copy);
    }

    private static List<BlockPos> immutablePositions(List<BlockPos> values) {
        if (values == null || values.isEmpty()) {
            return List.of();
        }
        return List.copyOf(values);
    }

    private static void requireInside(BlockPos offset, Vec3i size, String label) {
        if (offset == null) {
            throw new IllegalArgumentException(label + " offset must not be null");
        }
        if (offset.getX() < 0 || offset.getY() < 0 || offset.getZ() < 0
                || offset.getX() >= size.getX() || offset.getY() >= size.getY()
                || offset.getZ() >= size.getZ()) {
            throw new IllegalArgumentException(label + " offset is outside the structure");
        }
    }

    private static boolean hasBlockAt(StructureBlueprint structure, BlockPos offset) {
        for (StructureBlueprint.BlockPlacement block : structure.blocks()) {
            if (block.x() == offset.getX() && block.y() == offset.getY() && block.z() == offset.getZ()
                    && !StructureBlueprint.isAirState(block.blockState())) {
                return true;
            }
        }
        return false;
    }

    public Vec3i size() {
        return structure.size();
    }

    public boolean isCompatible(ResourceLocation cultureId, ResourceLocation blocId) {
        boolean cultureOk = compatibleCultures.isEmpty()
                || (cultureId != null && compatibleCultures.contains(cultureId));
        boolean blocOk = compatibleBlocs.isEmpty()
                || (blocId != null && compatibleBlocs.contains(blocId));
        return cultureOk && blocOk;
    }

    public boolean requiresNetworkConnection() {
        return category == InfrastructureCategory.ROAD && networkMode != null;
    }

    public boolean hasFunctionalRequirements() {
        return containerOffset != null || !functionalOffsets.isEmpty();
    }
}

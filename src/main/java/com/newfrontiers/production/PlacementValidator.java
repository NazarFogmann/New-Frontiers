// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.production;

import com.newfrontiers.construction.BuildingDefinition;
import com.newfrontiers.construction.BuildingRegistry;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;

/** Pure placement/overlap/geography validation for external production sites. */
public final class PlacementValidator {
    public static final int DEFAULT_FOOTPRINT_HALF = 4;
    public static final int FOREST_SEARCH_RADIUS = 8;
    public static final int MIN_FOREST_BLOCKS = 8;
    public static final int WATER_SEARCH_RADIUS = 12;
    public static final int SETTLEMENT_CENTER_RADIUS = 16;

    private PlacementValidator() {
    }

    public record Box(int minX, int minZ, int maxX, int maxZ) {
        public Box {
            if (minX > maxX || minZ > maxZ) {
                throw new IllegalArgumentException("box minimum must not exceed maximum");
            }
        }

        public static Box around(BlockPos center, int halfExtent) {
            Objects.requireNonNull(center, "center");
            int half = Math.max(0, halfExtent);
            return new Box(center.getX() - half, center.getZ() - half,
                    center.getX() + half, center.getZ() + half);
        }

        public boolean intersects(Box other) {
            if (other == null) return false;
            return minX <= other.maxX && maxX >= other.minX
                    && minZ <= other.maxZ && maxZ >= other.minZ;
        }
    }

    public record Result(boolean valid, String reason) {
        public static Result ok() {
            return new Result(true, "");
        }

        public static Result fail(String reason) {
            return new Result(false, reason == null ? "invalid placement" : reason);
        }
    }

    public static Result validateTerritory(String territoryOwner, String settlementFaction) {
        if (territoryOwner == null || territoryOwner.isBlank()) {
            return Result.fail("position is outside claimed faction territory");
        }
        if (settlementFaction == null || settlementFaction.isBlank()
                || !territoryOwner.equals(settlementFaction)) {
            return Result.fail("territory owner " + territoryOwner
                    + " does not match settlement faction " + settlementFaction);
        }
        return Result.ok();
    }

    public static Result validateOverlap(Box candidate, List<Box> blockedFootprints) {
        if (candidate == null) {
            return Result.fail("candidate footprint is missing");
        }
        if (blockedFootprints != null) {
            for (Box blocked : blockedFootprints) {
                if (candidate.intersects(blocked)) {
                    return Result.fail("site footprint overlaps an existing site/building/settlement area");
                }
            }
        }
        return Result.ok();
    }

    public static Result validateGeography(ProductionDefinition definition, BlockPos position,
            TerrainProbe probe) {
        if (definition == null) return Result.fail("production definition is missing");
        if (position == null) return Result.fail("position is missing");
        if (probe == null) return Result.fail("terrain probe is unavailable");
        if (!probe.isLoaded(position)) {
            return Result.fail("position chunk is not loaded");
        }
        return switch (definition.geography()) {
            case FOREST -> probe.forestBlockCount(position, FOREST_SEARCH_RADIUS) >= MIN_FOREST_BLOCKS
                    ? Result.ok() : Result.fail("forest log/leaf density too low");
            case MINING, FUEL_DEPOSIT -> probe.isSolidGround(position)
                    ? Result.ok() : Result.fail("position is not solid non-water ground");
            case FARMLAND, PASTURE -> probe.isSoilGround(position)
                    ? Result.ok() : Result.fail("position is not solid non-water soil");
            case RIVER -> probe.hasWaterNearby(position, WATER_SEARCH_RADIUS)
                    && probe.biomePathContains(position, "river")
                    ? Result.ok() : Result.fail("river water body/biome not found nearby");
            case OCEAN -> probe.hasWaterNearby(position, WATER_SEARCH_RADIUS)
                    && probe.biomePathContains(position, "ocean")
                    ? Result.ok() : Result.fail("ocean water body/biome not found nearby");
        };
    }

    public static Box footprint(ProductionDefinition definition, ResourceLocation buildingId,
            BlockPos position, int rotation, BuildingRegistry registry) {
        if (buildingId != null && registry != null) {
            BuildingDefinition building = registry.get(buildingId).orElse(null);
            if (building != null && building.structure() != null) {
                return buildingFootprint(building, position, rotation);
            }
        }
        return defaultFootprint(position);
    }

    public static Box footprintForBuilding(ResourceLocation buildingId, BlockPos position,
            int rotation, BuildingRegistry registry) {
        if (buildingId != null && registry != null) {
            BuildingDefinition building = registry.get(buildingId).orElse(null);
            if (building != null && building.structure() != null) {
                return buildingFootprint(building, position, rotation);
            }
        }
        return defaultFootprint(position);
    }

    private static Box buildingFootprint(BuildingDefinition building, BlockPos position, int rotation) {
        int sizeX = building.structure().size().getX();
        int sizeZ = building.structure().size().getZ();
        if (Math.floorMod(rotation, 2) == 1) {
            int swap = sizeX;
            sizeX = sizeZ;
            sizeZ = swap;
        }
        // Building/project origins are minimum corners; keep footprint semantics identical.
        int minX = position.getX();
        int minZ = position.getZ();
        return new Box(minX, minZ, minX + Math.max(1, sizeX) - 1, minZ + Math.max(1, sizeZ) - 1);
    }

    public static Box defaultFootprint(BlockPos position) {
        return Box.around(position, DEFAULT_FOOTPRINT_HALF);
    }

    public static Box settlementFootprint(BlockPos center, int radius) {
        return Box.around(center, radius);
    }
}

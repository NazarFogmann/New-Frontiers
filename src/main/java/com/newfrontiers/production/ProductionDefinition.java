// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.production;

import com.newfrontiers.economy.ItemResource;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import net.minecraft.resources.ResourceLocation;

/** Immutable validated production-site definition loaded from classpath JSON. */
public record ProductionDefinition(
        ResourceLocation id,
        String displayName,
        String industry,
        Geography geography,
        ResourceLocation professionId,
        List<Output> outputs,
        int workplaceJobs,
        int dormitoryCapacity,
        long storageCapacity,
        List<ResourceLocation> allowedBuildingIds,
        SpecialRule specialRule,
        int gemLapisBasisPoints,
        int gemGoldBasisPoints,
        int gemDiamondBasisPoints,
        long fuelDepositCapacity,
        long fuelDepositRegenPerDay) {

    public static final int MAX_DISPLAY_NAME = 64;
    public static final int MAX_INDUSTRY = 64;
    public static final int MAX_OUTPUTS = 32;
    public static final int MAX_BUILDINGS = 32;
    public static final long MAX_STORAGE = 1_000_000L;
    public static final long MAX_FUEL_DEPOSIT = 1_000_000L;
    public static final int BASIS_POINTS = 10_000;
    public static final ResourceLocation LIQUID_FUEL = ResourceLocation.tryParse("newfrontiers:liquid_fuel");

    public record Output(ItemResource item, long perWorkerPerDay) {
        public Output {
            Objects.requireNonNull(item, "item");
            if (perWorkerPerDay <= 0L) {
                throw new IllegalArgumentException("perWorkerPerDay must be positive");
            }
        }
    }

    public ProductionDefinition {
        Objects.requireNonNull(id, "id");
        displayName = displayName == null ? "" : displayName.trim();
        if (displayName.isEmpty() || displayName.length() > MAX_DISPLAY_NAME) {
            throw new IllegalArgumentException("displayName must be 1.." + MAX_DISPLAY_NAME + " chars");
        }
        industry = industry == null ? "" : industry.trim();
        if (industry.isEmpty() || industry.length() > MAX_INDUSTRY) {
            throw new IllegalArgumentException("industry must be 1.." + MAX_INDUSTRY + " chars");
        }
        Objects.requireNonNull(geography, "geography");
        Objects.requireNonNull(professionId, "professionId");
        if (outputs == null || outputs.isEmpty() || outputs.size() > MAX_OUTPUTS) {
            throw new IllegalArgumentException("outputs must be 1.." + MAX_OUTPUTS);
        }
        List<Output> outputCopy = new ArrayList<>(outputs.size());
        Set<ItemResource> seenItems = new HashSet<>();
        for (Output output : outputs) {
            if (output == null) {
                throw new IllegalArgumentException("output must not be null");
            }
            if (!seenItems.add(output.item())) {
                throw new IllegalArgumentException("duplicate output item " + output.item());
            }
            outputCopy.add(output);
        }
        outputs = List.copyOf(outputCopy);
        if (workplaceJobs < 1 || workplaceJobs > 16) {
            throw new IllegalArgumentException("workplaceJobs must be 1..16");
        }
        if (dormitoryCapacity < 1 || dormitoryCapacity > 16) {
            throw new IllegalArgumentException("dormitoryCapacity must be 1..16");
        }
        if (dormitoryCapacity < workplaceJobs) {
            throw new IllegalArgumentException("dormitoryCapacity must be >= workplaceJobs");
        }
        if (storageCapacity <= 0L || storageCapacity > MAX_STORAGE) {
            throw new IllegalArgumentException("storageCapacity must be 1.." + MAX_STORAGE);
        }
        if (allowedBuildingIds == null || allowedBuildingIds.isEmpty()
                || allowedBuildingIds.size() > MAX_BUILDINGS) {
            throw new IllegalArgumentException("allowedBuildingIds must be 1.." + MAX_BUILDINGS);
        }
        List<ResourceLocation> buildingCopy = new ArrayList<>(allowedBuildingIds.size());
        for (ResourceLocation buildingId : allowedBuildingIds) {
            if (buildingId == null) {
                throw new IllegalArgumentException("allowed building id must not be null");
            }
            if (!buildingCopy.contains(buildingId)) {
                buildingCopy.add(buildingId);
            }
        }
        allowedBuildingIds = List.copyOf(buildingCopy);
        Objects.requireNonNull(specialRule, "specialRule");
        validateChance(gemLapisBasisPoints, "lapis");
        validateChance(gemGoldBasisPoints, "gold");
        validateChance(gemDiamondBasisPoints, "diamond");
        boolean hasGemChance = gemLapisBasisPoints > 0 || gemGoldBasisPoints > 0
                || gemDiamondBasisPoints > 0;
        if (hasGemChance && specialRule != SpecialRule.GEM_BYPRODUCTS
                && specialRule != SpecialRule.COPPER_BYPRODUCT) {
            throw new IllegalArgumentException("gem probabilities require a gem or copper special rule");
        }
        if (specialRule == SpecialRule.FUEL_DEPOSIT) {
            if (fuelDepositCapacity <= 0L || fuelDepositCapacity > MAX_FUEL_DEPOSIT) {
                throw new IllegalArgumentException("fuel deposit capacity must be 1.." + MAX_FUEL_DEPOSIT);
            }
            if (fuelDepositRegenPerDay < 0L || fuelDepositRegenPerDay > fuelDepositCapacity) {
                throw new IllegalArgumentException("fuel deposit regeneration is out of bounds");
            }
            if (outputs.stream().noneMatch(output -> output.item().itemId().equals(LIQUID_FUEL))) {
                throw new IllegalArgumentException("fuel deposit definition requires liquid_fuel output");
            }
        } else if (fuelDepositCapacity != 0L || fuelDepositRegenPerDay != 0L) {
            throw new IllegalArgumentException("fuel deposit bounds are only valid for FUEL_DEPOSIT");
        }
    }

    private static void validateChance(int value, String name) {
        if (value < 0 || value > BASIS_POINTS) {
            throw new IllegalArgumentException(name + " probability must be 0.." + BASIS_POINTS);
        }
    }

    public boolean hasGemRolls() {
        return (specialRule == SpecialRule.GEM_BYPRODUCTS || specialRule == SpecialRule.COPPER_BYPRODUCT)
                && (gemLapisBasisPoints > 0 || gemGoldBasisPoints > 0 || gemDiamondBasisPoints > 0);
    }
}

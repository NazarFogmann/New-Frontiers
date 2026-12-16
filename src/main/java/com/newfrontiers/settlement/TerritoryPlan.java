// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.settlement;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

/**
 * Persisted maximum settlement territory envelope planned before individual buildings.
 *
 * <p>The envelope uses an irregular terrain-sampled polygon rather than a forced rectangle. It
 * stores bounds, polygon geometry, terrain classification counts, planned street corridor metadata,
 * the 30-building planning capacity and resumable preparation progress.</p>
 */
public record TerritoryPlan(
        UUID settlementId,
        String dimensionId,
        BlockPos center,
        int minX,
        int minZ,
        int maxX,
        int maxZ,
        List<Vertex> polygon,
        int elevationMin,
        int elevationMax,
        int elevationAverage,
        int buildableCells,
        int vegetationCells,
        int waterCells,
        int steepCells,
        int protectedCells,
        int maxBuildings,
        int plannedBuildingSlots,
        String corridorSummary,
        String perimeterSummary,
        int preparationCursor,
        int preparedColumns,
        int removedVegetationBlocks,
        boolean preparationComplete,
        String status,
        long updatedTick,
        BlockPos approvedWarehouseOrigin,
        int approvedWarehouseRotation) {

    public record Vertex(int x, int z) {
        public CompoundTag toTag() {
            CompoundTag tag = new CompoundTag();
            tag.putInt("x", x);
            tag.putInt("z", z);
            return tag;
        }

        public static Vertex fromTag(CompoundTag tag) {
            return new Vertex(tag.getInt("x"), tag.getInt("z"));
        }
    }

    public TerritoryPlan {
        Objects.requireNonNull(settlementId, "settlementId");
        dimensionId = dimensionId == null ? "minecraft:overworld" : dimensionId;
        Objects.requireNonNull(center, "center");
        polygon = polygon == null ? List.of() : List.copyOf(polygon);
        corridorSummary = corridorSummary == null ? "" : corridorSummary;
        perimeterSummary = perimeterSummary == null ? "" : perimeterSummary;
        status = status == null ? "" : status;
        if (minX > maxX || minZ > maxZ) {
            throw new IllegalArgumentException("invalid territory bounds");
        }
        if (maxBuildings < 0 || maxBuildings > 30 || plannedBuildingSlots < 0 || plannedBuildingSlots > maxBuildings) {
            throw new IllegalArgumentException("invalid territory building planning capacity");
        }
        if (preparationCursor < 0 || preparedColumns < 0 || removedVegetationBlocks < 0 || updatedTick < 0) {
            throw new IllegalArgumentException("invalid territory preparation progress");
        }
        approvedWarehouseRotation = Math.floorMod(approvedWarehouseRotation, 4);
    }

    /** Backwards-compatible constructor for historical plans without an approved warehouse site. */
    public TerritoryPlan(
            UUID settlementId, String dimensionId, BlockPos center, int minX, int minZ, int maxX, int maxZ,
            List<Vertex> polygon, int elevationMin, int elevationMax, int elevationAverage, int buildableCells,
            int vegetationCells, int waterCells, int steepCells, int protectedCells, int maxBuildings,
            int plannedBuildingSlots, String corridorSummary, String perimeterSummary, int preparationCursor,
            int preparedColumns, int removedVegetationBlocks, boolean preparationComplete, String status,
            long updatedTick) {
        this(settlementId, dimensionId, center, minX, minZ, maxX, maxZ, polygon, elevationMin, elevationMax,
                elevationAverage, buildableCells, vegetationCells, waterCells, steepCells, protectedCells,
                maxBuildings, plannedBuildingSlots, corridorSummary, perimeterSummary, preparationCursor,
                preparedColumns, removedVegetationBlocks, preparationComplete, status, updatedTick, null, 0);
    }

    public ResourceKey<Level> dimension() {
        ResourceLocation location = ResourceLocation.tryParse(dimensionId);
        return ResourceKey.create(Registries.DIMENSION,
                location == null ? ResourceLocation.withDefaultNamespace("overworld") : location);
    }

    public boolean inside(int x, int z) {
        if (polygon.size() < 3 || x < minX || x > maxX || z < minZ || z > maxZ) {
            return false;
        }
        boolean inside = false;
        for (int i = 0, j = polygon.size() - 1; i < polygon.size(); j = i++) {
            Vertex a = polygon.get(i);
            Vertex b = polygon.get(j);
            boolean crosses = ((a.z() > z) != (b.z() > z))
                    && (x < (double) (b.x() - a.x()) * (z - a.z()) / (b.z() - a.z()) + a.x());
            if (crosses) {
                inside = !inside;
            }
        }
        return inside;
    }

    public TerritoryPlan withPreparation(int cursor, int prepared, int removed, boolean complete,
            String newStatus, long tick) {
        return new TerritoryPlan(settlementId, dimensionId, center, minX, minZ, maxX, maxZ, polygon,
                elevationMin, elevationMax, elevationAverage, buildableCells, vegetationCells, waterCells,
                steepCells, protectedCells, maxBuildings, plannedBuildingSlots, corridorSummary,
                perimeterSummary, Math.max(0, cursor), Math.max(0, prepared), Math.max(0, removed),
                complete, newStatus, Math.max(0, tick), approvedWarehouseOrigin, approvedWarehouseRotation);
    }

    public int boundingArea() {
        long width = (long) maxX - minX + 1;
        long depth = (long) maxZ - minZ + 1;
        return (int) Math.min(Integer.MAX_VALUE, Math.max(0L, width * depth));
    }

    public String describe() {
        return "territory settlement=" + settlementId + " bounds=["
                + minX + "," + minZ + ".." + maxX + "," + maxZ + "] vertices=" + polygon.size()
                + " elevation=" + elevationMin + ".." + elevationMax + " avg=" + elevationAverage
                + " cells=buildable:" + buildableCells + ",vegetation:" + vegetationCells
                + ",water:" + waterCells + ",steep:" + steepCells + ",protected:" + protectedCells
                + " cap=" + maxBuildings + " slots=" + plannedBuildingSlots
                + " corridors=" + corridorSummary + " perimeter=" + perimeterSummary
                + " prep=" + preparedColumns + "/" + boundingArea() + " removed=" + removedVegetationBlocks
                + " complete=" + preparationComplete + " status=" + status;
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("settlementId", settlementId);
        tag.putString("dimension", dimensionId);
        tag.putLong("center", center.asLong());
        tag.putInt("minX", minX);
        tag.putInt("minZ", minZ);
        tag.putInt("maxX", maxX);
        tag.putInt("maxZ", maxZ);
        ListTag vertices = new ListTag();
        for (Vertex vertex : polygon) {
            vertices.add(vertex.toTag());
        }
        tag.put("polygon", vertices);
        tag.putInt("elevationMin", elevationMin);
        tag.putInt("elevationMax", elevationMax);
        tag.putInt("elevationAverage", elevationAverage);
        tag.putInt("buildableCells", buildableCells);
        tag.putInt("vegetationCells", vegetationCells);
        tag.putInt("waterCells", waterCells);
        tag.putInt("steepCells", steepCells);
        tag.putInt("protectedCells", protectedCells);
        tag.putInt("maxBuildings", maxBuildings);
        tag.putInt("plannedBuildingSlots", plannedBuildingSlots);
        tag.putString("corridorSummary", corridorSummary);
        tag.putString("perimeterSummary", perimeterSummary);
        tag.putInt("preparationCursor", preparationCursor);
        tag.putInt("preparedColumns", preparedColumns);
        tag.putInt("removedVegetationBlocks", removedVegetationBlocks);
        tag.putBoolean("preparationComplete", preparationComplete);
        tag.putString("status", status);
        tag.putLong("updatedTick", updatedTick);
        if (approvedWarehouseOrigin != null) {
            tag.putLong("approvedWarehouseOrigin", approvedWarehouseOrigin.asLong());
            tag.putInt("approvedWarehouseRotation", approvedWarehouseRotation);
        }
        return tag;
    }

    public static TerritoryPlan fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) {
            throw new SettlementDataException("territory plan is missing");
        }
        try {
            List<Vertex> polygon = new ArrayList<>();
            if (tag.contains("polygon", Tag.TAG_LIST)) {
                ListTag list = tag.getList("polygon", Tag.TAG_COMPOUND);
                for (int i = 0; i < list.size(); i++) {
                    polygon.add(Vertex.fromTag(list.getCompound(i)));
                }
            }
            return new TerritoryPlan(
                    tag.getUUID("settlementId"),
                    tag.getString("dimension"),
                    BlockPos.of(tag.getLong("center")),
                    tag.getInt("minX"),
                    tag.getInt("minZ"),
                    tag.getInt("maxX"),
                    tag.getInt("maxZ"),
                    polygon,
                    tag.getInt("elevationMin"),
                    tag.getInt("elevationMax"),
                    tag.getInt("elevationAverage"),
                    tag.getInt("buildableCells"),
                    tag.getInt("vegetationCells"),
                    tag.getInt("waterCells"),
                    tag.getInt("steepCells"),
                    tag.getInt("protectedCells"),
                    tag.getInt("maxBuildings"),
                    tag.getInt("plannedBuildingSlots"),
                    tag.getString("corridorSummary"),
                    tag.getString("perimeterSummary"),
                    tag.getInt("preparationCursor"),
                    tag.getInt("preparedColumns"),
                    tag.getInt("removedVegetationBlocks"),
                    tag.getBoolean("preparationComplete"),
                    tag.getString("status"),
                    tag.getLong("updatedTick"),
                    tag.contains("approvedWarehouseOrigin", Tag.TAG_LONG)
                            ? BlockPos.of(tag.getLong("approvedWarehouseOrigin")) : null,
                    tag.contains("approvedWarehouseRotation", Tag.TAG_INT) ? tag.getInt("approvedWarehouseRotation") : 0);
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed territory plan: " + e.getMessage(), e);
        }
    }
}

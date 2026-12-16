// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.territory;

import com.newfrontiers.construction.ServerConstructionWorld;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.TerritoryPlan;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Maximum settlement envelope planning and deterministic resumable territory preparation.
 *
 * <p>The 30-building envelope is an irregular terrain-sampled polygon, not a forced rectangle. It
 * records bounds, elevation classification, corridor metadata and resumable preparation cursor.
 * Preparation removes obstructive vegetation only inside the planned polygon, pauses without
 * advancing on unloaded chunks and reports protected/unavailable terrain instead of editing it.</p>
 */
public final class TerritoryService {
    public static final int MAX_BUILDINGS = 30;
    public static final int TARGET_RADIUS = 56;
    public static final int MIN_RADIUS = 24;
    public static final int VERTICES = 16;
    public static final int PERIMETER_MARGIN_TARGET = 25;
    public static final int STREET_WIDTH = 9;
    public static final int VEGETATION_SCAN_HEIGHT = 48;

    private TerritoryService() {
    }

    public record PrepareResult(
            boolean complete,
            boolean pausedUnloaded,
            String status,
            int cursor,
            int processedColumns,
            int removedBlocks,
            int totalBoundingColumns,
            TerritoryPlan plan) {
    }

    public static TerritoryPlan plan(NewFrontiersWorldData data, ServerLevel level, SettlementRecord settlement,
            long tick) throws SettlementDataException {
        return plan(data, level, settlement, null, 0, tick);
    }

    /** Creates and persists the maximum envelope with an approved warehouse location when provided. */
    public static TerritoryPlan plan(NewFrontiersWorldData data, ServerLevel level, SettlementRecord settlement,
            BlockPos approvedWarehouseOrigin, int approvedWarehouseRotation, long tick)
            throws SettlementDataException {
        if (data == null || level == null || settlement == null) {
            throw new SettlementDataException("territory planning requires world data and a loaded dimension");
        }
        BlockPos center = settlement.center();
        if (!level.isLoaded(center)) {
            throw new SettlementDataException("settlement centre chunk is not loaded; territory planning never force-loads");
        }
        List<TerritoryPlan.Vertex> polygon = new ArrayList<>();
        int minX = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (int i = 0; i < VERTICES; i++) {
            double angle = (Math.PI * 2.0 * i) / VERTICES;
            double cos = Math.cos(angle);
            double sin = Math.sin(angle);
            int radius = MIN_RADIUS;
            int accepted = 0;
            int bestRun = 0;
            for (int r = 4; r <= TARGET_RADIUS; r += 4) {
                int x = center.getX() + (int) Math.round(cos * r);
                int z = center.getZ() + (int) Math.round(sin * r);
                BlockPos probe = new BlockPos(x, center.getY(), z);
                if (!level.isLoaded(probe)) {
                    break;
                }
                Column column = sample(level, x, z, center.getY());
                boolean usable = column.loaded && !column.water && column.slope <= 2;
                if (usable) {
                    bestRun = r;
                    accepted++;
                }
            }
            radius = Math.max(MIN_RADIUS, Math.min(TARGET_RADIUS, bestRun == 0 ? MIN_RADIUS : bestRun));
            int vx = center.getX() + (int) Math.round(cos * radius);
            int vz = center.getZ() + (int) Math.round(sin * radius);
            polygon.add(new TerritoryPlan.Vertex(vx, vz));
            minX = Math.min(minX, vx);
            minZ = Math.min(minZ, vz);
            maxX = Math.max(maxX, vx);
            maxZ = Math.max(maxZ, vz);
        }
        // Always include the settlement centre and a bounded margin around it.
        int margin = 10;
        minX = Math.min(minX, center.getX() - margin);
        minZ = Math.min(minZ, center.getZ() - margin);
        maxX = Math.max(maxX, center.getX() + margin);
        maxZ = Math.max(maxZ, center.getZ() + margin);
        TerritoryPlan draft = new TerritoryPlan(settlement.id(), level.dimension().location().toString(), center,
                minX, minZ, maxX, maxZ, polygon, center.getY(), center.getY(), center.getY(),
                0, 0, 0, 0, 0, MAX_BUILDINGS, MAX_BUILDINGS, "", "", 0, 0, 0, false, "PLANNING", tick);
        int elevationMin = Integer.MAX_VALUE;
        int elevationMax = Integer.MIN_VALUE;
        long elevationSum = 0L;
        int elevationCount = 0;
        int buildable = 0;
        int vegetation = 0;
        int water = 0;
        int steep = 0;
        int protectedCells = 0;
        for (int x = minX; x <= maxX; x += 2) {
            for (int z = minZ; z <= maxZ; z += 2) {
                if (!draft.inside(x, z)) {
                    continue;
                }
                Column column = sample(level, x, z, center.getY());
                if (!column.loaded) {
                    protectedCells++;
                    continue;
                }
                elevationMin = Math.min(elevationMin, column.groundY);
                elevationMax = Math.max(elevationMax, column.groundY);
                elevationSum += column.groundY;
                elevationCount++;
                if (column.water) {
                    water++;
                } else if (column.slope > 2) {
                    steep++;
                } else {
                    buildable++;
                }
                if (column.vegetation) {
                    vegetation++;
                }
            }
        }
        if (elevationCount == 0) {
            throw new SettlementDataException("territory envelope has no loaded terrain samples");
        }
        int elevAvg = (int) Math.round((double) elevationSum / elevationCount);
        int width = maxX - minX + 1;
        int depth = maxZ - minZ + 1;
        String corridors = "main_x:z=" + center.getZ() + ",width=" + STREET_WIDTH + ",span_x=["
                + (center.getX() - 36) + ".." + (center.getX() + 36) + "];main_z:x=" + center.getX()
                + ",width=" + STREET_WIDTH + ",span_z=[" + (center.getZ() - 36) + ".."
                + (center.getZ() + 36) + "];pedestrian_access=planned_around_" + MAX_BUILDINGS
                + "_building_slots;railway_passage=planned_reserved_straight_lattice_tile";
        String perimeter = "target_margin=" + PERIMETER_MARGIN_TARGET
                + ",module_lattice=9,terrain_transition=required_on_relief>=2,water_policy=route_around_or_justified_natural_opening,railway_passage=reserved,pedestrian_gate=auto";
        TerritoryPlan plan = new TerritoryPlan(settlement.id(), level.dimension().location().toString(), center,
                minX, minZ, maxX, maxZ, polygon, elevationMin, elevationMax, elevAvg,
                buildable, vegetation, water, steep, protectedCells, MAX_BUILDINGS, MAX_BUILDINGS,
                corridors, perimeter, 0, 0, 0, false,
                (approvedWarehouseOrigin == null ? "MAX_ENVELOPE_RESERVED" : "APPROVED_MAX_ENVELOPE")
                        + " width=" + width + " depth=" + depth, tick,
                approvedWarehouseOrigin, approvedWarehouseRotation);
        data.putTerritoryPlan(plan);
        return plan;
    }

    public static PrepareResult prepare(NewFrontiersWorldData data, ServerLevel level, SettlementRecord settlement,
            int maxColumns, long tick) throws SettlementDataException {
        TerritoryPlan plan = data.territoryPlan(settlement.id())
                .orElseThrow(() -> new SettlementDataException("no territory plan; run territory plan first"));
        String rejection = preparationRejectionReason(plan);
        if (rejection != null) {
            throw new SettlementDataException(rejection);
        }
        if (!level.dimension().location().toString().equals(plan.dimensionId())) {
            throw new SettlementDataException("territory plan dimension does not match settlement dimension");
        }
        int width = plan.maxX() - plan.minX() + 1;
        int depth = plan.maxZ() - plan.minZ() + 1;
        int total = width * depth;
        if (plan.preparationComplete()) {
            return new PrepareResult(true, false, plan.status(), plan.preparationCursor(), plan.preparedColumns(),
                    plan.removedVegetationBlocks(), total, plan);
        }
        int cursor = plan.preparationCursor();
        int prepared = plan.preparedColumns();
        int removed = plan.removedVegetationBlocks();
        int processedThisCall = 0;
        int budget = Math.max(1, maxColumns);
        String status = plan.status();
        boolean pausedUnloaded = false;
        boolean complete = false;
        while (cursor < total && processedThisCall < budget) {
            int x = plan.minX() + (cursor % width);
            int z = plan.minZ() + (cursor / width);
            cursor++;
            if (!plan.inside(x, z)) {
                continue;
            }
            BlockPos probe = new BlockPos(x, plan.center().getY(), z);
            if (!level.isLoaded(probe)) {
                cursor--;
                status = "PAUSED_UNLOADED_CHUNK at " + x + "," + z + " (no chunk loading performed)";
                pausedUnloaded = true;
                break;
            }
            Column column = sample(level, x, z, plan.center().getY());
            if (column.loaded && !column.water) {
                for (int y = column.groundY + 1; y <= column.groundY + VEGETATION_SCAN_HEIGHT; y++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    if (!level.isLoaded(pos)) {
                        status = "PAUSED_UNLOADED_CHUNK at " + x + "," + y + "," + z;
                        pausedUnloaded = true;
                        break;
                    }
                    BlockState state = level.getBlockState(pos);
                    if (!state.isAir() && !state.liquid() && isObstructiveVegetation(state)) {
                        level.setBlock(pos, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 3);
                        removed++;
                    }
                }
            }
            prepared++;
            processedThisCall++;
            if (pausedUnloaded) {
                break;
            }
        }
        if (!pausedUnloaded && cursor >= total) {
            complete = true;
            status = "PREPARATION_COMPLETE columns=" + prepared + " removedVegetationBlocks=" + removed;
        } else if (!pausedUnloaded) {
            status = "PREPARING cursor=" + cursor + "/" + total + " removedVegetationBlocks=" + removed;
        }
        TerritoryPlan updated = plan.withPreparation(cursor, prepared, removed, complete, status, tick);
        data.putTerritoryPlan(updated);
        return new PrepareResult(complete, pausedUnloaded, status, cursor, prepared, removed, total, updated);
    }

    private static boolean isObstructiveVegetation(BlockState state) {
        return state.is(BlockTags.LOGS) || state.is(BlockTags.LEAVES)
                || ServerConstructionWorld.isClearableVegetation(state);
    }

    /** Destructive preparation is refused unless a feasibility-approved warehouse site was persisted. */
    public static String preparationRejectionReason(TerritoryPlan plan) {
        if (plan == null) return "territory plan missing";
        if (plan.approvedWarehouseOrigin() == null) {
            return "territory plan has no feasibility-approved warehouse site; settlement creation/feasibility is required before preparation";
        }
        return null;
    }

    private record Column(boolean loaded, int groundY, boolean water, boolean vegetation, int slope) {
    }

    private static Column sample(ServerLevel level, int x, int z, int fallbackY) {
        BlockPos probe = new BlockPos(x, fallbackY, z);
        if (!level.isLoaded(probe)) {
            return new Column(false, fallbackY, false, false, 0);
        }
        int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
        int bottom = Math.max(level.getMinBuildHeight() + 1, fallbackY - 128);
        int groundY = top;
        for (int y = Math.min(top, level.getMaxBuildHeight() - 1); y >= bottom; y--) {
            BlockState state = level.getBlockState(new BlockPos(x, y, z));
            if (state.isAir() || state.canBeReplaced()
                    || ServerConstructionWorld.isClearableVegetation(state)) {
                continue;
            }
            groundY = y;
            break;
        }
        BlockState surface = level.getBlockState(new BlockPos(x, groundY, z));
        boolean water = surface.liquid() || !surface.getFluidState().isEmpty();
        boolean vegetation = false;
        for (int y = groundY + 1; y <= groundY + 12; y++) {
            BlockState state = level.getBlockState(new BlockPos(x, y, z));
            if (state.is(BlockTags.LOGS) || state.is(BlockTags.LEAVES)
                    || (state.canBeReplaced() && !state.isAir())) {
                vegetation = true;
                break;
            }
        }
        int maxDiff = 0;
        for (int[] d : new int[][] {{4, 0}, {-4, 0}, {0, 4}, {0, -4}}) {
            int nx = x + d[0];
            int nz = z + d[1];
            if (!level.isLoaded(new BlockPos(nx, fallbackY, nz))) {
                continue;
            }
            int neighbour = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, nx, nz) - 1;
            maxDiff = Math.max(maxDiff, Math.abs(neighbour - groundY));
        }
        return new Column(true, groundY, water, vegetation, maxDiff);
    }
}

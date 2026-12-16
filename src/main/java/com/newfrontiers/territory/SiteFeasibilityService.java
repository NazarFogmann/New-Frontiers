// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.territory;

import com.newfrontiers.construction.BuildingDefinition;
import com.newfrontiers.construction.BuildingCategory;
import com.newfrontiers.construction.SiteSelector;
import com.newfrontiers.construction.SiteWorld;
import com.newfrontiers.construction.TerrainAdaptation;
import com.newfrontiers.construction.TerrainSiteSelector;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;

/**
 * Non-destructive complete settlement feasibility gate.
 *
 * <p>Before any settlement record is created or any vegetation is cleared, proves that a bounded
 * terrain-adaptive 17x23 central warehouse footprint exists, that building zones exist, that a road
 * corridor connects the warehouse entrance to the settlement center, and that perimeter ring
 * samples are loaded and mostly land. Pure over read-only terrain/site interfaces for tests.</p>
 */
public final class SiteFeasibilityService {
    public static final int WAREHOUSE_SEARCH_RADIUS = 32;
    public static final int WAREHOUSE_SEARCH_STEP = 4;
    public static final int MAX_WAREHOUSE_CANDIDATES = 512;
    public static final int DEFAULT_MIN_BUILDING_ZONES = 4;
    public static final int BUILDING_ZONE_WIDTH = 7;
    public static final int BUILDING_ZONE_DEPTH = 6;
    public static final int PERIMETER_RADIUS = 48;
    public static final int PERIMETER_SAMPLES = 16;

    private SiteFeasibilityService() {
    }

    public record Result(
            boolean approved,
            BlockPos center,
            BlockPos warehouseOrigin,
            int warehouseRotation,
            String rejectionReason,
            int warehouseCandidatesEvaluated,
            int foundationOps,
            int estimatedMaterialBlocks,
            int buildingZones,
            boolean roadFeasible,
            int roadExpandedNodes,
            int roadRejectedSlopeMoves,
            boolean perimeterFeasible,
            int perimeterLandSamples,
            int perimeterWaterSamples,
            int perimeterUnloadedSamples,
            List<String> diagnostics) {
        public Result {
            diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
            rejectionReason = rejectionReason == null ? "" : rejectionReason;
        }
    }

    public static Result evaluate(BlockPos center, BuildingDefinition warehouse, BuildingDefinition sampleBuilding,
            SiteWorld world, RoadRoutePlanner.Terrain roadTerrain, int warehouseSearchRadius) {
        List<String> diagnostics = new ArrayList<>();
        if (center == null || warehouse == null || sampleBuilding == null || world == null) {
            return reject(center, "missing feasibility input", diagnostics);
        }
        if (world.kindAt(center) == com.newfrontiers.construction.BlockKind.UNLOADED) {
            return reject(center, "settlement center chunk is unloaded; never treated as empty and never force-loaded", diagnostics);
        }
        int radius = Math.max(8, Math.min(warehouseSearchRadius, 64));
        SiteSelector.Constraints constraints = new SiteSelector.Constraints(radius, WAREHOUSE_SEARCH_STEP,
                MAX_WAREHOUSE_CANDIDATES, 0, 28, 28);
        Optional<TerrainSiteSelector.Candidate> warehouseCandidate = TerrainSiteSelector.select(
                center, warehouse, 0, constraints, world, TerrainAdaptation.MAX_FOUNDATION_DEPTH);
        if (warehouseCandidate.isEmpty()) {
            diagnostics.add("no valid terrain-adaptive " + warehouse.structure().size().getX() + "x"
                    + warehouse.structure().size().getZ() + " warehouse footprint within " + radius
                    + " blocks at max foundation depth " + TerrainAdaptation.MAX_FOUNDATION_DEPTH);
            return new Result(false, center, null, 0, String.join("; ", diagnostics), constraints.maxCandidates(),
                    0, 0, 0, false, 0, 0, false, 0, 0, 0, diagnostics);
        }
        TerrainSiteSelector.Candidate warehouseSite = warehouseCandidate.get();
        BlockPos warehouseOrigin = warehouseSite.origin();
        diagnostics.add("warehouse origin=" + warehouseOrigin.toShortString() + " relief="
                + (warehouseSite.maxGroundY() - warehouseSite.minGroundY()) + " foundation="
                + warehouseSite.foundationBlocks() + " cleared=" + warehouseSite.clearedBlocks());
        int estimatedMaterials = warehouse.materials().values().stream().mapToInt(Integer::intValue).sum()
                + warehouseSite.foundationBlocks();
        // Building capacity check: count non-overlapping coarse pads around center/warehouse.
        int zones = countBuildingZones(center, warehouseOrigin, warehouse, sampleBuilding, world, constraints);
        diagnostics.add("buildingZones=" + zones + " required>=" + DEFAULT_MIN_BUILDING_ZONES);
        if (zones < DEFAULT_MIN_BUILDING_ZONES) {
            return new Result(false, center, warehouseOrigin, 0, "insufficient terrain-adaptive building zones ("
                    + zones + "/" + DEFAULT_MIN_BUILDING_ZONES + ")", constraints.maxCandidates(),
                    warehouseSite.foundationBlocks(), estimatedMaterials, zones, false, 0, 0, false, 0, 0, 0, diagnostics);
        }
        // Road connection from outside warehouse entrance to settlement center.
        int[] entranceFront = entranceFront(warehouse, warehouseOrigin);
        boolean roadFeasible = true;
        int roadExpanded = 0;
        int roadRejected = 0;
        if (roadTerrain == null) {
            roadFeasible = false;
            diagnostics.add("road terrain probe unavailable");
        } else {
            RoadRoutePlanner.Plan route = RoadRoutePlanner.plan(roadTerrain, entranceFront[0], entranceFront[1],
                    center.getX(), center.getZ(), 48);
            roadFeasible = route.feasible();
            roadExpanded = route.expandedNodes();
            roadRejected = route.rejectedSlopeMoves();
            diagnostics.add("road=" + route.reason());
        }
        if (!roadFeasible) {
            return new Result(false, center, warehouseOrigin, 0, "no traversable road corridor from warehouse entrance to center",
                    constraints.maxCandidates(), warehouseSite.foundationBlocks(), estimatedMaterials, zones,
                    false, roadExpanded, roadRejected, false, 0, 0, 0, diagnostics);
        }
        // Perimeter ring feasibility (loaded chunks + mostly land; water is recorded as justified opening).
        int land = 0, water = 0, unloaded = 0;
        for (int i = 0; i < PERIMETER_SAMPLES; i++) {
            double angle = Math.PI * 2.0 * i / PERIMETER_SAMPLES;
            int x = center.getX() + (int) Math.round(Math.cos(angle) * PERIMETER_RADIUS);
            int z = center.getZ() + (int) Math.round(Math.sin(angle) * PERIMETER_RADIUS);
            BlockPos probe = new BlockPos(x, center.getY(), z);
            if (world.kindAt(probe) == com.newfrontiers.construction.BlockKind.UNLOADED) {
                unloaded++;
                continue;
            }
            int ground = world.groundY(x, z, center.getY() - 96, center.getY() + 96);
            if (ground == Integer.MIN_VALUE) {
                continue;
            }
            if (world.kindAt(new BlockPos(x, ground, z)) == com.newfrontiers.construction.BlockKind.FLUID) water++;
            else land++;
        }
        boolean perimeterFeasible = unloaded == 0 && land >= 8;
        diagnostics.add("perimeterSamples land=" + land + " water=" + water + " unloaded=" + unloaded);
        if (!perimeterFeasible) {
            return new Result(false, center, warehouseOrigin, 0, "perimeter routing infeasible: unloaded=" + unloaded
                    + " landSamples=" + land, constraints.maxCandidates(), warehouseSite.foundationBlocks(),
                    estimatedMaterials, zones, true, roadExpanded, roadRejected, false, land, water, unloaded, diagnostics);
        }
        return new Result(true, center, warehouseOrigin, 0, "", constraints.maxCandidates(),
                warehouseSite.foundationBlocks(), estimatedMaterials, zones, true, roadExpanded, roadRejected,
                true, land, water, unloaded, diagnostics);
    }

    private static Result reject(BlockPos center, String reason, List<String> diagnostics) {
        diagnostics.add(reason);
        return new Result(false, center, null, 0, reason, 0, 0, 0, 0, false, 0, 0, false, 0, 0, 0, diagnostics);
    }

    private static int[] entranceFront(BuildingDefinition warehouse, BlockPos origin) {
        BlockPos entrance = warehouse.entranceOffset();
        int ex = entrance.getX();
        int ez = entrance.getZ();
        Vec3i size = warehouse.structure().size();
        int dirX = 0, dirZ = -1;
        if (ez == 0) dirZ = -1;
        else if (ez >= size.getZ() - 1) dirZ = 1;
        else if (ex == 0) { dirX = -1; dirZ = 0; }
        else if (ex >= size.getX() - 1) { dirX = 1; dirZ = 0; }
        return new int[] {origin.getX() + ex + dirX, origin.getZ() + ez + dirZ};
    }

    private static int countBuildingZones(BlockPos center, BlockPos warehouseOrigin, BuildingDefinition warehouse,
            BuildingDefinition sample, SiteWorld world, SiteSelector.Constraints constraints) {
        int count = 0;
        int whMaxX = warehouseOrigin.getX() + warehouse.structure().size().getX();
        int whMaxZ = warehouseOrigin.getZ() + warehouse.structure().size().getZ();
        for (int dz = -36; dz <= 36 && count < 30; dz += 12) {
            for (int dx = -36; dx <= 36 && count < 30; dx += 12) {
                int x = center.getX() + dx - BUILDING_ZONE_WIDTH / 2;
                int z = center.getZ() + dz - BUILDING_ZONE_DEPTH / 2;
                if (x >= warehouseOrigin.getX() - 2 && x + BUILDING_ZONE_WIDTH <= whMaxX + 2
                        && z >= warehouseOrigin.getZ() - 2 && z + BUILDING_ZONE_DEPTH <= whMaxZ + 2) {
                    continue;
                }
                int maxGround = Integer.MIN_VALUE;
                boolean ok = true;
                for (int fx = 0; fx < BUILDING_ZONE_WIDTH && ok; fx++) {
                    for (int fz = 0; fz < BUILDING_ZONE_DEPTH; fz++) {
                        int g = world.groundY(x + fx, z + fz, center.getY() - 20, center.getY() + 20);
                        if (g == Integer.MIN_VALUE) { ok = false; break; }
                        if (world.kindAt(new BlockPos(x + fx, g, z + fz)) == com.newfrontiers.construction.BlockKind.FLUID) {
                            ok = false; break;
                        }
                        maxGround = Math.max(maxGround, g);
                    }
                }
                if (!ok || maxGround == Integer.MIN_VALUE) continue;
                boolean reliefOk = true;
                int minGround = Integer.MAX_VALUE;
                for (int fx = 0; fx < BUILDING_ZONE_WIDTH && reliefOk; fx++) {
                    for (int fz = 0; fz < BUILDING_ZONE_DEPTH; fz++) {
                        int g = world.groundY(x + fx, z + fz, center.getY() - 20, center.getY() + 20);
                        if (g == Integer.MIN_VALUE || maxGround - g > TerrainAdaptation.MAX_FOUNDATION_DEPTH) { reliefOk = false; break; }
                        minGround = Math.min(minGround, g);
                    }
                }
                if (reliefOk) count++;
            }
        }
        return count;
    }
}

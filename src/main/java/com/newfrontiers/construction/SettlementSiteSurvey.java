// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Bounded, read-only natural-terrain survey for selecting a settlement centre.
 *
 * <p>Every candidate is sampled on a bounded grid in already-loaded chunks only. No chunk is
 * force-loaded, no block is changed, and every candidate's accepted/rejected reasons and metrics
 * are retained for the caller and report diagnostics.</p>
 */
public final class SettlementSiteSurvey {
    public static final int DEFAULT_RADIUS = 48;
    public static final int DEFAULT_STEP = 16;
    public static final int DEFAULT_AREA_RADIUS = 40;
    public static final int SAMPLE_STEP = 4;
    public static final int MAX_RELIEF = 48;

    private SettlementSiteSurvey() {
    }

    public record Candidate(
            int index,
            int x,
            int z,
            int y,
            boolean accepted,
            boolean selected,
            int score,
            String biome,
            int minGroundY,
            int maxGroundY,
            int relief,
            int waterColumns,
            int obstacleColumns,
            int centroidWater,
            int buildableArea,
            boolean roadAccessible,
            int roadMaxRise,
            int roadWaterCrossings,
            List<String> reasons) {
        public Candidate {
            reasons = reasons == null ? List.of() : List.copyOf(reasons);
        }
    }

    public record Result(
            BlockPos anchor,
            int radius,
            int step,
            int areaRadius,
            int candidatesEvaluated,
            int acceptedCandidates,
            Candidate selected,
            List<Candidate> candidates) {
        public Result {
            candidates = candidates == null ? List.of() : List.copyOf(candidates);
        }
    }

    public static Result survey(ServerLevel level, BlockPos anchor, int radius, int step) {
        if (level == null || anchor == null) {
            return new Result(anchor, radius, step, DEFAULT_AREA_RADIUS, 0, 0,
                    null, List.of());
        }
        int boundedRadius = Math.max(16, Math.min(radius, 128));
        int boundedStep = Math.max(1, Math.min(step, 32));
        List<int[]> offsets = new ArrayList<>();
        for (int dx = -boundedRadius; dx <= boundedRadius; dx += boundedStep) {
            for (int dz = -boundedRadius; dz <= boundedRadius; dz += boundedStep) {
                offsets.add(new int[] {dx, dz});
            }
        }
        offsets.sort(Comparator
                .comparingInt((int[] o) -> o[0] * o[0] + o[1] * o[1])
                .thenComparingInt(o -> Math.abs(o[0]))
                .thenComparingInt(o -> Math.abs(o[1]))
                .thenComparingInt(o -> o[0])
                .thenComparingInt(o -> o[1]));
        List<Candidate> evaluated = new ArrayList<>();
        Candidate best = null;
        int index = 0;
        for (int[] offset : offsets) {
            int x = anchor.getX() + offset[0];
            int z = anchor.getZ() + offset[1];
            Candidate candidate = evaluate(level, anchor, index++, x, z, offset[0], offset[1]);
            evaluated.add(candidate);
            if (candidate.accepted() && (best == null || candidate.score() < best.score()
                    || (candidate.score() == best.score() && comparePosition(candidate, best) < 0))) {
                best = candidate;
            }
        }
        if (best != null) {
            List<Candidate> marked = new ArrayList<>();
            for (Candidate candidate : evaluated) {
                if (candidate.index() == best.index()) {
                    marked.add(new Candidate(candidate.index(), candidate.x(), candidate.z(), candidate.y(),
                            true, true, candidate.score(), candidate.biome(), candidate.minGroundY(),
                            candidate.maxGroundY(), candidate.relief(), candidate.waterColumns(),
                            candidate.obstacleColumns(), candidate.centroidWater(), candidate.buildableArea(),
                            candidate.roadAccessible(), candidate.roadMaxRise(), candidate.roadWaterCrossings(),
                            candidate.reasons()));
                } else {
                    marked.add(candidate);
                }
            }
            evaluated = marked;
        }
        int accepted = (int) evaluated.stream().filter(Candidate::accepted).count();
        return new Result(anchor, boundedRadius, boundedStep, DEFAULT_AREA_RADIUS, evaluated.size(), accepted,
                best, evaluated);
    }

    private static int comparePosition(Candidate a, Candidate b) {
        int byX = Integer.compare(a.x(), b.x());
        return byX != 0 ? byX : Integer.compare(a.z(), b.z());
    }

    private static Candidate evaluate(ServerLevel level, BlockPos anchor, int index, int cx, int cz,
            int dx, int dz) {
        int distanceSquared = dx * dx + dz * dz;
        List<String> reasons = new ArrayList<>();
        List<int[]> samples = new ArrayList<>();
        int unloaded = 0;
        int minGround = Integer.MAX_VALUE;
        int maxGround = Integer.MIN_VALUE;
        int waterColumns = 0;
        int obstacleColumns = 0;
        int centerWater = 0;
        String biome = "unknown";
        int centerGround = Integer.MIN_VALUE;
        int fallbackY = anchor.getY();
        int[][] groundGrid = null;
        int gridSize = (DEFAULT_AREA_RADIUS * 2 / SAMPLE_STEP) + 1;
        groundGrid = new int[gridSize][gridSize];
        boolean centerLoaded = false;
        for (int ix = 0; ix < gridSize; ix++) {
            int x = cx - DEFAULT_AREA_RADIUS + ix * SAMPLE_STEP;
            for (int iz = 0; iz < gridSize; iz++) {
                int z = cz - DEFAULT_AREA_RADIUS + iz * SAMPLE_STEP;
                groundGrid[ix][iz] = Integer.MIN_VALUE;
                Sample sample = sampleColumn(level, x, z, fallbackY);
                if (!sample.loaded()) {
                    unloaded++;
                    continue;
                }
                groundGrid[ix][iz] = sample.groundY();
                minGround = Math.min(minGround, sample.groundY());
                maxGround = Math.max(maxGround, sample.groundY());
                if (sample.water()) {
                    waterColumns++;
                }
                if (sample.tree()) {
                    obstacleColumns++;
                }
                if (ix == gridSize / 2 && iz == gridSize / 2) {
                    centerLoaded = true;
                    centerGround = sample.groundY();
                    centerWater = sample.water() ? 1 : 0;
                    biome = sample.biome();
                }
            }
        }
        int relief = (minGround == Integer.MAX_VALUE || maxGround == Integer.MIN_VALUE) ? 99 : maxGround - minGround;
        int buildableColumns = 0;
        for (int ix = 1; ix < gridSize - 1; ix++) {
            for (int iz = 1; iz < gridSize - 1; iz++) {
                int g = groundGrid[ix][iz];
                if (g == Integer.MIN_VALUE) {
                    continue;
                }
                boolean flat = true;
                for (int[] n : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                    int ng = groundGrid[ix + n[0]][iz + n[1]];
                    if (ng == Integer.MIN_VALUE || Math.abs(ng - g) > 2) {
                        flat = false;
                        break;
                    }
                }
                if (flat) {
                    buildableColumns++;
                }
            }
        }
        int buildableArea = buildableColumns * SAMPLE_STEP * SAMPLE_STEP;
        if (unloaded > 0) {
            reasons.add("unloaded_samples=" + unloaded);
        }
        if (!centerLoaded) {
            reasons.add("center_unloaded");
        }
        if (centerWater > 0) {
            reasons.add("water_at_center");
        }
        double waterFraction = (gridSize * gridSize - unloaded) <= 0 ? 0.0
                : (double) waterColumns / (double) (gridSize * gridSize - unloaded);
        if (waterFraction > 0.05) {
            reasons.add(String.format(java.util.Locale.ROOT, "water_fraction=%.3f", waterFraction));
        }
        if (relief > MAX_RELIEF) {
            reasons.add("relief_over_threshold=" + relief);
        }
        String lowerBiome = biome.toLowerCase(java.util.Locale.ROOT);
        if (lowerBiome.contains("ocean") || lowerBiome.contains("beach") || lowerBiome.contains("deep_dark")) {
            reasons.add("unsuitable_biome=" + biome);
        }
        int[] road = roadAccess(level, anchor, new BlockPos(cx, centerGround == Integer.MIN_VALUE ? fallbackY : centerGround, cz));
        boolean roadAccessible = road[0] == 1 && road[2] == 0 && road[1] <= 3;
        if (!roadAccessible) {
            reasons.add("road_access_blocked");
        }
        boolean accepted = reasons.isEmpty();
        int score = accepted ? (int) Math.min(Integer.MAX_VALUE,
                distanceSquared / 4 + relief * 25 + waterColumns * 150 + obstacleColumns * 3
                        + Math.max(0, 100 - buildableArea / 20)) : Integer.MAX_VALUE;
        int y = centerLoaded && centerGround != Integer.MIN_VALUE ? centerGround + 1 : anchor.getY();
        return new Candidate(index, cx, cz, y, accepted, false, score, biome,
                minGround == Integer.MAX_VALUE ? 0 : minGround,
                maxGround == Integer.MIN_VALUE ? 0 : maxGround, relief, waterColumns, obstacleColumns,
                centerWater, buildableArea, roadAccessible, road[1], road[2], reasons);
    }

    private record Sample(boolean loaded, int groundY, boolean water, boolean tree, String biome) {
    }

    private static Sample sampleColumn(ServerLevel level, int x, int z, int fallbackY) {
        BlockPos probe = new BlockPos(x, fallbackY, z);
        if (!level.isLoaded(probe)) {
            return new Sample(false, 0, false, false, "unknown");
        }
        int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
        int bottom = Math.max(level.getMinBuildHeight() + 1, fallbackY - 96);
        int groundY = top;
        boolean found = false;
        for (int y = Math.min(top, level.getMaxBuildHeight() - 1); y >= bottom; y--) {
            BlockPos pos = new BlockPos(x, y, z);
            if (!level.isLoaded(pos)) {
                return new Sample(false, 0, false, false, "unknown");
            }
            BlockState state = level.getBlockState(pos);
            if (state.isAir() || state.canBeReplaced()
                    || ServerConstructionWorld.isClearableVegetation(state)) {
                continue;
            }
            groundY = y;
            found = true;
            break;
        }
        if (!found) {
            return new Sample(false, 0, false, false, "unknown");
        }
        BlockState groundState = level.getBlockState(new BlockPos(x, groundY, z));
        boolean water = groundState.liquid() || !groundState.getFluidState().isEmpty();
        boolean tree = false;
        int scanTop = Math.min(level.getMaxBuildHeight() - 1, Math.max(top, groundY) + 1);
        for (int y = groundY + 1; y <= scanTop; y++) {
            BlockState state = level.getBlockState(new BlockPos(x, y, z));
            if (state.is(BlockTags.LOGS) || state.is(BlockTags.LEAVES)) {
                tree = true;
                break;
            }
        }
        String biome = level.getBiome(new BlockPos(x, groundY, z)).unwrapKey()
                .map(key -> key.location().toString()).orElse("unknown");
        return new Sample(true, groundY, water, tree, biome);
    }

    /** Returns {loadedFlag (1=all loaded), maxRise, waterCrossings}. */
    private static int[] roadAccess(ServerLevel level, BlockPos anchor, BlockPos target) {
        int dx = target.getX() - anchor.getX();
        int dz = target.getZ() - anchor.getZ();
        int steps = Math.max(1, (int) Math.ceil(Math.sqrt((double) dx * dx + (double) dz * dz) / 4.0));
        int previous = Integer.MIN_VALUE;
        int maxRise = 0;
        int waterCrossings = 0;
        boolean loaded = true;
        for (int i = 0; i <= steps; i++) {
            int x = anchor.getX() + (int) Math.round((double) dx * i / steps);
            int z = anchor.getZ() + (int) Math.round((double) dz * i / steps);
            Sample sample = sampleColumn(level, x, z, anchor.getY());
            if (!sample.loaded()) {
                loaded = false;
                continue;
            }
            if (sample.water()) {
                waterCrossings++;
            }
            if (previous != Integer.MIN_VALUE) {
                maxRise = Math.max(maxRise, Math.abs(sample.groundY() - previous));
            }
            previous = sample.groundY();
        }
        return new int[] {loaded ? 1 : 0, maxRise, waterCrossings};
    }
}

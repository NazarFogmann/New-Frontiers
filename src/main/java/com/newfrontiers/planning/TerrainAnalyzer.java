// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.planning;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Bounded, cached, restart-safe terrain sampling and classification.
 *
 * <p>Classifications are derived from actual sampled block/fluid/terrain data supplied by a
 * {@link Sampler}; nothing is inferred from an empty unloaded chunk. The analyzer has no game
 * dependency and can be exercised by deterministic tests.</p>
 */
public final class TerrainAnalyzer {
    public record RawSample(
            int x, int z, boolean loaded, int groundY, int waterDepth,
            String surfaceBlock, int slopePercent, boolean protectedArea,
            boolean unsafeGround, boolean deepObstacle, int obstructionHeight) {
        /** Backwards-compatible constructor without measured vegetation/obstruction height. */
        public RawSample(int x, int z, boolean loaded, int groundY, int waterDepth,
                String surfaceBlock, int slopePercent, boolean protectedArea,
                boolean unsafeGround, boolean deepObstacle) {
            this(x, z, loaded, groundY, waterDepth, surfaceBlock, slopePercent,
                    protectedArea, unsafeGround, deepObstacle, 0);
        }
        public static RawSample unloaded(int x, int z) {
            return new RawSample(x, z, false, 0, 0, "", 0, false, false, false, 0);
        }
    }

    public interface Sampler {
        RawSample sample(int x, int z);
    }

    public record Cell(
            int x, int z, int groundY, int waterDepth, String surfaceBlock,
            int slopePercent, TerrainClass terrainClass, double adaptationCost,
            double clearCost, double fillCost, String explanation, int obstructionHeight) {
        public boolean usableForPlot() {
            return terrainClass.adaptable() && terrainClass != TerrainClass.WATER;
        }

        public boolean usableForRoad() {
            return terrainClass.adaptable();
        }
    }

    /** Independent, serializable cost weights. */
    public record CostModel(double slopeWeight, double classAdaptationWeight,
            double waterFillCost, double deepBridgeCost, double obstacleCost,
            double clearingCost, double unloadedBlockPenalty) {
        public CostModel {
            if (slopeWeight < 0 || classAdaptationWeight < 0 || waterFillCost < 0
                    || deepBridgeCost < 0 || obstacleCost < 0 || clearingCost < 0
                    || unloadedBlockPenalty < 0) {
                throw new IllegalArgumentException("cost weights must not be negative");
            }
        }

        public static CostModel defaults() {
            return new CostModel(0.04, 1.0, 18.0, 90.0, 12.0, 0.35, 1_000_000.0);
        }
    }

    private final Sampler sampler;
    private final int maxCacheCells;
    private final CostModel costModel;
    private final LinkedHashMap<Long, Cell> cache;
    private int sampleRequests;
    private int cacheHits;
    private int unloadedSamples;
    private int evictedSamples;

    public TerrainAnalyzer(Sampler sampler, int maxCacheCells, CostModel costModel) {
        if (sampler == null) throw new IllegalArgumentException("sampler required");
        this.sampler = sampler;
        this.maxCacheCells = Math.max(64, maxCacheCells);
        this.costModel = costModel == null ? CostModel.defaults() : costModel;
        this.cache = new LinkedHashMap<>(1024, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Long, Cell> eldest) {
                boolean evict = size() > TerrainAnalyzer.this.maxCacheCells;
                if (evict) evictedSamples++;
                return evict;
            }
        };
    }

    public TerrainAnalyzer(Sampler sampler, int maxCacheCells) {
        this(sampler, maxCacheCells, CostModel.defaults());
    }

    public TerrainAnalyzer(Sampler sampler) {
        this(sampler, 131_072, CostModel.defaults());
    }

    public CostModel costModel() {
        return costModel;
    }

    public static TerrainClass classifyRaw(RawSample raw, int minBuildHeight) {
        if (raw == null || !raw.loaded()) return TerrainClass.UNCLASSIFIED;
        if (raw.protectedArea()) return TerrainClass.PROTECTED;
        if (raw.unsafeGround() || raw.groundY() < minBuildHeight + 2) return TerrainClass.UNSAFE_GROUND;
        if (raw.deepObstacle()) return TerrainClass.DEEP_OBSTACLE;
        if (raw.waterDepth() > 0) return TerrainClass.WATER;
        String block = raw.surfaceBlock() == null ? "" : raw.surfaceBlock().toLowerCase(java.util.Locale.ROOT);
        if (block.contains("lava") || block.contains("magma") || block.contains("fire")) {
            return TerrainClass.UNSAFE_GROUND;
        }
        if (block.contains("bedrock") || block.contains("barrier") || block.contains("command_block")) {
            return TerrainClass.DEEP_OBSTACLE;
        }
        boolean clearable = block.contains("log") || block.contains("leaves") || block.contains("bush")
                || block.contains("short_grass") || block.contains("tall_grass") || block.contains("fern")
                || block.contains("vine") || block.contains("flower") || block.contains("sapling")
                || block.contains("wheat") || block.contains("crop") || block.contains("sugar_cane");
        int slope = raw.slopePercent();
        if (slope > 100 || raw.deepObstacle()) return TerrainClass.STEEP;
        if (clearable) return TerrainClass.ADAPTABLE;
        boolean naturalSolid = block.contains("grass") || block.contains("dirt") || block.contains("podzol")
                || block.contains("mud") || block.contains("sand") || block.contains("stone")
                || block.contains("deepslate") || block.contains("gravel") || block.contains("snow");
        if (naturalSolid && slope <= 15) {
            if (slope <= 8) return TerrainClass.BUILDABLE;
            return TerrainClass.ROAD_SUITABLE;
        }
        if (block.contains("path") || block.contains("gravel") || block.contains("cobble")
                || block.contains("brick")) {
            return slope <= 50 ? TerrainClass.ROAD_SUITABLE : TerrainClass.ADAPTABLE;
        }
        if (slope <= 100) return TerrainClass.ADAPTABLE;
        return TerrainClass.STEEP;
    }

    public Cell analyze(int x, int z) {
        long key = (((long) x) << 32) ^ (z & 0xffffffffL);
        Cell existing = cache.get(key);
        if (existing != null) {
            cacheHits++;
            return existing;
        }
        sampleRequests++;
        RawSample raw = sampler.sample(x, z);
        if (raw == null) raw = RawSample.unloaded(x, z);
        if (!raw.loaded()) unloadedSamples++;
        Cell computed = buildCell(raw);
        cache.put(key, computed);
        return computed;
    }

    private Cell buildCell(RawSample raw) {
        TerrainClass terrain = classifyRaw(raw, -64);
        double adaptation = 0;
        double clear = 0;
        double fill = 0;
        String reason;
        switch (terrain) {
            case BUILDABLE -> {
                reason = "solid gentle ground and buildable surface";
                adaptation = 0;
            }
            case ROAD_SUITABLE -> {
                reason = "gentle road-friendly surface";
                adaptation = costModel.classAdaptationWeight() * 0.25;
            }
            case ADAPTABLE -> {
                reason = "adaptable terrain requiring clearing/terracing";
                adaptation = costModel.classAdaptationWeight();
                clear = costModel.clearingCost();
            }
            case STEEP -> {
                reason = "steep slope above normal build threshold; terracing/major cut-fill";
                adaptation = costModel.classAdaptationWeight() * 5.0
                        + costModel.slopeWeight() * raw.slopePercent();
                clear = costModel.clearingCost();
            }
            case WATER -> {
                reason = "water column; shallow fill or deep bridge handling required";
                adaptation = costModel.waterFillCost() + Math.max(0, raw.waterDepth() - 1) * 2.0;
                fill = costModel.waterFillCost();
            }
            case DEEP_OBSTACLE -> {
                reason = "permanent/deep obstacle; avoided unless bridged";
                adaptation = costModel.obstacleCost() + costModel.deepBridgeCost();
            }
            case PROTECTED -> {
                reason = "protected existing feature; permanently preserved";
                adaptation = costModel.unloadedBlockPenalty();
            }
            case UNSAFE_GROUND -> {
                reason = "unsafe/hazardous ground or below build safety margin";
                adaptation = costModel.unloadedBlockPenalty();
            }
            case UNCLASSIFIED -> {
                reason = "unloaded or unclassified cell; never treated as empty";
                adaptation = costModel.unloadedBlockPenalty();
            }
            default -> reason = "unknown";
        }
        adaptation += costModel.slopeWeight() * Math.max(0, raw.slopePercent() - 8);
        if (raw.waterDepth() > com.newfrontiers.territory.RoadRoutePlanner.BRIDGE_DEPTH_THRESHOLD) {
            fill = costModel.deepBridgeCost();
            reason += "; deep water requires bridge (past 5-block depth threshold)";
        }
        return new Cell(raw.x(), raw.z(), raw.groundY(), raw.waterDepth(),
                raw.surfaceBlock() == null ? "" : raw.surfaceBlock(), raw.slopePercent(), terrain,
                adaptation, clear, fill, reason, Math.max(0, raw.obstructionHeight()));
    }

    public double roadCost(Cell cell) {
        if (cell == null) return costModel.unloadedBlockPenalty();
        if (!cell.usableForRoad()) return costModel.unloadedBlockPenalty();
        double cost = 1.0 + cell.adaptationCost() + cell.clearCost();
        if (cell.terrainClass() == TerrainClass.WATER) cost += costModel.waterFillCost();
        if (cell.terrainClass() == TerrainClass.STEEP) cost += 2.0;
        return cost;
    }

    public double plotCost(Cell cell, int targetSurfaceY) {
        if (cell == null) return costModel.unloadedBlockPenalty();
        if (!cell.usableForPlot()) return costModel.unloadedBlockPenalty();
        int delta = Math.abs(cell.groundY() - targetSurfaceY);
        return 1.0 + cell.adaptationCost() + cell.clearCost() + delta * 0.8;
    }

    public Summary summarize(int minX, int minZ, int maxX, int maxZ) {
        EnumMap<TerrainClass, Integer> counts = new EnumMap<>(TerrainClass.class);
        for (TerrainClass value : TerrainClass.values()) counts.put(value, 0);
        double totalCost = 0;
        int slopeMax = 0;
        int minY = Integer.MAX_VALUE;
        int maxY = Integer.MIN_VALUE;
        for (int z = minZ; z <= maxZ; z++) {
            for (int x = minX; x <= maxX; x++) {
                Cell c = analyze(x, z);
                counts.merge(c.terrainClass(), 1, Integer::sum);
                totalCost += c.adaptationCost();
                slopeMax = Math.max(slopeMax, c.slopePercent());
                if (c.terrainClass() != TerrainClass.UNCLASSIFIED) {
                    minY = Math.min(minY, c.groundY());
                    maxY = Math.max(maxY, c.groundY());
                }
            }
        }
        if (minY == Integer.MAX_VALUE) {
            minY = 0;
            maxY = 0;
        }
        return new Summary(new LinkedHashMap<>(counts), totalCost, slopeMax, minY, maxY);
    }

    public record Summary(Map<TerrainClass, Integer> counts, double totalCost,
            int maxSlopePercent, int minY, int maxY) {
    }

    public Map<String, Object> stats() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sampleRequests", sampleRequests);
        out.put("cacheHits", cacheHits);
        out.put("unloadedSamples", unloadedSamples);
        out.put("evictedSamples", evictedSamples);
        out.put("cacheSize", cache.size());
        out.put("maxCacheCells", maxCacheCells);
        return out;
    }

    public List<Cell> sampleLine(int x0, int z0, int x1, int z1) {
        List<Cell> out = new ArrayList<>();
        int dx = Integer.signum(x1 - x0), dz = Integer.signum(z1 - z0);
        int x = x0, z = z0;
        out.add(analyze(x, z));
        while (x != x1 || z != z1) {
            x += dx;
            z += dz;
            out.add(analyze(x, z));
        }
        return out;
    }
}

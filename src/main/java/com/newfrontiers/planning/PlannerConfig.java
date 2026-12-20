// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.planning;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;

/** Configurable capacity, clearance, preparation and deterministic scoring profile. */
public final class PlannerConfig {
    public static final String PLANNING_VERSION = "2.1.0";
    public static final int SCHEMA_VERSION = 1;

    public String profileName = "full-30-plus-3";
    public long seed = 41721L;
    public int mainBuildingPlots = 30;
    public int productionPlots = 3;
    public int productionPlotWidth = 13;
    public int productionPlotDepth = 13;
    public int wallClearance = 15;

    public int plotClearanceSide = 2;
    public int plotClearanceBack = 2;
    public int plotClearanceFront = 4;
    public int barnClearance = 5;
    public int serviceAreaWidth = 10;
    public int serviceAreaDepth = 8;

    public int mainRoadWidth = 5;
    public int districtRoadWidth = 3;
    public int drivewayWidth = 3;
    public int maxRoadNodes = 250_000;
    public int maxSiteworkOps = 48_000;
    public int maxSlopePercent = 100;

    public int maxPadAdjust = 4;
    public double maxPreparationCost = 320_000.0;
    public double maxTerrainCost = 320_000.0;

    public int candidateMinRadius = 58;
    public int candidateMaxRadius = 100;
    public int candidateCount = 5;
    public int backtrackingBudget = 10;
    public int plannerSearchRadius = 156;
    public int maxCacheCells = 131_072;

    public double weightTerrain = 1.0;
    public double weightRoad = 1.4;
    public double weightWall = 0.45;
    public double weightArea = 0.08;
    public double weightCompactness = 2.0;

    public int wallHeight = 4;
    public int wallFoundationMax = 4;
    public boolean includeWallPhysical = true;
    public boolean includeRoadsPhysical = true;

    public PlannerConfig() {
    }

    public PlannerConfig copy() {
        return fromJson(toJsonString());
    }

    public void validate() {
        if (mainBuildingPlots < 0) throw new IllegalArgumentException("mainBuildingPlots must not be negative");
        if (productionPlots < 0) throw new IllegalArgumentException("productionPlots must not be negative");
        if (productionPlotWidth < 5 || productionPlotDepth < 5) {
            throw new IllegalArgumentException("production plot dimensions must be >= 5");
        }
        if (wallClearance < 10 || wallClearance > 20) {
            throw new IllegalArgumentException("wallClearance must stay within mandatory 10..20 blocks");
        }
        if (mainRoadWidth < 1 || mainRoadWidth > 9 || districtRoadWidth < 1 || drivewayWidth < 1) {
            throw new IllegalArgumentException("invalid road widths");
        }
        if (maxSlopePercent < 1 || maxSlopePercent > 100) {
            throw new IllegalArgumentException("maxSlopePercent must be 1..100 (100% = 45 degrees)");
        }
        if (maxPreparationCost < 0 || maxTerrainCost < 0) throw new IllegalArgumentException("invalid cost budget");
        if (maxSiteworkOps < 1000 || maxSiteworkOps > 200_000) throw new IllegalArgumentException("maxSiteworkOps must be 1000..200000");
        if (candidateCount < 1 || candidateMinRadius < 20 || candidateMaxRadius < candidateMinRadius) {
            throw new IllegalArgumentException("invalid envelope candidate bounds");
        }
        if (seed <= 0) seed = 41721L;
    }

    public static PlannerConfig fromJson(String json) {
        PlannerConfig config = new PlannerConfig();
        if (json == null || json.isBlank()) return config;
        JsonObject object = JsonParser.parseString(json).getAsJsonObject();
        for (var field : PlannerConfig.class.getFields()) {
            if (field.getType() == int.class && object.has(field.getName())) {
                try {
                    field.setInt(config, object.get(field.getName()).getAsInt());
                } catch (IllegalAccessException e) {
                    throw new IllegalStateException(e);
                }
            } else if (field.getType() == long.class && object.has(field.getName())) {
                try {
                    field.setLong(config, object.get(field.getName()).getAsLong());
                } catch (IllegalAccessException e) {
                    throw new IllegalStateException(e);
                }
            } else if (field.getType() == double.class && object.has(field.getName())) {
                try {
                    field.setDouble(config, object.get(field.getName()).getAsDouble());
                } catch (IllegalAccessException e) {
                    throw new IllegalStateException(e);
                }
            } else if (field.getType() == boolean.class && object.has(field.getName())) {
                try {
                    field.setBoolean(config, object.get(field.getName()).getAsBoolean());
                } catch (IllegalAccessException e) {
                    throw new IllegalStateException(e);
                }
            } else if (field.getType() == String.class && object.has(field.getName())) {
                try {
                    field.set(config, object.get(field.getName()).getAsString());
                } catch (IllegalAccessException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
        config.validate();
        return config;
    }

    public JsonObject toJson() {
        JsonObject o = new JsonObject();
        o.addProperty("profileName", profileName);
        o.addProperty("seed", seed);
        o.addProperty("mainBuildingPlots", mainBuildingPlots);
        o.addProperty("productionPlots", productionPlots);
        o.addProperty("productionPlotWidth", productionPlotWidth);
        o.addProperty("productionPlotDepth", productionPlotDepth);
        o.addProperty("wallClearance", wallClearance);
        o.addProperty("plotClearanceSide", plotClearanceSide);
        o.addProperty("plotClearanceBack", plotClearanceBack);
        o.addProperty("plotClearanceFront", plotClearanceFront);
        o.addProperty("barnClearance", barnClearance);
        o.addProperty("serviceAreaWidth", serviceAreaWidth);
        o.addProperty("serviceAreaDepth", serviceAreaDepth);
        o.addProperty("mainRoadWidth", mainRoadWidth);
        o.addProperty("districtRoadWidth", districtRoadWidth);
        o.addProperty("drivewayWidth", drivewayWidth);
        o.addProperty("maxRoadNodes", maxRoadNodes);
        o.addProperty("maxSiteworkOps", maxSiteworkOps);
        o.addProperty("maxSlopePercent", maxSlopePercent);
        o.addProperty("maxPadAdjust", maxPadAdjust);
        o.addProperty("maxPreparationCost", maxPreparationCost);
        o.addProperty("maxTerrainCost", maxTerrainCost);
        o.addProperty("candidateMinRadius", candidateMinRadius);
        o.addProperty("candidateMaxRadius", candidateMaxRadius);
        o.addProperty("candidateCount", candidateCount);
        o.addProperty("backtrackingBudget", backtrackingBudget);
        o.addProperty("plannerSearchRadius", plannerSearchRadius);
        o.addProperty("weightTerrain", weightTerrain);
        o.addProperty("weightRoad", weightRoad);
        o.addProperty("weightWall", weightWall);
        o.addProperty("weightArea", weightArea);
        o.addProperty("weightCompactness", weightCompactness);
        o.addProperty("wallHeight", wallHeight);
        o.addProperty("wallFoundationMax", wallFoundationMax);
        o.addProperty("includeWallPhysical", includeWallPhysical);
        o.addProperty("includeRoadsPhysical", includeRoadsPhysical);
        return o;
    }

    public String toJsonString() {
        return toJson().toString();
    }

    public String fingerprint() {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(toJsonString().getBytes(StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder();
            for (byte b : hash) builder.append(String.format("%02x", b));
            return builder.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public Map<String, Object> summary() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("profileName", profileName);
        map.put("seed", seed);
        map.put("mainBuildingPlots", mainBuildingPlots);
        map.put("productionPlots", productionPlots);
        map.put("wallClearance", wallClearance);
        map.put("maxSlopePercent", maxSlopePercent);
        map.put("configFingerprint", fingerprint());
        return map;
    }
}

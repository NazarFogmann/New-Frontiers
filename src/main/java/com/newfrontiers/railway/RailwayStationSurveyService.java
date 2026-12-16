// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/**
 * Bounded automatic station-site survey.
 *
 * <p>Candidates are generated along an existing planned/constructed segment, on both perpendicular
 * sides, within a configured radius. Each candidate is checked for loaded chunks, a real track,
 * flat ground, free station/port space and no block entities. Scoring is deterministic and persisted
 * with rejection reasons.</p>
 */
public final class RailwayStationSurveyService {
    public static final int PLANNER_VERSION = 1;

    private final NewFrontiersWorldData data;
    private final RailwayWorld world;
    private final CreateRailwayAdapter adapter;
    private final RailwayRollingStockService rollingStock;

    public RailwayStationSurveyService(NewFrontiersWorldData data, RailwayWorld world,
            CreateRailwayAdapter adapter, RailwayRollingStockService rollingStock) {
        if (data == null || world == null || adapter == null || rollingStock == null) {
            throw new IllegalArgumentException("station survey dependencies are required");
        }
        this.data = data;
        this.world = world;
        this.adapter = adapter;
        this.rollingStock = rollingStock;
    }

    public RailwayStationSurvey survey(UUID settlementId, UUID waypointId, UUID segmentId,
            boolean fromStart, int radius, long tick) throws SettlementDataException {
        if (data.get(settlementId).isEmpty()) {
            throw new SettlementDataException("unknown settlement: " + settlementId);
        }
        Waypoint waypoint = data.waypoint(waypointId)
                .orElseThrow(() -> new SettlementDataException("unknown waypoint: " + waypointId));
        RailwaySegment segment = data.railwaySegment(segmentId)
                .orElseThrow(() -> new SettlementDataException("unknown segment: " + segmentId));
        List<BlockPos> path = segment.path();
        if (path.size() < 2) {
            throw new SettlementDataException("segment has no usable path");
        }
        int clampedRadius = Math.max(1, Math.min(radius, 64));
        boolean eastWest = path.get(1).getX() != path.get(0).getX();
        int dx = eastWest ? 0 : 1;
        int dz = eastWest ? 1 : 0;
        int endpoint = fromStart ? 0 : path.size() - 1;
        int direction = fromStart ? 1 : -1;
        List<RailwayStationCandidate> candidates = new ArrayList<>();
        for (int distance = 0; distance <= clampedRadius && candidates.size()
                < RailwayStationSurvey.MAX_CANDIDATES - 2; distance++) {
            int index = endpoint + direction * distance;
            if (index < 0 || index >= path.size()) {
                break;
            }
            BlockPos trackPos = path.get(index);
            for (int side : new int[] {1, -1}) {
                BlockPos stationPos = trackPos.offset(dx * side, 0, dz * side);
                BlockPos portPos = stationPos.offset(dx * side, 0, dz * side);
                int score = Math.abs(distance) + (side < 0 ? 1 : 0);
                candidates.add(evaluate(segment.dimension(), waypoint, trackPos, stationPos, portPos,
                        score, distance));
            }
        }
        List<RailwayStationCandidate> sorted = new ArrayList<>(candidates);
        sorted.sort(Comparator.comparingInt(RailwayStationCandidate::score)
                .thenComparing(candidate -> candidate.stationPosition().toString()));
        int selected = -1;
        for (int index = 0; index < sorted.size(); index++) {
            if (sorted.get(index).feasible()) {
                selected = index;
                break;
            }
        }
        RailwayStationSurvey survey = new RailwayStationSurvey(UUID.randomUUID(), settlementId,
                waypointId, segmentId, segment.dimension(), waypoint.position(), clampedRadius, sorted,
                selected, PLANNER_VERSION, tick,
                selected >= 0 ? RailwayStationSurveyStatus.SELECTED : RailwayStationSurveyStatus.REJECTED,
                null, selected >= 0 ? "selected " + sorted.get(selected).stationPosition().toShortString()
                        : "no feasible station site in radius " + clampedRadius);
        data.addRailwayStationSurvey(survey);
        return survey;
    }

    private RailwayStationCandidate evaluate(ResourceKey<Level> dimension, Waypoint waypoint,
            BlockPos trackPos, BlockPos stationPos, BlockPos portPos, int score, int distance) {
        if (!world.isChunkLoaded(dimension, trackPos) || !world.isChunkLoaded(dimension, stationPos)
                || !world.isChunkLoaded(dimension, portPos)) {
            return new RailwayStationCandidate(stationPos, trackPos, portPos, score, false,
                    "unloaded chunk", RailwayStationCandidate.UNKNOWN_TERRAIN, distance);
        }
        if (!world.blockIdAt(dimension, trackPos).equals(RailwayTrackBuilder.TRACK_BLOCK)) {
            return new RailwayStationCandidate(stationPos, trackPos, portPos, score, false,
                    "no real Create track at approach", RailwayStationCandidate.UNKNOWN_TERRAIN, distance);
        }
        if (!adapter.trackGraphAt(dimension, trackPos)) {
            return new RailwayStationCandidate(stationPos, trackPos, portPos, score, false,
                    "track is not in a Create graph", RailwayStationCandidate.UNKNOWN_TERRAIN, distance);
        }
        for (BlockPos pos : new BlockPos[] {stationPos, stationPos.above(), portPos, portPos.above()}) {
            if (world.hasBlockEntity(dimension, pos)) {
                return new RailwayStationCandidate(stationPos, trackPos, portPos, score, false,
                        "block entity obstruction at " + pos.toShortString(), RailwayStationCandidate.UNKNOWN_TERRAIN, distance);
            }
            if (!world.isReplaceable(dimension, pos)) {
                return new RailwayStationCandidate(stationPos, trackPos, portPos, score, false,
                        "station/port space is not replaceable at " + pos.toShortString(),
                        RailwayStationCandidate.UNKNOWN_TERRAIN, distance);
            }
        }
        TerrainSample stationTerrain = world.sample(dimension, stationPos.getX(), stationPos.getZ());
        if (!stationTerrain.loaded()) {
            return new RailwayStationCandidate(stationPos, trackPos, portPos, score, false,
                    "station terrain is unloaded", RailwayStationCandidate.UNKNOWN_TERRAIN, distance);
        }
        int expected = trackPos.getY() - 1;
        if (Math.abs(stationTerrain.surfaceY() - expected) > 1) {
            return new RailwayStationCandidate(stationPos, trackPos, portPos, score, false,
                    "station terrain is not level with the track (surface="
                            + stationTerrain.surfaceY() + " expected=" + expected + ")",
                    stationTerrain.surfaceY(), distance);
        }
        int horizontalDistance = Math.abs(waypoint.position().getX() - stationPos.getX())
                + Math.abs(waypoint.position().getZ() - stationPos.getZ());
        int finalScore = score + horizontalDistance / 16
                + Math.abs(stationTerrain.surfaceY() - expected) * 10;
        return new RailwayStationCandidate(stationPos, trackPos, portPos, finalScore, true,
                "feasible", stationTerrain.surfaceY(), distance);
    }

    public RailwayRollingStockService.StationBuildResult build(UUID surveyId, String name, long tick)
            throws SettlementDataException {
        RailwayStationSurvey survey = data.railwayStationSurvey(surveyId)
                .orElseThrow(() -> new SettlementDataException("unknown station survey: " + surveyId));
        RailwayStationCandidate selected = survey.selected();
        if (selected == null || survey.status() == RailwayStationSurveyStatus.REJECTED) {
            throw new SettlementDataException("station survey has no selected feasible site");
        }
        if (survey.status() == RailwayStationSurveyStatus.BUILT) {
            throw new SettlementDataException("station survey is already built");
        }
        Waypoint waypoint = data.waypoint(survey.waypointId())
                .orElseThrow(() -> new SettlementDataException("survey waypoint is missing"));
        if (!waypoint.position().equals(selected.stationPosition())) {
            for (Waypoint other : data.waypoints()) {
                if (!other.id().equals(waypoint.id())
                        && other.dimension().equals(waypoint.dimension())
                        && other.position().equals(selected.stationPosition())
                        && other.category() == waypoint.category()
                        && java.util.Objects.equals(other.settlementId(), waypoint.settlementId())) {
                    throw new SettlementDataException(
                            "another waypoint already occupies the surveyed station site");
                }
            }
            data.updateWaypoint(waypoint.withPosition(selected.stationPosition(), tick));
        }
        RailwayRollingStockService.StationBuildResult result = rollingStock.buildStation(
                survey.settlementId(), survey.waypointId(), selected.stationPosition(),
                selected.trackPosition(), selected.portPosition(), name, RailwayStationRole.BOTH, tick);
        data.updateRailwayStationSurvey(survey.withBuilt(result.association().id(), tick,
                "station built at " + selected.stationPosition().toShortString()));
        return result;
    }

    public Optional<RailwayStationSurvey> get(UUID id) {
        return data.railwayStationSurvey(id);
    }

    public List<RailwayStationSurvey> list() {
        return data.railwayStationSurveys().stream()
                .sorted(Comparator.comparingLong(RailwayStationSurvey::createdTick)
                        .thenComparing(survey -> survey.id().toString()))
                .toList();
    }
}

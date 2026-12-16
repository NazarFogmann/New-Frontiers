// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.settlement.SettlementDataException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/** Persistent automatic station-site survey with bounded candidates and selected site. */
public record RailwayStationSurvey(
        UUID id,
        UUID settlementId,
        UUID waypointId,
        UUID segmentId,
        ResourceKey<Level> dimension,
        BlockPos origin,
        int radius,
        List<RailwayStationCandidate> candidates,
        int selectedIndex,
        int plannerVersion,
        long createdTick,
        RailwayStationSurveyStatus status,
        UUID stationAssociationId,
        String message) {

    public static final int MAX_CANDIDATES = 128;

    public RailwayStationSurvey {
        if (id == null || settlementId == null || waypointId == null || segmentId == null
                || dimension == null || origin == null || status == null) {
            throw new IllegalArgumentException("station survey identity fields are required");
        }
        if (radius <= 0 || radius > 256) {
            throw new IllegalArgumentException("station survey radius is out of bounds");
        }
        candidates = candidates == null ? List.of() : List.copyOf(candidates);
        if (candidates.size() > MAX_CANDIDATES) {
            throw new IllegalArgumentException("station survey has too many candidates");
        }
        if (selectedIndex < -1 || selectedIndex >= candidates.size()) {
            throw new IllegalArgumentException("invalid station survey selected index");
        }
        if (selectedIndex >= 0 && !candidates.get(selectedIndex).feasible()) {
            throw new IllegalArgumentException("selected station candidate is not feasible");
        }
        if (plannerVersion <= 0 || createdTick < 0) {
            throw new IllegalArgumentException("invalid station survey metadata");
        }
        message = message == null ? "" : message;
        if (message.length() > 512) {
            throw new IllegalArgumentException("station survey message is too long");
        }
    }

    public RailwayStationCandidate selected() {
        return selectedIndex < 0 ? null : candidates.get(selectedIndex);
    }

    public RailwayStationSurvey withBuilt(UUID stationId, long tick, String nextMessage) {
        return new RailwayStationSurvey(id, settlementId, waypointId, segmentId, dimension, origin,
                radius, candidates, selectedIndex, plannerVersion, createdTick,
                RailwayStationSurveyStatus.BUILT, stationId, nextMessage);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("settlement", settlementId);
        tag.putUUID("waypoint", waypointId);
        tag.putUUID("segment", segmentId);
        RailwayTags.putDimension(tag, "dimension", dimension);
        tag.putLong("origin", origin.asLong());
        tag.putInt("radius", radius);
        ListTag list = new ListTag();
        for (RailwayStationCandidate candidate : candidates) {
            CompoundTag c = new CompoundTag();
            c.putLong("station", candidate.stationPosition().asLong());
            c.putLong("track", candidate.trackPosition().asLong());
            c.putLong("port", candidate.portPosition().asLong());
            c.putInt("score", candidate.score());
            c.putBoolean("feasible", candidate.feasible());
            c.putString("reason", candidate.reason());
            c.putInt("terrainY", candidate.terrainY());
            c.putInt("distance", candidate.distance());
            list.add(c);
        }
        tag.put("candidates", list);
        tag.putInt("selectedIndex", selectedIndex);
        tag.putInt("plannerVersion", plannerVersion);
        tag.putLong("createdTick", createdTick);
        tag.putString("status", status.name());
        RailwayTags.putUuid(tag, "stationAssociation", stationAssociationId);
        tag.putString("message", message);
        return tag;
    }

    public static RailwayStationSurvey fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) {
            throw new SettlementDataException("station survey tag is missing");
        }
        try {
            List<RailwayStationCandidate> candidates = new ArrayList<>();
            if (tag.contains("candidates", Tag.TAG_LIST)) {
                ListTag list = tag.getList("candidates", Tag.TAG_COMPOUND);
                for (int index = 0; index < list.size(); index++) {
                    CompoundTag c = list.getCompound(index);
                    candidates.add(new RailwayStationCandidate(
                            BlockPos.of(c.getLong("station")),
                            BlockPos.of(c.getLong("track")),
                            BlockPos.of(c.getLong("port")),
                            c.getInt("score"), c.getBoolean("feasible"), c.getString("reason"),
                            c.getInt("terrainY"), c.getInt("distance")));
                }
            }
            return new RailwayStationSurvey(
                    tag.getUUID("id"), tag.getUUID("settlement"), tag.getUUID("waypoint"),
                    tag.getUUID("segment"), RailwayTags.getDimension(tag, "dimension"),
                    BlockPos.of(tag.getLong("origin")), tag.getInt("radius"), candidates,
                    tag.getInt("selectedIndex"), tag.getInt("plannerVersion"),
                    tag.getLong("createdTick"),
                    RailwayStationSurveyStatus.parse(tag.getString("status")),
                    RailwayTags.getUuid(tag, "stationAssociation"), tag.getString("message"));
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed station survey: " + e.getMessage(), e);
        }
    }
}

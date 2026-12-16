// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
 * Persistent audit record of one terrain-aware route decision.
 *
 * <p>All evaluated candidates are retained with their feasibility and cost. The selected candidate
 * is a stable id; a funded decision is never silently replaced. Replanning creates a new record and
 * marks the old one superseded.</p>
 */
public record RailwayRouteDecision(
        UUID id,
        UUID originWaypointId,
        UUID destinationWaypointId,
        ResourceKey<Level> dimension,
        BlockPos origin,
        BlockPos destination,
        List<RailwayRouteCandidate> candidates,
        String selectedCandidateId,
        Map<ItemResource, Long> selectedCost,
        int plannerVersion,
        long createdTick,
        RailwayRouteStatus status,
        String message) {

    public static final int MAX_CANDIDATES = 16;

    public RailwayRouteDecision {
        if (id == null || originWaypointId == null || destinationWaypointId == null) {
            throw new IllegalArgumentException("route decision identities are required");
        }
        if (dimension == null || origin == null || destination == null) {
            throw new IllegalArgumentException("route decision dimension and endpoints are required");
        }
        candidates = candidates == null ? List.of() : List.copyOf(candidates);
        if (candidates.size() > MAX_CANDIDATES) {
            throw new IllegalArgumentException("route decision has too many candidates");
        }
        selectedCandidateId = selectedCandidateId == null ? "" : selectedCandidateId;
        selectedCost = copyCost(selectedCost);
        if (plannerVersion <= 0) {
            throw new IllegalArgumentException("planner version must be positive");
        }
        if (createdTick < 0) {
            throw new IllegalArgumentException("route decision tick must not be negative");
        }
        if (status == null) {
            throw new IllegalArgumentException("route decision status is required");
        }
        message = message == null ? "" : message;
        if (message.length() > 512) {
            throw new IllegalArgumentException("route decision message is too long");
        }
    }

    private static Map<ItemResource, Long> copyCost(Map<ItemResource, Long> source) {
        Map<ItemResource, Long> copy = new LinkedHashMap<>();
        if (source != null) {
            for (Map.Entry<ItemResource, Long> entry : source.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null || entry.getValue() <= 0L) {
                    throw new IllegalArgumentException("invalid route decision cost");
                }
                copy.put(entry.getKey(), entry.getValue());
            }
        }
        return Map.copyOf(copy);
    }

    public Optional<RailwayRouteCandidate> selected() {
        return candidates.stream().filter(candidate -> candidate.id().equals(selectedCandidateId))
                .findFirst();
    }

    public List<RailwayRouteCandidate> feasibleCandidates() {
        return candidates.stream().filter(RailwayRouteCandidate::feasible).toList();
    }

    public boolean isBuildable() {
        return status == RailwayRouteStatus.APPROVED || status == RailwayRouteStatus.FUNDED;
    }

    public RailwayRouteDecision withStatus(RailwayRouteStatus next, String nextMessage) {
        return new RailwayRouteDecision(id, originWaypointId, destinationWaypointId, dimension, origin,
                destination, candidates, selectedCandidateId, selectedCost, plannerVersion, createdTick,
                next, nextMessage);
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.putUUID("id", id);
        tag.putUUID("originWaypoint", originWaypointId);
        tag.putUUID("destinationWaypoint", destinationWaypointId);
        RailwayTags.putDimension(tag, "dimension", dimension);
        tag.putLong("origin", origin.asLong());
        tag.putLong("destination", destination.asLong());
        ListTag candidateList = new ListTag();
        for (RailwayRouteCandidate candidate : candidates) {
            candidateList.add(candidate.toTag());
        }
        tag.put("candidates", candidateList);
        tag.putString("selected", selectedCandidateId);
        RailwayTags.putCost(tag, "selectedCost", selectedCost);
        tag.putInt("plannerVersion", plannerVersion);
        tag.putLong("createdTick", createdTick);
        tag.putString("status", status.name());
        tag.putString("message", message);
        return tag;
    }

    public static RailwayRouteDecision fromTag(CompoundTag tag) throws SettlementDataException {
        if (tag == null) {
            throw new SettlementDataException("route decision tag is missing");
        }
        try {
            List<RailwayRouteCandidate> candidates = new ArrayList<>();
            if (tag.contains("candidates", Tag.TAG_LIST)) {
                ListTag list = tag.getList("candidates", Tag.TAG_COMPOUND);
                for (int index = 0; index < list.size(); index++) {
                    candidates.add(RailwayRouteCandidate.fromTag(list.getCompound(index)));
                }
            }
            return new RailwayRouteDecision(
                    tag.getUUID("id"),
                    tag.getUUID("originWaypoint"),
                    tag.getUUID("destinationWaypoint"),
                    RailwayTags.getDimension(tag, "dimension"),
                    BlockPos.of(tag.getLong("origin")),
                    BlockPos.of(tag.getLong("destination")),
                    candidates,
                    tag.getString("selected"),
                    RailwayTags.getCost(tag, "selectedCost"),
                    tag.getInt("plannerVersion"),
                    tag.getLong("createdTick"),
                    RailwayRouteStatus.parse(tag.getString("status")),
                    tag.getString("message"));
        } catch (SettlementDataException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new SettlementDataException("malformed route decision: " + e.getMessage(), e);
        }
    }

    @Override
    public String toString() {
        return "RouteDecision[" + id + " " + originWaypointId + " -> " + destinationWaypointId
                + " selected=" + selectedCandidateId + " candidates=" + candidates.size()
                + " status=" + status + "]";
    }
}

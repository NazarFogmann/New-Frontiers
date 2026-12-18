// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;

/**
 * Station visit recorder.
 *
 * <p>Distinguishes a genuine arrival from mere proximity, tolerates repeated event delivery, records
 * dwell and departure, and detects a second visit to the same station within one journey so the
 * P-terminal one-visit rule can be enforced from recorded events instead of observation.</p>
 *
 * <p>A visit is keyed by {@code (trainId, stationId)}: one physical stop is one visit, even if the
 * train's assignment journey changes while it stands there. Arriving again for an open key returns
 * the existing visit and records nothing new. Arriving after that visit was closed is a genuine
 * re-entry and is counted separately.</p>
 *
 * <p>Visits are serialised as plain NBT records so the recorder survives a server restart. The
 * departure position and the next real graph node are captured from Create at departure time, which
 * ties the recorded departure to the edge the train actually used.</p>
 */
public final class RailwayStationVisitRecorder {
    /** Visit lifecycle. */
    public enum State {
        ARRIVED,
        DEPARTED
    }

    /** One station visit. Position fields are null while unavailable. */
    public record Visit(UUID trainId, UUID stationId, UUID journeyId, long arrivalTick,
            long departureTick, State state, BlockPos departurePosition, BlockPos nextEdgeFrom,
            BlockPos nextEdgeTo) {
        public Visit {
            Objects.requireNonNull(trainId, "trainId");
            Objects.requireNonNull(stationId, "stationId");
            Objects.requireNonNull(state, "state");
            if (arrivalTick < 0 || departureTick < 0) {
                throw new IllegalArgumentException("ticks must not be negative");
            }
            if (state == State.DEPARTED && departureTick < arrivalTick) {
                throw new IllegalArgumentException("departure must not precede arrival");
            }
        }

        public Visit(UUID trainId, UUID stationId, UUID journeyId, long arrivalTick,
                long departureTick, State state) {
            this(trainId, stationId, journeyId, arrivalTick, departureTick, state, null, null, null);
        }

        public boolean open() {
            return state == State.ARRIVED;
        }

        public long dwellTicks() {
            return state == State.DEPARTED ? departureTick - arrivalTick : 0;
        }

        public Visit departed(long tick) {
            return departed(tick, null, null, null);
        }

        public Visit departed(long tick, BlockPos position, BlockPos edgeFrom, BlockPos edgeTo) {
            return new Visit(trainId, stationId, journeyId, arrivalTick,
                    Math.max(tick, arrivalTick), State.DEPARTED, position, edgeFrom, edgeTo);
        }

        public CompoundTag toTag() {
            CompoundTag tag = new CompoundTag();
            tag.putUUID("trainId", trainId);
            tag.putUUID("stationId", stationId);
            if (journeyId != null) {
                tag.putUUID("journeyId", journeyId);
            }
            tag.putLong("arrivalTick", arrivalTick);
            tag.putLong("departureTick", departureTick);
            tag.putString("state", state.name());
            if (departurePosition != null) {
                tag.putLong("departurePosition", departurePosition.asLong());
            }
            if (nextEdgeFrom != null) {
                tag.putLong("nextEdgeFrom", nextEdgeFrom.asLong());
            }
            if (nextEdgeTo != null) {
                tag.putLong("nextEdgeTo", nextEdgeTo.asLong());
            }
            return tag;
        }

        public static Visit fromTag(CompoundTag tag) {
            if (tag == null || !tag.hasUUID("trainId") || !tag.hasUUID("stationId")) {
                throw new IllegalArgumentException("visit tag is missing train or station id");
            }
            UUID journey = tag.hasUUID("journeyId") ? tag.getUUID("journeyId") : null;
            State state = State.valueOf(tag.getString("state"));
            BlockPos departure = tag.contains("departurePosition")
                    ? BlockPos.of(tag.getLong("departurePosition")) : null;
            BlockPos edgeFrom = tag.contains("nextEdgeFrom")
                    ? BlockPos.of(tag.getLong("nextEdgeFrom")) : null;
            BlockPos edgeTo = tag.contains("nextEdgeTo")
                    ? BlockPos.of(tag.getLong("nextEdgeTo")) : null;
            return new Visit(tag.getUUID("trainId"), tag.getUUID("stationId"), journey,
                    tag.getLong("arrivalTick"), tag.getLong("departureTick"), state, departure,
                    edgeFrom, edgeTo);
        }
    }

    private final Map<String, Visit> open = new LinkedHashMap<>();
    private final List<Visit> closed = new ArrayList<>();

    private static String key(UUID trainId, UUID stationId) {
        return trainId + "|" + stationId;
    }

    /**
     * Records an arrival. A physical stop is one visit regardless of which assignment journey is
     * current, so an arrival while a visit is already open returns it unchanged.
     */
    public Visit arrive(UUID trainId, UUID stationId, UUID journeyId, long tick) {
        String key = key(trainId, stationId);
        Visit existing = open.get(key);
        if (existing != null) {
            return existing;
        }
        Visit visit = new Visit(trainId, stationId, journeyId, tick, 0L, State.ARRIVED);
        open.put(key, visit);
        return visit;
    }

    /** Closes the open visit, if any. Returns empty when there is nothing to depart from. */
    public Optional<Visit> depart(UUID trainId, UUID stationId, long tick) {
        return depart(trainId, stationId, tick, null, null, null);
    }

    /**
     * Closes the open visit and records where the train actually was when the departure was observed,
     * together with the directed Create graph edge its leading point was traversing.
     */
    public Optional<Visit> depart(UUID trainId, UUID stationId, long tick, BlockPos position,
            BlockPos edgeFrom, BlockPos edgeTo) {
        String prefix = trainId + "|" + stationId;
        Visit last = null;
        for (Map.Entry<String, Visit> entry : List.copyOf(open.entrySet())) {
            if (!entry.getKey().equals(prefix)) {
                continue;
            }
            Visit departed = entry.getValue().departed(tick, position, edgeFrom, edgeTo);
            open.remove(entry.getKey());
            closed.add(departed);
            last = departed;
        }
        return Optional.ofNullable(last);
    }

    /** Restores a persisted visit without emitting a new event. */
    public void restore(Visit visit) {
        Objects.requireNonNull(visit, "visit");
        if (visit.open()) {
            open.putIfAbsent(key(visit.trainId(), visit.stationId()), visit);
        } else {
            closed.add(visit);
        }
    }

    /** Number of recorded arrivals for a station within one journey. */
    public int arrivals(UUID stationId, UUID journeyId) {
        int count = 0;
        for (Visit visit : all()) {
            if (visit.stationId().equals(stationId)
                    && Objects.equals(visit.journeyId(), journeyId)) {
                count++;
            }
        }
        return count;
    }

    /** True when the same station was visited more than once within one journey. */
    public boolean hasReentered(UUID stationId, UUID journeyId) {
        return arrivals(stationId, journeyId) > 1;
    }

    /** Visits for a journey, arrival order. */
    public List<Visit> visits(UUID journeyId) {
        List<Visit> result = new ArrayList<>();
        for (Visit visit : all()) {
            if (Objects.equals(visit.journeyId(), journeyId)) {
                result.add(visit);
            }
        }
        return List.copyOf(result);
    }

    /** Open visits, in arrival order. */
    public List<Visit> openVisits() {
        return List.copyOf(open.values());
    }

    /** All recorded visits: open ones first, then closed ones. */
    public List<Visit> all() {
        List<Visit> result = new ArrayList<>(open.values());
        result.addAll(closed);
        return List.copyOf(result);
    }

    /** Drops the open visit for a train that was released or removed, without inventing departure. */
    public void forget(UUID trainId) {
        open.entrySet().removeIf(entry -> entry.getValue().trainId().equals(trainId));
    }

    /** Removes visits for stations that no longer have a persisted railway association. */
    public int retainStations(java.util.Set<UUID> stationIds) {
        int removed = 0;
        var iterator = open.entrySet().iterator();
        while (iterator.hasNext()) {
            if (!stationIds.contains(iterator.next().getValue().stationId())) {
                iterator.remove();
                removed++;
            }
        }
        int before = closed.size();
        closed.removeIf(visit -> !stationIds.contains(visit.stationId()));
        return removed + (before - closed.size());
    }

    /** Bounds total in-memory history, evicting oldest closed visits while keeping open visits. */
    public int trimClosed(int maxVisits) {
        int removed = 0;
        int limit = Math.max(0, maxVisits);
        while (open.size() + closed.size() > limit && !closed.isEmpty()) {
            closed.removeFirst();
            removed++;
        }
        return removed;
    }

    public void clear() {
        open.clear();
        closed.clear();
    }
}

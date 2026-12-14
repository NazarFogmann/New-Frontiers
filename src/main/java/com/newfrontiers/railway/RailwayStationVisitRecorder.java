package com.newfrontiers.railway;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Station visit recorder.
 *
 * <p>Distinguishes a genuine arrival from mere proximity, tolerates repeated event delivery, records
 * dwell and departure, and detects a second visit to the same station within one journey so the
 * P-terminal one-visit rule can be enforced from recorded events instead of observation.</p>
 *
 * <p>A visit is keyed by {@code (trainId, stationId, journeyId)}. Arriving again for an open key
 * returns the existing visit and records nothing new. Arriving after that visit was closed is a
 * genuine re-entry and is counted separately.</p>
 *
 * <p>Persistence: this increment is in-memory only. The next step is to store the closed visit list
 * in {@code NewFrontiersWorldData} as an additive tag so the recorder survives a restart.</p>
 */
public final class RailwayStationVisitRecorder {
    /** Visit lifecycle. */
    public enum State {
        ARRIVED,
        DEPARTED
    }

    /** One station visit. */
    public record Visit(UUID trainId, UUID stationId, UUID journeyId, long arrivalTick,
            long departureTick, State state) {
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

        public boolean open() {
            return state == State.ARRIVED;
        }

        public long dwellTicks() {
            return state == State.DEPARTED ? departureTick - arrivalTick : 0;
        }

        public Visit departed(long tick) {
            return new Visit(trainId, stationId, journeyId, arrivalTick,
                    Math.max(tick, arrivalTick), State.DEPARTED);
        }
    }

    private final Map<String, Visit> open = new LinkedHashMap<>();
    private final List<Visit> closed = new ArrayList<>();

    private static String key(UUID trainId, UUID stationId, UUID journeyId) {
        return trainId + "|" + stationId + "|" + journeyId;
    }

    /**
     * Records an arrival. Idempotent while the visit is open: a repeated event returns the existing
     * visit unchanged.
     */
    public Visit arrive(UUID trainId, UUID stationId, UUID journeyId, long tick) {
        String key = key(trainId, stationId, journeyId);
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
        String prefix = trainId + "|" + stationId + "|";
        for (Map.Entry<String, Visit> entry : List.copyOf(open.entrySet())) {
            if (!entry.getKey().startsWith(prefix)) {
                continue;
            }
            Visit departed = entry.getValue().departed(tick);
            open.remove(entry.getKey());
            closed.add(departed);
            return Optional.of(departed);
        }
        return Optional.empty();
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
}

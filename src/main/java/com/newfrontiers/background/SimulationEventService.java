// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.background;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.settlement.SettlementDataException;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Bounded, persistent simulation event queue.
 *
 * <p>Events are coalesced by {@code (kind, settlementId)} while pending, processed exactly once by
 * their id, retried up to {@link #MAX_ATTEMPTS} on handler failure and then parked as
 * {@code FAILED}. Processed history is bounded so the queue cannot grow without limit. Pending
 * events survive restart because they live in the world data.</p>
 */
public final class SimulationEventService {
    public static final int MAX_EVENTS = 1024;
    public static final int MAX_PROCESSED = 256;
    public static final int MAX_ATTEMPTS = 3;

    private final NewFrontiersWorldData data;

    public SimulationEventService(NewFrontiersWorldData data) {
        this.data = Objects.requireNonNull(data, "data");
    }

    /** Adds an event, coalescing with a pending event of the same kind and settlement. */
    public Optional<SimulationEvent> enqueue(String kind, UUID settlementId, String reference,
            long gameTime, boolean coalesce) throws SettlementDataException {
        String cleanKind = kind == null ? "" : kind.trim();
        if (cleanKind.isEmpty()) {
            throw new SettlementDataException("simulation event kind is required");
        }
        if (coalesce) {
            for (SimulationEvent existing : data.simulationEvents()) {
                if (existing.status() == SimulationEvent.EventStatus.PENDING
                        && existing.kind().equals(cleanKind)
                        && Objects.equals(existing.settlementId(), settlementId)) {
                    SimulationEvent updated = new SimulationEvent(existing.id(), existing.kind(),
                            existing.settlementId(), reference == null ? existing.reference() : reference,
                            existing.createdGameTime(), Math.max(gameTime, existing.updatedGameTime()),
                            SimulationEvent.EventStatus.PENDING, existing.attempts(), existing.message());
                    data.putSimulationEvent(updated);
                    return Optional.of(updated);
                }
            }
        }
        trim();
        if (data.simulationEvents().size() >= MAX_EVENTS) {
            // Never drop pending work silently; the caller sees that the event was not queued.
            return Optional.empty();
        }
        SimulationEvent event = new SimulationEvent(UUID.randomUUID(), cleanKind, settlementId,
                reference == null ? "" : reference, gameTime, gameTime,
                SimulationEvent.EventStatus.PENDING, 0, "");
        data.putSimulationEvent(event);
        return Optional.of(event);
    }

    private void trim() throws SettlementDataException {
        List<SimulationEvent> events = data.simulationEvents();
        long processed = events.stream()
                .filter(event -> event.status() != SimulationEvent.EventStatus.PENDING).count();
        while (processed > MAX_PROCESSED) {
            SimulationEvent oldest = events.stream()
                    .filter(event -> event.status() != SimulationEvent.EventStatus.PENDING)
                    .min(Comparator.comparingLong(SimulationEvent::updatedGameTime)
                            .thenComparing(event -> event.id().toString()))
                    .orElse(null);
            if (oldest == null) {
                break;
            }
            data.removeSimulationEvent(oldest.id());
            events = data.simulationEvents();
            processed--;
        }
    }

    public List<SimulationEvent> pending() {
        return data.simulationEvents().stream()
                .filter(event -> event.status() == SimulationEvent.EventStatus.PENDING)
                .sorted(Comparator.comparingLong(SimulationEvent::createdGameTime)
                        .thenComparing(event -> event.id().toString()))
                .toList();
    }

    public int pendingCount() {
        return (int) data.simulationEvents().stream()
                .filter(event -> event.status() == SimulationEvent.EventStatus.PENDING).count();
    }

    public int failedCount() {
        return (int) data.simulationEvents().stream()
                .filter(event -> event.status() == SimulationEvent.EventStatus.FAILED).count();
    }

    public int processedCount() {
        return (int) data.simulationEvents().stream()
                .filter(event -> event.status() == SimulationEvent.EventStatus.PROCESSED).count();
    }

    /** Processes up to {@code max} pending events. Returns the number of events completed. */
    public int processPending(long gameTime, int max, Handler handler)
            throws SettlementDataException {
        int completed = 0;
        int visited = 0;
        for (SimulationEvent event : pending()) {
            if (completed >= max) {
                break;
            }
            visited++;
            try {
                handler.handle(event);
                data.putSimulationEvent(event.processed(gameTime, "processed"));
                completed++;
            } catch (Exception e) {
                String note = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                data.putSimulationEvent(event.failedAttempt(gameTime, note, MAX_ATTEMPTS));
            }
        }
        if (visited == 0) {
            return 0;
        }
        trim();
        return completed;
    }

    @FunctionalInterface
    public interface Handler {
        void handle(SimulationEvent event) throws Exception;
    }
}

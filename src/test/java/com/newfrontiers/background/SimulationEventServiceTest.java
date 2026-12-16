// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.background;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SimulationEventServiceTest {
    private final NewFrontiersWorldData data = NewFrontiersWorldData.empty();
    private final SimulationEventService events = new SimulationEventService(data);

    @Test
    void pendingEventsCoalesceByKindAndSettlement() throws Exception {
        UUID settlement = UUID.randomUUID();
        var first = events.enqueue("production.applied", settlement, "a", 10L, true).orElseThrow();
        var second = events.enqueue("production.applied", settlement, "b", 20L, true).orElseThrow();
        assertEquals(first.id(), second.id());
        assertEquals(1, events.pendingCount());
        assertTrue(events.enqueue("production.insufficient", settlement, "c", 20L, true).isPresent());
        assertEquals(2, events.pendingCount());
    }

    @Test
    void processedEventsAreNotAppliedTwiceAndRetriesAreBounded() throws Exception {
        UUID settlement = UUID.randomUUID();
        var event = events.enqueue("production.applied", settlement, "a", 0L, false).orElseThrow();
        int completed = events.processPending(1L, 10, e -> {
            if (e.id().equals(event.id())) {
                // handled
            }
        });
        assertEquals(1, completed);
        assertEquals(0, events.pendingCount());
        assertEquals(1, events.processedCount());
        // processing again does nothing
        assertEquals(0, events.processPending(2L, 10, e -> {
        }));

        var failing = events.enqueue("unknown.kind", settlement, "bad", 3L, false).orElseThrow();
        for (int attempt = 1; attempt <= SimulationEventService.MAX_ATTEMPTS; attempt++) {
            events.processPending(3L + attempt, 10, e -> {
                if (e.id().equals(failing.id())) {
                    throw new IllegalStateException("cannot handle");
                }
            });
        }
        assertEquals(SimulationEvent.EventStatus.FAILED,
                data.simulationEvent(failing.id()).orElseThrow().status());
        assertEquals(SimulationEventService.MAX_ATTEMPTS,
                data.simulationEvent(failing.id()).orElseThrow().attempts());
        assertEquals(0, events.pendingCount());
        assertEquals(1, events.failedCount());
    }

    @Test
    void oneFailingEventDoesNotBlockTheNextOne() throws Exception {
        UUID settlement = UUID.randomUUID();
        var bad = events.enqueue("caravan.arrived", settlement, "a", 0L, false).orElseThrow();
        var good = events.enqueue("caravan.arrived", settlement, "b", 1L, false).orElseThrow();
        int completed = events.processPending(2L, 10, e -> {
            if (e.id().equals(bad.id())) {
                throw new IllegalStateException("first fails");
            }
        });
        assertEquals(1, completed);
        assertEquals(SimulationEvent.EventStatus.PENDING,
                data.simulationEvent(bad.id()).orElseThrow().status());
        assertEquals(SimulationEvent.EventStatus.PROCESSED,
                data.simulationEvent(good.id()).orElseThrow().status());
    }

    @Test
    void eventSerialisationRoundTripPreservesState() throws Exception {
        UUID settlement = UUID.randomUUID();
        var event = events.enqueue("mode.changed", settlement, "ACTIVE", 5L, false).orElseThrow();
        SimulationEvent restored = SimulationEvent.fromTag(event.toTag());
        assertEquals(event.id(), restored.id());
        assertEquals(event.kind(), restored.kind());
        assertEquals(event.settlementId(), restored.settlementId());
        assertEquals(SimulationEvent.EventStatus.PENDING, restored.status());
        assertFalse(restored.reference().isEmpty());
    }
}

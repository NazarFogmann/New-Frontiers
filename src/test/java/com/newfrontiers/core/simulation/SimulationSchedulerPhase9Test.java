// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.simulation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class SimulationSchedulerPhase9Test {
    private static final long ONE_SECOND = 1_000_000_000L;

    @Test
    void maxTasksPerTickCapsExecutionAndLeavesDeferredWork() {
        SimulationScheduler scheduler = new SimulationScheduler(64, 3, () -> 0L);
        List<String> order = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            int index = i;
            scheduler.schedule(0, 0, "key-" + index, "background", () -> order.add("task-" + index));
        }
        SimulationScheduler.TickResult first = scheduler.tick(0, ONE_SECOND);
        assertEquals(3, first.executed());
        assertEquals(2, scheduler.pendingCount());
        assertEquals(2, scheduler.metrics().lastDeferred());

        SimulationScheduler.TickResult second = scheduler.tick(1, ONE_SECOND);
        assertEquals(2, second.executed());
        assertEquals(List.of("task-0", "task-1", "task-2", "task-3", "task-4"), order);
    }

    @Test
    void priorityOrderIsPreservedWithinTheCap() {
        SimulationScheduler scheduler = new SimulationScheduler(64, 2, () -> 0L);
        List<String> order = new ArrayList<>();
        scheduler.schedule(0, 5, () -> order.add("low"));
        scheduler.schedule(0, 1, () -> order.add("high"));
        scheduler.schedule(0, 3, () -> order.add("medium"));
        scheduler.tick(0, ONE_SECOND);
        assertEquals(List.of("high", "medium"), order);
        scheduler.tick(1, ONE_SECOND);
        assertEquals(List.of("high", "medium", "low"), order);
    }

    @Test
    void failureIsIsolatedAndCountedByCategory() {
        SimulationScheduler scheduler = new SimulationScheduler(64, 8, () -> 0L);
        scheduler.schedule(0, 0, "signal", "signal", () -> {
            throw new IllegalStateException("expected");
        });
        scheduler.schedule(0, 1, "background", "background", () -> {
        });
        SimulationScheduler.TickResult result = scheduler.tick(0, ONE_SECOND);
        assertEquals(1, result.executed());
        assertEquals(1, result.failed());
        SimulationScheduler.Metrics metrics = scheduler.metrics();
        assertEquals(1L, metrics.totalFailed());
        assertEquals(1L, metrics.categories().get("signal")[1]);
        assertEquals(1L, metrics.categories().get("background")[0]);
        assertEquals(1L, metrics.passes());
    }

    @Test
    void metricsTrackMaxPerTickAndWorstWait() {
        AtomicLong clock = new AtomicLong();
        SimulationScheduler scheduler = new SimulationScheduler(64, 4, clock::get);
        for (int i = 0; i < 3; i++) {
            scheduler.schedule(0, 0, "key-" + System.nanoTime(), "background", () -> {
            });
        }
        scheduler.tick(10, ONE_SECOND);
        SimulationScheduler.Metrics metrics = scheduler.metrics();
        assertEquals(3, metrics.maxExecutedPerTick());
        assertEquals(10L, metrics.longestWaitTicks());
        assertEquals(0, metrics.queueDepth());
        scheduler.resetMetrics();
        assertEquals(0L, scheduler.metrics().totalExecuted());
    }

    @Test
    void zeroMaxTasksExecutesNothing() {
        SimulationScheduler scheduler = new SimulationScheduler(16, 0, () -> 0L);
        AtomicLong runs = new AtomicLong();
        scheduler.schedule(0, 0, "key", "background", runs::incrementAndGet);
        assertEquals(0, scheduler.tick(0, ONE_SECOND).totalProcessed());
        assertEquals(0L, runs.get());
        assertTrue(scheduler.metrics().lastDeferred() == 1);
    }
}


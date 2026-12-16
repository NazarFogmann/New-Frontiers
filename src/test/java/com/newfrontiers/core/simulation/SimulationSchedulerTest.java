// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.simulation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class SimulationSchedulerTest {
    private static final long ONE_SECOND = 1_000_000_000L;

    @Test
    void runsTaskWhenDue() {
        SimulationScheduler scheduler = new SimulationScheduler(16, () -> 0L);
        List<String> executed = new ArrayList<>();
        scheduler.schedule(5, 0, () -> executed.add("task"));

        assertEquals(0, scheduler.tick(4, ONE_SECOND).executed());
        assertTrue(executed.isEmpty());

        assertEquals(1, scheduler.tick(5, ONE_SECOND).executed());
        assertEquals(List.of("task"), executed);
        assertEquals(0, scheduler.pendingCount());
    }

    @Test
    void futureTaskDoesNotRunEarly() {
        SimulationScheduler scheduler = new SimulationScheduler(16, () -> 0L);
        AtomicLong runs = new AtomicLong();
        scheduler.schedule(100, 0, runs::incrementAndGet);

        scheduler.tick(99, ONE_SECOND);
        assertEquals(0, runs.get());

        scheduler.tick(100, ONE_SECOND);
        assertEquals(1, runs.get());
    }

    @Test
    void orderingIsDueThenPriorityThenSequence() {
        SimulationScheduler scheduler = new SimulationScheduler(16, () -> 0L);
        List<String> order = new ArrayList<>();

        scheduler.schedule(10, 1, () -> order.add("b"));
        scheduler.schedule(5, 5, () -> order.add("a"));
        scheduler.schedule(10, 0, () -> order.add("c"));
        scheduler.schedule(10, 0, () -> order.add("d"));

        scheduler.tick(10, ONE_SECOND);
        assertEquals(List.of("a", "c", "d", "b"), order);
    }

    @Test
    void executionBudgetIsRespected() {
        AtomicLong time = new AtomicLong();
        SimulationScheduler.NanoClock advancingClock = () -> {
            long now = time.get();
            time.addAndGet(20_000_000L);
            return now;
        };
        SimulationScheduler scheduler = new SimulationScheduler(16, advancingClock);
        AtomicLong runs = new AtomicLong();
        for (int i = 0; i < 3; i++) {
            scheduler.schedule(0, 0, runs::incrementAndGet);
        }

        SimulationScheduler.TickResult result = scheduler.tick(0, 15_000_000L);
        assertEquals(1, result.executed());
        assertEquals(1, runs.get());
        assertEquals(2, scheduler.pendingCount());
    }

    @Test
    void zeroBudgetExecutesNothing() {
        SimulationScheduler scheduler = new SimulationScheduler(16, () -> 0L);
        AtomicLong runs = new AtomicLong();
        scheduler.schedule(0, 0, runs::incrementAndGet);

        assertTrue(scheduler.tick(0, 0L).totalProcessed() == 0);
        assertEquals(0, runs.get());
        assertEquals(1, scheduler.pendingCount());
    }

    @Test
    void cancelledTaskDoesNotExecute() {
        SimulationScheduler scheduler = new SimulationScheduler(16, () -> 0L);
        AtomicLong runs = new AtomicLong();
        SimulationScheduler.ScheduledTask task = scheduler.schedule(0, 0, runs::incrementAndGet);

        assertTrue(scheduler.cancel(task));
        assertTrue(task.isCancelled());
        SimulationScheduler.TickResult result = scheduler.tick(0, ONE_SECOND);

        assertEquals(0, runs.get());
        assertEquals(0, result.executed());
        assertEquals(1, result.cancelled());
        assertFalse(scheduler.cancel(task));
    }

    @Test
    void failingTaskIsDiscardedAndDoesNotStopTheQueue() {
        SimulationScheduler scheduler = new SimulationScheduler(16, () -> 0L);
        List<String> order = new ArrayList<>();
        scheduler.schedule(0, 0, () -> {
            throw new IllegalStateException("expected test failure");
        });
        scheduler.schedule(0, 1, () -> order.add("after-failure"));

        SimulationScheduler.TickResult result = scheduler.tick(0, ONE_SECOND);
        assertEquals(1, result.failed());
        assertEquals(1, result.executed());
        assertEquals(List.of("after-failure"), order);
        assertEquals(0, scheduler.pendingCount());
    }

    @Test
    void uniqueKeyReplacesPendingTask() {
        SimulationScheduler scheduler = new SimulationScheduler(16, () -> 0L);
        List<String> order = new ArrayList<>();
        SimulationScheduler.ScheduledTask first =
                scheduler.scheduleUnique(0, 0, "settlement-update", () -> order.add("old"));
        scheduler.scheduleUnique(0, 0, "settlement-update", () -> order.add("new"));

        SimulationScheduler.TickResult result = scheduler.tick(0, ONE_SECOND);
        assertEquals(List.of("new"), order);
        assertTrue(first.isCancelled());
        assertEquals(1, result.executed());
        assertEquals(0, result.cancelled());
    }

    @Test
    void boundedQueueRejectsOverflow() {
        SimulationScheduler scheduler = new SimulationScheduler(2, () -> 0L);
        scheduler.schedule(1, 0, () -> {
        });
        scheduler.schedule(1, 0, () -> {
        });

        assertThrows(RejectedExecutionException.class, () -> scheduler.schedule(1, 0, () -> {
        }));
        assertEquals(2, scheduler.pendingCount());
    }

    @Test
    void uniqueReplacementWorksWhenQueueIsFull() {
        SimulationScheduler scheduler = new SimulationScheduler(2, () -> 0L);
        scheduler.schedule(1, 0, "a", () -> {
        });
        scheduler.schedule(1, 0, "b", () -> {
        });

        scheduler.scheduleUnique(1, 0, "a", () -> {
        });
        assertEquals(2, scheduler.pendingCount());
    }

    @Test
    void clearRemovesTasksAndPreventsCatchUp() {
        SimulationScheduler scheduler = new SimulationScheduler(16, () -> 0L);
        AtomicLong runs = new AtomicLong();
        scheduler.schedule(10, 0, runs::incrementAndGet);
        scheduler.clear();

        assertEquals(0, scheduler.pendingCount());
        scheduler.tick(10_000, ONE_SECOND);
        assertEquals(0, runs.get());
    }

    @Test
    void nullTaskIsRejected() {
        SimulationScheduler scheduler = new SimulationScheduler(16, () -> 0L);
        assertThrows(NullPointerException.class, () -> scheduler.schedule(0, 0, null));
    }

    @Test
    void backwardsTickClampsWithoutReRunningTasks() {
        SimulationScheduler scheduler = new SimulationScheduler(16, () -> 0L);
        AtomicLong runs = new AtomicLong();
        scheduler.schedule(0, 0, runs::incrementAndGet);

        scheduler.tick(10, ONE_SECOND);
        scheduler.tick(5, ONE_SECOND);
        assertEquals(1, runs.get());
        assertEquals(10, scheduler.currentTick());
    }
}

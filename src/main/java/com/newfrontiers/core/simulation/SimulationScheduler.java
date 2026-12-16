// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.simulation;

import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.concurrent.RejectedExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Bounded server-side simulation scheduler.
 *
 * <p>Tasks have a session-relative due tick, a priority (lower runs first), a sequence number for
 * deterministic ordering and an optional category used for workload diagnostics. {@link #tick(long, long)}
 * executes due tasks until the per-tick nanosecond budget or the per-tick task cap is reached. A
 * positive budget always allows the first due task to run, matching the original Phase 1 contract.</p>
 *
 * <p>Runtime failures are logged, counted and never propagate out of the scheduler. A bounded queue
 * and optional string keys prevent unbounded work; {@link #scheduleUnique} replaces a pending task
 * with the same key. Metrics are plain counters and a running aggregate, so inspecting them is cheap.
 * No thread is created and no Minecraft world object is touched by this class.</p>
 *
 * <p>Ticks are supplied by the caller from the server session clock. Restarting the server creates a
 * fresh scheduler, so no task can produce offline catch-up; persistent simulation state lives in the
 * world data and is advanced only by server-running ticks.</p>
 */
public final class SimulationScheduler {
    public static final int DEFAULT_MAX_QUEUE_SIZE = 4096;
    public static final int DEFAULT_MAX_TASKS_PER_TICK = 1024;

    private static final Logger LOGGER = LoggerFactory.getLogger(SimulationScheduler.class);

    private final int maxQueueSize;
    private final int maxTasksPerTick;
    private final NanoClock nanoClock;
    private final PriorityQueue<ScheduledTask> queue = new PriorityQueue<>(ScheduledTask.ORDER);
    private final Map<String, ScheduledTask> keyedTasks = new HashMap<>();

    private long currentTick;
    private long nextSequence;

    // --- workload metrics (plain counters, no allocation per task except the category lookup) ---
    private long passes;
    private long totalExecuted;
    private long totalFailed;
    private long totalCancelled;
    private int lastExecuted;
    private int lastFailed;
    private int lastCancelled;
    private int lastDeferred;
    private int maxExecutedPerTick;
    private int maxQueueDepth;
    private long lastPassNanos;
    private long totalTaskNanos;
    private long worstTaskNanos;
    private long maxWaitTicks;
    private final Map<String, long[]> categoryExecutedFailed = new LinkedHashMap<>();

    public SimulationScheduler() {
        this(DEFAULT_MAX_QUEUE_SIZE, DEFAULT_MAX_TASKS_PER_TICK, System::nanoTime);
    }

    public SimulationScheduler(int maxQueueSize) {
        this(maxQueueSize, DEFAULT_MAX_TASKS_PER_TICK, System::nanoTime);
    }

    public SimulationScheduler(int maxQueueSize, NanoClock nanoClock) {
        this(maxQueueSize, DEFAULT_MAX_TASKS_PER_TICK, nanoClock);
    }

    public SimulationScheduler(int maxQueueSize, int maxTasksPerTick) {
        this(maxQueueSize, maxTasksPerTick, System::nanoTime);
    }

    public SimulationScheduler(int maxQueueSize, int maxTasksPerTick, NanoClock nanoClock) {
        if (maxQueueSize <= 0) {
            throw new IllegalArgumentException("maxQueueSize must be positive");
        }
        if (maxTasksPerTick < 0) {
            throw new IllegalArgumentException("maxTasksPerTick must not be negative");
        }
        this.maxQueueSize = maxQueueSize;
        this.maxTasksPerTick = maxTasksPerTick;
        this.nanoClock = Objects.requireNonNull(nanoClock, "nanoClock");
    }

    /** Schedules a one-shot task with no duplicate key. */
    public ScheduledTask schedule(long delayTicks, int priority, Runnable task) {
        return schedule(delayTicks, priority, null, "general", task);
    }

    /**
     * Schedules a one-shot task.
     *
     * @param key optional duplicate-control key; a pending task with the same key is replaced
     * @throws RejectedExecutionException if the bounded queue is full
     */
    public ScheduledTask schedule(long delayTicks, int priority, String key, Runnable task) {
        return schedule(delayTicks, priority, key, "general", task);
    }

    public ScheduledTask schedule(long delayTicks, int priority, String key, String category,
            Runnable task) {
        Objects.requireNonNull(task, "task");
        long delay = Math.max(0L, delayTicks);
        String tag = category == null || category.isBlank() ? "general" : category;

        ScheduledTask existing = key == null ? null : keyedTasks.get(key);
        boolean replacing = existing != null && !existing.cancelled;
        if (!replacing && queue.size() >= maxQueueSize) {
            throw new RejectedExecutionException("simulation task queue is full (" + maxQueueSize + ")");
        }
        if (replacing) {
            cancel(existing);
            // Remove the replaced task immediately so a full queue does not temporarily exceed its
            // bound and so replacement does not depend on a later tick to reclaim the slot.
            queue.remove(existing);
        }

        ScheduledTask scheduled = new ScheduledTask(
                currentTick + delay,
                priority,
                nextSequence++,
                key,
                tag,
                task);
        queue.add(scheduled);
        if (key != null) {
            keyedTasks.put(key, scheduled);
        }
        if (queue.size() > maxQueueDepth) {
            maxQueueDepth = queue.size();
        }
        return scheduled;
    }

    /**
     * Schedules a task, replacing any pending task with the same key.
     *
     * <p>This is the supported duplicate-control mechanism: a repeating producer can call this
     * method without growing the queue.</p>
     */
    public ScheduledTask scheduleUnique(long delayTicks, int priority, String key, Runnable task) {
        Objects.requireNonNull(key, "key");
        return schedule(delayTicks, priority, key, "general", task);
    }

    public ScheduledTask scheduleUnique(long delayTicks, int priority, String key, String category,
            Runnable task) {
        Objects.requireNonNull(key, "key");
        return schedule(delayTicks, priority, key, category, task);
    }

    /** Cancels a pending task. Already executed or already cancelled tasks return false. */
    public boolean cancel(ScheduledTask task) {
        if (task == null || task.cancelled || task.executed) {
            return false;
        }
        task.cancelled = true;
        if (task.key != null) {
            keyedTasks.remove(task.key, task);
        }
        return true;
    }

    /**
     * Runs due tasks within the budget.
     *
     * @param nowTick current session tick (monotonic; older values are clamped)
     * @param budgetNanos maximum execution time in nanoseconds; zero executes nothing
     */
    public TickResult tick(long nowTick, long budgetNanos) {
        if (budgetNanos < 0L) {
            throw new IllegalArgumentException("budgetNanos must not be negative");
        }
        if (nowTick < currentTick) {
            LOGGER.warn("Scheduler tick moved backwards ({} -> {}); clamping", currentTick, nowTick);
        } else {
            currentTick = nowTick;
        }

        if (budgetNanos == 0L || maxTasksPerTick == 0) {
            lastExecuted = 0;
            lastFailed = 0;
            lastCancelled = 0;
            lastDeferred = countDue(nowTick);
            return new TickResult(0, 0, 0);
        }

        int executed = 0;
        int failed = 0;
        int cancelled = 0;
        long start = nanoClock.nanoTime();
        long wallStart = System.nanoTime();

        while (true) {
            ScheduledTask next = queue.peek();
            if (next == null) {
                break;
            }
            if (next.dueTick > currentTick) {
                break;
            }
            if (executed + failed >= maxTasksPerTick) {
                break;
            }
            if (executed + failed + cancelled > 0 && nanoClock.nanoTime() - start >= budgetNanos) {
                break;
            }

            queue.poll();
            removeKey(next);
            if (next.cancelled) {
                cancelled++;
                continue;
            }

            long wait = Math.max(0L, currentTick - next.dueTick);
            if (wait > maxWaitTicks) {
                maxWaitTicks = wait;
            }
            long taskStart = System.nanoTime();
            next.executed = true;
            try {
                next.action.run();
                executed++;
                recordCategory(next.category, true);
            } catch (RuntimeException e) {
                failed++;
                recordCategory(next.category, false);
                LOGGER.error("Scheduled task failed and was discarded", e);
            }
            long taskNanos = Math.max(0L, System.nanoTime() - taskStart);
            totalTaskNanos += taskNanos;
            if (taskNanos > worstTaskNanos) {
                worstTaskNanos = taskNanos;
            }
        }

        lastPassNanos = Math.max(0L, System.nanoTime() - wallStart);
        lastExecuted = executed;
        lastFailed = failed;
        lastCancelled = cancelled;
        passes++;
        totalExecuted += executed;
        totalFailed += failed;
        totalCancelled += cancelled;
        if (executed > maxExecutedPerTick) {
            maxExecutedPerTick = executed;
        }
        lastDeferred = countDue(nowTick);

        return new TickResult(executed, failed, cancelled);
    }

    private int countDue(long nowTick) {
        int due = 0;
        for (ScheduledTask task : queue) {
            if (task.dueTick <= nowTick) {
                due++;
            }
        }
        return due;
    }

    private void recordCategory(String category, boolean success) {
        long[] counters = categoryExecutedFailed.computeIfAbsent(category, key -> new long[2]);
        if (success) {
            counters[0]++;
        } else {
            counters[1]++;
        }
    }

    private void removeKey(ScheduledTask task) {
        if (task.key != null) {
            keyedTasks.remove(task.key, task);
        }
    }

    public void clear() {
        for (ScheduledTask task : queue) {
            task.cancelled = true;
        }
        queue.clear();
        keyedTasks.clear();
        currentTick = 0L;
        nextSequence = 0L;
    }

    public int pendingCount() {
        return queue.size();
    }

    public int maxQueueSize() {
        return maxQueueSize;
    }

    public int maxTasksPerTick() {
        return maxTasksPerTick;
    }

    public long currentTick() {
        return currentTick;
    }

    /** Longest waiting due task in ticks, computed from the priority queue head (cheap). */
    public long headWaitTicks() {
        ScheduledTask head = queue.peek();
        if (head == null || head.dueTick > currentTick) {
            return 0L;
        }
        return currentTick - head.dueTick;
    }

    public void resetMetrics() {
        passes = 0L;
        totalExecuted = 0L;
        totalFailed = 0L;
        totalCancelled = 0L;
        lastExecuted = 0;
        lastFailed = 0;
        lastCancelled = 0;
        lastDeferred = 0;
        maxExecutedPerTick = 0;
        maxQueueDepth = queue.size();
        lastPassNanos = 0L;
        totalTaskNanos = 0L;
        worstTaskNanos = 0L;
        maxWaitTicks = 0L;
        categoryExecutedFailed.clear();
    }

    /** Point-in-time workload snapshot; allocation happens only when diagnostics are requested. */
    public Metrics metrics() {
        double avgTaskMicros = totalExecuted + totalFailed == 0 ? 0.0
                : (totalTaskNanos / (double) (totalExecuted + totalFailed)) / 1000.0;
        Map<String, long[]> categories = new LinkedHashMap<>();
        for (Map.Entry<String, long[]> entry : categoryExecutedFailed.entrySet()) {
            categories.put(entry.getKey(), entry.getValue().clone());
        }
        return new Metrics(passes, totalExecuted, totalFailed, totalCancelled, lastExecuted,
                lastFailed, lastDeferred, maxExecutedPerTick, queue.size(), maxQueueDepth,
                lastPassNanos, avgTaskMicros, worstTaskNanos / 1000.0,
                Math.max(maxWaitTicks, headWaitTicks()), maxTasksPerTick, categories);
    }

    public record Metrics(long passes, long totalExecuted, long totalFailed, long totalCancelled,
            int lastExecuted, int lastFailed, int lastDeferred, int maxExecutedPerTick,
            int queueDepth, int maxQueueDepth, long lastPassNanos, double avgTaskMicros,
            double worstTaskMicros, long longestWaitTicks, int maxTasksPerTick,
            Map<String, long[]> categories) {
    }

    /** Result of one scheduler pass. */
    public record TickResult(int executed, int failed, int cancelled) {
        public static final TickResult EMPTY = new TickResult(0, 0, 0);

        public int totalProcessed() {
            return executed + failed + cancelled;
        }
    }

    /** Injectable nanosecond clock, used by tests for deterministic budget behaviour. */
    @FunctionalInterface
    public interface NanoClock {
        long nanoTime();
    }

    /** Handle for a scheduled task. */
    public static final class ScheduledTask {
        private static final Comparator<ScheduledTask> ORDER = Comparator
                .comparingLong((ScheduledTask task) -> task.dueTick)
                .thenComparingInt(task -> task.priority)
                .thenComparingLong(task -> task.sequence);

        private final long dueTick;
        private final int priority;
        private final long sequence;
        private final String key;
        private final String category;
        private final Runnable action;

        private boolean cancelled;
        private boolean executed;

        private ScheduledTask(long dueTick, int priority, long sequence, String key, String category,
                Runnable action) {
            this.dueTick = dueTick;
            this.priority = priority;
            this.sequence = sequence;
            this.key = key;
            this.category = category;
            this.action = action;
        }

        public long dueTick() {
            return dueTick;
        }

        public int priority() {
            return priority;
        }

        public String key() {
            return key;
        }

        public String category() {
            return category;
        }

        public boolean isCancelled() {
            return cancelled;
        }

        public boolean isExecuted() {
            return executed;
        }
    }
}

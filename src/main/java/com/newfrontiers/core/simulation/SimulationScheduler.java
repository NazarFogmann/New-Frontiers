package com.newfrontiers.core.simulation;

import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.concurrent.RejectedExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Small server-side scheduler skeleton for Phase 1.
 *
 * <p>Design:</p>
 * <ul>
 *   <li>Tasks have a session-relative due tick, a priority (lower runs first) and a sequence number
 *       for deterministic ordering.</li>
 *   <li>{@link #tick(long, long)} executes only tasks whose due tick has been reached and stops when
 *       the nanosecond budget is exhausted. At least one task may run when the budget is positive;
 *       with a zero budget nothing runs.</li>
 *   <li>Runtime failures are logged, counted and never propagate out of the scheduler.</li>
 *   <li>A bounded queue prevents unbounded work. Optional string keys provide duplicate control;
 *       {@link #scheduleUnique} replaces a pending task with the same key.</li>
 *   <li>No thread is created and no Minecraft world object is touched by this class.</li>
 * </ul>
 *
 * <p>Ticks are supplied by the caller from the server session clock. Restarting the server creates a
 * fresh scheduler, so no task can produce offline catch-up.</p>
 */
public final class SimulationScheduler {
    public static final int DEFAULT_MAX_QUEUE_SIZE = 4096;

    private static final Logger LOGGER = LoggerFactory.getLogger(SimulationScheduler.class);

    private final int maxQueueSize;
    private final NanoClock nanoClock;
    private final PriorityQueue<ScheduledTask> queue = new PriorityQueue<>(ScheduledTask.ORDER);
    private final Map<String, ScheduledTask> keyedTasks = new HashMap<>();

    private long currentTick;
    private long nextSequence;

    public SimulationScheduler() {
        this(DEFAULT_MAX_QUEUE_SIZE, System::nanoTime);
    }

    public SimulationScheduler(int maxQueueSize) {
        this(maxQueueSize, System::nanoTime);
    }

    public SimulationScheduler(int maxQueueSize, NanoClock nanoClock) {
        if (maxQueueSize <= 0) {
            throw new IllegalArgumentException("maxQueueSize must be positive");
        }
        this.maxQueueSize = maxQueueSize;
        this.nanoClock = Objects.requireNonNull(nanoClock, "nanoClock");
    }

    /** Schedules a one-shot task with no duplicate key. */
    public ScheduledTask schedule(long delayTicks, int priority, Runnable task) {
        return schedule(delayTicks, priority, null, task);
    }

    /**
     * Schedules a one-shot task.
     *
     * @param key optional duplicate-control key; a pending task with the same key is replaced
     * @throws RejectedExecutionException if the bounded queue is full
     */
    public ScheduledTask schedule(long delayTicks, int priority, String key, Runnable task) {
        Objects.requireNonNull(task, "task");
        long delay = Math.max(0L, delayTicks);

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
                task);
        queue.add(scheduled);
        if (key != null) {
            keyedTasks.put(key, scheduled);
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
        return schedule(delayTicks, priority, key, task);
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

        if (budgetNanos == 0L) {
            return TickResult.EMPTY;
        }

        int executed = 0;
        int failed = 0;
        int cancelled = 0;
        long start = nanoClock.nanoTime();

        while (true) {
            ScheduledTask next = queue.peek();
            if (next == null || next.dueTick > currentTick) {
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

            next.executed = true;
            try {
                next.action.run();
                executed++;
            } catch (RuntimeException e) {
                failed++;
                LOGGER.error("Scheduled task failed and was discarded", e);
            }
        }

        return new TickResult(executed, failed, cancelled);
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

    public long currentTick() {
        return currentTick;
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
        private final Runnable action;

        private boolean cancelled;
        private boolean executed;

        private ScheduledTask(long dueTick, int priority, long sequence, String key, Runnable action) {
            this.dueTick = dueTick;
            this.priority = priority;
            this.sequence = sequence;
            this.key = key;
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

        public boolean isCancelled() {
            return cancelled;
        }

        public boolean isExecuted() {
            return executed;
        }
    }
}

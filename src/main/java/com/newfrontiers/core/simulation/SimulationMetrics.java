// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.simulation;

import java.util.Arrays;

/**
 * Lightweight rolling performance sampler for the server tick and New Frontiers' own work.
 *
 * <p>The tick sample is the wall-clock interval between two {@code ServerTickEvent.Post} callbacks:
 * that is the total server tick period (Minecraft + all mods). The scheduler sample is the time spent
 * inside {@link SimulationScheduler#tick}. Background pass time is recorded separately by the
 * background service. All buffers are fixed size; recording is O(1) and no allocation happens per
 * tick except the first ring allocation.</p>
 */
public final class SimulationMetrics {
    private static int capacity = 1200;
    private static long[] tickIntervals = new long[capacity];
    private static long[] schedulerNanos = new long[capacity];
    private static long[] tickWorkNanos = new long[capacity];
    private static int[] taskOpsPerTick = new int[capacity];
    private static int count;
    private static int next;
    private static long samples;
    private static long lastTickNanos;
    private static boolean hasLast;
    private static long totalTickNanos;
    private static long worstTickNanos;
    private static long totalSchedulerNanos;
    private static long worstSchedulerNanos;
    private static long totalTickWorkNanos;
    private static long worstTickWorkNanos;
    private static long totalTaskOps;
    private static int maxTaskOps;
    private static long lastLoadNanos;
    private static long lastSaveNanos;
    private static long saveCount;
    private static long backgroundPassNanos;
    private static long backgroundPassCount;
    private static long worstBackgroundPassNanos;

    private SimulationMetrics() {
    }

    public static void configureWindow(int size) {
        int clamped = Math.max(20, size);
        if (clamped == capacity) {
            return;
        }
        capacity = clamped;
        tickIntervals = new long[capacity];
        schedulerNanos = new long[capacity];
        tickWorkNanos = new long[capacity];
        taskOpsPerTick = new int[capacity];
        count = 0;
        next = 0;
    }

    /** Called at the end of each server tick with the scheduler pass duration. */
    public static void recordTick(long schedulerPassNanos) {
        recordTick(schedulerPassNanos, 0L, 0);
    }

    /**
     * Records the full tick period, measured server-tick work duration and scheduler task count.
     * Work duration is measured by the lifecycle between ServerTickEvent.Pre and Post.
     */
    public static void recordTick(long schedulerPassNanos, long tickWorkDurationNanos, int tasksExecuted) {
        long now = System.nanoTime();
        long safeScheduler = Math.max(0L, schedulerPassNanos);
        long safeWork = Math.max(0L, tickWorkDurationNanos);
        int safeTasks = Math.max(0, tasksExecuted);
        if (hasLast) {
            long interval = Math.max(0L, now - lastTickNanos);
            tickIntervals[next] = interval;
            schedulerNanos[next] = safeScheduler;
            tickWorkNanos[next] = safeWork;
            taskOpsPerTick[next] = safeTasks;
            next = (next + 1) % capacity;
            if (count < capacity) {
                count++;
            }
            samples++;
            totalTickNanos += interval;
            totalSchedulerNanos += safeScheduler;
            totalTickWorkNanos += safeWork;
            totalTaskOps += safeTasks;
            if (interval > worstTickNanos) {
                worstTickNanos = interval;
            }
            if (safeScheduler > worstSchedulerNanos) {
                worstSchedulerNanos = safeScheduler;
            }
            if (safeWork > worstTickWorkNanos) {
                worstTickWorkNanos = safeWork;
            }
            if (safeTasks > maxTaskOps) {
                maxTaskOps = safeTasks;
            }
        }
        lastTickNanos = now;
        hasLast = true;
    }

    public static void recordBackgroundPass(long nanos) {
        backgroundPassNanos += Math.max(0L, nanos);
        backgroundPassCount++;
        if (nanos > worstBackgroundPassNanos) {
            worstBackgroundPassNanos = nanos;
        }
    }

    public static void recordLoad(long nanos) {
        lastLoadNanos = nanos;
    }

    public static void recordSave(long nanos) {
        lastSaveNanos = nanos;
        saveCount++;
    }

    public static void reset() {
        count = 0;
        next = 0;
        samples = 0;
        hasLast = false;
        totalTickNanos = 0;
        worstTickNanos = 0;
        totalSchedulerNanos = 0;
        worstSchedulerNanos = 0;
        totalTickWorkNanos = 0;
        worstTickWorkNanos = 0;
        totalTaskOps = 0;
        maxTaskOps = 0;
        backgroundPassNanos = 0;
        backgroundPassCount = 0;
        worstBackgroundPassNanos = 0;
    }

    private static long[] sortedCopy(long[] source) {
        long[] copy = Arrays.copyOf(source, count);
        Arrays.sort(copy);
        return copy;
    }

    public static long sampleCount() {
        return samples;
    }

    public static double averageTickMillis() {
        return samples == 0 ? 0.0 : (totalTickNanos / (double) samples) / 1_000_000.0;
    }

    public static double medianTickMillis() {
        long[] sorted = sortedCopy(tickIntervals);
        if (sorted.length == 0) {
            return 0.0;
        }
        long middle = sorted[sorted.length / 2];
        return middle / 1_000_000.0;
    }

    public static double p95TickMillis() {
        long[] sorted = sortedCopy(tickIntervals);
        if (sorted.length == 0) {
            return 0.0;
        }
        int index = Math.min(sorted.length - 1, (int) Math.ceil(sorted.length * 0.95) - 1);
        return sorted[index] / 1_000_000.0;
    }

    public static double p99TickMillis() {
        long[] sorted = sortedCopy(tickIntervals);
        if (sorted.length == 0) {
            return 0.0;
        }
        int index = Math.min(sorted.length - 1, (int) Math.ceil(sorted.length * 0.99) - 1);
        return sorted[index] / 1_000_000.0;
    }

    public static double worstTickMillis() {
        return worstTickNanos / 1_000_000.0;
    }

    private static long[] sortedWorkCopy() {
        long[] copy = Arrays.copyOf(tickWorkNanos, count);
        Arrays.sort(copy);
        return copy;
    }

    public static double averageWorkMillis() {
        return samples == 0 ? 0.0 : (totalTickWorkNanos / (double) samples) / 1_000_000.0;
    }

    public static double medianWorkMillis() {
        long[] sorted = sortedWorkCopy();
        if (sorted.length == 0) return 0.0;
        return sorted[sorted.length / 2] / 1_000_000.0;
    }

    public static double p95WorkMillis() {
        long[] sorted = sortedWorkCopy();
        if (sorted.length == 0) return 0.0;
        int index = Math.min(sorted.length - 1, (int) Math.ceil(sorted.length * 0.95) - 1);
        return sorted[index] / 1_000_000.0;
    }

    public static double p99WorkMillis() {
        long[] sorted = sortedWorkCopy();
        if (sorted.length == 0) return 0.0;
        int index = Math.min(sorted.length - 1, (int) Math.ceil(sorted.length * 0.99) - 1);
        return sorted[index] / 1_000_000.0;
    }

    public static double worstWorkMillis() {
        return worstTickWorkNanos / 1_000_000.0;
    }

    public static double averageTaskOpsPerTick() {
        return samples == 0 ? 0.0 : totalTaskOps / (double) samples;
    }

    public static int maxTaskOpsPerTick() {
        return maxTaskOps;
    }

    public static double averageSchedulerMicros() {
        return samples == 0 ? 0.0 : (totalSchedulerNanos / (double) samples) / 1000.0;
    }

    public static double worstSchedulerMicros() {
        return worstSchedulerNanos / 1000.0;
    }

    public static long lastLoadNanos() {
        return lastLoadNanos;
    }

    public static long lastSaveNanos() {
        return lastSaveNanos;
    }

    public static long saveCount() {
        return saveCount;
    }

    public static long backgroundPassCount() {
        return backgroundPassCount;
    }

    public static double averageBackgroundPassMicros() {
        return backgroundPassCount == 0 ? 0.0
                : (backgroundPassNanos / (double) backgroundPassCount) / 1000.0;
    }

    public static double worstBackgroundPassMicros() {
        return worstBackgroundPassNanos / 1000.0;
    }

    public static String describe() {
        Runtime runtime = Runtime.getRuntime();
        long used = runtime.totalMemory() - runtime.freeMemory();
        return String.format(
                "samples=%d tickAvgMs=%.3f tickMedianMs=%.3f tickP95Ms=%.3f tickP99Ms=%.3f "
                        + "tickWorstMs=%.3f workAvgMs=%.3f workMedianMs=%.3f workP95Ms=%.3f workP99Ms=%.3f "
                        + "workWorstMs=%.3f taskOpsAvg=%.2f taskOpsMax=%d schedulerAvgUs=%.1f schedulerWorstUs=%.1f "
                        + "backgroundPasses=%d backgroundAvgUs=%.1f backgroundWorstUs=%.1f loadMs=%.1f "
                        + "lastSaveMs=%.1f saveCount=%d heapUsedMB=%.1f",
                sampleCount(), averageTickMillis(), medianTickMillis(), p95TickMillis(), p99TickMillis(),
                worstTickMillis(), averageWorkMillis(), medianWorkMillis(), p95WorkMillis(), p99WorkMillis(),
                worstWorkMillis(), averageTaskOpsPerTick(), maxTaskOpsPerTick(),
                averageSchedulerMicros(), worstSchedulerMicros(),
                backgroundPassCount(), averageBackgroundPassMicros(), worstBackgroundPassMicros(),
                lastLoadNanos() / 1_000_000.0, lastSaveNanos() / 1_000_000.0, saveCount(),
                used / (1024.0 * 1024.0));
    }
}

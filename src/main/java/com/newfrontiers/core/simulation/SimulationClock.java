// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.simulation;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.core.config.NewFrontiersConfig;
import net.minecraft.server.MinecraftServer;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * Server-authoritative clock that advances only while the Minecraft server is ticking.
 *
 * <p>This is the Phase 0 foundation for the "no offline progress" rule. The counter is
 * deliberately held in memory and is <strong>not</strong> persisted: every server start begins at
 * zero, so no elapsed real-world time can ever be converted into simulation progress. Later phases
 * will derive background-simulation intervals from this tick counter (or from
 * {@link net.minecraft.server.level.ServerLevel#getGameTime()}), never from
 * {@link System#currentTimeMillis()}.</p>
 *
 * <p>The clock is only touched from the server thread via {@link ServerTickEvent.Post} and the
 * server lifecycle events, so no synchronisation is required.</p>
 */
public final class SimulationClock {
    /** One log line per five Minecraft minutes at 20 ticks/second. */
    private static final long HEARTBEAT_TICKS = 20L * 60L * 5L;

    private static long ticks;
    private static boolean running;

    private SimulationClock() {
    }

    public static void start(MinecraftServer server) {
        ticks = 0L;
        running = true;
        NewFrontiers.LOGGER.debug("Simulation clock started for server tick {}", server.getTickCount());
    }

    public static void stop() {
        running = false;
    }

    public static void onServerTick(ServerTickEvent.Post event) {
        if (!running) {
            return;
        }
        ticks++;

        if (NewFrontiersConfig.LOG_SIMULATION_CLOCK.get() && ticks % HEARTBEAT_TICKS == 0L) {
            NewFrontiers.LOGGER.info(
                    "Simulation clock heartbeat: {} server ticks ({} in-game hours) this session",
                    ticks,
                    ticks / 1000L);
        }
    }

    /** @return ticks elapsed in this server session; resets to zero on every server start. */
    public static long ticksThisSession() {
        return ticks;
    }

    public static boolean isRunning() {
        return running;
    }
}

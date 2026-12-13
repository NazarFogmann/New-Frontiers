package com.newfrontiers.core.server;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.core.config.NewFrontiersConfig;
import com.newfrontiers.core.simulation.SimulationClock;
import com.newfrontiers.integration.IntegrationRegistry;
import net.minecraft.server.MinecraftServer;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;

/**
 * Server lifecycle glue for the common (logical server) side.
 *
 * <p>All world simulation in New Frontiers is server-authoritative. This class intentionally only
 * coordinates lifecycle bookkeeping; it performs no world access and no chunk loading.</p>
 */
public final class ServerLifecycle {
    private ServerLifecycle() {
    }

    public static void onServerStarting(ServerStartingEvent event) {
        MinecraftServer server = event.getServer();
        NewFrontiers.LOGGER.info(
                "New Frontiers attaching to server '{}' (dedicated={})",
                server.getWorldData().getLevelName(),
                server.isDedicatedServer());
    }

    public static void onServerStarted(ServerStartedEvent event) {
        SimulationClock.start(event.getServer());

        if (NewFrontiersConfig.LOG_INTEGRATION_STATUS.get()) {
            IntegrationRegistry.logStatus(NewFrontiers.LOGGER);
        }
    }

    public static void onServerStopping(ServerStoppingEvent event) {
        SimulationClock.stop();
        NewFrontiers.LOGGER.info("New Frontiers simulation clock stopped; no offline progress will be applied.");
    }

    public static void onServerStopped(ServerStoppedEvent event) {
        NewFrontiers.LOGGER.debug("New Frontiers detached from server.");
    }
}

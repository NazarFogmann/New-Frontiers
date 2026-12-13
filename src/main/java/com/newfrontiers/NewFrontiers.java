package com.newfrontiers;

import com.newfrontiers.core.config.NewFrontiersConfig;
import com.newfrontiers.core.commands.NewFrontiersCommands;
import com.newfrontiers.core.server.ServerLifecycle;
import com.newfrontiers.construction.BuildingReloadListener;
import com.newfrontiers.integration.IntegrationRegistry;
import com.newfrontiers.npc.NpcRegistry;
import com.newfrontiers.npc.NpcService;
import com.newfrontiers.politics.PoliticalReloadListener;
import com.mojang.logging.LogUtils;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;

/**
 * New Frontiers entry point.
 *
 * <p>Phase 0 deliberately contains no settlement, NPC, economy or logistics logic. It only
 * establishes the verified NeoForge foundation: a mod entry point, server lifecycle hooks, a
 * server-authoritative simulation clock and optional-integration detection.</p>
 */
@Mod(NewFrontiers.MODID)
public final class NewFrontiers {
    public static final String MODID = "newfrontiers";
    public static final Logger LOGGER = LogUtils.getLogger();

    public NewFrontiers(IEventBus modEventBus, ModContainer modContainer) {
        modContainer.registerConfig(ModConfig.Type.COMMON, NewFrontiersConfig.SPEC);

        NpcRegistry.ENTITY_TYPES.register(modEventBus);
        modEventBus.addListener(NpcRegistry::onEntityAttributes);

        NeoForge.EVENT_BUS.addListener(ServerLifecycle::onServerStarting);
        NeoForge.EVENT_BUS.addListener(ServerLifecycle::onServerStarted);
        NeoForge.EVENT_BUS.addListener(ServerLifecycle::onServerStopping);
        NeoForge.EVENT_BUS.addListener(ServerLifecycle::onServerStopped);
        NeoForge.EVENT_BUS.addListener(ServerLifecycle::onServerTick);
        NeoForge.EVENT_BUS.addListener(NewFrontiersCommands::onRegisterCommands);
        NeoForge.EVENT_BUS.addListener(NpcService::onEntityJoin);
        NeoForge.EVENT_BUS.addListener(NpcService::onLivingDeath);
        NeoForge.EVENT_BUS.addListener(PoliticalReloadListener::onAddReloadListener);
        NeoForge.EVENT_BUS.addListener(BuildingReloadListener::onAddReloadListener);

        LOGGER.info("New Frontiers {} initialising (Phase 4 autonomous construction foundation)",
                modVersion(modContainer));
    }

    private static String modVersion(ModContainer container) {
        return container.getModInfo().getVersion().toString();
    }
}

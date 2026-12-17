// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers;

import com.newfrontiers.core.config.NewFrontiersConfig;
import com.newfrontiers.core.commands.NewFrontiersCommands;
import com.newfrontiers.core.server.ServerLifecycle;
import com.newfrontiers.construction.BuildingReloadListener;
import com.newfrontiers.integration.IntegrationRegistry;
import com.newfrontiers.infrastructure.InfrastructureReloadListener;
import com.newfrontiers.npc.NpcRegistry;
import com.newfrontiers.npc.NpcService;
import com.newfrontiers.politics.PoliticalReloadListener;
import com.newfrontiers.protection.ProtectionEvents;
import com.newfrontiers.warfare.FactionCombatEvents;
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
 * <p>Establishes the NeoForge foundation: mod entry point, server lifecycle hooks, the
 * server-authoritative simulation clock, commands, and Create-powered construction. Create,
 * Superb Warfare and Kotlin for Forge are required dependencies declared in
 * {@code META-INF/neoforge.mods.toml}.</p>
 */
@Mod(NewFrontiers.MODID)
public final class NewFrontiers {
    public static final String MODID = "newfrontiers";
    public static final Logger LOGGER = LogUtils.getLogger();

    public NewFrontiers(IEventBus modEventBus, ModContainer modContainer) {
        modContainer.registerConfig(ModConfig.Type.COMMON, NewFrontiersConfig.SPEC);

        NpcRegistry.ENTITY_TYPES.register(modEventBus);
        modEventBus.addListener(NpcRegistry::onEntityAttributes);
        modEventBus.addListener(NpcRegistry::onRegisterCapabilities);
        com.newfrontiers.tradecaravan.TradeCaravanRegistry.ENTITY_TYPES.register(modEventBus);
        modEventBus.addListener(com.newfrontiers.tradecaravan.TradeCaravanRegistry::onEntityAttributes);
        modEventBus.addListener(com.newfrontiers.network.MapNetwork::registerPayloads);

        NeoForge.EVENT_BUS.addListener(ServerLifecycle::onServerStarting);
        NeoForge.EVENT_BUS.addListener(ServerLifecycle::onServerStarted);
        NeoForge.EVENT_BUS.addListener(ServerLifecycle::onServerStopping);
        NeoForge.EVENT_BUS.addListener(ServerLifecycle::onServerStopped);
        NeoForge.EVENT_BUS.addListener(ServerLifecycle::onServerTickPre);
        NeoForge.EVENT_BUS.addListener(ServerLifecycle::onServerTick);
        NeoForge.EVENT_BUS.addListener(NewFrontiersCommands::onRegisterCommands);
        NeoForge.EVENT_BUS.addListener(NpcService::onEntityJoin);
        NeoForge.EVENT_BUS.addListener(NpcService::onLivingDeath);
        NeoForge.EVENT_BUS.addListener(FactionCombatEvents::onIncomingDamage);
        NeoForge.EVENT_BUS.addListener(FactionCombatEvents::onDamagePost);
        NeoForge.EVENT_BUS.addListener(FactionCombatEvents::onDeath);
        NeoForge.EVENT_BUS.addListener(ProtectionEvents::onBreak);
        NeoForge.EVENT_BUS.addListener(ProtectionEvents::onPlace);
        NeoForge.EVENT_BUS.addListener(ProtectionEvents::onRightClickBlock);
        NeoForge.EVENT_BUS.addListener(ProtectionEvents::onLeftClickBlock);
        NeoForge.EVENT_BUS.addListener(ProtectionEvents::onEntityInteract);
        NeoForge.EVENT_BUS.addListener(ProtectionEvents::onEntityInteractSpecific);
        NeoForge.EVENT_BUS.addListener(ProtectionEvents::onAttackEntity);
        NeoForge.EVENT_BUS.addListener(ProtectionEvents::onLivingDestroyBlock);
        NeoForge.EVENT_BUS.addListener(ProtectionEvents::onExplosionStart);
        NeoForge.EVENT_BUS.addListener(ProtectionEvents::onExplosionDetonate);
        NeoForge.EVENT_BUS.addListener(ProtectionEvents::onPistonPre);
        NeoForge.EVENT_BUS.addListener(ProtectionEvents::onFluidPlace);
        NeoForge.EVENT_BUS.addListener(ProtectionEvents::onFarmlandTrample);
        NeoForge.EVENT_BUS.addListener(ProtectionEvents::onBlockToolModification);
        NeoForge.EVENT_BUS.addListener(ProtectionEvents::onCommand);
        NeoForge.EVENT_BUS.addListener(PoliticalReloadListener::onAddReloadListener);
        NeoForge.EVENT_BUS.addListener(BuildingReloadListener::onAddReloadListener);
        NeoForge.EVENT_BUS.addListener(com.newfrontiers.bridge.BridgeAssetReloadListener::onAddReloadListener);
        NeoForge.EVENT_BUS.addListener(InfrastructureReloadListener::onAddReloadListener);

        LOGGER.info("New Frontiers {} initialising (Phase 7 autonomous infrastructure foundation)",
                modVersion(modContainer));
    }

    private static String modVersion(ModContainer container) {
        return container.getModInfo().getVersion().toString();
    }
}

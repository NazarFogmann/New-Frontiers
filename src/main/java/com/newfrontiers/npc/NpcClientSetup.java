// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.npc;

import com.newfrontiers.NewFrontiers;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

/** Client-only renderer registration. This class is never loaded on a dedicated server. */
@EventBusSubscriber(modid = NewFrontiers.MODID, value = Dist.CLIENT)
public final class NpcClientSetup {
    private NpcClientSetup() {
    }

    @SubscribeEvent
    public static void onRegisterRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(NpcRegistry.NPC.get(), NpcRenderer::new);
    }
}

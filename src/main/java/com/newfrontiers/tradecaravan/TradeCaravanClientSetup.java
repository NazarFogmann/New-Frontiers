// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.tradecaravan;

import com.newfrontiers.NewFrontiers;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

/** Client-only renderer registration for physical trade caravans. */
@EventBusSubscriber(modid = NewFrontiers.MODID, value = Dist.CLIENT)
public final class TradeCaravanClientSetup {
    private TradeCaravanClientSetup() {
    }

    @SubscribeEvent
    public static void onRegisterRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(TradeCaravanRegistry.CARAVAN.get(), TradeCaravanRenderer::new);
    }
}

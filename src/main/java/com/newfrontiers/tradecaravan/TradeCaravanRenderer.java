// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.tradecaravan;

import net.minecraft.client.model.VillagerModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.resources.ResourceLocation;

/** Visible physical carrier renderer (vanilla model/texture, distinct name and scale). */
public final class TradeCaravanRenderer extends MobRenderer<TradeCaravanEntity, VillagerModel<TradeCaravanEntity>> {
    private static final ResourceLocation TEXTURE =
            ResourceLocation.withDefaultNamespace("textures/entity/villager/villager.png");

    public TradeCaravanRenderer(EntityRendererProvider.Context context) {
        super(context, new VillagerModel<>(context.bakeLayer(ModelLayers.VILLAGER)), 0.6F);
    }

    @Override
    public ResourceLocation getTextureLocation(TradeCaravanEntity entity) {
        return TEXTURE;
    }
}

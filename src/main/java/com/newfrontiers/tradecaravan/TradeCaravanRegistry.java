// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.tradecaravan;

import com.newfrontiers.NewFrontiers;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Entity registration for physical Generation 2.8 trade caravans. */
public final class TradeCaravanRegistry {
    public static final DeferredRegister<EntityType<?>> ENTITY_TYPES =
            DeferredRegister.create(Registries.ENTITY_TYPE, NewFrontiers.MODID);

    public static final DeferredHolder<EntityType<?>, EntityType<TradeCaravanEntity>> CARAVAN =
            ENTITY_TYPES.register("trade_caravan",
                    () -> EntityType.Builder.of(TradeCaravanEntity::new, MobCategory.CREATURE)
                            .sized(0.9F, 1.8F)
                            .eyeHeight(1.5F)
                            .clientTrackingRange(10)
                            .build(NewFrontiers.MODID + ":trade_caravan"));

    private TradeCaravanRegistry() {
    }

    public static void onEntityAttributes(EntityAttributeCreationEvent event) {
        event.put(CARAVAN.get(), net.minecraft.world.entity.PathfinderMob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 60.0D)
                .add(Attributes.MOVEMENT_SPEED, 0.26D)
                .add(Attributes.FOLLOW_RANGE, 24.0D)
                .build());
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.npc;

import com.newfrontiers.NewFrontiers;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.items.wrapper.InvWrapper;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/** Entity registration for the Phase 2 physical NPC representation. */
public final class NpcRegistry {
    public static final DeferredRegister<EntityType<?>> ENTITY_TYPES =
            DeferredRegister.create(Registries.ENTITY_TYPE, NewFrontiers.MODID);

    public static final DeferredHolder<EntityType<?>, EntityType<NpcEntity>> NPC = ENTITY_TYPES.register(
            "npc",
            () -> EntityType.Builder.of(NpcEntity::new, MobCategory.CREATURE)
                    .sized(0.6F, 1.95F)
                    .eyeHeight(1.74F)
                    .clientTrackingRange(10)
                    .build(NewFrontiers.MODID + ":npc"));

    private NpcRegistry() {
    }

    public static void onRegisterCapabilities(RegisterCapabilitiesEvent event) {
        // Exposes the real per-NPC equipment inventory to Superb Warfare's entity ammo consumer.
        event.registerEntity(Capabilities.ItemHandler.ENTITY, NPC.get(),
                (npc, context) -> new InvWrapper(npc.armoryInventory()));
    }

    public static void onEntityAttributes(EntityAttributeCreationEvent event) {
        event.put(NPC.get(), net.minecraft.world.entity.PathfinderMob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 20.0D)
                .add(Attributes.MOVEMENT_SPEED, 0.25D)
                .add(Attributes.ATTACK_DAMAGE, 4.0D)
                .add(Attributes.FOLLOW_RANGE, 24.0D)
                .build());
    }
}

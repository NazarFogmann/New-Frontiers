// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.military;

import java.lang.reflect.Method;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Observes actual Superb Warfare combat events on the NeoForge event bus.
 *
 * <p>Superb Warfare 0.8.9.2 posts {@code ProjectileHitEvent$HitEntity} from its projectile
 * implementation and {@code ShootEvent$Post} from {@code GunItem}; vanilla/NeoForge posts
 * {@code LivingDeathEvent} for deaths. The Superb Warfare classes are referenced only by name and
 * reflective getters, so this bridge compiles and runs without the mod present. No combat is ever
 * started or simulated here; only observed outcomes are forwarded to the current military service.</p>
 */
public final class SuperbWarfareEventBridge {
    private static final Logger LOGGER = LoggerFactory.getLogger(SuperbWarfareEventBridge.class);
    private static boolean registered;
    private static volatile CombatSink currentSink;

    private SuperbWarfareEventBridge() {
    }

    public static synchronized void register(CombatSink sink) {
        currentSink = sink;
        if (registered) {
            return;
        }
        if (!com.newfrontiers.integration.IntegrationRegistry.isLoaded(
                com.newfrontiers.integration.IntegrationRegistry.SUPERB_WARFARE)) {
            LOGGER.info("Superb Warfare is absent; combat event bridge stays inactive");
            return;
        }
        registered = true;
        NeoForge.EVENT_BUS.addListener((Consumer<LivingDeathEvent>) event -> {
            CombatSink sinkNow = currentSink;
            if (sinkNow == null) {
                return;
            }
            try {
                Entity victim = event.getEntity();
                Entity killer = event.getSource().getEntity();
                Entity direct = event.getSource().getDirectEntity();
                sinkNow.onEntityDeath(victim == null ? null : victim.getUUID(),
                        killer == null ? null : killer.getUUID(),
                        direct == null ? null : direct.getUUID(), entityType(direct),
                        event.getSource().getMsgId());
            } catch (Throwable ignored) {
                // observation must never break the death path
            }
        });
        subscribe("com.atsuishio.superbwarfare.api.event.ProjectileHitEvent$HitEntity", event -> {
            CombatSink sinkNow = currentSink;
            if (sinkNow == null) {
                return;
            }
            try {
                UUID owner = entityId(invoke(event, "getOwner", null));
                UUID target = entityId(invoke(event, "getTarget", null));
                String projectile = entityType(castEntity(invoke(event, "getProjectile", null)));
                sinkNow.onProjectileHit(owner, target, projectile);
            } catch (Throwable ignored) {
            }
        }, "Superb Warfare projectile hit events");
        subscribe("com.atsuishio.superbwarfare.api.event.ShootEvent$Post", event -> {
            CombatSink sinkNow = currentSink;
            if (sinkNow == null) {
                return;
            }
            try {
                UUID shooter = entityId(invoke(event, "getShooter", null));
                sinkNow.onShot(shooter, "Superb Warfare shoot event");
            } catch (Throwable ignored) {
            }
        }, "Superb Warfare shoot events");
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void subscribe(String className, Consumer<Object> consumer, String label) {
        try {
            Class<?> eventClass = Class.forName(className);
            NeoForge.EVENT_BUS.addListener((Class) eventClass, (Consumer) consumer);
            LOGGER.info("Subscribed to {} ({})", label, className);
        } catch (Throwable e) {
            LOGGER.warn("Could not subscribe to {} ({}): {}", label, className, e.getMessage());
        }
    }

    private static Object invoke(Object target, String method, Object... args) {
        if (target == null) {
            return null;
        }
        try {
            Method m = target.getClass().getMethod(method);
            m.setAccessible(true);
            return m.invoke(target);
        } catch (Throwable e) {
            return null;
        }
    }

    private static Entity castEntity(Object value) {
        return value instanceof Entity entity ? entity : null;
    }

    private static UUID entityId(Object value) {
        if (value instanceof Entity entity) {
            return entity.getUUID();
        }
        return null;
    }

    private static String entityType(Entity entity) {
        if (entity == null) {
            return "none";
        }
        try {
            return BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
        } catch (Throwable e) {
            return entity.getClass().getSimpleName();
        }
    }

    /** Receiver of observed combat outcomes. */
    public interface CombatSink {
        void onProjectileHit(UUID shooterId, UUID targetId, String projectileType);

        void onEntityDeath(UUID victimId, UUID killerId, UUID directEntityId, String directEntityType,
                String damageType);

        void onShot(UUID shooterId, String detail);
    }
}

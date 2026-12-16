// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.military;

import com.newfrontiers.integration.IntegrationRegistry;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Reflective Superb Warfare 0.8.9.2 adapter. No Superb Warfare type appears in its signatures, so
 * the class loads safely even when the mod is absent; {@link #available()} then returns false and
 * every operation degrades to empty.
 *
 * <p>Verified against the installed jar: auto-aim vehicles ({@code hpj_11}, {@code laser_tower},
 * {@code waveforce_tower}) extend {@code AutoAimableEntity} with public
 * {@code setActive/setOwnerUUID/getOwnerUUID/getMaxEnergy/setEnergy}; the owner is resolved through
 * {@code OwnableEntity.getOwner()} which looks up an online player by UUID; the tower AI engages
 * hostile entities in {@code baseTick} when there is no passenger, {@code Active} is true and the
 * energy pool is sufficient.</p>
 */
public final class ReflectiveSuperbWarfareAdapter implements SuperbWarfareAdapter {
    private static final Logger LOGGER = LoggerFactory.getLogger(ReflectiveSuperbWarfareAdapter.class);
    private static final List<String> TOWER_TYPES = List.of("hpj_11", "laser_tower", "waveforce_tower");
    private static final String SW_PACKAGE_PREFIX = "com.atsuishio.superbwarfare";

    private final boolean available;

    public ReflectiveSuperbWarfareAdapter() {
        boolean loaded;
        try {
            loaded = IntegrationRegistry.isLoaded(IntegrationRegistry.SUPERB_WARFARE)
                    && Class.forName("com.atsuishio.superbwarfare.init.ModEntities") != null;
        } catch (Throwable e) {
            loaded = false;
        }
        this.available = loaded;
    }

    @Override
    public boolean available() {
        return available;
    }

    @Override
    public List<String> autoAimTowerTypes() {
        return TOWER_TYPES;
    }

    private Optional<EntityType<?>> entityType(String path) {
        try {
            return BuiltInRegistries.ENTITY_TYPE.getOptional(
                    ResourceLocation.fromNamespaceAndPath("superbwarfare", path));
        } catch (Throwable e) {
            return Optional.empty();
        }
    }

    @Override
    public Optional<AssetSnapshot> spawnAutoAimTower(ServerLevel level, BlockPos pos, UUID ownerPlayerId,
            String preferredType) {
        if (!available || level == null || pos == null || ownerPlayerId == null) {
            return Optional.empty();
        }
        if (!level.isLoaded(pos)) {
            return Optional.empty();
        }
        List<String> candidates = preferredType == null || preferredType.isBlank()
                ? TOWER_TYPES : List.of(preferredType);
        for (String typeId : candidates) {
            Optional<EntityType<?>> type = entityType(typeId);
            if (type.isEmpty()) {
                continue;
            }
            try {
                Object created = create(type.get(), level);
                if (!(created instanceof Entity entity)) {
                    continue;
                }
                Method setActive = method(entity.getClass(), "setActive", boolean.class);
                Method setOwner = method(entity.getClass(), "setOwnerUUID", UUID.class);
                Method getMaxEnergy = method(entity.getClass(), "getMaxEnergy");
                Method setEnergy = method(entity.getClass(), "setEnergy", int.class);
                if (setActive == null || setOwner == null || getMaxEnergy == null || setEnergy == null) {
                    LOGGER.warn("Superb Warfare type {} lacks verified turret control methods; skipped", typeId);
                    continue;
                }
                entity.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0.0f, 0.0f);
                setOwner.invoke(entity, ownerPlayerId);
                setActive.invoke(entity, true);
                Object maxEnergy = getMaxEnergy.invoke(entity);
                int energy = maxEnergy instanceof Number number ? number.intValue() : 0;
                setEnergy.invoke(entity, energy);
                if (!level.addFreshEntity(entity)) {
                    LOGGER.warn("Superb Warfare turret {} was rejected by the level", typeId);
                    continue;
                }
                Optional<AssetSnapshot> snapshot = inspectEntity(entity);
                if (snapshot.isPresent()) {
                    LOGGER.info("Spawned Superb Warfare turret {} at {} owned by player {}",
                            snapshot.get().entityTypeId(), pos.toShortString(), ownerPlayerId);
                    return snapshot;
                }
            } catch (Throwable e) {
                LOGGER.warn("Could not spawn Superb Warfare turret {}: {}", typeId, e.getMessage());
            }
        }
        return Optional.empty();
    }

    private Object create(EntityType<?> type, Level level) throws Exception {
        Method create = method(type.getClass(), "create", Level.class);
        if (create == null) {
            create = method(EntityType.class, "create", Level.class);
        }
        if (create == null) {
            return null;
        }
        return create.invoke(type, level);
    }

    @Override
    public Optional<AssetSnapshot> inspect(ServerLevel level, UUID entityId) {
        if (!available || level == null || entityId == null) {
            return Optional.empty();
        }
        try {
            Entity entity = level.getEntity(entityId);
            if (entity == null || entity.isRemoved() || !entity.isAlive()) {
                return Optional.empty();
            }
            return inspectEntity(entity);
        } catch (Throwable e) {
            return Optional.empty();
        }
    }

    @Override
    public Optional<AssetSnapshot> inspectEntity(Entity entity) {
        if (entity == null) {
            return Optional.empty();
        }
        try {
            String typeId = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
            float health = readFloat(entity, "getHealth", 0.0f);
            float maxHealth = readFloat(entity, "getMaxHealth", 0.0f);
            int energy = readInt(entity, "getEnergy", 0);
            int maxEnergy = readInt(entity, "getMaxEnergy", 0);
            boolean active = Boolean.TRUE.equals(invokeOptional(entity, "getActive"));
            boolean wreck = Boolean.TRUE.equals(invokeOptional(entity, "isWreck"));
            boolean hasPassenger = entity.getFirstPassenger() != null;
            UUID ownerId = null;
            Object owner = invokeOptional(entity, "getOwnerUUID");
            if (owner instanceof UUID uuid) {
                ownerId = uuid;
            }
            String weaponSummary = summarizeWeapon(entity);
            int ammoCount = readInventoryCount(entity);
            return Optional.of(new AssetSnapshot(entity.getUUID(), typeId, entity.blockPosition(),
                    health, maxHealth, energy, maxEnergy, active, wreck, hasPassenger, ownerId,
                    weaponSummary, ammoCount));
        } catch (Throwable e) {
            return Optional.empty();
        }
    }

    /** Reads the verified "Main" GunData summary without linking against Superb Warfare types. */
    private String summarizeWeapon(Entity entity) {
        try {
            Method getGunData = method(entity.getClass(), "getGunData", String.class);
            if (getGunData == null) {
                return "";
            }
            Object gunData = getGunData.invoke(entity, "Main");
            if (gunData == null) {
                return "";
            }
            Object damage = gunProp(gunData, "DAMAGE");
            Object ammoCost = gunProp(gunData, "AMMO_COST_PER_SHOOT");
            Object projectile = gunProp(gunData, "PROJECTILE");
            String projectileId = "";
            if (projectile != null) {
                Method itemId = method(projectile.getClass(), "getItemId");
                if (itemId != null) {
                    Object id = itemId.invoke(projectile);
                    projectileId = id == null ? "" : id.toString();
                }
            }
            return "damage=" + damage + " ammoCost=" + ammoCost + " projectile=" + projectileId;
        } catch (Throwable e) {
            return "";
        }
    }

    /** Observes the real vehicle container item count (ammunition and other carried items). */
    private int readInventoryCount(Entity entity) {
        try {
            Method sizeMethod = method(entity.getClass(), "getContainerSize");
            Method itemMethod = method(entity.getClass(), "getItem", int.class);
            if (sizeMethod == null || itemMethod == null) {
                return 0;
            }
            Object sizeValue = sizeMethod.invoke(entity);
            int size = sizeValue instanceof Number number ? Math.max(0, Math.min(256, number.intValue())) : 0;
            int total = 0;
            for (int slot = 0; slot < size; slot++) {
                Object stack = itemMethod.invoke(entity, slot);
                if (stack instanceof net.minecraft.world.item.ItemStack itemStack && !itemStack.isEmpty()) {
                    total += itemStack.getCount();
                }
            }
            return total;
        } catch (Throwable e) {
            return 0;
        }
    }

    private Object gunProp(Object gunData, String propName) {
        try {
            Class<?> gunPropClass = Class.forName("com.atsuishio.superbwarfare.data.gun.GunProp");
            Field propField = gunPropClass.getField(propName);
            Object prop = propField.get(null);
            Method get = gunData.getClass().getMethod("get", gunPropClass);
            return get.invoke(gunData, prop);
        } catch (Throwable e) {
            return null;
        }
    }

    @Override
    public boolean isSuperbWarfareEntity(Entity entity) {
        return entity != null && entity.getClass().getName().startsWith(SW_PACKAGE_PREFIX);
    }

    private static float readFloat(Object target, String methodName, float fallback) {
        Object value = invokeOptional(target, methodName);
        return value instanceof Number number ? number.floatValue() : fallback;
    }

    private static int readInt(Object target, String methodName, int fallback) {
        Object value = invokeOptional(target, methodName);
        return value instanceof Number number ? number.intValue() : fallback;
    }

    private static Object invokeOptional(Object target, String methodName) {
        try {
            Method method = method(target.getClass(), methodName);
            return method == null ? null : method.invoke(target);
        } catch (Throwable e) {
            return null;
        }
    }

    private static Method method(Class<?> owner, String name, Class<?>... parameters) {
        if (owner == null) {
            return null;
        }
        try {
            Method method = owner.getMethod(name, parameters);
            method.setAccessible(true);
            return method;
        } catch (Throwable ignored) {
            return null;
        }
    }
}

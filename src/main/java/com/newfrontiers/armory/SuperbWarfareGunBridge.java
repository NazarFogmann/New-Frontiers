// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.armory;

import com.newfrontiers.integration.IntegrationRegistry;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.UUID;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.fml.ModList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Version-pinned reflective bridge over Superb Warfare 0.8.9.2 firearm logic. All firing,
 * ammunition, magazine, reload, projectile creation and damage remain owned by Superb Warfare.
 */
public final class SuperbWarfareGunBridge {
    public static final String MOD_ID = IntegrationRegistry.SUPERB_WARFARE;
    public static final String SUPPORTED_VERSION = "0.8.9.2";
    private static final Logger LOGGER = LoggerFactory.getLogger(SuperbWarfareGunBridge.class);

    public enum Status { ACTIVE, UNSUPPORTED_VERSION, INIT_FAILED, ABSENT }

    private static volatile Status status;
    private static volatile String detail = "";
    private static Method fromStack;
    private static Method tick;
    private static Method shoot;
    private static Method canShoot;
    private static Method hasEnoughAmmo;
    private static Method countBackupAmmo;
    private static Method shouldStartReloading;
    private static Method startReload;
    private static Method shouldStartBolt;
    private static Method startBolt;
    private static Method save;
    private static Method reloading;
    private static Method gunDataGet;
    private static Class<?> gunItemClass;
    private static Object rpmProp;
    private static Field ammoField;

    private SuperbWarfareGunBridge() {
    }

    public static synchronized Status status() {
        if (status == null) initialize();
        return status;
    }

    public static synchronized String detail() {
        if (status == null) initialize();
        return detail;
    }

    private static synchronized void initialize() {
        if (status != null) return;
        try {
            if (!ModList.get().isLoaded(MOD_ID)) {
                status = Status.ABSENT;
                detail = "Superb Warfare is not loaded";
                return;
            }
            String version = ModList.get().getModContainerById(MOD_ID)
                    .map(container -> container.getModInfo().getVersion().toString()).orElse("");
            if (!supportedVersion(version)) {
                status = Status.UNSUPPORTED_VERSION;
                detail = "Superb Warfare " + version + " is not supported (required " + SUPPORTED_VERSION + ")";
                LOGGER.warn("Armory compatibility disabled: {}", detail);
                return;
            }
            Class<?> gunDataClass = Class.forName("com.atsuishio.superbwarfare.data.gun.GunData");
            Class<?> gunPropClass = Class.forName("com.atsuishio.superbwarfare.data.gun.GunProp");
            gunItemClass = Class.forName("com.atsuishio.superbwarfare.item.gun.GunItem");
            fromStack = gunDataClass.getMethod("from", ItemStack.class);
            tick = gunDataClass.getMethod("tick", Entity.class, boolean.class);
            shoot = gunDataClass.getMethod("shoot", Entity.class, double.class, boolean.class, UUID.class);
            canShoot = gunDataClass.getMethod("canShoot", Entity.class);
            hasEnoughAmmo = gunDataClass.getMethod("hasEnoughAmmoToShoot", Entity.class);
            countBackupAmmo = gunDataClass.getMethod("countBackupAmmo", Entity.class);
            shouldStartReloading = gunDataClass.getMethod("shouldStartReloading", Entity.class);
            startReload = gunDataClass.getMethod("startReload");
            shouldStartBolt = gunDataClass.getMethod("shouldStartBolt");
            startBolt = gunDataClass.getMethod("startBolt");
            save = gunDataClass.getMethod("save");
            reloading = gunDataClass.getMethod("reloading");
            gunDataGet = gunDataClass.getMethod("get", gunPropClass);
            rpmProp = gunPropClass.getField("RPM").get(null);
            ammoField = findField(gunDataClass, "ammo");
            status = Status.ACTIVE;
            detail = "Superb Warfare " + version + " firearm API verified";
            LOGGER.info("Armory Superb Warfare compatibility active: {}", detail);
        } catch (Throwable e) {
            status = Status.INIT_FAILED;
            detail = "Superb Warfare firearm bridge initialization failed: " + rootMessage(e);
            LOGGER.error("Armory compatibility disabled: {}", detail);
        }
    }

    private static Field findField(Class<?> type, String name) throws NoSuchFieldException {
        Class<?> cursor = type;
        while (cursor != null) {
            try {
                Field field = cursor.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException ignored) {
                cursor = cursor.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name);
    }

    public static boolean supportedVersion(String version) {
        if (version == null) return false;
        String value = version.trim();
        if (value.startsWith("v")) value = value.substring(1);
        int plus = value.indexOf('+');
        if (plus > 0) value = value.substring(0, plus);
        return value.equals(SUPPORTED_VERSION) || value.startsWith(SUPPORTED_VERSION + "-");
    }

    public static Object data(ItemStack stack) {
        if (status() != Status.ACTIVE || stack == null || stack.isEmpty()
                || gunItemClass == null || !gunItemClass.isInstance(stack.getItem())) return null;
        try {
            Object data = fromStack.invoke(null, stack);
            if (data != null) {
                // Superb Warfare initializes gun NBT lazily; this is its own initializer.
                try {
                    Method initialized = data.getClass().getMethod("initialized");
                    Method initialize = data.getClass().getMethod("initialize");
                    if (!Boolean.TRUE.equals(initialized.invoke(data))) initialize.invoke(data);
                } catch (Throwable ignored) {
                }
            }
            return data;
        } catch (Throwable e) {
            return null;
        }
    }

    public static boolean tick(Object data, Entity shooter, boolean inMainHand) {
        if (data == null || shooter == null || status() != Status.ACTIVE) return false;
        try {
            tick.invoke(data, shooter, inMainHand);
            return true;
        } catch (Throwable e) {
            LOGGER.debug("Superb Warfare gun tick failed: {}", rootMessage(e));
            return false;
        }
    }

    public static boolean shouldStartReloading(Object data, Entity entity) {
        try {
            return status() == Status.ACTIVE && data != null && Boolean.TRUE.equals(shouldStartReloading.invoke(data, entity));
        } catch (Throwable e) {
            return false;
        }
    }

    public static void startReload(Object data) {
        invokeQuiet(startReload, data);
    }

    public static boolean shouldStartBolt(Object data) {
        try {
            return status() == Status.ACTIVE && data != null && Boolean.TRUE.equals(shouldStartBolt.invoke(data));
        } catch (Throwable e) {
            return false;
        }
    }

    public static void startBolt(Object data) {
        invokeQuiet(startBolt, data);
    }

    public static boolean canShoot(Object data, Entity entity) {
        try {
            return status() == Status.ACTIVE && data != null && Boolean.TRUE.equals(canShoot.invoke(data, entity));
        } catch (Throwable e) {
            return false;
        }
    }

    public static boolean hasEnoughAmmo(Object data, Entity entity) {
        try {
            return status() == Status.ACTIVE && data != null && Boolean.TRUE.equals(hasEnoughAmmo.invoke(data, entity));
        } catch (Throwable e) {
            return false;
        }
    }

    public static int backupAmmo(Object data, Entity entity) {
        try {
            Object value = countBackupAmmo.invoke(data, entity);
            return value instanceof Number number ? number.intValue() : 0;
        } catch (Throwable e) {
            return 0;
        }
    }

    public static boolean reloading(Object data) {
        try {
            return Boolean.TRUE.equals(reloading.invoke(data));
        } catch (Throwable e) {
            return false;
        }
    }

    public static int rpm(Object data) {
        try {
            Object value = gunDataGet.invoke(data, rpmProp);
            return value instanceof Number number ? Math.max(1, number.intValue()) : 0;
        } catch (Throwable e) {
            return 0;
        }
    }

    public static int loadedAmmo(Object data) {
        try {
            Object value = ammoField.get(data);
            if (value == null) return -1;
            Method get = value.getClass().getMethod("get");
            Object count = get.invoke(value);
            return count instanceof Number number ? number.intValue() : -1;
        } catch (Throwable e) {
            return -1;
        }
    }

    public static boolean shoot(Object data, Entity shooter, double spread, UUID targetUuid) {
        if (data == null || shooter == null || status() != Status.ACTIVE) return false;
        try {
            shoot.invoke(data, shooter, spread, false, targetUuid);
            save(data);
            return true;
        } catch (Throwable e) {
            LOGGER.warn("Superb Warfare native NPC shot failed: {}", rootMessage(e));
            return false;
        }
    }

    public static void save(Object data) {
        invokeQuiet(save, data);
    }

    private static void invokeQuiet(Method method, Object target) {
        if (method == null || target == null) return;
        try {
            method.invoke(target);
        } catch (Throwable e) {
            LOGGER.debug("Superb Warfare bridge call {} failed: {}", method.getName(), rootMessage(e));
        }
    }

    public static String rootMessage(Throwable e) {
        Throwable cursor = e;
        while (cursor instanceof InvocationTargetException && cursor.getCause() != null && cursor.getCause() != cursor) {
            cursor = cursor.getCause();
        }
        while (cursor.getCause() != null && cursor.getCause() != cursor) cursor = cursor.getCause();
        return cursor.getClass().getSimpleName() + ": " + cursor.getMessage();
    }
}

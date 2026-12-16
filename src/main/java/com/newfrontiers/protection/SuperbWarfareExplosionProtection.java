// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.protection;

import com.newfrontiers.armory.SuperbWarfareGunBridge;
import com.newfrontiers.integration.IntegrationRegistry;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.neoforged.fml.ModList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Isolated version-pinned protection layer for Superb Warfare 0.8.9.2 custom explosions.
 * Block changes are delegated to ProtectionService; entity damage remains handled by the real
 * explosion and existing entity-damage authorization. The mixin hooks validate their exact
 * target shape here at startup and fail closed for custom-explosion block mutation if invalid.
 */
public final class SuperbWarfareExplosionProtection {
    public static final String MOD_ID = IntegrationRegistry.SUPERB_WARFARE;
    public static final String SUPPORTED_VERSION = "0.8.9.2";
    private static final String CUSTOM_EXPLOSION_CLASS = "com.atsuishio.superbwarfare.tools.CustomExplosion";
    private static final Logger LOGGER = LoggerFactory.getLogger(SuperbWarfareExplosionProtection.class);

    public enum Status { ACTIVE, UNSUPPORTED_VERSION, INIT_FAILED, ABSENT }

    private static volatile Status status;
    private static volatile String detail = "";
    private static final AtomicLong blockedProtectedBlocks = new AtomicLong();
    private static final AtomicLong filteredBlockChecks = new AtomicLong();

    private SuperbWarfareExplosionProtection() {
    }

    public static synchronized void initialize() {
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
                detail = "Superb Warfare " + version + " is not supported (required " + SUPPORTED_VERSION
                        + "); custom-explosion block destruction fails closed";
                LOGGER.warn("Superb Warfare explosion protection disabled: {}", detail);
                return;
            }
            Class<?> customExplosion = Class.forName(CUSTOM_EXPLOSION_CLASS);
            if (!Explosion.class.isAssignableFrom(customExplosion)) {
                throw new NoSuchMethodException("CustomExplosion does not extend Explosion");
            }
            Method processBlockList = customExplosion.getDeclaredMethod("processBlockList", Collection.class);
            if (processBlockList.getReturnType() != void.class) {
                throw new NoSuchMethodException("CustomExplosion.processBlockList does not return void");
            }
            java.lang.reflect.Field levelField = customExplosion.getDeclaredField("level");
            if (levelField.getType() != Level.class) {
                throw new NoSuchFieldException("CustomExplosion.level is not a Level");
            }
            Class.forName("com.atsuishio.superbwarfare.entity.projectile.FastThrowableProjectile");
            Class.forName("com.atsuishio.superbwarfare.tools.CustomExplosion$Builder");
            status = Status.ACTIVE;
            detail = "Superb Warfare " + version + " custom explosion hook verified";
            LOGGER.info("Superb Warfare explosion protection active: {}", detail);
        } catch (Throwable e) {
            status = Status.INIT_FAILED;
            detail = "Superb Warfare explosion protection hook initialization failed: " + rootMessage(e)
                    + "; custom-explosion block destruction fails closed";
            LOGGER.error("Superb Warfare explosion protection disabled: {}", detail);
        }
    }

    public static boolean supportedVersion(String version) {
        return SuperbWarfareGunBridge.supportedVersion(version);
    }

    public static Status status() {
        if (status == null) initialize();
        return status;
    }

    public static String detail() {
        if (status == null) initialize();
        return detail;
    }

    public static String statusLine() {
        return "status=" + status() + " detail=" + detail()
                + " blockedBlocks=" + blockedProtectedBlocks.get()
                + " checks=" + filteredBlockChecks.get();
    }

    public static long blockedProtectedBlocks() {
        return blockedProtectedBlocks.get();
    }

    /**
     * Filters one Superb Warfare CustomExplosion block list before any destruction side effects.
     * When the version-pinned bridge cannot validate its hook, protected blocks are denied
     * conservatively (fail closed) rather than risking unprotected mutation.
     */
    public static List<BlockPos> filterCustomExplosionBlocks(Level level, Explosion explosion,
                                                              Collection<? extends BlockPos> blocks) {
        if (explosion == null || blocks == null || blocks.isEmpty()) return List.of();
        if (level == null || level.isClientSide) return new ArrayList<>(blocks);
        ProtectionService service = ProtectionService.current().orElse(null);
        if (service == null) return new ArrayList<>(blocks);
        filteredBlockChecks.addAndGet(blocks.size());
        Status currentStatus = status();
        LivingEntity indirect = explosion.getIndirectSourceEntity();
        Entity direct = explosion.getDirectSourceEntity();
        Player sourcePlayer = indirect instanceof Player player ? player
                : (direct instanceof Player player ? player : null);
        List<BlockPos> allowed = new ArrayList<>(blocks.size());
        for (BlockPos pos : blocks) {
            if (pos == null || !service.isProtected(level, pos)) {
                if (pos != null) allowed.add(pos);
                continue;
            }
            boolean authorized = currentStatus == Status.ACTIVE
                    && service.isEnvironmentalExplosionAllowed(level, pos, sourcePlayer);
            if (authorized) {
                allowed.add(pos);
            } else {
                blockedProtectedBlocks.incrementAndGet();
                service.recordBlocked(level, pos, service.claimAt(level, pos)
                        .map(ProtectionService.ClaimHit::settlementId).orElse(null),
                        currentStatus == Status.ACTIVE ? "superbwarfare_explosion_block"
                                : "superbwarfare_explosion_bridge_unverified");
            }
        }
        return allowed;
    }

    /**
     * Covers direct Level.destroyBlock mutations (including projectile impact-block destruction).
     * Protected blocks require an authorized player; non-player/unattributed direct destruction is
     * denied, matching the existing environmental explosion policy.
     */
    public static boolean shouldBlockDirectDestroyBlock(Level level, BlockPos pos, Entity actor) {
        if (level == null || level.isClientSide || pos == null) return false;
        ProtectionService service = ProtectionService.current().orElse(null);
        if (service == null || !service.isProtected(level, pos)) return false;
        Player player = actor instanceof Player p ? p : null;
        if (service.isEnvironmentalExplosionAllowed(level, pos, player)) return false;
        blockedProtectedBlocks.incrementAndGet();
        service.recordBlocked(level, pos, service.claimAt(level, pos)
                .map(ProtectionService.ClaimHit::settlementId).orElse(null),
                "superbwarfare_direct_block_destroy");
        return true;
    }

    private static String rootMessage(Throwable error) {
        Throwable cursor = error;
        while (cursor.getCause() != null && cursor.getCause() != cursor) cursor = cursor.getCause();
        return cursor.getClass().getSimpleName() + ": " + cursor.getMessage();
    }
}

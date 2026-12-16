// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.protection;

import com.newfrontiers.lifecycle.SettlementLifecycleRecord;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.warfare.FactionCombatRuntime;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Optional WorldEdit adapter. It references WorldEdit only through reflection, verifies the
 * supported 7.3.8 NeoForge 1.21.1 API shape before registering, and wraps EditSession extents to
 * reject mutations of protected settlement assets before block changes are committed.
 */
public final class WorldEditAdapter {
    private static final Logger LOGGER = LoggerFactory.getLogger(WorldEditAdapter.class);
    public static final String SUPPORTED_VERSION = "7.3.8";
    private static final String EVENT_CLASS = "com.sk89q.worldedit.event.extent.EditSessionEvent";
    private static final String EXTENT_CLASS = "com.sk89q.worldedit.extent.Extent";
    private static final String METHOD_HANDLER_CLASS = "com.sk89q.worldedit.util.eventbus.MethodEventHandler";
    private static final String PRIORITY_CLASS = "com.sk89q.worldedit.util.eventbus.EventHandler$Priority";

    public enum Status {
        ABSENT, ACTIVE, UNSUPPORTED_VERSION, INIT_FAILED
    }

    private static WorldEditAdapter current;

    private final ProtectionService protection;
    private final MinecraftServer server;
    private final Status status;
    private final String detail;
    private final AtomicInteger blockedEdits = new AtomicInteger();
    private final AtomicInteger allowedAdminEdits = new AtomicInteger();

    private WorldEditAdapter(ProtectionService protection, MinecraftServer server, Status status, String detail) {
        this.protection = protection;
        this.server = server;
        this.status = status;
        this.detail = detail;
    }

    public static WorldEditAdapter start(ProtectionService protection, MinecraftServer server,
                                         String detectedVersion, ClassLoader classLoader) {
        if (detectedVersion == null || detectedVersion.isBlank()) {
            WorldEditAdapter adapter = new WorldEditAdapter(protection, server, Status.ABSENT,
                    "WorldEdit mod not detected; core protection active without optional adapter");
            current = adapter;
            return adapter;
        }
        if (!isSupportedVersion(detectedVersion)) {
            WorldEditAdapter adapter = new WorldEditAdapter(protection, server, Status.UNSUPPORTED_VERSION,
                    "WorldEdit version '" + detectedVersion + "' is not verified; supported=" + SUPPORTED_VERSION
                            + "; adapter not registered; core protection remains active");
            current = adapter;
            LOGGER.warn(adapter.detail);
            return adapter;
        }
        try {
            WorldEditAdapter adapter = new WorldEditAdapter(protection, server, Status.INIT_FAILED,
                    "WorldEdit adapter initialization started");
            adapter.attach(classLoader);
            current = adapter;
            return adapter;
        } catch (Throwable e) {
            String message = "WorldEdit adapter initialization failed: " + e.getClass().getSimpleName()
                    + ": " + e.getMessage() + "; core protection remains active";
            WorldEditAdapter adapter = new WorldEditAdapter(protection, server, Status.INIT_FAILED, message);
            current = adapter;
            LOGGER.error(message);
            return adapter;
        }
    }

    public static WorldEditAdapter start(ProtectionService protection, MinecraftServer server,
                                         String detectedVersion) {
        return start(protection, server, detectedVersion, WorldEditAdapter.class.getClassLoader());
    }

    public static WorldEditAdapter current() {
        return current;
    }

    public static void clear() {
        current = null;
    }

    public static boolean isSupportedVersion(String version) {
        if (version == null) return false;
        String normalized = version.trim();
        if (normalized.startsWith("v")) normalized = normalized.substring(1);
        int space = normalized.indexOf(' ');
        if (space > 0) normalized = normalized.substring(0, space);
        return normalized.equals(SUPPORTED_VERSION)
                || normalized.startsWith(SUPPORTED_VERSION + "+")
                || normalized.startsWith(SUPPORTED_VERSION + "-");
    }

    private void attach(ClassLoader classLoader) throws Exception {
        Class<?> eventClass = Class.forName(EVENT_CLASS, false, classLoader);
        Class<?> extentClass = Class.forName(EXTENT_CLASS, false, classLoader);
        Class<?> methodHandlerClass = Class.forName(METHOD_HANDLER_CLASS, false, classLoader);
        Class<?> priorityClass = Class.forName(PRIORITY_CLASS, false, classLoader);
        Class<?> worldEditClass = Class.forName("com.sk89q.worldedit.WorldEdit", false, classLoader);
        Class<?> eventBusClass = Class.forName("com.sk89q.worldedit.util.eventbus.EventBus", false, classLoader);
        Class<?> eventHandlerClass = Class.forName("com.sk89q.worldedit.util.eventbus.EventHandler",
                false, classLoader);
        if (!extentClass.isInterface()) throw new IllegalStateException("WorldEdit Extent is not an interface");
        eventClass.getMethod("getExtent");
        eventClass.getMethod("setExtent", extentClass);
        eventClass.getMethod("getActor");
        eventClass.getMethod("getWorld");
        eventClass.getMethod("getStage");
        Object instance = worldEditClass.getMethod("getInstance").invoke(null);
        if (instance == null) throw new IllegalStateException("WorldEdit instance is not initialized");
        Object eventBus = worldEditClass.getMethod("getEventBus").invoke(instance);
        if (eventBus == null || !eventBusClass.isInstance(eventBus)) {
            throw new IllegalStateException("WorldEdit event bus unavailable");
        }
        Object priority = null;
        for (Object constant : priorityClass.getEnumConstants()) {
            if ("VERY_EARLY".equals(String.valueOf(constant))) priority = constant;
        }
        if (priority == null) throw new IllegalStateException("WorldEdit EventHandler.Priority unavailable");
        Method listenerMethod = WorldEditAdapter.class.getMethod("handleEditSession", Object.class);
        Constructor<?> handlerConstructor = methodHandlerClass.getConstructor(priorityClass, Object.class, Method.class);
        Object handler = handlerConstructor.newInstance(priority, this, listenerMethod);
        eventBusClass.getMethod("subscribe", Class.class, eventHandlerClass).invoke(eventBus, eventClass, handler);
        setResolved(Status.ACTIVE, "WorldEdit " + SUPPORTED_VERSION + " optional adapter registered via "
                + "EditSessionEvent/Extent reflection; protected-cell edits rejected before dispatch");
        LOGGER.info("WorldEdit optional adapter active: version={} API=EditSessionEvent/Extent", SUPPORTED_VERSION);
    }

    private volatile Status resolvedStatus = null;
    private volatile String resolvedDetail = "";

    private void setResolved(Status status, String detail) {
        this.resolvedStatus = status;
        this.resolvedDetail = detail;
    }

    public Status status() {
        return resolvedStatus == null ? status : resolvedStatus;
    }

    public String detail() {
        return resolvedStatus == null ? detail : resolvedDetail;
    }

    public int blockedEdits() { return blockedEdits.get(); }
    public int allowedAdminEdits() { return allowedAdminEdits.get(); }

    private static volatile boolean actorDiagnosticLogged;

    /** Reflection-dispatched WorldEdit event listener; parameter is Object to avoid hard references. */
    public void handleEditSession(Object event) {
        try {
            if (event == null || protection == null) return;
            Object stage = event.getClass().getMethod("getStage").invoke(event);
            if (!"BEFORE_CHANGE".equals(String.valueOf(stage))) return;
            Object world = event.getClass().getMethod("getWorld").invoke(event);
            Object actor = event.getClass().getMethod("getActor").invoke(event);
            Object extent = event.getClass().getMethod("getExtent").invoke(event);
            if (extent == null) return;
            Class<?> extentClass = Class.forName(EXTENT_CLASS, false, extent.getClass().getClassLoader());
            ActorIdentity actorIdentity = resolveActor(actor);
            Object proxy = Proxy.newProxyInstance(extentClass.getClassLoader(), new Class<?>[] {extentClass},
                    new ExtentGuard(extent, world, actorIdentity));
            event.getClass().getMethod("setExtent", extentClass).invoke(event, proxy);
        } catch (Throwable e) {
            LOGGER.debug("WorldEdit EditSessionEvent wrapping failed: {}", e.getMessage());
        }
    }

    private record ActorIdentity(UUID playerId, String name, boolean console, boolean adminPermission) {
    }

    private Object callPublicActorMethod(Object actor, String ownerName, String method, Class<?>[] types,
                                         Object... args) throws Exception {
        Class<?> owner = Class.forName(ownerName, false, actor.getClass().getClassLoader());
        return owner.getMethod(method, types).invoke(actor, args);
    }

    private ActorIdentity resolveActor(Object actor) {
        if (actor == null) {
            if (!actorDiagnosticLogged) {
                actorDiagnosticLogged = true;
                LOGGER.warn("WorldEdit EditSessionEvent actor was null; admin edits require an attributable actor");
            }
            return new ActorIdentity(null, "", false, false);
        }
        UUID playerId = null;
        String name = "";
        boolean console = false;
        boolean adminPermission = false;
        try {
            Object nameValue = callPublicActorMethod(actor, "com.sk89q.worldedit.extension.platform.Actor",
                    "getName", new Class<?>[0]);
            name = nameValue == null ? "" : nameValue.toString();
            boolean isPlayer = Boolean.TRUE.equals(callPublicActorMethod(actor,
                    "com.sk89q.worldedit.extension.platform.Actor", "isPlayer", new Class<?>[0]));
            if (isPlayer) {
                Object uuid = callPublicActorMethod(actor, "com.sk89q.worldedit.util.Identifiable",
                        "getUniqueId", new Class<?>[0]);
                if (uuid instanceof UUID u) playerId = u;
            } else {
                String lower = name.toLowerCase(java.util.Locale.ROOT);
                console = lower.contains("console") || lower.contains("server") || lower.contains("rcon");
            }
            try {
                Object result = callPublicActorMethod(actor, "com.sk89q.worldedit.util.auth.Subject",
                        "hasPermission", new Class<?>[] {String.class}, "newfrontiers.admin");
                adminPermission = Boolean.TRUE.equals(result);
            } catch (NoSuchMethodException e) {
                adminPermission = console;
            }
        } catch (Throwable e) {
            if (!actorDiagnosticLogged) {
                actorDiagnosticLogged = true;
                LOGGER.warn("WorldEdit actor reflection failed class={} error={}",
                        actor.getClass().getName(), e.toString());
            }
        }
        return new ActorIdentity(playerId, name, console, adminPermission);
    }

    private final class ExtentGuard implements InvocationHandler {
        private final Object delegate;
        private final Object worldObject;
        private final ActorIdentity actor;

        private ExtentGuard(Object delegate, Object worldObject, ActorIdentity actor) {
            this.delegate = delegate;
            this.worldObject = worldObject;
            this.actor = actor;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            String name = method.getName();
            if (method.getDeclaringClass() == Object.class) {
                if (name.equals("hashCode")) return System.identityHashCode(proxy);
                if (name.equals("equals")) return proxy == args[0];
                if (name.equals("toString")) return "NewFrontiersWorldEditExtent(" + delegate + ")";
            }
            if (isMutating(name) && args != null && args.length > 0) {
                int[] xyz = positionOf(method, args);
                if (xyz != null) {
                    ServerLevel level = resolveLevel();
                    if (level == null) {
                        if (!isAuthorizedActor(null)) {
                            blockedEdits.incrementAndGet();
                            return defaultValue(method.getReturnType());
                        }
                    } else {
                        BlockPos pos = new BlockPos(xyz[0], xyz[1], xyz[2]);
                        Optional<ProtectionService.ClaimHit> hit = protection.claimAt(level, pos);
                        if (hit.isPresent() && !isAuthorizedActor(hit.get().settlementId())) {
                            blockedEdits.incrementAndGet();
                            protection.recordBlocked(level, pos, hit.get().settlementId(),
                                    "worldedit:" + name + ":actor=" + actor.name());
                            return defaultValue(method.getReturnType());
                        }
                        if (hit.isPresent()) {
                            boolean consoleAdmin = actor.console && actor.adminPermission;
                            boolean playerAdmin = actor.playerId != null && actor.adminPermission
                                    && protection.isAuthorizedAdminId(actor.playerId, actor.adminPermission);
                            if (consoleAdmin || playerAdmin) {
                                allowedAdminEdits.incrementAndGet();
                                protection.recordAdminBypassActor(
                                        actor.playerId != null ? actor.playerId.toString() : actor.name(),
                                        hit.get().settlementId(), "worldedit:" + name);
                            }
                        }
                    }
                }
            }
            try {
                return method.invoke(delegate, args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }

        private boolean isAuthorizedActor(UUID settlementId) {
            if (settlementId == null) {
                if (actor.console && actor.adminPermission) return true;
                return protection.isAuthorizedAdminId(actor.playerId, actor.adminPermission);
            }
            if (actor.console && actor.adminPermission) return true;
            return protection.isAuthorizedId(actor.playerId, settlementId, actor.adminPermission);
        }

        private ServerLevel resolveLevel() {
            if (worldObject == null) return null;
            try {
                Object result = worldObject.getClass().getMethod("getWorld").invoke(worldObject);
                if (result instanceof ServerLevel level) return level;
            } catch (Throwable ignored) {
            }
            if (worldObject instanceof ServerLevel level) return level;
            return null;
        }
    }

    private static boolean isMutating(String name) {
        return name.equals("setBlock") || name.equals("setBiome") || name.equals("createEntity")
                || name.equals("clearContainerBlockContents") || name.equals("simulateBlockMine")
                || name.equals("dropItem");
    }

    private static int[] positionOf(Method method, Object[] args) {
        Object first = args[0];
        try {
            if (first != null) {
                int x = intMethod(first, "getX", "getBlockX");
                int z = intMethod(first, "getZ", "getBlockZ");
                int y;
                try {
                    y = intMethod(first, "getY", "getBlockY");
                } catch (Throwable ignored) {
                    y = 64;
                }
                return new int[] {x, y, z};
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static int intMethod(Object target, String... candidates) throws Exception {
        for (String name : candidates) {
            try {
                Object value = target.getClass().getMethod(name).invoke(target);
                if (value instanceof Number n) return n.intValue();
            } catch (NoSuchMethodException ignored) {
            }
        }
        throw new NoSuchMethodException("no coordinate getter on " + target.getClass().getName());
    }

    private static Object defaultValue(Class<?> type) {
        if (type == boolean.class) return false;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == double.class) return 0.0D;
        if (type == float.class) return 0.0F;
        if (type == short.class) return (short) 0;
        if (type == byte.class) return (byte) 0;
        if (type == char.class) return '\0';
        return null;
    }

    public String statusLine() {
        return "status=" + status() + " blockedEdits=" + blockedEdits.get()
                + " allowedAdminEdits=" + allowedAdminEdits.get() + " detail=" + detail();
    }
}

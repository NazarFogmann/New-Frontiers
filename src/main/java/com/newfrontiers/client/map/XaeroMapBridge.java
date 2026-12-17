// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.client.map;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.cartography.FactionVisuals;
import com.newfrontiers.cartography.MapMarker;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.fml.ModList;

/**
 * Reflection-only optional Xaero integration. No Xaero type is referenced at compile time and
 * every supported version/API is verified before use; failures disable only this adapter.
 */
public final class XaeroMapBridge {
    public static final String SUPPORTED_MINIMAP_VERSION = "26.6.0";
    public static final String SUPPORTED_WORLDMAP_VERSION = "1.47.0";
    private static final ResourceLocation ORIGIN =
            ResourceLocation.fromNamespaceAndPath(NewFrontiers.MODID, "settlement_markers");

    public enum Status { ABSENT, ACTIVE, UNSUPPORTED_VERSION, INIT_FAILED }

    public record Detection(boolean minimapPresent, String minimapVersion, Status minimapStatus,
                            boolean worldMapPresent, String worldMapVersion, Status worldMapStatus,
                            String error) {
        public String minimapLabel() {
            return minimapPresent ? minimapVersion + "(" + minimapStatus + ")" : "ABSENT";
        }
        public String worldMapLabel() {
            return worldMapPresent ? worldMapVersion + "(" + worldMapStatus + ")" : "ABSENT";
        }
    }

    private static volatile Detection detection;
    private static Object registeredProcessor;
    private static Object registeredHighlighter;
    private static String worldMapError = "";
    private static String minimapError = "";
    private static long waypointSyncCount;
    private static long waypointErrorCount;

    private XaeroMapBridge() {
    }

    public static Detection detect() {
        Detection current = detection;
        if (current != null) return current;
        synchronized (XaeroMapBridge.class) {
            if (detection != null) return detection;
            detection = detectInternal();
            NewFrontiers.LOGGER.info("Map integration detection: minimap={} worldMap={}",
                    detection.minimapLabel(), detection.worldMapLabel());
            return detection;
        }
    }

    private static Detection detectInternal() {
        String minimapVersion = modVersion("xaerominimap");
        String worldMapVersion = modVersion("xaeroworldmap");
        boolean minimapPresent = minimapVersion != null;
        boolean worldMapPresent = worldMapVersion != null;
        Status minimapStatus = Status.ABSENT;
        Status worldMapStatus = Status.ABSENT;
        if (minimapPresent) {
            minimapStatus = !isSupportedVersion(minimapVersion, SUPPORTED_MINIMAP_VERSION)
                    ? Status.UNSUPPORTED_VERSION
                    : verifyMinimapApi() ? Status.ACTIVE : Status.INIT_FAILED;
            if (minimapStatus == Status.UNSUPPORTED_VERSION) {
                minimapError = "Xaero Minimap " + minimapVersion + " unsupported (supported "
                        + SUPPORTED_MINIMAP_VERSION + ")";
                NewFrontiers.LOGGER.warn(minimapError);
            } else if (minimapStatus == Status.INIT_FAILED) {
                NewFrontiers.LOGGER.warn("Xaero Minimap API initialization failed: {}", minimapError);
            }
        }
        if (worldMapPresent) {
            worldMapStatus = !isSupportedVersion(worldMapVersion, SUPPORTED_WORLDMAP_VERSION)
                    ? Status.UNSUPPORTED_VERSION
                    : verifyWorldMapApi() ? Status.ACTIVE : Status.INIT_FAILED;
            if (worldMapStatus == Status.UNSUPPORTED_VERSION) {
                worldMapError = "Xaero World Map " + worldMapVersion + " unsupported (supported "
                        + SUPPORTED_WORLDMAP_VERSION + ")";
                NewFrontiers.LOGGER.warn(worldMapError);
            } else if (worldMapStatus == Status.INIT_FAILED) {
                NewFrontiers.LOGGER.warn("Xaero World Map API initialization failed: {}", worldMapError);
            }
        }
        String error = "";
        if (!minimapError.isBlank()) error = minimapError;
        if (!worldMapError.isBlank()) error += (error.isBlank() ? "" : "; ") + worldMapError;
        return new Detection(minimapPresent, minimapVersion == null ? "" : minimapVersion, minimapStatus,
                worldMapPresent, worldMapVersion == null ? "" : worldMapVersion, worldMapStatus, error);
    }

    public static void resetDetection() {
        synchronized (XaeroMapBridge.class) {
            detection = null;
            registeredProcessor = null;
            registeredHighlighter = null;
            worldMapError = "";
            minimapError = "";
        }
    }

    private static String modVersion(String modId) {
        return ModList.get().getModContainerById(modId)
                .map(container -> container.getModInfo().getVersion().toString()).orElse(null);
    }

    public static boolean isSupportedVersion(String detected, String supported) {
        if (detected == null || supported == null) return false;
        String value = detected.trim();
        if (value.startsWith("v")) value = value.substring(1);
        int space = value.indexOf(' ');
        if (space > 0) value = value.substring(0, space);
        return value.equals(supported) || value.startsWith(supported + "+") || value.startsWith(supported + "-");
    }

    private static boolean verifyMinimapApi() {
        try {
            Class<?> modules = Class.forName("xaero.hud.minimap.BuiltInHudModules");
            Field minimap = modules.getField("MINIMAP");
            if (minimap.get(null) == null) return true; // module field may be initialized later
            Class<?> hudModule = Class.forName("xaero.hud.module.HudModule");
            hudModule.getMethod("getCurrentSession");
            Class<?> session = Class.forName("xaero.hud.minimap.module.MinimapSession");
            session.getMethod("getWorldManager");
            Class<?> manager = Class.forName("xaero.hud.minimap.world.MinimapWorldManager");
            manager.getMethod("getCurrentWorld");
            Class<?> world = Class.forName("xaero.hud.minimap.world.MinimapWorld");
            world.getMethod("getContainer");
            Class<?> container = Class.forName("xaero.hud.minimap.world.container.MinimapWorldContainer");
            container.getMethod("getThirdPartyWaypointManager");
            Class<?> thirdParty = Class.forName("xaero.hud.minimap.waypoint.thirdparty.ThirdPartyWaypointManager");
            thirdParty.getMethod("get", ResourceLocation.class);
            Class<?> group = Class.forName("xaero.hud.minimap.waypoint.thirdparty.ThirdPartyWaypoints");
            group.getMethod("clear");
            Class<?> waypoint = Class.forName("xaero.common.minimap.waypoints.Waypoint");
            group.getMethod("add", String.class, waypoint);
            waypoint.getConstructor(int.class, int.class, int.class, String.class, String.class, int.class);
            Class.forName("xaero.common.minimap.waypoints.WaypointVisibilityType");
            return true;
        } catch (Throwable e) {
            minimapError = e.getClass().getSimpleName() + ": " + e.getMessage();
            return false;
        }
    }

    private static boolean verifyWorldMapApi() {
        try {
            Class<?> session = Class.forName("xaero.map.WorldMapSession");
            session.getMethod("getCurrentSession");
            Class<?> processor = Class.forName("xaero.map.MapProcessor");
            processor.getMethod("getHighlighterRegistry");
            processor.getMethod("getMapWorld");
            Class<?> registry = Class.forName("xaero.map.highlight.HighlighterRegistry");
            Class<?> abstractHighlighter = Class.forName("xaero.map.highlight.AbstractHighlighter");
            Class.forName("xaero.map.highlight.ChunkHighlighter");
            registry.getMethod("register", abstractHighlighter);
            registry.getMethod("getHighlighters");
            Class<?> mapWorld = Class.forName("xaero.map.world.MapWorld");
            mapWorld.getMethod("clearAllCachedHighlightHashes");
            return true;
        } catch (Throwable e) {
            worldMapError = e.getClass().getSimpleName() + ": " + e.getMessage();
            return false;
        }
    }

    public static boolean syncWaypoints(String dimensionId, List<MapMarker> markers) {
        Detection current = detect();
        if (current.minimapStatus() != Status.ACTIVE) return false;
        try {
            Object module = Class.forName("xaero.hud.minimap.BuiltInHudModules")
                    .getField("MINIMAP").get(null);
            if (module == null) return false;
            Object session = invoke(Object.class, module, "getCurrentSession");
            if (session == null) return false;
            Object worldManager = invoke(Object.class, session, "getWorldManager");
            if (worldManager == null) return false;
            Object world = invoke(Object.class, worldManager, "getCurrentWorld");
            if (world == null) return false;
            Object container = invoke(Object.class, world, "getContainer");
            if (container == null) return false;
            Object manager = invoke(Object.class, container, "getThirdPartyWaypointManager");
            if (manager == null) return false;
            Object group = invoke(Object.class, manager, "get", new Class<?>[] {ResourceLocation.class}, ORIGIN);
            if (group == null) return false;
            ClassLoader loader = group.getClass().getClassLoader();
            Class<?> waypointClass = Class.forName("xaero.common.minimap.waypoints.Waypoint", false, loader);
            Class<?> visibilityClass = Class.forName("xaero.common.minimap.waypoints.WaypointVisibilityType",
                    false, loader);
            Object global = null;
            for (Object constant : visibilityClass.getEnumConstants()) {
                if ("GLOBAL".equals(String.valueOf(constant))) global = constant;
            }
            int visibilityOrdinal = global == null ? 0 : ((Enum<?>) global).ordinal();
            Method setVisibility = waypointClass.getMethod("setVisibilityType", int.class);
            Method add = group.getClass().getMethod("add", String.class, waypointClass);
            java.lang.reflect.Constructor<?> ctor = waypointClass.getConstructor(int.class, int.class, int.class,
                    String.class, String.class, int.class);
            invoke(Object.class, group, "clear");
            List<MapMarker> sorted = new ArrayList<>(markers == null ? List.of() : markers);
            sorted.sort(Comparator.comparing(m -> m.settlementId().toString()));
            for (MapMarker marker : sorted) {
                if (!marker.dimensionId().equals(dimensionId)) continue;
                int colorIndex = FactionVisuals.waypointColorIndex(marker.factionId());
                String symbol = marker.symbol();
                boolean railway = MapMarker.CATEGORY_RAILWAY.equals(marker.category());
                String waypointName = MapMarker.CATEGORY_PRODUCTION.equals(marker.category()) || railway
                        ? marker.tooltip() : marker.name();
                Object waypoint = ctor.newInstance(marker.x(), marker.y(), marker.z(), waypointName, symbol, colorIndex);
                setVisibility.invoke(waypoint, visibilityOrdinal);
                String keyPrefix = railway ? "nf_rail_"
                        : MapMarker.CATEGORY_PRODUCTION.equals(marker.category())
                                ? "production:" : "settlement:";
                add.invoke(group, keyPrefix + marker.settlementId(), waypoint);
                waypointSyncCount++;
            }
            return true;
        } catch (Throwable e) {
            waypointErrorCount++;
            if (waypointErrorCount <= 3) {
                NewFrontiers.LOGGER.warn("Xaero Minimap waypoint sync failed: {}", rootMessage(e));
            }
            return false;
        }
    }

    public static boolean ensureWorldMapHighlighter(XaeroBorderHighlighter border) {
        Detection current = detect();
        if (current.worldMapStatus() != Status.ACTIVE) return false;
        try {
            Object session = Class.forName("xaero.map.WorldMapSession")
                    .getMethod("getCurrentSession").invoke(null);
            if (session == null) return false;
            Object processor = invoke(Object.class, session, "getMapProcessor");
            if (processor == null) return false;
            if (processor == registeredProcessor && registeredHighlighter != null) return true;
            Object registry = invoke(Object.class, processor, "getHighlighterRegistry");
            if (registry == null) return false;
            Object highlighter = XaeroHighlighterClassGenerator.create(border);
            Class<?> abstractClass = Class.forName("xaero.map.highlight.AbstractHighlighter", false,
                    highlighter.getClass().getClassLoader());
            Method register = registry.getClass().getMethod("register", abstractClass);
            try {
                register.invoke(registry, highlighter);
            } catch (InvocationTargetException invocation) {
                if (!(invocation.getCause() instanceof UnsupportedOperationException)) throw invocation;
                // Xaero calls HighlighterRegistry.end() during session creation, making the visible
                // list unmodifiable. Restore a modifiable list copy and re-register once.
                Field field = findField(registry.getClass(), "highlighters");
                field.setAccessible(true);
                Object currentListValue = field.get(registry);
                if (!(currentListValue instanceof List<?> currentList) || currentList.contains(highlighter)) {
                    throw invocation;
                }
                ArrayList<Object> modifiable = new ArrayList<>(currentList);
                if (!modifiable.contains(highlighter)) modifiable.add(highlighter);
                field.set(registry, modifiable);
                Object registeredList = field.get(registry);
                if (!(registeredList instanceof List<?> rl) || !rl.contains(highlighter)) {
                    throw new IllegalStateException("highlighter registry replacement failed");
                }
            }
            registeredProcessor = processor;
            registeredHighlighter = highlighter;
            invalidateWorldMapHighlights();
            NewFrontiers.LOGGER.info("Xaero World Map faction border highlighter registered");
            return true;
        } catch (Throwable e) {
            String message = rootMessage(e);
            if (!message.equals(worldMapError)) {
                worldMapError = message;
                NewFrontiers.LOGGER.warn("Xaero World Map highlighter registration failed: {}", message, e);
            }
            return false;
        }
    }

    private static Field findField(Class<?> type, String name) throws NoSuchFieldException {
        Class<?> cursor = type;
        while (cursor != null) {
            try {
                return cursor.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                cursor = cursor.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name);
    }

    public static void invalidateWorldMapHighlights() {
        Object processor = registeredProcessor;
        if (processor == null) return;
        try {
            Object mapWorld = invoke(Object.class, processor, "getMapWorld");
            if (mapWorld == null) return;
            invoke(Object.class, mapWorld, "clearAllCachedHighlightHashes");
            Object dimensions = invoke(Object.class, mapWorld, "getDimensionsList");
            if (!(dimensions instanceof List<?> dims)) return;
            ClassLoader loader = processor.getClass().getClassLoader();
            Class<?> mapRegionClass = Class.forName("xaero.map.region.MapRegion", false, loader);
            Class<?> preparerClass = Class.forName("xaero.map.highlight.MapRegionHighlightsPreparer",
                    false, loader);
            Class<?> mapTileChunkClass = Class.forName("xaero.map.region.MapTileChunk", false, loader);
            Class<?> leafTextureClass = Class.forName("xaero.map.region.texture.LeafRegionTexture",
                    false, loader);
            Object preparer = invoke(Object.class, processor, "getMapRegionHighlightsPreparer");
            Method prepare = preparerClass.getMethod("prepare", mapRegionClass, boolean.class);
            Method getChunk = mapRegionClass.getMethod("getChunk", int.class, int.class);
            Method getLeafTexture = mapTileChunkClass.getMethod("getLeafTexture");
            Method hasHadTerrain = mapTileChunkClass.getMethod("hasHadTerrain");
            Method hasHighlightsIfUndiscovered = mapTileChunkClass.getMethod("hasHighlightsIfUndiscovered");
            Method requestUpload = leafTextureClass.getMethod("requestHighlightOnlyUpload");
            for (Object dimension : new ArrayList<>(dims)) {
                Object layered = invoke(Object.class, dimension, "getLayeredMapRegions");
                if (layered == null) continue;
                Object loaded = invoke(Object.class, layered, "getLoadedListUnsynced");
                if (!(loaded instanceof List<?> regions)) continue;
                for (Object region : new ArrayList<>(regions)) {
                    if (!mapRegionClass.isInstance(region)) continue;
                    prepare.invoke(preparer, region, false);
                    for (int chunkX = 0; chunkX < 8; chunkX++) {
                        for (int chunkZ = 0; chunkZ < 8; chunkZ++) {
                            Object chunk = getChunk.invoke(region, chunkX, chunkZ);
                            if (chunk == null
                                    || (!Boolean.TRUE.equals(hasHadTerrain.invoke(chunk))
                                    && !Boolean.TRUE.equals(hasHighlightsIfUndiscovered.invoke(chunk)))) continue;
                            Object leaf = getLeafTexture.invoke(chunk);
                            if (leaf != null) requestUpload.invoke(leaf);
                        }
                    }
                }
            }
        } catch (Throwable e) {
            NewFrontiers.LOGGER.debug("Xaero World Map highlight invalidation failed: {}", rootMessage(e));
        }
    }

    public static void clearWaypoints() {
        Detection current = detect();
        if (current.minimapStatus() != Status.ACTIVE) return;
        try {
            Object module = Class.forName("xaero.hud.minimap.BuiltInHudModules")
                    .getField("MINIMAP").get(null);
            if (module == null) return;
            Object session = invoke(Object.class, module, "getCurrentSession");
            if (session == null) return;
            Object worldManager = invoke(Object.class, session, "getWorldManager");
            Object world = worldManager == null ? null : invoke(Object.class, worldManager, "getCurrentWorld");
            Object container = world == null ? null : invoke(Object.class, world, "getContainer");
            Object manager = container == null ? null : invoke(Object.class, container, "getThirdPartyWaypointManager");
            if (manager == null) return;
            Object group = invoke(Object.class, manager, "get", new Class<?>[] {ResourceLocation.class}, ORIGIN);
            if (group != null) invoke(Object.class, group, "clear");
        } catch (Throwable ignored) {
        }
    }

    public static long waypointSyncCount() {
        return waypointSyncCount;
    }

    public static long waypointErrorCount() {
        return waypointErrorCount;
    }

    private static Object invoke(Class<?> ignored, Object target, String method, Class<?>[] types,
                                 Object... args) throws Exception {
        try {
            Method m = target.getClass().getMethod(method, types);
            try {
                m.setAccessible(true);
            } catch (RuntimeException ignoredAccess) {
            }
            return m.invoke(target, args);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            throw new RuntimeException(cause);
        }
    }

    private static Object invoke(Class<?> ignored, Object target, String method) throws Exception {
        return invoke(ignored, target, method, new Class<?>[0]);
    }

    private static String rootMessage(Throwable e) {
        Throwable cursor = e;
        while (cursor.getCause() != null && cursor.getCause() != cursor) cursor = cursor.getCause();
        return cursor.getClass().getSimpleName() + ": " + cursor.getMessage();
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.client.map;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.cartography.ClientMapCache;
import com.newfrontiers.cartography.MapMarker;
import com.newfrontiers.network.MapNetwork;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/** Client-only optional Xaero synchronization. Loaded only on the physical client. */
@EventBusSubscriber(modid = NewFrontiers.MODID, value = Dist.CLIENT)
public final class ClientMapIntegration {
    private static final XaeroBorderHighlighter BORDER_HIGHLIGHTER = new XaeroBorderHighlighter();
    private static final int RESYNC_REQUEST_INTERVAL_TICKS = 20;
    private static final int INITIAL_SYNC_REQUEST_INTERVAL_TICKS = 40;
    private static int ticks;
    private static int lastSyncRequestTick = -1000;
    private static long lastHighlightedRevision = Long.MIN_VALUE;
    private static long lastCacheRevision = Long.MIN_VALUE;
    private static int lastCacheMarkers = -1;
    private static int lastCacheProductionMarkers = -1;
    private static String lastWaypointKey = "";
    private static String lastCapabilities = "";
    private static boolean hadPlayer;

    private ClientMapIntegration() {
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        ticks++;
        if (mc.player == null || mc.level == null) {
            hadPlayer = false;
            return;
        }
        XaeroMapBridge.Detection detection = XaeroMapBridge.detect();
        String capabilities = detection.minimapLabel() + "|" + detection.worldMapLabel();
        if (!capabilities.equals(lastCapabilities)) {
            lastCapabilities = capabilities;
            MapNetwork.sendClientStatus(new MapNetwork.ClientStatusPayload(detection.minimapPresent(),
                    detection.minimapVersion(), detection.worldMapPresent(), detection.worldMapVersion(),
                    detection.minimapStatus().name(), detection.worldMapStatus().name()));
            NewFrontiers.LOGGER.info("New Frontiers map client capabilities: minimap={} worldMap={}",
                    detection.minimapLabel(), detection.worldMapLabel());
        }
        if (!hadPlayer) {
            hadPlayer = true;
            MapNetwork.sendSyncRequest(ClientMapCache.revision());
            lastSyncRequestTick = ticks;
        }
        if (ClientMapCache.resyncNeeded()
                && ticks - lastSyncRequestTick >= RESYNC_REQUEST_INTERVAL_TICKS) {
            // Keep the flag until a transfer is APPLIED; retry bounded so a server-cooldown drop is not lost.
            MapNetwork.sendSyncRequest(ClientMapCache.revision());
            lastSyncRequestTick = ticks;
        } else if (ClientMapCache.revision() < 0
                && ticks - lastSyncRequestTick >= INITIAL_SYNC_REQUEST_INTERVAL_TICKS) {
            MapNetwork.sendSyncRequest(ClientMapCache.revision());
            lastSyncRequestTick = ticks;
        }

        long cacheRevision = ClientMapCache.revision();
        if (cacheRevision >= 0L && cacheRevision != lastCacheRevision) {
            lastCacheRevision = cacheRevision;
            List<MapMarker> cached = List.copyOf(ClientMapCache.markerMap().values());
            int production = (int) cached.stream()
                    .filter(marker -> MapMarker.CATEGORY_PRODUCTION.equals(marker.category())).count();
            if (cached.size() != lastCacheMarkers || production != lastCacheProductionMarkers) {
                NewFrontiers.LOGGER.info("Client map cache updated: revision={} markers={} productionMarkers={}",
                        cacheRevision, cached.size(), production);
                lastCacheMarkers = cached.size();
                lastCacheProductionMarkers = production;
            }
        }

        BORDER_HIGHLIGHTER.refresh();
        if (detection.worldMapStatus() == XaeroMapBridge.Status.ACTIVE) {
            boolean ready = XaeroMapBridge.ensureWorldMapHighlighter(BORDER_HIGHLIGHTER);
            if (ready && lastHighlightedRevision != BORDER_HIGHLIGHTER.revision()) {
                lastHighlightedRevision = BORDER_HIGHLIGHTER.revision();
                XaeroMapBridge.invalidateWorldMapHighlights();
            }
        }

        if (detection.minimapStatus() == XaeroMapBridge.Status.ACTIVE && ClientMapCache.revision() >= 0) {
            String dimensionId = mc.level.dimension().location().toString();
            String key = ClientMapCache.revision() + "|" + dimensionId;
            if (!key.equals(lastWaypointKey) || ticks % 100 == 0) {
                List<MapMarker> markers = ClientMapCache.markersForDimension(dimensionId);
                if (XaeroMapBridge.syncWaypoints(dimensionId, markers)) {
                    if (!key.equals(lastWaypointKey)) {
                        NewFrontiers.LOGGER.info("Synced {} map marker(s) to Xaero for dimension {} at revision {}",
                                markers.size(), dimensionId, ClientMapCache.revision());
                    }
                    lastWaypointKey = key;
                }
            }
        }
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        ClientMapCache.reset();
        XaeroMapBridge.clearWaypoints();
        XaeroMapBridge.resetDetection();
        lastHighlightedRevision = Long.MIN_VALUE;
        lastCacheRevision = Long.MIN_VALUE;
        lastCacheMarkers = -1;
        lastCacheProductionMarkers = -1;
        lastWaypointKey = "";
        lastCapabilities = "";
        lastSyncRequestTick = -1000;
        hadPlayer = false;
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.cartography;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Client-side authoritative map cache. This class has no Xaero or Minecraft client references so
 * it is safe to unit-test and to load in common code; rendering adapters only read its immutable
 * state.
 */
public final class ClientMapCache {
    public static final int MAX_PAGE_BYTES = 12000;
    public static final int MAX_PAGES = 256;
    public static final long SNAPSHOT_TIMEOUT_MS = 30_000L;

    public enum Result {
        ACCEPTED, APPLIED, IGNORED_STALE_OR_DUPLICATE, REJECTED_RESYNC
    }

    private static final class PendingSnapshot {
        final UUID transferId;
        final long revision;
        final int pageCount;
        final int totalBytes;
        final int crc32;
        final long startedMs;
        final byte[] buffer;
        int nextPage;
        int written;
        PendingSnapshot(UUID transferId, long revision, int pageCount, int totalBytes, int crc32,
                        long startedMs) {
            this.transferId = transferId;
            this.revision = revision;
            this.pageCount = pageCount;
            this.totalBytes = totalBytes;
            this.crc32 = crc32;
            this.startedMs = startedMs;
            this.buffer = new byte[totalBytes];
        }
    }

    private static MapSnapshot snapshot = new MapSnapshot(-1L, List.of(), List.of(), Map.of());
    private static PendingSnapshot pending;
    private static boolean resyncNeeded;
    private static long appliedSnapshots;
    private static long appliedDeltas;
    private static long rejectedStaleOrDuplicate;
    private static long rejectedPartialOrInvalid;
    private static long resyncRequests;

    private ClientMapCache() {
    }

    public static synchronized void reset() {
        snapshot = new MapSnapshot(-1L, List.of(), List.of(), Map.of());
        pending = null;
        resyncNeeded = false;
    }

    public static synchronized MapSnapshot snapshot() {
        return snapshot;
    }

    public static synchronized long revision() {
        return snapshot.revision();
    }

    public static synchronized Map<UUID, MapMarker> markerMap() {
        Map<UUID, MapMarker> map = new LinkedHashMap<>();
        for (MapMarker marker : snapshot.markers()) map.put(marker.settlementId(), marker);
        return map;
    }

    public static synchronized Map<UUID, FactionTerritory> territoryMap() {
        Map<UUID, FactionTerritory> map = new LinkedHashMap<>();
        for (FactionTerritory territory : snapshot.territories()) map.put(territory.id(), territory);
        return map;
    }

    public static synchronized List<MapMarker> markersForDimension(String dimensionId) {
        List<MapMarker> result = new ArrayList<>();
        for (MapMarker marker : snapshot.markers()) {
            if (marker.dimensionId().equals(dimensionId)) result.add(marker);
        }
        return result;
    }

    public static synchronized List<FactionTerritory> territoriesForDimension(String dimensionId) {
        List<FactionTerritory> result = new ArrayList<>();
        for (FactionTerritory territory : snapshot.territories()) {
            if (territory.active() && territory.dimensionId().equals(dimensionId)) result.add(territory);
        }
        return result;
    }

    public static synchronized Map<Long, String> ownershipForDimension(String dimensionId) {
        NodeState state = NodeState.from(snapshot);
        return state.ownersByDimension.getOrDefault(dimensionId, Map.of());
    }

    public static synchronized String factionName(String factionId) {
        if (factionId == null || factionId.isBlank()) return "";
        return snapshot.factionNames().getOrDefault(factionId, factionId);
    }

    public static synchronized boolean resyncNeeded() {
        return resyncNeeded;
    }

    public static synchronized void requestResync() {
        resyncNeeded = true;
        resyncRequests++;
    }

    public static synchronized boolean consumeResyncRequest() {
        boolean value = resyncNeeded;
        resyncNeeded = false;
        return value;
    }

    public static synchronized long appliedSnapshots() { return appliedSnapshots; }
    public static synchronized long appliedDeltas() { return appliedDeltas; }
    public static synchronized long rejectedStaleOrDuplicate() { return rejectedStaleOrDuplicate; }
    public static synchronized long rejectedPartialOrInvalid() { return rejectedPartialOrInvalid; }
    public static synchronized long resyncRequests() { return resyncRequests; }

    public static synchronized Result acceptTransfer(int kind, UUID transferId, long revision, int pageIndex,
                                                       int pageCount, int totalBytes, int crc32, byte[] data) {
        long now = System.currentTimeMillis();
        if (pending != null && now - pending.startedMs > SNAPSHOT_TIMEOUT_MS) {
            pending = null;
            requestResync();
        }
        if (transferId == null || revision < 0 || pageCount < 1 || pageCount > MAX_PAGES
                || pageIndex < 0 || pageIndex >= pageCount || totalBytes < 1
                || totalBytes > MapCodec.MAX_ENCODED_BYTES || data == null || data.length > MAX_PAGE_BYTES) {
            rejectedPartialOrInvalid++;
            requestResync();
            return Result.REJECTED_RESYNC;
        }
        if (kind == 0) {
            return acceptSnapshotPage(transferId, revision, pageIndex, pageCount, totalBytes, crc32, data, now);
        }
        if (kind == 1) {
            if (pageCount != 1 || pageIndex != 0 || data.length != totalBytes) {
                rejectedPartialOrInvalid++;
                requestResync();
                return Result.REJECTED_RESYNC;
            }
            if (crc32(data) != crc32) {
                rejectedPartialOrInvalid++;
                requestResync();
                return Result.REJECTED_RESYNC;
            }
            try {
                MapDelta delta = MapCodec.decodeDelta(data);
                if (delta.revision() != revision) {
                    rejectedPartialOrInvalid++;
                    requestResync();
                    return Result.REJECTED_RESYNC;
                }
                return applyDelta(delta);
            } catch (Exception e) {
                rejectedPartialOrInvalid++;
                requestResync();
                return Result.REJECTED_RESYNC;
            }
        }
        rejectedPartialOrInvalid++;
        requestResync();
        return Result.REJECTED_RESYNC;
    }

    private static Result acceptSnapshotPage(UUID transferId, long revision, int pageIndex, int pageCount,
                                              int totalBytes, int crc32, byte[] data, long now) {
        if (pending == null || !pending.transferId.equals(transferId) || pending.revision != revision) {
            if (pageIndex != 0) {
                rejectedPartialOrInvalid++;
                requestResync();
                return Result.REJECTED_RESYNC;
            }
            pending = new PendingSnapshot(transferId, revision, pageCount, totalBytes, crc32, now);
        } else if (pending.pageCount != pageCount || pending.totalBytes != totalBytes || pending.crc32 != crc32) {
            pending = null;
            rejectedPartialOrInvalid++;
            requestResync();
            return Result.REJECTED_RESYNC;
        }
        if (pageIndex < pending.nextPage) {
            rejectedStaleOrDuplicate++;
            return Result.IGNORED_STALE_OR_DUPLICATE;
        }
        if (pageIndex > pending.nextPage) {
            pending = null;
            rejectedPartialOrInvalid++;
            requestResync();
            return Result.REJECTED_RESYNC;
        }
        if (pending.written + data.length > pending.buffer.length) {
            pending = null;
            rejectedPartialOrInvalid++;
            requestResync();
            return Result.REJECTED_RESYNC;
        }
        System.arraycopy(data, 0, pending.buffer, pending.written, data.length);
        pending.written += data.length;
        pending.nextPage++;
        if (pending.nextPage < pending.pageCount) {
            return Result.ACCEPTED;
        }
        PendingSnapshot completed = pending;
        pending = null;
        if (completed.written != completed.totalBytes || crc32(completed.buffer) != completed.crc32) {
            rejectedPartialOrInvalid++;
            requestResync();
            return Result.REJECTED_RESYNC;
        }
        try {
            MapSnapshot decoded = MapCodec.decodeSnapshot(completed.buffer);
            if (decoded.revision() != completed.revision) {
                rejectedPartialOrInvalid++;
                requestResync();
                return Result.REJECTED_RESYNC;
            }
            if (decoded.revision() < snapshot.revision()) {
                rejectedStaleOrDuplicate++;
                return Result.IGNORED_STALE_OR_DUPLICATE;
            }
            snapshot = decoded;
            appliedSnapshots++;
            resyncNeeded = false;
            return Result.APPLIED;
        } catch (Exception e) {
            rejectedPartialOrInvalid++;
            requestResync();
            return Result.REJECTED_RESYNC;
        }
    }

    private static Result applyDelta(MapDelta delta) {
        if (delta.revision() <= snapshot.revision()) {
            rejectedStaleOrDuplicate++;
            return Result.IGNORED_STALE_OR_DUPLICATE;
        }
        if (snapshot.revision() < 0 || delta.baseRevision() != snapshot.revision()
                || delta.revision() <= delta.baseRevision()) {
            rejectedPartialOrInvalid++;
            requestResync();
            return Result.REJECTED_RESYNC;
        }
        Map<UUID, MapMarker> markers = markerMap();
        for (UUID removed : delta.removedMarkers()) markers.remove(removed);
        for (MapMarker marker : delta.changedMarkers()) markers.put(marker.settlementId(), marker);
        Map<UUID, FactionTerritory> territories = territoryMap();
        for (UUID removed : delta.removedTerritories()) territories.remove(removed);
        for (FactionTerritory territory : delta.changedTerritories()) territories.put(territory.id(), territory);
        List<MapMarker> markerList = new ArrayList<>(markers.values());
        markerList.sort(java.util.Comparator.comparing(m -> m.settlementId().toString()));
        List<FactionTerritory> territoryList = new ArrayList<>(territories.values());
        territoryList.sort(java.util.Comparator.comparing(t -> t.id().toString()));
        snapshot = new MapSnapshot(delta.revision(), markerList, territoryList, delta.factionNames());
        appliedDeltas++;
        resyncNeeded = false;
        return Result.APPLIED;
    }

    public static int crc32(byte[] data) {
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        crc.update(data, 0, data.length);
        return (int) crc.getValue();
    }

    /** Immutable precomputed state used by the renderer bridge. */
    public record NodeState(long revision, Map<String, Map<Long, String>> ownersByDimension,
                            Map<String, String> factionNames) {
        public static NodeState from(MapSnapshot snapshot) {
            Map<String, Map<Long, String>> owners = new LinkedHashMap<>();
            for (FactionTerritory territory : snapshot.territories()) {
                if (!territory.active()) continue;
                Map<Long, String> cells = owners.computeIfAbsent(territory.dimensionId(),
                        ignored -> new LinkedHashMap<>());
                for (long cell : territory.chunkCells()) cells.put(cell, territory.ownerFactionId());
            }
            Map<String, Map<Long, String>> copy = new LinkedHashMap<>();
            for (Map.Entry<String, Map<Long, String>> entry : owners.entrySet()) {
                copy.put(entry.getKey(), Map.copyOf(entry.getValue()));
            }
            return new NodeState(snapshot.revision(), Map.copyOf(copy), snapshot.factionNames());
        }
    }
}

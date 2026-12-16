// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.cartography;

import com.newfrontiers.NewFrontiers;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.network.MapNetwork;
import com.newfrontiers.politics.PoliticalRegistry;
import com.newfrontiers.settlement.ContentIds;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementService;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Server-authoritative cartography service: owns territory mutations, builds snapshots/deltas,
 * and synchronizes bounded map transfers to connected clients. It never depends on Xaero classes.
 */
public final class CartographyService {
    private static final Logger LOGGER = LoggerFactory.getLogger(CartographyService.class);
    public static final String TASK_KEY = "cartography:sync";
    public static final int MAX_TERRITORY_SIDE_CHUNKS = 64;
    private static final long SYNC_REQUEST_COOLDOWN_TICKS = 10L;

    private static CartographyService current;
    private final NewFrontiersWorldData data;
    private final MinecraftServer server;
    private final SimulationScheduler scheduler;
    private boolean active = true;
    private long lastPublishedRevision = -1L;
    private MapSnapshot lastSnapshot;
    private long cachedSnapshotRevision = -1L;
    private byte[] cachedSnapshotBytes;
    private final Map<UUID, Long> playerRevisions = new HashMap<>();
    private final Map<UUID, Long> lastRequestTicks = new HashMap<>();
    private final Map<UUID, String> clientStatuses = new LinkedHashMap<>();
    private long lastSyncNanos;
    private int lastSnapshotBytes;
    private int lastDeltaBytes;
    private int lastPackets;
    private long totalSnapshots;
    private long totalDeltas;
    private long syncPasses;

    private CartographyService(NewFrontiersWorldData data, MinecraftServer server,
                               SimulationScheduler scheduler) {
        this.data = data;
        this.server = server;
        this.scheduler = scheduler;
    }

    public static CartographyService start(SettlementService settlements, MinecraftServer server,
                                           SimulationScheduler scheduler) {
        CartographyService service = new CartographyService(settlements.worldData(), server, scheduler);
        current = service;
        service.lastPublishedRevision = service.data.mapRevision();
        service.lastSnapshot = MapSnapshotBuilder.build(service.data);
        if (server != null && scheduler != null) service.schedule();
        LOGGER.info("Cartography service ready: revision={}, {} markers, {} territories",
                service.lastPublishedRevision, service.lastSnapshot.markers().size(),
                service.lastSnapshot.territories().size());
        return service;
    }

    public static Optional<CartographyService> current() {
        return Optional.ofNullable(current);
    }

    public static void clear() {
        current = null;
    }

    public void stop() {
        active = false;
        current = null;
    }

    public long now() {
        return server == null ? 0L : server.overworld().getGameTime();
    }

    private void schedule() {
        if (!active || scheduler == null) return;
        scheduler.scheduleUnique(5, 8, TASK_KEY, "cartography", this::scheduledTick);
    }

    private void scheduledTick() {
        if (!active) return;
        try {
            syncNow();
        } catch (RuntimeException e) {
            LOGGER.error("Cartography synchronization pass failed", e);
        } finally {
            schedule();
        }
    }

    public NewFrontiersWorldData data() {
        return data;
    }

    public synchronized MapSnapshot snapshot() {
        if (lastSnapshot != null && lastSnapshot.revision() == data.mapRevision()) return lastSnapshot;
        // Diagnostics must not mark unpublished world changes as published.
        return MapSnapshotBuilder.build(data);
    }

    public synchronized long publishedRevision() {
        return lastPublishedRevision;
    }

    public synchronized Map<UUID, Long> playerRevisions() {
        return Map.copyOf(playerRevisions);
    }

    public synchronized Map<UUID, String> clientStatuses() {
        return Map.copyOf(clientStatuses);
    }

    public synchronized String metricsSummary() {
        return "syncPasses=" + syncPasses + " lastSyncMs=" + String.format(java.util.Locale.ROOT, "%.3f", lastSyncNanos / 1_000_000.0)
                + " lastSnapshotBytes=" + lastSnapshotBytes + " lastDeltaBytes=" + lastDeltaBytes
                + " lastPackets=" + lastPackets + " snapshots=" + totalSnapshots + " deltas=" + totalDeltas;
    }

    /** Publishes a snapshot/delta if world revision advanced and sends initial snapshots to new players. */
    public synchronized int syncNow() {
        if (server == null) return 0;
        long syncStarted = System.nanoTime();
        int packets = 0;
        try {
            List<ServerPlayer> players = server.getPlayerList().getPlayers();
            LinkedHashSet<UUID> online = new LinkedHashSet<>();
            for (ServerPlayer player : players) online.add(player.getUUID());
            playerRevisions.keySet().removeIf(id -> !online.contains(id));
            lastRequestTicks.keySet().removeIf(id -> !online.contains(id));
            clientStatuses.keySet().removeIf(id -> !online.contains(id));
            long revision = data.mapRevision();
            if (lastSnapshot == null || lastPublishedRevision < 0L) {
                lastSnapshot = MapSnapshotBuilder.build(data);
                lastPublishedRevision = revision;
            }
            if (revision != lastPublishedRevision) {
                MapSnapshot next = MapSnapshotBuilder.build(data);
                MapSnapshot previous = lastSnapshot;
                long previousRevision = lastPublishedRevision;
                byte[] deltaBytes;
                try {
                    deltaBytes = MapCodec.encodeDelta(MapCodec.diff(previous, next));
                    lastDeltaBytes = deltaBytes.length;
                    totalDeltas++;
                } catch (IOException e) {
                    LOGGER.error("Could not encode map delta revision {} -> {}: {}", previousRevision, revision, e.getMessage());
                    deltaBytes = null;
                }
                for (ServerPlayer player : players) {
                    Long playerRev = playerRevisions.get(player.getUUID());
                    if (deltaBytes != null && playerRev != null && playerRev == previousRevision) {
                        packets += MapNetwork.sendTransfer(player, MapNetwork.TRANSFER_KIND_DELTA,
                                UUID.nameUUIDFromBytes(("newfrontiers:map-delta:" + revision)
                                        .getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                                revision, deltaBytes);
                        playerRevisions.put(player.getUUID(), revision);
                    } else {
                        packets += sendSnapshotTo(player, next);
                    }
                }
                lastSnapshot = next;
                lastPublishedRevision = revision;
                invalidateSnapshotCache();
                LOGGER.info("Cartography published revision {} (markers={}, territories={}, players={})",
                        revision, next.markers().size(), next.territories().size(), players.size());
            } else {
                for (ServerPlayer player : players) {
                    if (!playerRevisions.containsKey(player.getUUID())) {
                        packets += sendSnapshotTo(player, lastSnapshot);
                    }
                }
            }
            return packets;
        } finally {
            syncPasses++;
            lastPackets = packets;
            lastSyncNanos = Math.max(0L, System.nanoTime() - syncStarted);
        }
    }

    private void invalidateSnapshotCache() {
        cachedSnapshotRevision = -1L;
        cachedSnapshotBytes = null;
    }

    private byte[] snapshotBytes(MapSnapshot snapshot) {
        if (cachedSnapshotBytes != null && cachedSnapshotRevision == snapshot.revision()) {
            return cachedSnapshotBytes;
        }
        try {
            byte[] encoded = MapCodec.encodeSnapshot(snapshot);
            cachedSnapshotRevision = snapshot.revision();
            cachedSnapshotBytes = encoded;
            lastSnapshotBytes = encoded.length;
            totalSnapshots++;
            return encoded;
        } catch (IOException e) {
            LOGGER.error("Could not encode map snapshot revision {}: {}", snapshot.revision(), e.getMessage());
            return null;
        }
    }

    private int sendSnapshotTo(ServerPlayer player, MapSnapshot snapshot) {
        byte[] bytes = snapshotBytes(snapshot);
        if (bytes == null) return 0;
        int pages = MapNetwork.sendTransfer(player, MapNetwork.TRANSFER_KIND_SNAPSHOT, UUID.randomUUID(),
                snapshot.revision(), bytes);
        if (pages > 0) playerRevisions.put(player.getUUID(), snapshot.revision());
        return pages;
    }

    public synchronized void handleSyncRequest(ServerPlayer player, MapNetwork.SyncRequestPayload request) {
        if (player == null) return;
        long tick = now();
        Long previous = lastRequestTicks.get(player.getUUID());
        if (previous != null && tick - previous < SYNC_REQUEST_COOLDOWN_TICKS && tick >= previous) {
            return;
        }
        lastRequestTicks.put(player.getUUID(), tick);
        syncNow();
        sendSnapshotTo(player, lastSnapshot);
    }

    public synchronized void handleClientStatus(ServerPlayer player, MapNetwork.ClientStatusPayload payload) {
        if (player == null || payload == null) return;
        String summary = "minimap=" + (payload.minimapPresent() ? payload.minimapVersion() : "absent")
                + "(" + payload.minimapStatus() + ")"
                + " worldmap=" + (payload.worldMapPresent() ? payload.worldMapVersion() : "absent")
                + "(" + payload.worldMapStatus() + ")";
        String old = clientStatuses.put(player.getUUID(), summary);
        if (!summary.equals(old)) {
            LOGGER.info("Map client {} [{}] capabilities: {}", player.getName().getString(), player.getUUID(), summary);
        }
    }

    public synchronized int reconcileNow() {
        return syncNow();
    }

    public synchronized void forceResync(ServerPlayer player) {
        if (player == null) return;
        syncNow();
        sendSnapshotTo(player, lastSnapshot);
    }

    private static String normalizeFaction(String raw) throws SettlementDataException {
        try {
            String id = ContentIds.normalize(raw);
            ResourceLocation loc = ResourceLocation.tryParse(id);
            if (loc == null || PoliticalRegistry.current().bloc(loc).isEmpty()) {
                throw new SettlementDataException("unknown faction: " + raw);
            }
            return id;
        } catch (IllegalArgumentException e) {
            throw new SettlementDataException("invalid faction: " + raw, e);
        }
    }

    private static String normalizeDimension(String raw) throws SettlementDataException {
        ResourceLocation loc = ResourceLocation.tryParse(raw == null ? "" : raw.trim());
        if (loc == null) throw new SettlementDataException("invalid dimension: " + raw);
        return loc.toString();
    }

    public synchronized FactionTerritory createTerritory(String ownerFactionId, String dimensionId,
                                                          int chunkX1, int chunkZ1, int chunkX2, int chunkZ2,
                                                          String source) throws SettlementDataException {
        String owner = normalizeFaction(ownerFactionId);
        String dimension = normalizeDimension(dimensionId);
        int minX = Math.min(chunkX1, chunkX2);
        int maxX = Math.max(chunkX1, chunkX2);
        int minZ = Math.min(chunkZ1, chunkZ2);
        int maxZ = Math.max(chunkZ1, chunkZ2);
        if (minX < -1_875_000 || maxX > 1_875_000 || minZ < -1_875_000 || maxZ > 1_875_000
                || Math.abs((long) maxX - minX) + 1 > MAX_TERRITORY_SIDE_CHUNKS
                || Math.abs((long) maxZ - minZ) + 1 > MAX_TERRITORY_SIDE_CHUNKS) {
            throw new SettlementDataException("territory rectangle exceeds bounded chunk limits");
        }
        long width = (long) maxX - minX + 1;
        long depth = (long) maxZ - minZ + 1;
        if (width * depth <= 0L || width * depth > FactionTerritory.MAX_CHUNKS_PER_TERRITORY) {
            throw new SettlementDataException("territory exceeds max chunks " + FactionTerritory.MAX_CHUNKS_PER_TERRITORY);
        }
        List<Long> cells = new ArrayList<>((int) (width * depth));
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) cells.add(FactionTerritory.chunkKey(x, z));
        }
        UUID id;
        do {
            id = UUID.randomUUID();
        } while (data.factionTerritory(id).isPresent());
        long tick = now();
        FactionTerritory territory;
        try {
            territory = new FactionTerritory(id, owner, dimension, cells, 1L, tick, tick, true,
                    source == null || source.isBlank() ? "admin:create" : source);
        } catch (IllegalArgumentException e) {
            throw new SettlementDataException("invalid territory: " + e.getMessage(), e);
        }
        data.putFactionTerritory(territory);
        return territory;
    }

    public synchronized FactionTerritory transferTerritory(UUID id, String newOwner, String source)
            throws SettlementDataException {
        FactionTerritory territory = data.factionTerritory(id)
                .orElseThrow(() -> new SettlementDataException("unknown territory: " + id));
        if (!territory.active()) throw new SettlementDataException("territory is inactive: " + id);
        String owner = normalizeFaction(newOwner);
        if (territory.ownerFactionId().equals(owner)) return territory;
        FactionTerritory updated = territory.withOwner(owner, now(),
                source == null || source.isBlank() ? "admin:transfer" : source);
        data.putFactionTerritory(updated);
        return updated;
    }

    public synchronized FactionTerritory setTerritoryActive(UUID id, boolean active, String source)
            throws SettlementDataException {
        FactionTerritory territory = data.factionTerritory(id)
                .orElseThrow(() -> new SettlementDataException("unknown territory: " + id));
        if (territory.active() == active) return territory;
        FactionTerritory updated = territory.withActive(active, now(),
                source == null || source.isBlank() ? "admin:setactive" : source);
        data.putFactionTerritory(updated);
        return updated;
    }

    public synchronized FactionTerritory deleteTerritory(UUID id) throws SettlementDataException {
        return data.removeFactionTerritory(id)
                .orElseThrow(() -> new SettlementDataException("unknown territory: " + id));
    }

    public synchronized List<String> validateTerritories() {
        List<String> lines = new ArrayList<>();
        Map<String, Map<Long, String>> byDimension;
        try {
            byDimension = TerritoryBoundary.ownershipByDimension(data.factionTerritories());
        } catch (RuntimeException e) {
            lines.add("INVALID: " + e.getMessage());
            return lines;
        }
        List<String> dims = new ArrayList<>(byDimension.keySet());
        dims.sort(String::compareTo);
        for (String dimension : dims) {
            TerritoryBoundary.Summary summary = TerritoryBoundary.summarize(byDimension.get(dimension));
            lines.add("dimension=" + dimension + " cells=" + summary.cells()
                    + " boundarySegments=" + summary.boundarySegments()
                    + " unclaimedBorders=" + summary.holesOrUnclaimedBorders()
                    + " interFactionBorders=" + summary.interFactionBorders()
                    + " valid=" + summary.valid());
        }
        if (lines.isEmpty()) lines.add("no active territories");
        return lines;
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.cartography;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/** Deterministic bounded binary codec for authoritative map snapshots and deltas. */
public final class MapCodec {
    public static final int MAGIC = 0x4E463235; // "NF25"
    public static final int VERSION = 1;
    public static final int MAX_ENCODED_BYTES = 1_048_576;
    public static final int MAX_MARKERS = 1024;
    public static final int MAX_TERRITORIES = 512;
    public static final int MAX_FACTION_NAMES = 256;
    public static final int MAX_STRING_BYTES = 256;
    public static final int MAX_MARKER_LIST = 1024;
    public static final int MAX_REMOVED_LIST = 1024;

    private MapCodec() {
    }

    public static byte[] encodeSnapshot(MapSnapshot snapshot) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        writeHeader(out, 1);
        out.writeLong(snapshot.revision());
        writeMarkers(out, snapshot.markers());
        writeTerritories(out, snapshot.territories());
        writeFactionNames(out, snapshot.factionNames());
        out.flush();
        if (bytes.size() > MAX_ENCODED_BYTES) throw new IOException("snapshot exceeds max encoded size");
        return bytes.toByteArray();
    }

    public static MapSnapshot decodeSnapshot(byte[] data) throws IOException {
        if (data == null || data.length == 0 || data.length > MAX_ENCODED_BYTES) {
            throw new IOException("invalid snapshot size");
        }
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
        int kind = readHeader(in);
        if (kind != 1) throw new IOException("not a snapshot payload");
        long revision = in.readLong();
        if (revision < 0) throw new IOException("negative revision");
        List<MapMarker> markers = readMarkers(in);
        List<FactionTerritory> territories = readTerritories(in);
        Map<String, String> names = readFactionNames(in);
        if (in.available() != 0) throw new IOException("trailing snapshot bytes");
        return new MapSnapshot(revision, markers, territories, names);
    }

    public static byte[] encodeDelta(MapDelta delta) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        writeHeader(out, 2);
        out.writeLong(delta.baseRevision());
        out.writeLong(delta.revision());
        writeMarkers(out, delta.changedMarkers());
        out.writeInt(delta.removedMarkers().size());
        for (UUID id : delta.removedMarkers()) writeUuid(out, id);
        writeTerritories(out, delta.changedTerritories());
        out.writeInt(delta.removedTerritories().size());
        for (UUID id : delta.removedTerritories()) writeUuid(out, id);
        writeFactionNames(out, delta.factionNames());
        out.flush();
        if (bytes.size() > MAX_ENCODED_BYTES) throw new IOException("delta exceeds max encoded size");
        return bytes.toByteArray();
    }

    public static MapDelta decodeDelta(byte[] data) throws IOException {
        if (data == null || data.length == 0 || data.length > MAX_ENCODED_BYTES) {
            throw new IOException("invalid delta size");
        }
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
        int kind = readHeader(in);
        if (kind != 2) throw new IOException("not a delta payload");
        long baseRevision = in.readLong();
        long revision = in.readLong();
        if (baseRevision < 0 || revision < 0) throw new IOException("negative revision");
        List<MapMarker> changedMarkers = readMarkers(in);
        int removedMarkerCount = in.readInt();
        if (removedMarkerCount < 0 || removedMarkerCount > MAX_REMOVED_LIST) {
            throw new IOException("invalid removed marker count");
        }
        List<UUID> removedMarkers = new ArrayList<>();
        for (int i = 0; i < removedMarkerCount; i++) removedMarkers.add(readUuid(in));
        List<FactionTerritory> changedTerritories = readTerritories(in);
        int removedTerritoryCount = in.readInt();
        if (removedTerritoryCount < 0 || removedTerritoryCount > MAX_TERRITORIES) {
            throw new IOException("invalid removed territory count");
        }
        List<UUID> removedTerritories = new ArrayList<>();
        for (int i = 0; i < removedTerritoryCount; i++) removedTerritories.add(readUuid(in));
        Map<String, String> names = readFactionNames(in);
        if (in.available() != 0) throw new IOException("trailing delta bytes");
        return new MapDelta(baseRevision, revision, changedMarkers, removedMarkers, changedTerritories,
                removedTerritories, names);
    }

    public static MapDelta diff(MapSnapshot previous, MapSnapshot next) {
        if (previous == null) {
            throw new IllegalArgumentException("previous snapshot required for diff");
        }
        java.util.Map<UUID, MapMarker> oldMarkers = new java.util.HashMap<>();
        for (MapMarker marker : previous.markers()) oldMarkers.put(marker.settlementId(), marker);
        java.util.Map<UUID, MapMarker> newMarkers = new java.util.HashMap<>();
        for (MapMarker marker : next.markers()) newMarkers.put(marker.settlementId(), marker);
        List<MapMarker> changedMarkers = new ArrayList<>();
        List<UUID> removedMarkers = new ArrayList<>();
        for (MapMarker newMarker : next.markers()) {
            MapMarker old = oldMarkers.get(newMarker.settlementId());
            if (old == null || !old.sameContent(newMarker)) {
                changedMarkers.add(newMarker.withRevision(next.revision()));
            }
        }
        changedMarkers.sort(java.util.Comparator.comparing(m -> m.settlementId().toString()));
        for (MapMarker old : previous.markers()) {
            if (!newMarkers.containsKey(old.settlementId())) removedMarkers.add(old.settlementId());
        }
        removedMarkers.sort(java.util.Comparator.comparing(UUID::toString));
        java.util.Map<UUID, FactionTerritory> oldTerritories = new java.util.HashMap<>();
        for (FactionTerritory territory : previous.territories()) oldTerritories.put(territory.id(), territory);
        java.util.Map<UUID, FactionTerritory> newTerritories = new java.util.HashMap<>();
        for (FactionTerritory territory : next.territories()) newTerritories.put(territory.id(), territory);
        List<FactionTerritory> changedTerritories = new ArrayList<>();
        List<UUID> removedTerritories = new ArrayList<>();
        for (FactionTerritory newTerritory : next.territories()) {
            FactionTerritory old = oldTerritories.get(newTerritory.id());
            if (!newTerritory.equals(old)) changedTerritories.add(newTerritory);
        }
        changedTerritories.sort(java.util.Comparator.comparing(t -> t.id().toString()));
        for (FactionTerritory old : previous.territories()) {
            if (!newTerritories.containsKey(old.id())) removedTerritories.add(old.id());
        }
        removedTerritories.sort(java.util.Comparator.comparing(UUID::toString));
        return new MapDelta(previous.revision(), next.revision(), changedMarkers, removedMarkers,
                changedTerritories, removedTerritories, next.factionNames());
    }

    private static void writeHeader(DataOutputStream out, int kind) throws IOException {
        out.writeInt(MAGIC);
        out.writeInt(VERSION);
        out.writeByte(kind);
    }

    private static int readHeader(DataInputStream in) throws IOException {
        int magic = in.readInt();
        if (magic != MAGIC) throw new IOException("bad map magic");
        int version = in.readInt();
        if (version != VERSION) throw new IOException("unsupported map protocol version " + version);
        return in.readUnsignedByte();
    }

    private static void writeMarkers(DataOutputStream out, List<MapMarker> markers) throws IOException {
        if (markers.size() > MAX_MARKER_LIST) throw new IOException("too many markers");
        out.writeInt(markers.size());
        for (MapMarker marker : markers) {
            writeUuid(out, marker.settlementId());
            writeString(out, marker.dimensionId());
            out.writeInt(marker.x());
            out.writeInt(marker.y());
            out.writeInt(marker.z());
            writeString(out, marker.name());
            writeString(out, marker.factionId());
            writeString(out, marker.factionName());
            writeString(out, marker.category());
            writeString(out, marker.stage());
            writeString(out, marker.lifecycleState());
            out.writeInt(marker.colorArgb());
            writeString(out, marker.symbol());
            out.writeLong(marker.revision());
        }
    }

    private static List<MapMarker> readMarkers(DataInputStream in) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > MAX_MARKER_LIST) throw new IOException("invalid marker count");
        List<MapMarker> markers = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            UUID id = readUuid(in);
            String dimension = readString(in);
            int x = in.readInt();
            int y = in.readInt();
            int z = in.readInt();
            String name = readString(in);
            String factionId = readString(in);
            String factionName = readString(in);
            String category = readString(in);
            String stage = readString(in);
            String lifecycle = readString(in);
            int color = in.readInt();
            String symbol = readString(in);
            long revision = in.readLong();
            markers.add(new MapMarker(id, dimension, x, y, z, name, factionId, factionName, category,
                    stage, lifecycle, color, symbol, revision));
        }
        return markers;
    }

    private static void writeTerritories(DataOutputStream out, List<FactionTerritory> territories)
            throws IOException {
        if (territories.size() > MAX_TERRITORIES) throw new IOException("too many territories");
        out.writeInt(territories.size());
        for (FactionTerritory territory : territories) {
            writeUuid(out, territory.id());
            writeString(out, territory.ownerFactionId());
            writeString(out, territory.dimensionId());
            out.writeInt(territory.chunkCells().size());
            for (long cell : territory.chunkCells()) out.writeLong(cell);
            out.writeLong(territory.revision());
            out.writeLong(territory.createdTick());
            out.writeLong(territory.updatedTick());
            out.writeBoolean(territory.active());
            writeString(out, territory.source());
        }
    }

    private static List<FactionTerritory> readTerritories(DataInputStream in) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > MAX_TERRITORIES) throw new IOException("invalid territory count");
        List<FactionTerritory> territories = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            UUID id = readUuid(in);
            String owner = readString(in);
            String dimension = readString(in);
            int cellCount = in.readInt();
            if (cellCount < 1 || cellCount > FactionTerritory.MAX_CHUNKS_PER_TERRITORY) {
                throw new IOException("invalid territory cell count");
            }
            List<Long> cells = new ArrayList<>(cellCount);
            for (int c = 0; c < cellCount; c++) cells.add(in.readLong());
            long revision = in.readLong();
            long created = in.readLong();
            long updated = in.readLong();
            boolean active = in.readBoolean();
            String source = readString(in);
            try {
                territories.add(new FactionTerritory(id, owner, dimension, cells, Math.max(1L, revision),
                        Math.max(0L, created), Math.max(0L, updated), active, source));
            } catch (RuntimeException e) {
                throw new IOException("invalid territory payload: " + e.getMessage(), e);
            }
        }
        return territories;
    }

    private static void writeFactionNames(DataOutputStream out, Map<String, String> names) throws IOException {
        if (names.size() > MAX_FACTION_NAMES) throw new IOException("too many faction names");
        out.writeInt(names.size());
        for (Map.Entry<String, String> entry : new TreeMap<>(names).entrySet()) {
            writeString(out, entry.getKey());
            writeString(out, entry.getValue());
        }
    }

    private static Map<String, String> readFactionNames(DataInputStream in) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > MAX_FACTION_NAMES) throw new IOException("invalid faction name count");
        Map<String, String> names = new TreeMap<>();
        for (int i = 0; i < count; i++) names.put(readString(in), readString(in));
        return names;
    }

    private static void writeString(DataOutputStream out, String value) throws IOException {
        byte[] bytes = (value == null ? "" : value).getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_STRING_BYTES) throw new IOException("string too long");
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private static String readString(DataInputStream in) throws IOException {
        int length = in.readInt();
        if (length < 0 || length > MAX_STRING_BYTES) throw new IOException("invalid string length");
        byte[] bytes = new byte[length];
        in.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static void writeUuid(DataOutputStream out, UUID uuid) throws IOException {
        out.writeLong(uuid.getMostSignificantBits());
        out.writeLong(uuid.getLeastSignificantBits());
    }

    private static UUID readUuid(DataInputStream in) throws IOException {
        try {
            return new UUID(in.readLong(), in.readLong());
        } catch (EOFException e) {
            throw new IOException("truncated uuid", e);
        }
    }
}

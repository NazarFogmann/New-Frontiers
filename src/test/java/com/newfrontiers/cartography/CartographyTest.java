// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.cartography;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.simulation.SimulationScheduler;
import com.newfrontiers.lifecycle.SettlementLifecycleRecord;
import com.newfrontiers.lifecycle.SettlementLifecycleState;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import com.newfrontiers.client.map.XaeroMapBridge;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CartographyTest {
    private static final String FACTION_A = "newfrontiers:new_world_union";
    private static final String FACTION_B = "newfrontiers:european_colonial_league";
    private static final String FACTION_C = "newfrontiers:eastern_pact";

    @BeforeEach
    void resetCache() {
        ClientMapCache.reset();
        XaeroMapBridge.resetDetection();
    }

    private static FactionTerritory territory(String owner, String dim, int x1, int z1, int x2, int z2) {
        List<Long> cells = new ArrayList<>();
        for (int x = Math.min(x1, x2); x <= Math.max(x1, x2); x++) {
            for (int z = Math.min(z1, z2); z <= Math.max(z1, z2); z++) {
                cells.add(FactionTerritory.chunkKey(x, z));
            }
        }
        return new FactionTerritory(UUID.randomUUID(), owner, dim, cells, 1L, 1L, 1L, true, "test");
    }

    private static SettlementRecord settlement(NewFrontiersWorldData data, String name, String faction) throws Exception {
        UUID id = UUID.randomUUID();
        SettlementRecord record = new SettlementRecord(id, name, "newfrontiers:north_american", faction,
                Level.OVERWORLD, new BlockPos(128, 70, 256), SettlementStage.TOWN, 1, 100L);
        data.add(record);
        return record;
    }

    private static List<byte[]> pages(byte[] data) {
        List<byte[]> pages = new ArrayList<>();
        int offset = 0;
        while (offset < data.length) {
            int length = Math.min(ClientMapCache.MAX_PAGE_BYTES, data.length - offset);
            byte[] chunk = new byte[length];
            System.arraycopy(data, offset, chunk, 0, length);
            pages.add(chunk);
            offset += length;
        }
        return pages;
    }

    private static ClientMapCache.Result sendSnapshot(byte[] encoded, long revision) {
        List<byte[]> pages = pages(encoded);
        int crc = ClientMapCache.crc32(encoded);
        UUID transfer = UUID.randomUUID();
        ClientMapCache.Result result = null;
        for (int i = 0; i < pages.size(); i++) {
            result = ClientMapCache.acceptTransfer(0, transfer, revision, i, pages.size(), encoded.length,
                    crc, pages.get(i));
        }
        assertNotNull(result);
        return result;
    }

    @Test
    void territoryValidationPersistenceAndOverlapRejection() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        FactionTerritory a = territory(FACTION_A, "minecraft:overworld", 0, 0, 2, 1);
        assertTrue(data.putFactionTerritory(a));
        long revisionAfterCreate = data.mapRevision();
        assertTrue(revisionAfterCreate > 0L);
        assertFalse(data.putFactionTerritory(a));
        assertEquals(revisionAfterCreate, data.mapRevision());
        FactionTerritory overlap = territory(FACTION_B, "minecraft:overworld", 2, 0, 4, 0);
        assertThrows(Exception.class, () -> data.putFactionTerritory(overlap));
        FactionTerritory otherDim = territory(FACTION_B, "minecraft:the_nether", 0, 0, 2, 1);
        assertTrue(data.putFactionTerritory(otherDim));

        CompoundTag root = data.save(new CompoundTag(), null);
        assertEquals(NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, root.getInt("schemaVersion"));
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertEquals(2, loaded.factionTerritories().size());
        assertEquals(a.ownerFactionId(), loaded.factionTerritory(a.id()).orElseThrow().ownerFactionId());
        assertEquals(a.chunkCells(), loaded.factionTerritory(a.id()).orElseThrow().chunkCells());
        assertEquals(data.mapRevision(), loaded.mapRevision());

        // Malformed record is quarantined without losing valid records.
        ListTag list = root.getList("factionTerritories", Tag.TAG_COMPOUND);
        CompoundTag bad = new CompoundTag();
        bad.putUUID("id", UUID.randomUUID());
        bad.putString("ownerFactionId", "not a resource location");
        list.add(bad);
        root.put("factionTerritories", list);
        NewFrontiersWorldData withBad = NewFrontiersWorldData.load(root, null);
        assertEquals(2, withBad.factionTerritories().size());
        assertTrue(withBad.rejectedCount() >= 1);

        // Overlapping duplicate persisted records are quarantined deterministically.
        ListTag overlapList = new ListTag();
        overlapList.add(a.toTag());
        FactionTerritory conflicting = new FactionTerritory(UUID.randomUUID(), FACTION_B, "minecraft:overworld",
                List.of(FactionTerritory.chunkKey(0, 0)), 1L, 1L, 1L, true, "test");
        overlapList.add(conflicting.toTag());
        CompoundTag overlapRoot = NewFrontiersWorldData.empty().save(new CompoundTag(), null);
        overlapRoot.put("factionTerritories", overlapList);
        NewFrontiersWorldData overlapLoaded = NewFrontiersWorldData.load(overlapRoot, null);
        assertEquals(1, overlapLoaded.factionTerritories().size());
        assertTrue(overlapLoaded.rejectedCount() >= 1);
    }

    @Test
    void schema13MigratesAdditivelyToCurrentSchemaAndDoesNotFabricateTerritories() throws Exception {
        NewFrontiersWorldData old = NewFrontiersWorldData.empty();
        SettlementRecord existing = settlement(old, "LegacyMapTown", FACTION_A);
        CompoundTag root = old.save(new CompoundTag(), null);
        root.putInt("schemaVersion", 13);
        root.remove("factionTerritories");
        root.remove("mapRevision");
        NewFrontiersWorldData migrated = NewFrontiersWorldData.load(root, null);
        assertTrue(migrated.wasMigrated());
        assertEquals(13, migrated.migratedFromVersion());
        assertEquals(NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, migrated.schemaVersion());
        assertEquals(NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, migrated.schemaVersion());
        assertEquals(0L, migrated.mapRevision());
        assertTrue(migrated.factionTerritories().isEmpty());
        assertTrue(migrated.get(existing.id()).isPresent());
        assertEquals(0, migrated.rejectedCount());
    }

    @Test
    void boundaryExtractionMergesSameOwnerAndDetectsDifferentUnclaimedHolesAndIslands() {
        FactionTerritory rowA = territory(FACTION_A, "minecraft:overworld", 0, 0, 2, 0);
        FactionTerritory cellB = territory(FACTION_B, "minecraft:overworld", 3, 0, 3, 0);
        Map<Long, String> owners = TerritoryBoundary.ownershipMap(List.of(rowA, cellB), "minecraft:overworld");
        List<TerritoryBoundary.Segment> segments = TerritoryBoundary.boundarySegments(owners);
        assertFalse(segments.stream().anyMatch(s -> s.ownerFactionId().equals(FACTION_A)
                && s.minBlockX() == 16 && s.maxBlockX() == 16 && s.minBlockZ() == 0 && s.maxBlockZ() == 16));
        assertTrue(segments.stream().anyMatch(s -> s.ownerFactionId().equals(FACTION_A)
                && FACTION_B.equals(s.neighborFactionId()) && s.minBlockX() == 48 && s.maxBlockX() == 48));
        assertTrue(segments.stream().anyMatch(s -> s.ownerFactionId().equals(FACTION_B)
                && FACTION_A.equals(s.neighborFactionId()) && s.minBlockX() == 48 && s.maxBlockX() == 48));
        assertTrue(segments.stream().anyMatch(s -> s.ownerFactionId().equals(FACTION_B)
                && s.neighborFactionId() == null && s.minBlockZ() == 16 && s.maxBlockZ() == 16));

        // 3x3 ring with an unclaimed center hole.
        List<Long> ring = new ArrayList<>();
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            if (x != 0 || z != 0) ring.add(FactionTerritory.chunkKey(x, z));
        }
        FactionTerritory ringTerritory = new FactionTerritory(UUID.randomUUID(), FACTION_A, "minecraft:overworld",
                ring, 1L, 1L, 1L, true, "test");
        Map<Long, String> ringOwners = TerritoryBoundary.ownershipMap(List.of(ringTerritory), "minecraft:overworld");
        List<TerritoryBoundary.Segment> ringSegments = TerritoryBoundary.boundarySegments(ringOwners);
        assertTrue(ringSegments.stream().anyMatch(s -> s.ownerFactionId().equals(FACTION_A)
                && s.neighborFactionId() == null && s.horizontal() && s.minBlockZ() == 0 && s.maxBlockZ() == 0
                && s.minBlockX() == 0));
        assertTrue(ringSegments.stream().anyMatch(s -> s.ownerFactionId().equals(FACTION_A)
                && s.neighborFactionId() == null && s.horizontal() && s.minBlockZ() == 16 && s.maxBlockZ() == 16));
        assertTrue(ringSegments.stream().anyMatch(s -> s.ownerFactionId().equals(FACTION_A)
                && s.neighborFactionId() == null && !s.horizontal() && s.minBlockX() == 0 && s.maxBlockX() == 0));
        assertTrue(ringSegments.stream().anyMatch(s -> s.ownerFactionId().equals(FACTION_A)
                && s.neighborFactionId() == null && !s.horizontal() && s.minBlockX() == 16 && s.maxBlockX() == 16));

        // Disconnected islands emit boundaries independently.
        FactionTerritory island = new FactionTerritory(UUID.randomUUID(), FACTION_C, "minecraft:overworld",
                List.of(FactionTerritory.chunkKey(10, 10), FactionTerritory.chunkKey(20, 20)),
                1L, 1L, 1L, true, "test");
        Map<Long, String> islandOwners = TerritoryBoundary.ownershipMap(List.of(island), "minecraft:overworld");
        assertEquals(8, TerritoryBoundary.boundarySegments(islandOwners).size());
        // Same chunk coordinates in another dimension remain independent.
        FactionTerritory nether = territory(FACTION_B, "minecraft:the_nether", 0, 0, 4, 4);
        Map<String, Map<Long, String>> dimensions = TerritoryBoundary.ownershipByDimension(
                List.of(rowA, cellB, nether));
        assertEquals(FACTION_A, TerritoryBoundary.ownerAt(dimensions.get("minecraft:overworld"), 0, 0));
        assertEquals(FACTION_B, TerritoryBoundary.ownerAt(dimensions.get("minecraft:the_nether"), 0, 0));
        assertEquals(25, dimensions.get("minecraft:the_nether").size());
    }

    @Test
    void territoryTransferDeactivationAndDeletionUpdateRevisionAndSnapshots() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        FactionTerritory territory = territory(FACTION_A, "minecraft:overworld", 0, 0, 1, 1);
        data.putFactionTerritory(territory);
        MapSnapshot first = MapSnapshotBuilder.build(data);
        assertEquals(1, first.territories().size());
        long revision = first.revision();

        FactionTerritory transferred = territory.withOwner(FACTION_B, 5L, "test-transfer");
        data.putFactionTerritory(transferred);
        MapSnapshot second = MapSnapshotBuilder.build(data);
        assertTrue(second.revision() > revision);
        assertEquals(FACTION_B, second.territories().get(0).ownerFactionId());
        MapDelta delta = MapCodec.diff(first, second);
        assertEquals(1, delta.changedTerritories().size());
        assertEquals(FACTION_B, delta.changedTerritories().get(0).ownerFactionId());

        FactionTerritory inactive = transferred.withActive(false, 6L, "test-disable");
        data.putFactionTerritory(inactive);
        MapSnapshot third = MapSnapshotBuilder.build(data);
        assertTrue(third.territories().isEmpty());
        assertTrue(MapCodec.diff(second, third).removedTerritories().contains(territory.id()));

        data.removeFactionTerritory(territory.id());
        assertTrue(data.factionTerritories().isEmpty());
    }

    @Test
    void markerBuilderUsesAuthoritativeActiveSettlementsAndExcludesDestroyed() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord active = settlement(data, "ActiveTown", FACTION_A);
        SettlementRecord doomed = settlement(data, "DoomedTown", FACTION_B);
        long revision = data.mapRevision();
        data.putLifecycle(new SettlementLifecycleRecord(doomed.id(), SettlementLifecycleState.DESTROYED,
                0, 1, 0, null, UUID.randomUUID(), 10L, 10L, "destroyed"));
        assertTrue(data.mapRevision() > revision);
        MapSnapshot snapshot = MapSnapshotBuilder.build(data);
        assertEquals(1, snapshot.markers().size());
        MapMarker marker = snapshot.markers().get(0);
        assertEquals(active.id(), marker.settlementId());
        assertEquals("ActiveTown", marker.name());
        assertEquals(FACTION_A, marker.factionId());
        assertEquals("New World Union", marker.factionName());
        assertEquals("town", marker.stage());
        assertEquals("ACTIVE", marker.lifecycleState());
        assertEquals(Level.OVERWORLD.location().toString(), marker.dimensionId());
        assertEquals(128, marker.x());
        assertEquals(70, marker.y());
        assertEquals(256, marker.z());
        assertEquals(FactionVisuals.colorFor(FACTION_A), marker.colorArgb());
        assertNotNull(marker.symbol());
        assertTrue(snapshot.factionNames().containsKey(FACTION_A));

        // Rename or faction change updates the marker and emits a delta marker change.
        SettlementRecord renamed = new SettlementRecord(active.id(), "RenamedTown", active.cultureId(),
                FACTION_C, active.dimension(), active.center(), active.stage(), active.population(),
                active.foundedTick());
        data.update(renamed);
        MapSnapshot afterRename = MapSnapshotBuilder.build(data);
        MapDelta delta = MapCodec.diff(snapshot, afterRename);
        assertEquals(1, delta.changedMarkers().size());
        assertEquals("RenamedTown", delta.changedMarkers().get(0).name());
        assertEquals(FACTION_C, delta.changedMarkers().get(0).factionId());
        assertEquals("Eastern Pact", delta.changedMarkers().get(0).factionName());
        assertTrue(delta.changedMarkers().get(0).sameContent(
                afterRename.markers().stream().filter(m -> m.settlementId().equals(active.id())).findFirst().orElseThrow()));
        // Population-only update must not spam map revision/deltas.
        long beforePop = data.mapRevision();
        SettlementRecord sameVisible = new SettlementRecord(renamed.id(), renamed.name(), renamed.cultureId(),
                renamed.factionId(), renamed.dimension(), renamed.center(), renamed.stage(), 9,
                renamed.foundedTick());
        data.update(sameVisible);
        assertEquals(beforePop, data.mapRevision());
    }

    @Test
    void snapshotDeltaCodecAndClientCacheHandlePagesDeltasStaleDuplicateAndPartialData() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord active = settlement(data, "CodecTown", FACTION_A);
        FactionTerritory territory = territory(FACTION_A, "minecraft:overworld", 0, 0, 3, 3);
        data.putFactionTerritory(territory);
        MapSnapshot revision0 = MapSnapshotBuilder.build(data);
        byte[] bytes0 = MapCodec.encodeSnapshot(revision0);
        assertTrue(bytes0.length > 0 && bytes0.length <= MapCodec.MAX_ENCODED_BYTES);
        MapSnapshot decoded0 = MapCodec.decodeSnapshot(bytes0);
        assertEquals(revision0.revision(), decoded0.revision());
        assertEquals(1, decoded0.markers().size());
        assertEquals(1, decoded0.territories().size());
        assertEquals(16, decoded0.territories().get(0).chunkCells().size());
        assertEquals(ClientMapCache.Result.APPLIED, sendSnapshot(bytes0, revision0.revision()));
        assertEquals(revision0.revision(), ClientMapCache.revision());
        assertEquals(1, ClientMapCache.markerMap().size());
        assertFalse(ClientMapCache.resyncNeeded());

        // Same content with newer revision produces an empty delta (no full snapshot rebroadcast).
        MapSnapshot sameNext = revision0.withRevision(revision0.revision() + 1);
        MapDelta emptyDelta = MapCodec.diff(revision0, sameNext);
        assertTrue(emptyDelta.isEmpty());
        assertEquals(ClientMapCache.Result.APPLIED, sendSnapshot(MapCodec.encodeSnapshot(sameNext),
                sameNext.revision()));
        long base = ClientMapCache.revision();

        // Rename + territory transfer in one delta.
        SettlementRecord renamed = new SettlementRecord(active.id(), "CodecTownRenamed", active.cultureId(),
                FACTION_B, active.dimension(), active.center(), active.stage(), active.population(),
                active.foundedTick());
        data.update(renamed);
        data.putFactionTerritory(territory.withOwner(FACTION_B, 20L, "test"));
        MapSnapshot revision2 = MapSnapshotBuilder.build(data);
        MapDelta delta = MapCodec.diff(sameNext, revision2);
        assertEquals(1, delta.changedMarkers().size());
        assertEquals(1, delta.changedTerritories().size());
        byte[] deltaBytes = MapCodec.encodeDelta(delta);
        MapDelta decodedDelta = MapCodec.decodeDelta(deltaBytes);
        assertEquals(1, decodedDelta.changedMarkers().size());
        UUID transfer = UUID.randomUUID();
        assertEquals(ClientMapCache.Result.APPLIED, ClientMapCache.acceptTransfer(1, transfer, revision2.revision(),
                0, 1, deltaBytes.length, ClientMapCache.crc32(deltaBytes), deltaBytes));
        assertEquals("CodecTownRenamed", ClientMapCache.markerMap().get(active.id()).name());
        assertEquals(FACTION_B, ClientMapCache.territoryMap().get(territory.id()).ownerFactionId());
        assertEquals(revision2.revision(), ClientMapCache.revision());

        // Duplicate/stale delta and stale snapshot are ignored without changing state.
        assertEquals(ClientMapCache.Result.IGNORED_STALE_OR_DUPLICATE, ClientMapCache.acceptTransfer(1, transfer,
                revision2.revision(), 0, 1, deltaBytes.length, ClientMapCache.crc32(deltaBytes), deltaBytes));
        assertEquals(ClientMapCache.Result.IGNORED_STALE_OR_DUPLICATE, sendSnapshot(bytes0, revision0.revision()));
        assertEquals(revision2.revision(), ClientMapCache.revision());

        // Delta with wrong base triggers resync request; bad CRC and out-of-order pages reject safely.
        MapDelta gap = new MapDelta(revision2.revision() + 5, revision2.revision() + 6, List.of(), List.of(),
                List.of(), List.of(), Map.of());
        byte[] gapBytes = MapCodec.encodeDelta(gap);
        assertEquals(ClientMapCache.Result.REJECTED_RESYNC, ClientMapCache.acceptTransfer(1, UUID.randomUUID(),
                gap.revision(), 0, 1, gapBytes.length, ClientMapCache.crc32(gapBytes), gapBytes));
        assertTrue(ClientMapCache.resyncNeeded());
        ClientMapCache.consumeResyncRequest();
        byte[] badCrc = MapCodec.encodeSnapshot(revision0);
        assertEquals(ClientMapCache.Result.REJECTED_RESYNC, ClientMapCache.acceptTransfer(0, UUID.randomUUID(),
                revision0.revision(), 0, 1, badCrc.length, ClientMapCache.crc32(badCrc) ^ 1, badCrc));
        assertTrue(ClientMapCache.resyncNeeded());
        byte[] large; // force multi-page snapshot and out-of-order page rejection
        List<MapMarker> markers = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            markers.add(new MapMarker(UUID.randomUUID(), "minecraft:overworld", i, 64, i,
                    "SettlementMarkerLongName" + i, FACTION_A, "New World Union", "SETTLEMENT", "town",
                    "ACTIVE", 0x3B82F6, "NW", 30L));
        }
        MapSnapshot multi = new MapSnapshot(30L, markers, List.of(), Map.of(FACTION_A, "New World Union"));
        large = MapCodec.encodeSnapshot(multi);
        List<byte[]> multiPages = pages(large);
        assertTrue(multiPages.size() >= 2);
        UUID multiTransfer = UUID.randomUUID();
        assertEquals(ClientMapCache.Result.REJECTED_RESYNC, ClientMapCache.acceptTransfer(0, multiTransfer, 30L,
                1, multiPages.size(), large.length, ClientMapCache.crc32(large), multiPages.get(1)));
        ClientMapCache.consumeResyncRequest();
        int crcMulti = ClientMapCache.crc32(large);
        ClientMapCache.Result firstPage = ClientMapCache.acceptTransfer(0, multiTransfer, 30L, 0, multiPages.size(),
                large.length, crcMulti, multiPages.get(0));
        assertEquals(ClientMapCache.Result.ACCEPTED, firstPage);
        assertEquals(ClientMapCache.Result.IGNORED_STALE_OR_DUPLICATE, ClientMapCache.acceptTransfer(0,
                multiTransfer, 30L, 0, multiPages.size(), large.length, crcMulti, multiPages.get(0)));
        ClientMapCache.Result finalResult = null;
        for (int i = 1; i < multiPages.size(); i++) {
            finalResult = ClientMapCache.acceptTransfer(0, multiTransfer, 30L, i, multiPages.size(), large.length,
                    crcMulti, multiPages.get(i));
        }
        assertEquals(ClientMapCache.Result.APPLIED, finalResult);
        assertEquals(200, ClientMapCache.markerMap().size());
    }

    @Test
    void oversizedAndMalformedCodecPayloadsAreRejected() throws Exception {
        List<MapMarker> tooMany = new ArrayList<>();
        for (int i = 0; i < MapCodec.MAX_MARKERS + 1; i++) {
            tooMany.add(new MapMarker(UUID.randomUUID(), "minecraft:overworld", 0, 0, 0, "x", FACTION_A,
                    "New World Union", "SETTLEMENT", "camp", "ACTIVE", 0, "NW", 1L));
        }
        MapSnapshot snapshot = new MapSnapshot(1L, tooMany, List.of(), Map.of());
        assertThrows(IOException.class, () -> MapCodec.encodeSnapshot(snapshot));
        assertThrows(IOException.class, () -> MapCodec.decodeSnapshot(new byte[] {1, 2, 3}));
        List<Long> tooManyCells = new ArrayList<>();
        for (int i = 0; i <= FactionTerritory.MAX_CHUNKS_PER_TERRITORY; i++) tooManyCells.add((long) i);
        assertThrows(IllegalArgumentException.class, () -> new FactionTerritory(UUID.randomUUID(), FACTION_A,
                "minecraft:overworld", tooManyCells, 1L, 0L, 0L, true, "test"));
    }

    @Test
    void factionVisualIdentityIsDeterministicAndDistinctForKnownBlocs() {
        int a = FactionVisuals.colorFor(FACTION_A);
        int b = FactionVisuals.colorFor(FACTION_B);
        int c = FactionVisuals.colorFor(FACTION_C);
        assertEquals(a, FactionVisuals.colorFor(FACTION_A));
        assertTrue(a != b && b != c && a != c);
        assertTrue(FactionVisuals.borderArgb(FACTION_A) >>> 24 > 0x80);
        assertTrue(FactionVisuals.fillArgb(FACTION_A) >>> 24 < 0x80);
        assertEquals("NW", FactionVisuals.symbolFor(FACTION_A, "New World Union"));
        assertEquals("N", FactionVisuals.symbolFor("", ""));
        assertEquals(FactionVisuals.waypointColorIndex(FACTION_A),
                FactionVisuals.waypointColorIndex(FACTION_A));
        assertThrows(IllegalArgumentException.class, () -> new FactionTerritory(UUID.randomUUID(), "bad id!",
                "minecraft:overworld", List.of(FactionTerritory.chunkKey(0, 0)), 1L, 0L, 0L, true, "test"));
    }

    @Test
    void xaeroOptionalAdapterVersionGatesAreExact() {
        assertTrue(XaeroMapBridge.isSupportedVersion("26.6.0", "26.6.0"));
        assertTrue(XaeroMapBridge.isSupportedVersion("26.6.0+abc", "26.6.0"));
        assertTrue(XaeroMapBridge.isSupportedVersion("v1.47.0-beta", "1.47.0"));
        assertFalse(XaeroMapBridge.isSupportedVersion("26.6.01", "26.6.0"));
        assertFalse(XaeroMapBridge.isSupportedVersion("26.5.0", "26.6.0"));
        assertFalse(XaeroMapBridge.isSupportedVersion("1.47.1", "1.47.0"));
        assertFalse(XaeroMapBridge.isSupportedVersion(null, "1.47.0"));
    }

    @Test
    void diagnosticSnapshotDoesNotAdvancePublishedRevision() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        data.putFactionTerritory(territory(FACTION_A, "minecraft:overworld", 0, 0, 0, 0));
        Constructor<CartographyService> constructor = CartographyService.class.getDeclaredConstructor(
                NewFrontiersWorldData.class, MinecraftServer.class, SimulationScheduler.class);
        constructor.setAccessible(true);
        CartographyService service = constructor.newInstance(data, null, null);
        Field published = CartographyService.class.getDeclaredField("lastPublishedRevision");
        published.setAccessible(true);
        Field snapshotField = CartographyService.class.getDeclaredField("lastSnapshot");
        snapshotField.setAccessible(true);
        long revision = data.mapRevision();
        published.setLong(service, revision);
        snapshotField.set(service, MapSnapshotBuilder.build(data));
        data.putFactionTerritory(territory(FACTION_B, "minecraft:overworld", 1, 0, 1, 0));
        long nextRevision = data.mapRevision();
        assertTrue(nextRevision > revision);
        assertEquals(nextRevision, service.snapshot().revision());
        assertEquals(revision, service.publishedRevision());
    }

    @Test
    void largeTerritorySnapshotStaysBoundedAndRoundTrips() throws Exception {
        List<Long> cells = new ArrayList<>();
        for (int x = 0; x < 64; x++) for (int z = 0; z < 64; z++) cells.add(FactionTerritory.chunkKey(x, z));
        FactionTerritory large = new FactionTerritory(UUID.randomUUID(), FACTION_A, "minecraft:overworld",
                cells, 1L, 0L, 0L, true, "test");
        MapSnapshot snapshot = new MapSnapshot(5L, List.of(), List.of(large), Map.of(FACTION_A, "New World Union"));
        byte[] encoded = MapCodec.encodeSnapshot(snapshot);
        assertTrue(encoded.length <= MapCodec.MAX_ENCODED_BYTES);
        MapSnapshot decoded = MapCodec.decodeSnapshot(encoded);
        assertEquals(4096, decoded.territories().get(0).chunkCells().size());
        List<TerritoryBoundary.Segment> segments = TerritoryBoundary.boundarySegments(
                TerritoryBoundary.ownershipMap(decoded.territories(), "minecraft:overworld"));
        assertEquals(256, segments.size());
        assertTrue(segments.stream().allMatch(s -> s.ownerFactionId().equals(FACTION_A)
                && s.neighborFactionId() == null));
    }
}

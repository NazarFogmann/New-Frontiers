package com.newfrontiers.core.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.logistics.LogisticsRequest;
import com.newfrontiers.logistics.LogisticsStatus;
import com.newfrontiers.logistics.NetworkConnection;
import com.newfrontiers.logistics.TransportModes;
import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.logistics.WaypointCategory;
import com.newfrontiers.politics.DiplomacyKey;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class NewFrontiersWorldDataTest {
    private static SettlementRecord record(String name) {
        return record(UUID.randomUUID(), name);
    }

    private static SettlementRecord record(UUID id, String name) {
        return new SettlementRecord(
                id, name, "north_american", "new_world_union",
                Level.OVERWORLD, new BlockPos(10, 70, -20), SettlementStage.CAMP, 4, 500L);
    }

    private static CompoundTag rootWith(SettlementRecord... records) {
        CompoundTag root = new CompoundTag();
        root.putInt("schemaVersion", NewFrontiersWorldData.CURRENT_SCHEMA_VERSION);
        ListTag list = new ListTag();
        for (SettlementRecord record : records) {
            list.add(record.toTag());
        }
        root.put("settlements", list);
        root.put("npcs", new ListTag());
        root.put("economies", new ListTag());
        root.put("diplomacy", new ListTag());
        return root;
    }

    @Test
    void emptyWorldDataIsWritableSchemaOne() {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        assertTrue(data.isWritable());
        assertEquals(NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, data.schemaVersion());
        assertEquals(0, data.settlementCount());
        assertFalse(data.isDirty());
    }

    @Test
    void emptyWorldDataRoundTrips() {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        CompoundTag saved = data.save(new CompoundTag(), null);

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(saved, null);
        assertTrue(loaded.isWritable());
        assertEquals(NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, loaded.schemaVersion());
        assertEquals(0, loaded.settlementCount());
        assertFalse(loaded.isDirty());
    }

    @Test
    void singleSettlementRoundTrips() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord record = record("Solo");
        data.add(record);

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(data.save(new CompoundTag(), null), null);
        assertEquals(1, loaded.settlementCount());
        assertEquals(record, loaded.get(record.id()).orElseThrow());
        assertFalse(loaded.isDirty());
    }

    @Test
    void multipleSettlementsRoundTrip() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord first = record("Alpha");
        SettlementRecord second = new SettlementRecord(
                UUID.randomUUID(), "Beta", "chinese", "eastern_pact",
                Level.OVERWORLD, new BlockPos(-100, 64, 300), SettlementStage.TOWN, 25, 9000L);
        SettlementRecord third = record("Gamma");
        data.add(first);
        data.add(second);
        data.add(third);

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(data.save(new CompoundTag(), null), null);
        assertEquals(3, loaded.settlementCount());
        assertEquals(second, loaded.get(second.id()).orElseThrow());
        assertEquals("newfrontiers:chinese", loaded.get(second.id()).orElseThrow().cultureId());
    }

    @Test
    void deletionRoundTrips() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord record = record("Delete me");
        data.add(record);
        data.setDirty(false);

        assertEquals(record, data.remove(record.id()).orElseThrow());
        assertTrue(data.isDirty());
        assertEquals(0, data.settlementCount());

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(data.save(new CompoundTag(), null), null);
        assertEquals(0, loaded.settlementCount());
        assertTrue(loaded.get(record.id()).isEmpty());
    }

    @Test
    void addAndRemoveMarkDirty() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord record = record("Dirty");
        assertFalse(data.isDirty());
        data.add(record);
        assertTrue(data.isDirty());
        data.setDirty(false);
        data.remove(record.id());
        assertTrue(data.isDirty());
    }

    @Test
    void duplicateAddIsRejected() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord record = record("Duplicate");
        data.add(record);
        assertThrows(SettlementDataException.class, () -> data.add(record));
        assertEquals(1, data.settlementCount());
    }

    @Test
    void updateMarksDirtyAndRoundTrips() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord original = record("Before");
        data.add(original);
        data.setDirty(false);

        SettlementRecord updated = new SettlementRecord(
                original.id(), "After", original.cultureId(), original.factionId(),
                original.dimension(), original.center(), SettlementStage.VILLAGE, 8, original.foundedTick());
        data.update(updated);
        assertTrue(data.isDirty());

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(data.save(new CompoundTag(), null), null);
        assertEquals(updated, loaded.get(original.id()).orElseThrow());
    }

    @Test
    void updateUnknownIdIsRejected() {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        assertThrows(SettlementDataException.class, () -> data.update(record("Missing")));
    }

    @Test
    void malformedRecordIsQuarantinedAndPreserved() throws Exception {
        SettlementRecord valid = record("Valid");
        CompoundTag bad = record("Invalid").toTag();
        bad.putInt("population", -5);

        CompoundTag root = rootWith(valid);
        ((ListTag) root.get("settlements")).add(bad);

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertTrue(loaded.isWritable());
        assertEquals(1, loaded.settlementCount());
        assertEquals(1, loaded.rejectedCount());
        assertEquals(-5, loaded.rejectedRecords().getFirst().tag().getInt("population"));

        NewFrontiersWorldData reloaded = NewFrontiersWorldData.load(loaded.save(new CompoundTag(), null), null);
        assertEquals(1, reloaded.settlementCount());
        assertEquals(1, reloaded.rejectedCount());
    }

    @Test
    void duplicateIdsAreQuarantined() {
        SettlementRecord record = record("Same id");
        CompoundTag root = rootWith(record, record);

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertEquals(1, loaded.settlementCount());
        assertEquals(1, loaded.rejectedCount());
        assertTrue(loaded.rejectedRecords().getFirst().reason().contains("duplicate"));
    }

    @Test
    void unknownStageIsQuarantined() {
        CompoundTag bad = record("Future stage").toTag();
        bad.putString("stage", "orbital");

        CompoundTag root = rootWith();
        ((ListTag) root.get("settlements")).add(bad);

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertEquals(0, loaded.settlementCount());
        assertEquals(1, loaded.rejectedCount());
        assertTrue(loaded.rejectedRecords().getFirst().reason().contains("stage"));
    }

    @Test
    void futureSchemaIsReadOnlyAndNotDowngraded() throws Exception {
        CompoundTag root = rootWith(record("Future"));
        root.putInt("schemaVersion", 7);
        root.putString("marker", "must survive");

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertFalse(loaded.isWritable());
        assertTrue(loaded.loadError().contains("future schema"));
        assertEquals(0, loaded.settlementCount());

        CompoundTag saved = loaded.save(new CompoundTag(), null);
        assertEquals(7, saved.getInt("schemaVersion"));
        assertEquals("must survive", saved.getString("marker"));
        assertEquals("must survive", loaded.save(new CompoundTag(), null).getString("marker"));

        assertThrows(SettlementDataException.class, () -> loaded.add(record("Blocked")));
    }

    @Test
    void olderUnsupportedSchemaIsReadOnly() {
        CompoundTag root = rootWith(record("Old"));
        root.putInt("schemaVersion", 0);

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertFalse(loaded.isWritable());
        assertTrue(loaded.loadError().contains("migration"));
        assertEquals(0, loaded.settlementCount());
    }

    @Test
    void missingSchemaIsRejectedWithoutOverwrite() {
        CompoundTag root = rootWith(record("No schema"));
        root.remove("schemaVersion");

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertFalse(loaded.isWritable());
        assertTrue(loaded.loadError().contains("schemaVersion"));
        assertEquals("No schema", loaded.save(new CompoundTag(), null)
                .getList("settlements", 10).getCompound(0).getString("name"));
    }

    @Test
    void malformedRootIsRejected() {
        CompoundTag root = new CompoundTag();
        root.putInt("schemaVersion", 1);
        root.putString("settlements", "not a list");

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertFalse(loaded.isWritable());
        assertTrue(loaded.loadError().contains("settlements"));
    }

    @Test
    void readOnlyDataIgnoresDirtyRequests() {
        CompoundTag root = rootWith();
        root.putInt("schemaVersion", 99);

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        loaded.setDirty(true);
        assertFalse(loaded.isDirty());
    }

    @Test
    void backupFailureBlocksWritesAndPreservesData() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        data.add(record("Preserved"));
        data.blockWrites("simulated backup failure");
        assertTrue(data.isReadOnly());
        assertThrows(SettlementDataException.class, () -> data.add(record("Blocked")));
        assertTrue(data.settlementCount() == 1);
    }

    @Test
    void schemaVersionIsPersisted() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        data.add(record("Versioned"));
        CompoundTag saved = data.save(new CompoundTag(), null);
        assertNotNull(saved);
        assertEquals(NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, saved.getInt("schemaVersion"));
    }

    @Test
    void rejectedRecordsSurviveMultipleSaves() throws Exception {
        CompoundTag bad = record("Bad").toTag();
        bad.putString("stage", "unknown");
        CompoundTag root = rootWith(record("Good"));
        ((ListTag) root.get("settlements")).add(bad);

        NewFrontiersWorldData first = NewFrontiersWorldData.load(root, null);
        NewFrontiersWorldData second = NewFrontiersWorldData.load(first.save(new CompoundTag(), null), null);
        NewFrontiersWorldData third = NewFrontiersWorldData.load(second.save(new CompoundTag(), null), null);

        assertEquals(1, third.settlementCount());
        assertEquals(1, third.rejectedCount());
    }

    @Test
    void allStagesRoundTrip() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        for (SettlementStage stage : SettlementStage.values()) {
            data.add(new SettlementRecord(
                    UUID.randomUUID(), "Stage " + stage.id(), "soviet", "eastern_pact",
                    Level.OVERWORLD, BlockPos.ZERO, stage, 5, 10L));
        }
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(data.save(new CompoundTag(), null), null);
        assertEquals(SettlementStage.values().length, loaded.settlementCount());
    }

    @Test
    void loadReportsReadOnlySchema() {
        CompoundTag root = rootWith();
        root.putInt("schemaVersion", 7);
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertEquals(7, loaded.schemaVersion());
        assertTrue(loaded.isReadOnly());
    }

    @Test
    void diplomacyRelationRoundTripsAndRejectsOutOfRange() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        DiplomacyKey key = DiplomacyKey.of(
                ResourceLocation.parse("newfrontiers:new_world_union"),
                ResourceLocation.parse("newfrontiers:eastern_pact"));
        data.setRelation(key, -37);
        data.setDirty(false);

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(data.save(new CompoundTag(), null), null);
        assertEquals(-37, loaded.storedRelation(key).orElseThrow());
        assertThrows(SettlementDataException.class, () -> loaded.setRelation(key, 101));
        assertEquals(-37, loaded.storedRelation(key).orElseThrow());
    }

    @Test
    void duplicateDiplomacyPairIsQuarantined() {
        CompoundTag root = rootWith();
        ListTag diplomacy = (ListTag) root.get("diplomacy");
        CompoundTag relation = new CompoundTag();
        relation.putString("a", "newfrontiers:new_world_union");
        relation.putString("b", "newfrontiers:eastern_pact");
        relation.putInt("value", 10);
        diplomacy.add(relation);
        CompoundTag duplicate = relation.copy();
        duplicate.putInt("value", 20);
        diplomacy.add(duplicate);

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertEquals(1, loaded.diplomacyRelations().size());
        assertEquals(1, loaded.rejectedCount());
    }

    @Test
    void malformedDiplomacyRecordIsQuarantinedWithoutLosingWorld() {
        CompoundTag root = rootWith(record("Diplomacy Quarantine"));
        ListTag agreements = new ListTag();
        CompoundTag malformed = new CompoundTag();
        malformed.putString("type", "NOT_A_REAL_AGREEMENT");
        agreements.add(malformed);
        root.put("agreements", agreements);

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertTrue(loaded.isWritable());
        assertEquals(1, loaded.settlementCount());
        assertEquals(1, loaded.rejectedCount());
        assertTrue(loaded.agreements().isEmpty());
    }

    @Test
    void waypointNetworkAndLogisticsRoundTrip() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord settlement = record("Logistics Town");
        data.add(settlement);
        Waypoint a = new Waypoint(UUID.randomUUID(), "Granary", Level.OVERWORLD,
                new BlockPos(10, 70, -20), settlement.id(), WaypointCategory.STORAGE, true, 10L, 10L, "");
        Waypoint b = new Waypoint(UUID.randomUUID(), "Workshop", Level.OVERWORLD,
                new BlockPos(40, 70, -20), settlement.id(), WaypointCategory.PRODUCTION, true, 11L, 11L,
                "production");
        data.addWaypoint(a);
        data.addWaypoint(b);
        NetworkConnection connection = new NetworkConnection(UUID.randomUUID(), a.id(), b.id(),
                TransportModes.ROAD, true, true, 2.5, 16, 40L, "no-hazmat", 12L);
        data.addConnection(connection);
        LogisticsRequest request = new LogisticsRequest(UUID.randomUUID(), a.id(), b.id(),
                ItemResource.parse("minecraft:wheat"), 32, 0, 0, 0, "settlement:" + settlement.id(),
                20L, 20L, LogisticsStatus.PENDING, 5, 0L, null, "");
        data.addLogisticsRequest(request);

        CompoundTag saved = data.save(new CompoundTag(), null);
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(saved, null);

        assertEquals(a, loaded.waypoint(a.id()).orElseThrow());
        assertEquals(b, loaded.waypoint(b.id()).orElseThrow());
        assertEquals(connection, loaded.connection(connection.id()).orElseThrow());
        assertEquals(request, loaded.logisticsRequest(request.id()).orElseThrow());
        assertEquals(0, loaded.rejectedCount());
    }

    @Test
    void duplicateWaypointIdIsQuarantined() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        Waypoint waypoint = new Waypoint(UUID.randomUUID(), "Original", Level.OVERWORLD, BlockPos.ZERO,
                null, WaypointCategory.GENERIC, true, 0L, 0L, "");
        data.addWaypoint(waypoint);
        CompoundTag root = data.save(new CompoundTag(), null);
        CompoundTag duplicate = waypoint.toTag();
        duplicate.putString("name", "Duplicate");
        ((ListTag) root.get("waypoints")).add(duplicate);

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertEquals(1, loaded.waypoints().size());
        assertEquals(1, loaded.rejectedCount());
        assertEquals("Original", loaded.waypoint(waypoint.id()).orElseThrow().name());
    }

    @Test
    void duplicateConnectionIdentityIsQuarantined() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        Waypoint a = new Waypoint(UUID.randomUUID(), "A", Level.OVERWORLD, new BlockPos(0, 64, 0),
                null, WaypointCategory.GENERIC, true, 0L, 0L, "");
        Waypoint b = new Waypoint(UUID.randomUUID(), "B", Level.OVERWORLD, new BlockPos(10, 64, 0),
                null, WaypointCategory.GENERIC, true, 0L, 0L, "");
        data.addWaypoint(a);
        data.addWaypoint(b);
        NetworkConnection connection = new NetworkConnection(UUID.randomUUID(), a.id(), b.id(),
                TransportModes.ROAD, false, true, 1.0, 0, 0L, "", 0L);
        data.addConnection(connection);
        CompoundTag root = data.save(new CompoundTag(), null);
        CompoundTag duplicate = connection.toTag();
        duplicate.putUUID("id", UUID.randomUUID());
        duplicate.putDouble("cost", 5.0);
        ((ListTag) root.get("networkConnections")).add(duplicate);

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertEquals(1, loaded.connections().size());
        assertEquals(1, loaded.rejectedCount());
        assertEquals(1.0, loaded.connections().getFirst().cost(), 1.0e-9);
    }

    @Test
    void connectionWithUnknownEndpointIsQuarantined() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        Waypoint a = new Waypoint(UUID.randomUUID(), "A", Level.OVERWORLD, new BlockPos(0, 64, 0),
                null, WaypointCategory.GENERIC, true, 0L, 0L, "");
        Waypoint b = new Waypoint(UUID.randomUUID(), "B", Level.OVERWORLD, new BlockPos(10, 64, 0),
                null, WaypointCategory.GENERIC, true, 0L, 0L, "");
        data.addWaypoint(a);
        data.addWaypoint(b);
        data.addConnection(new NetworkConnection(UUID.randomUUID(), a.id(), b.id(), TransportModes.ROAD,
                false, true, 1.0, 0, 0L, "", 0L));
        CompoundTag root = data.save(new CompoundTag(), null);
        CompoundTag connection = (CompoundTag) ((ListTag) root.get("networkConnections")).get(0);
        connection.putUUID("source", UUID.randomUUID());

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertEquals(2, loaded.waypoints().size());
        assertTrue(loaded.connections().isEmpty());
        assertEquals(1, loaded.rejectedCount());
    }

    @Test
    void requestWithUnknownWaypointIsQuarantined() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        Waypoint a = new Waypoint(UUID.randomUUID(), "A", Level.OVERWORLD, new BlockPos(0, 64, 0),
                null, WaypointCategory.GENERIC, true, 0L, 0L, "");
        Waypoint b = new Waypoint(UUID.randomUUID(), "B", Level.OVERWORLD, new BlockPos(10, 64, 0),
                null, WaypointCategory.GENERIC, true, 0L, 0L, "");
        data.addWaypoint(a);
        data.addWaypoint(b);
        data.addLogisticsRequest(new LogisticsRequest(UUID.randomUUID(), a.id(), b.id(),
                ItemResource.parse("minecraft:wheat"), 1, 0, 0, 0, "console", 0L, 0L,
                LogisticsStatus.PENDING, 0, 0L, null, ""));
        CompoundTag root = data.save(new CompoundTag(), null);
        CompoundTag request = (CompoundTag) ((ListTag) root.get("logisticsRequests")).get(0);
        request.putUUID("destination", UUID.randomUUID());

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertTrue(loaded.logisticsRequests().isEmpty());
        assertEquals(1, loaded.rejectedCount());
    }

    @Test
    void malformedWaypointIsQuarantinedWithoutLosingWorld() throws Exception {
        CompoundTag root = rootWith(record("Waypoint Quarantine"));
        ListTag waypoints = new ListTag();
        Waypoint good = new Waypoint(UUID.randomUUID(), "Good", Level.OVERWORLD, BlockPos.ZERO, null,
                WaypointCategory.GENERIC, true, 0L, 0L, "");
        waypoints.add(good.toTag());
        CompoundTag bad = good.toTag();
        bad.putUUID("id", UUID.randomUUID());
        bad.putString("category", "not_a_category");
        waypoints.add(bad);
        root.put("waypoints", waypoints);

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertTrue(loaded.isWritable());
        assertEquals(1, loaded.settlementCount());
        assertEquals(1, loaded.waypoints().size());
        assertEquals(1, loaded.rejectedCount());
    }

    @Test
    void waypointSettlementReferenceIsValidatedOnLoad() throws Exception {
        CompoundTag root = rootWith(record("Reference"));
        ListTag waypoints = new ListTag();
        Waypoint orphan = new Waypoint(UUID.randomUUID(), "Orphan", Level.OVERWORLD, BlockPos.ZERO,
                UUID.randomUUID(), WaypointCategory.GENERIC, true, 0L, 0L, "");
        waypoints.add(orphan.toTag());
        root.put("waypoints", waypoints);

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertTrue(loaded.waypoints().isEmpty());
        assertEquals(1, loaded.rejectedCount());
        assertTrue(loaded.rejectedRecords().getFirst().reason().contains("unknown settlement"));
    }
}

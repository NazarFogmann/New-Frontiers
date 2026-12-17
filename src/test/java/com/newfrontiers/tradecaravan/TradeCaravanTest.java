// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.tradecaravan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class TradeCaravanTest {
    private static SettlementRecord settlement(String name) {
        return new SettlementRecord(UUID.randomUUID(), name, "newfrontiers:north_american",
                "newfrontiers:new_world_union", Level.OVERWORLD, new BlockPos(10, 70, 10),
                SettlementStage.CAMP, 1, 1L);
    }

    @Test
    void emptyManifestShipmentAndInvalidBoundsAreRejected() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class, () -> new TradeCaravanRecords.TradeShipmentRecord(
                UUID.randomUUID(), a, a, "", "", "minecraft:overworld", List.of(),
                List.of(), List.of(), List.of(), 0L, 0L, 0L, 0L, List.of(), 0, null, List.of(),
                TradeCaravanRecords.ShipmentStage.IN_TRANSIT, "", 0, 0L, 0L, 0L));
        assertThrows(IllegalArgumentException.class, () -> new TradeCaravanRecords.TradeShipmentRecord(
                UUID.randomUUID(), a, b, "", "", "not a dimension", List.of(),
                List.of(), List.of(), List.of(), 0L, 0L, 0L, 0L, List.of(), 0, null, List.of(),
                TradeCaravanRecords.ShipmentStage.IN_TRANSIT, "", 0, 0L, 0L, 0L));
        assertThrows(IllegalArgumentException.class, () -> new TradeCaravanRecords.TradeShipmentRecord(
                UUID.randomUUID(), a, b, "", "", "minecraft:overworld", List.of(),
                List.of(), List.of(), List.of(), 0L, 0L, 0L, 0L, List.of(), 0, null, List.of(),
                TradeCaravanRecords.ShipmentStage.IN_TRANSIT, "", 0, 0L, 0L, 0L));
        List<BlockPos> tooMany = new ArrayList<>();
        for (int i = 0; i < TradeCaravanRecords.MAX_ROUTE_POINTS + 1; i++) tooMany.add(new BlockPos(i, 70, 0));
        assertThrows(IllegalArgumentException.class, () -> new TradeCaravanRecords.TradeShipmentRecord(
                UUID.randomUUID(), a, b, "", "", "minecraft:overworld", List.of(),
                List.of(), List.of(), List.of(), 0L, 0L, 0L, 0L, tooMany, 0, null, List.of(),
                TradeCaravanRecords.ShipmentStage.IN_TRANSIT, "", 0, 0L, 0L, 0L));
        List<UUID> escorts = new ArrayList<>();
        for (int i = 0; i < TradeCaravanRecords.MAX_ESCORTS + 1; i++) escorts.add(UUID.randomUUID());
        assertThrows(IllegalArgumentException.class, () -> new TradeCaravanRecords.TradeShipmentRecord(
                UUID.randomUUID(), a, b, "", "", "minecraft:overworld", List.of(),
                List.of(), List.of(), List.of(), 0L, 0L, 0L, 0L, List.of(), 0, null, escorts,
                TradeCaravanRecords.ShipmentStage.IN_TRANSIT, "", 0, 0L, 0L, 0L));
        assertThrows(IllegalArgumentException.class, () -> new TradeCaravanRecords.TradeIncidentRecord(
                UUID.randomUUID(), UUID.randomUUID(), TradeCaravanRecords.IncidentType.ROBBERY, null, null,
                "", List.of(), -1L, "", 0L));
    }

    @Test
    void purseConservesEscrowAcrossDeliverStealRefund() throws Exception {
        UUID shipmentId = UUID.randomUUID();
        UUID source = UUID.randomUUID();
        UUID destination = UUID.randomUUID();
        TradeCaravanRecords.TradeCaravanPurseRecord purse = TradeCaravanRecords.TradeCaravanPurseRecord
                .escrow(shipmentId, source, destination, 1000L, null, 1L);
        assertEquals(1000L, purse.remaining());
        purse = purse.deliver(300L, 2L).steal(200L, 3L).refund(500L, 4L);
        assertEquals(1000L, purse.initialAmount());
        assertEquals(0L, purse.remaining());
        assertEquals(300L, purse.delivered());
        assertEquals(200L, purse.stolen());
        assertEquals(500L, purse.refunded());
        assertEquals(TradeCaravanRecords.PurseStatus.SETTLED, purse.status());
        assertEquals(purse, TradeCaravanRecords.TradeCaravanPurseRecord.fromTag(purse.toTag()));
        TradeCaravanRecords.TradeCaravanPurseRecord finalPurse = purse;
        assertThrows(IllegalArgumentException.class, () -> finalPurse.deliver(1L, 5L));
        assertThrows(IllegalArgumentException.class, () -> new TradeCaravanRecords.TradeCaravanPurseRecord(
                shipmentId, source, destination, 1000L, 900L, 100L, 100L, 0L,
                TradeCaravanRecords.PurseStatus.HELD, null, 1, 1L));
        assertThrows(IllegalArgumentException.class, () -> new TradeCaravanRecords.TradeCaravanPurseRecord(
                shipmentId, source, destination, Long.MAX_VALUE, Long.MAX_VALUE, 1L, 0L, 0L,
                TradeCaravanRecords.PurseStatus.HELD, null, 1, 1L));
    }

    @Test
    void purseStatusReflectsFullyStolenAndRefundedOutcomes() {
        UUID shipmentId = UUID.randomUUID();
        UUID source = UUID.randomUUID();
        UUID destination = UUID.randomUUID();
        TradeCaravanRecords.TradeCaravanPurseRecord stolen = TradeCaravanRecords.TradeCaravanPurseRecord
                .escrow(shipmentId, source, destination, 80L, null, 1L).steal(80L, 2L);
        assertEquals(TradeCaravanRecords.PurseStatus.STOLEN, stolen.status());
        TradeCaravanRecords.TradeCaravanPurseRecord refunded = TradeCaravanRecords.TradeCaravanPurseRecord
                .escrow(shipmentId, source, destination, 80L, null, 1L).refund(80L, 2L);
        assertEquals(TradeCaravanRecords.PurseStatus.REFUNDED, refunded.status());
        TradeCaravanRecords.TradeCaravanPurseRecord zero = TradeCaravanRecords.TradeCaravanPurseRecord
                .escrow(shipmentId, source, destination, 0L, null, 1L);
        assertEquals(TradeCaravanRecords.PurseStatus.SETTLED, zero.status());
    }

    @Test
    void incidentRoundTripIsExact() throws Exception {
        TradeCaravanRecords.TradeIncidentRecord incident = new TradeCaravanRecords.TradeIncidentRecord(
                UUID.randomUUID(), UUID.randomUUID(), TradeCaravanRecords.IncidentType.ROUTE_BLOCKED,
                UUID.randomUUID(), UUID.randomUUID(), "newfrontiers:eastern_pact", List.of(), 0L,
                "route blocked", 42L);
        assertEquals(incident, TradeCaravanRecords.TradeIncidentRecord.fromTag(incident.toTag()));
        CompoundTag malformed = incident.toTag();
        malformed.putString("type", "NOT_A_TYPE");
        assertThrows(SettlementDataException.class,
                () -> TradeCaravanRecords.TradeIncidentRecord.fromTag(malformed));
    }

    @Test
    void schema17MigrationAddsEmptyTradeStoresAndPreservesExistingState() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement("MigratingTown");
        data.add(town);
        data.ensureEconomy(town.id());
        CompoundTag root = data.save(new CompoundTag(), null);
        root.putInt("schemaVersion", 16);
        root.remove("tradeShipments");
        root.remove("tradeCaravanPurses");
        root.remove("tradeIncidents");

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertTrue(loaded.wasMigrated());
        assertEquals(16, loaded.migratedFromVersion());
        assertEquals(NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, loaded.schemaVersion());
        assertEquals(town, loaded.get(town.id()).orElseThrow());
        assertTrue(loaded.tradeShipments().isEmpty());
        assertTrue(loaded.tradeCaravanPurses().isEmpty());
        assertTrue(loaded.tradeIncidents().isEmpty());
        assertTrue(loaded.isDirty());
    }

    @Test
    void schema17EmptyStoresRoundTripWithoutMigration() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement("EmptyStoreTown");
        data.add(town);
        data.ensureEconomy(town.id());
        CompoundTag saved = data.save(new CompoundTag(), null);
        assertEquals(NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, saved.getInt("schemaVersion"));
        assertTrue(saved.contains("tradeShipments"));
        assertTrue(saved.contains("tradeCaravanPurses"));
        assertTrue(saved.contains("tradeIncidents"));
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(saved, null);
        assertFalse(loaded.wasMigrated());
        assertEquals(NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, loaded.schemaVersion());
        assertTrue(loaded.tradeShipments().isEmpty());
        assertTrue(loaded.tradeCaravanPurses().isEmpty());
        assertTrue(loaded.tradeIncidents().isEmpty());
    }

    @Test
    void schema17QuarantinesMalformedAndOrphanTradeRecords() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord source = settlement("TradeSource");
        SettlementRecord destination = settlement("TradeDestination");
        data.add(source);
        data.add(destination);
        data.ensureEconomy(source.id());
        data.ensureEconomy(destination.id());
        CompoundTag broken = data.save(new CompoundTag(), null);
        ListTag shipments = (ListTag) broken.get("tradeShipments");
        CompoundTag badShipment = new CompoundTag();
        badShipment.putUUID("id", UUID.randomUUID());
        badShipment.putUUID("sourceSettlementId", source.id());
        badShipment.putUUID("destinationSettlementId", destination.id());
        badShipment.putString("dimension", "minecraft:overworld");
        badShipment.put("manifestCargo", new ListTag());
        badShipment.put("stolenCargo", new ListTag());
        badShipment.put("deliveredCargo", new ListTag());
        badShipment.put("droppedCargo", new ListTag());
        badShipment.putLong("paymentAmount", 0L);
        badShipment.put("route", new ListTag());
        badShipment.put("escortNpcIds", new ListTag());
        badShipment.putString("stage", "NOT_A_STAGE");
        shipments.add(badShipment);
        CompoundTag orphanPurse = new CompoundTag();
        orphanPurse.putUUID("shipmentId", UUID.randomUUID());
        orphanPurse.putUUID("sourceSettlementId", source.id());
        orphanPurse.putUUID("destinationSettlementId", destination.id());
        orphanPurse.putLong("initialAmount", 1L);
        orphanPurse.putLong("remaining", 1L);
        orphanPurse.putLong("delivered", 0L);
        orphanPurse.putLong("refunded", 0L);
        orphanPurse.putLong("stolen", 0L);
        orphanPurse.putString("status", "HELD");
        orphanPurse.putInt("revision", 1);
        orphanPurse.putLong("updatedTick", 1L);
        ((ListTag) broken.get("tradeCaravanPurses")).add(orphanPurse);
        CompoundTag orphanIncident = new CompoundTag();
        orphanIncident.putUUID("id", UUID.randomUUID());
        orphanIncident.putUUID("shipmentId", UUID.randomUUID());
        orphanIncident.putString("type", "ROBBERY");
        orphanIncident.putString("attackerFaction", "");
        orphanIncident.put("cargo", new ListTag());
        orphanIncident.putLong("money", 0L);
        orphanIncident.putString("message", "");
        orphanIncident.putLong("tick", 1L);
        ((ListTag) broken.get("tradeIncidents")).add(orphanIncident);
        NewFrontiersWorldData withBroken = NewFrontiersWorldData.load(broken, null);
        assertTrue(withBroken.tradeShipments().isEmpty());
        assertTrue(withBroken.tradeCaravanPurses().isEmpty());
        assertTrue(withBroken.tradeIncidents().isEmpty());
        assertEquals(3, withBroken.rejectedCount());
    }
}

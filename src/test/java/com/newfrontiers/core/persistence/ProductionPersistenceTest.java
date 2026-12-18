// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class ProductionPersistenceTest {
    private static final ItemResource WHEAT = ItemResource.parse("minecraft:wheat");
    private static final ItemResource BREAD = ItemResource.parse("minecraft:bread");
    private static final ResourceLocation SAWMILL = ResourceLocation.parse("newfrontiers:sawmill");

    private static SettlementRecord settlement(String name, String faction) {
        return new SettlementRecord(UUID.randomUUID(), name, "newfrontiers:north_american", faction,
                Level.OVERWORLD, new BlockPos(100, 64, 100), SettlementStage.VILLAGE, 2, 100L);
    }

    private static ProductionSiteRecord site(UUID id, UUID owner, ProductionSiteRecord.Status status,
            Map<ItemResource, Long> inventory, List<UUID> workers) {
        return new ProductionSiteRecord(id, SAWMILL, Level.OVERWORLD.location().toString(),
                new BlockPos(1000, 64, 1000), ResourceLocation.parse("newfrontiers:sawmill_nwu"), 0,
                "newfrontiers:new_world_union", owner, "newfrontiers:north_american", status,
                2, 3, "last transfer", workers, 4, 4, 512L, inventory, 2L, 16L, 32L,
                10L, 9L, -1L, 100L, 200L, "processed");
    }

    private static CompoundTag baseRoot() {
        return NewFrontiersWorldData.empty().save(new CompoundTag(), null);
    }

    @Test
    void schema18MigratesTo20PreservingDataAndAddingEmptyProductionStores() throws Exception {
        NewFrontiersWorldData source = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement("SchemaEighteen", "newfrontiers:new_world_union");
        source.add(town);
        NpcRecord resident = new NpcRecord(UUID.randomUUID(), town.id(), "Resident",
                "newfrontiers:north_american", "newfrontiers:new_world_union", "",
                Level.OVERWORLD, new BlockPos(100, 64, 100), null, NpcNeeds.initial(),
                NpcLifeState.ALIVE, null, 1L);
        source.addNpc(resident);
        var economy = source.ensureEconomy(town.id());
        economy.ledger().add(WHEAT, 15L);
        source.updateEconomy(economy);
        source.recordOperationApplied("legacy:op", "test", 5L);

        CompoundTag v18 = source.save(new CompoundTag(), null);
        v18.putInt("schemaVersion", 18);
        v18.remove("productionSites");
        v18.remove("productionOwnershipTransfers");

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(v18, null);
        assertTrue(loaded.isWritable());
        assertTrue(loaded.wasMigrated());
        assertEquals(18, loaded.migratedFromVersion());
        assertEquals(com.newfrontiers.core.persistence.NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, loaded.schemaVersion());
        assertEquals(27, NewFrontiersWorldData.CURRENT_SCHEMA_VERSION);
        assertTrue(loaded.isDirty());
        assertEquals(town, loaded.get(town.id()).orElseThrow());
        assertEquals(resident, loaded.npc(resident.id()).orElseThrow());
        assertEquals(15L, loaded.economy(town.id()).orElseThrow().ledger().balance(WHEAT));
        assertTrue(loaded.isOperationApplied("legacy:op"));
        assertTrue(loaded.productionSites().isEmpty());
        assertTrue(loaded.productionOwnershipTransfers().isEmpty());
        assertEquals(0, loaded.rejectedCount());

        CompoundTag saved = loaded.save(new CompoundTag(), null);
        assertEquals(com.newfrontiers.core.persistence.NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, saved.getInt("schemaVersion"));
        assertTrue(saved.contains("productionSites", Tag.TAG_LIST));
        assertTrue(saved.contains("productionOwnershipTransfers", Tag.TAG_LIST));
        NewFrontiersWorldData reloaded = NewFrontiersWorldData.load(saved, null);
        assertFalse(reloaded.wasMigrated());
        assertEquals(com.newfrontiers.core.persistence.NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, reloaded.schemaVersion());
        assertEquals(town, reloaded.get(town.id()).orElseThrow());
        assertEquals(15L, reloaded.economy(town.id()).orElseThrow().ledger().balance(WHEAT));
        assertEquals(0, reloaded.rejectedCount());

        CompoundTag future = saved.copy();
        future.putInt("schemaVersion", NewFrontiersWorldData.CURRENT_SCHEMA_VERSION + 1);
        NewFrontiersWorldData readOnly = NewFrontiersWorldData.load(future, null);
        assertFalse(readOnly.isWritable());
        assertTrue(readOnly.loadError().contains("future schema"));
    }

    @Test
    void productionSiteAndOwnershipTransferRoundTrip() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement("RoundTrip", "newfrontiers:new_world_union");
        data.add(town);
        UUID worker = UUID.randomUUID();
        ProductionSiteRecord original = site(UUID.randomUUID(), town.id(),
                ProductionSiteRecord.Status.ACTIVE, Map.of(BREAD, 4L, WHEAT, 12L), List.of(worker));
        data.addProductionSite(original);
        UUID transferId = ProductionOwnershipTransferRecord.deterministicId(original.id(), 4);
        ProductionOwnershipTransferRecord transfer = new ProductionOwnershipTransferRecord(transferId,
                original.id(), "newfrontiers:new_world_union", "newfrontiers:eastern_pact", town.id(),
                UUID.randomUUID(), 3, 4, 500L, "territory-capture", 16L, "captured");
        assertTrue(data.addProductionOwnershipTransfer(transfer));
        assertFalse(data.addProductionOwnershipTransfer(transfer));

        CompoundTag saved = data.save(new CompoundTag(), null);
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(saved, null);
        assertEquals(0, loaded.rejectedCount());
        ProductionSiteRecord site = loaded.productionSite(original.id()).orElseThrow();
        assertEquals(original, site);
        assertEquals(original, ProductionSiteRecord.fromTag(original.toTag()));
        assertEquals(16L, site.inventoryTotal());
        List<ItemResource> order = List.copyOf(site.inventory().keySet());
        assertEquals(List.of(BREAD, WHEAT), order, "inventory is stored sorted by resource id");
        assertEquals(transfer, loaded.productionOwnershipTransfer(transferId).orElseThrow());
        assertEquals(transfer, ProductionOwnershipTransferRecord.fromTag(transfer.toTag()));
    }

    @Test
    void malformedDuplicateAndNonCompoundEntriesAreQuarantined() throws Exception {
        NewFrontiersWorldData source = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement("Quarantine", "newfrontiers:new_world_union");
        source.add(town);
        ProductionSiteRecord valid = site(UUID.randomUUID(), town.id(),
                ProductionSiteRecord.Status.ACTIVE, Map.of(WHEAT, 5L), List.of());
        source.addProductionSite(valid);
        UUID transferId = ProductionOwnershipTransferRecord.deterministicId(valid.id(), 2);
        ProductionOwnershipTransferRecord transfer = new ProductionOwnershipTransferRecord(transferId,
                valid.id(), "newfrontiers:new_world_union", "newfrontiers:new_world_union", town.id(),
                town.id(), 1, 2, 10L, "test", 5L, "transfer");
        source.addProductionOwnershipTransfer(transfer);
        CompoundTag root = source.save(new CompoundTag(), null);

        ListTag sites = new ListTag();
        for (int i = 0; i < root.getList("productionSites", Tag.TAG_COMPOUND).size(); i++) {
            sites.add(root.getList("productionSites", Tag.TAG_COMPOUND).getCompound(i).copy());
        }
        sites.add(valid.toTag().copy());
        CompoundTag badSite = valid.toTag().copy();
        badSite.putString("status", "NOT_A_STATUS");
        sites.add(badSite);
        root.put("productionSites", sites);

        ListTag transfers = new ListTag();
        for (int i = 0; i < root.getList("productionOwnershipTransfers", Tag.TAG_COMPOUND).size(); i++) {
            transfers.add(root.getList("productionOwnershipTransfers", Tag.TAG_COMPOUND)
                    .getCompound(i).copy());
        }
        transfers.add(transfer.toTag().copy());
        CompoundTag badTransfer = transfer.toTag().copy();
        badTransfer.putInt("toOwnershipRevision", 1);
        transfers.add(badTransfer);
        root.put("productionOwnershipTransfers", transfers);

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertTrue(loaded.isWritable());
        assertEquals(1, loaded.productionSites().size());
        assertEquals(1, loaded.productionOwnershipTransfers().size());
        assertTrue(loaded.rejectedCount() >= 4);

        CompoundTag nonCompoundRoot = baseRoot();
        ListTag stringSites = new ListTag();
        stringSites.add(StringTag.valueOf("not a compound"));
        nonCompoundRoot.put("productionSites", stringSites);
        ListTag stringTransfers = new ListTag();
        stringTransfers.add(StringTag.valueOf("not a compound"));
        nonCompoundRoot.put("productionOwnershipTransfers", stringTransfers);
        NewFrontiersWorldData nonCompound = NewFrontiersWorldData.load(nonCompoundRoot, null);
        assertTrue(nonCompound.isWritable());
        assertTrue(nonCompound.productionSites().isEmpty());
        assertTrue(nonCompound.productionOwnershipTransfers().isEmpty());
        assertEquals(2, nonCompound.rejectedCount());
    }

    @Test
    void wrongTypeProductionStoresFailClosedReadOnly() {
        CompoundTag badSites = baseRoot();
        badSites.putString("productionSites", "wrong type");
        NewFrontiersWorldData readOnlySites = NewFrontiersWorldData.load(badSites, null);
        assertFalse(readOnlySites.isWritable());
        assertTrue(readOnlySites.loadError().contains("wrong type"));

        CompoundTag badTransfers = baseRoot();
        badTransfers.putInt("productionOwnershipTransfers", 42);
        NewFrontiersWorldData readOnlyTransfers = NewFrontiersWorldData.load(badTransfers, null);
        assertFalse(readOnlyTransfers.isWritable());
        assertTrue(readOnlyTransfers.loadError().contains("wrong type"));
    }

    @Test
    void unknownOwnerSettlementQuarantinesSitePreservingWorkersAndInventory() throws Exception {
        SettlementRecord town = settlement("Gone", "newfrontiers:new_world_union");
        UUID worker = UUID.randomUUID();
        ProductionSiteRecord orphan = site(UUID.randomUUID(), town.id(),
                ProductionSiteRecord.Status.ACTIVE, Map.of(WHEAT, 7L), List.of(worker));
        CompoundTag root = baseRoot();
        ListTag sites = new ListTag();
        sites.add(orphan.toTag());
        root.put("productionSites", sites);

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertTrue(loaded.isWritable());
        assertTrue(loaded.isDirty());
        ProductionSiteRecord quarantined = loaded.productionSite(orphan.id()).orElseThrow();
        assertEquals(ProductionSiteRecord.Status.QUARANTINED, quarantined.status());
        assertEquals(List.of(worker), quarantined.workerNpcIds());
        assertEquals(7L, quarantined.inventory().get(WHEAT));
        assertTrue(quarantined.message().contains("owner settlement missing"));
    }

    @Test
    void siteCapsRejectOverflowAndLoadKeepsFirst512() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        for (int i = 0; i < NewFrontiersWorldData.MAX_PRODUCTION_SITES; i++) {
            data.addProductionSite(site(UUID.randomUUID(), null,
                    ProductionSiteRecord.Status.QUARANTINED, Map.of(), List.of()));
        }
        assertEquals(512, data.productionSites().size());
        assertThrows(SettlementDataException.class, () -> data.addProductionSite(site(UUID.randomUUID(),
                null, ProductionSiteRecord.Status.QUARANTINED, Map.of(), List.of())));

        CompoundTag root = baseRoot();
        ListTag sites = new ListTag();
        for (int i = 0; i < NewFrontiersWorldData.MAX_PRODUCTION_SITES + 1; i++) {
            sites.add(site(UUID.randomUUID(), null, ProductionSiteRecord.Status.QUARANTINED,
                    Map.of(), List.of()).toTag());
        }
        root.put("productionSites", sites);
        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root, null);
        assertEquals(512, loaded.productionSites().size());
        assertTrue(loaded.rejectedCount() >= 1);
    }

    @Test
    void ownershipTransferCapEvictsOldestRecord() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID siteId = UUID.randomUUID();
        UUID firstId = null;
        UUID lastId = null;
        for (int i = 0; i < 513; i++) {
            UUID id = ProductionOwnershipTransferRecord.deterministicId(siteId, i + 2);
            if (i == 0) firstId = id;
            lastId = id;
            data.addProductionOwnershipTransfer(new ProductionOwnershipTransferRecord(id, siteId,
                    "newfrontiers:new_world_union", "newfrontiers:new_world_union", null, null,
                    1, i + 2, i, "test", i, "transfer " + i));
        }
        assertEquals(512, data.productionOwnershipTransfers().size());
        assertTrue(data.productionOwnershipTransfer(firstId).isEmpty());
        assertTrue(data.productionOwnershipTransfer(lastId).isPresent());
    }

    @Test
    void settlementDeletionRemovesOwnedSiteAndAuditsInventory() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement("DeleteMe", "newfrontiers:new_world_union");
        data.add(town);
        ProductionSiteRecord owned = site(UUID.randomUUID(), town.id(),
                ProductionSiteRecord.Status.ACTIVE, Map.of(WHEAT, 30L, BREAD, 5L), List.of());
        data.addProductionSite(owned);

        data.remove(town.id());
        assertTrue(data.productionSite(owned.id()).isEmpty());
        SettlementDeletionAudit audit = data.settlementDeletionAudit(town.id()).orElseThrow();
        assertEquals(2, audit.cargoStackCountForfeited());
        assertEquals(35L, audit.cargoItemCountForfeited());
        assertTrue(audit.removedStaleRecords() >= 1);
    }

    @Test
    void recordValidationRejectsInvalidFields() {
        UUID owner = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class, () -> new ProductionSiteRecord(id, SAWMILL,
                "overworld", new BlockPos(0, 64, 0), SAWMILL, 0, "newfrontiers:new_world_union",
                owner, "newfrontiers:north_american", ProductionSiteRecord.Status.ACTIVE, 1, 1, "",
                List.of(UUID.randomUUID(), UUID.randomUUID()), 4, 4, 10L, Map.of(WHEAT, 11L), 0L, 0L, 0L,
                1L, 1L, -1L, 1L, 1L, ""));
        assertThrows(IllegalArgumentException.class, () -> site(id, owner,
                ProductionSiteRecord.Status.ACTIVE, Map.of(WHEAT, 0L), List.of()));
        UUID worker = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class, () -> site(id, owner,
                ProductionSiteRecord.Status.ACTIVE, Map.of(), List.of(worker, worker)));
        assertThrows(IllegalArgumentException.class, () -> new ProductionSiteRecord(id, SAWMILL,
                Level.OVERWORLD.location().toString(), new BlockPos(0, 64, 0), SAWMILL, 5,
                "newfrontiers:new_world_union", owner, "newfrontiers:north_american",
                ProductionSiteRecord.Status.ACTIVE, 1, 1, "", List.of(), 4, 4, 10L, Map.of(), 0L, 0L,
                0L, 1L, 1L, -1L, 1L, 1L, ""));
        assertThrows(IllegalArgumentException.class, () -> new ProductionSiteRecord(id, SAWMILL,
                Level.OVERWORLD.location().toString(), new BlockPos(0, 64, 0), SAWMILL, 0,
                "newfrontiers:new_world_union", owner, "newfrontiers:north_american",
                ProductionSiteRecord.Status.ACTIVE, 1, 1, "", List.of(), 4, 4, 10L, Map.of(), 0L, 5L,
                4L, 1L, 1L, -1L, 1L, 1L, ""));
        assertThrows(IllegalArgumentException.class, () -> new ProductionSiteRecord(id, SAWMILL,
                Level.OVERWORLD.location().toString(), new BlockPos(0, 64, 0), SAWMILL, 0,
                "newfrontiers:new_world_union", null, "newfrontiers:north_american",
                ProductionSiteRecord.Status.ACTIVE, 1, 1, "", List.of(), 4, 4, 10L, Map.of(), 0L, 0L,
                0L, 1L, 1L, -1L, 1L, 1L, ""));
        assertThrows(IllegalArgumentException.class, () -> new ProductionOwnershipTransferRecord(
                id, id, "newfrontiers:new_world_union", "newfrontiers:new_world_union", null, null,
                2, 2, 1L, "test", 0L, ""));
        assertThrows(IllegalArgumentException.class, () -> new ProductionOwnershipTransferRecord(
                id, id, "newfrontiers:new_world_union", "newfrontiers:new_world_union", null, null,
                1, 2, 1L, " ", 0L, ""));

        fromTagQuarantinesWrongFieldTypes();
    }

    private static void fromTagQuarantinesWrongFieldTypes() {
        CompoundTag tag = site(UUID.randomUUID(), UUID.randomUUID(),
                ProductionSiteRecord.Status.PENDING_REASSIGNMENT, Map.of(), List.of()).toTag();
        tag.putString("siteRevision", "not an int");
        SettlementDataException error = assertThrows(SettlementDataException.class,
                () -> ProductionSiteRecord.fromTag(tag));
        assertNotNull(error.getMessage());
    }
}

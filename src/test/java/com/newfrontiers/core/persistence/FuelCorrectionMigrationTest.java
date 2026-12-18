// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class FuelCorrectionMigrationTest {
    private static final ItemResource LIQUID_FUEL = ItemResource.parse("newfrontiers:liquid_fuel");
    private static final ItemResource COAL = ItemResource.parse("minecraft:coal");

    @Test
    void schema19LegacyFuelSiteAndLedgerPayloadArePreservedButDisabledWithoutCoalConversion()
            throws Exception {
        NewFrontiersWorldData source = NewFrontiersWorldData.empty();
        UUID settlementId = UUID.randomUUID();
        source.add(new SettlementRecord(settlementId, "Legacy Fuel Town", "newfrontiers:north_american",
                "newfrontiers:new_world_union", Level.OVERWORLD, new BlockPos(100, 64, 100),
                SettlementStage.VILLAGE, 2, 1L));
        var economy = source.ensureEconomy(settlementId);
        economy.ledger().add(LIQUID_FUEL, 9L);
        economy.ledger().add(COAL, 3L);
        source.updateEconomy(economy);

        UUID siteId = UUID.randomUUID();
        ProductionSiteRecord legacySite = new ProductionSiteRecord(siteId,
                ResourceLocation.parse("newfrontiers:fuel_site"), Level.OVERWORLD.location().toString(),
                new BlockPos(200, 64, 200), ResourceLocation.parse("newfrontiers:fuel_site_nwu"),
                0, "newfrontiers:new_world_union", settlementId, "newfrontiers:north_american",
                ProductionSiteRecord.Status.ACTIVE, 1, 1, "", List.of(), 2, 2, 512L,
                Map.of(LIQUID_FUEL, 7L), 0L, 16L, 32L, 5L, 5L, -1L, 1L, 2L, "legacy fuel site");
        source.addProductionSite(legacySite);

        CompoundTag root = source.save(new CompoundTag(), null);
        // Reconstruct a schema-19 payload: old schema version and no schema-20 fields.
        root.putInt("schemaVersion", 19);
        root.remove("productionSchedulerCursor");
        root.remove("legacyFuelRecords");
        ListTag sites = root.getList("productionSites", Tag.TAG_COMPOUND);
        for (int i = 0; i < sites.size(); i++) {
            CompoundTag site = sites.getCompound(i);
            site.remove("productionRemainder");
            site.remove("receiptsCompactedThroughDay");
        }

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(root.copy(), null);
        assertTrue(loaded.isWritable());
        assertTrue(loaded.wasMigrated());
        assertEquals(19, loaded.migratedFromVersion());
        assertEquals(com.newfrontiers.core.persistence.NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, loaded.schemaVersion());
        assertEquals(0, loaded.rejectedCount());

        ProductionSiteRecord migrated = loaded.productionSite(siteId).orElseThrow();
        assertEquals(ProductionSiteRecord.Status.LEGACY_DISABLED, migrated.status());
        assertEquals(ResourceLocation.parse("newfrontiers:fuel_site"), migrated.typeId());
        assertEquals(ResourceLocation.parse("newfrontiers:fuel_site_nwu"), migrated.buildingId());
        assertEquals(7L, migrated.inventory().get(LIQUID_FUEL));
        assertEquals(16L, migrated.depositRemaining(), "legacy original payload preserved");
        assertEquals(32L, migrated.depositCapacity());
        assertEquals(0L, migrated.productionRemainder());
        assertEquals(-1L, migrated.receiptsCompactedThroughDay());

        var ledger = loaded.economy(settlementId).orElseThrow().ledger();
        assertEquals(0L, ledger.balance(LIQUID_FUEL), "legacy fuel cannot circulate in active economy");
        assertEquals(3L, ledger.balance(COAL), "no arbitrary coal conversion is invented");
        List<LegacyFuelRecord> audits = loaded.legacyFuelRecords();
        assertEquals(2, audits.size(), "site payload and ledger balance each get an audit record");
        assertTrue(audits.stream().anyMatch(r -> siteId.equals(r.sourceSiteId())
                && r.amount() == 7L && r.itemId().equals("newfrontiers:liquid_fuel")));
        assertTrue(audits.stream().anyMatch(r -> settlementId.equals(r.sourceSettlementId())
                && r.sourceSiteId() == null && r.amount() == 9L));
        assertTrue(loaded.isDirty());

        CompoundTag saved = loaded.save(new CompoundTag(), null);
        assertEquals(com.newfrontiers.core.persistence.NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, saved.getInt("schemaVersion"));
        assertTrue(saved.contains("productionSchedulerCursor", Tag.TAG_LONG));
        assertTrue(saved.contains("legacyFuelRecords", Tag.TAG_LIST));
        NewFrontiersWorldData reloaded = NewFrontiersWorldData.load(saved.copy(), null);
        assertFalse(reloaded.wasMigrated());
        assertEquals(com.newfrontiers.core.persistence.NewFrontiersWorldData.CURRENT_SCHEMA_VERSION, reloaded.schemaVersion());
        assertEquals(0, reloaded.rejectedCount());
        assertEquals(2, reloaded.legacyFuelRecords().size());
        assertEquals(ProductionSiteRecord.Status.LEGACY_DISABLED,
                reloaded.productionSite(siteId).orElseThrow().status());
        assertEquals(0L, reloaded.economy(settlementId).orElseThrow().ledger().balance(LIQUID_FUEL));

        // Retried migration from the original schema-19 payload is deterministic and idempotent.
        NewFrontiersWorldData retried = NewFrontiersWorldData.load(root.copy(), null);
        assertEquals(2, retried.legacyFuelRecords().size());
        assertEquals(16L, retried.legacyFuelRecords().stream().mapToLong(LegacyFuelRecord::amount).sum());
    }
}

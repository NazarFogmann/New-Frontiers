// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.persistence.SettlementNeedsState;
import com.newfrontiers.economy.catalog.CatalogueConfig;
import com.newfrontiers.economy.catalog.ItemCatalogue;
import com.newfrontiers.economy.catalog.ItemCatalogueBuilder;
import com.newfrontiers.economy.catalog.RecipeSnapshot;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class SettlementNeedsServiceTest {
    private static final ItemResource BREAD = ItemResource.parse("minecraft:bread");

    private UUID settlement(NewFrontiersWorldData data, int population, long breadStock) throws Exception {
        UUID id = UUID.randomUUID();
        data.add(new SettlementRecord(id, "Test", "newfrontiers:north_american",
                "newfrontiers:new_world_union", Level.OVERWORLD, new BlockPos(0, 64, 0),
                SettlementStage.VILLAGE, population, 0L));
        SettlementEconomy economy = data.ensureEconomy(id);
        if (breadStock > 0) {
            economy.ledger().add(BREAD, breadStock);
        }
        data.updateEconomy(economy);
        return id;
    }

    private ItemCatalogue catalogue() {
        return ItemCatalogueBuilder.build(List.of(net.minecraft.resources.ResourceLocation.parse("minecraft:bread")),
                CatalogueConfig.defaults(), RecipeSnapshot.EMPTY);
    }

    @Test
    void consumptionRemovesFoodStockAndRecordsShortage() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID id = settlement(data, 10, 4);
        SettlementNeedsService service = new SettlementNeedsService(data, catalogue());
        service.computeNeeds(id, 0L);
        SettlementNeedsState after = service.consume(id, 1L);
        assertEquals(0L, data.ensureEconomy(id).ledger().balance(BREAD));
        assertTrue(after.shortage() > 0);
        assertTrue(data.isOperationApplied("settlement-needs:consume:" + id + ":1"));
    }

    @Test
    void foodClassificationUsesCatalogue() {
        ItemCatalogue cat = catalogue();
        SettlementNeedsService service = new SettlementNeedsService(NewFrontiersWorldData.empty(), cat);
        assertTrue(service.isFood("minecraft:bread"));
    }
}

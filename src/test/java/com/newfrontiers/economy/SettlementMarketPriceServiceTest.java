// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.persistence.SettlementMarketPriceState;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class SettlementMarketPriceServiceTest {
    private UUID settlement(NewFrontiersWorldData data) throws Exception {
        UUID id = UUID.randomUUID();
        data.add(new SettlementRecord(id, "Test", "newfrontiers:north_american",
                "newfrontiers:new_world_union", Level.OVERWORLD, new BlockPos(0, 64, 0),
                SettlementStage.VILLAGE, 5, 0L));
        return id;
    }

    @Test
    void priceAdjustmentBounded() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID id = settlement(data);
        SettlementMarketPriceService service = new SettlementMarketPriceService(data);
        SettlementMarketPriceState state = service.updatePrices(id, "minecraft:bread", 5.0, 1L);
        assertNotNull(state);
        double adj = service.adjustment(id, "minecraft:bread");
        assertEquals(1.1, adj, 0.0001);
    }

    @Test
    void marketPriceDoesNotOverrideBase() {
        SettlementMarketPriceService service = new SettlementMarketPriceService(NewFrontiersWorldData.empty());
        assertEquals(10.0, service.marketPrice(10.0, 1.0), 0.0001);
    }
}

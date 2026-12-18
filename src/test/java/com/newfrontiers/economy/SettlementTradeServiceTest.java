// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.persistence.SettlementTradeRecord;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class SettlementTradeServiceTest {
    private UUID settlement(NewFrontiersWorldData data, long breadStock) throws Exception {
        UUID id = UUID.randomUUID();
        data.add(new SettlementRecord(id, "Test", "newfrontiers:north_american",
                "newfrontiers:new_world_union", Level.OVERWORLD, new BlockPos(0, 64, 0),
                SettlementStage.VILLAGE, 5, 0L));
        SettlementEconomy economy = data.ensureEconomy(id);
        if (breadStock > 0) {
            economy.ledger().add(ItemResource.parse("minecraft:bread"), breadStock);
        }
        data.updateEconomy(economy);
        return id;
    }

    @Test
    void tradeLifecycle() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID source = settlement(data, 10);
        UUID dest = settlement(data, 0);
        SettlementTradeService service = new SettlementTradeService(data);
        SettlementTradeRecord proposed = service.propose(source, dest, "minecraft:bread", 4L, 0L, 1L);
        assertNotNull(proposed);
        assertEquals(SettlementTradeRecord.Status.PENDING, proposed.status());
        SettlementTradeRecord transit = service.dispatch(proposed.id(), 2L);
        assertEquals(SettlementTradeRecord.Status.IN_TRANSIT, transit.status());
        SettlementTradeRecord delivered = service.deliver(proposed.id(), 3L);
        assertEquals(SettlementTradeRecord.Status.DELIVERED, delivered.status());
        assertEquals(SettlementTradeRecord.Status.DELIVERED, data.tradeRecord(proposed.id()).get().status());
    }

    @Test
    void idempotentDelivery() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID source = settlement(data, 10);
        UUID dest = settlement(data, 0);
        SettlementTradeService service = new SettlementTradeService(data);
        SettlementTradeRecord proposed = service.propose(source, dest, "minecraft:bread", 2L, 0L, 1L);
        service.dispatch(proposed.id(), 2L);
        service.deliver(proposed.id(), 3L);
        SettlementTradeRecord replay = service.deliver(proposed.id(), 4L);
        assertEquals(SettlementTradeRecord.Status.DELIVERED, replay.status());
    }
}

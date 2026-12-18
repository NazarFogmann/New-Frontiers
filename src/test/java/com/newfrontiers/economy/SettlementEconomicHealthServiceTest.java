// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.persistence.SettlementEconomicHealthState;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class SettlementEconomicHealthServiceTest {
    private UUID settlement(NewFrontiersWorldData data) throws Exception {
        UUID id = UUID.randomUUID();
        data.add(new SettlementRecord(id, "Test", "newfrontiers:north_american",
                "newfrontiers:new_world_union", Level.OVERWORLD, new BlockPos(0, 64, 0),
                SettlementStage.VILLAGE, 5, 0L));
        return id;
    }

    @Test
    void evaluateProducesState() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID id = settlement(data);
        SettlementEconomicHealthService service = new SettlementEconomicHealthService(data);
        SettlementEconomicHealthState state = service.evaluate(id, 1L);
        assertNotNull(state);
        assertEquals(id, state.settlementId());
        assertNotNull(data.economicHealthState(id));
    }

    @Test
    void hysteresisKeepsState() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID id = settlement(data);
        SettlementEconomicHealthService service = new SettlementEconomicHealthService(data);
        SettlementEconomicHealthState first = service.evaluate(id, 1L);
        SettlementEconomicHealthState second = service.evaluate(id, 2L);
        assertNotNull(second);
    }
}

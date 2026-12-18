// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.persistence.SettlementDemandState;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class SettlementDemandServiceTest {
    private UUID settlement(NewFrontiersWorldData data) throws Exception {
        UUID id = UUID.randomUUID();
        data.add(new SettlementRecord(id, "Test", "newfrontiers:north_american",
                "newfrontiers:new_world_union", Level.OVERWORLD, new BlockPos(0, 64, 0),
                SettlementStage.VILLAGE, 5, 0L));
        return id;
    }

    @Test
    void updateCreatesDemandState() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        UUID id = settlement(data);
        SettlementDemandService service = new SettlementDemandService(data);
        SettlementDemandState state = service.updateDemand(id, 1L);
        assertNotNull(state);
        assertEquals(id, state.settlementId());
        assertNotNull(data.demandState(id));
    }

    @Test
    void boundedTickProcesses() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        settlement(data);
        SettlementDemandService service = new SettlementDemandService(data);
        service.tick(1L);
        // no exception
    }
}

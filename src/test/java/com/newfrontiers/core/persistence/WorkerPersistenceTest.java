// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.construction.WorkerAssignment;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class WorkerPersistenceTest {
    @Test
    void workerAssignmentSurvivesSaveAndLoad() throws Exception {
        UUID settlementId = UUID.randomUUID();
        UUID npcId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        UUID assignmentId = UUID.randomUUID();

        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        data.add(new SettlementRecord(settlementId, "Workers", "newfrontiers:north_american",
                "newfrontiers:new_world_union", Level.OVERWORLD, BlockPos.ZERO,
                SettlementStage.CAMP, 1, 0));
        data.addNpc(new NpcRecord(npcId, settlementId, "Builder", "newfrontiers:north_american",
                "newfrontiers:new_world_union", "newfrontiers:builder", Level.OVERWORLD,
                BlockPos.ZERO, null, NpcNeeds.initial(), NpcLifeState.ALIVE, null, 0));
        data.addWorker(new WorkerAssignment(assignmentId, npcId, projectId, "builder",
                WorkerAssignment.Status.ASSIGNED, 7L));

        NewFrontiersWorldData loaded = NewFrontiersWorldData.load(data.save(new CompoundTag(), null), null);

        assertTrue(loaded.isWritable());
        assertEquals(1, loaded.workers().size());
        assertEquals(npcId, loaded.worker(assignmentId).orElseThrow().npcId());
        assertEquals(projectId, loaded.workersForProject(projectId).getFirst().projectId());
    }
}

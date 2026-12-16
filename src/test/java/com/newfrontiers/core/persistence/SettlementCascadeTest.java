// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.core.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.construction.BuildingInstance;
import com.newfrontiers.construction.ConstructionProject;
import com.newfrontiers.construction.FarmRecord;
import com.newfrontiers.construction.ProjectStatus;
import com.newfrontiers.construction.WorkerAssignment;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class SettlementCascadeTest {
    @Test
    void deletingSettlementRemovesPhase4Records() throws Exception {
        UUID settlementId = UUID.randomUUID();
        UUID npcId = UUID.randomUUID();
        UUID recordId = UUID.randomUUID();
        ResourceLocation buildingId = ResourceLocation.parse("newfrontiers:frontier_house");
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        data.add(new SettlementRecord(settlementId, "Cascade", "newfrontiers:north_american",
                "newfrontiers:new_world_union", Level.OVERWORLD, BlockPos.ZERO,
                SettlementStage.CAMP, 1, 0));
        data.addNpc(new NpcRecord(npcId, settlementId, "Builder", "newfrontiers:north_american",
                "newfrontiers:new_world_union", "newfrontiers:builder", Level.OVERWORLD,
                BlockPos.ZERO, null, NpcNeeds.initial(), NpcLifeState.ALIVE, null, 0));
        data.addProject(new ConstructionProject(recordId, settlementId, buildingId, Level.OVERWORLD,
                BlockPos.ZERO, BlockPos.ZERO, ProjectStatus.READY, 0, Map.of(), Map.of(), 0, 0, "", 100));
        data.addBuilding(new BuildingInstance(recordId, settlementId, buildingId, Level.OVERWORLD,
                BlockPos.ZERO, 0));
        data.addFarm(new FarmRecord(recordId, settlementId, buildingId, Level.OVERWORLD,
                BlockPos.ZERO, BlockPos.ZERO, FarmRecord.FarmStatus.POWERED, Map.of(), 0));
        data.addWorker(new WorkerAssignment(UUID.randomUUID(), npcId, recordId, "builder",
                WorkerAssignment.Status.ASSIGNED, 0));

        data.remove(settlementId);

        assertTrue(data.settlements().isEmpty());
        assertTrue(data.npcs().isEmpty());
        assertTrue(data.projects().isEmpty());
        assertTrue(data.buildings().isEmpty());
        assertTrue(data.farms().isEmpty());
        assertTrue(data.workers().isEmpty());
        assertEquals(0, data.economies().size());
    }
}

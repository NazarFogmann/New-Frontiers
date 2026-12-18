// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.settlement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.persistence.SettlementPopulationState;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class SettlementPopulationServiceTest {
    private static final String FACTION = "newfrontiers:new_world_union";

    private static SettlementRecord settlement(NewFrontiersWorldData data, String name) throws Exception {
        SettlementRecord record = new SettlementRecord(UUID.randomUUID(), name,
                "newfrontiers:north_american", FACTION, Level.OVERWORLD,
                new BlockPos(10, 64, 10), SettlementStage.CAMP, 1, 0L);
        data.add(record);
        return record;
    }

    private static NpcRecord npc(NewFrontiersWorldData data, UUID settlementId, String name,
            String profession, NpcLifeState state) throws Exception {
        NpcRecord record = new NpcRecord(UUID.randomUUID(), settlementId, name,
                "newfrontiers:north_american", FACTION, profession, Level.OVERWORLD,
                new BlockPos(10, 64, 10), null, NpcNeeds.initial(), state, null, 0L);
        data.addNpc(record);
        return record;
    }

    @Test
    void derivesPopulationAndStateFromLivingResidents() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data, "Town");
        npc(data, town.id(), "AliveOne", "", NpcLifeState.ALIVE);
        npc(data, town.id(), "DeadOne", "", NpcLifeState.DEAD);
        npc(data, town.id(), "Escort", NpcRecord.CARAVAN_ESCORT_PROFESSION, NpcLifeState.ALIVE);

        SettlementPopulationService service = new SettlementPopulationService(data);
        assertEquals(1, service.totalPopulation(town.id()));
        SettlementPopulationState state = service.deriveState(town.id(), 5L);
        assertEquals(1, state.totalPopulation());
        assertEquals(5L, state.updatedTick());
        service.update(town.id(), 5L);
        assertTrue(data.populationState(town.id()).isPresent());
        assertEquals(1, data.populationState(town.id()).get().totalPopulation());
        assertEquals(1, data.get(town.id()).get().population());
    }

    @Test
    void housingCapacityAndWorkforceAvailabilityAreDerived() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data, "Town");
        npc(data, town.id(), "ResidentOne", "", NpcLifeState.ALIVE);
        npc(data, town.id(), "ResidentTwo", "", NpcLifeState.ALIVE);

        SettlementPopulationService service = new SettlementPopulationService(data);
        assertEquals(0, service.housingCapacity(town.id()));
        assertEquals(0, service.unavailableWorkforce(town.id()));
        assertEquals(2, service.availableWorkforce(town.id()));
    }

    @Test
    void syncPopulationIsStaticAndSafe() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = settlement(data, "Town");
        SettlementPopulationService.syncPopulation(data, town.id(), 7L);
        assertTrue(data.populationState(town.id()).isPresent());
        assertEquals(0, data.populationState(town.id()).get().totalPopulation());
    }
}
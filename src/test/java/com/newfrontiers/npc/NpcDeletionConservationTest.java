// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.npc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.armory.ArmoryRecords;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import com.newfrontiers.settlement.SettlementStage;
import java.lang.reflect.Constructor;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class NpcDeletionConservationTest {
    private static final ResourceLocation FACTION = ResourceLocation.parse("newfrontiers:new_world_union");

    private static SettlementService settlements(NewFrontiersWorldData data) throws Exception {
        Constructor<SettlementService> ctor = SettlementService.class.getDeclaredConstructor(
                NewFrontiersWorldData.class);
        ctor.setAccessible(true);
        return ctor.newInstance(data);
    }

    private static NpcService npcService(SettlementService settlements) throws Exception {
        Constructor<NpcService> ctor = NpcService.class.getDeclaredConstructor(SettlementService.class);
        ctor.setAccessible(true);
        return ctor.newInstance(settlements);
    }

    @Test
    void adminNpcDeletionTransfersPurseAndPendingLootToSettlementBeforeCleanup() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = new SettlementRecord(UUID.randomUUID(), "DeleteTown",
                "newfrontiers:north_american", FACTION.toString(), Level.OVERWORLD,
                new BlockPos(0, 64, 0), SettlementStage.TOWN, 1, 0L);
        data.add(town);
        data.ensureEconomy(town.id());
        NpcRecord npc = new NpcRecord(UUID.randomUUID(), town.id(), "DeleteMe",
                "newfrontiers:north_american", FACTION.toString(), "", Level.OVERWORLD,
                new BlockPos(1, 64, 1), null, NpcNeeds.initial(), NpcLifeState.ALIVE, null, 1L);
        data.addNpc(npc);
        data.putNpcPurse(ArmoryRecords.PurseRecord.empty(npc.id()).withTxn(50L, "seed", 1L));
        data.putMoneyLoot(new ArmoryRecords.MoneyLootRecord(UUID.randomUUID(), npc.id(), Level.OVERWORLD,
                new BlockPos(2, 64, 2), 10L, 1L, ArmoryRecords.MoneyLootRecord.Status.PENDING,
                null, 1L, 1L));
        long before = data.ensureEconomy(town.id()).currencyBalance();
        SettlementService settlements = settlements(data);
        NpcService service = npcService(settlements);
        assertTrue(service.delete(npc.id(), null).isPresent());
        assertEquals(before + 60L, data.ensureEconomy(town.id()).currencyBalance(),
                "purse and pending money loot must be conserved into the settlement treasury");
        assertTrue(data.npc(npc.id()).isEmpty());
        assertTrue(data.npcPurse(npc.id()).isEmpty());
        assertTrue(data.moneyLoot().stream().noneMatch(loot -> npc.id().equals(loot.npcId())));
    }
}

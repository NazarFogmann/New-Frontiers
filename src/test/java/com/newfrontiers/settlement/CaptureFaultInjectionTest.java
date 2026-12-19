// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.settlement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import java.lang.reflect.Constructor;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

/** FC-06 fault injection: partial capture mutation must roll back completely and retry once. */
class CaptureFaultInjectionTest {
    private static final String UNION = "newfrontiers:new_world_union";
    private static final String PACT = "newfrontiers:eastern_pact";
    private static final String NORTH_AMERICAN = "newfrontiers:north_american";

    private static SettlementService service(NewFrontiersWorldData data) throws Exception {
        Constructor<SettlementService> ctor =
                SettlementService.class.getDeclaredConstructor(NewFrontiersWorldData.class);
        ctor.setAccessible(true);
        return ctor.newInstance(data);
    }

    private static NpcRecord resident(UUID settlementId, String name) {
        return new NpcRecord(UUID.randomUUID(), settlementId, name, NORTH_AMERICAN, UNION, "",
                Level.OVERWORLD, BlockPos.ZERO, null, NpcNeeds.initial(), NpcLifeState.ALIVE, null, 1L);
    }

    @Test
    void injectFailureAfterPartialResidentMutationRestoresEverythingAndRetrySucceedsOnce() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = new SettlementRecord(UUID.randomUUID(), "FaultTown", NORTH_AMERICAN, UNION,
                Level.OVERWORLD, BlockPos.ZERO, SettlementStage.TOWN, 2, 1L);
        data.add(town);
        data.ensureEconomy(town.id()).ledger().add(ItemResource.of(ResourceLocation.parse("minecraft:iron_ingot")), 3L);
        NpcRecord first = resident(town.id(), "First");
        NpcRecord second = resident(town.id(), "Second");
        data.addNpc(first);
        data.addNpc(second);
        SettlementService settlements = service(data);
        String receiptKey = "settlement-capture:" + town.id() + ":" + UNION + ":" + PACT;

        SettlementService.captureFaultInjector = stage -> {
            if (stage == 1) throw new IllegalStateException("injected failure after first resident update");
        };
        try {
            assertThrows(SettlementDataException.class, () -> settlements.capture(town.id(), PACT, 5L));
        } finally {
            SettlementService.captureFaultInjector = null;
        }

        assertEquals(UNION, data.get(town.id()).orElseThrow().factionId(), "settlement owner rolled back");
        assertEquals(UNION, data.npc(first.id()).orElseThrow().factionId(), "updated resident rolled back");
        assertEquals(UNION, data.npc(second.id()).orElseThrow().factionId(), "pending resident unchanged");
        assertEquals(NORTH_AMERICAN, data.npc(first.id()).orElseThrow().cultureId());
        assertEquals(3L, data.ensureEconomy(town.id()).ledger()
                .balance(ItemResource.of(ResourceLocation.parse("minecraft:iron_ingot"))), "ledger untouched");
        assertFalse(data.isOperationApplied(receiptKey), "no receipt after rollback");
        assertTrue(data.liquidationRecord(town.id()).isEmpty());
        assertTrue(data.destructionTransactions().isEmpty());
        assertFalse(data.isSettlementDestroyed(town.id()));
        assertEquals(2, data.npcsForSettlement(town.id()).stream().filter(NpcRecord::isAlive).count());

        SettlementRecord captured = settlements.capture(town.id(), PACT, 6L);
        assertEquals(PACT, captured.factionId());
        assertEquals(PACT, data.npc(first.id()).orElseThrow().factionId());
        assertEquals(PACT, data.npc(second.id()).orElseThrow().factionId());
        assertEquals(NORTH_AMERICAN, captured.cultureId());
        assertEquals(3L, data.ensureEconomy(town.id()).ledger()
                .balance(ItemResource.of(ResourceLocation.parse("minecraft:iron_ingot"))));
        assertTrue(data.isOperationApplied(receiptKey));
        assertThrows(SettlementDataException.class, () -> settlements.capture(town.id(), PACT, 7L));
        assertTrue(data.liquidationRecord(town.id()).isEmpty());
        assertTrue(data.destructionTransactions().isEmpty());
    }
}

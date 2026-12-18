// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.warfare;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.npc.NpcLifeState;
import com.newfrontiers.npc.NpcNeeds;
import com.newfrontiers.npc.NpcRecord;
import com.newfrontiers.politics.DiagnosticSeverity;
import com.newfrontiers.politics.IdentityValidator;
import com.newfrontiers.politics.PoliticalRegistry;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementService;
import com.newfrontiers.settlement.SettlementStage;
import java.lang.reflect.Constructor;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

/** Generation 3.1 closure: capture political reconciliation, atomic failure and identity policy. */
class BattlefieldClosureReliabilityTest {
    private static final String UNION = "newfrontiers:new_world_union";
    private static final String PACT = "newfrontiers:eastern_pact";
    private static final String CHINESE = "newfrontiers:chinese";
    private static final String NORTH_AMERICAN = "newfrontiers:north_american";

    private static SettlementService service(NewFrontiersWorldData data) throws Exception {
        Constructor<SettlementService> ctor = SettlementService.class.getDeclaredConstructor(NewFrontiersWorldData.class);
        ctor.setAccessible(true);
        return ctor.newInstance(data);
    }

    private static NpcRecord resident(UUID settlementId, String name, String culture, String faction,
            NpcLifeState state) {
        return new NpcRecord(UUID.randomUUID(), settlementId, name, culture, faction, "", Level.OVERWORLD,
                BlockPos.ZERO, null, NpcNeeds.initial(), state, null, 1L);
    }

    @Test
    void captureReassignsResidentsPoliticallyPreservesCultureAndLedger() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = new SettlementRecord(UUID.randomUUID(), "Theta", CHINESE, PACT,
                Level.OVERWORLD, BlockPos.ZERO, SettlementStage.CAMP, 2, 1L);
        data.add(town);
        data.ensureEconomy(town.id()).ledger().add(ItemResource.of(ResourceLocation.parse("minecraft:iron_ingot")), 5L);
        NpcRecord alive = resident(town.id(), "Guard", CHINESE, PACT, NpcLifeState.ALIVE);
        NpcRecord dead = resident(town.id(), "Fallen", CHINESE, PACT, NpcLifeState.DEAD);
        NpcRecord escort = new NpcRecord(UUID.randomUUID(), town.id(), "Escort", CHINESE, PACT,
                NpcRecord.CARAVAN_ESCORT_PROFESSION, Level.OVERWORLD, BlockPos.ZERO, null,
                NpcNeeds.initial(), NpcLifeState.ALIVE, null, 1L);
        data.addNpc(alive);
        data.addNpc(dead);
        data.addNpc(escort);
        SettlementService settlements = service(data);

        SettlementRecord captured = settlements.capture(town.id(), UNION, 5L);

        assertEquals(UNION, captured.factionId());
        assertEquals(CHINESE, captured.cultureId(), "culture is historical population identity and is preserved");
        assertEquals(UNION, data.npc(alive.id()).orElseThrow().factionId(),
                "living resident political affiliation follows new owner");
        assertEquals(CHINESE, data.npc(alive.id()).orElseThrow().cultureId());
        assertEquals(UNION, data.npc(dead.id()).orElseThrow().factionId(),
                "dead resident affiliation reconciles so stale records cannot contradict the settlement");
        assertEquals(NpcLifeState.DEAD, data.npc(dead.id()).orElseThrow().lifeState());
        assertEquals(PACT, data.npc(escort.id()).orElseThrow().factionId(),
                "temporary escorts are not settlement residents");
        assertEquals(5L, data.ensureEconomy(town.id()).ledger().balance(ItemResource.of(ResourceLocation.parse("minecraft:iron_ingot"))));
        assertTrue(data.liquidationRecord(town.id()).isEmpty());
        assertTrue(data.destructionTransactions().isEmpty());
        assertFalse(data.isSettlementDestroyed(town.id()));
        var diagnostics = IdentityValidator.inspect(data, PoliticalRegistry.builtInDefaults());
        assertTrue(diagnostics.stream().anyMatch(d -> d.severity() == DiagnosticSeverity.INFO
                && d.message().contains("mixed-culture settlement")));
        assertFalse(diagnostics.stream().anyMatch(d -> d.severity() == DiagnosticSeverity.ERROR
                && d.message().contains("contradicts its settlement")));
        assertThrows(SettlementDataException.class, () -> settlements.capture(town.id(), UNION, 6L),
                "already-owned capture is rejected without duplicate receipt");
    }

    @Test
    void failedCaptureIsAtomicAndValidRetrySucceedsExactlyOnce() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SettlementRecord town = new SettlementRecord(UUID.randomUUID(), "North", NORTH_AMERICAN, UNION,
                Level.OVERWORLD, BlockPos.ZERO, SettlementStage.TOWN, 1, 1L);
        data.add(town);
        data.ensureEconomy(town.id()).ledger().add(ItemResource.of(ResourceLocation.parse("minecraft:iron_ingot")), 3L);
        NpcRecord resident = resident(town.id(), "Resident", NORTH_AMERICAN, UNION, NpcLifeState.ALIVE);
        data.addNpc(resident);
        SettlementService settlements = service(data);

        assertThrows(SettlementDataException.class,
                () -> settlements.capture(town.id(), "newfrontiers:missing_faction", 2L));
        assertEquals(UNION, data.get(town.id()).orElseThrow().factionId());
        assertEquals(UNION, data.npc(resident.id()).orElseThrow().factionId());
        assertEquals(3L, data.ensureEconomy(town.id()).ledger().balance(ItemResource.of(ResourceLocation.parse("minecraft:iron_ingot"))));
        assertTrue(data.destructionTransactions().isEmpty());
        assertTrue(data.liquidationRecord(town.id()).isEmpty());

        SettlementRecord captured = settlements.capture(town.id(), PACT, 3L);
        assertEquals(PACT, captured.factionId());
        assertEquals(PACT, data.npc(resident.id()).orElseThrow().factionId());
        assertEquals(3L, data.ensureEconomy(town.id()).ledger().balance(ItemResource.of(ResourceLocation.parse("minecraft:iron_ingot"))));
        assertTrue(data.isOperationApplied("settlement-capture:" + town.id() + ":" + UNION + ":" + PACT));
        assertThrows(SettlementDataException.class, () -> settlements.capture(town.id(), PACT, 4L));
        assertTrue(data.destructionTransactions().isEmpty());
    }
}

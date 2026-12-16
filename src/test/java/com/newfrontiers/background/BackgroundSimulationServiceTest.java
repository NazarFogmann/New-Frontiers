// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.background;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.caravan.CaravanService;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class BackgroundSimulationServiceTest {
    private final NewFrontiersWorldData data = NewFrontiersWorldData.empty();
    private final SimulationEventService events = new SimulationEventService(data);
    private final CaravanService caravans = new CaravanService(data, events);
    private final AtomicLong gameTime = new AtomicLong(0L);
    private final AtomicBoolean active = new AtomicBoolean(false);
    private final BackgroundSimulationService simulation = new BackgroundSimulationService(data,
            events, caravans, null, gameTime::get, record -> active.get());

    private static final ItemResource WHEAT = ItemResource.parse("minecraft:wheat");
    private static final ItemResource BREAD = ItemResource.parse("minecraft:bread");

    private UUID settlement(String name, long wheat, long bread) throws Exception {
        UUID id = UUID.randomUUID();
        data.add(new SettlementRecord(id, name, "newfrontiers:north_american",
                "newfrontiers:new_world_union", Level.OVERWORLD, new BlockPos(1000, 64, 0),
                SettlementStage.VILLAGE, 20, 0L));
        SettlementEconomy economy = data.ensureEconomy(id);
        if (wheat > 0) {
            economy.ledger().add(WHEAT, wheat);
        }
        if (bread > 0) {
            economy.ledger().add(BREAD, bread);
        }
        data.updateEconomy(economy);
        return id;
    }

    private long balance(UUID id, ItemResource resource) throws Exception {
        return data.ensureEconomy(id).ledger().balance(resource);
    }

    @Test
    void unloadedSettlementProducesAndConsumesDeterministically() throws Exception {
        UUID id = settlement("Unloaded", 30, 0);
        simulation.pass(0L); // initializes state at game time 0, no production
        assertEquals(30L, balance(id, WHEAT));
        assertEquals(0L, balance(id, BREAD));
        assertEquals(SettlementSimState.SimulationMode.BACKGROUND,
                data.backgroundState(id).orElseThrow().mode());

        gameTime.set(200L);
        simulation.pass(200L);
        assertEquals(27L, balance(id, WHEAT));
        assertEquals(1L, balance(id, BREAD));

        gameTime.set(400L);
        simulation.pass(400L);
        assertEquals(24L, balance(id, WHEAT));
        assertEquals(1L, balance(id, BREAD)); // +1 produced, -1 consumed

        gameTime.set(800L);
        simulation.pass(800L);
        assertEquals(21L, balance(id, WHEAT));
        assertEquals(1L, balance(id, BREAD));
    }

    @Test
    void repeatedPassAtTheSameGameTimeChangesNothing() throws Exception {
        UUID id = settlement("Repeat", 30, 0);
        simulation.pass(0L);
        gameTime.set(200L);
        simulation.pass(200L);
        long wheat = balance(id, WHEAT);
        long bread = balance(id, BREAD);
        simulation.pass(200L);
        simulation.pass(200L);
        assertEquals(wheat, balance(id, WHEAT));
        assertEquals(bread, balance(id, BREAD));
    }

    @Test
    void insufficientInputProducesNothing() throws Exception {
        UUID id = settlement("Starving", 1, 0);
        simulation.pass(0L);
        gameTime.set(200L);
        simulation.pass(200L);
        assertEquals(1L, balance(id, WHEAT));
        assertEquals(0L, balance(id, BREAD));
        assertTrue(simulation.metrics().insufficientInput() >= 1L);
    }

    @Test
    void aLargeGameTimeJumpDoesNotCatchUpMissedCycles() throws Exception {
        UUID id = settlement("NoCatchUp", 300, 0);
        simulation.pass(0L);
        gameTime.set(20_000L);
        simulation.pass(20_000L);
        // Only one production cycle and one consumption cycle may run in one pass.
        assertEquals(297L, balance(id, WHEAT));
        assertEquals(0L, balance(id, BREAD));
        simulation.pass(20_020L);
        assertEquals(297L, balance(id, WHEAT));
        assertEquals(0L, balance(id, BREAD));
    }

    @Test
    void activeAndBackgroundTransitionsAreIdempotentAndRecorded() throws Exception {
        UUID id = settlement("Mode", 30, 0);
        simulation.pass(0L);
        assertEquals(SettlementSimState.SimulationMode.BACKGROUND,
                data.backgroundState(id).orElseThrow().mode());

        active.set(true);
        gameTime.set(20L);
        simulation.pass(20L);
        assertEquals(SettlementSimState.SimulationMode.ACTIVE,
                data.backgroundState(id).orElseThrow().mode());
        long modeChanges = data.simulationEvents().stream()
                .filter(event -> event.kind().equals("mode.changed")).count();
        assertEquals(1L, modeChanges);

        simulation.pass(40L);
        assertEquals(1L, data.simulationEvents().stream()
                .filter(event -> event.kind().equals("mode.changed")).count());

        active.set(false);
        gameTime.set(60L);
        simulation.pass(60L);
        assertEquals(SettlementSimState.SimulationMode.BACKGROUND,
                data.backgroundState(id).orElseThrow().mode());
        assertEquals(2L, data.simulationEvents().stream()
                .filter(event -> event.kind().equals("mode.changed")).count());
    }

    @Test
    void numericRulesStillRunForActiveSettlementsWithoutPhysicalFarms() throws Exception {
        UUID id = settlement("ActiveRuleOnly", 30, 0);
        simulation.pass(0L);
        active.set(true);
        gameTime.set(200L);
        simulation.pass(200L);
        assertEquals(27L, balance(id, WHEAT));
        assertEquals(1L, balance(id, BREAD));
    }

    @Test
    void roundRobinBatchDoesNotStarveLaterSettlements() throws Exception {
        simulation.configureLimits(2, 10_000, 32);
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            ids.add(settlement("Batch-" + i, 30, 0));
        }
        simulation.pass(0L); // initialize two settlements
        simulation.pass(20L); // next two
        simulation.pass(40L); // last one + first again
        long initialized = data.backgroundStates().size();
        assertEquals(5L, initialized);
        for (UUID id : ids) {
            assertTrue(data.backgroundState(id).isPresent(), "settlement " + id + " was not visited");
        }
    }

    @Test
    void stateSurvivesSerialisationAndReload() throws Exception {
        UUID id = settlement("Persist", 30, 0);
        simulation.pass(0L);
        gameTime.set(200L);
        simulation.pass(200L);
        SettlementSimState state = data.backgroundState(id).orElseThrow();
        SettlementSimState restored = SettlementSimState.fromTag(state.toTag());
        assertEquals(state, restored);
        assertEquals(1L, restored.productionApplied());
        assertEquals(SettlementSimState.SimulationMode.BACKGROUND, restored.mode());
    }

    @Test
    void eventQueueCoalescesAndIsBounded() throws Exception {
        UUID id = settlement("Events", 30, 0);
        simulation.pass(0L);
        gameTime.set(200L);
        simulation.pass(200L);
        long appliedEvents = data.simulationEvents().stream()
                .filter(event -> event.kind().equals("production.applied"))
                .filter(event -> event.status() == SimulationEvent.EventStatus.PROCESSED).count();
        assertEquals(1L, appliedEvents);
        assertEquals(0, events.pendingCount());
        assertEquals(1, events.processedCount());
        assertFalse(data.simulationEvents().isEmpty());
    }

    @Test
    void noOfflineProgressAcrossServiceRestart() throws Exception {
        UUID id = settlement("Restart", 30, 0);
        simulation.pass(0L);
        gameTime.set(200L);
        simulation.pass(200L);
        assertEquals(27L, balance(id, WHEAT));

        // Simulate a restart: new service instance, same persisted world data, clock jumps ahead.
        gameTime.set(1_000_000L);
        BackgroundSimulationService restarted = new BackgroundSimulationService(data, events, caravans,
                null, gameTime::get, record -> active.get());
        restarted.pass(20L); // first pass of the new session
        // The stored state is used; the huge clock jump applies at most one cycle, never a catch-up.
        long wheatAfterRestart = balance(id, WHEAT);
        assertTrue(wheatAfterRestart == 24L || wheatAfterRestart == 27L,
                "unexpected catch-up production: wheat=" + wheatAfterRestart);
    }
}

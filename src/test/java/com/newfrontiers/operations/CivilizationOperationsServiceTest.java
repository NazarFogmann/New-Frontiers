// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.operations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.background.SimulationEventService;
import com.newfrontiers.caravan.CaravanService;
import com.newfrontiers.caravan.CaravanStatus;
import com.newfrontiers.caravan.VirtualCaravan;
import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.diplomacy.AgreementStatus;
import com.newfrontiers.diplomacy.AgreementTerms;
import com.newfrontiers.diplomacy.AgreementType;
import com.newfrontiers.diplomacy.ConflictStatus;
import com.newfrontiers.diplomacy.ConflictType;
import com.newfrontiers.diplomacy.DiplomaticAgreement;
import com.newfrontiers.diplomacy.DiplomaticConflict;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.economy.SettlementEconomy;
import com.newfrontiers.logistics.NetworkConnection;
import com.newfrontiers.logistics.TransportModes;
import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.logistics.WaypointCategory;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class CivilizationOperationsServiceTest {
    private static final ItemResource BREAD = ItemResource.parse("minecraft:bread");
    private static final ResourceLocation NWU = ResourceLocation.parse("newfrontiers:new_world_union");
    private static final ResourceLocation ECL = ResourceLocation.parse("newfrontiers:european_colonial_league");

    private static UUID settlement(NewFrontiersWorldData data, String name, String bloc, int x, int pop,
            long bread) throws Exception {
        UUID id = UUID.randomUUID();
        data.add(new SettlementRecord(id, name, "newfrontiers:north_american", bloc, Level.OVERWORLD,
                new BlockPos(x, 64, 0), SettlementStage.VILLAGE, pop, 0L));
        SettlementEconomy economy = data.ensureEconomy(id);
        if (bread > 0L) {
            economy.ledger().add(BREAD, bread);
        }
        data.updateEconomy(economy);
        return id;
    }

    private static Waypoint waypoint(NewFrontiersWorldData data, UUID settlementId, String name, int x)
            throws Exception {
        Waypoint waypoint = new Waypoint(UUID.randomUUID(), name, Level.OVERWORLD, new BlockPos(x, 64, 0),
                settlementId, WaypointCategory.GENERIC, true, 0L, 0L, "");
        data.addWaypoint(waypoint);
        return waypoint;
    }

    private static void connect(NewFrontiersWorldData data, Waypoint a, Waypoint b, ResourceLocation mode)
            throws Exception {
        data.addConnection(new NetworkConnection(UUID.randomUUID(), a.id(), b.id(), mode, true, true,
                2.0, 16, 20L, "", 0L));
    }

    private static void treaty(NewFrontiersWorldData data, ResourceLocation a, ResourceLocation b) throws Exception {
        data.addAgreement(new DiplomaticAgreement(UUID.randomUUID(), AgreementType.TRADE_TREATY,
                Set.of(a, b), AgreementStatus.ACTIVE, AgreementTerms.tradeAll(), 0L, 0L, 0L, 0L, "test"));
    }

    private static long bread(NewFrontiersWorldData data, UUID id) throws Exception {
        return data.ensureEconomy(id).ledger().balance(BREAD);
    }

    @Test
    void autonomousSupplyRespectsRoutesDiplomacyRealStockAndReplayCooldown() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SimulationEventService events = new SimulationEventService(data);
        CaravanService caravans = new CaravanService(data, events);
        UUID origin = settlement(data, "Origin", NWU.toString(), 0, 10, 20);
        UUID destination = settlement(data, "Destination", NWU.toString(), 64, 10, 0);
        Waypoint a = waypoint(data, origin, "OriginWP", 0);
        Waypoint b = waypoint(data, destination, "DestWP", 64);
        connect(data, a, b, TransportModes.ROAD);
        long originBefore = bread(data, origin);
        long destBefore = bread(data, destination);
        CivilizationOperationsService ops = new CivilizationOperationsService(data, null, null, caravans)
                .withClock(() -> 100L);
        var result = ops.processOnce(4, 1);
        assertEquals(1, result.dispatched());
        // origin reserve = 10, available = 20 -> 10 dispatched (deficit=20, cap=16 -> 10)
        assertEquals(originBefore - 10L, bread(data, origin));
        assertEquals(destBefore, bread(data, destination));
        VirtualCaravan caravan = data.caravans().getFirst();
        assertEquals(CaravanStatus.IN_TRANSIT, caravan.status());
        assertEquals(Map.of(BREAD, 10L), caravan.cargo());
        assertTrue(data.regionalEvents().stream().anyMatch(e -> e.type().equals("OPERATIONS_DISPATCH")));
        // repeated processing while active or in cooldown cannot duplicate the shipment
        var second = ops.processOnce(4, 1);
        assertEquals(0, second.dispatched());
        assertEquals(1, data.caravans().size());
        // actual arrival credits destination exactly once
        caravans.advance(100L, 0L);
        caravans.advance(200L, 200L);
        assertEquals(10L, bread(data, destination));
        caravans.advance(400L, 200L);
        assertEquals(10L, bread(data, destination));
        // restart of services on same persisted data still sees the recent caravan cooldown
        CivilizationOperationsService restarted = new CivilizationOperationsService(data, null, null,
                new CaravanService(data, events)).withClock(() -> 500L);
        assertEquals(0, restarted.processOnce(4, 1).dispatched());
    }

    @Test
    void warBlocksDispatchAndFailsInTransitCaravanWithSingleRefund() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SimulationEventService events = new SimulationEventService(data);
        CaravanService caravans = new CaravanService(data, events);
        UUID origin = settlement(data, "Origin", NWU.toString(), 0, 4, 10);
        UUID destination = settlement(data, "Destination", ECL.toString(), 64, 4, 0);
        treaty(data, NWU, ECL);
        VirtualCaravan caravan = caravans.dispatch(origin, destination, origin, Map.of(BREAD, 2L), 0L);
        assertEquals(8L, bread(data, origin));
        DiplomaticConflict conflict = new DiplomaticConflict(UUID.randomUUID(), ConflictType.DIPLOMATIC_TENSION,
                ConflictStatus.ACTIVE, NWU, Set.of(NWU, ECL), 1L, 1L, 0L, "war");
        data.addConflict(conflict);
        assertThrows(SettlementDataException.class, () -> caravans.dispatch(origin, destination, origin,
                Map.of(BREAD, 1L), 2L));
        assertEquals(1, data.caravans().size());
        assertEquals(8L, bread(data, origin));
        // advance initializes baseline; next advance observes war and refunds in-transit cargo once
        caravans.advance(10L, 0L);
        caravans.advance(20L, 10L);
        VirtualCaravan failed = data.caravan(caravan.id()).orElseThrow();
        assertEquals(CaravanStatus.FAILED, failed.status());
        assertTrue(failed.message().contains("conflict"));
        assertEquals(10L, bread(data, origin));
        caravans.advance(30L, 10L);
        assertEquals(10L, bread(data, origin));
        assertEquals(1, data.simulationEvents().stream().filter(e -> e.kind().equals("caravan.failed")).count());
    }

    @Test
    void missingRouteOrTreatyProducesBoundedReadOnlyBlockerAndNoDispatch() throws Exception {
        NewFrontiersWorldData data = NewFrontiersWorldData.empty();
        SimulationEventService events = new SimulationEventService(data);
        CaravanService caravans = new CaravanService(data, events);
        UUID origin = settlement(data, "Origin", NWU.toString(), 0, 10, 20);
        UUID destination = settlement(data, "Destination", ECL.toString(), 64, 10, 0);
        // no treaty and no route
        CivilizationOperationsService ops = new CivilizationOperationsService(data, null, null, caravans)
                .withClock(() -> 50L);
        long beforeEvents = data.regionalEvents().size();
        var result = ops.processOnce(4, 1);
        assertEquals(0, result.dispatched());
        assertEquals(0, data.caravans().size());
        assertEquals(20L, bread(data, origin));
        assertTrue(data.regionalEvents().size() > beforeEvents);
        assertTrue(data.regionalEvents().stream().anyMatch(e -> e.type().equals("OPERATIONS_BLOCKED")));
        var diagnostic = ops.diagnose(destination);
        assertNotNull(diagnostic);
        assertTrue(diagnostic.blockers().stream().anyMatch(x -> x.contains("food") || x.contains("market")));
        assertFalse(diagnostic.blockers().isEmpty());
        assertNull(ops.diagnose(UUID.randomUUID()));
        // diagnostics do not mutate economy/caravans
        assertEquals(0, data.caravans().size());
        assertEquals(20L, bread(data, origin));
    }
}

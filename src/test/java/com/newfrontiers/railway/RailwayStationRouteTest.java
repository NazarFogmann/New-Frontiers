// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.diplomacy.AgreementStatus;
import com.newfrontiers.diplomacy.AgreementTerms;
import com.newfrontiers.diplomacy.AgreementType;
import com.newfrontiers.diplomacy.DiplomaticAgreement;
import com.newfrontiers.economy.ItemResource;
import com.newfrontiers.logistics.LogisticsRequest;
import com.newfrontiers.logistics.LogisticsStatus;
import com.newfrontiers.logistics.Waypoint;
import com.newfrontiers.logistics.WaypointCategory;
import com.newfrontiers.logistics.WaypointService;
import com.newfrontiers.settlement.SettlementDataException;
import com.newfrontiers.settlement.SettlementRecord;
import com.newfrontiers.settlement.SettlementStage;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RailwayStationRouteTest {
    private static final ItemResource STONE = ItemResource.of(ResourceLocation.parse("minecraft:stone"));
    private NewFrontiersWorldData data;
    private FakeRailwayAdapter adapter;
    private RailwayStationService stations;
    private RailwayTrainService trains;
    private RailwayRouteService routes;
    private SettlementRecord settlement;
    private Waypoint sourceWaypoint;
    private Waypoint destinationWaypoint;
    private UUID sourceCreate;
    private UUID destinationCreate;
    private UUID graphId;
    private LogisticsRequest request;

    @BeforeEach
    void setUp() throws Exception {
        data = NewFrontiersWorldData.empty();
        settlement = new SettlementRecord(UUID.randomUUID(), "Rail Town", "newfrontiers:north_american",
                "newfrontiers:new_world_union", Level.OVERWORLD, new BlockPos(0, 64, 0),
                SettlementStage.VILLAGE, 4, 0L);
        data.add(settlement);
        sourceWaypoint = new Waypoint(UUID.randomUUID(), "Source", Level.OVERWORLD, new BlockPos(0, 64, 0),
                settlement.id(), WaypointCategory.STORAGE, true, 0L, 0L, "");
        destinationWaypoint = new Waypoint(UUID.randomUUID(), "Destination", Level.OVERWORLD,
                new BlockPos(20, 64, 0), settlement.id(), WaypointCategory.PRODUCTION, true, 0L, 0L, "");
        data.addWaypoint(sourceWaypoint);
        data.addWaypoint(destinationWaypoint);
        sourceCreate = UUID.randomUUID();
        destinationCreate = UUID.randomUUID();
        graphId = UUID.randomUUID();
        adapter = new FakeRailwayAdapter();
        adapter.stations.put(sourceCreate, new CreateRailwayAdapter.StationSnapshot(sourceCreate, "Source",
                Level.OVERWORLD, sourceWaypoint.position(), graphId, 1, null));
        adapter.stations.put(destinationCreate, new CreateRailwayAdapter.StationSnapshot(destinationCreate,
                "Destination", Level.OVERWORLD, destinationWaypoint.position(), graphId, 1, null));
        adapter.ports.put(sourceCreate, Map.of(sourceWaypoint.position(), new java.util.ArrayList<>()));
        adapter.ports.put(destinationCreate, Map.of(destinationWaypoint.position(), new java.util.ArrayList<>()));
        stations = new RailwayStationService(data, adapter, WaypointService.forData(data));
        trains = new RailwayTrainService(data, adapter);
        routes = new RailwayRouteService(data, adapter, stations, trains);
        request = new LogisticsRequest(UUID.randomUUID(), sourceWaypoint.id(), destinationWaypoint.id(),
                STONE, 4, 0, 0, 0, "console", 1L, 1L, LogisticsStatus.PENDING, 0, 0L, null, "");
        data.addLogisticsRequest(request);
    }

    private void registerStations() throws Exception {
        stations.register(settlement.id(), sourceWaypoint.id(), sourceCreate, RailwayStationRole.SOURCE, 1L);
        stations.register(settlement.id(), destinationWaypoint.id(), destinationCreate,
                RailwayStationRole.DESTINATION, 1L);
    }

    private void registerTrain() throws Exception {
        UUID trainId = UUID.randomUUID();
        adapter.trains.put(trainId, new CreateRailwayAdapter.TrainSnapshot(trainId, "Train", sourceCreate,
                null, false, false, "", true, 1, graphId, "ok"));
        adapter.schedules.put(trainId, new net.minecraft.nbt.CompoundTag());
        trains.register(trainId, 1L);
        adapter.currentStation.put(trainId, sourceCreate);
    }

    @Test
    void registersAndValidatesRealStationAssociations() throws Exception {
        registerStations();
        assertEquals(2, stations.list().size());
        RailwayStation source = stations.byWaypoint(sourceWaypoint.id(), RailwayStationRole.SOURCE)
                .orElseThrow();
        assertEquals(RailwayStationStatus.VALID, source.status());
        assertEquals(RailwayStationStatus.VALID, stations.validate(source.id(), 2L).status());
        assertThrows(SettlementDataException.class, () -> stations.register(settlement.id(),
                sourceWaypoint.id(), sourceCreate, RailwayStationRole.SOURCE, 2L));
    }

    @Test
    void stationLocationAndDuplicateValidationIsExplicit() throws Exception {
        registerStations();
        UUID wrong = UUID.randomUUID();
        adapter.stations.put(wrong, new CreateRailwayAdapter.StationSnapshot(wrong, "Wrong", Level.OVERWORLD,
                new BlockPos(4, 64, 4), graphId, 1, null));
        assertThrows(SettlementDataException.class, () -> stations.register(settlement.id(),
                sourceWaypoint.id(), wrong, RailwayStationRole.SOURCE, 1L));
        assertThrows(SettlementDataException.class, () -> stations.register(settlement.id(),
                sourceWaypoint.id(), sourceCreate, RailwayStationRole.SOURCE, 1L));
    }

    @Test
    void routeRequiresRealStationsSameGraphPortsTradeAndTrain() throws Exception {
        registerStations();
        assertFalse(routes.assess(request.id()).trainReady());
        registerTrain();
        RailwayRouteService.Assessment ready = routes.assess(request.id());
        assertTrue(ready.feasible());
        assertTrue(ready.trainReady());

        adapter.trains.clear();
        assertFalse(routes.assess(request.id()).trainReady());
    }

    @Test
    void routeRejectsDifferentGraphsAndMissingPorts() throws Exception {
        registerStations();
        registerTrain();
        UUID otherGraph = UUID.randomUUID();
        adapter.stations.put(destinationCreate, new CreateRailwayAdapter.StationSnapshot(destinationCreate,
                "Destination", Level.OVERWORLD, destinationWaypoint.position(), otherGraph, 1, null));
        assertFalse(routes.assess(request.id()).feasible());

        adapter.stations.put(destinationCreate, new CreateRailwayAdapter.StationSnapshot(destinationCreate,
                "Destination", Level.OVERWORLD, destinationWaypoint.position(), graphId, 0, null));
        assertFalse(routes.assess(request.id()).feasible());
    }

    @Test
    void stationBecomingMissingIsInvalidatedNotRecreated() throws Exception {
        registerStations();
        RailwayStation source = stations.byWaypoint(sourceWaypoint.id(), RailwayStationRole.SOURCE)
                .orElseThrow();
        adapter.stations.remove(sourceCreate);
        assertEquals(RailwayStationStatus.INVALID, stations.validate(source.id(), 3L).status());
    }
}

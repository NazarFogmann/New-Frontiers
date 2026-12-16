// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.settlement.SettlementDataException;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RailwayTrainServiceTest {
    private NewFrontiersWorldData data;
    private FakeRailwayAdapter adapter;
    private RailwayTrainService service;
    private UUID trainId;

    @BeforeEach
    void setUp() {
        data = NewFrontiersWorldData.empty();
        adapter = new FakeRailwayAdapter();
        service = new RailwayTrainService(data, adapter);
        trainId = UUID.randomUUID();
        adapter.trains.put(trainId, new CreateRailwayAdapter.TrainSnapshot(trainId, "Test Train",
                null, null, false, false, "", true, 1, UUID.randomUUID(), "ok"));
        adapter.schedules.put(trainId, new CompoundTag());
    }

    @Test
    void registerSnapshotsOriginalSchedule() throws Exception {
        RailwayTrain train = service.register(trainId, 10L);
        assertEquals(RailwayTrainStatus.AVAILABLE, train.status());
        assertTrue(!train.scheduleOwned());
        assertTrue(train.originalSchedule().isEmpty());
    }

    @Test
    void applyDestinationOwnsScheduleAndReleaseRestoresIt() throws Exception {
        CompoundTag original = new CompoundTag();
        original.putString("player", "schedule");
        adapter.schedules.put(trainId, original.copy());
        service.register(trainId, 10L);

        RailwayTrain assigned = service.applyDestination(trainId, "Destination", 20L);
        assertEquals(RailwayTrainStatus.ASSIGNED, assigned.status());
        assertTrue(assigned.scheduleOwned());
        assertEquals(original.getString("player"), assigned.originalSchedule().getString("player"));
        assertEquals("Destination", adapter.schedules.get(trainId).getString("destination"));

        service.release(trainId, 30L);
        assertEquals(original.getString("player"), adapter.schedules.get(trainId).getString("player"));
        RailwayTrain after = data.railwayTrain(trainId).orElseThrow();
        assertTrue(!after.scheduleOwned());
        assertEquals(RailwayTrainStatus.AVAILABLE, after.status());
    }

    @Test
    void externalScheduleChangeBlocksRestoration() throws Exception {
        service.register(trainId, 10L);
        service.applyDestination(trainId, "Destination", 20L);
        CompoundTag changed = new CompoundTag();
        changed.putString("player", "changed");
        adapter.schedules.put(trainId, changed);

        assertThrows(SettlementDataException.class, () -> service.release(trainId, 30L));
        RailwayTrain train = data.railwayTrain(trainId).orElseThrow();
        assertEquals(RailwayTrainStatus.UNAVAILABLE, train.status());
        assertEquals(changed.getString("player"), adapter.schedules.get(trainId).getString("player"));
    }

    @Test
    void trainWithoutConductorCannotBeScheduled() throws Exception {
        adapter.trains.put(trainId, new CreateRailwayAdapter.TrainSnapshot(trainId, "No Conductor",
                null, null, false, false, "", false, 1, UUID.randomUUID(), "ok"));
        RailwayTrain registered = service.register(trainId, 10L);
        assertEquals(RailwayTrainStatus.UNAVAILABLE, registered.status());
        assertThrows(SettlementDataException.class,
                () -> service.applyDestination(trainId, "Destination", 20L));
    }

    @Test
    void duplicateAndMissingTrainRegistrationAreRejected() throws Exception {
        service.register(trainId, 10L);
        assertThrows(SettlementDataException.class, () -> service.register(trainId, 11L));
        assertThrows(SettlementDataException.class, () -> service.register(UUID.randomUUID(), 12L));
    }

    @Test
    void releaseKeepsTrainRegisteredAndAvailable() throws Exception {
        service.register(trainId, 10L);
        service.markAssigned(trainId, 20L, "assigned");
        RailwayTrain released = service.release(trainId, 30L);
        assertEquals(RailwayTrainStatus.AVAILABLE, released.status());
        assertTrue(!released.scheduleOwned());
        assertTrue(released.originalSchedule().isEmpty());
        assertTrue(data.railwayTrain(trainId).isPresent(), "release must keep the registration");
    }

    @Test
    void discoverRegistersUnregisteredTrainsIdempotently() throws Exception {
        UUID second = UUID.randomUUID();
        adapter.trains.put(second, new CreateRailwayAdapter.TrainSnapshot(second, "Second", null, null,
                false, false, "", true, 1, UUID.randomUUID(), "ok"));
        adapter.schedules.put(second, new CompoundTag());
        var first = service.discoverAndRegister(10L);
        assertEquals(2, first.registered());
        var again = service.discoverAndRegister(11L);
        assertEquals(0, again.registered());
        assertEquals(2, again.alreadyRegistered());
        assertTrue(data.railwayTrain(trainId).isPresent());
        assertTrue(data.railwayTrain(second).isPresent());
    }

    @Test
    void releasedTrainCanBeAssignedAgain() throws Exception {
        service.register(trainId, 10L);
        service.markAssigned(trainId, 20L, "first assignment");
        service.release(trainId, 30L);
        RailwayTrain reassigned = service.markAssigned(trainId, 40L, "second assignment");
        assertEquals(RailwayTrainStatus.ASSIGNED, reassigned.status());
        assertEquals("second assignment", reassigned.message());
    }
}

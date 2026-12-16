// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.newfrontiers.economy.ItemResource;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

class RailwayDomainTest {
    private static final ItemResource STONE = ItemResource.of(ResourceLocation.parse("minecraft:stone"));

    private static CargoManifest manifest(RailwayCargoState state, int loaded, int delivered) {
        return new CargoManifest(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), STONE, 10, 10, loaded, delivered, state, null, "Destination", 7,
                1L, 1L, "");
    }

    @Test
    void cargoManifestValidatesQuantitiesAndTransitions() {
        CargoManifest planned = manifest(RailwayCargoState.PLANNED, 0, 0);
        CargoManifest reserved = planned.withState(RailwayCargoState.RESERVED, 2L, "reserved");
        CargoManifest loading = reserved.withState(RailwayCargoState.LOADING, 3L, "loading");
        CargoManifest loaded = loading.withQuantities(10, 8, 0, 4L, "partially loaded")
                .withState(RailwayCargoState.PARTIALLY_LOADED, 4L, "partial");
        CargoManifest completeLoad = loaded.withQuantities(10, 10, 0, 5L, "loaded")
                .withState(RailwayCargoState.LOADED, 5L, "loaded");
        CargoManifest transit = completeLoad.withState(RailwayCargoState.IN_TRANSIT, 6L, "transit");
        CargoManifest unloading = transit.withState(RailwayCargoState.UNLOADING, 7L, "unloading");
        CargoManifest delivered = unloading.withQuantities(10, 10, 10, 8L, "delivered")
                .withState(RailwayCargoState.DELIVERED, 8L, "delivered");
        assertEquals(RailwayCargoState.DELIVERED, delivered.state());
        assertEquals(0, delivered.remaining());
        assertThrows(IllegalStateException.class, () -> delivered.withState(
                RailwayCargoState.IN_TRANSIT, 9L, "backwards"));
    }

    @Test
    void manifestRejectsInvalidAccounting() {
        assertThrows(IllegalArgumentException.class, () -> new CargoManifest(UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), STONE, 10, 11, 0, 0,
                RailwayCargoState.RESERVED, null, "Destination", 1, 0L, 0L, ""));
        assertThrows(IllegalArgumentException.class, () -> new CargoManifest(UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), STONE, 10, 10, 5, 6,
                RailwayCargoState.RESERVED, null, "Destination", 1, 0L, 0L, ""));
        assertThrows(IllegalArgumentException.class, () -> new CargoManifest(UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), STONE, 10, 10, 10, 5,
                RailwayCargoState.DELIVERED, null, "Destination", 1, 0L, 0L, ""));
    }

    @Test
    void manifestRoundTripsThroughTag() throws Exception {
        CargoManifest original = manifest(RailwayCargoState.IN_TRANSIT, 10, 0)
                .withTrain(UUID.randomUUID(), 2L, "train");
        CargoManifest restored = CargoManifest.fromTag(original.toTag());
        assertEquals(original, restored);
        CompoundTag malformed = original.toTag();
        malformed.putString("state", "NOT_A_STATE");
        assertThrows(com.newfrontiers.settlement.SettlementDataException.class,
                () -> CargoManifest.fromTag(malformed));
    }

    @Test
    void assignmentStateMachineIsExplicit() {
        RailwayAssignment assignment = new RailwayAssignment(UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                RailwayAssignmentStatus.ELIGIBILITY_CHECK, 1L, 1L, "");
        RailwayAssignment inTransit = assignment
                .withStatus(RailwayAssignmentStatus.READY_TO_LOAD, 2L, "ready")
                .withStatus(RailwayAssignmentStatus.LOADING, 3L, "loading")
                .withStatus(RailwayAssignmentStatus.LOADED, 4L, "loaded")
                .withStatus(RailwayAssignmentStatus.SCHEDULE_PENDING, 5L, "schedule")
                .withStatus(RailwayAssignmentStatus.IN_TRANSIT, 6L, "transit");
        assertEquals(RailwayAssignmentStatus.IN_TRANSIT, inTransit.status());
        assertThrows(IllegalStateException.class, () -> inTransit.withStatus(
                RailwayAssignmentStatus.ELIGIBILITY_CHECK, 7L, "backwards"));
    }

    @Test
    void stationAndTrainRoundTrip() throws Exception {
        RailwayStation station = new RailwayStation(UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), Level.OVERWORLD, new BlockPos(1, 64, 1),
                RailwayStationRole.BOTH, RailwayStationStatus.VALID, 1L, 1L, "");
        assertEquals(station, RailwayStation.fromTag(station.toTag()));
        RailwayTrain train = new RailwayTrain(UUID.randomUUID(), "Train", RailwayTrainStatus.AVAILABLE,
                false, new CompoundTag(), new CompoundTag(), 1L, 1L, "");
        assertEquals(train, RailwayTrain.fromTag(train.toTag()));
    }

    @Test
    void stationCandidateAcceptsUnknownTerrainSentinel() {
        RailwayStationCandidate unknown = new RailwayStationCandidate(BlockPos.ZERO,
                BlockPos.ZERO.above(), BlockPos.ZERO.east(), 1, false, "unloaded chunk",
                RailwayStationCandidate.UNKNOWN_TERRAIN, 3);
        assertEquals(RailwayStationCandidate.UNKNOWN_TERRAIN, unknown.terrainY());
        assertThrows(IllegalArgumentException.class, () -> new RailwayStationCandidate(
                BlockPos.ZERO, BlockPos.ZERO.above(), BlockPos.ZERO.east(), 1, true, "x", 99999, 0));
        assertThrows(IllegalArgumentException.class, () -> new RailwayStationCandidate(
                BlockPos.ZERO, BlockPos.ZERO.above(), BlockPos.ZERO.east(), 1, true, "x", 64, -1));
    }
}

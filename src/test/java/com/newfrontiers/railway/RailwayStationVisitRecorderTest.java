// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.railway.RailwayStationVisitRecorder.State;
import com.newfrontiers.railway.RailwayStationVisitRecorder.Visit;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RailwayStationVisitRecorderTest {
    private final RailwayStationVisitRecorder recorder = new RailwayStationVisitRecorder();
    private final UUID train = UUID.randomUUID();
    private final UUID station = UUID.randomUUID();
    private final UUID journey = UUID.randomUUID();

    @Test
    void arrivalAndDepartureAreRecordedOnce() {
        Visit arrival = recorder.arrive(train, station, journey, 100L);
        assertEquals(State.ARRIVED, arrival.state());
        assertEquals(1, recorder.arrivals(station, journey));
        assertEquals(1, recorder.openVisits().size());

        Optional<Visit> departure = recorder.depart(train, station, 160L);
        assertTrue(departure.isPresent());
        assertEquals(State.DEPARTED, departure.get().state());
        assertEquals(60L, departure.get().dwellTicks());
        assertEquals(0, recorder.openVisits().size());
    }

    @Test
    void duplicateArrivalEventsDoNotCreateASecondVisit() {
        recorder.arrive(train, station, journey, 100L);
        recorder.arrive(train, station, journey, 101L);
        recorder.arrive(train, station, journey, 102L);
        assertEquals(1, recorder.arrivals(station, journey));
        assertFalse(recorder.hasReentered(station, journey));
    }

    @Test
    void dwellWithoutDepartureLeavesTheVisitOpen() {
        recorder.arrive(train, station, journey, 100L);
        assertEquals(0L, recorder.openVisits().get(0).dwellTicks());
        assertTrue(recorder.openVisits().get(0).open());
    }

    @Test
    void leavingAndReturningWithinOneJourneyIsAReentry() {
        recorder.arrive(train, station, journey, 100L);
        recorder.depart(train, station, 110L);
        recorder.arrive(train, station, journey, 200L);
        assertEquals(2, recorder.arrivals(station, journey));
        assertTrue(recorder.hasReentered(station, journey));
    }

    @Test
    void twoTrainsAtOneStationAreTwoVisits() {
        UUID other = UUID.randomUUID();
        recorder.arrive(train, station, journey, 100L);
        recorder.arrive(other, station, journey, 105L);
        assertEquals(2, recorder.arrivals(station, journey));
    }

    @Test
    void departureWithoutArrivalRecordsNothing() {
        assertTrue(recorder.depart(train, station, 100L).isEmpty());
        assertEquals(0, recorder.all().size());
    }

    @Test
    void separateJourneysCountSeparately() {
        UUID second = UUID.randomUUID();
        recorder.arrive(train, station, journey, 100L);
        recorder.depart(train, station, 110L);
        recorder.arrive(train, station, second, 300L);
        assertEquals(1, recorder.arrivals(station, journey));
        assertEquals(1, recorder.arrivals(station, second));
        assertFalse(recorder.hasReentered(station, second));
        assertEquals(1, recorder.visits(journey).size());
    }

    @Test
    void forgottenTrainKeepsHistoryButDropsTheOpenVisit() {
        recorder.arrive(train, station, journey, 100L);
        recorder.forget(train);
        assertEquals(0, recorder.openVisits().size());
        assertEquals(0, recorder.all().size());
    }

    @Test
    void departureRecordsTheRealPositionAndNextEdge() {
        recorder.arrive(train, station, journey, 100L);
        net.minecraft.core.BlockPos position = new net.minecraft.core.BlockPos(16, -59, 104);
        net.minecraft.core.BlockPos edgeFrom = new net.minecraft.core.BlockPos(16, -59, 104);
        net.minecraft.core.BlockPos edgeTo = new net.minecraft.core.BlockPos(16, -59, 96);
        Visit departed = recorder.depart(train, station, 140L, position, edgeFrom, edgeTo)
                .orElseThrow();
        assertEquals(position, departed.departurePosition());
        assertEquals(edgeFrom, departed.nextEdgeFrom());
        assertEquals(edgeTo, departed.nextEdgeTo());
        assertEquals(40L, departed.dwellTicks());
    }

    @Test
    void aJourneyChangeDuringOneStopDoesNotCreateASecondVisit() {
        Visit first = recorder.arrive(train, station, journey, 100L);
        UUID nextJourney = UUID.randomUUID();
        Visit second = recorder.arrive(train, station, nextJourney, 140L);
        assertEquals(first, second);
        assertEquals(journey, second.journeyId());
        assertEquals(1, recorder.all().size());
        assertEquals(1, recorder.openVisits().size());
    }

    @Test
    void retainStationsPrunesDeletedAssociationsAndTrimClosedBoundsHistory() {
        UUID secondStation = UUID.randomUUID();
        recorder.arrive(train, station, journey, 100L);
        recorder.arrive(UUID.randomUUID(), secondStation, journey, 100L);
        assertEquals(1, recorder.retainStations(java.util.Set.of(station)));
        assertEquals(1, recorder.all().size());
        assertTrue(recorder.all().stream().allMatch(visit -> visit.stationId().equals(station)));

        recorder.depart(train, station, 120L);
        UUID openTrain = UUID.randomUUID();
        recorder.arrive(openTrain, station, journey, 130L);
        UUID closedTrain = UUID.randomUUID();
        recorder.arrive(closedTrain, station, journey, 140L);
        recorder.depart(closedTrain, station, 150L);
        assertEquals(1, recorder.trimClosed(2));
        assertEquals(2, recorder.all().size());
        assertTrue(recorder.all().stream().anyMatch(Visit::open));
    }

    @Test
    void persistedVisitsSurviveASerialisationRoundTrip() {
        recorder.arrive(train, station, journey, 100L);
        recorder.depart(train, station, 160L, new net.minecraft.core.BlockPos(1, 2, 3),
                new net.minecraft.core.BlockPos(1, 2, 3), new net.minecraft.core.BlockPos(1, 2, 4));
        UUID secondStation = UUID.randomUUID();
        recorder.arrive(train, secondStation, journey, 200L);

        RailwayStationVisitRecorder restored = new RailwayStationVisitRecorder();
        for (Visit visit : recorder.all()) {
            restored.restore(Visit.fromTag(visit.toTag()));
        }

        assertEquals(2, restored.all().size());
        assertEquals(1, restored.arrivals(station, journey));
        assertEquals(1, restored.openVisits().size());
        assertEquals(secondStation, restored.openVisits().get(0).stationId());
        Visit closed = restored.all().stream().filter(visit -> !visit.open()).findFirst().orElseThrow();
        assertEquals(60L, closed.dwellTicks());
        assertEquals(new net.minecraft.core.BlockPos(1, 2, 3), closed.departurePosition());
        assertEquals(new net.minecraft.core.BlockPos(1, 2, 3), closed.nextEdgeFrom());
        assertEquals(new net.minecraft.core.BlockPos(1, 2, 4), closed.nextEdgeTo());
        assertFalse(restored.hasReentered(station, journey));
    }
}

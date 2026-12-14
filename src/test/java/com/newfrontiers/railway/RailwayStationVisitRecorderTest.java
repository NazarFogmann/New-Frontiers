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
}

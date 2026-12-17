// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.newfrontiers.core.simulation.SimulationScheduler;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Regression test for Generation 2.10 F1: polling must not cancel construction/visit cadence. */
class RailwaySchedulerCadenceTest {
    @Test
    void pollReschedulesOnlyItselfAndConstructionStillRunsOnCadence() throws Exception {
        SimulationScheduler scheduler = new SimulationScheduler(64, 64, () -> 0L);
        Constructor<?> constructor = RailwayService.class.getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        Class<?>[] parameterTypes = constructor.getParameterTypes();
        Object[] arguments = new Object[parameterTypes.length];
        for (int index = 0; index < parameterTypes.length; index++) {
            if (parameterTypes[index] == SimulationScheduler.class) {
                arguments[index] = scheduler;
            }
        }
        RailwayService service = (RailwayService) constructor.newInstance(arguments);
        Method schedule = RailwayService.class.getDeclaredMethod("schedule");
        schedule.setAccessible(true);
        schedule.invoke(service);

        Field keyedField = SimulationScheduler.class.getDeclaredField("keyedTasks");
        keyedField.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<String, SimulationScheduler.ScheduledTask> keyed =
                (Map<String, SimulationScheduler.ScheduledTask>) keyedField.get(scheduler);

        SimulationScheduler.ScheduledTask construction = keyed.get("railway:construction");
        assertNotNull(construction);
        assertEquals(60L, construction.dueTick());
        assertNotNull(keyed.get("railway:visits"));
        assertEquals(10L, keyed.get("railway:visits").dueTick());
        assertNotNull(keyed.get("railway:infrastructure"));
        assertEquals(80L, keyed.get("railway:infrastructure").dueTick());
        assertNotNull(keyed.get("railway:maintenance"));
        assertEquals(60L, keyed.get("railway:maintenance").dueTick());

        // The poll task runs at tick 40 (the stubbed services fail safely inside scheduler cases).
        scheduler.tick(40L, Long.MAX_VALUE);
        construction = keyed.get("railway:construction");
        assertNotNull(construction);
        assertFalse(construction.isExecuted());
        assertEquals(60L, construction.dueTick(),
                "polling must not replace the pending railway:construction task");
        assertEquals(50L, keyed.get("railway:visits").dueTick());

        // At tick 60 the construction task actually fires and is rescheduled at tick 120.
        scheduler.tick(60L, Long.MAX_VALUE);
        construction = keyed.get("railway:construction");
        assertNotNull(construction);
        assertEquals(120L, construction.dueTick(),
                "railway:construction must execute on its own 60-tick cadence");
    }
}

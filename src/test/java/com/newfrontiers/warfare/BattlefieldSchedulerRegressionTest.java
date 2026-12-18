// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.warfare;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.newfrontiers.core.persistence.NewFrontiersWorldData;
import com.newfrontiers.core.simulation.SimulationScheduler;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import org.junit.jupiter.api.Test;

/** Regression: each warfare task must reschedule only itself so the director is not starved. */
class BattlefieldSchedulerRegressionTest {
    @Test
    void battleTickReschedulingDoesNotStarveDirectorPass() throws Exception {
        SimulationScheduler scheduler = new SimulationScheduler();
        FactionWarfareService service = new FactionWarfareService(
                NewFrontiersWorldData.empty(), null, scheduler).withClock(() -> 0L);
        Method schedule = FactionWarfareService.class.getDeclaredMethod("schedule");
        schedule.setAccessible(true);
        schedule.invoke(service);
        for (long tick = 1; tick <= 1000; tick++) {
            scheduler.tick(tick, 50_000_000L);
        }
        Field passes = FactionWarfareService.class.getDeclaredField("passes");
        passes.setAccessible(true);
        long completed = passes.getLong(service);
        service.stop();
        assertTrue(completed >= 3L,
                "director pass was starved or never executed; completed=" + completed);
    }
}

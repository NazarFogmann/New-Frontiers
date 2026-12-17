// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.dailylife;

import com.newfrontiers.core.config.NewFrontiersConfig;

/** World-time-driven daily schedule phase; boundaries are configurable ticks 0..23999. */
public enum SchedulePhase {
    MORNING,
    WORK,
    EVENING,
    NIGHT;

    public static SchedulePhase fromDayTime(long dayTime) {
        int morning = 23000;
        int work = 1000;
        int evening = 11000;
        int night = 13000;
        try {
            morning = NewFrontiersConfig.SCHEDULE_MORNING_START.get();
            work = NewFrontiersConfig.SCHEDULE_WORK_START.get();
            evening = NewFrontiersConfig.SCHEDULE_EVENING_START.get();
            night = NewFrontiersConfig.SCHEDULE_NIGHT_START.get();
        } catch (RuntimeException ignored) {
            // Unit tests and early startup use documented defaults before config load.
        }
        return fromDayTime(dayTime, morning, work, evening, night);
    }

    public static SchedulePhase fromDayTime(long dayTime, int morningStart, int workStart,
                                            int eveningStart, int nightStart) {
        int t = Math.floorMod((int) (dayTime % 24000L), 24000);
        morningStart = Math.floorMod(morningStart, 24000);
        workStart = Math.floorMod(workStart, 24000);
        eveningStart = Math.floorMod(eveningStart, 24000);
        nightStart = Math.floorMod(nightStart, 24000);
        // Defaults: Morning [23000,24000) U [0,1000), Work [1000,11000), Evening [11000,13000), Night [13000,23000).
        if (inRange(t, workStart, eveningStart)) return WORK;
        if (inRange(t, eveningStart, nightStart)) return EVENING;
        if (inRange(t, nightStart, morningStart)) return NIGHT;
        if (inRange(t, morningStart, workStart)) return MORNING;
        // Overlapping/custom boundaries: choose the latest applicable configured phase.
        if (t >= nightStart) return NIGHT;
        if (t >= eveningStart) return EVENING;
        if (t >= workStart) return WORK;
        return MORNING;
    }

    private static boolean inRange(int value, int start, int end) {
        if (start < end) return value >= start && value < end;
        if (start > end) return value >= start || value < end;
        return false;
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.military;

import java.util.EnumSet;
import java.util.Set;

/** Explicit military mission lifecycle. */
public enum MilitaryMissionStatus {
    PLANNED,
    WAITING_FOR_SUPPLIES,
    READY,
    DISPATCHED,
    ACTIVE,
    COMPLETED,
    CANCELLED,
    FAILED,
    RECOVERY_REQUIRED;

    public boolean isTerminal() {
        return this == COMPLETED || this == CANCELLED || this == FAILED;
    }

    public boolean canTransitionTo(MilitaryMissionStatus next) {
        if (next == null) {
            return false;
        }
        if (next == this) {
            return true;
        }
        return switch (this) {
            case PLANNED -> EnumSet.of(WAITING_FOR_SUPPLIES, READY, CANCELLED, FAILED).contains(next);
            case WAITING_FOR_SUPPLIES -> EnumSet.of(READY, CANCELLED, FAILED).contains(next);
            case READY -> EnumSet.of(DISPATCHED, CANCELLED, FAILED).contains(next);
            case DISPATCHED -> EnumSet.of(ACTIVE, RECOVERY_REQUIRED, CANCELLED, FAILED).contains(next);
            case ACTIVE -> EnumSet.of(COMPLETED, FAILED, CANCELLED, RECOVERY_REQUIRED).contains(next);
            case RECOVERY_REQUIRED -> EnumSet.of(ACTIVE, COMPLETED, CANCELLED, FAILED).contains(next);
            case COMPLETED, CANCELLED, FAILED -> Set.of().contains(next);
        };
    }
}

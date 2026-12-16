// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.diplomacy;

import java.util.EnumSet;
import java.util.Set;

/** Explicit agreement state machine. */
public enum AgreementStatus {
    PROPOSED,
    ACTIVE,
    REJECTED,
    EXPIRED,
    TERMINATED;

    public boolean canTransitionTo(AgreementStatus next) {
        if (next == null) {
            return false;
        }
        if (next == this) {
            return true;
        }
        return switch (this) {
            case PROPOSED -> EnumSet.of(ACTIVE, REJECTED, TERMINATED).contains(next);
            case ACTIVE -> EnumSet.of(EXPIRED, TERMINATED).contains(next);
            case REJECTED, EXPIRED, TERMINATED -> Set.of().contains(next);
        };
    }

    public boolean isTerminal() {
        return this == REJECTED || this == EXPIRED || this == TERMINATED;
    }
}

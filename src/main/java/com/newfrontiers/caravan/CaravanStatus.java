// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.caravan;

/** Lifecycle of a virtual overland caravan. */
public enum CaravanStatus {
    RESERVED,
    IN_TRANSIT,
    ARRIVED,
    CANCELLED,
    FAILED,
    RECOVERY_REQUIRED;

    public boolean active() {
        return this == RESERVED || this == IN_TRANSIT || this == RECOVERY_REQUIRED;
    }
}

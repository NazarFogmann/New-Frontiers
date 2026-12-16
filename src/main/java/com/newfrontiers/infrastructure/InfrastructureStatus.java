// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.infrastructure;

/** Physical/operational status of a completed infrastructure record. */
public enum InfrastructureStatus {
    OPERATIONAL,
    DAMAGED,
    DECOMMISSIONED;

    public boolean isActive() {
        return this == OPERATIONAL || this == DAMAGED;
    }
}

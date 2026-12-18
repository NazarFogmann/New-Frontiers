// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.lifecycle;

/** Persistent lifecycle of a destroyed settlement's resource liquidation. */
public enum SettlementLiquidationState {
    DESTRUCTION_REQUESTED,
    SNAPSHOT_SAVED,
    DESTINATION_RESERVED,
    MATERIALIZING,
    MATERIALIZED,
    FINALIZED,
    RECOVERY_REQUIRED,
    /** Terminal monetary-recovery path: snapshot fully paid, chests left untouched. */
    FINALIZED_MONETARILY;

    public boolean isTerminal() {
        return this == FINALIZED || this == FINALIZED_MONETARILY;
    }

    public boolean isLocked() {
        return true;
    }

    public boolean snapshotImmutable() {
        return this != DESTRUCTION_REQUESTED;
    }
}
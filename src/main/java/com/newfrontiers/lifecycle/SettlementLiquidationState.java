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
    RECOVERY_REQUIRED;

    public boolean isTerminal() {
        return this == FINALIZED;
    }

    public boolean isLocked() {
        return true;
    }

    public boolean snapshotImmutable() {
        return this != DESTRUCTION_REQUESTED;
    }
}
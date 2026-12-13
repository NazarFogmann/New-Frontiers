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

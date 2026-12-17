// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

/** Explicit dispatcher/assignment lifecycle. */
public enum RailwayAssignmentStatus {
    ELIGIBILITY_CHECK,
    WAITING_FOR_TRAIN,
    WAITING_FOR_SOURCE_CARGO,
    READY_TO_LOAD,
    LOADING,
    LOADED,
    SCHEDULE_PENDING,
    IN_TRANSIT,
    ARRIVAL_PENDING_VERIFICATION,
    UNLOADING,
    DELIVERY_VERIFICATION,
    DELIVERED,
    PARTIALLY_DELIVERED,
    FAILED,
    CANCELLED,
    RECOVERY_REQUIRED;

    public boolean isTerminal() {
        return this == DELIVERED || this == FAILED || this == CANCELLED;
    }

    public Set<RailwayAssignmentStatus> allowedTransitions() {
        return switch (this) {
            case ELIGIBILITY_CHECK -> EnumSet.of(WAITING_FOR_TRAIN, WAITING_FOR_SOURCE_CARGO,
                    READY_TO_LOAD, FAILED, CANCELLED);
            case WAITING_FOR_TRAIN -> EnumSet.of(ELIGIBILITY_CHECK, WAITING_FOR_SOURCE_CARGO,
                    READY_TO_LOAD, FAILED, CANCELLED);
            case WAITING_FOR_SOURCE_CARGO -> EnumSet.of(READY_TO_LOAD, LOADING, FAILED, CANCELLED,
                    RECOVERY_REQUIRED);
            case READY_TO_LOAD -> EnumSet.of(LOADING, FAILED, CANCELLED);
            case LOADING -> EnumSet.of(LOADED, FAILED, RECOVERY_REQUIRED);
            case LOADED -> EnumSet.of(SCHEDULE_PENDING, FAILED, RECOVERY_REQUIRED);
            case SCHEDULE_PENDING -> EnumSet.of(IN_TRANSIT, FAILED, RECOVERY_REQUIRED);
            case IN_TRANSIT -> EnumSet.of(ARRIVAL_PENDING_VERIFICATION, FAILED, RECOVERY_REQUIRED);
            case ARRIVAL_PENDING_VERIFICATION -> EnumSet.of(UNLOADING, DELIVERY_VERIFICATION, FAILED,
                    RECOVERY_REQUIRED);
            case UNLOADING -> EnumSet.of(DELIVERY_VERIFICATION, FAILED, RECOVERY_REQUIRED);
            case DELIVERY_VERIFICATION -> EnumSet.of(DELIVERED, PARTIALLY_DELIVERED, FAILED,
                    RECOVERY_REQUIRED);
            case PARTIALLY_DELIVERED -> EnumSet.of(DELIVERED, FAILED);
            case RECOVERY_REQUIRED -> EnumSet.of(ARRIVAL_PENDING_VERIFICATION, FAILED, CANCELLED);
            case DELIVERED, FAILED, CANCELLED -> EnumSet.noneOf(RailwayAssignmentStatus.class);
        };
    }

    public boolean canTransitionTo(RailwayAssignmentStatus next) {
        return next != null && (next == this || allowedTransitions().contains(next));
    }

    public static RailwayAssignmentStatus parse(String value) {
        if (value == null) {
            throw new IllegalArgumentException("railway assignment status is required");
        }
        try {
            return valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown railway assignment status: '" + value + "'");
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.railway;

/** Persistent lifecycle of a railway construction project. */
public enum RailwayConstructionStatus {
    PROPOSED,
    TERRAIN_ANALYSIS,
    ROUTE_ALTERNATIVES_READY,
    WAITING_FOR_FUNDING,
    FUNDED,
    WAITING_FOR_CREW,
    READY,
    IN_PROGRESS,
    VALIDATING,
    COMPLETED,
    PAUSED,
    BLOCKED_BY_TERRAIN,
    BLOCKED_BY_UNLOADED_CHUNK,
    BLOCKED_BY_RESOURCES,
    BLOCKED_BY_PERMISSIONS,
    BLOCKED_BY_CREATE,
    FAILED,
    CANCELLED,
    RECOVERY_REQUIRED;

    public boolean isTerminal() {
        return this == COMPLETED || this == FAILED || this == CANCELLED;
    }

    public boolean isBlocked() {
        return this == BLOCKED_BY_TERRAIN || this == BLOCKED_BY_UNLOADED_CHUNK
                || this == BLOCKED_BY_RESOURCES || this == BLOCKED_BY_PERMISSIONS
                || this == BLOCKED_BY_CREATE;
    }

    public static RailwayConstructionStatus parse(String value) {
        if (value == null) {
            return PROPOSED;
        }
        try {
            return valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return PROPOSED;
        }
    }
}

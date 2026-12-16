// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.construction;

import java.util.EnumSet;
import java.util.Set;

/** Construction project state machine. Invalid transitions are rejected by the record. */
public enum ProjectStatus {
    PLANNED,
    WAITING_FOR_SITE,
    WAITING_FOR_MATERIALS,
    READY,
    IN_PROGRESS,
    PAUSED,
    COMPLETED,
    FAILED,
    CANCELLED;

    public boolean canTransitionTo(ProjectStatus next) {
        if (next == null) {
            return false;
        }
        if (next == this) {
            return true;
        }
        return switch (this) {
            case PLANNED -> EnumSet.of(WAITING_FOR_SITE, WAITING_FOR_MATERIALS, READY, FAILED, CANCELLED)
                    .contains(next);
            case WAITING_FOR_SITE -> EnumSet.of(WAITING_FOR_MATERIALS, READY, FAILED, CANCELLED).contains(next);
            case WAITING_FOR_MATERIALS -> EnumSet.of(READY, IN_PROGRESS, PAUSED, FAILED, CANCELLED).contains(next);
            case READY -> EnumSet.of(WAITING_FOR_MATERIALS, IN_PROGRESS, PAUSED, FAILED, CANCELLED).contains(next);
            case IN_PROGRESS -> EnumSet.of(WAITING_FOR_MATERIALS, PAUSED, COMPLETED, FAILED, CANCELLED)
                    .contains(next);
            case PAUSED -> EnumSet.of(READY, WAITING_FOR_MATERIALS, IN_PROGRESS, FAILED, CANCELLED).contains(next);
            case COMPLETED, FAILED, CANCELLED -> Set.of().contains(next);
        };
    }

    public boolean isTerminal() {
        return this == COMPLETED || this == FAILED || this == CANCELLED;
    }

    public static ProjectStatus byId(String id) {
        if (id == null) {
            throw new IllegalArgumentException("project status is missing");
        }
        return ProjectStatus.valueOf(id.toUpperCase(java.util.Locale.ROOT));
    }
}

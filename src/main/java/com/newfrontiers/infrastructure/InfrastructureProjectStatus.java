// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.infrastructure;

import java.util.EnumSet;
import java.util.Set;

/**
 * Explicit infrastructure-project lifecycle.
 *
 * <p>The physical blocks are only placed by the executor after the project reaches
 * {@link #READY}. Completion is only recorded after a full physical validation pass.</p>
 */
public enum InfrastructureProjectStatus {
    PROPOSED,
    WAITING_FOR_SITE,
    WAITING_FOR_MATERIALS,
    WAITING_FOR_WORKERS,
    WAITING_FOR_CHUNK,
    READY,
    IN_PROGRESS,
    PAUSED,
    VALIDATING_COMPLETION,
    COMPLETED,
    FAILED,
    CANCELLED;

    public boolean isTerminal() {
        return this == COMPLETED || this == FAILED || this == CANCELLED;
    }

    public Set<InfrastructureProjectStatus> allowedTransitions() {
        return switch (this) {
            case PROPOSED -> EnumSet.of(WAITING_FOR_SITE, WAITING_FOR_MATERIALS,
                    WAITING_FOR_WORKERS, WAITING_FOR_CHUNK, READY, FAILED, CANCELLED);
            case WAITING_FOR_SITE -> EnumSet.of(WAITING_FOR_MATERIALS, WAITING_FOR_WORKERS,
                    WAITING_FOR_CHUNK, READY, PAUSED, FAILED, CANCELLED);
            case WAITING_FOR_MATERIALS -> EnumSet.of(WAITING_FOR_SITE, WAITING_FOR_WORKERS,
                    WAITING_FOR_CHUNK, READY, PAUSED, FAILED, CANCELLED);
            case WAITING_FOR_WORKERS -> EnumSet.of(WAITING_FOR_SITE, WAITING_FOR_MATERIALS,
                    WAITING_FOR_CHUNK, READY, PAUSED, FAILED, CANCELLED);
            case WAITING_FOR_CHUNK -> EnumSet.of(WAITING_FOR_SITE, WAITING_FOR_MATERIALS,
                    WAITING_FOR_WORKERS, READY, PAUSED, FAILED, CANCELLED);
            case READY -> EnumSet.of(WAITING_FOR_SITE, WAITING_FOR_MATERIALS,
                    WAITING_FOR_WORKERS, WAITING_FOR_CHUNK, IN_PROGRESS, PAUSED, FAILED, CANCELLED);
            case IN_PROGRESS -> EnumSet.of(WAITING_FOR_MATERIALS, WAITING_FOR_CHUNK,
                    PAUSED, VALIDATING_COMPLETION, FAILED, CANCELLED);
            case PAUSED -> EnumSet.of(WAITING_FOR_SITE, WAITING_FOR_MATERIALS,
                    WAITING_FOR_WORKERS, WAITING_FOR_CHUNK, READY, IN_PROGRESS, FAILED, CANCELLED);
            case VALIDATING_COMPLETION -> EnumSet.of(PAUSED, COMPLETED, FAILED, CANCELLED);
            case COMPLETED, FAILED, CANCELLED -> EnumSet.noneOf(InfrastructureProjectStatus.class);
        };
    }

    public boolean canTransitionTo(InfrastructureProjectStatus next) {
        return next != null && (next == this || allowedTransitions().contains(next));
    }

    public static InfrastructureProjectStatus parse(String value) {
        if (value == null) {
            throw new IllegalArgumentException("infrastructure project status is required");
        }
        return valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
    }
}

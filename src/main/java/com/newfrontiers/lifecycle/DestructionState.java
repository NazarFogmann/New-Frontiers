// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.lifecycle;

/** Durable destruction transaction progression. Every step is deterministic and idempotent. */
public enum DestructionState {
    ELIGIBLE,
    PREPARED,
    SETTLEMENT_FINALIZED,
    TERRITORY_RELEASED,
    BALANCE_TRANSFERRED,
    COMPLETED;

    public DestructionState next() {
        return switch (this) {
            case ELIGIBLE -> PREPARED;
            case PREPARED -> SETTLEMENT_FINALIZED;
            case SETTLEMENT_FINALIZED -> TERRITORY_RELEASED;
            case TERRITORY_RELEASED -> BALANCE_TRANSFERRED;
            case BALANCE_TRANSFERRED -> COMPLETED;
            case COMPLETED -> COMPLETED;
        };
    }

    public boolean terminal() {
        return this == COMPLETED;
    }

    public static DestructionState require(String value) {
        if (value == null) throw new IllegalArgumentException("destruction state is required");
        for (DestructionState state : values()) {
            if (state.name().equalsIgnoreCase(value)) return state;
        }
        throw new IllegalArgumentException("unknown destruction state: " + value);
    }
}

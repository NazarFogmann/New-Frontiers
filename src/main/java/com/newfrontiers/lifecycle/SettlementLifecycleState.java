// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.lifecycle;

/** Persistent settlement lifecycle state. Historical destroyed records are not active settlements. */
public enum SettlementLifecycleState {
    ACTIVE("active"),
    UNDER_ATTACK("under_attack"),
    DESTROYED("destroyed");

    private final String id;

    SettlementLifecycleState(String id) {
        this.id = id;
    }

    public String id() {
        return id;
    }

    public boolean isActive() {
        return this == ACTIVE || this == UNDER_ATTACK;
    }

    public static SettlementLifecycleState require(String id) {
        for (SettlementLifecycleState state : values()) {
            if (state.id.equals(id) || state.name().equalsIgnoreCase(id)) {
                return state;
            }
        }
        throw new IllegalArgumentException("unknown settlement lifecycle state: " + id);
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.npc;

import java.util.Optional;

/** Explicit NPC life state. An unloaded entity is never inferred to be dead. */
public enum NpcLifeState {
    ALIVE("alive"),
    DEAD("dead");

    private final String id;

    NpcLifeState(String id) {
        this.id = id;
    }

    public String id() {
        return id;
    }

    public static Optional<NpcLifeState> byId(String id) {
        if (id == null) {
            return Optional.empty();
        }
        for (NpcLifeState state : values()) {
            if (state.id.equals(id)) {
                return Optional.of(state);
            }
        }
        return Optional.empty();
    }

    public static NpcLifeState require(String id) throws NpcDataException {
        return byId(id).orElseThrow(() -> new NpcDataException("unknown NPC life state: '" + id + "'"));
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.regional;

public enum FoundingStatus {
    PLANNED,
    IN_PROGRESS,
    WAITING_FOR_CHUNK,
    WAITING_FOR_MATERIALS,
    COMPLETED,
    FAILED,
    CANCELLED;

    public boolean isTerminal() {
        return this == COMPLETED || this == FAILED || this == CANCELLED;
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.urban;

public enum StreetStatus {
    PLANNED,
    BUILDING,
    CONSTRUCTED,
    PAUSED,
    FAILED;

    public boolean isTerminal() {
        return this == CONSTRUCTED || this == FAILED;
    }
}

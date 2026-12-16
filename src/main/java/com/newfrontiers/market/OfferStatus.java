// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.market;

public enum OfferStatus {
    OPEN,
    EXHAUSTED,
    EXPIRED,
    CANCELLED;

    public boolean isOpen() {
        return this == OPEN;
    }
}

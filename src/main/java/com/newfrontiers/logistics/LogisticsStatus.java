// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.logistics;

import java.util.Locale;
import java.util.Set;

/**
 * Explicit lifecycle for a logistics request.
 *
 * <p>A route is not a shipment, a shipment is not a delivery and a logical reservation is not a
 * physical inventory reservation. Only a future transport adapter may report verified delivery; the
 * Phase 6 core never advances a request to transit or delivery on its own.</p>
 */
public enum LogisticsStatus {
    PENDING,
    ROUTE_AVAILABLE,
    WAITING_FOR_CAPACITY,
    IN_TRANSIT,
    PARTIALLY_DELIVERED,
    DELIVERED,
    CANCELLED,
    FAILED;

    public boolean isTerminal() {
        return this == DELIVERED || this == CANCELLED || this == FAILED;
    }

    public Set<LogisticsStatus> allowedTransitions() {
        return switch (this) {
            case PENDING -> Set.of(ROUTE_AVAILABLE, CANCELLED, FAILED);
            case ROUTE_AVAILABLE -> Set.of(WAITING_FOR_CAPACITY, IN_TRANSIT, CANCELLED, FAILED);
            case WAITING_FOR_CAPACITY -> Set.of(ROUTE_AVAILABLE, IN_TRANSIT, CANCELLED, FAILED);
            case IN_TRANSIT -> Set.of(PARTIALLY_DELIVERED, DELIVERED, CANCELLED, FAILED);
            case PARTIALLY_DELIVERED -> Set.of(IN_TRANSIT, DELIVERED, CANCELLED, FAILED);
            case DELIVERED, CANCELLED, FAILED -> Set.of();
        };
    }

    public boolean canTransitionTo(LogisticsStatus next) {
        return next != null && allowedTransitions().contains(next);
    }

    public static LogisticsStatus parse(String value) {
        if (value == null) {
            throw new IllegalArgumentException("logistics status is required");
        }
        try {
            return valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown logistics status: '" + value + "'");
        }
    }
}

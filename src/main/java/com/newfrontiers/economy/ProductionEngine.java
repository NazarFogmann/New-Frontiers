// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.economy;

import java.util.UUID;

/** Pure production/consumption execution over a stock ledger. */
public final class ProductionEngine {
    private ProductionEngine() {
    }

    public static Result apply(ProductionRule rule, StockLedger ledger, UUID transactionId)
            throws EconomyDataException {
        if (rule == null) {
            throw new EconomyDataException("rule must not be null");
        }
        if (ledger == null) {
            throw new EconomyDataException("ledger must not be null");
        }
        if (!rule.enabled()) {
            return Result.DISABLED;
        }

        return switch (ledger.applyTransaction(transactionId, rule.inputs(), rule.outputs())) {
            case APPLIED -> Result.APPLIED;
            case DUPLICATE -> Result.DUPLICATE;
            case INSUFFICIENT_STOCK -> Result.INSUFFICIENT_INPUT;
        };
    }

    public enum Result {
        APPLIED,
        DUPLICATE,
        INSUFFICIENT_INPUT,
        DISABLED
    }
}

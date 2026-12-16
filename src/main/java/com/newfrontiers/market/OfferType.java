// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

package com.newfrontiers.market;

public enum OfferType {
    /** Player delivers raw goods to the settlement in exchange for wallet credits from the treasury. */
    SETTLEMENT_BUYS_RAW,
    /** Player buys raw goods from the settlement's physical market container with wallet credits. */
    SETTLEMENT_SELLS_RAW,
    /** Player delivers raw goods and receives a finished physical item from settlement market stock. */
    RAW_FOR_FINISHED
}

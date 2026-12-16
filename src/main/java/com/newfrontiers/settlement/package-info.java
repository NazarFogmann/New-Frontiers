// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

/**
 * Settlement domain.
 *
 * <p>Planned contents (Phase 1+): persistent settlement identity, location/bounds in a fixed
 * dimension, development stage, population, resource balances, needs and economic state.</p>
 *
 * <p>Nothing here may assume that a settlement's chunks are loaded. Settlement state lives in
 * world-saved data and is queried through a service, not through live block entities.</p>
 */
package com.newfrontiers.settlement;

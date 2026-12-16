// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (c) 2026 New Frontiers contributors

/**
 * Phase 6 transport-independent logistics core: logical waypoints, network connections, route
 * planning, logistics requests and the adapter boundary.
 *
 * <p>Records in this package are persisted logical state. They never create roads, railways,
 * stations, blocks, entities, inventories, vehicles or chunk tickets, and they never move items.
 * Route planning is read-only and bounded. A route is not a shipment, a shipment is not a delivery,
 * and a logical reservation is not a physical inventory reservation.</p>
 *
 * <p>Physical transport is deferred to later phases and must be supplied through
 * {@link com.newfrontiers.logistics.transport.TransportAdapter}. Railway freight will only ever be
 * executed by real Create trains; Phase 6 registers no transport adapter of any kind.</p>
 */
package com.newfrontiers.logistics;
